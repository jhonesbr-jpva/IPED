package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.junit.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.web.BrowserDataFolder;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.viewers.web.ContentServer.Content;
import iped.rcp.viewers.web.WebSurface;

/**
 * Task T128 (1/2; research R15; user decisions DS-03 (a), DS-04 (a) and
 * DS-06(d) of 2026-12-08; inventory VW-10 and VW-29): the web engine of the
 * SWT {@code Browser} in the workbench under test, as the suites run it (on
 * Windows, often with the desktop locked) — the go/no-go of the WebView2 of
 * the Windows half of spike S1 (research R15.11):
 * <ul>
 * <li>{@link BrowserFactory} makes a {@code Browser} of the engine of the
 * platform (Edge WebView2 on Windows, WebKitGTK on Linux) whose page, served
 * by the local delivery ({@link ContentServer}) under the policy of the
 * viewers without page scripts, runs only the script of its nonce, reports
 * the blocked inline script and remote image through
 * {@code securitypolicyviolation}, calls a {@link BrowserFunction} and
 * answers {@code execute} and {@code evaluate}; on Windows, a
 * {@code PrintWindow} capture with {@code PW_RENDERFULLCONTENT} shows the
 * page, before and after {@code execute} repaints it (the manual legs and the
 * evidence capture the windows so);</li>
 * <li>the bundle of the viewers reaches {@code com.sun.net.httpserver}
 * (module {@code jdk.httpserver}) through the boot delegation of the
 * product;</li>
 * <li>the data folder of WebView2 is the one of the harness
 * ({@code -Diped.rcp.webview.dir}, {@code target/webview}), never the
 * {@code ~/.iped/webview} of the user nor the default
 * {@code %LOCALAPPDATA%\<application>} of SWT;</li>
 * <li>without an engine (the hook {@link BrowserFactory#FORCE_FAILURE_PROP}
 * forces the {@code SWTError} of a missing runtime) the surface shows the
 * localized notice, the text and "Open externally", logs one WARN, and the
 * product stays up; a surface also degrades later, when the delivery cannot
 * start;</li>
 * <li>the viewer coordinator opens the stamp of the input it shows and
 * retires the stamp of a superseded input when it releases it: the delivery
 * then answers 404 and refuses content for it.</li>
 * </ul>
 * The veto of navigation, the pop-ups, the injection in the head, the shims,
 * the theme and the zero requests of a page come with the second half of the
 * task. The class creates its own shells, disposed at the end of each test,
 * and changes the shared selection of the workbench in the coordinator leg.
 */
