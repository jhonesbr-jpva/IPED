package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.BytesRef;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.nebula.widgets.gallery.AbstractGridGroupRenderer;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.localization.CategoryLocalization;
import iped.engine.search.IPEDSearcher;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.FieldValueMenu.Kind;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.CellText;
import iped.rcp.core.layout.LayoutReset;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.CellValueMenu;
import iped.rcp.views.ColumnValueListPopup;
import iped.rcp.views.ResultColumns;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.filters.FiltersPanelPart;
import iped.utils.DateUtil;
import iped.utils.LocalizedFormat;

/**
 * Evidence of the results views (task T151) for the rows the inventory listed
 * as implemented without a test of their own:
 * <ul>
 * <li>TB-02: a multiple selection (a Shift+click) reaches the shared selection,
 * the viewers and the gallery, with the item of the lead row as the active
 * item, as the legacy table shows its lead row
 * ({@code ResultTableListener.processSelectedFile}), also after a Ctrl+click
 * that takes the lead row out;</li>
 * <li>TB-03: the check box of a row checks its item (legacy
 * {@code ResultTableModel.setValueAt}, column 1);</li>
 * <li>TB-04: the field columns move by their headers, the row numbers with
 * the check boxes stay first, and "Save layout" keeps the order and the
 * widths, which a new table starts with; the move alone is not saved, as in
 * the legacy UI (DV-02, DV-69);</li>
 * <li>KB-03: Space sets every highlighted row to the opposite of the state of
 * the first one ({@code ResultTableListener.itemSelectionToggle});</li>
 * <li>KB-05: Ctrl and Alt with R, P, F and D check and uncheck the
 * highlighted item with its subitems, parent, references and referenced-by
 * items, the items of the queries of the legacy table models
 * ({@link LegacyRelatedQueries}); Ctrl+C copies the highlighted rows (DV-13);</li>
 * <li>GA-03: the zoom buttons of the gallery change the size of its cells
 * step by step, within its bounds (DV-68);</li>
 * <li>TB-16 (task T186): the cells of a row show the text of the legacy
 * {@code ResultTableModel.getValueAt}: the dates of a file in the pattern of
 * the catalog, the size with the separator of thousands, the localized
 * category, and a field with more than ten values cut at the tenth;</li>
 * <li>TB-17 and TB-18 (task T187): Ctrl and the right button on a cell open
 * the menu of its value; the right button on the header of a column opens the
 * list of its values, with their counts and a search, whose values,
 * "Empty", "Non empty" and "Clear" filter the column; the filter icon shows
 * on the header of each filtered column only; "Clear" of the filters panel
 * takes every column filter out.</li>
 * </ul>
 * The workbench is shared by every UI test class: each test starts from its
 * own search, the checked states the test changed are put back and then the
 * bookmark files byte for byte ({@link CaseBookmarkFiles}), and the columns,
 * their saved layout and the cell size of the gallery are put back.
 */
