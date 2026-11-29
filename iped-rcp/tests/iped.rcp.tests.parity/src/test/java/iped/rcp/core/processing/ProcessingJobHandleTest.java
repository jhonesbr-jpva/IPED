package iped.rcp.core.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T015 (US1, FR-011) — what the near-live open offer observes of a launched
 * job: {@link ProcessingJobHandle} state and exit code derived from the
 * subprocess (never a stale RUNNING once it exited), and the best-effort
 * processing-log lookup used to point the user to the log when the run ends
 * before the case can be opened: in the log folder of the installation the
 * job was launched from, then in the temporary folder of the processing JVM
 * (T032). The handle is exercised with real, short {@code java} subprocesses
 * (no IPED install needed).
 */
class ProcessingJobHandleTest {

    private static Process startJava(String... args) throws IOException {
        String exe = System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java";
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", exe).toString());
        command.addAll(List.of(args));
        return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    @Test
    void successfulRunReportsSucceededAndExitCodeZero(@TempDir Path tmp) throws Exception {
        Instant before = Instant.now();
        ProcessingJobHandle handle = new ProcessingJobHandle(tmp, tmp.resolve("iped"), List.of("java", "-version"),
                startJava("-version"));

        assertEquals(ProcessingJobHandle.State.SUCCEEDED, handle.onExit().get(60, TimeUnit.SECONDS));
        assertEquals(ProcessingJobHandle.State.SUCCEEDED, handle.state());
        assertEquals(OptionalInt.of(0), handle.exitCode());
        assertFalse(handle.isAlive());
        assertFalse(handle.startedAt().isBefore(before.minusSeconds(1)));
        assertEquals(tmp, handle.outputDir());
    }

    @Test
    void failedRunReportsFailedAndItsExitCode(@TempDir Path tmp) throws Exception {
        ProcessingJobHandle handle = new ProcessingJobHandle(tmp, tmp.resolve("iped"), List.of("java", "-XX:..."),
                startJava("-XX:+ThisOptionDoesNotExistInAnyJvm"));

        assertEquals(ProcessingJobHandle.State.FAILED, handle.onExit().get(60, TimeUnit.SECONDS));
        assertEquals(ProcessingJobHandle.State.FAILED, handle.state());
        assertTrue(handle.exitCode().isPresent());
        assertNotEquals(0, handle.exitCode().getAsInt());
    }

    @Test
    void newServiceHasNoRunningJobs() {
        assertTrue(new ProcessingLaunchService().runningJobs().isEmpty());
    }

    @Test
    void processingLogPrefersTheExplicitLogFile(@TempDir Path tmp) throws Exception {
        Path logFile = tmp.resolve("custom.log");
        ProcessingJobHandle handle = new ProcessingJobHandle(tmp, tmp.resolve("iped"),
                List.of("java", "-jar", "iped.jar", "-d", "ev", "-log", logFile.toString()), startJava("-version"));
        handle.onExit().get(60, TimeUnit.SECONDS);

        assertEquals(logFile, new ProcessingLaunchService().processingLog(handle));
    }

    /**
     * The log is looked for in the installation the job was launched from,
     * not in whatever a new lookup finds by then (V7: another processing run
     * may have recorded another installation in the meantime).
     */
    @Test
    void processingLogFindsTheRunLogInTheInstallLogFolder(@TempDir Path tmp) throws Exception {
        Path root = Files.createDirectories(tmp.resolve("iped-root"));
        Path other = Files.createDirectories(tmp.resolve("other-root"));
        Path emptyTemp = Files.createDirectories(tmp.resolve("empty-temp"));
        String previous = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        String previousBase = System.getProperty("java.io.basetmpdir");
        try {
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, other.toString());
            // the temporary-folder fallback must not find a log of another run
            System.setProperty("java.io.basetmpdir", emptyTemp.toString());
            ProcessingJobHandle handle = new ProcessingJobHandle(tmp, tmp.resolve("iped"),
                    List.of("java", "-jar", root.resolve("iped.jar").toString()), startJava("-version"), root);
            handle.onExit().get(60, TimeUnit.SECONDS);
            Path log = Files.createDirectories(root.resolve("log")).resolve("IPED-2026-11-28-10-00-00.log");
            Files.write(log, "Processing Error".getBytes(StandardCharsets.UTF_8));
            Path foreign = Files.createDirectories(other.resolve("log")).resolve("IPED-2026-11-28-10-00-05.log");
            Files.write(foreign, "another run".getBytes(StandardCharsets.UTF_8));

            assertEquals(root, handle.installRoot());
            assertEquals(log, new ProcessingLaunchService().processingLog(handle));

            Path gone = tmp.resolve("gone");
            ProcessingJobHandle noLog = new ProcessingJobHandle(tmp, tmp.resolve("iped"), List.of("java"),
                    startJava("-version"), gone);
            noLog.onExit().get(60, TimeUnit.SECONDS);
            assertEquals(gone.resolve("log"), new ProcessingLaunchService().processingLog(noLog),
                    "without a log of the run, the log folder of the job's own install is named");
        } finally {
            restore(ProcessingLaunchService.INSTALL_DIR_PROP, previous);
            restore("java.io.basetmpdir", previousBase);
        }
    }

