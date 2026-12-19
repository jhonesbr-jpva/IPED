package iped.rcp.viewers.part;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.apache.lucene.analysis.Analyzer;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.text.TextDocument;
import iped.rcp.viewers.text.TextParseJob;
import iped.utils.LocalizedFormat;

/**
 * The text document of the Text and Hits parts (task T129): one
 * {@link TextDocument} per stamp of the viewer coordinator, shared by both
 * parts ({@link ViewerLoadCoordinator#shared}) and parsed in a Job of its own,
 * which hands the document out as soon as the parse starts: the parts show the
 * text and the hits growing block by block, as the legacy viewer did
 * ({@code TextParser.java:257-374}). The parses run one at a time, like the
 * lock of the legacy {@code TextParser.doInBackground}
 * ({@code TextParser.java:175}); a parse whose document the coordinator closed
 * (a newer stamp) stops at its next block. The legacy non-modal progress pops
 * up after 500 ms of parsing with "Found N hits" and a cancel button
 * ({@code TextParser.java:172-194}, {@code ProgressDialog}, keys
 * {@code ProgressDialog.*} and {@code TextParserListener.*}); canceling it
 * keeps the text parsed until then, as in the legacy viewer.
 */
final class TextDocumentLoader {

    private static final Logger LOGGER = LoggerFactory.getLogger(TextDocumentLoader.class);

    /** Key of the shared document in the coordinator. */
    static final String KEY = "iped.rcp.viewers.text.document"; //$NON-NLS-1$

    /** SWTBot id of the cancel button of the progress. */
    static final String PROGRESS_CANCEL_ID = "iped.rcp.viewers.text.progress.cancel"; //$NON-NLS-1$

    /** Delay before the progress pops up (legacy {@code ProgressDialog.DEFAULT_MILLIS_TO_POPUP}). */
    static final int MILLIS_TO_POPUP = 500;

    private static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** One parse at a time (legacy {@code TextParser.lock}). */
    private static final ISchedulingRule PARSE_RULE = new ISchedulingRule() {
        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    };

    private TextDocumentLoader() {
    }

    /**
     * The shared document of {@code input}, with a reference taken for the
     * caller (give it back with {@link TextDocument#release()}). The document
     * may still be growing ({@link TextDocument#isComplete()}). Runs in the
     * load Job of a part, never on the UI thread.
     *
     * @return the document, or {@code null} when {@code input} is no longer
     *         the current input or there is no case
     * @throws OperationCanceledException when {@code monitor} is canceled
     */
    static TextDocument acquire(ViewerLoadCoordinator coordinator, ViewerInput input, ICaseSessionManager sessions,
            Display display, Supplier<Shell> parent, IProgressMonitor monitor) throws Exception {
        if (coordinator == null || input.item() == null || input.itemId() == null) {
            return null;
        }
        TextDocument document = coordinator.shared(input, KEY,
                (in, m) -> start(in, sessions, display, parent, m), monitor);
        if (document == null || !document.retain()) {
            return null;
        }
        return document;
    }

