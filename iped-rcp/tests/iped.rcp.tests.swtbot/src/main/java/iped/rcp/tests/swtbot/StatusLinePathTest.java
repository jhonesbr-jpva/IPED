package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.core.events.IUiEventPublisher;
import iped.rcp.core.events.StatusLineTopics;
import iped.rcp.core.items.EvidenceOpening;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;

/**
 * Status line of the selected item (task T127): selecting an item in the
 * results table writes its path into the status line, cut to its last 200
 * characters as the legacy {@code FileProcessor} did ({@code :78-93},
 * inventory VW-22; the multicase prefix is covered by the parity harness, the
 * test case is a single case), whether or not a viewer part is open, and an
 * empty selection empties it; the "Opening evidence" indicator shows while the
 * first access to an evidence runs (VW-23): the status line follows the
 * events of {@code iped.rcp.core}, and the viewers loading an item of a
 * Sleuthkit, ZIP or AD1 evidence not opened yet in this process post them
 * around the opening.
 *
 * <p>
 * All the classes share one workbench and run in file system order, so the
 * viewer tests that run before this class (facet highlight, hex, image and
 * external similarity) have already opened the evidences of the case. The
 * first access test forgets the opening of the evidence it selects in
 * {@link EvidenceOpening}'s process-wide set (the legacy
 * {@code dataSourceOpened}), so its selection opens that evidence again; the
 * set holds it again once the viewers opened it.
 *
 * <p>
 * The items are selected in the listing of the whole case, never in a
 * narrower result. The reason went with the bridged legacy map (task T137):
 * this class runs right after {@code SpecializedViewsTest}, whose map could
 * still be loading its page, and a narrower result left the selection events
 * the map had deferred with rows past its end; the map then printed their
 * failure on the JavaFX thread, and when that was the first output of the run,
 * surefire's output capture broke for every later test class (2026-12-05,
 * {@code iped-rcp/CLAUDE.md} §12.1).
 */
