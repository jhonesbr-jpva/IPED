package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.IWorkbench;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.e4.ui.workbench.modeling.IWindowCloseHandler;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Widget;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCanvas;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import com.google.gson.JsonObject;

import iped.bfac.config.BfacConfig;
import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.BFACClientConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.rcp.api.ItemId;
import iped.rcp.app.ExitConfirmation;
import iped.rcp.core.bfac.BfacHome;
import iped.rcp.core.bfac.BfacSubmissionJob;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.bfac.BfacDialog;
import iped.rcp.views.gallery.GalleryPart;
import iped.utils.UTF8Properties;

/**
 * SWTBot test of task T114 (inventory EX-05; decision (a′) of the user,
 * 2026-12-12): the BFAC client ported to SWT/JFace over the client layer of
 * {@code iped-bfac} reused unchanged, on the case copy, against the loopback
 * {@link FakeBfacServer} (never the backend of {@code BFACConfig.txt}, an
 * address of an internal network: the base URL is checked to be the loopback
 * before every leg).
 * <ul>
 * <li>"Open BFAC Client" in the menus of the table and of the gallery, before
 * "Generate indexed report", with {@code enableBFACClient} on, and absent with
 * it off (the configuration of the case changed in memory); the menu loads no
 * class of the client;</li>
 * <li>the window opens after the reachability check, on the login page, with
 * the bookmarks of the case and their colors; the header checks them all; the
 * legacy login errors and the login; the categories and the open submissions,
 * whose category the category list shows;</li>
 * <li>a kept token opens on the submission page, and an expired one (401 of
 * the session check) on the login page;</li>
 * <li>a new submission sends the hashes of the items of a bookmark of the case
 * in batches of 50, with the legacy log; an open submission uploads the files
 * of a bookmark, the small ones in one batch request and the others in
 * parallel segments, byte for byte;</li>
 * <li>"Cancel" stops the uploads (DV-143: the log ends with the cancellation);
 * a 401 during a submission shows the legacy message and the login page;</li>
 * <li>with a submission running, File ▸ Exit and closing the main window ask
 * the legacy question ("No" keeps the application; "Yes", through the handler
 * of File ▸ Exit with a recording workbench and through the close handler of
 * the window called directly, cancels the submission and lets the exit go on),
 * and closing the BFAC window asks its own;</li>
 * <li>an unreachable server is told and nothing opens.</li>
 * </ul>
 * The client keeps its token in the test home of the harness
 * ({@code -Diped.rcp.bfac.home}, {@link BfacHome}, first asked here on the UI
 * thread with no Job running): the real {@code ~/.bfac} of the user is the
 * same at the end. The bookmarks of the test are deleted and the bookmark files
 * of the case copy put back ({@link CaseBookmarkFiles}).
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class BfacClientTest {

    private static final long TIMEOUT_MS = 120_000;
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    private static final String TABLE_ID = "iped.rcp.views.results.table";
    private static final String RESULTS_PART = "iped.rcp.views.part.results";
    private static final String GALLERY_PART = "iped.rcp.views.part.gallery";
    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    /** The bookmarks of the test: the hashes of many items, and the files of a few. */
    private static final String HASHES_BOOKMARK = "T114 BFAC hashes";
    private static final String UPLOAD_BOOKMARK = "T114 BFAC upload";
    private static final int HASHES_COLOR = 0x26A65B;
    private static final int UPLOAD_COLOR = 0xCF000F;
    private static final int HASH_ITEMS = 120;
    private static final int SEGMENT_SIZE = 16 * 1024;

    private static FakeBfacServer server;
    private static Path realBfac;
    private static Map<String, String> realBfacBefore;
    private static boolean hostnamePropertyUnsetAtStart;
    private static String[] configBefore;
    private static CaseBookmarkFiles bookmarkFiles;
    private static List<IItemId> hashItems = new ArrayList<>();
    private static List<IItemId> uploadItems = new ArrayList<>();
    private static Map<IItemId, byte[]> uploadContents = new LinkedHashMap<>();
    private static boolean ready;

    private final SWTBot bot = MainWindow.bot();

    @BeforeClass
    public static void setUp() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        String testHome = System.getProperty(BfacHome.HOME_PROP);
        assertNotNull("the harness must give the BFAC client a test home (-D" + BfacHome.HOME_PROP + ")", testHome);
        realBfac = Path.of(System.getProperty("user.home"), ".bfac");
        assertFalse("the test home is not the real one", Path.of(testHome).toAbsolutePath().startsWith(realBfac));
        realBfacBefore = snapshot(realBfac);
        hostnamePropertyUnsetAtStart = System.getProperty(HOSTNAME_PROPERTY) == null;

        // the first configuration of the client of the run: user.home flipped to
        // the test home only around it, on the UI thread with no Job running
        long idleDeadline = System.currentTimeMillis() + 60_000;
        while (!Job.getJobManager().isIdle() && System.currentTimeMillis() < idleDeadline) {
            Thread.sleep(50);
        }
        boolean idle = Job.getJobManager().isIdle();
        BfacConfig config = ui(BfacHome::config);
        System.out.println("T114 test home: the client configuration made under " + config.getBfacFolder()
                + (idle ? " with no Job running" : " with Jobs still running: "
                        + java.util.Arrays.toString(Job.getJobManager().find(null))));
        assertTrue("the folder of the client is under the test home: " + config.getBfacFolder(),
                config.getBfacFolder().startsWith(Path.of(testHome).toAbsolutePath()));
        config.clearCredentials();
        config.saveConfig(new JsonObject());

        server = FakeBfacServer.start();
        assertTrue("the fake server is on the loopback",
                InetAddress.getByName(URI.create(server.baseUrl()).getHost()).isLoopbackAddress());
        BFACClientConfig bfac = bfacConfig();
        configBefore = new String[] { String.valueOf(bfac.isEnabled()), bfac.getBaseUrl(),
                String.valueOf(bfac.getMaxConcurrentUploads()) };
        configure(true, server.baseUrl(), 3);

        CaseSession session = sessions.getSession();
        bookmarkFiles = CaseBookmarkFiles.snapshot(session.getCasePaths());
        BookmarkService bookmarks = service(BookmarkService.class);
        for (String name : List.of(HASHES_BOOKMARK, UPLOAD_BOOKMARK)) {
            assumeTrue("the case already has the bookmark " + name, !bookmarks.getBookmarkNames().contains(name));
        }
        chooseItems(session.getSource());
        assumeTrue("the case needs " + HASH_ITEMS + " items with a hash", hashItems.size() == HASH_ITEMS);
        assumeTrue("the case needs two small and three large readable files", uploadItems.size() == 5);
        bookmarks.addToBookmark(HASHES_BOOKMARK, toRcp(hashItems));
        bookmarks.setColor(HASHES_BOOKMARK, HASHES_COLOR);
        bookmarks.addToBookmark(UPLOAD_BOOKMARK, toRcp(uploadItems));
        bookmarks.setColor(UPLOAD_BOOKMARK, UPLOAD_COLOR);
        ready = true;
    }

    @AfterClass
    public static void tearDown() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        attempt(failures, () -> {
            BfacSubmissionJob.cancelActive();
            if (server != null) {
                CountDownLatch gate = server.segmentGate;
                if (gate != null) {
                    gate.countDown();
                }
            }
            waitUntil("no BFAC submission runs", () -> !BfacSubmissionJob.isAnyActive());
            closeBfacWindow();
        });
        attempt(failures, () -> {
            if (configBefore != null) {
                configure(Boolean.parseBoolean(configBefore[0]), configBefore[1], Integer.parseInt(configBefore[2]));
            }
        });
        attempt(failures, () -> {
            if (server != null) {
                server.close();
            }
        });
        attempt(failures, () -> {
            if (bookmarkFiles != null) {
                try {
                    BookmarkService bookmarks = service(BookmarkService.class);
                    for (String name : List.of(HASHES_BOOKMARK, UPLOAD_BOOKMARK)) {
                        if (bookmarks.getBookmarkNames().contains(name)) {
                            bookmarks.deleteBookmark(name);
                        }
                    }
                    bookmarks.flush();
                } finally {
                    bookmarkFiles.restore();
                }
            }
        });
        attempt(failures, () -> {
            if (realBfac != null) {
                assertEquals("the real ~/.bfac of the user is untouched", realBfacBefore, snapshot(realBfac));
            }
        });
        // task T145: the toolkit probe, after the clean-up
        attempt(failures, ToolkitProbe::assertToolkitFree);
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("BfacClientTest tear-down: " + failures.get(0), failures.get(0));
            failures.stream().skip(1).forEach(error::addSuppressed);
            throw error;
        }
    }

    /**
     * EX-05: the item is in the menus of the table and of the gallery before
     * "Generate indexed report" while {@code enableBFACClient} is on, and in
     * neither while it is off; showing the menu loads no class of the client.
     */
    @Test
    public void a_theMenuItemFollowsTheConfiguration() throws Exception {
        assumeTrue(ready);
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs an item", table.rowCount() > 0);
        table.select(0);
        List<String> ids = menuIds(table.contextMenu());
        int item = ids.indexOf(ResultMenu.OPEN_BFAC_CLIENT_WIDGET_ID);
        assertTrue("the table menu has the item: " + ids, item >= 0);
        assertEquals("the item comes before the report", ids.indexOf(ResultMenu.GENERATE_REPORT_WIDGET_ID) - 1, item);
        assertEquals("the legacy text", legacy("MenuClass.OpenBfacClient"), menuText(table.contextMenu(),
                ResultMenu.OPEN_BFAC_CLIENT_WIDGET_ID));
        if (hostnamePropertyUnsetAtStart) {
            assertNull("showing the menu loads no class of the client", System.getProperty(HOSTNAME_PROPERTY));
        }
        assertTrue("the gallery menu has the item", galleryMenuIds().contains(ResultMenu.OPEN_BFAC_CLIENT_WIDGET_ID));

        configure(false, server.baseUrl(), 3);
        try {
            assertFalse("without enableBFACClient the table menu has no item",
                    menuIds(table.contextMenu()).contains(ResultMenu.OPEN_BFAC_CLIENT_WIDGET_ID));
            assertFalse("without enableBFACClient the gallery menu has no item",
                    galleryMenuIds().contains(ResultMenu.OPEN_BFAC_CLIENT_WIDGET_ID));
        } finally {
            configure(true, server.baseUrl(), 3);
        }
        assertTrue("the item is back with enableBFACClient",
                menuIds(table.contextMenu()).contains(ResultMenu.OPEN_BFAC_CLIENT_WIDGET_ID));
        System.out.println("T114 menu: the item before \"" + legacy("MenuClass.GenerateReport")
                + "\" in the table and gallery menus with enableBFACClient, in neither without it; host name"
                + " verification property after the menu: " + System.getProperty(HOSTNAME_PROPERTY));
    }

    /**
     * The window opens after the reachability check on the login page, with
     * the bookmarks of the case in collation order and their colors; the
     * header checks them all; the legacy login errors; the login loads the
     * categories and the open submissions.
     */
    @Test
    public void b_theWindowListsTheBookmarksOfTheCaseAndLogsIn() throws Exception {
        assumeTrue(ready);
        logOutOfTheClient();
        server.reset();
        SWTBotShell window = openTheWindow();
        assertEquals("one reachability check", 1, server.count(FakeBfacServer.REACHABILITY));
        assertEquals(BfacDialog.Page.LOGIN, page());
        assertEquals("the server of the configuration", server.baseUrl(),
                text(window, BfacDialog.SERVER_URL_WIDGET_ID));
        assertEquals("the client was loaded by the window: the accepted fact of (a')", "true",
                System.getProperty(HOSTNAME_PROPERTY));

        // the bookmarks of the case, in the order of the legacy panel, with their colors
        BookmarkService bookmarks = service(BookmarkService.class);
        List<String> names = new ArrayList<>(bookmarks.getBookmarkNames());
        names.sort(Collator.getInstance());
        Map<String, Integer> rows = rowColors(window);
        assertEquals("the bookmarks of the case", names, new ArrayList<>(rows.keySet()));
        for (String name : names) {
            assertEquals("the color of " + name, Integer.valueOf(BookmarkColors.orDefault(bookmarks.getColor(name))),
                    rows.get(name));
        }
        assertEquals(Integer.valueOf(HASHES_COLOR), rows.get(HASHES_BOOKMARK));
        assertEquals("the icon of the bookmark has its color", HASHES_COLOR, iconCenter(window, HASHES_BOOKMARK));
        assertEquals("the icon of the bookmark has its color", UPLOAD_COLOR, iconCenter(window, UPLOAD_BOOKMARK));
        assertEquals(BfacDialog.UNCHECKED_HEADER, checkHeader(window));
        clickCheckHeader(window);
        assertEquals("the header checks every bookmark", names.size(), checkedRows(window).size());
        assertEquals(BfacDialog.CHECKED_HEADER, checkHeader(window));
        clickCheckHeader(window);
        assertTrue("and unchecks them", checkedRows(window).isEmpty());

        // the legacy login errors, then the login
        setText(window, BfacDialog.USERNAME_WIDGET_ID, "");
        setText(window, BfacDialog.PASSWORD_WIDGET_ID, "");
        click(window, BfacDialog.LOGIN_WIDGET_ID);
        assertEquals(bfac("BfacDialog.EnterCredentials"), text(window, BfacDialog.LOGIN_STATUS_WIDGET_ID));
        setText(window, BfacDialog.USERNAME_WIDGET_ID, FakeBfacServer.USER);
        setText(window, BfacDialog.PASSWORD_WIDGET_ID, "wrong");
        click(window, BfacDialog.LOGIN_WIDGET_ID);
        waitUntil("the refused login is told",
                () -> bfac("BfacApiClient.InvalidCredentials").equals(text(window, BfacDialog.LOGIN_STATUS_WIDGET_ID)));
        assertEquals(BfacDialog.Page.LOGIN, page());
        logIn(window);
        assertEquals(bfac("BfacDialog.LoggedInAs", FakeBfacServer.USER), text(window, BfacDialog.USER_WIDGET_ID));
        waitUntil("the categories are listed", () -> comboItems(window, BfacDialog.CATEGORY_WIDGET_ID).size() == 3);
        assertEquals(List.of("Malware", "Known good", "CSAM"), comboItems(window, BfacDialog.CATEGORY_WIDGET_ID));
        // a category is chosen: the first one, or, once the open submissions
        // loaded after the categories, the category of the first submission
        // (legacy setCategories and syncCategoryWithSelectedSubmission)
        assertFalse("a category is chosen", comboText(window, BfacDialog.CATEGORY_WIDGET_ID).isEmpty());
        waitUntil("the open submissions are listed",
                () -> comboItems(window, BfacDialog.SUBMISSIONS_WIDGET_ID).size() == 2);
        assertEquals(List.of("41 - Operation T114 A", "42 - Operation T114 B"),
                comboItems(window, BfacDialog.SUBMISSIONS_WIDGET_ID));
        assertTrue("the token is kept in the test home",
                Files.isRegularFile(BfacHome.config().getBfacFolder().resolve("credentials.json")));

        // an open submission: its category shown, the fields of a new one disabled
        select(window, BfacDialog.EXISTING_SUBMISSION_WIDGET_ID);
        assertTrue(enabled(window, BfacDialog.SUBMISSIONS_WIDGET_ID));
        assertFalse(enabled(window, BfacDialog.NAME_WIDGET_ID));
        assertEquals("the category of the open submission", "Known good",
                comboText(window, BfacDialog.CATEGORY_WIDGET_ID));
        assertEquals(bfac("BfacDialog.AddToSubmissionAndUpload"), text(window, BfacDialog.CREATE_WIDGET_ID));
        select(window, BfacDialog.NEW_SUBMISSION_WIDGET_ID);
        assertTrue(enabled(window, BfacDialog.NAME_WIDGET_ID));
        assertEquals(bfac("BfacDialog.CreateSubmissionAndUpload"), text(window, BfacDialog.CREATE_WIDGET_ID));

        closeBfacWindow();
        assertNull("closed without a submission running", ui(BfacDialog::current));
        assertEquals("the real ~/.bfac of the user is untouched", realBfacBefore, snapshot(realBfac));
        System.out.println("T114 window: " + names.size() + " bookmarks of the case with their colors, login refused"
                + " then accepted, 3 categories and 2 open submissions of " + server.baseUrl());
    }

    /** A kept token opens on the submission page; an expired one (401 of the session check) on the login. */
    @Test
    public void c_aKeptTokenOpensOnTheSubmissionPage() throws Exception {
        assumeTrue(ready);
        server.reset();
        SWTBotShell window = openTheWindow();
        waitUntil("the session is checked", () -> server.count(FakeBfacServer.ME) == 1);
        assertEquals("a kept token: the submission page", BfacDialog.Page.SUBMISSION, page());
        waitUntil("the categories are listed", () -> comboItems(window, BfacDialog.CATEGORY_WIDGET_ID).size() == 3);
        closeBfacWindow();

        server.unauthorized.add(FakeBfacServer.ME);
        SWTBotShell expired = openTheWindow();
        waitUntil("the expired session goes back to the login", () -> page() == BfacDialog.Page.LOGIN);
        assertEquals(bfac("BfacDialog.SessionExpiredLoginAgain"), text(expired, BfacDialog.LOGIN_STATUS_WIDGET_ID));
        assertFalse("the token is cleared", BfacHome.config().hasStoredCredentials());
        closeBfacWindow();
    }

    /** A new submission sends the hashes of the items of a bookmark in batches of 50, with the legacy log. */
    @Test
    public void d_aNewSubmissionSendsTheHashesInBatchesOf50() throws Exception {
        assumeTrue(ready);
        server.reset();
        SWTBotShell window = openLoggedIn();
        checkBookmark(window, HASHES_BOOKMARK);
        setText(window, BfacDialog.NAME_WIDGET_ID, "T114 SWTBot hashes");
        setText(window, BfacDialog.COMMENT_WIDGET_ID, "T114 comment");
        // the category list shows the category of the first open submission
        // once both lists loaded (legacy syncCategoryWithSelectedSubmission):
        // the test chooses its own
        waitUntil("the open submissions are listed",
                () -> comboItems(window, BfacDialog.SUBMISSIONS_WIDGET_ID).size() == 2);
        selectCombo(window, BfacDialog.CATEGORY_WIDGET_ID, 0);
        assertEquals("Malware", comboText(window, BfacDialog.CATEGORY_WIDGET_ID));
        setChecked(window, BfacDialog.UPLOAD_FILES_WIDGET_ID, false);
        click(window, BfacDialog.CREATE_WIDGET_ID);
        waitForTheEnd(window);

        assertEquals(1, server.created.size());
        JsonObject created = server.created.get(0);
        assertEquals("T114 SWTBot hashes", created.get("name").getAsString());
        assertEquals("Malware", created.get("category_name").getAsString());
        assertEquals("T114 comment", created.get("comment").getAsString());
        assertEquals("the hashes in batches of 50", List.of(50, 50, 20), server.hashBatchSizes);
        assertEquals("the hashes of the items of the bookmark", expectedHashes(hashItems), sentHashes());
        assertEquals("no file without \"Upload files\"", 0, server.count(FakeBfacServer.STATUS_BATCH));
        String log = log(window);
        int id = server.hashBatchSubmissions.get(0);
        for (String line : List.of(bfac("SubmissionWorker.SubmissionCreatedWithId", id),
                bfac("SubmissionWorker.FoundItemsInBookmarks", HASH_ITEMS),
                bfac("SubmissionWorker.FoundItemsToProcess", HASH_ITEMS),
                bfac("SubmissionWorker.ProcessedItems", HASH_ITEMS, HASH_ITEMS),
                bfac("SubmissionWorker.SuccessfullySent", HASH_ITEMS),
                bfac("SubmissionWorker.CompletedSuccessfully"))) {
            assertTrue("the log has \"" + line + "\":\n" + log, log.contains(" " + line + "\n"));
        }
        assertEquals("100%", text(window, BfacDialog.PERCENT_WIDGET_ID));

        click(window, BfacDialog.CLOSE_WIDGET_ID);
        assertEquals(BfacDialog.Page.SUBMISSION, page());
        assertEquals("the form is cleared", "", text(window, BfacDialog.NAME_WIDGET_ID));
        assertTrue("no bookmark checked", checkedRows(window).isEmpty());
        assertFalse("the legacy resetForm unchecks \"Upload files\"", checked(window, BfacDialog.UPLOAD_FILES_WIDGET_ID));
        closeBfacWindow();
        System.out.println("T114 hashes on the case copy: " + HASH_ITEMS + " items of the bookmark in batches "
                + server.hashBatchSizes + " to submission " + id);
    }

    /**
     * An open submission uploads the files of a bookmark: the two small ones
     * next to each other in one batch request, the others in parallel
     * segments, every byte as the case has it.
     */
    @Test
    public void e_anOpenSubmissionUploadsTheFilesInParallelSegments() throws Exception {
        assumeTrue(ready);
        server.reset();
        server.segmentSize = SEGMENT_SIZE;
        server.segmentDelayMillis = 150;
        SWTBotShell window = openLoggedIn();
        select(window, BfacDialog.EXISTING_SUBMISSION_WIDGET_ID);
        waitUntil("the open submissions are listed",
                () -> comboItems(window, BfacDialog.SUBMISSIONS_WIDGET_ID).size() == 2);
        selectCombo(window, BfacDialog.SUBMISSIONS_WIDGET_ID, 1);
        assertEquals("the category of the open submission", "Malware", comboText(window, BfacDialog.CATEGORY_WIDGET_ID));
        checkBookmark(window, UPLOAD_BOOKMARK);
        setChecked(window, BfacDialog.UPLOAD_FILES_WIDGET_ID, true);
        click(window, BfacDialog.CREATE_WIDGET_ID);
        waitForTheEnd(window);

        assertEquals("nothing created", 0, server.created.size());
        assertEquals("the hashes go to the open submission", List.of(42), server.hashBatchSubmissions);
        assertEquals(1, server.statusBatches.size());
        List<Integer> pending = server.statusBatches.get(0);
        assertEquals("every file of the bookmark is uploaded", uploadItems.size(), pending.size());
        long total = 0;
        Map<String, byte[]> byName = contentsByName();
        for (int fileId : pending) {
            String name = server.fileHashes.get(fileId).getAsJsonArray("filenames").get(0).getAsString();
            assertArrayEquals("the bytes of " + name, byName.get(name), server.content(fileId));
            total += byName.get(name).length;
        }
        List<Integer> small = new ArrayList<>();
        for (int fileId : pending) {
            if (server.fileHashes.get(fileId).get("file_size").getAsLong() <= SEGMENT_SIZE / 2) {
                small.add(fileId);
            }
        }
        if (small.size() == 2 && Math.abs(pending.indexOf(small.get(0)) - pending.indexOf(small.get(1))) == 1) {
            assertEquals("the two small files next to each other in one batch request", List.of(small),
                    server.segmentBatches);
        } else {
            System.out.println("T114 uploads: the small files were not next to each other: " + pending);
        }
        assertTrue("the segments go in parallel, at most maxConcurrentUploads: " + server.peakInFlight(),
                server.peakInFlight() >= 2 && server.peakInFlight() <= 3);
        String log = log(window);
        for (String line : List.of(bfac("SubmissionWorker.UsingExistingSubmission", "Operation T114 B", 42),
                bfac("SubmissionWorker.ConcurrentUploads", 3),
                bfac("SubmissionWorker.FilesUploaded", uploadItems.size()),
                bfac("SubmissionWorker.CompletedSuccessfully"))) {
            assertTrue("the log has \"" + line + "\":\n" + log, log.contains(" " + line + "\n"));
        }
        assertEquals("100%", text(window, BfacDialog.PERCENT_WIDGET_ID));
        assertEquals(bfac("BfacDialog.UploadBytes", formatBytes(total), formatBytes(total)),
                text(window, BfacDialog.BYTES_WIDGET_ID));
        click(window, BfacDialog.CLOSE_WIDGET_ID);
        closeBfacWindow();
        System.out.println("T114 uploads on the case copy: " + pending.size() + " files (" + total
                + " bytes), batch requests " + server.segmentBatches + ", " + server.segmentCount()
                + " segments with at most " + server.peakInFlight() + " in flight, byte for byte");
    }

    /** "Cancel" stops the uploads; the log ends with the cancellation (DV-143). */
    @Test
    public void f_cancelStopsTheUploads() throws Exception {
        assumeTrue(ready);
        server.reset();
        server.segmentSize = 4 * 1024;
        CountDownLatch gate = new CountDownLatch(1);
        server.segmentGate = gate;
        SWTBotShell window = openLoggedIn();
        startUploadSubmission(window, "T114 cancel");
        waitUntil("a segment is in flight", () -> server.inFlight() > 0);

        click(window, BfacDialog.CANCEL_WIDGET_ID);
        assertTrue(log(window).contains(" " + bfac("BfacDialog.CancellingOperation") + "\n"));
        assertFalse("\"Cancel\" once", enabled(window, BfacDialog.CANCEL_WIDGET_ID));
        gate.countDown();
        waitForTheEnd(window);
        int segments = server.segmentCount();
        String log = log(window);
        String last = lastLine(log);
        assertTrue("the log ends with the cancellation: " + last,
                last.endsWith(" " + bfac("SubmissionWorker.OperationCancelled")));
        assertFalse("no legacy ERROR: null", log.contains(bfac("SubmissionWorker.ErrorPrefix", (Object) null)));
        Thread.sleep(500);
        assertEquals("no segment after the end", segments, server.segmentCount());
        click(window, BfacDialog.CLOSE_WIDGET_ID);
        closeBfacWindow();
        System.out.println("T114 cancel (DV-143): " + segments + " segments, the log ends with \"" + last + "\"");
    }

    /** A 401 during a submission: the legacy "session expired" message, then the login page. */
    @Test
    public void g_a401DuringASubmissionGoesBackToTheLogin() throws Exception {
        assumeTrue(ready);
        server.reset();
        server.unauthorizedFromHashBatch = 0;
        SWTBotShell window = openLoggedIn();
        checkBookmark(window, HASHES_BOOKMARK);
        setText(window, BfacDialog.NAME_WIDGET_ID, "T114 401");
        setChecked(window, BfacDialog.UPLOAD_FILES_WIDGET_ID, false);
        click(window, BfacDialog.CREATE_WIDGET_ID);
        SWTBotShell expired = waitForShell(bfac("BfacDialog.SessionExpiredTitle"));
        assertTrue(labels(expired).contains(bfac("BfacDialog.SessionExpired")));
        expired.bot().button(IDialogConstants.OK_LABEL).click();
        waitUntil("the login page", () -> page() == BfacDialog.Page.LOGIN);
        assertEquals(bfac("BfacDialog.SessionExpiredLoginAgain"), text(window, BfacDialog.LOGIN_STATUS_WIDGET_ID));
        assertFalse("the token is cleared", BfacHome.config().hasStoredCredentials());
        closeBfacWindow();
    }

    /**
     * With a submission running, File ▸ Exit and closing the main window ask
     * the legacy question: "No" keeps the application and the submission;
     * "Yes" (the handler of File ▸ Exit with a recording workbench, the close
     * handler of the window called directly) cancels it and lets the exit go
     * on. Without a submission nothing is asked.
     */
    @Test
    public void h_anExitWithASubmissionRunningAsksTheLegacyQuestion() throws Exception {
        assumeTrue(ready);
        MWindow mainWindow = findMainWindow();
        IWindowCloseHandler handler = ui(() -> mainWindow.getContext().get(IWindowCloseHandler.class));
        assertTrue("the close handler of the window asks first: " + handler,
                handler instanceof ExitConfirmation.WindowCloseHandler);

        // without a submission nothing is asked
        assertFalse(BfacSubmissionJob.isAnyActive());
        assertTrue("the window may close", closeWithoutQuestion(() -> handler.close(mainWindow)));
        AtomicInteger closes = new AtomicInteger();
        IWorkbench recording = recordingWorkbench(closes);
        assertTrue(closeWithoutQuestion(() -> {
            quit(recording, mainWindow);
            return true;
        }));
        assertEquals("File > Exit closes the workbench", 1, closes.get());

        server.reset();
        server.segmentSize = 4 * 1024;
        server.segmentGate = new CountDownLatch(1);
        SWTBotShell window = openLoggedIn();
        startUploadSubmission(window, "T114 exit");
        waitUntil("a segment is in flight", () -> server.inFlight() > 0);
        assertTrue(BfacSubmissionJob.isAnyActive());

        // File > Exit: "No"
        new SWTBotShell(MainWindow.shell()).menu().menu(Messages.getString("RcpMenu.File"))
                .menu(Messages.getString("RcpMenu.Exit")).click();
        answer(bfac("BfacDialog.AppCloseUploadInProgressConfirm"), IDialogConstants.NO_LABEL);
        assertTrue("\"No\" keeps the submission", BfacSubmissionJob.isAnyActive());
        assertFalse("and the application", ui(() -> MainWindow.shell().isDisposed()));

        // closing the main window: "No"
        assertTrue(BfacSubmissionJob.isAnyActive());
        UIThreadRunnable.asyncExec((VoidResult) () -> MainWindow.shell().close());
        answer(bfac("BfacDialog.AppCloseUploadInProgressConfirm"), IDialogConstants.NO_LABEL);
        assertTrue("\"No\" keeps the submission", BfacSubmissionJob.isAnyActive());
        assertTrue("and the window", ui(() -> !MainWindow.shell().isDisposed() && MainWindow.shell().isVisible()));

        // the close handler called directly: "Yes" cancels and lets the close go on
        AtomicReference<Boolean> closed = new AtomicReference<>();
        UIThreadRunnable.asyncExec((VoidResult) () -> closed.set(handler.close(mainWindow)));
        answer(bfac("BfacDialog.AppCloseUploadInProgressConfirm"), IDialogConstants.YES_LABEL);
        waitUntil("the handler answers", () -> closed.get() != null);
        assertTrue("\"Yes\": the window may close", closed.get());
        server.segmentGate.countDown();
        waitUntil("the submission is cancelled", () -> !BfacSubmissionJob.isAnyActive());
        waitForTheEnd(window);
        assertTrue(lastLine(log(window)).endsWith(" " + bfac("SubmissionWorker.OperationCancelled")));

        // File > Exit with a recording workbench: "Yes" cancels and closes it
        click(window, BfacDialog.CLOSE_WIDGET_ID);
        server.segmentGate = new CountDownLatch(1);
        startUploadSubmission(window, "T114 exit yes");
        waitUntil("a segment is in flight", () -> server.inFlight() > 0);
        closes.set(0);
        UIThreadRunnable.asyncExec((VoidResult) () -> quit(recording, mainWindow));
        answer(bfac("BfacDialog.AppCloseUploadInProgressConfirm"), IDialogConstants.YES_LABEL);
        waitUntil("the workbench is closed", () -> closes.get() == 1);
        server.segmentGate.countDown();
        waitUntil("the submission is cancelled", () -> !BfacSubmissionJob.isAnyActive());
        waitForTheEnd(window);
        click(window, BfacDialog.CLOSE_WIDGET_ID);
        closeBfacWindow();
        System.out.println("T114 exit: File > Exit and the window close asked \""
                + bfac("BfacDialog.UploadInProgressTitle") + "\"; No kept the submission, Yes cancelled it");
    }

    /** Closing the BFAC window while a submission runs asks the legacy question of the window. */
    @Test
    public void i_closingTheWindowWithASubmissionRunningAsks() throws Exception {
        assumeTrue(ready);
        server.reset();
        server.segmentSize = 4 * 1024;
        server.segmentGate = new CountDownLatch(1);
        SWTBotShell window = openLoggedIn();
        startUploadSubmission(window, "T114 close");
        waitUntil("a segment is in flight", () -> server.inFlight() > 0);

        UIThreadRunnable.asyncExec((VoidResult) () -> window.widget.close());
        answer(bfac("BfacDialog.UploadInProgressConfirm"), IDialogConstants.NO_LABEL);
        assertTrue("\"No\" keeps the window", ui(() -> !window.widget.isDisposed()));
        assertTrue(BfacSubmissionJob.isAnyActive());

        UIThreadRunnable.asyncExec((VoidResult) () -> window.widget.close());
        answer(bfac("BfacDialog.UploadInProgressConfirm"), IDialogConstants.YES_LABEL);
        waitUntil("the window closes", () -> ui(() -> window.widget.isDisposed()));
        server.segmentGate.countDown();
        waitUntil("the submission is cancelled", () -> !BfacSubmissionJob.isAnyActive());
        assertNull(ui(BfacDialog::current));
    }

    /** An unreachable server is told, and the window does not open. */
    @Test
    public void j_anUnreachableServerIsToldAndNothingOpens() throws Exception {
        assumeTrue(ready);
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        String unreachable = "http://127.0.0.1:" + closedPort + "/";
        configure(true, unreachable, 3);
        try {
            SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
            table.contextMenu(legacy("MenuClass.OpenBfacClient")).click();
            SWTBotShell told = waitForShell(bfac("BfacDialog.ServerUnreachableTitle"));
            assertTrue(labels(told).contains(bfac("BfacDialog.ServerUnreachable", unreachable)));
            told.bot().button(IDialogConstants.OK_LABEL).click();
            waitUntil("the warning closes", () -> !told.isOpen());
            assertNull("nothing opens", ui(BfacDialog::current));
        } finally {
            configure(true, server.baseUrl(), 3);
        }
    }

    // ---- the window ----

    /** Opens the window from the menu of the results table, the base URL checked to be the loopback first. */
    private SWTBotShell openTheWindow() throws Exception {
        String baseUrl = bfacConfig().getBaseUrl();
        assertTrue("the client goes to the loopback only: " + baseUrl,
                InetAddress.getByName(URI.create(baseUrl).getHost()).isLoopbackAddress());
        ui(() -> parts().showPart(RESULTS_PART, PartState.ACTIVATE));
        SWTBotTable table = bot.tableWithId(TABLE_ID);
        table.contextMenu(legacy("MenuClass.OpenBfacClient")).click();
        SWTBotShell window = waitForShell(bfac("BfacDialog.Title"));
        waitUntil("the window is the one of the client", () -> ui(() -> BfacDialog.current() != null
                && BfacDialog.current().getShell() == window.widget && window.widget.isVisible()));
        assertEquals(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/", ui(() -> BfacDialog.current().baseUrl()));
        return window;
    }

    /** Opens the window and logs in when it shows the login page. */
    private SWTBotShell openLoggedIn() throws Exception {
        SWTBotShell window = openTheWindow();
        waitUntil("a page settles", () -> page() != null);
        if (page() == BfacDialog.Page.LOGIN) {
            logIn(window);
        }
        waitUntil("the categories are listed", () -> comboItems(window, BfacDialog.CATEGORY_WIDGET_ID).size() == 3);
        return window;
    }

    private static void logIn(SWTBotShell window) {
        setText(window, BfacDialog.USERNAME_WIDGET_ID, FakeBfacServer.USER);
        setText(window, BfacDialog.PASSWORD_WIDGET_ID, FakeBfacServer.PASSWORD);
        click(window, BfacDialog.LOGIN_WIDGET_ID);
        waitUntil("the submission page", () -> page() == BfacDialog.Page.SUBMISSION);
    }

    /** A new submission that uploads the files of the upload bookmark. */
    private static void startUploadSubmission(SWTBotShell window, String name) {
        select(window, BfacDialog.NEW_SUBMISSION_WIDGET_ID);
        checkBookmark(window, UPLOAD_BOOKMARK);
        setText(window, BfacDialog.NAME_WIDGET_ID, name);
        setChecked(window, BfacDialog.UPLOAD_FILES_WIDGET_ID, true);
        click(window, BfacDialog.CREATE_WIDGET_ID);
        waitUntil("the progress page", () -> page() == BfacDialog.Page.PROGRESS);
    }

    /** Waits until the submission ended: "Close" enabled. */
    private static void waitForTheEnd(SWTBotShell window) {
        waitUntil("the submission ends", () -> enabled(window, BfacDialog.CLOSE_WIDGET_ID));
    }

    private static void logOutOfTheClient() {
        BfacConfig config = BfacHome.config();
        config.clearCredentials();
        config.saveConfig(new JsonObject());
    }

    private static BfacDialog.Page page() {
        return ui(() -> BfacDialog.current() == null ? null : BfacDialog.current().currentPage());
    }

    /** Closes the BFAC window when it is open (no submission may run). */
    private static void closeBfacWindow() {
        Shell shell = ui(() -> BfacDialog.current() == null ? null : BfacDialog.current().getShell());
        if (shell != null) {
            UIThreadRunnable.asyncExec((VoidResult) () -> {
                if (!shell.isDisposed()) {
                    shell.close();
                }
            });
            waitUntil("the BFAC window closes", () -> ui(shell::isDisposed));
        }
    }

    /** Answers the question with {@code message} by {@code button} (a JFace label, with its mnemonic). */
    private void answer(String message, String button) {
        SWTBotShell question = waitForShell(bfac("BfacDialog.UploadInProgressTitle"));
        assertTrue("the legacy question: " + labels(question), labels(question).contains(message));
        String wanted = button.replace("&", "");
        Button found = ui(() -> findButton(question.widget, wanted));
        assertNotNull("the question has the button " + wanted, found);
        UIThreadRunnable.asyncExec((VoidResult) () -> {
            if (!found.isDisposed()) {
                found.notifyListeners(SWT.Selection, new org.eclipse.swt.widgets.Event());
            }
        });
        waitUntil("the question closes", () -> !question.isOpen());
    }

    private static Button findButton(Composite parent, String text) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Button button && text.equals(button.getText().replace("&", ""))) {
                return button;
            }
            if (child instanceof Composite composite) {
                Button found = findButton(composite, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Runs {@code action} on the UI thread and checks that no question was asked. */
    private boolean closeWithoutQuestion(java.util.concurrent.Callable<Boolean> action) {
        AtomicReference<Object> result = new AtomicReference<>();
        UIThreadRunnable.asyncExec((VoidResult) () -> {
            try {
                result.set(action.call());
            } catch (Exception e) {
                result.set(e);
            }
        });
        waitUntil("the action answers", () -> result.get() != null);
        assertFalse("no question without a submission: " + result.get(), result.get() instanceof Exception);
        assertTrue("no question shell", ui(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (ExitConfirmation.DIALOG_WIDGET_ID.equals(shell.getData(SWTBOT_KEY)) && !shell.isDisposed()) {
                    return false;
                }
            }
            return true;
        }));
        return (Boolean) result.get();
    }

    /**
     * Runs the handler of File ▸ Exit ({@code iped.rcp.app.handlers.QuitHandler},
     * a package the application bundle does not export) with {@code workbench}.
     */
    private static void quit(IWorkbench workbench, MWindow window) {
        try {
            Class<?> type = org.eclipse.core.runtime.Platform.getBundle("iped.rcp.app")
                    .loadClass("iped.rcp.app.handlers.QuitHandler");
            Object handler = type.getConstructor().newInstance();
            type.getMethod("execute", IWorkbench.class, MWindow.class).invoke(handler, workbench, window);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("File > Exit could not run", e);
        }
    }

    /** A workbench that only counts its {@code close()}. */
    private static IWorkbench recordingWorkbench(AtomicInteger closes) {
        return (IWorkbench) Proxy.newProxyInstance(IWorkbench.class.getClassLoader(),
                new Class<?>[] { IWorkbench.class }, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "close":
                            closes.incrementAndGet();
                            return Boolean.TRUE;
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "recording workbench";
                        default:
                            return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                    }
                });
    }

    // ---- widgets of the window ----

    private static <T extends Widget> T widget(SWTBotShell window, String id, Class<T> type) {
        Widget found = ui(() -> find(window.widget, id));
        assertNotNull("no widget " + id, found);
        return type.cast(found);
    }

    private static Widget find(Composite parent, String id) {
        for (Control child : parent.getChildren()) {
            if (id.equals(child.getData(SWTBOT_KEY))) {
                return child;
            }
            if (child instanceof Composite composite) {
                Widget found = find(composite, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String text(SWTBotShell window, String id) {
        Widget widget = widget(window, id, Widget.class);
        return ui(() -> {
            if (widget instanceof Text text) {
                return text.getText();
            }
            if (widget instanceof Label label) {
                return label.getText();
            }
            if (widget instanceof Button button) {
                return button.getText();
            }
            return String.valueOf(widget);
        });
    }

    private static void setText(SWTBotShell window, String id, String value) {
        Text text = widget(window, id, Text.class);
        ui(() -> {
            text.setText(value);
            text.notifyListeners(SWT.Modify, new org.eclipse.swt.widgets.Event());
        });
    }

    /** A click on a button as SWT delivers it: the selection event, on the UI thread. */
    private static void click(SWTBotShell window, String id) {
        Button button = widget(window, id, Button.class);
        waitUntil(id + " is enabled", () -> ui(button::isEnabled));
        UIThreadRunnable.asyncExec((VoidResult) () -> {
            if (!button.isDisposed() && button.isEnabled()) {
                button.notifyListeners(SWT.Selection, new org.eclipse.swt.widgets.Event());
            }
        });
        // the click ran (or opened a modal dialog that runs its own loop)
        UIThreadRunnable.syncExec((VoidResult) () -> {
        });
    }

    /** Chooses a radio button as a click does (it and its sibling updated, then the selection). */
    private static void select(SWTBotShell window, String id) {
        Button radio = widget(window, id, Button.class);
        ui(() -> {
            for (Control sibling : radio.getParent().getChildren()) {
                if (sibling instanceof Button other && (other.getStyle() & SWT.RADIO) != 0) {
                    other.setSelection(other == radio);
                }
            }
            radio.notifyListeners(SWT.Selection, new org.eclipse.swt.widgets.Event());
        });
    }

    private static void setChecked(SWTBotShell window, String id, boolean value) {
        Button check = widget(window, id, Button.class);
        ui(() -> {
            check.setSelection(value);
            check.notifyListeners(SWT.Selection, new org.eclipse.swt.widgets.Event());
        });
    }

    private static boolean checked(SWTBotShell window, String id) {
        Button check = widget(window, id, Button.class);
        return ui(check::getSelection);
    }

    private static boolean enabled(SWTBotShell window, String id) {
        Control control = widget(window, id, Control.class);
        return ui(() -> !control.isDisposed() && control.isEnabled());
    }

    private static List<String> comboItems(SWTBotShell window, String id) {
        Combo combo = widget(window, id, Combo.class);
        return ui(() -> List.of(combo.getItems()));
    }

    private static String comboText(SWTBotShell window, String id) {
        Combo combo = widget(window, id, Combo.class);
        return ui(combo::getText);
    }

    private static void selectCombo(SWTBotShell window, String id, int index) {
        Combo combo = widget(window, id, Combo.class);
        ui(() -> {
            combo.select(index);
            combo.notifyListeners(SWT.Selection, new org.eclipse.swt.widgets.Event());
        });
    }

    private static Table bookmarkTable(SWTBotShell window) {
        return widget(window, BfacDialog.BOOKMARKS_WIDGET_ID, Table.class);
    }

    /** The rows of the bookmark table with their colors, in order. */
    private static Map<String, Integer> rowColors(SWTBotShell window) {
        Table table = bookmarkTable(window);
        return ui(() -> {
            Map<String, Integer> rows = new LinkedHashMap<>();
            for (TableItem item : table.getItems()) {
                rows.put(item.getText(1), (Integer) item.getData(BfacDialog.BOOKMARK_COLOR_KEY));
            }
            return rows;
        });
    }

    /** The color at the center of the icon of a bookmark row, {@code 0xRRGGBB}. */
    private static int iconCenter(SWTBotShell window, String name) {
        Table table = bookmarkTable(window);
        return ui(() -> {
            for (TableItem item : table.getItems()) {
                if (name.equals(item.getText(1))) {
                    Image image = item.getImage(1);
                    ImageData data = image.getImageData();
                    RGB rgb = data.palette.getRGB(data.getPixel(data.width / 2, data.height / 2));
                    return rgb.red << 16 | rgb.green << 8 | rgb.blue;
                }
            }
            return -1;
        });
    }

    private static List<String> checkedRows(SWTBotShell window) {
        Table table = bookmarkTable(window);
        return ui(() -> {
            List<String> checked = new ArrayList<>();
            for (TableItem item : table.getItems()) {
                if (item.getChecked()) {
                    checked.add(item.getText(1));
                }
            }
            return checked;
        });
    }

    private static void checkBookmark(SWTBotShell window, String name) {
        Table table = bookmarkTable(window);
        ui(() -> {
            for (TableItem item : table.getItems()) {
                item.setChecked(name.equals(item.getText(1)));
            }
        });
    }

    private static String checkHeader(SWTBotShell window) {
        Table table = bookmarkTable(window);
        return ui(() -> table.getColumn(0).getText());
    }

    private static void clickCheckHeader(SWTBotShell window) {
        Table table = bookmarkTable(window);
        ui(() -> table.getColumn(0).notifyListeners(SWT.Selection, new org.eclipse.swt.widgets.Event()));
    }

    /** The log of the progress page, with the line ends of the code ({@code Text} on win32 gives CRLF). */
    private static String log(SWTBotShell window) {
        return text(window, BfacDialog.LOG_WIDGET_ID).replace("\r\n", "\n");
    }

    private static String lastLine(String log) {
        String[] lines = log.strip().split("\n");
        return lines[lines.length - 1];
    }

    private static List<String> labels(SWTBotShell shell) {
        return ui(() -> {
            List<String> texts = new ArrayList<>();
            collectLabels(shell.widget, texts);
            return texts;
        });
    }

    private static void collectLabels(Composite parent, List<String> texts) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Label label) {
                texts.add(label.getText());
            }
            if (child instanceof Composite composite) {
                collectLabels(composite, texts);
            }
        }
    }

    // ---- menus ----

    /** The SWTBot ids of the items of a menu, in order (its {@code SWT.Show} ran). */
    private static List<String> menuIds(SWTBotRootMenu menu) {
        try {
            return ui(() -> {
                List<String> ids = new ArrayList<>();
                for (MenuItem item : menu.widget.getItems()) {
                    ids.add(String.valueOf(item.getData(SWTBOT_KEY)));
                }
                return ids;
            });
        } finally {
            menu.hide();
        }
    }

    private static String menuText(SWTBotRootMenu menu, String id) {
        try {
            return ui(() -> {
                for (MenuItem item : menu.widget.getItems()) {
                    if (id.equals(item.getData(SWTBOT_KEY))) {
                        return item.getText();
                    }
                }
                return null;
            });
        } finally {
            menu.hide();
        }
    }

    private List<String> galleryMenuIds() {
        ui(() -> parts().showPart(GALLERY_PART, PartState.ACTIVATE));
        try {
            waitUntil("the gallery is on the screen", () -> gallery() != null);
            return menuIds(new SWTBotCanvas(gallery()).contextMenu());
        } finally {
            ui(() -> parts().showPart(RESULTS_PART, PartState.ACTIVATE));
        }
    }

    private static Gallery gallery() {
        return ui(() -> {
            Shell shell = MainWindow.find();
            return shell == null ? null : findGallery(shell);
        });
    }

    private static Gallery findGallery(Composite parent) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery gallery && GalleryPart.GALLERY_WIDGET_ID.equals(child.getData(SWTBOT_KEY))
                    && child.isVisible()) {
                return gallery;
            }
            if (child instanceof Composite composite) {
                Gallery found = findGallery(composite);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // ---- the case ----

    /**
     * Chooses the items of the bookmarks of the test, in the order of the
     * case: {@value #HASH_ITEMS} files with a hash for the hashes, and, for
     * the uploads, the first two readable files of up to half a segment, then
     * three readable files of 1.5 to 5 segments after them.
     */
    private static void chooseItems(IPEDMultiSource source) throws Exception {
        int max = source.getReader().maxDoc();
        List<IItemId> small = new ArrayList<>();
        List<IItemId> large = new ArrayList<>();
        // the uploads are told apart by name on the server: no two with one name
        java.util.Set<String> uploadNames = new java.util.HashSet<>();
        for (int luceneId = 0; luceneId < max && (hashItems.size() < HASH_ITEMS || large.size() < 3); luceneId++) {
            IItemId id = source.getItemId(luceneId);
            if (id == null || id.getId() < 0) {
                // a document that is not an item of the case
                continue;
            }
            IItem item = source.getItemByItemId(id);
            if (item == null || item.isDir() || item.getName() == null || item.getName().isBlank()
                    || item.getLength() == null || item.getLength() <= 0 || !hasHash(item)) {
                continue;
            }
            long length = item.getLength();
            boolean newName = !uploadNames.contains(item.getName());
            if (small.size() < 2 && newName && length <= SEGMENT_SIZE / 2 && readable(item, id)) {
                small.add(id);
                uploadNames.add(item.getName());
            } else if (small.size() == 2 && large.size() < 3 && newName && length >= SEGMENT_SIZE * 3 / 2
                    && length <= SEGMENT_SIZE * 5 && readable(item, id)) {
                large.add(id);
                uploadNames.add(item.getName());
            } else if (hashItems.size() < HASH_ITEMS) {
                hashItems.add(id);
            }
        }
        if (small.size() == 2 && large.size() == 3) {
            uploadItems.addAll(small);
            uploadItems.addAll(large);
        }
    }

    /** Whether the content of the item reads in full (kept for the comparison). */
    private static boolean readable(IItem item, IItemId id) {
        try (InputStream in = item.getBufferedInputStream()) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == item.getLength()) {
                uploadContents.put(id, bytes);
                return true;
            }
        } catch (Exception e) {
            // not readable here: another item
        }
        return false;
    }

    private static boolean hasHash(IItem item) {
        for (String key : List.of("md5", "sha-1", "sha-256")) {
            Object value = item.getExtraAttribute(key);
            if (value != null && !value.toString().isEmpty()) {
                return true;
            }
        }
        return item.getHash() != null && !item.getHash().isEmpty();
    }

    /** The hashes the legacy worker sends for the items ({@code extractHashInfo}), sorted. */
    private static List<String> expectedHashes(List<IItemId> ids) {
        IPEDMultiSource source = service(ICaseSessionManager.class).getSession().getSource();
        List<String> hashes = new ArrayList<>();
        for (IItemId id : ids) {
            IItem item = source.getItemByItemId(id);
            Object sha1 = item.getExtraAttribute("sha-1");
            String sha1Text = sha1 != null ? sha1.toString().toLowerCase()
                    : item.getHash() != null && !item.getHash().isEmpty() ? item.getHash().toLowerCase() : null;
            hashes.add(item.getName() + "|" + item.getLength() + "|" + lower(item.getExtraAttribute("md5")) + "|"
                    + sha1Text + "|" + lower(item.getExtraAttribute("sha-256")) + "|"
                    + lower(item.getExtraAttribute("edonkey")));
        }
        Collections.sort(hashes);
        return hashes;
    }

    /** The hashes the server received, as {@link #expectedHashes}, sorted. */
    private static List<String> sentHashes() {
        List<String> hashes = new ArrayList<>();
        synchronized (server.hashes) {
            for (JsonObject hash : server.hashes) {
                hashes.add(hash.getAsJsonArray("filenames").get(0).getAsString() + "|"
                        + hash.get("file_size").getAsLong() + "|" + field(hash, "md5") + "|" + field(hash, "sha1")
                        + "|" + field(hash, "sha256") + "|" + field(hash, "ed2k"));
            }
        }
        Collections.sort(hashes);
        return hashes;
    }

    private static String field(JsonObject hash, String name) {
        return hash.has(name) ? hash.get(name).getAsString() : null;
    }

    private static String lower(Object value) {
        return value == null ? null : value.toString().toLowerCase();
    }

    private static Map<String, byte[]> contentsByName() {
        IPEDMultiSource source = service(ICaseSessionManager.class).getSession().getSource();
        Map<String, byte[]> byName = new TreeMap<>();
        for (Map.Entry<IItemId, byte[]> entry : uploadContents.entrySet()) {
            if (uploadItems.contains(entry.getKey())) {
                byName.put(source.getItemByItemId(entry.getKey()).getName(), entry.getValue());
            }
        }
        return byName;
    }

    private static List<ItemId> toRcp(List<IItemId> ids) {
        List<ItemId> items = new ArrayList<>();
        for (IItemId id : ids) {
            items.add(new ItemId(id.getSourceId(), id.getId()));
        }
        return items;
    }

    // ---- configuration, services, waits ----

    private static BFACClientConfig bfacConfig() {
        BFACClientConfig config = ConfigurationManager.get().findObject(BFACClientConfig.class);
        assertNotNull("the case configuration has the BFAC client", config);
        return config;
    }

    /** The BFAC configuration of the case, changed in memory only. */
    private static void configure(boolean enabled, String baseUrl, int maxConcurrentUploads) {
        UTF8Properties properties = new UTF8Properties();
        properties.setProperty("enableBFACClient", String.valueOf(enabled));
        properties.setProperty("baseUrl", baseUrl);
        properties.setProperty("maxConcurrentUploads", String.valueOf(maxConcurrentUploads));
        bfacConfig().processProperties(properties);
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        return String.format("%.1f MB", bytes / (1024.0 * 1024));
    }

    private static String bfac(String key, Object... args) {
        return iped.bfac.localization.Messages.getString(key, args);
    }

    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private SWTBotShell waitForShell(String title) {
        AtomicReference<Shell> found = new AtomicReference<>();
        waitUntil("the shell \"" + title + "\"", () -> {
            found.set(ui(() -> {
                for (Shell shell : Display.getDefault().getShells()) {
                    if (!shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())) {
                        return shell;
                    }
                }
                return null;
            }));
            return found.get() != null;
        });
        return new SWTBotShell(found.get());
    }

    private static MWindow findMainWindow() {
        return ui(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow window) {
                    return window;
                }
            }
            return null;
        });
    }

    private static EPartService parts() {
        MWindow window = findMainWindow();
        return window.getContext().get(EPartService.class);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(BfacClientTest.class).getBundleContext();
        ServiceReference<T> reference = context.getServiceReference(type);
        T service = reference != null ? context.getService(reference) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    private static <T> T ui(java.util.function.Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static void ui(Runnable runnable) {
        UIThreadRunnable.syncExec((VoidResult) runnable::run);
    }

    private static void waitUntil(String what, BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out: " + what);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted: " + what, e);
            }
        }
    }

    /** File names with their size, SHA-256 and time, or nothing when the folder does not exist. */
    private static Map<String, String> snapshot(Path folder) throws Exception {
        Map<String, String> state = new TreeMap<>();
        if (!Files.exists(folder)) {
            state.put("<exists>", "false");
            return state;
        }
        state.put("<exists>", "true");
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                byte[] bytes = Files.readAllBytes(path);
                state.put(folder.relativize(path).toString(),
                        bytes.length + ":" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                                + ":" + Files.getLastModifiedTime(path).toMillis());
            }
        }
        return state;
    }

    private interface Step {
        void run() throws Exception;
    }

    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Throwable e) {
            failures.add(e);
        }
    }
}
