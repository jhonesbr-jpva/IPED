package iped.rcp.tests.parity;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One out-of-process IPED processing of the case-creation equivalence test
 * (feature 005, T012). Starts a prepared {@link ProcessBuilder}, writes its
 * stdout and stderr to a console log file, enforces a timeout and, before
 * returning, makes sure the whole process tree is gone (Bootstrap, the forked
 * processing JVM and its helper processes), so nothing keeps the case or temp
 * folders locked.
 */
final class ProcessingRun {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProcessingRun.class);

    private static final long POLL_SECONDS = 2;
    private static final Duration DESCENDANT_EXIT_GRACE = Duration.ofSeconds(30);
    private static final int TAIL_LINES = 40;

    final String label;
    final List<String> command;
    final boolean timedOut;
    /** Exit code of Bootstrap (it returns the processing JVM's code); -1 when timed out. */
    final int exitCode;
    final Duration elapsed;
    final Path consoleLog;
    final Path processingLog;

    private ProcessingRun(String label, List<String> command, boolean timedOut, int exitCode, Duration elapsed,
            Path consoleLog, Path processingLog) {
        this.label = label;
        this.command = command;
        this.timedOut = timedOut;
        this.exitCode = exitCode;
        this.elapsed = elapsed;
        this.consoleLog = consoleLog;
        this.processingLog = processingLog;
    }

    /**
     * Runs {@code builder} to completion (or until {@code timeout}).
     *
     * @param consoleLog    file receiving stdout and stderr of the process
     * @param processingLog the IPED log file the command points {@code -log} to
     *                      (only read for failure reports)
     */
    static ProcessingRun run(String label, ProcessBuilder builder, Path consoleLog, Path processingLog,
            Duration timeout) throws IOException, InterruptedException {
        List<String> command = List.copyOf(builder.command());
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.to(consoleLog.toFile()));
        LOGGER.info("[{}] starting in {}: {}", label, builder.directory(), String.join(" ", command));

        long start = System.nanoTime();
        long deadline = start + timeout.toNanos();
        Process process = builder.start();
        Set<ProcessHandle> tree = new LinkedHashSet<>();
        boolean exited = false;
        try {
            while (!(exited = process.waitFor(POLL_SECONDS, TimeUnit.SECONDS)) && System.nanoTime() - deadline < 0) {
                // remember the forked processing JVM and its helpers while they are reachable
                process.descendants().forEach(tree::add);
            }
        } finally {
            if (!exited) {
                LOGGER.warn("[{}] did not finish in {}; killing the process tree", label, timeout);
                process.descendants().forEach(tree::add);
                // the parent first, so Bootstrap cannot fork a child after the snapshot
                process.destroyForcibly();
                process.waitFor(30, TimeUnit.SECONDS);
                process.descendants().forEach(tree::add);
                tree.forEach(ProcessHandle::destroyForcibly);
            }
            awaitDescendants(label, tree);
            closeQuietly(process.getOutputStream());
        }
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
        int exitCode = exited ? process.exitValue() : -1;
        LOGGER.info("[{}] {} after {} s (exit code {})", label, exited ? "finished" : "timed out",
                elapsed.toMillis() / 1000.0, exitCode);
        return new ProcessingRun(label, command, !exited, exitCode, elapsed, consoleLog, processingLog);
    }

    /** Waits for leftover descendants (they would lock the case on Windows), killing the stragglers. */
    private static void awaitDescendants(String label, Set<ProcessHandle> tree) {
        long deadline = System.nanoTime() + DESCENDANT_EXIT_GRACE.toNanos();
        for (ProcessHandle handle : tree) {
            if (!handle.isAlive()) {
                continue;
            }
            try {
                long remaining = Math.max(0, deadline - System.nanoTime());
                handle.onExit().get(remaining, TimeUnit.NANOSECONDS);
            } catch (TimeoutException | ExecutionException e) {
                LOGGER.warn("[{}] child process {} still alive after the run; killing it", label, handle.pid());
                handle.destroyForcibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                handle.destroyForcibly();
            }
        }
    }

    private static void closeQuietly(OutputStream stream) {
        try {
            stream.close();
        } catch (IOException e) {
            LOGGER.debug("Ignoring failure closing the child stdin", e);
        }
    }

    /** @return true when the run finished in time with exit code 0. */
    boolean succeeded() {
        return !timedOut && exitCode == 0;
    }

    /** @return a failure report: outcome, command and the log tails. */
    String failureReport() {
        return "Processing run [" + label + "] " + (timedOut ? "timed out" : "failed with exit code " + exitCode)
                + " after " + elapsed.toSeconds() + " s.\n" + logTails();
    }

    /** @return the command and the tails of the console and processing logs. */
    String logTails() {
        return "Command: " + String.join(" ", command)
                + "\n--- console tail (" + consoleLog + ") ---\n" + tail(consoleLog)
                + "\n--- processing log tail (" + processingLog + ") ---\n" + tail(processingLog);
    }

    /** @return the last lines of {@code file}, decoded leniently (console output uses the platform charset). */
    static String tail(Path file) {
        if (!Files.isRegularFile(file)) {
            return "(missing)";
        }
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            List<String> lines = new ArrayList<>(text.lines().toList());
            return String.join("\n", lines.subList(Math.max(0, lines.size() - TAIL_LINES), lines.size()));
        } catch (IOException e) {
            return "(unreadable: " + e + ")";
        }
    }
}
