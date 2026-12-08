package iped.rcp.viewers.part;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.ILazyContentProvider;
import org.eclipse.jface.viewers.StyledCellLabelProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.jface.viewers.ViewerCell;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.text.TextDocument;
import iped.utils.LocalizedFormat;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Hits part (legacy "Ocorrências" dock, {@code App.Hits}; task T129, inventory
 * VW-01, VW-36): the hits of the query in the text of the selected item, one
 * row per hit with its fragment and the terms of the query highlighted, in a
 * virtual {@link TableViewer}, and the number of hits in the label of the part.
 *
 * <ul>
 * <li>the hits are those of the {@link TextDocument} the Text part shows for
 * the same stamp of the viewer coordinator (one parse for both parts,
 * {@link TextDocumentLoader}); this part loads it for every input with
 * highlight terms, whichever tab is visible, as the legacy hits list filled
 * while the Text dock was hidden ({@code ViewerController.java:303}); the rows
 * of each block come while the parse goes on, as the legacy rows were inserted
 * hit by hit ({@code TextParser.java:353-355});</li>
 * <li>the label is the legacy dock title: "No hits" for a new item
 * ({@code ResultTableListener.java:138}, key {@code AppListener.NoHits}) until
 * a hit is found, then "N hits" ({@code TextParserListener.java:64} for every
 * hit, {@code TextParser.java:166} at the end of the parse, key
 * {@code TextParserListener.hits}, here with the space the legacy title
 * lost);</li>
 * <li>the current hit of the document is the selected row: the first one as
 * soon as it is found (legacy auto-selection,
 * {@code TextParserListener.java:57-62}), then the one chosen here or with
 * previous/next in the Text part;</li>
 * <li>choosing a row brings the Text part forward and scrolls it to the hit
 * ({@link TextHitGoto}; legacy {@code HitsTableListener} and
 * {@code ViewerController.changeToViewer}), without taking the focus from the
 * list, so the arrow keys keep moving through the hits.</li>
 * </ul>
 */
public class HitsViewerPart {

    private static final Logger LOGGER = LoggerFactory.getLogger(HitsViewerPart.class);

    /** e4 id of this part. */
    public static final String PART_ID = "iped.rcp.viewers.part.hits"; //$NON-NLS-1$

    /** SWTBot widget id of the hits table (task T126). */
    public static final String TABLE_WIDGET_ID = "iped.rcp.viewers.hits.table"; //$NON-NLS-1$

    /** e4 id of the Text part. */
    static final String TEXT_PART_ID = "iped.rcp.viewers.part.text"; //$NON-NLS-1$

    /** Most characters of a fragment a row shows. */
    static final int MAX_ROW_CHARS = 1_000;

    /** Characters a row shows before the first highlighted term of a fragment longer than a row. */
    private static final int ROW_CONTEXT_CHARS = 100;

    private static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    @Inject
    private MPart part;

    @Inject
    private MWindow window;

    @Inject
    private EPartService partService;

    @Inject
    private ICaseSessionManager sessions;

    private Display display;
    private TableViewer viewer;
    private Table table;
    private ViewerLoadCoordinator coordinator;
    private final ViewerLoadCoordinator.Listener coordinatorListener = new CoordinatorListener();
    private final IntConsumer hitListener = this::currentHitChanged;

    private final Consumer<TextDocument.State> growthListener = this::grown;

    /** UI thread. */
    private Job loadJob;
    private long loadStamp = -1;
    /** The listed document (with a reference), its stamp and the state whose hits are the rows. */
    private TextDocument document;
    private long documentStamp = -1;
    private TextDocument.State listedState;
    private long gotoNonce;
    private boolean disposed;

