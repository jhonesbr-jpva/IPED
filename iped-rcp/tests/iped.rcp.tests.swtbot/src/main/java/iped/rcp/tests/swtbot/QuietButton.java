package iped.rcp.tests.swtbot;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;

/**
 * The click of a push button that its own selection may disable, without the
 * {@code Widget is not enabled} WARN lines of SWTBot (task T232).
 *
 * <p>
 * {@link SWTBotButton#click()} of SWTBot 4.2 waits for the button to be
 * enabled and sends it twelve events, the selection the seventh, each through
 * {@code AbstractSWTBot.notify}, which drops an event for a disabled widget and
 * logs a WARN for it. A button that its selection disables (the run button of
 * the search bar while the search runs, "Update" of the metadata panel while it
 * counts, "Next" and "Finish" of a wizard while a page validates or the finish
 * runs, "Add" of the sources of the New Case wizard while the path is checked)
 * thus logged up to five WARN lines per click: about 1,200 in a full run, which
 * hid the warnings of the product in the log of the UI.
 *
 * <p>
 * This click waits as SWTBot does (the same condition and timeout), sends the
 * events up to the selection through SWTBot, and each event after the
 * selection only while the button is enabled, the check and the event in one
 * runnable of the UI thread, so that no other runnable disables the button in
 * between. The button receives what SWTBot delivers: an event that SWTBot
 * would drop is not sent. A WARN before the selection still shows a click that
 * did not happen.
 */
final class QuietButton extends SWTBotButton {

    /** The events {@code SWTBotButton.click()} sends after the selection (SWTBot 4.2). */
    private static final int[] AFTER_SELECTION = { SWT.MouseHover, SWT.MouseMove, SWT.MouseExit, SWT.Deactivate,
            SWT.FocusOut };

    private QuietButton(Button button) {
        super(button);
    }

    /** Clicks {@code button} as {@link SWTBotButton#click()} does, without the WARN lines (class comment). */
    static void click(SWTBotButton button) {
        new QuietButton(button.widget).click();
    }

    @Override
    public QuietButton click() {
        waitForEnabled();
        notify(SWT.MouseEnter);
        notify(SWT.MouseMove);
        notify(SWT.Activate);
        notify(SWT.FocusIn);
        notify(SWT.MouseDown);
        notify(SWT.MouseUp);
        notify(SWT.Selection);
        for (int type : AFTER_SELECTION) {
            Event event = createEvent();
            event.type = type;
            UIThreadRunnable.syncExec(display, (VoidResult) () -> {
                if (!widget.isDisposed() && widget.isEnabled()) {
                    widget.notifyListeners(type, event);
                }
            });
        }
        return this;
    }
}
