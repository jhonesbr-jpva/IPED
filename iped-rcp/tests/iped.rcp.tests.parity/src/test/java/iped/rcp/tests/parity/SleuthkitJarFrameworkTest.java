package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.eclipse.osgi.launch.EquinoxFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleException;
import org.osgi.framework.Constants;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.wiring.BundleRevision;
import org.osgi.framework.wiring.BundleWire;
import org.osgi.framework.wiring.BundleWiring;
import org.osgi.framework.wiring.FrameworkWiring;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.SleuthkitNativeLibrary;

/**
 * Task T239 (inventory CI-13): outside Windows the native library of the
 * Sleuthkit comes from the jar of {@code tskJarPath}, which the case session
 * adds to the class space of the Sleuthkit datamodel through a generated
 * fragment ({@link SleuthkitNativeLibrary#attach}), as the legacy
 * {@code Bootstrap} appends it to the class path of the JVM of the Swing UI.
 *
 * <p>
 * A child JVM starts the Equinox of the product (configured as the product
 * launcher starts it) and installs the {@code iped.rcp.sleuthkit} bundle of
 * this reactor in the shape the product ships it, the folder
 * {@code plugins/iped.rcp.sleuthkit_<version>/} of the materialized product,
 * whose embedded jar holds only the library of Windows. A jar standing for the
 * one of {@code tskJarPath} holds a library of Linux
 * ({@code NATIVELIBS/amd64/linux/libtsk_jni.so}, not a real one) and a
 * {@code SleuthkitJNI} class that is not one. Before: {@code SleuthkitJNI}
 * does not see the library, as {@code LibraryUtils} looks for it
 * ({@code SleuthkitJNI.class.getResource}). After: the fragment is installed
 * by reference and attached to the resolved bundle, without refreshing it
 * (same class loader); {@code SleuthkitJNI} sees the library of the jar, with
 * its bytes; the classes of the bundle still come first. Then the framework
 * stops without detaching, as a UI that did not end normally, and starts again
 * over the same configuration with the path properties gone: the stale
 * fragment is attached again with an entry that resolves to nothing, and the
 * next attach removes it and works. Nothing of this needs the library to be
 * real, so it runs on every system.
 *
 * <p>
 * Outside Windows, with the Sleuthkit jar of {@code tskJarPath} of the case
 * copy ({@link TskJarOfCase}, when the class path of this harness has no
 * library of this system), another framework adds that jar and calls
 * {@code SleuthkitJNI.getVersion()}: the library is loaded by
 * {@code LibraryUtils} in the class loader of the bundle and answers with the
 * version of the IPED patch, without the "Library not found in jar" line of
 * {@code LibraryUtils}.
 *
 * <p>
 * The opt-in comparison of the two mechanisms of task T239
 * ({@code -Diped.rcp.test.t239.mechanisms=true}, outside Windows with that
 * jar) runs mechanism (a), the fragment of the product, and mechanism (b), a
 * class of the class loader of the bundle (here a fragment carrying
 * {@link Loader}) that extracts the library of the jar and loads it with
 * {@code System.load}, each in its own child JVM.
 *
 * <p>
 * The bundle comes from the product the reactor materializes
 * ({@link MaterializedProduct}); without it (a run outside the reactor build)
 * the test is skipped.
 */
class SleuthkitJarFrameworkTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(SleuthkitJarFrameworkTest.class);

    private static final String LINE = "T239-";
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);

    /** A library of Linux in the jar standing for the one of {@code tskJarPath}. */
    static final String LINUX_LIBRARY = "NATIVELIBS/amd64/linux/libtsk_jni.so";
    static final String FAKE_LIBRARY = "T239 not a real library";
    static final String JNI_ENTRY = "org/sleuthkit/datamodel/SleuthkitJNI.class";
    static final String FAKE_CLASS = "T239 not a class";

    /** What {@code LibraryUtils} prints when the class space has no library of the system. */
    static final String NOT_FOUND = "Library not found in jar";

    /** The opt-in property of the comparison of the two mechanisms. */
    static final String MECHANISMS_PROPERTY = "iped.rcp.test.t239.mechanisms";

    @TempDir
    Path work;

    @Test
    void theJarOfTskJarPathJoinsTheClassSpaceOfTheDatamodel() throws Exception {
        Path sleuthkit = sleuthkitBundle();
        Path tskJar = fakeTskJar(work.resolve("sleuthkit-linux.jar"));
        Optional<Path> realJar = TskJarOfCase.jar();

        List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, "fake", sleuthkit.toString(), tskJar.toString(),
                work.resolve("configuration").toString(), work.resolve("tsk-tmp").toString());
        Map<String, String> values = values(lines);
        String output = String.join("\n", lines);

        assertEquals("RESOLVED", values.get("HOST"), output);
        assertEquals("null", values.get("BEFORE"), "the embedded jar has no library of Linux");
        assertTrue(values.get("FRAGMENT").startsWith("RESOLVED iped.rcp.sleuthkitjar."), output);
        assertTrue(values.get("LOCATION").startsWith("reference:file:"), "installed by reference: "
                + values.get("LOCATION"));
        assertEquals("true", values.get("ATTACHED"), "attached to the resolved bundle");
        assertEquals("true", values.get("SAME-LOADER"), "the bundle was not refreshed");
        assertEquals(FAKE_LIBRARY, values.get("AFTER"), "SleuthkitJNI sees the library of the jar");
        assertEquals("true", values.get("CLASS-FROM-BUNDLE"), "the classes of the bundle still come first");
        assertEquals("true", values.get("JNI-LOADER"), "SleuthkitJNI is defined by the class loader of the bundle");

        assertTrue(values.get("RESTART-STALE").startsWith("1 RESOLVED true"),
                "the fragment of the process that did not end is back: " + values.get("RESTART-STALE"));
        assertEquals("null", values.get("RESTART-BEFORE"), "its entry resolves to nothing");
        assertEquals("UNINSTALLED", values.get("RESTART-STALE-AFTER"), "removed by the next attach");
        assertEquals(FAKE_LIBRARY, values.get("RESTART-AFTER"));
        assertEquals("UNINSTALLED 0", values.get("RESTART-DETACHED"), "uninstalled on exit, none left");
        LOGGER.info("T239 fragment of the Sleuthkit jar attached in {} ms, then {} ms after a restart",
                values.get("ATTACH-MS"), values.get("RESTART-ATTACH-MS"));

        if (realJar.isEmpty()) {
            LOGGER.info("T239: no Sleuthkit jar of tskJarPath with a library of this system ({}), real library leg"
                    + " skipped", System.getProperty("os.name"));
            return;
        }
        List<String> real = ChildJvm.run(Child.class, CHILD_TIMEOUT, "a", sleuthkit.toString(),
                realJar.get().toString(), work.resolve("configuration-a").toString(),
                work.resolve("tsk-tmp-a").toString());
        Map<String, String> realValues = values(real);
        String realOutput = String.join("\n", real);
        assertEquals("null", realValues.get("BEFORE"), realOutput);
        assertTrue(realValues.get("VERSION").contains("-iped-patch"), "the library answers: " + realOutput);
        assertEquals("0", realValues.get("NOT-FOUND-LINES"), "LibraryUtils found the library: " + realOutput);
        LOGGER.info("T239 real library of {}: version {}", realJar.get(), realValues.get("VERSION"));
    }

    /**
     * The opt-in comparison of the two mechanisms of task T239, on the real
     * library of the jar of {@code tskJarPath} of the case copy: (a) the
     * fragment of the product and (b) a class of the class loader of the
     * bundle that extracts the library and loads it with {@code System.load}.
     * Both load the library and get the version; (b) leaves the two lines
     * {@code LibraryUtils} prints when it does not find the library in the
     * class space.
     */
    @Test
    void bothMechanismsLoadTheRealLibrary() throws Exception {
        assumeTrue(Boolean.getBoolean(MECHANISMS_PROPERTY), "opt-in: -D" + MECHANISMS_PROPERTY + "=true");
        Optional<Path> realJar = TskJarOfCase.jar();
        assumeTrue(realJar.isPresent(), "no Sleuthkit jar of tskJarPath with a library of this system");
        Path sleuthkit = sleuthkitBundle();
        Map<String, Map<String, String>> results = new LinkedHashMap<>();
        for (String mechanism : List.of("a", "b")) {
            List<String> lines = ChildJvm.run(Child.class, CHILD_TIMEOUT, mechanism, sleuthkit.toString(),
                    realJar.get().toString(), work.resolve("configuration-" + mechanism).toString(),
                    work.resolve("tsk-tmp-" + mechanism).toString());
            Map<String, String> values = values(lines);
            results.put(mechanism, values);
            String output = String.join("\n", lines);
            assertEquals("null", values.get("BEFORE"), output);
            assertTrue(values.get("VERSION").contains("-iped-patch"), mechanism + ": " + output);
            LOGGER.info("T239 mechanism ({}): version {}, {} ms, LibraryUtils 'not found' lines: {}, {}", mechanism,
                    values.get("VERSION"), values.get("LOAD-MS"), values.get("NOT-FOUND-LINES"),
                    values.get("LOADED-FROM"));
        }
        assertEquals("0", results.get("a").get("NOT-FOUND-LINES"), "(a): LibraryUtils finds the library");
        assertFalse(results.get("b").get("NOT-FOUND-LINES").equals("0"),
                "(b): LibraryUtils does not find it in the class space and says so");
    }

    private static Path sleuthkitBundle() throws IOException {
        Path productPlugins = MaterializedProduct.currentPluginFolder();
        Path sleuthkit = productPlugins == null ? null : MaterializedProduct.bundle(productPlugins, "iped.rcp.sleuthkit");
        assumeTrue(sleuthkit != null, "the materialized product of the reactor build is not set, skipping");
        assertTrue(Files.isDirectory(sleuthkit), "the bundle is a folder in the product (T204): " + sleuthkit);
        return sleuthkit;
    }

    /** A jar standing for the one of {@code tskJarPath}: a library of Linux and a class that is not one. */
    static Path fakeTskJar(Path path) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        try (OutputStream out = Files.newOutputStream(path); JarOutputStream jar = new JarOutputStream(out, manifest)) {
            for (String[] entry : List.of(new String[] { LINUX_LIBRARY, FAKE_LIBRARY },
                    new String[] { JNI_ENTRY, FAKE_CLASS })) {
                jar.putNextEntry(new JarEntry(entry[0]));
                jar.write(entry[1].getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return path;
    }

    /** The {@code T239-<KEY> <value>} lines of the child. */
    private static Map<String, String> values(List<String> lines) {
        Map<String, String> values = new LinkedHashMap<>();
        int notFound = 0;
        for (String line : lines) {
            if (line.contains(NOT_FOUND)) {
                notFound++;
            }
            if (line.startsWith(LINE)) {
                int space = line.indexOf(' ');
                String key = line.substring(LINE.length(), space < 0 ? line.length() : space);
                values.put(key, space < 0 ? "" : line.substring(space + 1));
            }
        }
        if (values.containsKey("FAILED")) {
            throw new AssertionError("the child failed: " + values.get("FAILED") + "\n" + String.join("\n", lines));
        }
        values.put("NOT-FOUND-LINES", String.valueOf(notFound));
        return values;
    }

    /**
     * Mechanism (b) of task T239: a class defined by the class loader of the
     * bundle of the datamodel (here through a fragment that carries it) loads
     * the library, so it belongs to that class loader. Only JDK classes.
     */
    public static final class Loader {

        private Loader() {
        }

        public static void load(String library) {
            System.load(library);
        }
    }

    /**
     * Entry point of the child JVM: the mode ({@code fake}, {@code a} or
     * {@code b}), the location of the bundle (the folder of the product), the
     * jar, the configuration (framework storage) folder and the folder where
     * {@code LibraryUtils} extracts the library ({@code tsk.tmpdir}).
     */
    static final class Child {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                Path tskTmp = Files.createDirectories(Path.of(args[4]));
                System.setProperty("tsk.tmpdir", tskTmp.toString());
                if (args[0].equals("fake")) {
                    fake(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), out);
                } else {
                    real(args[0], Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), tskTmp, out);
                }
            } catch (Throwable e) {
                LoggerFactory.getLogger(Child.class).error("T239 framework child failed", e);
                out.println(LINE + "FAILED " + e);
                status = 1;
            }
            System.exit(status);
        }

        private static void fake(Path location, Path tskJar, Path storage, PrintStream out) throws Exception {
            Path fragmentJars = storage.resolveSibling("fragments");
            Framework framework = start(storage);
            try {
                BundleContext context = framework.getBundleContext();
                Bundle host = context.installBundle("reference:" + location.toUri());
                resolve(context, host);
                out.println(LINE + "HOST " + state(host));
                ClassLoader loader = host.adapt(BundleWiring.class).getClassLoader();
                Class<?> jni = Class.forName(SleuthkitNativeLibrary.JNI_CLASS, false, loader);
                out.println(LINE + "BEFORE " + content(jni.getResource('/' + LINUX_LIBRARY)));

                long start = System.nanoTime();
                Bundle fragment = SleuthkitNativeLibrary.attach(context, host, tskJar, fragmentJars);
                out.println(LINE + "ATTACH-MS " + (System.nanoTime() - start) / 1_000_000);
                out.println(LINE + "FRAGMENT " + state(fragment) + " " + fragment.getSymbolicName());
                out.println(LINE + "LOCATION " + fragment.getLocation());
                out.println(LINE + "ATTACHED " + attached(host, fragment));
                out.println(LINE + "SAME-LOADER " + (host.adapt(BundleWiring.class).getClassLoader() == loader));
                out.println(LINE + "AFTER " + content(jni.getResource('/' + LINUX_LIBRARY)));
                out.println(LINE + "CLASS-FROM-BUNDLE " + !FAKE_CLASS.equals(content(jni.getResource('/' + JNI_ENTRY))));
                out.println(LINE + "JNI-LOADER " + (jni.getClassLoader() == loader));
            } finally {
                // without uninstalling the fragment: a UI that did not end normally
                stop(framework);
            }

            // the next process over the same configuration: the path properties of this one are gone
            for (String name : System.getProperties().stringPropertyNames()) {
                if (name.startsWith("iped.rcp.sleuthkitJar.")) {
                    System.clearProperty(name);
                }
            }
            Framework again = start(storage);
            try {
                BundleContext context = again.getBundleContext();
                Bundle host = bundle(context, "iped.rcp.sleuthkit");
                resolve(context, host);
                List<Bundle> stale = fragments(context);
                out.println(LINE + "RESTART-STALE " + stale.size()
                        + (stale.isEmpty() ? "" : " " + state(stale.get(0)) + " " + attached(host, stale.get(0))));
                Class<?> jni = Class.forName(SleuthkitNativeLibrary.JNI_CLASS, false,
                        host.adapt(BundleWiring.class).getClassLoader());
                out.println(LINE + "RESTART-BEFORE " + content(jni.getResource('/' + LINUX_LIBRARY)));
                long start = System.nanoTime();
                Bundle fragment = SleuthkitNativeLibrary.attach(context, host, tskJar, fragmentJars);
                out.println(LINE + "RESTART-ATTACH-MS " + (System.nanoTime() - start) / 1_000_000);
                out.println(LINE + "RESTART-STALE-AFTER " + (stale.isEmpty() ? "" : state(stale.get(0))));
                out.println(LINE + "RESTART-AFTER " + content(jni.getResource('/' + LINUX_LIBRARY)));
                // EnginePlugins.detach when the UI exits
                fragment.uninstall();
                out.println(LINE + "RESTART-DETACHED " + state(fragment) + " " + fragments(context).size());
            } finally {
                stop(again);
            }
        }

        /**
         * Mechanism {@code a} (the fragment of the product) or {@code b} (a
         * class of the class loader of the bundle that loads the library it
         * extracted) with the real jar, then {@code SleuthkitJNI.getVersion()}.
         */
        private static void real(String mechanism, Path location, Path tskJar, Path storage, Path tskTmp,
                PrintStream out) throws Exception {
            Path fragmentJars = storage.resolveSibling("fragments-" + mechanism);
            Framework framework = start(storage);
            try {
                BundleContext context = framework.getBundleContext();
                Bundle host = context.installBundle("reference:" + location.toUri());
                resolve(context, host);
                ClassLoader loader = host.adapt(BundleWiring.class).getClassLoader();
                Class<?> jni = Class.forName(SleuthkitNativeLibrary.JNI_CLASS, false, loader);
                String platform = SleuthkitNativeLibrary.platform(System.getProperty("os.name"),
                        System.getProperty("os.arch"));
                String entry = SleuthkitNativeLibrary.libraryEntry(tskJar, platform).orElseThrow();
                out.println(LINE + "BEFORE " + (jni.getResource('/' + entry) == null ? "null" : "visible"));
                long start = System.nanoTime();
                if (mechanism.equals("a")) {
                    SleuthkitNativeLibrary.attach(context, host, tskJar, fragmentJars);
                    out.println(LINE + "LOADED-FROM the class space of the bundle, by LibraryUtils");
                } else {
                    Bundle fragment = context.installBundle("reference:"
                            + loaderFragment(fragmentJars, host).toUri());
                    resolve(context, fragment);
                    Path library = tskTmp.resolve("t239-b-" + entry.substring(entry.lastIndexOf('/') + 1));
                    try (JarFile file = new JarFile(tskJar.toFile(), false);
                            InputStream in = file.getInputStream(file.getJarEntry(entry))) {
                        Files.copy(in, library);
                    }
                    Class<?> loaderClass = Class.forName(Loader.class.getName(), true, loader);
                    out.println(LINE + "B-LOADER-IN-BUNDLE " + (loaderClass.getClassLoader() == loader));
                    loaderClass.getMethod("load", String.class).invoke(null, library.toString());
                    out.println(LINE + "LOADED-FROM " + library.getFileName() + ", by a class of the bundle");
                }
                Method getVersion = jni.getMethod("getVersion");
                Object version = getVersion.invoke(null);
                out.println(LINE + "LOAD-MS " + (System.nanoTime() - start) / 1_000_000);
                out.println(LINE + "VERSION " + version);
            } finally {
                stop(framework);
            }
        }

        /**
         * A fragment of {@code host} that carries {@link Loader}, whose
         * classes the class loader of the host defines.
         */
        private static Path loaderFragment(Path folder, Bundle host) throws IOException {
            Files.createDirectories(folder);
            Manifest manifest = new Manifest();
            Attributes main = manifest.getMainAttributes();
            main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
            main.putValue(Constants.BUNDLE_MANIFESTVERSION, "2");
            main.putValue(Constants.BUNDLE_SYMBOLICNAME, "t239.mechanism.b");
            main.putValue(Constants.BUNDLE_VERSION, "1.0.0");
            main.putValue(Constants.FRAGMENT_HOST, host.getSymbolicName() + ";" + Constants.BUNDLE_VERSION_ATTRIBUTE
                    + "=\"[" + host.getVersion() + "," + host.getVersion() + "]\"");
            String entry = Loader.class.getName().replace('.', '/') + ".class";
            byte[] bytes;
            try (InputStream in = Loader.class.getClassLoader().getResourceAsStream(entry)) {
                bytes = in.readAllBytes();
            }
            Path jar = folder.resolve("t239-mechanism-b.jar");
            try (OutputStream out = Files.newOutputStream(jar); JarOutputStream stream = new JarOutputStream(out,
                    manifest)) {
                stream.putNextEntry(new JarEntry(entry));
                stream.write(bytes);
                stream.closeEntry();
            }
            return jar;
        }

        /** The text of a resource, or {@code null} when there is none. */
        private static String content(URL resource) throws IOException {
            if (resource == null) {
                return "null";
            }
            try (InputStream in = resource.openStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                in.transferTo(bytes);
                return bytes.toString(StandardCharsets.UTF_8);
            }
        }

        /**
         * The Equinox of the product, configured as its launcher configures
         * it ({@code EclipseStarter} defaults and the vmArgs of
         * {@code iped-ui.product}), as in {@code EnginePluginsFrameworkTest}.
         */
        private static Framework start(Path storage) throws BundleException {
            Map<String, String> config = new HashMap<>();
            config.put(Constants.FRAMEWORK_STORAGE, storage.toString());
            config.put("osgi.framework.useSystemProperties", "true");
            config.put("osgi.compatibility.bootdelegation", "true");
            config.put(Constants.FRAMEWORK_BOOTDELEGATION, "com.sun.*,jdk.*"); // the product's, since T143
            config.put("osgi.bundlefile.limit", "2000");
            Framework framework = new EquinoxFactory().newFramework(config);
            framework.start();
            return framework;
        }

        private static void stop(Framework framework) throws BundleException, InterruptedException {
            framework.stop();
            framework.waitForStop(Duration.ofMinutes(1).toMillis());
        }

        private static void resolve(BundleContext context, Bundle bundle) {
            context.getBundle(Constants.SYSTEM_BUNDLE_ID).adapt(FrameworkWiring.class)
                    .resolveBundles(List.of(bundle));
        }

        private static Bundle bundle(BundleContext context, String symbolicName) {
            for (Bundle bundle : context.getBundles()) {
                if (symbolicName.equals(bundle.getSymbolicName())) {
                    return bundle;
                }
            }
            throw new AssertionError("no bundle " + symbolicName);
        }

        private static List<Bundle> fragments(BundleContext context) {
            List<Bundle> fragments = new ArrayList<>();
            for (Bundle bundle : context.getBundles()) {
                String name = bundle.getSymbolicName();
                if (name != null && name.startsWith("iped.rcp.sleuthkitjar.")) {
                    fragments.add(bundle);
                }
            }
            return fragments;
        }

        private static boolean attached(Bundle host, Bundle fragment) {
            BundleWiring wiring = host.adapt(BundleWiring.class);
            for (BundleWire wire : wiring.getProvidedWires(BundleRevision.HOST_NAMESPACE)) {
                if (fragment.equals(wire.getRequirer().getBundle())) {
                    return true;
                }
            }
            return false;
        }

        private static String state(Bundle bundle) {
            return switch (bundle.getState()) {
                case Bundle.INSTALLED -> "INSTALLED";
                case Bundle.RESOLVED -> "RESOLVED";
                case Bundle.STARTING -> "STARTING";
                case Bundle.ACTIVE -> "ACTIVE";
                case Bundle.STOPPING -> "STOPPING";
                case Bundle.UNINSTALLED -> "UNINSTALLED";
                default -> String.valueOf(bundle.getState());
            };
        }
    }
}
