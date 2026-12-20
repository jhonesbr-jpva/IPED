package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
import org.sleuthkit.datamodel.SleuthkitCase;
import org.sqlite.SQLiteConfig;

import iped.data.IItem;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.FileSystemConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.sleuthkit.SleuthkitClient;
import iped.engine.sleuthkit.SleuthkitInputStreamFactory;
import iped.rcp.api.ItemId;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.IMovedDataSourceResolver;
import iped.rcp.core.session.MovedDataSources;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.IpedRootFileGuard;
import iped.rcp.tests.parity.CaseCreationEquivalenceTest.PycacheGuard;

/**
 * Task T209 (inventory CI-09 and CI-02; DV-141): the image of a Sleuthkit data
 * source moved after the processing. The case session finds it in the failure
 * of the case open, asks for it (a file only), derives its segments as the
 * legacy {@code IPEDSource.askNewImagePath} does, writes the new paths to the
 * {@code sleuth.db} of the case through the {@code SleuthkitCase} of the
 * engine cache, as the legacy UI does, and opens the case again, without ever
 * reaching the Swing dialog of the engine, also in a headless JVM.
 *
 * <h2>Legs</h2>
 * Opt-in with {@code -Diped.install.dir}: the release processes two ISO-9660
 * images written by {@link Iso9660Image}, each in a case of its own (profile
 * {@value #PROFILE}, both at once), in a new folder of the temporary folder of
 * the system, deleted at the end ({@code -Diped.test.keep=true} keeps it):
 * image A split into two segments, {@code t209-a.001} and {@code t209-a.002}
 * (a raw split image, which the Sleuthkit finds from the first segment; the
 * split falls inside a file of the image), and image B in one file,
 * {@code t209-b.iso}. Each leg is a child JVM ({@link ChildJvm}, one after
 * the other: a leg changes the state the next one reads) that opens the cases
 * through the case session, as the first cases of its process:
 * <ol>
 * <li>{@code segments}, before the move: the {@code sleuth.db} of A names
 * both segments, in order (the {@code getImagePaths} of the engine's
 * {@code SleuthkitCase} and the rows of {@code tsk_image_names} by their
 * sequence), that of B its file, and both cases open without a question;</li>
 * <li>then the segments of A move to another folder, renamed
 * ({@code relocated/deeper/t209-moved.001} and {@code .002}), where neither
 * the drive letter nor the tail of the recorded path under a folder above the
 * {@code sleuth.db} reaches them, and {@code refusals}: without a resolver the
 * refusal of before ({@code EVIDENCE_NOT_FOUND} naming the recorded first
 * segment, the engine's failure as the cause); the question cancelled (asked
 * once, a file only, about the recorded path), a segment missing (the second
 * one put aside: refused naming it) and read-only media (the case folder
 * refusing new files, its access control list put back and compared: refused
 * without the question) refuse with their causes; the {@code sleuth.db}
 * unchanged after each;</li>
 * <li>{@code relocate}, headless: the first moved segment chosen opens the
 * case; the {@code sleuth.db} names the moved segments, in order (the paths
 * the legacy derivation gives); every file of the image reads with its bytes
 * through {@code ItemAccessService}, the reading of the viewers, out of
 * process (the robust image reading is on, and the one
 * {@code SleuthkitServer} the leg starts opens the {@code sleuth.db} of A from
 * disk, so it reads the paths written there); closed and opened again in the
 * same process, the case is not asked and reads the same;</li>
 * <li>{@code newProcess}, headless: in a new JVM the {@code sleuth.db} names
 * the moved segments (both readings), and the case opens without a question
 * and reads;</li>
 * <li>{@code reload}: with the case open, its segments put aside, the
 * near-live reload ({@code reloadSources}) fails and keeps the source, and
 * nothing is asked;</li>
 * <li>then the image of B moves too, renamed, and {@code multicase}, headless:
 * the multicase A+B asks once, for the image of B (a file only), writes it to
 * the {@code sleuth.db} of B, and both cases read their files, in this
 * process (the robust image reading off in a multicase, task T220; no server
 * starts).</li>
 * </ol>
 * The headless legs run with {@code -Djava.awt.headless=true} (through
 * {@code JAVA_TOOL_OPTIONS}, after the options this JVM inherited there) and
 * end with the probe of task T145: no thread of the AWT or JavaFX toolkits
 * alive and no {@code HeadlessException} in the output.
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
class MovedImageCaseTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MovedImageCaseTest.class);

    /** The profile of both processings: the cases and their sleuth.db, without the slow tasks. */
    static final String PROFILE = "fastmode";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    static final String PATHS_LINE = "T209-PATHS ";
    static final String ROWS_LINE = "T209-ROWS ";
    static final String ASKED_LINE = "T209-ASKED ";
    static final String REFUSED_LINE = "T209-REFUSED ";
    static final String READ_LINE = "T209-READ ";
    static final String RELOAD_LINE = "T209-RELOAD ";
    static final String ACL_LINE = "T209-ACL ";
    static final String FLAG_LINE = "T209-FLAG ";
    static final String AWT_LINE = "T209-AWT ";
    static final String FAILED_LINE = "T209-FAILED ";
    static final String DONE_LINE = "T209-DONE";

    /** The log line of the engine when it starts a Sleuthkit server ({@code SleuthkitClient.start}). */
    static final String SERVER_START = "Starting SleuthkitServer ";

    private static final Path USER_IPED_ROOT = Path.of(System.getProperty("user.home"), ".iped", "ipedRoot.txt");

    /**
     * The environment of the headless legs: {@code -Djava.awt.headless=true}
     * after the {@code JAVA_TOOL_OPTIONS} this JVM inherited, and no bytecode
     * cache of Python.
     */
    private static final Map<String, String> HEADLESS = Map.of("JAVA_TOOL_OPTIONS",
            MovedDataSourceCaseTest.withInheritedToolOptions("-Djava.awt.headless=true"),
            ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1");

    private static final String CASE_A = "case-a";
    private static final String CASE_B = "case-b";

    @Test
    void aMovedImageIsAskedForWrittenToTheSleuthDbAndOpenedAgainWithoutAQuestion() throws Exception {
        Path installRoot = ExternalSimilarityParityTest.installRootOrSkip();
        byte[] userIpedRoot = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;
        long start = System.nanoTime();
        Path work = Files.createTempDirectory("iped-rcp-t209-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Map<String, byte[]> filesA = new LinkedHashMap<>();
            filesA.put("docs/alpha.txt", text("ALPHA", 150));
            filesA.put("docs/beta.txt", text("BETA", 30));
            Map<String, byte[]> filesB = Map.of("docs/bravo.txt", text("BRAVO", 45));
            Path evidence = Files.createDirectories(work.resolve("evidence"));
            Path a001 = evidence.resolve("t209-a.001");
            Path a002 = evidence.resolve("t209-a.002");
            int split = writeSplitImage(work.resolve("t209-a.iso"), filesA, a001, a002);
            Path imageB = Iso9660Image.write(evidence.resolve("t209-b.iso"), "T209_BRAVO", filesB);
            Path caseA = work.resolve(CASE_A);
            Path caseB = work.resolve(CASE_B);
            processBoth(installRoot, work, a001, caseA, imageB, caseB);
            long processed = System.nanoTime();
            Map<String, String> expectedA = digests(filesA);
            Map<String, String> expectedB = digests(filesB);
            String originalA = String.join("|", a001.toString(), a002.toString());
            String originalB = imageB.toString();

            // before the move: the Sleuthkit recorded both segments, in order
            Leg segments = leg("segments", Map.of(), caseA, caseB, a001, imageB);
            assertEquals(originalA, segments.paths(ROWS_LINE, "segments", CASE_A),
                    "the Sleuthkit must record both segments of the split image (else the multi-segment leg goes to "
                            + "T058, blocking item 'Amostra E01 (T209)')");
            assertEquals(originalA, segments.paths(PATHS_LINE, "segments", CASE_A));
            assertEquals(originalB, segments.paths(PATHS_LINE, "segments", CASE_B));
            assertEquals(List.of(), segments.lines(ASKED_LINE), segments::output);

            // the segments of A move, renamed, where the engine does not look for them
            Path deeper = Files.createDirectories(work.resolve("relocated").resolve("deeper"));
            Path moved001 = Files.move(a001, deeper.resolve("t209-moved.001"));
            Path moved002 = Files.move(a002, deeper.resolve("t209-moved.002"));
            String relocatedA = String.join("|", moved001.toFile().getAbsolutePath(),
                    moved002.toFile().getAbsolutePath());
            String shownA = a001.toAbsolutePath().normalize().toString();
            String askedA = shownA + " " + IMovedDataSourceResolver.Selection.FILE;

            Leg refusals = leg("refusals", Map.of(), caseA, caseB, moved001, imageB);
            assertEquals(List.of("noResolver EVIDENCE_NOT_FOUND - " + a001 + " RuntimeException",
                    "cancel EVIDENCE_NOT_FOUND CANCELLED " + shownA + " NotRelocated",
                    "segment EVIDENCE_NOT_FOUND SEGMENT_MISSING " + moved002 + " NotRelocated",
                    "readOnly EVIDENCE_NOT_FOUND NOT_RECORDABLE " + shownA + " NotRelocated"),
                    refusals.lines(REFUSED_LINE), refusals::output);
            assertEquals(List.of("cancel " + askedA, "segment " + askedA), refusals.lines(ASKED_LINE),
                    refusals::output);
            assertEquals(List.of("restored"), refusals.lines(ACL_LINE), refusals::output);
            for (String phase : List.of("noResolver", "cancel", "segment", "readOnly")) {
                assertEquals(originalA, refusals.paths(ROWS_LINE, phase, CASE_A), "a refused open writes nothing");
                assertEquals(originalA, refusals.paths(PATHS_LINE, phase, CASE_A), "a refused open writes nothing");
            }

            Leg relocate = leg("relocate", HEADLESS, caseA, caseB, moved001, imageB);
            assertEquals(List.of("open " + askedA), relocate.lines(ASKED_LINE), relocate::output);
            assertEquals(relocatedA, relocate.paths(PATHS_LINE, "open", CASE_A));
            assertEquals(relocatedA, relocate.paths(ROWS_LINE, "open", CASE_A));
            relocate.assertReads("open", CASE_A, expectedA);
            relocate.assertReads("reopen", CASE_A, expectedA);
            // read out of process, by a server that opens the sleuth.db from disk
            String databaseA = caseA.resolve(IPEDSource.SLEUTH_DB).toString();
            assertEquals(List.of("open true", "reopen true"), relocate.lines(FLAG_LINE), relocate::output);
            relocate.assertServers(1, databaseA);
            relocate.assertToolkitFree();

            Leg newProcess = leg("newProcess", HEADLESS, caseA, caseB, moved001, imageB);
            assertEquals(List.of(), newProcess.lines(ASKED_LINE), newProcess::output);
            assertEquals(relocatedA, newProcess.paths(PATHS_LINE, "new", CASE_A));
            assertEquals(relocatedA, newProcess.paths(ROWS_LINE, "new", CASE_A));
            newProcess.assertReads("new", CASE_A, expectedA);
            assertEquals(List.of("new true"), newProcess.lines(FLAG_LINE), newProcess::output);
            newProcess.assertServers(1, databaseA);
            newProcess.assertToolkitFree();

            Leg reload = leg("reload", Map.of(), caseA, caseB, moved001, imageB);
            assertEquals(List.of("false true true"), reload.lines(RELOAD_LINE), reload::output);
            assertEquals(List.of(), reload.lines(ASKED_LINE), reload::output);

            // the image of B moves too
            Path elsewhere = Files.createDirectories(work.resolve("relocated").resolve("elsewhere"));
            Path movedB = Files.move(imageB, elsewhere.resolve("t209-b-moved.iso"));
            Leg multicase = leg("multicase", HEADLESS, caseA, caseB, moved001, movedB);
            assertEquals(List.of("open " + imageB.toAbsolutePath().normalize() + " "
                    + IMovedDataSourceResolver.Selection.FILE), multicase.lines(ASKED_LINE), multicase::output);
            assertEquals(movedB.toFile().getAbsolutePath(), multicase.paths(PATHS_LINE, "open", CASE_B));
            assertEquals(movedB.toFile().getAbsolutePath(), multicase.paths(ROWS_LINE, "open", CASE_B));
            assertEquals(relocatedA, multicase.paths(ROWS_LINE, "open", CASE_A));
            multicase.assertReads("open", CASE_A, expectedA);
            multicase.assertReads("open", CASE_B, expectedB);
            // a multicase reads in this process, from the sleuth.db of each case (T220)
            assertEquals(List.of("open false"), multicase.lines(FLAG_LINE), multicase::output);
            multicase.assertServers(0, "");
            multicase.assertToolkitFree();

            byte[] after = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;
            assertArrayEquals(userIpedRoot, after, USER_IPED_ROOT + " must be untouched");
            // evidence in the surefire report (the test output is kept there)
            System.out.println(String.format(Locale.ROOT,
                    "T209 two ISO-9660 cases processed by %s (profile %s) in %.1f s, legs run in %.1f s; image A in "
                            + "two segments split at %d bytes, recorded as %s; moved and renamed: without a resolver "
                            + "the refusal of before, cancelled, a missing segment and read-only media refused, "
                            + "nothing written; relocated: written as %s, %d files read with their bytes headless "
                            + "with the robust reading, reopened and read in the same and in a new process without a "
                            + "question, the near-live reload not asked; the multicase A+B asked once for B, "
                            + "written as %s",
                    installRoot.getFileName(), PROFILE, (processed - start) / 1e9, (System.nanoTime() - processed) / 1e9,
                    split, originalA, relocatedA, expectedA.size(), movedB.toFile().getAbsolutePath()));
        } finally {
            ExternalSimilarityParityTest.cleanUp(work);
        }
    }

    /**
     * Writes the image of {@code files} and splits it into two segments, the
     * split inside the extent of the largest file on a sector boundary.
     *
     * @return the size of the first segment
     */
    private static int writeSplitImage(Path whole, Map<String, byte[]> files, Path first, Path second)
            throws IOException {
        byte[] image = Files.readAllBytes(Iso9660Image.write(whole, "T209_ALPHA", files));
        Files.delete(whole);
        byte[] largest = files.values().stream().max((a, b) -> Integer.compare(a.length, b.length)).orElseThrow();
        int offset = indexOf(image, largest);
        if (offset < 0 || largest.length < 2 * Iso9660Image.SECTOR) {
            throw new IllegalStateException("the largest file must span two sectors of the image");
        }
        int split = ((offset + largest.length / 2) / Iso9660Image.SECTOR) * Iso9660Image.SECTOR;
        Files.write(first, Arrays.copyOfRange(image, 0, split));
        Files.write(second, Arrays.copyOfRange(image, split, image.length));
        return split;
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer: for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static byte[] text(String word, int lines) {
        StringBuilder content = new StringBuilder();
        for (int i = 1; i <= lines; i++) {
            content.append(String.format(Locale.ROOT, "%s line %03d of a file of a moved Sleuthkit image (task T209)\r\n",
                    word, i));
        }
        return content.toString().getBytes(StandardCharsets.US_ASCII);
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

    /** Processes both images at once, each in a case of its own, and checks that each case has its sleuth.db. */
    private static void processBoth(Path installRoot, Path work, Path imageA, Path caseA, Path imageB, Path caseB)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ProcessingRun> runA = executor.submit(() -> process(installRoot, imageA, caseA, work, "a"));
            Future<ProcessingRun> runB = executor.submit(() -> process(installRoot, imageB, caseB, work, "b"));
            for (Future<ProcessingRun> future : List.of(runA, runB)) {
                ProcessingRun run = get(future);
                if (!run.succeeded()) {
                    fail(run.failureReport());
                }
                LOGGER.info("[{}] processed in {} s", run.label, run.elapsed.toMillis() / 1000.0);
            }
            for (Path caseDir : List.of(caseA, caseB)) {
                assertTrue(Files.isRegularFile(caseDir.resolve(IPEDSource.SLEUTH_DB)),
                        () -> "the processing must create " + caseDir.resolve(IPEDSource.SLEUTH_DB));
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
    private static ProcessingRun process(Path installRoot, Path image, Path caseDir, Path work, String label)
            throws IOException, InterruptedException {
        Path tempDir = Files.createDirectories(work.resolve("tmp-" + label));
        Path home = Files.createDirectories(work.resolve("home-" + label));
        Path processingLog = work.resolve("processing-" + label + ".log");
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        Path java = Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
        List<String> command = List.of(java.toString(), "-splash:" + work.resolve("no-splash.png"),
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
        return ProcessingRun.run("t209-" + label, builder, work.resolve("console-" + label + ".log"), processingLog,
                timeout);
    }

    private static Leg leg(String name, Map<String, String> environment, Path caseA, Path caseB, Path movedA,
            Path movedB) throws Exception {
        Map<String, String> env = environment.isEmpty() ? Map.of(ExternalSimilarityParityTest.NO_BYTECODE_ENV, "1")
                : environment;
        Leg leg = new Leg(name, environment == HEADLESS, ChildJvm.run(Child.class, CHILD_TIMEOUT, env, name,
                caseA.toString(), caseB.toString(), movedA.toString(), movedB.toString()));
        LOGGER.info("T209 leg {} done", name);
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

        /**
         * The paths of the only image of {@code caseName} printed in
         * {@code phase} by a {@value #PATHS_LINE} or {@value #ROWS_LINE} line
         * ({@code <phase> <case> <image id> <path>|<path>...}).
         */
        String paths(String prefix, String phase, String caseName) {
            List<String> found = lines(prefix).stream().map(line -> line.split(" ", 4))
                    .filter(fields -> fields.length == 4 && fields[0].equals(phase) && fields[1].equals(caseName))
                    .map(fields -> fields[3]).toList();
            assertEquals(1, found.size(), () -> name + ": one image of " + caseName + " in phase '" + phase + "' ("
                    + prefix.strip() + ")\n" + output());
            return found.get(0);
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

        /** {@code count} servers started, each on {@code database} (the log line names its sleuth.db). */
        void assertServers(int count, String database) {
            List<String> starts = lines.stream().filter(line -> line.contains(SERVER_START) && line.contains(": ["))
                    .toList();
            assertEquals(count, starts.size(), () -> name + ": Sleuthkit servers started\n" + output());
            for (String start : starts) {
                assertTrue(start.contains(database), () -> name + ": a server on " + database + ": " + start);
            }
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
     * Entry point of the child JVM of a leg:
     * {@code <leg> <case A> <case B> <first moved segment of A> <image of B>}
     * with the legs {@code segments}, {@code refusals}, {@code relocate},
     * {@code newProcess}, {@code reload} and {@code multicase}. Prints the
     * lines of the leg and {@value #DONE_LINE}; on a failure it prints the
     * failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            Configurator.setLevel(Map.of(CaseSessionService.class.getPackageName(), Level.INFO,
                    SleuthkitClient.class.getName(), Level.INFO));
            int status = 0;
            CaseSessionService manager = new CaseSessionService();
            try {
                Path caseA = Path.of(args[1]);
                Path caseB = Path.of(args[2]);
                Path movedA = Path.of(args[3]);
                Path movedB = Path.of(args[4]);
                switch (args[0]) {
                    case "segments" -> {
                        manager.setMovedDataSourceResolver(answering(out, "segments"));
                        manager.open(List.of(caseA, caseB));
                        printPaths(out, "segments", caseA);
                        printPaths(out, "segments", caseB);
                    }
                    case "refusals" -> refusals(out, manager, caseA, movedA);
                    case "relocate" -> {
                        manager.setMovedDataSourceResolver(answering(out, "open", movedA));
                        manager.open(List.of(caseA));
                        printPaths(out, "open", caseA);
                        readSession(out, manager, "open");
                        manager.close();
                        // opened again in the same process: the new paths are found, nothing is asked
                        manager.setMovedDataSourceResolver(answering(out, "reopen"));
                        manager.open(List.of(caseA));
                        readSession(out, manager, "reopen");
                    }
                    case "newProcess" -> {
                        manager.setMovedDataSourceResolver(answering(out, "new"));
                        manager.open(List.of(caseA));
                        printPaths(out, "new", caseA);
                        readSession(out, manager, "new");
                    }
                    case "reload" -> reload(out, manager, caseA, movedA);
                    case "multicase" -> {
                        manager.setMovedDataSourceResolver(answering(out, "open", movedB));
                        manager.open(List.of(caseA, caseB));
                        printPaths(out, "open", caseA);
                        printPaths(out, "open", caseB);
                        readSession(out, manager, "open");
                    }
                    default -> throw new IllegalArgumentException("unknown leg " + args[0]);
                }
                probe(out, args[0]);
                out.println(DONE_LINE);
            } catch (Throwable e) {
                LOGGER.error("T209 leg {} failed", args.length > 0 ? args[0] : "?", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                manager.close();
                SleuthkitClient.shutDownServers();
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }

        /**
         * The refusals: no resolver, the question cancelled, a missing segment
         * and read-only media, with the paths of the sleuth.db after each.
         */
        private static void refusals(PrintStream out, CaseSessionService manager, Path caseA, Path movedA)
                throws Exception {
            refuse(out, manager, "noResolver", null, caseA);
            printPaths(out, "noResolver", caseA);
            refuse(out, manager, "cancel", answering(out, "cancel"), caseA);
            printPaths(out, "cancel", caseA);

            Path second = movedA.resolveSibling(segmentName(movedA, ".002"));
            Path aside = second.resolveSibling(second.getFileName() + ".aside");
            Files.move(second, aside);
            try {
                refuse(out, manager, "segment", answering(out, "segment", movedA), caseA);
            } finally {
                Files.move(aside, second);
            }
            printPaths(out, "segment", caseA);

            AclFileAttributeView view = Files.getFileAttributeView(caseA, AclFileAttributeView.class);
            List<AclEntry> before = view == null ? null : view.getAcl();
            try (ReadOnlyFolder denied = ReadOnlyFolder.deny(caseA)) {
                if (!denied.refusesNewFiles()) {
                    throw new IllegalStateException("the denied case folder accepts new files: " + caseA);
                }
                refuse(out, manager, "readOnly", answering(out, "readOnly", movedA), caseA);
            }
            List<AclEntry> after = view == null ? null : view.getAcl();
            out.println(ACL_LINE + (Objects.equals(before, after) ? "restored" : "changed " + before + " -> " + after));
            printPaths(out, "readOnly", caseA);
        }

        private static String segmentName(Path segment, String extension) {
            String name = segment.getFileName().toString();
            return name.substring(0, name.lastIndexOf('.')) + extension;
        }

        private static void refuse(PrintStream out, CaseSessionService manager, String phase,
                IMovedDataSourceResolver resolver, Path caseDir) {
            manager.setMovedDataSourceResolver(resolver);
            try {
                manager.open(List.of(caseDir));
                throw new AssertionError(phase + ": the case opened");
            } catch (CaseOpenException e) {
                String why = e.getCause() instanceof MovedDataSources.NotRelocated moved ? moved.why().name() : "-";
                String cause = e.getCause() == null ? "-" : e.getCause().getClass().getSimpleName();
                out.println(REFUSED_LINE + phase + " " + e.getReason() + " " + why + " " + e.getPath() + " " + cause);
            } finally {
                manager.unsetMovedDataSourceResolver(resolver);
            }
            if (manager.isOpen()) {
                throw new AssertionError(phase + ": the session stayed open");
            }
        }

        /** The near-live reload with the segments put aside: it fails, keeps the source and asks nothing. */
        private static void reload(PrintStream out, CaseSessionService manager, Path caseA, Path movedA)
                throws Exception {
            manager.setMovedDataSourceResolver(answering(out, "reload"));
            manager.open(List.of(caseA));
            IPEDMultiSource before = manager.getSession().getSource();
            Path folder = movedA.getParent();
            Path away = folder.resolveSibling(folder.getFileName() + "-away");
            Files.move(folder, away);
            boolean swapped;
            try {
                swapped = manager.reloadSources();
            } finally {
                Files.move(away, folder);
            }
            out.println(RELOAD_LINE + swapped + " " + manager.isOpen() + " "
                    + (manager.isOpen() && manager.getSession().getSource() == before));
        }

        /**
         * A resolver that prints each question and gives {@code answers} in
         * order ({@code null}: cancel; none left: cancel).
         */
        private static IMovedDataSourceResolver answering(PrintStream out, String phase, Path... answers) {
            List<Path> left = new ArrayList<>(Arrays.asList(answers));
            return (missing, selection) -> {
                out.println(ASKED_LINE + phase + " " + missing + " " + selection);
                return left.isEmpty() ? null : left.remove(0);
            };
        }

        /**
         * The paths of each image of the sleuth.db of a case: the
         * {@code getImagePaths} of the {@code SleuthkitCase} of the engine
         * cache, and the rows of {@code tsk_image_names} read by SQLite,
         * ordered by their sequence (what is on disk, without the paths the
         * Sleuthkit may keep in memory only).
         */
        private static void printPaths(PrintStream out, String phase, Path caseDir) throws Exception {
            Path database = caseDir.resolve(IPEDSource.SLEUTH_DB);
            SleuthkitCase sleuthCase = SleuthkitInputStreamFactory.openSleuthkitCase(database);
            for (Map.Entry<Long, List<String>> image : sleuthCase.getImagePaths().entrySet()) {
                out.println(PATHS_LINE + phase + " " + caseDir.getFileName() + " " + image.getKey() + " "
                        + String.join("|", image.getValue()));
            }
            Map<Long, List<String>> rows = new LinkedHashMap<>();
            SQLiteConfig config = new SQLiteConfig();
            config.setReadOnly(true);
            try (Connection connection = config.createConnection("jdbc:sqlite:" + database.toAbsolutePath());
                    Statement statement = connection.createStatement();
                    ResultSet result = statement
                            .executeQuery("SELECT obj_id, name FROM tsk_image_names ORDER BY obj_id, sequence")) {
                while (result.next()) {
                    rows.computeIfAbsent(result.getLong(1), id -> new ArrayList<>()).add(result.getString(2));
                }
            } catch (SQLException e) {
                throw new IOException("cannot read the image names of " + database, e);
            }
            rows.forEach((id, names) -> out.println(ROWS_LINE + phase + " " + caseDir.getFileName() + " " + id + " "
                    + String.join("|", names)));
        }

        /** Reads every file of the images of the open session, as the viewers read them. */
        private static void readSession(PrintStream out, CaseSessionService manager, String phase)
                throws IOException, NoSuchAlgorithmException {
            FileSystemConfig config = ConfigurationManager.get().findObject(FileSystemConfig.class);
            out.println(FLAG_LINE + phase + " " + config.isRobustImageReading());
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

        /** The item {@code id} of {@code atomic} when it is one of the text files of the images, else null. */
        private static IItem file(IPEDSource atomic, int id) {
            IItem item;
            try {
                item = atomic.getItemByID(id);
            } catch (RuntimeException e) {
                return null;
            }
            String path = item == null || item.getPath() == null ? "" : item.getPath().replace('\\', '/');
            String lower = path.toLowerCase(Locale.ROOT);
            return lower.contains("/docs/") && lower.endsWith(".txt") && !item.isDir() ? item : null;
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
            String path = item.getPath().replace('\\', '/');
            String inImage = path.substring(path.toLowerCase(Locale.ROOT).indexOf("/docs/") + 1);
            out.println(READ_LINE + phase + " " + atomic.getCaseDir().getName() + " " + inImage + " " + length + " "
                    + HexFormat.of().withUpperCase().formatHex(md5.digest()));
        }

        /** The probe of task T145: the headless flag and the live threads of the AWT and JavaFX toolkits. */
        private static void probe(PrintStream out, String leg) {
            String threads = Thread.getAllStackTraces().keySet().stream().map(Thread::getName)
                    .filter(name -> MovedDataSourceCaseTest.TOOLKIT_THREADS.stream().anyMatch(name::startsWith))
                    .sorted().collect(Collectors.joining(","));
            out.println(AWT_LINE + leg + " headless=" + Boolean.getBoolean("java.awt.headless") + " threads="
                    + (threads.isEmpty() ? "-" : threads));
        }
    }
}
