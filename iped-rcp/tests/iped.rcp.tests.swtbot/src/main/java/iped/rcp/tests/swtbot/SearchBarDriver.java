package iped.rcp.tests.swtbot;

import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;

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
 * <li>the results table shows the row count of that result set.</li>
 * </ul>
 * A failed search re-enables the button without a new result set, so it fails
 * the wait with a descriptive message instead of passing on old rows.
 */
final class SearchBarDriver {

    private SearchBarDriver() {
    }

    /**
     * Types {@code queryText} into the search bar, runs it and waits until the
     * search finished and the results table shows its result.
     *
     * @param bot       a bot that sees the main window's search bar and table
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
        run.click();
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return run.isEnabled() && current != null && current.generation() > previousGeneration
                        && queryText.equals(current.queryText()) && table.rowCount() == current.size();
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = searchService.getCurrent();
                String active = current == null ? "none"
                        : "'" + current.queryText() + "' (generation " + current.generation() + ", "
                                + current.size() + " items)";
                return "search '" + queryText + "' did not finish: run button enabled=" + run.isEnabled()
                        + ", active result " + active + " (generation before the click " + previousGeneration
                        + "), table rows=" + table.rowCount();
            }
        }, timeoutMs);
        return table;
    }

    private static long generationOf(ResultSet resultSet) {
        return resultSet == null ? Long.MIN_VALUE : resultSet.generation();
    }

    private static SearchService searchService() {
        BundleContext context = FrameworkUtil.getBundle(SearchBarDriver.class).getBundleContext();
        ServiceReference<SearchService> ref = context.getServiceReference(SearchService.class);
        SearchService service = ref != null ? context.getService(ref) : null;
        if (service == null) {
            throw new AssertionError("SearchService must be registered by iped.rcp.core");
        }
        return service;
    }
}
