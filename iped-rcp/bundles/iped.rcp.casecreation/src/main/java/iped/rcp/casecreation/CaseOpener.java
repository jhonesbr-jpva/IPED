package iped.rcp.casecreation;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.operation.IRunnableWithProgress;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseOpenMessages;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.MovedDataSources;
import iped.rcp.core.session.SessionState;

/**
 * Opens a case at runtime off the UI thread (feature 005, US2). It first
 * resolves the chosen path into case folders exactly as the open will
 * ({@link ICaseSessionManager#resolveCaseFolders}), so a path that is missing
 * or holds no case is reported while the open session is still untouched. Only
 * then does it close any open session and open the new one via
 * {@link ICaseSessionManager}; the parts refresh through the
 * {@code case/OPENED} event they already subscribe to. Resolution and
 * {@code open()} block (folder scan, index load), so they always run in a
 * forked thread while a modal {@link ProgressMonitorDialog} shows an
 * indeterminate gauge — in the pure-e4 product a bare {@code Job} never
 * surfaces its progress, so a large-case open would otherwise look like nothing
 * happened. Near-live mode is enabled automatically by the session service when
 * the case is still being processed (FR-029).
 *
 * <p>
 * Failures are explained in the UI language ({@link CaseOpenMessages}); the
 * technical message goes to the log, at WARN with the stack, except a path
 * that is missing or holds no case and the refusal that the user's Cancel of
 * the question about a moved data source causes
 * ({@link MovedDataSources#cancelledByUser}, task T264), which are logged at
 * INFO without it. The dialogs are parented to the shell the
 * caller passes, normally the workbench window: after a long wait (the near-live
 * offer of New Case), the active shell may be another application's or none.
 *
 * <p>
 * Every successful open through this class is recorded in Recent Cases
 * (T021), in the forked worker right after the session reaches READY: Open
 * Case, Open Recent and the open offered after the New Case wizard all come
 * through here. Recording here, rather than on {@code case/OPENED}, keeps what
 * the user chose (a case folder, a multicase folder or a case list); the event
 * only carries the resolved sub-cases. Near-live reloads swap the source
 * inside the session service without coming back here, so they never rewrite
 * the list.
 */
public final class CaseOpener {

    /** How an {@link #openRecent} attempt ended. */
    public enum Outcome {
        /** The session is READY on the requested case. */
        OPENED,
        /**
         * The path does not exist (moved, deleted, or its drive or share is
         * offline). It was found missing before the open session was touched,
         * and the entry should be kept.
         */
        UNAVAILABLE,
        /**
         * The path exists but neither is a case nor holds one
         * ({@link iped.rcp.core.session.NotACaseException}); the open session
         * was left untouched. The user chose to keep the entry: the empty mount
         * folder of a drive that is not mounted looks the same.
         */
        NOT_A_CASE,
        /** Like {@link #NOT_A_CASE}, and the user asked to remove the entry. */
        NOT_A_CASE_REMOVE,
        /** Any other open failure (unreadable case list, missing evidence, locked index...). */
        FAILED,
        /** The UI thread was interrupted while waiting. */
        INTERRUPTED
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(CaseOpener.class);

    /** Button index of "Remove" in the not-a-case question of Recent Cases. */
    private static final int REMOVE_BUTTON = 0;

    /** Button index of "Keep", the default: an entry is only dropped on request. */
    private static final int KEEP_BUTTON = 1;

    /** How the open went: the outcome, and the failure to explain when it failed. */
    private record Attempt(Outcome outcome, Throwable failure) {
    }

    private CaseOpener() {
    }

    /** {@link #open(Shell, ICaseSessionManager, List)} parented to the active shell. */
    public static void open(ICaseSessionManager sessionManager, List<Path> casePaths) {
        open(null, sessionManager, casePaths);
    }

    /**
     * Opens {@code casePaths} behind a modal progress gauge. Must be called from
     * the UI thread (command handlers and wizard {@code performFinish} both are);
     * the blocking work runs in the dialog's forked worker thread and errors
     * surface as a dialog once it returns.
     *
     * @param parent parent of the progress and error dialogs, normally the
     *            workbench window; null or disposed falls back to the active
     *            shell
     */
    public static void open(Shell parent, ICaseSessionManager sessionManager, List<Path> casePaths) {
        Shell shell = parentShell(parent);
        Attempt attempt = run(shell, sessionManager, casePaths);
        if (attempt.failure() != null) {
            showError(shell, CaseOpenMessages.describe(attempt.failure()));
        }
    }

