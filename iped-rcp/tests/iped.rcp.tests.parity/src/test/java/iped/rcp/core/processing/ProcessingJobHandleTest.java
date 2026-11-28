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
 * before the case can be opened. The handle is exercised with a real, short
 * {@code java -version} subprocess (no IPED install needed).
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

    @Test
    void processingLogFindsTheRunLogInTheInstallLogFolder(@TempDir Path tmp) throws Exception {
        Path root = Files.createDirectories(tmp.resolve("iped-root"));
        String previous = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        try {
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, root.toString());
            ProcessingJobHandle handle = new ProcessingJobHandle(tmp, tmp.resolve("iped"),
                    List.of("java", "-jar", "iped.jar"), startJava("-version"));
            handle.onExit().get(60, TimeUnit.SECONDS);
            Path log = Files.createDirectories(root.resolve("log")).resolve("IPED-2026-11-28-10-00-00.log");
            Files.write(log, "Processing Error".getBytes(StandardCharsets.UTF_8));

            assertEquals(log, new ProcessingLaunchService().processingLog(handle));
        } finally {
            if (previous == null) {
                System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            } else {
                System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, previous);
            }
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
