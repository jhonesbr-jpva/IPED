package iped.rcp.casecreation;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.core.runtime.IProgressMonitor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingJobHandle;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.session.CaseReadiness;

/**
 * The readiness wait of the near-live open offer ({@link NearLiveOpenOffer}),
 * run on the forked thread of its progress dialog: polls at the near-live
 * commit monitor's cadence, waking up at once when the processing exits, until
 * {@link CaseReadiness#probe} reports the case openable, or the processing
 * ends first, the index is built in the temporary folder, the user cancels or
 * the timeout expires. A run that already finished successfully is ready (the
 * case stays openable after processing ends).
 *
 * <p>
 * The dialogs of two outcomes name the processing log: the processing ended
 * before the case could be opened, and an unexpected failure of the wait. The
 * log is looked up here, on the waiting thread, because the lookup reads the
 * log folders, possibly on a share that does not answer (T147); the dialogs on
 * the UI thread only format the path. Toolkit-free, so the parity harness
 * checks it headlessly.
 */
final class NearLiveWait {

    private static final Logger LOGGER = LoggerFactory.getLogger(NearLiveWait.class);

    /** Upper bound of the wait (processing start-up: case skeleton copy, worker initialization). */
    static final Duration WAIT_TIMEOUT = Duration.ofMinutes(10);

    /** Polling cadence of the wait (same as the near-live commit monitor). */
    private static final long POLL_INTERVAL_MS = 500;

    /** Outcome of the readiness wait. */
    enum Outcome {
        READY, CANCELED, PROCESSING_ENDED, TEMP_INDEX, TIMEOUT, ERROR
    }

    /**
     * How the wait ended.
     *
     * @param outcome the outcome
     * @param error   what stopped the wait, for {@link Outcome#ERROR}; null otherwise
     * @param log     the processing log, looked up for {@link Outcome#PROCESSING_ENDED}
     *                and {@link Outcome#ERROR}; null otherwise or when it was not found
     */
    record Result(Outcome outcome, Throwable error, Path log) {

        /** A wait that the user stopped. */
        static Result canceled() {
            return new Result(Outcome.CANCELED, null, null);
        }
    }

    private final ProcessingLaunchService launchService;
    private final ProcessingJobHandle job;
    private final Duration timeout;
    private final String cancelLabel;

    /**
     * @param launchService the service that launched {@code job} (log lookup)
     * @param job           the processing whose case is awaited
     * @param timeout       upper bound of the wait
     * @param cancelLabel   the label of the Cancel button of the progress
     *                      dialog, named by the task text
     */
    NearLiveWait(ProcessingLaunchService launchService, ProcessingJobHandle job, Duration timeout,
            String cancelLabel) {
        this.launchService = launchService;
        this.job = job;
        this.timeout = timeout;
        this.cancelLabel = cancelLabel;
    }

    /**
     * Runs the wait on the calling thread, never the UI thread (no widget
     * access; the monitor marshals its updates). An unexpected failure is
     * logged and becomes {@link Outcome#ERROR}; the processing log of the
     * outcomes that name it is looked up here.
     */
    Result run(IProgressMonitor monitor) {
        Outcome outcome;
        Throwable error = null;
        try {
            outcome = awaitReadiness(monitor);
        } catch (RuntimeException e) {
            LOGGER.error("Waiting for the case being processed failed", e);
            error = e;
            outcome = Outcome.ERROR;
        }
        Path log = outcome == Outcome.PROCESSING_ENDED || outcome == Outcome.ERROR ? processingLogQuietly() : null;
        return new Result(outcome, error, log);
    }

    /** @return the processing log of the job, or null when it cannot be found */
    private Path processingLogQuietly() {
        try {
            return launchService.processingLog(job);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not find the processing log of {}", job.outputDir(), e);
            return null;
        }
    }

    private Outcome awaitReadiness(IProgressMonitor monitor) {
        monitor.beginTask(Messages.getString("NewCaseWizard.nearLive.waiting", (Object) cancelLabel),
                IProgressMonitor.UNKNOWN);
        try {
            Path caseFolder = job.outputDir();
            CompletableFuture<ProcessingJobHandle.State> exit = job.onExit();
            long deadline = System.nanoTime() + timeout.toNanos();
            CaseReadiness.Stage shown = null;
            while (!monitor.isCanceled()) {
                if (!job.isAlive()) {
                    // final on-disk state of a terminated run: a successful run
                    // is opened normally, a failed or canceled one is reported
                    boolean succeeded = job.state() == ProcessingJobHandle.State.SUCCEEDED;
                    return succeeded && CaseReadiness.probe(caseFolder).isOpenable() ? Outcome.READY
                            : Outcome.PROCESSING_ENDED;
                }
                CaseReadiness.Stage stage = CaseReadiness.probe(caseFolder);
                if (stage == CaseReadiness.Stage.NEAR_LIVE) {
                    return Outcome.READY;
                }
                if (stage == CaseReadiness.Stage.TEMP_INDEX) {
                    return Outcome.TEMP_INDEX;
                }
                if (System.nanoTime() - deadline >= 0) {
                    return Outcome.TIMEOUT;
                }
                if (stage != shown) {
                    monitor.subTask(stageLabel(stage));
                    shown = stage;
                }
                if (!awaitExit(exit)) {
                    return Outcome.CANCELED;
                }
            }
            return Outcome.CANCELED;
        } finally {
            monitor.done();
        }
    }

    /**
     * Waits one polling period, returning early when the processing exits.
     *
     * @return false when the waiting thread was interrupted
     */
    private static boolean awaitExit(CompletableFuture<?> exit) {
        try {
            exit.get(POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // still running: poll again
        } catch (ExecutionException e) {
            // exit observation failed (would return at once from now on): plain polling
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return true;
    }

    private static String stageLabel(CaseReadiness.Stage stage) {
        return switch (stage) {
            case PREPARING -> Messages.getString("NewCaseWizard.nearLive.stage.preparing");
            case WAITING_INDEX -> Messages.getString("NewCaseWizard.nearLive.stage.index");
            default -> Messages.getString("NewCaseWizard.nearLive.stage.status");
        };
    }
}