public class WebContentSafetyTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebContentSafetyTest.class);

    private static final String RESULTS_PART_ID = "iped.rcp.views.part.results"; //$NON-NLS-1$
    private static final long LOAD_TIMEOUT_MS = 60_000;
    /** Stamps of the pages of this class, far above the stamps of the coordinators. */
    private static final long PAGE_STAMP = 900_000_000_000_000_101L;
    /** {@code PrintWindow} flag that renders the DirectComposition content of the window (Windows 8.1+). */
    private static final int PW_RENDERFULLCONTENT = 2;
    private static final RGB GREEN = new RGB(0, 180, 0);
    private static final RGB RED = new RGB(200, 0, 0);

    private static final boolean WINDOWS = "win32".equals(SWT.getPlatform()); //$NON-NLS-1$

    // ------------------------------------------------------------------
    // go/no-go of the engine (spike S1, Windows half)

    @Test
    public void theEngineRendersAPageOfTheDeliveryAndRunsTheBridgesUnderItsPolicy() throws Exception {
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        Shell shell = ui(() -> newShell("T128 S1"));
        try {
            long created = System.nanoTime();
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            long createMs = (System.nanoTime() - created) / 1_000_000;
            assertFalse("the engine of the platform is missing: " + ui(surface::noticeText), ui(surface::isDegraded));
            Browser browser = surface.browser();
            String type = ui(browser::getBrowserType);
            assertEquals("the web engine of the platform", WINDOWS ? "edge" : "webkit", type);
            ui(() -> {
                new BrowserFunction(browser, "__ipedSpike") { //$NON-NLS-1$
                    @Override
                    public Object function(Object[] arguments) {
                        calls.add(Arrays.toString(arguments));
                        return "ok-" + (arguments.length > 0 ? arguments[0] : ""); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                };
                shell.open();
                return null;
            });

            String nonce = ContentServer.newNonce();
            ContentServer server = ContentServer.get();
            server.openStamp(PAGE_STAMP);
            assertTrue(server.publishDocument(PAGE_STAMP, Content.ofBytes(page(nonce).getBytes(StandardCharsets.UTF_8),
                    "text/html"), ContentServer.cspWithoutPageScripts(nonce)));
            URI uri = server.documentUri(PAGE_STAMP);
            long navigated = System.nanoTime();
            ui(() -> browser.setUrl(uri.toString()));
            waitFor("the page of the delivery loads and runs its nonce script",
                    () -> "complete".equals(eval(browser, "return document.readyState;")) //$NON-NLS-1$ //$NON-NLS-2$
                            && Boolean.TRUE.equals(eval(browser, "return window.__nonceRan === true;")), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            long loadMs = (System.nanoTime() - navigated) / 1_000_000;

            assertEquals("evaluate reads the page", "T128 S1", eval(browser, "return document.title;")); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("the inline script without the nonce is blocked by the policy", "undefined", //$NON-NLS-1$
                    eval(browser, "return typeof window.__inlineRan;")); //$NON-NLS-1$
            Object atParse = eval(browser, "return window.__atParse;"); //$NON-NLS-1$
            waitFor("the policy reports the blocked script and image", () -> {
                Object count = eval(browser, "return window.__violations.length;"); //$NON-NLS-1$
                return count instanceof Number number && number.intValue() >= 2;
            }, 15_000);
            Object violations = eval(browser, "return window.__violations.join(' | ');"); //$NON-NLS-1$
            assertTrue("a script-src violation: " + violations, String.valueOf(violations).contains("script-src")); //$NON-NLS-1$
            assertTrue("an img-src violation of the remote image: " + violations,
                    String.valueOf(violations).contains("img-src")); //$NON-NLS-1$

            // a BrowserFunction called by a script of the page after the load, under the policy
            assertTrue(ui(() -> browser.execute("window.__later = window.__callLater();"))); //$NON-NLS-1$
            waitFor("the BrowserFunction answers a page script", () -> "ok-later".equals( //$NON-NLS-1$
                    eval(browser, "return window.__later === undefined ? null : String(window.__later);")), 15_000); //$NON-NLS-1$
            assertTrue("the Java side got the call: " + calls, calls.contains("[later, 7.0]")); //$NON-NLS-1$

            String capture = "not captured (Windows only)"; //$NON-NLS-1$
            if (WINDOWS) {
                RGB[] seen = new RGB[1];
                waitFor("a PrintWindow capture shows the green page", () -> {
                    seen[0] = centerOfWindowCapture(shell, PW_RENDERFULLCONTENT);
                    return near(seen[0], GREEN);
                }, 20_000);
                RGB legacyPrint = ui(() -> centerOfControlPrint(shell));
                assertTrue(ui(() -> browser.execute(
                        "document.getElementById('box').style.background='rgb(200,0,0)';"))); //$NON-NLS-1$
                waitFor("the capture follows a repaint made by execute", () -> {
                    seen[0] = centerOfWindowCapture(shell, PW_RENDERFULLCONTENT);
                    return near(seen[0], RED);
                }, 20_000);
                capture = "PrintWindow(PW_RENDERFULLCONTENT) green then red; Control.print (PrintWindow flags 0) " //$NON-NLS-1$
                        + legacyPrint;
            }
            LOGGER.info("T128 S1: engine {} runtime {} created in {} ms, page loaded in {} ms; BrowserFunction at parse"
                    + " time: {}; violations: {}; Java calls: {}; capture: {}", type,
                    System.getProperty("org.eclipse.swt.browser.EdgeVersion", "-"), createMs, loadMs, atParse, //$NON-NLS-1$ //$NON-NLS-2$
                    violations, calls, capture);
        } finally {
            ContentServer.get().retireStamp(PAGE_STAMP);
            dispose(shell);
        }
    }

    @Test
    public void theBundleOfTheViewersReachesTheHttpServerOfTheJdk() throws Exception {
        Bundle viewers = FrameworkUtil.getBundle(ContentServer.class);
        assertNotNull("ContentServer comes from a bundle", viewers);
        assertEquals("iped.rcp.viewers", viewers.getSymbolicName()); //$NON-NLS-1$
        Class<?> type = viewers.loadClass("com.sun.net.httpserver.HttpServer"); //$NON-NLS-1$
        assertEquals("jdk.httpserver", type.getModule().getName()); //$NON-NLS-1$
        URI base = ContentServer.get().start();
        assertEquals("127.0.0.1", base.getHost()); //$NON-NLS-1$
        assertTrue(ContentServer.get().isRunning());
        LOGGER.info("T128 S1: com.sun.net.httpserver from {} through bundle {}; delivery on port {}",
                type.getClassLoader() == null ? "boot" : type.getClassLoader().getName(), viewers.getBundleId(), //$NON-NLS-1$
                base.getPort());
    }

    @Test
    public void theDataFolderOfTheEngineIsTheOneOfTheHarness() throws Exception {
        assumeTrue("WebKitGTK keeps the default XDG folders (the Linux leg is T154)", WINDOWS);
        String override = System.getProperty(BrowserDataFolder.FOLDER_PROP);
        assertNotNull("the argLine of the harness moves the folder (-D" + BrowserDataFolder.FOLDER_PROP + ")",
                override);
        Path harness = Path.of(override).toAbsolutePath().normalize();
        Path userFolder = Path.of(System.getProperty("user.home"), ".iped", "webview").toAbsolutePath().normalize(); //$NON-NLS-1$ //$NON-NLS-2$
        assertNotEquals("the harness never uses the folder of the user", userFolder, harness);
        assertTrue("the folder of the harness is in target/: " + harness,
                harness.toString().replace('\\', '/').contains("/target/")); //$NON-NLS-1$
        assertEquals("the life cycle set the data folder of WebView2 before the first Browser", harness.toString(),
                System.getProperty(BrowserDataFolder.EDGE_DATA_DIR_PROP));
        assertEquals(harness, BrowserDataFolder.folder());

        String appName = ui(Display::getAppName);
        String localAppData = System.getenv("LOCALAPPDATA"); //$NON-NLS-1$
        Path swtDefault = localAppData == null || appName == null ? null
                : Path.of(localAppData, appName.replaceAll("[\\\\/:*?\"<>|]", "_"), BrowserDataFolder.EDGE_PROFILE_FOLDER); //$NON-NLS-1$ //$NON-NLS-2$
        boolean defaultBefore = swtDefault != null && Files.exists(swtDefault);
        boolean userBefore = Files.exists(userFolder.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER));

        Shell shell = ui(() -> newShell("T128 data folder"));
        try {
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assertFalse(ui(surface::isDegraded));
            ui(() -> {
                shell.open();
                surface.browser().setText("<html><body>data folder</body></html>"); //$NON-NLS-1$
                return null;
            });
            Path profile = harness.resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER);
            waitFor("WebView2 keeps its data in " + profile, () -> Files.isDirectory(profile), LOAD_TIMEOUT_MS);
            if (swtDefault != null && !defaultBefore) {
                assertFalse("nothing new in the default folder of SWT: " + swtDefault, Files.exists(swtDefault));
            }
            if (!userBefore) {
                assertFalse("nothing in the folder of the user", Files.exists(userFolder.resolve(
                        BrowserDataFolder.EDGE_PROFILE_FOLDER)));
            }
            LOGGER.info("T128 S1: WebView2 data in {} (default folder of SWT {} {}, user folder {})", profile,
                    swtDefault, defaultBefore ? "already there" : "not made", userBefore ? "already there" : "not made"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        } finally {
            dispose(shell);
        }
    }

    // ------------------------------------------------------------------
    // degraded viewer (VW-10, DV-85)

    @Test
    public void withoutAnEngineTheSurfaceShowsTheNoticeTheTextAndOpenExternally() throws Exception {
        String previous = System.getProperty(BrowserFactory.FORCE_FAILURE_PROP);
        System.setProperty(BrowserFactory.FORCE_FAILURE_PROP, "true"); //$NON-NLS-1$
        Shell shell = ui(() -> newShell("T128 degraded"));
        Shell second = ui(() -> newShell("T128 degraded 2"));
        AtomicInteger opened = new AtomicInteger();
        try (UiLogCapture log = UiLogCapture.start(BrowserFactory.class)) {
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assertTrue(ui(surface::isDegraded));
            assertNull(surface.browser());
            WebSurface other = ui(() -> BrowserFactory.create(second));
            assertTrue(ui(other::isDegraded));
            ui(() -> {
                surface.showDegradedText("T128 text of the item"); //$NON-NLS-1$
                surface.setOpenExternally(opened::incrementAndGet);
                shell.open();
                return null;
            });
            SWTBot bot = new SWTBot(shell);
            String notice = bot.labelWithId(WebSurface.NOTICE_ID).getText();
            assertEquals(Messages.getString("RcpWeb.RuntimeMissing"), notice); //$NON-NLS-1$
            assertFalse("a localized notice, not the key: " + notice, notice.startsWith("!")); //$NON-NLS-1$
            assertEquals(notice, ui(surface::noticeText));
            assertEquals("T128 text of the item", bot.textWithId(WebSurface.TEXT_ID).getText()); //$NON-NLS-1$
            assertEquals(Messages.getString("iped-viewer-messages", "HtmlViewer.OpenExternally"), //$NON-NLS-1$ //$NON-NLS-2$
                    bot.buttonWithId(WebSurface.OPEN_ID).getText());
            assertTrue(bot.buttonWithId(WebSurface.OPEN_ID).isEnabled());
            bot.buttonWithId(WebSurface.OPEN_ID).click();
            waitFor("Open externally runs the action of the viewer", () -> opened.get() == 1, 10_000);
            ui(() -> {
                surface.setOpenExternally(null);
                return null;
            });
            assertFalse("no item, no external open", bot.buttonWithId(WebSurface.OPEN_ID).isEnabled());

            long warnings = log.text().lines().filter(l -> l.startsWith("WARN") && l.contains("degraded viewer")) //$NON-NLS-1$ //$NON-NLS-2$
                    .count();
            assertTrue("one WARN per process at most, not one per surface: " + log.text(), warnings <= 1);
            // the product stays up
            Shell main = MainWindow.shell();
            assertFalse(ui(main::isDisposed));
            LOGGER.info("T128 degraded viewer: notice '{}', {} line(s) of the degraded viewer at the warning level in this"
                    + " test", notice, warnings);
        } finally {
            restore(BrowserFactory.FORCE_FAILURE_PROP, previous);
            dispose(shell);
            dispose(second);
        }
    }

    @Test
    public void aSurfaceDegradesWhenTheDeliveryCannotStart() throws Exception {
        Shell shell = ui(() -> newShell("T128 degrade later"));
        try {
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            ui(() -> {
                surface.degrade(new IOException("T128: the local delivery could not start")); //$NON-NLS-1$
                return null;
            });
            assertTrue(ui(surface::isDegraded));
            assertNull(surface.browser());
            assertTrue("the browser is disposed", ui(browser::isDisposed));
            assertNotNull(ui(surface::noticeText));
            Control[] children = ui(() -> ((org.eclipse.swt.widgets.Composite) surface.control()).getChildren());
            assertEquals("only the degraded viewer is left in the surface", 1, children.length);
        } finally {
            dispose(shell);
        }
    }

    // ------------------------------------------------------------------
    // stamps of the coordinator

    @Test
    public void theCoordinatorOpensTheStampOfTheShownItemAndRetiresItWhenItReleasesIt() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        MWindow window = findMainWindow();
        assertNotNull("main window model not found", window);
        ViewerLoadCoordinator coordinator = ui(() -> ViewerLoadCoordinator.forWindow(window));
        List<ItemId> items = firstFiles(2);
        assumeTrue("the case has two files", items.size() == 2);
        ContentServer server = ContentServer.get();

        select(window, items.get(0));
        long first = waitResolved(coordinator, items.get(0));
        assertTrue("the stamp of the shown input is open", server.isOpen(first));
        assertTrue("a viewer publishes its page under it", server.publishDocument(first,
                Content.ofBytes("<p>first</p>".getBytes(StandardCharsets.UTF_8), "text/html"), ContentServer.CSP_NONE)); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(200, status(server.documentUri(first)));

        select(window, items.get(1));
        long second = waitResolved(coordinator, items.get(1));
        assertNotEquals(first, second);
        assertTrue(server.isOpen(second));
        waitFor("the coordinator retires the stamp of the superseded input when it releases it",
                () -> !server.isOpen(first), ViewerLoadCoordinator.ITEM_RELEASE_DELAY_MS + 15_000);
        assertEquals("a released stamp answers 404", 404, status(server.documentUri(first)));
        assertFalse("and refuses later content", server.publishDocument(first,
                Content.ofBytes("<p>late</p>".getBytes(StandardCharsets.UTF_8), "text/html"), null)); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue("the shown input keeps its stamp", server.isOpen(second));
        LOGGER.info("T128 coordinator stamps: {} retired after its release, {} open", first, second);
    }

    // ------------------------------------------------------------------
    // helpers

    /** The page of the go/no-go leg: one nonce script, one blocked inline script, one blocked remote image. */
    private static String page(String nonce) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 S1</title>" //$NON-NLS-1$
                + "<style>html,body{margin:0;padding:0;height:100%;overflow:hidden;background:rgb(0,180,0)}" //$NON-NLS-1$
                + "#box{position:fixed;left:0;top:0;right:0;bottom:0;background:rgb(0,180,0)}</style>" //$NON-NLS-1$
                + "<script nonce=\"" + nonce + "\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "window.__violations=[];" //$NON-NLS-1$
                + "document.addEventListener('securitypolicyviolation',function(e){" //$NON-NLS-1$
                + "window.__violations.push(e.violatedDirective+' '+e.blockedURI);});" //$NON-NLS-1$
                + "window.__nonceRan=true;" //$NON-NLS-1$
                + "try{window.__atParse=String(__ipedSpike('parse',1));}catch(e){window.__atParse='error: '+e;}" //$NON-NLS-1$
                + "window.__callLater=function(){return __ipedSpike('later',7);};" //$NON-NLS-1$
                + "</script><script>window.__inlineRan=true;</script></head>" //$NON-NLS-1$
                + "<body><div id=\"box\"></div><img src=\"http://192.0.2.1/t128.png\" alt=\"\"></body></html>"; //$NON-NLS-1$
    }

    private static Shell newShell(String title) {
        Shell shell = new Shell(Display.getDefault(), SWT.SHELL_TRIM);
        shell.setText(title);
        shell.setLayout(new FillLayout());
        shell.setSize(640, 480);
        shell.setLocation(40, 40);
        return shell;
    }

    private static void dispose(Shell shell) {
        if (shell != null) {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                if (!shell.isDisposed()) {
                    shell.dispose();
                }
            });
        }
    }

    private static Object eval(Browser browser, String script) {
        return UIThreadRunnable.syncExec((Result<Object>) () -> browser.isDisposed() ? null : browser.evaluate(script));
    }

    /**
     * UI thread: the color at the center of a {@code PrintWindow} capture of
     * the whole window of {@code shell} (the browser fills its client area).
     * The image has the size of the shell in points, so its handle has the
     * size of the window in pixels at any scale, and its data, at 100%, has
     * the window center at its center.
     */
    private static RGB centerOfWindowCapture(Shell shell, int flags) {
        return UIThreadRunnable.syncExec((Result<RGB>) () -> {
            Point size = shell.getSize();
            Image image = new Image(shell.getDisplay(), size.x, size.y);
            try {
                GC gc = new GC(image);
                try {
                    long hdc = GC.class.getField("handle").getLong(gc); //$NON-NLS-1$
                    long hwnd = Control.class.getField("handle").getLong(shell); //$NON-NLS-1$
                    Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS"); //$NON-NLS-1$
                    Method printWindow = os.getMethod("PrintWindow", long.class, long.class, int.class); //$NON-NLS-1$
                    printWindow.invoke(null, hwnd, hdc, flags);
                } finally {
                    gc.dispose();
                }
                return centerColor(image.getImageData());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("PrintWindow of SWT not reachable: " + e, e);
            } finally {
                image.dispose();
            }
        });
    }

    /** UI thread: the center color of {@code Control.print} of the shell (SWT calls PrintWindow with flags 0). */
    private static RGB centerOfControlPrint(Shell shell) {
        Point size = shell.getSize();
        Image image = new Image(shell.getDisplay(), size.x, size.y);
        try {
            GC gc = new GC(image);
            try {
                shell.print(gc);
            } finally {
                gc.dispose();
            }
            return centerColor(image.getImageData());
        } finally {
            image.dispose();
        }
    }

    private static RGB centerColor(ImageData data) {
        return data.palette.getRGB(data.getPixel(data.width / 2, data.height / 2));
    }

    private static boolean near(RGB actual, RGB expected) {
        return actual != null && Math.abs(actual.red - expected.red) <= 24
                && Math.abs(actual.green - expected.green) <= 24 && Math.abs(actual.blue - expected.blue) <= 24;
    }

    private static void select(MWindow window, ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> window.getContext().get(MApplication.class).getContext()
                .set(UiEventTopics.SELECTION_KEY, new SelectionContext(item, List.of(item), RESULTS_PART_ID)));
    }

    /** Waits until the coordinator shows {@code item} and returns the stamp of that input. */
    private static long waitResolved(ViewerLoadCoordinator coordinator, ItemId item) {
        long[] stamp = new long[1];
        waitFor("the coordinator resolves " + item, () -> UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            ViewerInput input = coordinator.currentInput();
            if (!coordinator.isPending() && input != null && item.equals(input.itemId())) {
                stamp[0] = input.stamp();
                return true;
            }
            return false;
        }), LOAD_TIMEOUT_MS);
        return stamp[0];
    }

    /** The first {@code max} items of the case that are not folders, in index order. */
    private static List<ItemId> firstFiles(int max) throws IOException {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        MultiSearchResult result = new IPEDSearcher(session.getSource(), new MatchAllDocsQuery()).multiSearch();
        for (int i = 0; i < result.getLength() && found.size() < max && i < 2_000; i++) {
            IItemId engineId = result.getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item != null && !item.isDir()) {
                found.add(id);
            }
        }
        return found;
    }

    /** Status of a GET of {@code uri} (the JDK client sends the {@code Host} of the URI). */
    private static int status(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
        try {
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(15_000);
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }

    private static MWindow findMainWindow() {
        return UIThreadRunnable.syncExec((Result<MWindow>) () -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(WebContentSafetyTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    private static <T> T ui(Result<T> action) {
        return UIThreadRunnable.syncExec(action);
    }

    private static void waitFor(String what, BooleanSupplier condition, long timeoutMs) {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("timed out (" + timeoutMs + " ms): " + what);
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting: " + what, e);
            }
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
