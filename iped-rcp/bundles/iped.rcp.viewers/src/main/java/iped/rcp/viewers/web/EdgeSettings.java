package iped.rcp.viewers.web;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;

import org.eclipse.swt.browser.Browser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The settings of the Edge WebView2 of a {@link Browser} that SWT 3.126 does
 * not expose (task T272; inventory VW-05; FR-011): the
 * {@code ICoreWebView2Settings} of the engine, which the {@code Edge} of SWT
 * (the {@code webBrowser} of the {@code Browser}, {@code Browser.java:46})
 * keeps in its field {@code settings} once the browser is made
 * ({@code Edge.java:58,395-396}), and on which SWT calls only
 * {@code put_IsScriptEnabled} ({@code Edge.java:632}, for
 * {@code Browser.setJavascriptEnabled}). The other properties are reached
 * through those internal fields and the public methods of the internal class
 * {@code org.eclipse.swt.internal.ole.win32.ICoreWebView2Settings} of the
 * Windows fragment of SWT, one COM call each ({@code get_<property>(int[])} and
 * {@code put_<property>(boolean)}, returning the HRESULT), by reflection,
 * since that class exists only on Windows: no other toolkit (FR-031).
 *
 * <p>
 * {@link BrowserFactory} turns the status bar off in every browser it makes
 * ({@link Flag#STATUS_BAR}): by default the WebView2 shows the URL of the link
 * under the mouse in the lower left corner of the page (for the attachment
 * links of the e-mail, the URL of the local delivery, with its token), where
 * the JavaFX {@code WebView} of the legacy viewers showed nothing. The other
 * properties stay as the engine and SWT set them; they can be read
 * ({@link #get}), for the tests.
 *
 * <p>
 * Edge only: a browser of another engine (WebKitGTK has no such bar) has no
 * such settings ({@link #get} gives nothing, {@link #set} refuses). UI thread
 * (the thread of the browser, on which SWT makes the same calls).
 */
public final class EdgeSettings {

    private static final Logger LOGGER = LoggerFactory.getLogger(EdgeSettings.class);

    /** The engine type of an Edge WebView2 browser ({@link Browser#getBrowserType()}). */
    static final String EDGE = "edge"; //$NON-NLS-1$

    /** The class of the Edge engine of SWT 3.126, held by the browser. */
    static final String EDGE_CLASS = "org.eclipse.swt.browser.Edge"; //$NON-NLS-1$

    /** The internal field of {@code Browser} with its engine. */
    private static final String ENGINE_FIELD = "webBrowser"; //$NON-NLS-1$

    /** The internal field of {@code Edge} with the {@code ICoreWebView2Settings} of the browser. */
    private static final String SETTINGS_FIELD = "settings"; //$NON-NLS-1$

    /** The HRESULT of a COM call that succeeded. */
    private static final int S_OK = 0;

    /** A boolean property of the {@code ICoreWebView2Settings} of a browser. */
    public enum Flag {
        /** {@code IsStatusBarEnabled}: the URL of the link under the mouse in a corner of the page (default on). */
        STATUS_BAR("IsStatusBarEnabled"), //$NON-NLS-1$
        /** {@code IsScriptEnabled}: the scripts of the pages (default on; {@code Browser.setJavascriptEnabled}). */
        SCRIPT("IsScriptEnabled"), //$NON-NLS-1$
        /** {@code AreDefaultContextMenusEnabled}: the default context menu of the engine (default on; DS-05 (b)). */
        DEFAULT_CONTEXT_MENUS("AreDefaultContextMenusEnabled"), //$NON-NLS-1$
        /** {@code AreDevToolsEnabled}: the DevTools of the engine (default on; DS-05 (b)). */
        DEV_TOOLS("AreDevToolsEnabled"); //$NON-NLS-1$

        private final String property;

        Flag(String property) {
            this.property = property;
        }

        /** The name of the property in {@code ICoreWebView2Settings}. */
        public String property() {
            return property;
        }
    }

    private EdgeSettings() {
    }

    /**
     * The value of {@code flag} in the engine of {@code browser}; empty when the
     * browser is disposed, is not an Edge WebView2 one, or SWT does not give its
     * settings (the reason goes to the log at DEBUG). UI thread.
     */
    public static Optional<Boolean> get(Browser browser, Flag flag) {
        try {
            Object settings = settingsOf(browser);
            if (settings == null) {
                return Optional.empty();
            }
            Method getter = settings.getClass().getMethod("get_" + flag.property, int[].class); //$NON-NLS-1$
            int[] value = new int[1];
            Object result = getter.invoke(settings, (Object) value);
            if (!isOk(result)) {
                LOGGER.debug("The web engine did not give its setting {}: HRESULT {}", flag.property, result); //$NON-NLS-1$
                return Optional.empty();
            }
            return Optional.of(value[0] != 0);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.debug("The web engine setting {} could not be read: {}", flag.property, e.toString()); //$NON-NLS-1$
            return Optional.empty();
        }
    }

    /**
     * Sets {@code flag} to {@code value} in the engine of {@code browser}, an
     * Edge WebView2 browser that is not disposed. UI thread.
     *
     * @throws ReflectiveOperationException when SWT does not have the internal
     *                                      fields or methods this class reaches
     * @throws IllegalStateException        when the browser has no WebView2
     *                                      settings or the engine refused the
     *                                      value (its HRESULT)
     */
    static void set(Browser browser, Flag flag, boolean value) throws ReflectiveOperationException {
        Object settings = settingsOf(browser);
        if (settings == null) {
            throw new IllegalStateException("No WebView2 settings in a browser of type " //$NON-NLS-1$
                    + (browser == null || browser.isDisposed() ? "-" : browser.getBrowserType())); //$NON-NLS-1$
        }
        Method putter = settings.getClass().getMethod("put_" + flag.property, boolean.class); //$NON-NLS-1$
        Object result = putter.invoke(settings, value);
        if (!isOk(result)) {
            throw new IllegalStateException(
                    "The web engine refused " + flag.property + '=' + value + ": HRESULT " + hex(result)); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * The {@code ICoreWebView2Settings} of {@code browser} (an object of the
     * internal class of SWT), or {@code null} when the browser is disposed or
     * is not an Edge WebView2 one.
     */
    private static Object settingsOf(Browser browser) throws ReflectiveOperationException {
        if (browser == null || browser.isDisposed() || !EDGE.equals(browser.getBrowserType())) {
            return null;
        }
        Field engineField = Browser.class.getDeclaredField(ENGINE_FIELD);
        engineField.setAccessible(true);
        Object engine = engineField.get(browser);
        if (engine == null || !EDGE_CLASS.equals(engine.getClass().getName())) {
            return null;
        }
        Field settingsField = engine.getClass().getDeclaredField(SETTINGS_FIELD);
        settingsField.setAccessible(true);
        return settingsField.get(engine);
    }

    private static boolean isOk(Object result) {
        return result instanceof Integer code && code.intValue() == S_OK;
    }

    private static String hex(Object result) {
        return result instanceof Integer code ? String.format("0x%08x", code) : String.valueOf(result); //$NON-NLS-1$
    }
}
