package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.ToolBar;
import org.eclipse.swt.widgets.ToolItem;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotToolbarToggleButton;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.Category;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.bookmarks.CheckedCount;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchHistory;
import iped.rcp.views.common.ProgressPopup;
import iped.rcp.views.gallery.GalleryPart;
import iped.rcp.views.trees.CategoryTreePart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * The search bar (task T151, inventory BU-03; legacy {@code App} toolbar and
 * {@code UICaseSearchFilterListener}):
 * <ul>
 * <li>Enter in the field and the run button both run the query, which the
 * results list and the history keeps;</li>
 * <li>while a search of the bar runs the run button waits, and a search that
 * lasts opens the progress window of the legacy searches after 500 ms
 * ("Searching...", a bar and a cancel button), which closes when the search
 * ends;</li>
 * <li>the cancel of the window stops the search: the run button is enabled at
 * once, and the listing stays as it was, as the legacy cancel leaves it
 * (DV-67: the legacy window opens at once, modal, on every listing, and its
 * cancel reopens the case).</li>
 * </ul>
 * A search is made to last by a result-set filter in a slot of the test that
 * holds the search job until the test lets it go (the result-set filters run
 * in the search job, {@code FilterStateService.postProcess}). The workbench is
 * shared by every UI test class: the filter is always let go and its slot
 * cleared, the search ends before the next test, and the search history is
 * put back.
 *
 * <p>
 * The "check/uncheck all" box at the end of the bar (task T185, inventory
 * TB-15; legacy {@code App.checkBox}, {@code AppListener.java:166-181},
 * {@code BookmarksController.java:97-99}):
 * <ul>
 * <li>its text counts the checked items and the items of the case in the
 * localized format ({@code "0 / 502.283"} on the case copy with no item
 * checked), unticked without a checked item, and it follows Space and the
 * "check/uncheck highlighted items" of the context menu of the results table
 * (the check box of the related items: {@code AuxTablesTest});</li>
 * <li>a click with no item checked checks every item of the case (the count
 * of the legacy {@code checkAll} over the documents of the case), with one
 * {@code bookmarks/CHANGED}, without holding the UI thread, and the counter
 * and the check column show them; a click with items checked asks the legacy
 * question, which "No" answers without a change and "Yes" by unchecking every
 * item;</li>
 * <li>without a case the box is off with the {@code "0"} of the legacy box,
 * and the case opened again shows its checked items.</li>
 * </ul>
 * Those tests put back the checked items and, byte for byte, the bookmark
 * files of the case ({@link CaseBookmarkFiles}), and look the widgets up
 * under the main window shell.
 *
 * <p>
 * The entries of the combo (task T200, inventory BU-02; legacy
 * {@code BookmarksController.updateUIHistory}, {@code AppListener.java:122-142}):
 * <ul>
 * <li>the keywords of the case come first, as the engine reads them (the
 * {@code getKeywords()} of the source, the {@code appCase.getKeywords()} of the
 * legacy combo), then the legacy separator and the history; no separator
 * without a history; the keywords leave the combo when the case closes and do
 * not come back with a case that has none;</li>
 * <li>an entry chosen in the list is searched at once: a keyword never enters
 * the history, also typed with blanks at its ends, and a query of the history
 * goes first in it;</li>
 * <li>the separator searches for nothing (DV-116), chosen in the list or in the
 * field with Enter or the run button: the field is emptied; an entry the keys
 * or the mouse wheel show is searched only on Enter, also the Enter that closes
 * the open list.</li>
 * </ul>
 * The copy of the case has no keyword list, so those tests put one in it
 * ({@code <case>/iped/palavras-chave.txt}, the file the processing leaves with
 * the keywords with hits of its {@code -l} list) and open the case again; after
 * the test the case is opened again without it (or with the file it had, byte
 * for byte). A file with the bytes of the test is the leftover of a run killed
 * before it put the case back: the next run of this class deletes it first.
 *
 * <p>
 * The query of the listings (task T222, inventory BU-02 and BU-03; legacy
 * {@code AppListener.java:91,122-134}): the bar searches, keeps in the history
 * and shows in the field the query without the blanks at its ends, and the
 * query of a canceled search stays the query the next refresh lists, the one
 * the bar shows, as the legacy {@code searchText}.
 *
 * <p>
 * A query that does not parse (task T257, inventory BU-08; legacy
 * {@code AppListener.java:61,88-102}): the search of the bar lists nothing,
 * with the error dialog of the bar (DV-135), and so do the listings after it
 * — a category chosen in the tree, the recount of the facet panel, the
 * timeline view of the table —, without a dialog nor an ERROR in the log of
 * the RCP ({@link UiLogCapture}), until a search that parses lists with the
 * filter. The test puts back the filters, the timeline view, the listing of
 * the whole case and the parts it showed.
 */
