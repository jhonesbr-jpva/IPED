package iped.rcp.viewers.web;

import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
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
 * Before the first {@code Browser} the data folder of the engine exists
 * ({@link BrowserDataFolder}, decision DS-06(d); the e4 life cycle set its
 * property at startup), and the local delivery ({@link ContentServer}) is
 * set to stop when the display is disposed, at the end of the workbench.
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

    private static final AtomicBoolean ENGINE_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean DEGRADED_REPORTED = new AtomicBoolean();

    private BrowserFactory() {
    }

    /**
     * Creates the web control of a viewer under {@code parent}: a browser of a
     * supported engine, or the degraded viewer. Never throws for a missing
     * engine. UI thread.
     */
    public static WebSurface create(Composite parent) {
        Composite container = new Composite(parent, SWT.NONE);
        container.setLayout(new FillLayout());
        WebSurface surface = new WebSurface(container);
        stopDeliveryWithDisplay(container.getDisplay());
        try {
            surface.useBrowser(newBrowser(container));
        } catch (SWTError | LinkageError e) {
            surface.degrade(e);
        }
        return surface;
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
        return browser;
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
     * Logs why a web control degraded: at WARN the first time in the process,
     * at DEBUG afterwards.
     */
    static void reportDegraded(Throwable cause) {
        String reason = cause == null ? "unknown" : cause.toString(); //$NON-NLS-1$
        if (DEGRADED_REPORTED.compareAndSet(false, true)) {
            LOGGER.warn("Web content shown in the degraded viewer (no usable web engine or local delivery): {}", //$NON-NLS-1$
                    reason);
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
