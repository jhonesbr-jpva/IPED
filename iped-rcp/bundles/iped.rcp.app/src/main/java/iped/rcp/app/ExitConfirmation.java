package iped.rcp.app;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.UIEvents;
import org.eclipse.e4.ui.workbench.modeling.IWindowCloseHandler;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Shell;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.bfac.BfacSubmissionJob;

/**
 * The question before the application exits while a BFAC submission runs
 * (task T114, inventory EX-05; decision (a′) of the user, 2026-12-12): the
 * port of the legacy {@code BfacDialog.confirmApplicationClose}
 * ({@code BfacDialog.java:216-240}), which the legacy main window asked when
 * it was closed ({@code App.java:1553-1558}). Without a submission running
 * nothing is asked; with one, the legacy Yes/No warning
 * ({@code BfacDialog.AppCloseUploadInProgressConfirm} of the catalogs
 * {@code iped-bfac-messages*}) cancels the submission on "Yes" and keeps the
 * application on "No".
 *
 * <p>
 * Asked in both ways out of the e4 workbench: File ▸ Exit (the
 * {@code QuitHandler}, whose {@code IWorkbench.close} does not ask the window)
 * and closing the main window, through the {@link IWindowCloseHandler} that
 * {@link #installAtStartup} puts in the context of each top-level window over
 * the one of the renderer (which saves the dirty parts) and which it then
 * calls. The texts of the BFAC catalogs load only when a submission runs.
 */
public final class ExitConfirmation {

    /** SWTBot id of the shell of the question. */
    public static final String DIALOG_WIDGET_ID = "iped.rcp.app.exitConfirmation";

    private static final Logger LOGGER = LoggerFactory.getLogger(ExitConfirmation.class);

    private ExitConfirmation() {
    }

    /**
     * Whether the application may exit: {@code true} at once without a BFAC
     * submission running; otherwise the legacy question, and on "Yes" the
     * submission is cancelled. UI thread.
     *
     * @param parent the shell of the question (the main window), or {@code null}
     */
    public static boolean confirm(Shell parent) {
        if (!BfacSubmissionJob.isAnyActive()) {
            return true;
        }
        MessageDialog dialog = new MessageDialog(parent,
                iped.bfac.localization.Messages.getString("BfacDialog.UploadInProgressTitle"), null,
                iped.bfac.localization.Messages.getString("BfacDialog.AppCloseUploadInProgressConfirm"),
                MessageDialog.WARNING, 0, IDialogConstants.YES_LABEL, IDialogConstants.NO_LABEL) {
            @Override
            protected void configureShell(Shell shell) {
                super.configureShell(shell);
                shell.setData("org.eclipse.swtbot.widget.key", DIALOG_WIDGET_ID); //$NON-NLS-1$
            }
        };
        if (dialog.open() != 0) {
            return false;
        }
        if (BfacSubmissionJob.cancelActive()) {
            LOGGER.info("BFAC submission cancelled: the application exits"); //$NON-NLS-1$
        }
        return true;
    }

    /**
     * Once the workbench is up, puts the {@link WindowCloseHandler} in the
     * context of each top-level window: the renderer sets its own handler when
     * it renders the window.
     */
    static void installAtStartup(MApplication application, IEventBroker eventBroker) {
        if (eventBroker == null) {
            LOGGER.warn("No event broker: closing the window will not ask about a BFAC upload"); //$NON-NLS-1$
            return;
        }
        eventBroker.subscribe(UIEvents.UILifeCycle.APP_STARTUP_COMPLETE, new EventHandler() {
            @Override
            public void handleEvent(Event event) {
                eventBroker.unsubscribe(this);
                for (MWindow window : application.getChildren()) {
                    install(window);
                }
            }
        });
    }

    /** Puts the {@link WindowCloseHandler} over the handler of {@code window}, once. */
    static void install(MWindow window) {
        IEclipseContext context = window.getContext();
        if (context == null) {
            return;
        }
        IWindowCloseHandler previous = context.get(IWindowCloseHandler.class);
        if (previous instanceof WindowCloseHandler) {
            return;
        }
        context.set(IWindowCloseHandler.class, new WindowCloseHandler(previous));
    }

    /**
     * The close handler of a top-level window: the question first, then the
     * handler it replaced. UI thread.
     */
    public static final class WindowCloseHandler implements IWindowCloseHandler {

        private final IWindowCloseHandler previous;

        WindowCloseHandler(IWindowCloseHandler previous) {
            this.previous = previous;
        }

        @Override
        public boolean close(MWindow window) {
            Shell shell = window.getWidget() instanceof Shell widget && !widget.isDisposed() ? widget : null;
            if (!confirm(shell)) {
                return false;
            }
            return previous == null || previous.close(window);
        }
    }
}
