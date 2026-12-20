package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.e4.core.contexts.ContextInjectionFactory;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.DOMException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.AnalysisConfig;
import iped.engine.config.ConfigurationManager;
import iped.io.IStreamSource;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.app.theme.ThemeManager;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.CaseHelp;
import iped.rcp.core.items.ExternalOpenPolicy;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.viewers.web.WebSurface;
import iped.rcp.views.common.ExternalOpenUi;
import iped.utils.FileContentSource;
import iped.viewers.HtmlViewer;
import iped.viewers.api.AbstractViewer;

/**
 * Tasks T133 and T127 (inventory VW-05, VW-21, VW-25, VW-28 and VW-29;
 * FR-011/FR-018/FR-031): the SWT HTML viewer of the preview, over the web
 * infrastructure of task T128, in the workbench under test.
 * <ul>
 * <li>the hits the viewer highlights ({@code ipedHit-*}) are the hits of the
 * legacy {@code HtmlViewer}: on a fixed set of pages (the cases of the legacy
 * walk: text inside {@code script} and {@code style}, {@code details}, terms
 * that start at the same position, entities, foreign content, many hits) and
 * on HTML items of the case copy found by a query, the legacy
 * {@code highlightNode} runs — the legacy code itself, on an instance made
 * without its constructor, which would build a {@code JFXPanel} — over the
 * document the web engine built for the page, read back without the hits;
 * count and texts of the hits are the same;</li>
 * <li>the scripts of the page never run, and the page loads nothing: a
 * loopback trap every resource of the page points to gets no request, and the
 * local delivery serves only the document (the probe of task T128);</li>
 * <li>a document of more than 10 MB shows the page of the legacy text with the
 * link, and the link opens a copy of the document outside, under the
 * double-click policy (the launcher of {@link ExternalOpenUi} replaced by a
 * recorder);</li>
 * <li>in the dark theme the chrome of the preview is dark, the elements of the
 * class {@code ipedtheme} take the colors of the theme and the evidence HTML
 * keeps its own;</li>
 * <li>the help page of the case ({@code <case>/iped/help/Help_<locale>.htm},
 * task T127) is in the preview when the case opens, also for a coordinator
 * made after the case opened (the case of the program arguments), and by
 * Help ▸ Help, which brings the preview to the front;</li>
 * <li>"copy viewer image" takes the page as the screen shows it (Windows:
 * {@code PrintWindow} with {@code PW_RENDERFULLCONTENT});</li>
 * <li>the HTML types are rendered by the SWT HTML viewer, and the preview
 * registers only SWT viewers: the legacy fallback (step L2a of task T154: the
 * {@code JFXPanel} of its legacy HTML viewer started JavaFX as soon as the
 * preview was created; the e-mail viewer left it in task T135 and the PDF
 * viewer, the last one, in task T136) is no longer in the bundle since task
 * T143, which deleted it with the bridge.</li>
 * </ul>
 * Pages that are not items go through a probe multi-viewer in a shell of the
 * test (inputs with terms of the test, stamps opened and retired in the local
 * delivery by the test) or through {@link ViewerLoadCoordinator#showContent};
 * case items through the selection, as the results table publishes it. The
 * reopening of the case puts the bookmark files of the case copy back
 * ({@link CaseBookmarkFiles}); the theme, the policy and the launcher are put
 * back after each test.
 */
