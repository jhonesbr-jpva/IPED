package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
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

import com.sun.net.httpserver.HttpServer;

import iped.data.IItemId;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.app.theme.ThemeManager;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.geo.GeoIndex;
import iped.rcp.core.geo.GeoIndex.GeoItem;
import iped.rcp.core.geo.GeoIndex.Location;
import iped.rcp.core.geo.GeoLeadInfo;
import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.KmlExporter;
import iped.rcp.core.geo.MapTileSettings;
import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.specialized.map.KmlExportAction;
import iped.rcp.specialized.map.MapTileServer;
import iped.rcp.specialized.parts.MapPart;
import iped.rcp.views.ResultsTablePart;

/**
 * SWTBot flow of the SWT map (task T137 2/2; inventories MP-01, MP-03,
 * MP-05..MP-13; FR-012/FR-031; user decision DS-06 of 2026-12-08), on the
 * copy of the case ({@code -Dcase.dir}). The copy has no geo-referenced item,
 * so after the first leg the test gives items of the listing locations of
 * their own ({@link MapPart#installIndexForTest}: synthetic batches through the
 * page, as the task line foresees), one of them with three locations (defect
 * D-1). The page is read with {@code evaluate} from the test thread, never in
 * a callback; the callbacks of the page are run with {@code execute} of
 * {@code window.app.*}, as a click on a marker runs them.
 *
 * <ul>
 * <li>{@code a_}: the page loads in the {@code Browser} without JavaFX, with the
 * embedded Leaflet 1.9.4, nothing of {@code unpkg.com} nor of Google, the
 * policy in a {@code <meta>}, and, for the copy without geo-referenced items,
 * the count 0 and the band "No item with GPS data" (MP-03, MP-05, MP-07);</li>
 * <li>{@code b_}: an item of three locations gives three markers with ids of
 * their own and a tour without gaps, before and after a new display (D-1);</li>
 * <li>{@code c_}: the highlight is the whole selection of the table: moving it
 * from one row to another highlights only the new one, adding keeps both
 * (D-2, MP-08);</li>
 * <li>{@code d_}: a click on a marker, with Shift and with Ctrl, and a selection
 * by area select in the table as the Swing map (MP-01, MP-08);</li>
 * <li>{@code e_}: the marking follows the bookmarks and the page in both
 * directions, on every marker of an item (MP-09, D-1);</li>
 * <li>{@code f_}: "Export KML" of the toolbar writes the KML of the core, in
 * UTF-8 (MP-11, D-8);</li>
 * <li>{@code g_}: a malicious fixture — marker name, order label and feature
 * with {@code <img onerror>} and {@code </script><script>} — runs no code
 * (D-7, DV-23);</li>
 * <li>{@code h_}: the dark theme of the workbench darkens the page, the light
 * one takes it back, and a source of satellite imagery keeps its colors
 * (DS-06(c), DV-90);</li>
 * <li>{@code i_}: the order label is the sort of the table at the first display
 * and after a sort (D-5);</li>
 * <li>{@code j_}: a lead item without a feature takes the feature of the
 * previous one away (D-9);</li>
 * <li>{@code k_}: the tiles come through the tile delivery of the map, fetched
 * by Java with the {@code User-Agent} of IPED (never by the browser process,
 * which has no network), and a new source replaces the old one (MP-12, the
 * network exception of option (c));</li>
 * <li>{@code l_}: without the tile server the page works, without tiles
 * (MP-12);</li>
 * <li>{@code m_}: a source of Google mounts a new page with the Maps JavaScript
 * API and GoogleMutant; with the network the API loads, its hosts being in the
 * bypass list of the dead proxy (task T137 (b), user decision of 2026-12-16),
 * and without it the page reports the API that did not load (a WARN of the
 * part, once per page, also for a script of the API the policy refuses); a new
 * key mounts it again, another type of the same key does not, and a template
 * source takes them away (DS-06(b), D-4). Opt-in ({@value #NETWORK_PROP}): the
 * page asks the hosts of Google, the only leg of this module that reaches a
 * host outside this machine;</li>
 * <li>{@code n_}: a near-live reload builds the index of the new source, and a
 * case switch mounts a new page for the new session (MP-13);</li>
 * <li>{@code o_}: in the timeline view of the table, a selection by area of
 * {@value #MANY_ITEMS} items highlights in the table every row of each of them,
 * with the UI thread held at most 1 s (task T263, MP-08 and TB-08; the probe of
 * T168, {@link UiThreadHold}).</li>
 * </ul>
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class MapPartTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MapPartTest.class);

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    private static final String FX_THREAD = "JavaFX Application Thread";
    private static final long TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;

    /** The system property that runs the leg that reaches a host outside this machine ({@code true}). */
    private static final String NETWORK_PROP = "iped.rcp.tests.network";

    /** Items of the selection by area of {@code o_} (task T263). */
    private static final int MANY_ITEMS = 10_000;

    /** Longest the UI thread may be held while the table highlights a selection of the map (the Aceite of T263). */
    private static final long MAX_HOLD_MS = 1_000;

    private final SWTBot bot = MainWindow.bot();
    private final List<HttpServer> tileServers = new ArrayList<>();
    private MWindow window;
    private MapPart part;
    private ICaseSessionManager sessions;
    private SearchService search;
    private BookmarkService bookmarks;
    private CaseBookmarkFiles files;
    private TileSource sourceBefore;
    private boolean synthetic;

    @Before
    public void showTheMap() {
        assumeTrue("set -Dcase.dir=<copy of the case> to run the map flow",
                System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP) != null);
        sessions = service(ICaseSessionManager.class);
        search = service(SearchService.class);
        bookmarks = service(BookmarkService.class);
        assertNotNull(sessions);
        assertNotNull(search);
        assertNotNull(bookmarks);
        assumeTrue("no case is open", sessions.getSession() != null);
        Shell main = MainWindow.shell();
        window = ui(() -> (MWindow) main.getData("modelElement"));
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        showPart();
        sourceBefore = ui(part::source);
        waitFor("the map page loads", () -> ui(() -> part.bridge() != null && part.bridge().isReady()));
        waitIdle();
    }

    /** Every step runs, whatever happened to the ones before it: the bookmark files are always put back. */
    @After
    public void putBack() {
        TearDown tearDown = new TearDown();
        tearDown.step(() -> System.clearProperty(KmlExportAction.FILE_PROP));
        tearDown.step(() -> {
            if (part != null && (synthetic || sourceBefore != ui(part::source))) {
                // one new page with the source and the index of the case
                ui(() -> {
                    part.restoreForTest(sourceBefore);
                    return null;
                });
                synthetic = false;
            }
        });
        tearDown.step(() -> {
            if (files != null) {
                files.restore();
            }
        });
        tearDown.step(() -> tileServers.forEach(server -> server.stop(0)));
        try {
            bot.cTabItem(RESULTS_TAB).activate();
        } catch (RuntimeException e) {
            // the workbench is in a bad state: the test failed elsewhere
        }
        tearDown.end();
    }

    // ------------------------------------------------------------------
    // a_

    @Test
    public void a_thePageLoadsWithoutJavaFxCdnNorGoogle() throws Exception {
        Composite host = (Composite) MainWindow.control(MapPart.HOST_WIDGET_ID);
        assertNotNull("the host of the map keeps its widget id", host);
        assertFalse("the map is no longer a bridged part", ui(() -> part.surface().isDegraded()));
        assertNull("the map starts no JavaFX (it was the last JavaFX user of the UI)", fxThread());
        assertEquals("1.9.4", eval("return L.version;"));
        assertEquals(Boolean.FALSE, eval("return document.documentElement.outerHTML.indexOf('unpkg.com') >= 0;"));
        assertEquals("undefined", eval("return typeof google;"));
        assertEquals(Boolean.FALSE, eval("return !!(L.gridLayer && L.gridLayer.googleMutant);"));
        String policy = (String) eval("var m=document.querySelector('meta[http-equiv=\"Content-Security-Policy\"]');"
                + "return m ? m.getAttribute('content') : null;");
        assertNotNull("the policy of the page", policy);
        assertFalse("no host of Google outside the Google mode: " + policy, policy.contains("google"));
        assertEquals("the theme sheet is MarkerCluster.css (styleSheets[2] of applyDarkTheme)", Boolean.TRUE,
                eval("var r=document.styleSheets[2].cssRules;for(var i=0;i<r.length;i++){"
                        + "if(r[i].selectorText&&r[i].selectorText.indexOf('leaflet-cluster-anim')>=0){return true;}}return false;"));
        // the copy of the case has no geo-referenced item (0 on 2026-12-15): count 0 and the band
        assumeTrue("the copy has geo-referenced items", ui(() -> part.index() != null && part.index().size() == 0));
        waitFor("the count of the mapped items", () -> "0".equals(eval("return document.getElementById('resultsinfo').textContent;")));
        Label band = (Label) MainWindow.control(MapPart.BAND_TEXT_ID);
        assertEquals(Messages.getString(GeoMarkerBatches.GEO_BUNDLE, "KMLResult.NoGPSItem"), ui(band::getText));
        assertTrue("the band shows", ui(() -> band.getParent().isVisible()));
    }

    // ------------------------------------------------------------------
    // b_

    @Test
    public void b_anItemOfThreeLocationsHasThreeMarkersBeforeAndAfterANewDisplay() throws Exception {
        List<GeoItem> items = installSynthetic();
        int markers = items.stream().mapToInt(item -> item.locations().size()).sum();
        assertEquals("the plotted items, in the order of the table", items, ui(part::plotted));
        assertMarkers(items, markers);

        // a new display of the same result (a refresh): the markers stay, with their ids and the tour
        long plots = ui(part::plots);
        search.refresh();
        waitPlot(plots);
        assertMarkers(items, markers);
    }

    // ------------------------------------------------------------------
    // c_

    @Test
    public void c_theHighlightIsTheWholeSelectionOfTheTable() throws Exception {
        List<GeoItem> items = installSynthetic();
        GeoItem first = items.get(0);
        GeoItem multi = items.get(1);
        GeoItem last = items.get(3);
        selectFromTable(List.of(first.itemId()), first.itemId());
        waitFor("the first item is highlighted", () -> highlighted(items).equals(pageIds(first)));
        selectFromTable(List.of(last.itemId()), last.itemId());
        waitFor("only the last item is highlighted (D-2)", () -> highlighted(items).equals(pageIds(last)));
        selectFromTable(List.of(last.itemId(), multi.itemId()), multi.itemId());
        List<String> both = new ArrayList<>(pageIds(multi));
        both.addAll(pageIds(last));
        Collections.sort(both);
        waitFor("both items are highlighted, every marker of the one of three locations", () -> {
            List<String> now = highlighted(items);
            Collections.sort(now);
            return now.equals(both);
        });
        // a selection without geo-referenced items keeps the highlight (MP-08)
        ItemId plain = plainItem(items);
        selectFromTable(List.of(plain), plain);
        waitIdle();
        List<String> kept = highlighted(items);
        Collections.sort(kept);
        assertEquals(both, kept);
    }

    // ------------------------------------------------------------------
    // d_

    @Test
    public void d_clicksAndAreasOfTheMapSelectInTheTable() throws Exception {
        List<GeoItem> items = installSynthetic();
        GeoItem a = items.get(0);
        GeoItem b = items.get(1);
        GeoItem c = items.get(2);
        selectFromTable(List.of(), null);
        click(a.pageIds().get(0), "");
        waitSelection(List.of(a.itemId()), a.itemId());
        click(b.pageIds().get(2), "|shift");
        waitSelection(List.of(a.itemId(), b.itemId()), b.itemId());
        click(a.pageIds().get(0), "|shift");
        waitSelection(List.of(b.itemId()), b.itemId());
        // Ctrl marks, it does not select
        SelectionContext before = ui(part::lastSelection);
        click(c.pageIds().get(0), "|ctrl");
        waitIdle();
        assertEquals(before, ui(part::lastSelection));
        // a click on a selected item clears the selection (the legacy exclusive click)
        click(b.pageIds().get(1), "");
        waitSelection(List.of(), null);
        // an area adds its items in the order of the table
        selectFromTable(List.of(c.itemId()), c.itemId());
        execute("window.app.selectMarkerBF(" + json(List.of(b.pageIds().get(0), a.pageIds().get(0), b.pageIds().get(2))) + ");");
        waitSelection(List.of(c.itemId(), a.itemId(), b.itemId()), b.itemId());
        // the results table follows the selections of the map (origin iped.rcp.specialized.map)
        waitFor("the results table selects the items of the map", () -> ui(() -> {
            SelectionContext shared = (SelectionContext) application().getContext().get(UiEventTopics.SELECTION_KEY);
            return shared != null && MapPart.ORIGIN.equals(shared.originPartId()) && shared.selectedItems().size() == 3;
        }));
    }

    // ------------------------------------------------------------------
    // e_

    @Test
    public void e_theMarkingFollowsBothWays() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        List<GeoItem> items = installSynthetic();
        GeoItem multi = items.get(1);
        GeoItem single = items.get(2);
        boolean multiBefore = bookmarks.isChecked(multi.itemId());
        boolean singleBefore = bookmarks.isChecked(single.itemId());
        try {
            ui(() -> {
                bookmarks.setChecked(multi.itemId(), !multiBefore);
                return null;
            });
            waitFor("every marker of the item follows the bookmarks", () -> checked(multi).stream()
                    .allMatch(value -> value.equals(Boolean.toString(!multiBefore))));
            // the page marks one marker: the item and its other markers follow
            execute("window.app.checkMarkerBF(" + json(multi.pageIds().get(1)) + "," + multiBefore + ");");
            waitFor("the bookmarks follow the page", () -> bookmarks.isChecked(multi.itemId()) == multiBefore);
            waitFor("every marker follows the page", () -> checked(multi).stream()
                    .allMatch(value -> value.equals(Boolean.toString(multiBefore))));
            execute("window.app.checkMarkerBF(" + json(single.pageIds().get(0)) + "," + !singleBefore + ");");
            waitFor("the single item is checked", () -> bookmarks.isChecked(single.itemId()) == !singleBefore);
        } finally {
            ui(() -> {
                bookmarks.setChecked(multi.itemId(), multiBefore);
                bookmarks.setChecked(single.itemId(), singleBefore);
                return null;
            });
            waitIdle();
        }
    }

    // ------------------------------------------------------------------
    // f_

    @Test
    public void f_exportKmlOfTheToolbarWritesTheKmlOfTheCoreInUtf8() throws Exception {
        List<GeoItem> items = installSynthetic();
        Path kml = Files.createTempFile("iped-map-", ".kml");
        try {
            System.setProperty(KmlExportAction.FILE_PROP, kml.toString());
            int before = ui(part::kmlExports);
            execute("exportarKml();");
            waitFor("the KML is written", () -> ui(part::kmlExports) > before);
            String written = Files.readString(kml, StandardCharsets.UTF_8);
            ResultSet result = search.getCurrent();
            GeoIndex index = ui(part::index);
            List<Integer> selected = selectedRows();
            String expected = KmlExporter.kml(index.source(), index, result.result(),
                    KmlExporter.exportedColumns(ui(() -> iped.rcp.views.ResultMenu.visibleFields(sessions))),
                    result.sortField(), result.sortAscending(), selected::contains,
                    item -> bookmarks.isChecked(new ItemId(item.getSourceId(), item.getId())), () -> false);
            assertEquals("the KML of the core (golden of the legacy worker in GeoPlottedSetParityTest)", expected, written);
            assertTrue(written.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?><kml"));
            assertTrue(written.contains("<gx:Tour>  <name>" + GeoMarkerBatches.tourOrderLabel(result.sortField(),
                    result.sortAscending()) + "</name>"));
        } finally {
            System.clearProperty(KmlExportAction.FILE_PROP);
            Files.deleteIfExists(kml);
        }
    }

    // ------------------------------------------------------------------
    // g_

    @Test
    public void g_aMaliciousFixtureRunsNoCode() throws Exception {
        String payload = "<img src=x onerror=\"__ipedBait('name')\">";
        List<GeoItem> items = installSynthetic(payload);
        List<String> baits = new CopyOnWriteArrayList<>();
        List<String> notes = new CopyOnWriteArrayList<>();
        Browser browser = ui(() -> part.surface().browser());
        BrowserFunction bait = ui(() -> new BrowserFunction(browser, "__ipedBait") {
            @Override
            public Object function(Object[] arguments) {
                baits.add(arguments.length > 0 ? String.valueOf(arguments[0]) : "");
                return null;
            }
        });
        ui(() -> {
            part.bridge().setNoteProbe(notes::add);
            return null;
        });
        try {
            GeoItem first = items.get(0);
            // the popup of a marker whose name is the payload
            execute("track.markers[" + json(first.pageIds().get(0)) + "].openPopup();");
            String label = "<img src=x onerror=\"__ipedBait('label')\"></script><script>__ipedBait('label2')</script>";
            ui(() -> {
                part.bridge().sendAll(GeoMarkerBatches.showCommands(items, item -> false, label));
                part.bridge().send(new GeoLeadInfo(first.itemId(), first.pageIds().get(0), List.of(),
                        GeoLeadInfo.featureJson("</script><script>__ipedBait('feature')</script>")).command());
                part.bridge().send(new GeoLeadInfo(first.itemId(), first.pageIds().get(0), List.of(),
                        GeoLeadInfo.featureJson("<img src=x onerror=__ipedBait('feature2')>")).command());
                return null;
            });
            waitIdle();
            Thread.sleep(1500);
            waitFor("the label is shown as text", () -> label.equals(eval("return document.getElementById('ordem_descr').textContent;")));
            // the popup of the marker named by the payload (a marker in a cluster opens none): its name
            // encoded, so the parsed popup (an inert document) has the payload as text and no element of it
            assertEquals(Boolean.TRUE, eval("var c=track.markers[" + json(first.pageIds().get(0)) + "].getPopup().getContent();"
                    + "var d=new DOMParser().parseFromString(c,'text/html');var h=d.querySelector('h2');"
                    + "return c.indexOf('&lt;img')>=0 && !!h && h.querySelectorAll('img').length===0"
                    + " && h.textContent.indexOf('__ipedBait')>=0;"));
            assertEquals("no code of the fixture ran", List.of(), baits);
            assertTrue("no alert of the fixture: " + notes, notes.stream().noneMatch(note -> note.contains("ipedBait")));
            assertEquals(0L, ((Number) eval("return document.querySelectorAll('#ordem_descr img, .leaflet-popup-content img').length;")).longValue());
        } finally {
            ui(() -> {
                part.bridge().setNoteProbe(null);
                bait.dispose();
                return null;
            });
        }
    }

    // ------------------------------------------------------------------
    // h_

    @Test
    public void h_theDarkThemeDarkensThePageAndSatelliteImageryKeepsItsColors() throws Exception {
        IThemeEngine engine = ui(() -> window.getContext().get(IThemeEngine.class));
        assumeTrue("no theme engine in the workbench under test", engine != null);
        ITheme before = ui(engine::getActiveTheme);
        assumeTrue("no active theme to put back", before != null);
        HttpServer tiles = tileServer(new CopyOnWriteArrayList<>());
        String imagery = "http://127.0.0.1:" + tiles.getAddress().getPort() + "/World_Imagery/{z}/{y}/{x}";
        try {
            ui(() -> {
                engine.setTheme(ThemeManager.DARK_THEME_ID, false);
                return null;
            });
            waitFor("the page takes the dark theme", () -> invertRule() && "black".equals(
                    eval("return document.body.style.background.split(' ')[0] || document.body.style.backgroundColor;")));
            ui(() -> {
                part.applySource(new TileSource(imagery));
                return null;
            });
            waitFor("satellite imagery keeps its colors in the dark theme", () -> !invertRule()
                    && "black".equals(eval("return document.body.style.background.split(' ')[0] || document.body.style.backgroundColor;"))
                    && "white".equals(eval("return document.getElementById('barra_content').style.color;")));
        } finally {
            ui(() -> {
                engine.setTheme(before, false);
                return null;
            });
        }
        waitFor("the light theme takes the dark one away", () -> !invertRule()
                && "black".equals(eval("return document.getElementById('barra_content').style.color;")));
    }

    // ------------------------------------------------------------------
    // i_

    @Test
    public void i_theOrderLabelIsTheSortOfTheTableAtOnce() throws Exception {
        installSynthetic();
        ResultSet result = search.getCurrent();
        String first = GeoMarkerBatches.tourOrderLabel(result.sortField(), result.sortAscending());
        waitFor("the label of the first display (D-5)", () -> first.equals(orderLabel()));
        long plots = ui(part::plots);
        search.sortBy(iped.properties.BasicProps.NAME, false);
        waitPlot(plots);
        ResultSet sorted = search.getCurrent();
        String label = GeoMarkerBatches.tourOrderLabel(sorted.sortField(), sorted.sortAscending());
        assertTrue("a descending sort: " + label, label.endsWith(GeoMarkerBatches.DESCENDING_SUFFIX));
        waitFor("the label follows the sort", () -> label.equals(orderLabel()));
    }

    // ------------------------------------------------------------------
    // j_

    @Test
    public void j_aLeadWithoutFeatureTakesTheFeatureOfThePreviousOneAway() throws Exception {
        List<GeoItem> items = installSynthetic();
        GeoItem first = items.get(0);
        ui(() -> {
            part.bridge().send(new GeoLeadInfo(first.itemId(), first.pageIds().get(0), List.of(),
                    GeoLeadInfo.featureJson("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-47.9,-15.8]},"
                            + "\"properties\":{}}")).command());
            return null;
        });
        waitFor("the feature of the first lead is drawn", () -> featureLayers() == 1);
        GeoItem other = items.get(3);
        selectFromTable(List.of(other.itemId()), other.itemId());
        waitFor("a lead without a feature takes it away (D-9)", () -> featureLayers() == 0);
    }

    // ------------------------------------------------------------------
    // k_

    @Test
    public void k_theTilesComeThroughTheDeliveryFetchedByJava() throws Exception {
        installSynthetic();
        List<Map<String, List<String>>> requests = new CopyOnWriteArrayList<>();
        HttpServer tiles = tileServer(requests);
        int port = tiles.getAddress().getPort();
        long served = MapTileServer.get().served();
        ui(() -> {
            part.applySource(new TileSource("http://127.0.0.1:" + port + "/one/{z}/{x}/{y}.png"));
            return null;
        });
        waitFor("the page shows tiles of the source", () -> tilesLoaded() > 0 && requests.size() > 0);
        assertTrue(MapTileServer.get().served() > served);
        for (Map<String, List<String>> headers : requests) {
            assertEquals("fetched by Java, never by the browser process: " + headers,
                    List.of(MapTileServer.USER_AGENT), headers.get("User-agent"));
            assertTrue(headers.get("X-path").get(0).startsWith("/one/"));
        }
        assertEquals(new TileSource("http://127.0.0.1:" + port + "/one/{z}/{x}/{y}.png"),
                MapTileServer.get().sourceOf(ui(part::tileStamp)));
        String src = (String) eval("var t=document.querySelector('img.leaflet-tile-loaded');return t?t.src:null;");
        assertTrue("the page asks the local tile delivery: " + src, src != null && src.startsWith("http://127.0.0.1:")
                && !src.startsWith("http://127.0.0.1:" + port + "/"));

        int asked = requests.size();
        ui(() -> {
            part.applySource(new TileSource("http://127.0.0.1:" + port + "/two/{z}/{x}/{y}.png"));
            return null;
        });
        waitFor("the new source is fetched", () -> requests.stream().skip(asked)
                .anyMatch(headers -> headers.get("X-path").get(0).startsWith("/two/")));
        assertEquals("the delivery serves the new source only",
                new TileSource("http://127.0.0.1:" + port + "/two/{z}/{x}/{y}.png"),
                MapTileServer.get().sourceOf(ui(part::tileStamp)));
    }

    // ------------------------------------------------------------------
    // l_

    @Test
    public void l_withoutTheTileServerThePageWorksWithoutTiles() throws Exception {
        List<GeoItem> items = installSynthetic();
        long failed = MapTileServer.get().failed();
        ui(() -> {
            part.applySource(new TileSource("http://127.0.0.1:1/{z}/{x}/{y}.png"));
            return null;
        });
        waitFor("the tiles fail", () -> MapTileServer.get().failed() > failed);
        assertEquals(0L, ((Number) eval("return document.querySelectorAll('img.leaflet-tile-loaded').length;")).longValue());
        assertEquals("1.9.4", eval("return L.version;"));
        int markers = items.stream().mapToInt(item -> item.locations().size()).sum();
        assertEquals(Integer.toString(markers), eval("return document.getElementById('resultsinfo').textContent;"));
        assertEquals(Boolean.TRUE, eval("return !!document.getElementById('barra_content');"));
    }

    // ------------------------------------------------------------------
    // m_

    @Test
    public void m_googleSourcesMountTheApiWhichLoadsThroughTheBypassOfTheDeadProxy() throws Exception {
        assumeTrue("this leg reaches the hosts of Google Maps: set -D" + NETWORK_PROP + "=true to run it",
                Boolean.getBoolean(NETWORK_PROP));
        List<GeoItem> items = installSynthetic();
        int markers = items.stream().mapToInt(item -> item.locations().size()).sum();
        long generation = ui(() -> part.bridge().generation());
        // T137 (b): the hosts of the Maps JavaScript API are in the bypass list of the dead proxy, so the API
        // loads where this machine reaches them (the test JVM tells), and the page reports it when it does not
        boolean network = reachable("maps.googleapis.com", 443);
        LOGGER.info("T137 (b) m_: maps.googleapis.com reachable from the test JVM: {}", network);
        int failures = ui(part::mapsApiFailures);
        ui(() -> {
            part.applySource(new TileSource(MapTileSettings.googleUrl("Roadmap", "KEY-A")));
            return null;
        });
        waitPage(generation + 1, markers);
        assertEquals(Boolean.TRUE, eval("return !!document.querySelector('script#mapsapi[src*=\"key=KEY-A\"]');"));
        assertEquals("function", eval("return typeof L.gridLayer.googleMutant;"));
        String policy = (String) eval("return document.querySelector('meta[http-equiv=\"Content-Security-Policy\"]').getAttribute('content');");
        assertTrue(policy, policy.contains("https://*.googleapis.com"));
        failures = apiLoadsOrIsReported(network, failures);

        ui(() -> {
            part.applySource(new TileSource(MapTileSettings.googleUrl("Roadmap", "KEY-B")));
            return null;
        });
        waitPage(generation + 2, markers);
        assertEquals(Boolean.TRUE, eval("return !!document.querySelector('script#mapsapi[src*=\"key=KEY-B\"]');"));
        failures = apiLoadsOrIsReported(network, failures);
        // a script of the API that the policy of the page refuses: one report per page (none more when the API
        // of the page did not load already)
        execute("var s = document.createElement('script'); s.id = 'mapsapi'; s.src = 'http://127.0.0.1:1/t137b.js';"
                + " document.head.appendChild(s);");
        if (network) {
            int before = failures;
            waitFor("the page reports the script of the API that did not load", () -> ui(part::mapsApiFailures) == before + 1);
            failures++;
        }
        execute("var s = document.createElement('script'); s.id = 'mapsapi'; s.src = 'http://127.0.0.1:1/t137b-2.js';"
                + " document.head.appendChild(s);");
        Thread.sleep(1500);
        waitIdle();
        assertEquals("one report per page", failures, (int) ui(part::mapsApiFailures));

        ui(() -> {
            part.applySource(new TileSource(MapTileSettings.googleUrl("Hybrid", "KEY-B")));
            return null;
        });
        waitIdle();
        assertEquals("another type of the same key keeps the page", generation + 2,
                (long) ui(() -> part.bridge().generation()));

        ui(() -> {
            part.applySource(new TileSource("http://127.0.0.1:1/{z}/{x}/{y}.png"));
            return null;
        });
        waitPage(generation + 3, markers);
        assertEquals("undefined", eval("return typeof (L.gridLayer.googleMutant);"));
        assertEquals(Boolean.FALSE, eval("return !!document.querySelector('script#mapsapi');"));
    }

    // ------------------------------------------------------------------
    // n_

    @Test
    public void n_aNearLiveReloadAndACaseSwitchFollowTheSession() throws Exception {
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        installSynthetic();
        assertTrue("the near-live reload swaps the source", ((CaseSessionService) sessions).reloadSources());
        waitFor("the map reads the new source", () -> ui(() -> part.index() != null && part.index().isCurrent(sessions)
                && part.index().source() == sessions.getSession().getSource() && !part.isBusy()));
        files.restore();
        files = null;

        CaseSession previous = sessions.getSession();
        long generation = ui(() -> part.bridge().generation());
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        bot.cTabItem(RESULTS_TAB).activate();
        SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS);
        showPart();
        waitFor("a new page for the new session", () -> ui(() -> part.bridge().generation() > generation
                && part.bridge().isReady() && part.index() != null && part.index().session() == sessions.getSession()
                && sessions.getSession() != previous && !part.isBusy()));
        synthetic = false;
    }

    // ------------------------------------------------------------------
    // o_

    /**
     * Task T263 (inventories MP-08 and TB-08): in the timeline view of the
     * table, where an item has a row per time stamp and event, a selection by
     * area of {@value #MANY_ITEMS} plotted items highlights in the table every
     * row of each of them (until T263 the table stopped after as many rows as
     * the selection had items), with the UI thread held at most
     * {@value #MAX_HOLD_MS} ms from the pick until the table highlighted the
     * last row (the probe of T168).
     */
    @Test
    public void o_anAreaOfManyItemsHighlightsEveryRowOfEachInTheTimelineViewWithTheUiThreadHeldAtMostOneSecond()
            throws Exception {
        Table table = (Table) MainWindow.control(TriageFlowTest.RESULTS_TABLE_ID);
        assertNotNull("the results table has its widget id", table);
        ResultSet listed = search.getCurrent();
        search.setTimelineView(true);
        try {
            ResultSet view = waitTableListing(table, listed);
            assertTrue("the table lists the rows of its timeline view",
                    view.size() > 0 && view.result().getItem(0) instanceof TimeItemId);
            long plotStart = System.nanoTime();
            List<GeoItem> items = installMany(view, MANY_ITEMS);
            long plotMillis = (System.nanoTime() - plotStart) / 1_000_000;
            // nothing highlighted before: the area adds its items to an empty selection
            unhighlight(table);
            waitIdle();
            Set<ItemId> picked = new HashSet<>();
            List<String> pageIds = new ArrayList<>();
            for (GeoItem item : items) {
                picked.add(item.itemId());
                pageIds.addAll(item.pageIds());
            }
            int[] rows = rowsOf(view, picked);
            long start = System.nanoTime();
            UiThreadHold hold = new UiThreadHold(Display.getDefault());
            try {
                execute("window.app.selectMarkerBF(" + json(pageIds) + ");");
                waitFor("the map publishes the items of the area", () -> ui(() -> {
                    SelectionContext selection = part.lastSelection();
                    return selection != null && MapPart.ORIGIN.equals(selection.originPartId())
                            && selection.selectedItems().size() == picked.size();
                }));
                waitFor("the table highlights every row of each item of the area (" + rows.length + " rows)",
                        () -> Job.getJobManager().find(ResultsTablePart.SPECIALIZED_SELECTION_FAMILY).length == 0
                                && ui(table::getSelectionCount) == rows.length);
            } finally {
                hold.close();
            }
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertEquals("the selection of the map is the items of the area", picked,
                    new HashSet<>(ui(part::lastSelection).selectedItems()));
            int[] highlighted = ui(() -> {
                int[] indices = table.getSelectionIndices();
                Arrays.sort(indices);
                return indices;
            });
            LOGGER.info("T263 area of {} items of the map (plotted in {} ms) in the timeline view: {} rows of {},"
                    + " highlighted in {} ms; the UI thread was held for {} ms at most", picked.size(), plotMillis,
                    rows.length, view.size(), millis, hold.longestMs());
            assertTrue("the items of the area have more rows than items in the timeline view (" + rows.length
                    + " rows, " + picked.size() + " items)", rows.length > picked.size());
            assertArrayEquals("every row of each item of the area is highlighted", rows, highlighted);
            assertTrue("the UI thread was held for " + hold.longestMs() + " ms (at most " + MAX_HOLD_MS + " ms)",
                    hold.longestMs() <= MAX_HOLD_MS);
        } finally {
            unhighlight(table);
            if (search.isTimelineView()) {
                ResultSet view = search.getCurrent();
                search.setTimelineView(false);
                waitTableListing(table, view);
            }
        }
    }

    /**
     * {@code count} distinct items of {@code listing}, taken across it, each
     * with a location of its own on a grid, installed as the geo index and
     * plotted (task T263).
     */
    private List<GeoItem> installMany(ResultSet listing, int count) throws Exception {
        List<GeoItem> items = new ArrayList<>();
        Set<ItemId> seen = new HashSet<>();
        int stride = Math.max(1, listing.size() / (count * 2));
        for (int row = 0; row < listing.size() && items.size() < count; row += stride) {
            IItemId id = listing.result().getItem(row);
            if (seen.add(new ItemId(id.getSourceId(), id.getId()))) {
                int k = items.size();
                items.add(new GeoItem(id.getSourceId(), id.getId(), "geo-many-" + k,
                        List.of(new Location(-30f + (k / 100) * 0.25f, -60f + (k % 100) * 0.25f))));
            }
        }
        assertEquals("the listing has " + count + " distinct items across it", count, items.size());
        GeoIndex index = GeoIndex.of(SourceSnapshot.current(sessions), items);
        long plots = ui(part::plots);
        ui(() -> {
            part.installIndexForTest(index);
            return null;
        });
        synthetic = true;
        waitPlot(plots);
        return items;
    }

    /** The rows of {@code listing} that show one of {@code items}, ascending (several per item in the timeline view). */
    private static int[] rowsOf(ResultSet listing, Set<ItemId> items) {
        int[] rows = new int[listing.size()];
        int found = 0;
        for (int i = 0; i < listing.size(); i++) {
            IItemId item = listing.result().getItem(i);
            if (items.contains(new ItemId(item.getSourceId(), item.getId()))) {
                rows[found++] = i;
            }
        }
        return Arrays.copyOf(rows, found);
    }

    /**
     * Takes every highlight of the results table away with one selection
     * event, which shares the empty selection of the table (SWTBot's unselect
     * costs a message per row).
     */
    private static void unhighlight(Table table) {
        if (table == null) {
            return;
        }
        ui(() -> {
            if (!table.isDisposed()) {
                table.deselectAll();
                table.notifyListeners(SWT.Selection, new Event());
            }
            return null;
        });
    }

    /** The listing after {@code before}, once the results table lists it with its columns settled. */
    private ResultSet waitTableListing(Table table, ResultSet before) {
        waitFor("the listing did not change", () -> {
            ResultSet current = search.getCurrent();
            return current != null && current != before && ui(() -> table.getItemCount() == current.size()
                    && table.getData(SearchBarDriver.COLUMNS_GENERATION_KEY) instanceof Long settled
                    && settled >= current.generation());
        });
        return search.getCurrent();
    }

    // ------------------------------------------------------------------
    // helpers: the map

    /**
     * With {@code network}, the Maps JavaScript API of the page loads (task
     * T137 (b)) and no failure is reported; without it, the page reports the
     * API that did not load (one more WARN of the part). Gives the reports so
     * far.
     */
    private int apiLoadsOrIsReported(boolean network, int failures) {
        if (network) {
            waitFor("the Maps JavaScript API loads through the bypass of the dead proxy",
                    () -> Boolean.TRUE.equals(eval("return typeof google === 'object' && !!google.maps && typeof google.maps.Map === 'function';")));
            assertEquals("no report of an API that did not load", failures, (int) ui(part::mapsApiFailures));
            return failures;
        }
        waitFor("the page reports the Maps JavaScript API that did not load", () -> ui(part::mapsApiFailures) == failures + 1);
        assertEquals("undefined", eval("return typeof google;"));
        return failures + 1;
    }

    /** Whether the test JVM opens a TCP connection to {@code host}:{@code port} within 5 s (the network). */
    private static boolean reachable(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 5_000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Four listed items with locations of their own; the second has three (D-1). */
    private List<GeoItem> installSynthetic() throws Exception {
        return installSynthetic(null);
    }

    private List<GeoItem> installSynthetic(String firstName) throws Exception {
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
            items.add(new GeoItem(id.getSourceId(), id.getId(), i == 0 && firstName != null ? firstName : "geo-" + i,
                    locations));
        }
        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        GeoIndex index = GeoIndex.of(snapshot, items);
        long plots = ui(part::plots);
        ui(() -> {
            part.installIndexForTest(index);
            return null;
        });
        synthetic = true;
        waitPlot(plots);
        return items;
    }

    private void assertMarkers(List<GeoItem> items, int markers) {
        List<String> expected = new ArrayList<>();
        for (GeoItem item : items) {
            expected.addAll(item.pageIds());
        }
        String found = (String) eval("return JSON.stringify(Object.keys(track.markers).filter(function(k){return k.indexOf('marker_')===0;}).sort());");
        List<String> sorted = new ArrayList<>(expected);
        Collections.sort(sorted);
        assertEquals("one marker per location, ids of their own (D-1)", json(sorted), found);
        assertEquals(Integer.toString(markers), eval("return document.getElementById('resultsinfo').textContent;"));
        String tour = (String) eval("return JSON.stringify(track.placemarkIndexes);");
        List<Integer> consecutive = new ArrayList<>();
        for (int i = 0; i < markers; i++) {
            consecutive.add(i);
        }
        assertEquals("a tour without gaps", consecutive.toString().replace(" ", ""), tour);
        String visible = (String) eval("return JSON.stringify(track.orderedVisiblePlacemarks.map(function(m){return m?m.id:null;}));");
        assertEquals("the tour in the order of the items and of their locations", json(expected), visible);
    }

    private List<String> highlighted(List<GeoItem> items) {
        String ids = (String) eval("return JSON.stringify(Object.keys(track.markers).filter(function(k){return k.indexOf('marker_')===0"
                + " && track.markers[k].selected==='true';}));");
        List<String> found = new ArrayList<>();
        for (String id : ids.replace("[", "").replace("]", "").split(",")) {
            if (!id.isBlank()) {
                found.add(id.replace("\"", ""));
            }
        }
        return found;
    }

    private List<String> checked(GeoItem item) {
        List<String> values = new ArrayList<>();
        for (String id : item.pageIds()) {
            values.add(String.valueOf(eval("return String(track.markers[" + json(id) + "].checked);")));
        }
        return values;
    }

    private static List<String> pageIds(GeoItem item) {
        return item.pageIds();
    }

    private ItemId plainItem(List<GeoItem> items) {
        IItemId id = search.getCurrent().result().getItem(1);
        ItemId plain = new ItemId(id.getSourceId(), id.getId());
        for (GeoItem item : items) {
            assertFalse(item.itemId().equals(plain));
        }
        return plain;
    }

    private boolean invertRule() {
        return Boolean.TRUE.equals(eval("var r=document.styleSheets[2].cssRules;for(var i=0;i<r.length;i++){"
                + "if(r[i].cssText.indexOf('invert(1)')>=0){return true;}}return false;"));
    }

    private String orderLabel() {
        return (String) eval("return document.getElementById('ordem_descr').textContent;");
    }

    private long featureLayers() {
        return ((Number) eval("return track.geoJSONLayers.length;")).longValue();
    }

    private long tilesLoaded() {
        return ((Number) eval("return document.querySelectorAll('img.leaflet-tile-loaded').length;")).longValue();
    }

    private List<Integer> selectedRows() {
        SelectionContext selection = ui(part::lastSelection);
        List<Integer> rows = new ArrayList<>();
        if (selection == null) {
            return rows;
        }
        ResultSet result = search.getCurrent();
        for (int row = 0; row < result.size(); row++) {
            IItemId id = result.result().getItem(row);
            if (selection.selectedItems().contains(new ItemId(id.getSourceId(), id.getId()))) {
                rows.add(row);
            }
        }
        return rows;
    }

    private void click(String pageId, String modifiers) {
        execute("window.app.markerMouseClickedBF(" + json(pageId) + ",1," + json(modifiers) + ");");
    }

    /** A selection of the results table, as the table publishes it. */
    private void selectFromTable(List<ItemId> items, ItemId active) {
        ui(() -> {
            SelectionContext selection = new SelectionContext(active, items, RESULTS_PART_ID);
            application().getContext().set(UiEventTopics.SELECTION_KEY, selection);
            return null;
        });
        waitIdle();
    }

    private void waitSelection(List<ItemId> items, ItemId active) {
        waitFor("the map publishes " + items + " (" + active + ")", () -> ui(() -> {
            SelectionContext selection = part.lastSelection();
            return selection != null && MapPart.ORIGIN.equals(selection.originPartId())
                    && selection.selectedItems().equals(items) && java.util.Objects.equals(selection.activeItem(), active);
        }));
    }

    private void waitPage(long generation, int markers) {
        waitFor("the page " + generation + " loads with its markers", () -> ui(() -> part.bridge().generation() == generation
                && part.bridge().isReady() && !part.isBusy())
                && Integer.toString(markers).equals(eval("return document.getElementById('resultsinfo').textContent;")));
    }

    private void waitPlot(long plots) {
        waitFor("the map plots", () -> ui(() -> part.plots() > plots && !part.isBusy() && part.bridge().queued() == 0));
        waitIdle();
    }

    /** No Job of the map runs, and the page took what was sent. */
    private void waitIdle() {
        waitFor("the map is idle", () -> ui(() -> !part.isBusy() && part.bridge() != null && part.bridge().queued() == 0));
        // the commands run after the UI thread handed them to the engine
        ui(() -> null);
    }

    private void execute(String script) {
        ui(() -> part.surface().browser().execute(script));
    }

    /** The value of {@code script} in the page, read from the test thread with the UI idle. */
    private Object eval(String script) {
        return UIThreadRunnable.syncExec((Result<Object>) () -> {
            Browser browser = part.surface().browser();
            return browser == null || browser.isDisposed() ? null : browser.evaluate(script);
        });
    }

    private static String json(String value) {
        return GeoMarkerBatches.json(value);
    }

    private static String json(List<String> values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(json(values.get(i)));
        }
        return out.append(']').toString();
    }

    /** A tile server on the loopback that records the headers (and the path, as X-path) of each request. */
    private HttpServer tileServer(List<Map<String, List<String>>> requests) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16);
        server.createContext("/", exchange -> {
            Map<String, List<String>> headers = new java.util.HashMap<>(exchange.getRequestHeaders());
            headers.put("X-path", List.of(exchange.getRequestURI().getPath()));
            requests.add(headers);
            byte[] body = TILE;
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
            exchange.close();
        });
        server.start();
        tileServers.add(server);
        LOGGER.info("Tile server of the test on 127.0.0.1:{}", server.getAddress().getPort());
        return server;
    }

    // ------------------------------------------------------------------
    // helpers: workbench

    private void showPart() {
        ui(() -> {
            partService().showPart(MapPart.PART_ID, PartState.ACTIVATE);
            return null;
        });
        waitFor("the map part is created", () -> ui(() -> {
            MPart found = partService().findPart(MapPart.PART_ID);
            return found != null && found.getObject() instanceof MapPart;
        }));
        part = ui(() -> (MapPart) partService().findPart(MapPart.PART_ID).getObject());
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private MApplication application() {
        return window.getContext().get(MApplication.class);
    }

    private static Thread fxThread() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.isAlive() && FX_THREAD.equals(thread.getName())).findFirst().orElse(null);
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
        }, TIMEOUT_MS);
    }

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(MapPartTest.class).getBundleContext();
        ServiceReference<T> reference = context.getServiceReference(type);
        return reference == null ? null : context.getService(reference);
    }

    /** A 1x1 PNG. */
    private static final byte[] TILE = java.util.Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
