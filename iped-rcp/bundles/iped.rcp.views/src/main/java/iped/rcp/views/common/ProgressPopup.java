package iped.rcp.views.common;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.core.bookmarks.BookmarkDuplicates;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.KeywordImport;

/**
 * The legacy {@code ProgressDialog} of the long actions of the menus (task
 * T153): a small non-modal window that does not take the focus, opened only
 * when the action lasts longer than {@value #MILLIS_TO_POPUP} ms, with a note,
 * a bar (moving without an end while the action has no known number of
 * steps) and a cancel button. "Add duplicates (hash)" of the bookmark manager
 * (inventory BM-07) shows it with the note "Searching Duplicates..."
 * ({@code BookmarksManager.java:296-298}): the cancel stops the pass over the
 * documents and keeps the duplicates found until then. "Import keywords"
 * (inventory BU-06) shows it with the default note of the legacy dialog
 * ({@code ProgressDialog.Searching}): the cancel stops before the next keyword.
 * The exports of the results context menu (task T152) change the note as they
 * go ({@link #setNote}), as the legacy {@code ProgressMonitor} and
 * {@code ProgressDialog} of the exports do ("Copying 5 of 10"). The searches
 * of the search bar (task T151, inventory BU-03) show it with the default
 * note, and the cancel stops the search at once ({@link #onCancel}), as the
 * legacy dialog of the searches cancels its searcher
 * ({@code UICaseSearchFilterListener.onCancel}).
 */
public final class ProgressPopup implements BookmarkDuplicates.Progress, KeywordImport.Progress {

    /** SWTBot id of the cancel button. */
    public static final String CANCEL_WIDGET_ID = "iped.rcp.views.progress.cancel";

    /** SWT data key SWTBot uses to look widgets up (same as the parts). */
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** Delay before the window pops up (legacy {@code ProgressDialog.DEFAULT_MILLIS_TO_POPUP}). */
    static final int MILLIS_TO_POPUP = 500;

    private static final String VIEWER_BUNDLE = "iped-viewer-messages";

    private final Display display;
    private final Supplier<Shell> owner;
    private volatile String note;
    private final AtomicBoolean canceled = new AtomicBoolean();
    private final AtomicBoolean updatePosted = new AtomicBoolean();
    private final Runnable opener = this::open;
    /** Run on the UI thread when the cancel button is pressed ({@link #onCancel}). */
    private volatile Runnable cancelAction;
    private volatile boolean closed;
    private volatile boolean indeterminate;
    private volatile long max;
    private volatile long done;

    /** UI thread. */
    private Shell shell;
    private Label noteLabel;
    private ProgressBar bar;

    /**
     * @param owner
     *            the shell the window opens over, asked when it opens
     * @param note
     *            the text over the bar
     */
    public ProgressPopup(Display display, Supplier<Shell> owner, String note) {
        this.display = display;
        this.owner = owner;
        this.note = note;
    }

    /** The default note of the legacy dialog ({@code ProgressDialog.Searching}). */
    public static String searchingNote() {
        return Messages.getString(VIEWER_BUNDLE, "ProgressDialog.Searching"); //$NON-NLS-1$
    }

    /**
     * Runs {@code action} on the UI thread when the user presses the cancel
     * button, before the window closes (task T151): for an action that stops
     * at once instead of checking {@link #isCanceled()} as it goes.
     */
    public void onCancel(Runnable action) {
        cancelAction = action;
    }

    /** Opens the window after {@value #MILLIS_TO_POPUP} ms, unless closed before. */
    public void schedule() {
        asyncExec(() -> display.timerExec(MILLIS_TO_POPUP, opener));
    }

    /** Closes the window, or cancels its opening. */
    public void close() {
        closed = true;
        asyncExec(() -> {
            display.timerExec(-1, opener);
            if (shell != null && !shell.isDisposed()) {
                shell.dispose();
            }
            shell = null;
        });
    }

    @Override
    public boolean isCanceled() {
        return canceled.get();
    }

    @Override
    public void setIndeterminate() {
        indeterminate = true;
    }

    @Override
    public void setMaximum(long newMax) {
        max = newMax;
    }

    @Override
    public void setProgress(long newDone) {
        done = newDone;
        postUpdate();
    }

    /** Changes the text over the bar (any thread). */
    public void setNote(String newNote) {
        note = newNote;
        postUpdate();
    }

    private void postUpdate() {
        if (shell != null && updatePosted.compareAndSet(false, true)) {
            asyncExec(() -> {
                updatePosted.set(false);
                update();
            });
        }
    }

    /** UI thread. */
    private void open() {
        Shell parent = owner.get();
        if (closed || shell != null || parent == null || parent.isDisposed()) {
            return;
        }
        shell = new Shell(parent, SWT.TOOL | SWT.TITLE | SWT.NO_FOCUS);
        shell.setText(Messages.getString(VIEWER_BUNDLE, "ProgressDialog.Progress"));
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 16;
        layout.marginHeight = 10;
        shell.setLayout(layout);
        noteLabel = new Label(shell, SWT.NONE);
        noteLabel.setText(note);
        GridData noteData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        // room for the notes that grow as the action goes ("Copying 5 of 10")
        noteData.widthHint = 280;
        noteLabel.setLayoutData(noteData);
        bar = new ProgressBar(shell, SWT.HORIZONTAL | (indeterminate ? SWT.INDETERMINATE : SWT.NONE));
        GridData barData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        barData.widthHint = 220;
        bar.setLayoutData(barData);
        bar.setMaximum(100);
        Button cancel = new Button(shell, SWT.PUSH);
        cancel.setText(Messages.getString(VIEWER_BUNDLE, "ProgressDialog.Cancel"));
        cancel.setData(SWTBOT_KEY, CANCEL_WIDGET_ID);
        cancel.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
        cancel.addListener(SWT.Selection, event -> {
            canceled.set(true);
            Runnable action = cancelAction;
            if (action != null) {
                action.run();
            }
            close();
        });
        update();
        shell.pack();
        Rectangle area = parent.getBounds();
        Point size = shell.getSize();
        shell.setLocation(area.x + (area.width - size.x) / 2, area.y + (area.height - size.y) / 2);
        shell.setVisible(true);
    }

    /** UI thread. */
    private void update() {
        if (shell == null || shell.isDisposed()) {
            return;
        }
        String text = note;
        if (!text.equals(noteLabel.getText())) {
            noteLabel.setText(text);
        }
        if (indeterminate) {
            return;
        }
        long total = max;
        int percent = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
        if (percent > bar.getSelection()) {
            bar.setSelection(percent);
        }
    }

    private void asyncExec(Runnable runnable) {
        if (display != null && !display.isDisposed()) {
            try {
                display.asyncExec(runnable);
            } catch (RuntimeException e) {
                // the display is being disposed
            }
        }
    }
}
