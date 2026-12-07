package iped.rcp.casecreation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.casecreation.NearLiveWait.Outcome;
import iped.rcp.casecreation.NearLiveWait.Result;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingJobAccess;
import iped.rcp.core.processing.ProcessingJobHandle;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.tests.parity.UiLocale;

/**
 * T147 (PG-15, leftover of the wave 2 integration): the dialogs of two outcomes
 * of the near-live wait name the processing log, the processing ended before
 * the case could be opened and an unexpected failure of the wait. The log is
 * looked up by the wait ({@link NearLiveWait}), once, on the thread that runs
 * it (in the product, the forked thread of the progress dialog), never on the
 * UI thread, which only formats the path ({@link NearLiveMessages}): the lookup
 * reads the log folders, possibly on a share that does not answer. Before, the
 * "processing ended" dialog looked the log up on the UI thread.
 *
 * <p>
 * The job is a real, short {@code java} subprocess that fails at once, like a
 * processing run that ends before its case exists; a stand-in of the launch
 * service records the thread of each lookup. Every path is temporary or does
 * not exist.
 */
class NearLiveWaitTest {

    private static final long TIMEOUT_SECONDS = 60;
    private static final String WAITER_NAME = "near-live-wait-test";

    /** Runs each wait on a thread of its own, as the progress dialog does. */
    private final ExecutorService waiter = Executors.newSingleThreadExecutor(r -> new Thread(r, WAITER_NAME));

    @AfterEach
    void stopWaiter() {
        waiter.shutdownNow();
    }

