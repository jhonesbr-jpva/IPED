package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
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
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.ResultSorter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;

/**
 * The sort chosen on a column header follows every new result (task T164,
 * inventory TB-01, FR-007), as in the legacy UI, which takes the sort keys of
 * the table when a listing starts ({@code AppListener.java:63-66}) and puts
 * them back on the new result ({@code UICaseSearchFilterListener.java:52-54}):
 * after a click on the name header, a new search and a change of filter (the
 * duplicates filter on, then off) list their rows sorted by the same keys,
 * with the indicator on the same column and direction; a second click reverses
 * the order, and the next search follows it. With no sort chosen, the engine
 * order and no indicator; closing the case drops both.
 *
 * <p>
 * The order of each result is checked against {@link ResultSorter} with the
 * same keys over the engine order of the same query, the sort the T015 harness
 * checks ({@code SearchParityTest}); the engine order itself against the
 * engine search ({@link IPEDSearcher}); and the rows of the table against the
 * result. The near-live refresh is covered headless
 * ({@code SearchServiceNearLiveTest}): the harness case is not being
 * processed.
 *
 * <p>
 * Two sorts at once (task T222, inventory TB-01; finding (b) of task T194):
 * the legacy sorts one at a time behind a modal window
 * ({@code ResultTableRowSorter.java:98-108}), so the sort clicked last stays.
 * Two clicks on different headers start two sorts of the same listing, which
 * the test holds in the sort probe of the search service
 * ({@code SearchService.setSortProbe}) and ends the newer first: the older
 * one, ended last, lists nothing, and the table keeps the rows and the
 * indicator of the sort clicked last.
 *
 * <p>
 * The sort keys belong to the session, and the workbench is shared by every
 * UI test class: a test that sorted reopens the case at the end, so the
 * tests after it list their results in the engine order.
 */
