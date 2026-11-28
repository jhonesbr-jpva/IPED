package iped.rcp.casecreation;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.operation.IRunnableWithProgress;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.NotACaseException;
import iped.rcp.core.session.SessionState;

/**
 * Opens a case at runtime off the UI thread (feature 005, US2). Closes any open
 * session first, then opens the new one via {@link ICaseSessionManager}; the
 * parts refresh through the {@code case/OPENED} event they already subscribe
 * to. {@code open()} is blocking (index load), so it always runs in a forked
 * thread while a modal {@link ProgressMonitorDialog} shows an indeterminate
 * gauge — in the pure-e4 product a bare {@code Job} never surfaces its progress,
 * so a large-case open would otherwise look like nothing happened. Near-live
 * mode is enabled automatically by the session service when the case is still
 * being processed (FR-029).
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
         * The path does not exist (moved, deleted, or its drive is offline). The
         * open session was left untouched and the entry should be kept.
         */
        UNAVAILABLE,
        /**
         * The path exists but neither is a case nor holds one
         * ({@link NotACaseException}); the entry is stale.
         */
        NOT_A_CASE,
        /** Any other open failure (locked index, missing evidence...). */
        FAILED,
        /** The UI thread was interrupted while waiting. */
        INTERRUPTED
    }

    private CaseOpener() {
    }

    /**
     * Opens {@code casePaths} behind a modal progress gauge. Must be called from
     * the UI thread (command handlers and wizard {@code performFinish} both are);
     * the blocking index load runs in the dialog's forked worker thread and
     * errors surface as a dialog once it returns.
     */
    public static void open(ICaseSessionManager sessionManager, List<Path> casePaths) {
        run(sessionManager, casePaths, false);
    }

    /**
     * Reopens a Recent Cases entry, like {@link #open}, and reports the outcome.
     * Unlike {@link #open}, it first checks, in the forked worker, that the path
     * still exists. A missing path (unplugged drive, offline share) shows an
     * "unavailable" message and leaves the current session open. Every other
     * failure is reported with the same error dialog as Open Case.
     */
    public static Outcome openRecent(ICaseSessionManager sessionManager, Path casePath) {
        return run(sessionManager, List.of(casePath), true);
    }

    private static Outcome run(ICaseSessionManager sessionManager, List<Path> casePaths, boolean requireExisting) {
        Shell shell = Display.getDefault().getActiveShell();
        IRunnableWithProgress runnable = monitor -> {
            // open() reports no granular progress, so show an animated (indeterminate) bar.
            monitor.beginTask(Messages.getString("OpenCase.job"), IProgressMonitor.UNKNOWN);
            try {
                if (requireExisting) {
                    for (Path path : casePaths) {
                        if (!Files.exists(path)) {
                            throw new InvocationTargetException(new UnavailablePathException(path));
                        }
                    }
                }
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
            return Outcome.OPENED;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof UnavailablePathException unavailable) {
                MessageDialog.openError(shell, Messages.getString("OpenCase.error.title"),
                        Messages.getString("OpenCase.recent.unavailable", (Object) unavailable.path.toString()));
                return Outcome.UNAVAILABLE;
            }
            MessageDialog.openError(shell, Messages.getString("OpenCase.error.title"), cause.getMessage());
            return cause instanceof NotACaseException ? Outcome.NOT_A_CASE : Outcome.FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Outcome.INTERRUPTED;
        }
    }

    /** Signals, from the forked worker, a path that no longer exists. */
    private static final class UnavailablePathException extends Exception {

        private static final long serialVersionUID = 1L;

        private final transient Path path;

        UnavailablePathException(Path path) {
            super("Case path not found: " + path);
            this.path = path;
        }
    }
}