    /**
     * U15: when {@code <root>/log} cannot be written, the processing JVM logs
     * to its temporary folder, the JVM default Bootstrap forwards. Once a case
     * is open, this UI's {@code java.io.tmpdir} is an {@code iped-temp<n>}
     * subfolder ({@code LocalConfig}), which the processing JVM never uses; the
     * original folder is kept in {@code java.io.basetmpdir}.
     */
    @Test
    void processingLogFallsBackToTheTemporaryFolderOfTheProcessingJvm(@TempDir Path tmp) throws Exception {
        Path root = Files.createDirectories(tmp.resolve("read-only-install"));
        Path osTemp = Files.createDirectories(tmp.resolve("os-temp"));
        Path uiTemp = Files.createDirectories(osTemp.resolve("iped-temp123"));
        String previousTmp = System.getProperty("java.io.tmpdir");
        String previousBase = System.getProperty("java.io.basetmpdir");
        try {
            System.setProperty("java.io.basetmpdir", osTemp.toString());
            System.setProperty("java.io.tmpdir", uiTemp.toString());
            ProcessingJobHandle handle = new ProcessingJobHandle(tmp, tmp.resolve("iped"), List.of("java"),
                    startJava("-version"), root);
            handle.onExit().get(60, TimeUnit.SECONDS);
            Files.write(uiTemp.resolve("IPED-2026-11-28-10-00-09.log"), new byte[] { 1 });
            Path log = Files.write(osTemp.resolve("IPED-2026-11-28-10-00-00.log"), new byte[] { 1 });

            assertEquals(osTemp, ProcessingLaunchService.processingTempDir());
            assertEquals(log, new ProcessingLaunchService().processingLog(handle),
                    "the log must be looked for where the processing JVM writes it");

            System.clearProperty("java.io.basetmpdir");
            assertEquals(uiTemp, ProcessingLaunchService.processingTempDir(),
                    "no case opened in this UI yet: java.io.tmpdir is still the original folder");
        } finally {
            restore("java.io.tmpdir", previousTmp);
            restore("java.io.basetmpdir", previousBase);
        }
    }

    @Test
    void processTreeListsTheJobProcessesStillRunning(@TempDir Path tmp) throws Exception {
        Path sleeper = Files.writeString(tmp.resolve("Sleeper.java"),
                "class Sleeper { public static void main(String[] a) throws Exception { Thread.sleep(120_000); } }",
                StandardCharsets.UTF_8);
        Process process = startJava(sleeper.toString());
        ProcessingJobHandle handle = new ProcessingJobHandle(tmp, tmp.resolve("iped"), List.of("java"), process,
                tmp);
        try {
            List<ProcessHandle> tree = handle.processTree();
            assertFalse(tree.isEmpty());
            assertEquals(process.pid(), tree.get(0).pid(), "the launched process comes first");
        } finally {
            handle.cancel();
            handle.onExit().get(60, TimeUnit.SECONDS);
        }
        assertTrue(handle.processTree().isEmpty(), "nothing is left once the job exited");
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }

    @Test
    void newestLogSinceIgnoresOlderAndForeignFiles(@TempDir Path tmp) throws IOException {
        Path old = Files.write(tmp.resolve("IPED-2020-01-01-00-00-00.log"), new byte[] { 1 });
        Files.setLastModifiedTime(old, FileTime.from(Instant.now().minus(Duration.ofHours(1))));
        Files.write(tmp.resolve("other.log"), new byte[] { 1 });
        Instant since = Instant.now();

        assertEquals(Optional.empty(), ProcessingLaunchService.newestLogSince(tmp, since),
                "a log older than the launch belongs to another run");

        Path fresh = Files.write(tmp.resolve("IPED-2026-11-28-10-00-00.log"), new byte[] { 1 });
        assertEquals(Optional.of(fresh), ProcessingLaunchService.newestLogSince(tmp, since));
        assertEquals(Optional.empty(), ProcessingLaunchService.newestLogSince(tmp.resolve("missing"), since));
    }
}
