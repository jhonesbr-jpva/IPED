package iped.rcp.views.bookmarks;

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
import iped.rcp.views.SearchBarPart;

/**
 * The progress of "Add duplicates (hash)" (task T153, inventory BM-07): the
 * legacy non-modal {@code ProgressDialog} the bookmark manager opens with the
 * note "Searching Duplicates..." ({@code BookmarksManager.java:296-298}): a
 * small window that does not take the focus, opened only when the search lasts
 * longer than {@value #MILLIS_TO_POPUP} ms, with a bar (moving without an end
 * in the search of the hashes) and a cancel button, which stops the pass over
 * the documents and keeps the duplicates found until then.
 */
final class DuplicatesProgress implements BookmarkDuplicates.Progress {

    /** SWTBot id of the cancel button. */
    static final String CANCEL_WIDGET_ID = "iped.rcp.views.bookmarks.duplicates.cancel";

    /** Delay before the window pops up (legacy {@code ProgressDialog.DEFAULT_MILLIS_TO_POPUP}). */
    static final int MILLIS_TO_POPUP = 500;

    private static final String VIEWER_BUNDLE = "iped-viewer-messages";

    private final Display display;
    private final Supplier<Shell> owner;
    private final AtomicBoolean canceled = new AtomicBoolean();
    private final AtomicBoolean updatePosted = new AtomicBoolean();
    private final Runnable opener = this::open;
    private volatile boolean closed;
    private volatile boolean indeterminate;
    private volatile long max;
    private volatile long done;

    /** UI thread. */
    private Shell shell;
    private ProgressBar bar;

    DuplicatesProgress(Display display, Supplier<Shell> owner) {
        this.display = display;
        this.owner = owner;
    }

    /** Opens the window after {@value #MILLIS_TO_POPUP} ms, unless closed before. */
    void schedule() {
        asyncExec(() -> display.timerExec(MILLIS_TO_POPUP, opener));
    }

    /** Closes the window, or cancels its opening. */
    void close() {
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
        Label note = new Label(shell, SWT.NONE);
        note.setText(Messages.getString("BookmarksManager.SearchingDuplicates"));
        note.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        bar = new ProgressBar(shell, SWT.HORIZONTAL | (indeterminate ? SWT.INDETERMINATE : SWT.NONE));
        GridData barData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        barData.widthHint = 220;
        bar.setLayoutData(barData);
        bar.setMaximum(100);
        Button cancel = new Button(shell, SWT.PUSH);
        cancel.setText(Messages.getString(VIEWER_BUNDLE, "ProgressDialog.Cancel"));
        cancel.setData(SearchBarPart.SWTBOT_KEY, CANCEL_WIDGET_ID);
        cancel.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
        cancel.addListener(SWT.Selection, event -> {
            canceled.set(true);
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
        if (shell == null || shell.isDisposed() || indeterminate) {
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