public class StatusLinePathTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(StatusLinePathTest.class);

    /** {@code StatusLineControl.PATH_WIDGET_ID}. */
    static final String PATH_ID = "iped.rcp.views.statusline.path";
    /** {@code StatusLineControl.OPENING_WIDGET_ID}. */
    static final String OPENING_ID = "iped.rcp.views.statusline.opening";
    /** {@code SearchBarPart.SWTBOT_KEY}. */
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    /** Event property of the payload ({@code IEventBroker.DATA}, as {@code UiEventPublisher} posts it). */
    private static final String EVENT_DATA = "org.eclipse.e4.data";

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long UI_TIMEOUT_MS = 30_000;
    /** Legacy {@code FileProcessor.STATUS_LENGTH}. */
    private static final int STATUS_LENGTH = 200;
    /** Items the targets are looked for in. */
    private static final int MAX_ROWS = 2_000;

    private final SWTBot bot = MainWindow.bot();

    @Test
    public void theStatusLineShowsThePathOfTheSelectedItem() throws Exception {
        CaseSession session = openSession();
        assumeTrue("the multicase prefix is checked by the parity harness",
                session.getSource().getAtomicSources().size() == 1);
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS); //$NON-NLS-1$
        MultiSearchResult listed = listing();
        // the longest path among the first rows, so a cut path is checked when the case has one
        int targetRow = -1;
        String targetPath = null;
        for (int row = 0; row < listed.getLength() && row < MAX_ROWS; row++) {
            IItem item = session.getSource().getItemByItemId(listed.getItem(row));
            String path = item == null ? null : item.getPath();
            if (path != null && !path.isEmpty() && (targetPath == null || path.length() > targetPath.length())) {
                targetRow = row;
                targetPath = path;
            }
        }
        assumeTrue("the case needs an item with a path", targetRow >= 0);
        String expected = targetPath.length() > STATUS_LENGTH
                ? "..." + targetPath.substring(targetPath.length() - STATUS_LENGTH) //$NON-NLS-1$
                : targetPath;

        table.select(targetRow);
        waitUntil("the status line must show the path of the selected item: " + expected,
                () -> expected.equals(labelText(PATH_ID)));

        table.unselect();
        waitUntil("an empty selection must empty the status line", () -> "".equals(labelText(PATH_ID))); //$NON-NLS-1$
    }

    @Test
    public void theOpeningIndicatorFollowsTheEvidenceEvents() {
        openSession();
        IUiEventPublisher publisher = service(IUiEventPublisher.class);
        try {
            publisher.post(StatusLineTopics.EVIDENCE_OPENING, Boolean.TRUE);
            waitUntil("the opening indicator must show", () -> labelShowing(OPENING_ID));
            assertEquals(iped.rcp.core.i18n.Messages.getString("FileProcessor.OpeningEvidence"), //$NON-NLS-1$
                    labelText(OPENING_ID));
        } finally {
            publisher.post(StatusLineTopics.EVIDENCE_OPENING, Boolean.FALSE);
        }
        waitUntil("the opening indicator must hide", () -> !labelShowing(OPENING_ID));
    }

    @Test
    public void theFirstAccessToAnEvidencePostsTheIndicator() throws Exception {
        CaseSession session = openSession();
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS); //$NON-NLS-1$
        int targetRow = firstAccessRow(session, listing());
        assumeTrue("the case needs an item of a Sleuthkit, ZIP or AD1 evidence", targetRow >= 0);
        List<Boolean> events = new CopyOnWriteArrayList<>();
        BundleContext context = FrameworkUtil.getBundle(StatusLinePathTest.class).getBundleContext();
        Dictionary<String, Object> properties = new Hashtable<>();
        properties.put(EventConstants.EVENT_TOPIC, StatusLineTopics.EVIDENCE_OPENING);
        ServiceRegistration<EventHandler> registration = context.registerService(EventHandler.class,
                event -> events.add((Boolean) event.getProperty(EVENT_DATA)), properties);
        try {
            table.select(targetRow);
            // the viewers load the selection only while a viewer part exists: the
            // first one shown creates their coordinator, which loads the selection
            showPart(ViewerPipelineTest.PREVIEW_PART_ID);
            waitUntil("the first access must post the indicator on and off: " + events,
                    () -> events.equals(List.of(Boolean.TRUE, Boolean.FALSE)));
            waitUntil("the indicator must hide after the opening", () -> !labelShowing(OPENING_ID));
        } finally {
            registration.unregister();
            showPart(ViewerPipelineTest.RESULTS_PART_ID);
        }
    }

    // ------------------------------------------------------------------

    private CaseSession openSession() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the status line test", caseDir != null && !caseDir.isBlank());
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY, OPEN_TIMEOUT_MS);
        CaseSession session = sessions.getSession();
        assertNotNull("no open case session", session);
        return session;
    }

    /** The result the results table lists (the search of the test has settled). */
    private static MultiSearchResult listing() {
        ResultSet current = service(SearchService.class).getCurrent();
        assertNotNull("the results table must list a result", current);
        return current.result();
    }

    /**
     * Row in {@code listed} of an item of a container evidence whose next read
     * is the first access to that evidence, or -1. The candidates are the first
     * items of the case that are not subitems (those are read from their
     * parent), looked for apart from the listing, where the items of an
     * evidence opened later may come far down. An evidence that an earlier
     * class opened is forgotten in {@link EvidenceOpening}'s process-wide set
     * (see the class comment); the opening of an evidence that is not chosen
     * is kept.
     */
    private static int firstAccessRow(CaseSession session, MultiSearchResult listed)
            throws IOException, ReflectiveOperationException {
        Set<String> opened = openedEvidences();
        MultiSearchResult candidates = new IPEDSearcher(session.getSource(),
                new TermQuery(new Term(BasicProps.SUBITEM, Boolean.FALSE.toString()))).multiSearch();
        for (int i = 0; i < candidates.getLength() && i < MAX_ROWS; i++) {
            IItemId itemId = candidates.getItem(i);
            IItem item = session.getSource().getItemByItemId(itemId);
            if (item == null || item.isDir() || item.getDataSource() == null) {
                continue;
            }
            String uuid = item.getDataSource().getUUID();
            boolean forgotten = uuid != null && opened.remove(uuid);
            if (EvidenceOpening.isFirstAccess(item)) {
                for (int row = 0; row < listed.getLength(); row++) {
                    if (itemId.equals(listed.getItem(row))) {
                        LOGGER.info("First access test: evidence {} of {} {}", uuid, item.getPath(), //$NON-NLS-1$
                                forgotten ? "opened by an earlier class, forgotten" : "not opened yet"); //$NON-NLS-1$ //$NON-NLS-2$
                        return row;
                    }
                }
            }
            if (forgotten) {
                opened.add(uuid);
            }
        }
        return -1;
    }

    /** {@code EvidenceOpening.OPENED}: the UUIDs of the evidences opened in this process. */
    @SuppressWarnings("unchecked")
    private static Set<String> openedEvidences() throws ReflectiveOperationException {
        Field field = EvidenceOpening.class.getDeclaredField("OPENED"); //$NON-NLS-1$
        field.setAccessible(true);
        return (Set<String>) field.get(null);
    }

    /** Shows and activates the part {@code partId} of the main window. */
    private static void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            for (Shell shell : Display.getCurrent().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow window) { //$NON-NLS-1$
                    window.getContext().get(EPartService.class).showPart(partId, PartState.ACTIVATE);
                    return;
                }
            }
            throw new AssertionError("the main window must be open"); //$NON-NLS-1$
        });
    }

    /** Text of the label with SWTBot id {@code id}, visible or not ({@code null}: not found). */
    private static String labelText(String id) {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            Control control = find(id);
            return control instanceof Label label ? label.getText() : null;
        });
    }

    /** Whether the label with SWTBot id {@code id} is showing (it and its parents are visible). */
    private static boolean labelShowing(String id) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            Control control = find(id);
            return control != null && control.isVisible();
        });
    }

    /** UI thread: the control with SWTBot id {@code id} in any shell, hidden ones included. */
    private static Control find(String id) {
        for (Shell shell : Display.getCurrent().getShells()) {
            Control found = find(shell, id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static Control find(Control control, String id) {
        if (control.isDisposed()) {
            return null;
        }
        if (id.equals(control.getData(SWTBOT_KEY))) {
            return control;
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                Control found = find(child, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void waitUntil(String message, BooleanSupplier condition) {
        waitUntil(message, condition, UI_TIMEOUT_MS);
    }

    private static void waitUntil(String message, BooleanSupplier condition, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError(message);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(message, e);
            }
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(StatusLinePathTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
