package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.properties.BasicProps;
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

    private final SWTBot bot = new SWTBot();

    private SearchService searchService;
    private FilterStateService filters;
    private List<String> historyBefore;
    /** The filter that holds the searches of the test, always let go after it. */
    private HoldingFilter hold;

    @Before
    public void caseOpen() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the search bar test", caseDir != null && !caseDir.isBlank());
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY, OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        filters = service(FilterStateService.class);
        historyBefore = ui(SearchHistory::load);
    }

    @After
    public void leaveTheBarAsFound() {
        List<Throwable> failures = new ArrayList<>();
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
        BundleContext context = FrameworkUtil.getBundle(SearchBarTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
