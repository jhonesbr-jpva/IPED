package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.awt.EventQueue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;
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

import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.specialized.bridge.LegacyUiBridge;
import iped.rcp.viewers.bridge.UiThreads;

/**
 * SWTBot flow for US3 (task T033, FR-012): the specialized views (map,
 * timeline) render alive inside the real e4 product and their selection stays
 * in sync with the results table, in BOTH directions, through the shared
 * legacy-bridge plumbing.
 *
 * <p>
 * What is automated here: part liveness (the map creates its SWT_AWT host and
 * the timeline its SWT chart without breaking the workbench) and the selection-sync
 * contract of the bridge (results table → mirror table used by the legacy
 * views; mirror table → results table, which is the exact path a map marker
 * click / timeline highlight worker takes — both end on
 * {@code JTable.addRowSelectionInterval} of the shared mirror table). The
 * in-canvas interactions (clicking a map marker, dragging a timeline
 * interval) happen inside JavaFX/Swing surfaces that SWTBot cannot drive;
 * those are covered by the manual checklist rows of the parity inventory
 * (SV-* items).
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
 * The bridged map starts JavaFX without locking the EDT: since task T135 the
 * preview starts no JavaFX, and the map can be the first JavaFX user of the
 * process, whose legacy {@code JFXPanel} and first scene would race on the
 * class initialization of the JavaFX scene graph and lock the EDT for good
 * (the hung full suite of checkpoint s2 of wave 5 lane C; the bridged parts
 * initialize it first, {@code FxSceneGraphInit}). Once the map has started
 * JavaFX, the EDT and the JavaFX thread must both answer; the log says
 * whether the map was the first JavaFX user of the run (in the full suite
 * {@code MailViewerTest} checks before that the preview started none), and
 * the staged race itself is {@code FxSceneGraphInitTest} of the parity
 * module.
 *
 * <p>
 * Contract of ids published by the US3 parts (this test is written first —
 * TDD):
 * <ul>
 * <li>{@code iped.rcp.specialized.map.host} — SWT composite hosting the
 * bridged {@code iped-geo} map;</li>
 * <li>{@code iped.rcp.specialized.timeline.host} — SWT composite hosting the
 * time chart, in SWT since task T141 ({@code TimelinePartTest}), which no longer
 * goes through the bridge;</li>
 * <li>{@link LegacyUiBridge#probeSelectedRows()} /
 * {@link LegacyUiBridge#probeSelectRows(int[])} — EDT-safe test probes over
 * the shared mirror table.</li>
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

    /** How long the map is given to start JavaFX once its tab shows. */
    private static final long FX_START_TIMEOUT_MS = 60_000;

    /**
     * Wait after the JavaFX thread appeared: the race of the first scene of the
     * map forms within milliseconds of the start of JavaFX, and the first
     * answer of the EDT could otherwise come from the nested event loop the
     * {@code JFXPanel} runs while JavaFX starts.
     */
    private static final long FX_SETTLE_MS = 2_000;

    /** How long the EDT and the JavaFX thread are given to run a task. */
    private static final long ANSWER_TIMEOUT_MS = 30_000;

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

        // 2. activate the two specialized tabs: each part must create its
        // bridge host without breaking the workbench (FR-012, research R4)
        boolean fxBefore = fxApplicationThread() != null;
        bot.cTabItem(MAP_TAB).activate();
        assertNotNull("map part must publish its host composite id", waitForHost(MAP_HOST_ID));
        // 2a. the map starts JavaFX without locking the EDT (FxSceneGraphInit;
        // the hung full suite of checkpoint s2 of wave 5 lane C)
        assertTheMapStartsJavaFxWithoutLockingTheEdt(fxBefore);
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

    /**
     * The map tab shows: waits until the map started JavaFX, then the EDT and
     * the JavaFX thread must each run a task. A class initialization deadlock
     * of the JavaFX scene graph between them (the legacy {@code JFXPanel} on
     * the EDT against the first scene of the map on the JavaFX thread) never
     * ends, and fails here with both stacks instead of hanging the run at the
     * next EDT probe of the bridge. The map builds its JavaFX canvas on the
     * first change of results it takes while its tab shows
     * ({@code AppMapPanel.updateMap}); when it builds none in
     * {@value #FX_START_TIMEOUT_MS} ms, only the EDT is checked, and the log
     * says so.
     */
    private void assertTheMapStartsJavaFxWithoutLockingTheEdt(boolean fxBefore) throws InterruptedException {
        long start = System.nanoTime();
        long end = start + TimeUnit.MILLISECONDS.toNanos(FX_START_TIMEOUT_MS);
        while (fxApplicationThread() == null && System.nanoTime() < end) {
            Thread.sleep(100);
        }
        boolean fxStarted = fxApplicationThread() != null;
        long startMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        if (fxStarted) {
            Thread.sleep(FX_SETTLE_MS);
        }
        long edtMillis = answerMillis("EDT", EventQueue::invokeLater);
        if (!fxStarted) {
            LOGGER.info("T135 fix: the map did not start JavaFX in {} s; the EDT answered in {} ms",
                    FX_START_TIMEOUT_MS / 1000, edtMillis);
            return;
        }
        long fxMillis = answerMillis("JavaFX thread", UiThreads::onFxAsync);
        LOGGER.info("T135 fix: the map started JavaFX {} ({} ms after its host showed); {} s later the EDT answered"
                + " in {} ms and the JavaFX thread in {} ms",
                fxBefore ? "after another JavaFX user of this run" : "as the first JavaFX user of the process",
                startMillis, FX_SETTLE_MS / 1000, edtMillis, fxMillis);
    }

    /** The JavaFX Application Thread of this JVM, or null when JavaFX was not started. */
    private static Thread fxApplicationThread() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.isAlive() && FX_THREAD.equals(thread.getName())).findFirst().orElse(null);
    }

    /** Posts a task with {@code poster} and returns how long it took to run. */
    private static long answerMillis(String thread, Consumer<Runnable> poster) throws InterruptedException {
        CountDownLatch answered = new CountDownLatch(1);
        long start = System.nanoTime();
        poster.accept(answered::countDown);
        if (!answered.await(ANSWER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            fail("the " + thread + " did not run a task in " + ANSWER_TIMEOUT_MS / 1000 + " s after the map started"
                    + " JavaFX (class initialization deadlock of the JavaFX scene graph? FxSceneGraphInit):\n"
                    + uiThreadStacks());
        }
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    /** The stacks of the EDT and of the JavaFX thread, for the failure message. */
    private static String uiThreadStacks() {
        return Thread.getAllStackTraces().entrySet().stream()
                .filter(entry -> entry.getKey().getName().startsWith("AWT-EventQueue")
                        || FX_THREAD.equals(entry.getKey().getName()))
                .map(entry -> entry.getKey().getName() + " (" + entry.getKey().getState() + ")\n    at "
                        + Arrays.stream(entry.getValue()).limit(25).map(String::valueOf)
                                .collect(Collectors.joining("\n    at ")))
                .collect(Collectors.joining("\n"));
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