    @Test
    void aRunThatEndsBeforeItsCaseCanBeOpenedNamesTheLogTheWaitLookedUp(@TempDir Path tmp) throws Throwable {
        Path log = tmp.resolve("install").resolve("log").resolve("IPED-2026-12-07-10-00-00.log");
        RecordingLaunchService service = new RecordingLaunchService(log, null);
        ProcessingJobHandle job = failedJob(tmp);

        Waited waited = waitOnItsThread(new NearLiveWait(service, job, Duration.ofMinutes(1), "Cancel"),
                new NullProgressMonitor());

        assertEquals(Outcome.PROCESSING_ENDED, waited.result().outcome());
        assertEquals(ProcessingJobHandle.State.FAILED, job.state());
        assertNull(waited.result().error());
        assertEquals(log, waited.result().log());
        assertLookedUpOnceBy(waited.thread(), service);

        // the dialog text only formats what the wait found: no lookup of its own
        assumeCatalogs();
        int exitCode = job.exitCode().getAsInt();
        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                assertEquals(UiLocale.format(catalog, "NewCaseWizard.nearLive.ended", Integer.toString(exitCode),
                        log.toString()), NearLiveMessages.processingEnded(job.exitCode(), waited.result().log()));
            });
        }
        assertEquals(1, service.lookups.size(), "the dialog text looked the log up again");
    }

    /**
     * A lookup that fails (an unreadable log folder) is logged and leaves no
     * log: the dialog says where to look for it, from the catalog.
     */
    @Test
    void aLogThatCannotBeLookedUpIsDescribedByTheCatalog(@TempDir Path tmp) throws Throwable {
        Path logDir = tmp.resolve("install").resolve("log");
        RecordingLaunchService service = new RecordingLaunchService(null,
                new UncheckedIOException(new AccessDeniedException(logDir.toString())));
        ProcessingJobHandle job = failedJob(tmp);

        Waited waited = waitOnItsThread(new NearLiveWait(service, job, Duration.ofMinutes(1), "Cancel"),
                new NullProgressMonitor());

        assertEquals(Outcome.PROCESSING_ENDED, waited.result().outcome());
        assertNull(waited.result().log());
        assertLookedUpOnceBy(waited.thread(), service);

        assumeCatalogs();
        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                assertEquals(UiLocale.format(catalog, "NewCaseWizard.nearLive.ended",
                        Integer.toString(job.exitCode().getAsInt()),
                        catalog.getProperty("NewCaseWizard.nearLive.logUnknown")),
                        NearLiveMessages.processingEnded(job.exitCode(), null));
            });
        }
    }

    /**
     * An unexpected failure of the wait (here its progress monitor fails) is
     * the ERROR outcome, with the failure and the log, looked up on the
     * waiting thread as before; the monitor is still closed.
     */
    @Test
    void anUnexpectedFailureOfTheWaitNamesTheLogToo(@TempDir Path tmp) throws Throwable {
        Path log = tmp.resolve("install").resolve("log").resolve("IPED-2026-12-07-10-00-00.log");
        RecordingLaunchService service = new RecordingLaunchService(log, null);
        ProcessingJobHandle job = failedJob(tmp);
        IllegalStateException failure = new IllegalStateException("progress monitor failed");
        FailingMonitor monitor = new FailingMonitor(failure);

        Waited waited = waitOnItsThread(new NearLiveWait(service, job, Duration.ofMinutes(1), "Cancel"), monitor);

        assertEquals(Outcome.ERROR, waited.result().outcome());
        assertSame(failure, waited.result().error());
        assertEquals(log, waited.result().log());
        assertLookedUpOnceBy(waited.thread(), service);
        assertTrue(monitor.done, "the monitor of a failed wait was not closed");
        job.onExit().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** The outcomes whose dialogs name no log look nothing up: a canceled wait. */
    @Test
    void aCanceledWaitLooksNothingUp(@TempDir Path tmp) throws Throwable {
        RecordingLaunchService service = new RecordingLaunchService(tmp.resolve("unused.log"), null);
        ProcessingJobHandle job = failedJob(tmp);
        NullProgressMonitor canceled = new NullProgressMonitor();
        canceled.setCanceled(true);

        Waited waited = waitOnItsThread(new NearLiveWait(service, job, Duration.ofMinutes(1), "Cancel"), canceled);

        assertEquals(Outcome.CANCELED, waited.result().outcome());
        assertNull(waited.result().log());
        assertTrue(service.lookups.isEmpty(), "a canceled wait looked the log up");
        job.onExit().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static void assumeCatalogs() {
        assumeTrue(!Messages.getString("NewCaseWizard.nearLive.ended").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    private static void assertLookedUpOnceBy(Thread waiting, RecordingLaunchService service) {
        assertEquals(WAITER_NAME, waiting.getName());
        assertNotSame(Thread.currentThread(), waiting);
        assertEquals(List.of(waiting), service.lookups, "the log must be looked up once, by the waiting thread");
    }

    /** A job that fails at once: a JVM that refuses an option no JVM has. */
    private static ProcessingJobHandle failedJob(Path tmp) throws IOException {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        List<String> command = List.of(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                "-XX:+ThisOptionDoesNotExistInAnyJvm");
        Process process = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        return ProcessingJobAccess.handle(tmp.resolve("new-case"), command, process);
    }

    private Waited waitOnItsThread(NearLiveWait wait, IProgressMonitor monitor) throws Exception {
        return waiter.submit(() -> new Waited(wait.run(monitor), Thread.currentThread())).get(TIMEOUT_SECONDS,
                TimeUnit.SECONDS);
    }

    /** How a wait ended, and the thread that ran it. */
    private record Waited(Result result, Thread thread) {
    }

    /** A launch service whose log lookup records its thread and gives a fixed answer. */
    private static final class RecordingLaunchService extends ProcessingLaunchService {

        final List<Thread> lookups = new CopyOnWriteArrayList<>();
        private final Path log;
        private final RuntimeException failure;

        RecordingLaunchService(Path log, RuntimeException failure) {
            this.log = log;
            this.failure = failure;
        }

        @Override
        public Path processingLog(ProcessingJobHandle handle) {
            lookups.add(Thread.currentThread());
            if (failure != null) {
                throw failure;
            }
            return log;
        }
    }

    /** A progress monitor that fails when asked whether the wait was canceled. */
    private static final class FailingMonitor extends NullProgressMonitor {

        private final RuntimeException failure;
        volatile boolean done;

        FailingMonitor(RuntimeException failure) {
            this.failure = failure;
        }

        @Override
        public boolean isCanceled() {
            throw failure;
        }

        @Override
        public void done() {
            done = true;
        }
    }
}
