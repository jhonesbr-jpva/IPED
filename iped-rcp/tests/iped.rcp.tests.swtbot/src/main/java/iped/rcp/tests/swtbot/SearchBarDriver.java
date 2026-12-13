package iped.rcp.tests.swtbot;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Runs a query through the search bar and waits for that search to finish.
 *
 * <p>
 * All UI test classes share one workbench, so a test can start with rows that
 * an earlier test left in the results table (the table is only emptied when
 * the case session closes), and with its query already in the query history.
 * A wait on the row count or on the history then passes before the new search
 * has even run. This helper waits on the search itself:
 * <ul>
 * <li>the run button is disabled from the click until the search job ends
 * ({@code SearchBarPart}; SWTBot delivers the click synchronously);</li>
 * <li>the active result set is a newer one produced by this query;</li>
 * <li>the results table shows the row count of that result set;</li>
 * <li>the columns the results table manages automatically after a search
 * (task T162) are settled for that result set, so the columns do not change
 * under the test afterwards.</li>
 * </ul>
 * A failed search re-enables the button without a new result set, so it fails
 * the wait with a descriptive message instead of passing on old rows. The run
 * button is clicked through {@link QuietButton}: the click disables it, and
 * SWTBot's own click logged a {@code Widget is not enabled} WARN for each event
 * it sent after the selection (task T232).
 *
 * <p>
 * The bot of every method is the bot of the main window
 * ({@link MainWindow#bot()}), which finds the search bar and the results table
 * whichever shell is active.
 *
 * <p>
 * The sort chosen on a column header is kept by the session and follows every
 * new result set (task T164): a test that sorts drops it at the end with
 * {@link #reopenCase}, so the tests that run after it in the same workbench
 * list their results in the engine order.
 */
final class SearchBarDriver {

    /** {@code ResultsTablePart.COLUMNS_GENERATION_KEY} (contract of the tests with the views bundle). */
    static final String COLUMNS_GENERATION_KEY = "iped.rcp.views.results.columnsGeneration";

    private SearchBarDriver() {
    }

    /**
     * Generation of the newest result set whose automatic columns the results
     * table settled ({@link Long#MIN_VALUE} before the first one).
     */
    static long columnsSettled(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<Long>) () -> table.widget
                .getData(COLUMNS_GENERATION_KEY) instanceof Long generation ? generation : Long.MIN_VALUE);
    }

    /**
     * Types {@code queryText} into the search bar, runs it and waits until the
     * search finished and the results table shows its result.
     *
     * @param bot       the bot of the main window ({@link MainWindow#bot()})
     * @param queryText the query, empty for match-all
     * @param timeoutMs how long the search may take
     * @return the results table, already showing the new result
     */
    static SWTBotTable runSearch(SWTBot bot, String queryText, long timeoutMs) {
        SearchService searchService = searchService();
        SWTBotButton run = bot.buttonWithId(TriageFlowTest.SEARCH_BUTTON_ID);
        // a search still running ends first: one an earlier test started, or the
        // listing of a case that was just opened (T150), which also keeps the
        // run button disabled
        bot.waitUntil(Conditions.widgetIsEnabled(run), timeoutMs);
        long previousGeneration = generationOf(searchService.getCurrent());

        bot.comboBoxWithId(TriageFlowTest.SEARCH_COMBO_ID).setText(queryText);
        QuietButton.click(run);
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return run.isEnabled() && current != null && current.generation() > previousGeneration
                        && queryText.equals(current.queryText()) && table.rowCount() == current.size()
                        && columnsSettled(table) >= current.generation();
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                String active = current == null ? "none"
                        : "'" + current.queryText() + "' (generation " + current.generation() + ", "
                                + current.size() + " items)";
                return "search '" + queryText + "' did not finish: run button enabled=" + run.isEnabled()
                        + ", active result " + active + " (generation before the click " + previousGeneration
                        + "), table rows=" + table.rowCount() + ", columns settled for generation "
                        + columnsSettled(table);
            }
        }, timeoutMs);
        return table;
    }

    /**
     * Clicks the header of the results table column that shows {@code field}
     * (found by the field the part keeps as column data, never by position)
     * and waits until the table lists the rows that sort produced, with the
     * columns settled.
     *
     * @return the result set of the sort
     */
    static ResultSet sortByHeader(SWTBot bot, SWTBotTable table, String field, long timeoutMs) {
        SearchService searchService = searchService();
        String header = UIThreadRunnable.syncExec((StringResult) () -> {
            for (TableColumn column : table.widget.getColumns()) {
                if (field.equals(column.getData())) {
                    return column.getText();
                }
            }
            return null;
        });
        if (header == null) {
            throw new AssertionError("the results table shows no column for the field '" + field + "'");
        }
        long previousGeneration = generationOf(searchService.getCurrent());
        table.header(header).click();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return current != null && current.generation() > previousGeneration && current.fromSort()
                        && field.equals(current.sortField()) && table.rowCount() == current.size()
                        && columnsSettled(table) >= current.generation();
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                String active = current == null ? "none"
                        : "generation " + current.generation() + " sorted by " + current.sortField()
                                + (current.fromSort() ? " (a sort)" : " (not a sort)");
                return "the click on the '" + header + "' header did not list the rows sorted by " + field
                        + ": active result " + active + " (generation before the click " + previousGeneration
                        + "), table rows=" + table.rowCount() + ", columns settled for generation "
                        + columnsSettled(table);
            }
        }, timeoutMs);
        return searchService.getCurrent();
    }

    /**
     * Closes the open case and opens it again through the session service, as
     * File ▸ Open Case does once its folder is chosen, and waits until the
     * results table lists the reopened case (task T150). Closing the case drops
     * the sort keys of its session (task T164).
     *
     * @return the results table, showing the listing of the reopened case
     */
    static SWTBotTable reopenCase(SWTBot bot, long timeoutMs) {
        try {
            return reopenCase(bot, timeoutMs, () -> {
            });
        } catch (Exception e) {
            throw new AssertionError("the case did not reopen: " + e.getMessage(), e);
        }
    }

    /** What a test does while the case is closed. */
    interface WhileClosed {
        void run() throws Exception;
    }

    /**
     * {@link #reopenCase(SWTBot, long)} running {@code whileClosed} between
     * the close and the open: the close saves the bookmarks of the session,
     * and the open loads them from disk, so files put back there are the ones
     * the reopened case reads.
     */
    static SWTBotTable reopenCase(SWTBot bot, long timeoutMs, WhileClosed whileClosed) throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> casePaths = sessions.getCasePaths();
        if (casePaths.isEmpty()) {
            throw new AssertionError("no case is open to reopen");
        }
        // test thread, never the UI thread: open() blocks on the index load
        sessions.close();
        whileClosed.run();
        return openCase(bot, casePaths, timeoutMs);
    }

    /**
     * Opens {@code casePaths} through the session service, with no case open,
     * and waits until the results table lists the opened case (task T150).
     * Call it from the test thread, never the UI thread: the open blocks on the
     * load of the index.
     *
     * @return the results table, showing the listing of the opened case
     */
    static SWTBotTable openCase(SWTBot bot, List<Path> casePaths, long timeoutMs) {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        SearchService searchService = searchService();
        CaseSession session;
        try {
            session = sessions.open(casePaths);
        } catch (CaseOpenException e) {
            throw new AssertionError("the case did not reopen: " + e.getMessage(), e);
        }
        SWTBotButton run = bot.buttonWithId(TriageFlowTest.SEARCH_BUTTON_ID);
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return sessions.getSession() == session && current != null && "".equals(current.queryText())
                        && run.isEnabled() && table.rowCount() == current.size()
                        && columnsSettled(table) >= current.generation();
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                String active = current == null ? "none"
                        : "'" + current.queryText() + "' (generation " + current.generation() + ", "
                                + current.size() + " items)";
                return "the reopened case was not listed: same session=" + (sessions.getSession() == session)
                        + ", active result " + active + ", run button enabled=" + run.isEnabled()
                        + ", table rows=" + table.rowCount() + ", columns settled for generation "
                        + columnsSettled(table);
            }
        }, timeoutMs);
        return table;
    }

    private static long generationOf(ResultSet resultSet) {
        return resultSet == null ? Long.MIN_VALUE : resultSet.generation();
    }

    private static SearchService searchService() {
        return service(SearchService.class);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(SearchBarDriver.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        if (service == null) {
            throw new AssertionError(type.getSimpleName() + " must be registered by iped.rcp.core");
        }
        return service;
    }
}