public class SearchBarTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchBarTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long WAIT_MS = 60_000;
    /** The longest a held search waits for the test: a test that died lets it go by itself. */
    private static final long HOLD_MAX_MS = 180_000;

    /** The slot of the filter that holds the search (a slot of no part, run after the known ones). */
    private static final String HOLD_SLOT = "t151.holdTheSearch";
    /** The query of the tests: the folders of the case. */
    private static final String FOLDERS = BasicProps.ISDIR + ":true";
    /** The query of the trimmed search (task T222). */
    private static final String PDF_QUERY = "type:pdf";
    /** {@link #PDF_QUERY} as typed, with blanks at its ends (task T222). */
    private static final String TYPED_PDF_QUERY = "  type:pdf  ";

    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** The longest the box may hold the UI thread while it checks every item of the case (task T185). */
    private static final long MAX_CHECK_ALL_HOLD_MS = 1_000;
    /** How long a bulk change of the checked items of the whole case may take. */
    private static final long BULK_TIMEOUT_MS = 120_000;
    /** How long the test waits for a late {@code bookmarks/CHANGED} after the change it counts. */
    private static final long QUIET_MS = 2_000;
    /** The data of an event of the e4 broker ({@code IEventBroker.DATA}). */
    private static final String EVENT_DATA = "org.eclipse.e4.data";

    /** The keyword file of the processing in the case folder, which the engine reads when it opens the case (T200). */
    private static final String KEYWORD_FILE = "palavras-chave.txt";
    /**
     * The keyword list the T200 tests put in the case: a keyword with hits,
     * blanks at the ends of a line, blank lines, a repeated keyword and
     * accents.
     */
    private static final List<String> KEYWORD_LINES = List.of("  " + FOLDERS + "  ", "", "t200 palavra-chave ação",
            "   ", FOLDERS, "\tt200 última\t");
    /** The keywords the engine reads from {@link #KEYWORD_LINES}: trimmed, each once, in the order of the file. */
    private static final List<String> KEYWORDS = List.of(FOLDERS, "t200 palavra-chave ação", "t200 última");
    /** The history of the T200 tests, the most recent query first. */
    private static final List<String> T200_HISTORY = List.of("t200 newer", "t200 older");

    /** The query of the T257 test: it does not parse (an open parenthesis). */
    private static final String UNPARSABLE = "type:pdf AND (";
    /** The parts of the left stack (the trees), one of which the T257 test shows and then puts back. */
    private static final List<String> LEFT_PARTS = List.of("iped.rcp.views.part.evidencetree",
            "iped.rcp.views.part.categorytree", "iped.rcp.views.part.bookmarktree", "iped.rcp.views.part.aifilters");
    /** The part of the category tree (task T257). */
    private static final String CATEGORY_PART_ID = LEFT_PARTS.get(1);
    /** The parts of the right stack (the facet panel and the filters panel), put back after the T257 test. */
    private static final List<String> RIGHT_PARTS = List.of(FacetPanelTest.FACETS_PART_ID,
            FacetPanelTest.FILTERS_PART_ID);
    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String GALLERY_TAB = Messages.getString("App.Gallery");
    /** The logger of the RCP, whose lines the T257 test reads (no ERROR). */
    private static final String RCP_LOGGERS = "iped.rcp";

    private final SWTBot bot = MainWindow.bot();

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private FilterStateService filters;
    private BookmarkService bookmarks;
    private List<String> historyBefore;
    /** The filter that holds the searches of the test, always let go after it. */
    private HoldingFilter hold;
    /** The bookmark files of the case before a test of the box (task T185), put back after it. */
    private CaseBookmarkFiles bookmarkFiles;
    /** The items checked before a test of the box (task T185), checked again after it. */
    private List<IItemId> checkedBefore;
    /** The keyword list a T200 test put in the case, put back after it (the case opened again); null without one. */
    private CaseKeywordFile keywordFile;

    @Before
    public void caseOpen() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the search bar test", caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY, OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        filters = service(FilterStateService.class);
        bookmarks = service(BookmarkService.class);
        historyBefore = ui(SearchHistory::load);
        // the keyword list of a T200 test killed before it put the case back
        Path leftover = CaseKeywordFile.fileOf(sessions.getCasePaths().get(0));
        if (CaseKeywordFile.isLeftover(leftover)) {
            LOGGER.warn("Deleting {}, left in the case by a T200 test that did not end, and opening the case again",
                    leftover);
            SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS, () -> Files.delete(leftover));
        }
    }

    @After
    public void leaveTheBarAsFound() {
        List<Throwable> failures = new ArrayList<>();
        attempt(failures, SearchBarTest::closeTheQuestion);
        attempt(failures, this::putBackTheCheckedItems);
        attempt(failures, () -> {
            if (hold != null) {
                hold.letGo();
            }
            if (filters != null) {
                filters.clear(HOLD_SLOT);
            }
        });
        attempt(failures, () -> {
            SWTBotButton run = MainWindow.bot().buttonWithId(SearchBarPart.RUN_WIDGET_ID);
            waitUntil("the search of the test must end", () -> run.isEnabled() && !searchJobRunning(), WAIT_MS);
            closeTheProgressWindow();
        });
        attempt(failures, this::putBackTheKeywordFile);
        if (historyBefore != null) {
            attempt(failures, () -> ui(() -> {
                SearchHistory.clear();
                List<String> oldestFirst = new ArrayList<>(historyBefore);
                Collections.reverse(oldestFirst);
                SearchHistory.addAll(oldestFirst);
            }));
        }
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the test could not put the search bar back");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    /** BU-03: Enter in the field runs the query, which the results list and the history keeps. */
    @Test
    public void enterInTheFieldRunsTheQuery() {
        SWTBot main = MainWindow.bot();
        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        long before = searchService.getCurrent().generation();
        Combo field = (Combo) main.comboBoxWithId(SearchBarPart.QUERY_WIDGET_ID).widget;

        UIThreadRunnable.syncExec((VoidResult) () -> {
            field.setText(FOLDERS);
            // the platform sends the default selection for Enter in the field
            field.notifyListeners(SWT.DefaultSelection, new Event());
        });
        SWTBotTable table = waitForTheListing(main, FOLDERS, before);
        assertEquals("the history keeps the query", FOLDERS, ui(SearchHistory::load).get(0));
        LOGGER.info("T151 BU-03: Enter ran '{}', listed with {} rows", FOLDERS, table.rowCount());
    }

    /**
     * BU-03: the run button runs the query and waits while it runs; a search
     * that lasts opens the progress window after 500 ms, with the note of the
     * legacy searches, and the window closes when the search ends.
     */
    @Test
    public void theRunButtonWaitsAndTheProgressWindowShowsWhileTheSearchRuns() throws Exception {
        SWTBot main = MainWindow.bot();
        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        long before = searchService.getCurrent().generation();
        SWTBotButton run = main.buttonWithId(SearchBarPart.RUN_WIDGET_ID);
        holdTheSearches();

        main.comboBoxWithId(SearchBarPart.QUERY_WIDGET_ID).setText(FOLDERS);
        QuietButton.click(run);
        assertFalse("the run button must wait while the search runs", run.isEnabled());
        assertTrue("the search must reach the filter that holds it", hold.awaitReached(SEARCH_TIMEOUT_MS));
        waitUntil("the progress window must open while the search runs", () -> cancelButton() != null, WAIT_MS);
        assertEquals("the note of the legacy searches", ProgressPopup.searchingNote(), progressNote());
        assertFalse("the run button must still wait", run.isEnabled());
        assertEquals("nothing is listed before the search ends", before, searchService.getCurrent().generation());

        hold.letGo();
        waitForTheListing(main, FOLDERS, before);
        waitUntil("the progress window must close when the search ends", () -> cancelButton() == null, WAIT_MS);
        LOGGER.info("T151 BU-03: the run button waited and the progress window showed while '{}' ran", FOLDERS);
    }

    /**
     * BU-03: the cancel of the progress window stops the search: the window
     * closes, the run button is enabled at once, and once the search job ends
     * the listing is still the one before the search.
     */
    @Test
    public void theCancelOfTheProgressWindowStopsTheSearchAndKeepsTheListing() throws Exception {
        SWTBot main = MainWindow.bot();
        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        ResultSet before = searchService.getCurrent();
        SWTBotButton run = main.buttonWithId(SearchBarPart.RUN_WIDGET_ID);
        holdTheSearches();

        main.comboBoxWithId(SearchBarPart.QUERY_WIDGET_ID).setText(FOLDERS);
        QuietButton.click(run);
        assertTrue("the search must reach the filter that holds it", hold.awaitReached(SEARCH_TIMEOUT_MS));
        waitUntil("the progress window must open while the search runs", () -> cancelButton() != null, WAIT_MS);
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Button cancel = cancelButton();
            assertNotNull("the cancel button of the progress window", cancel);
            cancel.notifyListeners(SWT.Selection, new Event());
        });
        assertTrue("the run button must be enabled at the cancel", run.isEnabled());
        waitUntil("the progress window must close at the cancel", () -> cancelButton() == null, WAIT_MS);

        hold.letGo();
        assertTrue("the held search must go on", hold.awaitPassed(WAIT_MS));
        waitUntil("the search job must end", () -> !searchJobRunning(), WAIT_MS);
        ResultSet after = searchService.getCurrent();
        assertEquals("the listing stays as it was", before.generation(), after.generation());
        assertEquals("the listed query stays", before.queryText(), after.queryText());
        LOGGER.info("T151 BU-03: the cancel stopped '{}'; the listing stayed at generation {}", FOLDERS,
                before.generation());

        // T222: the canceled query stays the query of the listings, the one the
        // bar shows, as the legacy cancel leaves searchText: the next refresh
        // (what SearchJobs.refresh runs after a change of filter) lists it
        assertEquals("the bar shows the canceled query", FOLDERS, ui(() -> queryCombo().getText()));
        ResultSet refreshed = searchService.refresh();
        assertEquals("the next refresh must list the query of the canceled search", FOLDERS,
                refreshed.queryText());
        waitForTheListing(main, FOLDERS, after.generation());
        LOGGER.info("T222 BU-03: after the cancel of '{}', the next refresh listed it with {} rows", FOLDERS,
                refreshed.size());
    }

    /**
     * BU-02 and BU-03 (task T222): the bar searches, keeps in the history and
     * shows in the field the query without the blanks at its ends, as the
     * legacy trims it ({@code AppListener.java:130-132}):
     * {@value #TYPED_PDF_QUERY} is searched and remembered as
     * {@value #PDF_QUERY}.
     */
    @Test
    public void aQueryWithBlanksAtItsEndsIsSearchedAndRememberedTrimmed() {
        SWTBot main = MainWindow.bot();
        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        long before = searchService.getCurrent().generation();

        assertTrue("Enter must search for the query typed", startsASearch(() -> {
            Combo field = queryCombo();
            field.setText(TYPED_PDF_QUERY);
            field.notifyListeners(SWT.DefaultSelection, new Event());
        }));
        assertEquals("the field shows the query trimmed", PDF_QUERY, ui(() -> queryCombo().getText()));
        SWTBotTable table = waitForTheListing(main, PDF_QUERY, before);
        List<String> history = ui(SearchHistory::load);
        assertEquals("the history keeps the query trimmed", PDF_QUERY, history.get(0));
        assertFalse("the history must not keep the query with its blanks: " + history,
                history.contains(TYPED_PDF_QUERY));
        LOGGER.info("T222 BU-02: '{}' was searched as '{}', listed with {} rows, and the history starts with '{}'",
                TYPED_PDF_QUERY, PDF_QUERY, table.rowCount(), history.get(0));
    }

    // ------------------------------------------------------------------
    // T257: a query that does not parse

    /**
     * BU-08 (task T257; legacy {@code AppListener.updateFileListing}, which
     * empties the result before the searcher of the query fails and only
     * prints the failure, {@code AppListener.java:61,88-102}): Enter on a
     * query that does not parse lists nothing — the table, the gallery and
     * the count of the status line empty — and the bar shows the error dialog
     * of the legacy searcher with the message of the parser (DV-135, to be
     * approved at T058); the query stays out of the history (DV-74). It is
     * the query of the listings (task T222), so a category chosen in the
     * tree, the recount of the facet panel — with values filtered before the
     * search, so the recount lists again without the facet filter — and the
     * timeline view of the table, on and off, list nothing either, each
     * without a dialog. Meanwhile the log of the RCP gets no ERROR, and the
     * search service logs the message of the parser in WARN lines without
     * the stack, one per listing. The next search, which parses, lists the
     * items of the category.
     */
    @Test
    public void aQueryThatDoesNotParseListsNothingAndSoDoTheListingsAfterItUntilASearchThatParses()
            throws Exception {
        SWTBot main = MainWindow.bot();
        String leftBefore = visiblePartOf(LEFT_PARTS);
        String rightBefore = visiblePartOf(RIGHT_PARTS);
        try {
            ui(() -> {
                filters.clearAll();
                searchService.clearTimelineView();
            });
            main.cTabItem(RESULTS_TAB).activate();
            SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
            int total = searchService.getCurrent().size();
            assumeTrue("the case needs items", total > 2);
            TreeItem categoryNode = smallestLeafCategory(total);
            assumeTrue("the case needs a category without subcategories, with items and fewer than the case",
                    categoryNode != null);
            Category category = ui(() -> (Category) categoryNode.getData());
            // two categories filtered in the facet panel before the search: the recount lists without them
            filterTwoFacetValues();
            List<String> history = ui(SearchHistory::load);
            // a row highlighted, whose item the viewers show, before the log is read
            select(main.tableWithId(TriageFlowTest.RESULTS_TABLE_ID), new int[] { 0 }, 0);
            waitUntil(() -> "the viewers must show the highlighted item: shared " + sharedItem() + ", shown "
                    + viewerItem(), () -> sharedItem() != null && sharedItem().equals(viewerItem())
                            && !viewersPending(), WAIT_MS);

            String parserMessage;
            int warnings;
            try (UiLogCapture rcpLog = UiLogCapture.startPackage(RCP_LOGGERS)) {
                // (1) the search of the bar: nothing listed, and the dialog of the bar
                ResultSet before = searchService.getCurrent();
                assertTrue("Enter must search for the query typed", startsASearch(() -> {
                    Combo field = queryCombo();
                    field.setText(UNPARSABLE);
                    field.notifyListeners(SWT.DefaultSelection, new Event());
                }));
                parserMessage = closeTheSyntaxErrorDialog();
                ResultSet listed = waitForTheEmptyListing("the search that does not parse", before);
                waitUntil(() -> "nothing may stay highlighted: shared " + sharedItem() + ", shown " + viewerItem(),
                        () -> sharedItem() == null && viewerItem() == null && !viewersPending(), WAIT_MS);
                assertEquals("the query that does not parse stays out of the history (DV-74)", history,
                        ui(SearchHistory::load));
                assertNotNull("the facet filter stays in its slot",
                        filters.getResultSetFilter(FilterStateService.METADATA));
                assertTheGalleryIsEmpty(main);

                // (2) a category chosen in the tree
                selectInTree(categoryNode);
                listed = waitForTheEmptyListing("the category chosen in the tree", listed);
                assertNotNull("the filter of the category is in its slot",
                        filters.getQueryFilter(FilterStateService.CATEGORIES));

                // (3) the recount of the facet panel, which lists again without its filter
                showPart(FacetPanelTest.FACETS_PART_ID);
                SWTBotButton update = main.buttonWithId(FacetPanelTest.UPDATE_ID);
                QuietButton.click(update);
                listed = waitForTheEmptyListing("the recount of the facet panel", listed);
                waitUntil(() -> "the recount must end without values: " + facetValueCount() + " values",
                        () -> update.isEnabled() && facetValueCount() == 0, SEARCH_TIMEOUT_MS);
                assertNull("the recount takes the facet filter out",
                        filters.getResultSetFilter(FilterStateService.METADATA));

                // (4) the timeline view of the table, on and off
                main.cTabItem(RESULTS_TAB).activate();
                timelineToggle().click();
                listed = waitForTheEmptyListing("the timeline view on", listed);
                assertTrue("the timeline view is on", searchService.isTimelineView());
                timelineToggle().click();
                listed = waitForTheEmptyListing("the timeline view off", listed);
                assertFalse("the timeline view is off", searchService.isTimelineView());

                List<String> errors = rcpLog.recordsAt("ERROR");
                assertTrue("no ERROR in the log of the RCP: " + errors, errors.isEmpty());
                List<String> unparsable = rcpLog.recordsAt("WARN").stream()
                        .filter(record -> record.contains(SearchService.class.getName())
                                && record.contains("does not parse"))
                        .toList();
                warnings = unparsable.size();
                assertTrue("a WARN for each of the five listings of the query: " + unparsable, warnings >= 5);
                for (String record : unparsable) {
                    assertTrue("the WARN carries the message of the parser '" + parserMessage + "': " + record,
                            record.contains(parserMessage));
                    assertFalse("the WARN has no stack: " + record, record.contains("\n\tat "));
                }
            }

            // (5) the next search, which parses, lists the items of the category
            Query ofTheCategory = new TermQuery(new Term(IndexItem.CATEGORY, IndexItem.normalize(category.getName(),
                    true)));
            IPEDSearcher legacy = new IPEDSearcher(sessions.getSession().getSource(), ofTheCategory);
            legacy.setNoScoring(true);
            int items = legacy.multiSearch().getLength();
            SWTBotTable listing = SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
            assertEquals("the search that parses lists the items of the category " + category.getName(), items,
                    listing.rowCount());
            waitUntil(() -> "the status line counts the items of the category: '" + statusCount() + "'",
                    () -> TriageFlowTest.countText(items).equals(statusCount()), WAIT_MS);
            LOGGER.info("T257 BU-08: '{}' listed nothing with the dialog of the bar, and so did the category {},"
                    + " the recount and the timeline view, without a dialog nor an error line ({} warnings with the"
                    + " message of the parser '{}'); the search that parsed listed the {} items of the category",
                    UNPARSABLE, category.getName(), warnings, parserMessage, items);
        } finally {
            closeTheSyntaxErrorDialogIfOpen();
            ui(() -> {
                filters.clearAll();
                searchService.clearTimelineView();
            });
            main.cTabItem(RESULTS_TAB).activate();
            SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
            if (leftBefore != null) {
                showPart(leftBefore);
            }
            if (rightBefore != null) {
                showPart(rightBefore);
            }
        }
    }

    // ------------------------------------------------------------------
    // T185: the "check/uncheck all" box

    /**
     * TB-15: with no item checked the box shows {@code "0 / <items of the
     * case>"} in the localized format ({@code "0 / 502.283"} on the case copy),
     * unticked; Space on a highlighted row and the "check highlighted items" and
     * "uncheck highlighted items" of the context menu of the results table
     * change the count, and the tick follows.
     */
    @Test
    public void theBoxCountsTheCheckedItemsAndFollowsSpaceAndTheMenu() throws Exception {
        recordTheCheckedItems();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        int total = caseTotal();
        assertEquals("the listing of the case has every item of the case", total, searchService.getCurrent().size());
        assumeTrue("the case needs three items", total >= 3);
        uncheckEveryItem();
        String shown = waitForTheBox(0, total);
        LOGGER.info("T185 TB-15: with no item checked the box shows '{}'", shown);

        // Space on a highlighted row checks it, and again unchecks it
        select(table, new int[] { 0 }, 0);
        assertFalse("Space must not reach the table", pressSpace(table));
        waitForTheBox(1, total);
        assertTrue("the first row is checked", tableChecked(table, 0));
        assertFalse("Space must not reach the table", pressSpace(table));
        waitForTheBox(0, total);

        // the items of the context menu of the results table
        select(table, new int[] { 0, 1, 2 }, 2);
        table.contextMenu().menu(Messages.getString("MenuClass.CheckHighlighted")).click();
        shown = waitForTheBox(3, total);
        LOGGER.info("T185 TB-15: 'check highlighted items' on three rows: the box shows '{}'", shown);
        table.contextMenu().menu(Messages.getString("MenuClass.UnCheckHighlighted")).click();
        waitForTheBox(0, total);
    }

    /**
     * TB-15: a click on the box with no item checked checks every item of
     * the case, the items of the legacy {@code checkAll} (every document of
     * the case, also the ones the listing does not show): one
     * {@code bookmarks/CHANGED}, the UI thread never held for long, and the
     * counter and the check column show them all. Then a click asks the legacy
     * question: "No" changes nothing, and "Yes" unchecks every item.
     */
    @Test
    public void aClickChecksEveryItemOfTheCaseAndAnotherUnchecksThemOnlyAfterYes() throws Exception {
        recordTheCheckedItems();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        int total = caseTotal();
        int legacyChecked = legacyCheckAllCount();
        assertEquals("the legacy check all marks every item of the case", total, legacyChecked);
        uncheckEveryItem();
        waitForTheBox(0, total);

        List<Object> changes = new CopyOnWriteArrayList<>();
        ServiceRegistration<EventHandler> registration = countBookmarkChanges(changes);
        long longest;
        try (UiThreadHold probe = new UiThreadHold(Display.getDefault())) {
            Thread.sleep(2 * UiThreadHold.PING_MS);
            clickTheBox();
            waitUntil("the click must check every item of the case", () -> bookmarks.getTotalChecked() == legacyChecked,
                    BULK_TIMEOUT_MS);
            waitForTheBox(legacyChecked, total);
            Thread.sleep(QUIET_MS);
            probe.close();
            longest = probe.longestMs();
        } finally {
            registration.unregister();
        }
        String shown = boxText();
        LOGGER.info("T185 TB-15: the click with no item checked checked {} items ('{}'), with {} bookmarks/CHANGED;"
                + " the UI thread was held {} ms at most", legacyChecked, shown, changes.size(), longest);
        assertEquals("one bookmarks/CHANGED for the whole case", 1, changes.size());
        assertTrue("checking every item held the UI thread for " + longest + " ms (at most " + MAX_CHECK_ALL_HOLD_MS
                + " ms)", longest <= MAX_CHECK_ALL_HOLD_MS);
        assertTrue("the check column shows the first row checked", tableChecked(table, 0));
        assertTrue("the check column shows the last row checked", tableChecked(table, total - 1));

        // "No" changes nothing
        clickTheBox();
        answerTheQuestion(IDialogConstants.NO_LABEL);
        waitForTheBox(legacyChecked, total);
        assertEquals("'No' unchecks nothing", legacyChecked, bookmarks.getTotalChecked());

        // "Yes" unchecks every item
        clickTheBox();
        answerTheQuestion(IDialogConstants.YES_LABEL);
        waitUntil("'Yes' must uncheck every item", () -> bookmarks.getTotalChecked() == 0, BULK_TIMEOUT_MS);
        waitForTheBox(0, total);
        assertFalse("the check column shows the first row unchecked", tableChecked(table, 0));
        assertFalse("the check column shows the last row unchecked", tableChecked(table, total - 1));
    }

    /**
     * TB-15: with a few items checked, the click asks the legacy question
     * ({@code AppListener.UncheckAll}, titled {@code AppListener.UncheckAll.Title});
     * "No" keeps the same items checked, and "Yes" unchecks them.
     */
    @Test
    public void withSomeItemsCheckedTheClickAsksAndNoKeepsThem() throws Exception {
        recordTheCheckedItems();
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        int total = caseTotal();
        assumeTrue("the case needs three items", total >= 3);
        uncheckEveryItem();
        ResultSet listed = searchService.getCurrent();
        List<IItemId> three = List.of(listed.result().getItem(0), listed.result().getItem(1),
                listed.result().getItem(2));
        bookmarks.setCheckedEngine(three, true);
        waitForTheBox(3, total);

        clickTheBox();
        answerTheQuestion(IDialogConstants.NO_LABEL);
        waitForTheBox(3, total);
        assertEquals("'No' keeps the same items checked", new HashSet<>(three),
                new HashSet<>(bookmarks.getCheckedItems()));
        assertTrue("the check column keeps the rows checked", tableChecked(table, 0) && tableChecked(table, 2));

        clickTheBox();
        answerTheQuestion(IDialogConstants.YES_LABEL);
        waitForTheBox(0, total);
        assertEquals("'Yes' unchecks every item", List.of(), bookmarks.getCheckedItems());
        assertFalse("the check column shows the rows unchecked", tableChecked(table, 0) || tableChecked(table, 2));
    }

    /**
     * TB-15: without a case the box is off, unticked, with the {@code "0"}
     * of the legacy box before a case loads; the case opened again shows the
     * checked items the close saved.
     */
    @Test
    public void theBoxIsOffWithoutACaseAndCountsTheCaseOpenedAgain() throws Exception {
        recordTheCheckedItems();
        SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        int total = caseTotal();
        assumeTrue("the case needs two items", total >= 2);
        uncheckEveryItem();
        ResultSet listed = searchService.getCurrent();
        bookmarks.setCheckedEngine(List.of(listed.result().getItem(0), listed.result().getItem(1)), true);
        waitForTheBox(2, total);

        // never fails while the case is closed: the case must open again for the next tests
        boolean[] offWithoutACase = new boolean[1];
        String[] stateWithoutACase = new String[1];
        SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS, () -> {
            offWithoutACase[0] = pollUntil(() -> ui(() -> {
                Button box = checkAllBox();
                return box != null && SearchBarPart.NO_CASE_TEXT.equals(box.getText()) && !box.getSelection()
                        && !box.isEnabled();
            }), WAIT_MS);
            stateWithoutACase[0] = boxState();
        });
        assertTrue("without a case the box must be off, unticked, with '" + SearchBarPart.NO_CASE_TEXT + "': "
                + stateWithoutACase[0], offWithoutACase[0]);
        String shown = waitForTheBox(2, caseTotal());
        LOGGER.info("T185 TB-15: off with '{}' while the case was closed; the case opened again shows '{}'",
                SearchBarPart.NO_CASE_TEXT, shown);
    }

    // ------------------------------------------------------------------
    // T200: the keywords of the case, the separator and the history

    /**
     * BU-02 (task T200): the combo lists the keywords of the case, as the
     * engine reads them for the legacy combo, then the separator and the
     * history; no separator without a history; the keywords leave the combo
     * with the case that has them and do not come back with a case without
     * them.
     */
    @Test
    public void theComboListsTheKeywordsOfTheCaseThenTheSeparatorAndTheHistory() throws Exception {
        List<String> keywordsBefore = engineKeywords();
        setHistory(T200_HISTORY);
        waitForTheEntries(keywordsBefore, T200_HISTORY);
        openTheCaseWithKeywords();
        List<String> shown = waitForTheEntries(KEYWORDS, T200_HISTORY);
        LOGGER.info("T200 BU-02: the combo lists {}", shown);

        // no separator without a query in the history
        ui(SearchHistory::clear);
        waitForTheEntries(KEYWORDS, List.of());
        setHistory(T200_HISTORY);
        waitForTheEntries(KEYWORDS, T200_HISTORY);

        // the case closes: the keywords leave the combo; a case without them lists none
        CaseKeywordFile file = keywordFile;
        keywordFile = null;
        boolean[] droppedWhileClosed = new boolean[1];
        String[] entriesWhileClosed = new String[1];
        SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS, () -> {
            // never fails while the case is closed: the case must open again for the next tests
            try {
                droppedWhileClosed[0] = pollUntil(() -> comboEntries().equals(entries(List.of(), T200_HISTORY)),
                        WAIT_MS);
                entriesWhileClosed[0] = comboEntries().toString();
            } finally {
                file.restore();
            }
        });
        assertTrue("the keywords must leave the combo when the case closes: " + entriesWhileClosed[0],
                droppedWhileClosed[0]);
        assertEquals("the case opened again has its own keywords again", keywordsBefore, engineKeywords());
        waitForTheEntries(keywordsBefore, T200_HISTORY);
        LOGGER.info("T200 BU-02: without a case the combo lists {}; the case opened again without the list lists {}",
                entriesWhileClosed[0], entries(keywordsBefore, T200_HISTORY));
    }

    /**
     * BU-02 (task T200): a keyword chosen in the list is searched at once and
     * stays out of the history, also typed with blanks at its ends and run
     * with Enter; a query of the history chosen in the list is searched at
     * once and goes first in the history.
     */
    @Test
    public void choosingAKeywordSearchesForItAndKeepsItOutOfTheHistory() throws Exception {
        setHistory(T200_HISTORY);
        openTheCaseWithKeywords();
        waitForTheEntries(KEYWORDS, T200_HISTORY);
        SWTBot main = MainWindow.bot();

        long before = searchService.getCurrent().generation();
        assertTrue("choosing a keyword must search for it", startsASearch(() -> chooseEntry(FOLDERS)));
        SWTBotTable table = waitForTheListing(main, FOLDERS, before);
        assertEquals("a keyword never enters the history", T200_HISTORY, ui(SearchHistory::load));
        LOGGER.info("T200 BU-02: the keyword '{}' chosen in the list listed {} rows; the history stays {}", FOLDERS,
                table.rowCount(), T200_HISTORY);

        String typed = "  " + FOLDERS + "\t";
        before = searchService.getCurrent().generation();
        assertTrue("Enter must search for the keyword typed", startsASearch(() -> {
            Combo field = queryCombo();
            field.setText(typed);
            field.notifyListeners(SWT.DefaultSelection, new Event());
        }));
        // the query is searched without the blanks at its ends (task T222)
        waitForTheListing(main, FOLDERS, before);
        assertEquals("a keyword typed with blanks at its ends stays out of the history", T200_HISTORY,
                ui(SearchHistory::load));

        String older = T200_HISTORY.get(1);
        before = searchService.getCurrent().generation();
        assertTrue("choosing a query of the history must search for it", startsASearch(() -> chooseEntry(older)));
        waitForTheListing(main, older, before);
        List<String> history = ui(SearchHistory::load);
        assertEquals("the query chosen goes first in the history", List.of(older, T200_HISTORY.get(0)),
                history.subList(0, 2));
        waitForTheEntries(KEYWORDS, history);
    }

    /**
     * BU-02 (task T200, DV-116): the separator searches for nothing, chosen in
     * the list or in the field with Enter or the run button, and the field is
     * emptied; an entry the keys or the wheel show is searched only on Enter,
     * also the Enter that closes the open list.
     */
    @Test
    public void theSeparatorSearchesForNothingAndTheKeysOnlyShowTheEntries() throws Exception {
        setHistory(T200_HISTORY);
        SWTBot main = MainWindow.bot();
        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        List<String> keywords = engineKeywords();
        waitForTheEntries(keywords, T200_HISTORY);
        String separator = separator();
        long listed = searchService.getCurrent().generation();

        assertFalse("choosing the separator must not search", startsASearch(() -> chooseEntry(separator)));
        assertEquals("choosing the separator empties the field", "", ui(() -> queryCombo().getText()));
        assertFalse("Enter on the separator must not search", startsASearch(() -> {
            Combo field = queryCombo();
            field.setText(separator);
            field.notifyListeners(SWT.DefaultSelection, new Event());
        }));
        assertEquals("Enter on the separator empties the field", "", ui(() -> queryCombo().getText()));
        assertFalse("the run button on the separator must not search", startsASearch(() -> {
            queryCombo().setText(separator);
            Button run = runButton();
            run.notifyListeners(SWT.Selection, new Event());
        }));
        assertEquals("the run button on the separator empties the field", "", ui(() -> queryCombo().getText()));
        Thread.sleep(QUIET_MS);
        assertEquals("the separator lists nothing", listed, searchService.getCurrent().generation());
        assertEquals("the separator never enters the history", T200_HISTORY, ui(SearchHistory::load));

        // the keys and the wheel only show an entry, as the platform sends them:
        // the selection arrives while the key or the wheel event is handled
        String older = T200_HISTORY.get(1);
        String newer = T200_HISTORY.get(0);
        assertFalse("an arrow key must not search the entry it shows", startsASearch(() -> {
            Combo field = queryCombo();
            Event key = new Event();
            key.keyCode = SWT.ARROW_DOWN;
            field.notifyListeners(SWT.KeyDown, key);
            field.select(field.indexOf(older));
            field.notifyListeners(SWT.Selection, new Event());
        }));
        assertFalse("the mouse wheel must not search the entry it shows", startsASearch(() -> {
            Combo field = queryCombo();
            Event wheel = new Event();
            wheel.count = -1;
            field.notifyListeners(SWT.MouseWheel, wheel);
            field.select(field.indexOf(newer));
            field.notifyListeners(SWT.Selection, new Event());
        }));
        assertEquals("the field shows the entry", newer, ui(() -> queryCombo().getText()));
        long before = searchService.getCurrent().generation();
        assertEquals("the keys searched for nothing", listed, before);
        assertTrue("Enter must search the entry shown", startsASearch(
                () -> queryCombo().notifyListeners(SWT.DefaultSelection, new Event())));
        waitForTheListing(main, newer, before);

        // Enter in the open list closes it without a default selection: the entry it shows is searched
        boolean opened = ui(() -> {
            Combo field = queryCombo();
            field.setListVisible(true);
            return field.getListVisible();
        });
        if (!opened) {
            LOGGER.info("T200 BU-02: the platform did not open the list; the Enter of the open list was not run");
            return;
        }
        before = searchService.getCurrent().generation();
        ui(() -> {
            Combo field = queryCombo();
            field.select(field.indexOf(older));
            Event enter = new Event();
            enter.keyCode = SWT.CR;
            enter.character = SWT.CR;
            field.notifyListeners(SWT.KeyDown, enter);
            field.setListVisible(false);
        });
        waitForTheListing(main, older, before);
        LOGGER.info("T200 BU-02: the separator searched for nothing; the keys showed '{}' and Enter searched it;"
                + " Enter in the open list searched '{}'", newer, older);
    }

    // ------------------------------------------------------------------
    // the search

    /** Holds every search from now on in a slot of the test, until {@link HoldingFilter#letGo}. */
    private void holdTheSearches() {
        hold = new HoldingFilter();
        filters.setResultSetFilter(HOLD_SLOT, hold, "T151 hold");
    }

    /**
     * Waits until the results list {@code queryText}, newer than
     * {@code previousGeneration}, with the run button enabled and the columns
     * settled, as {@link SearchBarDriver#runSearch} waits after its click.
     */
    private SWTBotTable waitForTheListing(SWTBot main, String queryText, long previousGeneration) {
        SWTBotButton run = main.buttonWithId(SearchBarPart.RUN_WIDGET_ID);
        SWTBotTable table = main.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        waitUntil("the results must list '" + queryText + "'", () -> {
            ResultSet current = searchService.getCurrent();
            return run.isEnabled() && current != null && current.generation() > previousGeneration
                    && queryText.equals(current.queryText()) && table.rowCount() == current.size()
                    && SearchBarDriver.columnsSettled(table) >= current.generation();
        }, SEARCH_TIMEOUT_MS);
        return table;
    }

    /** Whether a search job of the search bar runs. */
    private static boolean searchJobRunning() {
        String name = Messages.getString("SearchBar.Searching");
        return Stream.of(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    /**
     * A result-set filter that holds the search job that runs it until
     * {@link #letGo}, then passes the result on unchanged; once let go, it
     * holds nothing.
     */
    private static final class HoldingFilter implements IResultSetFilter {

        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final CountDownLatch passed = new CountDownLatch(1);

        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) {
            reached.countDown();
            try {
                if (!release.await(HOLD_MAX_MS, TimeUnit.MILLISECONDS)) {
                    LOGGER.warn("The held search went on by itself after {} ms", HOLD_MAX_MS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                passed.countDown();
            }
            return src;
        }

        boolean awaitReached(long timeoutMs) throws InterruptedException {
            return reached.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        boolean awaitPassed(long timeoutMs) throws InterruptedException {
            return passed.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        void letGo() {
            release.countDown();
        }

        @Override
        public String toString() {
            return "T151 hold";
        }
    }

    // ------------------------------------------------------------------
    // the progress window

    /** UI thread or not: the cancel button of the open progress window, or {@code null}. */
    private static Button cancelButton() {
        return UIThreadRunnable.syncExec((Result<Button>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible()
                        && find(shell, ProgressPopup.CANCEL_WIDGET_ID) instanceof Button cancel) {
                    return cancel;
                }
            }
            return null;
        });
    }

    /** The note of the open progress window. */
    private static String progressNote() {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            Button cancel = cancelButton();
            if (cancel == null) {
                return null;
            }
            for (Control child : cancel.getParent().getChildren()) {
                if (child instanceof Label label) {
                    return label.getText();
                }
            }
            return null;
        });
    }

    /** Closes a progress window a failed test left open. */
    private static void closeTheProgressWindow() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Button cancel = cancelButton();
            if (cancel != null) {
                cancel.getShell().dispose();
            }
        });
    }

    /** UI thread: the control under {@code parent} with the SWTBot id {@code id}, or {@code null}. */
    private static Control find(Composite parent, String id) {
        for (Control child : parent.getChildren()) {
            if (id.equals(child.getData(SWTBOT_KEY))) {
                return child;
            }
            if (child instanceof Composite composite) {
                Control nested = find(composite, id);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // the check/uncheck all box (task T185)

    /**
     * Records the bookmark files of the case and its checked items, which
     * {@link #putBackTheCheckedItems()} puts back after the test.
     */
    private void recordTheCheckedItems() throws Exception {
        bookmarkFiles = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        checkedBefore = bookmarks.getCheckedItems();
    }

    /**
     * Once the box ends what it runs: unchecks every item checked now, checks
     * the ones checked before the test, then puts back the bookmark files of
     * the case byte for byte. Nothing without {@link #recordTheCheckedItems()}.
     */
    private void putBackTheCheckedItems() throws Exception {
        if (bookmarkFiles == null) {
            return;
        }
        CaseBookmarkFiles files = bookmarkFiles;
        bookmarkFiles = null;
        try {
            waitUntil(() -> "the job of the box must end: " + boxState(), () -> !checkAllJobRunning(),
                    BULK_TIMEOUT_MS);
            if (sessions.getSession() != null) {
                uncheckEveryItem();
                if (!checkedBefore.isEmpty()) {
                    bookmarks.setCheckedEngine(checkedBefore, true);
                }
            }
        } finally {
            files.restore();
        }
    }

    /** Unchecks every item checked now. */
    private void uncheckEveryItem() {
        List<IItemId> checked = bookmarks.getCheckedItems();
        if (!checked.isEmpty()) {
            bookmarks.setCheckedEngine(checked, false);
        }
    }

    /** The items of the open case, as the engine counts them (the legacy {@code appCase.getTotalItems()}). */
    private int caseTotal() {
        return sessions.getSession().getSource().getTotalItems();
    }

    /**
     * How many items the legacy check all marks, counted on the engine: the
     * id of every document of each case ({@code BitmapBookmarks.checkAll}),
     * each one once.
     */
    private int legacyCheckAllCount() {
        IPEDMultiSource source = sessions.getSession().getSource();
        int count = 0;
        for (IPEDSource atomic : source.getAtomicSources()) {
            BitSet ids = new BitSet();
            atomic.getLuceneIdStream().forEach(luceneId -> ids.set(atomic.getId(luceneId)));
            count += ids.cardinality();
        }
        return count;
    }

    /** UI thread or not: the box of the bar under the main window shell, or {@code null}. */
    private static Button checkAllBox() {
        return UIThreadRunnable.syncExec((Result<Button>) () -> {
            Shell shell = mainShell();
            return shell == null ? null
                    : find(shell, SearchBarPart.CHECK_ALL_WIDGET_ID) instanceof Button box ? box : null;
        });
    }

    /** The text of the box. */
    private static String boxText() {
        return ui(() -> {
            Button box = checkAllBox();
            return box == null ? null : box.getText();
        });
    }

    /** The text, the tick and the state of the box, for the failure messages. */
    private static String boxState() {
        return ui(() -> {
            Button box = checkAllBox();
            return box == null ? "no box"
                    : "'" + box.getText() + "', " + (box.getSelection() ? "ticked" : "unticked") + ", "
                            + (box.isEnabled() ? "on" : "off");
        });
    }

    /**
     * Waits until the box shows {@code checked} of {@code total} items in the
     * localized format of the UI thread, ticked when {@code checked > 0}, and
     * on, and the session has {@code checked} items checked.
     *
     * @return the text of the box
     */
    private String waitForTheBox(int checked, int total) {
        String expected = ui(() -> new CheckedCount(checked, total).text());
        waitUntil(() -> "the box must show '" + expected + "', " + (checked > 0 ? "ticked" : "unticked")
                + " and on, with " + checked + " items checked (" + bookmarks.getTotalChecked() + "): "
                + boxState(), () -> bookmarks.getTotalChecked() == checked && ui(() -> {
                    Button box = checkAllBox();
                    return box != null && expected.equals(box.getText()) && box.getSelection() == (checked > 0)
                            && box.isEnabled();
                }), BULK_TIMEOUT_MS);
        return expected;
    }

    /**
     * A click on the box as the platform sends it: the tick flips, then the
     * selection event. Asynchronous: the click may open the question, which
     * the test answers.
     */
    private static void clickTheBox() {
        Button box = checkAllBox();
        assertNotNull("the search bar must have the check/uncheck all box", box);
        UIThreadRunnable.asyncExec(() -> {
            if (!box.isDisposed()) {
                box.setSelection(!box.getSelection());
                box.notifyListeners(SWT.Selection, new Event());
            }
        });
    }

    /** Waits for the legacy question of the box, presses {@code button} and waits for it to close. */
    private void answerTheQuestion(String button) {
        waitUntil("the legacy question must open", () -> questionShell() != null, WAIT_MS);
        SWTBotShell question = new SWTBotShell(questionShell());
        question.bot().button(button).click();
        bot.waitUntil(Conditions.shellCloses(question), WAIT_MS);
    }

    /**
     * The visible shell titled {@code AppListener.UncheckAll.Title} with the
     * message {@code AppListener.UncheckAll}, or {@code null}.
     */
    private static Shell questionShell() {
        String title = Messages.getString("AppListener.UncheckAll.Title");
        String message = Messages.getString("AppListener.UncheckAll");
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())
                        && hasLabel(shell, message)) {
                    return shell;
                }
            }
            return null;
        });
    }

    /** Closes a question of the box a failed test left open. */
    private static void closeTheQuestion() {
        Shell question = questionShell();
        if (question != null) {
            new SWTBotShell(question).close();
        }
    }

    private static boolean hasLabel(Composite parent, String text) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Label label && text.equals(label.getText())) {
                return true;
            }
            if (child instanceof Composite composite && hasLabel(composite, text)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the box waits for its job: off while a case is open. */
    private boolean checkAllJobRunning() {
        return sessions.getSession() != null && ui(() -> {
            Button box = checkAllBox();
            return box != null && !box.isEnabled();
        });
    }

    /** Records the payload of every {@code bookmarks/CHANGED} published while registered. */
    private static ServiceRegistration<EventHandler> countBookmarkChanges(List<Object> changes) {
        BundleContext context = FrameworkUtil.getBundle(SearchBarTest.class).getBundleContext();
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(EventConstants.EVENT_TOPIC, UiEventTopics.BOOKMARKS_CHANGED);
        return context.registerService(EventHandler.class,
                event -> changes.add(String.valueOf(event.getProperty(EVENT_DATA))), properties);
    }

    /** Highlights the rows as a click does: the rows selected, then one selection event for the lead row. */
    private static void select(SWTBotTable table, int[] rows, int lead) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            table.widget.deselectAll();
            table.widget.select(rows);
            Event event = new Event();
            event.item = table.widget.getItem(lead);
            table.widget.notifyListeners(SWT.Selection, event);
        });
    }

    /**
     * Space on the results table, as the platform sends it.
     *
     * @return whether the key still goes to the table ({@code doit})
     */
    private static boolean pressSpace(SWTBotTable table) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            Event event = new Event();
            event.character = ' ';
            event.keyCode = ' ';
            event.doit = true;
            table.widget.notifyListeners(SWT.KeyDown, event);
            return event.doit;
        });
    }

    /** The check box of a row of the results table, the row filled when read (virtual table). */
    private static boolean tableChecked(SWTBotTable table, int row) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            TableItem item = table.widget.getItem(row);
            item.getText(0); // fills a row the table cleared
            return item.getChecked();
        });
    }

    // ------------------------------------------------------------------
    // the entries of the combo (task T200)

    /**
     * Puts the keyword list of the tests in the case and opens the case again,
     * so the engine reads it; {@link #putBackTheKeywordFile()} puts the case
     * back after the test.
     */
    private void openTheCaseWithKeywords() throws Exception {
        Path caseDir = sessions.getCasePaths().get(0);
        SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS, () -> {
            keywordFile = CaseKeywordFile.write(caseDir);
        });
        assertEquals("the engine reads the keyword list of the case", KEYWORDS, engineKeywords());
    }

    /** Puts back the keyword list the case had and opens the case again; nothing without a T200 list. */
    private void putBackTheKeywordFile() throws Exception {
        if (keywordFile == null) {
            return;
        }
        CaseKeywordFile file = keywordFile;
        keywordFile = null;
        if (sessions.getSession() == null) {
            file.restore();
            return;
        }
        SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS, file::restore);
    }

    /**
     * The keywords of the open case as the engine read them: the
     * {@code getKeywords()} of the source, the {@code appCase.getKeywords()}
     * of the legacy combo.
     */
    private List<String> engineKeywords() {
        return new ArrayList<>(sessions.getSession().getSource().getKeywords());
    }

    /** The separator of the legacy combo, from the catalog of the UI. */
    private static String separator() {
        return Messages.getString("BookmarksController.HistoryDelimiter");
    }

    /**
     * The entries the legacy combo lists ({@code updateUIHistory}): the
     * keywords, then the separator and the history when it has a query.
     */
    private static List<String> entries(List<String> keywords, List<String> history) {
        List<String> entries = new ArrayList<>(keywords);
        if (!history.isEmpty()) {
            entries.add(separator());
            entries.addAll(history);
        }
        return entries;
    }

    /** Waits until the combo lists the entries of {@code keywords} and {@code history}; returns them. */
    private List<String> waitForTheEntries(List<String> keywords, List<String> history) {
        List<String> expected = entries(keywords, history);
        waitUntil(() -> "the combo must list " + expected + ": " + comboEntries(),
                () -> comboEntries().equals(expected), WAIT_MS);
        return expected;
    }

    /** The entries of the combo of the search bar. */
    private static List<String> comboEntries() {
        return ui(() -> {
            Combo field = queryCombo();
            return field == null ? List.<String>of() : Arrays.asList(field.getItems());
        });
    }

    /** Puts {@code newestFirst} in the history, the most recent query first. */
    private static void setHistory(List<String> newestFirst) {
        ui(() -> {
            SearchHistory.clear();
            List<String> oldestFirst = new ArrayList<>(newestFirst);
            Collections.reverse(oldestFirst);
            SearchHistory.addAll(oldestFirst);
        });
    }

    /**
     * Runs {@code action} on the UI thread once no search of the bar runs, and
     * tells whether it started one: the run button waits from the start of a
     * search, before the action returns.
     */
    private boolean startsASearch(Runnable action) {
        SWTBotButton run = MainWindow.bot().buttonWithId(SearchBarPart.RUN_WIDGET_ID);
        waitUntil("no search of the bar may run before the action", () -> run.isEnabled() && !searchJobRunning(),
                WAIT_MS);
        return ui(() -> {
            action.run();
            return !run.widget.isEnabled();
        });
    }

    /**
     * UI thread: chooses {@code entry} in the list of the combo as a click in
     * the list does: the entry selected, then the selection event.
     */
    private static void chooseEntry(String entry) {
        Combo field = queryCombo();
        int index = field.indexOf(entry);
        if (index < 0) {
            throw new AssertionError("the combo has no entry '" + entry + "': " + Arrays.asList(field.getItems()));
        }
        field.select(index);
        field.notifyListeners(SWT.Selection, new Event());
    }

    /** UI thread: the combo of the search bar under the main window shell, or {@code null}. */
    private static Combo queryCombo() {
        Shell shell = mainShell();
        return shell == null ? null : find(shell, SearchBarPart.QUERY_WIDGET_ID) instanceof Combo combo ? combo : null;
    }

    /** UI thread: the run button of the search bar under the main window shell, or {@code null}. */
    private static Button runButton() {
        Shell shell = mainShell();
        return shell == null ? null : find(shell, SearchBarPart.RUN_WIDGET_ID) instanceof Button run ? run : null;
    }

    /**
     * The keyword list a T200 test puts in the case folder: the file the
     * engine reads when it opens the case, with the bytes the case had (none
     * when it had no list), put back after the test.
     */
    private static final class CaseKeywordFile {

        private final Path file;
        /** The bytes of the list the case had, or {@code null} when it had none. */
        private final byte[] before;

        private CaseKeywordFile(Path file, byte[] before) {
            this.file = file;
            this.before = before;
        }

        /** The keyword file of the processing in {@code caseDir}. */
        static Path fileOf(Path caseDir) {
            return caseDir.resolve("iped").resolve(KEYWORD_FILE);
        }

        /** The bytes of the list of the tests: UTF-8, CRLF after each line, as the processing writes the file. */
        private static byte[] ours() {
            StringBuilder text = new StringBuilder();
            for (String line : KEYWORD_LINES) {
                text.append(line).append("\r\n");
            }
            return text.toString().getBytes(StandardCharsets.UTF_8);
        }

        /** Whether {@code file} holds the list of the tests: the leftover of a test that did not end. */
        static boolean isLeftover(Path file) throws IOException {
            return Files.isRegularFile(file) && Arrays.equals(Files.readAllBytes(file), ours());
        }

        /** Writes the list of the tests in {@code caseDir}, keeping the bytes of the list the case had. */
        static CaseKeywordFile write(Path caseDir) throws IOException {
            Path file = fileOf(caseDir);
            byte[] before = Files.isRegularFile(file) && !isLeftover(file) ? Files.readAllBytes(file) : null;
            Files.write(file, ours());
            return new CaseKeywordFile(file, before);
        }

        /** Puts back the list the case had, or deletes the list of the tests. */
        void restore() throws IOException {
            if (before == null) {
                Files.deleteIfExists(file);
            } else {
                Files.write(file, before);
            }
        }
    }

    // ------------------------------------------------------------------
    // a query that does not parse (task T257)

    /**
     * Waits until the session lists the empty result set of
     * {@link #UNPARSABLE}, newer than {@code before}: no row in the table, the
     * count of the status line at zero, no listing running; and checks that no
     * dialog opened.
     */
    private ResultSet waitForTheEmptyListing(String what, ResultSet before) {
        Table table = (Table) MainWindow.control(TriageFlowTest.RESULTS_TABLE_ID);
        assertNotNull("the results table has its widget id", table);
        String zero = TriageFlowTest.countText(0);
        waitUntil(() -> {
            ResultSet current = searchService.getCurrent();
            return what + ": the session lists " + (current == null ? "nothing"
                    : "'" + current.queryText() + "' with " + current.size() + " items (generation "
                            + current.generation() + ", before " + before.generation() + ")")
                    + ", the table " + ui(table::getItemCount) + " rows, the status line '" + statusCount() + "'";
        }, () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > before.generation()
                    && UNPARSABLE.equals(current.queryText()) && current.size() == 0
                    && ui(table::getItemCount) == 0 && zero.equals(statusCount()) && !searchJobRunning()
                    && !timelineViewJobRunning();
        }, SEARCH_TIMEOUT_MS);
        assertEquals(what + ": no dialog may open", List.of(), modalDialogs());
        return searchService.getCurrent();
    }

    /** The active item of the selection the views share (the one the viewers load), or {@code null}. */
    private static ItemId sharedItem() {
        return ui(() -> {
            Object shared = mainWindowModel().getContext().get(MApplication.class).getContext()
                    .get(UiEventTopics.SELECTION_KEY);
            return shared instanceof SelectionContext selection ? selection.activeItem() : null;
        });
    }

    /** The item the viewers show, or {@code null} when they show none. */
    private static ItemId viewerItem() {
        return ui(() -> {
            ViewerInput input = ViewerLoadCoordinator.forWindow(mainWindowModel()).currentInput();
            return input == null || input.isEmpty() ? null : input.itemId();
        });
    }

    /** Whether the viewers resolve a selection. */
    private static boolean viewersPending() {
        return ui(() -> ViewerLoadCoordinator.forWindow(mainWindowModel()).isPending());
    }

    /** UI thread: the model of the main window. */
    private static MWindow mainWindowModel() {
        return (MWindow) mainShell().getData("modelElement");
    }

    /** Whether the job of the timeline view of the table runs ({@code SearchJobs.setTimelineView}). */
    private static boolean timelineViewJobRunning() {
        String name = Messages.getString("App.ToggleTimelineView");
        return Stream.of(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    /** The text of the count of the status line. */
    private static String statusCount() {
        Control status = MainWindow.control(TriageFlowTest.STATUS_COUNT_ID);
        return status instanceof Label label ? ui(label::getText) : null;
    }

    /** The titles of the visible modal shells other than the main window: the dialogs open. */
    private static List<String> modalDialogs() {
        return ui(() -> {
            List<String> titles = new ArrayList<>();
            Shell main = mainShell();
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell != main && !shell.isDisposed() && shell.isVisible()
                        && (shell.getStyle() & (SWT.APPLICATION_MODAL | SWT.PRIMARY_MODAL | SWT.SYSTEM_MODAL)) != 0) {
                    titles.add(shell.getText());
                }
            }
            return titles;
        });
    }

    /** The visible shell of the syntax error dialog of the bar ({@code UISearcher.Error.Title}), or {@code null}. */
    private static Shell syntaxErrorDialog() {
        String title = Messages.getString("UISearcher.Error.Title");
        return ui(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())) {
                    return shell;
                }
            }
            return null;
        });
    }

    /**
     * Waits for the syntax error dialog of the bar, checks its message — the
     * legacy {@code UISearcher.Error.Msg} and the message of the parser —,
     * presses OK, waits for it to close and returns the message of the parser.
     */
    private String closeTheSyntaxErrorDialog() {
        waitUntil("the syntax error dialog of the bar must open (DV-135)", () -> syntaxErrorDialog() != null,
                SEARCH_TIMEOUT_MS);
        Shell dialog = syntaxErrorDialog();
        String prefix = Messages.getString("UISearcher.Error.Msg") + " ";
        String message = ui(() -> labelStartingWith(dialog, prefix));
        assertNotNull("the dialog shows the legacy message with the one of the parser", message);
        String parserMessage = message.substring(prefix.length()).trim();
        assertFalse("the message of the parser", parserMessage.isEmpty());
        SWTBotShell shell = new SWTBotShell(dialog);
        shell.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(shell), WAIT_MS);
        // the first line: the WARN of the service carries the whole message
        return parserMessage.lines().findFirst().orElse(parserMessage);
    }

    /** Closes a syntax error dialog a failed test left open. */
    private static void closeTheSyntaxErrorDialogIfOpen() {
        Shell dialog = syntaxErrorDialog();
        if (dialog != null) {
            new SWTBotShell(dialog).close();
        }
    }

    /** UI thread: the text of the first label under {@code parent} that starts with {@code prefix}, or {@code null}. */
    private static String labelStartingWith(Composite parent, String prefix) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Label label && label.getText().startsWith(prefix)) {
                return label.getText();
            }
            if (child instanceof Composite composite) {
                String nested = labelStartingWith(composite, prefix);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /** The gallery lists no cell: its tab shows it, and then the tab of the table again. */
    private void assertTheGalleryIsEmpty(SWTBot main) {
        main.cTabItem(GALLERY_TAB).activate();
        try {
            waitUntil(() -> "the gallery must list no cell: " + galleryCells(), () -> galleryCells() == 0, WAIT_MS);
        } finally {
            main.cTabItem(RESULTS_TAB).activate();
        }
    }

    /** The cells of the gallery: those of its group (none without the group), or -1 without the gallery. */
    private static int galleryCells() {
        Control control = MainWindow.control(GalleryPart.GALLERY_WIDGET_ID);
        if (!(control instanceof Gallery gallery)) {
            return -1;
        }
        return ui(() -> gallery.isDisposed() ? -1 : gallery.getItemCount() == 0 ? 0 : gallery.getItem(0).getItemCount());
    }

    /** The toggle of the timeline view in the toolbar of the results table, to click while its tab shows. */
    private static SWTBotToolbarToggleButton timelineToggle() {
        ToolItem item = ui(() -> findToolItem(mainShell(), ResultsTablePart.TIMELINE_TOGGLE_WIDGET_ID));
        assertNotNull("the toggle of the timeline view of the results table", item);
        return new SWTBotToolbarToggleButton(item);
    }

    /** UI thread: the tool item under {@code parent} with the SWTBot id {@code id}, or {@code null}. */
    private static ToolItem findToolItem(Composite parent, String id) {
        if (parent instanceof ToolBar toolBar) {
            for (ToolItem item : toolBar.getItems()) {
                if (id.equals(item.getData(SWTBOT_KEY))) {
                    return item;
                }
            }
        }
        for (Control child : parent.getChildren()) {
            if (child instanceof Composite composite) {
                ToolItem found = findToolItem(composite, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * In the facet panel, the categories counted over the listing and the two
     * first of them filtered: the facet filter in its slot and the listing
     * narrowed by it.
     */
    private void filterTwoFacetValues() {
        SWTBot main = MainWindow.bot();
        showPart(FacetPanelTest.FACETS_PART_ID);
        main.comboBoxWithId(FacetPanelTest.GROUP_ID).setSelection(Messages.getString(FieldGroups.ALL_GROUP));
        main.comboBoxWithId(FacetPanelTest.FIELD_ID).setSelection(FieldGroups.labelOf(BasicProps.CATEGORY));
        SWTBotButton update = main.buttonWithId(FacetPanelTest.UPDATE_ID);
        waitUntil(() -> "the facet panel must count the categories: " + facetValueCount() + " values",
                () -> update.isEnabled() && facetValueCount() >= 2, SEARCH_TIMEOUT_MS);
        long before = searchService.getCurrent().generation();
        main.tableWithId(FacetPanelTest.VALUES_ID).select(0, 1);
        main.buttonWithId(FacetPanelTest.FILTER_ID).click();
        waitUntil("the facet filter must list the case again", () -> {
            ResultSet current = searchService.getCurrent();
            return current != null && current.generation() > before && !searchJobRunning();
        }, SEARCH_TIMEOUT_MS);
        assertNotNull("the facet filter is in its slot", filters.getResultSetFilter(FilterStateService.METADATA));
    }

    /** The values the facet panel lists. */
    private static int facetValueCount() {
        Control values = MainWindow.control(FacetPanelTest.VALUES_ID);
        return values instanceof Table table ? ui(table::getItemCount) : -1;
    }

    /**
     * The category without subcategories, at most two levels down the tree,
     * with the fewest items, at least one and fewer than {@code total}, or
     * {@code null} (the category tree shown).
     */
    private TreeItem smallestLeafCategory(int total) {
        showPart(CATEGORY_PART_ID);
        Tree tree = categoryTree();
        waitUntil("the category tree must list the categories",
                () -> ui(() -> tree.getItemCount() > 0 && tree.getItem(0).getItemCount() > 0), WAIT_MS);
        TreeItem root = ui(() -> tree.getItem(0));
        TreeItem best = null;
        int fewest = Integer.MAX_VALUE;
        for (TreeItem child : expand(tree, root)) {
            List<TreeItem> candidates = isLeafCategory(child) ? List.of(child) : expand(tree, child);
            for (TreeItem candidate : candidates) {
                int count = ui(() -> candidate.getData() instanceof Category category ? category.getNumItems() : 0);
                if (isLeafCategory(candidate) && count > 0 && count < total && count < fewest) {
                    best = candidate;
                    fewest = count;
                }
            }
        }
        return best;
    }

    /** The tree of the category tree part. */
    private static Tree categoryTree() {
        Control tree = MainWindow.control(CategoryTreePart.TREE_WIDGET_ID);
        assertTrue("the category tree has its widget id: " + tree, tree instanceof Tree);
        return (Tree) tree;
    }

    /** Expands {@code item} as a click on its arrow does, and returns its children once filled. */
    private List<TreeItem> expand(Tree tree, TreeItem item) {
        ui(() -> {
            if (!item.getExpanded()) {
                Event event = new Event();
                event.item = item;
                tree.notifyListeners(SWT.Expand, event);
                item.setExpanded(true);
            }
        });
        waitUntil("the node must show its children", () -> ui(() -> {
            TreeItem[] children = item.getItems();
            // a node not yet expanded holds one empty item
            return children.length == 0 || children[0].getData() != null;
        }), WAIT_MS);
        return ui(() -> List.of(item.getItems()));
    }

    private static boolean isLeafCategory(TreeItem item) {
        return ui(() -> item.getData() instanceof Category category && category.getChildren().isEmpty());
    }

    /** Selects {@code node} of the category tree as a click does: the node selected, then one selection event. */
    private static void selectInTree(TreeItem node) {
        ui(() -> {
            Tree tree = node.getParent();
            tree.setSelection(node);
            Event event = new Event();
            event.item = node;
            tree.notifyListeners(SWT.Selection, event);
        });
    }

    /** The part among {@code partIds} that shows now, or {@code null}. */
    private static String visiblePartOf(List<String> partIds) {
        return ui(() -> {
            EPartService parts = partService();
            for (String id : partIds) {
                MPart part = parts.findPart(id);
                if (part != null && parts.isPartVisible(part)) {
                    return id;
                }
            }
            return null;
        });
    }

    /** Brings the part {@code partId} to the top of its stack. */
    private static void showPart(String partId) {
        ui(() -> {
            partService().showPart(partId, PartState.VISIBLE);
        });
    }

    /** UI thread: the part service of the main window. */
    private static EPartService partService() {
        Shell shell = mainShell();
        if (shell == null) {
            throw new IllegalStateException("the main window must be open");
        }
        return ((MWindow) shell.getData("modelElement")).getContext().get(EPartService.class);
    }

    // ------------------------------------------------------------------
    // workbench

    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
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
            LOGGER.warn("Could not put the search bar back after the test", e);
            failures.add(e);
        }
    }

    private void waitUntil(String failureMessage, BooleanSupplier check, long timeoutMs) {
        waitUntil(() -> failureMessage, check, timeoutMs);
    }

    /** Whether {@code check} holds within {@code timeoutMs}, without failing the test. */
    private static boolean pollUntil(BooleanSupplier check, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!check.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                return false;
            }
            Thread.sleep(100);
        }
        return true;
    }

    /** {@link #waitUntil(String, BooleanSupplier, long)} with the failure message made when it fails. */
    private void waitUntil(Supplier<String> failureMessage, BooleanSupplier check, long timeoutMs) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage.get();
            }
        }, timeoutMs);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(SearchBarTest.class).getBundleContext();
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
