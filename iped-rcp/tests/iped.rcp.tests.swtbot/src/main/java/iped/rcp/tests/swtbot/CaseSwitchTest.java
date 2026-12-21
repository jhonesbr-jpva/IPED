package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.IJobChangeListener;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotLabel;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventAdmin;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;

import iped.engine.search.IPEDSearcher;
import iped.rcp.app.WindowTitle;
import iped.rcp.casecreation.RecentCasesMenu;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.RecentCasesStore;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;

/**
 * SWTBot flow of a runtime case switch (File ▸ Recent Cases; the near-live
 * open after New Case and File ▸ Open Case run the same close-then-open
 * {@code CaseOpener} path, but SWTBot cannot drive the native folder
 * dialog). Nothing of the closed session may survive in the workbench:
 * <ul>
 * <li>the rows and the result set of the closed case are gone: they held item
 * ids of the closed case, which would resolve to unrelated items of the next
 * one (item ids restart at 0 in every case). The case opened by the switch
 * lists all its items on its own (task T150), in a result set of its own
 * session, with the count in the status line; once no case is open, the
 * table, the search service and the status line hold nothing;</li>
 * <li>the evidence tree shows the reopened case;</li>
 * <li>the window title follows the session (case name, then the product name
 * alone once no case is open);</li>
 * <li>a close right after an open (the roots load of the open still running)
 * leaves the tree empty;</li>
 * <li>the roots load of an open never installs its model once the session it
 * read from was closed: the model would show, and read through, a closed
 * index reader (the failure seen at {@code EvidenceTreePart} in every full run
 * before the fix). Timing alone rarely orders a load that way, so the test
 * holds the UI thread from the moment the tree schedules the load until the
 * session is closed: the install step can then only run after the close, and
 * the tree must still be empty right after it. The tree model reads a closed
 * reader as empty nodes, so neither an exception nor the log would show
 * it;</li>
 * <li>the workbench log gets no {@code AlreadyClosedException} from any part
 * (a general guard: it does not see the tree's own reads, see above).</li>
 * </ul>
 *
 * <p>
 * Needs {@code -Dcase.dir} (forwarded as
 * {@value OpenRecentCasesTest#CASE_DIR_PROP}); assumption-skipped when blank.
 * The Recent Cases store is redirected to a temporary file while this class
 * runs, and the reference case is left open for the other UI tests of the
 * workbench.
 */
public class CaseSwitchTest {

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;

    /** Name of the roots load Job of the evidence tree part. */
    private static final String EVIDENCE_TREE_JOB = "Loading evidence tree";

    /** SWTBot widget id of the evidence tree part. */
    private static final String EVIDENCE_TREE_ID = "iped.rcp.views.evidence.tree";

    private static String savedStoreFile;
    private static Path storeDir;

    private final SWTBot bot = MainWindow.bot();

    @BeforeClass
    public static void isolateStore() throws IOException {
        savedStoreFile = System.getProperty(RecentCasesStore.FILE_PROP);
        storeDir = Files.createTempDirectory("iped-case-switch-store");
        System.setProperty(RecentCasesStore.FILE_PROP, storeDir.resolve(RecentCasesStore.FILE_NAME).toString());
    }

    @AfterClass
    public static void restoreStore() {
        Throwable failure = null;
        try {
            if (savedStoreFile == null) {
                System.clearProperty(RecentCasesStore.FILE_PROP);
            } else {
                System.setProperty(RecentCasesStore.FILE_PROP, savedStoreFile);
            }
            deleteTree(storeDir);
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            // task T145: the toolkit probe, after the clean-up
            ToolkitProbe.assertToolkitFree(failure);
        }
    }

    /** The other UI tests of this workbench expect the reference case open. */
    @After
    public void leaveReferenceCaseOpen() throws Exception {
        Path caseDir = referenceCase();
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        if (caseDir == null || sessions == null) {
            return;
        }
        waitFor("session left OPENING/CLOSING", () -> sessions.getState() == SessionState.READY
                || sessions.getState() == SessionState.CLOSED, OPEN_TIMEOUT_MS);
        if (isOpenOn(sessions, caseDir)) {
            return;
        }
        if (sessions.getState() == SessionState.READY) {
            sessions.close();
        }
        // test thread, never the UI thread: open() blocks on the index load
        sessions.open(List.of(caseDir));
    }

