package iped.rcp.viewers.web;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.ui.MContext;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.CloseWindowListener;
import org.eclipse.swt.browser.OpenWindowListener;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.web.BrowserDataFolder;

/**
 * Creates the web control of the viewers (task T128; research R15.1; user
 * decision DS-03 (a) of 2026-12-08: the web engine is a documented
 * prerequisite of the system, not shipped by the release).
 *
 * <p>
 * The engine is Edge WebView2 on Windows ({@code SWT.EDGE}: the default
 * {@code Browser} of SWT 3.126 is still Internet Explorer there, which the
 * product also overrides with
 * {@code -Dorg.eclipse.swt.browser.DefaultType=edge}) and WebKitGTK on Linux
 * ({@code SWT.NONE}). The factory checks the engine it got
 * ({@link Browser#getBrowserType()}: {@code edge} or {@code webkit}): any
 * other engine (Internet Explorer, the fallback of SWT when the Edge class
 * cannot be made), an {@link SWTError} (SWT 3.126 throws one from the
 * {@code Browser} constructor when the WebView2 runtime or WebKitGTK is
 * missing) or a native link failure gives the degraded viewer of inventory
 * VW-10 ({@link WebSurface}), and the product stays up. The engine, its
 * version and its user agent go to the log once per process; the first
 * degradation goes to the log at WARN, the next ones at DEBUG.
 *
 * <p>
 * One failure has a notice of its own (task T262): WebView2 shares a data
 * folder only between processes with the same environment options, so a UI
 * whose {@code EdgeArgs} differ from those of another UI that already uses
 * the folder (an older build, before the dead proxy of task T128 (c) or the
 * Google hosts of task T137 (b), or a newer one that changes
 * {@link BrowserDataFolder#EDGE_ARGS}) gets an {@link SWTError} 0x8007139F
 * when it makes a browser ({@link #isDataFolderInUseWithOtherOptions}): the
 * degraded viewer then says that another window of IPED uses the data folder
 * of the web content, not that the web engine is missing.
 *
 * <p>
 * Before the first {@code Browser} the data folder of the engine exists
 * ({@link BrowserDataFolder}, decision DS-06(d); the e4 life cycle set its
 * property at startup), and the local delivery ({@link ContentServer}) is
 * set to stop when the display is disposed, at the end of the workbench.
 *
 * <p>
 * Every browser it makes (task T128 2/2; research R15.3; user decision DS-05
 * (b) of 2026-12-08) is under the navigation veto of {@link WebSurface}, opens
 * no window ({@link OpenWindowListener} with {@code required = true} and no
 * browser: {@code window.open}, {@code target=_blank} and the "Open link in new
 * window" of the default menu of the engine; without {@code required}, the
 * Edge of SWT 3.126 opens a window of its own, {@code Edge.java:758-781}),
 * reports the policy violations of its pages to the log
 * ({@link BrowserShims}) and, with an e4 context, forwards the window
 * shortcuts of the workbench from its pages ({@link BrowserKeyForwarder}). The
 * default context menu of the engine and its DevTools stay (DS-05 (b)). On
 * Edge, the status bar of the WebView2 is off (task T272; inventory VW-05):
 * by default it shows the URL of the link under the mouse in a corner of the
 * page (for the attachment links of the e-mail, the URL of the local delivery,
 * with its token), which the JavaFX {@code WebView} of the legacy viewers never
 * showed; SWT 3.126 does not expose that setting, which {@link EdgeSettings}
 * reaches. WebKitGTK has no such bar.
 *
 * <p>
 * Test hook: {@code -D}{@value #FORCE_FAILURE_PROP}{@code =true} makes every
 * creation fail with an {@link SWTError}, as on a system without the engine
 * (the SWTBot leg of the degraded viewer; also a way to look at the degraded
 * viewer in a release on a machine that has the engine).
 *
 * <p>
 * UI thread only.
 */
public final class BrowserFactory {

    private static final Logger LOGGER = LoggerFactory.getLogger(BrowserFactory.class);

    /** System property that makes every creation fail as without a web engine (test hook). */
    public static final String FORCE_FAILURE_PROP = "iped.rcp.browser.forceFailure"; //$NON-NLS-1$

    /** System property of SWT with the engine of the {@code Browser} created with {@code SWT.NONE}. */
    public static final String DEFAULT_TYPE_PROP = "org.eclipse.swt.browser.DefaultType"; //$NON-NLS-1$

    /** System property where SWT 3.126 puts the version of the WebView2 runtime it loaded. */
    static final String EDGE_VERSION_PROP = "org.eclipse.swt.browser.EdgeVersion"; //$NON-NLS-1$

