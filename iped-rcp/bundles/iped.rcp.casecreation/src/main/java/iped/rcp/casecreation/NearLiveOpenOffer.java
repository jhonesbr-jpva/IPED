package iped.rcp.casecreation;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.casecreation.NearLiveWait.Outcome;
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
 * cadence and waking up at once when the processing exits ({@link NearLiveWait})
 * — until {@link CaseReadiness#probe} reports the case openable, then opens it
 * through {@link CaseOpener}, which closes the case currently open first
 * (research R6). The readiness criterion is the on-disk state
 * {@code CaseSessionService.open} needs, never a fixed delay. The wait stops,
 * and the user is told why, when the processing ends before the case is ready
 * (pointing to the processing log), when the index is built in the temporary
 * folder (no near-live open possible), on cancel, after
 * {@link NearLiveWait#WAIT_TIMEOUT} and on an unexpected failure of the wait (a
 * catalog text with the summarized cause and the processing log, T147). The
 * processing log is looked up by the wait, off the UI thread. A run that
 * already finished successfully is opened normally (the case stays openable
 * after processing ends).
 *
 * <p>
 * Declining keeps the previous behavior: the user is informed that processing
 * started and opens the case later via File ▸ Open Case.
 */
public final class NearLiveOpenOffer {

    private static final Logger LOGGER = LoggerFactory.getLogger(NearLiveOpenOffer.class);

    /** Index of the "Open Now" button of the offer dialog (also its default button). */
    private static final int OPEN_NOW_BUTTON = 0;

    private final Shell parent;
    private final ProcessingLaunchService launchService;
    private final ICaseSessionManager sessionManager;
    private final ProcessingJobHandle job;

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
        NearLiveWait.Result result = waitUntilOpenable();
        LOGGER.info("Near-live open of {}: {}", job.outputDir(), result.outcome());
        String title = Messages.getString("NewCaseWizard.nearLive.unavailable.title");
        switch (result.outcome()) {
            // the workbench window, not the active shell: after a wait of up to
            // WAIT_TIMEOUT another application may be in the foreground
            case READY -> CaseOpener.open(parent, sessionManager, List.of(job.outputDir()));
            case CANCELED -> {
                // the user stopped waiting; processing goes on (said in the dialog)
            }
            // the processing log was looked up by the wait, off the UI thread (T147)
            case PROCESSING_ENDED -> MessageDialog.openError(parent, title,
                    NearLiveMessages.processingEnded(job.exitCode(), result.log()));
            case TEMP_INDEX -> MessageDialog.openInformation(parent, title, Messages
                    .getString("NewCaseWizard.nearLive.tempIndex", (Object) NearLiveMessages.openCaseMenuPath()));
            case TIMEOUT -> MessageDialog.openWarning(parent, title, Messages.getString("NewCaseWizard.nearLive.timeout",
                    Long.toString(NearLiveWait.WAIT_TIMEOUT.toMinutes()), NearLiveMessages.openCaseMenuPath()));
            // catalog text with the summarized cause and the processing log (T147); the exception is in the log
            case ERROR -> MessageDialog.openError(parent, title, NearLiveMessages.waitError(result.error(), result.log()));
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

    /**
     * Runs the readiness wait ({@link NearLiveWait}) in a forked, cancellable
     * progress dialog: the wait, and the lookup of the processing log of the
     * outcomes that name it, never run on the UI thread.
     */
    private NearLiveWait.Result waitUntilOpenable() {
        // name the dialog's own Cancel button (JFace label, not necessarily localized like our catalogs)
        NearLiveWait wait = new NearLiveWait(launchService, job, NearLiveWait.WAIT_TIMEOUT,
                IDialogConstants.CANCEL_LABEL.replace("&", ""));
        AtomicReference<NearLiveWait.Result> result = new AtomicReference<>(NearLiveWait.Result.canceled());
        ProgressMonitorDialog dialog = new ProgressMonitorDialog(parent) {
            @Override
            protected void configureShell(Shell shell) {
                super.configureShell(shell);
                shell.setText(Messages.getString("NewCaseWizard.nearLive.waitTitle"));
            }
        };
        try {
            dialog.run(true, true, monitor -> result.set(wait.run(monitor)));
        } catch (InvocationTargetException e) {
            // an Error of the wait (NearLiveWait turns exceptions into ERROR
            // itself): no log lookup here, on the UI thread
            Throwable error = e.getCause() != null ? e.getCause() : e;
            LOGGER.error("Waiting for the case being processed failed", error);
            return new NearLiveWait.Result(Outcome.ERROR, error, null);
        } catch (InterruptedException e) {
            // JFace convention: the operation was canceled
            return NearLiveWait.Result.canceled();
        }
        return result.get();
    }

    private static String caseNames(List<Path> cases) {
        return cases.stream().map(p -> p.getFileName() != null ? p.getFileName().toString() : p.toString())
                .collect(Collectors.joining(", "));
    }
}
