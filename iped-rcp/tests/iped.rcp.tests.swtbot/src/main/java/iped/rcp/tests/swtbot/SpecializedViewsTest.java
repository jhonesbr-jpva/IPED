package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.specialized.bridge.LegacyUiBridge;

/**
 * SWTBot flow for US3 (task T033, FR-012): the specialized views (map, graph,
 * timeline) render alive inside the real e4 product and their selection stays
 * in sync with the results table, in BOTH directions, through the shared
 * legacy-bridge plumbing.
 *
 * <p>
 * What is automated here: part liveness (the three bridged parts create their
 * SWT_AWT hosts without breaking the workbench) and the selection-sync
 * contract of the bridge (results table → mirror table used by the legacy
 * views; mirror table → results table, which is the exact path a map marker
 * click / timeline highlight worker takes — both end on
 * {@code JTable.addRowSelectionInterval} of the shared mirror table). The
 * in-canvas interactions (clicking a map marker, dragging a timeline
 * interval, expanding a graph node) happen inside JavaFX/Swing surfaces that
 * SWTBot cannot drive; those are covered by the manual checklist rows of the
 * parity inventory (SV-* items).
 *
 * <p>
 * The selection of the mirror table survives a near-live refresh (FR-029, the
 * source reopened as the commit monitor does), whichever side made it: the
 * results table keeps its highlighted rows and publishes nothing new (task
 * T168), and the data change of the mirror model clears the selection of the
 * mirror, which the bridge applies again (review of wave 3 lane A). The reload
 * flushes the bookmarks, which rewrites {@code iped/bookmarks.iped} of the
 * case copy; the test puts the bookmark files back byte for byte, timestamps
 * included ({@link CaseBookmarkFiles}, task T201).
 *
 * <p>
 * Contract of ids published by the US3 parts (this test is written first —
 * TDD):
 * <ul>
 * <li>{@code iped.rcp.specialized.map.host} — SWT composite hosting the
 * bridged {@code iped-geo} map;</li>
 * <li>{@code iped.rcp.specialized.graph.host} — SWT composite hosting the
 * bridged {@code AppGraphAnalytics};</li>
 * <li>{@code iped.rcp.specialized.timeline.host} — SWT composite hosting the
 * bridged {@code IpedChartsPanel};</li>
 * <li>{@link LegacyUiBridge#probeSelectedRows()} /
 * {@link LegacyUiBridge#probeSelectRows(int[])} — EDT-safe test probes over
 * the shared mirror table.</li>
 * </ul>
 */
public class SpecializedViewsTest {

    public static final String MAP_HOST_ID = "iped.rcp.specialized.map.host";
    public static final String GRAPH_HOST_ID = "iped.rcp.specialized.graph.host";
    public static final String TIMELINE_HOST_ID = "iped.rcp.specialized.timeline.host";

    // localized like the model labels since T047 (central catalogs)
    private static final String MAP_TAB = iped.rcp.core.i18n.Messages.getString("App.Map");
    private static final String GRAPH_TAB = iped.rcp.core.i18n.Messages.getString("App.Links");
    private static final String TIMELINE_TAB = iped.rcp.core.i18n.Messages.getString("RcpParts.Timeline");
    private static final String RESULTS_TAB = iped.rcp.core.i18n.Messages.getString("App.Table");

    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long SYNC_TIMEOUT_MS = 30_000;

    private final SWTBot bot = MainWindow.bot();

    /**
     * The bookmark files of the open cases, recorded before the near-live
     * reload: its flush rewrites {@code iped/bookmarks.iped} (the same
     * content, a new modification time), and the test puts it back (task
     * T201).
     */
    private CaseBookmarkFiles files;

    /**
     * Puts the bookmark files back as the reload found them and leaves the
     * Results tab selected for the next test in this workbench.
     */
    @org.junit.After
    public void restoreBookmarkFilesAndResultsTab() throws Exception {
        try {
            if (files != null) {
                files.restore();
            }
        } finally {
            try {
                bot.cTabItem(RESULTS_TAB).activate();
            } catch (RuntimeException e) {
                // workbench in a bad state: the test already failed elsewhere
            }
        }
    }

    @Test
    public void specializedViewsSelectionSync() throws Exception {
        // 1. baseline: match-all search so the views have a result set. The
        // helper waits for this search: an earlier UI test may have left rows
        // in the table, even rows of a case that is closed by now.
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return table.rowCount() > 2;
            }

