package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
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

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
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
import org.junit.After;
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
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.properties.BasicProps;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.bookmarks.CheckedCount;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchHistory;
import iped.rcp.views.common.ProgressPopup;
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

    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** The longest the box may hold the UI thread while it checks every item of the case (task T185). */
    private static final long MAX_CHECK_ALL_HOLD_MS = 1_000;
    /** How long a bulk change of the checked items of the whole case may take. */
    private static final long BULK_TIMEOUT_MS = 120_000;
    /** How long the test waits for a late {@code bookmarks/CHANGED} after the change it counts. */
    private static final long QUIET_MS = 2_000;
    /** The data of an event of the e4 broker ({@code IEventBroker.DATA}). */
    private static final String EVENT_DATA = "org.eclipse.e4.data";

    private final SWTBot bot = new SWTBot();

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

    @Before
    public void caseOpen() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the search bar test", caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY, OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        filters = service(FilterStateService.class);
        bookmarks = service(BookmarkService.class);
        historyBefore = ui(SearchHistory::load);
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
            SWTBotButton run = mainBot().buttonWithId(SearchBarPart.RUN_WIDGET_ID);
            waitUntil("the search of the test must end", () -> run.isEnabled() && !searchJobRunning(), WAIT_MS);
            closeTheProgressWindow();
        });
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
        SWTBot main = mainBot();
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
        SWTBot main = mainBot();
        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        long before = searchService.getCurrent().generation();
        SWTBotButton run = main.buttonWithId(SearchBarPart.RUN_WIDGET_ID);
        holdTheSearches();

        main.comboBoxWithId(SearchBarPart.QUERY_WIDGET_ID).setText(FOLDERS);
        run.click();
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
        SWTBot main = mainBot();
        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        ResultSet before = searchService.getCurrent();
        SWTBotButton run = main.buttonWithId(SearchBarPart.RUN_WIDGET_ID);
        holdTheSearches();

        main.comboBoxWithId(SearchBarPart.QUERY_WIDGET_ID).setText(FOLDERS);
        run.click();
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
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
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
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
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
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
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
        SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        int total = caseTotal();
        assumeTrue("the case needs two items", total >= 2);
        uncheckEveryItem();
        ResultSet listed = searchService.getCurrent();
        bookmarks.setCheckedEngine(List.of(listed.result().getItem(0), listed.result().getItem(1)), true);
        waitForTheBox(2, total);

        // never fails while the case is closed: the case must open again for the next tests
        boolean[] offWithoutACase = new boolean[1];
        String[] stateWithoutACase = new String[1];
        SearchBarDriver.reopenCase(mainBot(), OPEN_TIMEOUT_MS, () -> {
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
    // workbench

    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

    private static SWTBot mainBot() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) SearchBarTest::mainShell);
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell).bot();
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
}
