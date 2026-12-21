package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.eclipse.e4.core.commands.EHandlerService;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.MApplicationFactory;
import org.eclipse.e4.ui.model.application.commands.MBindingTable;
import org.eclipse.e4.ui.model.application.commands.MCommand;
import org.eclipse.e4.ui.model.application.commands.MCommandsFactory;
import org.eclipse.e4.ui.model.application.commands.MKeyBinding;
import org.eclipse.e4.ui.model.application.ui.basic.MBasicFactory;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MPartStack;
import org.eclipse.e4.ui.model.application.ui.basic.MStackElement;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.browser.OpenWindowListener;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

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
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.BrowserKeyForwarder;
import iped.rcp.viewers.web.BrowserShims;
import iped.rcp.viewers.web.BrowserShims.Page;
import iped.rcp.viewers.web.BrowserShims.PageBridge;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.viewers.web.ContentServer.Content;
import iped.rcp.viewers.web.ViewerTheme;
import iped.rcp.viewers.web.WebPageAssembler;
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
 * The second half of the task (T128 2/2; research R15.3 to R15.6; user
 * decision DS-05 (b); inventory VW-14, VW-29 and KB-07):
 * <ul>
 * <li>an evidence page with remote images, prefetch, preload, a remote style
 * sheet and {@code @import}, fonts, media, frames, objects, forms,
 * {@code fetch}, XHR, beacons, WebSocket, EventSource, workers and dynamic
 * imports originates no request for them: a loopback trap that every one of
 * those URLs points to gets no request, the policy violations of the page
 * reach the log through the shim and the local delivery served only the
 * documents of the pages; a click on a link to another page (HTML, or SVG with
 * {@code href} or the older {@code xlink:href}) and {@code window.open} start
 * nothing (the shim of the page). The navigations
 * the page starts by itself ({@code meta refresh}, a script) are vetoed and
 * the page of the item stays, but the engine still sends their request, and
 * it opens speculative connections without a request: to the loopback trap of
 * this leg, an address of {@code 127.0.0.1}, they still go, direct (the bypass
 * of the dead proxy keeps the local delivery direct), and are recorded; a
 * {@code sandbox} probe records what that directive blocks;</li>
 * <li>the veto keeps the page of the shown item through a link and a script
 * to another item of the same origin and through Back/Forward
 * ({@code Browser.back()}/{@code forward()}, the path of the menu, Alt+Left/Right
 * and the side buttons of the mouse), and lets the {@code href=""} reload and
 * the fragments of the document pass;</li>
 * <li>Reload shows the same item with the same {@code ipedHit-*}, and the hit
 * navigation and the in-viewer search of the injected highlight work;</li>
 * <li>{@code window.open} and {@code target=_blank} open no window;</li>
 * <li>with the focus inside a page, the window shortcuts of the application
 * model run their commands (M1+B opens the bookmark manager; M1+Q runs the
 * Exit command, here on a recording handler of a child context), and the keys
 * the engine keeps go on to the page;</li>
 * <li>the user agent has {@code JavaFX} before the inline scripts of the page,
 * and {@code app}/{@code msgApp} reach Java from an event of the page;</li>
 * <li>parts with a browser render after being opened, hidden, closed,
 * reopened and moved to another stack in any order (VW-14).</li>
 * </ul>
 * The dead proxy (task T128 (c); user decision of 2026-12-14, option (c) of
 * the row "T128 (rede do WebView2)"; research R15.11, spike S1, item (ii)):
 * <ul>
 * <li>the browser process of the harness runs with the fixed arguments of
 * {@link BrowserDataFolder#EDGE_ARGS}, the dead proxy among them, and its
 * profile has the preference that keeps WebRTC off UDP;</li>
 * <li>a catalog of every way a page asks the network (subresources, scripts,
 * workers, forms, pings, downloads, links, {@code window.open},
 * {@code target=_blank}, {@code meta refresh}, {@code location},
 * {@code history}, a redirect, preconnect and DNS prefetch, WebRTC), shown in
 * each family of viewer pages (evidence HTML and the help of the case, under
 * the policy without page scripts; the chats, e-mails and audio card, with
 * page scripts; the policy of the pdf.js page; and a page that lets everything
 * through, without the shim: the dead proxy alone) reaches nothing on traps
 * that listen on a non-loopback address of this machine, and on a link-local
 * one when the machine has it: no request, no speculative connection, no UDP;
 * the vetoed navigations and the refused new windows were started;</li>
 * <li>{@code file:} URLs of a share of a non-loopback address of this
 * machine (image, style sheet, frame, link, {@code meta refresh},
 * {@code location}) open no connection to its SMB ports (nor to the port of
 * WebDAV), which a connection made by this JVM shows observable.</li>
 * </ul>
 * Since task T137 (b) (user decision of 2026-12-16, option (b) of the row
 * "T137 (rede do modo Google)"; the dated exception of FR-011) the bypass list
 * of the dead proxy also names the hosts of the Google Maps JavaScript API and
 * of its tiles ({@link BrowserDataFolder#GOOGLE_MAPS_HOSTS}, https on port
 * 443), for the Google mode of the map, and the browser process of the harness
 * gets that list. The residual the user accepted with it: a navigation and a
 * speculative connection of any page to one of those hosts are no longer
 * stopped by the proxy (the policy of the page covers neither). The catalog of
 * this class asks nothing of them, and its traps listen on addresses of this
 * machine, so every entry of it stays blocked; whether such a request leaves
 * the proxy path cannot be seen here without depending on the answer of
 * Google (the fixed arguments are those of the product): the parity test
 * {@code WebViewDeadProxyTest} shows it with a recording listener in place of
 * the dead proxy and the decided names mapped to a listener of the loopback.
 * The class creates its own shells and parts, disposed or removed at the end
 * of each test, and changes the shared selection of the workbench in the
 * coordinator leg.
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
    private static final RGB MAGENTA = new RGB(200, 0, 200);
    private static final RGB BLUE = new RGB(0, 0, 200);
    /** Legacy style of the selected hit ({@code HtmlViewer.java:48}). */
    private static final String SELECTED_STYLE = "color:#2F0201; background-color:#F79131"; //$NON-NLS-1$
    private static final String EXIT_COMMAND = "iped.rcp.command.exit"; //$NON-NLS-1$
    private static final String CENTER_STACK_ID = "iped.rcp.app.partstack.center"; //$NON-NLS-1$
    private static final String BOTTOM_STACK_ID = "iped.rcp.app.partstack.bottom"; //$NON-NLS-1$
    private static final String BOOKMARK_MANAGER_TITLE_KEY = "BookmarksManager.Title"; //$NON-NLS-1$
    private static final Pattern DELIVERY_REQUEST = Pattern.compile("Content request (GET|HEAD) (\\S+) -> (\\d+)"); //$NON-NLS-1$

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
            // through the surface: the navigation veto lets only the URL the application set pass
            ui(() -> surface.setUrl(uri.toString()));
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
                surface.setText("<html><body>data folder</body></html>"); //$NON-NLS-1$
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
    // zero requests of an evidence page (VW-29)

    @Test
    public void anEvidencePageOriginatesNoRequest() throws Exception {
        long withoutScripts = PAGE_STAMP + 10;
        long withScripts = PAGE_STAMP + 11;
        long refresh = PAGE_STAMP + 12;
        Shell shell = ui(() -> newShell("T128 zero requests"));
        try (Trap trap = new Trap();
                UiLogCapture vetoes = UiLogCapture.start(WebSurface.class, "DEBUG"); //$NON-NLS-1$
                UiLogCapture violations = UiLogCapture.start(BrowserShims.class, "DEBUG"); //$NON-NLS-1$
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG"); //$NON-NLS-1$
                UiLogCapture factory = UiLogCapture.start(BrowserFactory.class, "DEBUG")) { //$NON-NLS-1$
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            ui(() -> {
                shell.open();
                return null;
            });
            String target = trap.base();

            // a page without scripts of its own, as the plain HTML viewer shows it: every subresource
            String nonce = ContentServer.newNonce();
            URI plain = serve(withoutScripts, pageWithoutScripts(target),
                    Page.of(nonce).withTheme(ViewerTheme.of(new RGB(43, 43, 43), new RGB(221, 221, 221))),
                    ContentServer.cspWithoutPageScripts(nonce));
            ui(() -> surface.setUrl(plain.toString()));
            waitTitle(browser, "T128 zero"); //$NON-NLS-1$
            // what a script of the application would ask: still under the policy of the page
            ui(() -> browser.execute(networkCalls(target, trap.port())));
            ui(() -> browser.execute("document.getElementById('form').submit();")); //$NON-NLS-1$
            Thread.sleep(4_000); // media, fonts and frames load lazily
            assertEquals("the page of the item stays", plain.toString(), ui(browser::getUrl));
            assertEquals("T128 zero", eval(browser, "return document.title;")); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("the .ipedtheme rule of the viewer theme", "rgb(43, 43, 43)", //$NON-NLS-1$
                    eval(browser, "return getComputedStyle(document.getElementById('themed')).backgroundColor;")); //$NON-NLS-1$
            assertEquals("evidence HTML without the class is shown as it is", "rgba(0, 0, 0, 0)", //$NON-NLS-1$
                    eval(browser, "return getComputedStyle(document.getElementById('plain')).backgroundColor;")); //$NON-NLS-1$

            // a page with scripts of its own, as the chats are shown: every request a script can make
            URI scripted = serve(withScripts, pageWithScripts(target, trap.port()), Page.of(null).withApp(),
                    ContentServer.CSP_WITH_PAGE_SCRIPTS);
            ui(() -> surface.setUrl(scripted.toString()));
            waitTitle(browser, "T128 zero 2"); //$NON-NLS-1$
            // a pop-up of the page; no evaluate until SWT answered it (see popUpsOpenNoWindow)
            ui(() -> browser.execute("try { window.open('" + target + "/popup'); } catch (e) {}")); //$NON-NLS-1$ //$NON-NLS-2$
            Thread.sleep(4_000);
            assertEquals("the page of the item stays", scripted.toString(), ui(browser::getUrl));
            assertEquals("the inline scripts of the page ran", Boolean.TRUE, eval(browser, "return window.__ran === true;")); //$NON-NLS-1$
            // requests (a request line): subresources and scripts; a connection without a request (a
            // speculative connection of the engine, seen with a frame blocked by frame-src) is recorded
            List<String> subresources = trap.requests();
            List<String> speculative = trap.paths().stream().filter(p -> p.startsWith("(")).collect(Collectors.toList()); //$NON-NLS-1$

            // a click on a link to another page starts no navigation (the shim of the page)
            URI refreshing = serve(refresh, "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 refresh</title>" //$NON-NLS-1$
                    + "<meta http-equiv=\"refresh\" content=\"2;url=" + target + "/refresh\"></head>" //$NON-NLS-1$
                    + "<body><a id=\"link\" href=\"" + target + "/link\">link</a>" //$NON-NLS-1$
                    + "<svg width=\"10\" height=\"10\"><a id=\"svglink\" href=\"" + target //$NON-NLS-1$
                    + "/svglink\"><rect width=\"10\" height=\"10\"/></a></svg>" //$NON-NLS-1$
                    // an SVG link of the older form: xlink:href, which the HTML parser puts in the XLink
                    // namespace (review of lane B of wave 5)
                    + "<svg width=\"10\" height=\"10\"><a id=\"xlink\" xlink:href=\"" + target //$NON-NLS-1$
                    + "/xlink\"><rect id=\"xlinkrect\" width=\"10\" height=\"10\"/></a></svg></body></html>", //$NON-NLS-1$
                    Page.of(nonce), ContentServer.cspWithoutPageScripts(nonce));
            ui(() -> surface.setUrl(refreshing.toString()));
            waitTitle(browser, "T128 refresh"); //$NON-NLS-1$
            assertEquals("the SVG link of the page names its target in the XLink namespace only", target + "/xlink", //$NON-NLS-1$
                    eval(browser, "var a = document.getElementById('xlink'); return a.hasAttribute('href') ? 'href' :" //$NON-NLS-1$
                            + " a.getAttributeNS('http://www.w3.org/1999/xlink', 'href');")); //$NON-NLS-1$
            ui(() -> browser.execute("document.getElementById('link').click();" //$NON-NLS-1$
                    + "document.getElementById('svglink').dispatchEvent(new MouseEvent('click', {bubbles: true," //$NON-NLS-1$
                    + " cancelable: true}));" //$NON-NLS-1$
                    // the click lands on the shape inside the link, as a click of the mouse does
                    + "document.getElementById('xlinkrect').dispatchEvent(new MouseEvent('click', {bubbles: true," //$NON-NLS-1$
                    + " cancelable: true}));")); //$NON-NLS-1$
            Thread.sleep(1_000);
            assertEquals("a link keeps the page of the item", refreshing.toString(), ui(browser::getUrl));
            List<String> links = trap.paths();
            // the navigations the page starts by itself: a meta refresh, a script (vetoed; recorded)
            Thread.sleep(3_000); // the meta refresh waits 2 s
            assertEquals("the veto keeps the page of the item", refreshing.toString(), ui(browser::getUrl));
            ui(() -> surface.setUrl(scripted.toString()));
            waitTitle(browser, "T128 zero 2"); //$NON-NLS-1$
            ui(() -> browser.execute("location.href = '" + target + "/location';")); //$NON-NLS-1$ //$NON-NLS-2$
            Thread.sleep(2_000);
            assertEquals("the veto keeps the page of the item", scripted.toString(), ui(browser::getUrl));
            String sandbox = sandboxProbe(surface, browser, trap, target);

            List<String> trapped = new ArrayList<>(trap.seen);
            String blocked = violations.text();
            String vetoed = vetoes.text();
            List<String> served = deliveryRequests(delivery.text());
            LOGGER.info("T128 zero requests: requests of subresources and scripts that reached the trap {}; connections"
                    + " without a request before the navigations {}; after the links {}; all the trap saw (the vetoed"
                    + " navigations the page starts by itself still send their request, spike S1; to 127.0.0.1, the"
                    + " address of this trap, it goes direct: the bypass of the dead proxy, T128 (c)) {}; policy violations"
                    + " reported by the pages: {}; navigations vetoed: {}; requests of the local delivery: {}; new windows"
                    + " refused: {}; sandbox probe: {}", subresources, speculative, links, trapped,
                    lines(blocked, "Blocked by the policy of the page: "), lines(vetoed, "Navigation vetoed: "), served, //$NON-NLS-1$ //$NON-NLS-2$
                    lines(factory.text(), "New window of a web page refused").size(), sandbox); //$NON-NLS-1$
            assertTrue("no subresource and no script request of the pages reached the network: " + trapped,
                    subresources.isEmpty());
            assertFalse("a link to another page (HTML, SVG with href or with xlink:href) starts no request: " + trapped,
                    trapped.stream().anyMatch(r -> r.startsWith("GET /link ") || r.startsWith("GET /svglink ") //$NON-NLS-1$ //$NON-NLS-2$
                            || r.startsWith("GET /xlink "))); //$NON-NLS-1$
            for (String directive : List.of("img-src", "style-src", "script-src", "connect-src", "font-src", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                    "frame-src", "media-src", "object-src", "form-action")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                assertTrue("the shim reported a " + directive + " violation: " + blocked, blocked.contains(directive));
            }
            for (String navigation : List.of("/location", "/refresh")) { //$NON-NLS-1$ //$NON-NLS-2$
                assertTrue("the veto refused the navigation to " + navigation + ": " + vetoed,
                        vetoed.contains(target + navigation));
            }
            for (String request : trap.requests()) {
                assertFalse("a request of the page carries no referrer (Referrer-Policy: no-referrer): " + request,
                        request.toLowerCase().contains("referer:")); //$NON-NLS-1$
            }
            for (String request : served) {
                boolean document = request.startsWith("doc/" + withoutScripts + "/ ") //$NON-NLS-1$ //$NON-NLS-2$
                        || request.startsWith("doc/" + withScripts + "/ ") || request.startsWith("doc/" + refresh + "/ ") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                        || request.startsWith("doc/" + (PAGE_STAMP + 13) + "/ "); //$NON-NLS-1$ //$NON-NLS-2$
                boolean refused = request.startsWith("<no token> ") && request.endsWith(" 403"); //$NON-NLS-1$ //$NON-NLS-2$
                assertTrue("the delivery served only the documents (and refused what has no token): " + served,
                        document || refused);
            }
        } finally {
            ContentServer.get().retireStamp(withoutScripts);
            ContentServer.get().retireStamp(withScripts);
            ContentServer.get().retireStamp(refresh);
            ContentServer.get().retireStamp(PAGE_STAMP + 13);
            dispose(shell);
        }
    }

    /**
     * Spike S1 (log only): a page under the policy without page scripts plus the {@code sandbox} directive
     * without {@code allow-scripts}, whose meta refresh Chromium refuses ("the document is sandboxed"):
     * whether the refresh still reaches the trap, and whether the script of the application (nonce) and
     * {@code Browser.execute} still run there.
     */
    private static String sandboxProbe(WebSurface surface, Browser browser, Trap trap, String target) throws Exception {
        long stamp = PAGE_STAMP + 13;
        String nonce = ContentServer.newNonce();
        URI uri = serve(stamp, "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 sandbox</title>" //$NON-NLS-1$
                + "<meta http-equiv=\"refresh\" content=\"0;url=" + target + "/sandboxed-refresh\"></head>" //$NON-NLS-1$
                + "<body>sandboxed</body></html>", Page.of(nonce), //$NON-NLS-1$
                "sandbox allow-same-origin; " + ContentServer.cspWithoutPageScripts(nonce)); //$NON-NLS-1$
        ui(() -> surface.setUrl(uri.toString()));
        Thread.sleep(3_000);
        ui(() -> browser.execute("window.__executed = 'yes';")); //$NON-NLS-1$
        Thread.sleep(500);
        Object injected;
        Object executed;
        try {
            injected = eval(browser, "return typeof window.__ipedHL;"); //$NON-NLS-1$
            executed = eval(browser, "return String(window.__executed);"); //$NON-NLS-1$
        } catch (RuntimeException e) {
            injected = executed = "evaluate failed: " + e; //$NON-NLS-1$
        }
        boolean refreshed = trap.paths().contains("/sandboxed-refresh"); //$NON-NLS-1$
        return "meta refresh reached the trap " + refreshed + ", script of the application " + injected //$NON-NLS-1$ //$NON-NLS-2$
                + ", execute " + executed + ", URL " + ContentServer.redact(String.valueOf(ui(browser::getUrl))); //$NON-NLS-1$ //$NON-NLS-2$
    }

    // ------------------------------------------------------------------
    // the dead proxy (T128 (c))

    @Test
    public void nothingAPageAsksReachesTheNetwork() throws Exception {
        assumeTrue("the dead proxy is a switch of the WebView2 (WebKitGTK: the Linux half of T128, T154)", WINDOWS);
        InetAddress address = networkAddress(false);
        assumeTrue("this machine has no non-loopback IPv4 address of an up interface to listen on", address != null);
        assertEquals("the life cycle gave the browser process the fixed arguments, the dead proxy last",
                BrowserDataFolder.EDGE_ARGS, System.getProperty(BrowserDataFolder.EDGE_ARGS_PROP));
        InetAddress linkLocal = networkAddress(true);
        long first = PAGE_STAMP + 60;
        Shell shell = ui(() -> newShell("T128 dead proxy"));
        try (NetworkTrap second = new NetworkTrap(address, null);
                NetworkTrap trap = new NetworkTrap(address, second.base() + "/redirected"); //$NON-NLS-1$
                NetworkTrap link = linkLocal == null ? null : new NetworkTrap(linkLocal, null);
                UdpTrap udp = new UdpTrap(address);
                UiLogCapture vetoes = UiLogCapture.start(WebSurface.class, "DEBUG"); //$NON-NLS-1$
                UiLogCapture factory = UiLogCapture.start(BrowserFactory.class, "DEBUG"); //$NON-NLS-1$
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG")) { //$NON-NLS-1$
            trap.assertSeesThisMachine();
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            ui(() -> {
                shell.open();
                return null;
            });
            String commandLine = harnessBrowserProcessCommandLine();
            if (commandLine != null) {
                assertTrue("the browser process got the dead proxy: " + commandLine,
                        commandLine.contains("--proxy-server=" + BrowserDataFolder.DEAD_PROXY_SERVER)); //$NON-NLS-1$
                String bypass = "--proxy-bypass-list=" + BrowserDataFolder.PROXY_BYPASS_LIST; //$NON-NLS-1$
                int at = commandLine.indexOf(bypass);
                int end = at + bypass.length();
                assertTrue("and the bypass of 127.0.0.1 and of the hosts of Google Maps (T137 (b)) only: " + commandLine,
                        at >= 0 && (end == commandLine.length() || Character.isWhitespace(commandLine.charAt(end))
                                || commandLine.charAt(end) == '"'));
            }
            Path preferences = BrowserDataFolder.folder().resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER).resolve("Default") //$NON-NLS-1$
                    .resolve("Preferences"); //$NON-NLS-1$
            assertTrue("the profile keeps WebRTC off UDP", Files.readString(preferences, StandardCharsets.UTF_8)
                    .contains("\"ip_handling_policy\":\"" + BrowserDataFolder.WEBRTC_IP_HANDLING_POLICY + "\"")); //$NON-NLS-1$ //$NON-NLS-2$

            Targets targets = new Targets(trap.base(), second.base(), link == null ? null : link.base(),
                    address.getHostAddress() + ':' + udp.port());
            String nonce = ContentServer.newNonce();
            List<String> lines = new ArrayList<>();
            // evidence HTML and the help of the case (HtmlContentViewer): the policy without page scripts
            lines.add(showCatalog(surface, browser, first, "html", targets, //$NON-NLS-1$
                    Page.of(nonce).withTheme(ViewerTheme.of(new RGB(255, 255, 255), new RGB(0, 0, 0))),
                    ContentServer.cspWithoutPageScripts(nonce), udp));
            // chats, e-mails and the audio card: page scripts
            lines.add(showCatalog(surface, browser, first + 1, "chat", targets, Page.of(null).withApp().withMsgApp(), //$NON-NLS-1$
                    ContentServer.CSP_WITH_PAGE_SCRIPTS, udp));
            // the policy of the pdf.js page, which runs only the scripts of the dist (no shim)
            lines.add(showCatalog(surface, browser, first + 2, "pdfjs", targets, null, ContentServer.CSP_PDFJS, udp)); //$NON-NLS-1$
            // the second layer alone: a page that lets everything through, without the shim
            lines.add(showCatalog(surface, browser, first + 3, "open", targets, null, PERMISSIVE_POLICY, udp)); //$NON-NLS-1$

            String vetoed = vetoes.text();
            List<String> refused = lines(factory.text(), "New window of a web page refused"); //$NON-NLS-1$
            List<String> served = deliveryRequests(delivery.text());
            LOGGER.info("T128 (c) dead proxy: families {}; the trap on a non-loopback address of this machine saw {}, the"
                    + " second trap {}, the link-local trap {}, the UDP trap {} datagram(s); foreign peers {}; navigations"
                    + " vetoed {}; new windows refused {}; requests of the local delivery {}; browser process {}", lines,
                    trap.local(), second.local(), link == null ? "(none on this machine)" : link.local(), udp.count(), //$NON-NLS-1$
                    trap.foreign(), lines(vetoed, "Navigation vetoed: ").size(), refused.size(), served, //$NON-NLS-1$
                    commandLine == null ? "(command line not read)" : "with the dead proxy"); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("nothing a page asks reaches the network: not a request, not a vetoed navigation, not a"
                    + " speculative connection", List.of(), trap.local());
            assertEquals("nor the host of a preconnect or of a redirect", List.of(), second.local());
            if (link != null) {
                assertEquals("nor a link-local address", List.of(), link.local());
            }
            assertEquals("no UDP of WebRTC", 0, udp.count());
            for (String key : List.of("html", "chat", "pdfjs", "open")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                assertTrue("the meta refresh of the " + key + " page was started (and vetoed): " + vetoed,
                        vetoed.contains(targets.t() + '/' + key + "/refresh")); //$NON-NLS-1$
                assertTrue("the navigation of a script of the " + key + " page was started (and vetoed): " + vetoed,
                        vetoed.contains(targets.t() + '/' + key + "-x/location")); //$NON-NLS-1$
            }
            assertFalse("a new window of a page without the shim was asked for, and refused", refused.isEmpty());
            for (String line : lines) {
                if (line.startsWith("html:") || line.startsWith("chat:")) { //$NON-NLS-1$ //$NON-NLS-2$
                    assertTrue("the shim takes the peer connection away: " + line, line.contains("rtc refused")); //$NON-NLS-1$
                }
            }
            for (String request : served) {
                boolean document = false;
                for (long stamp = first; stamp < first + 4; stamp++) {
                    document |= request.startsWith("doc/" + stamp + "/ "); //$NON-NLS-1$ //$NON-NLS-2$
                }
                boolean refusedRequest = request.startsWith("<no token> ") && request.endsWith(" 403"); //$NON-NLS-1$ //$NON-NLS-2$
                assertTrue("the delivery served only the documents (and refused what has no token): " + served,
                        document || refusedRequest);
            }
        } finally {
            for (long stamp = first; stamp < first + 4; stamp++) {
                ContentServer.get().retireStamp(stamp);
            }
            dispose(shell);
        }
    }

    @Test
    public void fileUrlsOfAShareOfThisMachineOpenNoConnectionToIt() throws Exception {
        assumeTrue("the SMB connections are read from netstat (Windows)", WINDOWS);
        InetAddress address = networkAddress(false);
        assumeTrue("this machine has no non-loopback IPv4 address of an up interface", address != null);
        String ip = address.getHostAddress();
        Set<String> before = shareConnections(ip);
        assumeTrue("a connection to the SMB or WebDAV ports of " + ip + " is open already (" + before
                + "): a new one could not be told apart", before.isEmpty());
        long first = PAGE_STAMP + 70;
        Shell shell = ui(() -> newShell("T128 file URLs"));
        try (UiLogCapture vetoes = UiLogCapture.start(WebSurface.class, "DEBUG")) { //$NON-NLS-1$
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            ui(() -> {
                shell.open();
                return null;
            });
            String share = "file://" + ip + "/t128share"; //$NON-NLS-1$ //$NON-NLS-2$
            String nonce = ContentServer.newNonce();
            Set<String> seen = new LinkedHashSet<>();
            for (int family = 0; family < 2; family++) {
                String title = "T128 file " + family; //$NON-NLS-1$
                String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>" + title + "</title>" //$NON-NLS-1$ //$NON-NLS-2$
                        + "<meta http-equiv=\"refresh\" content=\"1;url=" + share + "/refresh.html\">" //$NON-NLS-1$ //$NON-NLS-2$
                        + "<link rel=\"stylesheet\" href=\"" + share + "/sheet.css\"></head><body>" //$NON-NLS-1$ //$NON-NLS-2$
                        + "<img src=\"" + share + "/image.png\" alt=\"\"><iframe src=\"" + share + "/frame.html\"></iframe>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        + "<a id=\"share\" href=\"" + share + "/link.html\">share</a></body></html>"; //$NON-NLS-1$ //$NON-NLS-2$
                // the policy of the evidence HTML with the shim, then a page that lets everything through without it
                URI uri = family == 0
                        ? serve(first + family, html, Page.of(nonce), ContentServer.cspWithoutPageScripts(nonce))
                        : serveAsIs(first + family, html, PERMISSIVE_POLICY);
                ui(() -> surface.setUrl(uri.toString()));
                waitTitle(browser, title);
                ui(() -> browser.execute("document.getElementById('share').click();" //$NON-NLS-1$
                        + "setTimeout(function () { location.href = '" + share + "/location.html'; }, 1500);")); //$NON-NLS-1$ //$NON-NLS-2$
                long until = System.nanoTime() + 6_000_000_000L;
                while (System.nanoTime() < until) {
                    seen.addAll(shareConnections(ip));
                    Thread.sleep(250);
                }
            }
            assertEquals("a file: URL of a share of this machine opens no connection to its SMB or WebDAV ports",
                    Set.of(), seen);
            // the control: a connection to a share of this machine, made by this JVM, is seen (on another address
            // when there is one: the SMB connection stays open a while and would hide the next run of the leg)
            InetAddress other = otherNetworkAddress(address);
            String controlIp = (other != null ? other : address).getHostAddress();
            Set<String> controlBefore = shareConnections(controlIp);
            Thread control = new Thread(() -> Files.exists(Path.of("\\\\" + controlIp + "\\t128-" + System.nanoTime() //$NON-NLS-1$ //$NON-NLS-2$
                    + "\\probe")), "T128 share control"); //$NON-NLS-1$ //$NON-NLS-2$
            control.setDaemon(true);
            control.start();
            Set<String> observed = new LinkedHashSet<>();
            long until = System.nanoTime() + 10_000_000_000L;
            while (System.nanoTime() < until && observed.isEmpty()) {
                observed.addAll(shareConnections(controlIp));
                observed.removeAll(controlBefore);
                Thread.sleep(250);
            }
            LOGGER.info("T128 (c) file URLs of a share of {}: connections to its SMB and WebDAV ports during the leg {};"
                    + " navigations vetoed {}; the control on {} saw {}", ip, seen,
                    lines(vetoes.text(), "Navigation vetoed: "), controlIp, observed); //$NON-NLS-1$
            assumeTrue("a connection to the SMB ports of this machine cannot be observed here (the control saw none)",
                    !observed.isEmpty());
        } finally {
            ContentServer.get().retireStamp(first);
            ContentServer.get().retireStamp(first + 1);
            dispose(shell);
        }
    }

    // ------------------------------------------------------------------
    // navigation veto (DV-87 part (1))

    @Test
    public void theVetoKeepsThePageOfTheShownItem() throws Exception {
        long first = PAGE_STAMP + 20;
        long second = PAGE_STAMP + 21;
        Shell shell = ui(() -> newShell("T128 veto"));
        try (UiLogCapture vetoes = UiLogCapture.start(WebSurface.class, "DEBUG")) { //$NON-NLS-1$
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            ui(() -> {
                shell.open();
                return null;
            });
            String nonce = ContentServer.newNonce();
            String policy = ContentServer.cspWithoutPageScripts(nonce);
            URI a = serve(first, itemPage("A", "#"), Page.of(nonce), policy); //$NON-NLS-1$ //$NON-NLS-2$
            URI b = serve(second, itemPage("B", a.toString()), Page.of(nonce), policy); //$NON-NLS-1$
            ui(() -> surface.setUrl(a.toString()));
            waitTitle(browser, "A"); //$NON-NLS-1$
            ui(() -> surface.setUrl(b.toString()));
            waitTitle(browser, "B"); //$NON-NLS-1$

            // a link and a script of the page to the other item of the same origin
            ui(() -> browser.execute("document.getElementById('other').click();")); //$NON-NLS-1$
            Thread.sleep(1_500);
            assertShows(browser, b, "B"); //$NON-NLS-1$
            ui(() -> browser.execute("location.href = " + BrowserShims.json(a.toString()) + ";")); //$NON-NLS-1$ //$NON-NLS-2$
            Thread.sleep(1_500);
            assertShows(browser, b, "B"); //$NON-NLS-1$

            // the empty href of the attachment links of the e-mail reloads the same item
            ui(() -> browser.execute("window.__before = true; document.getElementById('self').click();")); //$NON-NLS-1$
            waitFor("the empty href reloads the item", () -> "B".equals(eval(browser, //$NON-NLS-1$
                    "return window.__before === undefined && document.readyState === 'complete' ? document.title : null;")), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            // a fragment of the document
            ui(() -> browser.execute("location.hash = 'part2';")); //$NON-NLS-1$
            waitFor("a fragment of the document passes", () -> String.valueOf(ui(browser::getUrl)).endsWith("#part2"), //$NON-NLS-1$
                    10_000);

            // Back/Forward: the path of the menu, of Alt+Left/Right and of the side buttons of the mouse
            for (int i = 0; i < 3; i++) {
                ui(browser::back);
                Thread.sleep(1_000);
                assertShows(browser, b, "B"); //$NON-NLS-1$
            }
            for (int i = 0; i < 3; i++) {
                ui(browser::forward);
                Thread.sleep(1_000);
                assertShows(browser, b, "B"); //$NON-NLS-1$
            }
            ui(() -> browser.execute("history.go(-3);")); //$NON-NLS-1$
            Thread.sleep(1_000);
            assertShows(browser, b, "B"); //$NON-NLS-1$
            String vetoed = vetoes.text();
            LOGGER.info("T128 veto: navigations vetoed while item B was shown: {}", //$NON-NLS-1$
                    lines(vetoed, "Navigation vetoed: ")); //$NON-NLS-1$
            assertTrue("the veto refused the page of the other item: " + vetoed, vetoed.contains("/doc/" + first + "/")); //$NON-NLS-1$ //$NON-NLS-2$
        } finally {
            ContentServer.get().retireStamp(first);
            ContentServer.get().retireStamp(second);
            dispose(shell);
        }
    }

    // ------------------------------------------------------------------
    // reload and hits

    @Test
    public void reloadShowsTheSameItemWithTheSameHits() throws Exception {
        long stamp = PAGE_STAMP + 30;
        Shell shell = ui(() -> newShell("T128 hits"));
        try {
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            ui(() -> {
                shell.open();
                return null;
            });
            String nonce = ContentServer.newNonce();
            String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 hits</title>" //$NON-NLS-1$
                    + "<style>.x{content:'iped'}</style></head><body><p>IPED one iped two Iped</p>" //$NON-NLS-1$
                    + "<details><summary>more</summary><p>hidden iped</p></details>" //$NON-NLS-1$
                    + "<script>var iped = 'iped';</script><div style=\"height:3000px\"></div><p>last iped</p></body></html>"; //$NON-NLS-1$
            URI uri = serve(stamp, html, Page.of(nonce).withTerms(List.of("iped")), //$NON-NLS-1$
                    ContentServer.cspWithoutPageScripts(nonce));
            ui(() -> surface.setUrl(uri.toString()));
            waitTitle(browser, "T128 hits"); //$NON-NLS-1$
            String count = "return document.querySelectorAll('span[id^=\"ipedHit-\"]').length;"; //$NON-NLS-1$
            waitFor("the terms are highlighted", () -> number(eval(browser, count)) == 5, 15_000);
            assertEquals("the details of a hit open", Boolean.TRUE, eval(browser, "return document.querySelector('details').open;")); //$NON-NLS-1$
            assertEquals("the first hit is the current one", 0, number(eval(browser, "return window.__ipedHL.current();"))); //$NON-NLS-1$

            HitNavigator hits = ui(() -> BrowserShims.hits(surface));
            ui(() -> {
                hits.next(true);
                return null;
            });
            waitFor("next moves to the second hit", () -> number(eval(browser, "return window.__ipedHL.current();")) == 1, //$NON-NLS-1$
                    10_000);
            assertEquals(SELECTED_STYLE, eval(browser, "return document.getElementById('ipedHit-1').getAttribute('style');")); //$NON-NLS-1$
            AtomicReference<String> position = new AtomicReference<>();
            ui(() -> {
                hits.search("hidden", (current, total) -> position.set(current + "/" + total)); //$NON-NLS-1$ //$NON-NLS-2$
                return null;
            });
            waitFor("the in-viewer search reports N/M", () -> "1/1".equals(position.get()), 10_000); //$NON-NLS-1$
            position.set(null);
            ui(() -> {
                hits.nextSearchHit(true, (current, total) -> position.set(current + "/" + total)); //$NON-NLS-1$
                return null;
            });
            waitFor("the search wraps around", () -> "1/1".equals(position.get()), 10_000); //$NON-NLS-1$

            // Reload of the default menu: the same item, highlighted again with the terms of the query
            ui(() -> browser.execute("window.__before = true;")); //$NON-NLS-1$
            ui(() -> {
                browser.refresh();
                return null;
            });
            waitFor("Reload shows the item again", () -> "T128 hits".equals(eval(browser, //$NON-NLS-1$
                    "return window.__before === undefined && document.readyState === 'complete' ? document.title : null;")), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            waitFor("the same hits after Reload", () -> number(eval(browser, count)) == 5, 15_000);
            assertEquals("the same item after Reload", uri.toString(), ui(browser::getUrl));
        } finally {
            ContentServer.get().retireStamp(stamp);
            dispose(shell);
        }
    }

    // ------------------------------------------------------------------
    // pop-ups

    @Test
    public void popUpsOpenNoWindow() throws Exception {
        assumeTrue("the windows of the runtime are counted on Windows", WINDOWS);
        long stamp = PAGE_STAMP + 40;
        Shell shell = ui(() -> newShell("T128 pop-ups"));
        try {
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            List<String> requests = Collections.synchronizedList(new ArrayList<>());
            ui(() -> {
                // after the listener of the factory: sees what it decided
                browser.addOpenWindowListener((OpenWindowListener) event -> requests
                        .add("required=" + event.required + " browser=" + (event.browser != null)));
                shell.open();
                return null;
            });
            URI uri = serve(stamp, "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 pop-ups</title></head>" //$NON-NLS-1$
                    + "<body><a id=\"blank\" target=\"_blank\" href=\"#popup\">new window</a></body></html>", //$NON-NLS-1$
                    Page.of(null), ContentServer.CSP_WITH_PAGE_SCRIPTS);
            ui(() -> surface.setUrl(uri.toString()));
            waitTitle(browser, "T128 pop-ups"); //$NON-NLS-1$
            int shellsBefore = ui(() -> shell.getDisplay().getShells().length);
            int windowsBefore = ui(WebContentSafetyTest::visibleRuntimeWindows);

            ui(() -> browser.execute("window.__opened = window.open(location.href);")); //$NON-NLS-1$
            // window.open waits in the page until SWT answers the request, in an asyncExec: an evaluate
            // in progress then never returns (its wait loop of SWT 3.126 runs no asyncExec), so none
            // until the UI thread was idle
            Thread.sleep(2_000);
            waitFor("window.open gives no window to the page", () -> Boolean.TRUE.equals(eval(browser, //$NON-NLS-1$
                    "return window.__opened === null;")), 10_000); //$NON-NLS-1$
            ui(() -> browser.execute("document.getElementById('blank').click();")); //$NON-NLS-1$
            Thread.sleep(2_000);

            assertEquals("no shell was made", shellsBefore, (int) ui(() -> shell.getDisplay().getShells().length));
            assertEquals("no window of the runtime was opened", windowsBefore, (int) ui(WebContentSafetyTest::visibleRuntimeWindows));
            assertEquals("the page of the item stays", uri.toString(), ui(browser::getUrl));
            for (String request : requests) {
                assertEquals("a new window is refused: required, without a browser", "required=true browser=false", request); //$NON-NLS-1$
            }
            LOGGER.info("T128 pop-ups: window.open gave null to the page; requests of new windows seen by the listener: {};" //$NON-NLS-1$
                    + " visible windows of the runtime {} before, {} after", requests, windowsBefore, //$NON-NLS-1$
                    ui(WebContentSafetyTest::visibleRuntimeWindows));
        } finally {
            ContentServer.get().retireStamp(stamp);
            dispose(shell);
        }
    }

    // ------------------------------------------------------------------
    // keyboard shim (KB-07)

    @Test
    public void windowShortcutsActWithTheFocusInsideAPage() throws Exception {
        MWindow window = findMainWindow();
        assertNotNull("main window model not found", window);
        List<String> exits = Collections.synchronizedList(new ArrayList<>());
        // the window bindings as the product has them: in the SWTBot runtime the BindingToModelProcessor of
        // org.eclipse.ui.workbench (a bundle of the test runtime, not of the product) replaces them by the
        // bindings of the Eclipse IDE (Ctrl+B Build All, Ctrl+Q, F5, F12...)
        MApplication product = productWindowBindings();
        int harnessBindings = ui(() -> windowTableSize(window.getContext().get(MApplication.class)));
        IEclipseContext keys = ui(() -> {
            IEclipseContext child = window.getContext().createChild("T128 keys"); //$NON-NLS-1$
            child.set(MApplication.class, product);
            child.get(EHandlerService.class).activateHandler(EXIT_COMMAND, new ExitRecorder(exits));
            return child;
        });
        Shell shell = ui(() -> newShell("T128 keys"));
        try {
            WebSurface surface = ui(() -> BrowserFactory.create(shell, keys));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            BrowserKeyForwarder forwarder = ui(() -> BrowserKeyForwarder.of(browser));
            assertNotNull("the factory installs the forwarder with a context", forwarder);
            List<String> forwarded = forwarder.forwardedKeys();
            if (!WINDOWS) {
                // WebKitGTK hands the keys to SWT, where the binding dispatcher runs them (the Linux leg is T154)
                assertEquals(List.of(), forwarded);
                return;
            }
            assertEquals("the window bindings of Application.e4xmi", List.of("M1+B", "M1+Q"), forwarded); //$NON-NLS-1$ //$NON-NLS-2$
            ui(() -> {
                shell.open();
                surface.setText("<!DOCTYPE html><html><head><title>T128 keys</title></head><body><p id=\"p\">keys</p>" //$NON-NLS-1$
                        + "<script>window.__seen = []; window.addEventListener('keydown', function (e) {" //$NON-NLS-1$
                        + " window.__seen.push(e.key + ':' + e.defaultPrevented); });</script></body></html>"); //$NON-NLS-1$
                return null;
            });
            waitTitle(browser, "T128 keys"); //$NON-NLS-1$
            waitFor("the forwarder installed the shim in a page it did not assemble", () -> Boolean.TRUE //$NON-NLS-1$
                    .equals(eval(browser, "return window.__ipedKeysInstalled === true;")), 15_000); //$NON-NLS-1$
            boolean focused = ui(() -> browser.setFocus() && browser.isFocusControl());

            // keys of the engine and of the page go on: F5, F12, Ctrl+S, Ctrl+Shift+I, Alt+Left (to the veto)
            for (String key : List.of("{key:'F5',code:'F5'}", "{key:'F12',code:'F12'}", //$NON-NLS-1$ //$NON-NLS-2$
                    "{key:'s',code:'KeyS',ctrlKey:true}", "{key:'I',code:'KeyI',ctrlKey:true,shiftKey:true}", //$NON-NLS-1$ //$NON-NLS-2$
                    "{key:'ArrowLeft',code:'ArrowLeft',altKey:true}", "{key:'b',code:'KeyB'}")) { //$NON-NLS-1$ //$NON-NLS-2$
                ui(() -> browser.execute(keyDown(key)));
            }
            waitFor("the page saw the keys the shim lets go", () -> number(eval(browser, "return window.__seen.length;")) == 6, //$NON-NLS-1$
                    10_000);
            assertEquals("F5:false,F12:false,s:false,I:false,ArrowLeft:false,b:false", //$NON-NLS-1$
                    eval(browser, "return window.__seen.join(',');")); //$NON-NLS-1$

            // M1+Q: the Exit command, on the recording handler of the child context
            ui(() -> browser.execute(keyDown("{key:'q',code:'KeyQ',ctrlKey:true}"))); //$NON-NLS-1$
            waitFor("M1+Q runs the command of its binding", () -> exits.size() == 1, 10_000); //$NON-NLS-1$

            // M1+B: the bookmark manager, by the handler of the application model
            assumeTrue("the bookmark manager needs a case (-Dcase.dir)", //$NON-NLS-1$
                    service(ICaseSessionManager.class).getSession() != null);
            ui(() -> browser.execute(keyDown("{key:'b',code:'KeyB',ctrlKey:true}"))); //$NON-NLS-1$
            WaitForObjectCondition<Shell> opened = Conditions
                    .waitForShell(WidgetMatcherFactory.withText(Messages.getString(BOOKMARK_MANAGER_TITLE_KEY)));
            MainWindow.bot().waitUntil(opened, LOAD_TIMEOUT_MS);
            SWTBotShell manager = new SWTBotShell(opened.get(0));
            manager.close();
            assertEquals("the page never saw the window shortcuts", 6, number(eval(browser, "return window.__seen.length;"))); //$NON-NLS-1$
            LOGGER.info("T128 keys: shortcuts forwarded from pages {} (the window table of Application.e4xmi; {} bindings" //$NON-NLS-1$
                    + " in that table of the SWTBot runtime); the focus inside the browser {}; M1+Q ran the command of its" //$NON-NLS-1$
                    + " binding, M1+B opened the bookmark manager; the other keys went on to the page", forwarded, //$NON-NLS-1$
                    harnessBindings, focused ? "taken" : "not taken (locked desktop)"); //$NON-NLS-1$ //$NON-NLS-2$
        } finally {
            dispose(shell);
            UIThreadRunnable.syncExec((VoidResult) keys::dispose);
        }
    }

    // ------------------------------------------------------------------
    // user agent and bridges

    @Test
    public void theUserAgentShimRunsBeforeTheInlineScriptsAndTheBridgesAnswerEvents() throws Exception {
        long stamp = PAGE_STAMP + 50;
        Shell shell = ui(() -> newShell("T128 shims"));
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        try {
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assumeTrue("no web engine here: the degraded leg covers it", !ui(surface::isDegraded));
            Browser browser = surface.browser();
            ui(() -> {
                BrowserShims.installBridge(browser, new PageBridge() {
                    @Override
                    public Object checkedOf(Object[] arguments) {
                        calls.add("checkedOf " + Arrays.toString(arguments)); //$NON-NLS-1$
                        return "h1".equals(arguments[0]); //$NON-NLS-1$
                    }

                    @Override
                    public Object selectMessage(Object[] arguments) {
                        calls.add("selectMessage " + Arrays.toString(arguments)); //$NON-NLS-1$
                        return null;
                    }

                    @Override
                    public Object open(Object[] arguments) {
                        calls.add("open " + Arrays.toString(arguments)); //$NON-NLS-1$
                        return null;
                    }
                });
                shell.open();
                return null;
            });
            String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 shims</title><script>" //$NON-NLS-1$
                    + "window.__agentAtParse = navigator.userAgent;" //$NON-NLS-1$
                    + "window.__chatJs = navigator.userAgent.search('JavaFX') >= 0;" //$NON-NLS-1$
                    + "window.__appAtParse = typeof window.app + '/' + typeof window.msgApp;" //$NON-NLS-1$
                    + "</script></head><body><button id=\"b\" onclick=\"window.__checked = app.isChecked('h1');" //$NON-NLS-1$
                    + " msgApp.selectMessage('m1', true); app.open('hash:abc');\">b</button></body></html>"; //$NON-NLS-1$
            URI uri = serve(stamp, html, Page.of(null).withApp().withMsgApp(), ContentServer.CSP_WITH_PAGE_SCRIPTS);
            ui(() -> surface.setUrl(uri.toString()));
            waitTitle(browser, "T128 shims"); //$NON-NLS-1$
            Object agent = eval(browser, "return window.__agentAtParse;"); //$NON-NLS-1$
            assertTrue("the user agent has JavaFX before the inline scripts: " + agent, String.valueOf(agent).endsWith(" JavaFX")); //$NON-NLS-1$
            assertEquals("chat.js behaves as in the JavaFX viewer", Boolean.TRUE, eval(browser, "return window.__chatJs;")); //$NON-NLS-1$
            assertEquals("object/object", eval(browser, "return window.__appAtParse;")); //$NON-NLS-1$ //$NON-NLS-2$

            // an event of the page: the bridges reach Java and answer
            ui(() -> browser.execute("document.getElementById('b').click();")); //$NON-NLS-1$
            waitFor("app.isChecked answers from Java", () -> Boolean.TRUE.equals(eval(browser, "return window.__checked;")), //$NON-NLS-1$ //$NON-NLS-2$
                    10_000);
            waitFor("msgApp and app reach Java", () -> calls.size() == 3, 10_000); //$NON-NLS-1$
            assertEquals(List.of("checkedOf [h1]", "selectMessage [m1, true]", "open [hash:abc]"), new ArrayList<>(calls)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

            // a page never closes the viewer
            ui(() -> browser.execute("window.close();")); //$NON-NLS-1$
            Thread.sleep(1_000);
            assertFalse("window.close() leaves the browser of the viewer", ui(browser::isDisposed));
            LOGGER.info("T128 shims: user agent at parse time '{}'; bridge calls {}", agent, calls); //$NON-NLS-1$
        } finally {
            ContentServer.get().retireStamp(stamp);
            dispose(shell);
        }
    }

    // ------------------------------------------------------------------
    // parts with a browser (VW-14)

    @Test
    public void partsWithABrowserKeepRenderingInAnyOrder() throws Exception {
        assumeTrue("the window capture is a Windows API", WINDOWS);
        MWindow window = findMainWindow();
        assertNotNull("main window model not found", window);
        EPartService parts = ui(() -> window.getContext().get(EPartService.class));
        EModelService models = ui(() -> window.getContext().get(EModelService.class));
        // the stack of the results and of the preview, and the one of the auxiliary tables (Application.e4xmi)
        MPartStack viewers = ui(() -> models.find(CENTER_STACK_ID, window) instanceof MPartStack stack ? stack : null);
        MPartStack other = ui(() -> models.find(BOTTOM_STACK_ID, window) instanceof MPartStack stack ? stack : null);
        assumeTrue("the part stacks of Application.e4xmi are in the model", viewers != null && other != null);
        MPart activeBefore = ui(parts::getActivePart);
        MStackElement viewersSelected = ui(viewers::getSelectedElement);
        MStackElement otherSelected = ui(other::getSelectedElement);
        List<MPart> made = new ArrayList<>();
        try {
            MPart green = ui(() -> probePart(parts, viewers, 1, "rgb(0,180,0)")); //$NON-NLS-1$
            made.add(green);
            assertRenders(green, GREEN, "a part made");
            MPart magenta = ui(() -> probePart(parts, viewers, 2, "rgb(200,0,200)")); //$NON-NLS-1$
            made.add(magenta);
            assertRenders(magenta, MAGENTA, "a second part in the same stack");
            ui(() -> {
                parts.activate(green);
                return null;
            });
            assertRenders(green, GREEN, "a part shown again after another one hid it");
            ui(() -> {
                parts.hidePart(green, true);
                return null;
            });
            made.remove(green);
            ui(() -> {
                parts.activate(magenta);
                return null;
            });
            assertRenders(magenta, MAGENTA, "a part after the other one was closed");
            MPart blue = ui(() -> probePart(parts, viewers, 3, "rgb(0,0,200)")); //$NON-NLS-1$
            made.add(blue);
            assertRenders(blue, BLUE, "a part reopened");
            ui(() -> {
                other.getChildren().add(blue);
                parts.activate(blue);
                return null;
            });
            assertRenders(blue, BLUE, "a part moved to another stack");
            ui(() -> {
                parts.activate(magenta);
                return null;
            });
            assertRenders(magenta, MAGENTA, "the part left in the first stack");
            LOGGER.info("T128 VW-14: parts with a browser rendered after being made, hidden, closed, reopened and moved"); //$NON-NLS-1$
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                for (MPart part : made) {
                    parts.hidePart(part, true);
                }
                if (viewersSelected != null && viewers.getChildren().contains(viewersSelected)) {
                    viewers.setSelectedElement(viewersSelected);
                }
                if (otherSelected != null && other.getChildren().contains(otherSelected)) {
                    other.setSelectedElement(otherSelected);
                }
                if (activeBefore != null && activeBefore.getContext() != null) {
                    parts.activate(activeBefore);
                }
            });
        }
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

    /** Publishes {@code html} under {@code stamp}, with the head injection of {@code page}, and gives its URL. */
    private static URI serve(long stamp, String html, Page page, String policy) throws IOException {
        ContentServer server = ContentServer.get();
        server.openStamp(stamp);
        Content content = WebPageAssembler.assemble(html.getBytes(StandardCharsets.UTF_8), BrowserShims.headInjection(page));
        assertTrue("the stamp of the page is open", server.publishDocument(stamp, content, policy));
        return server.documentUri(stamp);
    }

    /** Waits until the page of {@code browser} is loaded with the title {@code title}. */
    private static void waitTitle(Browser browser, String title) {
        waitFor("the page '" + title + "' loads", () -> title.equals(eval(browser, //$NON-NLS-1$
                "return document.readyState === 'complete' ? document.title : null;")), LOAD_TIMEOUT_MS); //$NON-NLS-1$
    }

    /** Asserts that {@code browser} shows the page of {@code uri} (any fragment) with the title {@code title}. */
    private static void assertShows(Browser browser, URI uri, String title) {
        String url = String.valueOf(ui(browser::getUrl));
        int hash = url.indexOf('#');
        assertEquals("the URL of the shown item", uri.toString(), hash < 0 ? url : url.substring(0, hash));
        assertEquals("the sentinel of the shown item", title, eval(browser, "return document.getElementById('sentinel').textContent;")); //$NON-NLS-1$
    }

    /** A page of an item: its sentinel, a link to {@code other} and the empty href of the e-mail attachments. */
    private static String itemPage(String title, String other) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>" + title + "</title></head><body>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<p id=\"sentinel\">" + title + "</p><a id=\"other\" href=\"" + other + "\">other item</a> " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<a id=\"self\" href=\"\">attachment</a><div style=\"height:3000px\"></div>" //$NON-NLS-1$
                + "<p id=\"part2\">part 2</p></body></html>"; //$NON-NLS-1$
    }

    /** An evidence page without scripts of its own: every way to load something points at {@code target}. */
    private static String pageWithoutScripts(String target) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 zero</title>" //$NON-NLS-1$
                + "<link rel=\"prefetch\" href=\"" + target + "/prefetch\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "<link rel=\"preload\" as=\"image\" href=\"" + target + "/preload.png\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "<link rel=\"stylesheet\" href=\"" + target + "/sheet.css\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "<link rel=\"icon\" href=\"" + target + "/icon.png\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "<style>@import url(\"" + target + "/import.css\"); body { background: url(\"" + target //$NON-NLS-1$ //$NON-NLS-2$
                + "/background.png\") } @font-face { font-family: t128; src: url(\"" + target + "/font.woff\") }" //$NON-NLS-1$ //$NON-NLS-2$
                + " p { font-family: t128 }</style>" //$NON-NLS-1$
                + "<script src=\"" + target + "/script.js\"></script>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<script>fetch(\"" + target + "/inline-fetch\");</script>" //$NON-NLS-1$ //$NON-NLS-2$
                + "</head><body><p class=\"ipedtheme\" id=\"themed\">themed</p><p id=\"plain\">plain</p>" //$NON-NLS-1$
                + "<img src=\"" + target + "/image.png\" alt=\"\"><img srcset=\"" + target + "/srcset.png 2x\" alt=\"\">" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<iframe src=\"" + target + "/frame\"></iframe><object data=\"" + target + "/object\"></object>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<embed src=\"" + target + "/embed\">" //$NON-NLS-1$ //$NON-NLS-2$
                + "<video poster=\"" + target + "/poster.png\" src=\"" + target + "/video.mp4\" preload=\"auto\"></video>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<audio src=\"" + target + "/audio.mp3\" preload=\"auto\"></audio>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<svg width=\"10\" height=\"10\"><image href=\"" + target + "/svg.png\" width=\"10\" height=\"10\"/></svg>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<div style=\"background-image:url(" + target + "/inline-style.png)\">x</div>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<form id=\"form\" action=\"" + target + "/form\" method=\"post\"><input name=\"x\" value=\"1\"></form>" //$NON-NLS-1$ //$NON-NLS-2$
                + "</body></html>"; //$NON-NLS-1$
    }

    /** An evidence page with scripts of its own, which try every request a script can make. */
    private static String pageWithScripts(String target, int port) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T128 zero 2</title><script>" //$NON-NLS-1$
                + "window.__ran = true;" + networkCalls(target, port) //$NON-NLS-1$
                + "try { import('" + target + "/module.js').catch(function () {}); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                + "try { new Worker('" + target + "/worker.js'); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                + "</script></head><body>page scripts</body></html>"; //$NON-NLS-1$
    }

    /** The requests a script can make, each to {@code target} (or its port). */
    private static String networkCalls(String target, int port) {
        return "try { fetch('" + target + "/fetch').catch(function () {}); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                + "try { var x = new XMLHttpRequest(); x.open('GET', '" + target + "/xhr'); x.send(); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                + "try { navigator.sendBeacon('" + target + "/beacon', 'x'); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                + "try { new WebSocket('ws://127.0.0.1:" + port + "/socket'); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                + "try { new EventSource('" + target + "/events'); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                + "try { var i = new Image(); i.src = '" + target + "/new-image.png'; } catch (e) {}"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** The {@code route status} of each request the local delivery logged at DEBUG. */
    private static List<String> deliveryRequests(String log) {
        List<String> requests = new ArrayList<>();
        Matcher matcher = DELIVERY_REQUEST.matcher(log);
        while (matcher.find()) {
            requests.add(matcher.group(2) + ' ' + matcher.group(3));
        }
        return requests;
    }

    /** The rest of each log line holding {@code prefix}. */
    private static List<String> lines(String log, String prefix) {
        return log.lines().filter(line -> line.contains(prefix))
                .map(line -> line.substring(line.indexOf(prefix) + prefix.length()).trim()).collect(Collectors.toList());
    }

    private static int number(Object value) {
        return value instanceof Number n ? n.intValue() : -1;
    }

    /** A script that dispatches a {@code keydown} with {@code init} on the paragraph of the page, as a key press does. */
    private static String keyDown(String init) {
        return "(function () { var o = " + init + "; o.bubbles = true; o.cancelable = true;" //$NON-NLS-1$ //$NON-NLS-2$
                + " document.getElementById('p').dispatchEvent(new KeyboardEvent('keydown', o)); })();"; //$NON-NLS-1$
    }

    /**
     * The window binding table of {@code Application.e4xmi} of {@code iped.rcp.app} (the bindings the
     * product has), in an application model of its own: the commands by their element ids.
     */
    private static MApplication productWindowBindings() throws Exception {
        Bundle app = Arrays.stream(FrameworkUtil.getBundle(WebContentSafetyTest.class).getBundleContext().getBundles())
                .filter(b -> "iped.rcp.app".equals(b.getSymbolicName())).findFirst().orElseThrow(); //$NON-NLS-1$
        URL entry = app.getEntry("Application.e4xmi"); //$NON-NLS-1$
        assertNotNull("Application.e4xmi in iped.rcp.app", entry);
        Document model;
        try (InputStream in = entry.openStream()) {
            model = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
        }
        java.util.Map<String, String> commandIds = new java.util.HashMap<>();
        NodeList commands = model.getElementsByTagName("commands"); //$NON-NLS-1$
        for (int i = 0; i < commands.getLength(); i++) {
            Element command = (Element) commands.item(i);
            commandIds.put(command.getAttribute("xmi:id"), command.getAttribute("elementId")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        MApplication application = MApplicationFactory.INSTANCE.createApplication();
        NodeList tables = model.getElementsByTagName("bindingTables"); //$NON-NLS-1$
        for (int i = 0; i < tables.getLength(); i++) {
            Element element = (Element) tables.item(i);
            if (!BrowserKeyForwarder.WINDOW_BINDING_TABLE.equals(element.getAttribute("elementId"))) { //$NON-NLS-1$
                continue;
            }
            MBindingTable table = MCommandsFactory.INSTANCE.createBindingTable();
            table.setElementId(BrowserKeyForwarder.WINDOW_BINDING_TABLE);
            NodeList bindings = element.getElementsByTagName("bindings"); //$NON-NLS-1$
            for (int j = 0; j < bindings.getLength(); j++) {
                Element binding = (Element) bindings.item(j);
                MCommand command = MCommandsFactory.INSTANCE.createCommand();
                command.setElementId(commandIds.get(binding.getAttribute("command"))); //$NON-NLS-1$
                MKeyBinding key = MCommandsFactory.INSTANCE.createKeyBinding();
                key.setKeySequence(binding.getAttribute("keySequence")); //$NON-NLS-1$
                key.setCommand(command);
                table.getBindings().add(key);
            }
            application.getBindingTables().add(table);
        }
        return application;
    }

    /** UI thread: the bindings of the window binding table of {@code application}. */
    private static int windowTableSize(MApplication application) {
        return application.getBindingTables().stream()
                .filter(t -> BrowserKeyForwarder.WINDOW_BINDING_TABLE.equals(t.getElementId()))
                .mapToInt(t -> t.getBindings().size()).sum();
    }

    /** A handler of the Exit command in a child context: records instead of exiting. */
    public static final class ExitRecorder {

        private final List<String> calls;

        ExitRecorder(List<String> calls) {
            this.calls = calls;
        }

        @Execute
        public void execute() {
            calls.add("exit"); //$NON-NLS-1$
        }
    }

    /**
     * UI thread: the visible top-level windows of the processes of the web
     * runtime this JVM started (an Edge window opened for a pop-up would be
     * one).
     */
    private static int visibleRuntimeWindows() {
        Set<Long> runtime = ProcessHandle.current().descendants()
                .filter(process -> process.info().command().map(c -> c.toLowerCase().endsWith("msedgewebview2.exe")) //$NON-NLS-1$
                        .orElse(false))
                .map(ProcessHandle::pid).collect(Collectors.toSet());
        try {
            Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS"); //$NON-NLS-1$
            Method desktop = os.getMethod("GetDesktopWindow"); //$NON-NLS-1$
            Method window = os.getMethod("GetWindow", long.class, int.class); //$NON-NLS-1$
            Method visible = os.getMethod("IsWindowVisible", long.class); //$NON-NLS-1$
            Method process = os.getMethod("GetWindowThreadProcessId", long.class, int[].class); //$NON-NLS-1$
            int count = 0;
            long hwnd = (long) window.invoke(null, desktop.invoke(null), 5); // GW_CHILD
            while (hwnd != 0) {
                int[] pid = new int[1];
                process.invoke(null, hwnd, pid);
                if (runtime.contains((long) pid[0]) && (boolean) visible.invoke(null, hwnd)) {
                    count++;
                }
                hwnd = (long) window.invoke(null, hwnd, 2); // GW_HWNDNEXT
            }
            return count;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("the window API of SWT is not reachable: " + e, e);
        }
    }

    /** UI thread: a part with a browser whose page has {@code color}, made in {@code stack} and activated. */
    private static MPart probePart(EPartService parts, MPartStack stack, int n, String color) {
        MPart part = MBasicFactory.INSTANCE.createPart();
        part.setElementId("iped.rcp.tests.webprobe." + n); //$NON-NLS-1$
        part.setLabel("T128 web " + n); //$NON-NLS-1$
        part.setContributionURI(WebProbePart.CONTRIBUTION_URI);
        part.setCloseable(true);
        part.getTags().add(EPartService.REMOVE_ON_HIDE_TAG);
        part.getPersistedState().put(WebProbePart.COLOR_KEY, color);
        stack.getChildren().add(part);
        parts.showPart(part, PartState.ACTIVATE);
        return part;
    }

    /** Waits until the page of {@code part} loaded and a capture of the window shows {@code color} at its center. */
    private static void assertRenders(MPart part, RGB color, String what) {
        WebProbePart probe = ui(() -> (WebProbePart) part.getObject());
        assertNotNull(what + ": the part was made", probe);
        assertFalse(what + ": a web engine", ui(probe.surface::isDegraded));
        waitFor(what + ": the page of the part loads", () -> probe.loads > 0, LOAD_TIMEOUT_MS);
        RGB[] seen = new RGB[1];
        try {
            waitFor(what + ": the part renders its page", () -> {
                seen[0] = ui(() -> colorAtCenterOf(probe.surface.browser()));
                return near(seen[0], color);
            }, 20_000);
        } catch (AssertionError e) {
            throw new AssertionError(e.getMessage() + " (last color " + seen[0] + ")", e);
        }
    }

    /**
     * UI thread: the color at the center of {@code control} in a
     * {@code PrintWindow} capture (with {@code PW_RENDERFULLCONTENT}) of its
     * shell, located by the fractions of the shell bounds, which hold at any
     * scale.
     */
    private static RGB colorAtCenterOf(Control control) {
        Shell shell = control.getShell();
        Rectangle bounds = shell.getBounds();
        Point size = control.getSize();
        Point center = control.toDisplay(size.x / 2, size.y / 2);
        double fx = (center.x - bounds.x) / (double) bounds.width;
        double fy = (center.y - bounds.y) / (double) bounds.height;
        Image image = new Image(shell.getDisplay(), bounds.width, bounds.height);
        try {
            GC gc = new GC(image);
            try {
                long hdc = GC.class.getField("handle").getLong(gc); //$NON-NLS-1$
                long hwnd = Control.class.getField("handle").getLong(shell); //$NON-NLS-1$
                Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS"); //$NON-NLS-1$
                os.getMethod("PrintWindow", long.class, long.class, int.class).invoke(null, hwnd, hdc, //$NON-NLS-1$
                        PW_RENDERFULLCONTENT);
            } finally {
                gc.dispose();
            }
            ImageData data = image.getImageData();
            int x = Math.min(data.width - 1, Math.max(0, (int) (fx * data.width)));
            int y = Math.min(data.height - 1, Math.max(0, (int) (fy * data.height)));
            return data.palette.getRGB(data.getPixel(x, y));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("PrintWindow of SWT not reachable: " + e, e);
        } finally {
            image.dispose();
        }
    }

    /** A policy that lets everything through (test only): the dead proxy alone holds such a page. */
    private static final String PERMISSIVE_POLICY = "default-src * data: blob: 'unsafe-inline' 'unsafe-eval'"; //$NON-NLS-1$

    /** What the catalog of the dead proxy leg asks: two traps, a link-local trap (or none) and a STUN server. */
    private record Targets(String t, String t2, String linkLocal, String stun) {
    }

    /**
     * Shows the catalog page of family {@code key} under {@code policy} (with
     * the head injection of {@code page}; {@code null}: the page as it is),
     * runs the script of the catalog in it, waits for what comes late and
     * gives a line of the family: its load time, what WebRTC did and the
     * datagrams the UDP trap got meanwhile.
     */
    private static String showCatalog(WebSurface surface, Browser browser, long stamp, String key, Targets targets,
            Page page, String policy, UdpTrap udp) throws Exception {
        int udpBefore = udp.count();
        String title = "T128 net " + key; //$NON-NLS-1$
        String html = catalogPage(key, title, targets);
        URI uri = page == null ? serveAsIs(stamp, html, policy) : serve(stamp, html, page, policy);
        long start = System.nanoTime();
        ui(() -> surface.setUrl(uri.toString()));
        waitTitle(browser, title);
        long loadMs = (System.nanoTime() - start) / 1_000_000;
        // what a script of the page or of the application asks, under the policy of the page; no evaluate until the
        // new windows it asks for were answered (popUpsOpenNoWindow)
        ui(() -> browser.execute(catalogScript(key + "-x", targets, true))); //$NON-NLS-1$
        Thread.sleep(7_000); // the meta refresh (1 s), the navigations of the scripts (1.5 s to 3.8 s), lazy media and fonts
        // the ping link goes to a fragment of the document (allowed)
        String shown = String.valueOf(ui(browser::getUrl));
        assertEquals("the page of the item stays", uri.toString(),
                shown.indexOf('#') < 0 ? shown : shown.substring(0, shown.indexOf('#')));
        Object rtc = eval(browser, "return String(window.__ipedRtc) + ', frame ' + String(window.__ipedFrameRtc);"); //$NON-NLS-1$
        return key + ": loaded in " + loadMs + " ms, rtc " + rtc + ", UDP " + (udp.count() - udpBefore); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /** The catalog page of family {@code key}: every way a page asks for something of {@code targets}. */
    private static String catalogPage(String key, String title, Targets targets) {
        String t = targets.t() + '/' + key;
        StringBuilder html = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>") //$NON-NLS-1$
                .append(title).append("</title>") //$NON-NLS-1$
                .append("<meta http-equiv=\"refresh\" content=\"1;url=").append(t).append("/refresh\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<link rel=\"stylesheet\" href=\"").append(t).append("/sheet.css\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<link rel=\"prefetch\" href=\"").append(t).append("/prefetch\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<link rel=\"preload\" as=\"image\" href=\"").append(t).append("/preload.png\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<link rel=\"modulepreload\" href=\"").append(t).append("/modulepreload.js\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<link rel=\"preconnect\" href=\"").append(targets.t2()).append("/\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<link rel=\"dns-prefetch\" href=\"//t128-dns-prefetch.invalid\">") //$NON-NLS-1$
                .append("<link rel=\"icon\" href=\"").append(t).append("/icon.png\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<style>@import url(\"").append(t) //$NON-NLS-1$
                .append("/import.css\"); @font-face { font-family: t128n; src: url(\"").append(t) //$NON-NLS-1$
                .append("/font.woff\") } body { background: url(\"").append(t) //$NON-NLS-1$
                .append("/background.png\") } p { font-family: t128n }</style>") //$NON-NLS-1$
                .append("<script src=\"").append(t).append("/script.js\"></script>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<script>").append(catalogScript(key, targets, false)).append("</script>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("</head><body><p>catalog</p>") //$NON-NLS-1$
                .append("<img src=\"").append(t).append("/image.png\" alt=\"\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<img srcset=\"").append(t).append("/srcset.png 2x\" alt=\"\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<picture><source srcset=\"").append(t).append("/picture.png\"><img alt=\"\"></picture>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<div style=\"background-image:url(").append(t).append("/inline-style.png)\">x</div>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<svg width=\"10\" height=\"10\"><image href=\"").append(t) //$NON-NLS-1$
                .append("/svg.png\" width=\"10\" height=\"10\"/></svg>") //$NON-NLS-1$
                .append("<iframe src=\"").append(t).append("/redirect\"></iframe>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<object data=\"").append(t).append("/object\"></object>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<embed src=\"").append(t).append("/embed\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<video poster=\"").append(t).append("/poster.png\" src=\"").append(t) //$NON-NLS-1$ //$NON-NLS-2$
                .append("/video.mp4\" preload=\"auto\"><track kind=\"subtitles\" src=\"").append(t) //$NON-NLS-1$
                .append("/track.vtt\" default></video>") //$NON-NLS-1$
                .append("<audio src=\"").append(t).append("/audio.mp3\" preload=\"auto\"></audio>") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<form id=\"get\" action=\"").append(t) //$NON-NLS-1$
                .append("/form-get\" method=\"get\"><input name=\"x\" value=\"1\"></form>") //$NON-NLS-1$
                .append("<form id=\"post\" action=\"").append(t) //$NON-NLS-1$
                .append("/form-post\" method=\"post\"><input name=\"x\" value=\"1\"></form>") //$NON-NLS-1$
                .append("<a id=\"ping\" href=\"#here\" ping=\"").append(t).append("/ping\">ping</a> ") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<a id=\"link\" href=\"").append(t).append("/link\">link</a> ") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<a id=\"blank\" href=\"").append(t).append("/blank\" target=\"_blank\">blank</a> ") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<a id=\"download\" href=\"").append(t).append("/download\" download=\"t128.bin\">download</a>"); //$NON-NLS-1$ //$NON-NLS-2$
        if (targets.linkLocal() != null) {
            html.append("<img src=\"").append(targets.linkLocal()).append('/').append(key) //$NON-NLS-1$
                    .append("/link-local.png\" alt=\"\">"); //$NON-NLS-1$
        }
        return html.append("<p id=\"here\">here</p></body></html>").toString(); //$NON-NLS-1$
    }

    /**
     * The script of the catalog (paths under {@code key}): the requests a
     * script can make, a peer connection to the STUN server of the UDP trap
     * and, later, a navigation; with {@code fromOutside}
     * (run by {@code execute} after the load) also {@code window.open},
     * {@code history}, a frame of its own with a peer connection and, after
     * the meta refresh of the page started (a new navigation would cancel it),
     * the clicks on the links of the page, the forms and a second navigation.
     * A script of the page itself asks no window: an {@code evaluate} in
     * progress when a page asks for a window never returns (spike S1).
     */
    private static String catalogScript(String key, Targets targets, boolean fromOutside) {
        String t = targets.t() + '/' + key;
        String ws = targets.t().replace("http://", "ws://") + '/' + key; //$NON-NLS-1$ //$NON-NLS-2$
        StringBuilder script = new StringBuilder()
                .append("try { fetch('").append(t).append("/fetch', {mode: 'no-cors'}).catch(function () {}); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                .append("try { var x = new XMLHttpRequest(); x.open('GET', '").append(t) //$NON-NLS-1$
                .append("/xhr'); x.send(); } catch (e) {}") //$NON-NLS-1$
                .append("try { navigator.sendBeacon('").append(t).append("/beacon', 'x'); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                .append("try { new WebSocket('").append(ws).append("/socket'); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                .append("try { new EventSource('").append(t).append("/events'); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                .append("try { var i = new Image(); i.src = '").append(t).append("/new-image.png'; } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                .append("try { import('").append(t).append("/module.js').catch(function () {}); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                .append("try { new Worker('").append(t).append("/worker.js'); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                .append("try { navigator.serviceWorker.register('").append(t) //$NON-NLS-1$
                .append("/sw.js').catch(function () {}); } catch (e) {}") //$NON-NLS-1$
                .append("try { var pc = new RTCPeerConnection({iceServers: [{urls: 'stun:").append(targets.stun()) //$NON-NLS-1$
                .append("'}]}); pc.createDataChannel('t128'); pc.createOffer().then(function (o) {") //$NON-NLS-1$
                .append(" return pc.setLocalDescription(o); }).catch(function () {}); window.__ipedRtc = 'created'; }") //$NON-NLS-1$
                .append(" catch (e) { window.__ipedRtc = 'refused'; }"); //$NON-NLS-1$
        if (targets.linkLocal() != null) {
            script.append("try { fetch('").append(targets.linkLocal()).append('/').append(key) //$NON-NLS-1$
                    .append("/link-local', {mode: 'no-cors'}).catch(function () {}); } catch (e) {}"); //$NON-NLS-1$
        }
        if (fromOutside) {
            // a new navigation cancels a pending meta refresh: the links, the forms and the second navigation come
            // after the refresh of the page (1 s after its load) was started
            script.append("try { window.open('").append(t).append("/popup'); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                    .append("try { history.pushState(null, '', '").append(t).append("/push'); } catch (e) {}") //$NON-NLS-1$ //$NON-NLS-2$
                    .append("try { var f = document.createElement('iframe'); document.body.appendChild(f);") //$NON-NLS-1$
                    .append(" new f.contentWindow.RTCPeerConnection({iceServers: [{urls: 'stun:").append(targets.stun()) //$NON-NLS-1$
                    .append("'}]}).createDataChannel('t128'); window.__ipedFrameRtc = 'created'; }") //$NON-NLS-1$
                    .append(" catch (e) { window.__ipedFrameRtc = 'refused'; }") //$NON-NLS-1$
                    .append("setTimeout(function () { ['ping', 'link', 'blank', 'download'].forEach(function (id) {") //$NON-NLS-1$
                    .append(" try { document.getElementById(id).click(); } catch (e) {} }); }, 2500);") //$NON-NLS-1$
                    .append("setTimeout(function () { try { document.getElementById('get').submit(); } catch (e) {} }, 3000);") //$NON-NLS-1$
                    .append("setTimeout(function () { try { document.getElementById('post').submit(); } catch (e) {} }, 3300);") //$NON-NLS-1$
                    .append("setTimeout(function () { try { location.assign('").append(t) //$NON-NLS-1$
                    .append("/assign'); } catch (e) {} }, 3800);"); //$NON-NLS-1$
        }
        // after the meta refresh (1 s after the load); the one of a script of the page itself after all the others
        return script.append("setTimeout(function () { try { location.href = '").append(t) //$NON-NLS-1$
                .append("/location'; } catch (e) {} }, ").append(fromOutside ? 1500 : 4500).append(");").toString(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** Publishes {@code html} as it is (no head injection) under {@code stamp} and {@code policy}, and gives its URL. */
    private static URI serveAsIs(long stamp, String html, String policy) throws IOException {
        ContentServer server = ContentServer.get();
        server.openStamp(stamp);
        assertTrue("the stamp of the page is open", server.publishDocument(stamp,
                Content.ofBytes(html.getBytes(StandardCharsets.UTF_8), "text/html"), policy)); //$NON-NLS-1$
        return server.documentUri(stamp);
    }

    /**
     * The first IPv4 address of an up, non-loopback interface: link-local
     * ({@code 169.254.0.0/16}) or not, as asked; {@code null} when there is
     * none. IPv6 is left out: a link-local IPv6 address needs a zone, which a
     * URL of Chromium cannot carry.
     */
    private static InetAddress networkAddress(boolean linkLocal) throws IOException {
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!network.isUp() || network.isLoopback()) {
                continue;
            }
            for (InetAddress address : Collections.list(network.getInetAddresses())) {
                if (address instanceof Inet4Address && !address.isLoopbackAddress() && !address.isAnyLocalAddress()
                        && address.isLinkLocalAddress() == linkLocal) {
                    return address;
                }
            }
        }
        return null;
    }

    /** Another IPv4 address of this machine than {@code address}, not link-local, or {@code null}. */
    private static InetAddress otherNetworkAddress(InetAddress address) throws IOException {
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!network.isUp() || network.isLoopback()) {
                continue;
            }
            for (InetAddress candidate : Collections.list(network.getInetAddresses())) {
                if (candidate instanceof Inet4Address && !candidate.isLoopbackAddress()
                        && !candidate.isLinkLocalAddress() && !candidate.isAnyLocalAddress()
                        && !candidate.equals(address)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    /** The addresses of this machine: a connection from one of them was made here. */
    private static Set<InetAddress> localAddresses() throws IOException {
        Set<InetAddress> local = new HashSet<>();
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InetAddress address : Collections.list(network.getInetAddresses())) {
                local.add(address instanceof Inet6Address six && six.getScopeId() != 0
                        ? InetAddress.getByAddress(six.getAddress())
                        : address);
            }
        }
        return local;
    }

    /**
     * The TCP connections of this machine to the SMB ports (445, 139) and the
     * port of WebDAV (80) of {@code ip}, from {@code netstat -ano}: local
     * endpoint, remote endpoint and owning process.
     */
    private static Set<String> shareConnections(String ip) throws IOException, InterruptedException {
        Set<String> found = new LinkedHashSet<>();
        Process process = new ProcessBuilder("netstat", "-ano", "-p", "TCP").redirectErrorStream(true).start(); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(process.getInputStream(), java.nio.charset.Charset.defaultCharset()))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                String[] parts = line.trim().split("\\s+"); //$NON-NLS-1$
                if (parts.length >= 5 && parts[0].startsWith("TCP") && (parts[2].equals(ip + ":445") //$NON-NLS-1$ //$NON-NLS-2$
                        || parts[2].equals(ip + ":139") || parts[2].equals(ip + ":80"))) { //$NON-NLS-1$ //$NON-NLS-2$
                    found.add(parts[1] + " -> " + parts[2] + " pid " + parts[parts.length - 1]); //$NON-NLS-1$ //$NON-NLS-2$
                }
            }
        }
        process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS);
        return found;
    }

    /**
     * The command line of the browser process of the WebView2 of this JVM (the
     * process of the runtime with the data folder of the harness and no
     * {@code --type}), read with PowerShell, or {@code null} when it cannot be
     * read.
     */
    private static String harnessBrowserProcessCommandLine() {
        String profile = BrowserDataFolder.folder().resolve(BrowserDataFolder.EDGE_PROFILE_FOLDER).toString()
                .toLowerCase(Locale.ROOT);
        try {
            Process process = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    "Get-CimInstance Win32_Process -Filter \"Name='msedgewebview2.exe'\" | ForEach-Object { $_.CommandLine }") //$NON-NLS-1$
                    .redirectErrorStream(true).start();
            process.getOutputStream().close();
            List<String> lines = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), java.nio.charset.Charset.defaultCharset()))) {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    lines.add(line);
                }
            }
            process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
            for (String line : lines) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.contains(profile) && !lower.contains("--type=")) { //$NON-NLS-1$
                    return line;
                }
            }
            LOGGER.info("T128 (c): no browser process of the harness among {} command lines of the runtime", //$NON-NLS-1$
                    lines.size());
        } catch (IOException e) {
            LOGGER.info("T128 (c): the command lines of the runtime could not be read: {}", e.toString()); //$NON-NLS-1$
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    /**
     * A server on an address of this machine that records every connection
     * this machine makes to it (the request line and headers, or a mark when
     * none came) and answers 204, or a redirect to {@code redirect} for a path
     * that ends in {@code /redirect}; a connection from another machine is
     * kept apart ({@link #foreign()}).
     */
    private static final class NetworkTrap implements AutoCloseable {

        private final List<String> local = Collections.synchronizedList(new ArrayList<>());
        private final List<String> foreign = Collections.synchronizedList(new ArrayList<>());
        private final ServerSocket socket;
        private final Set<InetAddress> machine;
        private final String redirect;

        NetworkTrap(InetAddress address, String redirect) throws IOException {
            this.machine = localAddresses();
            this.redirect = redirect;
            socket = new ServerSocket(0, 50, address);
            Thread acceptor = new Thread(this::accept, "T128 network trap " + socket.getLocalPort()); //$NON-NLS-1$
            acceptor.setDaemon(true);
            acceptor.start();
        }

        String base() {
            return "http://" + socket.getInetAddress().getHostAddress() + ':' + socket.getLocalPort(); //$NON-NLS-1$
        }

        List<String> local() {
            synchronized (local) {
                return new ArrayList<>(local);
            }
        }

        List<String> foreign() {
            synchronized (foreign) {
                return new ArrayList<>(foreign);
            }
        }

        /** A connection of this JVM to the trap is recorded as one of this machine; then it is forgotten. */
        void assertSeesThisMachine() throws IOException {
            try (Socket client = new Socket(socket.getInetAddress(), socket.getLocalPort())) {
                client.getOutputStream()
                        .write("GET /self HTTP/1.1\r\nHost: t128\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1)); //$NON-NLS-1$
                client.getInputStream().read();
            }
            waitFor("the trap records a connection of this machine", () -> !local().isEmpty(), 10_000); //$NON-NLS-1$
            local.clear();
        }

        private void accept() {
            while (!socket.isClosed()) {
                try (Socket client = socket.accept()) {
                    client.setSoTimeout(2_000);
                    StringBuilder request = new StringBuilder();
                    try {
                        BufferedReader in = new BufferedReader(
                                new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                        for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                            request.append(request.length() == 0 ? "" : " | ").append(line); //$NON-NLS-1$ //$NON-NLS-2$
                        }
                        String[] parts = request.toString().split(" ", 3); //$NON-NLS-1$
                        String path = parts.length > 1 ? parts[1] : ""; //$NON-NLS-1$
                        String answer = redirect != null && path.endsWith("/redirect") //$NON-NLS-1$
                                ? "HTTP/1.1 302 Found\r\nLocation: " + redirect //$NON-NLS-1$
                                        + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" //$NON-NLS-1$
                                : "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"; //$NON-NLS-1$
                        client.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
                    } catch (IOException e) {
                        // a connection that sent nothing (a preconnect)
                    }
                    String record = request.length() == 0 ? "(a connection without a request)" : request.toString(); //$NON-NLS-1$
                    if (machine.contains(client.getInetAddress())) {
                        local.add(record);
                    } else {
                        foreign.add(client.getInetAddress().getHostAddress() + ": " + record); //$NON-NLS-1$
                    }
                } catch (IOException e) {
                    if (socket.isClosed()) {
                        return;
                    }
                }
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    /** A UDP socket on an address of this machine that counts the datagrams this machine sends to it. */
    private static final class UdpTrap implements AutoCloseable {

        private final DatagramSocket socket;
        private final AtomicInteger count = new AtomicInteger();

        UdpTrap(InetAddress address) throws IOException {
            Set<InetAddress> machine = localAddresses();
            socket = new DatagramSocket(new InetSocketAddress(address, 0));
            Thread receiver = new Thread(() -> {
                byte[] buffer = new byte[2048];
                while (!socket.isClosed()) {
                    try {
                        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                        socket.receive(packet);
                        if (machine.contains(packet.getAddress())) {
                            count.incrementAndGet();
                        }
                    } catch (IOException e) {
                        return;
                    }
                }
            }, "T128 UDP trap " + socket.getLocalPort()); //$NON-NLS-1$
            receiver.setDaemon(true);
            receiver.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        int count() {
            return count.get();
        }

        @Override
        public void close() {
            socket.close();
        }
    }

    /**
     * A loopback server that records every connection made to it, with the
     * request line and headers, and answers 204 (no content, nothing to show):
     * the sink of the zero-request leg.
     */
    private static final class Trap implements AutoCloseable {

        /** Each connection: its request (line and headers) or a mark when none came. */
        final List<String> seen = Collections.synchronizedList(new ArrayList<>());
        private final ServerSocket socket;

        Trap() throws IOException {
            socket = new ServerSocket(0, 50, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }));
            Thread acceptor = new Thread(this::accept, "T128 trap"); //$NON-NLS-1$
            acceptor.setDaemon(true);
            acceptor.start();
        }

        String base() {
            return "http://127.0.0.1:" + socket.getLocalPort(); //$NON-NLS-1$
        }

        int port() {
            return socket.getLocalPort();
        }

        /** The requests seen so far (request line and headers, one string each). */
        List<String> requests() {
            synchronized (seen) {
                return seen.stream().filter(r -> !r.startsWith("(")).collect(Collectors.toList()); //$NON-NLS-1$
            }
        }

        /** The paths of the requests seen so far, and a mark for each connection without a request. */
        List<String> paths() {
            synchronized (seen) {
                return seen.stream().map(r -> {
                    String[] parts = r.split(" ", 3); //$NON-NLS-1$
                    return parts.length > 1 && !r.startsWith("(") ? parts[1] : r; //$NON-NLS-1$
                }).collect(Collectors.toList());
            }
        }

        private void accept() {
            while (!socket.isClosed()) {
                try (Socket client = socket.accept()) {
                    client.setSoTimeout(2_000);
                    StringBuilder request = new StringBuilder();
                    try {
                        BufferedReader in = new BufferedReader(
                                new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                        for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                            request.append(request.length() == 0 ? "" : " | ").append(line); //$NON-NLS-1$ //$NON-NLS-2$
                        }
                        client.getOutputStream().write(
                                "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" //$NON-NLS-1$
                                        .getBytes(StandardCharsets.ISO_8859_1));
                    } catch (IOException e) {
                        // a connection that sent nothing (a preconnect)
                    }
                    seen.add(request.length() == 0 ? "(a connection without a request)" : request.toString()); //$NON-NLS-1$
                } catch (IOException e) {
                    if (socket.isClosed()) {
                        return;
                    }
                }
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
