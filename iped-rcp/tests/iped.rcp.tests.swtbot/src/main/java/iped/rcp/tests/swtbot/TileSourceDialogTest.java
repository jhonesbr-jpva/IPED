package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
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

import iped.engine.config.ConfigurationManager;
import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.MapTileSettings;
import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.specialized.map.TileSourceDialog;
import iped.rcp.specialized.parts.MapPart;

/**
 * SWTBot flow of the dialog of the source of the map tiles (task T270, which
 * is also the SWTBot leg of the dialog that task T137 owed; inventory MP-12;
 * FR-012), against the rules of the legacy {@code JMapOptionsPane}, on the copy
 * of the case ({@code -Dcase.dir}).
 *
 * <ul>
 * <li>{@code a_}: the dialog opens on the source of the map — each source of
 * {@code GEOConfig.txt} (Bing, OpenStreetMap and Esri), "Another URL", no
 * source, and Google with each type, all with and without a saved key —, with
 * OK as in the legacy and the focus on the choice;</li>
 * <li>{@code b_}: the focus chooses nothing: Tab and Shift+Tab through the whole
 * dialog, and the focus given to each radio, leave the choice as it was
 * (Windows sends a click to an unselected radio that takes the focus);</li>
 * <li>{@code c_}: a click and the arrow keys choose as in the legacy button
 * groups, a click on the chosen radio keeps it, the two lists choose their
 * part, and OK follows the field of the choice;</li>
 * <li>{@code d_}: Enter in the field of the pattern keeps it for "Another URL"
 * and keeps the dialog open; elsewhere Enter presses OK, and Esc cancels;</li>
 * <li>{@code e_}: OK writes the files of the legacy map: the URL and, with
 * Google, the key;</li>
 * <li>{@code f_}: "Change tile server" of the map opens the dialog on the source
 * of the map; Cancel keeps it, OK changes it;</li>
 * <li>{@code g_} and {@code h_}: a first display without a source (none saved, no
 * default in {@code GEOConfig.txt}) mounts one page only, after the dialog that
 * opens by itself closed: the page of the source chosen or, canceled, the page
 * without tiles.</li>
 * </ul>
 *
 * <p>
 * <b>Focus and keys.</b> The dialog opens through its own {@code open()}, in its
 * modal loop, so each opening has the focus SWT gives it, with the click Windows
 * makes of that focus. The clicks are the native ones ({@link #click}) and the
 * keys the traversals SWT makes of them ({@code Control.traverse}): no global
 * input.
 *
 * <p>
 * <b>Network.</b> No test reaches it: the sources of the internet and those of
 * Google are only shown, in dialogs opened outside the map, which load nothing;
 * the map only gets patterns on a closed port of the loopback. The files of the
 * map are the ones of the harness, in {@code target/}, never {@code ~/.iped};
 * each test puts them back, with the source of the map.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class TileSourceDialogTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TileSourceDialogTest.class);

    private static final String TITLE = Messages.getString(GeoMarkerBatches.GEO_BUNDLE, "JMapOptionsPane.title");
    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final long TIMEOUT_MS = 120_000;
    private static final boolean WINDOWS = "win32".equals(SWT.getPlatform());

    /** Patterns on a closed port of the loopback: the only sources the map gets from these tests. */
    private static final String OTHER_URL = "http://127.0.0.1:1/t270/{z}/{x}/{y}.png";
    private static final String TYPED_URL = "http://127.0.0.1:1/t270-typed/{z}/{x}/{y}.png";

    private static final String KEY = "T270-KEY";

    /** The radios of the dialog, in the order of its controls. */
    private static final List<String> RADIOS = List.of(TileSourceDialog.GOOGLE_ID, TileSourceDialog.LEAFLET_ID,
            TileSourceDialog.LIST_ID, TileSourceDialog.OTHER_ID);

    /** The line {@code MapPart} logs, at DEBUG, for each page it mounts. */
    private static final Pattern MOUNTED = Pattern.compile("Map page \\d+ mounted \\(\\d+ characters, tiles of ([^)]*)\\)");

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;
    private byte[] tileFile;
    private byte[] keyFile;
    /** The sources of {@code GEOConfig.txt}, in the order of the list of the dialog, and the first one. */
    private Map<String, String> sources;
    private String first;

    @Before
    public void readTheHarness() throws Exception {
        assumeTrue("set -Dcase.dir=<copy of the case> to run the flow of the dialog",
                System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP) != null);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assertNotNull(sessions);
        assumeTrue("no case is open", sessions.getSession() != null);
        for (String property : List.of(MapTileSettings.TILE_SERVER_FILE_PROP, MapTileSettings.GOOGLE_KEY_FILE_PROP)) {
            assertNotNull("the harness keeps the files of the map out of ~/.iped: " + property, System.getProperty(property));
        }
        MainWindow.shell();
        window = ui(() -> (MWindow) MainWindow.find().getData("modelElement"));
        tileFile = read(MapTileSettings.tileServerFile());
        keyFile = read(MapTileSettings.googleKeyFile());
        sources = ui(() -> MapTileSettings.geoConfig().sources());
        assertTrue("the case names the sources of the release: " + sources,
                sources.keySet().containsAll(List.of("Bing", "Open Street Maps", "Esri_WorldImagery")));
        first = sources.keySet().iterator().next();
        saveKey("");
    }

    @After
    public void putBack() throws Exception {
        if (window == null) {
            return;
        }
        try {
            closeTheDialogs();
        } finally {
            write(MapTileSettings.tileServerFile(), tileFile);
            write(MapTileSettings.googleKeyFile(), keyFile);
            try {
                bot.cTabItem(RESULTS_TAB).activate();
            } catch (RuntimeException e) {
                // the workbench is in a bad state: the test failed elsewhere
            }
        }
    }

    // ------------------------------------------------------------------
    // a_

    @Test
    public void a_theDialogOpensOnTheSourceOfTheMapWithTheOkOfTheLegacy() throws Exception {
        List<String> wrong = new ArrayList<>();
        int openings = 0;
        for (String key : List.of("", KEY)) {
            saveKey(key);
            for (Map.Entry<String, String> source : sources.entrySet()) {
                check(source.getKey(), source.getValue(), onList(source.getKey(), key), TileSourceDialog.LIST_ID, wrong);
                openings++;
            }
            check("another URL", OTHER_URL, onOther(OTHER_URL, key), TileSourceDialog.OTHER_ID, wrong);
            // nothing chosen: the focus goes to the first control, the radio of Google, which stays unselected
            check("no source", null, onNothing(key), TileSourceDialog.GOOGLE_ID, wrong);
            openings += 2;
            for (String type : MapTileSettings.GOOGLE_MAP_TYPES) {
                check("Google " + type, MapTileSettings.googleUrl(type, key), onGoogle(type, key), TileSourceDialog.GOOGLE_ID,
                        wrong);
                openings++;
            }
        }
        LOGGER.info("T270 a_: {} openings of the dialog, {} wrong", openings, wrong.size());
        assertTrue(wrong.size() + " wrong in " + openings + " openings:\n" + String.join("\n", wrong), wrong.isEmpty());
        assertEquals("Cancel writes no source", text(tileFile), text(read(MapTileSettings.tileServerFile())));
    }

    /** Opens the dialog over {@code current} and cancels it; what it shows, unless {@code expected}, goes to {@code wrong}. */
    private void check(String name, String current, State expected, String focus, List<String> wrong) {
        Opened dialog = open(current);
        State shown = dialog.state();
        String focused = dialog.focus();
        if (!expected.equals(shown)) {
            wrong.add(name + " (saved key '" + expected.key() + "') shows " + shown + ", not " + expected);
        } else if (!focus.equals(focused)) {
            wrong.add(name + " (saved key '" + expected.key() + "') opens with the focus on " + focused + ", not on " + focus);
        }
        dialog.press(IDialogConstants.CANCEL_ID);
        assertNull(name + ": Cancel chooses nothing", dialog.closed(Window.CANCEL));
    }

    // ------------------------------------------------------------------
    // b_

    @Test
    public void b_theFocusChoosesNothing() throws Exception {
        saveKey(KEY);
        for (String current : new String[] { sources.get("Bing"), OTHER_URL, null, MapTileSettings.googleUrl("Terrain", KEY) }) {
            Opened dialog = open(current);
            State opened = dialog.state();
            for (int key : new int[] { SWT.TRAVERSE_TAB_NEXT, SWT.TRAVERSE_TAB_PREVIOUS }) {
                Set<String> visited = new LinkedHashSet<>();
                for (int i = 0; i < 12; i++) {
                    ui(() -> Display.getCurrent().getFocusControl().traverse(key));
                    settle();
                    visited.add(dialog.focus());
                    assertEquals("over " + current + ", the focus having passed by " + visited, opened, dialog.state());
                }
                assertTrue("over " + current + ", Tab reaches each radio and each list: " + visited, visited.containsAll(RADIOS)
                        && visited.containsAll(List.of(TileSourceDialog.GOOGLE_TYPE_ID, TileSourceDialog.SOURCES_ID)));
            }
            for (String id : RADIOS) {
                assertTrue(id + " takes the focus", ui(() -> dialog.control(id).forceFocus()));
                settle();
                assertEquals("over " + current + ", with the focus on " + id, opened, dialog.state());
            }
            dialog.press(IDialogConstants.CANCEL_ID);
            dialog.closed(Window.CANCEL);
        }
    }

    // ------------------------------------------------------------------
    // c_

    @Test
    public void c_clicksAndArrowKeysChooseAsTheLegacyButtonGroups() throws Exception {
        saveKey(KEY);
        Opened dialog = open(sources.get("Bing"));
        State bing = onList("Bing", KEY);
        assertEquals(bing, dialog.state());

        // Google: the key editable and no pattern; OK while the key is not empty
        dialog.click(TileSourceDialog.GOOGLE_ID);
        assertEquals(onGoogle("Hybrid", KEY).withSource("Bing"), dialog.state());
        dialog.click(TileSourceDialog.GOOGLE_ID);
        assertEquals("a click on the chosen radio keeps it", onGoogle("Hybrid", KEY).withSource("Bing"), dialog.state());
        dialog.type(TileSourceDialog.GOOGLE_KEY_ID, "");
        assertEquals(onGoogle("Hybrid", "").withSource("Bing"), dialog.state());
        dialog.type(TileSourceDialog.GOOGLE_KEY_ID, KEY);
        assertEquals(onGoogle("Hybrid", KEY).withSource("Bing"), dialog.state());

        // Leaflet: the list first; "Another URL" with an empty pattern, which turns OK on and off
        dialog.click(TileSourceDialog.LEAFLET_ID);
        assertEquals(bing, dialog.state());
        dialog.click(TileSourceDialog.OTHER_ID);
        assertEquals(onOther("", KEY).withSource("Bing"), dialog.state());
        dialog.type(TileSourceDialog.URL_ID, OTHER_URL);
        assertEquals(onOther(OTHER_URL, KEY).withSource("Bing"), dialog.state());
        dialog.type(TileSourceDialog.URL_ID, "");
        assertEquals(onOther("", KEY).withSource("Bing"), dialog.state());
        dialog.type(TileSourceDialog.URL_ID, OTHER_URL);
        dialog.click(TileSourceDialog.OTHER_ID);
        assertEquals("a click on the chosen radio keeps what was typed", onOther(OTHER_URL, KEY).withSource("Bing"), dialog.state());
        dialog.click(TileSourceDialog.LEAFLET_ID);
        assertEquals("a click on \"Use Leaflet\" chooses the list (JMapOptionsPane.java:176-181)", bing, dialog.state());
        dialog.click(TileSourceDialog.LIST_ID);
        assertEquals("a click on the chosen radio keeps it", bing, dialog.state());

        // the two lists choose their part
        dialog.select(TileSourceDialog.SOURCES_ID, "Esri_WorldImagery");
        assertEquals(onList("Esri_WorldImagery", KEY), dialog.state());
        dialog.select(TileSourceDialog.GOOGLE_TYPE_ID, "Roadmap");
        State google = onGoogle("Roadmap", KEY).withSource("Bing");
        assertEquals(google.withSource("Esri_WorldImagery"), dialog.state());
        dialog.select(TileSourceDialog.SOURCES_ID, "Bing");
        State list = bing.withType("Roadmap");
        assertEquals(list, dialog.state());

        // the arrow keys go to the other radio of the group and choose it
        dialog.arrow(TileSourceDialog.LEAFLET_ID, SWT.TRAVERSE_ARROW_PREVIOUS);
        assertEquals(google, dialog.state());
        assertEquals(TileSourceDialog.GOOGLE_ID, dialog.focus());
        dialog.arrow(TileSourceDialog.GOOGLE_ID, SWT.TRAVERSE_ARROW_NEXT);
        assertEquals(list, dialog.state());
        assertEquals(TileSourceDialog.LEAFLET_ID, dialog.focus());
        dialog.arrow(TileSourceDialog.LIST_ID, SWT.TRAVERSE_ARROW_NEXT);
        State another = onOther("", KEY).withSource("Bing").withType("Roadmap");
        assertEquals(another, dialog.state());
        assertEquals(TileSourceDialog.OTHER_ID, dialog.focus());
        dialog.arrow(TileSourceDialog.GOOGLE_ID, SWT.TRAVERSE_ARROW_NEXT);
        assertEquals("the other radio is chosen already: its part stays as it is", another, dialog.state());
        assertEquals(TileSourceDialog.LEAFLET_ID, dialog.focus());
        dialog.arrow(TileSourceDialog.OTHER_ID, SWT.TRAVERSE_ARROW_NEXT);
        assertEquals(list, dialog.state());
        assertEquals(TileSourceDialog.LIST_ID, dialog.focus());

        dialog.press(IDialogConstants.CANCEL_ID);
        dialog.closed(Window.CANCEL);
    }

    // ------------------------------------------------------------------
    // d_

    @Test
    public void d_enterInTheFieldOfThePatternKeepsItAndTheDialogOpen() throws Exception {
        Opened dialog = open(OTHER_URL);
        dialog.type(TileSourceDialog.URL_ID, TYPED_URL);
        assertFalse("Enter in the field presses no button", dialog.enter(TileSourceDialog.URL_ID));
        assertTrue("the dialog stays open", dialog.isOpen());
        assertEquals(onOther(TYPED_URL, ""), dialog.state());
        assertEquals("nothing is saved yet", text(tileFile), text(read(MapTileSettings.tileServerFile())));
        dialog.click(TileSourceDialog.LIST_ID);
        assertEquals(onList(first, ""), dialog.state());
        dialog.click(TileSourceDialog.OTHER_ID);
        assertEquals("\"Another URL\" gives back the pattern of the Enter", onOther(TYPED_URL, ""), dialog.state());
        assertTrue("outside the field, Enter presses OK", dialog.enter(TileSourceDialog.OTHER_ID));
        assertEquals(TYPED_URL, dialog.closed(Window.OK));
        assertEquals(TYPED_URL + "\n", text(read(MapTileSettings.tileServerFile())));

        // the next dialogs give it back too, until another one is confirmed: the legacy dialog is one for the process
        dialog = open(sources.get("Bing"));
        dialog.click(TileSourceDialog.OTHER_ID);
        assertEquals(onOther(TYPED_URL, "").withSource("Bing"), dialog.state());
        dialog.type(TileSourceDialog.URL_ID, "");
        assertFalse(dialog.enter(TileSourceDialog.URL_ID));
        dialog.click(TileSourceDialog.LIST_ID);
        dialog.click(TileSourceDialog.OTHER_ID);
        assertEquals(onOther("", "").withSource("Bing"), dialog.state());
        dialog.type(TileSourceDialog.URL_ID, OTHER_URL);
        dialog.escape(TileSourceDialog.URL_ID);
        assertNull("Esc cancels", dialog.closed(Window.CANCEL));
        assertEquals("Esc saves nothing", TYPED_URL + "\n", text(read(MapTileSettings.tileServerFile())));
    }

    // ------------------------------------------------------------------
    // e_

    @Test
    public void e_okWritesTheFilesOfTheLegacyMap() throws Exception {
        String esri = sources.get("Esri_WorldImagery");
        Opened dialog = open(OTHER_URL);
        dialog.select(TileSourceDialog.SOURCES_ID, "Esri_WorldImagery");
        dialog.press(IDialogConstants.OK_ID);
        assertEquals(esri, dialog.closed(Window.OK));
        assertEquals(esri + "\n", text(read(MapTileSettings.tileServerFile())));
        assertNull("the key is saved only with Google", read(MapTileSettings.googleKeyFile()));

        dialog = open(esri);
        dialog.select(TileSourceDialog.GOOGLE_TYPE_ID, "Satellite");
        assertEquals("no key, no OK", onGoogle("Satellite", "").withSource("Esri_WorldImagery"), dialog.state());
        dialog.type(TileSourceDialog.GOOGLE_KEY_ID, KEY);
        // a second click on the chosen radio changes nothing: OK still gives Google
        dialog.click(TileSourceDialog.GOOGLE_ID);
        dialog.press(IDialogConstants.OK_ID);
        String google = MapTileSettings.googleUrl("Satellite", KEY);
        assertEquals(google, dialog.closed(Window.OK));
        assertEquals(google + "\n", text(read(MapTileSettings.tileServerFile())));
        assertEquals(KEY + "\n", text(read(MapTileSettings.googleKeyFile())));

        dialog = open(google);
        assertEquals("the next opening shows it", onGoogle("Satellite", KEY), dialog.state());
        dialog.press(IDialogConstants.CANCEL_ID);
        dialog.closed(Window.CANCEL);
    }

    // ------------------------------------------------------------------
    // f_

    @Test
    public void f_changeTileServerOpensOnTheSourceOfTheMapAndOnlyOkChangesIt() throws Exception {
        renderTheMap(true);
        MapPart map = mapPart();
        waitForThePage(map);
        TileSource before = ui(map::source);
        assertNotNull("the map of the harness has a source", before);
        try {
            Opened dialog = changeTileServer(map);
            assertEquals(onOther(before.url(), ""), dialog.state());
            dialog.type(TileSourceDialog.URL_ID, TYPED_URL);
            dialog.press(IDialogConstants.CANCEL_ID);
            dialog.closed(Window.CANCEL);
            settle();
            assertEquals("Cancel keeps the source", before, ui(map::source));

            dialog = changeTileServer(map);
            assertEquals(onOther(before.url(), ""), dialog.state());
            dialog.type(TileSourceDialog.URL_ID, OTHER_URL);
            dialog.press(IDialogConstants.OK_ID);
            dialog.closed(Window.OK);
            waitFor("OK changes the source of the map", () -> new TileSource(OTHER_URL).equals(ui(map::source)));
            assertEquals(OTHER_URL + "\n", text(read(MapTileSettings.tileServerFile())));

            dialog = changeTileServer(map);
            assertEquals("the dialog opens on the new source", onOther(OTHER_URL, ""), dialog.state());
            dialog.press(IDialogConstants.CANCEL_ID);
            dialog.closed(Window.CANCEL);
        } finally {
            closeTheDialogs();
            restoreTheMap(before);
        }
    }

    // ------------------------------------------------------------------
    // g_ and h_

    @Test
    public void g_aFirstDisplayWithoutASourceMountsOnlyThePageOfTheSourceChosen() throws Exception {
        firstDisplayWithoutASource(dialog -> {
            dialog.click(TileSourceDialog.OTHER_ID);
            dialog.type(TileSourceDialog.URL_ID, OTHER_URL);
            dialog.press(IDialogConstants.OK_ID);
        }, new TileSource(OTHER_URL));
    }

    @Test
    public void h_aFirstDisplayWithTheDialogCanceledMountsOnlyThePageWithoutTiles() throws Exception {
        firstDisplayWithoutASource(dialog -> dialog.press(IDialogConstants.CANCEL_ID), null);
    }

    /**
     * Makes the part of the map again, with no source saved and no default in
     * {@code GEOConfig.txt}, answers the dialog that opens by itself, and checks
     * that the only page mounted is the one of {@code expected} ({@code null}:
     * no tiles), after the answer.
     */
    private void firstDisplayWithoutASource(Consumer<Opened> answer, TileSource expected) throws Exception {
        MapPart shown = ui(() -> mapModel().getObject() instanceof MapPart part ? part : null);
        TileSource before = shown == null ? new TileSource(text(tileFile).trim()) : ui(shown::source);
        // the configuration of the engine is the one of the first case of the process (the copy of the case): the
        // folder of its GEOConfig.txt is replaced in memory, and no file of the case changes
        List<Path> folders = ConfigurationManager.get().getConfigurationDirectory().getResourceLookupFolders();
        int conf = -1;
        for (int i = 0; i < folders.size(); i++) {
            if (Files.isRegularFile(folders.get(i).resolve(MapTileSettings.GEO_CONFIG_FILE))) {
                assertEquals("one GEOConfig.txt in " + folders, -1, conf);
                conf = i;
            }
        }
        assertTrue("a GEOConfig.txt in " + folders, conf >= 0);
        int index = conf;
        Path folder = folders.get(index);
        Path withoutDefault = withoutTheDefaultSource(folder.resolve(MapTileSettings.GEO_CONFIG_FILE));
        renderTheMap(false);
        UiLogCapture log = UiLogCapture.start(MapPart.class, "DEBUG");
        try {
            Files.deleteIfExists(MapTileSettings.tileServerFile());
            ui(() -> folders.set(index, withoutDefault));
            assertNull("no source, saved or by default", ui(() -> MapTileSettings.initialUrl(MapTileSettings.geoConfig())));
            assertEquals("the sources of the list are the same", sources, ui(() -> MapTileSettings.geoConfig().sources()));

            // not in a syncExec: the dialog opens by itself, in its modal loop
            Display.getDefault().asyncExec(() -> partService().showPart(rendered(true), PartState.ACTIVATE));
            Opened dialog = new Opened(null, waitForTheDialog(), null);
            assertEquals(onNothing(""), dialog.state());
            assertEquals("no page is mounted behind the dialog: " + log.text(), List.of(), mounted(log));
            answer.accept(dialog);
            dialog.closed(0);
            MapPart map = mapPart();
            waitForThePage(map);
            settle();
            assertEquals("one page only, the one of the choice: " + log.text(),
                    List.of(expected == null ? "no source" : expected.host()), mounted(log));
            assertEquals(expected, ui(map::source));
            assertEquals("the source saved", expected == null ? null : expected.url() + "\n",
                    text(read(MapTileSettings.tileServerFile())));
            LOGGER.info("T270 first display without a source, {}: pages mounted {}", expected == null ? "canceled" : "OK",
                    mounted(log));
        } finally {
            log.close();
            closeTheDialogs();
            ui(() -> folders.set(index, folder));
            restoreTheMap(before);
        }
    }

    /** The sources of the pages the part logged as mounted, in order. */
    private static List<String> mounted(UiLogCapture log) {
        List<String> pages = new ArrayList<>();
        Matcher line = MOUNTED.matcher(log.text());
        while (line.find()) {
            pages.add(line.group(1));
        }
        return pages;
    }

    /** A folder of {@code target/} with {@code config} without its default source. */
    private static Path withoutTheDefaultSource(Path config) throws IOException {
        Path folder = Files.createDirectories(OfficeFixtures.targetDir().resolve("t270-conf"));
        String text = Files.readString(config, StandardCharsets.UTF_8);
        String without = text.replaceAll("(?m)^" + MapTileSettings.DEFAULT_URL_KEY + "=.*$", MapTileSettings.DEFAULT_URL_KEY + "=");
        assertFalse("the case has a default source to take away: " + text, without.equals(text));
        Files.writeString(folder.resolve(MapTileSettings.GEO_CONFIG_FILE), without, StandardCharsets.UTF_8);
        return folder;
    }

    // ------------------------------------------------------------------
    // the dialog

    /**
     * What the dialog shows: the radios selected, the type and the key of
     * Google, the source of the list, the pattern, and whether OK is enabled.
     */
    private record State(List<String> selected, String type, String key, boolean keyEnabled, String source, String url,
            boolean urlEnabled, boolean ok) {

        /** The same with {@code source} in the list of the sources. */
        State withSource(String source) {
            return new State(selected, type, key, keyEnabled, source, url, urlEnabled, ok);
        }

        /** The same with {@code type} in the list of the types of Google. */
        State withType(String type) {
            return new State(selected, type, key, keyEnabled, source, url, urlEnabled, ok);
        }
    }

    private State onGoogle(String type, String key) {
        return new State(List.of(TileSourceDialog.GOOGLE_ID), type, key, true, first, "", false, !key.isEmpty());
    }

    private State onList(String source, String key) {
        return new State(List.of(TileSourceDialog.LEAFLET_ID, TileSourceDialog.LIST_ID), "Hybrid", key, false, source,
                sources.get(source), false, true);
    }

    private State onOther(String pattern, String key) {
        return new State(List.of(TileSourceDialog.LEAFLET_ID, TileSourceDialog.OTHER_ID), "Hybrid", key, false, first, pattern,
                true, !pattern.isEmpty());
    }

    private State onNothing(String key) {
        return new State(List.of(), "Hybrid", key, false, first, "", false, false);
    }

    /** Opens the dialog over {@code current} by its own {@code open()}, outside the map: what it chooses loads nothing. */
    private Opened open(String current) {
        AtomicReference<TileSourceDialog> dialog = new AtomicReference<>();
        AtomicReference<Integer> code = new AtomicReference<>();
        Display.getDefault().asyncExec(() -> {
            dialog.set(new TileSourceDialog(MainWindow.find(), MapTileSettings.geoConfig(), current));
            code.set(dialog.get().open());
        });
        Shell shell = waitForTheDialog();
        return new Opened(dialog.get(), shell, code);
    }

    /** The dialog that "Change tile server" of the toolbar of the map opens. */
    private Opened changeTileServer(MapPart map) {
        ui(() -> map.surface().browser().execute("window.app.getMap().fireChangeTileServer();"));
        return new Opened(null, waitForTheDialog(), null);
    }

    /** Waits for the dialog, with the events of its opening delivered (the click Windows makes of the first focus). */
    private Shell waitForTheDialog() {
        AtomicReference<Shell> found = new AtomicReference<>();
        waitFor("the dialog of the sources opens", () -> {
            found.set(ui(TileSourceDialogTest::dialogShell));
            return found.get() != null;
        });
        settle();
        return found.get();
    }

    private static Shell dialogShell() {
        for (Shell shell : Display.getCurrent().getShells()) {
            if (!shell.isDisposed() && shell.isVisible() && TITLE.equals(shell.getText())) {
                return shell;
            }
        }
        return null;
    }

    private void closeTheDialogs() {
        for (Shell shell = ui(TileSourceDialogTest::dialogShell); shell != null; shell = ui(TileSourceDialogTest::dialogShell)) {
            Shell open = shell;
            Display.getDefault().asyncExec(() -> {
                if (!open.isDisposed()) {
                    open.close();
                }
            });
            waitFor("the dialog of the sources closes", () -> ui(open::isDisposed));
        }
    }

    /**
     * A dialog of the test: with {@code dialog} and {@code code}, the one it
     * opened itself; without, the one the map opened.
     */
    private final class Opened {

        private final TileSourceDialog dialog;
        private final Shell shell;
        private final AtomicReference<Integer> code;

        Opened(TileSourceDialog dialog, Shell shell, AtomicReference<Integer> code) {
            this.dialog = dialog;
            this.shell = shell;
            this.code = code;
        }

        State state() {
            return ui(() -> {
                List<String> selected = new ArrayList<>();
                for (String id : RADIOS) {
                    if (((Button) find(id)).getSelection()) {
                        selected.add(id);
                    }
                }
                Text key = (Text) find(TileSourceDialog.GOOGLE_KEY_ID);
                Text url = (Text) find(TileSourceDialog.URL_ID);
                return new State(selected, ((Combo) find(TileSourceDialog.GOOGLE_TYPE_ID)).getText(), key.getText(),
                        key.isEnabled(), ((Combo) find(TileSourceDialog.SOURCES_ID)).getText(), url.getText(),
                        url.isEnabled(), button(IDialogConstants.OK_ID).isEnabled());
            });
        }

        /** The control of the dialog with the focus: its id, or the id of its button. */
        String focus() {
            return ui(() -> {
                Control control = Display.getCurrent().getFocusControl();
                if (control == null || control.getShell() != shell) {
                    return "no control of the dialog (" + control + ")";
                }
                Object id = control.getData(TileSourceDialog.SWTBOT_KEY);
                return id != null ? id.toString() : "button " + control.getData();
            });
        }

        boolean isOpen() {
            return ui(() -> !shell.isDisposed() && shell.isVisible());
        }

        Control control(String id) {
            return ui(() -> find(id));
        }

        void click(String id) {
            ui(() -> TileSourceDialogTest.click((Button) find(id)));
            settle();
        }

        void press(int buttonId) {
            ui(() -> TileSourceDialogTest.click(button(buttonId)));
            settle();
        }

        void type(String id, String text) {
            ui(() -> {
                ((Text) find(id)).setText(text);
                return null;
            });
            settle();
        }

        void select(String id, String item) {
            ui(() -> {
                Combo combo = (Combo) find(id);
                combo.select(combo.indexOf(item));
                combo.notifyListeners(SWT.Selection, new Event());
                return null;
            });
            settle();
        }

        /** An arrow key on the radio {@code id}, which gets the focus first. */
        void arrow(String id, int key) {
            assertTrue(id + " takes the focus", ui(() -> find(id).forceFocus()));
            settle();
            ui(() -> find(id).traverse(key));
            settle();
        }

        /**
         * Enter in the control {@code id}: the traversal SWT makes of the key,
         * up to the default button; when none takes it, a field gets the key,
         * and sends the default selection. Whether a button took it.
         */
        boolean enter(String id) {
            boolean taken = ui(() -> {
                Control control = find(id);
                boolean traversed = control.traverse(SWT.TRAVERSE_RETURN, key(SWT.CR));
                if (!traversed && control instanceof Text) {
                    control.notifyListeners(SWT.DefaultSelection, new Event());
                }
                return traversed;
            });
            settle();
            return taken;
        }

        void escape(String id) {
            assertTrue("Esc closes the dialog", ui(() -> find(id).traverse(SWT.TRAVERSE_ESCAPE, key(SWT.ESC))));
            settle();
        }

        private Event key(char character) {
            Event event = new Event();
            event.character = character;
            event.keyCode = character;
            event.doit = true;
            return event;
        }

        /** Waits until the dialog closed with {@code expected}; the URL it chose ({@code null} for a dialog of the map). */
        String closed(int expected) {
            waitFor("the dialog of the sources closes", () -> ui(shell::isDisposed) && (code == null || code.get() != null));
            if (code == null) {
                return null;
            }
            assertEquals("the code of the dialog", expected, code.get().intValue());
            return dialog.url();
        }

        private Control find(String id) {
            Control control = TileSourceDialogTest.find(shell, TileSourceDialog.SWTBOT_KEY, id);
            assertNotNull("the dialog has the control " + id, control);
            return control;
        }

        /** A button of the button bar (JFace keeps the id of each as its data). */
        private Button button(int id) {
            Control control = TileSourceDialogTest.find(shell, null, Integer.valueOf(id));
            assertNotNull("the dialog has the button " + id, control);
            return (Button) control;
        }
    }

    /** The control under {@code control} whose data ({@code key}: of that key) is {@code value}, or {@code null}. */
    private static Control find(Control control, String key, Object value) {
        if (value.equals(key == null ? control.getData() : control.getData(key))) {
            return control;
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                Control found = find(child, key, value);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Clicks {@code button} as the platform does. On Windows, by the native
     * click SWT itself uses for the default button ({@code Button.click()},
     * {@code BM_CLICK}, a message to the widget): the radio toggles, and the
     * selection event comes later. Elsewhere, by the same toggle and event.
     */
    private static boolean click(Button button) {
        if (!button.isEnabled()) {
            throw new AssertionError("a click on a disabled button: " + button);
        }
        if (WINDOWS) {
            try {
                Method click = Button.class.getDeclaredMethod("click");
                click.setAccessible(true);
                click.invoke(button);
                return true;
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("no native click in SWT", e);
            }
        }
        if ((button.getStyle() & SWT.RADIO) != 0) {
            button.setSelection(!button.getSelection());
        }
        button.notifyListeners(SWT.Selection, new Event());
        return true;
    }

    // ------------------------------------------------------------------
    // the map

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private MPart mapModel() {
        return partService().findPart(MapPart.PART_ID);
    }

    /** UI thread: the model of the part of the map, in the rendering or out of it. */
    private MPart rendered(boolean rendered) {
        MPart part = mapModel();
        part.setToBeRendered(rendered);
        return part;
    }

    /** Takes the part of the map out of the workbench (e4 disposes it), or shows it, made again when it was out. */
    private void renderTheMap(boolean rendered) {
        ui(() -> {
            MPart part = rendered(rendered);
            if (rendered) {
                partService().showPart(part, PartState.ACTIVATE);
            }
            return null;
        });
        if (!rendered) {
            waitFor("the part of the map is disposed", () -> ui(() -> mapModel().getObject() == null));
        }
    }

    private MapPart mapPart() {
        waitFor("the part of the map is made", () -> ui(() -> mapModel().getObject() instanceof MapPart));
        return ui(() -> (MapPart) mapModel().getObject());
    }

    private void waitForThePage(MapPart map) {
        waitFor("the page of the map loads", () -> ui(() -> map.bridge() != null && map.bridge().isReady() && !map.isBusy()));
    }

    /** Shows the map again on {@code source}, with a new page. */
    private void restoreTheMap(TileSource source) {
        write(MapTileSettings.tileServerFile(), tileFile);
        renderTheMap(true);
        MapPart map = mapPart();
        // never two pages in a row (task T128): the page the test left loads first
        waitForThePage(map);
        ui(() -> {
            map.restoreForTest(source);
            return null;
        });
        waitForThePage(map);
    }

    // ------------------------------------------------------------------
    // helpers

    /** Saves {@code key} as the key of Google of the harness ({@code ""}: no file). */
    private static void saveKey(String key) {
        write(MapTileSettings.googleKeyFile(), key.isEmpty() ? null : (key + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] read(Path file) {
        try {
            return Files.exists(file) ? Files.readAllBytes(file) : null;
        } catch (IOException e) {
            throw new AssertionError("could not read " + file, e);
        }
    }

    /** Writes {@code content} in {@code file}; {@code null}: no file. */
    private static void write(Path file, byte[] content) {
        try {
            if (content == null) {
                Files.deleteIfExists(file);
            } else {
                Files.write(file, content);
            }
        } catch (IOException e) {
            throw new AssertionError("could not write " + file, e);
        }
    }

    private static String text(byte[] content) {
        return content == null ? null : new String(content, StandardCharsets.UTF_8);
    }

    /** Lets the UI thread deliver what the last step posted: SWT sends the selection event of a click after the click. */
    private static void settle() {
        for (int i = 0; i < 3; i++) {
            ui(() -> null);
        }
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
        BundleContext context = FrameworkUtil.getBundle(TileSourceDialogTest.class).getBundleContext();
        ServiceReference<T> reference = context.getServiceReference(type);
        return reference == null ? null : context.getService(reference);
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
