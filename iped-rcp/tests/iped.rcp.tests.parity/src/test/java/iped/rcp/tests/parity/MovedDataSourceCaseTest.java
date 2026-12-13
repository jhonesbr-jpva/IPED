package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.task.index.IndexItem;
import iped.rcp.api.ItemId;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.IMovedDataSourceResolver;
import iped.rcp.core.session.MovedDataSources;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.IpedRootFileGuard;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.PycacheGuard;
import iped.utils.FileInputStreamFactory;
import iped.utils.UTF8Properties;

/**
 * Task T125 (inventory CI-01; DV-109, DV-110): the container of a data source
 * that is not a Sleuthkit image moved after the processing; the case session
 * finds it while it opens the case, asks for its new location, records it in
 * the format of the legacy UI, and the engine reads that mapping without ever
 * reaching its Swing dialog, also in a headless JVM.
 *
 * <h2>Legs</h2>
 * Opt-in with {@code -Diped.install.dir}: the release processes two folders,
 * {@code evidence-a} and {@code evidence-b}, each in a case of its own
 * (profile {@value #PROFILE}, both at once), in a new folder of the temporary
 * folder of the system, deleted at the end ({@code -Diped.test.keep=true}
 * keeps it). Each leg is a child JVM ({@link ChildJvm}, one after the other: a
 * leg changes the state the next one reads) that opens the cases as the first
 * cases of its process:
 * <ol>
 * <li>{@code detect}, before the move: no container of either case is
 * missing;</li>
 * <li>then {@code evidence-a} is renamed {@code evidence-a-moved}, and
 * {@code refusals}: the container of case A is missing, that of case B is not;
 * without a resolver, with the question cancelled, with an answer that does
 * not exist and then a cancel (asked twice), and with the {@code data} folder
 * of case A refusing new files (read-only media: nothing asked), the case is
 * refused with {@code EVIDENCE_NOT_FOUND} naming the container, and no mapping
 * is written;</li>
 * <li>{@code relocate}, headless: the question answered with the moved folder
 * opens the case; the mapping written is byte for byte the one the legacy
 * {@code IndexItem.saveDataSourcePath} writes for the same answer; every file
 * of the source reads with its bytes through {@code ItemAccessService}, the
 * reading of the viewers; the case reopened in the same process is not asked
 * again and reads the same;</li>
 * <li>{@code engine}, headless: the plain engine, without the case session,
 * as the Swing UI and the report generator open a case, reads every file of
 * the source with its bytes through the mapping the RCP wrote;</li>
 * <li>then the mapping is deleted, and {@code multicase}, headless: the
 * multicase B+A asks once, for the container of A, records it in case A only,
 * and both cases read their files.</li>
 * </ol>
 * The headless legs run with {@code -Djava.awt.headless=true} (through
 * {@code JAVA_TOOL_OPTIONS}, after the options this JVM inherited there, see
 * {@link #withInheritedToolOptions}) and end with the probe of task T145: no
 * thread of the AWT or JavaFX toolkits alive and no {@code HeadlessException}
 * in the output. With {@code -Diped.rcp.test.t125.controls=true} one more headless
 * leg opens case A without the mapping on the plain engine, the RCP before the
 * task: the engine reaches {@code SelectImagePathWithDialog}, which fails
 * there ({@code HeadlessException}, swallowed by the engine), and the files of
 * the source read empty, which proves that the harness exercises the defect.
 *
 * <p>
 * The processings run with a home folder in the work folder, so the
 * {@code ~/.iped/ipedRoot.txt} of the user is not written (checked byte by
 * byte at the end; {@link IpedRootFileGuard} as a backstop), and ask Python to
 * write no bytecode cache into the release ({@link PycacheGuard} as a
 * backstop). A process that reads in this JVM would keep the engine
 * configuration of the first case of the surefire JVM (iped-rcp/CLAUDE.md
 * §12.1), hence the child JVMs. Test code is outside FR-031 (research R17).
 */
class MovedDataSourceCaseTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MovedDataSourceCaseTest.class);

    /** The profile of both processings: the cases, without the slow tasks. */
    static final String PROFILE = "fastmode";

    /** {@code true} runs the control leg on the plain engine without the mapping. */
    static final String CONTROLS_PROP = "iped.rcp.test.t125.controls";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    static final String MISSING_LINE = "T125-MISSING ";
    static final String ASKED_LINE = "T125-ASKED ";
    static final String REFUSED_LINE = "T125-REFUSED ";
    static final String READ_LINE = "T125-READ ";
    static final String MAPPING_LINE = "T125-MAPPING ";
    static final String LEGACY_LINE = "T125-LEGACY ";
    static final String AWT_LINE = "T125-AWT ";
    static final String FAILED_LINE = "T125-FAILED ";
    static final String DONE_LINE = "T125-DONE";

    /** No mapping file: the hex of a missing mapping. */
    static final String NONE = "none";

    /**
     * Threads of the AWT and JavaFX toolkits (the list of the probe of task
     * T145; the Java2D disposer, which headless Java2D uses, is allowed).
     */
    static final List<String> TOOLKIT_THREADS = List.of("AWT-EventQueue", "AWT-Shutdown", "AWT-Windows", "AWT-XAWT",
            "AWT-AppKit", "TimerQueue", "JavaFX Application Thread", "QuantumRenderer", "InvokeLaterDispatcher");

    private static final Path USER_IPED_ROOT = Path.of(System.getProperty("user.home"), ".iped", "ipedRoot.txt");

    /**
     * The environment of the headless legs: {@code -Djava.awt.headless=true}
     * after the {@code JAVA_TOOL_OPTIONS} this JVM inherited, and no bytecode
     * cache of Python.
     */
    private static final Map<String, String> HEADLESS = Map.of("JAVA_TOOL_OPTIONS",
            withInheritedToolOptions("-Djava.awt.headless=true"), ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1");

    private static final String CASE_A = "case-a";
    private static final String CASE_B = "case-b";

    @Test
    void aMovedContainerIsAskedForRecordedAsTheLegacyUiDoesAndReadByTheEngine() throws Exception {
        Path installRoot = ExternalSimilarityParityTest.installRootOrSkip();
        byte[] userIpedRoot = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;
        boolean controls = Boolean.getBoolean(CONTROLS_PROP);
        long start = System.nanoTime();
        Path work = Files.createTempDirectory("iped-rcp-t125-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Map<String, byte[]> filesA = Map.of("docs/alpha.txt", text("ALPHA", 60), "docs/beta.txt",
                    text("BETA", 25), "notes/gamma.txt", text("GAMMA", 40));
            Map<String, byte[]> filesB = Map.of("docs/bravo.txt", text("BRAVO", 33));
            Path evidenceA = writeFolder(work.resolve("evidence-a"), filesA);
            Path evidenceB = writeFolder(work.resolve("evidence-b"), filesB);
            Path caseA = work.resolve(CASE_A);
            Path caseB = work.resolve(CASE_B);
            processBoth(installRoot, work, evidenceA, caseA, evidenceB, caseB);
            long processed = System.nanoTime();
            Map<String, String> expectedA = digests(filesA);
            Map<String, String> expectedB = digests(filesB);
            Path mapping = caseA.resolve(IPEDSource.MODULE_DIR).resolve(MovedDataSources.MAPPING_FILE);

            // before the move: nothing is missing
            Leg detect = leg("detect", Map.of(), caseA, caseB);
            assertEquals(List.of(), detect.lines(MISSING_LINE), detect::output);

            // the container of case A moves
            Path movedA = Files.move(evidenceA, work.resolve("evidence-a-moved"));
            String shownA = evidenceA.toString();

            Leg refusals = leg("refusals", Map.of(), caseA, caseB, movedA);
            assertEquals(List.of("detect " + CASE_A + " " + shownA + " " + FileInputStreamFactory.class.getName()),
                    refusals.lines(MISSING_LINE), refusals::output);
            assertEquals(List.of("noResolver EVIDENCE_NOT_FOUND NO_RESOLVER " + shownA,
                    "cancel EVIDENCE_NOT_FOUND CANCELLED " + shownA, "retry EVIDENCE_NOT_FOUND CANCELLED " + shownA,
                    "readOnly EVIDENCE_NOT_FOUND NOT_RECORDABLE " + shownA), refusals.lines(REFUSED_LINE),
                    refusals::output);
            String asked = shownA + " " + IMovedDataSourceResolver.Selection.FILE_OR_FOLDER;
            assertEquals(List.of("cancel " + asked, "retry " + asked, "retry " + asked), refusals.lines(ASKED_LINE),
                    refusals::output);
            assertFalse(Files.exists(mapping), "a refused open writes no mapping");

            Leg relocate = leg("relocate", HEADLESS, caseA, movedA);
            assertEquals(List.of("open " + asked), relocate.lines(ASKED_LINE), relocate::output);
            String rcpMapping = relocate.single(MAPPING_LINE);
            assertEquals(relocate.single(LEGACY_LINE), rcpMapping, "the legacy UI writes the same mapping");
            Properties recorded = load(HexFormat.of().parseHex(rcpMapping));
            assertEquals(1, recorded.size(), recorded::toString);
            String key = recorded.stringPropertyNames().iterator().next();
            assertEquals(evidenceA.normalize(), Path.of(key).normalize(), key);
            assertEquals(Path.of("..", "evidence-a-moved").toString(), recorded.getProperty(key));
            assertArrayEquals(HexFormat.of().parseHex(rcpMapping), Files.readAllBytes(mapping));
            relocate.assertReads("open", CASE_A, expectedA);
            relocate.assertReads("reopen", CASE_A, expectedA);
            relocate.assertToolkitFree();

            Leg engine = leg("engine", HEADLESS, caseA);
            engine.assertReads("plain", CASE_A, expectedA);
            engine.assertToolkitFree();

            Files.delete(mapping);
            Leg multicase = leg("multicase", HEADLESS, caseB, caseA, movedA);
            assertEquals(List.of("open " + asked), multicase.lines(ASKED_LINE), multicase::output);
            assertEquals(List.of("open " + CASE_B + " " + NONE, "open " + CASE_A + " " + rcpMapping),
                    multicase.lines(MAPPING_LINE), multicase::output);
            multicase.assertReads("open", CASE_A, expectedA);
            multicase.assertReads("open", CASE_B, expectedB);
            multicase.assertToolkitFree();

            StringBuilder evidence = new StringBuilder(String.format(Locale.ROOT,
                    "two folder cases processed by %s (profile %s) in %.1f s, legs run in %.1f s; ",
                    installRoot.getFileName(), PROFILE, (processed - start) / 1e9, (System.nanoTime() - processed) / 1e9));
            evidence.append("missing ").append(shownA).append(" refused without resolver, cancelled, after an answer "
                    + "that does not exist and on read-only media (not asked), nothing written; relocated: mapping '")
                    .append(key).append(" = ").append(recorded.getProperty(key))
                    .append("' equal to the legacy writer's, ").append(expectedA.size())
                    .append(" files read with their bytes through the session and the plain engine, headless, no "
                            + "toolkit thread, the reopen and the multicase B+A asked once");

            if (controls) {
                Files.delete(mapping);
                Leg control = leg("control", HEADLESS, caseA);
                Map<String, String> empty = new TreeMap<>();
                expectedA.keySet().forEach(path -> empty.put(path, emptyDigest()));
                control.assertReads("plain", CASE_A, empty);
                assertTrue(control.output().contains("java.awt.HeadlessException"), control::output);
                evidence.append("; control on the plain engine without the mapping: the engine reached "
                        + "SelectImagePathWithDialog (HeadlessException) and the files read empty");
            }

            byte[] after = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;
            assertArrayEquals(userIpedRoot, after, USER_IPED_ROOT + " must be untouched");
            // evidence in the surefire report (the test output is kept there)
            System.out.println("T125 " + evidence);
        } finally {
            ExternalSimilarityParityTest.cleanUp(work);
        }
    }

    /**
     * {@code option} after the {@code JAVA_TOOL_OPTIONS} of the environment of
     * this JVM, for the same variable of a child: a child given only
     * {@code option} would lose what the harness passes every JVM there (on
     * Linux the JVM locale, the workaround of proposal T242 without which the
     * child cannot open a case). The last occurrence of a system property wins,
     * so {@code option} also overrides an inherited value of its property.
     */
    static String withInheritedToolOptions(String option) {
        String inherited = System.getenv("JAVA_TOOL_OPTIONS");
        return inherited == null || inherited.isBlank() ? option : inherited.strip() + " " + option;
    }

    private static byte[] text(String word, int lines) {
        StringBuilder content = new StringBuilder();
        for (int i = 1; i <= lines; i++) {
            content.append(String.format(Locale.ROOT, "%s line %03d of a file of a moved container (task T125)\r\n",
                    word, i));
        }
        return content.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static Path writeFolder(Path folder, Map<String, byte[]> files) throws IOException {
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            Path path = folder.resolve(file.getKey());
            Files.createDirectories(path.getParent());
            Files.write(path, file.getValue());
        }
        return folder;
    }

    private static Map<String, String> digests(Map<String, byte[]> files) throws NoSuchAlgorithmException {
        Map<String, String> digests = new TreeMap<>();
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            digests.put(file.getKey(), file.getValue().length + " " + md5(file.getValue()));
        }
        return digests;
    }

    private static String md5(byte[] bytes) throws NoSuchAlgorithmException {
        return HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("MD5").digest(bytes));
    }

    private static String emptyDigest() {
        try {
            return "0 " + md5(new byte[0]);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Properties load(byte[] mapping) throws IOException {
        Path file = Files.createTempFile("t125-mapping", ".txt");
        try {
            Files.write(file, mapping);
            UTF8Properties properties = new UTF8Properties();
            properties.load(file.toFile());
            return properties;
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** Processes both folders at once, each in a case of its own. */
    private static void processBoth(Path installRoot, Path work, Path evidenceA, Path caseA, Path evidenceB,
            Path caseB) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ProcessingRun> runA = executor.submit(() -> process(installRoot, evidenceA, caseA, work, "a"));
            Future<ProcessingRun> runB = executor.submit(() -> process(installRoot, evidenceB, caseB, work, "b"));
            for (Future<ProcessingRun> future : List.of(runA, runB)) {
                ProcessingRun run = get(future);
                if (!run.succeeded()) {
                    fail(run.failureReport());
                }
                LOGGER.info("[{}] processed in {} s", run.label, run.elapsed.toMillis() / 1000.0);
            }
        } finally {
            executor.shutdownNow();
        }
    }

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
     * splash, the log and the temporary files in the work folder) and a home
     * folder in the work folder, as {@code TskImageContentAcrossCasesTest} runs it.
     */
    private static ProcessingRun process(Path installRoot, Path evidence, Path caseDir, Path work, String label)
            throws IOException, InterruptedException {
        Path tempDir = Files.createDirectories(work.resolve("tmp-" + label));
        Path home = Files.createDirectories(work.resolve("home-" + label));
        Path processingLog = work.resolve("processing-" + label + ".log");
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        Path java = Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
        List<String> command = List.of(java.toString(), "-splash:" + work.resolve("no-splash.png"),
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + tempDir, "-Djava.security.manager=allow", "-jar",
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o", caseDir.toString(),
                "-profile", PROFILE, "-log", processingLog.toString(), "--nogui");
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile());
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) {
            builder.environment().put(variable, tempDir.toString());
        }
        builder.environment().put(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1");
        Duration timeout = Duration.ofMinutes(Long.getLong(CaseCreationEquivalenceTest.TIMEOUT_PROP,
                CaseCreationEquivalenceTest.DEFAULT_TIMEOUT_MINUTES));
        return ProcessingRun.run("t125-" + label, builder, work.resolve("console-" + label + ".log"), processingLog,
                timeout);
    }

    private static Leg leg(String name, Map<String, String> environment, Path... args) throws Exception {
        String[] childArgs = new String[args.length + 1];
        childArgs[0] = name;
        for (int i = 0; i < args.length; i++) {
            childArgs[i + 1] = args[i].toString();
        }
        Map<String, String> env = environment.isEmpty() ? Map.of(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1")
                : environment;
        Leg leg = new Leg(name, environment == HEADLESS, ChildJvm.run(Child.class, CHILD_TIMEOUT, env, childArgs));
        LOGGER.info("T125 leg {} done", name);
        return leg;
    }

    /** The output of one leg. */
    private static final class Leg {

        private final String name;
        private final boolean headless;
        private final List<String> lines;

        Leg(String name, boolean headless, List<String> lines) {
            this.name = name;
            this.headless = headless;
            this.lines = lines;
            assertTrue(lines.stream().noneMatch(line -> line.startsWith(FAILED_LINE)) && lines.contains(DONE_LINE),
                    () -> name + ": the child JVM failed:\n" + output());
        }

        /** The lines of {@code prefix}, without it. */
        List<String> lines(String prefix) {
            return lines.stream().filter(line -> line.startsWith(prefix)).map(line -> line.substring(prefix.length()))
                    .toList();
        }

        /** The value of the only line of {@code prefix} (after its phase and case). */
        String single(String prefix) {
            List<String> found = lines(prefix);
            assertEquals(1, found.size(), () -> name + ": lines " + prefix + "\n" + output());
            String[] fields = found.get(0).split(" ");
            return fields[fields.length - 1];
        }

        /** {@code path -> length MD5} of the files of {@code caseName} read in {@code phase}. */
        void assertReads(String phase, String caseName, Map<String, String> expected) {
            Map<String, String> reads = lines(READ_LINE).stream().map(line -> line.split(" "))
                    .filter(fields -> fields[0].equals(phase) && fields[1].equals(caseName))
                    .collect(Collectors.toMap(fields -> fields[2], fields -> fields[3] + " " + fields[4],
                            (a, b) -> a + "|" + b, TreeMap::new));
            assertEquals(expected, reads, () -> name + ": the files of " + caseName + " read in phase '" + phase
                    + "'\n" + output());
        }

        /** The probe of task T145 in a headless JVM. */
        void assertToolkitFree() {
            assertTrue(headless, name + " is not a headless leg");
            assertEquals(List.of("headless=true threads=-"), lines(AWT_LINE).stream()
                    .map(line -> line.substring(line.indexOf(' ') + 1)).distinct().toList(), this::output);
            assertFalse(output().contains("HeadlessException"), this::output);
            assertFalse(output().contains("SelectImagePathWithDialog"), this::output);
        }

        String output() {
            return String.join("\n", lines);
        }
    }

    // ------------------------------------------------------------------
    // Child JVM

    /**
     * Entry point of the child JVM of a leg: {@code detect <A> <B>},
     * {@code refusals <A> <B> <moved A>}, {@code relocate <A> <moved A>},
     * {@code engine <A>}, {@code multicase <B> <A> <moved A>} or
     * {@code control <A>}. Prints the lines of the leg and {@value #DONE_LINE};
     * on a failure it prints the failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            Configurator.setLevel(Map.of(CaseSessionService.class.getPackageName(), Level.INFO));
            int status = 0;
            CaseSessionService manager = new CaseSessionService();
            IPEDMultiSource plain = null;
            try {
                List<Path> cases = List.of(args).subList(1, args.length).stream().map(Path::of).toList();
                switch (args[0]) {
                    case "detect" -> {
                        plain = PlainEngineCase.open(List.of(args[1], args[2]));
                        detect(out, plain);
                    }
                    case "refusals" -> refusals(out, manager, cases.get(0), cases.get(1), cases.get(2));
                    case "relocate" -> relocate(out, manager, cases.get(0), cases.get(1));
                    case "engine", "control" -> {
                        plain = PlainEngineCase.open(List.of(args[1]));
                        readPlain(out, plain, "plain");
                    }
                    case "multicase" -> {
                        manager.setMovedDataSourceResolver(answering(out, "open", cases.get(2)));
                        manager.open(cases.subList(0, 2));
                        for (Path caseDir : cases.subList(0, 2)) {
                            printMapping(out, MAPPING_LINE, "open", caseDir);
                        }
                        readSession(out, manager, "open");
                    }
                    default -> throw new IllegalArgumentException("unknown leg " + args[0]);
                }
                probe(out, args[0]);
                out.println(DONE_LINE);
            } catch (Throwable e) {
                LOGGER.error("T125 leg {} failed", args.length > 0 ? args[0] : "?", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                if (plain != null) {
                    plain.close();
                }
                manager.close();
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }

        /** The missing containers of each case, as the session finds them. */
        private static void detect(PrintStream out, IPEDMultiSource source) throws IOException {
            for (IPEDSource atomic : source.getAtomicSources()) {
                for (MovedDataSources.Missing missing : MovedDataSources.missing(atomic)) {
                    out.println(MISSING_LINE + "detect " + atomic.getCaseDir().getName() + " " + missing.shown() + " "
                            + missing.decoder());
                }
            }
        }

        private static void refusals(PrintStream out, CaseSessionService manager, Path caseA, Path caseB, Path movedA)
                throws Exception {
            IPEDMultiSource plain = PlainEngineCase.open(List.of(caseA.toString(), caseB.toString()));
            try {
                detect(out, plain);
            } finally {
                plain.close();
            }
            Path nowhere = movedA.resolveSibling("not-here");
            refuse(out, manager, "noResolver", null, caseA);
            refuse(out, manager, "cancel", answering(out, "cancel"), caseA);
            refuse(out, manager, "retry", answering(out, "retry", nowhere, null), caseA);
            Path data = caseA.resolve(IPEDSource.MODULE_DIR).resolve("data");
            try (ReadOnlyFolder denied = ReadOnlyFolder.deny(data)) {
                if (!denied.refusesNewFiles()) {
                    throw new IllegalStateException("the denied folder accepts new files: " + data);
                }
                refuse(out, manager, "readOnly", answering(out, "readOnly", movedA), caseA);
            }
        }

        private static void refuse(PrintStream out, CaseSessionService manager, String phase,
                IMovedDataSourceResolver resolver, Path caseDir) {
            manager.setMovedDataSourceResolver(resolver);
            try {
                manager.open(List.of(caseDir));
                throw new AssertionError(phase + ": the case opened");
            } catch (CaseOpenException e) {
                String why = e.getCause() instanceof MovedDataSources.NotRelocated moved ? moved.why().name() : "-";
                out.println(REFUSED_LINE + phase + " " + e.getReason() + " " + why + " " + e.getPath());
            } finally {
                manager.unsetMovedDataSourceResolver(resolver);
            }
            if (manager.isOpen()) {
                throw new AssertionError(phase + ": the session stayed open");
            }
        }

        private static void relocate(PrintStream out, CaseSessionService manager, Path caseA, Path movedA)
                throws Exception {
            manager.setMovedDataSourceResolver(answering(out, "open", movedA));
            manager.open(List.of(caseA));
            File moduleDir = caseA.resolve(IPEDSource.MODULE_DIR).toFile();
            Path mapping = moduleDir.toPath().resolve(MovedDataSources.MAPPING_FILE);
            byte[] rcp = Files.readAllBytes(mapping);
            out.println(MAPPING_LINE + "open " + caseA.getFileName() + " " + HexFormat.of().formatHex(rcp));
            // the legacy writer, for the same container and answer, on the same case
            UTF8Properties written = new UTF8Properties();
            written.load(mapping.toFile());
            String key = written.stringPropertyNames().iterator().next();
            Files.delete(mapping);
            Method save = IndexItem.class.getDeclaredMethod("saveDataSourcePath", File.class, Path.class, Path.class);
            save.setAccessible(true);
            save.invoke(null, moduleDir, Path.of(key), movedA);
            out.println(LEGACY_LINE + "open " + caseA.getFileName() + " "
                    + HexFormat.of().formatHex(Files.readAllBytes(mapping)));
            Files.write(mapping, rcp);
            readSession(out, manager, "open");
            manager.close();
            // reopened in the same process: the mapping relocates the container
            manager.setMovedDataSourceResolver(answering(out, "reopen"));
            manager.open(List.of(caseA));
            readSession(out, manager, "reopen");
        }

        /**
         * A resolver that prints each question and gives {@code answers} in
         * order ({@code null}: cancel; none left: cancel).
         */
        private static IMovedDataSourceResolver answering(PrintStream out, String phase, Path... answers) {
            List<Path> left = new ArrayList<>(java.util.Arrays.asList(answers));
            return (missing, selection) -> {
                out.println(ASKED_LINE + phase + " " + missing + " " + selection);
                return left.isEmpty() ? null : left.remove(0);
            };
        }

        private static void printMapping(PrintStream out, String prefix, String phase, Path caseDir)
                throws IOException {
            Path mapping = caseDir.resolve(IPEDSource.MODULE_DIR).resolve(MovedDataSources.MAPPING_FILE);
            String hex = Files.isRegularFile(mapping) ? HexFormat.of().formatHex(Files.readAllBytes(mapping)) : NONE;
            out.println(prefix + phase + " " + caseDir.getFileName() + " " + hex);
        }

        /** Reads every file of the sources of the open session, as the viewers read them. */
        private static void readSession(PrintStream out, CaseSessionService manager, String phase)
                throws IOException, NoSuchAlgorithmException {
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

        /** Reads every file of the sources opened on the plain engine. */
        private static void readPlain(PrintStream out, IPEDMultiSource source, String phase)
                throws IOException, NoSuchAlgorithmException {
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

        /** The item {@code id} of {@code atomic} when it is one of the text files of the folders, else null. */
        private static IItem file(IPEDSource atomic, int id) {
            IItem item;
            try {
                item = atomic.getItemByID(id);
            } catch (RuntimeException e) {
                return null;
            }
            String path = item == null || item.getPath() == null ? "" : item.getPath().replace('\\', '/');
            return path.toLowerCase(Locale.ROOT).endsWith(".txt") && !item.isDir() ? item : null;
        }

        private static void print(PrintStream out, String phase, IPEDSource atomic, IItem item, InputStream in)
                throws IOException, NoSuchAlgorithmException {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            long length = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                md5.update(buffer, 0, read);
                length += read;
            }
            // the path inside the folder of the source: after its root item, named after the folder
            String path = item.getPath().replace('\\', '/');
            String inSource = path.substring(path.indexOf('/') + 1);
            out.println(READ_LINE + phase + " " + atomic.getCaseDir().getName() + " " + inSource + " " + length + " "
                    + HexFormat.of().withUpperCase().formatHex(md5.digest()));
        }

        /** The probe of task T145: the headless flag and the live threads of the AWT and JavaFX toolkits. */
        private static void probe(PrintStream out, String leg) {
            String threads = Thread.getAllStackTraces().keySet().stream().map(Thread::getName)
                    .filter(name -> TOOLKIT_THREADS.stream().anyMatch(name::startsWith)).sorted()
                    .collect(Collectors.joining(","));
            out.println(AWT_LINE + leg + " headless=" + Boolean.getBoolean("java.awt.headless") + " threads="
                    + (threads.isEmpty() ? "-" : threads));
        }
    }
}
