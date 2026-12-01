package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.processing.ProcessingLaunchService;

/**
 * Export timing of the RCP against the Swing UI (task T115, parity inventory
 * EX-06, SC-002): the same fixed, versioned set of items
 * ({@link ExportFixture}: {@value ExportFixture#SMALL_FILES} small files and
 * {@value ExportFixture#LARGE_FILES} of 300 MiB) is processed into a case and
 * exported by both UIs, alternately, each run in a fresh JVM
 * ({@link ExportTimingChild}); every export must hold the bytes of the items
 * (MD5 of each file against the generated set) and their modification dates,
 * and the median of the RCP runs may take at most 110% of the median of the
 * Swing runs (the limit of SC-002, same machine). The numbers go to the test
 * report; the measurement of the gate is task T056 ({@code perf-report.md}).
 *
 * <h2>Opt-in</h2>
 * Needs {@code -Diped.install.dir} (a processing release, to create the case)
 * and {@code -Diped.rcp.test.export.timing=true}, and a display for the Swing
 * runs (without one only the RCP bytes are checked). Run it alone with:
 *
 * <pre>
 * mvn -B -f iped-rcp/pom.xml clean verify -Diped.install.dir=&lt;release&gt; \
 *     -Diped.rcp.test.export.timing=true \
 *     -Dtest=ItemExportTimingTest -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * Cost: about 0.9 GB of generated evidence, a case folder with a copy of the
 * release (about 1.3 GB) and one export of 0.9 GB at a time, in a temporary
 * work folder ({@code -Diped.test.keep=true} keeps it); a fastmode processing
 * and {@value #WARMUP_RUNS} + {@value #RUNS} exports per UI.
 */
class ItemExportTimingTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ItemExportTimingTest.class);

    static final String TIMING_PROP = "iped.rcp.test.export.timing";

    /** Fastest built-in profile: no hashing, signature detection, parsing or carving. */
    private static final String PROFILE = "fastmode";

    /** SC-002: the RCP may take at most 110% of the time of the Swing UI. */
    private static final double MAX_RATIO = 1.10;

    private static final int WARMUP_RUNS = 1;
    private static final int RUNS = 3;
    private static final long CHILD_TIMEOUT_MINUTES = 15;

    @Test
    void theRcpExportKeepsTheBytesAndTakesAtMost110PercentOfTheSwingExport() throws Exception {
        Path installRoot = installRootOrSkip();
        assumeTrue(Boolean.getBoolean(TIMING_PROP), "-D" + TIMING_PROP + "=true not set, skipping the export timing");

        Path work = Files.createTempDirectory("iped-t115-").toRealPath();
        try (CaseCreationEquivalenceTest.PycacheGuard pycache = CaseCreationEquivalenceTest.PycacheGuard
                .snapshot(installRoot);
                CaseCreationEquivalenceTest.IpedRootFileGuard ipedRoot = CaseCreationEquivalenceTest.IpedRootFileGuard
                        .snapshot(installRoot)) {
            Path evidence = work.resolve("evidence");
            Map<String, String> fixture = ExportFixture.create(evidence);
            long fixtureBytes = ExportFixture.totalBytes(evidence, fixture);
            Map<String, String> nameByMd5 = new HashMap<>();
            fixture.forEach((name, md5) -> nameByMd5.put(md5, name));
            assertEquals(fixture.size(), nameByMd5.size(), "the generated files must have distinct contents");

            Path caseDir = work.resolve("case");
            ProcessingRun processing = process(installRoot, evidence, caseDir, work);
            if (!processing.succeeded()) {
                fail(processing.failureReport());
            }

            List<Long> rcp = new ArrayList<>();
            List<Long> legacy = new ArrayList<>();
            boolean headless = false;
            for (int run = 0; run < WARMUP_RUNS + RUNS; run++) {
                boolean measured = run >= WARMUP_RUNS;
                Long rcpNanos = exportOnce("rcp", caseDir, work.resolve("export-rcp-" + run), evidence, nameByMd5);
                if (measured) {
                    rcp.add(rcpNanos);
                }
                Long legacyNanos = headless ? null
                        : exportOnce("legacy", caseDir, work.resolve("export-legacy-" + run), evidence, nameByMd5);
                headless = legacyNanos == null;
                if (measured && !headless) {
                    legacy.add(legacyNanos);
                }
            }

            long rcpMedian = median(rcp);
            String report = String.format(Locale.ROOT,
                    "T115 export timing (fixture v%d: %d files, %.1f MiB; %d warm-up + %d runs per UI): RCP %s ms",
                    ExportFixture.VERSION, fixture.size(), fixtureBytes / 1048576.0, WARMUP_RUNS, RUNS, millis(rcp));
            if (headless) {
                // evidence in the surefire report (the test output is kept there)
                System.out.println(report + "; Swing not measured (no display)");
                assumeTrue(false, "no display: the legacy export needs the App JFrame; RCP bytes checked");
            }
            long legacyMedian = median(legacy);
            double ratio = (double) rcpMedian / legacyMedian;
            System.out.println(report + String.format(Locale.ROOT, ", Swing %s ms; medians RCP %.0f ms, Swing %.0f ms, "
                    + "RCP/Swing %.3f (limit %.2f)", millis(legacy), rcpMedian / 1e6, legacyMedian / 1e6, ratio,
                    MAX_RATIO));
            assertTrue(ratio <= MAX_RATIO, String.format(Locale.ROOT,
                    "the RCP export took %.1f%% of the Swing export (median of %d runs), above the %.0f%% of SC-002",
                    ratio * 100, RUNS, MAX_RATIO * 100));
        } finally {
            cleanUp(work);
        }
    }

    /** Processes the evidence with the release, as the CLI user would (see CaseCreationEquivalenceTest). */
    private static ProcessingRun process(Path installRoot, Path evidence, Path caseDir, Path work)
            throws IOException, InterruptedException {
        Path tempDir = Files.createDirectories(work.resolve("tmp"));
        Path processingLog = work.resolve("processing.log");
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        Path java = Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
        List<String> command = List.of(java.toString(), "-splash:" + work.resolve("no-splash.png"),
                "-Djava.io.tmpdir=" + tempDir, "-Djava.security.manager=allow", "-jar",
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o", caseDir.toString(),
                "-profile", PROFILE, "-log", processingLog.toString(), "--nogui");
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile());
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) {
            builder.environment().put(variable, tempDir.toString());
        }
        return ProcessingRun.run("t115", builder, work.resolve("console.log"), processingLog,
                Duration.ofMinutes(CaseCreationEquivalenceTest.DEFAULT_TIMEOUT_MINUTES));
    }

    /**
     * Exports the case once in a child JVM, checks the exported files against
     * the generated set and deletes them.
     *
     * @return the export time in nanoseconds, or null when the legacy run has
     *         no display
     */
    private static Long exportOnce(String mode, Path caseDir, Path target, Path evidence,
            Map<String, String> nameByMd5) throws Exception {
        List<String> lines = runChild(mode, caseDir.toString(), target.toString());
        if (lines.contains("HEADLESS")) {
            return null;
        }
        assertTrue(lines.contains("EXPORT_OK"), mode + " export did not finish: " + lines);
        assertEquals(String.valueOf(nameByMd5.size()), value(lines, "ITEMS"),
                "the case must hold one file item per generated file");
        long nanos = Long.parseLong(value(lines, "ELAPSED_NANOS"));
        try {
            checkExport(mode, target, evidence, nameByMd5);
        } finally {
            CaseCreationEquivalenceTest.deleteRecursively(target);
        }
        LOGGER.info("{} export: {} ms", mode, nanos / 1_000_000);
        return nanos;
    }

    /**
     * Every generated file exported exactly once with its bytes (MD5) and its
     * modification date; the folder layout and the names are not compared
     * here (export layout parity is task T152).
     */
    private static void checkExport(String mode, Path target, Path evidence, Map<String, String> nameByMd5)
            throws IOException {
        Map<String, Path> exportedByMd5 = new HashMap<>();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(target)) {
            files = walk.filter(Files::isRegularFile).toList();
        }
        for (Path file : files) {
            String md5 = md5(file);
            String name = nameByMd5.get(md5);
            assertTrue(name != null, mode + " exported " + file + " whose bytes match no generated file");
            Path previous = exportedByMd5.put(md5, file);
            assertTrue(previous == null, mode + " exported " + name + " twice: " + previous + " and " + file);
            long expected = Files.getLastModifiedTime(evidence.resolve(name)).toMillis();
            long actual = Files.getLastModifiedTime(file).toMillis();
            assertTrue(Math.abs(actual - expected) < 2_000,
                    mode + " exported " + file + " with modification time " + actual + ", expected " + expected);
        }
        assertEquals(nameByMd5.size(), exportedByMd5.size(), mode + " must export every generated file");
    }

    private static String md5(Path file) throws IOException {
        MessageDigest md5 = ExportFixture.md5();
        byte[] buffer = new byte[1 << 20];
        try (InputStream in = Files.newInputStream(file)) {
            for (int read; (read = in.read(buffer)) >= 0;) {
                md5.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(md5.digest());
    }

    private static String value(List<String> lines, String tag) {
        for (String line : lines) {
            if (line.startsWith(tag + "|")) {
                return line.substring(tag.length() + 1);
            }
        }
        throw new AssertionError("no " + tag + " record in the child output: " + lines);
    }

    private static long median(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    private static String millis(List<Long> nanos) {
        return nanos.stream().map(n -> String.valueOf(n / 1_000_000)).toList().toString();
    }

    /** Launches {@link ExportTimingChild} in a plain JVM with this JVM's classpath and returns its output. */
    private static List<String> runChild(String... args) throws Exception {
        String javaBin = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java")
                .toString();
        List<String> cmd = new ArrayList<>(List.of(javaBin, "-Xmx2g",
                "-Djava.security.manager=allow",
                "-Dfile.encoding=UTF-8",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.math=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
                ExportTimingChild.class.getName()));
        cmd.addAll(List.of(args));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        // surefire classpaths overflow the Windows command line (error=206);
        // the CLASSPATH environment variable has no such limit
        pb.environment().put("CLASSPATH", System.getProperty("java.class.path"));
        pb.redirectErrorStream(true);
        Process process = pb.start();
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    lines.add(line);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, "T115 child output");
        reader.setDaemon(true);
        reader.start();
        if (!process.waitFor(CHILD_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            throw new AssertionError("child JVM did not end in " + CHILD_TIMEOUT_MINUTES + " min: " + lines);
        }
        reader.join(TimeUnit.SECONDS.toMillis(30));
        int exit = process.exitValue();
        assertEquals(0, exit, "child JVM failed (exit " + exit + "): " + String.join("\n", lines));
        return new ArrayList<>(lines);
    }

    private static Path installRootOrSkip() {
        String value = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        assumeTrue(value != null && !value.isBlank(),
                "-D" + ProcessingLaunchService.INSTALL_DIR_PROP + " not set, skipping the export timing");
        Path root = Path.of(value.trim()).toAbsolutePath().normalize();
        assumeTrue(Files.isRegularFile(root.resolve("iped.jar")), "no iped.jar in " + root + ", skipping");
        return root;
    }

    private static void cleanUp(Path work) {
        String keep = System.getProperty(CaseCreationEquivalenceTest.KEEP_PROP);
        if (keep != null && !keep.isBlank() && !"false".equalsIgnoreCase(keep.trim())) {
            LOGGER.info("Kept the work folder {} ({}={})", work, CaseCreationEquivalenceTest.KEEP_PROP, keep);
            return;
        }
        try {
            CaseCreationEquivalenceTest.deleteRecursively(work);
        } catch (IOException e) {
            LOGGER.warn("Could not delete the work folder {}: {}", work, e.toString());
        }
    }
}
