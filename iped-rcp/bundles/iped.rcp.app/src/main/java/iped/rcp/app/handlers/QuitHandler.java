package iped.rcp.app.handlers;

import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.IWorkbench;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.app.ExitConfirmation;

/**
 * Handler of the File ▸ Exit command. Closes the workbench through the e4
 * {@link IWorkbench} service, which runs the normal shutdown sequence: the
 * application model is persisted and the lifecycle's {@code @PreSave} disposes
 * the open case session ({@link iped.rcp.app.LifeCycle}). Equivalent to closing
 * the main window, exposed as an explicit menu entry (and Ctrl+Q).
 *
 * <p>
 * Task T114: {@code IWorkbench.close} does not ask the close handler of the
 * window, so this handler asks first what closing the window asks: with a BFAC
 * submission running, the legacy question ({@link ExitConfirmation}); "No"
 * keeps the application.
 */
public class QuitHandler {

    @Execute
    public void execute(IWorkbench workbench, @Optional MWindow window) {
        Shell shell = window != null && window.getWidget() instanceof Shell widget && !widget.isDisposed() ? widget
                : null;
        if (!ExitConfirmation.confirm(shell)) {
            return;
        }
        workbench.close();
    }
}
