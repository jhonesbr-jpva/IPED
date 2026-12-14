package iped.rcp.core.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Data folder of the web engine of the SWT {@code Browser} (task T128; user
 * decision DS-06(d) of 2026-12-08; research R15): the profile, the cookies and
 * the cache of the engine stay out of the case, in {@code ~/.iped/webview}.
 *
 * <p>
 * On Windows the engine is the Edge WebView2 runtime. SWT 3.126 reads the
 * folder from the system property {@code org.eclipse.swt.browser.EdgeDataDir}
 * when the first {@code Browser} of a display creates its WebView2
 * environment, and WebView2 keeps its data in the {@code EBWebView} subfolder
 * of it; without the property SWT uses {@code %LOCALAPPDATA%\<application
 * name>} ({@code Edge.java:316-322} and {@code Display.java:2865} of SWT
 * 3.126). {@link #configure()} sets the property, before the first
 * {@code Browser} (the e4 life cycle calls it first thing at startup). The
 * folder holds no content of the evidence: the local delivery of the viewers
 * sends {@code Cache-Control: no-store}; it holds the map tiles and the Google
 * resources. The other environment options of WebView2
 * ({@code EdgeArgs}, {@code EdgeLanguage}) must be the same in every UI that
 * shares the folder, so they are fixed, never per case: {@link #configure()}
 * also sets {@code org.eclipse.swt.browser.EdgeArgs} to {@link #EDGE_ARGS}
 * (task T128 2/2, spike S1: the background traffic of the runtime that browser
 * arguments turn off), and leaves {@code EdgeLanguage} to the runtime (the
 * language of the system, the same in every UI of a user).
 *
 * <p>
 * On Linux the engine is WebKitGTK, whose default {@code WebKitWebContext}
 * SWT 3.126 uses ({@code WebKit.java:217-219,646}) with no property to move
 * its folders: data and cache stay in the default XDG folders of the program,
 * {@code $XDG_DATA_HOME/<program>} and {@code $XDG_CACHE_HOME/<program>}
 * (decision of the user of 2026-12-08), covered by the optional cleanup of
 * task T208. Nothing is set there.
 *
 * <p>
 * The test harness moves the folder with the system property
 * {@link #FOLDER_PROP} (the SWTBot {@code <argLine>} points it into
 * {@code target/}), as it moves the other files of {@code ~/.iped}; an
 * explicit {@code -Dorg.eclipse.swt.browser.EdgeDataDir} is kept. No SWT
 * type here: the folder is a plain file system rule.
 */
public final class BrowserDataFolder {

    private static final Logger LOGGER = LoggerFactory.getLogger(BrowserDataFolder.class);

    /** System property that replaces {@code ~/.iped/webview} (test harness hook). */
    public static final String FOLDER_PROP = "iped.rcp.webview.dir"; //$NON-NLS-1$

    /** System property of SWT 3.126 with the data folder of the WebView2 environment. */
    public static final String EDGE_DATA_DIR_PROP = "org.eclipse.swt.browser.EdgeDataDir"; //$NON-NLS-1$

    /** System property of SWT 3.126 with the additional arguments of the WebView2 browser process. */
    public static final String EDGE_ARGS_PROP = "org.eclipse.swt.browser.EdgeArgs"; //$NON-NLS-1$

    /**
     * The fixed arguments of the WebView2 browser process (task T128 2/2;
     * research R15.3 and R15.11): no SmartScreen check of the URLs of the
     * pages ({@code msSmartScreenProtection}), no background requests of the
     * runtime (component updates, domain reliability uploads and the other
     * background networking of Chromium) and no hyperlink auditing pings. They
     * change nothing a page loads: the map page still loads its tiles (task
     * T137). The same in every UI, since WebView2 shares a data folder only
     * between processes with the same environment options.
     */
    public static final String EDGE_ARGS = "--disable-features=msSmartScreenProtection" //$NON-NLS-1$
            + " --disable-background-networking --disable-component-update --disable-domain-reliability" //$NON-NLS-1$
            + " --no-pings"; //$NON-NLS-1$

    /** Subfolder where WebView2 keeps its data inside the data folder. */
    public static final String EDGE_PROFILE_FOLDER = "EBWebView"; //$NON-NLS-1$

    private static final String IPED_FOLDER = ".iped"; //$NON-NLS-1$
    private static final String WEBVIEW_FOLDER = "webview"; //$NON-NLS-1$

    private BrowserDataFolder() {
    }

    /**
     * The data folder of the web engine of this process: the
     * {@code org.eclipse.swt.browser.EdgeDataDir} in force on Windows once
     * {@link #configure()} ran (or given on the command line), else
     * {@link #FOLDER_PROP}, else {@code <user.home>/.iped/webview}. On Linux it
     * is the folder the property rule gives, which the engine does not use
     * (see the class comment). Any thread; no I/O.
     */
    public static Path folder() {
        if (isWindows()) {
            String edge = System.getProperty(EDGE_DATA_DIR_PROP);
            if (edge != null && !edge.isBlank()) {
                return Path.of(edge).toAbsolutePath().normalize();
            }
        }
        return defaultFolder();
    }

    /**
     * The folder the rule gives without an explicit
     * {@code org.eclipse.swt.browser.EdgeDataDir}: {@link #FOLDER_PROP}, else
     * {@code <user.home>/.iped/webview}. Any thread; no I/O.
     */
    public static Path defaultFolder() {
        String override = System.getProperty(FOLDER_PROP);
        if (override != null && !override.isBlank()) {
            return Path.of(override).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), IPED_FOLDER, WEBVIEW_FOLDER).toAbsolutePath().normalize(); //$NON-NLS-1$
    }

    /**
     * Points the WebView2 environment of this process at the data folder and
     * gives it the fixed browser arguments, before the first {@code Browser}
     * (task T128): on Windows, sets {@code org.eclipse.swt.browser.EdgeDataDir}
     * to {@link #defaultFolder()} and {@code org.eclipse.swt.browser.EdgeArgs}
     * to {@link #EDGE_ARGS}, each unless the command line already set it (a
     * value given there is kept as it is); on other systems, nothing. No I/O:
     * the folder is made by {@link #ensureExists()} when the first
     * {@code Browser} is created. Any thread; idempotent.
     */
    public static void configure() {
        if (!isWindows()) {
            LOGGER.debug("Web engine data stays in the default XDG folders of the program (WebKitGTK)"); //$NON-NLS-1$
            return;
        }
        String explicit = System.getProperty(EDGE_DATA_DIR_PROP);
        if (explicit != null && !explicit.isBlank()) {
            LOGGER.info("Web engine data folder given on the command line: {}", explicit); //$NON-NLS-1$
        } else {
            Path folder = defaultFolder();
            System.setProperty(EDGE_DATA_DIR_PROP, folder.toString());
            LOGGER.info("Web engine data folder: {}", folder); //$NON-NLS-1$
        }
        String arguments = System.getProperty(EDGE_ARGS_PROP);
        if (arguments != null && !arguments.isBlank()) {
            LOGGER.info("Web engine arguments given on the command line: {}", arguments); //$NON-NLS-1$
        } else {
            System.setProperty(EDGE_ARGS_PROP, EDGE_ARGS);
            LOGGER.info("Web engine arguments: {}", EDGE_ARGS); //$NON-NLS-1$
        }
    }

    /**
     * Makes the data folder of this process if it is missing, right before the
     * first {@code Browser} is created; a failure is logged and left to the
     * engine, which creates the folder itself or fails the creation (the
     * viewer then degrades). Windows only: on Linux the engine keeps its own
     * folders. Any thread.
     */
    public static void ensureExists() {
        if (!isWindows()) {
            return;
        }
        Path folder = folder();
        try {
            Files.createDirectories(folder);
        } catch (IOException | SecurityException e) {
            LOGGER.warn("Could not make the web engine data folder {}: {}", folder, e.toString()); //$NON-NLS-1$
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }
}