            @Override
            public String getFailureMessage() {
                return "search returned too few rows (" + table.rowCount() + ")";
            }
        }, SEARCH_TIMEOUT_MS);

        // 2. activate the three specialized tabs: each part must create its
        // bridge host without breaking the workbench (FR-012, research R4)
        bot.cTabItem(MAP_TAB).activate();
        assertNotNull("map part must publish its host composite id", waitForHost(MAP_HOST_ID));
        bot.cTabItem(GRAPH_TAB).activate();
        assertNotNull("graph part must publish its host composite id", waitForHost(GRAPH_HOST_ID));
        bot.cTabItem(TIMELINE_TAB).activate();
        assertNotNull("timeline part must publish its host composite id", waitForHost(TIMELINE_HOST_ID));
        assertTrue("legacy bridge must be installed once a specialized part exists", LegacyUiBridge.isInstalled());

        // 3. table → specialized views: selecting a row in the results table
        // must reach the shared mirror table the legacy views listen to
        bot.cTabItem(RESULTS_TAB).activate();
        table.click(1, 0);
        waitForMirrorRows(new int[] { 1 }, "mirror selection did not follow the table");

        // 3b. a near-live refresh keeps the row in the mirror: the results
        // table keeps it highlighted and publishes nothing new (T168), and the
        // bridge applies it again after the data change of the mirror model.
        // One refresh only: a second one would close the source the legacy
        // views were bound to (the source retired by the first one).
        refreshNearLive(table);
        waitForMirrorRows(new int[] { 1 }, "mirror selection lost on the near-live refresh");

        // 4. specialized views → table: a selection change on the mirror
        // table (what a map marker click or a timeline highlight worker does)
        // must land on the SWT results table selection
        LegacyUiBridge.probeSelectRows(new int[] { 2 });
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return table.selectionCount() == 1 && table.selection().get(0, 0).equals(rowLabel(table, 2));
            }

            @Override
            public String getFailureMessage() {
                return "results table did not follow the mirror selection (count=" + table.selectionCount() + ")";
            }
        }, SYNC_TIMEOUT_MS);
    }

    /** First cell of a row (localized row number), for selection asserts. */
    private static String rowLabel(SWTBotTable table, int row) {
        return table.cell(row, 0);
    }

    /** Waits until the mirror table selects exactly {@code rows}. */
    private void waitForMirrorRows(int[] rows, String failure) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() throws Exception {
                return Arrays.equals(rows, LegacyUiBridge.probeSelectedRows());
            }

            @Override
            public String getFailureMessage() {
                try {
                    return failure + ": " + Arrays.toString(LegacyUiBridge.probeSelectedRows()) + " ["
                            + LegacyUiBridge.probeDiagnostics() + "]";
                } catch (Exception e) {
                    return "mirror selection probe failed: " + e;
                }
            }
        }, SYNC_TIMEOUT_MS);
    }

    /**
     * Reloads the source as the commit monitor of a near-live session does
     * (FR-029) and waits until the results table lists the refresh and the
     * mirror model took its data change, which clears the mirror selection.
     * The EDT is drained first, so the data change counted is the one of the
     * refresh, not a late replay of a part created just before. The bookmark
     * files of the open cases are recorded first and put back after the test
     * ({@link CaseBookmarkFiles}): the reload flushes the bookmarks, which
     * rewrites {@code iped/bookmarks.iped} of the case copy (task T201).
     */
    private void refreshNearLive(SWTBotTable table) throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        SearchService searchService = service(SearchService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        ResultSet listed = searchService.getCurrent();
        // the probe runs on the EDT after every task queued there so far
        LegacyUiBridge.probeSelectedRows();
        int changes = LegacyUiBridge.probeModelChanges();
        assertTrue("the near-live reload must swap the source", ((CaseSessionService) sessions).reloadSources());
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return current != null && current != listed && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation()
                        && LegacyUiBridge.probeModelChanges() > changes;
            }

            @Override
            public String getFailureMessage() {
                return "the near-live refresh did not reach the table and the mirror ["
                        + LegacyUiBridge.probeDiagnostics() + "]";
            }
        }, SEARCH_TIMEOUT_MS);
        assertEquals("the reload refreshes the same listing", ResultSet.Relation.REFRESHED,
                searchService.getCurrent().relationTo(listed));
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(SpecializedViewsTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    private Composite waitForHost(String widgetId) {
        final Composite[] found = new Composite[1];
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                found[0] = findHost(widgetId);
                return found[0] != null;
            }

            @Override
            public String getFailureMessage() {
                return "specialized host composite not found: " + widgetId;
            }
        }, SEARCH_TIMEOUT_MS);
        return found[0];
    }

    /**
     * Finds the host composite by its SWTBot id, walking the widget tree
     * (matcher-based lookup would need org.hamcrest in the test runtime).
     */
    private Composite findHost(String widgetId) {
        Shell main = MainWindow.shell();
        return UIThreadRunnable.syncExec((Result<Composite>) () -> findHost(main, widgetId));
    }

    private static Composite findHost(Composite parent, String widgetId) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Composite composite) {
                if (widgetId.equals(child.getData("org.eclipse.swtbot.widget.key"))) {
                    return composite;
                }
                Composite nested = findHost(composite, widgetId);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