    /**
     * Starts the parse of {@code input} in its Job and waits until it hands
     * out the document (or fails before that). A caller that gives up before
     * stops the parse.
     */
    private static TextDocument start(ViewerInput input, ICaseSessionManager sessions, Display display,
            Supplier<Shell> parent, IProgressMonitor monitor) throws Exception {
        CaseSession session = sessions == null ? null : sessions.getSession();
        IPEDMultiSource multiSource = session == null ? null : session.getSource();
        if (multiSource == null) {
            throw new IllegalStateException("No case open to parse the text of " + input.itemId()); //$NON-NLS-1$
        }
        IPEDSource source = multiSource.getAtomicSourceBySourceId(input.itemId().sourceId());
        Analyzer analyzer = multiSource.getAnalyzer();

        CompletableFuture<TextDocument> started = new CompletableFuture<>();
        Job job = Job.create("Parse the text of the text viewers", //$NON-NLS-1$
                (IProgressMonitor parseMonitor) -> parse(input, source, analyzer, display, parent, started,
                        parseMonitor));
        job.setSystem(true);
        job.setPriority(Job.INTERACTIVE);
        job.setRule(PARSE_RULE);
        job.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                // a parse canceled before it ran hands out nothing
                started.completeExceptionally(new OperationCanceledException());
            }
        });
        job.schedule();
        try {
            return awaitStart(started, monitor);
        } catch (Exception | Error e) {
            // the caller gave up (or the parse failed before it started):
            // a document handed out later goes back at once, stopping the parse
            job.cancel();
            started.thenAccept(TextDocument::close);
            throw e;
        }
    }

    private static TextDocument awaitStart(CompletableFuture<TextDocument> started, IProgressMonitor monitor)
            throws Exception {
        while (true) {
            if (monitor != null && monitor.isCanceled()) {
                throw new OperationCanceledException();
            }
            try {
                return started.get(100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // check the monitor again
            } catch (CancellationException e) {
                throw new OperationCanceledException();
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Exception exception) {
                    throw exception;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw e;
            }
        }
    }

    /** The parse Job: the document goes to {@code started} when the parse starts. */
    private static IStatus parse(ViewerInput input, IPEDSource source, Analyzer analyzer, Display display,
            Supplier<Shell> parent, CompletableFuture<TextDocument> started, IProgressMonitor monitor) {
        if (monitor.isCanceled()) {
            return Status.CANCEL_STATUS;
        }
        Progress progress = new Progress(display, parent);
        progress.schedule();
        try {
            // T229: the text goes to the session folder, not to the temporary
            // folder the JVM started with (the one of the system without a
            // launcher of the fork)
            new TextParseJob(input.item(), source, analyzer, input.highlightQuery(), SessionTempFiles.folder())
                    .setTruncatedNotice(AbstractViewerPart.label("ContentViewer.TextTruncated")) //$NON-NLS-1$
                    .setUiExecutor(runnable -> asyncExec(display, runnable))
                    .run(new TextParseJob.Monitor() {
                        @Override
                        public boolean isCanceled() {
                            return monitor.isCanceled() || progress.isCanceled();
                        }

                        @Override
                        public void progress(long done, long total) {
                            progress.setProgress(done, total);
                        }

                        @Override
                        public void hitsFound(int hits) {
                            progress.setHits(hits);
                        }
                    }, started::complete);
        } catch (Exception | LinkageError e) {
            if (!started.completeExceptionally(e)) {
                // the document was handed out: it keeps the text read until the failure
                LOGGER.warn("Text of '{}' parsed only in part", input.name(), e);
            }
        } finally {
            progress.close();
        }
        return Status.OK_STATUS;
    }

    /** Posts {@code runnable} to the UI thread; nothing once the display is gone. */
    private static void asyncExec(Display display, Runnable runnable) {
        if (display.isDisposed()) {
            throw new IllegalStateException("The display is disposed"); //$NON-NLS-1$
        }
        display.asyncExec(runnable);
    }

    /**
     * Non-modal progress of a parse (legacy {@code ProgressDialog}): a small
     * window that does not take the focus, opened only when the parse lasts
     * longer than {@value TextDocumentLoader#MILLIS_TO_POPUP} ms.
     */
    private static final class Progress {

        private final Display display;
        private final Supplier<Shell> parent;
        private final AtomicBoolean canceled = new AtomicBoolean();
        private final AtomicBoolean updatePosted = new AtomicBoolean();
        private volatile boolean closed;
        private volatile long done;
        private volatile long total = -1;
        private volatile int hits = -1;
        /** UI thread. */
        private Shell shell;
        private Label note;
        private ProgressBar bar;
        private final Runnable opener = this::open;

        Progress(Display display, Supplier<Shell> parent) {
            this.display = display;
            this.parent = parent;
        }

        void schedule() {
            asyncExec(() -> display.timerExec(MILLIS_TO_POPUP, opener));
        }

        boolean isCanceled() {
            return canceled.get();
        }

        void setProgress(long newDone, long newTotal) {
            done = newDone;
            total = newTotal;
            postUpdate();
        }

        void setHits(int newHits) {
            if (newHits != hits) {
                hits = newHits;
                postUpdate();
            }
        }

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
            Shell owner = parent.get();
            if (closed || shell != null || owner == null || owner.isDisposed()) {
                return;
            }
            shell = new Shell(owner, SWT.TOOL | SWT.TITLE | SWT.NO_FOCUS);
            shell.setText(Messages.getString(VIEWER_BUNDLE, "ProgressDialog.Progress")); //$NON-NLS-1$
            GridLayout layout = new GridLayout(1, false);
            layout.marginWidth = 16;
            layout.marginHeight = 10;
            shell.setLayout(layout);
            note = new Label(shell, SWT.NONE);
            note.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            bar = new ProgressBar(shell, SWT.HORIZONTAL);
            GridData barData = new GridData(SWT.FILL, SWT.CENTER, true, false);
            barData.widthHint = 220;
            bar.setLayoutData(barData);
            bar.setMaximum(100);
            Button cancel = new Button(shell, SWT.PUSH);
            cancel.setText(Messages.getString(VIEWER_BUNDLE, "ProgressDialog.Cancel")); //$NON-NLS-1$
            cancel.setData(AbstractViewerPart.SWTBOT_KEY, PROGRESS_CANCEL_ID);
            cancel.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
            cancel.addListener(SWT.Selection, event -> {
                canceled.set(true);
                close();
            });
            update();
            shell.pack();
            Rectangle area = owner.getBounds();
            Point size = shell.getSize();
            shell.setLocation(area.x + (area.width - size.x) / 2, area.y + (area.height - size.y) / 2);
            shell.setVisible(true);
        }

        /** UI thread. */
        private void update() {
            if (shell == null || shell.isDisposed()) {
                return;
            }
            int found = hits;
            String text = found <= 0 ? Messages.getString(VIEWER_BUNDLE, "ProgressDialog.Searching") //$NON-NLS-1$
                    : AbstractViewerPart.label("TextParserListener.Found") + " " + LocalizedFormat.format(found) //$NON-NLS-1$ //$NON-NLS-2$
                            + " " + AbstractViewerPart.label("TextParserListener.hits"); //$NON-NLS-1$ //$NON-NLS-2$
            if (!text.equals(note.getText())) {
                note.setText(text);
                note.requestLayout();
            }
            long max = total;
            int percent = max > 0 ? (int) Math.min(100, done * 100 / max) : 0;
            if (percent > bar.getSelection()) {
                bar.setSelection(percent);
            }
        }

        private void asyncExec(Runnable runnable) {
            if (!display.isDisposed()) {
                try {
                    display.asyncExec(runnable);
                } catch (RuntimeException e) {
                    // the display is being disposed
                }
            }
        }
    }
}