    @PostConstruct
    public void createComposite(Composite parent) {
        display = parent.getDisplay();
        parent.setLayout(new FillLayout());
        viewer = new TableViewer(parent,
                SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE | SWT.VIRTUAL | SWT.H_SCROLL | SWT.V_SCROLL);
        table = viewer.getTable();
        table.setData(AbstractViewerPart.SWTBOT_KEY, TABLE_WIDGET_ID);
        // legacy: no header (HitsTable), the number and the fragment
        table.setHeaderVisible(false);
        viewer.setUseHashlookup(false);
        viewer.setContentProvider(new LazyHits());

        TableViewerColumn number = new TableViewerColumn(viewer, SWT.RIGHT);
        number.getColumn().setWidth(50);
        number.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return Integer.toString((Integer) element + 1);
            }
        });
        TableViewerColumn content = new TableViewerColumn(viewer, SWT.LEFT);
        content.getColumn().setWidth(2_000);
        content.getColumn().setText(Messages.getString(VIEWER_BUNDLE, "HitsTableModel.ContentHits")); //$NON-NLS-1$
        content.setLabelProvider(new FragmentLabels());
        viewer.setItemCount(0);

        table.addListener(SWT.Selection, event -> rowChosen());

        coordinator = ViewerLoadCoordinator.forWindow(window);
        // replays the current state: the selection may predate this part
        coordinator.addListener(coordinatorListener);
    }

    // ------------------------------------------------------------------
    // inputs

    private void inputPending() {
        cancelLoad();
        showDocument(null, -1);
    }

    private void inputChanged(ViewerInput input) {
        if (disposed) {
            return;
        }
        if ((document != null && documentStamp == input.stamp()) || (loadJob != null && loadStamp == input.stamp())) {
            return; // already listed or being loaded
        }
        cancelLoad();
        showDocument(null, -1);
        if (input.isEmpty() || input.item() == null || !input.hasHits()) {
            return;
        }
        loadStamp = input.stamp();
        ViewerLoadCoordinator owner = coordinator;
        Job job = Job.create("Load the hits of the text viewer", //$NON-NLS-1$
                (IProgressMonitor monitor) -> load(owner, input, monitor));
        job.setSystem(true);
        job.setPriority(Job.INTERACTIVE);
        loadJob = job;
        job.schedule();
    }

    private IStatus load(ViewerLoadCoordinator owner, ViewerInput input, IProgressMonitor monitor) {
        TextDocument loaded;
        try {
            loaded = TextDocumentLoader.acquire(owner, input, sessions, display, this::progressParent, monitor);
        } catch (OperationCanceledException e) {
            return Status.CANCEL_STATUS;
        } catch (Exception | LinkageError e) {
            if (!monitor.isCanceled()) {
                LOGGER.warn("Could not list the hits of '{}'", input.name(), e);
            }
            return Status.CANCEL_STATUS;
        }
        if (loaded == null) {
            return Status.CANCEL_STATUS;
        }
        boolean posted = false;
        if (!monitor.isCanceled() && !display.isDisposed()) {
            try {
                display.asyncExec(() -> loaded(input, loaded));
                posted = true;
            } catch (RuntimeException e) {
                // the display is being disposed
            }
        }
        if (!posted) {
            loaded.release();
        }
        return Status.OK_STATUS;
    }

    /** UI thread. */
    private void loaded(ViewerInput input, TextDocument loaded) {
        if (disposed || table.isDisposed() || input.stamp() != loadStamp || !coordinator.isCurrent(input)
                || (document != null && documentStamp == input.stamp())) {
            loaded.release();
            return;
        }
        loadJob = null;
        showDocument(loaded, input.stamp());
    }

    private void cancelLoad() {
        Job job = loadJob;
        loadJob = null;
        loadStamp = -1;
        if (job != null) {
            job.cancel();
        }
    }

    /** Shell of the parse progress. UI thread. */
    private Shell progressParent() {
        return table == null || table.isDisposed() ? null : table.getShell();
    }

    // ------------------------------------------------------------------
    // list

    /** Lists the hits of {@code shown} (taking over its reference), or nothing. UI thread. */
    private void showDocument(TextDocument shown, long stamp) {
        TextDocument old = document;
        if (old == null && shown == null && part != null && table.getItemCount() == 0) {
            updateLabel();
            return;
        }
        if (old != null) {
            old.removeHitListener(hitListener);
            old.removeGrowthListener(growthListener);
        }
        document = shown;
        documentStamp = shown == null ? -1 : stamp;
        listedState = shown == null ? null : shown.state();
        if (!table.isDisposed()) {
            table.deselectAll();
            viewer.setInput(shown);
            viewer.setItemCount(listedState == null ? 0 : listedState.hitCount());
            table.clearAll();
            if (shown != null) {
                shown.addHitListener(hitListener);
                // the hits of the blocks the parse appends from now on
                shown.addGrowthListener(growthListener);
                selectRow(shown.currentHit());
            }
        }
        if (old != null) {
            old.release();
        }
        updateLabel();
    }

    /** The parse appended blocks to the listed document: their hits become rows. UI thread. */
    private void grown(TextDocument.State state) {
        if (disposed || table.isDisposed() || document == null || listedState == null
                || state.version() <= listedState.version()) {
            return;
        }
        int before = listedState.hitCount();
        listedState = state;
        if (state.hitCount() > before) {
            // a virtual table: only the new rows are added
            viewer.setItemCount(state.hitCount());
            int current = document.currentHit();
            if (current >= before && current < state.hitCount()) {
                selectRow(current);
            }
        }
        updateLabel();
    }

    /**
     * Legacy dock title: "No hits" for a new item until a hit is found, then
     * the number of hits (also "0 hits" once a parse without hits ended,
     * {@code TextParser.java:166}).
     */
    private void updateLabel() {
        if (part == null) {
            return;
        }
        TextDocument.State state = document == null ? null : listedState;
        String text = state == null || (state.hitCount() == 0 && !state.isComplete())
                ? AbstractViewerPart.label("AppListener.NoHits") //$NON-NLS-1$
                : LocalizedFormat.format(state.hitCount()) + " " //$NON-NLS-1$
                        + AbstractViewerPart.label("TextParserListener.hits"); //$NON-NLS-1$
        if (!text.equals(part.getLabel())) {
            part.setLabel(text);
        }
    }

    private void selectRow(int hit) {
        if (hit < 0 || hit >= table.getItemCount()) {
            table.deselectAll();
            return;
        }
        if (table.getSelectionIndex() != hit) {
            table.setSelection(hit);
        }
        table.showSelection();
    }

    /** The current hit of the document changed (here or in the Text part). UI thread. */
    private void currentHitChanged(int hit) {
        if (!disposed && !table.isDisposed()) {
            selectRow(hit);
        }
    }

    /** The user chose a row: it becomes the current hit, shown in the Text part brought forward. */
    private void rowChosen() {
        TextDocument shown = document;
        int hit = table.getSelectionIndex();
        if (shown == null || listedState == null || hit < 0 || hit >= listedState.hitCount()) {
            return;
        }
        shown.setCurrentHit(hit);
        if (window.getContext() != null) {
            window.getContext().set(TextHitGoto.KEY, new TextHitGoto(documentStamp, hit, ++gotoNonce));
        }
        MPart textPart = partService.findPart(TEXT_PART_ID);
        if (textPart != null) {
            try {
                // legacy changeToViewer(textViewer): the Text dock to the front, the focus stays here
                partService.bringToTop(textPart);
            } catch (RuntimeException e) {
                LOGGER.debug("Could not bring the Text part forward: {}", e.toString());
            }
        }
    }

    // ------------------------------------------------------------------

    @PreDestroy
    public void dispose() {
        disposed = true;
        if (coordinator != null) {
            coordinator.removeListener(coordinatorListener);
        }
        cancelLoad();
        TextDocument old = document;
        document = null;
        documentStamp = -1;
        listedState = null;
        if (old != null) {
            old.removeHitListener(hitListener);
            old.removeGrowthListener(growthListener);
            old.release();
        }
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** The listed document, or {@code null}. */
    public TextDocument shownDocument() {
        return document;
    }

    /** Whether the rows are the hits of the whole parse of the listed document (no more block to come). */
    public boolean isListingComplete() {
        return document != null && listedState != null && listedState.isComplete();
    }

    /** The stamp of the listed document, -1 without one. */
    public long shownStamp() {
        return documentStamp;
    }

    /** The table of the hits. */
    public Table table() {
        return table;
    }

    /**
     * The text and the highlighted ranges a row shows for hit {@code hit}: the
     * fragment with its blanks and line breaks collapsed into single spaces, as
     * the legacy HTML rows showed it, cut at {@link #MAX_ROW_CHARS} characters
     * (from a little before the first highlighted term when the fragment is
     * longer than that).
     */
    public static Row row(TextDocument document, int hit) {
        int start = document.hitStart(hit);
        int end = document.hitEnd(hit);
        int firstMatch = document.firstMatchEndingAfter(start);
        int from = start;
        if (end - start > MAX_ROW_CHARS && firstMatch < document.matchCount()) {
            int matchStart = document.matchStart(firstMatch);
            if (matchStart < end && matchStart - start > MAX_ROW_CHARS - 2 * ROW_CONTEXT_CHARS) {
                from = Math.max(start, matchStart - ROW_CONTEXT_CHARS);
            }
        }
        int to = Math.min(end, from + MAX_ROW_CHARS);
        String raw = document.text(from, to - from);

        // collapse the blanks, keeping where each character went
        StringBuilder text = new StringBuilder(raw.length());
        int[] position = new int[raw.length() + 1];
        boolean blank = true; // drops the blanks at the start
        for (int i = 0; i < raw.length(); i++) {
            position[i] = text.length();
            char c = raw.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c) || Character.isSpaceChar(c)) {
                if (!blank) {
                    text.append(' ');
                    blank = true;
                }
            } else {
                text.append(c);
                blank = false;
            }
        }
        position[raw.length()] = text.length();
        while (text.length() > 0 && text.charAt(text.length() - 1) == ' ') {
            text.setLength(text.length() - 1);
        }

        List<int[]> highlights = new ArrayList<>();
        for (int m = firstMatch; m < document.matchCount() && document.matchStart(m) < to; m++) {
            int matchFrom = Math.max(document.matchStart(m), from) - from;
            int matchTo = Math.min(document.matchEnd(m), to) - from;
            int rowFrom = Math.min(position[matchFrom], text.length());
            int rowTo = Math.min(position[matchTo], text.length());
            if (rowTo > rowFrom) {
                highlights.add(new int[] { rowFrom, rowTo - rowFrom });
            }
        }
        return new Row(text.toString(), highlights);
    }

    /**
     * What a row shows.
     *
     * @param text       the text of the row
     * @param highlights the highlighted ranges, {@code {start, length}} in
     *                   {@code text}, ascending
     */
    public record Row(String text, List<int[]> highlights) {
    }

    // ------------------------------------------------------------------

    /** Rows of a virtual table: the elements are the hit indexes. */
    private final class LazyHits implements ILazyContentProvider {
        @Override
        public void updateElement(int index) {
            viewer.replace(Integer.valueOf(index), index);
        }

        @Override
        public void inputChanged(Viewer changed, Object oldInput, Object newInput) {
            // the rows are counted by showDocument
        }
    }

    /** The fragment of a hit with the terms highlighted (legacy yellow highlight). */
    private final class FragmentLabels extends StyledCellLabelProvider {
        @Override
        public void update(ViewerCell cell) {
            TextDocument shown = document;
            int hit = (Integer) cell.getElement();
            if (shown == null || hit < 0 || hit >= shown.hitCount()) {
                cell.setText(""); //$NON-NLS-1$
                cell.setStyleRanges(null);
                super.update(cell);
                return;
            }
            Row row = row(shown, hit);
            StyleRange[] styles = new StyleRange[row.highlights().size()];
            for (int i = 0; i < styles.length; i++) {
                int[] range = row.highlights().get(i);
                styles[i] = new StyleRange(range[0], range[1], TextViewerPart.SwtTextViewer.HIT_FOREGROUND,
                        TextViewerPart.SwtTextViewer.HIT_BACKGROUND);
            }
            cell.setText(row.text());
            cell.setStyleRanges(styles);
            super.update(cell);
        }
    }

    private final class CoordinatorListener implements ViewerLoadCoordinator.Listener {
        @Override
        public void inputChanged(ViewerInput input) {
            HitsViewerPart.this.inputChanged(input);
        }

        @Override
        public void inputPending(long stamp, String originPartId) {
            HitsViewerPart.this.inputPending();
        }
    }
}