    @Test
    public void switchingTheCaseClearsTheResultsAndReloadsTheEvidenceTree() throws Exception {
        Path caseDir = referenceCase();
        assumeTrue("set -Dcase.dir=<reference case> to run the case switch flow", caseDir != null);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        SearchService search = service(SearchService.class);
        assertNotNull("ICaseSessionManager must be registered by iped.rcp.core", sessions);
        assertNotNull("SearchService must be registered by iped.rcp.core", search);
        leaveReferenceCaseOpen();
        Path log = workbenchLog();
        long logMark = sizeOf(log);
        SWTBotShell main = mainWindow();

        // 1. the case is listed, titled and shown in the evidence tree
        SWTBotTable table = SearchBarDriver.runSearch(main.bot(), "*", SEARCH_TIMEOUT_MS);
        assertTrue("the reference case must list items", table.rowCount() > 0);
        long searchedGeneration = search.getCurrent().generation();
        SWTBotLabel status = main.bot().labelWithId(TriageFlowTest.STATUS_COUNT_ID);
        String caseTitle = WindowTitle.of(sessions.getCasePaths());
        assertTrue("the title must name the case folder: " + caseTitle,
                caseTitle.contains(caseDir.getFileName().toString()));
        waitFor("the window title must name the open case", () -> caseTitle.equals(title(main)), UI_TIMEOUT_MS);
        SWTBotTree tree = evidenceTree(main);
        List<String> roots = evidenceRoots(tree);

        // 2. File ▸ Recent Cases ▸ <case>: the case is closed, then opened again
        RecentCasesStore store = RecentCasesStore.createDefault();
        store.clear();
        store.record(caseDir, false);
        CaseSession first = sessions.getSession();
        entryItem(main, caseDir).click();
        waitFor("the case must reopen from Recent Cases", () -> reopened(sessions, caseDir, first),
                OPEN_TIMEOUT_MS);
        awaitPublishedEvents();

        // 3. nothing of the closed session survives: without any search, the case
        // opened by the switch lists all its items in a result set of its own
        // session (getCurrent() hides result sets of other sessions), with the
        // count in the status line (T150)
        long switchedTotal = legacyListingTotal(sessions.getSession());
        String switchedCount = TriageFlowTest.countText(switchedTotal);
        waitFor("the case opened by the switch must list its " + switchedTotal + " items", () -> {
            ResultSet current = search.getCurrent();
            return current != null && current.generation() > searchedGeneration && "".equals(current.queryText())
                    && current.size() == switchedTotal && table.rowCount() == switchedTotal
                    && switchedCount.equals(status.getText());
        }, SEARCH_TIMEOUT_MS);
        assertEquals("the evidence tree must show the reopened case", roots, evidenceRoots(tree));
        waitFor("the window title must name the reopened case", () -> caseTitle.equals(title(main)),
                UI_TIMEOUT_MS);

        // 4. closed right after the open, while the roots load of the open may still run
        CaseSession second = sessions.getSession();
        entryItem(main, caseDir).click();
        bot.waitUntil(condition(() -> reopened(sessions, caseDir, second), "the case must reopen again"),
                OPEN_TIMEOUT_MS, 1);
        sessions.close();
        awaitPublishedEvents();
        waitFor("the evidence tree load must end", () -> jobsNamed(EVIDENCE_TREE_JOB) == 0, UI_TIMEOUT_MS);
        drainUiQueue(); // the install step of that load, if any, runs before this
        assertEquals("a load of the closed case must not repopulate the evidence tree", 0, itemCount(tree));
        assertEquals("no rows without a case", 0, table.rowCount());
        assertNull("no result set without a case", search.getCurrent());
        assertEquals("the status line must drop the count of the closed case", "", status.getText());
        assertEquals("the window title must drop the closed case", WindowTitle.of(List.of()), title(main));

        // 5. the same race, ordered on purpose: the roots load of an open ends while the
        // UI thread is held, and its install step runs after the session was closed
        assertEquals("the roots load of a closed session installed its model in the evidence tree", 0,
                itemsAfterLateInstall(sessions, caseDir, tree));
        awaitPublishedEvents();
        drainUiQueue();
        assertEquals("the close must leave the evidence tree empty", 0, itemCount(tree));

        // 6. the case opens again (like the clean-up of the other UI tests) and shows up again
        sessions.open(List.of(caseDir));
        awaitPublishedEvents();
        assertEquals("the evidence tree must show the case again", roots, evidenceRoots(tree));
        waitFor("the window title must name the case again", () -> caseTitle.equals(title(main)), UI_TIMEOUT_MS);

        // 7. no part let an AlreadyClosedException reach the workbench log
        String logged = textSince(log, logMark);
        assertFalse("a closed index reader was read (workbench log):\n" + excerpt(logged, "AlreadyClosedException"),
                logged.contains("AlreadyClosedException"));
    }

    // ------------------------------------------------------------------
    // evidence tree
    // ------------------------------------------------------------------

