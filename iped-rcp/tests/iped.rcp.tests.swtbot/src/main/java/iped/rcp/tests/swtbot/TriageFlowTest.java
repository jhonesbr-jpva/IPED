package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.util.BytesRef;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotLabel;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.api.IBookmarkService;
import iped.rcp.api.ItemId;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.utils.LocalizedFormat;

/**
 * SWTBot end-to-end triage flow (task T014, US1 scenarios 1-5): open case ->
 * search -> sort -> view -> bookmark -> export. Runs inside the real e4
 * product launched by the tycho-surefire UI harness (see pom: enable with
 * {@code -DskipUiTests=false -Dcase.dir=<reference-case>}). The opening step
 * (task T150, US1 scenario 1) has a test of its own: opening the case lists
 * every item, with the count in the status line, before any search.
 *
 * <p>
 * Widget lookup uses the stable SWTBot widget ids published by the US1 parts
 * (the {@code org.eclipse.swtbot.widget.key} data constants below). Native
 * dialogs cannot be driven by SWTBot, so the export step uses the test hook
 * {@code -Diped.rcp.export.dir} honored by the export handler.
 *
 * <p>
 * The case is left as it was found, even when a step fails: the bookmark
 * files the bookmark step makes the engine rewrite ({@code iped/bookmarks.iped}
 * and the backups it rotates into {@code iped/bkp/}) are put back byte for
 * byte ({@link CaseBookmarkFiles}), and the exported copy of the item is
 * deleted from the temporary folder.
 */
public class TriageFlowTest {

    /** SWTBot widget ids published by the US1 parts (contract of this test). */
    public static final String SEARCH_COMBO_ID = "iped.rcp.views.searchbar.query";
    public static final String SEARCH_BUTTON_ID = "iped.rcp.views.searchbar.run";
    public static final String RESULTS_TABLE_ID = "iped.rcp.views.results.table";

    /** SWTBot widget id of the item count in the status line ({@code StatusLineControl}, T150). */
    public static final String STATUS_COUNT_ID = "iped.rcp.views.statusline.count";

    /** Test hook honored by the export handler instead of the native dialog. */
    public static final String EXPORT_DIR_PROP = "iped.rcp.export.dir";

    private static final String BOOKMARK_NAME = "T014 triagem àçãé";

    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long CLEANUP_TIMEOUT_MS = 30_000;

    /** Rows compared by the sort check: this many first rows plus as many spread over the table. */
    private static final int SORT_CHECK_ROWS = 50;

    /** Largest item the export step copies, so it never copies a whole disk image. */
    private static final long MAX_EXPORT_BYTES = 16L * 1024 * 1024;

    /** Sorted rows searched for an item to export. */
    private static final int EXPORT_CANDIDATE_ROWS = 500;

    private final SWTBot bot = MainWindow.bot();

    private CaseBookmarkFiles caseBookmarks;
    private boolean createdBookmark;
    private Path exportDir;

    @Before
    public void recordCaseBookmarkFiles() throws Exception {
        caseBookmarks = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
    }

    /**
     * Removes the test bookmark from the open session, puts the case's
     * bookmark files back as they were and deletes the exported copy of the
     * item (evidence data outside the case), whatever step failed.
     */
    @After
    public void leaveCaseAndTempFolderAsFound() throws Exception {
        try {
            if (createdBookmark) {
                service(IBookmarkService.class).deleteBookmark(BOOKMARK_NAME);
            }
        } finally {
            try {
                if (caseBookmarks != null) {
                    caseBookmarks.restore();
                }
            } finally {
                System.clearProperty(EXPORT_DIR_PROP);
                deleteExportDir();
            }
        }
    }