    /** {@link #openRecent(Shell, ICaseSessionManager, Path)} parented to the active shell. */
    public static Outcome openRecent(ICaseSessionManager sessionManager, Path casePath) {
        return openRecent(null, sessionManager, casePath);
    }

    /**
     * Reopens a Recent Cases entry, like {@link #open}, and reports the outcome.
     * A missing path (unplugged drive, offline share) shows an "unavailable"
     * message. A path that exists but holds no case shows why and asks whether
     * to remove the entry, keeping it unless the user agrees. In both cases the
     * open session stays open. Every other failure is reported like Open Case.
     *
     * @param parent parent of the dialogs, normally the workbench window; null
     *            or disposed falls back to the active shell
     */
    public static Outcome openRecent(Shell parent, ICaseSessionManager sessionManager, Path casePath) {
        Shell shell = parentShell(parent);
        Attempt attempt = run(shell, sessionManager, List.of(casePath));
        if (attempt.outcome() == Outcome.NOT_A_CASE) {
            return askToRemove(shell, casePath) ? Outcome.NOT_A_CASE_REMOVE : Outcome.NOT_A_CASE;
        }
        if (attempt.failure() != null) {
            showError(shell, CaseOpenMessages.describe(attempt.failure()));
        }
        return attempt.outcome();
    }

    private static Attempt run(Shell shell, ICaseSessionManager sessionManager, List<Path> casePaths) {
        IRunnableWithProgress runnable = monitor -> {
            // neither resolution nor open() reports granular progress: animated (indeterminate) bar
            monitor.beginTask(Messages.getString("OpenCase.job"), IProgressMonitor.UNKNOWN);
            try {
                // validate first: a path that is missing or holds no case fails
                // here, while the open session is still untouched
                sessionManager.resolveCaseFolders(casePaths);
                if (sessionManager.getState() != SessionState.CLOSED) {
                    sessionManager.close();
                }
                CaseSession session = sessionManager.open(casePaths);
                RecentCases.recordOpened(casePaths, session.getCasePaths());
            } catch (CaseOpenException e) {
                throw new InvocationTargetException(e);
            } finally {
                monitor.done();
            }
        };
        try {
            new ProgressMonitorDialog(shell).run(true, false, runnable);
            return new Attempt(Outcome.OPENED, null);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            Outcome outcome = classify(cause);
            if (MovedDataSources.cancelledByUser(cause)) {
                // the user cancelled the question about a moved data source
                // container or Sleuthkit image (T264): the case is refused as
                // before, with the same dialog, but an action of the user is
                // no failure to log with a stack
                LOGGER.info("Case {} not opened: the user cancelled the question ({})", casePaths,
                        cause.getMessage());
            } else if (outcome == Outcome.FAILED) {
                LOGGER.warn("Could not open case {}", casePaths, cause);
            } else {
                LOGGER.info("Case {} not opened: {}", casePaths, cause.getMessage());
            }
            return new Attempt(outcome, cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Attempt(Outcome.INTERRUPTED, null);
        }
    }

    private static Outcome classify(Throwable failure) {
        if (failure instanceof CaseOpenException open) {
            return switch (open.getReason()) {
                case PATH_NOT_FOUND -> Outcome.UNAVAILABLE;
                case NOT_A_CASE -> Outcome.NOT_A_CASE;
                default -> Outcome.FAILED;
            };
        }
        return Outcome.FAILED;
    }

    /**
     * Explains that {@code casePath} holds no case and asks whether to remove it
     * from Recent Cases. Never removes on its own: a drive that is not mounted
     * leaves an empty mount folder that looks the same.
     *
     * @return true when the user asked to remove the entry
     */
    private static boolean askToRemove(Shell shell, Path casePath) {
        MessageDialog dialog = new MessageDialog(shell, Messages.getString("OpenCase.error.title"), null,
                Messages.getString("OpenCase.recent.notACase", (Object) casePath.toString()), MessageDialog.ERROR,
                KEEP_BUTTON, Messages.getString("OpenCase.recent.remove"), Messages.getString("OpenCase.recent.keep"));
        return dialog.open() == REMOVE_BUTTON;
    }

    private static void showError(Shell shell, String message) {
        MessageDialog.openError(shell, Messages.getString("OpenCase.error.title"), message);
    }

    /** {@code preferred} while it is usable, else the active shell (null lets JFace choose). */
    private static Shell parentShell(Shell preferred) {
        return preferred != null && !preferred.isDisposed() ? preferred : Display.getDefault().getActiveShell();
    }
}
