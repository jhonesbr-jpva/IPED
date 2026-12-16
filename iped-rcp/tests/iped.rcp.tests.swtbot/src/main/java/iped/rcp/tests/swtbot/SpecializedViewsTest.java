package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.descriptor.basic.MPartDescriptor;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.eclipse.e4.ui.workbench.modeling.EPartService;

import iped.data.IItemId;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.specialized.parts.MapPart;

/**
 * SWTBot flow for US3 (task T033, FR-012): the specialized views (map,
 * timeline) render alive inside the real e4 product and their selection stays
 * in sync with the results table, in BOTH directions.
 *
 * <p>
 * Since task T137 (2026-12-15) the map is SWT too (the Leaflet page of
 * {@code iped-geo} in the SWT {@code Browser}, its own flow in
 * {@code MapPartTest}), so no specialized part installs the legacy bridge any
 * more: the selection flow checks that the map and the timeline create their
 * hosts without JavaFX (the map was the last JavaFX user of the UI process),
 * that a row clicked in the results table reaches the map as the shared
 * selection, that a near-live refresh keeps the row in the table and gives the
 * map the geo index of the new source, and that a selection the map publishes
 * (origin {@code iped.rcp.specialized.map}, what a click on a marker does)
 * lands on the results table, which follows the origins
 * {@code iped.rcp.specialized.*}. The full rewrite of this class without the
 * bridge probes is task T142.
 *
 * <p>
 * The graph of communications left the RCP GUI of this release (task T206,
 * decision DS-08 of the user; inventory GR-01..GR-18, DV-104). The negative
 * probe {@link #theGraphIsOutOfTheRcpGui()} finds no part
 * {@value #GRAPH_PART_ID} in the live model (the windows, the snippet of the
 * default arrangement that "Restore layout" clones, the part descriptors),
 * no part of its class, no "Links" tab and no "Add to link analysis" item in
 * the context menu of the results table; and the selection flow checks that
 * the specialized views write nothing in {@code <case>/iped/neo4j}, where
 * the graph part started Neo4j until T206 (inventory CI-02).
 *
 * <p>
 * The near-live refresh flushes the bookmarks, which rewrites
 * {@code iped/bookmarks.iped} of the case copy; the test puts the bookmark
 * files back byte for byte, timestamps included ({@link CaseBookmarkFiles},
 * task T201).
 *
 * <p>
 * Contract of ids published by the US3 parts:
 * <ul>
 * <li>{@code iped.rcp.specialized.map.host} — SWT composite of the map;</li>
 * <li>{@code iped.rcp.specialized.timeline.host} — SWT composite of the time
 * chart (task T141, {@code TimelinePartTest}).</li>
 * </ul>
 */
public class SpecializedViewsTest {

    public static final String MAP_HOST_ID = "iped.rcp.specialized.map.host";
    public static final String TIMELINE_HOST_ID = "iped.rcp.specialized.timeline.host";

    /** The part of the graph, out of the e4 model since T206 (decision DS-08). */
    static final String GRAPH_PART_ID = "iped.rcp.specialized.part.graph";

    /** The class of that part, which the contribution URI named. */
    private static final String GRAPH_PART_CLASS = "iped.rcp.specialized.parts.GraphPart";

    // localized like the model labels since T047 (central catalogs)
    private static final String MAP_TAB = iped.rcp.core.i18n.Messages.getString("App.Map");
    private static final String TIMELINE_TAB = iped.rcp.core.i18n.Messages.getString("RcpParts.Timeline");
    private static final String RESULTS_TAB = iped.rcp.core.i18n.Messages.getString("App.Table");

    /** The label of the graph part in the legacy UI ({@code App.java}), which must name no tab. */
    private static final String LINKS_TAB = iped.rcp.core.i18n.Messages.getString("App.Links");

    /** The legacy context menu item of the graph ({@code MenuClass.java}), absent from the RCP. */
    private static final String ADD_TO_GRAPH = iped.rcp.core.i18n.Messages.getString("MenuClass.AddToGraph");

    /** The folder of the Neo4j store of a case ({@code GraphTask.DB_HOME_DIR}, under {@code iped/}). */
    private static final String NEO4J_HOME = "neo4j";

    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long SYNC_TIMEOUT_MS = 30_000;

    private static final Logger LOGGER = LoggerFactory.getLogger(SpecializedViewsTest.class);

    /** The thread a started JavaFX runs its scenes on. */
    private static final String FX_THREAD = "JavaFX Application Thread";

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

        // the Neo4j store of the open cases, where the graph part started Neo4j
        // until T206: the specialized views and the refresh below must not
        // touch it (inventory CI-02)
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> cases = sessions.getCasePaths();
        Map<String, String> neo4jBefore = neo4jStores(cases);