public class ResultsTableTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ResultsTableTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long WAIT_MS = 60_000;

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String GALLERY_TAB = Messages.getString("App.Gallery");
    private static final String FILTERS_TAB = Messages.getString("App.appliedFilters");
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    /** Data key of a gallery cell with its row ({@code ResultGallery.ROW_KEY}). */
    private static final String ROW_KEY = "iped.rcp.views.gallery.row";

    /** The preferences of the columns ({@code ResultColumns}). */
    private static final String PREFS_NODE = "iped.rcp.views";
    private static final String LAYOUT_PREF = "results.columnLayout";

    /** Rows searched for an item whose parent is listed too. */
    private static final int ROWS_SEARCHED = 5_000;
    /** Most subitems of the parent of the check keys: each one is checked and unchecked. */
    private static final int MAX_SUBITEMS = 2_000;

    /** The zoom of the gallery ({@code GalleryPart}): the step and the smallest cell. */
    private static final int ZOOM_STEP = 32;
    private static final int MIN_CELL = 64;

    private final SWTBot bot = MainWindow.bot();

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private BookmarkService bookmarks;
    private CaseBookmarkFiles files;

    /** The checked state, before the test, of every item the test may change. */
    private final Map<ItemId, Boolean> checkedBefore = new LinkedHashMap<>();

    /** The columns before the test (TB-04): the saved layout, the saved columns and the live ones. */
    private String layoutPrefBefore;
    private List<String> savedColumnsBefore;
    private ResultColumns.Layout liveColumnsBefore;

    /** The cell size of the gallery before the zoom test (GA-03), or -1. */
    private int cellBefore = -1;

    @Before
    public void caseOpenWithoutASort() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the results table test",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        bookmarks = service(BookmarkService.class);
        ResultSet current = searchService.getCurrent();
        if (current != null && current.sortField() != null) {
            // a sort left by an earlier test: the tests below find their rows in the engine order
            SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS);
        }
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        layoutPrefBefore = prefs().get(LAYOUT_PREF, null);
        savedColumnsBefore = ui(() -> new ResultColumns().getVisibleFields());
        bot.cTabItem(RESULTS_TAB).activate();
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        attempt(failures, this::putTheChecksBack);
        // a list of a header a failed test left open, and the column filters it left (T187)
        attempt(failures, ResultsTableTest::closeTheHeaderLists);
        attempt(failures, this::clearTheColumnFilters);
        attempt(failures, () -> {
            if (files != null) {
                files.restore();
            }
        });
        if (liveColumnsBefore != null) {
            attempt(failures, this::putTheColumnsBack);
            attempt(failures, () -> {
                IEclipsePreferences prefs = prefs();
                if (layoutPrefBefore == null) {
                    prefs.remove(LAYOUT_PREF);
                } else {
                    prefs.put(LAYOUT_PREF, layoutPrefBefore);
                }
                prefs.flush();
                ui(() -> new ResultColumns().setVisibleFields(savedColumnsBefore));
            });
        }
        if (cellBefore > 0) {
            attempt(failures, this::putTheZoomBack);
        }
        attempt(failures, () -> bot.cTabItem(RESULTS_TAB).activate());
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the test could not put the workbench back");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    // ------------------------------------------------------------------
    // TB-02

    /**
     * TB-02: rows 2 to 4 highlighted by a Shift+click on row 4 reach the
     * shared selection, with the item of row 4 active, the viewers show it and
     * the gallery highlights the same rows; a Ctrl+click on row 4 then takes
     * it out of the highlighted rows while the viewers keep showing it, as the
     * legacy table keeps showing its lead row. The gallery does the same with
     * its lead cell (review of the wave 3 integration; the legacy gallery adds
     * its lead back to the rows of the table, {@code GalleryListener.java:54-57}).
     */
    @Test
    public void aMultipleSelectionReachesTheViewersAndTheGalleryWithTheLeadItemActive() {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs at least 6 items", table.rowCount() >= 6);
        ResultSet listed = searchService.getCurrent();
        ItemId lead = itemOf(listed, 4);
        List<ItemId> three = List.of(itemOf(listed, 2), itemOf(listed, 3), lead);

        select(table, new int[] { 2, 3, 4 }, 4);
        waitUntil("the shared selection must have rows 2 to 4, with row 4 active", () -> {
            SelectionContext shared = sharedSelection();
            return shared != null && three.equals(shared.selectedItems()) && lead.equals(shared.activeItem());
        }, WAIT_MS);
        waitUntil("the viewers must show the item of the lead row", () -> lead.equals(shownInViewers()), WAIT_MS);
        Gallery gallery = showGallery(table.rowCount());
        waitUntil("the gallery must highlight the rows of the table",
                () -> Arrays.equals(new int[] { 2, 3, 4 }, selectedCells(gallery)), WAIT_MS);
        bot.cTabItem(RESULTS_TAB).activate();

        // a Ctrl+click on the lead row takes it out of the highlighted rows
        select(table, new int[] { 2, 3 }, 4);
        waitUntil("the shared selection must have rows 2 and 3, the lead item still active", () -> {
            SelectionContext shared = sharedSelection();
            return shared != null && three.subList(0, 2).equals(shared.selectedItems())
                    && lead.equals(shared.activeItem());
        }, WAIT_MS);
        assertEquals("the viewers keep the item of the lead row", lead, shownInViewers());

        // the same gesture in the gallery: cells 2 and 4, then a Ctrl+click takes the lead cell 4 out
        bot.cTabItem(GALLERY_TAB).activate();
        clickCell(gallery, 2, 0);
        clickCell(gallery, 4, SWT.MOD1);
        waitUntil("the gallery must select cells 2 and 4",
                () -> Arrays.equals(new int[] { 2, 4 }, selectedCells(gallery)), WAIT_MS);
        clickCell(gallery, 4, SWT.MOD1);
        waitUntil("the shared selection must have cell 2, the lead cell 4 still active", () -> {
            SelectionContext shared = sharedSelection();
            return shared != null && List.of(three.get(0)).equals(shared.selectedItems())
                    && lead.equals(shared.activeItem());
        }, WAIT_MS);
        // the viewers resolve the item of a selection in a job
        waitUntil("the viewers must show the item of the lead cell", () -> lead.equals(shownInViewers()), WAIT_MS);
        bot.cTabItem(RESULTS_TAB).activate();
        LOGGER.info("T151 TB-02: rows 2-4 reached the shared selection with {} active, the viewers and the gallery;"
                + " after the Ctrl+click on row 4, and on cell 4 of the gallery, the viewers kept it", lead);
    }

    // ------------------------------------------------------------------
    // TB-03

    /** TB-03: a click on the check box of a row checks its item; a second click puts it back. */
    @Test
    public void theCheckBoxOfARowChecksItsItem() {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 1);
        ItemId item = itemOf(searchService.getCurrent(), 1);
        boolean before = remember(item);
        int total = bookmarks.getTotalChecked();

        clickCheckBox(table, 1);
        waitUntil("the check box must set " + item, () -> bookmarks.isChecked(item) == !before, WAIT_MS);
        assertEquals("the count of checked items must follow", total + (before ? -1 : 1),
                bookmarks.getTotalChecked());
        waitUntil("the row must show the state it set", () -> tableChecked(table, 1) == !before, WAIT_MS);

        clickCheckBox(table, 1);
        waitUntil("a second click must put the state back", () -> bookmarks.isChecked(item) == before, WAIT_MS);
        assertEquals("the count of checked items must go back", total, bookmarks.getTotalChecked());
        waitUntil("the row must show the state put back", () -> tableChecked(table, 1) == before, WAIT_MS);
    }

    // ------------------------------------------------------------------
    // KB-03

    /**
     * KB-03: Space with rows 3 (unchecked) and 5 (checked) highlighted checks
     * both, the opposite of the first highlighted row; Space again unchecks
     * both. The key does not reach the table (the native Space checks only
     * the focused row).
     */
    @Test
    public void spaceSetsTheHighlightedRowsToTheOppositeOfTheFirstOne() {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs at least 6 items", table.rowCount() >= 6);
        ResultSet listed = searchService.getCurrent();
        ItemId first = itemOf(listed, 3);
        ItemId second = itemOf(listed, 5);
        remember(first);
        remember(second);
        bookmarks.setChecked(first, false);
        bookmarks.setChecked(second, true);

        select(table, new int[] { 3, 5 }, 5);
        assertFalse("Space must not reach the table", pressKey(table, ' ', ' ', 0));
        waitUntil("Space must check both rows, the first one being unchecked",
                () -> bookmarks.isChecked(first) && bookmarks.isChecked(second), WAIT_MS);
        assertFalse("Space must not reach the table", pressKey(table, ' ', ' ', 0));
        waitUntil("Space must uncheck both rows, the first one being checked",
                () -> !bookmarks.isChecked(first) && !bookmarks.isChecked(second), WAIT_MS);
        waitUntil("the rows must show the state", () -> !tableChecked(table, 3) && !tableChecked(table, 5), WAIT_MS);
    }

    // ------------------------------------------------------------------
    // KB-05

    /**
     * KB-05: Ctrl+P on an item checks it and its parent, Ctrl+R on the
     * parent checks it and its subitems, Ctrl+F on the item checks it and its
     * references, Ctrl+D the item and the items that reference it; Alt with
     * the same letter unchecks them. Each key changes exactly the items of the
     * query of the legacy table model of the same tab (the case has no
     * references: Ctrl/Alt+F and D change only the highlighted item there).
     */
    @Test
    public void theCheckKeysActOnTheItemsOfTheLegacyQueries() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        ResultSet listed = searchService.getCurrent();
        IPEDMultiSource source = sessions.getSession().getSource();
        int[] pair = aChildWithItsParentListed(listed, source);
        assumeTrue("the case needs an item listed with its parent", pair != null);
        int childRow = pair[0];
        int parentRow = pair[1];
        Document child = document(source, listed, childRow);
        Document parent = document(source, listed, parentRow);

        assertCheckKey(table, listed, childRow, 'p', LegacyRelatedQueries.parent(child));
        assertCheckKey(table, listed, parentRow, 'r', LegacyRelatedQueries.subitems(parent));
        assertCheckKey(table, listed, childRow, 'f', LegacyRelatedQueries.referencing(source, child));
        assertCheckKey(table, listed, childRow, 'd', LegacyRelatedQueries.referencedBy(source, child));
    }

    /**
     * KB-05, DV-13: Ctrl+C with rows 1 and 2 highlighted copies both rows, the
     * texts of their columns separated by tabs (the legacy table copies the
     * selected cell; the full-row selection of the SWT table has no cell).
     */
    @Test
    public void ctrlCCopiesTheHighlightedRows() {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs at least 3 items", table.rowCount() >= 3);
        select(table, new int[] { 1, 2 }, 2);
        String expected = UIThreadRunnable.syncExec((Result<String>) () -> {
            StringBuilder text = new StringBuilder();
            for (int row : new int[] { 1, 2 }) {
                if (text.length() > 0) {
                    text.append(System.lineSeparator());
                }
                TableItem item = table.widget.getItem(row);
                for (int col = 1; col < table.widget.getColumnCount(); col++) {
                    if (col > 1) {
                        text.append('\t');
                    }
                    text.append(item.getText(col));
                }
            }
            return text.toString();
        });
        assertFalse("Ctrl+C must not reach the table", pressKey(table, (char) 3, 'c', SWT.MOD1));
        String copied = UIThreadRunnable.syncExec((Result<String>) () -> {
            Clipboard clipboard = new Clipboard(table.widget.getDisplay());
            try {
                return (String) clipboard.getContents(TextTransfer.getInstance());
            } finally {
                clipboard.dispose();
            }
        });
        assertEquals("Ctrl+C must copy the two rows", expected, copied);
    }

    // ------------------------------------------------------------------
    // TB-04

    /**
     * TB-04: the second field column dragged before the first one shows the
     * fields in the new order (the move is not saved: a new table starts with
     * the columns the columns dialog saved); a column dropped before the row
     * numbers sends them back to the front; "Save layout" then keeps the new
     * order with a new width, which a new table starts with.
     */
    @Test
    public void theColumnsMoveByTheirHeadersAndSaveLayoutKeepsOrderAndWidths() {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultColumns.Layout live = liveColumns(table);
        assumeTrue("the table needs three field columns", live.fields().size() >= 3);
        liveColumnsBefore = live;

        List<String> moved = new ArrayList<>(live.fields());
        moved.set(0, live.fields().get(1));
        moved.set(1, live.fields().get(0));
        int columns = live.fields().size() + 1;
        int[] order = naturalOrder(columns);
        order[1] = 2;
        order[2] = 1;
        setColumnOrder(table, order);
        waitUntil("the columns must show the fields in the new order",
                () -> liveColumns(table).fields().equals(moved) && naturalOrder(table), WAIT_MS);
        assertEquals("the move alone is not saved", savedColumnsBefore,
                ui(() -> new ResultColumns().getVisibleFields()));

        // a column dropped before the row numbers, which hold the check boxes
        int[] beforeRows = naturalOrder(columns);
        beforeRows[0] = 1;
        beforeRows[1] = 0;
        setColumnOrder(table, beforeRows);
        waitUntil("the row numbers must go back to the front",
                () -> naturalOrder(table) && liveColumns(table).fields().equals(moved), WAIT_MS);

        String field = moved.get(0);
        int width = liveColumns(table).widths().get(0) + 37;
        UIThreadRunnable.syncExec((VoidResult) () -> column(table, field).setWidth(width));
        table.contextMenu().menu(legacy("MenuClass.ManageColumns")).menu(legacy("MenuClass.SaveColLayout")).click();
        ResultColumns.Layout saved = liveColumns(table);
        assertEquals("'Save layout' keeps the order and the widths", Optional.of(saved),
                ui(ResultColumns::savedLayout));
        assertEquals("the saved order", moved, saved.fields());
        // the table may round a width at a scale other than 100%
        assertTrue("the saved width " + saved.widths().get(0), Math.abs(saved.widths().get(0) - width) <= 1);
        assertEquals("a new table starts with the saved width", saved.widths().get(0),
                ui(() -> new ResultColumns().widthOf(field)));
        LOGGER.info("T151 TB-04: {} moved before {}, saved with the width {}", field, moved.get(1), width);
    }

    // ------------------------------------------------------------------
    // GA-03

    /**
     * GA-03: each click on the zoom-in button of the gallery makes the cells
     * a step bigger up to the largest size, where the button disables; the
     * zoom-out button makes them smaller down to the smallest size.
     */
    @Test
    public void theZoomOfTheGalleryChangesTheCellSizeStepByStep() {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        Gallery gallery = showGallery(table.rowCount());
        ToolItem zoomIn = toolItem(gallery, Messages.getString("RcpGallery.ZoomIn"));
        ToolItem zoomOut = toolItem(gallery, Messages.getString("RcpGallery.ZoomOut"));
        assertNotNull("the gallery must have its zoom-in button", zoomIn);
        assertNotNull("the gallery must have its zoom-out button", zoomOut);
        cellBefore = cellSize(gallery);

        List<Integer> sizes = new ArrayList<>(List.of(cellBefore));
        while (enabled(zoomIn)) {
            click(zoomIn);
            int size = cellSize(gallery);
            assertEquals("a step of zoom in", sizes.get(sizes.size() - 1) + ZOOM_STEP, size, ZOOM_STEP - 1);
            assertTrue("zoom in must grow the cells", size > sizes.get(sizes.size() - 1));
            sizes.add(size);
            assertTrue("the zoom must stop", sizes.size() < 100);
        }
        int largest = sizes.get(sizes.size() - 1);
        assertTrue("the largest cell is bigger than the start", largest > cellBefore);
        while (enabled(zoomOut)) {
            int previous = cellSize(gallery);
            click(zoomOut);
            int size = cellSize(gallery);
            assertEquals("a step of zoom out", Math.max(MIN_CELL, previous - ZOOM_STEP), size);
        }
        assertEquals("the smallest cell", MIN_CELL, cellSize(gallery));
        assertTrue("zoom in is enabled again", enabled(zoomIn));
        LOGGER.info("T151 GA-03: the cells went from {} up to {} and down to {}", cellBefore, largest, MIN_CELL);
    }

    // ------------------------------------------------------------------
    // TB-16

    /**
     * TB-16 (task T186): the cells of a row show the text of the legacy
     * {@code ResultTableModel.getValueAt} ({@link CellText}, which
     * {@code CellTextParityTest} compares with the legacy model itself). Over
     * the case listing, a row with the four dates of a file, a size of four
     * digits or more and one category shows the dates in the pattern of the
     * catalog in UTC (not the text of the index), the size with the separator
     * of thousands, the localized category and the row number, and every
     * visible cell shows the text of its field; a column of a field with more
     * than ten values in one item shows the first ten in the order of the
     * collator, followed by " ...".
     */
    @Test
    public void theCellsOfARowShowTheTextOfTheLegacyModel() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultSet listed = searchService.getCurrent();
        IPEDMultiSource source = sessions.getSession().getSource();
        int row = aRowWithFileDatesSizeAndCategory(listed, source);
        assumeTrue("the case needs an item with the four dates of a file, a size of 1000 or more and one category"
                + " in its first " + ROWS_SEARCHED + " rows", row >= 0);
        IItemId itemId = listed.result().getItem(row);
        Document doc = source.getReader().document(source.getLuceneId(itemId));
        CellText text = CellText.create();

        // the rules, restated
        SimpleDateFormat dates = new SimpleDateFormat(legacy(CellText.DATE_FORMAT_KEY));
        dates.setTimeZone(TimeZone.getTimeZone("UTC"));
        assertEquals("the row number", LocalizedFormat.format(row + 1), cellOf(table, row, 0));
        List<String> fields = liveColumns(table).fields();
        for (String date : CellText.FILE_DATES) {
            if (fields.contains(date)) {
                String cell = cellOf(table, row, date);
                assertEquals("the " + date + " date in the pattern of the catalog, in UTC",
                        dates.format(DateUtil.stringToDate(doc.get(date))), cell);
                assertFalse("not the text of the index", cell.equals(doc.get(date)));
            }
        }
        if (fields.contains(BasicProps.LENGTH)) {
            String size = LocalizedFormat.getDecimalInstance(CellText.NUMBER_PATTERN)
                    .format(Double.valueOf(doc.get(BasicProps.LENGTH)));
            assertEquals("the size in the localized format", size, cellOf(table, row, BasicProps.LENGTH));
        }
        if (fields.contains(BasicProps.CATEGORY)) {
            assertEquals("the localized category",
                    CategoryLocalization.getInstance().getLocalizedCategory(doc.get(BasicProps.CATEGORY)),
                    cellOf(table, row, BasicProps.CATEGORY));
        }
        // every visible cell
        for (String field : fields) {
            String expected;
            if (ResultColumns.SCORE.equals(field)) {
                expected = CellText.score(listed.result().getScore(row));
            } else if (ResultColumns.BOOKMARK.equals(field)) {
                expected = CellText.bookmarks(bookmarks.getBookmarksOf(apiId(itemId)));
            } else {
                expected = text.of(itemId, doc, field);
            }
            assertEquals("the cell of " + field, expected, cellOf(table, row, field));
        }

        // a column of a field with more than ten values in an item
        ManyValues many = aRowWithManyValues(listed, source);
        assumeTrue("the case needs an item with more than ten values of a text field", many != null);
        IItemId manyId = listed.result().getItem(many.row());
        Document manyDoc = source.getReader().document(source.getLuceneId(manyId));
        String[] values = manyDoc.getValues(many.field());
        assumeTrue("the item stores more than ten values of " + many.field(), values.length > CellText.MAX_VALUES);
        showColumn(table, many.field());
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        Arrays.sort(values, collator);
        String cell = cellOf(table, many.row(), many.field());
        assertEquals("the first ten values, in the order of the collator, then ' ...'",
                (String.join(" | ", Arrays.asList(values).subList(0, CellText.MAX_VALUES)) + CellText.CUT_MARK).trim(),
                cell);
        assertEquals("the cell of " + many.field(), text.of(manyId, manyDoc, many.field()), cell);
        LOGGER.info("T186 TB-16: row {} shows {} visible cells as the legacy model (dates {}, size {}, category {});"
                + " row {} shows the first 10 of {} values of {} and ' ...'", row, fields.size(),
                fields.contains(BasicProps.MODIFIED) ? cellOf(table, row, BasicProps.MODIFIED) : "-",
                fields.contains(BasicProps.LENGTH) ? cellOf(table, row, BasicProps.LENGTH) : "-",
                fields.contains(BasicProps.CATEGORY) ? cellOf(table, row, BasicProps.CATEGORY) : "-", many.row(),
                values.length, many.field());
    }

    /** A row of the listing and a field with more than ten values in its item. */
    private record ManyValues(int row, String field) {
    }

    /**
     * A row among the first {@value #ROWS_SEARCHED} whose item has the four
     * dates of a file, a size of 1000 or more (a separator of thousands) and
     * one category; -1 without one.
     */
    private static int aRowWithFileDatesSizeAndCategory(ResultSet listed, IPEDMultiSource source)
            throws IOException {
        Set<String> load = new HashSet<>(CellText.FILE_DATES);
        load.add(BasicProps.LENGTH);
        load.add(BasicProps.CATEGORY);
        int rows = Math.min(listed.size(), ROWS_SEARCHED);
        for (int row = 0; row < rows; row++) {
            Document doc = source.getReader().document(source.getLuceneId(listed.result().getItem(row)), load);
            boolean dates = CellText.FILE_DATES.stream().allMatch(date -> doc.get(date) != null);
            String size = doc.get(BasicProps.LENGTH);
            if (dates && size != null && Long.parseLong(size) >= 1000
                    && doc.getValues(BasicProps.CATEGORY).length == 1) {
                return row;
            }
        }
        return -1;
    }

    /**
     * The row of an item of the listing with more than ten values of a text
     * field (sorted-set doc values, not a date of a file) and that field;
     * {@code null} without one.
     */
    private static ManyValues aRowWithManyValues(ResultSet listed, IPEDMultiSource source) throws IOException {
        IndexReader reader = source.getReader();
        for (FieldInfo info : FieldInfos.getMergedFieldInfos(reader)) {
            if (info.getDocValuesType() != DocValuesType.SORTED_SET || IndexItem.isNumeric(info.name)
                    || CellText.FILE_DATES.contains(info.name)) {
                continue;
            }
            for (LeafReaderContext leaf : reader.leaves()) {
                SortedSetDocValues values = leaf.reader().getSortedSetDocValues(info.name);
                if (values == null) {
                    continue;
                }
                for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
                    int count = 0;
                    while (values.nextOrd() != SortedSetDocValues.NO_MORE_ORDS) {
                        count++;
                    }
                    if (count <= CellText.MAX_VALUES) {
                        continue;
                    }
                    IItemId item = source.getItemId(leaf.docBase + doc);
                    if (item.getId() < 0 || source.getLuceneId(item) != leaf.docBase + doc) {
                        continue;
                    }
                    int row = rowOf(listed, apiId(item));
                    if (row >= 0) {
                        return new ManyValues(row, info.name);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Shows the column of {@code field} after the visible ones, through "Load
     * last layout" over a saved layout with it; the columns, the saved layout
     * and the saved columns are put back after the test.
     */
    private void showColumn(SWTBotTable table, String field) {
        ResultColumns.Layout live = liveColumns(table);
        liveColumnsBefore = live;
        List<String> withField = new ArrayList<>(live.fields());
        withField.add(field);
        List<Integer> widths = new ArrayList<>(live.widths());
        widths.add(ResultColumns.defaultWidthOf(field));
        ui(() -> ResultColumns.saveLayout(new ResultColumns.Layout(withField, widths)));
        table.contextMenu().menu(legacy("MenuClass.ManageColumns")).menu(legacy("MenuClass.LoadLastColLayout"))
                .click();
        waitUntil("the table must show the column of " + field, () -> liveColumns(table).fields().contains(field),
                WAIT_MS);
    }

    /** The text of the cell of {@code field} in {@code row}, the row filled when read (virtual table). */
    private static String cellOf(SWTBotTable table, int row, String field) {
        return UIThreadRunnable.syncExec((Result<String>) () -> table.widget.getItem(row)
                .getText(table.widget.indexOf(column(table, field))));
    }

    /** The text of the cell of column {@code index} in {@code row}, the row filled when read (virtual table). */
    private static String cellOf(SWTBotTable table, int row, int index) {
        return UIThreadRunnable.syncExec((Result<String>) () -> table.widget.getItem(row).getText(index));
    }

    // ------------------------------------------------------------------
    // TB-17

    /**
     * TB-17 (task T187): Ctrl and the right button on a cell of the type open
     * the menu of its value in place of the menu of the table: the value with
     * the copy icon, which copies it, a separator and the entries of a text of
     * one value with the legacy texts ({@code FieldValuePopupMenu}); "Equals"
     * lists the items of that type (counted on the doc values of the field),
     * the column filters slot holds it with the text of the legacy filter, and
     * the menu of the table is back once the value menu hid; "Clear" of the
     * filters panel takes it out and the whole case is listed again. A right
     * click without Ctrl still opens the menu of the table, and Ctrl and the
     * right button on the row number or the score column open no menu.
     * {@code ColumnFilterParityTest} compares every entry with the legacy
     * menu and manager.
     */
    @Test
    public void ctrlAndTheRightButtonOnACellOpenTheMenuOfItsValue() throws Exception {
        FilterStateService filters = service(FilterStateService.class);
        // the listing of the whole case: "Clear" lists it again
        filters.clearAll();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultSet listed = searchService.getCurrent();
        int total = listed.size();
        IPEDMultiSource source = sessions.getSession().getSource();
        List<String> shown = liveColumns(table).fields();
        assumeTrue("the table needs the type column", shown.contains(BasicProps.TYPE));
        int row = aRowWithValueOf(table, listed, BasicProps.TYPE);
        assumeTrue("the case needs an item with a type in its first " + ROWS_SEARCHED + " rows", row >= 0);
        String type = cellOf(table, row, BasicProps.TYPE);
        Menu tableMenu = ui(() -> table.widget.getMenu());

        // the menu of the table without Ctrl, no menu outside a cell of a field
        assertTrue("a right click without Ctrl", rightClick(table, row, BasicProps.TYPE, 0));
        assertSame("a right click without Ctrl opens the menu of the table", tableMenu,
                ui(() -> table.widget.getMenu()));
        assertFalse("Ctrl and the right button on the row number column open no menu",
                rightClick(table, row, null, SWT.MOD1));
        if (shown.contains(ResultColumns.SCORE)) {
            assertFalse("Ctrl and the right button on the score column open no menu",
                    rightClick(table, row, ResultColumns.SCORE, SWT.MOD1));
        }

        // the value menu
        Menu menu = valueMenu(table, row, BasicProps.TYPE);
        assertNotSame("Ctrl and the right button on a cell open another menu", tableMenu, menu);
        assertEquals("the entries of a text of one value",
                List.of(CellValueMenu.VALUE_WIDGET_ID, "---", CellValueMenu.widgetIdOf(Kind.EQUALS),
                        CellValueMenu.widgetIdOf(Kind.STARTS_WITH), CellValueMenu.widgetIdOf(Kind.CONTAINS),
                        CellValueMenu.widgetIdOf(Kind.NOT_CONTAINS), CellValueMenu.widgetIdOf(Kind.EMPTY),
                        CellValueMenu.widgetIdOf(Kind.NON_EMPTY)),
                idsOf(menu));
        assertEquals("the texts of the legacy menu",
                List.of(type.replace("&", "&&"), "---", Kind.EQUALS.text(), Kind.STARTS_WITH.text(),
                        Kind.CONTAINS.text(), Kind.NOT_CONTAINS.text(), Kind.EMPTY.text(), Kind.NON_EMPTY.text()),
                textsOf(menu));
        assertTrue("the value shows the copy icon",
                ui(() -> item(menu, CellValueMenu.VALUE_WIDGET_ID).getImage() != null));

        // the value goes to the clipboard
        click(item(menu, CellValueMenu.VALUE_WIDGET_ID));
        assertEquals("the copy of the value", type, ui(() -> {
            Clipboard clipboard = new Clipboard(table.display);
            try {
                return (String) clipboard.getContents(TextTransfer.getInstance());
            } finally {
                clipboard.dispose();
            }
        }));
        waitUntil("the menu of the table is back once the value menu hid",
                () -> ui(() -> table.widget.getMenu()) == tableMenu, WAIT_MS);

        // "Equals" lists the items of that type
        long before = listed.generation();
        click(item(valueMenu(table, row, BasicProps.TYPE), CellValueMenu.widgetIdOf(Kind.EQUALS)));
        ResultSet filtered = awaitListing(table, before);
        int expected = countWithText(source, listed, BasicProps.TYPE, IndexItem.normalize(type, true));
        assertEquals("'Equals' lists the items of type " + type, expected, filtered.size());
        assertTrue("fewer items than the case", filtered.size() < total);
        assertEquals("the column filters slot shows the legacy filter", BasicProps.TYPE + "=\"" + type + "\"",
                filters.getActiveFilters().get(FilterStateService.COLUMNS));
        for (int i = 0; i < Math.min(filtered.size(), 20); i++) {
            assertEquals("row " + i + " has the type", IndexItem.normalize(type, true),
                    IndexItem.normalize(cellOf(table, i, BasicProps.TYPE), true));
        }
        waitUntil("the menu of the table is back", () -> ui(() -> table.widget.getMenu()) == tableMenu, WAIT_MS);

        // "Clear" of the filters panel takes it out
        ResultSet cleared = clearTheFilters(table, filtered.generation());
        assertEquals("'Clear' lists the whole case again", total, cleared.size());
        assertFalse("'Clear' empties the column filters slot",
                filters.getActiveFilters().containsKey(FilterStateService.COLUMNS));
        LOGGER.info("T187 TB-17: the value menu of type '{}' at row {}; 'Equals' listed {} of {} items", type, row,
                filtered.size(), total);
    }

    /**
     * TB-17 (task T187): the value menu of a number (the size: "less than" and
     * "greater than"; "greater than" lists the items of a size from the value
     * on, counted on the doc values), of a date (the creation date: "before"
     * and "after") and of a field of several values (a submenu per entry with
     * the values the cell shows; the first value of "Equals" lists the items
     * that have it, counted on the doc values).
     */
    @Test
    public void theValueMenuOfANumberADateAndAFieldOfSeveralValues() throws Exception {
        FilterStateService filters = service(FilterStateService.class);
        filters.clearAll();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultSet listed = searchService.getCurrent();
        IPEDMultiSource source = sessions.getSession().getSource();
        List<String> shown = liveColumns(table).fields();
        assumeTrue("the table needs the size and creation date columns",
                shown.contains(BasicProps.LENGTH) && shown.contains(BasicProps.CREATED));
        int row = aRowWithFileDatesSizeAndCategory(listed, source);
        assumeTrue("the case needs an item with the four dates of a file, a size of 1000 or more and one category"
                + " in its first " + ROWS_SEARCHED + " rows", row >= 0);

        // a number
        String size = cellOf(table, row, BasicProps.LENGTH);
        Menu sizeMenu = valueMenu(table, row, BasicProps.LENGTH);
        assertEquals("the entries of a number",
                List.of(size, "---", Kind.EQUALS.text(), Kind.LESS_THAN.text(), Kind.GREATER_THAN.text(),
                        Kind.EMPTY.text(), Kind.NON_EMPTY.text()),
                textsOf(sizeMenu));
        long from = LocalizedFormat.getNumberInstance().parse(size).longValue();
        click(item(sizeMenu, CellValueMenu.widgetIdOf(Kind.GREATER_THAN)));
        ResultSet greater = awaitListing(table, listed.generation());
        assertEquals("'Greater than' lists the items of a size from " + size + " on",
                countFrom(source, listed, BasicProps.LENGTH, from), greater.size());
        assertEquals(BasicProps.LENGTH + ":[" + size + " TO *]",
                filters.getActiveFilters().get(FilterStateService.COLUMNS));
        filters.clear(FilterStateService.COLUMNS);
        SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultSet whole = searchService.getCurrent();
        assertEquals("the whole case again", listed.size(), whole.size());

        // a date
        int dateRow = rowOf(whole, itemOf(listed, row));
        String created = cellOf(table, dateRow, BasicProps.CREATED);
        assertEquals("the entries of a date",
                List.of(created, "---", Kind.EQUALS.text(), Kind.BEFORE.text(), Kind.AFTER.text(), Kind.EMPTY.text(),
                        Kind.NON_EMPTY.text()),
                textsOf(valueMenu(table, dateRow, BasicProps.CREATED)));
        hide(table);

        // a field of several values
        SeveralValues several = aRowWithSeveralValues(whole, source);
        assumeTrue("the case needs an item with 2 to 10 values of a text field", several != null);
        showColumn(table, several.field());
        String cell = cellOf(table, several.row(), several.field());
        List<String> values = List.of(cell.split(" \\| "));
        assertTrue("the cell shows several values: " + cell, values.size() > 1);
        List<String> itemTexts = values.stream().map(value -> value.replace("&", "&&")).toList();
        Menu severalMenu = valueMenu(table, several.row(), several.field());
        for (Kind kind : List.of(Kind.EQUALS, Kind.STARTS_WITH, Kind.CONTAINS, Kind.NOT_CONTAINS)) {
            MenuItem entry = item(severalMenu, CellValueMenu.widgetIdOf(kind));
            assertEquals(kind + " is a submenu with the values of the cell", itemTexts,
                    ui(() -> textsOf(entry.getMenu())));
        }
        assertTrue("'Empty' is an item", ui(() -> (item(severalMenu, CellValueMenu.widgetIdOf(Kind.EMPTY))
                .getStyle() & SWT.CASCADE) == 0));
        MenuItem firstValue = ui(
                () -> item(severalMenu, CellValueMenu.widgetIdOf(Kind.EQUALS)).getMenu().getItem(0));
        ResultSet current = searchService.getCurrent();
        click(firstValue);
        ResultSet equal = awaitListing(table, current.generation());
        assertEquals("'Equals' " + values.get(0) + " lists the items with that value",
                countWithText(source, whole, several.field(), IndexItem.normalize(values.get(0), true)),
                equal.size());
        assertEquals(several.field() + "=\"" + values.get(0) + "\"",
                filters.getActiveFilters().get(FilterStateService.COLUMNS));
        LOGGER.info("T187 TB-17: size {} greater than: {} items; date {}; {} = '{}': {} items", size, greater.size(),
                created, several.field(), values.get(0), equal.size());
    }

    /** A row of the listing whose item has a value of {@code field}; -1 without one. */
    private static int aRowWithValueOf(SWTBotTable table, ResultSet listed, String field) {
        int rows = Math.min(listed.size(), ROWS_SEARCHED);
        for (int row = 0; row < rows; row++) {
            if (!cellOf(table, row, field).isEmpty()) {
                return row;
            }
        }
        return -1;
    }

    /** A row of the listing and a field of several values of its item. */
    private record SeveralValues(int row, String field) {
    }

    /**
     * The row of an item of the listing with 2 to 10 values of a text field
     * of several values (sorted-set doc values; not a date of a file, the
     * categories, the time stamps or the events), with no value repeated in
     * another case of the letters (the legacy splits the text of the cell);
     * {@code null} without one.
     */
    private static SeveralValues aRowWithSeveralValues(ResultSet listed, IPEDMultiSource source) throws IOException {
        Map<Long, Integer> rows = new HashMap<>();
        for (int row = 0; row < Math.min(listed.size(), ROWS_SEARCHED * 20); row++) {
            IItemId item = listed.result().getItem(row);
            rows.put(((long) item.getSourceId() << 32) | (item.getId() & 0xFFFFFFFFL), row);
        }
        IndexReader reader = source.getReader();
        for (FieldInfo info : FieldInfos.getMergedFieldInfos(reader)) {
            if (info.getDocValuesType() != DocValuesType.SORTED_SET || IndexItem.isNumeric(info.name)
                    || CellText.FILE_DATES.contains(info.name) || BasicProps.CATEGORY.equals(info.name)
                    || BasicProps.TIMESTAMP.equals(info.name) || BasicProps.TIME_EVENT.equals(info.name)
                    || info.name.startsWith(IndexItem.GEO_SSDV_PREFIX)) {
                continue;
            }
            for (LeafReaderContext leaf : reader.leaves()) {
                SortedSetDocValues values = leaf.reader().getSortedSetDocValues(info.name);
                if (values == null) {
                    continue;
                }
                for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
                    int count = 0;
                    while (values.nextOrd() != SortedSetDocValues.NO_MORE_ORDS) {
                        count++;
                    }
                    if (count < 2 || count > CellText.MAX_VALUES) {
                        continue;
                    }
                    IItemId item = source.getItemId(leaf.docBase + doc);
                    if (item.getId() < 0 || source.getLuceneId(item) != leaf.docBase + doc) {
                        continue;
                    }
                    Integer row = rows.get(((long) item.getSourceId() << 32) | (item.getId() & 0xFFFFFFFFL));
                    if (row != null) {
                        return new SeveralValues(row, info.name);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Opens the menu of the cell of {@code field} in {@code row} as Ctrl and
     * the right button do: the press of the right button with Ctrl, then the
     * menu at the same point; returns the menu the table then has, as SWT
     * shows it, notified as shown.
     */
    private static Menu valueMenu(SWTBotTable table, int row, String field) {
        assertTrue("Ctrl and the right button on the cell of " + field + " in row " + row + " open a menu",
                rightClick(table, row, field, SWT.MOD1));
        return ui(() -> {
            Menu menu = table.widget.getMenu();
            menu.notifyListeners(SWT.Show, new Event());
            return menu;
        });
    }

    /**
     * A right click on the cell of the column of {@code field} in {@code row}
     * (the row number column for {@code null}), with {@code stateMask}: the
     * press of the right button, then the menu at the same point, as the
     * platform sends them; the row and the column scrolled into view first.
     *
     * @return whether a menu shows ({@code doit} of the menu event)
     */
    private static boolean rightClick(SWTBotTable table, int row, String field, int stateMask) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            Table widget = table.widget;
            TableItem item = widget.getItem(row);
            widget.showItem(item);
            int index = field == null ? 0 : widget.indexOf(column(table, field));
            widget.showColumn(widget.getColumn(index));
            Rectangle cell = item.getBounds(index);
            Point at = new Point(cell.x + Math.min(cell.width / 2, 20), cell.y + cell.height / 2);
            Event press = new Event();
            press.button = 3;
            press.stateMask = stateMask;
            press.x = at.x;
            press.y = at.y;
            widget.notifyListeners(SWT.MouseDown, press);
            Point onScreen = widget.toDisplay(at);
            Event detect = new Event();
            detect.x = onScreen.x;
            detect.y = onScreen.y;
            detect.detail = SWT.MENU_MOUSE;
            detect.doit = true;
            widget.notifyListeners(SWT.MenuDetect, detect);
            return detect.doit;
        });
    }

    /** Hides the menu of the table, as the platform does when a menu closes without a choice. */
    private static void hide(SWTBotTable table) {
        ui(() -> {
            Menu menu = table.widget.getMenu();
            menu.setVisible(false);
            menu.notifyListeners(SWT.Hide, new Event());
        });
    }

    /** The item of {@code menu} with the SWTBot id {@code id}. UI thread or not. */
    private static MenuItem item(Menu menu, String id) {
        return ui(() -> {
            for (MenuItem item : menu.getItems()) {
                if (id.equals(item.getData(SWTBOT_KEY))) {
                    return item;
                }
            }
            throw new AssertionError("the menu has no item " + id + ": " + textsOf(menu));
        });
    }

    /** Clicks a menu item as SWTBot does: the menus hidden, then the selection. */
    private static void click(MenuItem item) {
        new SWTBotMenu(item).click();
    }

    /** The SWTBot ids of the items of {@code menu}, "---" for a separator. */
    private static List<String> idsOf(Menu menu) {
        return ui(() -> {
            List<String> ids = new ArrayList<>();
            for (MenuItem item : menu.getItems()) {
                ids.add((item.getStyle() & SWT.SEPARATOR) != 0 ? "---" : String.valueOf(item.getData(SWTBOT_KEY)));
            }
            return ids;
        });
    }

    /** The texts of the items of {@code menu}, "---" for a separator. UI thread or not. */
    private static List<String> textsOf(Menu menu) {
        return ui(() -> {
            List<String> texts = new ArrayList<>();
            for (MenuItem item : menu.getItems()) {
                texts.add((item.getStyle() & SWT.SEPARATOR) != 0 ? "---" : item.getText());
            }
            return texts;
        });
    }

    /**
     * Waits until the table lists a result set newer than {@code generation}
     * with its columns settled, and returns it.
     */
    private ResultSet awaitListing(SWTBotTable table, long generation) {
        waitUntil("the table must list a new result", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > generation && table.rowCount() == current.size()
                    && SearchBarDriver.columnsSettled(table) >= current.generation();
        }, SEARCH_TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /**
     * Clicks "Clear" of the filters panel and waits until the table lists the
     * new result; the tab the filters stack showed is selected again.
     */
    private ResultSet clearTheFilters(SWTBotTable table, long generation) {
        SWTBotCTabItem filtersTab = bot.cTabItem(FILTERS_TAB);
        CTabItem previous = UIThreadRunnable.syncExec((Result<CTabItem>) () -> filtersTab.widget.getParent()
                .getSelection());
        filtersTab.activate();
        try {
            bot.buttonWithId(FiltersPanelPart.CLEAR_ALL_WIDGET_ID).click();
        } finally {
            if (previous != null && previous != filtersTab.widget) {
                new SWTBotCTabItem(previous).activate();
            }
        }
        return awaitListing(table, generation);
    }

    /**
     * The items of {@code listed} whose field has the text {@code normalized}
     * among its text doc values (one value or several), counted on the doc
     * values of the source, as the index keeps them.
     */
    private static int countWithText(IPEDMultiSource source, ResultSet listed, String field, String normalized)
            throws IOException {
        LeafReader reader = source.getLeafReader();
        SortedDocValues single = reader.getSortedDocValues(field);
        SortedSetDocValues several = single == null ? reader.getSortedSetDocValues(field) : null;
        long ord = single != null ? single.lookupTerm(new BytesRef(normalized))
                : several.lookupTerm(new BytesRef(normalized));
        int count = 0;
        for (int doc : sortedDocs(source, listed)) {
            if (single != null) {
                if (single.advanceExact(doc) && single.ordValue() == ord) {
                    count++;
                }
            } else if (several.advanceExact(doc)) {
                for (long next = several.nextOrd(); next != SortedSetDocValues.NO_MORE_ORDS; next = several
                        .nextOrd()) {
                    if (next == ord) {
                        count++;
                        break;
                    }
                }
            }
        }
        return count;
    }

    /** The items of {@code listed} whose numeric field is {@code from} or more, counted on its doc values. */
    private static int countFrom(IPEDMultiSource source, ResultSet listed, String field, long from)
            throws IOException {
        NumericDocValues values = source.getLeafReader().getNumericDocValues(field);
        int count = 0;
        for (int doc : sortedDocs(source, listed)) {
            if (values.advanceExact(doc) && values.longValue() >= from) {
                count++;
            }
        }
        return count;
    }

    /** The documents of the items of {@code listed}, in increasing order (doc values read forwards). */
    private static int[] sortedDocs(IPEDMultiSource source, ResultSet listed) {
        int[] docs = new int[listed.size()];
        for (int i = 0; i < docs.length; i++) {
            docs[i] = source.getLuceneId(listed.result().getItem(i));
        }
        Arrays.sort(docs);
        return docs;
    }

    /** Clears the column filters a failed test left, and lists the case again. */
    private void clearTheColumnFilters() {
        FilterStateService filters = service(FilterStateService.class);
        if (filters.getActiveFilters().containsKey(FilterStateService.COLUMNS)) {
            filters.clear(FilterStateService.COLUMNS);
            searchService.refresh();
        }
    }

    // ------------------------------------------------------------------
    // TB-18

    /**
     * TB-18 (task T187): the right button on the header of the type opens,
     * instead of the menu of the table, the list of the values of the type
     * over the listed rows, each with its count (the items of that type,
     * counted on the doc values); the search box keeps the rows with the
     * typed text; a value checked and "Filter" list the items of that type,
     * the slot shows the text of the legacy filter and only the header of the
     * type shows the filter icon; the next list of the type checks it. The
     * list of the size over those rows: its first range lists as many items as
     * it counts, and both headers show the icon. "Clear" of the filters panel
     * lists the whole case again, the icons go and the next list checks
     * nothing. The headers of the row numbers and of the score open neither a
     * menu nor a list. {@code ColumnFilterParityTest} compares the lists and
     * their filters with the legacy ones.
     */
    @Test
    public void theListOfAHeaderFiltersByTheValuesCheckedAndTheIconMarksTheColumn() throws Exception {
        FilterStateService filters = service(FilterStateService.class);
        filters.clearAll();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultSet listed = searchService.getCurrent();
        int total = listed.size();
        IPEDMultiSource source = sessions.getSession().getSource();
        List<String> shown = liveColumns(table).fields();
        assumeTrue("the table needs the type and size columns",
                shown.contains(BasicProps.TYPE) && shown.contains(BasicProps.LENGTH));
        int row = aRowWithValueOf(table, listed, BasicProps.TYPE);
        assumeTrue("the case needs an item with a type in its first " + ROWS_SEARCHED + " rows", row >= 0);
        String type = IndexItem.normalize(cellOf(table, row, BasicProps.TYPE), true);
        int ofType = countWithText(source, listed, BasicProps.TYPE, type);
        String typeRow = type + " (" + LocalizedFormat.getNumberInstance().format(ofType) + ")";

        // the headers without a list open neither a menu nor a list
        assertFalse("the header of the row numbers opens no menu", headerClick(table, null));
        assertNull("nor a list", openHeaderListShell());
        if (shown.contains(ResultColumns.SCORE)) {
            assertFalse("the header of the score opens no menu", headerClick(table, ResultColumns.SCORE));
            assertNull("nor a list", openHeaderListShell());
        }

        // the list of the type, its counts and its search
        SWTBot types = openHeaderList(table, BasicProps.TYPE);
        List<String> rows = listRows(types);
        assertTrue("the list of the type shows " + typeRow + ": " + rows, rows.contains(typeRow));
        int counted = 0;
        for (String value : rows) {
            counted += countOf(value);
        }
        int withType = countWithOneValue(source, listed, BasicProps.TYPE);
        if (withType >= 0) {
            assertEquals("one type per item: the counts add up to the items with a type", withType, counted);
        }
        assertTrue("nothing checked yet", checkedRows(types).isEmpty());
        SWTBotText search = types.textWithId(ColumnValueListPopup.SEARCH_ID);
        search.setText(type);
        waitSearched(types, type);
        List<String> found = listRows(types);
        assertTrue("the search keeps the row of " + type + ": " + found, found.contains(typeRow));
        for (String value : found) {
            assertTrue("the search keeps rows with " + type + ": " + value, value.contains(type));
        }
        assertTrue("the search keeps fewer rows", found.size() <= rows.size());

        // the type checked and "Filter"
        checkRow(types, typeRow);
        types.buttonWithId(ColumnValueListPopup.FILTER_ID).click();
        ResultSet filtered = awaitListing(table, listed.generation());
        assertEquals("'Filter' lists the items of type " + type, ofType, filtered.size());
        assertNull("'Filter' closes the list", openHeaderListShell());
        assertEquals("the slot shows the legacy filter", BasicProps.TYPE + ":[" + type + "]",
                filters.getActiveFilters().get(FilterStateService.COLUMNS));
        waitUntil("only the header of the type shows the filter icon",
                () -> iconColumns(table).equals(Set.of(BasicProps.TYPE)), WAIT_MS);

        // the next list of the type checks it: the only value of the rows
        SWTBot again = openHeaderList(table, BasicProps.TYPE);
        assertEquals("the type filtered is the only value", List.of(typeRow), listRows(again));
        assertEquals("the next list checks it", List.of(typeRow), checkedRows(again));
        closeTheHeaderLists();

        // the first range of the size over the rows of the type
        SWTBot sizes = openHeaderList(table, BasicProps.LENGTH);
        List<String> ranges = listRows(sizes);
        assertFalse("the rows of the type have sizes", ranges.isEmpty());
        String first = ranges.get(0);
        checkRow(sizes, first);
        sizes.buttonWithId(ColumnValueListPopup.FILTER_ID).click();
        ResultSet both = awaitListing(table, filtered.generation());
        assertEquals("the first range " + first + " lists the items it counts", countOf(first), both.size());
        waitUntil("the headers of the type and of the size show the filter icon",
                () -> iconColumns(table).equals(Set.of(BasicProps.TYPE, BasicProps.LENGTH)), WAIT_MS);
        assertTrue("the slot shows both filters: " + filters.getActiveFilters(),
                filters.getActiveFilters().get(FilterStateService.COLUMNS).contains(BasicProps.LENGTH + ":["));

        // "Clear" of the filters panel takes every column filter out
        ResultSet cleared = clearTheFilters(table, both.generation());
        assertEquals("'Clear' lists the whole case again", total, cleared.size());
        assertFalse("'Clear' empties the column filters slot",
                filters.getActiveFilters().containsKey(FilterStateService.COLUMNS));
        waitUntil("no header shows the filter icon", () -> iconColumns(table).isEmpty(), WAIT_MS);
        SWTBot forgotten = openHeaderList(table, BasicProps.TYPE);
        assertTrue("the values checked before are forgotten", checkedRows(forgotten).isEmpty());
        closeTheHeaderLists();
        LOGGER.info("T187 TB-18: the list of the type: {} values, '{}' filtered {} of {} items; the first size"
                + " range '{}' {} items", rows.size(), typeRow, filtered.size(), total, first, both.size());
    }

    /**
     * TB-18 (task T187): "Empty" of the list of the hash lists the items
     * without a hash and the header shows the icon; the next list shows it
     * checked, and unchecked it lists the whole case again; "Non empty" lists
     * the items with a hash, and "Clear" of the next list takes it out.
     */
    @Test
    public void emptyNonEmptyAndClearOfTheListOfAHeader() throws Exception {
        FilterStateService filters = service(FilterStateService.class);
        filters.clearAll();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultSet listed = searchService.getCurrent();
        int total = listed.size();
        IPEDMultiSource source = sessions.getSession().getSource();
        assumeTrue("the table needs the hash column", liveColumns(table).fields().contains(BasicProps.HASH));
        int withHash = new IPEDSearcher(source, BasicProps.HASH + ":?*").multiSearch().getLength();
        assumeTrue("the case needs items with and without a hash", withHash > 0 && withHash < total);

        // "Empty"
        SWTBot list = openHeaderList(table, BasicProps.HASH);
        assertFalse(list.checkBoxWithId(ColumnValueListPopup.EMPTY_ID).isChecked());
        list.checkBoxWithId(ColumnValueListPopup.EMPTY_ID).click();
        ResultSet empty = awaitListing(table, listed.generation());
        assertEquals("'Empty' lists the items without a hash", total - withHash, empty.size());
        assertEquals("-" + BasicProps.HASH + ":?*", filters.getActiveFilters().get(FilterStateService.COLUMNS));
        waitUntil("the header of the hash shows the filter icon",
                () -> iconColumns(table).equals(Set.of(BasicProps.HASH)), WAIT_MS);

        // the next list shows it checked (it counts the doc values of the items the query
        // of "Empty" lists, which may hold a value that query does not match); unchecked,
        // the whole case again
        SWTBot again = openHeaderList(table, BasicProps.HASH);
        assertTrue("the next list shows 'Empty' checked",
                again.checkBoxWithId(ColumnValueListPopup.EMPTY_ID).isChecked());
        assertFalse(again.checkBoxWithId(ColumnValueListPopup.NON_EMPTY_ID).isChecked());
        again.checkBoxWithId(ColumnValueListPopup.EMPTY_ID).click();
        ResultSet whole = awaitListing(table, empty.generation());
        assertEquals("unchecked, the whole case again", total, whole.size());
        assertFalse(filters.getActiveFilters().containsKey(FilterStateService.COLUMNS));
        waitUntil("no header shows the filter icon", () -> iconColumns(table).isEmpty(), WAIT_MS);

        // "Non empty", then "Clear" of the next list
        openHeaderList(table, BasicProps.HASH).checkBoxWithId(ColumnValueListPopup.NON_EMPTY_ID).click();
        ResultSet nonEmpty = awaitListing(table, whole.generation());
        assertEquals("'Non empty' lists the items with a hash", withHash, nonEmpty.size());
        SWTBot fourth = openHeaderList(table, BasicProps.HASH);
        assertTrue("the next list shows 'Non empty' checked",
                fourth.checkBoxWithId(ColumnValueListPopup.NON_EMPTY_ID).isChecked());
        fourth.buttonWithId(ColumnValueListPopup.CLEAR_ID).click();
        ResultSet back = awaitListing(table, nonEmpty.generation());
        assertEquals("'Clear' of the list lists the whole case again", total, back.size());
        assertFalse(filters.getActiveFilters().containsKey(FilterStateService.COLUMNS));
        waitUntil("no header shows the filter icon", () -> iconColumns(table).isEmpty(), WAIT_MS);
        LOGGER.info("T187 TB-18: the list of the hash: 'Empty' {} items, 'Non empty' {} of {}", empty.size(),
                nonEmpty.size(), total);
    }

    /**
     * TB-18 (task T187; audit of the wave 4 integration, 2026-12-12, which
     * withdrew item (f) of the inventory divergence DV-81): a value checked in
     * the list of the type and never applied by "Filter" stays for the next
     * list of the column, and "Clear" of the filters panel forgets it also
     * without a column filter, as the legacy "clear all filters" button calls
     * the {@code clearFilter} of the header filters whatever they filter
     * ({@code TableHeaderFilterManager.clearFilter} →
     * {@code MetadataValueSearchList.clearSelectedValues}). A filter of
     * another slot, which keeps every item, stands for the filter that shows
     * the legacy button.
     */
    @Test
    public void clearOfTheFiltersPanelForgetsTheValuesCheckedAndNotApplied() throws Exception {
        FilterStateService filters = service(FilterStateService.class);
        filters.clearAll();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        ResultSet listed = searchService.getCurrent();
        int total = listed.size();
        assumeTrue("the table needs the type column", liveColumns(table).fields().contains(BasicProps.TYPE));
        try {
            filters.setQueryFilter(FilterStateService.CATEGORIES, new MatchAllDocsQuery(), "T187"); //$NON-NLS-1$

            SWTBot types = openHeaderList(table, BasicProps.TYPE);
            List<String> rows = listRows(types);
            assumeTrue("the list of the type needs a value", !rows.isEmpty());
            String value = rows.get(0);
            checkRow(types, value);
            closeTheHeaderLists();
            SWTBot kept = openHeaderList(table, BasicProps.TYPE);
            assertEquals("a value checked and not applied stays for the next list", List.of(value),
                    checkedRows(kept));
            closeTheHeaderLists();
            assertFalse("no column filter", filters.getActiveFilters().containsKey(FilterStateService.COLUMNS));

            ResultSet cleared = clearTheFilters(table, listed.generation());
            assertEquals("'Clear' lists the whole case again", total, cleared.size());
            assertTrue("'Clear' takes every filter out: " + filters.getActiveFilters(),
                    filters.getActiveFilters().isEmpty());
            SWTBot forgotten = openHeaderList(table, BasicProps.TYPE);
            assertTrue("'Clear' of the filters panel forgets the values checked and not applied",
                    checkedRows(forgotten).isEmpty());
            closeTheHeaderLists();
            LOGGER.info("T187 TB-18: '{}' checked in the list of the type and not applied, forgotten by 'Clear'"
                    + " of the filters panel without a column filter", value);
        } finally {
            closeTheHeaderLists();
            filters.clearAll();
        }
    }

    /**
     * The right button on the header of the column of {@code field} (the row
     * number column for {@code null}): the menu event at a point of the
     * header, as the platform sends it, the column scrolled into view first.
     *
     * @return whether a menu shows ({@code doit} of the menu event)
     */
    private static boolean headerClick(SWTBotTable table, String field) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            Table widget = table.widget;
            int index = field == null ? 0 : widget.indexOf(column(table, field));
            widget.showColumn(widget.getColumn(index));
            int x;
            if (index == 0 || widget.getItemCount() == 0) {
                x = 4;
            } else {
                Rectangle cell = widget.getItem(widget.getTopIndex()).getBounds(index);
                x = cell.x + Math.min(cell.width / 2, 20);
            }
            Rectangle area = widget.getClientArea();
            Point onScreen = widget.toDisplay(x, area.y + widget.getHeaderHeight() / 2);
            Event detect = new Event();
            detect.x = onScreen.x;
            detect.y = onScreen.y;
            detect.detail = SWT.MENU_MOUSE;
            detect.doit = true;
            widget.notifyListeners(SWT.MenuDetect, detect);
            return detect.doit;
        });
    }

    /**
     * Opens the list of the header of {@code field} and waits until it shows
     * the values counted; returns a bot over its shell.
     */
    private SWTBot openHeaderList(SWTBotTable table, String field) {
        assertFalse("the right button on the header of " + field + " opens no menu", headerClick(table, field));
        Shell shell = openHeaderListShell();
        assertNotNull("the right button on the header of " + field + " opens its list", shell);
        SWTBot list = new SWTBotShell(shell).bot();
        Table values = list.tableWithId(ColumnValueListPopup.VALUES_ID).widget;
        waitUntil("the list of " + field + " must show its values", () -> ui(() -> !values.isDisposed()
                && values.getData(ColumnValueListPopup.COUNTED_KEY) != null
                && "".equals(values.getData(ColumnValueListPopup.SEARCHED_KEY))), SEARCH_TIMEOUT_MS);
        return list;
    }

    /** The open list of a header, or null. */
    private static Shell openHeaderListShell() {
        return ui(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && ColumnValueListPopup.SHELL_ID.equals(shell.getData(SWTBOT_KEY))) {
                    return shell;
                }
            }
            return null;
        });
    }

    /** Closes the lists of the headers left open. */
    private static void closeTheHeaderLists() {
        ui(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && ColumnValueListPopup.SHELL_ID.equals(shell.getData(SWTBOT_KEY))) {
                    shell.close();
                }
            }
        });
    }

    /** Waits until the list shows the rows of the search of {@code text}. */
    private void waitSearched(SWTBot list, String text) {
        Table values = list.tableWithId(ColumnValueListPopup.VALUES_ID).widget;
        waitUntil("the list must show the rows of the search of " + text,
                () -> ui(() -> text.equals(values.getData(ColumnValueListPopup.SEARCHED_KEY))), WAIT_MS);
    }

    /** The texts of the rows of a list, the rows filled when read (virtual table). */
    private static List<String> listRows(SWTBot list) {
        Table values = list.tableWithId(ColumnValueListPopup.VALUES_ID).widget;
        return ui(() -> {
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < values.getItemCount(); i++) {
                rows.add(values.getItem(i).getText());
            }
            return rows;
        });
    }

    /** The texts of the checked rows of a list. */
    private static List<String> checkedRows(SWTBot list) {
        Table values = list.tableWithId(ColumnValueListPopup.VALUES_ID).widget;
        return ui(() -> {
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < values.getItemCount(); i++) {
                TableItem item = values.getItem(i);
                String text = item.getText();
                if (item.getChecked()) {
                    rows.add(text);
                }
            }
            return rows;
        });
    }

    /** Checks the row of {@code text} of a list, as a click on its check box. */
    private static void checkRow(SWTBot list, String text) {
        SWTBotTable values = list.tableWithId(ColumnValueListPopup.VALUES_ID);
        int row = listRows(list).indexOf(text);
        assertTrue("the list has the row " + text, row >= 0);
        values.getTableItem(row).check();
    }

    /** The count of a row of a list: the number between the last parentheses. */
    private static int countOf(String row) throws java.text.ParseException {
        int open = row.lastIndexOf(" (");
        return LocalizedFormat.getNumberInstance().parse(row.substring(open + 2, row.length() - 1)).intValue();
    }

    /** The fields of the columns whose header shows an icon. */
    private static Set<String> iconColumns(SWTBotTable table) {
        return ui(() -> {
            Set<String> fields = new HashSet<>();
            for (TableColumn column : table.widget.getColumns()) {
                if (column.getData() instanceof String field && column.getImage() != null) {
                    fields.add(field);
                }
            }
            return fields;
        });
    }

    /**
     * The items of {@code listed} with a value of {@code field}, a text of one
     * value per item, counted on its doc values; -1 when the field is not a
     * text of one value.
     */
    private static int countWithOneValue(IPEDMultiSource source, ResultSet listed, String field) throws IOException {
        SortedDocValues values = source.getLeafReader().getSortedDocValues(field);
        if (values == null) {
            return -1;
        }
        int count = 0;
        for (int doc : sortedDocs(source, listed)) {
            if (values.advanceExact(doc)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------
    // TB-05 (T225)

    /** One row of the results table as a repaint left it: its data and the text of each column. */
    private record RowShown(int row, Object data, List<String> texts, boolean checked) {
    }

    /**
     * What the repaints of {@link #repaintWhileTheSessionCloses} showed: the
     * state of the close and of the index reader when the rows of the closing
     * session were painted, those rows, the rows painted once the session was
     * closed, and the columns of the bookmarks and of the name.
     */
    private record CloseRepaints(String closing, List<RowShown> whileClosing, List<RowShown> afterClose,
            int bookmarkColumn, int nameColumn) {
    }

    /** Repaints of the case opened again, the table scrolled between its top and its middle. */
    private static final int SCROLL_REPAINTS = 20;

    /** The row the repaints scroll the table to, besides its top: the middle of the listing. */
    private static int scrolledRow(Table table) {
        return table.getItemCount() / 2;
    }

    /**
     * Task T225 (inventory TB-05): a repaint of the results table between the
     * close of the case session and the clearing of the table
     * ({@code onCaseClosed}) leaves no error text in a cell and no
     * {@code Error rendering field} WARN in the log of the UI, with the table
     * at its top and scrolled to the middle of the listing, and the switch of
     * the case, the case opened again while the table is scrolled and painted,
     * lists it without either. The race is made deterministic: the table reads
     * the session through a manager of the test that keeps answering the
     * session of before the close (the session a row read before the close
     * began), and the UI thread is held from before the close until the
     * forced repaints are done, so the clearing the close posts waits behind
     * them:
     * <ol>
     * <li>while the close is under way, the session closing and its index
     * reader still open (the close waits for the monitor of the reader, held
     * by the test: {@code IndexReader.close} is synchronized), each row reads
     * its fields and the bookmarks fail with no case session open: the
     * bookmark cell stays empty, the failure goes to the debug log, and the
     * other cells show the item;</li>
     * <li>once the session is closed, its reader closed, the row values are
     * unavailable ({@code loadDoc} gives {@code null}): the row stays empty, as
     * a row painted after the close, without reading the bookmarks or the
     * name.</li>
     * </ol>
     * The log is read by {@link UiLogCapture}.
     */
    @Test
    public void aRepaintWhileTheCaseClosesLeavesNoErrorInTheCellsOrTheLog() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        if (!liveColumns(table).fields().contains(ResultColumns.BOOKMARK)) {
            showColumn(table, ResultColumns.BOOKMARK);
        }
        List<Path> casePaths = sessions.getCasePaths();
        CaseSession closedSession = sessions.getSession();
        IndexReader reader = closedSession.getSource().getReader();
        String error = CellText.error();
        AtomicInteger sessionReads = new AtomicInteger();
        ICaseSessionManager frozen = answeringAlways(sessions, closedSession, sessionReads);
        AtomicReference<Throwable> closeFailure = new AtomicReference<>();
        AtomicReference<Thread> closer = new AtomicReference<>();

        try (UiLogCapture log = UiLogCapture.start(ResultsTablePart.class)) {
            CloseRepaints repaints;
            ui(() -> readSessionThrough(frozen));
            try {
                repaints = UIThreadRunnable.syncExec((Result<CloseRepaints>) () -> repaintWhileTheSessionCloses(
                        table.widget, reader, closer, closeFailure));
            } finally {
                ui(() -> readSessionThrough(null));
            }
            Thread closing = closer.get();
            if (closing != null) {
                closing.join(OPEN_TIMEOUT_MS);
                assertFalse("the close of the case must end", closing.isAlive());
            }
            assertNull("the close of the case failed: " + closeFailure.get(), closeFailure.get());
            assertTrue("the close must wait for the monitor of the index reader, the session closing: "
                    + repaints.closing(), repaints.closing().startsWith(SessionState.CLOSING.name()));
            List<String> errorCells = new ArrayList<>();
            for (RowShown row : concat(repaints.whileClosing(), repaints.afterClose())) {
                if (row.texts().contains(error)) {
                    errorCells.add(row.row() + ": " + row.texts());
                }
            }
            String loggedWhileClosing = log.text();
            assertTrue("no error text in a cell and no 'Error rendering field' in the log of the UI while the case"
                    + " closed: cells " + errorCells + "; log:\n" + loggedWhileClosing,
                    errorCells.isEmpty() && !loggedWhileClosing.contains("Error rendering field"));

            // 1. the session closing, its reader open: the fields shown, the bookmark cell empty
            assertFalse("rows painted while the session closed", repaints.whileClosing().isEmpty());
            for (RowShown row : repaints.whileClosing()) {
                assertNotNull("the row " + row.row() + " painted while the session closed shows its item",
                        row.data());
                assertEquals("the bookmark cell of the row " + row.row() + " stays empty with no case session open",
                        "", row.texts().get(repaints.bookmarkColumn()));
            }
            assertTrue("the rows painted while the session closed read the fields of their items: "
                    + repaints.whileClosing(), repaints.whileClosing().stream()
                            .anyMatch(row -> !row.texts().get(repaints.nameColumn()).isEmpty()));

            // 2. the session closed: the rows stay empty
            assertFalse("rows painted once the session was closed", repaints.afterClose().isEmpty());
            for (RowShown row : repaints.afterClose()) {
                assertNull("the row " + row.row() + " painted once the session was closed holds no item",
                        row.data());
                assertTrue("the row " + row.row() + " painted once the session was closed stays empty: "
                        + row.texts(), row.texts().stream().allMatch(String::isEmpty));
                assertFalse("the row " + row.row() + " painted once the session was closed is not checked",
                        row.checked());
            }
            int painted = repaints.whileClosing().size() + repaints.afterClose().size();
            assertTrue("the rows read the session of the test (" + sessionReads.get() + " reads for " + painted
                    + " rows)", sessionReads.get() >= painted);

            // the clearing the close posted empties the table
            waitUntil("the closed case must leave the table empty",
                    () -> table.rowCount() == 0 && searchService.getCurrent() == null, WAIT_MS);

            // 3. the switch: the case opens again while the table is scrolled and painted
            List<String> errorsSeen = new CopyOnWriteArrayList<>();
            AtomicInteger pumped = new AtomicInteger();
            AtomicReference<Boolean> pumping = new AtomicReference<>(Boolean.TRUE);
            Thread pump = new Thread(() -> {
                while (pumping.get()) {
                    UIThreadRunnable.syncExec((VoidResult) () -> {
                        Table widget = table.widget;
                        if (widget.isDisposed() || widget.getItemCount() == 0) {
                            return;
                        }
                        int top = pumped.getAndIncrement() % 2 == 0 ? 0 : scrolledRow(widget);
                        for (RowShown row : repaint(widget, top)) {
                            if (row.texts().contains(error)) {
                                errorsSeen.add(row.row() + ": " + row.texts());
                            }
                        }
                    });
                    try {
                        Thread.sleep(25);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }, "t225-repaint");
            pump.setDaemon(true);
            pump.start();
            SWTBotTable reopened;
            try {
                reopened = SearchBarDriver.openCase(MainWindow.bot(), casePaths, OPEN_TIMEOUT_MS);
                // the listed case painted while the table scrolls, as after a switch
                int target = pumped.get() + SCROLL_REPAINTS;
                waitUntil("the case opened again must be painted while the table scrolls",
                        () -> pumped.get() >= target, WAIT_MS);
            } finally {
                pumping.set(Boolean.FALSE);
                pump.join(WAIT_MS);
            }
            List<RowShown> listed = UIThreadRunnable.syncExec((Result<List<RowShown>>) () -> {
                List<RowShown> rows = new ArrayList<>(repaint(reopened.widget, scrolledRow(reopened.widget)));
                rows.addAll(repaint(reopened.widget, 0));
                return rows;
            });
            assertTrue("no error text in a cell while the case opened again: " + errorsSeen, errorsSeen.isEmpty());
            for (RowShown row : listed) {
                assertFalse("no error text in the row " + row.row() + " of the case opened again: " + row.texts(),
                        row.texts().contains(error));
                assertNotNull("the row " + row.row() + " of the case opened again shows its item", row.data());
            }

            String logged = log.text();
            assertFalse("the log of the UI must have no 'Error rendering field' (T225):\n" + logged,
                    logged.contains("Error rendering field"));
            assertFalse("the log of the UI must have no 'No case session is open' of the table:\n" + logged,
                    logged.contains("No case session is open"));
            // the line names no log level: the digests of the UI log count the levels
            LOGGER.info("T225 TB-05: {} rows painted while the session closed (its reader open) showed their items"
                    + " with an empty bookmark cell, {} rows painted once it was closed stayed empty, {} repaints"
                    + " while the case opened again, {} rows of the case opened again; no error text in a cell, and"
                    + " the table logged nothing at the warning level or above ({} logger contexts captured)",
                    repaints.whileClosing().size(), repaints.afterClose().size(), pumped.get(), listed.size(),
                    log.contexts());
        } finally {
            if (!sessions.isOpen()) {
                // a failure left the case closed: the tests after this one need it open
                SearchBarDriver.openCase(MainWindow.bot(), casePaths, OPEN_TIMEOUT_MS);
            }
        }
    }

    /**
     * UI thread: the repaints of {@link #aRepaintWhileTheCaseClosesLeavesNoErrorInTheCellsOrTheLog}.
     * Holding the monitor of {@code reader}, starts the close of the case on a
     * thread of its own ({@code closer}) and waits until the session is no
     * longer ready; with the session closing and the reader open, repaints
     * the rows at the top of the table and at its middle. Then lets the close
     * go on, waits until the session is closed and repaints the same rows.
     */
    private CloseRepaints repaintWhileTheSessionCloses(Table table, IndexReader reader, AtomicReference<Thread> closer,
            AtomicReference<Throwable> closeFailure) {
        int[] tops = { 0, scrolledRow(table) };
        int bookmarkColumn = columnIndex(table, ResultColumns.BOOKMARK);
        int nameColumn = columnIndex(table, BasicProps.NAME);
        Thread close = new Thread(() -> {
            try {
                sessions.close();
            } catch (Throwable e) {
                closeFailure.set(e);
            }
        }, "t225-close");
        close.setDaemon(true);
        closer.set(close);
        List<RowShown> whileClosing = new ArrayList<>();
        String closing;
        synchronized (reader) {
            close.start();
            // the close marks the session CLOSING, then closes the source:
            // first the index reader, whose close waits for this monitor
            holdUntil(() -> sessions.getState() != SessionState.READY || closeFailure.get() != null, WAIT_MS);
            closing = sessions.getState() + ", reader references " + reader.getRefCount();
            if (sessions.getState() == SessionState.CLOSING && reader.getRefCount() > 0) {
                for (int top : tops) {
                    whileClosing.addAll(repaint(table, top));
                }
            }
        }
        holdUntil(() -> sessions.getState() == SessionState.CLOSED || closeFailure.get() != null, OPEN_TIMEOUT_MS);
        List<RowShown> afterClose = new ArrayList<>();
        if (sessions.getState() == SessionState.CLOSED) {
            for (int top : tops) {
                afterClose.addAll(repaint(table, top));
            }
        }
        return new CloseRepaints(closing, whileClosing, afterClose, bookmarkColumn, nameColumn);
    }

    /**
     * UI thread: scrolls the table to {@code top}, clears its rows and paints
     * it again, and returns the rows on the screen as they were filled
     * ({@code SWT.SetData}: by the paint, or by the first read of a row the
     * paint did not reach, as on a locked desktop).
     */
    private static List<RowShown> repaint(Table table, int top) {
        table.setTopIndex(top);
        table.clearAll();
        table.redraw();
        table.update();
        int first = table.getTopIndex();
        int visible = Math.max(1, table.getClientArea().height / Math.max(1, table.getItemHeight()));
        int last = Math.min(table.getItemCount(), first + visible);
        List<RowShown> rows = new ArrayList<>(Math.max(0, last - first));
        for (int row = first; row < last; row++) {
            TableItem item = table.getItem(row);
            List<String> texts = new ArrayList<>(table.getColumnCount());
            for (int column = 0; column < table.getColumnCount(); column++) {
                texts.add(item.getText(column));
            }
            rows.add(new RowShown(row, item.getData(), texts, item.getChecked()));
        }
        return rows;
    }

    /** UI thread: the index of the column of {@code field}. */
    private static int columnIndex(Table table, String field) {
        for (TableColumn column : table.getColumns()) {
            if (field.equals(column.getData())) {
                return table.indexOf(column);
            }
        }
        throw new AssertionError("the table has no column of " + field);
    }

    private static List<RowShown> concat(List<RowShown> first, List<RowShown> second) {
        List<RowShown> rows = new ArrayList<>(first);
        rows.addAll(second);
        return rows;
    }

    /** UI thread: waits, holding the UI thread, until {@code condition} holds or {@code timeoutMs} pass. */
    private static void holdUntil(BooleanSupplier condition, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (!condition.getAsBoolean() && System.nanoTime() - deadline < 0) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * UI thread: the results table reads the session through {@code manager},
     * set in the context of its part (e4 injects it again), or, for
     * {@code null}, through the session service again.
     */
    private static void readSessionThrough(ICaseSessionManager manager) {
        MPart part = mainWindowModel().getContext().get(EPartService.class).findPart(LayoutReset.RESULTS_PART_ID);
        assertNotNull("the part of the results table", part);
        IEclipseContext context = part.getContext();
        assertNotNull("the context of the part of the results table", context);
        if (manager == null) {
            context.remove(ICaseSessionManager.class);
        } else {
            context.set(ICaseSessionManager.class, manager);
        }
    }

    /**
     * A session manager that answers {@code session} to every
     * {@code getSession()}, counted in {@code reads}, and asks {@code manager}
     * everything else: the session as a row that read it just before the close
     * began holds it.
     */
    private static ICaseSessionManager answeringAlways(ICaseSessionManager manager, CaseSession session,
            AtomicInteger reads) {
        return (ICaseSessionManager) Proxy.newProxyInstance(ICaseSessionManager.class.getClassLoader(),
                new Class<?>[] { ICaseSessionManager.class }, (proxy, method, args) -> {
                    if ("getSession".equals(method.getName()) && method.getParameterCount() == 0) {
                        reads.incrementAndGet();
                        return session;
                    }
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "equals" -> proxy == args[0];
                            case "hashCode" -> System.identityHashCode(proxy);
                            default -> "the session manager of T225 answering " + session;
                        };
                    }
                    try {
                        return method.invoke(manager, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    // ------------------------------------------------------------------
    // the check keys

    /**
     * Ctrl+{@code key} on {@code row} must check its item and the items of
     * {@code query} (the query of the legacy table model) and nothing else;
     * Alt+{@code key} must uncheck them. The items start unchecked.
     */
    private void assertCheckKey(SWTBotTable table, ResultSet listed, int row, char key, Query query)
            throws IOException {
        IPEDMultiSource source = sessions.getSession().getSource();
        Set<IItemId> related = new LinkedHashSet<>();
        related.add(listed.result().getItem(row));
        related.addAll(LegacyRelatedQueries.checkedWith(source, query));
        for (IItemId item : related) {
            remember(apiId(item));
        }
        bookmarks.setCheckedEngine(related, false);
        int total = bookmarks.getTotalChecked();

        highlight(table, row);
        assertFalse("Ctrl+" + key + " must not reach the table",
                pressKey(table, (char) (key - 'a' + 1), key, SWT.MOD1));
        waitUntil("Ctrl+" + key + " must check the " + related.size() + " items of the legacy query",
                () -> related.stream().allMatch(item -> bookmarks.isChecked(apiId(item))), WAIT_MS);
        assertEquals("Ctrl+" + key + " must check only the items of the legacy query", total + related.size(),
                bookmarks.getTotalChecked());
        assertFalse("Alt+" + key + " must not reach the table", pressKey(table, (char) 0, key, SWT.ALT));
        waitUntil("Alt+" + key + " must uncheck the items of the legacy query",
                () -> related.stream().noneMatch(item -> bookmarks.isChecked(apiId(item))), WAIT_MS);
        assertEquals("Alt+" + key + " must uncheck only the items of the legacy query", total,
                bookmarks.getTotalChecked());
        LOGGER.info("T151 KB-05: Ctrl/Alt+{} on row {} checked and unchecked {} items", key, row, related.size());
    }

    /**
     * Rows of an item and of its parent, both listed, the parent with at most
     * {@value #MAX_SUBITEMS} subitems; {@code null} without one.
     */
    private static int[] aChildWithItsParentListed(ResultSet listed, IPEDMultiSource source) throws IOException {
        int rows = Math.min(listed.size(), ROWS_SEARCHED);
        Set<ItemId> tried = new HashSet<>();
        for (int row = 0; row < rows; row++) {
            IItemId itemId = listed.result().getItem(row);
            String parentId = source.getReader().document(source.getLuceneId(itemId), Set.of(BasicProps.PARENTID))
                    .get(BasicProps.PARENTID);
            if (parentId == null) {
                continue;
            }
            ItemId parent = new ItemId(itemId.getSourceId(), Integer.parseInt(parentId));
            if (!tried.add(parent)) {
                continue;
            }
            int parentRow = rowOf(listed, parent);
            if (parentRow < 0) {
                continue;
            }
            Query subitems = LegacyRelatedQueries.subitems(document(source, listed, parentRow));
            if (LegacyRelatedQueries.checkedWith(source, subitems).size() <= MAX_SUBITEMS) {
                return new int[] { row, parentRow };
            }
        }
        return null;
    }

    private static Document document(IPEDMultiSource source, ResultSet listed, int row) throws IOException {
        return source.getReader().document(source.getLuceneId(listed.result().getItem(row)));
    }

    /** Records the checked state of an item the test may change, to put it back after the test. */
    private boolean remember(ItemId item) {
        boolean checked = bookmarks.isChecked(item);
        checkedBefore.putIfAbsent(item, checked);
        return checked;
    }

    /** Puts back the checked state of every item the test changed, in two bulk writes. */
    private void putTheChecksBack() {
        List<IItemId> checked = new ArrayList<>();
        List<IItemId> unchecked = new ArrayList<>();
        for (Map.Entry<ItemId, Boolean> entry : checkedBefore.entrySet()) {
            if (bookmarks.isChecked(entry.getKey()) != entry.getValue()) {
                IItemId engineId = new iped.engine.data.ItemId(entry.getKey().sourceId(), entry.getKey().id());
                (entry.getValue() ? checked : unchecked).add(engineId);
            }
        }
        if (!checked.isEmpty()) {
            bookmarks.setCheckedEngine(checked, true);
        }
        if (!unchecked.isEmpty()) {
            bookmarks.setCheckedEngine(unchecked, false);
        }
    }

    // ------------------------------------------------------------------
    // the table

    /**
     * Highlights {@code rows} as a click with Shift or Ctrl does: the rows
     * selected, then one selection event for the row clicked ({@code lead}).
     */
    private static void select(SWTBotTable table, int[] rows, int lead) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            table.widget.deselectAll();
            table.widget.select(rows);
            Event event = new Event();
            event.item = table.widget.getItem(lead);
            table.widget.notifyListeners(SWT.Selection, event);
        });
    }

    /** Highlights one row as a click does. */
    private static void highlight(SWTBotTable table, int row) {
        select(table, new int[] { row }, row);
    }

    /**
     * Sends a key to the table as the platform does.
     *
     * @return whether the key still goes to the table ({@code doit})
     */
    private static boolean pressKey(SWTBotTable table, char character, int keyCode, int stateMask) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            Event event = new Event();
            event.character = character;
            event.keyCode = keyCode;
            event.stateMask = stateMask;
            event.doit = true;
            table.widget.notifyListeners(SWT.KeyDown, event);
            return event.doit;
        });
    }

    /** A click on the check box of a row: the box flips, then the selection event of the check. */
    private static void clickCheckBox(SWTBotTable table, int row) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            TableItem item = table.widget.getItem(row);
            item.getText(0); // fills a row the table cleared (virtual table)
            item.setChecked(!item.getChecked());
            Event event = new Event();
            event.item = item;
            event.detail = SWT.CHECK;
            table.widget.notifyListeners(SWT.Selection, event);
        });
    }

    /** The check box of a row, the row filled when read (virtual table). */
    private static boolean tableChecked(SWTBotTable table, int row) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            TableItem item = table.widget.getItem(row);
            item.getText(0);
            return item.getChecked();
        });
    }

    /** The field columns of the table, in order, with their widths. */
    private static ResultColumns.Layout liveColumns(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<ResultColumns.Layout>) () -> {
            List<String> fields = new ArrayList<>();
            List<Integer> widths = new ArrayList<>();
            int[] order = table.widget.getColumnOrder();
            for (int index : order) {
                TableColumn column = table.widget.getColumn(index);
                if (column.getData() instanceof String field) {
                    fields.add(field);
                    widths.add(column.getWidth());
                }
            }
            return new ResultColumns.Layout(fields, widths);
        });
    }

    /** UI thread: the column of {@code field}. */
    private static TableColumn column(SWTBotTable table, String field) {
        for (TableColumn column : table.widget.getColumns()) {
            if (field.equals(column.getData())) {
                return column;
            }
        }
        throw new AssertionError("the table has no column of " + field);
    }

    /** Moves the columns as a drag of a header does: the new order, then the move of each column. */
    private static void setColumnOrder(SWTBotTable table, int[] order) {
        UIThreadRunnable.syncExec((VoidResult) () -> table.widget.setColumnOrder(order));
    }

    /** Whether the columns show in the order they were made. */
    private static boolean naturalOrder(SWTBotTable table) {
        return UIThreadRunnable.syncExec((BoolResult) () -> Arrays.equals(table.widget.getColumnOrder(),
                naturalOrder(table.widget.getColumnCount())));
    }

    private static int[] naturalOrder(int columns) {
        int[] order = new int[columns];
        for (int i = 0; i < columns; i++) {
            order[i] = i;
        }
        return order;
    }

    /** Puts the columns of the table back through "Load last layout" over the layout they had. */
    private void putTheColumnsBack() {
        SWTBotTable table = MainWindow.bot().tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        if (liveColumns(table).equals(liveColumnsBefore)) {
            return;
        }
        ui(() -> ResultColumns.saveLayout(liveColumnsBefore));
        table.contextMenu().menu(legacy("MenuClass.ManageColumns")).menu(legacy("MenuClass.LoadLastColLayout"))
                .click();
    }

    // ------------------------------------------------------------------
    // the gallery

    /** Shows the gallery tab and waits until it lists {@code rows} cells. */
    private Gallery showGallery(int rows) {
        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(mainShell()));
        assertNotNull("the gallery part must publish its widget id", gallery);
        waitUntil("the gallery must list the " + rows + " rows of the table", () -> galleryRows(gallery) == rows,
                SEARCH_TIMEOUT_MS);
        return gallery;
    }

    private static int galleryRows(Gallery gallery) {
        return UIThreadRunnable.syncExec((IntResult) () -> gallery.isDisposed() || gallery.getItemCount() == 0 ? -1
                : gallery.getItem(0).getItemCount());
    }

    /**
     * A left click in the middle of the cell of {@code row} (scrolled into
     * view first) with the {@code stateMask} keys.
     */
    private static void clickCell(Gallery gallery, int row, int stateMask) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            GalleryItem item = gallery.getItem(0).getItem(row);
            gallery.showItem(item);
            // paint (and lay out) the scrolled cells before reading their bounds
            gallery.redraw();
            gallery.update();
            org.eclipse.swt.graphics.Rectangle bounds = item.getBounds();
            for (int type : new int[] { SWT.MouseDown, SWT.MouseUp }) {
                Event event = new Event();
                event.button = 1;
                event.x = bounds.x + bounds.width / 2;
                event.y = bounds.y + bounds.height / 2;
                event.stateMask = stateMask;
                gallery.notifyListeners(type, event);
            }
        });
    }

    private static int[] selectedCells(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            GalleryItem[] selection = gallery.getSelection();
            return Arrays.stream(selection).map(item -> item.getData(ROW_KEY)).filter(Integer.class::isInstance)
                    .mapToInt(Integer.class::cast).sorted().toArray();
        });
    }

    /** The width of the cells of the gallery. */
    private static int cellSize(Gallery gallery) {
        return UIThreadRunnable.syncExec(
                (IntResult) () -> ((AbstractGridGroupRenderer) gallery.getGroupRenderer()).getItemWidth());
    }

    /** The tool item of the gallery part with the tooltip {@code tip}. */
    private static ToolItem toolItem(Gallery gallery, String tip) {
        return UIThreadRunnable.syncExec((Result<ToolItem>) () -> {
            for (Control sibling : gallery.getParent().getChildren()) {
                if (sibling instanceof ToolBar toolBar) {
                    for (ToolItem item : toolBar.getItems()) {
                        if (tip.equals(item.getToolTipText())) {
                            return item;
                        }
                    }
                }
            }
            return null;
        });
    }

    private static boolean enabled(ToolItem item) {
        return UIThreadRunnable.syncExec((BoolResult) item::getEnabled);
    }

    /** A click on a tool item: its selection event. */
    private static void click(ToolItem item) {
        UIThreadRunnable.syncExec((VoidResult) () -> item.notifyListeners(SWT.Selection, new Event()));
    }

    /** Clicks the zoom buttons until the cells have the size they had before the test, as near as the steps go. */
    private void putTheZoomBack() {
        Gallery gallery = UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(mainShell()));
        if (gallery == null) {
            return;
        }
        ToolItem zoomIn = toolItem(gallery, Messages.getString("RcpGallery.ZoomIn"));
        ToolItem zoomOut = toolItem(gallery, Messages.getString("RcpGallery.ZoomOut"));
        for (int i = 0; i < 100 && cellSize(gallery) < cellBefore && enabled(zoomIn); i++) {
            click(zoomIn);
        }
        for (int i = 0; i < 100 && cellSize(gallery) > cellBefore && enabled(zoomOut); i++) {
            click(zoomOut);
        }
        if (cellSize(gallery) != cellBefore) {
            LOGGER.warn("The gallery cells are {} instead of the {} they had before the test", cellSize(gallery),
                    cellBefore);
        }
    }

    private static Gallery findGallery(Composite parent) {
        if (parent == null) {
            return null;
        }
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery gallery && FiltersGalleryTest.GALLERY_ID.equals(child.getData(SWTBOT_KEY))) {
                return gallery;
            }
            if (child instanceof Composite composite) {
                Gallery nested = findGallery(composite);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // the selection

    /** The shared selection of the application context. */
    private static SelectionContext sharedSelection() {
        return UIThreadRunnable.syncExec((Result<SelectionContext>) () -> {
            MWindow window = mainWindowModel();
            IEclipseContext application = window.getContext().get(MApplication.class).getContext();
            return application.get(UiEventTopics.SELECTION_KEY) instanceof SelectionContext selection ? selection
                    : null;
        });
    }

    /** The item the viewers show, or {@code null}. */
    private static ItemId shownInViewers() {
        return UIThreadRunnable.syncExec((Result<ItemId>) () -> {
            ViewerInput input = ViewerLoadCoordinator.forWindow(mainWindowModel()).currentInput();
            return input == null || input.isEmpty() ? null : input.itemId();
        });
    }

    private static ItemId apiId(IItemId itemId) {
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    private static ItemId itemOf(ResultSet resultSet, int row) {
        return apiId(resultSet.result().getItem(row));
    }

    private static int rowOf(ResultSet resultSet, ItemId item) {
        for (int row = 0; row < resultSet.size(); row++) {
            IItemId itemId = resultSet.result().getItem(row);
            if (itemId.getSourceId() == item.sourceId() && itemId.getId() == item.id()) {
                return row;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // workbench

    /** A legacy text of the desktop catalog, formatted as the legacy formats it. */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private static IEclipsePreferences prefs() {
        return InstanceScope.INSTANCE.getNode(PREFS_NODE);
    }

    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

    /** UI thread. */
    private static MWindow mainWindowModel() {
        Shell shell = mainShell();
        return shell == null ? null : (MWindow) shell.getData("modelElement");
    }

    private static <T> T ui(java.util.function.Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static void ui(Runnable runnable) {
        UIThreadRunnable.syncExec((VoidResult) runnable::run);
    }

    private interface Step {
        void run() throws Exception;
    }

    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Throwable e) {
            LOGGER.warn("Could not put the workbench back after the test", e);
            failures.add(e);
        }
    }

    private void waitUntil(String failureMessage, BooleanSupplier check, long timeoutMs) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage;
            }
        }, timeoutMs);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ResultsTableTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
