package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCTabItem;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.specialized.bridge.LegacyUiBridge;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;

/**
 * The selection of the results table across a change of result (task T168,
 * inventory TB-14 and TB-02, FR-007), as in the legacy table: a new search or
 * a change of filter clears the selection and empties the viewers
 * ({@code UICaseSearchFilterListener.java:47-60},
 * {@code ResultTableListener.java:82-89}); a sort highlights the lead item
 * again at its new row ({@code ResultTableRowSorter.java:126-149}), with the
 * gallery following; the refresh of a near-live reload (FR-029) keeps every
 * highlighted item, with the same shared selection, so the viewers do not
 * reload. After each of them no highlighted row shows an item other than
 * those of the shared selection, and the viewers show its active item.
 *
 * <p>
 * The actions resolve the highlighted rows by position against the result
 * set the table lists: after selecting every row of a result of at least
 * {@value #BIG_RESULT} rows, the bookmark manager adds all of them, also the
 * rows the virtual table never painted ({@code BookmarksManager.java:550-551}),
 * and the refresh of a near-live reload keeps them all highlighted without
 * holding the UI thread (the table does not highlight them row by row);
 * and Space pressed while a new result set is already active but not yet
 * listed toggles the item the user saw highlighted, not the item of the new
 * result set at that row. Of two selections of the specialized views in a
 * row, the table highlights the newer one, also when the older one takes
 * longer to resolve. The select-all is the one of the native Ctrl+A of
 * the table: every row selected, then the selection event SWT sends after a
 * selection change of the user. The headless side (the lineage of the result
 * sets, what each change keeps, rows out of range) is covered by
 * {@code SearchServiceNearLiveTest}, {@code SelectionCarryTest} and
 * {@code CheckActionsTest}.
 *
 * <p>
 * The workbench is shared by every UI test class: each test starts from its
 * own search, a test that sorted reopens the case at the end (the sort keys
 * belong to the session, T164), and the case is left as found (bookmark files
 * put back byte for byte, {@link CaseBookmarkFiles}; checked states and the
 * test bookmark undone).
 */