        // 2. activate the two specialized tabs: each part creates its host
        // without breaking the workbench (FR-012), and neither starts JavaFX
        boolean fxBefore = fxApplicationThread() != null;
        bot.cTabItem(MAP_TAB).activate();
        assertNotNull("map part must publish its host composite id", waitForHost(MAP_HOST_ID));
        MapPart map = mapPart();
        waitFor("the map page loads", () -> ui(() -> map.bridge() != null && map.bridge().isReady()));
        if (fxBefore) {
            LOGGER.info("T137: a JavaFX thread was running before the map showed; the map starts none of its own");
        } else {
            assertNull("the map starts no JavaFX since T137", fxApplicationThread());
        }
        bot.cTabItem(TIMELINE_TAB).activate();
        assertNotNull("timeline part must publish its host composite id", waitForHost(TIMELINE_HOST_ID));

        // 3. table -> map: a row clicked in the results table reaches the map
        // as the shared selection
        bot.cTabItem(RESULTS_TAB).activate();
        table.click(1, 0);
        ItemId first = itemOfRow(1);
        waitFor("the map takes the selection of the table", () -> ui(() -> {
            SelectionContext seen = map.lastSelection();
            return seen != null && seen.selectedItems().equals(List.of(first));
        }));

        // 3b. a near-live refresh keeps the row in the table (T168) and gives
        // the map the geo index of the new source (MP-13)
        refreshNearLive(table, sessions);
        assertEquals("the table keeps the row on the near-live refresh", rowLabel(table, 1),
                table.selection().get(0, 0));
        waitFor("the map reads the new source", () -> ui(() -> map.index() != null && map.index().isCurrent(sessions)
                && !map.isBusy()));

        // 4. map -> table: a selection published with the origin of the map,
        // what a click on a marker does, lands on the results table
        ItemId second = itemOfRow(2);
        ui(() -> {
            SelectionContext selection = new SelectionContext(second, List.of(second), MapPart.ORIGIN);
            application().getContext().set(UiEventTopics.SELECTION_KEY, selection);
            return null;
        });
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return table.selectionCount() == 1 && table.selection().get(0, 0).equals(rowLabel(table, 2));
            }

            @Override
            public String getFailureMessage() {
                return "results table did not follow the selection of the map (count=" + table.selectionCount() + ")";
            }
        }, SYNC_TIMEOUT_MS);

        assertEquals("the specialized views must write nothing in <case>/iped/neo4j (CI-02, T206)", neo4jBefore,
                neo4jStores(cases));
    }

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

        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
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

    /** First cell of a row (localized row number), for selection asserts. */
    private static String rowLabel(SWTBotTable table, int row) {
        return table.cell(row, 0);
    }

    /**
     * Reloads the source as the commit monitor of a near-live session does
     * (FR-029) and waits until the results table lists the refresh. The
     * bookmark files of the open cases are recorded first and put back after
     * the test ({@link CaseBookmarkFiles}): the reload flushes the bookmarks,
     * which rewrites {@code iped/bookmarks.iped} of the case copy (task T201).
     */
    private void refreshNearLive(SWTBotTable table, ICaseSessionManager sessions) throws Exception {
        SearchService searchService = service(SearchService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        ResultSet listed = searchService.getCurrent();
        assertTrue("the near-live reload must swap the source", ((CaseSessionService) sessions).reloadSources());
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = searchService.getCurrent();
                return current != null && current != listed && table.rowCount() == current.size()
                        && SearchBarDriver.columnsSettled(table) >= current.generation();
            }

            @Override
            public String getFailureMessage() {
                return "the near-live refresh did not reach the table";
            }
        }, SEARCH_TIMEOUT_MS);
        assertEquals("the reload refreshes the same listing", ResultSet.Relation.REFRESHED,
                searchService.getCurrent().relationTo(listed));
    }

    /** The item of {@code row} of the active result. */
    private ItemId itemOfRow(int row) {
        IItemId item = service(SearchService.class).getCurrent().result().getItem(row);
        return new ItemId(item.getSourceId(), item.getId());
    }

    private MapPart mapPart() {
        waitFor("the map part is created", () -> ui(() -> {
            MPart found = partService().findPart(MapPart.PART_ID);
            return found != null && found.getObject() instanceof MapPart;
        }));
        return ui(() -> (MapPart) partService().findPart(MapPart.PART_ID).getObject());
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

    private void waitFor(String failure, java.util.function.BooleanSupplier condition) {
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

    /** The JavaFX Application Thread of this JVM, or null when JavaFX was not started. */
    private static Thread fxApplicationThread() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.isAlive() && FX_THREAD.equals(thread.getName())).findFirst().orElse(null);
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
