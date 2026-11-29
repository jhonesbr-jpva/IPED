package iped.rcp.core.processing;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Availability check of an evidence path typed into the New Case wizard
 * (feature 005, FR-008): the existence and readability rules of
 * {@link BootstrapCommandBuilder#validate}, run on a background daemon thread.
 *
 * <p>
 * On Windows, {@code Files.exists} on a UNC path to an unreachable or misspelled
 * host blocks for name resolution plus the SMB connect timeout (tens of
 * seconds), and an NFS hard mount can block indefinitely. The caller, the UI
 * thread, therefore never runs the check itself: it waits briefly for the
 * returned future, if at all, and otherwise reacts to its completion. A check
 * stuck in the file system only parks its own thread, and the future ends with
 * {@link Result#NO_ANSWER} once the timeout expires.
 */
public final class SourcePathCheck {

    /** Outcome of a check. */
    public enum Result {
        /** The path exists and this process can read it. */
        AVAILABLE,
        /** The path does not exist, or its share reports that it does not. */
        NOT_FOUND,
        /** The path exists but this process cannot read it. */
        NOT_READABLE,
        /** The file system gave no answer before the timeout. */
        NO_ANSWER
    }

    private static final AtomicInteger THREAD_COUNT = new AtomicInteger();

    /** Checks of typed paths; a check stuck on an offline share only parks its own thread. */
    private static final ExecutorService CHECKS = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "IPED source path check " + THREAD_COUNT.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    });

    private SourcePathCheck() {
    }

    /**
     * Starts the check of {@code path} on a background thread and returns at
     * once.
     *
     * @param path          the typed evidence path (absolute)
     * @param timeoutMillis time after which a check still waiting for the file
     *                      system ends with {@link Result#NO_ANSWER}
     * @return the outcome; the future never completes exceptionally, and a late
     *         answer after the timeout is ignored
     */
    public static CompletableFuture<Result> start(Path path, long timeoutMillis) {
        return start(path, timeoutMillis, SourcePathCheck::probe);
    }

    /** {@link #start(Path, long)} with the blocking probe supplied (tests). */
    static CompletableFuture<Result> start(Path path, long timeoutMillis, Function<Path, Result> probe) {
        return start(path, timeoutMillis, probe, CHECKS);
    }

    /** {@link #start(Path, long)} with the blocking probe and its executor supplied (tests). */
    static CompletableFuture<Result> start(Path path, long timeoutMillis, Function<Path, Result> probe,
            Executor executor) {
        CompletableFuture<Result> check = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    check.complete(probe.apply(path));
                } catch (RuntimeException e) {
                    check.complete(Result.NOT_READABLE); // e.g. a SecurityException: this process may not read it
                }
            });
        } catch (RejectedExecutionException e) {
            check.complete(Result.NO_ANSWER);
        }
        return check.completeOnTimeout(Result.NO_ANSWER, timeoutMillis, TimeUnit.MILLISECONDS);
    }

    /** The file-system part of the FR-008 source rule. Blocking: never call it on the UI thread. */
    static Result probe(Path path) {
        if (!Files.exists(path)) {
            return Result.NOT_FOUND;
        }
        return Files.isReadable(path) ? Result.AVAILABLE : Result.NOT_READABLE;
    }
}
