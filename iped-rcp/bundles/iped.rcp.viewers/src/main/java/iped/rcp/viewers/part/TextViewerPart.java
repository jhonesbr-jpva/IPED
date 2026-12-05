package iped.rcp.viewers.part;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.custom.LineStyleEvent;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.text.TextDocument;
import iped.rcp.viewers.text.TextDocumentContent;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * Text part (legacy "Texto" viewer, {@code ATextViewer}/{@code TextViewer}),
 * in SWT on the base of the viewer parts (task T129, inventory VW-01, VW-36):
 * the parsed text of any item in a {@link StyledText} over the temporary file
 * of the shared {@link TextDocument}, without the 2,000,000-character cut of
 * the bridged viewer, with the terms of the hits highlighted (yellow; the
 * current hit orange) and previous/next hit in the chrome.
 *
 * <ul>
 * <li>the document is the one of the Hits part for the same stamp
 * ({@link TextDocumentLoader}); the part loads it even while it is not the
 * visible tab when the input has hits, as the legacy viewer did to fill the
 * hits list ({@link #loadsWhenHidden}, {@code ViewerController.java:303},
 * inventory VW-36);</li>
 * <li>once shown, the text scrolls to the current hit — the first one after the
 * parse (legacy auto-selection of the first hit), then the one chosen in the
 * Hits part ({@link TextHitGoto}) or with previous/next;</li>
 * <li>Ctrl+C (and Ctrl+Insert) copies the whole lines of the selection, or the
 * line of the caret, each followed by CRLF, as the legacy viewer copied its
 * selected rows ({@code ATextViewer.java:256-275}).</li>
 * </ul>
 */
public class TextViewerPart extends AbstractViewerPart {

    private SwtTextViewer textViewer;

    @Override
    protected void registerViewers(SwtMultiViewer multiViewer) {
        textViewer = new SwtTextViewer(this::coordinator);
        multiViewer.addViewer(textViewer);
    }

    /** Legacy: the text viewer loaded while hidden when there were hits, to fill the hits list. */
    @Override
    protected boolean loadsWhenHidden(ViewerInput input) {
        return input.hasHits();
    }

    /**
     * Shows the hit the user chose in the {@link HitsViewerPart}: at once when
     * this part shows the document of that stamp, else as soon as it does.
     */
    @Inject
    @Optional
    public void onHitGoto(@Named(TextHitGoto.KEY) @Optional TextHitGoto target) {
        if (target != null && textViewer != null) {
            textViewer.goTo(target);
        }
    }

    /** The text viewer (SWTBot probe). UI thread. */
    public SwtTextViewer textViewer() {
        return textViewer;
    }

    /**
     * The SWT text viewer of the part. Supports every type (legacy
     * {@code ATextViewer.isSupportedType}).
     */
    public static final class SwtTextViewer implements ContentViewer, HitNavigator {

        private static final Logger LOGGER = LoggerFactory.getLogger(SwtTextViewer.class);

        /** SWTBot id of the text widget. */
        public static final String TEXT_WIDGET_ID = "iped.rcp.viewers.text.content"; //$NON-NLS-1$

        /*
         * Colors without a device hold no system resource (SWT 4.17 and later):
         * shared constants, never disposed.
         */
        /** Highlight of the terms of the hits (legacy {@code ATextViewer.HIGHLIGHT_START_TAG}: black on yellow). */
        static final Color HIT_BACKGROUND = new Color(255, 255, 0);
        /** Highlight of the terms of the current hit. */
        static final Color CURRENT_HIT_BACKGROUND = new Color(255, 165, 0);
        static final Color HIT_FOREGROUND = new Color(0, 0, 0);

        private final Supplier<ViewerLoadCoordinator> coordinator;
        private ViewerHost host;
        private StyledText text;
        private final TextDocumentContent emptyContent = new TextDocumentContent(TextDocument.empty());
        /** Document prepared for a stamp and not shown yet, with its reference. */
        private volatile Prepared prepared;
        /** UI thread: the shown document (with a reference) and its stamp. */
        private TextDocument shown;
        private long shownStamp = -1;
        private TextHitGoto pendingGoto;
        private final IntConsumer hitListener = this::revealHit;

        private record Prepared(long stamp, TextDocument document) {
        }

        /**
         * @param coordinator the coordinator of the part, asked for the shared
         *                    document of each input
         */
        public SwtTextViewer(Supplier<ViewerLoadCoordinator> coordinator) {
            this.coordinator = coordinator;
        }

        @Override
        public String id() {
            return "text"; //$NON-NLS-1$
        }

        @Override
        public boolean supports(String mediaType) {
            return true;
        }

        @Override
        public Control createControl(Composite parent, ViewerHost viewerHost) {
            this.host = viewerHost;
            text = new StyledText(parent, SWT.MULTI | SWT.H_SCROLL | SWT.V_SCROLL | SWT.READ_ONLY);
            text.setData(SWTBOT_KEY, TEXT_WIDGET_ID);
            text.setFont(JFaceResources.getTextFont());
            text.setContent(emptyContent);
            text.addLineStyleListener(this::lineStyles);
            // whole lines on the clipboard instead of the characters of the selection
            text.setKeyBinding('C' | SWT.MOD1, SWT.NULL);
            text.setKeyBinding(SWT.INSERT | SWT.MOD1, SWT.NULL);
            text.addListener(SWT.KeyDown, this::keyDown);
            return text;
        }

        @Override
        public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
            releasePrepared();
            ICaseSessionManager sessions = host.getService(ICaseSessionManager.class);
            TextDocument document = TextDocumentLoader.acquire(coordinator.get(), input, sessions,
                    host.getDisplay(), () -> text.isDisposed() ? null : text.getShell(), monitor);
            if (document == null) {
                throw new OperationCanceledException();
            }
            if (monitor.isCanceled()) {
                // superseded while parsing: nobody will show it from here
                document.release();
                throw new OperationCanceledException();
            }
            prepared = new Prepared(input.stamp(), document);
        }

        @Override
        public void show(ViewerInput input) {
            Prepared ready = prepared;
            prepared = null;
            TextDocument document;
            if (ready != null && ready.stamp() == input.stamp()) {
                document = ready.document();
            } else {
                if (ready != null) {
                    ready.document().release();
                }
                document = null;
            }
            install(document, input.stamp());
        }

        private void install(TextDocument document, long stamp) {
            TextDocument old = shown;
            if (old != null) {
                old.removeHitListener(hitListener);
            }
            shown = document;
            shownStamp = document == null ? -1 : stamp;
            text.setContent(document == null ? emptyContent : new TextDocumentContent(document));
            if (old != null) {
                old.release();
            }
            if (document == null) {
                return;
            }
            document.addHitListener(hitListener);
            TextHitGoto target = pendingGoto;
            pendingGoto = null;
            if (target != null && target.stamp() == stamp && target.hit() < document.hitCount()) {
                document.setCurrentHit(target.hit());
            }
            text.setTopIndex(0);
            revealHit(document.currentHit());
        }

        @Override
        public void clear() {
            releasePrepared();
            pendingGoto = null;
            if (text != null && !text.isDisposed()) {
                install(null, -1);
            }
        }

        @Override
        public void dispose() {
            clear();
        }

        private void releasePrepared() {
            Prepared old = prepared;
            prepared = null;
            if (old != null) {
                old.document().release();
            }
        }

        // ------------------------------------------------------------------
        // hits

        @Override
        public HitNavigator hits() {
            return this;
        }

        /** Legacy {@code getHitsSupported() == 0}: previous/next only with highlight terms. */
        @Override
        public int support() {
            return SUPPORT_QUERY_HITS;
        }

        /** Next or previous hit, without wrapping (legacy {@code ATextViewer.scrollToNextHit}). */
        @Override
        public void next(boolean forward) {
            TextDocument document = shown;
            if (document == null || document.hitCount() == 0) {
                return;
            }
            int current = document.currentHit();
            int target = forward ? Math.min(current + 1, document.hitCount() - 1) : Math.max(current - 1, 0);
            if (target != current) {
                document.setCurrentHit(target);
            } else {
                revealHit(target);
            }
        }

        /** Shows the hit chosen in the Hits part, now or once the document of its stamp is shown. UI thread. */
        void goTo(TextHitGoto target) {
            TextDocument document = shown;
            if (document != null && target.stamp() == shownStamp) {
                if (target.hit() >= 0 && target.hit() < document.hitCount()) {
                    if (document.currentHit() == target.hit()) {
                        revealHit(target.hit());
                    } else {
                        document.setCurrentHit(target.hit());
                    }
                }
            } else {
                pendingGoto = target;
            }
        }

        /** Scrolls so that hit {@code hit} is visible, a third down the view, and redraws the highlight. */
        private void revealHit(int hit) {
            TextDocument document = shown;
            if (text == null || text.isDisposed()) {
                return;
            }
            if (document == null || hit < 0 || hit >= document.hitCount()) {
                text.redraw();
                return;
            }
            int start = document.hitStart(hit);
            int line = document.lineAtOffset(start);
            int visible = Math.max(1, text.getClientArea().height / Math.max(1, text.getLineHeight()));
            text.setTopIndex(Math.max(0, line - visible / 3));
            // the caret at the start of the hit scrolls it into view horizontally
            text.setSelection(start);
            text.showSelection();
            text.redraw();
        }

        /** Highlight of the visible lines: the terms of every fragment, those of the current hit in orange. */
        private void lineStyles(LineStyleEvent event) {
            TextDocument document = shown;
            if (document == null || document.matchCount() == 0) {
                return;
            }
            int lineStart = event.lineOffset;
            int lineEnd = lineStart + event.lineText.length();
            int current = document.currentHit();
            int currentStart = current < 0 ? -1 : document.hitStart(current);
            int currentEnd = current < 0 ? -1 : document.hitEnd(current);
            List<StyleRange> styles = new ArrayList<>();
            for (int m = document.firstMatchEndingAfter(lineStart); m < document.matchCount(); m++) {
                int start = document.matchStart(m);
                if (start >= lineEnd) {
                    break;
                }
                int from = Math.max(start, lineStart);
                int to = Math.min(document.matchEnd(m), lineEnd);
                if (to <= from) {
                    continue;
                }
                boolean inCurrent = start >= currentStart && start < currentEnd;
                styles.add(new StyleRange(from, to - from, HIT_FOREGROUND,
                        inCurrent ? CURRENT_HIT_BACKGROUND : HIT_BACKGROUND));
            }
            event.styles = styles.toArray(new StyleRange[0]);
        }

        // ------------------------------------------------------------------
        // copy

        private void keyDown(Event event) {
            if ((event.stateMask & SWT.MOD1) != 0 && (event.keyCode == 'c' || event.keyCode == SWT.INSERT)) {
                event.doit = false;
                copySelectedLines();
            }
        }

        /**
         * Puts the whole lines of the selection (the line of the caret without
         * a selection) on the clipboard, each followed by CRLF. UI thread.
         *
         * @return the copied text, empty when nothing was copied
         */
        public String copySelectedLines() {
            TextDocument document = shown;
            if (document == null || text.isDisposed()) {
                return ""; //$NON-NLS-1$
            }
            Point selection = text.getSelection();
            int first = document.lineAtOffset(selection.x);
            int last = document.lineAtOffset(selection.y > selection.x ? selection.y - 1 : selection.y);
            String copy = document.copyLines(first, last);
            if (copy.isEmpty()) {
                return copy;
            }
            Clipboard clipboard = new Clipboard(text.getDisplay());
            try {
                clipboard.setContents(new Object[] { copy }, new Transfer[] { TextTransfer.getInstance() });
            } catch (SWTError e) {
                // another process holds the system clipboard (SWT already retried)
                LOGGER.warn("Could not put the text lines on the clipboard", e);
                return ""; //$NON-NLS-1$
            } finally {
                clipboard.dispose();
            }
            return copy;
        }

        // ------------------------------------------------------------------
        // probes (SWTBot) — UI thread

        /** The shown document, or {@code null}. */
        public TextDocument shownDocument() {
            return shown;
        }

        /**
         * Shows {@code document}, built outside the load pipeline, as the
         * content of stamp {@code stamp}, taking over one of its references
         * (the large text probe of the SWTBot tests).
         */
        public void showDocument(TextDocument document, long stamp) {
            releasePrepared();
            pendingGoto = null;
            install(document, stamp);
        }

        /** The stamp of the shown document, -1 without one. */
        public long shownStamp() {
            return shownStamp;
        }

        /** The text widget. */
        public StyledText styledText() {
            return text;
        }
    }
}
