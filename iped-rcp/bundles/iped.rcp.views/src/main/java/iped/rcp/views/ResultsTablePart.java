package iped.rcp.views;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.search.Query;
import org.apache.lucene.store.AlreadyClosedException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.CellText;
import iped.rcp.core.items.ItemIcons;
import iped.rcp.core.items.LegacyIcons;
import iped.rcp.core.metadata.AutoManagedColumns;
import iped.rcp.core.search.QueryHighlights;
import iped.rcp.core.search.QueryHighlights.Span;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.ResultSorter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;

import iped.rcp.core.filters.FilterStateService;
import iped.rcp.views.bookmarks.BookmarkChips;
import iped.rcp.views.common.ExternalOpenUi;
import iped.rcp.views.common.IconSizes;
import iped.rcp.views.common.ItemIconImages;
import iped.rcp.views.common.SelectAllKey;
import iped.rcp.views.common.SwtImageData;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Results table part (task T017, FR-007, research R12): SWT virtual table
 * over the active {@link ResultSet} ({@code MultiSearchResult} backing) with
 * lazy row fetch from the Lucene stored fields, engine-side sorting off the
 * UI thread, legacy checkbox semantics (checked state lives in the bookmarks
 * model) and selection publication through {@code ESelectionService}
 * (data-model {@code SelectionContext}). With the option of the columns
 * dialog on, the columns follow each search (task T162,
 * {@link AutoManagedColumns}). Since task T106 the gallery and the table
 * select each other's rows ({@link ResultSelectionLink}) and share the keys
 * that act on the highlighted items ({@link ResultKeyActions}). Since task
 * T110 the cells render as the legacy {@code TableCellRenderer}: the icon of
 * each item beside its name ({@link ItemIcons}), the hits of the query marked
 * in the name ({@link QueryHighlights}) and the bookmarks as chips in their
 * colors ({@link BookmarkChips}). Since task T164 the sort chosen on a column
 * header follows every new result set ({@link SearchService} puts the sort
 * keys of the session back on it), and the sort indicator always shows the
 * order of the listed result set. Since task T168 the rows, their checks and
 * every action on the highlighted rows resolve by position against the result
 * set the table lists ({@link SelectionCarry}), painted or not, and a new
 * result set keeps highlighted what the legacy table kept: nothing after a new
 * search or filter (the viewers empty), the lead item after a sort, every
 * highlighted item after a near-live refresh. Since task T169 the characters
 * typed in the table search the column the rows are sorted by, as the legacy
 * type-to-find ({@link TypeToFind}). Since task T170 the context menu is
 * built by {@link ResultMenu}, which the gallery opens too. Since task T151
 * the active item of a selection is the item of the row the user acted on
 * last (the lead, as the legacy {@code ResultTableListener} shows the lead
 * row in the viewers), and the field columns move by dragging their headers,
 * as the columns of the legacy {@code JTable} do ({@link #onColumnMoved}).
 * Since task T186 each cell shows the text of the legacy
 * {@code ResultTableModel.getValueAt} ({@link CellText}): the dates of a file
 * in the format of the catalog, the numbers in the localized format, several
 * values sorted and cut at the tenth, the binary values and the localized
 * categories; the type-to-find compares that text. Since task T187 Ctrl and
 * the right button on a cell open the menu of its value in place of the
 * context menu ({@link CellValueMenu}), and the right button on the header of
 * a column the list of its values with their counts and a search
 * ({@link ColumnHeaderFilters}); both filters go to the column filters of the
 * table, and the header of each filtered column shows the filter icon. Since
 * task T263 a selection of the time chart or of the map highlights every row
 * of its items, the rows of the timeline view included, in slices of the UI
 * thread ({@link #onExternalSelection}).
 */
public class ResultsTablePart {

    /** SWTBot widget id (consumed by TriageFlowTest - T014). */
    public static final String TABLE_WIDGET_ID = "iped.rcp.views.results.table";

    /**
     * Table data key holding the generation ({@code Long}) of the newest
     * result set whose automatic columns (task T162) are settled: applied,
     * left as they were or skipped. Lets the SWTBot tests wait until the
     * columns stop changing after a search.
     */
    public static final String COLUMNS_GENERATION_KEY = "iped.rcp.views.results.columnsGeneration";

    /**
     * SWTBot id of the "open view file" item of the context menu (task T127),
     * which the gallery opens too since task T170 ({@link ResultMenu}).
     */
    public static final String OPEN_VIEW_FILE_WIDGET_ID = ResultMenu.OPEN_VIEW_FILE_WIDGET_ID;

    /**
     * Row data key holding the hits marked in the name cell, a
     * {@code List<QueryHighlights.Span>} (task T110); absent when the name has
     * no hit.
     */
    public static final String NAME_HITS_KEY = "iped.rcp.views.results.nameHits";

    /**
     * Row data key holding the chips of the bookmark cell, a
     * {@code List<BookmarkChips.Chip>} (task T110); absent when the item has no
     * bookmark.
     */
    public static final String BOOKMARK_CHIPS_KEY = "iped.rcp.views.results.bookmarkChips";

    /**
     * Family of the Jobs of the type-to-find searches (task T169): the SWTBot
     * tests wait for them.
     */
    public static final Object TYPE_TO_FIND_FAMILY = new Object();

    /**
     * Family of the Jobs that resolve the rows of a selection of the
     * specialized views ({@link #onExternalSelection}): the SWTBot tests wait
     * for them (review of the wave 3 integration). Since task T263 such a Job
     * lasts until the table highlighted the rows (or gave the highlight up),
     * so waiting for the family waits for the highlight too.
     */
    public static final Object SPECIALIZED_SELECTION_FAMILY = new Object();

    /**
     * Longest time a slice of the highlight of a selection of the specialized
     * views takes on the UI thread (task T263, {@link SpecializedHighlight}):
     * the slices leave the UI thread to the events waiting between them, so
     * it is never held near the limit of 1 s of the task.
     */
    private static final long SPECIALIZED_SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(200);

    /**
     * Rows a slice of that highlight gives the widget in one call, between two
     * looks at the clock (task T263): in the order of the rows, a few at a
     * time, which measured best on Windows (see {@link SpecializedHighlight}).
     */
    private static final int SPECIALIZED_STEP = 256;

    /** Whether SWT runs on Windows, where the highlight of a row has the cost {@link SpecializedHighlight} avoids. */
    private static final boolean WIN32 = "win32".equals(SWT.getPlatform());

    /** Width of the row number column, which also holds the check box. */
    private static final int ROW_COLUMN_WIDTH = 70;

    private static final Logger LOGGER = LoggerFactory.getLogger(ResultsTablePart.class);

    @Inject
    private SearchService searchService;

    @Inject
    private BookmarkService bookmarkService;

    @Inject
    private FilterStateService filterState;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private ESelectionService selectionService;

    @Inject
    private org.eclipse.e4.ui.model.application.MApplication application;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private MPart part;

    @Inject
    private IEventBroker eventBroker;

    /** The topics of the table (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    private Table table;
    private ResultColumns columns;
    private List<String> visibleFields = new ArrayList<>();

    /** Last width of each field's column, kept while it is hidden (legacy {@code ColumnsManagerUI.lastWidths}). */
    private final Map<String, Integer> lastWidths = new HashMap<>();

    /** A column moved by its header waits to be made again in its new place (task T151). UI thread. */
    private boolean columnsMovePending;

    /** The columns are being disposed to be made again: their moves are no drag (task T151). UI thread. */
    private boolean rebuildingColumns;

    /**
     * The field (or special sort key) and the direction of the listed result
     * set, the one the sort indicator shows; null in the engine order (task
     * T164).
     */
    private String sortField;
    private boolean sortAscending = true;

    /**
     * The result set the rows show (task T168), or null before the first one
     * and after a case close: the rows, their checks and the actions on the
     * highlighted rows resolve against it, by position, never against the
     * active result set of the service, which may be a newer one the table has
     * not listed yet. Set on the UI thread.
     */
    private volatile ResultSet rendered;

    /** The item selection this part holds in the e4 selection service (task T168). UI thread. */
    private SelectionContext partSelection;

    /** Rows the gallery selected in a result set the table has not listed yet (task T168). UI thread. */
    private ResultSelectionLink.LinkedRows pendingLink;

    /**
     * A slice of {@link SpecializedHighlight} is giving rows to the widget on
     * Windows (task T263): SWT asks the data of each row it has not shown yet
     * while the row is highlighted, and {@link #fillRow} leaves it, in
     * {@link #leftRows}, to the clear that follows, so the row is asked again
     * when it is painted. UI thread.
     */
    private boolean highlightingRows;

    /** The rows {@link #fillRow} left while {@link #highlightingRows}: the first {@link #leftCount}. UI thread. */
    private int[] leftRows = new int[SPECIALIZED_STEP];
    private int leftCount;

    /**
     * The highlight of a selection of the specialized views whose slices are
     * still giving its rows to the widget (task T263), or {@code null}: until
     * it ends, the keys, the menus and a new result set act on the rows it
     * highlights ({@link #highlightedRows}), not on the ones the widget has so
     * far (in the inverse mode, every row at first). UI thread.
     */
    private SpecializedHighlight runningHighlight;

    /**
     * Count of the shared selections this part was given
     * ({@link #onExternalSelection}): the rows of a selection of the
     * specialized views are highlighted only while no newer shared selection
     * came. The Jobs that resolve them can end in any order, and a marker
     * click of the map publishes a clear and then the marker.
     */
    private final AtomicLong sharedSelections = new AtomicLong();

    /** This table in the selection link with the gallery (task T106). */
    private final ResultSelectionLink.Listener selectionLink = this::onLinkedSelection;

    /**
     * The columns of this table, which the context menu of every results view
     * exports and edits (task T170, {@link ResultMenu}). UI thread.
     */
    private final ResultMenu.Columns menuColumns = new ResultMenu.Columns() {
        @Override
        public List<String> visibleFields() {
            return visibleFields;
        }

        @Override
        public void manage(Shell shell) {
            if (ResultMenu.openColumnsDialog(shell, columns, sessionManager) && !table.isDisposed()) {
                rebuildColumns();
            }
        }

        @Override
        public void saveLayout() {
            List<Integer> widths = new ArrayList<>();
            List<String> fields = new ArrayList<>();
            for (TableColumn column : table.getColumns()) {
                if (column.getData() instanceof String field) {
                    fields.add(field);
                    widths.add(column.getWidth());
                }
            }
            ResultColumns.saveLayout(new ResultColumns.Layout(fields, widths));
        }

        @Override
        public void showLayout(ResultColumns.Layout layout) {
            if (!table.isDisposed()) {
                applyLayout(layout);
            }
        }
    };

    /** SWTBot id of the timeline view toggle of the toolbar (task T153). */
    public static final String TIMELINE_TOGGLE_WIDGET_ID = "iped.rcp.views.results.timelineToggle";

    private ToolItem timelineToggle;
    private Image timelineIconOff;
    private Image timelineIconOn;

    /** Stops the listening to the timeline view mode of the service (task T153). */
    private Runnable stopTimelineViewListener;

    /** Icons beside the names (task T110). */
    private ItemIconImages itemIcons;

    /** Colors of the bookmark chips, by {@code 0xRRGGBB}. */
    private final Map<Integer, Color> chipColors = new HashMap<>();

    /** The texts of the cells (task T186), made with the first row filled ({@link #cellText()}). UI thread. */
    private CellText cellText;

    /** The lists of values of the header and its filter icons (task T187); null until the menu is made. */
    private ColumnHeaderFilters headerFilters;

    /** The typed text of the type-to-find (task T169). UI thread. */
    private final TypeToFind typeToFind = new TypeToFind();

    /** The type-to-find searches not shown yet (task T169), or null. UI thread. */
    private FindChain findChain;

    /** Runs the type-to-find searches one at a time, in the order of the keys (task T169). */
    private final ISchedulingRule findRule = new ISchedulingRule() {
        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    };

    /**
     * Type-to-find searches over the same rows, typed before the earlier ones
     * were shown (task T169): each one starts from the row the one before
     * found, as the legacy searches started from the row the one before had
     * highlighted.
     */
    private static final class FindChain {

        /** The result set the table listed when the first key of the chain was typed. */
        final ResultSet rows;

        /** The row the next search starts after: the last row found, or the highlighted row at the start. */
        volatile int row;

        /** Searches scheduled and not shown yet. UI thread. */
        int pending;

        FindChain(ResultSet rows, int row) {
            this.rows = rows;
            this.row = row;
        }
    }

    @PostConstruct
    public void createComposite(Composite parent) {
        parent.setLayout(new GridLayout(1, false));
        columns = new ResultColumns();

        createToolBar(parent);

        table = new Table(parent, SWT.VIRTUAL | SWT.MULTI | SWT.FULL_SELECTION | SWT.CHECK | SWT.BORDER);
        table.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        table.setData(SearchBarPart.SWTBOT_KEY, TABLE_WIDGET_ID);

        rebuildColumns();

        itemIcons = new ItemIconImages(table.getDisplay());
        // "Icon size" (task T153): the names take a new size at once
        Runnable stopIconSize = IconSizes.addListener(IconSizes.TABLES, this::applyIconSize);
        table.addListener(SWT.Dispose, event -> stopIconSize.run());
        table.addListener(SWT.SetData, this::fillRow);
        // owner drawn cells (task T110): marked names and bookmark chips
        table.addListener(SWT.EraseItem, this::onEraseItem);
        table.addListener(SWT.PaintItem, this::onPaintItem);
        table.addListener(SWT.Dispose, event -> disposeCellResources());
        table.addListener(SWT.Selection, this::onSelection);
        table.addListener(SWT.KeyDown, this::onKeyDown);
        table.addListener(SWT.MouseDoubleClick, this::onDoubleClick);
        createContextMenu();
        // the menu of the gallery exports and edits these columns too (T170)
        ResultMenu.registerTableColumns(menuColumns);
        table.addListener(SWT.Dispose, event -> ResultMenu.unregisterTableColumns(menuColumns));
        // the bookmark manager acts on the highlighted rows of this table,
        // whichever view or key opens it, as the legacy manager does
        Runnable stopHighlighted = ResultMenu.registerTableHighlighted(
                () -> table.isDisposed() ? List.of() : SelectionCarry.itemsOf(rendered, highlightedRows()));
        table.addListener(SWT.Dispose, event -> stopHighlighted.run());
        // the table decides what stays highlighted in a new result set, and
        // the gallery follows it (T168)
        ResultSelectionLink.registerLeader(selectionLink);
        table.addListener(SWT.Dispose, event -> ResultSelectionLink.unregister(selectionLink));

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the result set of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.RESULTS_CHANGED, Long.class, this::onResultsChanged)
                .on(UiEventTopics.BOOKMARKS_CHANGED, Object.class, this::onBookmarksChanged)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed);
        ResultSet current = searchService.getCurrent();
        if (current != null) {
            onResultsChanged(current.generation());
        }
    }

    /** The part goes: no event reaches it any more (task T195), nor a change of the timeline view (task T153). */
    @PreDestroy
    void unsubscribe() {
        if (subscriptions != null) {
            subscriptions.close();
        }
        if (stopTimelineViewListener != null) {
            stopTimelineViewListener.run();
            stopTimelineViewListener = null;
        }
    }

    /**
     * Table toolbar with the timeline view toggle (legacy {@code App}
     * {@code timelineButton} / {@code TimelineListener}): flips the active
     * result set into one row per timestamp/event (the timeStamp/timeEvent
     * columns, visible by default, then show the per-row value). Same legacy
     * art as the Swing UI ({@code time}/{@code timeon}). Since task T153 the
     * toggle shows the mode of the {@link SearchService} after any change,
     * whatever changed it: the toggle, the item of the context menu, "Clear
     * all filters" of the filters panel or a case close.
     */
    private void createToolBar(Composite parent) {
        ToolBar toolBar = new ToolBar(parent, SWT.FLAT | SWT.HORIZONTAL);
        toolBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        timelineIconOff = loadIcon(toolBar.getDisplay(), "time");
        timelineIconOn = loadIcon(toolBar.getDisplay(), "timeon");

        timelineToggle = new ToolItem(toolBar, SWT.CHECK);
        timelineToggle.setToolTipText(Messages.getString("App.ToggleTimelineView"));
        timelineToggle.setData(SearchBarPart.SWTBOT_KEY, TIMELINE_TOGGLE_WIDGET_ID);
        timelineToggle.setSelection(searchService.isTimelineView());
        updateTimelineIcon();
        timelineToggle.addListener(SWT.Selection, event -> toggleTimelineView());
        // T153: the mode of the service, from the thread that changed it
        stopTimelineViewListener = searchService.addTimelineViewListener(() -> uiSync.asyncExec(this::showTimelineView));

        toolBar.addListener(SWT.Dispose, event -> {
            disposeIcon(timelineIconOff);
            disposeIcon(timelineIconOn);
        });
    }

    /**
     * Toggles the timeline table view off the UI thread (re-runs the query,
     * {@link SearchJobs#setTimelineView}), as the item of the context menu
     * does (task T153).
     */
    private void toggleTimelineView() {
        updateTimelineIcon();
        SearchJobs.setTimelineView(searchService, timelineToggle.getSelection());
    }

    /**
     * The toggle shows the timeline view mode of the service (task T153).
     * UI thread.
     */
    private void showTimelineView() {
        if (timelineToggle == null || timelineToggle.isDisposed()) {
            return;
        }
        timelineToggle.setSelection(searchService.isTimelineView());
        updateTimelineIcon();
    }

    private void updateTimelineIcon() {
        Image icon = timelineToggle.getSelection() ? timelineIconOn : timelineIconOff;
        if (icon != null) {
            timelineToggle.setImage(icon);
        }
    }

    /**
     * Loads a legacy iped-app toolbar icon ({@code iped/app/ui/<name>.png}) as
     * an SWT image scaled per monitor zoom (pure Java area averaging since
     * T122, {@link SwtImageData#scaledTo}). Since task T207 the art is the copy
     * {@code ui/<name>.png} of {@link LegacyIcons} in {@code iped.rcp.core},
     * as for {@code CategoryIcons}. The caller disposes the image;
     * {@code null} when the art cannot be read.
     */
    static Image loadIcon(Display display, String name) {
        try (InputStream is = LegacyIcons.open(LegacyIcons.UI + '/' + name + ".png")) {
            if (is == null) {
                return null;
            }
            ImageData source = new ImageData(is);
            ImageDataProvider provider = zoom -> {
                int size = Math.max(1, Math.round(16 * zoom / 100f));
                return SwtImageData.scaledTo(source, size, size);
            };
            return new Image(display, provider);
        } catch (Exception e) {
            LOGGER.debug("Could not load toolbar icon '{}'", name, e);
            return null;
        }
    }

    private static void disposeIcon(Image image) {
        if (image != null && !image.isDisposed()) {
            image.dispose();
        }
    }

    /**
     * Rebuilds the column set (initial creation, columns dialog apply and
     * automatic columns). A field keeps the width its column had, also after
     * being hidden, and the column of the field the rows are sorted by keeps
     * the sort indicator.
     */
    private void rebuildColumns() {
        // the columns left move while the others are disposed: not a drag
        rebuildingColumns = true;
        try {
            for (TableColumn column : table.getColumns()) {
                if (column.getData() instanceof String field) {
                    lastWidths.put(field, column.getWidth());
                }
                column.dispose();
            }
        } finally {
            rebuildingColumns = false;
        }
        visibleFields = columns.getVisibleFields();

        // fixed first column: row number (the platform checkbox renders here);
        // on Windows the first column of a table with images keeps the room
        // of an image, so it grows by the icon size of the names (T110)
        TableColumn rowColumn = new TableColumn(table, SWT.RIGHT);
        rowColumn.setText("");
        rowColumn.setWidth(rowColumnWidth());

        for (String field : visibleFields) {
            TableColumn column = new TableColumn(table, SWT.LEFT);
            column.setText(ResultColumns.labelOf(field));
            column.setWidth(lastWidths.getOrDefault(field, columns.widthOf(field)));
            column.setData(field);
            column.addListener(SWT.Selection, event -> sortBy(column));
            // the headers move as the columns of the legacy JTable (T151)
            column.setMoveable(true);
            column.addListener(SWT.Move, event -> onColumnMoved());
        }
        showSortIndicator();
        // the filtered columns made again show their filter icon (T187)
        if (headerFilters != null) {
            headerFilters.updateIcons();
        }
        table.clearAll();
    }

    /**
     * A field column was dragged to another place by its header (task T151,
     * inventory TB-04; the legacy {@code JTable} lets every column move): the
     * fields show in their new order, kept until the window closes, without
     * being saved, as in the legacy UI, which saves the order of its columns
     * only by "Save layout" ({@link ResultMenu.Columns#saveLayout}), and the
     * row number column, which holds the check boxes, goes back to the front
     * when a column was dropped before it. The columns are made again in the
     * new order after the event, when the header no longer drags, so their
     * positions in the table keep matching the order of the fields. The other
     * columns also get {@code SWT.Move} when a column is resized or made
     * again: those leave the order as it was and change nothing. UI thread.
     */
    private void onColumnMoved() {
        if (table.isDisposed() || rebuildingColumns || columnsMovePending || movedFields() == null) {
            return;
        }
        columnsMovePending = true;
        table.getDisplay().asyncExec(() -> {
            columnsMovePending = false;
            List<String> fields = table.isDisposed() ? null : movedFields();
            if (fields != null) {
                columns.showWithoutSaving(fields);
                rebuildColumns();
            }
        });
    }

    /**
     * The fields in the order their columns show, when a column moved: the
     * order differs from {@link #visibleFields} or the row number column is
     * not the first one; {@code null} when nothing moved. UI thread.
     */
    private List<String> movedFields() {
        int[] order = table.getColumnOrder();
        List<String> fields = new ArrayList<>(order.length);
        for (int index : order) {
            if (table.getColumn(index).getData() instanceof String field) {
                fields.add(field);
            }
        }
        boolean moved = order.length > 0 && order[0] != 0 || !fields.equals(visibleFields);
        return moved && fields.size() == visibleFields.size() ? fields : null;
    }

    /**
     * Puts the sort indicator on the column of the field the listed rows are
     * sorted by ({@link #sortField}), in their direction, or takes it off when
     * the rows are in the engine order or the field has no visible column
     * (task T164): the indicator always tells the order of the listed result
     * set, never a sort that has not landed yet.
     */
    private void showSortIndicator() {
        TableColumn sorted = null;
        if (sortField != null) {
            for (TableColumn column : table.getColumns()) {
                if (sortField.equals(column.getData())) {
                    sorted = column;
                    break;
                }
            }
        }
        table.setSortColumn(sorted);
        table.setSortDirection(sorted == null ? SWT.NONE : sortAscending ? SWT.UP : SWT.DOWN);
    }

    /**
     * Columns managed automatically after a search (task T162, legacy
     * {@code ColumnsManagerUI.updateDinamicCols()}, called after every search
     * of the legacy UI): with the option on, after a result set that does not
     * come from a sort ({@link ResultSet#fromSort()}: a search sorted by the
     * sort keys of the session still counts, task T164) and is neither the
     * whole case nor empty, a Job samples the fields the result uses and the
     * UI thread arranges the columns by the legacy rule
     * ({@link AutoManagedColumns}), without saving them. The sample walks the
     * rows in the engine order ({@link ResultSet#engineOrder()}), as the
     * legacy code walks its table model, under the sorted view. A newer result
     * set drops the sample. Runs on the UI thread.
     */
    private void autoManageColumns(ResultSet resultSet) {
        long generation = resultSet.generation();
        CaseSession session = sessionManager.getSession();
        if (resultSet.fromSort() || session == null || !columns.isAutoManage()) {
            markColumnsSettled(generation);
            return;
        }
        MultiSearchResult result = resultSet.engineOrder();
        IPEDMultiSource source = result.getIPEDSource() instanceof IPEDMultiSource own ? own : session.getSource();
        // the total of the source the result was computed on: a near-live reload may already have
        // swapped a bigger source into the session, and a listing of the whole case is never sampled
        if (!AutoManagedColumns.appliesTo(resultSet.size(), source.getTotalItems())) {
            markColumnsSettled(generation);
            return;
        }
        Job job = Job.create(Messages.getString("ColumnsManager.LoadingCols"), (IProgressMonitor monitor) -> {
            NavigableSet<String> used = null;
            try {
                used = AutoManagedColumns.usedFields(source, result,
                        () -> monitor.isCanceled() || searchService.getCurrent() != resultSet);
            } catch (RuntimeException e) {
                if (searchService.getCurrent() == resultSet) {
                    LOGGER.warn("Could not sample the fields of result {} for the automatic columns", generation, e);
                } else {
                    // the case closed or reloaded under the sample: a newer result set follows
                    LOGGER.debug("Automatic columns of result {} not sampled", generation, e);
                }
            }
            NavigableSet<String> sampled = used;
            uiSync.asyncExec(() -> {
                if (table.isDisposed()) {
                    return;
                }
                try {
                    if (sampled != null && searchService.getCurrent() == resultSet && columns.isAutoManage()) {
                        applyAutoManagedColumns(sampled);
                    }
                } finally {
                    markColumnsSettled(generation);
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /**
     * Shows a column layout (task T153, TB-11; legacy
     * {@code ColumnsManagerUI.resetColumns}): the fields of {@code layout} in
     * its order, with its widths, saved as the visible columns (DV-07). As in
     * the legacy, the score and bookmark columns never go: shown and not in the
     * layout, they stay after its fields.
     */
    private void applyLayout(ResultColumns.Layout layout) {
        List<String> next = new ArrayList<>(layout.fields());
        for (String kept : List.of(ResultColumns.SCORE, ResultColumns.BOOKMARK)) {
            if (visibleFields.contains(kept) && !next.contains(kept)) {
                next.add(kept);
            }
        }
        columns.setVisibleFields(next);
        rebuildColumns();
        Map<String, Integer> widths = new HashMap<>();
        for (int i = 0; i < layout.fields().size() && i < layout.widths().size(); i++) {
            widths.put(layout.fields().get(i), layout.widths().get(i));
        }
        for (TableColumn column : table.getColumns()) {
            if (column.getData() instanceof String field && widths.containsKey(field)) {
                column.setWidth(widths.get(field));
                lastWidths.put(field, widths.get(field));
            }
        }
    }

    private void applyAutoManagedColumns(Set<String> used) {
        List<String> shown = columns.getVisibleFields();
        List<String> arranged = AutoManagedColumns.arrange(shown, used, ResultColumns.getPinnedColumns());
        if (!arranged.equals(shown)) {
            columns.showWithoutSaving(arranged);
            rebuildColumns();
        }
    }

    /** Records that the automatic columns of {@code generation} are settled (never goes back). */
    private void markColumnsSettled(long generation) {
        if (table.isDisposed()) {
            return;
        }
        Object settled = table.getData(COLUMNS_GENERATION_KEY);
        if (!(settled instanceof Long previous) || previous < generation) {
            table.setData(COLUMNS_GENERATION_KEY, generation);
        }
    }

    private void fillRow(Event event) {
        if (highlightingRows) {
            // a row SWT asks while a slice highlights it (T263): cleared next,
            // and asked again when painted
            if (leftCount == leftRows.length) {
                leftRows = Arrays.copyOf(leftRows, leftCount * 2);
            }
            leftRows[leftCount++] = event.index;
            return;
        }
        TableItem item = (TableItem) event.item;
        int row = event.index;
        // clearing a row keeps its keyed data: drop the cell data of the
        // item the row showed before
        item.setData(NAME_HITS_KEY, null);
        item.setData(BOOKMARK_CHIPS_KEY, null);
        // the session first: a result set is only valid in the session it was
        // computed on (the table is emptied on close); the rows show the
        // result set the table lists, never a newer one it has not listed yet
        // (T168)
        CaseSession session = sessionManager.getSession();
        ResultSet current = rendered;
        if (session == null || current == null || row >= current.size()) {
            item.setData(null);
            return;
        }
        IItemId itemId = current.result().getItem(row);
        item.setData(itemId);
        item.setText(0, CellText.rowNumber(row));
        try {
            item.setChecked(bookmarkService.isChecked(toApiId(itemId)));
        } catch (RuntimeException e) {
            // session closing while the row paints: the table is cleared next
            LOGGER.debug("Checked state unavailable for row {}", row, e);
        }

        Document doc;
        try {
            doc = loadDoc(session.getSource(), itemId);
        } catch (IOException e) {
            // the legacy model shows the error in every field cell of the row
            // (ResultTableModel.java:241-243, task T186)
            LOGGER.warn("Error loading row values", e);
            for (int col = 0; col < visibleFields.size(); col++) {
                item.setText(col + 1, CellText.error());
            }
            return;
        }
        if (doc == null) {
            // the case session closed while the row painted (loadDoc): the row
            // stays empty until onCaseClosed clears the table, as a row painted
            // once the session was closed (above), without reading the
            // bookmarks or the name of the item from the closed session (T225)
            item.setData(null);
            item.setText(0, "");
            item.setChecked(false);
            return;
        }
        CellText text = cellText();
        for (int col = 0; col < visibleFields.size(); col++) {
            String field = visibleFields.get(col);
            if (ResultColumns.BOOKMARK.equals(field)) {
                fillBookmarkCell(item, col + 1, itemId);
                continue;
            }
            item.setText(col + 1, valueOf(text, current, row, itemId, doc, field));
            if (BasicProps.NAME.equals(field)) {
                fillNameCell(item, col + 1, doc, current, session);
            }
        }
    }

    /**
     * The cell texts of the rows (task T186), made with the first row filled,
     * when a case is open: the legacy model makes its formats once, after the
     * configuration of the case was loaded, and the table keeps them while it
     * lives, as the other texts of the UI keep the language they were made in
     * (a case opened later with another language in its configuration does
     * not change the numbers of the table alone). UI thread.
     */
    private CellText cellText() {
        if (cellText == null) {
            cellText = CellText.create();
        }
        return cellText;
    }

    /**
     * The icon and the hits of the name cell (task T110, legacy
     * {@code TableCellRenderer.java:83-97} and {@code ResultTableModel.java:341-354}):
     * the folder, media type, type, drive or file icon, and the spans the
     * highlight query of the rendered result set hits — the query of its
     * search and the values of a facet of literal values (task T096), the
     * legacy {@code App.getQuery()} ({@link SearchService#getHighlightQuery}).
     */
    private void fillNameCell(TableItem item, int column, Document doc, ResultSet current, CaseSession session) {
        if (doc != null) {
            item.setImage(column, itemIcons.get(ItemIcons.forDocument(doc)));
        }
        Query query = searchService.getHighlightQuery(current);
        if (query == null) {
            return;
        }
        try {
            Analyzer analyzer = session.getSource().getAnalyzer();
            List<Span> hits = QueryHighlights.spans(query, analyzer, BasicProps.NAME, item.getText(column));
            if (!hits.isEmpty()) {
                item.setData(NAME_HITS_KEY, hits);
            }
        } catch (RuntimeException e) {
            // session closing while the row paints: the table is cleared next
            LOGGER.debug("Name hits unavailable", e);
        }
    }

    /**
     * The bookmark cell (task T110, legacy {@code TableCellRenderer.java:60-70}):
     * the names joined by " | " as the text (copy, type-to-find), each "|" of a
     * name doubled as the legacy text has it ({@link CellText#bookmarks}, task
     * T186), and the chips the cell paints, one per bookmark in its color. When
     * the bookmarks fail with the case session closed (the close began while
     * the row painted), the cell stays empty, as the other reads of that race
     * in {@link #fillRow}: the table is cleared next (task T225).
     */
    private void fillBookmarkCell(TableItem item, int column, IItemId itemId) {
        try {
            List<String> names = bookmarkService.getBookmarksOf(toApiId(itemId));
            item.setText(column, CellText.bookmarks(names));
            if (!names.isEmpty()) {
                List<BookmarkChips.Chip> chips = new ArrayList<>(names.size());
                for (String name : names) {
                    chips.add(new BookmarkChips.Chip(name, BookmarkColors.orDefault(bookmarkService.getColor(name))));
                }
                item.setData(BOOKMARK_CHIPS_KEY, List.copyOf(chips));
            }
        } catch (RuntimeException e) {
            if (!sessionManager.isOpen()) {
                // session closing while the row paints: the table is cleared next
                LOGGER.debug("Bookmarks of a row unavailable, the case session was closed", e);
                return;
            }
            LOGGER.warn("Error rendering field {}", ResultColumns.BOOKMARK, e);
            item.setText(column, CellText.error());
        }
    }

    /** The column of a visible field, or -1. */
    private int columnOf(String field) {
        int index = visibleFields.indexOf(field);
        return index < 0 ? -1 : index + 1;
    }

    /** Whether the cell is owner drawn: a name with hits or a bookmark cell with chips. */
    private boolean ownerDrawn(TableItem item, int column) {
        if (column <= 0) {
            return false;
        }
        if (column == columnOf(BasicProps.NAME)) {
            return item.getData(NAME_HITS_KEY) != null;
        }
        if (column == columnOf(ResultColumns.BOOKMARK)) {
            return item.getData(BOOKMARK_CHIPS_KEY) != null;
        }
        return false;
    }

    /** The table paints the background and the selection; the cell paints its content. */
    private void onEraseItem(Event event) {
        if (event.item instanceof TableItem item && ownerDrawn(item, event.index)) {
            event.detail &= ~SWT.FOREGROUND;
        }
    }

    @SuppressWarnings("unchecked")
    private void onPaintItem(Event event) {
        if (!(event.item instanceof TableItem item) || !ownerDrawn(item, event.index)) {
            return;
        }
        if (event.index == columnOf(BasicProps.NAME)) {
            paintNameWithHits(event.gc, item, event.index, (List<Span>) item.getData(NAME_HITS_KEY));
        } else {
            BookmarkChips.paint(event.gc, item.getBounds(event.index),
                    (List<BookmarkChips.Chip>) item.getData(BOOKMARK_CHIPS_KEY), this::chipColor);
        }
    }

    /**
     * The name cell with its hits in black on yellow, the legacy highlight
     * ({@code ATextViewer.HIGHLIGHT_START_TAG}), where the table would put
     * the icon and the text; a name wider than the cell ends in "...", like
     * the native cells.
     */
    private void paintNameWithHits(GC gc, TableItem item, int column, List<Span> hits) {
        Image image = item.getImage(column);
        if (image != null) {
            Rectangle area = item.getImageBounds(column);
            Rectangle size = image.getBounds();
            gc.drawImage(image, area.x, area.y + Math.max(0, (area.height - size.height) / 2));
        }
        Rectangle area = item.getTextBounds(column);
        String text = item.getText(column);
        String ellipsis = "...";
        int shown = text.length();
        boolean clipped = gc.stringExtent(text).x > area.width;
        if (clipped) {
            int low = 0;
            int high = text.length();
            while (low < high) {
                int middle = (low + high + 1) / 2;
                if (gc.stringExtent(text.substring(0, middle) + ellipsis).x <= area.width) {
                    low = middle;
                } else {
                    high = middle - 1;
                }
            }
            shown = low;
        }
        int top = area.y + Math.max(0, (area.height - gc.getFontMetrics().getHeight()) / 2);
        Color foreground = gc.getForeground();
        Color background = gc.getBackground();
        Display display = table.getDisplay();
        int x = area.x;
        int position = 0;
        for (Span hit : hits) {
            int start = Math.min(hit.start(), shown);
            int end = Math.min(hit.end(), shown);
            if (start > position) {
                x = drawText(gc, text.substring(position, start), x, top);
                position = start;
            }
            if (end > start) {
                String marked = text.substring(start, end);
                int width = gc.stringExtent(marked).x;
                gc.setBackground(display.getSystemColor(SWT.COLOR_YELLOW));
                gc.fillRectangle(x, top, width, gc.getFontMetrics().getHeight());
                gc.setForeground(display.getSystemColor(SWT.COLOR_BLACK));
                gc.drawString(marked, x, top, true);
                gc.setForeground(foreground);
                gc.setBackground(background);
                x += width;
                position = end;
            }
        }
        if (position < shown) {
            x = drawText(gc, text.substring(position, shown), x, top);
        }
        if (clipped) {
            drawText(gc, ellipsis, x, top);
        }
    }

    private static int drawText(GC gc, String text, int x, int top) {
        gc.drawString(text, x, top, true);
        return x + gc.stringExtent(text).x;
    }

    /** The SWT color of a chip color, created once. */
    private Color chipColor(int rgb) {
        return chipColors.computeIfAbsent(rgb & 0xFFFFFF,
                value -> new Color((value >> 16) & 0xFF, (value >> 8) & 0xFF, value & 0xFF));
    }

    private void disposeCellResources() {
        if (itemIcons != null) {
            itemIcons.dispose();
        }
        for (Color color : chipColors.values()) {
            color.dispose();
        }
        chipColors.clear();
    }

    /**
     * The stored fields of the item of a row that the visible columns show
     * ({@link CellText#storedFields}), with the fields of the icon beside the
     * name (task T110).
     *
     * @return the fields, or {@code null} when the case session closed while
     *         the row painted (the table is cleared next)
     * @throws IOException when the index cannot be read
     */
    private Document loadDoc(IPEDMultiSource source, IItemId itemId) throws IOException {
        try {
            Set<String> fieldsToLoad = CellText.storedFields(visibleFields);
            if (visibleFields.contains(BasicProps.NAME)) {
                // the icon beside the name (T110)
                fieldsToLoad.addAll(ItemIcons.FIELDS);
            }
            return source.getReader().document(source.getLuceneId(itemId), fieldsToLoad);
        } catch (AlreadyClosedException e) {
            // session closed while the row paints: the table is cleared next
            LOGGER.debug("Row values unavailable, the case session was closed", e);
            return null;
        }
    }

    /**
     * The text of a field cell of a row, as the legacy
     * {@code ResultTableModel.getValueAt} gives it (task T186,
     * {@link CellText}): the score of the row in the score column; for an
     * index field, the text of its stored values, or of the time stamp and
     * event of a row of the timeline view. Empty when the case session closed
     * while the row painted ({@code doc} is {@code null}).
     */
    private static String valueOf(CellText text, ResultSet current, int row, IItemId itemId, Document doc,
            String field) {
        if (ResultColumns.SCORE.equals(field)) {
            return CellText.score(current.result().getScore(row));
        }
        if (doc == null) {
            return "";
        }
        return text.of(itemId, doc, field);
    }

    /**
     * Triage keyboard shortcuts of the table (task T046, FR-021 — legacy
     * {@code ResultTableListener} semantics; see keybindings-map.md):
     * space toggles the highlighted checks, Ctrl/Alt+R/P/F/D check/uncheck
     * the highlighted rows plus their related sets, the key of a bookmark
     * adds the highlighted rows to it and Alt+key removes them (T108), Ctrl+C
     * copies the highlighted rows and Ctrl+A highlights every row (T168), and
     * the other typed characters search the sorted column (T169,
     * {@link #findTyped}). Ctrl+B is a window-level e4 binding.
     */
    private void onKeyDown(Event event) {
        // the shared keys of the results views (T106): Space (the native
        // single-row space-check is suppressed: legacy semantics toggle ALL
        // highlighted rows from the first row's state), Ctrl/Alt+R/P/F/D and
        // the bookmark keys (T108; Ctrl+C is never one of them), on the
        // highlighted rows of the result set the table lists (T168): a key
        // pressed while a newer result set waits to be listed acts on the
        // items the user sees highlighted
        ResultSet shown = rendered;
        int[] highlighted = highlightedRows();
        if (ResultKeyActions.handle(event, new ResultKeyActions.Target(highlighted, shown, this::repaintRows),
                bookmarkService, sessionManager, uiSync)) {
            return;
        }
        boolean ctrl = (event.stateMask & SWT.MOD1) != 0;
        boolean alt = (event.stateMask & SWT.ALT) != 0;
        if (ctrl && !alt && event.keyCode == 'c') {
            event.doit = false;
            copySelectionToClipboard();
        } else if (SelectAllKey.matches(event)) {
            // the legacy JTable "selectAll" (Ctrl+A, exact modifiers): the
            // list view behind the SWT table on Windows has no such key, so
            // the table takes it on every platform
            event.doit = false;
            highlightEveryRow();
        } else {
            findTyped(event, shown, highlighted);
        }
    }

    /**
     * Type-to-find in the sorted column (task T169, inventory KB-08, legacy
     * {@code ResultTableListener.keyTyped}, {@code ResultTableListener.java:386-430}):
     * with the rows sorted by a column of text, a typed character adds to the
     * text of the search ({@link TypeToFind}) and a Job looks for the first
     * row after the highlighted one whose cell starts with it, going round to
     * the top; the row found is highlighted and published as a click does.
     * Nothing happens when the rows are in the engine order, when the sorted
     * field has no column, when its column shows numbers or dates, or while
     * a bookmark has a single key ({@link BookmarkService#hasSingleKeyShortcut}).
     * The searches run one at a time in the order of the keys, each one from
     * the row the one before left highlighted, as the legacy searches ran on
     * the event thread. UI thread.
     *
     * @param shown       the result set the table lists
     * @param highlighted the highlighted rows of {@code shown}, ascending
     */
    private void findTyped(Event event, ResultSet shown, int[] highlighted) {
        if (!TypeToFind.typesText(event.character, event.stateMask)) {
            return;
        }
        CaseSession session = sessionManager.getSession();
        String field = shown == null ? null : shown.sortField();
        int column = field == null ? -1 : columnOf(field);
        if (session == null || column < 0 || searchService.getCurrent() == null || TypeToFind.isDateField(field)) {
            return;
        }
        try {
            if (!ResultSorter.isTextSort(session.getSource(), field) || bookmarkService.hasSingleKeyShortcut()) {
                return;
            }
        } catch (RuntimeException e) {
            // the session closing under the key: the table is emptied next
            LOGGER.debug("No type-to-find on {}: {}", field, e.toString());
            return;
        }
        String text = typeToFind.type(event.character, System.currentTimeMillis());
        event.doit = false;
        if (findChain == null || findChain.rows != shown) {
            // the first key of a burst, or a key after the table listed other
            // rows: the search starts from the first highlighted row, as the
            // legacy getSelectedRow
            findChain = new FindChain(shown, highlighted.length == 0 ? -1 : highlighted[0]);
        }
        FindChain chain = findChain;
        chain.pending++;
        Job job = new Job("type-to-find") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                int found = -1;
                try {
                    // the texts the table shows (T186), read off the UI thread
                    TypeToFind.Cells cells = new TypeToFind.Cells(session, sessionManager, bookmarkService,
                            chain.rows, field, monitor);
                    found = TypeToFind.find(cells, chain.rows.size(), chain.row, text, TypeToFind.newCollator());
                } catch (OperationCanceledException | AlreadyClosedException e) {
                    // the case closed or reloaded under the search: other rows follow
                    LOGGER.debug("Type-to-find of '{}' not finished: {}", text, e.toString());
                } catch (RuntimeException e) {
                    if (sessionManager.getSession() == session) {
                        LOGGER.warn("Type-to-find of '{}' in {} failed", text, field, e);
                    } else {
                        LOGGER.debug("Type-to-find of '{}' not finished", text, e);
                    }
                }
                if (found >= 0) {
                    chain.row = found;
                }
                int result = found;
                uiSync.asyncExec(() -> showFound(chain, result, field));
                return Status.OK_STATUS;
            }

            @Override
            public boolean belongsTo(Object family) {
                return family == TYPE_TO_FIND_FAMILY;
            }
        };
        job.setSystem(true);
        job.setRule(findRule);
        job.schedule();
    }

    /**
     * Highlights the row a type-to-find search found (task T169) and publishes
     * it, as a click does, with the sorted column scrolled into view (legacy
     * {@code scrollRectToVisible} of the cell); nothing when the search found
     * no row or the table lists other rows by now. UI thread.
     */
    private void showFound(FindChain chain, int found, String field) {
        chain.pending--;
        if (chain.pending == 0 && findChain == chain) {
            // the next key starts from the rows highlighted then
            findChain = null;
        }
        if (table.isDisposed() || rendered != chain.rows || found < 0 || found >= chain.rows.size()) {
            return;
        }
        table.setSelection(found);
        int column = columnOf(field);
        if (column > 0) {
            table.showColumn(table.getColumn(column));
        }
        int[] rows = { found };
        linkSelection(rows, found, publishSelection(rows, found));
    }

    /**
     * Ctrl+A (task T168): highlights every row of the result set the table
     * lists, painted or not, and publishes them, as a selection by the user
     * does; the programmatic {@code selectAll} sends no selection event. The
     * rows are not read back from the widget: on Windows that costs one
     * window message per highlighted row. With every row highlighted already
     * nothing changes, as the legacy {@code selectAll} of a table whose rows
     * are all selected sends no selection event; the rows were published
     * when they were highlighted.
     */
    private void highlightEveryRow() {
        ResultSet shown = rendered;
        if (shown == null || shown.size() == 0 || searchService.getCurrent() == null
                || table.getSelectionCount() == shown.size()) {
            return;
        }
        // the lead row (the focus) stays: read while some rows are not
        // highlighted (the read walks the highlighted rows up to the focus)
        int lead = table.getSelectionIndex();
        table.selectAll();
        int[] rows = SelectionCarry.allRows(shown.size());
        linkSelection(rows, lead, publishSelection(rows, lead));
    }

    /** Re-reads the visible rows (checked state, bookmark column). UI thread. */
    private void repaintRows() {
        if (table != null && !table.isDisposed()) {
            table.clearAll();
        }
    }

    /**
     * Bookmarks or checked states changed (here, in the gallery or in the
     * bookmark manager): the rows show them anew (task T106: the check box of
     * a gallery cell and the check column of the table are the same state).
     */
    private void onBookmarksChanged(Object payload) {
        uiSync.asyncExec(this::repaintRows);
    }

    /**
     * The gallery selected rows (ascending) of the result set the table shows
     * (task T106, legacy {@code GalleryListener.java:38-61}): select the same
     * rows, without a selection event, scrolled to the lead row, which gets
     * the focus when it is selected (a Ctrl+click can unselect it), and keep
     * the item selection the gallery published as the selection of this part.
     */
    private void onLinkedSelection(long generation, int[] rows, int lead, SelectionContext selection) {
        if (table == null || table.isDisposed()) {
            return;
        }
        if (generation != renderedGeneration()) {
            // rows of the result set the table lists next: selected once it
            // is listed (T168)
            ResultSet current = searchService.getCurrent();
            if (current != null && current.generation() == generation) {
                pendingLink = new ResultSelectionLink.LinkedRows(generation, rows, lead, selection);
            }
            return;
        }
        follow(rows, lead, selection);
    }

    /**
     * Selects the rows another view selected in the result set the table
     * lists, without a selection event, scrolled to the lead row, which gets
     * the focus when it is selected, and keeps the item selection that view
     * published as the selection of this part (task T106). Since task T183
     * (Ctrl+A of the gallery) more than half of the rows are highlighted as
     * every row less the others ({@link #highlight}): the widget highlights a
     * given row with a window message of its own on Windows, and only "every
     * row" is a single message.
     */
    private void follow(int[] rows, int lead, SelectionContext selection) {
        int count = table.getItemCount();
        if (followByDifference(rows, lead, count)) {
            // a few rows of a large highlight changed: only them (review of T183)
        } else if (lead >= 0 && lead < count && Arrays.binarySearch(rows, lead) >= 0) {
            // focus (the anchor of Shift+click and Shift+arrows) and scroll on the lead
            highlight(rows, lead);
        } else if (rows.length > count / 2) {
            // a lead row out of the rows (a Ctrl+click took it out): every row less the others
            table.selectAll();
            int[] others = SelectionCarry.complement(rows, count);
            if (others.length > 0) {
                table.deselect(others);
            }
            if (lead >= 0 && lead < count) {
                table.showItem(table.getItem(lead));
            }
        } else {
            table.setSelection(rows);
            if (lead >= 0 && lead < count) {
                table.showItem(table.getItem(lead));
            }
        }
        setPartSelection(selection);
    }

    /**
     * Rows {@link #follow} highlights one by one from which it changes only
     * the rows that differ instead, and the most rows it changes so (review of
     * task T183).
     */
    private static final int FOLLOW_BY_DIFFERENCE_FROM = 10_000;
    private static final int FOLLOW_BY_DIFFERENCE_MAX = 1_000;

    /**
     * Highlights {@code rows} by changing only the rows that differ from the
     * rows highlighted now, when {@link #follow} would otherwise highlight or
     * unhighlight more than {@value #FOLLOW_BY_DIFFERENCE_FROM} rows one by
     * one and at most {@value #FOLLOW_BY_DIFFERENCE_MAX} rows differ (review
     * of task T183): a Ctrl+click in the gallery over a selection larger than
     * the cells it holds takes one row out of the highlight of the table, or
     * puts one in, and the widget highlights a given row with a window message
     * of its own on Windows — seconds on the UI thread for a range of a
     * hundred thousand rows —, while reading the highlighted rows costs far
     * less (0.2 to 0.6 s over the 502,283 rows of the reference listing). The
     * focus row stays where it is (SWT moves it only with a new selection);
     * the table scrolls to the lead row. UI thread.
     *
     * @return whether the rows were highlighted so
     */
    private boolean followByDifference(int[] rows, int lead, int count) {
        int oneByOne = rows.length > count / 2 ? count - rows.length : rows.length;
        if (oneByOne < FOLLOW_BY_DIFFERENCE_FROM) {
            return false;
        }
        int highlightedCount = table.getSelectionCount();
        if (Math.abs(highlightedCount - rows.length) > FOLLOW_BY_DIFFERENCE_MAX) {
            return false;
        }
        int[] highlighted = table.getSelectionIndices();
        Arrays.sort(highlighted);
        SelectionCarry.Difference difference = SelectionCarry.difference(highlighted, rows, FOLLOW_BY_DIFFERENCE_MAX);
        if (difference == null) {
            return false;
        }
        if (difference.out().length > 0) {
            table.deselect(difference.out());
        }
        if (difference.in().length > 0) {
            table.select(difference.in());
        }
        if (lead >= 0 && lead < count) {
            table.showItem(table.getItem(lead));
        }
        return true;
    }

    /**
     * Tells the gallery which rows the table selected (task T106): the
     * highlighted {@code rows}, ascending, with the row acted on ({@code -1}:
     * none) and the item selection published or followed.
     */
    private void linkSelection(int[] rows, int lead, SelectionContext selection) {
        ResultSelectionLink.selected(selectionLink, renderedGeneration(), rows, lead, selection);
    }

    /**
     * The highlighted rows, ascending, as positions in the result set the
     * table lists (task T168): read from the widget by index, so the rows
     * the table never painted count too. Every key, the context menu and
     * every new result set read them: with every row highlighted (Ctrl+A)
     * they are not read back, since on Windows the read costs a window
     * message per highlighted row (0.2 to 0.6 s over the 502,283 rows of the
     * reference listing; more when the highlighted rows are not contiguous).
     * While the slices of a highlight of the specialized views are still
     * giving its rows to the widget ({@link #runningHighlight}, task T263),
     * they are the rows that highlight was asked for.
     */
    private int[] highlightedRows() {
        ResultSet shown = rendered;
        int count = table.getSelectionCount();
        SpecializedHighlight running = runningHighlight;
        if (running != null && shown != null && running.shown == shown && count == running.expected) {
            // the slices of a highlight of the specialized views are still
            // giving its rows to the widget, and nothing else changed the
            // highlighted rows since the last one (T263): a key, a menu or a
            // new result set acts on the rows it highlights, ascending, not
            // on the ones given so far (in the inverse mode, every row at
            // first), as the legacy UI, whose modal progress dialog let
            // nothing act before the end of the highlight
            return running.rows.clone();
        }
        if (shown != null && count > 0 && count == shown.size() && count == table.getItemCount()) {
            return SelectionCarry.allRows(count);
        }
        return count == 0 ? new int[0] : SelectionCarry.inRange(table.getSelectionIndices(), shown);
    }

    /** Generation of the result set the table lists, or -1. */
    private long renderedGeneration() {
        ResultSet shown = rendered;
        return shown == null ? -1 : shown.generation();
    }

    /** Makes {@code selection} the selection of this part (e4 replays it when the part is activated). */
    private void setPartSelection(SelectionContext selection) {
        partSelection = selection;
        selectionService.setSelection(selection);
    }

    /**
     * Double click: opens the clicked item with the program the operating
     * system associates with it, as the {@code openWithDoubleClick} policy
     * says (task T127, legacy {@code ResultTableListener.java:158-160}).
     */
    private void onDoubleClick(Event event) {
        if (event.button != 1) {
            return;
        }
        TableItem row = table.getItem(new Point(event.x, event.y));
        ResultSet shown = rendered;
        int index = row == null ? -1 : table.indexOf(row);
        if (shown == null || index < 0 || index >= shown.size()) {
            return;
        }
        ExternalOpenUi.openItem(table.getShell(), toApiId(shown.result().getItem(index)), sessionManager);
    }

    /**
     * Ctrl+C: copies the highlighted rows (visible fields, tab-separated).
     * Divergence from the legacy single-CELL copy recorded in the inventory:
     * SWT full-row selection has no cell focus.
     */
    private void copySelectionToClipboard() {
        TableItem[] selection = table.getSelection();
        if (selection.length == 0) {
            return;
        }
        StringBuilder text = new StringBuilder();
        for (TableItem item : selection) {
            if (text.length() > 0) {
                text.append(System.lineSeparator());
            }
            for (int col = 1; col <= visibleFields.size(); col++) {
                if (col > 1) {
                    text.append('\t');
                }
                text.append(item.getText(col));
            }
        }
        Clipboard clipboard = new Clipboard(table.getDisplay());
        try {
            clipboard.setContents(new Object[] { text.toString() },
                    new Transfer[] { TextTransfer.getInstance() });
        } finally {
            clipboard.dispose();
        }
    }

    private void onSelection(Event event) {
        ResultSet shown = rendered;
        if (shown == null || searchService.getCurrent() == null) {
            // no rows yet, or rows left from a session that is closing:
            // onCaseClosed clears them
            return;
        }
        if (event.detail == SWT.CHECK) {
            TableItem item = (TableItem) event.item;
            int row = table.indexOf(item);
            if (row >= 0 && row < shown.size()) {
                bookmarkService.setChecked(toApiId(shown.result().getItem(row)), item.getChecked());
            }
            return;
        }
        // the user changed the highlighted rows: a highlight of the specialized
        // views still in progress is given up at its next slice (T263), and
        // what the widget highlights now is the user's
        runningHighlight = null;
        int[] rows = highlightedRows();
        // no highlighted row: no lead row either, as before task T151 (the
        // viewers empty and the gallery does not scroll to the row just deselected)
        int lead = rows.length == 0 ? -1
                : event.item instanceof TableItem row ? table.indexOf(row) : table.getSelectionIndex();
        linkSelection(rows, lead, publishSelection(rows, lead));
    }

    /**
     * Publishes the items of the highlighted {@code rows} (task T168: every
     * row, painted or not, resolved against the result set the table lists),
     * the item of the {@code lead} row as the active item, which the viewers
     * show (task T151, inventory TB-02): the legacy table shows the item of
     * its lead row, the row the last click or key acted on
     * ({@code ResultTableListener.processSelectedFile}), also when a Ctrl+click
     * took that row out of the highlighted ones. Without a lead row in range
     * the first highlighted item is the active one; without highlighted rows,
     * the empty selection, which empties the viewers, as the legacy table
     * clears them when no row is selected ({@code ResultTableListener.java:82-89}).
     */
    private SelectionContext publishSelection(int[] rows, int lead) {
        SelectionContext context = SelectionCarry.contextOf(rendered, rows, lead, part.getElementId(), null);
        setPartSelection(context);
        // the shared key too: the UiEventsAddon takes the selections of the
        // active part of the window only (T253), and the table may publish
        // while another part is the active one
        application.getContext().set(UiEventTopics.SELECTION_KEY, context);
        return context;
    }

    /**
     * Engine-side sort off the UI thread (FR-007): ascending, or the reverse
     * of the order the rows are listed in when they are sorted by this column
     * already. The indicator moves when the sorted rows are listed
     * ({@link #onResultsChanged}), as in the legacy UI, where it moves when
     * its background sort ends (task T164); from then on every new result set
     * of the session arrives sorted by this column.
     */
    private void sortBy(TableColumn column) {
        String field = (String) column.getData();
        if (field == null || searchService.getCurrent() == null) {
            return;
        }
        boolean ascending = !field.equals(sortField) || !sortAscending;

        Job job = Job.create(Messages.getString("ResultsTable.Sorting"), (IProgressMonitor monitor) -> {
            try {
                searchService.sortBy(field, ascending);
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                // the case was closed while sorting: its rows are gone
                LOGGER.debug("Sort by {} cancelled: {}", field, e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Sort by {} failed", field, e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    /**
     * Follows selections made on the specialized views, the SWT map and time
     * chart (map marker click, timeline highlight - US3/T033, FR-012). Only
     * selections with an origin of the specialized views
     * ({@code iped.rcp.specialized.*}) are consumed: the table stays the
     * selection SOURCE for every other part (no echo loops, gallery sync
     * unchanged).
     * The newest shared selection wins: the rows of one are highlighted only
     * if no other shared selection came while they were resolved. Since task
     * T263 every row of each item is highlighted (the timeline view of the
     * table lists an item once per time stamp and event), in slices of the UI
     * thread ({@link SpecializedHighlight}).
     */
    @Inject
    @Optional
    public void onExternalSelection(
            @jakarta.inject.Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext selection) {
        long sequence = sharedSelections.incrementAndGet();
        if (table == null || table.isDisposed() || selection == null || selection.originPartId() == null
                || !selection.originPartId().startsWith("iped.rcp.specialized.")) {
            return;
        }
        // the rows of the result set the table lists (T168)
        ResultSet current = rendered;
        if (current == null) {
            return;
        }
        List<ItemId> items = selection.selectedItems();
        Display display = table.getDisplay();
        Job job = new Job("sync-specialized-selection") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                return resolveSpecializedSelection(selection, items, current, sequence, display, monitor);
            }

            @Override
            public boolean belongsTo(Object family) {
                return family == SPECIALIZED_SELECTION_FAMILY;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    /**
     * The rows of {@code current} of the items of a selection of the
     * specialized views, highlighted on the UI thread unless the table lists
     * another result set or a newer shared selection came. Every row of each
     * item (task T263), as the legacy highlight of the time chart takes every
     * row whose item is in the set, the rows of its timeline view included
     * ({@code BitSetHighlightWorker.java:138-196}): until T263 the scan
     * stopped after as many rows as the selection had items, and in the
     * timeline view the rows of the first items took the places of the
     * others. The scan gives up when a newer shared selection comes, and the
     * Job lasts until the table highlighted the rows, or gave the highlight
     * up ({@link SpecializedHighlight}). Job thread.
     */
    private IStatus resolveSpecializedSelection(SelectionContext selection, List<ItemId> items, ResultSet current,
            long sequence, Display display, IProgressMonitor monitor) {
        Set<Long> wanted = new HashSet<>(items.size() * 2);
        for (ItemId item : items) {
            wanted.add(itemKey(item.sourceId(), item.id()));
        }
        long scanStart = System.nanoTime();
        MultiSearchResult result = current.result();
        int size = current.size();
        int[] rows = new int[Math.min(size, Math.max(16, items.size()))];
        int found = 0;
        for (int i = 0; i < size; i++) {
            if ((i & 0xFFFF) == 0 && (monitor.isCanceled() || sharedSelections.get() != sequence)) {
                // a newer shared selection: its own Job highlights it
                return Status.CANCEL_STATUS;
            }
            IItemId itemId = result.getItem(i);
            if (wanted.contains(itemKey(itemId.getSourceId(), itemId.getId()))) {
                if (found == rows.length) {
                    rows = Arrays.copyOf(rows, Math.min(size, rows.length * 2));
                }
                rows[found++] = i;
            }
        }
        int[] resolved = found == rows.length ? rows : Arrays.copyOf(rows, found);
        LOGGER.debug("Rows of a selection of the specialized views: {} rows of {} items among {} rows, found in {} ms",
                found, items.size(), size, (System.nanoTime() - scanStart) / 1_000_000);
        CompletableFuture<Void> highlighted = new CompletableFuture<>();
        AtomicBoolean stop = new AtomicBoolean();
        try {
            uiSync.asyncExec(() -> {
                if (table.isDisposed() || rendered != current || sharedSelections.get() != sequence) {
                    // result swapped, or a newer shared selection, while resolving
                    highlighted.complete(null);
                    return;
                }
                try {
                    new SpecializedHighlight(current, sequence, resolved, selection, highlighted, stop).start();
                } catch (RuntimeException | Error e) {
                    // this Job does not wait for a highlight that failed
                    highlighted.complete(null);
                    throw e;
                }
            });
        } catch (SWTException e) {
            // the display went away
            return Status.CANCEL_STATUS;
        }
        if (!awaitHighlight(highlighted, display, monitor)) {
            stop.set(true);
            return Status.CANCEL_STATUS;
        }
        return Status.OK_STATUS;
    }

    /** The key of an item in the sets of {@link #resolveSpecializedSelection}. */
    private static long itemKey(int sourceId, int id) {
        return (((long) sourceId) << 32) | (id & 0xFFFFFFFFL);
    }

    /**
     * Waits until {@code highlighted} completes: the rows of a selection of
     * the specialized views highlighted, or the highlight given up (task
     * T263). Job thread.
     *
     * @return {@code false} when the waiting was given up first: the Job
     *         canceled, the thread interrupted or the display gone
     */
    private static boolean awaitHighlight(CompletableFuture<Void> highlighted, Display display,
            IProgressMonitor monitor) {
        while (true) {
            if (monitor.isCanceled() || display.isDisposed()) {
                return highlighted.isDone();
            }
            try {
                highlighted.get(100, TimeUnit.MILLISECONDS);
                return true;
            } catch (TimeoutException e) {
                // still highlighting: look again
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ExecutionException e) {
                return true;
            }
        }
    }

    /**
     * The highlight of the rows of a selection of the specialized views (task
     * T263; legacy {@code BitSetHighlightWorker}, which highlights each row
     * between {@code setValueIsAdjusting} calls behind a cancelable progress
     * dialog). SWT highlights the rows of a table one by one (a window message
     * per row on Windows, an item and a call of GTK per row there; also the
     * ranges of {@code select(int, int)}, and only "every row" at once), and on
     * Windows the list view reads each row whose highlight changes, so SWT
     * creates its item and asks its data ({@code LVN_GETDISPINFO},
     * {@code SWT.SetData}) when the row was never shown: filling a row
     * ({@link #fillRow}: its document, the texts of its cells, its icon) cost
     * 130 to 210 µs, and a day of the time chart of hundreds of thousands of
     * items held the UI thread for tens of seconds (about 30 s for the 224,154
     * items of the busiest day of the case copy, the finding of T141, and 89 s
     * for the 532,834 rows of those items in the timeline view, as 422,692
     * others taken out of every row, measured on 2026-12-20 with the slices
     * below and the rows filled). So the rows go
     * to the widget in slices of the UI thread of at most
     * {@link #SPECIALIZED_SLICE_NANOS}, the next slice posted to the UI thread
     * after the events waiting there (a paint, a click, a key), so the UI
     * thread is never held near 1 s; each slice runs with the redraw of the
     * table off and gives the widget {@link #SPECIALIZED_STEP} rows at a time,
     * in their order; and on Windows {@link #fillRow} leaves the rows a slice
     * highlights ({@link #highlightingRows}), which {@code Table.clear} sets
     * back to be asked when painted (no message with the redraw off), and the
     * listeners of the owner drawn cells are taken away for the length of the
     * slice ({@link #detachOwnerDraw}). Over rows already shown on Windows (SWT
     * 3.126, 20,000 rows of the case copy, the table shown and hidden, measured
     * on 2026-12-20), one call of {@code select(int[])} cost about 10 µs a row
     * with scattered rows and 6 to 9 µs with contiguous ones; the redraw off,
     * about 12 and 7 µs; the owner drawn cells off too, about 7.5 and 4.3 µs;
     * and the steps of 256 rows in their order, 4.2 to 4.5 µs with scattered
     * rows too (one call gives the widget its rows from the last one); the
     * ranges of contiguous rows by {@code select(int, int)}, the same as the
     * steps. With all of it, the busiest day of the copy took 7 slices, 1.3 to
     * 1.4 s of the UI thread and 2.4 s in all, and its rows in the timeline
     * view 27 to 33 slices, 5.4 to 6.7 s and 6.6 to 7.8 s (an item created and
     * styled by the CSS engine of e4 for each row), with the UI thread held for
     * at most about 0.4 s (two runs, the probe of T168). More
     * than half of the rows are highlighted as every row less the others (as
     * {@link #highlight}). The highlight is given up when the table lists
     * another result set, when a newer shared selection comes, when something
     * else changed the highlighted rows between two slices (a click or a key in
     * the table, the gallery) or when the table goes; the item selection and
     * the gallery follow at once, as before. UI thread.
     */
    private final class SpecializedHighlight implements Runnable {

        private final ResultSet shown;
        private final long sequence;
        private final int[] rows;
        private final SelectionContext selection;
        private final CompletableFuture<Void> done;
        private final AtomicBoolean stop;

        /** The row count of the table when the highlight started. */
        private int count;

        /** More than half of the rows highlighted: every row, and the others taken out. */
        private boolean inverse;

        /** The rows the slices give the widget: {@link #rows}, or the others when {@link #inverse}. */
        private int[] work;

        /** The next position in {@link #work}. */
        private int next;

        /** How many rows the slices left highlighted. */
        private int expected;

        /** For the log: when the highlight started, its slices, their time and the longest one. */
        private long startNanos;
        private int slices;
        private long busyNanos;
        private long longestNanos;

        SpecializedHighlight(ResultSet shown, long sequence, int[] rows, SelectionContext selection,
                CompletableFuture<Void> done, AtomicBoolean stop) {
            this.shown = shown;
            this.sequence = sequence;
            this.rows = rows;
            this.selection = selection;
            this.done = done;
            this.stop = stop;
        }

        /** Clears the highlight, has the item selection and the gallery follow and runs the first slice. */
        void start() {
            startNanos = System.nanoTime();
            count = table.getItemCount();
            inverse = rows.length > count / 2;
            work = inverse ? SelectionCarry.complement(rows, count) : rows;
            // programmatic selection: no SWT.Selection event, no republish
            table.deselectAll();
            if (inverse) {
                table.selectAll();
            }
            expected = inverse ? count : 0;
            // the part keeps the followed selection (e4 replays it when the
            // part is activated), and the gallery follows the table, as in
            // the legacy UI (T106)
            setPartSelection(selection);
            linkSelection(rows, rows.length > 0 ? rows[0] : -1, selection);
            // until it ends, what the user acts on is the highlight asked for
            runningHighlight = this;
            run();
            if (rows.length > 0 && !table.isDisposed() && rendered == shown) {
                table.showItem(table.getItem(rows[0]));
            }
        }

        /** One slice; the next one is posted while rows remain. */
        @Override
        public void run() {
            try {
                slice();
            } catch (RuntimeException | Error e) {
                // the Job waiting for the highlight does not wait for a failed
                // one, and the widget tells the highlighted rows again
                if (runningHighlight == this) {
                    runningHighlight = null;
                }
                done.complete(null);
                throw e;
            }
        }

        private void slice() {
            if (stop.get() || table.isDisposed() || rendered != shown || sharedSelections.get() != sequence
                    || runningHighlight != this || table.getSelectionCount() != expected) {
                // another result set, a newer shared selection or another
                // change of the highlighted rows (the user's, too): the
                // highlight is given up
                finish("given up");
                return;
            }
            if (next >= work.length) {
                // nothing (left) to give the widget
                finish("done");
                return;
            }
            long sliceStart = System.nanoTime();
            long deadline = sliceStart + SPECIALIZED_SLICE_NANOS;
            table.setRedraw(false);
            Listener[][] ownerDraw = detachOwnerDraw();
            try {
                while (next < work.length) {
                    int end = Math.min(work.length, next + SPECIALIZED_STEP);
                    int[] step = Arrays.copyOfRange(work, next, end);
                    highlightingRows = WIN32;
                    leftCount = 0;
                    try {
                        if (inverse) {
                            table.deselect(step);
                        } else {
                            table.select(step);
                        }
                    } finally {
                        highlightingRows = false;
                        if (leftCount > 0 && !table.isDisposed()) {
                            // the rows SWT asked while highlighting them are
                            // asked again when painted (no message with the
                            // redraw off)
                            int[] left = Arrays.copyOf(leftRows, leftCount);
                            leftCount = 0;
                            table.clear(left);
                        }
                    }
                    next = end;
                    if (System.nanoTime() - deadline >= 0) {
                        break;
                    }
                }
            } finally {
                attachOwnerDraw(ownerDraw);
                if (!table.isDisposed()) {
                    table.setRedraw(true);
                }
            }
            long took = System.nanoTime() - sliceStart;
            slices++;
            busyNanos += took;
            longestNanos = Math.max(longestNanos, took);
            expected = inverse ? count - next : next;
            if (next < work.length) {
                table.getDisplay().asyncExec(this);
            } else {
                finish("done");
            }
        }

        /** Ends the highlight: whoever waits for it goes on, and the widget tells the highlighted rows again. */
        private void finish(String how) {
            if (runningHighlight == this) {
                runningHighlight = null;
            }
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("Highlight of a selection of the specialized views {}: {} of {} rows{} in {} slices, {} ms"
                        + " on the UI thread (the longest slice {} ms), {} ms in all", how, next, work.length,
                        inverse ? " taken out of every row" : "", slices, busyNanos / 1_000_000,
                        longestNanos / 1_000_000, (System.nanoTime() - startNanos) / 1_000_000);
            }
            done.complete(null);
        }
    }

    /**
     * Takes the listeners of the owner drawn cells away from the table for a
     * slice of {@link SpecializedHighlight} on Windows (task T263): there SWT
     * answers each change of the highlight of a row of a table with such
     * listeners by asking the row and the header for their bounds and
     * invalidating the row ({@code Table.wmNotifyChild}, {@code LVN_ITEMCHANGED},
     * SWT 3.126), five window messages more per row, of no use with the
     * redraw off. {@link #attachOwnerDraw} gives them back, in their order,
     * before the redraw is turned on in the same task of the UI thread, so no
     * paint runs without them. Elsewhere nothing is taken away. UI thread.
     *
     * @return the listeners taken away, or {@code null}
     */
    private Listener[][] detachOwnerDraw() {
        if (!WIN32) {
            return null;
        }
        Listener[] erase = table.getListeners(SWT.EraseItem);
        Listener[] paint = table.getListeners(SWT.PaintItem);
        for (Listener listener : erase) {
            table.removeListener(SWT.EraseItem, listener);
        }
        for (Listener listener : paint) {
            table.removeListener(SWT.PaintItem, listener);
        }
        return new Listener[][] { erase, paint };
    }

    /** Gives back the listeners {@link #detachOwnerDraw} took away. UI thread. */
    private void attachOwnerDraw(Listener[][] ownerDraw) {
        if (ownerDraw == null || table.isDisposed()) {
            return;
        }
        for (Listener listener : ownerDraw[0]) {
            table.addListener(SWT.EraseItem, listener);
        }
        for (Listener listener : ownerDraw[1]) {
            table.addListener(SWT.PaintItem, listener);
        }
    }

    /**
     * New active result (search, sort or near-live refresh - FR-029): the
     * table lists the active result set on the UI thread ({@link #list}).
     */
    private void onResultsChanged(Long generation) {
        if (table == null || table.isDisposed() || generation == null) {
            return;
        }
        uiSync.asyncExec(() -> {
            // the active result set when the table gets to it: a newer one
            // makes the older events no-ops, and a case close clears the
            // table (onCaseClosed)
            ResultSet current = searchService.getCurrent();
            if (!table.isDisposed() && current != null && current != rendered) {
                list(current);
            }
        });
    }

    /**
     * Lists {@code next} in place of the result set the table listed. The sort
     * indicator follows the order of the new result set (task T164): the
     * column and direction of its sort keys, or none in the engine order. What
     * stays highlighted follows the legacy table (task T168,
     * {@link SelectionCarry#carry}): the rows of another query highlight
     * nothing, and the viewers empty; a sort highlights the lead item again at
     * its new row; a near-live refresh keeps every highlighted item, and the
     * scroll position. The gallery follows. Rows the gallery already selected
     * in {@code next} win. UI thread.
     */
    private void list(ResultSet next) {
        ResultSet previous = rendered;
        int[] highlighted = highlightedRows();
        ResultSelectionLink.LinkedRows linked = pendingLink;
        pendingLink = null;
        if (linked != null && linked.generation() != next.generation()) {
            linked = null;
        }
        SelectionCarry.Carried carried = linked != null || highlighted.length == 0 ? null
                : SelectionCarry.carry(previous, highlighted,
                        SelectionCarry.leadRow(previous, highlighted,
                                partSelection == null ? null : partSelection.activeItem()),
                        next);

        table.deselectAll();
        rendered = next;
        table.setItemCount(next.size());
        table.clearAll();
        sortField = next.sortField();
        sortAscending = next.sortField() == null || next.sortAscending();
        showSortIndicator();

        if (linked != null) {
            follow(linked.rows(), linked.lead(), linked.selection());
        } else if (carried != null) {
            keepHighlighted(next, carried);
        }
        autoManageColumns(next);
    }

    /**
     * Highlights the rows {@link #list} carried to {@code next}, publishes
     * their items (a new item selection only when it changed, so the viewers
     * reload only then; with no row, the empty selection that empties them)
     * and has the gallery follow (task T168). UI thread.
     */
    private void keepHighlighted(ResultSet next, SelectionCarry.Carried carried) {
        if (!carried.isEmpty()) {
            int top = table.getTopIndex();
            highlight(carried.rows(), carried.lead());
            if (carried.relation() == ResultSet.Relation.REFRESHED) {
                // a near-live refresh does not scroll; a sort shows the lead
                // row, as the legacy table did
                table.setTopIndex(top);
            }
        }
        SelectionContext context = SelectionCarry.contextOf(next, carried.rows(), carried.lead(),
                part.getElementId(), partSelection);
        if (context != partSelection) {
            setPartSelection(context);
            application.getContext().set(UiEventTopics.SELECTION_KEY, context);
        }
        ResultSelectionLink.selected(selectionLink, next.generation(), carried.rows(), carried.lead(), context);
    }

    /**
     * The width of the row number column: on Windows the first column of a
     * table with images keeps the room of an image, so it grows by the icon
     * size of the names (T110), the size of "Icon size" (T153).
     */
    private static int rowColumnWidth() {
        return ROW_COLUMN_WIDTH + ("win32".equals(SWT.getPlatform()) ? IconSizes.get(IconSizes.TABLES) : 0);
    }

    /**
     * Shows the names with icons of the size "Icon size" set (task T153,
     * legacy {@code App.updateIconContainersUI}, which also sets the row
     * height): new icons and the rows made again, because the native table
     * keeps the size of its first image (on Windows, emptying the table
     * releases its image list, and the rows take the height of the new
     * icons). The highlighted rows, their lead row and the scroll position
     * stay; nothing is published, the selection being the same. UI thread.
     */
    private void applyIconSize() {
        if (table == null || table.isDisposed()) {
            return;
        }
        ItemIconImages previous = itemIcons;
        itemIcons = new ItemIconImages(table.getDisplay());
        int count = table.getItemCount();
        int top = table.getTopIndex();
        int[] rows = highlightedRows();
        int lead = rows.length == 0 ? -1
                : SelectionCarry.leadRow(rendered, rows, partSelection == null ? null : partSelection.activeItem());
        table.setRedraw(false);
        try {
            table.removeAll();
            table.setItemCount(count);
            if (table.getColumnCount() > 0) {
                table.getColumn(0).setWidth(rowColumnWidth());
            }
            if (lead >= 0) {
                highlight(rows, lead);
            }
            table.setTopIndex(top);
        } finally {
            table.setRedraw(true);
        }
        previous.dispose();
    }

    /**
     * Highlights {@code rows} (ascending rows of the table, {@code lead} one
     * of them) and nothing else, with the focus, the anchor of Shift+click and
     * Shift+arrows, on the {@code lead} row, scrolled into view. The widget
     * highlights a given row with a window message of its own on Windows
     * (7 to 50 µs a row: 21.8 s on the UI thread for the 502,283 rows of
     * the reference listing), and only "every row" is a single message. So
     * when more than half of the rows stay highlighted, every row is
     * highlighted and the others are taken out: the refresh of a near-live
     * reload after Ctrl+A costs the rows the commit added, not the rows kept.
     * UI thread.
     */
    private void highlight(int[] rows, int lead) {
        table.setSelection(lead);
        int count = table.getItemCount();
        if (rows.length > count / 2) {
            // every row less the others: the focus stays on the lead row
            table.selectAll();
            int[] others = SelectionCarry.complement(rows, count);
            if (others.length > 0) {
                table.deselect(others);
            }
        } else {
            table.select(rows);
        }
    }

    /**
     * Case closed (Open Case, Recent Cases and the near-live open after New
     * Case close the open case first): the rows hold item ids of the closed
     * case, which would resolve to unrelated items of the next one, so the
     * table is emptied, and the columns go back to the saved layout (task
     * T162). {@link SearchService} already dropped the result set. When the
     * next case opens, the search bar lists it (task T150).
     */
    private void onCaseClosed(Object payload) {
        if (table == null || table.isDisposed()) {
            return;
        }
        rendered = null;
        pendingLink = null;
        // a view or part made in the next case takes no selection of this one (T256)
        ResultSelectionLink.caseClosed();
        // searches of the type-to-find still running find rows no longer listed (T169)
        findChain = null;
        // the list of values of a column of the closed case, and its checked values (T187)
        if (headerFilters != null) {
            headerFilters.caseClosed();
        }
        table.setItemCount(0);
        // the service dropped the sort keys with the session (T164)
        sortField = null;
        sortAscending = true;
        showSortIndicator();
        // the service resets the timeline view mode with the result set
        showTimelineView();
        // the next case starts with the saved columns, not with the ones the
        // automatic management chose for this case (T162)
        if (columns.restoreSaved()) {
            rebuildColumns();
        }
        // drop the part's own selection too: e4 replays a part's last
        // selection when the part is tracked again
        setPartSelection(null);
    }

    /**
     * The context menu of the results views, the same one the gallery opens
     * (task T170, {@link ResultMenu}), over the highlighted rows of the result
     * set the table lists (task T168); Ctrl and the right button on a cell
     * open the menu of its value in its place (task T187,
     * {@link CellValueMenu}), and the right button on the header of a column
     * the list of its values ({@link ColumnHeaderFilters}).
     */
    private void createContextMenu() {
        Menu menu = ResultMenu.create(table, new ResultMenu.Source() {
            @Override
            public ResultSet shown() {
                return rendered;
            }

            @Override
            public int[] highlightedRows() {
                return ResultsTablePart.this.highlightedRows();
            }

            @Override
            public void repaint() {
                repaintRows();
            }
        }, new ResultMenu.Services(searchService, bookmarkService, filterState, sessionManager, application, uiSync));
        CellValueMenu.install(table, menu, this::cellAt,
                new CellValueMenu.Services(searchService, filterState, sessionManager));
        // after the menu of the table: the header suppresses the menu its listener set (T187)
        headerFilters = ColumnHeaderFilters.install(table, () -> rendered,
                new ColumnHeaderFilters.Services(searchService, filterState, sessionManager));
    }

    /**
     * The cell of a field at {@code point} of the table (task T187), with the
     * text it shows (task T186), or {@code null}: outside the rows of the
     * result set the table lists, in the row number and check column, and in
     * the score and bookmark columns, whose texts are not values of a field of
     * the index. UI thread.
     */
    private CellValueMenu.Cell cellAt(Point point) {
        ResultSet shown = rendered;
        if (shown == null || sessionManager.getSession() == null) {
            return null;
        }
        TableItem item = table.getItem(point);
        int row = item == null ? -1 : table.indexOf(item);
        if (row < 0 || row >= shown.size()) {
            return null;
        }
        for (int column = 1; column < table.getColumnCount(); column++) {
            if (item.getBounds(column).contains(point)) {
                Object field = table.getColumn(column).getData();
                if (field instanceof String name && !ResultColumns.SCORE.equals(name)
                        && !ResultColumns.BOOKMARK.equals(name)) {
                    return new CellValueMenu.Cell(name, item.getText(column));
                }
                return null;
            }
        }
        return null;
    }

    private static ItemId toApiId(IItemId itemId) {
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }
}