public class HtmlViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(HtmlViewerTest.class);

    static final String PREVIEW_PART_ID = "iped.rcp.viewers.part.preview";
    static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables";

    private static final long LOAD_TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    /** HTML items with a content term: the preview highlights the term. */
    private static final String HITS_QUERY = "content:linux AND contentType:html";
    /** Items of the case compared with the legacy highlight. */
    private static final int CASE_ITEMS = 6;
    /** Largest case item read back from the page (the document travels as JSON). */
    private static final long MAX_CASE_BYTES = 2_000_000;
    /** Stamps of the probe pages, far above the stamps of the coordinators. */
    private static final AtomicLong PROBE_STAMPS = new AtomicLong(910_000_000_000_000_000L);
    private static final Pattern DELIVERY_REQUEST = Pattern.compile("Content request (GET|HEAD) (\\S+) -> (\\d+)"); //$NON-NLS-1$
    private static final Pattern TITLE = Pattern.compile("<title>(.*?)</title>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE); //$NON-NLS-1$
    private static final boolean WINDOWS = "win32".equals(SWT.getPlatform()); //$NON-NLS-1$

    /**
     * Serializes the document of the page for the legacy walk: elements with
     * their names and children, text nodes with their values, every other
     * node by its type; the hits of the viewer ({@code span} with an id
     * {@code ipedHit-*}) and the text nodes beside them are merged back into
     * the text node they were split from.
     */
    static final String SERIALIZE = "return (function () {" //$NON-NLS-1$
            + "function isHit(n) { return n.nodeType === 1 && n.nodeName === 'SPAN' && /^ipedHit-/.test(n.getAttribute('id') || ''); }" //$NON-NLS-1$
            + "function ser(n) {" //$NON-NLS-1$
            + " if (n.nodeType === 3) { return {t: 3, v: n.nodeValue}; }" //$NON-NLS-1$
            + " if (n.nodeType !== 1) { return {t: n.nodeType}; }" //$NON-NLS-1$
            + " var c = [], run = null;" //$NON-NLS-1$
            + " for (var ch = n.firstChild; ch; ch = ch.nextSibling) {" //$NON-NLS-1$
            + "  if (ch.nodeType === 3 || isHit(ch)) {" //$NON-NLS-1$
            + "   var v = ch.nodeType === 3 ? ch.nodeValue : ch.textContent;" //$NON-NLS-1$
            + "   if (run) { run.v += v; } else { run = {t: 3, v: v}; c.push(run); }" //$NON-NLS-1$
            + "  } else { run = null; c.push(ser(ch)); }" //$NON-NLS-1$
            + " }" //$NON-NLS-1$
            + " return {t: 1, n: n.nodeName, c: c};" //$NON-NLS-1$
            + "}" //$NON-NLS-1$
            + "return JSON.stringify(ser(document.documentElement));" //$NON-NLS-1$
            + "})();"; //$NON-NLS-1$

    private static final String HIT_COUNT = "return document.querySelectorAll('span[id^=\"ipedHit-\"]').length;"; //$NON-NLS-1$
    private static final String HIT_TEXTS = "return JSON.stringify(Array.prototype.map.call(" //$NON-NLS-1$
            + "document.querySelectorAll('span[id^=\"ipedHit-\"]'), function (s) { return s.textContent; }));"; //$NON-NLS-1$

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;
    private ViewerLoadCoordinator coordinator;
    private PreviewViewerPart preview;

    @Before
    public void openThePreview() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
        showPart(PREVIEW_PART_ID);
        preview = part(PREVIEW_PART_ID, PreviewViewerPart.class);
        coordinator = ui(preview::coordinator);
        assertNotNull("the preview part must have a coordinator", coordinator);
        ui(() -> {
            coordinator.setViewerFixed(false);
            return null;
        });
    }

    @After
    public void restoreTheWorkbench() {
        if (window != null) {
            select(null);
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    // ------------------------------------------------------------------
    // the hits of the legacy viewer (VW-05)

    @Test
    public void fixturePagesHighlightTheHitsOfTheLegacyViewer() throws Exception {
        List<Fixture> fixtures = fixtures();
        int total = 0;
        try (Probe probe = new Probe("T133 fixtures")) {
            for (Fixture fixture : fixtures) {
                ViewerInput input = probe.show(fixture.name(), fixture.source(), fixture.terms());
                Browser browser = probe.browser();
                waitPage(browser, input.stamp());
                Highlight rcp = rcpHits(browser);
                Highlight legacy = LegacyHighlight.of((String) eval(browser, SERIALIZE), input.highlightTerms());
                assertEquals(fixture.name() + ": hits of the legacy viewer " + legacy.texts() + ", of the RCP "
                        + rcp.texts(), legacy.count(), rcp.count());
                assertEquals(fixture.name() + ": the texts of the hits", legacy.texts(), rcp.texts());
                if (fixture.expected() >= 0) {
                    assertEquals(fixture.name() + ": hits the fixture was written for", fixture.expected(),
                            rcp.count());
                }
                if (rcp.count() > 0) {
                    assertEquals(fixture.name() + ": the first hit is the current one", 0,
                            number(eval(browser, "return window.__ipedHL.current();"))); //$NON-NLS-1$
                }
                if (fixture.name().startsWith("details")) { //$NON-NLS-1$
                    assertEquals("the details holding a hit open", Boolean.TRUE,
                            eval(browser, "return document.getElementById('hidden').open;")); //$NON-NLS-1$
                    assertEquals("the details without a hit stay closed", Boolean.FALSE,
                            eval(browser, "return document.getElementById('empty').open;")); //$NON-NLS-1$
                }
                total += rcp.count();
                LOGGER.info("T133 fixture {}: {} hits, as the legacy viewer", fixture.name(), rcp.count()); //$NON-NLS-1$
            }
        } finally {
            for (Fixture fixture : fixtures) {
                Files.deleteIfExists(fixture.file());
            }
        }
        LOGGER.info("T133 fixtures: {} pages, {} hits, the same as the legacy highlight", fixtures.size(), total); //$NON-NLS-1$
    }

    @Test
    public void htmlItemsOfTheCaseHighlightTheHitsOfTheLegacyViewer() throws Exception {
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, HITS_QUERY, LOAD_TIMEOUT_MS);
        try {
            List<ItemId> items = htmlItems(service(SearchService.class).getCurrent(), CASE_ITEMS);
            assumeTrue("no HTML item of at most " + MAX_CASE_BYTES + " bytes matches '" + HITS_QUERY + "'",
                    !items.isEmpty());
            showPart(PREVIEW_PART_ID);
            int withHits = 0;
            List<String> report = new ArrayList<>();
            for (ItemId item : items) {
                select(item);
                ViewerInput input = waitPreviewShowsWithHtml(item);
                assertTrue("the query gives highlight terms", input.hasHits());
                Browser browser = ui(() -> htmlViewer().surface().browser());
                waitPage(browser, input.stamp());
                Highlight rcp = rcpHits(browser);
                Highlight legacy = LegacyHighlight.of((String) eval(browser, SERIALIZE), input.highlightTerms());
                assertEquals(input.name() + ": hits of the legacy viewer", legacy.count(), rcp.count());
                assertEquals(input.name() + ": the texts of the hits", legacy.texts(), rcp.texts());
                if (rcp.count() > 0) {
                    withHits++;
                }
                report.add(input.name() + "=" + rcp.count()); //$NON-NLS-1$
            }
            LOGGER.info("T133 case items of '{}' with the terms of the query: {} (hits as the legacy viewer)", //$NON-NLS-1$
                    HITS_QUERY, report);
            assertTrue("no HTML item of '" + HITS_QUERY + "' had a hit on its page: " + report, withHits > 0);
        } finally {
            select(null);
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", LOAD_TIMEOUT_MS); //$NON-NLS-1$
        }
    }

    // ------------------------------------------------------------------
    // no page script, no request (VW-29)

    @Test
    public void pageScriptsNeverRunAndThePageRequestsNothing() throws Exception {
        Path file = null;
        try (Trap trap = new Trap(); Probe probe = new Probe("T133 zero requests");
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG")) { //$NON-NLS-1$
            String target = trap.base();
            file = write("t133-zero", "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T133 zero</title>" //$NON-NLS-1$
                    + "<link rel=\"stylesheet\" href=\"" + target + "/sheet.css\">" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<link rel=\"prefetch\" href=\"" + target + "/prefetch\">" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<link rel=\"icon\" href=\"" + target + "/icon.png\">" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<style>@import url(\"" + target + "/import.css\"); body { background: url(\"" + target //$NON-NLS-1$ //$NON-NLS-2$
                    + "/background.png\") }</style>" //$NON-NLS-1$
                    + "<script src=\"" + target + "/script.js\"></script>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<script>window.__pageRan = true; fetch(\"" + target + "/inline-fetch\");</script></head>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<body onload=\"window.__onloadRan = true\"><p id=\"p\">iped page</p>" //$NON-NLS-1$
                    + "<img src=\"" + target + "/image.png\" alt=\"\"><iframe src=\"" + target + "/frame\"></iframe>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + "<object data=\"" + target + "/object\"></object>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<video src=\"" + target + "/video.mp4\" preload=\"auto\"></video>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<a id=\"link\" href=\"" + target + "/link\">link</a>" //$NON-NLS-1$ //$NON-NLS-2$
                    // an image that fails without a request: its handler would run if the page ran handlers
                    + "<img src=\"data:image/png;base64,AAAA\" alt=\"\" onerror=\"window.__onerrorRan = true\">" //$NON-NLS-1$
                    + "</body></html>"); //$NON-NLS-1$
            ViewerInput input = probe.show("t133-zero.html", new FileContentSource(file.toFile()), Set.of("iped")); //$NON-NLS-1$ //$NON-NLS-2$
            Browser browser = probe.browser();
            waitPage(browser, input.stamp());
            ui(() -> browser.execute("document.getElementById('link').click();")); //$NON-NLS-1$
            Thread.sleep(4_000); // media, fonts and frames load lazily
            assertEquals("the inline script of the page never runs", "undefined", //$NON-NLS-1$
                    eval(browser, "return typeof window.__pageRan;")); //$NON-NLS-1$
            assertEquals("no handler of the page runs", "undefined", //$NON-NLS-1$
                    eval(browser, "return typeof window.__onloadRan + typeof window.__onerrorRan === 'undefinedundefined'" //$NON-NLS-1$
                            + " ? 'undefined' : 'ran';")); //$NON-NLS-1$
            assertEquals("the scripts of the application run: the hit is highlighted", 1, rcpHits(browser).count());
            assertTrue("the page of the item stays", String.valueOf(ui(browser::getUrl)).contains("/doc/" + input.stamp() + "/")); //$NON-NLS-1$ //$NON-NLS-2$
            List<String> requests = trap.requests();
            List<String> served = deliveryRequests(delivery.text());
            LOGGER.info("T133 zero requests: requests that reached the trap {}; connections without a request {};" //$NON-NLS-1$
                    + " requests of the local delivery {}", requests, trap.connectionsWithoutRequest(), served); //$NON-NLS-1$
            assertTrue("no resource and no script of the page reached the network: " + requests, requests.isEmpty());
            for (String request : served) {
                assertTrue("the delivery served only the document of the page: " + served,
                        request.startsWith("doc/" + input.stamp() + "/ ") //$NON-NLS-1$ //$NON-NLS-2$
                                || (request.startsWith("<no token> ") && request.endsWith(" 403"))); //$NON-NLS-1$ //$NON-NLS-2$
            }
        } finally {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        }
    }

    // ------------------------------------------------------------------
    // more than 10 MB (VW-28)

    @Test
    public void aDocumentOfMoreThanTenMegabytesShowsTheLinkThatOpensItOutside() throws Exception {
        Path file = Files.createTempFile("iped-rcp-t133-big-", ".html"); //$NON-NLS-1$ //$NON-NLS-2$
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
        try (Probe probe = new Probe("T133 too big")) {
            try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                out.write("<html><head><title>T133 big</title></head><body>"); //$NON-NLS-1$
                StringBuilder block = new StringBuilder();
                for (int i = 0; i < 1_000; i++) {
                    block.append("<p>iped evidence line ").append(i).append("</p>\n"); //$NON-NLS-1$ //$NON-NLS-2$
                }
                long written = 0;
                while (written <= HtmlContentViewer.MAX_SIZE) {
                    out.write(block.toString());
                    written += block.length();
                }
                out.write("</body></html>"); //$NON-NLS-1$
            }
            long size = Files.size(file);
            assertTrue(size > HtmlContentViewer.MAX_SIZE);

            ViewerInput input = probe.show("t133-big.html", new FileContentSource(file.toFile()), Set.of("iped")); //$NON-NLS-1$ //$NON-NLS-2$
            Browser browser = probe.browser();
            waitPage(browser, input.stamp());
            String open = Messages.getString("iped-viewer-messages", "HtmlViewer.OpenExternally"); //$NON-NLS-1$ //$NON-NLS-2$
            String tooBig = Messages.getString("iped-viewer-messages", "HtmlViewer.TooBigToOpen"); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("the link of the legacy page", open,
                    eval(browser, "return document.getElementById('" + HtmlContentViewer.OPEN_LINK_ID + "').textContent;")); //$NON-NLS-1$ //$NON-NLS-2$
            assertTrue("the legacy text", String.valueOf(eval(browser, "return document.body.textContent;")) //$NON-NLS-1$
                    .contains(tooBig));
            assertTrue("the page holds nothing of the document",
                    number(eval(browser, "return document.documentElement.outerHTML.length;")) < 100_000); //$NON-NLS-1$
            assertEquals("nothing of the document is highlighted", 0, rcpHits(browser).count());

            ui(() -> browser.execute("document.getElementById('" + HtmlContentViewer.OPEN_LINK_ID + "').click();")); //$NON-NLS-1$ //$NON-NLS-2$
            waitFor("the link opens the document outside", () -> !launched.isEmpty(), LOAD_TIMEOUT_MS);
            Path copy = Path.of(launched.get(0));
            try {
                assertTrue("a copy with the extension .html: " + copy, copy.getFileName().toString().endsWith(".html")); //$NON-NLS-1$
                assertEquals("the copy has the whole document", size, Files.size(copy));
                assertEquals("the page of the item stays", input.stamp(), ui(() -> probe.viewer.shownInput().stamp()).longValue());
            } finally {
                Files.deleteIfExists(copy);
            }
            LOGGER.info("T133 too big: {} bytes shown as the legacy page; the link opened a copy of {} bytes", size, //$NON-NLS-1$
                    size);
        } finally {
            ExternalOpenUi.setLauncher(savedLauncher);
            if (savedPolicy == null) {
                analysis.remove(ExternalOpenPolicy.CONFIG_KEY);
            } else {
                analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, savedPolicy);
            }
            Files.deleteIfExists(file);
        }
    }

    // ------------------------------------------------------------------
    // without a web engine (VW-10, DV-85)

    @Test
    public void withoutAWebEngineTheViewerShowsTheTextAndOpensItOutside() throws Exception {
        Path file = write("t133-degraded", "<html><head><title>T133 degraded</title><style>p { color: red }</style>" //$NON-NLS-1$
                + "<script>var hidden = 'script text';</script></head><body><p>Visible evidence text</p></body></html>"); //$NON-NLS-1$
        String previous = System.getProperty(BrowserFactory.FORCE_FAILURE_PROP);
        System.setProperty(BrowserFactory.FORCE_FAILURE_PROP, "true"); //$NON-NLS-1$
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
        try (Probe probe = new Probe("T133 degraded")) {
            assertTrue("the probe viewer has no web engine", ui(() -> probe.viewer.surface().isDegraded()));
            probe.show("t133-degraded.html", new FileContentSource(file.toFile()), Set.of("evidence")); //$NON-NLS-1$ //$NON-NLS-2$
            SWTBot shellBot = new SWTBot(probe.shell);
            String text = shellBot.textWithId(WebSurface.TEXT_ID).getText();
            assertTrue("the text of the document: " + text, text.contains("Visible evidence text")); //$NON-NLS-1$
            assertFalse("without the text of its scripts and style sheets: " + text,
                    text.contains("script text") || text.contains("color: red")); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("the localized notice", Messages.getString("RcpWeb.RuntimeMissing"), //$NON-NLS-1$
                    shellBot.labelWithId(WebSurface.NOTICE_ID).getText());
            assertNull("no hit navigation without a page", ui(probe.viewer::hits));
            assertFalse("no in-viewer search without a page", ui(probe.viewer::supportsSearchInViewer));
            shellBot.buttonWithId(WebSurface.OPEN_ID).click();
            waitFor("Open externally opens a copy of the document", () -> !launched.isEmpty(), LOAD_TIMEOUT_MS);
            Path copy = Path.of(launched.get(0));
            try {
                assertEquals("the copy has the whole document", Files.size(file), Files.size(copy));
            } finally {
                Files.deleteIfExists(copy);
            }
        } finally {
            if (previous == null) {
                System.clearProperty(BrowserFactory.FORCE_FAILURE_PROP);
            } else {
                System.setProperty(BrowserFactory.FORCE_FAILURE_PROP, previous);
            }
            ExternalOpenUi.setLauncher(savedLauncher);
            if (savedPolicy == null) {
                analysis.remove(ExternalOpenPolicy.CONFIG_KEY);
            } else {
                analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, savedPolicy);
            }
            Files.deleteIfExists(file);
        }
    }

    // ------------------------------------------------------------------
    // theme (VW-30, AN-06, FR-018)

    @Test
    public void theDarkThemeReachesTheChromeAndTheIpedthemeElementsOnly() throws Exception {
        Path file = write("t133-theme", "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T133 theme</title>" //$NON-NLS-1$
                + "</head><body><p class=\"ipedtheme\" id=\"themed\">themed</p><p id=\"plain\">plain</p></body></html>"); //$NON-NLS-1$
        IThemeEngine engine = ui(() -> window.getContext().get(IThemeEngine.class));
        assumeTrue("no theme engine in the workbench under test", engine != null);
        ITheme before = ui(engine::getActiveTheme);
        assumeTrue("no active theme to put back", before != null);
        boolean restored = false;
        try {
            showPart(PREVIEW_PART_ID);
            long stamp = ui(() -> coordinator.showContent("t133-theme.html", new FileContentSource(file.toFile()), //$NON-NLS-1$
                    "text/html")); //$NON-NLS-1$
            Browser browser = waitHtmlShows(stamp);
            waitPage(browser, stamp);
            boolean darkBefore = ui(() -> isDark(chrome().getBackground().getRGB()));

            ui(() -> {
                engine.setTheme(ThemeManager.DARK_THEME_ID, false);
                return null;
            });
            // the coordinator shows the page again under a new stamp (VW-30)
            long dark = waitNewStamp(stamp);
            Browser darkBrowser = waitHtmlShows(dark);
            waitPage(darkBrowser, dark);
            assertTrue("the chrome of the preview is dark", ui(() -> isDark(chrome().getBackground().getRGB())));
            RGB background = ui(() -> htmlViewer().surface().control().getBackground().getRGB());
            RGB foreground = ui(() -> htmlViewer().surface().control().getForeground().getRGB());
            assertTrue("the theme of the viewer is dark", isDark(background));
            assertEquals("the .ipedtheme elements take the background of the theme", css(background),
                    eval(darkBrowser, "return getComputedStyle(document.getElementById('themed')).backgroundColor;")); //$NON-NLS-1$
            assertEquals("the .ipedtheme elements take the foreground of the theme", css(foreground),
                    eval(darkBrowser, "return getComputedStyle(document.getElementById('themed')).color;")); //$NON-NLS-1$
            assertEquals("the evidence HTML is shown as it is", "rgba(0, 0, 0, 0)", //$NON-NLS-1$
                    eval(darkBrowser, "return getComputedStyle(document.getElementById('plain')).backgroundColor;")); //$NON-NLS-1$
            LOGGER.info("T133 theme: dark chrome and .ipedtheme {} on {}; the chrome was dark before: {}", //$NON-NLS-1$
                    css(foreground), css(background), darkBefore);

            // the theme of the start again: the page is shown again in it
            ui(() -> {
                engine.setTheme(before, false);
                return null;
            });
            restored = true;
            long light = waitNewStamp(dark);
            Browser lightBrowser = waitHtmlShows(light);
            waitPage(lightBrowser, light);
            if (!darkBefore) {
                assertEquals("the light theme is the legacy one: white .ipedtheme elements", "rgb(255, 255, 255)", //$NON-NLS-1$
                        eval(lightBrowser, "return getComputedStyle(document.getElementById('themed')).backgroundColor;")); //$NON-NLS-1$
                assertEquals("the evidence HTML is shown as it is", "rgba(0, 0, 0, 0)", //$NON-NLS-1$
                        eval(lightBrowser, "return getComputedStyle(document.getElementById('plain')).backgroundColor;")); //$NON-NLS-1$
            }
        } finally {
            if (!restored) {
                ui(() -> {
                    engine.setTheme(before, false);
                    return null;
                });
            }
            // the page shown is a file of the test: nothing shows it once it is gone
            select(null);
            Files.deleteIfExists(file);
        }
    }

    // ------------------------------------------------------------------
    // the help of the case (T127, VW-21)

    @Test
    public void theHelpOfTheCaseIsInThePreviewWhenTheCaseOpens() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(sessions.getSession().getCasePaths());
        try {
            // the results table in front: the reopening waits for its listing
            showPart(RESULTS_PART_ID);
            SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS);
        } finally {
            files.restore();
        }
        File help = CaseHelp.of(sessions.getSession());
        assertNotNull("the case copy has a help page", help);
        ViewerInput input = waitHelpInput(help);
        // the listing of the reopened case published no selection: the help stays
        showPart(PREVIEW_PART_ID);
        assertEquals("the help stays in the viewers after the listing", input.stamp(),
                (long) ui(coordinator::currentStamp));
        Browser browser = waitHtmlShows(input.stamp());
        waitPage(browser, input.stamp());
        assertEquals("the help page of the case", titleOf(help), eval(browser, "return document.title;")); //$NON-NLS-1$
        LOGGER.info("T127 help on the case open: {} in the preview", help); //$NON-NLS-1$
    }

    @Test
    public void aCoordinatorMadeAfterTheCaseOpenedShowsTheHelp() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        File help = CaseHelp.of(sessions.getSession());
        assertNotNull("the case copy has a help page", help);
        // the case of the program arguments opens before the workbench and its
        // coordinators: a coordinator made with the case open and no selection
        IEclipseContext child = ui(() -> {
            IEclipseContext context = window.getContext().createChild("t127-help-probe"); //$NON-NLS-1$
            context.set(UiEventTopics.SELECTION_KEY, null);
            return context;
        });
        try {
            ViewerLoadCoordinator probe = ui(() -> ContextInjectionFactory.make(ViewerLoadCoordinator.class, child));
            try {
                ViewerInput input = ui(probe::currentInput);
                assertHelp(input, help);
                assertTrue("the help is published in the local delivery", ContentServer.get().isOpen(input.stamp()));
            } finally {
                // @PreDestroy: the subscriptions of the probe go, and its stamp is retired
                ui(() -> {
                    ContextInjectionFactory.uninject(probe, child);
                    return null;
                });
            }
        } finally {
            ui(() -> {
                child.dispose();
                return null;
            });
        }
    }

    @Test
    public void helpMenuShowsTheHelpInThePreviewInFront() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        File help = CaseHelp.of(sessions.getSession());
        assertNotNull("the case copy has a help page", help);
        // an item in the viewers and the preview behind the results
        ItemId item = firstFile();
        if (item != null) {
            select(item);
            waitResolved(item);
        }
        showPart(RESULTS_PART_ID);
        assertEquals(RESULTS_PART_ID, selectedTabOf(PREVIEW_PART_ID));

        SWTBotMenu menu = new SWTBotShell(MainWindow.shell()).menu().menu(Messages.getString("RcpMenu.Help")) //$NON-NLS-1$
                .menu(Messages.getString("App.Help")); //$NON-NLS-1$
        assertTrue("Help ▸ Help is enabled with a case open", menu.isEnabled());
        menu.click();
        ViewerInput input = waitHelpInput(help);
        waitFor("Help ▸ Help brings the preview to the front",
                () -> PREVIEW_PART_ID.equals(selectedTabOf(PREVIEW_PART_ID)), LOAD_TIMEOUT_MS);
        Browser browser = waitHtmlShows(input.stamp());
        waitPage(browser, input.stamp());
        assertEquals("the help page of the case", titleOf(help), eval(browser, "return document.title;")); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // copy viewer image (VW-25) and the fallback (step L2a of T154)

    @Test
    public void copyViewerImageTakesThePageAsTheScreenShowsIt() throws Exception {
        assumeTrue("the capture of the composited WebView2 is the Windows one", WINDOWS);
        Path file = write("t133-copy", "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>T133 copy</title>" //$NON-NLS-1$
                + "<style>html, body { margin: 0; height: 100%; background: rgb(0, 180, 0); }</style></head>" //$NON-NLS-1$
                + "<body></body></html>"); //$NON-NLS-1$
        try (Probe probe = new Probe("T133 copy")) {
            ViewerInput input = probe.show("t133-copy.html", new FileContentSource(file.toFile()), Set.of()); //$NON-NLS-1$
            waitPage(probe.browser(), input.stamp());
            AtomicReference<ImageData> image = new AtomicReference<>();
            waitFor("the snapshot shows the page", () -> {
                image.set(ui(probe.viewer::snapshot));
                ImageData data = image.get();
                return data != null && near(data.palette.getRGB(data.getPixel(data.width / 2, data.height / 2)),
                        new RGB(0, 180, 0));
            }, 30_000);
            LOGGER.info("T133 copy viewer image: {}x{}", image.get().width, image.get().height); //$NON-NLS-1$
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    public void thePreviewHasNoLegacyFallbackAndRendersHtmlInSwt() {
        List<Class<?>> registered = ui(() -> preview.multiViewer().viewers().stream()
                .map(viewer -> (Class<?>) viewer.getClass()).collect(Collectors.toList()));
        // the HTML viewer left the legacy fallback in T133, the e-mail viewer in T135 and the
        // PDF viewer, the last one, in T136; T143 deleted the fallback with the bridge
        assertOnlySwtViewersAndNoFallback(registered);
        assertTrue("the preview registers the SWT HTML viewer: " + registered,
                registered.contains(HtmlContentViewer.class));
        for (String type : HtmlContentViewer.TYPES) {
            ContentViewer elected = ui(() -> preview.multiViewer().viewers().stream()
                    .filter(viewer -> viewer.supports(type)).reduce((first, second) -> second).orElse(null));
            assertTrue(type + " is rendered by the SWT HTML viewer", elected instanceof HtmlContentViewer);
        }
    }

    /**
     * Task T143: the class of the legacy fallback of the preview (the legacy
     * {@code MultiViewer} in an SWT_AWT bridge, registered until task T136),
     * deleted with the bridge.
     */
    static final String LEGACY_FALLBACK_CLASS = "iped.rcp.viewers.part.LegacyPreviewFallbackViewer"; //$NON-NLS-1$

    /**
     * Task T143: the preview registers only SWT viewers of the RCP, and the
     * legacy fallback is no longer in the bundle of the viewers (the class
     * loader of the preview part does not find it).
     */
    static void assertOnlySwtViewersAndNoFallback(List<Class<?>> registered) {
        for (Class<?> type : registered) {
            assertTrue("the preview registers a viewer that is not an SWT viewer of the RCP: " + type.getName(),
                    type.getName().startsWith("iped.rcp.viewers.")); //$NON-NLS-1$
        }
        try {
            Class.forName(LEGACY_FALLBACK_CLASS, false, PreviewViewerPart.class.getClassLoader());
            fail("the legacy fallback of the preview is still in the bundle of the viewers: " + LEGACY_FALLBACK_CLASS);
        } catch (ClassNotFoundException expected) {
            LOGGER.info("T143: the preview registers {} SWT viewers, and {} is gone from the bundle", //$NON-NLS-1$
                    registered.size(), LEGACY_FALLBACK_CLASS);
        }
    }

    // ------------------------------------------------------------------
    // fixtures

    /** A page of the fixed set: its file, the terms and, when known, its hits. */
    private record Fixture(String name, Path file, Set<String> terms, int expected) {
        IStreamSource source() {
            return new FileContentSource(file.toFile());
        }
    }

    private static List<Fixture> fixtures() throws IOException {
        List<Fixture> fixtures = new ArrayList<>();
        fixtures.add(fixture("plain", "<!DOCTYPE html><html><head><title>iped title</title></head><body>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<p>IPED one iped two Iped</p><p>no hit here</p><p>last iped</p></body></html>", 4, "iped")); //$NON-NLS-1$ //$NON-NLS-2$
        fixtures.add(fixture("script and style", "<html><head><style>.iped{color:red}</style>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<script>var iped = 'iped';</script></head><body><p>iped</p><script>var x = 'iped';</script>" //$NON-NLS-1$
                + "<style>p.iped { }</style><noscript>iped noscript</noscript><p>iped<!-- iped comment --></p></body></html>", //$NON-NLS-1$
                -1, "iped")); //$NON-NLS-1$
        fixtures.add(fixture("details", "<html><body><p>top iped</p><details id=\"hidden\"><summary>more</summary>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<div><p>hidden iped</p></div></details><details id=\"empty\"><summary>none</summary><p>nothing</p>" //$NON-NLS-1$
                + "</details></body></html>", 2, "iped")); //$NON-NLS-1$ //$NON-NLS-2$
        fixtures.add(fixture("terms at the same position", "<html><body><p>ipedipedx ip ipe iped ipedx</p>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<p>xipedx IPEDX</p></body></html>", -1, "ip", "iped", "ipedx")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        fixtures.add(fixture("split by elements", "<html><body><p>ip<b>ed</b> i<i>ped</i> <span>iped</span>" //$NON-NLS-1$ //$NON-NLS-2$
                + " <a href=\"#iped\" title=\"iped\">link iped</a> <img alt=\"iped\"></p></body></html>", 2, "iped")); //$NON-NLS-1$ //$NON-NLS-2$
        fixtures.add(fixture("entities and accents", "<html><head><meta charset=\"utf-8\"></head><body>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<p>&lt;iped&gt; evidência EVIDÊNCIA &amp; evid&ecirc;ncia</p><p>ação AÇÃO</p>" //$NON-NLS-1$
                + "</body></html>", -1, "evidência", "iped", "ação")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        fixtures.add(fixture("phrase and foreign content", "<html><body><p>the iped tool, the   iped tool</p>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<svg width=\"100\" height=\"40\"><text x=\"0\" y=\"20\">svg iped tool</text><style>text{}</style></svg>" //$NON-NLS-1$
                + "<textarea>iped tool</textarea><select><option>iped tool</option></select>" //$NON-NLS-1$
                + "<table><tr><td>iped</td><td>tool</td></tr></table></body></html>", -1, "iped tool", "tool")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        StringBuilder many = new StringBuilder("<html><body>"); //$NON-NLS-1$
        for (int i = 0; i < 1_500; i++) {
            many.append("<p>row ").append(i).append(": iped and evidence and IPED</p>"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        many.append("</body></html>"); //$NON-NLS-1$
        fixtures.add(fixture("many hits", many.toString(), 4_500, "iped", "evidence")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        fixtures.add(fixture("no terms", "<html><body><p>iped</p></body></html>", 0)); //$NON-NLS-1$ //$NON-NLS-2$
        fixtures.add(fixture("no body tags", "iped before <b>iped</b> after", 2, "iped")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return fixtures;
    }

    private static Fixture fixture(String name, String html, int expected, String... terms) throws IOException {
        Path file = write("t133-" + name.replace(' ', '-'), html); //$NON-NLS-1$
        return new Fixture(name, file, new LinkedHashSet<>(List.of(terms)), expected);
    }

    private static Path write(String prefix, String html) throws IOException {
        Path file = Files.createTempFile("iped-rcp-" + prefix + "-", ".html"); //$NON-NLS-1$ //$NON-NLS-2$
        Files.writeString(file, html, StandardCharsets.UTF_8);
        return file;
    }

    private static String titleOf(File help) throws IOException {
        Matcher matcher = TITLE.matcher(Files.readString(help.toPath(), StandardCharsets.UTF_8));
        assertTrue("the help page has a title", matcher.find());
        return matcher.group(1).strip();
    }

    // ------------------------------------------------------------------
    // the hits of a page

    /** The hits of a page: their number and their texts, in document order. */
    record Highlight(int count, List<String> texts) {
    }

    /** The hits the RCP viewer highlighted ({@code span} with an id {@code ipedHit-*}). */
    static Highlight rcpHits(Browser browser) {
        int count = number(eval(browser, HIT_COUNT));
        assertEquals("the highlight of the page counts what it highlighted", count,
                number(eval(browser, "return window.__ipedHL ? window.__ipedHL.count() : -1;"))); //$NON-NLS-1$
        List<String> texts = new ArrayList<>();
        for (JsonElement text : JsonParser.parseString((String) eval(browser, HIT_TEXTS)).getAsJsonArray()) {
            texts.add(text.getAsString());
        }
        return new Highlight(count, texts);
    }

    /**
     * The legacy highlight ({@code HtmlViewer.highlightNode}, the legacy code)
     * over a document: an instance of the legacy viewer made without its
     * constructor (which builds a {@code JFXPanel} and starts JavaFX), with the
     * fields the walk reads, and the document rebuilt as a W3C DOM. The walk
     * reaches the web engine only to open the {@code details} of a hit
     * ({@code isNavigableTree}) and to scroll to the first hit
     * ({@code shouldScrollToHit()}): both are kept off, and neither changes
     * the hits.
     */
    static final class LegacyHighlight {

        private LegacyHighlight() {
        }

        /** The legacy hits of the document of {@code json} for {@code terms}. */
        static Highlight of(String json, Set<String> terms) throws Exception {
            Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
            document.appendChild(build(document, JsonParser.parseString(json).getAsJsonObject()));
            HtmlViewer viewer = allocate();
            // the terms in the order of the HashSet of the legacy FileProcessor
            Set<String> legacyTerms = new HashSet<>();
            legacyTerms.addAll(terms);
            Object exec = new Object();
            set(HtmlViewer.class, viewer, "doc", document); //$NON-NLS-1$
            set(HtmlViewer.class, viewer, "highlightTerms", legacyTerms); //$NON-NLS-1$
            set(HtmlViewer.class, viewer, "hits", new ArrayList<Object>()); //$NON-NLS-1$
            set(HtmlViewer.class, viewer, "currExec", exec); //$NON-NLS-1$
            set(HtmlViewer.class, viewer, "isNavigableTree", false); //$NON-NLS-1$
            set(HtmlViewer.class, viewer, "scrollToPositionDone", true); //$NON-NLS-1$
            set(AbstractViewer.class, viewer, "totalHits", 0); //$NON-NLS-1$
            set(AbstractViewer.class, viewer, "currentHit", -1); //$NON-NLS-1$
            Method walk = HtmlViewer.class.getDeclaredMethod("highlightNode", Node.class, boolean.class, Object.class); //$NON-NLS-1$
            walk.setAccessible(true);
            try {
                walk.invoke(viewer, document, false, exec);
            } catch (InvocationTargetException e) {
                throw new AssertionError("the legacy highlight failed: " + e.getCause(), e.getCause());
            }
            int total = (Integer) get(AbstractViewer.class, viewer, "totalHits"); //$NON-NLS-1$
            List<String> texts = new ArrayList<>();
            for (Object hit : (List<?>) get(HtmlViewer.class, viewer, "hits")) { //$NON-NLS-1$
                texts.add(((Element) hit).getTextContent());
            }
            return new Highlight(total, texts);
        }

        private static Node build(Document document, JsonObject node) {
            int type = node.get("t").getAsInt(); //$NON-NLS-1$
            if (type == Node.TEXT_NODE) {
                return document.createTextNode(node.get("v").getAsString()); //$NON-NLS-1$
            }
            if (type != Node.ELEMENT_NODE) {
                // a comment, a processing instruction...: the legacy walk only
                // goes through it, it holds no text node
                return document.createComment(""); //$NON-NLS-1$
            }
            Element element;
            try {
                element = document.createElement(node.get("n").getAsString()); //$NON-NLS-1$
            } catch (DOMException e) {
                // a name HTML accepts and XML does not: only body, script and style matter to the walk
                element = document.createElement("x-invalid-name"); //$NON-NLS-1$
            }
            JsonArray children = node.getAsJsonArray("c"); //$NON-NLS-1$
            for (JsonElement child : children) {
                element.appendChild(build(document, child.getAsJsonObject()));
            }
            return element;
        }

        private static HtmlViewer allocate() throws ReflectiveOperationException {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe", true, ClassLoader.getPlatformClassLoader()); //$NON-NLS-1$
            Field field = unsafeClass.getDeclaredField("theUnsafe"); //$NON-NLS-1$
            field.setAccessible(true);
            Object unsafe = field.get(null);
            return (HtmlViewer) unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, HtmlViewer.class); //$NON-NLS-1$
        }

        private static void set(Class<?> owner, Object target, String name, Object value)
                throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }

        private static Object get(Class<?> owner, Object target, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        }
    }

    // ------------------------------------------------------------------
    // the probe multi-viewer

    /**
     * An HTML viewer in a multi-viewer of its own, in a shell of the test: the
     * inputs carry the terms of the test, and their stamps are opened in the
     * local delivery here, as the coordinator opens the stamps it publishes.
     */
    private static final class Probe implements AutoCloseable {

        final HtmlContentViewer viewer = new HtmlContentViewer();
        final Shell shell;
        private final SwtMultiViewer viewers;
        private final AtomicLong current = new AtomicLong(-1);
        private final List<Long> shown = new CopyOnWriteArrayList<>();
        private final List<Long> stamps = new ArrayList<>();

        Probe(String title) {
            Shell[] made = new Shell[1];
            SwtMultiViewer[] multi = new SwtMultiViewer[1];
            ui(() -> {
                Display display = Display.getDefault();
                made[0] = new Shell(display, SWT.SHELL_TRIM);
                made[0].setText(title);
                made[0].setLayout(new FillLayout());
                made[0].setSize(900, 700);
                made[0].setLocation(40, 40);
                multi[0] = new SwtMultiViewer(made[0], new ProbeHost(display), new SwtMultiViewer.Owner() {
                    @Override
                    public boolean isCurrent(ViewerInput input) {
                        return input.stamp() == current.get();
                    }

                    @Override
                    public void shown(ViewerInput input, ContentViewer contentViewer) {
                        if (contentViewer == viewer) {
                            shown.add(input.stamp());
                        }
                    }
                }, SwtMultiViewer.ContentRole.PREVIEW);
                multi[0].addViewer(viewer);
                made[0].open();
                return null;
            });
            shell = made[0];
            viewers = multi[0];
        }

        /** Loads a page with {@code terms} and waits until the viewer shows it. */
        ViewerInput show(String name, IStreamSource source, Set<String> terms) {
            long stamp = PROBE_STAMPS.incrementAndGet();
            ContentServer.get().openStamp(stamp);
            stamps.add(stamp);
            ViewerInput input = new ViewerInput(stamp, null, null, null, source, "text/html", "text/html", terms, null, //$NON-NLS-1$ //$NON-NLS-2$
                    null, null, name);
            ui(() -> {
                current.set(stamp);
                viewers.load(input);
                return null;
            });
            waitFor("the probe viewer shows " + name, () -> shown.contains(stamp), LOAD_TIMEOUT_MS);
            return input;
        }

        Browser browser() {
            Browser browser = ui(() -> viewer.surface().browser());
            assertNotNull("the web engine of the platform is missing", browser);
            return browser;
        }

        @Override
        public void close() {
            for (long stamp : stamps) {
                ContentServer.get().retireStamp(stamp);
            }
            ui(() -> {
                viewers.dispose();
                if (!shell.isDisposed()) {
                    shell.dispose();
                }
                return null;
            });
        }
    }

    /** Host of the probe multi-viewer: the display, no service, no chrome. */
    private record ProbeHost(Display display) implements ViewerHost {
        @Override
        public Display getDisplay() {
            return display;
        }

        @Override
        public <T> T getService(Class<T> type) {
            return null;
        }

        @Override
        public void chromeChanged(ContentViewer contentViewer) {
            // no chrome
        }
    }

    /**
     * A loopback server that records every connection made to it and answers
     * 204: the sink of the zero-request leg (as the trap of the T128 legs).
     */
    static final class Trap implements AutoCloseable {

        private final List<String> seen = Collections.synchronizedList(new ArrayList<>());
        private final ServerSocket socket;

        Trap() throws IOException {
            socket = new ServerSocket(0, 50, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }));
            Thread acceptor = new Thread(this::accept, "T133 trap"); //$NON-NLS-1$
            acceptor.setDaemon(true);
            acceptor.start();
        }

        String base() {
            return "http://127.0.0.1:" + socket.getLocalPort(); //$NON-NLS-1$
        }

        /** The requests seen (request line and headers), without the connections that sent none. */
        List<String> requests() {
            synchronized (seen) {
                return seen.stream().filter(r -> !r.isEmpty()).collect(Collectors.toList());
            }
        }

        /** The connections that sent no request (speculative connections of the engine). */
        long connectionsWithoutRequest() {
            synchronized (seen) {
                return seen.stream().filter(String::isEmpty).count();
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
                        client.getOutputStream().write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" //$NON-NLS-1$
                                .getBytes(StandardCharsets.ISO_8859_1));
                    } catch (IOException e) {
                        // a connection that sent nothing
                    }
                    seen.add(request.toString());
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

    // ------------------------------------------------------------------
    // helpers: pages, parts and items

    /** Waits until {@code browser} shows the page of {@code stamp}, loaded and highlighted. */
    static void waitPage(Browser browser, long stamp) {
        waitFor("the page of stamp " + stamp + " loads", () -> { //$NON-NLS-1$
            String url = String.valueOf(ui(browser::getUrl));
            return url.contains("/doc/" + stamp + "/") //$NON-NLS-1$ //$NON-NLS-2$
                    && "complete".equals(eval(browser, "return document.readyState;")) //$NON-NLS-1$ //$NON-NLS-2$
                    && "object".equals(eval(browser, "return typeof window.__ipedHL;")); //$NON-NLS-1$ //$NON-NLS-2$
        }, LOAD_TIMEOUT_MS);
    }

    private HtmlContentViewer htmlViewer() {
        ContentViewer current = preview.multiViewer().currentViewer();
        return current instanceof HtmlContentViewer html ? html : null;
    }

    /** Waits until the preview shows the input of {@code stamp} with the HTML viewer, and gives its browser. */
    private Browser waitHtmlShows(long stamp) {
        try {
            waitFor("the HTML viewer of the preview shows stamp " + stamp, () -> ui(() -> { //$NON-NLS-1$
                HtmlContentViewer html = htmlViewer();
                ViewerInput shown = preview.multiViewer().shownInput();
                return html != null && shown != null && shown.stamp() == stamp && html.shownInput() != null
                        && html.shownInput().stamp() == stamp;
            }), LOAD_TIMEOUT_MS);
        } catch (AssertionError e) {
            String state = ui(() -> {
                ContentViewer current = preview.multiViewer().currentViewer();
                ViewerInput shown = preview.multiViewer().shownInput();
                ViewerInput input = coordinator.currentInput();
                HtmlContentViewer html = htmlViewer();
                return "coordinator input " + (input == null ? null : input.stamp() + " " + input.name()) //$NON-NLS-1$
                        + ", pending " + coordinator.isPending() + ", preview shows " //$NON-NLS-1$ //$NON-NLS-2$
                        + (shown == null ? null : shown.stamp() + " " + shown.name()) + " with " //$NON-NLS-1$ //$NON-NLS-2$
                        + (current == null ? null : current.id()) + ", blank " + preview.multiViewer().isBlank() //$NON-NLS-1$
                        + ", HTML viewer shows " + (html == null || html.shownInput() == null ? null //$NON-NLS-1$
                                : html.shownInput().stamp());
            });
            throw new AssertionError(e.getMessage() + " (" + state + ")", e);
        }
        Browser browser = ui(() -> htmlViewer().surface().browser());
        assertNotNull("the web engine of the platform is missing", browser);
        return browser;
    }

    private ViewerInput waitPreviewShowsWithHtml(ItemId item) {
        AtomicReference<ViewerInput> found = new AtomicReference<>();
        waitFor("the preview shows " + item + " with the HTML viewer", () -> ui(() -> { //$NON-NLS-1$
            ViewerInput shown = preview.multiViewer().shownInput();
            HtmlContentViewer html = htmlViewer();
            if (shown != null && item.equals(shown.itemId()) && coordinator.isCurrent(shown) && html != null
                    && html.shownInput() != null && html.shownInput().stamp() == shown.stamp()) {
                found.set(shown);
                return true;
            }
            return false;
        }), LOAD_TIMEOUT_MS);
        return found.get();
    }

    /** Waits until the coordinator publishes an input newer than {@code stamp}, and gives its stamp. */
    private long waitNewStamp(long stamp) {
        waitFor("the coordinator shows the page again", () -> ui(() -> {
            ViewerInput input = coordinator.currentInput();
            return input != null && input.stamp() > stamp && !coordinator.isPending();
        }), LOAD_TIMEOUT_MS);
        return ui(coordinator::currentStamp);
    }

    /** Waits until the coordinator shows the help page {@code help}, and gives that input. */
    private ViewerInput waitHelpInput(File help) {
        AtomicReference<ViewerInput> found = new AtomicReference<>();
        waitFor("the coordinator shows the help page " + help, () -> ui(() -> {
            ViewerInput input = coordinator.currentInput();
            if (input != null && CaseHelp.NAME.equals(input.name()) && input.itemId() == null) {
                found.set(input);
                return true;
            }
            return false;
        }), OPEN_TIMEOUT_MS);
        assertHelp(found.get(), help);
        return found.get();
    }

    private static void assertHelp(ViewerInput input, File help) {
        assertNotNull("an input is shown", input);
        assertEquals("the input of the help", CaseHelp.NAME, input.name());
        assertNull("the help is not a case item", input.itemId());
        assertNull(input.item());
        assertEquals(CaseHelp.MEDIA_TYPE, input.viewType());
        assertTrue("the content of the help page", input.stream() instanceof FileContentSource);
        assertEquals("the help page of the case", help, ((FileContentSource) input.stream()).getTempFile());
    }

    /** The chrome tool bar of the preview part. UI thread. */
    private Control chrome() {
        String id = preview.widgetId(AbstractViewerPart.CHROME);
        Control found = find(MainWindow.find(), id);
        assertNotNull("the chrome of the preview", found);
        return found;
    }

    private static Control find(Control control, String id) {
        if (control == null) {
            return null;
        }
        if (id.equals(control.getData(AbstractViewerPart.SWTBOT_KEY))) {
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

    /** HTML items of {@code result} of at most {@link #MAX_CASE_BYTES} bytes, in the order listed, at most {@code max}. */
    private static List<ItemId> htmlItems(ResultSet result, int max) {
        assertNotNull("no result of '" + HITS_QUERY + "'", result);
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        for (int i = 0; i < result.size() && i < 500 && found.size() < max; i++) {
            IItemId engineId = result.result().getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item == null || item.isDir() || item.getMediaType() == null || item.getLength() == null
                    || item.getLength() > MAX_CASE_BYTES || item.getViewFile() != null || item.hasPreview()) {
                continue;
            }
            if (HtmlContentViewer.TYPES.contains(item.getMediaType().toString())) {
                found.add(id);
            }
        }
        return found;
    }

    /** The first item of the listing that is not a folder. */
    private static ItemId firstFile() {
        ResultSet result = service(SearchService.class).getCurrent();
        ItemAccessService access = service(ItemAccessService.class);
        for (int i = 0; result != null && i < result.size() && i < 200; i++) {
            IItemId engineId = result.result().getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item != null && !item.isDir()) {
                return id;
            }
        }
        return null;
    }

    /** Publishes a selection like the results table (null: empty selection). */
    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = item == null ? new SelectionContext(null, List.of(), RESULTS_PART_ID)
                    : new SelectionContext(item, List.of(item), RESULTS_PART_ID);
            window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    private void waitResolved(ItemId item) {
        waitFor("the coordinator resolves " + item, () -> ui(() -> { //$NON-NLS-1$
            ViewerInput input = coordinator.currentInput();
            return !coordinator.isPending() && input != null && item.equals(input.itemId());
        }), LOAD_TIMEOUT_MS);
    }

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("part " + partId + " is created as " + type.getSimpleName(), () -> { //$NON-NLS-1$ //$NON-NLS-2$
            object.set(ui(() -> {
                MPart part = partService().findPart(partId);
                return part == null ? null : part.getObject();
            }));
            return type.isInstance(object.get());
        }, LOAD_TIMEOUT_MS);
        return type.cast(object.get());
    }

    /** Element id of the selected tab of the stack holding {@code partId}. */
    private String selectedTabOf(String partId) {
        return ui(() -> {
            MPart part = partService().findPart(partId);
            MElementContainer<MUIElement> stack = part.getParent();
            MUIElement selected = stack == null ? null : stack.getSelectedElement();
            return selected == null ? null : selected.getElementId();
        });
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(HtmlViewerTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    static Object eval(Browser browser, String script) {
        return UIThreadRunnable.syncExec((Result<Object>) () -> browser.isDisposed() ? null : browser.evaluate(script));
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

    /** The {@code route status} of each request the local delivery logged at DEBUG. */
    static List<String> deliveryRequests(String log) {
        List<String> requests = new ArrayList<>();
        Matcher matcher = DELIVERY_REQUEST.matcher(log);
        while (matcher.find()) {
            requests.add(matcher.group(2) + ' ' + matcher.group(3));
        }
        return requests;
    }

    static int number(Object value) {
        return value instanceof Number n ? n.intValue() : -1;
    }

    private static boolean isDark(RGB rgb) {
        return (0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue) < 128;
    }

    /** {@code rgb} as the computed style of the engine writes an opaque color. */
    private static String css(RGB rgb) {
        return "rgb(" + rgb.red + ", " + rgb.green + ", " + rgb.blue + ")"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    }

    private static boolean near(RGB actual, RGB expected) {
        return actual != null && Math.abs(actual.red - expected.red) <= 24
                && Math.abs(actual.green - expected.green) <= 24 && Math.abs(actual.blue - expected.blue) <= 24;
    }
}
