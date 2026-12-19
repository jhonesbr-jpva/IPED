package iped.rcp.viewers.office;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.ProtectionDomain;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The class loader of the UNO side of the Office viewer (task T095; spike S3,
 * research R15.11): a {@link URLClassLoader} over the UNO runtime jar of the
 * wrapper ({@code libreoffice-7.2.2.jar}) and the {@code unoinfo java} entries
 * of the installation (its {@code ridl}, {@code jurt}, {@code juh} and
 * {@code unoil} jars and its {@code program} folder), child-first for the UNO
 * classes and for the UNO side of the port, parent-first for everything else,
 * in the pattern of the {@code ProgressWindowClassLoader} of task T098.
 *
 * <p>
 * Why: the {@code pipe} connector of the legacy viewer loads the native
 * {@code jpipe} through {@code NativeLibraryLoader.loadLibrary} with the class
 * loader of {@code PipeConnection}, which finds the library as a resource of
 * that loader or beside (or one folder above) the jars of a
 * {@link URLClassLoader}. The class loader of a bundle is neither, and the
 * {@code program} folder of the installation is not on the
 * {@code java.library.path}: under the class loader of the bundle the
 * connector would fall back to {@code System.loadLibrary} and fail. Here the
 * {@code program} folder is an entry, so {@code getResource} finds the
 * library there.
 *
 * <ul>
 * <li>Classes under {@value #UNO_PACKAGE_PREFIX} come only from the entries
 * of this loader (never from the parent, which may have a copy of its own on
 * a flat class path).</li>
 * <li>Classes under {@value #BRIDGE_PACKAGE_PREFIX} (the code of the port that
 * uses UNO types) are defined here from the class files of the parent, so
 * their UNO references resolve in this loader.</li>
 * <li>Everything else, the {@link OfficeBridge} interface, the SLF4J API and
 * the JDK included, comes from the parent, so both sides see the same
 * {@code Class} objects.</li>
 * </ul>
 *
 * <p>
 * One per process ({@link OfficeRuntime}): a JNI library is bound to the first
 * class loader that loads it, and a second loader that loads {@code jpipe}
 * again fails with {@link UnsatisfiedLinkError}.
 */
final class UnoClassLoader extends URLClassLoader {

    /** Package prefix of the UNO classes. */
    static final String UNO_PACKAGE_PREFIX = "com.sun.star."; //$NON-NLS-1$

    /** Package prefix of the code of the port that uses UNO types. */
    static final String BRIDGE_PACKAGE_PREFIX = "iped.rcp.viewers.office.uno."; //$NON-NLS-1$

    /** Resource prefix of the UNO class files and resources. */
    static final String UNO_RESOURCE_PREFIX = "com/sun/star/"; //$NON-NLS-1$

    /** File name suffixes of the native libraries, on every system. */
    private static final List<String> NATIVE_LIBRARY_SUFFIXES = List.of(".dll", ".so", ".jnilib", ".dylib"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private final ClassLoader parent;
    private final ProtectionDomain bridgeDomain;

    /**
     * @param urls   the UNO runtime jar and the {@code unoinfo java} entries
     * @param parent the class loader of the bundle, which owns the classes both
     *               sides share and the class files of the UNO side of the port
     */
    UnoClassLoader(URL[] urls, ClassLoader parent) {
        super(urls, Objects.requireNonNull(parent, "parent")); //$NON-NLS-1$
        this.parent = parent;
        this.bridgeDomain = UnoClassLoader.class.getProtectionDomain();
    }

    /**
     * @param name binary class name
     * @return whether the class is never asked to the parent
     */
    static boolean isChildFirstClass(String name) {
        return name.startsWith(UNO_PACKAGE_PREFIX) || name.startsWith(BRIDGE_PACKAGE_PREFIX);
    }

    /**
     * @param name resource name, as {@link ClassLoader#getResource(String)}
     *             takes it
     * @return whether the resource is looked up in the entries before the
     *         parent: UNO resources, as their classes, and native libraries at
     *         the root (the {@code jpipe} of the {@code program} folder)
     */
    static boolean isChildFirstResource(String name) {
        if (name.startsWith(UNO_RESOURCE_PREFIX)) {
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
                loaded = name.startsWith(BRIDGE_PACKAGE_PREFIX) ? defineBridgeClass(name) : findClass(name);
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    /** Defines a class of the UNO side of the port from its class file in the parent. */
    private Class<?> defineBridgeClass(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/') + ".class"; //$NON-NLS-1$
        try (InputStream in = parent.getResourceAsStream(path)) {
            if (in == null) {
                throw new ClassNotFoundException(name);
            }
            byte[] bytes = in.readAllBytes();
            return defineClass(name, bytes, 0, bytes.length, bridgeDomain);
        } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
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
