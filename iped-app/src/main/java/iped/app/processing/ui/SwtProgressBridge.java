package iped.app.processing.ui;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.CodeSource;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.util.UIPropertyListenerProvider;

/**
 * Reflective bridge to the standalone SWT progress window
 * ({@code iped.rcp.progress.ProgressWindow}, task T039/FR-026). The default
 * (non-RCP) build of iped-app has NO compile or runtime dependency on SWT:
 * the window classes are discovered at runtime and, when absent, the caller
 * falls back to the legacy Swing frame or to the console
 * ({@link ProgressUiChooser}).
 *
 * <p>
 * Discovery order for the window jars (the progress jar plus the
 * platform-specific SWT jar, side by side in one folder):
 * <ol>
 * <li>already on the classpath ({@code Class.forName}) — post cut-over
 * layout, where the class path must then carry the SWT of the window, not
 * the old {@code lib/swt-4.527.jar};</li>
 * <li>{@code -Diped.progress.ui.dir} / {@code IPED_PROGRESS_UI_DIR} env var
 * (dev validation; env vars propagate to the processing child JVM);</li>
 * <li>{@code <install root>/ui/progress} (release layout — packaging task
 * T098).</li>
 * </ol>
 *
 * <p>
 * The jars of a folder are loaded by a {@link ProgressWindowClassLoader}
 * (task T098): the window and SWT come from the folder even though the class
 * path of {@code iped.jar} carries the SWT of 2015 of
 * {@code iped-viewers-impl}, and the engine types come from the processing
 * class path.
 *
 * <p>
 * An install root whose window could not be loaded (no folder, no jar, or a
 * load that failed) is not tried again in the JVM: the initializer error
 * dialog after a failed open (task T041) builds no second class loader over
 * the same jars, which could only fail again, with the SWT natives already
 * loaded by the first one, and log the same warning twice.
 */
public class SwtProgressBridge {

    /** System property pointing at the folder with the progress UI jars. */
    public static final String PROGRESS_UI_DIR_PROP = "iped.progress.ui.dir";

    /** Environment variable alternative to {@link #PROGRESS_UI_DIR_PROP}. */
    public static final String PROGRESS_UI_DIR_ENV = "IPED_PROGRESS_UI_DIR";

    private static final String WINDOW_CLASS = "iped.rcp.progress.ProgressWindow";

    /** SWT class whose code source tells which SWT jar the window uses. */
    private static final String SWT_CLASS = "org.eclipse.swt.SWT";

    private static final Logger LOGGER = LoggerFactory.getLogger(SwtProgressBridge.class);

    private static Class<?> windowClass;

    /** Install roots ({@code String.valueOf(rootPath)}) whose window could not be loaded. */
    private static final Set<String> unavailableRoots = new HashSet<>();

    private SwtProgressBridge() {
    }

    /**
     * Tries to open the SWT progress window.
     *
     * @return a handle whose {@code close()} disposes the window, or
     *         {@code null} when the window is not deployed or no display is
     *         available (callers decide the fallback)
     */
    public static AutoCloseable tryOpen(UIPropertyListenerProvider provider, String rootPath) {
        try {
            Class<?> cls = loadWindowClass(rootPath);
            if (cls == null) {
                return null;
            }
            Object window = cls.getMethod("open", UIPropertyListenerProvider.class).invoke(null, provider);
            return (AutoCloseable) window;
        } catch (Throwable t) {
            LOGGER.warn("SWT progress window unavailable ({}), using fallback progress UI", t.toString());
            return null;
        }
    }

    /**
     * Best-effort SWT dialog for initializer errors (task T041, FR-027).
     *
     * @return true if a dialog was shown
     */
    public static boolean showStartupError(String title, String message, String rootPath) {
        try {
            Class<?> cls = loadWindowClass(rootPath);
            if (cls == null) {
                return false;
            }
            return (Boolean) cls.getMethod("showStartupError", String.class, String.class).invoke(null, title,
                    message);
        } catch (Throwable t) {
            return false;
        }
    }

    private static synchronized Class<?> loadWindowClass(String rootPath) {
        if (windowClass != null) {
            return windowClass;
        }
        try {
            return windowClass = Class.forName(WINDOW_CLASS);
        } catch (ClassNotFoundException e) {
            // not on the flat classpath, try the deployed folder below
        }
        String root = String.valueOf(rootPath);
        if (unavailableRoots.contains(root)) {
            return null;
        }
        Class<?> loaded = loadFromFolder(rootPath);
        if (loaded == null) {
            unavailableRoots.add(root);
        }
        return loaded;
    }

    /** The window class from the progress folder of {@code rootPath}, or {@code null}. */
    private static Class<?> loadFromFolder(String rootPath) {
        File dir = resolveJarsDir(rootPath);
        if (dir == null) {
            return null;
        }
        URLClassLoader loader = null;
        try {
            loader = newWindowLoader(dir);
            if (loader == null) {
                return null;
            }
            // the loader stays alive with the window for the whole processing
            windowClass = Class.forName(WINDOW_CLASS, true, loader);
            LOGGER.info("SWT progress window loaded from {}", dir.getAbsolutePath());
            LOGGER.info("SWT progress window uses the SWT of {}", swtLocation(loader));
            return windowClass;
        } catch (Throwable t) {
            LOGGER.warn("Error loading the SWT progress window from {} ({})", dir, t.toString());
            closeQuietly(loader);
            return null;
        }
    }

    /**
     * Class loader of the window jars in a progress folder, built as the bridge
     * builds it: a {@link ProgressWindowClassLoader} over every {@code .jar}
     * of the folder, with the class loader of this class as parent.
     *
     * @param dir the progress folder
     * @return the loader, or {@code null} when the folder has no jar
     */
    static URLClassLoader newWindowLoader(File dir) throws MalformedURLException {
        File[] jars = dir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (jars == null || jars.length == 0) {
            return null;
        }
        URL[] urls = new URL[jars.length];
        for (int i = 0; i < jars.length; i++) {
            urls[i] = jars[i].toURI().toURL();
        }
        return new ProgressWindowClassLoader(urls, SwtProgressBridge.class.getClassLoader());
    }

    /** Location of the SWT jar the window classes resolve, for the log. */
    private static String swtLocation(ClassLoader loader) {
        try {
            CodeSource source = Class.forName(SWT_CLASS, false, loader).getProtectionDomain().getCodeSource();
            return source != null ? String.valueOf(source.getLocation()) : "an unknown location";
        } catch (Throwable t) {
            return "nowhere (" + t + ")";
        }
    }

    private static void closeQuietly(URLClassLoader loader) {
        if (loader == null) {
            return;
        }
        try {
            loader.close();
        } catch (IOException e) {
            LOGGER.debug("Error closing the progress window class loader", e);
        }
    }

    private static File resolveJarsDir(String rootPath) {
        String override = System.getProperty(PROGRESS_UI_DIR_PROP, System.getenv(PROGRESS_UI_DIR_ENV));
        if (override != null && !override.isBlank()) {
            File dir = new File(override);
            if (dir.isDirectory()) {
                return dir;
            }
            LOGGER.warn("Configured progress UI dir not found: {}", dir.getAbsolutePath());
        }
        if (rootPath != null) {
            File dir = new File(rootPath, "ui" + File.separator + "progress");
            if (dir.isDirectory()) {
                return dir;
            }
        }
        return null;
    }
}
