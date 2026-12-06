package iped.app.processing.ui;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Class loader of the SWT progress window deployed in {@code ui/progress}
 * (tasks T039 and T098): child-first for the window and for SWT, parent-first
 * for everything else. Used only by {@link SwtProgressBridge}.
 *
 * <p>
 * The processing JVM runs with the {@code Class-Path} of {@code iped.jar},
 * which lists {@code lib/swt-4.527.jar}: the win32-only SWT of 2015 that
 * {@code iped-viewers-impl} brings for NOA. A plain {@link URLClassLoader}
 * asks its parent first, so every {@code org.eclipse.swt.*} class of the
 * window came from that jar instead of the SWT of {@code ui/progress}: on
 * Windows the window failed with {@link NoSuchMethodError} on the first SWT
 * API newer than that jar ({@code Color(int, int, int)}), and on Linux its
 * win32 natives cannot load at all.
 *
 * <p>
 * Here, class names under {@value #SWT_PACKAGE_PREFIX} and
 * {@value #WINDOW_PACKAGE_PREFIX} are looked up in the jars of the folder
 * first and in the parent only when the folder lacks them. So are the
 * resources under {@value #SWT_RESOURCE_PREFIX} (SWT reads its own class
 * files and message bundles through its class loader) and under
 * {@value #WINDOW_RESOURCE_PREFIX} (a resource beside a window class comes
 * from the jar of that class, even with another copy of the window on the
 * parent class path), and the native libraries at the root of a jar, where
 * SWT keeps and looks for its own ({@code swt-*.dll}, {@code libswt-*.so},
 * {@code WebView2Loader.dll}).
 * Everything else comes from the parent, the SLF4J API and the engine types
 * the window shares with the processing ({@code UIPropertyListenerProvider},
 * {@code Statistics}, {@code Worker}, ...) included, so the window and the
 * processing see the same {@code Class} objects.
 */
final class ProgressWindowClassLoader extends URLClassLoader {

    /** Package prefix of the SWT classes. */
    static final String SWT_PACKAGE_PREFIX = "org.eclipse.swt.";

    /** Package prefix of the progress window classes. */
    static final String WINDOW_PACKAGE_PREFIX = "iped.rcp.progress.";

    /** Resource prefix of the SWT class files and resources. */
    static final String SWT_RESOURCE_PREFIX = "org/eclipse/swt/";

    /** Resource prefix of the progress window class files and resources. */
    static final String WINDOW_RESOURCE_PREFIX = "iped/rcp/progress/";

    /** File name suffixes of the native libraries SWT loads, on every OS. */
    private static final List<String> NATIVE_LIBRARY_SUFFIXES = List.of(".dll", ".so", ".jnilib", ".dylib");

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private final ClassLoader parent;

    /**
     * @param urls   the jars of the progress folder
     * @param parent the class loader of the processing, which owns every class
     *               the window shares with it
     */
    ProgressWindowClassLoader(URL[] urls, ClassLoader parent) {
        super(urls, Objects.requireNonNull(parent, "parent"));
        this.parent = parent;
    }

    /**
     * @param name binary class name
     * @return whether the class is looked up in the folder before the parent
     */
    static boolean isChildFirstClass(String name) {
        return name.startsWith(SWT_PACKAGE_PREFIX) || name.startsWith(WINDOW_PACKAGE_PREFIX);
    }

    /**
     * @param name resource name, as {@link ClassLoader#getResource(String)}
     *             takes it
     * @return whether the resource is looked up in the folder before the
     *         parent: SWT and window resources, as their classes, and native
     *         libraries at the jar root
     */
    static boolean isChildFirstResource(String name) {
        if (name.startsWith(SWT_RESOURCE_PREFIX) || name.startsWith(WINDOW_RESOURCE_PREFIX)) {
            return true;
        }
        if (name.indexOf('/') >= 0) {
            return false;
        }
        String lowerCase = name.toLowerCase(Locale.ROOT);
        return NATIVE_LIBRARY_SUFFIXES.stream().anyMatch(lowerCase::endsWith);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (!isChildFirstClass(name)) {
            return super.loadClass(name, resolve);
        }
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                try {
                    loaded = findClass(name);
                } catch (ClassNotFoundException e) {
                    // not in the folder: the parent's copy, if it has one
                    loaded = parent.loadClass(name);
                }
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    @Override
    public URL getResource(String name) {
        if (isChildFirstResource(name)) {
            URL url = findResource(name);
            if (url != null) {
                return url;
            }
        }
        return super.getResource(name);
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        if (!isChildFirstResource(name)) {
            return super.getResources(name);
        }
        List<URL> urls = Collections.list(findResources(name));
        urls.addAll(Collections.list(parent.getResources(name)));
        return Collections.enumeration(urls);
    }
}
