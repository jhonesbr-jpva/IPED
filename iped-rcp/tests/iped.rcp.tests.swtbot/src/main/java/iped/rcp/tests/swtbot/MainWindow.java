package iped.rcp.tests.swtbot;

import java.util.concurrent.TimeUnit;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;

import iped.rcp.views.SearchBarPart;

/**
 * The main window of the workbench under test, for every SWTBot class of the
 * module (task T232): the bot that looks the widgets of the main window up
 * under its shell.
 *
 * <p>
 * A bot of the active shell ({@code new SWTBot()}) looks the widgets up under
 * the shell SWTBot 4.2 takes as active ({@code ControlFinder.activeShell}: the
 * {@code Display.getActiveShell()}, else the shell that has the focus). That
 * shell is {@code null} while another window of the desktop is in front of the
 * workbench or the Windows session locks during a test, and it is a dialog
 * while a shell of the application is active; the lookups of the main window
 * then fail after 5 s ({@code FacetPanelTest} failed so three times in two runs
 * of the class in wave 4, and once in a session lock). The bot of
 * {@link #bot()} looks them up under the shell of the main window, whichever
 * shell is active.
 *
 * <p>
 * Dialogs are found through their own shells: {@link SWTBot#shell(String)},
 * {@link SWTBot#shells()} and the waits on a shell
 * ({@code Conditions.waitForShell}) search every shell of the display, whatever
 * the bot, and {@code SWTBotShell.bot()} looks the widgets of the dialog up
 * under its shell. Two lookups of SWTBot read the active shell whatever bot
 * they are called on: {@link SWTBot#activeShell()} and the menu bar of
 * {@code SWTBot.menu(String)}; the menu bar of the main window is
 * {@code new SWTBotShell(MainWindow.shell()).menu()}.
 */
final class MainWindow {

    /** How long a lookup waits for the workbench to show its main window. */
    static final long TIMEOUT_MS = 120_000;

    /** The data key under which the e4 renderer keeps the model element of a widget. */
    private static final String MODEL_ELEMENT = "modelElement"; //$NON-NLS-1$

    private static final long POLL_MS = 100;

    private MainWindow() {
    }

    /**
     * A bot of the widgets of the main window: it looks them up under the shell
     * of the main window, whichever shell is active.
     */
    static SWTBot bot() {
        return new SWTBot(shell());
    }

    /**
     * The shell of the main window, once the workbench shows it (at most
     * {@link #TIMEOUT_MS}).
     *
     * @throws AssertionError when the workbench shows no main window in time
     */
    static Shell shell() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
        while (true) {
            Shell shell = UIThreadRunnable.syncExec((Result<Shell>) MainWindow::find);
            if (shell != null) {
                return shell;
            }
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("the workbench showed no main window in " + TIMEOUT_MS + " ms");
            }
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting for the main window", e);
            }
        }
    }

    /**
     * UI thread: the shell of the main window, or {@code null} while the
     * workbench shows none. The main window is the shell of a window of the
     * model without a parent shell: the e4 renderer ({@code WBWRenderer})
     * creates the window of the application on the display and a window opened
     * inside it (a detached part) on the main shell.
     */
    static Shell find() {
        for (Shell shell : Display.getDefault().getShells()) {
            if (!shell.isDisposed() && shell.getParent() == null
                    && shell.getData(MODEL_ELEMENT) instanceof MWindow) {
                return shell;
            }
        }
        return null;
    }

    /**
     * The control of the main window with the SWTBot id {@code id}, shown or
     * hidden, or {@code null} (task T227): a bot finds only the controls shown,
     * and a test of a control that goes out of the layout looks it up here.
     */
    static Control control(String id) {
        Shell shell = shell();
        return UIThreadRunnable.syncExec((Result<Control>) () -> shell.isDisposed() ? null : find(shell, id));
    }

    /** UI thread: the control with the SWTBot id {@code id} under {@code control}, or {@code null}. */
    private static Control find(Control control, String id) {
        if (id.equals(control.getData(SearchBarPart.SWTBOT_KEY))) {
            return control;
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                Control found = find(child, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
