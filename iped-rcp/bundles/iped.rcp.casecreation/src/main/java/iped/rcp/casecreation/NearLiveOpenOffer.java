package iped.rcp.casecreation;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingJobHandle;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.session.CaseReadiness;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Post-launch step of the New Case flow (feature 005, US1, FR-011, research
 * R7): offers to open the case being processed in the read-only near-live mode
 * of feature 004, where the session shows the data already committed and
 * refreshes on each new commit.
 *
 * <p>
 * On acceptance it waits — off the UI thread, behind a cancellable
 * {@link ProgressMonitorDialog}, polling at the near-live commit monitor's
 * cadence and waking up at once when the processing exits — until
 * {@link CaseReadiness#probe} reports the case openable, then opens it through
 * {@link CaseOpener}, which closes the case currently open first (research
 * R6). The readiness criterion is the on-disk state
 * {@code CaseSessionService.open} needs, never a fixed delay. The wait stops,
 * and the user is told why, when the processing ends before the case is ready
 * (pointing to the processing log), when the index is built in the temporary
 * folder (no near-live open possible), on cancel, after {@link #WAIT_TIMEOUT}
 * and on an unexpected failure of the wait (a catalog text with the
 * summarized cause and the processing log, T147). A run that already finished
 * successfully is opened normally (the case stays openable after processing
 * ends).
 *
 * <p>
 * Declining keeps the previous behavior: the user is informed that processing
 * started and opens the case later via File ▸ Open Case.
 */
public final class NearLiveOpenOffer {

    private static final Logger LOGGER = LoggerFactory.getLogger(NearLiveOpenOffer.class);

    /** Upper bound of the wait (processing start-up: case skeleton copy, worker initialization). */
    static final Duration WAIT_TIMEOUT = Duration.ofMinutes(10);

    /** Polling cadence of the wait (same as the near-live commit monitor). */
    private static final long POLL_INTERVAL_MS = 500;

    /** Index of the "Open Now" button of the offer dialog (also its default button). */
    private static final int OPEN_NOW_BUTTON = 0;

    /** Outcome of the readiness wait. */
    enum Outcome {
        READY, CANCELED, PROCESSING_ENDED, TEMP_INDEX, TIMEOUT, ERROR
    }

    private final Shell parent;
    private final ProcessingLaunchService launchService;
    private final ICaseSessionManager sessionManager;
    private final ProcessingJobHandle job;

    private volatile Throwable waitError;

    /** The processing log, looked up on the waiting thread when the wait failed (null: not found). */
    private volatile Path waitErrorLog;

    /**
     * @param parent         parent shell of the dialogs (may be {@code null})
     * @param launchService  the service that launched {@code job} (log lookup)
     * @param sessionManager the case session of the analysis UI
     * @param job            the processing just launched by the wizard
     */
    public NearLiveOpenOffer(Shell parent, ProcessingLaunchService launchService, ICaseSessionManager sessionManager,
            ProcessingJobHandle job) {
        this.parent = parent;
        this.launchService = launchService;
        this.sessionManager = sessionManager;
        this.job = job;
    }

    /** Asks, waits and opens. Must be called on the UI thread; blocks in modal dialogs only. */
    public void run() {
        if (!askToOpenNow()) {
            MessageDialog.openInformation(parent, Messages.getString("NewCaseWizard.started.title"),
                    Messages.getString("NewCaseWizard.started.message"));
            return;
        }
        Outcome outcome = waitUntilOpenable();
        LOGGER.info("Near-live open of {}: {}", job.outputDir(), outcome);
        String title = Messages.getString("NewCaseWizard.nearLive.unavailable.title");
        switch (outcome) {
            // the workbench window, not the active shell: after a wait of up to
            // WAIT_TIMEOUT another application may be in the foreground
            case READY -> CaseOpener.open(parent, sessionManager, List.of(job.outputDir()));
            case CANCELED -> {
                // the user stopped waiting; processing goes on (said in the dialog)
            }
            case PROCESSING_ENDED -> MessageDialog.openError(parent, title, processingEndedMessage());
            case TEMP_INDEX -> MessageDialog.openInformation(parent, title, Messages
                    .getString("NewCaseWizard.nearLive.tempIndex", (Object) NearLiveMessages.openCaseMenuPath()));
            case TIMEOUT -> MessageDialog.openWarning(parent, title, Messages.getString("NewCaseWizard.nearLive.timeout",
                    Long.toString(WAIT_TIMEOUT.toMinutes()), NearLiveMessages.openCaseMenuPath()));
            // catalog text with the summarized cause and the processing log (T147); the exception is in the log
            case ERROR -> MessageDialog.openError(parent, title, NearLiveMessages.waitError(waitError, waitErrorLog));
        }
    }

    /** @return true when the user chose to open the case now. */
    private boolean askToOpenNow() {
        StringBuilder message = new StringBuilder(Messages.getString("NewCaseWizard.nearLive.message",
                (Object) NearLiveMessages.openCaseMenuPath()));
        List<Path> openCases = sessionManager.getCasePaths();
        if (!openCases.isEmpty()) {
            message.append("\n\n").append(
                    Messages.getString("NewCaseWizard.nearLive.closeCurrent", (Object) caseNames(openCases)));
        }
        MessageDialog dialog = new MessageDialog(parent, Messages.getString("NewCaseWizard.nearLive.title"), null,
                message.toString(), MessageDialog.QUESTION, OPEN_NOW_BUTTON,
                Messages.getString("NewCaseWizard.nearLive.open"), Messages.getString("NewCaseWizard.nearLive.later"));
        return dialog.open() == OPEN_NOW_BUTTON;
    }

    /** Runs the readiness wait in a forked, cancellable progress dialog. */
    private Outcome waitUntilOpenable() {
        AtomicReference<Outcome> outcome = new AtomicReference<>(Outcome.CANCELED);
        ProgressMonitorDialog dialog = new ProgressMonitorDialog(parent) {
            @Override
            protected void configureShell(Shell shell) {
                super.configureShell(shell);
                shell.setText(Messages.getString("NewCaseWizard.nearLive.waitTitle"));
            }
        };
        try {
            dialog.run(true, true, monitor -> outcome.set(awaitOrFail(monitor)));
        } catch (InvocationTargetException e) {
            // an Error of the wait: awaitOrFail turns exceptions into ERROR itself
            waitError = e.getCause() != null ? e.getCause() : e;
            LOGGER.error("Waiting for the case being processed failed", waitError);
            return Outcome.ERROR;
        } catch (InterruptedException e) {
            // JFace convention: the operation was canceled
            return Outcome.CANCELED;
        }
        return outcome.get();
    }

    /**
     * {@link #awaitReadiness}, on the dialog's forked thread, with its
     * unexpected failure turned into {@link Outcome#ERROR}: the failure is
     * logged and the processing log the error dialog names is looked up here,
     * off the UI thread (it reads the log folder).
     */
    private Outcome awaitOrFail(IProgressMonitor monitor) {
        try {
            return awaitReadiness(monitor);
        } catch (RuntimeException e) {
            LOGGER.error("Waiting for the case being processed failed", e);
            waitError = e;
            waitErrorLog = processingLogQuietly();
            return Outcome.ERROR;
        }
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

    /**
     * The wait itself, on the dialog's forked thread (no widget access; the
     * monitor marshals its updates to the UI thread).
     */
    private Outcome awaitReadiness(IProgressMonitor monitor) {
        // name the dialog's own Cancel button (JFace label, not necessarily localized like our catalogs)
        String cancelLabel = IDialogConstants.CANCEL_LABEL.replace("&", "");
        monitor.beginTask(Messages.getString("NewCaseWizard.nearLive.waiting", (Object) cancelLabel),
                IProgressMonitor.UNKNOWN);
        try {
            Path caseFolder = job.outputDir();
            CompletableFuture<ProcessingJobHandle.State> exit = job.onExit();
            long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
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

    private String processingEndedMessage() {
        OptionalInt exitCode = job.exitCode();
        String code = exitCode.isPresent() ? Integer.toString(exitCode.getAsInt()) : "?";
        Path log = launchService.processingLog(job);
        String logText = log != null ? log.toString() : Messages.getString("NewCaseWizard.nearLive.logUnknown");
        return Messages.getString("NewCaseWizard.nearLive.ended", code, logText);
    }

    private static String caseNames(List<Path> cases) {
        return cases.stream().map(p -> p.getFileName() != null ? p.getFileName().toString() : p.toString())
                .collect(Collectors.joining(", "));
    }
}
