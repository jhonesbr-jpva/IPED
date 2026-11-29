package iped.rcp.core.processing;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;

/**
 * Handle to a processing job launched out-of-process by
 * {@link ProcessingLaunchService} (feature 005, data-model §2). The UI uses it
 * to offer the near-live open of the case being processed (research R7) and to
 * reflect the outcome; it never commands the pipeline — only observes the
 * spawned {@code Bootstrap} process.
 */
public final class ProcessingJobHandle {

    /** Lifecycle derived from the subprocess exit code (0 = SUCCEEDED). */
    public enum State {
        STARTING, RUNNING, SUCCEEDED, FAILED, CANCELED
    }

    private final Path outputDir;
    private final Path outputCaseDir;
    private final List<String> commandLine;
    private final Process process;
    private final Path installRoot;
    private final Instant startedAt = Instant.now();
    private volatile boolean canceled;

    /** A job whose installation is not known (its log is then only looked for in the temporary folder). */
    ProcessingJobHandle(Path outputDir, Path outputCaseDir, List<String> commandLine, Process process) {
        this(outputDir, outputCaseDir, commandLine, process, null);
    }

    /**
     * @param installRoot the installation the job was launched from (the
     *                    folder holding {@code iped.jar}, the working folder of
     *                    the process), or {@code null} when not known
     */
    ProcessingJobHandle(Path outputDir, Path outputCaseDir, List<String> commandLine, Process process,
            Path installRoot) {
        this.outputDir = outputDir;
        this.outputCaseDir = outputCaseDir;
        this.commandLine = List.copyOf(commandLine);
        this.process = process;
        this.installRoot = installRoot;
    }

    /**
     * @return the output folder passed to processing ({@code -o}): the case
     *         folder to open, near-live or after completion (it holds
     *         {@code iped/}, see {@code ICaseSessionManager.open})
     */
    public Path outputDir() {
        return outputDir;
    }

    /** @return the case module folder being created/updated ({@code outputDir/iped}). */
    public Path outputCaseDir() {
        return outputCaseDir;
    }

    /** @return the full command line (java -jar iped.jar …), for logging/audit. */
    public List<String> commandLine() {
        return commandLine;
    }

    /**
     * @return the IPED installation the job was launched from (the folder
     *         holding {@code iped.jar}), or {@code null} when not known
     */
    public Path installRoot() {
        return installRoot;
    }

    /**
     * @return a snapshot of the processes of this job that are still running:
     *         the {@code Bootstrap} subprocess first, then its descendants (the
     *         processing JVM it forks and their helper processes). Taken before
     *         a {@link #cancel()}, it lets the caller wait until none of them
     *         keeps the case folder open; once {@code Bootstrap} is gone, its
     *         children can no longer be reached through it.
     */
    public List<ProcessHandle> processTree() {
        List<ProcessHandle> tree = new ArrayList<>();
        ProcessHandle bootstrap = process.toHandle();
        if (bootstrap.isAlive()) {
            tree.add(bootstrap);
        }
        bootstrap.descendants().forEach(tree::add);
        return tree;
    }

    /** @return when the subprocess was started. */
    public Instant startedAt() {
        return startedAt;
    }

    /**
     * @return the current lifecycle state, computed from the subprocess itself
     *         (never stale: a terminated process always reports its final
     *         state, even before exit callbacks ran)
     */
    public State state() {
        if (canceled) {
            return State.CANCELED;
        }
        if (process.isAlive()) {
            return State.RUNNING;
        }
        return process.exitValue() == 0 ? State.SUCCEEDED : State.FAILED;
    }

    /** @return the subprocess exit code, or empty while it is still running. */
    public OptionalInt exitCode() {
        return process.isAlive() ? OptionalInt.empty() : OptionalInt.of(process.exitValue());
    }

    /** @return true while the subprocess is still running. */
    public boolean isAlive() {
        return process.isAlive();
    }

    /** @return a future completing when the job terminates (with the final state). */
    public CompletableFuture<State> onExit() {
        return process.onExit().thenApply(p -> state());
    }

    /** Requests cancellation: destroys the subprocess (best-effort) and marks it CANCELED. */
    public void cancel() {
        canceled = true;
        process.destroy();
    }
}
