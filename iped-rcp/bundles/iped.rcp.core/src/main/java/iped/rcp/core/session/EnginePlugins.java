package iped.rcp.core.session;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.atomic.AtomicLong;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleException;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.wiring.BundleRevision;
import org.osgi.framework.wiring.BundleWire;
import org.osgi.framework.wiring.BundleWiring;
import org.osgi.framework.wiring.FrameworkWiring;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.ConfigurationManager;
import iped.engine.config.PluginConfig;
import iped.rcp.core.awt.AwtImageIoPlugins;

/**
 * The jars of the engine plugin folder in the class space of the engine (task
 * T119, inventory VW-20). The plugin folder ({@link PluginConfig}, the
 * {@code pluginFolder} of {@code LocalConfig.txt}, relative to the
 * application root: {@code <case>/plugins} for a case) holds optional
 * libraries the release cannot embed because of their licenses, such as the
 * DBX mailbox parser ({@code java-dbx}), the Telegram decoder
 * ({@code telegram-decoder-impl}) and the JPEG 2000 ImageIO plugin
 * ({@code jai-imageio-jpeg2000}). The parsers find them through their own
 * class loader ({@code Class.forName}) and ImageIO: the legacy
 * {@code Bootstrap} puts {@code <plugin folder>/*} at the end of the class
 * path of the JVM of the Swing UI ({@code Bootstrap.java:144-145}).
 *
 * <p>
 * In the RCP the engine classes are loaded by the {@code iped.rcp.libs}
 * wrapper bundle, which does not see the folder. When a case is opened (the
 * engine configuration, and so the folder, is only known then), the jars of
 * the folder are added to the class path of that bundle through a fragment
 * generated here: a fragment with no payload but its {@code Bundle-ClassPath}
 * (no import, export or requirement) is attached by Equinox to the resolved
 * host without refreshing it, and its class path entries are appended to the
 * one of the host class loader. The classes of the plugins are then defined
 * by the class loader of the engine, after the classes of the wrapper, as on
 * the flat class path of the legacy UI, so the plugins see the engine (Tika,
 * the parser utilities, the Telegram API, jai-imageio-core) and the engine
 * sees them. The folder stays editable by the user, as in the legacy UI: the
 * jars are read in place ({@code external:} entries, through system
 * properties that hold their absolute paths, so no path needs escaping in the
 * manifest), and what the folder holds when the first case of the process
 * is opened is what the process uses, as the legacy class path was fixed when
 * the UI JVM started.
 *
 * <p>
 * Details:
 * <ul>
 * <li>the jars are the files of the folder whose name ends in {@code .jar} or
 * {@code .JAR}, not recursively, as the wildcard of the legacy class path,
 * here in the order of their names (the wildcard order is unspecified), and
 * the jars their {@code Class-Path} manifest attributes name, which the
 * class path of the JVM also follows;</li>
 * <li>the ImageIO service providers the jars declare are registered with the
 * registry of ImageIO ({@link AwtImageIoPlugins}), which the class path of
 * the JVM did when ImageIO first started;</li>
 * <li>each fragment has a new symbolic name: Equinox attaches no fragment to
 * a host that already has one with the same name, and a fragment of a
 * previous run (persisted when the process did not end normally) stays
 * attached, with entries that no longer resolve, until the next start. Those
 * stale fragments are uninstalled when the new one is installed, and the one
 * of this process is uninstalled on exit ({@link #detach()});</li>
 * <li>the fragment is a jar of this process, written to the engine
 * temporary folder of this JVM (deleted when the process ends,
 * {@link EngineTempFolder}) and installed by reference (review of the wave 3
 * integration): from a stream, Equinox would copy it into the configuration
 * area every process of the installation shares, under a bundle id each
 * process takes from its own copy of the framework state, and two UIs of one
 * installation that attach before the state is saved would move their copies
 * to the same file, the second failing while the first holds it open (on
 * Windows). A fragment whose jar is gone is dropped by Equinox at the next
 * start;</li>
 * <li>the Python class enquirer of the engine ({@code JEPClassFinder}) lists
 * the packages of the jars of {@code java.class.path} when the configuration
 * of the first case loads, before the folder is known: the packages of the
 * plugins cannot be listed in time for the Python scripts (divergence DV-73
 * of the parity inventory; no shipped script imports them).</li>
 * </ul>
 *
 * <p>
 * Outside OSGi (the headless parity harness) there is no wrapper bundle and
 * nothing is attached: the plugins of that JVM are the ones of its class
 * path.
 *
 * <p>
 * The same mechanism adds the other jar the {@link PluginConfig} names, the
 * Sleuthkit jar of {@code tskJarPath} outside Windows, to the class space of
 * the Sleuthkit datamodel ({@link SleuthkitNativeLibrary}, task T239): each
 * use has its own kind of fragment ({@link FragmentKind}), whose stale
 * fragments only its own next attach removes, and {@link #detach()}
 * uninstalls the fragments of both on exit.
 */