    /** The evidence tree, with its tab brought to the front (SWTBot only sees visible widgets). */
    private static SWTBotTree evidenceTree(SWTBotShell main) {
        main.bot().cTabItem(Messages.getString("TreeViewModel.RootName")).activate();
        return main.bot().treeWithId(EVIDENCE_TREE_ID);
    }

    /** Waits until the tree lists the evidence roots under its expanded root node, and returns their labels. */
    private List<String> evidenceRoots(SWTBotTree tree) {
        List<String> roots = new ArrayList<>();
        waitFor("the evidence tree must list the evidence roots", () -> {
            List<String> listed = rootChildren(tree);
            roots.clear();
            if (listed != null) {
                roots.addAll(listed);
            }
            return !roots.isEmpty();
        }, OPEN_TIMEOUT_MS);
        return roots;
    }

    /** Labels under the expanded root node; null while the tree is empty, collapsed or still filling. */
    private static List<String> rootChildren(SWTBotTree tree) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            if (tree.widget.isDisposed() || tree.widget.getItemCount() != 1) {
                return null;
            }
            TreeItem root = tree.widget.getItem(0);
            if (!root.getExpanded() || root.getItemCount() == 0) {
                return null;
            }
            List<String> labels = new ArrayList<>();
            for (TreeItem child : root.getItems()) {
                if (child.getText().isEmpty()) {
                    return null; // a virtual item not filled yet
                }
                labels.add(child.getText());
            }
            return labels;
        });
    }

    private static int itemCount(SWTBotTree tree) {
        return UIThreadRunnable.syncExec((IntResult) () -> tree.widget.getItemCount());
    }

    // ------------------------------------------------------------------
    // synchronization
    // ------------------------------------------------------------------

    /**
     * Waits until every case event published so far reached all its handlers.
     * EventAdmin delivers posted events one at a time, in order, and the UI
     * handlers of the parts run synchronously on the UI thread, so a marker
     * posted now arrives after all of them.
     */
    private static void awaitPublishedEvents() throws InterruptedException {
        BundleContext context = FrameworkUtil.getBundle(CaseSwitchTest.class).getBundleContext();
        EventAdmin eventAdmin = service(EventAdmin.class);
        assertNotNull("EventAdmin must be available", eventAdmin);
        String topic = "iped/rcp/tests/swtbot/CaseSwitchTest/MARK";
        CountDownLatch delivered = new CountDownLatch(1);
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(EventConstants.EVENT_TOPIC, topic);
        ServiceRegistration<EventHandler> registration = context.registerService(EventHandler.class,
                event -> delivered.countDown(), properties);
        try {
            eventAdmin.postEvent(new Event(topic, Map.of()));
            assertTrue("the case events were not delivered in time",
                    delivered.await(UI_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        } finally {
            registration.unregister();
        }
    }

    /**
     * Opens {@code caseDir} and closes it again while the UI thread is held,
     * so that the install step of the evidence tree's roots load runs after
     * the close. The hold starts when the tree schedules that load (inside its
     * {@code case/OPENED} handler, on the UI thread), so it is queued before
     * the install step; the load itself runs to its end meanwhile. A probe
     * queued once the load has ended, and before the session is closed, runs
     * right after the install step and before the handlers of
     * {@code case/CLOSED}. The close needs no UI thread: the session listeners
     * only queue work there. Test thread only.
     *
     * @return how many root items the evidence tree held right after the
     *         install step ran, or -1 when the tree is gone
     */
    private static int itemsAfterLateInstall(ICaseSessionManager sessions, Path caseDir, SWTBotTree tree)
            throws Exception {
        Display display = Display.getDefault();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch loadEnded = new CountDownLatch(1);
        AtomicReference<Job> load = new AtomicReference<>();
        AtomicInteger probed = new AtomicInteger(-1);
        IJobChangeListener listener = new JobChangeAdapter() {
            @Override
            public void scheduled(IJobChangeEvent event) {
                if (EVIDENCE_TREE_JOB.equals(event.getJob().getName()) && load.compareAndSet(null, event.getJob())) {
                    display.asyncExec(() -> {
                        held.countDown();
                        try {
                            release.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
                }
            }

            @Override
            public void done(IJobChangeEvent event) {
                if (event.getJob() == load.get()) {
                    loadEnded.countDown();
                }
            }
        };
        Job.getJobManager().addJobChangeListener(listener);
        try {
            sessions.open(List.of(caseDir));
            assertTrue("the evidence tree did not schedule the roots load of the open",
                    held.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            assertTrue("the roots load of the open did not end", loadEnded.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            display.asyncExec(() -> probed.set(tree.widget.isDisposed() ? -1 : tree.widget.getItemCount()));
            sessions.close();
        } finally {
            release.countDown();
            Job.getJobManager().removeJobChangeListener(listener);
        }
        drainUiQueue(); // the probe has run
        return probed.get();
    }

    /** Runs after every runnable already queued on the UI thread. */
    private static void drainUiQueue() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // nothing: the queued runnables run first
        });
    }

    private static int jobsNamed(String name) {
        int count = 0;
        for (Job job : Job.getJobManager().find(null)) {
            if (name.equals(job.getName())) {
                count++;
            }
        }
        return count;
    }

    private void waitFor(String failure, BooleanSupplier test, long timeoutMs) {
        bot.waitUntil(condition(test, failure), timeoutMs);
    }

    private static DefaultCondition condition(BooleanSupplier test, String failure) {
        return new DefaultCondition() {
            @Override
            public boolean test() {
                return test.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failure;
            }
        };
    }

    // ------------------------------------------------------------------
    // main window and menu
    // ------------------------------------------------------------------

    /** The workbench window (the e4 renderer stores its MWindow on the shell). */
    private static SWTBotShell mainWindow() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell candidate : Display.getDefault().getShells()) {
                if (candidate.getData("modelElement") instanceof MWindow) {
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell);
    }

    private static String title(SWTBotShell main) {
        return UIThreadRunnable.syncExec((StringResult) () -> main.widget.getText());
    }

    /**
     * The Recent Cases item of {@code path}, reopening the submenu until it is
     * listed. SWTBot strips mnemonics, so the match is on the text after the
     * position number.
     */
    private SWTBotMenu entryItem(SWTBotShell main, Path path) {
        String wanted = RecentCasesMenu.displayText(path, false).replace("&", "");
        String[] label = new String[1];
        waitFor("Recent Cases must list " + path, () -> {
            label[0] = recentCasesMenu(main).menuItems().stream().filter(item -> item.endsWith(wanted))
                    .findFirst().orElse(null);
            return label[0] != null;
        }, UI_TIMEOUT_MS);
        return recentCasesMenu(main).menu(label[0]);
    }

    private static SWTBotMenu recentCasesMenu(SWTBotShell main) {
        return main.menu().menu(Messages.getString("RcpMenu.File"), Messages.getString("RcpMenu.RecentCases"));
    }

    // ------------------------------------------------------------------
    // session, services, log
    // ------------------------------------------------------------------

    private static Path referenceCase() {
        String value = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        return value == null || value.isBlank() ? null : RecentCasesStore.normalize(Path.of(value.trim()));
    }

    private static boolean isOpenOn(ICaseSessionManager sessions, Path caseDir) {
        return sessions.isOpen() && sessions.getCasePaths().stream()
                .anyMatch(path -> RecentCasesStore.key(path).equals(RecentCasesStore.key(caseDir)));
    }

    /**
     * How many items the legacy UI lists when it loads the case of
     * {@code session} ({@code UICaseDataLoader}: a {@code MatchAllDocsQuery}
     * through {@code CaseSearcherFilter}, no UI filter active yet).
     */
    private static long legacyListingTotal(CaseSession session) throws IOException {
        assertNotNull("no case session is open", session);
        return new IPEDSearcher(session.getSource(), new MatchAllDocsQuery()).multiSearch().getLength();
    }

    /** True once a session other than {@code previous} is READY on {@code caseDir}. */
    private static boolean reopened(ICaseSessionManager sessions, Path caseDir, CaseSession previous) {
        CaseSession session = sessions.getSession();
        return session != null && session != previous && isOpenOn(sessions, caseDir);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(CaseSwitchTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        return ref != null ? context.getService(ref) : null;
    }

    /** The workbench log file (the e4 logger writes the framework log). */
    private static Path workbenchLog() {
        String configured = System.getProperty("osgi.logfile");
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured);
        }
        try {
            return Platform.getLogFileLocation().toFile().toPath();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static long sizeOf(Path file) {
        try {
            return file != null && Files.isRegularFile(file) ? Files.size(file) : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    /** What was appended to {@code file} after {@code mark} (all of it when the log was rotated). */
    private static String textSince(Path file, long mark) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            return "";
        }
        byte[] bytes = Files.readAllBytes(file);
        int from = mark <= bytes.length ? (int) mark : 0;
        return new String(bytes, from, bytes.length - from, StandardCharsets.UTF_8);
    }

    private static String excerpt(String text, String around) {
        int at = text.indexOf(around);
        if (at < 0) {
            return "";
        }
        int from = Math.max(0, text.lastIndexOf("!ENTRY", at));
        return text.substring(from, Math.min(text.length(), at + 2_000));
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // best effort: a leftover temp folder is harmless
                }
            });
        } catch (IOException e) {
            // best effort
        }
    }
}