public class ResultsSortTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ResultsSortTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long WAIT_MS = 60_000;
    /** The longest a held sort waits for the test: a test that died lets it go by itself. */
    private static final long HOLD_MAX_MS = 180_000;

    /** Folders of the case: a result neither empty nor the whole case. */
    private static final String FOLDERS = BasicProps.ISDIR + ":true";

    /** Names starting with "a": another result, to sort by the keys of the first. */
    private static final String NAMES_WITH_A = BasicProps.NAME + ":a*";

    /** {@code FiltersPanelPart.DUPLICATES_WIDGET_ID}. */
    private static final String DUPLICATES_TOGGLE_ID = "iped.rcp.views.filters.duplicates";

    private static final String FILTERS_TAB = Messages.getString("App.appliedFilters");

    /** Rows of the table compared with the result: this many first rows plus as many spread over the table. */
    private static final int CHECKED_ROWS = 50;

    private final SWTBot bot = MainWindow.bot();

    private ICaseSessionManager sessions;
    private SearchService searchService;

    /** Whether the test chose a sort that the session still keeps. */
    private boolean sorted;

    @Before
    public void caseOpenWithoutASort() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the results sort test",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        ResultSet current = searchService.getCurrent();
        if (current != null && current.sortField() != null) {
            // a sort left by an earlier test: the tests below start from the engine order
            SearchBarDriver.reopenCase(mainWindow().bot(), OPEN_TIMEOUT_MS);
        }
    }

    /** Drops the sort the test chose, so the next tests of the workbench list in the engine order. */
    @After
    public void dropTheSort() {
        if (sorted) {
            sorted = false;
            SearchBarDriver.reopenCase(mainWindow().bot(), OPEN_TIMEOUT_MS);
        }
    }

    @Test
    public void theSortFollowsEveryNewResultWithItsIndicator() throws IOException {
        SWTBot main = mainWindow().bot();

        // no sort chosen: the engine order and no indicator
        SWTBotTable table = SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        ResultSet folders = searchService.getCurrent();
        assumeTrue("the case must have folders to sort", folders.size() > 1);
        assertNull("no sort chosen: the engine order", folders.sortField());
        assertEngineOrder(folders, FOLDERS);
        assertSame(folders.result(), folders.engineOrder());
        assertEquals("no sort chosen: no indicator", "none", indicatorOf(table));

        // a click on the name header sorts ascending, and the indicator moves with the sorted rows
        sorted = true;
        ResultSet byName = SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
        assertTrue(byName.sortAscending());
        assertSortedLikeTheReference(byName, BasicProps.NAME, true);
        assertSameOrder("a sort keeps the engine order of the rows it sorts", folders.result(), byName.engineOrder());
        assertRowsShow(table, byName);
        assertEquals("name UP", indicatorOf(table));

        // a new search arrives sorted by the same keys, the indicator on the same column
        SearchBarDriver.runSearch(main, NAMES_WITH_A, SEARCH_TIMEOUT_MS);
        ResultSet search = searchService.getCurrent();
        assumeTrue("the case must have names starting with 'a'", search.size() > 1);
        assertListedByTheKeys(search, BasicProps.NAME, true);
        assertEngineOrder(search, NAMES_WITH_A);
        assertRowsShow(table, search);
        assertEquals("the indicator follows the keys of the new result", "name UP", indicatorOf(table));

        // a change of filter too: the duplicates filter on, then off
        for (int toggle = 0; toggle < 2; toggle++) {
            ResultSet filtered = toggleDuplicates(table);
            assertEquals(NAMES_WITH_A, filtered.queryText());
            assertListedByTheKeys(filtered, BasicProps.NAME, true);
            assertRowsShow(table, filtered);
            assertEquals("the indicator follows the keys of the filtered result", "name UP", indicatorOf(table));
        }
        assertEquals("the duplicates filter off lists the search again", search.size(),
                searchService.getCurrent().size());

        // a second click on the header reverses the order, and the next search follows it
        ResultSet descending = SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
        assertFalse(descending.sortAscending());
        assertSortedLikeTheReference(descending, BasicProps.NAME, false);
        assertEquals("name DOWN", indicatorOf(table));

        SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        ResultSet foldersDescending = searchService.getCurrent();
        assertListedByTheKeys(foldersDescending, BasicProps.NAME, false);
        assertEngineOrder(foldersDescending, FOLDERS);
        assertRowsShow(table, foldersDescending);
        assertEquals("name DOWN", indicatorOf(table));
    }

    @Test
    public void closingTheCaseDropsTheSortAndItsIndicator() throws IOException {
        SWTBot main = mainWindow().bot();
        SWTBotTable table = SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        assumeTrue("the case must have folders to sort", searchService.getCurrent().size() > 1);
        sorted = true;
        SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
        assertEquals("name UP", indicatorOf(table));

        // what File > Open Case does with the same case: the session closes and opens again
        SearchBarDriver.reopenCase(main, OPEN_TIMEOUT_MS);
        sorted = false;
        ResultSet listing = searchService.getCurrent();
        assertNull("closing the case drops the sort keys", listing.sortField());
        assertSame(listing.result(), listing.engineOrder());
        assertEquals("closing the case drops the indicator", "none", indicatorOf(table));

        SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        ResultSet folders = searchService.getCurrent();
        assertNull("a search of the reopened case keeps the engine order", folders.sortField());
        assertEngineOrder(folders, FOLDERS);
        assertRowsShow(table, folders);
        assertEquals("none", indicatorOf(table));
    }

    /**
     * TB-01 (task T222): a click on the name header and then one on the size
     * header start two sorts of the same listing, both held; the sort by
     * size, the newer one, ends first and is listed with its indicator, and
     * the sort by name, ended last, lists nothing: the table keeps the rows and
     * the indicator of the header clicked last, and the next search arrives
     * sorted by its keys.
     */
    @Test
    public void ofTwoHeldSortsTheOneClickedLastStays() throws Exception {
        SWTBot main = mainWindow().bot();
        SWTBotTable table = SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        ResultSet folders = searchService.getCurrent();
        assumeTrue("the case must have folders to sort", folders.size() > 1);
        assertNull("no sort chosen: the engine order", folders.sortField());

        HeldSorts held = new HeldSorts(BasicProps.NAME, BasicProps.LENGTH);
        Consumer<String> previous = searchService.setSortProbe(held);
        sorted = true;
        ResultSet bySize;
        try {
            clickHeader(table, BasicProps.NAME);
            assertTrue("the sort by name must reach the probe", held.awaitReached(BasicProps.NAME, SEARCH_TIMEOUT_MS));
            clickHeader(table, BasicProps.LENGTH);
            assertTrue("the sort by size must reach the probe",
                    held.awaitReached(BasicProps.LENGTH, SEARCH_TIMEOUT_MS));
            assertSame("nothing is listed while both sorts are held", folders, searchService.getCurrent());

            // the newer sort ends first: its rows and its indicator are listed
            held.letGo(BasicProps.LENGTH);
            waitUntil("the sort by size must be listed", () -> {
                ResultSet current = searchService.getCurrent();
                return current != null && current.fromSort() && BasicProps.LENGTH.equals(current.sortField())
                        && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation();
            }, SEARCH_TIMEOUT_MS);
            bySize = searchService.getCurrent();
            assertEquals("size UP", indicatorOf(table));

            // the older sort ends last: superseded, it lists nothing
            held.letGo(BasicProps.NAME);
            assertTrue("the held sort by name must go on", held.awaitPassed(BasicProps.NAME, WAIT_MS));
            waitUntil("the sort jobs must end", () -> !sortJobRunning(), WAIT_MS);
        } finally {
            held.letGoAll();
            searchService.setSortProbe(previous);
        }
        assertSame("the sort by name, ended last, must list nothing", bySize, searchService.getCurrent());
        assertEquals("the indicator stays on the header clicked last", "size UP", indicatorOf(table));
        assertSortedLikeTheReference(bySize, BasicProps.LENGTH, true);
        assertSameOrder("the sort keeps the engine order of the rows it sorts", folders.result(), bySize.engineOrder());
        assertRowsShow(table, bySize);
        LOGGER.info("T222 TB-01: of the sorts by name and by size held at once, the one by size, clicked last and"
                + " ended first, stays with {} rows; the one by name, ended last, listed nothing", bySize.size());

        // the next search follows the keys of the sort clicked last
        SearchBarDriver.runSearch(main, NAMES_WITH_A, SEARCH_TIMEOUT_MS);
        ResultSet search = searchService.getCurrent();
        assumeTrue("the case must have names starting with 'a'", search.size() > 1);
        assertListedByTheKeys(search, BasicProps.LENGTH, true);
        assertEquals("the indicator follows the keys of the new result", "size UP", indicatorOf(table));
    }

    /**
     * Clicks the header of the results table column that shows {@code field}
     * (found by the field the part keeps as column data) without waiting for
     * the sort it starts.
     */
    private static void clickHeader(SWTBotTable table, String field) {
        String header = UIThreadRunnable.syncExec((StringResult) () -> {
            for (TableColumn column : table.widget.getColumns()) {
                if (field.equals(column.getData())) {
                    return column.getText();
                }
            }
            return null;
        });
        assertNotNull("the results table shows no column for the field '" + field + "'", header);
        table.header(header).click();
    }

    /** Whether a sort job of the results table runs. */
    private static boolean sortJobRunning() {
        String name = Messages.getString("ResultsTable.Sorting");
        return Stream.of(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    /**
     * The sort probe of the test (task T222): holds the first sort by each of
     * its fields, on the thread of the sort, until the test lets it go; a sort
     * by another field, or a run again of one let go, passes.
     */
    private static final class HeldSorts implements Consumer<String> {

        private final Map<String, CountDownLatch> reached = new ConcurrentHashMap<>();
        private final Map<String, CountDownLatch> release = new ConcurrentHashMap<>();
        private final Map<String, CountDownLatch> passed = new ConcurrentHashMap<>();

        HeldSorts(String... fields) {
            for (String field : fields) {
                reached.put(field, new CountDownLatch(1));
                release.put(field, new CountDownLatch(1));
                passed.put(field, new CountDownLatch(1));
            }
        }

        @Override
        public void accept(String field) {
            CountDownLatch go = release.get(field);
            if (go == null || reached.get(field).getCount() == 0) {
                return;
            }
            reached.get(field).countDown();
            try {
                if (!go.await(HOLD_MAX_MS, TimeUnit.MILLISECONDS)) {
                    LOGGER.warn("The held sort by {} went on by itself after {} ms", field, HOLD_MAX_MS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                passed.get(field).countDown();
            }
        }

        boolean awaitReached(String field, long timeoutMs) throws InterruptedException {
            return reached.get(field).await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        boolean awaitPassed(String field, long timeoutMs) throws InterruptedException {
            return passed.get(field).await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        void letGo(String field) {
            release.get(field).countDown();
        }

        void letGoAll() {
            release.values().forEach(CountDownLatch::countDown);
        }
    }

    /**
     * Checks that {@code listed}, a result set of a query, carries the sort
     * keys and lists its rows in their order, and is not marked as a sort.
     */
    private void assertListedByTheKeys(ResultSet listed, String field, boolean ascending) throws IOException {
        assertFalse("a result set of a query is not a sort, even sorted", listed.fromSort());
        assertEquals("the sort keys follow the new result", field, listed.sortField());
        assertEquals("the sort direction follows the new result", ascending, listed.sortAscending());
        assertSortedLikeTheReference(listed, field, ascending);
    }

    /**
     * The rows of {@code listed} in the order of {@link ResultSorter} with the
     * given keys over its engine order (stable; descending is the exact
     * reverse of ascending, divergence DV-01).
     */
    private void assertSortedLikeTheReference(ResultSet listed, String field, boolean ascending) throws IOException {
        assertEquals(listed.size(), listed.engineOrder().getLength());
        MultiSearchResult reference = ResultSorter.sort(source(), listed.engineOrder(), field, ascending);
        assertSameOrder("rows of '" + listed.queryText() + "' sorted by " + field + (ascending ? " ascending" : " descending"),
                reference, listed.result());
    }

    /** The engine order of {@code listed} is the one of the engine search of {@code query}. */
    private void assertEngineOrder(ResultSet listed, String query) throws IOException {
        FilterStateService filters = service(FilterStateService.class);
        assertFalse("no filter may be active for the engine order check: " + filters.getActiveFilters(),
                filters.hasFilters());
        assertSameOrder("engine order of '" + query + "'", new IPEDSearcher(source(), query).multiSearch(),
                listed.engineOrder());
    }

    private static void assertSameOrder(String message, MultiSearchResult expected, MultiSearchResult actual) {
        assertEquals(message + ": number of rows", expected.getLength(), actual.getLength());
        for (int i = 0; i < expected.getLength(); i++) {
            if (!expected.getItem(i).equals(actual.getItem(i))) {
                fail(message + ": row " + i + " holds " + describe(actual.getItem(i)) + ", expected "
                        + describe(expected.getItem(i)));
            }
        }
    }

    private static String describe(IItemId item) {
        return item.getSourceId() + "/" + item.getId();
    }

    /**
     * The table rows show {@code listed}: the item of each compared row (the
     * first {@value #CHECKED_ROWS} rows and {@value #CHECKED_ROWS} rows spread
     * from the first to the last) is the item of the result in that position.
     * Read in one UI-thread run, so the table cannot change in between.
     */
    private static void assertRowsShow(SWTBotTable table, ResultSet listed) {
        List<String> mismatches = UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            int rowCount = table.widget.getItemCount();
            TreeSet<Integer> rows = new TreeSet<>();
            for (int i = 0; i < Math.min(rowCount, CHECKED_ROWS); i++) {
                rows.add(i);
            }
            for (int i = 0; rowCount > 1 && i < CHECKED_ROWS; i++) {
                rows.add((int) ((long) i * (rowCount - 1) / (CHECKED_ROWS - 1)));
            }
            List<String> wrong = new ArrayList<>();
            for (int row : rows) {
                TableItem item = table.widget.getItem(row);
                item.getText(0); // a virtual row is filled when read
                Object shown = item.getData();
                IItemId expected = listed.result().getItem(row);
                if (!expected.equals(shown)) {
                    wrong.add("row " + row + ": " + (shown instanceof IItemId id ? describe(id) : shown) + " instead of "
                            + describe(expected));
                }
            }
            return wrong;
        });
        assertTrue("the table rows must show the result " + listed.generation() + ": " + mismatches,
                mismatches.isEmpty());
    }

    /** The sort indicator of the table: "field UP|DOWN", or "none". */
    private static String indicatorOf(SWTBotTable table) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            TableColumn column = table.widget.getSortColumn();
            int direction = table.widget.getSortDirection();
            if (column == null) {
                return direction == SWT.NONE ? "none" : "no column, direction " + direction;
            }
            return column.getData() + (direction == SWT.UP ? " UP" : direction == SWT.DOWN ? " DOWN" : " NONE");
        });
    }

    /**
     * Toggles the duplicates filter of the filters panel and waits until the
     * table lists the new result set; the tab the filters stack showed is
     * selected again.
     */
    private ResultSet toggleDuplicates(SWTBotTable table) {
        SWTBotCTabItem filtersTab = bot.cTabItem(FILTERS_TAB);
        CTabItem previous = UIThreadRunnable.syncExec((Result<CTabItem>) () -> filtersTab.widget.getParent()
                .getSelection());
        long before = searchService.getCurrent().generation();
        filtersTab.activate();
        try {
            bot.checkBoxWithId(DUPLICATES_TOGGLE_ID).click();
            waitUntil("the duplicates filter did not list a new result", () -> {
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > before && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation();
            }, SEARCH_TIMEOUT_MS);
        } finally {
            if (previous != null && previous != filtersTab.widget) {
                new SWTBotCTabItem(previous).activate();
            }
        }
        return searchService.getCurrent();
    }

    private IPEDMultiSource source() {
        return sessions.getSession().getSource();
    }

    private static SWTBotShell mainWindow() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell candidate : Display.getDefault().getShells()) {
                if (candidate.getData("modelElement") instanceof MWindow) {
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell);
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
        BundleContext context = FrameworkUtil.getBundle(ResultsSortTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered by iped.rcp.core", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