    @Test
    public void triageFlowEndToEnd() throws Exception {
        assertNotNull("main window must be open", MainWindow.shell());

        // 1. search with the current query syntax (US1 scenario 1). The helper
        // waits for THIS search to finish: another UI test of the same
        // workbench may have left rows in the table and "*" in the query
        // history, so neither tells that this search ended.
        SWTBotTable table = SearchBarDriver.runSearch(bot, "*", SEARCH_TIMEOUT_MS);
        int allItems = table.rowCount();
        assertTrue("reference case must list items", allItems > 0);
        // the status line counts the items of the new result (T150, BU-04)
        waitForStatusCount(allItems);

        // query history keeps the executed query (QueryComboBox parity); the
        // search bar updates it right before it re-enables the run button
        SWTBotCombo query = bot.comboBoxWithId(SEARCH_COMBO_ID);
        assertTrue("query history must remember the executed query", Arrays.asList(query.items()).contains("*"));

        // 2. sort by a column (US1 scenario 2): click the header of the name
        // column, found by the field it shows (the part keeps the field as
        // column data), never by position: the row number, score and bookmark
        // columns come first, and the visible columns are configurable. The
        // rows must then follow the engine's name order.
        assertTrue("the sort check needs at least two rows", allItems > 1);
        SearchService searchService = service(SearchService.class);
        int nameColumn = columnOf(table, BasicProps.NAME);
        String nameHeader = UIThreadRunnable.syncExec((StringResult) () -> table.widget.getColumn(nameColumn).getText());
        long unsortedGeneration = searchService.getCurrent().generation();
        table.header(nameHeader).click();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                // the indicator moves when the table lists the sorted rows (T164): the
                // columns settle for a result set after the table took it
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > unsortedGeneration
                        && BasicProps.NAME.equals(current.sortField()) && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation()
                        && isSortedByName(namesOfCheckedRows(table, nameColumn), current.sortAscending());
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                List<String> names = namesOfCheckedRows(table, nameColumn);
                return "rows not ordered by name after clicking the '" + nameHeader + "' header (active result sorted by "
                        + (current == null ? "nothing" : current.sortField()) + "); first names: "
                        + names.subList(0, Math.min(10, names.size()));
            }
        }, SEARCH_TIMEOUT_MS);
        assertEquals("the clicked header must carry the sort indicator", nameColumn, sortColumnOf(table));
        ResultSet sorted = searchService.getCurrent();

        // 3. select an item -> selection drives viewers (US1 scenario 3);
        // smoke level here: one row selected. Step 5 exports the selection, so
        // the row holds a small file: the export skips folders, and the name
        // order can put a folder or a whole disk image first.
        int row = smallFileRow(sorted);
        table.click(row, nameColumn);
        assertEquals(1, table.selectionCount());

        // 4. bookmark the selection through the bookmark service (the dialog
        // flow is exercised manually / by later tests; the service write is
        // the parity-relevant behavior - FR-005)
        IBookmarkService bookmarks = service(IBookmarkService.class);
        createdBookmark = !bookmarks.getBookmarkNames().contains(BOOKMARK_NAME);
        bookmarks.createBookmark(BOOKMARK_NAME);
        assertTrue(bookmarks.getBookmarkNames().contains(BOOKMARK_NAME));

        // 5. export selected items honoring the test hook directory; done once
        // the export job ended with the file written
        exportDir = Files.createTempDirectory("iped-rcp-t014-export");
        Path target = exportDir;
        String exporting = Messages.getString("ExportItems.Exporting");
        System.setProperty(EXPORT_DIR_PROP, target.toString());
        try {
            // the legacy "Export items" submenu (T152): its "Highlighted items"
            table.contextMenu().menu(Messages.getString("MenuClass.ExportItens", new Object[0]))
                    .menu(Messages.getString("MenuClass.ExportHighlighted", new Object[0])).click();
            bot.waitUntil(new DefaultCondition() {
                @Override
                public boolean test() {
                    return hasFile(target) && !isJobRunning(exporting);
                }

                @Override
                public String getFailureMessage() {
                    return "the selected file was not exported to " + target + " (export job still running: "
                            + isJobRunning(exporting) + ")";
                }
            }, SEARCH_TIMEOUT_MS);
        } finally {
            System.clearProperty(EXPORT_DIR_PROP);
        }
        assertTrue("the export must write the selected file", hasFile(target));
    }

    /**
     * T150 (inventory BU-04, US1 scenario 1): opening the case lists every
     * item before any search runs, with the count in the status line, like
     * the legacy UI lists a case it loads ({@code UICaseDataLoader}:
     * {@code UICaseSearcherFilter} over a {@code MatchAllDocsQuery}, no UI
     * filter active yet). The test reopens the case of the harness through
     * the session service, as File ▸ Open Case does once its folder is
     * chosen, and computes the legacy listing on the reopened session with
     * that same engine query.
     */
    @Test
    public void openingTheCaseListsEveryItemWithTheCount() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        SearchService searchService = service(SearchService.class);
        List<Path> casePaths = sessions.getCasePaths();
        assertFalse("the UI harness must have the reference case open", casePaths.isEmpty());
        SWTBotTable table = bot.tableWithId(RESULTS_TABLE_ID);
        SWTBotButton run = bot.buttonWithId(SEARCH_BUTTON_ID);
        SWTBotLabel status = bot.labelWithId(STATUS_COUNT_ID);

        // test thread, never the UI thread: open() blocks on the index load
        sessions.close();
        sessions.open(casePaths);
        CaseSession session = sessions.getSession();
        assertNotNull("the case must reopen", session);
        long legacyTotal = new IPEDSearcher(session.getSource(), new MatchAllDocsQuery()).multiSearch().getLength();
        assertTrue("reference case must list items", legacyTotal > 0);
        String countText = countText(legacyTotal);

        // nobody searches: the listing comes from opening the case
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return current != null && "".equals(current.queryText()) && current.size() == legacyTotal
                        && table.rowCount() == legacyTotal && run.isEnabled() && countText.equals(status.getText());
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                String active = current == null ? "none"
                        : "'" + current.queryText() + "' with " + current.size() + " items";
                return "opening the case did not list its " + legacyTotal + " items: active result " + active
                        + ", table rows " + table.rowCount() + ", run button enabled " + run.isEnabled()
                        + ", status line '" + status.getText() + "' (expected '" + countText + "')";
            }
        }, SEARCH_TIMEOUT_MS);
    }

    /** Waits until the status line shows the count of {@code items}. */
    private void waitForStatusCount(long items) {
        SWTBotLabel status = bot.labelWithId(STATUS_COUNT_ID);
        String expected = countText(items);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return expected.equals(status.getText());
            }

            @Override
            public String getFailureMessage() {
                return "the status line shows '" + status.getText() + "', not '" + expected + "'";
            }
        }, SEARCH_TIMEOUT_MS);
    }

    /** The status-line text for {@code items} items, as {@code StatusLineControl.countText} renders it. */
    static String countText(long items) {
        // cast: a single String argument would pick the getString(bundle, key) overload
        return Messages.getString("RcpStatus.ItemCount", (Object) LocalizedFormat.format(items));
    }

    /** Index of the results table column showing {@code field} (the part keeps the field as column data). */
    private static int columnOf(SWTBotTable table, String field) {
        int index = UIThreadRunnable.syncExec((IntResult) () -> {
            TableColumn[] columns = table.widget.getColumns();
            for (int i = 0; i < columns.length; i++) {
                if (field.equals(columns[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
        assertTrue("the results table shows no column for the field '" + field + "'", index >= 0);
        return index;
    }

    private static int sortColumnOf(SWTBotTable table) {
        return UIThreadRunnable.syncExec(
                (IntResult) () -> Arrays.asList(table.widget.getColumns()).indexOf(table.widget.getSortColumn()));
    }

    /**
     * Names shown by the rows the sort check compares, in row order: the first
     * {@value #SORT_CHECK_ROWS} rows and {@value #SORT_CHECK_ROWS} rows spread
     * from the first to the last. Read in one UI-thread run, so a re-render of
     * the table cannot happen in between.
     */
    private static List<String> namesOfCheckedRows(SWTBotTable table, int column) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            int rowCount = table.widget.getItemCount();
            TreeSet<Integer> rows = new TreeSet<>();
            for (int i = 0; i < Math.min(rowCount, SORT_CHECK_ROWS); i++) {
                rows.add(i);
            }
            for (int i = 0; rowCount > 1 && i < SORT_CHECK_ROWS; i++) {
                rows.add((int) ((long) i * (rowCount - 1) / (SORT_CHECK_ROWS - 1)));
            }
            List<String> names = new ArrayList<>(rows.size());
            for (int row : rows) {
                names.add(table.widget.getItem(row).getText(column));
            }
            return names;
        });
    }

    /**
     * Whether {@code names}, taken in row order, follow the engine's name sort:
     * the key the index stores for a name ({@link IndexItem#normalize}: lower
     * case, accents folded, trimmed) compared in byte order, as the sorted doc
     * values the sort reads. The first and the last name must differ,
     * otherwise any order would pass.
     */
    private static boolean isSortedByName(List<String> names, boolean ascending) {
        if (names.size() < 2 || compareNames(names.get(0), names.get(names.size() - 1)) == 0) {
            return false;
        }
        for (int i = 1; i < names.size(); i++) {
            int order = compareNames(names.get(i - 1), names.get(i));
            if (ascending ? order > 0 : order < 0) {
                return false;
            }
        }
        return true;
    }

    private static int compareNames(String a, String b) {
        return new BytesRef(IndexItem.normalize(a, true)).compareTo(new BytesRef(IndexItem.normalize(b, true)));
    }

    /**
     * First row, among the first {@value #EXPORT_CANDIDATE_ROWS} of the result,
     * holding a file of 1 to {@value #MAX_EXPORT_BYTES} bytes.
     */
    private static int smallFileRow(ResultSet result) {
        ItemAccessService items = service(ItemAccessService.class);
        int rows = Math.min(result.size(), EXPORT_CANDIDATE_ROWS);
        for (int row = 0; row < rows; row++) {
            IItemId id = result.result().getItem(row);
            IItem item = items.resolve(new ItemId(id.getSourceId(), id.getId()));
            if (item == null) {
                continue;
            }
            try {
                Long length = item.getLength();
                if (!item.isDir() && length != null && length > 0 && length <= MAX_EXPORT_BYTES) {
                    return row;
                }
            } finally {
                item.dispose();
            }
        }
        throw new AssertionError("no file of 1 to " + MAX_EXPORT_BYTES + " bytes among the first " + rows
                + " rows to export");
    }

    private static boolean hasFile(Path dir) {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.anyMatch(Files::isRegularFile);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isJobRunning(String name) {
        return Arrays.stream(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    /** Deletes the exported copy; a file the export job still writes is retried until it is released. */
    private void deleteExportDir() {
        Path dir = exportDir;
        exportDir = null;
        if (dir == null) {
            return;
        }
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                deleteTree(dir);
                return !Files.exists(dir);
            }

            @Override
            public String getFailureMessage() {
                return "could not delete the exported copy in " + dir;
            }
        }, CLEANUP_TIMEOUT_MS);
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // still open: retried by the caller
                }
            });
        } catch (IOException | RuntimeException e) {
            // changed while walking: retried by the caller
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(TriageFlowTest.class).getBundleContext();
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
