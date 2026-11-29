package iped.rcp.core.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Feature 005, FR-008 — the check of an evidence path typed into the New Case
 * wizard ({@link SourcePathCheck}) never runs on the caller's thread, which is
 * the UI thread there: a path on a share that does not answer (where
 * {@code Files.exists} blocks for tens of seconds on Windows) must neither
 * stall the caller nor leave the check pending forever. A probe blocked on a
 * latch stands in for the unreachable share.
 */
class SourcePathCheckTest {

    private static final long WAIT_SECONDS = 10;

    @Test
    void answersWithTheFinishValidationRules(@TempDir Path tmp) throws Exception {
        Path file = Files.writeString(tmp.resolve("evidence.dd"), "x", StandardCharsets.UTF_8);

        assertEquals(SourcePathCheck.Result.AVAILABLE, await(SourcePathCheck.start(file, 30_000)), "a file");
        assertEquals(SourcePathCheck.Result.AVAILABLE, await(SourcePathCheck.start(tmp, 30_000)), "a folder");
        assertEquals(SourcePathCheck.Result.NOT_FOUND,
                await(SourcePathCheck.start(tmp.resolve("no-such-evidence"), 30_000)));
        assertEquals(SourcePathCheck.Result.NOT_FOUND,
                await(SourcePathCheck.start(file.resolve("evidence.E01"), 30_000)), "below a regular file");
    }

    @Test
    void runsOnADaemonThreadOfItsOwn(@TempDir Path tmp) throws Exception {
        AtomicReference<Thread> probeThread = new AtomicReference<>();

        SourcePathCheck.Result result = await(SourcePathCheck.start(tmp, 30_000, path -> {
            probeThread.set(Thread.currentThread());
            return SourcePathCheck.probe(path);
        }));

        assertEquals(SourcePathCheck.Result.AVAILABLE, result);
        assertNotSame(Thread.currentThread(), probeThread.get(), "the check must not run on the caller's thread");
        assertTrue(probeThread.get().isDaemon(), "a check stuck on a share must not keep the JVM alive");
    }

    @Test
    void aProbeStuckInTheFileSystemNeitherBlocksTheCallerNorStaysPending() throws Exception {
        CountDownLatch probing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> worker = new AtomicReference<>();
        Executor ownThread = task -> {
            Thread thread = new Thread(task, "stuck source path check");
            thread.setDaemon(true);
            worker.set(thread);
            thread.start();
        };
        try {
            long start = System.nanoTime();
            CompletableFuture<SourcePathCheck.Result> check = SourcePathCheck.start(Path.of("unreachable"), 300,
                    path -> {
                        probing.countDown();
                        awaitQuietly(release); // the share does not answer until released
                        return SourcePathCheck.Result.NOT_FOUND;
                    }, ownThread);
            long returnedAfter = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertTrue(returnedAfter < 5_000, "start() must return while the probe is stuck; it took "
                    + returnedAfter + " ms");
            assertTrue(probing.await(WAIT_SECONDS, TimeUnit.SECONDS), "the probe never started");
            assertEquals(SourcePathCheck.Result.NO_ANSWER, await(check), "the timeout must end the check");

            // the share answers late: the answer is ignored
            release.countDown();
            Thread thread = worker.get();
            assertNotNull(thread);
            thread.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            assertFalse(thread.isAlive(), "the probe thread must end once the share answers");
            assertEquals(SourcePathCheck.Result.NO_ANSWER, check.getNow(null));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aFailingProbeMeansNotReadable() throws Exception {
        CompletableFuture<SourcePathCheck.Result> check = SourcePathCheck.start(Path.of("denied"), 30_000, path -> {
            throw new SecurityException("read access denied");
        });

        assertEquals(SourcePathCheck.Result.NOT_READABLE, await(check));
    }

    @Test
    void aCheckThatCannotStartEndsWithoutAnAnswer() throws Exception {
        CompletableFuture<SourcePathCheck.Result> check = SourcePathCheck.start(Path.of("x"), 30_000,
                SourcePathCheck::probe, task -> {
                    throw new RejectedExecutionException("shut down");
                });

        assertTrue(check.isDone(), "a check that cannot start must not stay pending");
        assertEquals(SourcePathCheck.Result.NO_ANSWER, await(check));
    }

    private static SourcePathCheck.Result await(CompletableFuture<SourcePathCheck.Result> check) throws Exception {
        return check.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(WAIT_SECONDS * 3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
