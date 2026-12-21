package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.specialized.parts.MapPart;
import iped.rcp.viewers.html.AudioContentViewer;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.html.LinkContentViewer;
import iped.rcp.viewers.mail.AbstractMailViewer;
import iped.rcp.viewers.mail.EmailContentViewer;
import iped.rcp.viewers.mail.MsgContentViewer;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pdf.PdfJsContentViewer;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.EdgeSettings;
import iped.rcp.viewers.web.EdgeSettings.Flag;
import iped.rcp.viewers.web.WebSurface;

/**
 * T272 (inventory VW-05; FR-011) — the status bar of the Edge WebView2 (the
 * URL of the link under the mouse in the lower left corner of the page; for
 * the attachment links of the e-mail, the URL of the local delivery, with its
 * token), which the JavaFX {@code WebView} of the legacy viewers never showed,
 * is off in every {@code Browser} that {@code BrowserFactory} makes, read in
 * the settings of the engine ({@link EdgeSettings}) once the browser is there:
 * <ul>
 * <li>{@code a_}: each web viewer of the Preview (HTML, e-mail, MSG, chats and
 * link previews, pdf.js and the audio card; their browsers are made when the
 * part is made);</li>
 * <li>{@code b_}: the map, and every other {@code Browser} under the main
 * window once the Preview and the map are there;</li>
 * <li>{@code c_}: a browser of the factory in a shell of the test, whose
 * settings are gone once it is disposed.</li>
 * </ul>
 * The rest of the engine stays as the engine and SWT 3.126 give it: the
 * scripts, the default context menu and the DevTools on (DS-05 (b)). Outside
 * Windows (WebKitGTK, which has no such bar) a browser has no WebView2
 * settings and nothing is turned off. The real mouse over an attachment link
 * of an e-mail (no bar in the corner) is the manual Windows leg of the T058
 * inspection.
 *
 * <p>
 * The class makes the Preview and the map when they are missing
 * ({@code PartState.CREATE}: their browsers are made with the part), without
 * bringing them to the top: a viewer part on top loads the item of the
 * current selection (its visibility gating), which the class does not need
 * (in the harness, without ImageMagick, an image of the selection logs an
 * ERROR of the engine converter). It disposes its own shell, reads no listing
 * and sends no input.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class WebStatusBarTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebStatusBarTest.class);

    private static final long PART_TIMEOUT_MS = 120_000;
    private static final boolean WINDOWS = "win32".equals(SWT.getPlatform()); //$NON-NLS-1$

    /** The web viewers of the Preview: each makes its browser through the factory. */
    private static final List<Class<? extends ContentViewer>> WEB_VIEWERS = List.of(HtmlContentViewer.class,
            EmailContentViewer.class, MsgContentViewer.class, LinkContentViewer.class, PdfJsContentViewer.class,
            AudioContentViewer.class);

    private MWindow window;

    @Before
    public void findTheWindow() {
        window = ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
        assertNotNull("main window model not found", window);
    }

    @Test
    public void a_theWebViewersOfThePreviewAndPdfJsHaveNoStatusBar() {
        createPart(HtmlViewerTest.PREVIEW_PART_ID);
        PreviewViewerPart preview = part(HtmlViewerTest.PREVIEW_PART_ID, PreviewViewerPart.class);
        List<ContentViewer> viewers = ui(() -> preview.multiViewer().viewers());
        Map<String, Browser> browsers = new LinkedHashMap<>();
        for (Class<? extends ContentViewer> type : WEB_VIEWERS) {
            ContentViewer viewer = viewers.stream().filter(type::isInstance).findFirst().orElse(null);
            assertNotNull("the Preview has the web viewer " + type.getSimpleName() + ": " + viewers, viewer);
            WebSurface surface = ui(() -> surfaceOf(viewer));
            assertNotNull(type.getSimpleName() + " has a web surface", surface);
            assertFalse(type.getSimpleName() + " has a web engine: " + ui(surface::noticeText), ui(surface::isDegraded));
            browsers.put(type.getSimpleName(), ui(surface::browser));
        }
        Map<String, Map<Flag, Optional<Boolean>>> seen = new LinkedHashMap<>();
        browsers.forEach((owner, browser) -> seen.put(owner, assertEngineSettings(owner, browser)));
        LOGGER.info("T272: settings of the WebView2 of the web viewers of the Preview: {}", seen);
    }

    @Test
    public void b_theMapAndEveryOtherBrowserOfTheWindowHaveNoStatusBar() {
        createPart(HtmlViewerTest.PREVIEW_PART_ID);
        part(HtmlViewerTest.PREVIEW_PART_ID, PreviewViewerPart.class);
        createPart(MapPart.PART_ID);
        MapPart map = part(MapPart.PART_ID, MapPart.class);
        WebSurface surface = ui(map::surface);
        assertNotNull("the map has a web surface", surface);
        assertFalse("the map has a web engine: " + ui(surface::noticeText), ui(surface::isDegraded));
        Map<Flag, Optional<Boolean>> mapSettings = assertEngineSettings("MapPart", ui(surface::browser));

        List<Browser> all = ui(() -> browsersUnder(MainWindow.find()));
        assertTrue("the Preview and the map have their browsers under the main window: " + all.size(),
                all.size() >= WEB_VIEWERS.size() + 1);
        for (Browser browser : all) {
            assertEngineSettings("a Browser of the main window (" + ui(() -> owner(browser)) + ")", browser);
        }
        LOGGER.info("T272: settings of the WebView2 of the map: {}; {} browser(s) under the main window, all with the"
                + " status bar off", mapSettings, all.size());
    }

    @Test
    public void c_aBrowserOfTheFactoryHasNoStatusBarAndNoSettingsOnceDisposed() {
        Shell shell = ui(WebStatusBarTest::newShell);
        try {
            WebSurface surface = ui(() -> BrowserFactory.create(shell));
            assertFalse("the engine of the platform: " + ui(surface::noticeText), ui(surface::isDegraded));
            Browser browser = ui(surface::browser);
            Map<Flag, Optional<Boolean>> settings = assertEngineSettings("a browser of the factory", browser);
            ui(() -> {
                shell.dispose();
                return null;
            });
            assertEquals("a disposed browser has no settings", Optional.empty(),
                    ui(() -> EdgeSettings.get(browser, Flag.STATUS_BAR)));
            LOGGER.info("T272: settings of the WebView2 of a browser of the factory: {}", settings);
        } finally {
            ui(() -> {
                if (!shell.isDisposed()) {
                    shell.dispose();
                }
                return null;
            });
        }
    }

    // ------------------------------------------------------------------

    /**
     * The settings of the engine of {@code browser}, checked: on Windows the
     * status bar off and the scripts, the default context menu and the
     * DevTools on; elsewhere no WebView2 settings at all.
     */
    private static Map<Flag, Optional<Boolean>> assertEngineSettings(String owner, Browser browser) {
        assertNotNull(owner + ": a browser", browser);
        Map<Flag, Optional<Boolean>> settings = ui(() -> {
            Map<Flag, Optional<Boolean>> read = new EnumMap<>(Flag.class);
            for (Flag flag : Flag.values()) {
                read.put(flag, EdgeSettings.get(browser, flag));
            }
            return read;
        });
        if (WINDOWS) {
            assertEquals(owner + ": the status bar of the WebView2 is off (T272): " + settings, Optional.of(false),
                    settings.get(Flag.STATUS_BAR));
            assertEquals(owner + ": the scripts as the engine gives them: " + settings, Optional.of(true),
                    settings.get(Flag.SCRIPT));
            assertEquals(owner + ": the default context menu of the engine stays (DS-05 (b)): " + settings,
                    Optional.of(true), settings.get(Flag.DEFAULT_CONTEXT_MENUS));
            assertEquals(owner + ": the DevTools of the engine stay (DS-05 (b)): " + settings, Optional.of(true),
                    settings.get(Flag.DEV_TOOLS));
        } else {
            assertTrue(owner + ": no WebView2 settings outside Windows (WebKitGTK has no status bar): " + settings,
                    settings.values().stream().allMatch(Optional::isEmpty));
        }
        return settings;
    }

    /** The web surface of a web viewer of the Preview, or {@code null}. UI thread. */
    private static WebSurface surfaceOf(ContentViewer viewer) {
        if (viewer instanceof HtmlContentViewer html) {
            return html.surface();
        }
        if (viewer instanceof AbstractMailViewer mail) {
            return mail.surface();
        }
        if (viewer instanceof LinkContentViewer link) {
            return link.surface();
        }
        if (viewer instanceof PdfJsContentViewer pdf) {
            return pdf.surface();
        }
        if (viewer instanceof AudioContentViewer audio) {
            return audio.surface();
        }
        return null;
    }

    /** Every browser under {@code control}, in tree order. UI thread. */
    private static List<Browser> browsersUnder(Control control) {
        List<Browser> found = new ArrayList<>();
        collect(control, found);
        return found;
    }

    private static void collect(Control control, List<Browser> found) {
        if (control == null || control.isDisposed()) {
            return;
        }
        if (control instanceof Browser browser) {
            found.add(browser);
            return;
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collect(child, found);
            }
        }
    }

    /** The label of the nearest part holding {@code control}, for the messages. UI thread. */
    private static String owner(Control control) {
        for (Control current = control; current != null; current = current.getParent()) {
            if (current.getData("modelElement") instanceof MPart part) { //$NON-NLS-1$
                return part.getElementId();
            }
        }
        return "no part"; //$NON-NLS-1$
    }

    private static Shell newShell() {
        Shell shell = new Shell(Display.getDefault(), SWT.SHELL_TRIM);
        shell.setText("T272 status bar"); //$NON-NLS-1$
        shell.setLayout(new FillLayout());
        shell.setSize(480, 320);
        shell.setLocation(40, 40);
        return shell;
    }

    /** Makes the part {@code partId} if it is missing, without bringing it to the top. */
    private void createPart(String partId) {
        ui(() -> window.getContext().get(EPartService.class).showPart(partId, PartState.CREATE));
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("part " + partId + " is created as " + type.getSimpleName(), () -> { //$NON-NLS-1$ //$NON-NLS-2$
            object.set(ui(() -> {
                MPart part = window.getContext().get(EPartService.class).findPart(partId);
                return part == null ? null : part.getObject();
            }));
            return type.isInstance(object.get());
        }, PART_TIMEOUT_MS);
        return type.cast(object.get());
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

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