public class ResultsSelectionTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ResultsSelectionTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long WAIT_MS = 60_000;

    /** Folders of the case: a result neither empty nor the whole case. */
    private static final String FOLDERS = BasicProps.ISDIR + ":true";

    /** Names starting with "a": another result. */
    private static final String NAMES_WITH_A = BasicProps.NAME + ":a*";

    /** Rows of the select-all test: the size of the Aceite of T168. */
    private static final int BIG_RESULT = 100_000;

    private static final String BOOKMARK = "T168 Ctrl+A";

    /**
     * Longest the UI thread may be held while a near-live refresh keeps every
     * row of a big result highlighted. Highlighting them row by row held it
     * for 21.8 s over the 502,283 rows of the reference listing (7 to 50 us
     * a row measured on Windows: 3.5 s at the fastest).
     */
    private static final long MAX_UI_HOLD_MS = 3_000;

    /** Period of the empty tasks that time how long the UI thread is held. */
    private static final long PING_MS = 50;

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String GALLERY_TAB = Messages.getString("App.Gallery");
    private static final String FILTERS_TAB = Messages.getString("App.appliedFilters");
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    /** Data key of a gallery cell with its row ({@code ResultGallery.ROW_KEY}). */
    private static final String ROW_KEY = "iped.rcp.views.gallery.row";

    /** Highlighted rows whose content is compared with the result: this many first ones plus as many spread. */
    private static final int CHECKED_ROWS = 50;

    private final SWTBot bot = new SWTBot();

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private BookmarkService bookmarks;

    private CaseBookmarkFiles files;
    private final Map<ItemId, Boolean> checkedBefore = new LinkedHashMap<>();
    private boolean createdBookmark;

    /** Whether the test chose a sort that the session still keeps. */
    private boolean sorted;

    @Before
    public void caseOpenWithoutASort() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the results selection test",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        bookmarks = service(BookmarkService.class);
        ResultSet current = searchService.getCurrent();
        if (current != null && current.sortField() != null) {
            // a sort left by an earlier test: the tests below start from the engine order
            SearchBarDriver.reopenCase(mainBot(), OPEN_TIMEOUT_MS);
        }
        bot.cTabItem(RESULTS_TAB).activate();
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        try {
            closeOpenDialogs();
            for (Map.Entry<ItemId, Boolean> entry : checkedBefore.entrySet()) {
                if (bookmarks.isChecked(entry.getKey()) != entry.getValue()) {
                    bookmarks.setChecked(entry.getKey(), entry.getValue());
                }
            }
            if (createdBookmark && bookmarks.getBookmarkNames().contains(BOOKMARK)) {
                bookmarks.deleteBookmark(BOOKMARK);
            }
        } finally {
            try {
                if (files != null) {
                    files.restore();
                }
            } finally {
                try {
                    bot.cTabItem(RESULTS_TAB).activate();
                } finally {
                    if (sorted) {
                        sorted = false;
                        SearchBarDriver.reopenCase(mainBot(), OPEN_TIMEOUT_MS);
                    }
                }
            }
        }
    }

    /**
     * A new search and a change of filter (the duplicates filter on, then
     * off) clear the selection of the table and of the gallery, and publish
     * the empty selection that empties the viewers.
     */
    @Test
    public void aNewSearchOrFilterClearsTheSelectionAndEmptiesTheViewers() {
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs three folders", table.rowCount() >= 3);
        table.select(0, 2);
        Snapshot highlighted = waitCoherent(table, "two folders highlighted");
        assertEquals(2, highlighted.shared().selectedItems().size());

        SearchBarDriver.runSearch(main, NAMES_WITH_A, SEARCH_TIMEOUT_MS);
        assertNothingHighlighted(table, "a new search");

        for (String step : List.of("the duplicates filter on", "the duplicates filter off")) {
            assumeTrue("the case needs two names starting with 'a'", table.rowCount() >= 2);
            table.select(0, 1);
            waitCoherent(table, "two rows highlighted before " + step);
            toggleDuplicates(table);
            assertNothingHighlighted(table, step);
        }
    }

    /**
     * A sort highlights the lead item alone at its new row (the active item
     * of the selection, the one the viewers show) and the gallery follows; a
     * second sort keeps it again.
     */
    @Test
    public void aSortHighlightsTheLeadItemAtItsNewRowAndTheGalleryFollows() {
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        int rows = table.rowCount();
        assumeTrue("the case needs three folders", rows >= 3);
        Gallery gallery = showGallery(rows);
        bot.cTabItem(RESULTS_TAB).activate();

        // SWTBot selects row 1, then row 2: row 2 is the lead row, whose item
        // the viewers show, as the legacy table shows the item of its lead
        // row (task T151, inventory TB-02)
        table.select(1, 2);
        Snapshot before = waitCoherent(table, "two folders highlighted");
        ItemId lead = before.shared().activeItem();
        assertEquals("the active item is the item of the lead row", itemOf(before.listed(), 2), lead);
        waitUntil("the gallery must follow the two highlighted rows",
                () -> Arrays.equals(new int[] { 1, 2 }, selectedCells(gallery)), WAIT_MS);

        for (int click = 0; click < 2; click++) {
            sorted = true;
            ResultSet byName = SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
            assertEquals("the second click reverses the order", click == 0, byName.sortAscending());
            int newRow = rowOf(byName, lead);
            assertTrue("the sorted rows must still show the lead item", newRow >= 0);
            String step = "sorted by name " + (byName.sortAscending() ? "ascending" : "descending");

            Snapshot after = waitCoherent(table, step);
            assertEquals(step + ": the lead item alone stays highlighted, at its new row", "[" + newRow + "]",
                    Arrays.toString(after.rows()));
            assertEquals(step + ": the viewers keep showing the lead item", lead, after.shared().activeItem());
            assertEquals(List.of(lead), after.shared().selectedItems());
            waitUntil(step + ": the gallery must follow the lead row " + newRow,
                    () -> Arrays.equals(new int[] { newRow }, selectedCells(gallery)), WAIT_MS);
        }
    }

    /**
     * The refresh of a near-live reload (FR-029, the source reopened as the
     * commit monitor does) keeps every highlighted item, with the same shared
     * selection: the viewers do not reload.
     */
    @Test
    public void aNearLiveRefreshKeepsEveryHighlightedItem() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs four folders", table.rowCount() >= 4);
        table.select(0, 2, 3);
        Snapshot before = waitCoherent(table, "three folders highlighted");
        ResultSet listed = before.listed();

        // what the commit monitor of a near-live session does on each commit
        assertTrue("the near-live reload must swap the source", ((CaseSessionService) sessions).reloadSources());
        waitUntil("the refresh of the reload must be listed", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current != listed && table.rowCount() == current.size()
                    && SearchBarDriver.columnsSettled(table) >= current.generation();
        }, SEARCH_TIMEOUT_MS);
        ResultSet refreshed = searchService.getCurrent();
        assertEquals("the reload refreshes the same listing", ResultSet.Relation.REFRESHED,
                refreshed.relationTo(listed));

        Snapshot after = waitCoherent(table, "after the near-live refresh");
        assertEquals("every highlighted item stays highlighted", before.highlighted(), after.highlighted());
        assertSame("the same selection: the viewers do not reload", before.shared(), after.shared());
    }

    /**
     * Ctrl+A in a result of at least {@value #BIG_RESULT} rows highlights every
     * row, and the shared selection and the bookmark manager act on every row,
     * also the ones the virtual table never painted.
     */
    @Test
    public void selectingEveryRowOfABigResultBookmarksEveryRow() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        assumeTrue("the case already has the bookmark " + BOOKMARK, !bookmarks.getBookmarkNames().contains(BOOKMARK));
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        ResultSet all = searchService.getCurrent();
        int rows = all.size();
        assumeTrue("the case must list at least " + BIG_RESULT + " items, it lists " + rows, rows >= BIG_RESULT);
        bookmarks.createBookmark(BOOKMARK);
        createdBookmark = true;
        try {
            assertTrue("the table must take Ctrl+A", pressSelectAll(table));
            Snapshot selected = waitCoherent(table, "every row selected");
            assertEquals("Ctrl+A must highlight every row", rows, selected.rows().length);
            assertEquals("the shared selection holds every row", rows, selected.shared().selectedItems().size());
            assertEquals("the last row, never painted", itemOf(all, rows - 1),
                    selected.shared().selectedItems().get(rows - 1));

            SWTBotShell manager = openManager(table);
            SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
            int bookmarkRow = rowOf(list, BOOKMARK);
            assertTrue("the manager must list the test bookmark", bookmarkRow >= 0);
            list.select(bookmarkRow);
            manager.bot().button(Messages.getString("BookmarksManager.Add")).click();
            waitUntil("the bookmark must get every highlighted row (" + rows + ")",
                    () -> bookmarks.getBookmarkCount(BOOKMARK) == rows, WAIT_MS);
            manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(manager), WAIT_MS);

            assertEquals(rows, bookmarks.getBookmarkCount(BOOKMARK));
            assertTrue("the last row, never painted, is in the bookmark",
                    bookmarks.getBookmarksOf(itemOf(all, rows - 1)).contains(BOOKMARK));
        } finally {
            // a selection of every row stays out of the next tests
            unselectEveryRow(table);
        }
    }

    /**
     * The refresh of a near-live reload after Ctrl+A in a result of at least
     * {@value #BIG_RESULT} rows keeps every row highlighted, with the same
     * shared selection, without holding the UI thread: the table highlights
     * every row at once, not row by row (a window message per row on
     * Windows). The UI thread is timed by empty tasks posted to it from
     * another thread while the refresh is listed.
     */
    @Test
    public void aNearLiveRefreshAfterCtrlAKeepsEveryRowWithoutHoldingTheUiThread() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        ResultSet listed = searchService.getCurrent();
        int rows = listed.size();
        assumeTrue("the case must list at least " + BIG_RESULT + " items, it lists " + rows, rows >= BIG_RESULT);
        try {
            assertTrue("the table must take Ctrl+A", pressSelectAll(table));
            Snapshot before = waitCoherent(table, "every row selected");
            assertEquals("Ctrl+A must highlight every row", rows, before.rows().length);

            UiThreadHold hold = new UiThreadHold(Display.getDefault());
            try {
                // what the commit monitor of a near-live session does on each commit
                assertTrue("the near-live reload must swap the source",
                        ((CaseSessionService) sessions).reloadSources());
                waitUntil("the refresh of the reload must be listed", () -> {
                    ResultSet current = searchService.getCurrent();
                    return current != null && current != listed && table.rowCount() == current.size()
                            && SearchBarDriver.columnsSettled(table) >= current.generation();
                }, SEARCH_TIMEOUT_MS);
            } finally {
                // the wait of a task posted while the rows were listed counts too
                hold.close();
            }
            long longest = hold.longestMs();
            ResultSet refreshed = searchService.getCurrent();
            assertEquals("the reload refreshes the same listing", ResultSet.Relation.REFRESHED,
                    refreshed.relationTo(listed));
            LOGGER.info("T168 near-live refresh of {} highlighted rows: the UI thread was held for {} ms at most",
                    rows, longest);

            Snapshot after = waitCoherent(table, "after the near-live refresh");
            assertEquals("every row stays highlighted", refreshed.size(), after.rows().length);
            assertSame("the same selection: the viewers do not reload", before.shared(), after.shared());
            assertTrue("the refresh held the UI thread for " + longest + " ms (at most " + MAX_UI_HOLD_MS
                    + " ms)", longest <= MAX_UI_HOLD_MS);
        } finally {
            // a selection of every row stays out of the next tests
            unselectEveryRow(table);
        }
    }

    /**
     * Two selections of the specialized views in a row (a marker click of the
     * map publishes a clear and then the marker): the table highlights the
     * rows of the newer one, also when the older one takes longer to resolve.
     * Here the older one is the item of the last row, found after a scan of
     * every row, and the newer one the item of the first row.
     */
    @Test
    public void theNewerSelectionOfTheSpecializedViewsWins() {
        SWTBot main = mainBot();
        SWTBotTable table = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        ResultSet all = searchService.getCurrent();
        int rows = all.size();
        assumeTrue("the case needs two items", rows >= 2);
        ItemId last = itemOf(all, rows - 1);
        ItemId first = itemOf(all, 0);
        try {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                IEclipseContext application = mainWindowModel().getContext().get(MApplication.class).getContext();
                application.set(UiEventTopics.SELECTION_KEY,
                        new SelectionContext(last, List.of(last), LegacyUiBridge.ORIGIN_ID));
                application.set(UiEventTopics.SELECTION_KEY,
                        new SelectionContext(first, List.of(first), LegacyUiBridge.ORIGIN_ID));
            });
            waitUntil("the table must highlight the first row, of the newer selection",
                    () -> Arrays.equals(new int[] { 0 }, highlightedRows(table)), WAIT_MS);
            // the older selection, resolved after the scan, must not win later:
            // both jobs end, and the rows they show are posted before this check
            waitUntil("the jobs that resolve the selections of the specialized views must end",
                    () -> Job.getJobManager().find(ResultsTablePart.SPECIALIZED_SELECTION_FAMILY).length == 0,
                    WAIT_MS);
            UIThreadRunnable.syncExec((VoidResult) () -> {
            });
            assertEquals("the older selection of the specialized views must not win", "[0]",
                    Arrays.toString(highlightedRows(table)));
        } finally {
            // the shared selection goes back to the one of the table
            unselectEveryRow(table);
        }
    }

    /**
     * Space pressed while a new result set is already active but the table
     * still lists the previous one (it lists a new result set in a later UI
     * task) toggles the item the user saw highlighted; the item of the new
     * result set at that row stays as it was. Then the table lists the new
     * rows with nothing highlighted.
     */
    @Test
    public void spaceDuringAResultSwitchTogglesTheItemTheUserSawHighlighted() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        SWTBot main = mainBot();
        SearchBarDriver.runSearch(main, NAMES_WITH_A, SEARCH_TIMEOUT_MS);
        ResultSet names = searchService.getCurrent();
        SWTBotTable table = SearchBarDriver.runSearch(main, FOLDERS, SEARCH_TIMEOUT_MS);
        ResultSet folders = searchService.getCurrent();
        int row = firstRowWithAnotherItem(folders, names);
        assumeTrue("the folders and the names starting with 'a' must differ in a row", row >= 0);
        ItemId seen = itemOf(folders, row);
        ItemId other = itemOf(names, row);
        checkedBefore.put(seen, bookmarks.isChecked(seen));
        checkedBefore.put(other, bookmarks.isChecked(other));
        table.select(row);
        waitCoherent(table, "a folder highlighted");

        // one UI task: the search installs the names in the service while the
        // table still lists the folders, then Space is pressed in the table
        AtomicReference<ResultSet> installed = new AtomicReference<>();
        AtomicReference<ResultSet> activeAtTheKey = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Thread search = new Thread(() -> {
                try {
                    installed.set(searchService.runSearch(NAMES_WITH_A));
                } catch (Throwable t) {
                    failure.set(t);
                }
            }, "T168 result switch");
            search.start();
            try {
                search.join(SEARCH_TIMEOUT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            activeAtTheKey.set(searchService.getCurrent());
            table.widget.notifyListeners(SWT.KeyDown, spaceKey());
        });
        assertNull("the search of the switch failed: " + failure.get(), failure.get());
        assertNotNull("the search of the switch did not end", installed.get());
        assertSame("the new result set was active when Space was pressed", installed.get(), activeAtTheKey.get());
        assertEquals("the new rows are the names starting with 'a'", other, itemOf(installed.get(), row));

        assertEquals("Space must toggle the item the user saw highlighted", !checkedBefore.get(seen),
                bookmarks.isChecked(seen));
        assertEquals("Space must not toggle the item of the new result set at that row", checkedBefore.get(other),
                bookmarks.isChecked(other));

        waitUntil("the table must list the new rows", () -> table.rowCount() == installed.get().size()
                && SearchBarDriver.columnsSettled(table) >= installed.get().generation(), SEARCH_TIMEOUT_MS);
        assertNothingHighlighted(table, "the result switch");
    }

    // ------------------------------------------------------------------
    // what the table highlights, the shared selection and the viewers

    /**
     * What the results table highlights, the shared selection and what the
     * viewers show, read in one UI task.
     *
     * @param listed      the active result set, which the table must list
     * @param itemCount   rows of the table
     * @param rows        highlighted rows, ascending
     * @param highlighted items of the highlighted rows in {@code listed}
     * @param wrongRows   highlighted rows that do not show their item of
     *                    {@code listed} (a sample of the rows is read)
     * @param shared      the shared selection ({@link UiEventTopics#SELECTION_KEY})
     * @param shownItem   the item the viewers show, or {@code null}
     * @param pending     whether the viewers are still resolving a selection
     */
    private record Snapshot(ResultSet listed, int itemCount, int[] rows, List<ItemId> highlighted,
            List<String> wrongRows, SelectionContext shared, ItemId shownItem, boolean pending) {

        /** What breaks the Aceite of T168, or {@code null}. */
        String problem() {
            if (listed == null) {
                return "no result set is active";
            }
            if (itemCount != listed.size()) {
                return "the table shows " + itemCount + " rows, the active result set has " + listed.size();
            }
            if (!wrongRows.isEmpty()) {
                return "highlighted rows that do not show their item: " + wrongRows;
            }
            if (shared == null) {
                return "no shared selection";
            }
            if (!shared.selectedItems().equals(highlighted)) {
                return "the shared selection holds " + describe(shared.selectedItems())
                        + ", the highlighted rows " + Arrays.toString(Arrays.copyOf(rows, Math.min(rows.length, 10)))
                        + " show " + describe(highlighted);
            }
            ItemId active = shared.activeItem();
            if (highlighted.isEmpty() ? active != null : !highlighted.contains(active)) {
                return "the active item " + active + " is not one of the highlighted items " + describe(highlighted);
            }
            if (pending) {
                return "the viewers are still resolving " + active;
            }
            if (!Objects.equals(active, shownItem)) {
                return "the viewers show " + shownItem + " instead of " + active;
            }
            return null;
        }

        private static String describe(List<ItemId> items) {
            return items.size() <= 5 ? items.toString() : items.size() + " items starting with " + items.subList(0, 5);
        }
    }

    private Snapshot snapshot(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<Snapshot>) () -> {
            ResultSet listed = searchService.getCurrent();
            int[] rows = table.widget.getSelectionIndices();
            Arrays.sort(rows);
            List<ItemId> highlighted = new ArrayList<>(rows.length);
            List<String> wrongRows = new ArrayList<>();
            if (listed != null) {
                for (int row : rows) {
                    if (row < listed.size()) {
                        highlighted.add(apiId(listed.result().getItem(row)));
                    } else {
                        wrongRows.add("row " + row + " (the result set has " + listed.size() + " rows)");
                    }
                }
                for (int index : sample(rows.length)) {
                    int row = rows[index];
                    if (row >= listed.size()) {
                        continue;
                    }
                    TableItem item = table.widget.getItem(row);
                    item.getText(0); // a virtual row is filled when read
                    IItemId expected = listed.result().getItem(row);
                    if (!expected.equals(item.getData())) {
                        wrongRows.add("row " + row + " shows " + item.getData() + " instead of "
                                + apiId(expected));
                    }
                }
            }
            MWindow window = mainWindowModel();
            IEclipseContext application = window.getContext().get(MApplication.class).getContext();
            Object shared = application.get(UiEventTopics.SELECTION_KEY);
            ViewerLoadCoordinator coordinator = ViewerLoadCoordinator.forWindow(window);
            ViewerInput input = coordinator.currentInput();
            ItemId shown = input == null || input.isEmpty() ? null : input.itemId();
            return new Snapshot(listed, table.widget.getItemCount(), rows, highlighted, wrongRows,
                    shared instanceof SelectionContext selection ? selection : null, shown, coordinator.isPending());
        });
    }

    /** Indices of the rows whose content is read: the first ones and some spread up to the last. */
    private static TreeSet<Integer> sample(int count) {
        TreeSet<Integer> indices = new TreeSet<>();
        for (int i = 0; i < Math.min(count, CHECKED_ROWS); i++) {
            indices.add(i);
        }
        for (int i = 0; count > 1 && i < CHECKED_ROWS; i++) {
            indices.add((int) ((long) i * (count - 1) / (CHECKED_ROWS - 1)));
        }
        return indices;
    }

    /**
     * Waits until no highlighted row shows an item other than those of the
     * shared selection and the viewers show its active item (the Aceite of
     * T168), and returns what was read then.
     */
    private Snapshot waitCoherent(SWTBotTable table, String step) {
        AtomicReference<Snapshot> last = new AtomicReference<>();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                Snapshot snapshot = snapshot(table);
                last.set(snapshot);
                return snapshot.problem() == null;
            }

            @Override
            public String getFailureMessage() {
                Snapshot snapshot = last.get();
                return step + ": " + (snapshot == null ? "nothing read" : snapshot.problem());
            }
        }, WAIT_MS);
        return last.get();
    }

    /** Nothing highlighted in the table nor in the gallery, the shared selection empty, the viewers empty. */
    private void assertNothingHighlighted(SWTBotTable table, String step) {
        Snapshot snapshot = waitCoherent(table, step);
        assertEquals(step + ": no row may stay highlighted", "[]", Arrays.toString(snapshot.rows()));
        assertNull(step + ": the shared selection must be empty", snapshot.shared().activeItem());
        assertTrue(snapshot.shared().selectedItems().isEmpty());
        Gallery gallery = findGallery();
        if (gallery != null) {
            waitUntil(step + ": no gallery cell may stay selected",
                    () -> selectedCells(gallery).length == 0, WAIT_MS);
        }
    }

    // ------------------------------------------------------------------
    // actions

    /**
     * Presses Ctrl+A in the table: the key event goes through the filters of
     * the display (the e4 key bindings) and the listeners of the table, as a
     * key the user types (SWTBot posts no real key to a window without the
     * focus of the system).
     *
     * @return whether the table took the key
     */
    private static boolean pressSelectAll(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            Event event = new Event();
            event.character = (char) 1; // what Windows reports for Ctrl+A
            event.keyCode = 'a';
            event.stateMask = SWT.MOD1;
            event.doit = true;
            table.widget.notifyListeners(SWT.KeyDown, event);
            return !event.doit;
        });
    }

    /**
     * Unhighlights every row as a click that leaves no row highlighted does:
     * the rows deselected, then one selection event. The {@code unselect} of
     * SWTBot deselects the rows one by one with a selection event each, and
     * each event publishes the rows still highlighted: hours over every row of
     * the case.
     */
    private static void unselectEveryRow(SWTBotTable table) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            table.widget.deselectAll();
            table.widget.notifyListeners(SWT.Selection, new Event());
        });
    }

    /** The highlighted rows of the table, ascending. */
    private static int[] highlightedRows(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            int[] rows = table.widget.getSelectionIndices();
            Arrays.sort(rows);
            return rows;
        });
    }

    private static Event spaceKey() {
        Event event = new Event();
        event.character = ' ';
        event.keyCode = ' ';
        event.doit = true;
        return event;
    }

    /**
     * Toggles the duplicates filter of the filters panel and waits until the
     * table lists the new result set; the tab the filters stack showed is
     * selected again.
     */
    private void toggleDuplicates(SWTBotTable table) {
        SWTBotCTabItem filtersTab = bot.cTabItem(FILTERS_TAB);
        CTabItem previous = UIThreadRunnable.syncExec((Result<CTabItem>) () -> filtersTab.widget.getParent()
                .getSelection());
        long before = searchService.getCurrent().generation();
        filtersTab.activate();
        try {
            bot.checkBoxWithId(FiltersGalleryTest.DUPLICATES_TOGGLE_ID).click();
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
    }

    private SWTBotShell openManager(SWTBotTable results) {
        results.contextMenu().menu(Messages.getString("MenuClass.ManageBookmarks")).click();
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withText(Messages.getString("BookmarksManager.Title")));
        bot.waitUntil(opened, WAIT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** Closes a manager (or one of its messages) left open by a failed step. */
    private void closeOpenDialogs() {
        try {
            for (SWTBotShell shell : bot.shells()) {
                if (Messages.getString("BookmarksManager.Title").equals(shell.getText()) && shell.isOpen()) {
                    shell.close();
                }
            }
        } catch (RuntimeException e) {
            // nothing open, or the workbench is gone
        }
    }

    // ------------------------------------------------------------------
    // the gallery

    /** Shows the gallery tab and waits until it lists {@code rows} cells. */
    private Gallery showGallery(int rows) {
        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = findGallery();
        assertNotNull("the gallery part must publish its widget id", gallery);
        waitUntil("the gallery must list " + rows + " cells", () -> galleryCells(gallery) == rows,
                SEARCH_TIMEOUT_MS);
        return gallery;
    }

    private static int galleryCells(Gallery gallery) {
        return UIThreadRunnable.syncExec((IntResult) () -> gallery.isDisposed() || gallery.getItemCount() == 0 ? -1
                : gallery.getItem(0).getItemCount());
    }

    private static int[] selectedCells(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            GalleryItem[] selection = gallery.getSelection();
            return Arrays.stream(selection).map(item -> item.getData(ROW_KEY)).filter(Integer.class::isInstance)
                    .mapToInt(Integer.class::cast).sorted().toArray();
        });
    }

    /** The gallery widget of the main window, or {@code null} when the part was never created. */
    private static Gallery findGallery() {
        return UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(mainShell()));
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
    // items and rows

    private static ItemId apiId(IItemId itemId) {
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    private static ItemId itemOf(ResultSet resultSet, int row) {
        return apiId(resultSet.result().getItem(row));
    }

    /** First row of {@code resultSet} that shows {@code item}, or -1. */
    private static int rowOf(ResultSet resultSet, ItemId item) {
        for (int row = 0; row < resultSet.size(); row++) {
            if (item.equals(itemOf(resultSet, row))) {
                return row;
            }
        }
        return -1;
    }

    /** First row where the two result sets show different items, or -1. */
    private static int firstRowWithAnotherItem(ResultSet a, ResultSet b) {
        for (int row = 0; row < Math.min(a.size(), b.size()); row++) {
            if (!a.result().getItem(row).equals(b.result().getItem(row))) {
                return row;
            }
        }
        return -1;
    }

    /** Row of a bookmark in the list of the manager (the row keeps the name as data). */
    private static int rowOf(SWTBotTable list, String name) {
        return UIThreadRunnable.syncExec((IntResult) () -> {
            TableItem[] items = list.widget.getItems();
            for (int i = 0; i < items.length; i++) {
                if (name.equals(items[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
    }

    // ------------------------------------------------------------------
    // workbench

    /**
     * Times the UI thread: from another thread, posts an empty task to it
     * every {@value #PING_MS} ms and keeps the longest wait for one to run,
     * until closed.
     */
    private static final class UiThreadHold {

        private final AtomicLong longestMs = new AtomicLong();
        private final Thread pinger;
        private volatile boolean stopped;

        UiThreadHold(Display display) {
            pinger = new Thread(() -> {
                while (!stopped && !display.isDisposed()) {
                    long start = System.nanoTime();
                    display.syncExec(() -> {
                        // nothing: the time the UI thread takes to get to it
                    });
                    longestMs.accumulateAndGet((System.nanoTime() - start) / 1_000_000, Math::max);
                    try {
                        Thread.sleep(PING_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "T168 UI thread hold");
            pinger.setDaemon(true);
            pinger.start();
        }

        /** The longest wait so far, in milliseconds. */
        long longestMs() {
            return longestMs.get();
        }

        /** Stops the tasks, once the last one ran. */
        void close() throws InterruptedException {
            stopped = true;
            pinger.join(WAIT_MS);
        }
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

    private static SWTBot mainBot() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) ResultsSelectionTest::mainShell);
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell).bot();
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
        BundleContext context = FrameworkUtil.getBundle(ResultsSelectionTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
