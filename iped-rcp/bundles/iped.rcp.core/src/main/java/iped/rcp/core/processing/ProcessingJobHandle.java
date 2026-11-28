package iped.rcp.core.processing;

import java.nio.file.Path;
import java.time.Instant;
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
    private final Instant startedAt = Instant.now();
    private volatile boolean canceled;

    ProcessingJobHandle(Path outputDir, Path outputCaseDir, List<String> commandLine, Process process) {
        this.outputDir = outputDir;
        this.outputCaseDir = outputCaseDir;
        this.commandLine = List.copyOf(commandLine);
        this.process = process;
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