public final class EnginePlugins {

    private static final Logger LOGGER = LoggerFactory.getLogger(EnginePlugins.class);

    /**
     * Prefix of the symbolic names of the generated fragments; a unique
     * suffix follows ({@code .r<time>n<sequence>}).
     */
    public static final String FRAGMENT_NAME_PREFIX = "iped.rcp.engineplugins"; //$NON-NLS-1$

    /** Prefix of the install locations of the fragments of the stream installs of earlier builds. */
    static final String LOCATION_PREFIX = "iped-rcp-engine-plugins:"; //$NON-NLS-1$

    /** Prefix of the install locations of the fragments installed by reference. */
    static final String REFERENCE_PREFIX = "reference:"; //$NON-NLS-1$

    /** Prefix of the names of the jars of the fragments. */
    static final String JAR_PREFIX = "iped-rcp-engine-plugins-"; //$NON-NLS-1$

    /**
     * Prefix of the system properties that hold the absolute paths of the
     * jars, which the {@code external:$property$} entries of the class path
     * of a fragment name (the product starts Equinox with
     * {@code osgi.framework.useSystemProperties}, the default of its
     * launcher).
     */
    public static final String PATH_PROPERTY_PREFIX = "iped.rcp.enginePlugin."; //$NON-NLS-1$

    private static final String EXTERNAL = "external:"; //$NON-NLS-1$

    /**
     * What tells the generated fragments of one use apart (task T239): the
     * prefixes of their symbolic names, of the names of their jars and of the
     * system properties that hold the paths of their class path entries, and
     * their bundle name. The next attach of a kind removes the stale fragments
     * of that kind only.
     *
     * @param namePrefix           prefix of the symbolic names; a unique
     *                             suffix follows ({@code .r<time>n<sequence>})
     * @param jarPrefix            prefix of the names of the jars of the
     *                             fragments
     * @param propertyPrefix       prefix of the system properties of the
     *                             {@code external:} class path entries
     * @param bundleName           the {@code Bundle-Name} of the fragments
     * @param streamLocationPrefix prefix of the install locations of the
     *                             fragments that earlier builds installed from
     *                             a stream, or null when there were none
     */
    record FragmentKind(String namePrefix, String jarPrefix, String propertyPrefix, String bundleName,
            String streamLocationPrefix) {
    }

    /** The fragments of the jars of the engine plugin folder. */
    static final FragmentKind PLUGIN_FRAGMENTS = new FragmentKind(FRAGMENT_NAME_PREFIX, JAR_PREFIX,
            PATH_PROPERTY_PREFIX, "IPED engine plugins", LOCATION_PREFIX); //$NON-NLS-1$

    private static final AtomicLong SEQUENCE = new AtomicLong();

    private static final Object LOCK = new Object();

    /** Whether the configured folder was already looked at in this process. */
    private static boolean attempted;

    /**
     * The fragments attached in this process for the case session (the engine
     * plugins, the Sleuthkit jar of task T239), until {@link #detach()}.
     * Guarded by {@link #LOCK}.
     */
    private static final List<Bundle> FRAGMENTS = new ArrayList<>();

    private EnginePlugins() {
    }