    /** Display data key marking that the delivery stops with the display. */
    private static final String DELIVERY_HOOK_KEY = "iped.rcp.viewers.web.deliveryStopsWithDisplay"; //$NON-NLS-1$

    /** Widget data key of the model element the e4 renderers set on the widgets of a part or window. */
    static final String MODEL_ELEMENT_KEY = "modelElement"; //$NON-NLS-1$

    /**
     * The HRESULT with which the WebView2 runtime refuses the environment of a
     * data folder that another process uses with other environment options
     * ({@code HRESULT_FROM_WIN32(ERROR_INVALID_STATE)}; task T262).
     */
    static final int DATA_FOLDER_IN_USE_HRESULT = 0x8007139F;

    private static final AtomicBoolean ENGINE_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean DEGRADED_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean STATUS_BAR_REPORTED = new AtomicBoolean();

    private BrowserFactory() {
    }

    /**
     * Creates the web control of a viewer under {@code parent}: a browser of a
     * supported engine, or the degraded viewer. The window shortcuts are
     * forwarded in the e4 context of the part or window that holds
     * {@code parent}, when there is one. Never throws for a missing engine. UI
     * thread.
     */
    public static WebSurface create(Composite parent) {
        return create(parent, contextOf(parent));
    }

    /**
     * Creates the web control of a viewer under {@code parent}, forwarding the
     * window shortcuts of its pages to the commands run in {@code context} (the
     * context of the viewer part; {@code null}: no forwarding). UI thread.
     */
    public static WebSurface create(Composite parent, IEclipseContext context) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new FillLayout());
        WebSurface surface = new WebSurface(container);
        stopDeliveryWithDisplay(container.getDisplay());
        try {
            Browser browser = newBrowser(container);
            surface.useBrowser(browser);
            if (context != null) {
                BrowserKeyForwarder.install(browser, context);
            }
        } catch (SWTError | LinkageError e) {
            surface.degrade(e);
        }
        return surface;
    }

    /**
     * The e4 context of the nearest part or window holding {@code control}
     * (the model element the e4 renderers set on their widgets), or
     * {@code null}.
     */
    static IEclipseContext contextOf(Control control) {
        for (Control current = control; current != null; current = current.getParent()) {
            if (current.getData(MODEL_ELEMENT_KEY) instanceof MContext element && element.getContext() != null) {
                return element.getContext();
            }
        }
        return null;
    }

    /**
     * The SWT style that selects the engine of this platform: {@code SWT.EDGE}
     * on Windows, {@code SWT.NONE} elsewhere (WebKitGTK on Linux).
     */
    static int engineStyle(String platform) {
        return "win32".equals(platform) ? SWT.EDGE : SWT.NONE; //$NON-NLS-1$
    }

    /**
     * Whether {@code browserType} ({@link Browser#getBrowserType()}) is an
     * engine the viewers render with on {@code platform} ({@link SWT#getPlatform()}):
     * {@code edge} on Windows, {@code webkit} elsewhere.
     */
    static boolean isSupported(String browserType, String platform) {
        if (browserType == null) {
            return false;
        }
        return "win32".equals(platform) ? "edge".equals(browserType) : "webkit".equals(browserType); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private static Browser newBrowser(Composite container) {
        if (Boolean.getBoolean(FORCE_FAILURE_PROP)) {
            throw new SWTError(SWT.ERROR_NOT_IMPLEMENTED, " [web engine disabled by -D" + FORCE_FAILURE_PROP + "]"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        BrowserDataFolder.ensureExists();
        String platform = SWT.getPlatform();
        Browser browser;
        try {
            browser = new Browser(container, engineStyle(platform));
        } catch (SWTError | LinkageError e) {
            // SWT does not dispose the Browser it was making when the engine
            // fails inside the constructor: drop what it left
            for (var child : container.getChildren()) {
                child.dispose();
            }
            throw e;
        }
        String type = browser.getBrowserType();
        if (!isSupported(type, platform)) {
            browser.dispose();
            throw new SWTError(SWT.ERROR_NOT_IMPLEMENTED, " [unsupported web engine '" + type + "' on " + platform //$NON-NLS-1$ //$NON-NLS-2$
                    + "; the WebView2 runtime or WebKitGTK is missing]"); //$NON-NLS-1$
        }
        reportEngine(browser, type);
        if (EdgeSettings.EDGE.equals(type)) {
            hideStatusBar(browser);
        }
        // no window of its own: window.open, target=_blank and "Open link in new
        // window" of the default menu are refused (required, and no browser)
        browser.addOpenWindowListener((OpenWindowListener) event -> {
            event.required = true;
            event.browser = null;
            LOGGER.debug("New window of a web page refused"); //$NON-NLS-1$
        });
        // the shim of the pages makes window.close() a no-op; a close that still
        // comes (a page without the shim) disposes the browser, as SWT does
        browser.addCloseWindowListener((CloseWindowListener) event -> LOGGER
                .debug("A web page closed its window: the browser is disposed")); //$NON-NLS-1$
        BrowserShims.installViolationReport(browser);
        return browser;
    }

    /**
     * Turns off the status bar of the WebView2 of {@code browser}, an Edge one
     * (task T272): no URL of the link under the mouse in a corner of the page.
     * Should SWT not let it ({@link EdgeSettings}), the browser keeps the bar
     * and a WARN says so, once per process (DEBUG afterwards).
     */
    private static void hideStatusBar(Browser browser) {
        try {
            EdgeSettings.set(browser, EdgeSettings.Flag.STATUS_BAR, false);
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (STATUS_BAR_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("The status bar of the web engine stays on: the web viewers show the URL of the link under" //$NON-NLS-1$
                        + " the mouse in a corner ({})", e.toString()); //$NON-NLS-1$
            } else {
                LOGGER.debug("The status bar of the web engine stays on: {}", e.toString()); //$NON-NLS-1$
            }
        }
    }

    /** Logs the engine of the first browser of the process: type, version and user agent. */
    private static void reportEngine(Browser browser, String type) {
        if (!ENGINE_REPORTED.compareAndSet(false, true)) {
            return;
        }
        String userAgent;
        try {
            Object value = browser.evaluate("return navigator.userAgent;"); //$NON-NLS-1$
            userAgent = String.valueOf(value);
        } catch (SWTException | SWTError e) {
            userAgent = "unknown (" + e.getMessage() + ')'; //$NON-NLS-1$
        }
        String version = System.getProperty(EDGE_VERSION_PROP, "-"); //$NON-NLS-1$
        LOGGER.info("Web engine: {} (runtime {}), user agent: {}", type, version, userAgent); //$NON-NLS-1$
    }

    /**
     * Whether {@code cause}, the failure of the creation of a browser, is the
     * refusal of the WebView2 runtime to share the data folder with another
     * process that uses it with other environment options (task T262; research
     * R15.1). The {@code Edge} of SWT 3.126 reports the HRESULT of an
     * environment or a controller it could not make as an {@link SWTError}
     * with the code {@link SWT#ERROR_NO_HANDLES} and the HRESULT at the end of
     * its message ({@code Edge.error}: {@code " [0x%08x]"},
     * {@code Edge.java:195-196,349,389}), here {@code 0x8007139f}; the
     * {@code Browser} constructor lets it through. No other failure is: the
     * missing runtime ({@link SWT#ERROR_NOT_IMPLEMENTED}), the hook
     * {@value #FORCE_FAILURE_PROP}, an engine that is not supported, a native
     * link failure or another HRESULT.
     */
    public static boolean isDataFolderInUseWithOtherOptions(Throwable cause) {
        if (!(cause instanceof SWTError error) || error.code != SWT.ERROR_NO_HANDLES) {
            return false;
        }
        String message = error.getMessage();
        return message != null && message.toLowerCase(Locale.ROOT)
                .contains(String.format(Locale.ROOT, "[0x%08x]", DATA_FOLDER_IN_USE_HRESULT)); //$NON-NLS-1$
    }

    /**
     * Logs why a web control degraded: at WARN the first time in the process,
     * at DEBUG afterwards; the refusal of a data folder another UI uses with
     * other options (task T262) names the folder.
     */
    static void reportDegraded(Throwable cause) {
        String reason = cause == null ? "unknown" : cause.toString(); //$NON-NLS-1$
        boolean sharedFolder = isDataFolderInUseWithOtherOptions(cause);
        if (DEGRADED_REPORTED.compareAndSet(false, true)) {
            if (sharedFolder) {
                LOGGER.warn("Web content shown in the degraded viewer: another UI uses the web engine data folder {}" //$NON-NLS-1$
                        + " with other options (another version of IPED, or other web engine arguments), and the" //$NON-NLS-1$
                        + " engine refuses to share it until that UI ends: {}", BrowserDataFolder.folder(), reason); //$NON-NLS-1$
            } else {
                LOGGER.warn("Web content shown in the degraded viewer (no usable web engine or local delivery): {}", //$NON-NLS-1$
                        reason);
            }
        } else {
            LOGGER.debug("Web content shown in the degraded viewer: {}", reason); //$NON-NLS-1$
        }
    }

    /** Stops the local delivery when {@code display} is disposed (the end of the workbench). */
    private static void stopDeliveryWithDisplay(Display display) {
        if (display.getData(DELIVERY_HOOK_KEY) != null) {
            return;
        }
        display.setData(DELIVERY_HOOK_KEY, Boolean.TRUE);
        display.disposeExec(() -> ContentServer.get().stop());
    }
}
