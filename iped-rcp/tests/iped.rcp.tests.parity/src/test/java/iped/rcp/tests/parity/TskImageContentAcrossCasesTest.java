package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.FileSystemConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.sleuthkit.SleuthkitClient;
import iped.rcp.api.ItemId;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.IpedRootFileGuard;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.PycacheGuard;

/**
 * Task T220 (inventory CI-10; notes in CI-04 and BU-05): the content of the
 * items of a Sleuthkit image comes from the {@code sleuth.db} of their own
 * case after a case switch and in a multicase, as with each case opened
 * alone.
 *
 * <p>
 * The robust image reading of the engine reads that content through
 * {@code SleuthkitServer} processes that keep the {@code sleuth.db} of the
 * first case that starts them, by TSK id; the case session turns it off for a
 * multicase and for a case with another {@code sleuth.db}
 * ({@code RobustImageReading}, unit test {@code RobustImageReadingTest}). Two
 * cases of the same shape make the defect visible: two ISO-9660 images written
 * by {@link Iso9660Image}, A and B, with a {@code docs/same.txt} of different
 * content (and size) in each and a {@code docs/zz-only-a.txt} or
 * {@code docs/zz-only-b.txt}, as the images of the smoke that reproduced the
 * defect on the release {@code rel-4}. The files of the two images get the same
 * TSK ids, so an item of B read in the database of A gives the bytes of the
 * file of A with its id.
 *
 * <h2>Legs</h2>
 * Opt-in with {@code -Diped.install.dir}: the release processes each image in a
 * case of its own (profile {@value #PROFILE}, both at once, about 40 s), in a
 * new folder of the temporary folder of the system, deleted at the end
 * ({@code -Diped.test.keep=true} keeps it). Each leg is a child JVM
 * ({@link ChildJvm}, all of them at once) that opens the cases through the case
 * session of the RCP, as the first cases of its process, and reads every file
 * of the images through {@code ItemAccessService.openContent}, the reading of
 * the viewers:
 * <ul>
 * <li>B alone, then B again (the same case reopened, as a near-live reload
 * or the same case from the menu): the robust reading stays on, and the log
 * shows the {@code SleuthkitServer} starting with the {@code sleuth.db} of B,
 * as before the task;</li>
 * <li>A, then B in the same process (a case switch): the server starts with
 * the database of A, the switch turns the reading off, and B reads the bytes of
 * B alone;</li>
 * <li>the multicase A+B and the multicase B+A: the reading is off before the
 * cases open, no server starts, and each case reads its own bytes.</li>
 * </ul>
 * Every file read is checked against the bytes written into the image, and the
 * files of B after A and in both multicases against those of B opened first in
 * a new JVM. With {@code -Diped.rcp.test.t220.controls=true} two more legs open
 * the cases on the plain engine, without the session ({@link PlainEngineCase},
 * the RCP before the task): the switch and the multicase read the files of B
 * with the bytes of A, which proves that the harness exercises the defect.
 *
 * <p>
 * The processings run with a home folder in the work folder, so the
 * {@code ~/.iped/ipedRoot.txt} of the user is not written (checked byte by
 * byte at the end; {@link IpedRootFileGuard} stays as a backstop), and ask
 * Python to write no bytecode cache into the release ({@link PycacheGuard} as a
 * backstop); their logs go to the work folder. A process that reads in this
 * JVM would keep the engine configuration of the first case of the surefire
 * JVM (iped-rcp/CLAUDE.md §12.1), hence the child JVMs. Test code is outside
 * FR-031 (research R17).
 */
class TskImageContentAcrossCasesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TskImageContentAcrossCasesTest.class);

    /** The profile of both processings: the case and its sleuth.db, without the slow tasks. */
    static final String PROFILE = "fastmode";

    /** {@code true} runs the two control legs on the plain engine. */
    static final String CONTROLS_PROP = "iped.rcp.test.t220.controls";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    static final String READ_LINE = "T220-READ ";
    static final String FLAG_LINE = "T220-FLAG ";
    static final String FAILED_LINE = "T220-FAILED ";
    static final String DONE_LINE = "T220-DONE";

    /** The log line of the engine when it starts a Sleuthkit server ({@code SleuthkitClient.start}). */
    static final String SERVER_START = "Starting SleuthkitServer ";
    /** The log line of the session when it turns the robust image reading off. */
    static final String TURNED_OFF = "Robust image reading turned off";

    private static final Path USER_IPED_ROOT = Path.of(System.getProperty("user.home"), ".iped", "ipedRoot.txt");

    private static final String CASE_A = "case-a";
    private static final String CASE_B = "case-b";

    @Test
    void theContentOfTheImageItemsComesFromTheSleuthDbOfTheirOwnCase() throws Exception {
        Path installRoot = ExternalSimilarityParityTest.installRootOrSkip();
        byte[] userIpedRoot = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;
        boolean controls = Boolean.getBoolean(CONTROLS_PROP);
        long start = System.nanoTime();
        Path work = Files.createTempDirectory("iped-rcp-t220-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Map<String, byte[]> filesA = imageFiles("ALPHA", "a", 80, 30);
            Map<String, byte[]> filesB = imageFiles("BRAVO", "b", 120, 45);
            Path isoA = Iso9660Image.write(work.resolve("t220-alpha.iso"), "T220_ALPHA", filesA);
            Path isoB = Iso9660Image.write(work.resolve("t220-bravo.iso"), "T220_BRAVO", filesB);
            Path caseA = work.resolve(CASE_A);
            Path caseB = work.resolve(CASE_B);
            processBoth(installRoot, work, isoA, caseA, isoB, caseB);
            long processed = System.nanoTime();

            Map<String, String> expectedA = digests(filesA);
            Map<String, String> expectedB = digests(filesB);
            Map<String, String> sameIdsInA = new TreeMap<>(Map.of("docs/same.txt", expectedA.get("docs/same.txt"),
                    "docs/zz-only-b.txt", expectedA.get("docs/zz-only-a.txt")));
            String dbA = caseA.resolve(IPEDSource.SLEUTH_DB).toString();
            String dbB = caseB.resolve(IPEDSource.SLEUTH_DB).toString();

            Map<String, List<String>> legs = runLegs(controls, caseA, caseB);
            long read = System.nanoTime();

            // B alone, then B reopened: the robust reading as before the task
            Leg single = new Leg("B alone", legs.get("single"));
            single.assertFlag("first", true);
            single.assertFlag("reopened", true);
            single.assertReads("first", CASE_B, expectedB);
            single.assertReads("reopened", CASE_B, expectedB);
            single.assertServers(1, dbB);
            single.assertTurnedOff(0, "");

            // A, then B in the same process
            Leg switchAB = new Leg("A then B", legs.get("switch"));
            switchAB.assertFlag("first", true);
            switchAB.assertReads("first", CASE_A, expectedA);
            switchAB.assertFlag("second", false);
            switchAB.assertReads("second", CASE_B, single.reads("first", CASE_B));
            switchAB.assertServers(1, dbA);
            switchAB.assertTurnedOff(1, CASE_B);

            // the multicases, in both orders
            for (String name : List.of("multiAB", "multiBA")) {
                Leg multi = new Leg("multicase " + name.substring(5), legs.get(name));
                multi.assertFlag("first", false);
                multi.assertReads("first", CASE_A, expectedA);
                multi.assertReads("first", CASE_B, single.reads("first", CASE_B));
                multi.assertServers(0, "");
                multi.assertTurnedOff(1, "multicase of 2");
            }

            StringBuilder evidence = new StringBuilder();
            evidence.append(String.format(Locale.ROOT,
                    "two ISO-9660 cases processed by %s (profile %s) in %.1f s, legs read in %.1f s; ",
                    installRoot.getFileName(), PROFILE, (processed - start) / 1e9, (read - processed) / 1e9));
            evidence.append("B alone (reopened too): robust reading on, 1 server on the sleuth.db of B, ")
                    .append(single.reads("first", CASE_B)).append("; ");
            evidence.append("A then B: B read in this process with the bytes of B alone; ");
            evidence.append("multicases A+B and B+A: reading off before the open, no server, each case its bytes");

            if (controls) {
                // the RCP before the task: the plain engine keeps the robust reading on
                Leg plainSwitch = new Leg("plain engine, A then B", legs.get("plainSwitch"));
                plainSwitch.assertReads("second", CASE_B, sameIdsInA);
                plainSwitch.assertServers(1, dbA);
                Leg plainMulti = new Leg("plain engine, multicase A+B", legs.get("plainMulti"));
                plainMulti.assertReads("first", CASE_B, sameIdsInA);
                plainMulti.assertServers(1, dbA);
                evidence.append("; controls on the plain engine: B after A and in the multicase read with the bytes "
                        + "of the files of A with the same ids (").append(sameIdsInA).append(')');
            }

            byte[] after = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;
            assertArrayEquals(userIpedRoot, after, USER_IPED_ROOT + " must be untouched");
            // evidence in the surefire report (the test output is kept there)
            System.out.println("T220 " + evidence);
        } finally {
            ExternalSimilarityParityTest.cleanUp(work);
        }
    }

    /**
     * The files of one image: {@code docs/same.txt} and
     * {@code docs/zz-only-<suffix>.txt}, lines of text that name the image, in
     * sizes that differ between the images.
     */
    static Map<String, byte[]> imageFiles(String word, String suffix, int sameLines, int onlyLines) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("docs/same.txt", lines(word + "-T220", sameLines, "of the file both images have"));
        files.put("docs/zz-only-" + suffix + ".txt",
                lines(word + "-ONLY-T220", onlyLines, "of the file only this image has"));
        return files;
    }

    private static byte[] lines(String head, int count, String text) {
        StringBuilder content = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            content.append(String.format(Locale.ROOT, "%s line %03d %s (task T220 harness)\r\n", head, i, text));
        }
        return content.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static Map<String, String> digests(Map<String, byte[]> files) throws NoSuchAlgorithmException {
        Map<String, String> digests = new TreeMap<>();
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            digests.put(file.getKey(), HexFormat.of().withUpperCase().formatHex(md5.digest(file.getValue())));
        }
        return digests;
    }

    /** Processes both images at once, each in a case of its own, and checks that each case has its sleuth.db. */
    private static void processBoth(Path installRoot, Path work, Path isoA, Path caseA, Path isoB, Path caseB)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ProcessingRun> runA = executor.submit(() -> process(installRoot, isoA, caseA, work, "a"));
            Future<ProcessingRun> runB = executor.submit(() -> process(installRoot, isoB, caseB, work, "b"));
            for (Future<ProcessingRun> future : List.of(runA, runB)) {
                ProcessingRun run = get(future);
                if (!run.succeeded()) {
                    fail(run.failureReport());
                }
                LOGGER.info("[{}] processed in {} s", run.label, run.elapsed.toMillis() / 1000.0);
            }
            for (Map.Entry<ProcessingRun, Path> entry : Map.of(get(runA), caseA, get(runB), caseB).entrySet()) {
                Path database = entry.getValue().resolve(IPEDSource.SLEUTH_DB);
                assertTrue(Files.isRegularFile(database), () -> "the processing must create " + database + "\n"
                        + entry.getKey().logTails());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    /** The result of {@code future}, with the failure of its task as it was thrown. */
    private static <T> T get(Future<T> future) throws Exception {
        try {
            return future.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception exception) {
                throw exception;
            }
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }

    /**
     * The processing of the CLI of a user, plus the harness options of T012 (no
     * splash, the log and the temporary files in the work folder, console
     * progress) and a home folder in the work folder, as
     * {@code ExternalSimilarityParityTest.process} runs it.
     */
    private static ProcessingRun process(Path installRoot, Path image, Path caseDir, Path work, String label)
            throws IOException, InterruptedException {
        Path tempDir = Files.createDirectories(work.resolve("tmp-" + label));
        Path home = Files.createDirectories(work.resolve("home-" + label));
        Path processingLog = work.resolve("processing-" + label + ".log");
        List<String> command = List.of(java(installRoot).toString(), "-splash:" + work.resolve("no-splash.png"),
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + tempDir, "-Djava.security.manager=allow", "-jar",
                installRoot.resolve("iped.jar").toString(), "-d", image.toString(), "-o", caseDir.toString(),
                "-profile", PROFILE, "-log", processingLog.toString(), "--nogui");
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile());
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) {
            builder.environment().put(variable, tempDir.toString());
        }
        builder.environment().put(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1");
        Duration timeout = Duration.ofMinutes(Long.getLong(CaseCreationEquivalenceTest.TIMEOUT_PROP,
                CaseCreationEquivalenceTest.DEFAULT_TIMEOUT_MINUTES));
        return ProcessingRun.run("t220-" + label, builder, work.resolve("console-" + label + ".log"), processingLog,
                timeout);
    }

    /** The java of a CLI user: the bundled JRE of the release, else the Java of this JVM. */
    private static Path java(Path installRoot) {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        return Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
    }

    /** Runs the child JVMs of the legs at once; @return the output lines of each leg by its name. */
    private static Map<String, List<String>> runLegs(boolean controls, Path caseA, Path caseB) throws Exception {
        Map<String, String[]> legs = new LinkedHashMap<>();
        legs.put("single", new String[] { "single", caseB.toString() });
        legs.put("switch", new String[] { "switch", caseA.toString(), caseB.toString() });
        legs.put("multiAB", new String[] { "multi", caseA.toString(), caseB.toString() });
        legs.put("multiBA", new String[] { "multi", caseB.toString(), caseA.toString() });
        if (controls) {
            legs.put("plainSwitch", new String[] { "plainSwitch", caseA.toString(), caseB.toString() });
            legs.put("plainMulti", new String[] { "plainMulti", caseA.toString(), caseB.toString() });
        }
        ExecutorService executor = Executors.newFixedThreadPool(legs.size());
        try {
            Map<String, Future<List<String>>> futures = new LinkedHashMap<>();
            legs.forEach((name, args) -> futures.put(name, executor.submit(() -> ChildJvm.run(Child.class,
                    CHILD_TIMEOUT, Map.of(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1"), args))));
            Map<String, List<String>> lines = new LinkedHashMap<>();
            for (Map.Entry<String, Future<List<String>>> future : futures.entrySet()) {
                lines.put(future.getKey(), get(future.getValue()));
            }
            return lines;
        } finally {
            executor.shutdownNow();
        }
    }

    /** The output of one leg: its reads, flags and log lines. */
    private static final class Leg {

        private final String name;
        private final List<String> lines;

        Leg(String name, List<String> lines) {
            this.name = name;
            this.lines = lines;
            assertTrue(lines.stream().noneMatch(line -> line.startsWith(FAILED_LINE)) && lines.contains(DONE_LINE),
                    () -> name + ": the child JVM failed:\n" + output());
        }

        /** {@code path -> MD5} of the files of {@code caseName} read in {@code phase}. */
        Map<String, String> reads(String phase, String caseName) {
            return parsed(READ_LINE).filter(fields -> fields[0].equals(phase) && fields[1].equals(caseName))
                    .collect(Collectors.toMap(fields -> fields[2], fields -> fields[4], (a, b) -> a + "|" + b,
                            TreeMap::new));
        }

        void assertReads(String phase, String caseName, Map<String, String> expected) {
            assertEquals(expected, reads(phase, caseName),
                    () -> name + ": the files of " + caseName + " read in phase '" + phase + "'\n" + output());
        }

        void assertFlag(String phase, boolean on) {
            List<String> flags = parsed(FLAG_LINE).filter(fields -> fields[0].equals(phase)).map(fields -> fields[1])
                    .toList();
            assertEquals(List.of(String.valueOf(on)), flags,
                    () -> name + ": the robust image reading in phase '" + phase + "'\n" + output());
        }

        /** {@code count} servers started, each on {@code database} (the log line names its sleuth.db). */
        void assertServers(int count, String database) {
            List<String> starts = matching(line -> line.contains(SERVER_START) && line.contains(": ["));
            assertEquals(count, starts.size(), () -> name + ": Sleuthkit servers started\n" + output());
            for (String start : starts) {
                assertTrue(start.contains(database), () -> name + ": a server on " + database + ": " + start);
            }
        }

        /** {@code count} INFO lines of the session turning the reading off, each naming {@code text}. */
        void assertTurnedOff(int count, String text) {
            List<String> logged = matching(line -> line.contains(TURNED_OFF));
            assertEquals(count, logged.size(), () -> name + ": the reading turned off\n" + output());
            for (String line : logged) {
                assertTrue(line.contains("INFO") && line.contains(text), () -> name + ": " + line);
            }
        }

        private Stream<String[]> parsed(String prefix) {
            return lines.stream().filter(line -> line.startsWith(prefix))
                    .map(line -> line.substring(prefix.length()).split(" "));
        }

        private List<String> matching(Predicate<String> predicate) {
            return lines.stream().filter(predicate).toList();
        }

        private String output() {
            return String.join("\n", lines);
        }
    }

    // ------------------------------------------------------------------
    // Child JVM

    /**
     * Entry point of the child JVM of a leg: {@code single <B>},
     * {@code switch <A> <B>}, {@code multi <first> <second>} or the controls
     * {@code plainSwitch <A> <B>} and {@code plainMulti <A> <B>}. Prints a
     * {@value #FLAG_LINE} line per phase, a {@value #READ_LINE} line per file
     * read ({@code <phase> <case folder name> <path> <length> <MD5> <first word>})
     * and {@value #DONE_LINE}; on a failure it prints the failure and exits
     * with status 1. The log of the Sleuthkit servers and of the session goes
     * to the output.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            Configurator.setLevel(Map.of(SleuthkitClient.class.getName(), Level.INFO,
                    CaseSessionService.class.getPackageName(), Level.INFO));
            int status = 0;
            CaseSessionService manager = new CaseSessionService();
            IPEDMultiSource plain = null;
            try {
                List<Path> cases = List.of(args).subList(1, args.length).stream().map(Path::of).toList();
                switch (args[0]) {
                    case "single" -> {
                        manager.open(cases);
                        readSession(out, manager, "first");
                        manager.close();
                        manager.open(cases);
                        readSession(out, manager, "reopened");
                    }
                    case "switch" -> {
                        manager.open(cases.subList(0, 1));
                        readSession(out, manager, "first");
                        manager.close();
                        manager.open(cases.subList(1, 2));
                        readSession(out, manager, "second");
                    }
                    case "multi" -> {
                        manager.open(cases);
                        readSession(out, manager, "first");
                    }
                    case "plainSwitch" -> {
                        plain = PlainEngineCase.open(List.of(args[1]));
                        readPlain(out, plain, "first");
                        plain.close();
                        plain = PlainEngineCase.open(List.of(args[2]));
                        readPlain(out, plain, "second");
                    }
                    case "plainMulti" -> {
                        plain = PlainEngineCase.open(List.of(args[1], args[2]));
                        readPlain(out, plain, "first");
                    }
                    default -> throw new IllegalArgumentException("unknown leg " + args[0]);
                }
                out.println(DONE_LINE);
            } catch (Throwable e) {
                LOGGER.error("T220 leg {} failed", args.length > 0 ? args[0] : "?", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                if (plain != null) {
                    plain.close();
                }
                manager.close();
                SleuthkitClient.shutDownServers();
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }

        /** Reads every file of the images of the open session, as the viewers read them. */
        private static void readSession(PrintStream out, CaseSessionService manager, String phase)
                throws IOException, NoSuchAlgorithmException {
            flag(out, phase);
            ItemAccessService access = new ItemAccessService(manager);
            for (IPEDSource atomic : manager.getSession().getSource().getAtomicSources()) {
                for (int id = 0; id <= atomic.getLastId(); id++) {
                    IItem item = file(atomic, id);
                    if (item != null) {
                        try (InputStream in = access.openContent(new ItemId(atomic.getSourceId(), id))) {
                            print(out, phase, atomic, item, in);
                        }
                    }
                }
            }
        }

        /** Reads every file of the images of a source opened on the plain engine. */
        private static void readPlain(PrintStream out, IPEDMultiSource source, String phase)
                throws IOException, NoSuchAlgorithmException {
            flag(out, phase);
            for (IPEDSource atomic : source.getAtomicSources()) {
                for (int id = 0; id <= atomic.getLastId(); id++) {
                    IItem item = file(atomic, id);
                    if (item != null) {
                        try (InputStream in = item.getBufferedInputStream()) {
                            print(out, phase, atomic, item, in);
                        }
                    }
                }
            }
        }

        private static void flag(PrintStream out, String phase) {
            FileSystemConfig config = ConfigurationManager.get().findObject(FileSystemConfig.class);
            out.println(FLAG_LINE + phase + " " + config.isRobustImageReading());
        }

        /** The item {@code id} of {@code atomic} when it is one of the text files of the images, else null. */
        private static IItem file(IPEDSource atomic, int id) {
            IItem item;
            try {
                item = atomic.getItemByID(id);
            } catch (RuntimeException e) {
                return null;
            }
            String path = item == null || item.getPath() == null ? "" : item.getPath().toLowerCase(Locale.ROOT);
            return path.contains("/docs/") && path.endsWith(".txt") && !item.isDir() ? item : null;
        }

        private static void print(PrintStream out, String phase, IPEDSource atomic, IItem item, InputStream in)
                throws IOException, NoSuchAlgorithmException {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            byte[] head = new byte[64];
            int headLength = 0;
            long length = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                md5.update(buffer, 0, read);
                int copy = Math.min(read, head.length - headLength);
                System.arraycopy(buffer, 0, head, headLength, copy);
                headLength += copy;
                length += read;
            }
            String path = item.getPath().toLowerCase(Locale.ROOT);
            String inImage = path.substring(path.indexOf("/docs/") + 1);
            String firstWord = new String(head, 0, headLength, StandardCharsets.US_ASCII).split(" ", 2)[0];
            out.println(READ_LINE + phase + " " + atomic.getCaseDir().getName() + " " + inImage + " " + length + " "
                    + HexFormat.of().withUpperCase().formatHex(md5.digest()) + " " + firstWord);
        }
    }
}
