package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.descriptor.basic.MPartDescriptor;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.geo.GeoIndex;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoIndex.Location;
import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineAggregator.Counts;
import iped.rcp.core.timeline.TimelineAggregator.Request;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.specialized.parts.MapPart;
import iped.rcp.specialized.parts.TimelinePart;
import iped.rcp.specialized.timeline.TimelineActions;
import iped.rcp.specialized.timeline.TimelineCanvas;
import iped.rcp.specialized.timeline.TimelineCanvas.Bar;
import iped.rcp.specialized.timeline.TimelineMenus;

/**
 * SWTBot flow of the specialized views (task T033, FR-012), rewritten without
 * the legacy bridge in task T142 (inventory MP-01, MP-13, TL-06, TL-08 and TL-13;
 * FR-012/FR-031): the map and the time chart are SWT parts since tasks T137
 * and T141 (the Leaflet page of {@code iped-geo} in the SWT {@code Browser},
 * and a {@code Canvas} over the toolkit-free core of the timeline), and the
 * probes of this class are theirs: the page of the map is driven by
 * {@code execute} of the callbacks {@code window.app.*}, as a click on a marker
 * runs them, and read by {@code evaluate} only from the test thread, through
 * {@code syncExec}, outside the callbacks of the page and once the map is idle
 * (the {@code evaluate} trap of SWT 3.126, research R15.11); the time chart is
 * read through the probes of its part and driven by synthetic events on its
 * canvas, with its menus opened by a recorder
 * ({@link TimelineMenus#setOpener}). The results table is clicked through
 * SWTBot, as a user clicks it.
 *
 * <ul>
 * <li>{@code a_}: the map and the time chart create their hosts (widget ids
 * {@value #MAP_HOST_ID} and {@value #TIMELINE_HOST_ID}) without the bridge —
 * no embedded composite under them, no part of the bridged base classes — and
 * no thread of the AWT or JavaFX toolkits starts while they show;</li>
 * <li>{@code b_}: the map and the results table follow each other (MP-01): a
 * row clicked in the table highlights every marker of its item in the page; a
 * click on a marker of another item ({@code window.app.markerMouseClickedBF})
 * selects its row in the table, with the origin of the map, and an area
 * ({@code window.app.selectMarkerBF}) adds the rows of its items;</li>
 * <li>{@code c_}: the time chart and the results table follow each other:
 * "highlight items in range" of a bar selects in the table the rows of the
 * items of the bars drawn in that day, with the origin of the chart (TL-06),
 * and, with "show table highlights in time chart" on, a row clicked in
 * the table widens the visible range of the chart to the time stamps of its
 * item (TL-08);</li>
 * <li>{@code d_}: a near-live refresh keeps the row in the table (T168), gives
 * the map the geo index of the new source (MP-13) and makes the chart count
 * the new source (TL-13), and the specialized views write nothing in
 * {@code <case>/iped/neo4j} (CI-02, T206);</li>
 * <li>{@link #theGraphIsOutOfTheRcpGui()}: the negative probe of task T206
 * (decision DS-08 of the user; inventory GR-01..GR-18, DV-104): no part
 * {@value #GRAPH_PART_ID} in the live model (the windows, the snippet of the
 * default arrangement that "Restore layout" clones, the part descriptors), no
 * part of its class, no "Links" tab and no "Add to link analysis" item in the
 * context menu of the results table.</li>
 * </ul>
 * The results table follows the selections whose origin starts with
 * {@code iped.rcp.specialized.} ({@link MapPart#ORIGIN},
 * {@link TimelineActions#ORIGIN}). The copy of the case has no geo-referenced
 * item, so {@code b_} gives four listed items locations of their own
 * ({@link MapPart#installIndexForTest}, as {@code MapPartTest}), and the map
 * is put back after the test. The near-live refresh flushes the bookmarks,
 * which rewrites {@code iped/bookmarks.iped} of the case copy; the test puts
 * the bookmark files back byte for byte, timestamps included
 * ({@link CaseBookmarkFiles}, task T201). The flows of each view in detail are
 * {@code MapPartTest} and {@code TimelinePartTest}.
 *
 * <p>
 * Contract of ids published by the US3 parts:
 * <ul>
 * <li>{@value #MAP_HOST_ID} — SWT composite of the map;</li>
 * <li>{@value #TIMELINE_HOST_ID} — SWT composite of the time chart.</li>
 * </ul>
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class SpecializedViewsTest {

    public static final String MAP_HOST_ID = "iped.rcp.specialized.map.host";
    public static final String TIMELINE_HOST_ID = "iped.rcp.specialized.timeline.host";

    /** The prefix of the origins of the specialized views, which the results table follows. */
    static final String SPECIALIZED_ORIGINS = "iped.rcp.specialized.";

    /** The part of the graph, out of the e4 model since T206 (decision DS-08). */
    static final String GRAPH_PART_ID = "iped.rcp.specialized.part.graph";

    /** The class of that part, which the contribution URI named. */
    private static final String GRAPH_PART_CLASS = "iped.rcp.specialized.parts.GraphPart";

    private static final String TIMELINE_PART_ID = "iped.rcp.specialized.part.timeline";

    // localized like the model labels since T047 (central catalogs)
    private static final String MAP_TAB = Messages.getString("App.Map");
    private static final String TIMELINE_TAB = Messages.getString("RcpParts.Timeline");
    private static final String RESULTS_TAB = Messages.getString("App.Table");

    /** The label of the graph part in the legacy UI ({@code App.java}), which must name no tab. */
    private static final String LINKS_TAB = Messages.getString("App.Links");

    /** The legacy context menu item of the graph ({@code MenuClass.java}), absent from the RCP. */
    private static final String ADD_TO_GRAPH = Messages.getString("MenuClass.AddToGraph");

    /** The folder of the Neo4j store of a case ({@code GraphTask.DB_HOME_DIR}, under {@code iped/}). */
    private static final String NEO4J_HOME = "neo4j";

    /** The toolkit threads of the T145 probe ({@code OfficeViewerTest.TOOLKIT_THREADS}). */
    private static final List<String> TOOLKIT_THREADS = List.of("AWT-EventQueue", "AWT-Shutdown", "AWT-Windows",
            "AWT-XAWT", "AWT-AppKit", "TimerQueue", "JavaFX Application Thread", "QuantumRenderer",
            "InvokeLaterDispatcher");

    /** The simple names of the bridged base parts, deleted by task T143 (no type reference to them here). */
    private static final Set<String> BRIDGED_BASES = Set.of("AbstractBridgedPart", "AbstractBridgedViewerPart");

    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long SYNC_TIMEOUT_MS = 30_000;
    private static final long DAY = 86_400_000L;

    private static final Logger LOGGER = LoggerFactory.getLogger(SpecializedViewsTest.class);

    private final SWTBot bot = MainWindow.bot();
    private final List<Menu> opened = new CopyOnWriteArrayList<>();

    private ICaseSessionManager sessions;
    private SearchService search;
    private FilterStateService filters;
    private Consumer<Menu> previousOpener;
    private Predicate<String> previousConfirmer;
    private MapPart map;
    private TileSource mapSourceBefore;
    private boolean synthetic;
    private TimelinePart timeline;

    /**
     * The bookmark files of the open cases, recorded before the near-live
     * reload: its flush rewrites {@code iped/bookmarks.iped} (the same
     * content, a new modification time), and the test puts it back (task
     * T201).
     */
    private CaseBookmarkFiles files;

    @Before
    public void listTheCase() {
        sessions = service(ICaseSessionManager.class);
        search = service(SearchService.class);
        filters = service(FilterStateService.class);
        assumeTrue("set -Dcase.dir=<copy of the case> to run the specialized views", sessions.getSession() != null);
        previousOpener = ui(() -> TimelineMenus.setOpener(opened::add));
        previousConfirmer = TimelineCanvas.setConfirmer(text -> true);
        ui(() -> {
            filters.clearAll();
            return null;
        });
        bot.cTabItem(RESULTS_TAB).activate();
        SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
    }

    /**
     * Puts back the map (its source and the index of the case), the time chart
     * and its hooks, the bookmark files of the reload, and leaves the Results
     * tab selected for the next test in this workbench. Every step runs,
     * whatever happened to the ones before it.
     */
    @After
    public void putBack() {
        TearDown tearDown = new TearDown();
        tearDown.step(() -> {
            if (map != null && synthetic) {
                // one new page with the source and the index of the case
                ui(() -> {
                    map.restoreForTest(mapSourceBefore);
                    return null;
                });
                synthetic = false;
            }
        });
        tearDown.step(() -> {
            if (timeline != null) {
                ui(() -> {
                    if (timeline.chart().isShowTableHighlights()) {
                        timeline.chart().setShowTableHighlights(false);
                    }
                    timeline.chart().state().clearFilters();
                    timeline.chart().state().reset();
                    filters.clearAll();
                    return null;
                });
            }
        });
        tearDown.step(() -> {
            if (previousOpener != null) {
                ui(() -> TimelineMenus.setOpener(previousOpener));
            }
        });
        tearDown.step(() -> TimelineCanvas.setConfirmer(previousConfirmer));
        tearDown.step(() -> {
            if (files != null) {
                files.restore();
            }
        });
        try {
            bot.cTabItem(RESULTS_TAB).activate();
        } catch (RuntimeException e) {
            // workbench in a bad state: the test already failed elsewhere
        }
        tearDown.end();
    }

    // ------------------------------------------------------------------
    // a_

    @Test
    public void a_theMapAndTheTimeChartBuildSwtHostsWithoutTheBridge() {
        Set<String> toolkitBefore = toolkitThreads();
        bot.cTabItem(MAP_TAB).activate();
        Composite mapHost = waitForHost(MAP_HOST_ID);
        map = mapPart();
        waitFor("the map page loads", () -> ui(() -> map.bridge() != null && map.bridge().isReady()));
        bot.cTabItem(TIMELINE_TAB).activate();
        Composite chartHost = waitForHost(TIMELINE_HOST_ID);
        timeline = timelinePart();
        waitFor("the time chart counts the listing", () -> ui(() -> timeline.canvas().counts() != null
                && !timeline.canvas().isLoading()));

        assertFalse("no embedded composite (SWT_AWT) under the host of the map",
                ui(() -> embeddedUnder(mapHost, true)));
        assertFalse("no embedded composite (SWT_AWT) under the host of the time chart",
                ui(() -> embeddedUnder(chartHost, false)));
        assertTrue("the page of the map is in the SWT Browser under its host",
                ui(() -> map.surface().browser() != null && isUnder(map.surface().browser(), mapHost)));
        assertTrue("the chart is the SWT canvas under its host", ui(() -> isUnder(timeline.canvas(), chartHost)));
        for (Object part : List.of(map, timeline)) {
            List<String> chain = new ArrayList<>();
            for (Class<?> type = part.getClass(); type != null; type = type.getSuperclass()) {
                chain.add(type.getSimpleName());
            }
            assertTrue(part.getClass().getSimpleName() + " is not a bridged part: " + chain,
                    Collections.disjoint(chain, BRIDGED_BASES));
        }
        Set<String> started = toolkitThreads();
        started.removeAll(toolkitBefore);
        assertTrue("the specialized views started toolkit threads: " + started, started.isEmpty());
    }

    // ------------------------------------------------------------------
    // b_

    @Test
    public void b_theMapAndTheResultsTableFollowEachOther() throws Exception {
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.cTabItem(MAP_TAB).activate();
        map = mapPart();
        mapSourceBefore = ui(map::source);
        waitFor("the map page loads", () -> ui(() -> map.bridge() != null && map.bridge().isReady()));
        waitMapIdle();
        List<GeoItem> items = installSyntheticGeoItems();
        GeoItem first = items.get(0);
        GeoItem multi = items.get(1);
        GeoItem third = items.get(2);
        GeoItem last = items.get(3);

        // table -> map: the row of the item of three locations clicked in the table highlights its three markers
        bot.cTabItem(RESULTS_TAB).activate();
        table.click(2, 0);
        waitFor("the map takes the row clicked in the table", () -> ui(() -> {
            SelectionContext seen = map.lastSelection();
            return seen != null && seen.selectedItems().equals(List.of(multi.itemId()));
        }));
        bot.cTabItem(MAP_TAB).activate();
        waitFor("the page highlights every marker of the item of the row", () -> {
            waitMapIdle();
            return sorted(highlightedMarkers()).equals(sorted(multi.pageIds()));
        });

        // map -> table: a click on a marker of another item selects its row, with the origin of the map
        executeInPage("window.app.markerMouseClickedBF(" + GeoMarkerBatches.json(third.pageIds().get(0)) + ",1,\"\");");
        waitFor("the map publishes the item of the marker", () -> ui(() -> {
            SelectionContext shared = sharedSelection();
            return shared != null && MapPart.ORIGIN.equals(shared.originPartId())
                    && shared.selectedItems().equals(List.of(third.itemId()));
        }));
        bot.cTabItem(RESULTS_TAB).activate();
        waitForRows(table, List.of(4), "the results table follows the click on the marker");

        // an area adds the rows of its items to the selection
        bot.cTabItem(MAP_TAB).activate();
        waitMapIdle();
        executeInPage("window.app.selectMarkerBF(" + json(List.of(last.pageIds().get(0), first.pageIds().get(0))) + ");");
        waitFor("the map publishes the items of the area", () -> ui(() -> {
            SelectionContext shared = sharedSelection();
            return shared != null && MapPart.ORIGIN.equals(shared.originPartId())
                    && new HashSet<>(shared.selectedItems())
                            .equals(Set.of(first.itemId(), third.itemId(), last.itemId()));
        }));
        bot.cTabItem(RESULTS_TAB).activate();
        waitForRows(table, List.of(0, 4, 6), "the results table follows the area of the map");
        LOGGER.info("T142 map <-> table: row 2 highlighted {} markers; marker -> row 4; area -> rows 0, 4, 6",
                multi.pageIds().size());
    }

    // ------------------------------------------------------------------
    // c_

    @Test
    public void c_theTimeChartAndTheResultsTableFollowEachOther() throws Exception {
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.cTabItem(TIMELINE_TAB).activate();
        timeline = timelinePart();
        TimelineCanvas canvas = ui(timeline::canvas);
        settleChart();

        // chart -> table: "highlight items in range" of the tallest bar around a day of some hundreds of items
        // selects in the table the items of the bars drawn in its day
        Bar bar = barAroundADay(canvas);
        assertNotNull("the chart draws a bar around a day of some hundreds of items", bar);
        clearSharedSelection();
        opened.clear();
        clickAt(canvas, bar.bounds().x + bar.bounds().width / 2, bar.bounds().y + bar.bounds().height / 2);
        clickItem(lastMenu(), "TimeLineGraph.highlightItensOnPeriod");
        waitFor("the chart publishes its highlight", () -> ui(() -> {
            SelectionContext shared = sharedSelection();
            return shared != null && TimelineActions.ORIGIN.equals(shared.originPartId())
                    && !shared.selectedItems().isEmpty();
        }));
        SelectionContext highlight = ui(this::sharedSelection);
        assertTrue("the origin of the chart is one the results table follows",
                highlight.originPartId().startsWith(SPECIALIZED_ORIGINS));
        Set<ItemId> expected = itemsOfTheDay(bar.periodStart());
        assertEquals("the highlight is the items of the bars drawn in that day (DS-07(c)/(d))", expected,
                new HashSet<>(highlight.selectedItems()));
        List<Integer> rows = rowsOf(expected);
        bot.cTabItem(RESULTS_TAB).activate();
        waitForRows(table, rows, "the results table follows the highlight of the chart");

        // table -> chart: with the table highlights shown, a row clicked in the table widens the visible range
        bot.cTabItem(TIMELINE_TAB).activate();
        opened.clear();
        bot.buttonWithId(TimelineCanvas.MENU_BUTTON_ID).click();
        clickItem(lastMenu(), "TimeLineGraph.syncTableSelectionInChartView");
        assertTrue(ui(() -> timeline.chart().isShowTableHighlights()));
        long busiest = busiestDay();
        RowOutside outside = rowOutside(busiest - DAY, busiest + 2 * DAY);
        assumeTrue("one of the first rows of the listing has time stamps outside a busy day", outside != null);
        showRange(outside.from(), outside.to());
        long[] narrow = ui(() -> timeline.chart().state().getVisibleRange());
        bot.cTabItem(RESULTS_TAB).activate();
        table.click(outside.row(), 0);
        bot.cTabItem(TIMELINE_TAB).activate();
        waitFor("the visible range widens to the time stamps of the item of the row", () -> {
            long[] now = ui(() -> timeline.chart().state().getVisibleRange());
            return now[0] <= Math.min(outside.range()[0], narrow[0]) && now[1] >= Math.max(outside.range()[1], narrow[1]);
        });
        LOGGER.info("T142 chart <-> table: a day of {} items highlighted in the table; row {} widened the chart to"
                + " [{}, {}]", expected.size(), outside.row(), java.time.Instant.ofEpochMilli(outside.range()[0]),
                java.time.Instant.ofEpochMilli(outside.range()[1]));
    }

    // ------------------------------------------------------------------
    // d_

    @Test
    public void d_aNearLiveRefreshKeepsTheRowAndTheViewsReadTheNewSource() throws Exception {
        // the Neo4j store of the open cases, where the graph part started Neo4j until T206: the specialized
        // views and the refresh below must not touch it (inventory CI-02)
        List<Path> cases = sessions.getCasePaths();
        Map<String, String> neo4jBefore = neo4jStores(cases);
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.cTabItem(MAP_TAB).activate();
        map = mapPart();
        waitFor("the map page loads", () -> ui(() -> map.bridge() != null && map.bridge().isReady()));
        bot.cTabItem(TIMELINE_TAB).activate();
        timeline = timelinePart();
        settleChart();
        long installs = ui(() -> timeline.canvas().installs());

        bot.cTabItem(RESULTS_TAB).activate();
        table.click(1, 0);
        String row = table.cell(1, 0);
        refreshNearLive(table);
        assertEquals("the table keeps the row on the near-live refresh", row, table.selection().get(0, 0));
        waitFor("the map reads the new source", () -> ui(() -> map.index() != null && map.index().isCurrent(sessions)
                && map.index().source() == sessions.getSession().getSource() && !map.isBusy()));
        bot.cTabItem(TIMELINE_TAB).activate();
        waitFor("the chart counts the new source", () -> ui(() -> {
            Counts now = timeline.canvas().counts();
            return timeline.canvas().installs() > installs && !timeline.canvas().isLoading() && now != null
                    && now.basis().source() == sessions.getSession().getSource();
        }));
        assertEquals("the specialized views must write nothing in <case>/iped/neo4j (CI-02, T206)", neo4jBefore,
                neo4jStores(cases));
    }

    // ------------------------------------------------------------------
    // T206

    /**
     * T206 (decision DS-08 of the user, 2026-12-08): the graph is out of the
     * RCP GUI of this release. The live model has no graph part — in its
     * windows, in the snippet of the default arrangement (T153), among its
     * part descriptors —, no part of the graph part class, the main window has
     * no tab with the "Links" label of the legacy graph tab, and the context
     * menu of the results table has no "Add to link analysis" item. The map
     * and timeline tabs are found by the same walk, so the probe does read the
     * tabs of the center stack.
     */
    @Test
    public void theGraphIsOutOfTheRcpGui() {
        Shell main = MainWindow.shell();
        List<String> graphElements = UIThreadRunnable.syncExec((Result<List<String>>) () -> graphElements(main));
        assertEquals("the live model must have no graph part (T206)", List.of(), graphElements);

        List<String> tabs = UIThreadRunnable.syncExec((Result<List<String>>) () -> tabTexts(main));
        assertTrue("the walk must find the specialized tabs: " + tabs,
                tabs.contains(MAP_TAB) && tabs.contains(TIMELINE_TAB));
        assertFalse("no tab may carry the label of the legacy graph tab (" + LINKS_TAB + "): " + tabs,
                tabs.contains(LINKS_TAB));

        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return table.rowCount() > 0;
            }

            @Override
            public String getFailureMessage() {
                return "the search listed no row";
            }
        }, SEARCH_TIMEOUT_MS);
        table.click(0, 0);
        SWTBotRootMenu menu = table.contextMenu();
        List<String> items;
        try {
            items = menu.menuItems();
        } finally {
            menu.hide();
        }
        assertFalse("the context menu of the results table must have items", items.isEmpty());
        assertTrue("no graph item in the context menu of the results table: " + items,
                items.stream().noneMatch(item -> item.startsWith(ADD_TO_GRAPH)));
    }

    // ------------------------------------------------------------------
    // helpers: the map

    /**
     * Four listed items (rows 0, 2, 4 and 6 of the listing) with locations of
     * their own, the second of three (defect D-1), as {@code MapPartTest}
     * installs them: the copy of the case has no geo-referenced item.
     */
    private List<GeoItem> installSyntheticGeoItems() throws Exception {
        ResultSet result = search.getCurrent();
        assertTrue("the listing has items", result != null && result.size() > 10);
        List<GeoItem> items = new ArrayList<>();
        float[][] places = { { -15.79f, -47.88f }, { -23.55f, -46.63f }, { -22.90f, -43.20f }, { -3.73f, -38.52f } };
        for (int i = 0; i < 4; i++) {
            IItemId id = result.result().getItem(i * 2);
            List<Location> locations = new ArrayList<>();
            locations.add(new Location(places[i][0], places[i][1]));
            if (i == 1) {
                locations.add(new Location(-23.60f, -46.70f));
                locations.add(new Location(-23.50f, -46.50f));
            }
            items.add(new GeoItem(id.getSourceId(), id.getId(), "t142-geo-" + i, locations));
        }
        GeoIndex index = GeoIndex.of(SourceSnapshot.current(sessions), items);
        long plots = ui(map::plots);
        ui(() -> {
            map.installIndexForTest(index);
            return null;
        });
        synthetic = true;
        waitFor("the map plots the items", () -> ui(() -> map.plots() > plots && !map.isBusy()
                && map.bridge().queued() == 0));
        waitMapIdle();
        return items;
    }

    /** No Job of the map runs, and the page took what was sent. */
    private void waitMapIdle() {
        waitFor("the map is idle", () -> ui(() -> !map.isBusy() && map.bridge() != null && map.bridge().queued() == 0));
        // the commands run after the UI thread handed them to the engine
        ui(() -> null);
    }

    /** The ids of the markers the page highlights, read from the test thread with the map idle. */
    private List<String> highlightedMarkers() {
        String ids = String.valueOf(evaluateInPage("return JSON.stringify(Object.keys(track.markers).filter(function(k){"
                + "return k.indexOf('marker_')===0 && track.markers[k].selected==='true';}));"));
        List<String> found = new ArrayList<>();
        for (String id : ids.replace("[", "").replace("]", "").split(",")) {
            if (!id.isBlank()) {
                found.add(id.replace("\"", ""));
            }
        }
        return found;
    }

    /** Runs {@code script} in the page of the map, as a callback of the page runs. */
    private void executeInPage(String script) {
        assertTrue("the page runs " + script, ui(() -> map.surface().browser().execute(script)));
    }

    /**
     * The value of {@code script} in the page of the map: {@code evaluate} only
     * from the test thread, through {@code syncExec}, never inside a callback
     * of the page.
     */
    private Object evaluateInPage(String script) {
        return UIThreadRunnable.syncExec((Result<Object>) () -> {
            Browser browser = map.surface().browser();
            return browser == null || browser.isDisposed() ? null : browser.evaluate(script);
        });
    }

    private static String json(List<String> values) {
        return values.stream().map(GeoMarkerBatches::json).collect(Collectors.joining(",", "[", "]"));
    }

    private static List<String> sorted(List<String> values) {
        List<String> copy = new ArrayList<>(values);
        Collections.sort(copy);
        return copy;
    }

    // ------------------------------------------------------------------
    // helpers: the time chart

    /** A row of the first ones of the listing whose item has time stamps outside {@code [from, to]}. */
    private record RowOutside(int row, long[] range, long from, long to) {
    }

    /**
     * The first row of the 50 first rows of the listing whose item has every
     * time stamp before {@code from} or after {@code to}, with that range,
     * preferring an item with real dates (after the first 30 days of the
     * epoch, which hold the items without a real date); {@code null} when none
     * has.
     */
    private RowOutside rowOutside(long from, long to) {
        IPEDMultiSource source = sessions.getSession().getSource();
        ResultSet listing = search.getCurrent();
        RowOutside epoch = null;
        for (int row = 0; row < Math.min(50, listing.size()); row++) {
            IItemId item = listing.result().getItem(row);
            long[] range = TimelineAggregator.timeStampRange(source.getLeafReader(),
                    new int[] { source.getLuceneId(item) });
            if (range != null && (range[1] < from || range[0] > to)) {
                if (range[0] > 30 * DAY) {
                    return new RowOutside(row, range, from, to);
                }
                if (epoch == null) {
                    epoch = new RowOutside(row, range, from, to);
                }
            }
        }
        return epoch;
    }

    /** The items the table lists with a stamp in the bars drawn from {@code periodStart} to one day later. */
    private Set<ItemId> itemsOfTheDay(long periodStart) {
        TimelineState state = ui(() -> timeline.chart().state());
        long[] visible = ui(state::getVisibleRange);
        Set<String> hidden = ui(state::getHiddenEvents);
        PeriodMath math = ui(state::periodMath);
        long dayLater = java.time.Instant.ofEpochMilli(periodStart).atZone(ui(state::getZone)).plusDays(1).toInstant()
                .toEpochMilli();
        ResultSet listing = search.getCurrent();
        IPEDMultiSource source = sessions.getSession().getSource();
        Request request = ui(() -> Request.of(state));
        BitSet docs = timeline.chart().aggregator().items(
                new Base(new SourceSnapshot(sessions.getSession(), source), listing.result()), request,
                (p, e) -> p >= periodStart && p <= dayLater && !hidden.contains(e) && p <= visible[1]
                        && math.lastMillisecond(p) >= visible[0],
                null);
        Set<ItemId> items = new LinkedHashSet<>();
        for (int i = 0; i < listing.size(); i++) {
            IItemId item = listing.result().getItem(i);
            if (docs.get(source.getLuceneId(item))) {
                items.add(new ItemId(item.getSourceId(), item.getId()));
            }
        }
        return items;
    }

    /**
     * The tallest bar drawn in the week around the last period of 200 to
     * 5,000 items after the epoch (else around the busiest one), with that
     * week shown, as {@code TimelinePartTest.j_} takes it: the bars are scaled
     * to the highest stack of the whole chart, so the bar of a quieter day may
     * be too short to click.
     */
    private Bar barAroundADay(TimelineCanvas canvas) {
        Long found = ui(() -> {
            Counts counts = canvas.counts();
            for (int p = counts.periodCount() - 1; p >= 0; p--) {
                int total = 0;
                for (int e = 0; e < counts.events().size(); e++) {
                    total += counts.count(p, e);
                }
                if (total >= 200 && total <= 5_000 && counts.periodStart(p) > 30 * DAY) {
                    return counts.periodStart(p);
                }
            }
            return null;
        });
        long day = found != null ? found : busiestDay();
        showRange(day - 3 * DAY, day + 4 * DAY);
        return ui(() -> {
            canvas.render();
            return canvas.bars().stream().filter(b -> b.bounds().height > 0)
                    .max(java.util.Comparator.comparingInt(b -> b.bounds().height)).orElse(null);
        });
    }

    /** The start of the period of the most items after the epoch. */
    private long busiestDay() {
        return ui(() -> {
            Counts counts = timeline.canvas().counts();
            long best = counts.periodStart(0);
            int most = -1;
            for (int p = 0; p < counts.periodCount(); p++) {
                int total = 0;
                for (int e = 0; e < counts.events().size(); e++) {
                    total += counts.count(p, e);
                }
                if (total > most && counts.periodStart(p) > 30 * DAY) {
                    most = total;
                    best = counts.periodStart(p);
                }
            }
            return best;
        });
    }

    /** Shows {@code [from, to]} on the chart and lays it out. */
    private void showRange(long from, long to) {
        ui(() -> {
            timeline.chart().state().setVisibleRange(from, to);
            timeline.canvas().invalidate();
            timeline.canvas().render();
            return null;
        });
    }

    /** Waits until no count runs and the chart shows counts of the session. */
    private void settleChart() {
        waitFor("the time chart counts the listing", () -> ui(() -> {
            TimelineCanvas canvas = timeline.canvas();
            Counts counts = canvas.counts();
            return canvas.isVisible() && counts != null && !canvas.isLoading() && !timeline.isDirty()
                    && counts.basis().session() == sessions.getSession();
        }));
    }

    private static void clickAt(TimelineCanvas canvas, int x, int y) {
        ui(() -> {
            canvas.notifyListeners(SWT.MouseDown, mouse(x, y));
            canvas.notifyListeners(SWT.MouseUp, mouse(x, y));
            return null;
        });
    }

    private static Event mouse(int x, int y) {
        Event event = new Event();
        event.button = 1;
        event.x = x;
        event.y = y;
        return event;
    }

    private Menu lastMenu() {
        waitFor("no menu of the chart opened", () -> !opened.isEmpty());
        return opened.get(opened.size() - 1);
    }

    /** Clicks the item of {@code key} through SWTBot (its action runs before the click returns). */
    private static void clickItem(Menu menu, String key) {
        MenuItem item = ui(() -> {
            for (MenuItem candidate : menu.getItems()) {
                if (key.equals(candidate.getData(TimelineMenus.KEY))) {
                    return candidate;
                }
            }
            throw new AssertionError("no item " + key + " in the menu of the chart");
        });
        new SWTBotMenu(item).click();
    }

    // ------------------------------------------------------------------
    // helpers: the results table and the shared selection

    /** The rows of the listing of {@code items}, in the order of the table. */
    private List<Integer> rowsOf(Set<ItemId> items) {
        ResultSet listing = search.getCurrent();
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < listing.size() && rows.size() < items.size(); i++) {
            IItemId item = listing.result().getItem(i);
            if (items.contains(new ItemId(item.getSourceId(), item.getId()))) {
                rows.add(i);
            }
        }
        return rows;
    }

    /** Waits until the rows selected in the results table are {@code rows} (one read of the indices). */
    private void waitForRows(SWTBotTable table, List<Integer> rows, String what) {
        Set<Integer> expected = new TreeSet<>(rows);
        bot.waitUntil(new DefaultCondition() {
            private Set<Integer> seen;

            @Override
            public boolean test() {
                seen = ui(() -> asSet(table.widget.getSelectionIndices()));
                return seen.equals(expected);
            }

            @Override
            public String getFailureMessage() {
                return what + ": selected rows " + seen + ", expected " + expected;
            }
        }, SYNC_TIMEOUT_MS);
    }

    private static Set<Integer> asSet(int[] indices) {
        Set<Integer> set = new TreeSet<>();
        for (int index : indices) {
            set.add(index);
        }
        return set;
    }

    private SelectionContext sharedSelection() {
        return (SelectionContext) application().getContext().get(UiEventTopics.SELECTION_KEY);
    }

    /** An empty selection of the results table, so a highlight of the chart starts from nothing. */
    private void clearSharedSelection() {
        ui(() -> {
            application().getContext().set(UiEventTopics.SELECTION_KEY,
                    new SelectionContext(null, List.of(), "iped.rcp.views.part.results"));
            return null;
        });
    }

    /**
     * Reloads the source as the commit monitor of a near-live session does
     * (FR-029) and waits until the results table lists the refresh. The
     * bookmark files of the open cases are recorded first and put back after
     * the test ({@link CaseBookmarkFiles}): the reload flushes the bookmarks,
     * which rewrites {@code iped/bookmarks.iped} of the case copy (task T201).
     */
    private void refreshNearLive(SWTBotTable table) throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        ResultSet listed = search.getCurrent();
        assertTrue("the near-live reload must swap the source", ((CaseSessionService) sessions).reloadSources());
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = search.getCurrent();
                return current != null && current != listed && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation();
            }

            @Override
            public String getFailureMessage() {
                return "the near-live refresh did not reach the table";
            }
        }, SEARCH_TIMEOUT_MS);
        assertEquals("the reload refreshes the same listing", ResultSet.Relation.REFRESHED,
                search.getCurrent().relationTo(listed));
    }

    // ------------------------------------------------------------------
    // helpers: the workbench

    /**
     * UI thread: the graph parts of the live application model — the parts of
     * its windows (in and out of the perspectives), of its snippets (the
     * default arrangement of T153) and its part descriptors — by id or by the
     * class of their contribution.
     */
    private static List<String> graphElements(Shell main) {
        MWindow window = (MWindow) main.getData("modelElement");
        MApplication application = window.getContext().get(MApplication.class);
        EModelService models = window.getContext().get(EModelService.class);
        List<String> found = new ArrayList<>();
        for (MPart part : models.findElements(application, null, MPart.class, null)) {
            if (isGraph(part.getElementId(), part.getContributionURI())) {
                found.add("part " + part.getElementId() + " (" + part.getContributionURI() + ") in the windows");
            }
        }
        for (MUIElement snippet : application.getSnippets()) {
            for (MPart part : models.findElements(snippet, null, MPart.class, null)) {
                if (isGraph(part.getElementId(), part.getContributionURI())) {
                    found.add("part " + part.getElementId() + " in the snippet " + snippet.getElementId());
                }
            }
        }
        for (MPartDescriptor descriptor : application.getDescriptors()) {
            if (isGraph(descriptor.getElementId(), descriptor.getContributionURI())) {
                found.add("part descriptor " + descriptor.getElementId());
            }
        }
        return found;
    }

    private static boolean isGraph(String elementId, String contributionURI) {
        return GRAPH_PART_ID.equals(elementId)
                || (contributionURI != null && contributionURI.endsWith("/" + GRAPH_PART_CLASS));
    }

    /** UI thread: the texts of the tab items of every {@link CTabFolder} under {@code parent}. */
    private static List<String> tabTexts(Composite parent) {
        List<String> texts = new ArrayList<>();
        for (Control child : parent.getChildren()) {
            if (child instanceof CTabFolder folder) {
                for (CTabItem item : folder.getItems()) {
                    texts.add(item.getText());
                }
            }
            if (child instanceof Composite composite) {
                texts.addAll(tabTexts(composite));
            }
        }
        return texts;
    }

    /**
     * UI thread: whether a composite under {@code control} is
     * {@code SWT.EMBEDDED} (the AWT frame of the bridge). {@code SWT.EMBEDDED}
     * shares its bit with {@code SWT.CENTER}, the alignment of a button, so
     * only composites count; the {@code Browser} of Edge is an embedded
     * composite too and is left aside when {@code browserAllowed}.
     */
    private static boolean embeddedUnder(Control control, boolean browserAllowed) {
        if (control == null || control.isDisposed() || (browserAllowed && control instanceof Browser)) {
            return false;
        }
        if (control instanceof Composite composite) {
            if ((composite.getStyle() & SWT.EMBEDDED) != 0) {
                return true;
            }
            for (Control child : composite.getChildren()) {
                if (embeddedUnder(child, browserAllowed)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** UI thread: whether {@code control} is {@code ancestor} or one of its descendants. */
    private static boolean isUnder(Control control, Composite ancestor) {
        for (Control c = control; c != null; c = c.getParent()) {
            if (c == ancestor) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every file and folder of {@code <case>/iped/neo4j} of each case, by
     * path: folders as such, files with size and modification time (a Neo4j
     * start rewrites its lock, logs and store files).
     */
    private static Map<String, String> neo4jStores(List<Path> cases) throws IOException {
        Map<String, String> entries = new TreeMap<>();
        for (Path caseDir : cases) {
            Path store = caseDir.resolve("iped").resolve(NEO4J_HOME);
            if (!Files.isDirectory(store)) {
                entries.put(store.toString(), "absent");
                continue;
            }
            try (Stream<Path> paths = Files.walk(store)) {
                for (Path path : (Iterable<Path>) paths::iterator) {
                    BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                    entries.put(path.toString(), attributes.isDirectory() ? "dir"
                            : attributes.size() + " " + attributes.lastModifiedTime().toMillis());
                }
            }
        }
        return entries;
    }

    private MapPart mapPart() {
        waitFor("the map part is created", () -> ui(() -> {
            MPart found = partService().findPart(MapPart.PART_ID);
            return found != null && found.getObject() instanceof MapPart;
        }));
        return ui(() -> (MapPart) partService().findPart(MapPart.PART_ID).getObject());
    }

    private TimelinePart timelinePart() {
        ui(() -> {
            partService().showPart(TIMELINE_PART_ID, PartState.ACTIVATE);
            return null;
        });
        waitFor("the timeline part is created", () -> ui(() -> {
            MPart found = partService().findPart(TIMELINE_PART_ID);
            return found != null && found.getObject() instanceof TimelinePart;
        }));
        return ui(() -> (TimelinePart) partService().findPart(TIMELINE_PART_ID).getObject());
    }

    private EPartService partService() {
        return window().getContext().get(EPartService.class);
    }

    private MApplication application() {
        return window().getContext().get(MApplication.class);
    }

    private MWindow window() {
        Shell main = MainWindow.shell();
        return ui(() -> (MWindow) main.getData("modelElement"));
    }

    /** The live threads of the AWT and JavaFX toolkits, by name. */
    private static Set<String> toolkitThreads() {
        Set<String> names = new TreeSet<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.isAlive() && TOOLKIT_THREADS.stream().anyMatch(thread.getName()::startsWith)) {
                names.add(thread.getName());
            }
        }
        return names;
    }

    private void waitFor(String failure, BooleanSupplier condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failure;
            }
        }, SEARCH_TIMEOUT_MS);
    }

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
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

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