    /**
     * Adds the jars of the configured plugin folder to the class space of the
     * engine, once per process. Called by the case session after the engine
     * configuration is loaded and before Tika creates the parsers, which look
     * for the plugins when they are created. The engine configuration of a
     * process is the one of its first case, so is its plugin folder. A
     * failure is logged and the parsers degrade as without the plugins.
     */
    static void attachConfiguredFolder() {
        synchronized (LOCK) {
            if (attempted) {
                return;
            }
            Bundle self = FrameworkUtil.getBundle(EnginePlugins.class);
            Bundle host = FrameworkUtil.getBundle(PluginConfig.class);
            BundleContext context = self != null ? self.getBundleContext() : null;
            if (context == null || host == null) {
                LOGGER.debug("Not running in OSGi: the engine plugins are the ones of the class path");
                attempted = true;
                return;
            }
            Path folder = configuredFolder();
            if (folder == null) {
                // the configuration of the case is not loaded: try again with the next case
                return;
            }
            attempted = true;
            List<Path> jars;
            try {
                jars = pluginJars(folder);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not list the engine plugin folder {}; the parsers that need a plugin work as"
                        + " without it", folder, e);
                return;
            }
            if (jars.isEmpty()) {
                LOGGER.debug("No engine plugin in {}", folder);
                return;
            }
            try {
                FRAGMENTS.add(attach(context, host, jars));
                LOGGER.info("Engine plugins of {} added to the class space of the engine: {}", folder,
                        fileNames(jars));
            } catch (BundleException | IOException | RuntimeException e) {
                LOGGER.warn("Could not add the engine plugins of {} to the class space of the engine; the parsers"
                        + " that need them work as without them", folder, e);
            }
        }
    }

    /**
     * Uninstalls the fragments this process attached for the case session (the
     * one of the engine plugins and, outside Windows, the one of the Sleuthkit
     * jar of task T239), so the configuration area of the product does not keep
     * them for the next start (called when the UI exits). Their classes and
     * resources stay usable until the process ends: the class loaders of their
     * hosts are not refreshed.
     */
    public static void detach() {
        synchronized (LOCK) {
            for (Bundle fragment : FRAGMENTS) {
                try {
                    fragment.uninstall();
                    LOGGER.debug("Fragment {} uninstalled", fragment.getSymbolicName());
                } catch (BundleException | IllegalStateException e) {
                    LOGGER.debug("Could not uninstall the fragment {}", fragment.getSymbolicName(), e);
                }
            }
            FRAGMENTS.clear();
        }
    }

    /**
     * Keeps a fragment the case session attached through
     * {@link #attachFragment}, so {@link #detach()} uninstalls it on exit
     * (task T239).
     *
     * @param fragment the fragment, attached
     */
    static void keepUntilExit(Bundle fragment) {
        synchronized (LOCK) {
            FRAGMENTS.add(fragment);
        }
    }

    /**
     * The plugin folder of the loaded engine configuration.
     *
     * @return the folder, or null when no configuration is loaded
     */
    private static Path configuredFolder() {
        ConfigurationManager configuration = ConfigurationManager.get();
        PluginConfig config = configuration != null ? configuration.findObject(PluginConfig.class) : null;
        if (config == null) {
            return null;
        }
        try {
            File folder = config.getPluginFolder();
            return folder != null ? folder.toPath() : null;
        } catch (RuntimeException e) {
            // no pluginFolder in LocalConfig.txt, or a folder the file system cannot resolve
            LOGGER.warn("Could not resolve the engine plugin folder; the parsers that need a plugin work as"
                    + " without it", e);
            return null;
        }
    }

    /**
     * The jars of a plugin folder, as the wildcard of the legacy class path
     * takes them: the files whose name ends in {@code .jar} or {@code .JAR},
     * not recursively (here sorted by name), each followed by the jars its
     * {@code Class-Path} manifest attribute names that exist (relative to the
     * folder of the jar, recursively, each jar once).
     *
     * @return the jars, empty when the folder does not exist
     */
    public static List<Path> pluginJars(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        List<Path> listed = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if ((name.endsWith(".jar") || name.endsWith(".JAR")) && Files.isRegularFile(entry)) { //$NON-NLS-1$ //$NON-NLS-2$
                    listed.add(entry.toAbsolutePath().normalize());
                }
            }
        }
        listed.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        Set<Path> jars = new LinkedHashSet<>();
        for (Path jar : listed) {
            addWithClassPath(jar, jars);
        }
        return List.copyOf(jars);
    }

    /** Adds {@code jar} and, depth first, the jars of its {@code Class-Path} attribute. */
    private static void addWithClassPath(Path jar, Set<Path> jars) {
        Deque<Path> pending = new ArrayDeque<>();
        pending.push(jar);
        while (!pending.isEmpty()) {
            Path next = pending.pop();
            if (!jars.add(next)) {
                continue;
            }
            List<Path> referenced = classPathOf(next);
            for (int i = referenced.size() - 1; i >= 0; i--) {
                pending.push(referenced.get(i));
            }
        }
    }

    /**
     * The existing files the {@code Class-Path} manifest attribute of a jar
     * names: relative URLs resolved against the folder of the jar, or
     * {@code file:} URLs.
     */
    static List<Path> classPathOf(Path jar) {
        String classPath;
        try (JarFile file = new JarFile(jar.toFile())) {
            Manifest manifest = file.getManifest();
            classPath = manifest != null ? manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH) : null;
        } catch (IOException | RuntimeException e) {
            // not a jar the class path could open either: it is still listed, as the JVM listed it
            LOGGER.debug("Could not read the manifest of the engine plugin {}", jar, e);
            return List.of();
        }
        if (classPath == null || classPath.isBlank()) {
            return List.of();
        }
        List<Path> referenced = new ArrayList<>();
        URI base = jar.getParent().toUri();
        for (String entry : classPath.trim().split("\\s+")) { //$NON-NLS-1$
            try {
                URI uri = base.resolve(entry);
                if (!"file".equalsIgnoreCase(uri.getScheme())) { //$NON-NLS-1$
                    continue;
                }
                Path path = Path.of(uri).toAbsolutePath().normalize();
                if (Files.isRegularFile(path)) {
                    referenced.add(path);
                }
            } catch (IllegalArgumentException | SecurityException e) {
                // a URI the file system cannot map, an invalid path (InvalidPathException)
                LOGGER.debug("Ignoring the Class-Path entry {} of the engine plugin {}", entry, jar, e);
            }
        }
        return referenced;
    }

    /**
     * {@link #attach(BundleContext, Bundle, List, Path)} with the jar of the
     * fragment in the engine temporary folder of this JVM, or else in the
     * temporary folder of the JVM.
     */
    public static Bundle attach(BundleContext context, Bundle host, List<Path> jars)
            throws BundleException, IOException {
        return attach(context, host, jars, fragmentFolder());
    }

    /**
     * The folder of the jars of the fragments of this process: the engine
     * temporary folder of this JVM, deleted when the process ends, or else the
     * temporary folder of the JVM.
     */
    static Path fragmentFolder() {
        return EngineTempFolder.ofThisJvm().orElse(Path.of(System.getProperty("java.io.tmpdir"))); //$NON-NLS-1$
    }

    /**
     * Adds jars to the class path of the class loader of {@code host} with a
     * generated fragment, and registers the ImageIO service providers they
     * declare. Stale fragments of a previous run are uninstalled first.
     *
     * @param context    context used to install the fragment
     * @param host       the engine wrapper bundle, resolved
     * @param jars       the jars (absolute paths), not empty
     * @param jarFolder  the folder of the jar of the fragment, which the
     *                   framework reads in place: it must last as long as the
     *                   process
     * @return the fragment, attached to {@code host}
     * @throws BundleException when the fragment could not be installed or was
     *                         not attached (it is uninstalled again)
     */
    public static Bundle attach(BundleContext context, Bundle host, List<Path> jars, Path jarFolder)
            throws BundleException, IOException {
        Bundle installed = attachFragment(PLUGIN_FRAGMENTS, context, host, jars, jarFolder);

        BundleWiring hostWiring = host.adapt(BundleWiring.class);
        ClassLoader loader = hostWiring != null ? hostWiring.getClassLoader() : null;
        if (loader != null) {
            int providers = AwtImageIoPlugins.register(loader, jars);
            if (providers > 0) {
                LOGGER.debug("{} ImageIO service providers of the engine plugins registered", providers);
            }
        }
        return installed;
    }

    /**
     * Adds jars to the class path of the class loader of {@code host} with a
     * generated fragment of {@code kind}: a jar with only a manifest, whose
     * class path is the {@code external:} entries of the jars, installed by
     * reference and attached to the resolved host without refreshing it. The
     * stale fragments of the kind are uninstalled first.
     *
     * @param kind      the kind of the fragment
     * @param context   context used to install the fragment
     * @param host      the host bundle, resolved
     * @param jars      the jars (absolute paths), not empty
     * @param jarFolder the folder of the jar of the fragment, which the
     *                  framework reads in place: it must last as long as the
     *                  process
     * @return the fragment, attached to {@code host}
     * @throws BundleException when the fragment could not be installed or was
     *                         not attached (it is uninstalled again)
     */
    static Bundle attachFragment(FragmentKind kind, BundleContext context, Bundle host, List<Path> jars,
            Path jarFolder) throws BundleException, IOException {
        if (jars.isEmpty()) {
            throw new IllegalArgumentException("No jar to attach");
        }
        uninstallStale(kind, context);

        String suffix = "r" + System.currentTimeMillis() + "n" + SEQUENCE.incrementAndGet(); //$NON-NLS-1$ //$NON-NLS-2$
        String name = kind.namePrefix() + '.' + suffix;
        List<String> properties = new ArrayList<>();
        for (int i = 0; i < jars.size(); i++) {
            String property = kind.propertyPrefix() + suffix + '.' + i;
            System.setProperty(property, jars.get(i).toAbsolutePath().toString());
            properties.add(property);
        }
        Path jarFile = writeFragmentJar(jarFolder, kind.jarPrefix() + suffix, name, kind.bundleName(), host,
                properties);
        Bundle installed;
        try {
            // by reference: the framework reads the jar in place, and copies
            // nothing into the configuration area of the installation
            installed = context.installBundle(REFERENCE_PREFIX + jarFile.toFile().toURI());
        } catch (BundleException | RuntimeException e) {
            Files.deleteIfExists(jarFile);
            throw e;
        }
        try {
            FrameworkWiring framework = context.getBundle(Constants.SYSTEM_BUNDLE_ID).adapt(FrameworkWiring.class);
            framework.resolveBundles(List.of(installed));
            if (!isAttached(installed, host)) {
                throw new BundleException("The fragment " + name + " was not attached to " + host.getSymbolicName()
                        + " (state " + installed.getState() + ")", BundleException.RESOLVE_ERROR);
            }
        } catch (BundleException | RuntimeException e) {
            uninstallQuietly(installed);
            throw e;
        }
        LOGGER.debug("Fragment {} attached to {}: {}", name, host.getSymbolicName(), jars);
        return installed;
    }

    /**
     * Whether {@code fragment} is one of the fragments attached to the
     * current wiring of {@code host}.
     */
    static boolean isAttached(Bundle fragment, Bundle host) {
        BundleWiring hostWiring = host.adapt(BundleWiring.class);
        if (hostWiring == null) {
            return false;
        }
        for (BundleWire wire : hostWiring.getProvidedWires(BundleRevision.HOST_NAMESPACE)) {
            if (fragment.equals(wire.getRequirer().getBundle())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Uninstalls the generated engine plugin fragments the framework still
     * has: those of a previous run that did not end normally (persisted with
     * the configuration area), or of an earlier attach in this process.
     *
     * @return how many were uninstalled
     */
    static int uninstallStale(BundleContext context) {
        return uninstallStale(PLUGIN_FRAGMENTS, context);
    }

    /**
     * Uninstalls the generated fragments of {@code kind} the framework still
     * has: those of a previous run that did not end normally (persisted with
     * the configuration area), or of an earlier attach in this process.
     *
     * @return how many were uninstalled
     */
    static int uninstallStale(FragmentKind kind, BundleContext context) {
        int uninstalled = 0;
        for (Bundle bundle : context.getBundles()) {
            if (isFragmentOf(kind, bundle)) {
                if (uninstallQuietly(bundle)) {
                    uninstalled++;
                }
            }
        }
        if (uninstalled > 0) {
            LOGGER.info("Removed {} fragment(s) of the {} left by a previous run", uninstalled, kind.bundleName());
        }
        return uninstalled;
    }

    /**
     * Whether {@code bundle} is an engine plugin fragment generated here:
     * installed by reference from a jar named as these jars are, or from a
     * stream with the location of the earlier builds.
     */
    static boolean isEnginePluginFragment(Bundle bundle) {
        return isFragmentOf(PLUGIN_FRAGMENTS, bundle);
    }

    /**
     * Whether {@code bundle} is a fragment of {@code kind} generated here:
     * installed by reference from a jar named as the jars of the kind are, or
     * from a stream with the location of the earlier builds of the kind.
     */
    static boolean isFragmentOf(FragmentKind kind, Bundle bundle) {
        String name = bundle.getSymbolicName();
        String location = bundle.getLocation();
        if (name == null || location == null || !name.startsWith(kind.namePrefix() + '.')) {
            return false;
        }
        if (kind.streamLocationPrefix() != null && location.startsWith(kind.streamLocationPrefix())) {
            return true;
        }
        if (!location.startsWith(REFERENCE_PREFIX)) {
            return false;
        }
        int slash = Math.max(location.lastIndexOf('/'), location.lastIndexOf('\\'));
        return location.startsWith(kind.jarPrefix(), slash + 1);
    }

    /**
     * Writes the jar of a fragment ({@link #fragmentJar}) to a new file of
     * {@code folder} whose name starts with {@code namePrefix}.
     */
    private static Path writeFragmentJar(Path folder, String namePrefix, String symbolicName, String bundleName,
            Bundle host, List<String> pathProperties) throws IOException {
        Files.createDirectories(folder);
        Path jarFile = Files.createTempFile(folder, namePrefix + '-', ".jar"); //$NON-NLS-1$
        try (OutputStream out = Files.newOutputStream(jarFile)) {
            out.write(fragmentJar(symbolicName, bundleName, host, pathProperties));
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(jarFile);
            throw e;
        }
        return jarFile;
    }

    private static boolean uninstallQuietly(Bundle bundle) {
        try {
            bundle.uninstall();
            return true;
        } catch (BundleException | IllegalStateException e) {
            LOGGER.debug("Could not uninstall the engine plugin fragment {}", bundle.getSymbolicName(), e);
            return false;
        }
    }

    /**
     * The content of an engine plugin fragment of {@code host} whose class
     * path is the {@code external:} entries of the system properties
     * {@code pathProperties} ({@link #fragmentJar(String, String, Bundle, List)}).
     */
    static byte[] fragmentJar(String symbolicName, Bundle host, List<String> pathProperties) throws IOException {
        return fragmentJar(symbolicName, PLUGIN_FRAGMENTS.bundleName(), host, pathProperties);
    }

    /**
     * The content of a fragment of {@code host} whose class path is the
     * {@code external:} entries of the system properties
     * {@code pathProperties}: a jar with only a manifest, without the headers
     * that would give it a payload (imports, exports, requirements), which
     * would keep Equinox from attaching it to the resolved host.
     */
    static byte[] fragmentJar(String symbolicName, String bundleName, Bundle host, List<String> pathProperties)
            throws IOException {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0"); //$NON-NLS-1$
        main.putValue(Constants.BUNDLE_MANIFESTVERSION, "2"); //$NON-NLS-1$
        main.putValue(Constants.BUNDLE_SYMBOLICNAME, symbolicName);
        main.putValue(Constants.BUNDLE_VERSION, "1.0.0"); //$NON-NLS-1$
        main.putValue(Constants.BUNDLE_NAME, bundleName);
        main.putValue(Constants.FRAGMENT_HOST, host.getSymbolicName() + ";" + Constants.BUNDLE_VERSION_ATTRIBUTE //$NON-NLS-1$
                + "=\"[" + host.getVersion() + "," + host.getVersion() + "]\""); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        main.putValue(Constants.BUNDLE_CLASSPATH, classPathHeader(pathProperties));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(bytes, manifest)) {
            // only the manifest
            jar.finish();
        }
        return bytes.toByteArray();
    }

    /** {@code external:$p1$,external:$p2$,...} */
    static String classPathHeader(List<String> pathProperties) {
        StringJoiner header = new StringJoiner(","); //$NON-NLS-1$
        for (String property : pathProperties) {
            header.add(EXTERNAL + '$' + property + '$');
        }
        return header.toString();
    }

    private static String fileNames(List<Path> jars) {
        StringJoiner names = new StringJoiner(", "); //$NON-NLS-1$
        for (Path jar : jars) {
            names.add(jar.getFileName().toString());
        }
        return names.toString();
    }
}
