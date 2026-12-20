package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import org.eclipse.osgi.launch.EquinoxFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleException;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkEvent;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.wiring.BundleWiring;
import org.osgi.framework.wiring.FrameworkWiring;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * T204 (inventory CI-08): the engine wrapper bundle {@code iped.rcp.libs} and
 * the Sleuthkit host bundle {@code iped.rcp.sleuthkit} reach the product as
 * folders ({@code Eclipse-BundleShape: dir}), so Equinox reads the jars nested
 * in their {@code Bundle-ClassPath} in place. The legacy Swing UI runs on a flat
 * class path of the jars of {@code lib/} ({@code Bootstrap.java:137-164,182}),
 * with nothing extracted into an area the UIs share, and several of them start
 * together. As jars, the two bundles had every nested jar extracted by Equinox
 * into the configuration area ({@code org.eclipse.osgi/<id>/<generation>/.cp/})
 * when their class loaders were created; that area is one per installation (the
 * {@code ui/configuration} of a release, or the one a case gets with its copy of
 * {@code ui/}), and two UIs that started together on an area not yet
 * initialized extracted the same jars at the same time: on Windows both failed,
 * with "Unable to extract content" and a {@code FileSystemException} (the file
 * is in use by another process) in the Equinox log (smokes of the release of
 * the wave 3 integration).
 *
 * <ul>
 * <li>{@link #theProductShipsTheWrapperAndTheSleuthkitHostAsFolders()}: in every
 * platform the reactor materializes, the two bundles are folders with the
 * header, every nested jar of their class path is a file of the folder, the
 * launcher configuration installs the folder, and the configuration area the
 * product ships was never initialized.</li>
 * <li>{@link #twoFrameworksOnANewConfigurationAreaLoadNestedJarClassesAtTheSameTime()}:
 * two child JVMs start the Equinox of the product (configured as in
 * {@link EnginePluginsFrameworkTest}) on the same new configuration area,
 * install the two folders of the materialized product by reference, and, from a
 * barrier, load at the same time classes of nested jars of the wrapper
 * ({@code commons-collections} among them, the jar of the log of the smokes),
 * one of the Sleuthkit host, and the manifests of every nested jar of the
 * wrapper. Both load everything, with no framework error, no extraction failure
 * in their Equinox logs, and nothing extracted into the area.</li>
 * <li>{@link #theJarShapeFailsTheSameStart()} (opt-in,
 * {@code -Diped.rcp.test.t204.controls=true}): the same start with the jar of
 * the wrapper, as the product shipped it before, shows the defect, which proves
 * the start above exercises it.</li>
 * </ul>
 */
class WrapperBundleShapeTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WrapperBundleShapeTest.class);

    /**
     * Opt-in of the control legs of T204, which show that the tests exercise
     * the defect and its cost: the jar shape here, and the signer scan without
     * the factory in {@link UnsignedFolderBundlesTest}.
     */
    static final String CONTROLS_PROPERTY = "iped.rcp.test.t204.controls";

    /**
     * Classes of nested jars of the wrapper, loaded without being initialized:
     * {@code commons-collections} 3.2.2 (whose extraction failed in the smokes),
     * the engine, the API, the parsers and libraries the UI uses.
     */
    static final List<String> LIBS_CLASSES = List.of("org.apache.commons.collections.CollectionUtils",
            "org.apache.commons.collections4.CollectionUtils", "org.apache.commons.lang3.StringUtils",
            "com.google.common.collect.ImmutableList", "com.google.gson.Gson",
            "org.apache.lucene.index.DirectoryReader", "org.apache.tika.Tika", "org.sqlite.JDBC",
            "org.apache.poi.hssf.usermodel.HSSFWorkbook", "org.apache.pdfbox.pdmodel.PDDocument",
            "org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream", "iped.engine.data.IPEDSource",
            "iped.properties.BasicProps", "iped.parsers.standard.StandardParser");

    /** The class of the nested jar of the Sleuthkit host bundle. */
    static final String SLEUTHKIT_CLASS = "org.sleuthkit.datamodel.SleuthkitCase";

    /** What Equinox logs when it cannot extract a nested jar, and the causes seen on Windows. */
    static final List<String> EXTRACTION_FAILURES = List.of("Unable to extract content", "FileSystemException",
            "BundleException", "Exception in opening zip file");

    private static final String LINE = "T204-";
    private static final String GO = "go";
    private static final String READY = ".ready";
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration BARRIER_TIMEOUT = Duration.ofMinutes(3);

    @TempDir
    Path work;

    @Test
    void theProductShipsTheWrapperAndTheSleuthkitHostAsFolders() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assertFalse(folders.isEmpty(), "no plugins folder under " + root);
        assertTrue(folders.contains(MaterializedProduct.currentPluginFolder()),
                "the platform of this JVM is among " + folders);

        List<String> checked = new ArrayList<>();
        for (Path plugins : folders) {
            Path configuration = plugins.resolveSibling("configuration");
            List<String> bundlesInfo = Files.readAllLines(
                    configuration.resolve("org.eclipse.equinox.simpleconfigurator").resolve("bundles.info"),
                    StandardCharsets.UTF_8);
            for (String name : List.of("iped.rcp.libs", "iped.rcp.sleuthkit")) {
                Path bundle = MaterializedProduct.bundle(plugins, name);
                assertTrue(Files.isDirectory(bundle), bundle + " is a folder, not a jar");
                Manifest manifest = manifest(bundle);
                Attributes main = manifest.getMainAttributes();
                assertEquals(name, main.getValue(Constants.BUNDLE_SYMBOLICNAME), bundle.toString());
                assertEquals("dir", main.getValue("Eclipse-BundleShape"), bundle.toString());
                List<String> nested = nestedJars(manifest);
                assertFalse(nested.isEmpty(), "the class path of " + bundle + " has nested jars");
                for (String jar : nested) {
                    assertTrue(Files.isRegularFile(bundle.resolve(jar)), "nested jar in place: " + bundle.resolve(jar));
                }
                // simpleconfigurator: symbolic name, version, location, start level, autostart
                String location = "plugins/" + bundle.getFileName() + "/";
                long lines = bundlesInfo.stream().filter(line -> line.startsWith(name + ","))
                        .filter(line -> line.split(",")[2].equals(location)).count();
                assertEquals(1, lines, "the launcher installs the folder " + location + ": " + bundlesInfo);
                checked.add(root.relativize(bundle) + " (" + nested.size() + " nested jars)");
            }
            // the first start of a release, and of every case that copies its ui/, runs on a new area
            assertFalse(Files.exists(configuration.resolve("org.eclipse.osgi")),
                    "the product ships a configuration area that was never initialized: " + configuration);
        }
        LOGGER.info("T204 folder bundles of the materialized product: {}", checked);
    }

    @Test
    void twoFrameworksOnANewConfigurationAreaLoadNestedJarClassesAtTheSameTime() throws Exception {
        Path plugins = MaterializedProduct.currentPluginFolder();
        assumeTrue(plugins != null, "the product of the reactor build is not materialized, skipping");
        Path libs = MaterializedProduct.bundle(plugins, "iped.rcp.libs");
        Path sleuthkit = MaterializedProduct.bundle(plugins, "iped.rcp.sleuthkit");
        assertTrue(Files.isDirectory(libs) && Files.isDirectory(sleuthkit), libs + ", " + sleuthkit);
        Path storage = work.resolve("configuration");

        Map<String, List<String>> outputs = runTogether(libs.toString(), sleuthkit.toString(), storage);

        int manifests = nestedJarsWithManifest(libs);
        List<long[]> windows = new ArrayList<>();
        for (Map.Entry<String, List<String>> child : outputs.entrySet()) {
            List<String> lines = child.getValue();
            String output = child.getKey() + ":\n" + String.join("\n", lines);
            Map<String, String> values = values(lines);
            assertFalse(values.containsKey("FAILED"), output);
            assertEquals("RESOLVED RESOLVED", values.get("STATES"), output);
            assertEquals(List.of(), all(lines, "MISSING"), "every class loads: " + output);
            assertEquals(List.of(), all(lines, "FRAMEWORK"), "no framework error or warning: " + output);
            assertEquals(String.valueOf(LIBS_CLASSES.size()), values.get("LOADED"), output);
            assertEquals("1", values.get("SLEUTHKIT-LOADED"), output);
            assertTrue(Integer.parseInt(values.get("MANIFESTS")) >= manifests,
                    "the manifest of every nested jar (" + manifests + "): " + output);
            assertEquals("0", values.get("EXTRACTED"), "nothing extracted into the area: " + output);
            assertEquals(List.of(), extractionFailures(work.resolve(child.getKey() + ".equinox.log")),
                    "Equinox log of " + child.getKey());
            String[] window = values.get("WINDOW").split(" ");
            windows.add(new long[] { Long.parseLong(window[0]), Long.parseLong(window[1]) });
        }
        // both children leave the barrier together (it is polled every 2 ms); how long their loads
        // overlap depends on the machine, so only the start is asserted
        assertTrue(Math.abs(windows.get(0)[0] - windows.get(1)[0]) < 1_000,
                "the two children started to load at the same time: " + window(windows));
        long start = Math.max(windows.get(0)[0], windows.get(1)[0]);
        long end = Math.min(windows.get(0)[1], windows.get(1)[1]);
        assertEquals(0, extractedFiles(storage), "the shared area holds no extracted jar: " + storage);
        LOGGER.info("T204 two frameworks on one new configuration area loaded {} classes each, {} manifests"
                + " (at least {}), together for {} ms of {}; nothing extracted", LIBS_CLASSES.size(),
                values(outputs.get("A")).get("MANIFESTS"), manifests, Math.max(0, end - start), window(windows));
    }

    @Test
    void theJarShapeFailsTheSameStart() throws Exception {
        assumeTrue(Boolean.getBoolean(CONTROLS_PROPERTY), "control leg with the jar shape: -D"
                + CONTROLS_PROPERTY + "=true");
        String jar = System.getProperty("iped.rcp.test.libs.jar");
        assumeTrue(jar != null && !jar.isBlank() && !jar.contains("${") && Files.isRegularFile(Path.of(jar)),
                "the wrapper jar of the reactor build is not set, skipping");
        Path storage = work.resolve("configuration");

        Map<String, List<String>> outputs = runTogether(jar, "-", storage);

        List<String> symptoms = new ArrayList<>();
        for (Map.Entry<String, List<String>> child : outputs.entrySet()) {
            List<String> lines = child.getValue();
            Map<String, String> values = values(lines);
            if (values.containsKey("FAILED")) {
                symptoms.add(child.getKey() + " FAILED " + values.get("FAILED"));
            }
            all(lines, "MISSING").forEach(line -> symptoms.add(child.getKey() + " MISSING " + line));
            all(lines, "FRAMEWORK").forEach(line -> symptoms.add(child.getKey() + " FRAMEWORK " + line));
            extractionFailures(work.resolve(child.getKey() + ".equinox.log"))
                    .forEach(line -> symptoms.add(child.getKey() + " LOG " + line));
        }
        LOGGER.info("T204 jar shape on one new configuration area: {} extracted files, {} symptoms: {}",
                extractedFiles(storage), symptoms.size(), symptoms);
        assertFalse(symptoms.isEmpty(), "the jar shape showed no failure, so this start does not exercise the race: "
                + outputs);
    }

    /**
     * Runs the two children on {@code storage} and opens the barrier once both
     * have installed and resolved the bundles; their output lines by name.
     */
    private Map<String, List<String>> runTogether(String libs, String sleuthkit, Path storage) throws Exception {
        Path barrier = Files.createDirectory(work.resolve("barrier"));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Map<String, Future<List<String>>> children = new LinkedHashMap<>();
            for (String name : List.of("A", "B")) {
                String log = work.resolve(name + ".equinox.log").toString();
                children.put(name, pool.submit(() -> ChildJvm.run(Child.class, CHILD_TIMEOUT, libs, sleuthkit,
                        storage.toString(), barrier.toString(), name, log)));
            }
            long deadline = System.nanoTime() + BARRIER_TIMEOUT.toNanos();
            while (!(Files.exists(barrier.resolve("A" + READY)) && Files.exists(barrier.resolve("B" + READY)))
                    && children.values().stream().noneMatch(Future::isDone) && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            Files.createFile(barrier.resolve(GO));
            Map<String, List<String>> outputs = new LinkedHashMap<>();
            for (Map.Entry<String, Future<List<String>>> child : children.entrySet()) {
                try {
                    outputs.put(child.getKey(), child.getValue().get());
                } catch (ExecutionException e) {
                    // a child that did not end with 0 (ChildJvm puts its output in the message)
                    outputs.put(child.getKey(), List.of(LINE + "FAILED " + e.getCause().getMessage()));
                }
            }
            return outputs;
        } finally {
            pool.shutdownNow();
        }
    }

    private static String window(List<long[]> windows) {
        return "A " + windows.get(0)[0] + ".." + windows.get(0)[1] + ", B " + windows.get(1)[0] + ".."
                + windows.get(1)[1];
    }

    private static Manifest manifest(Path bundle) throws IOException {
        try (InputStream in = Files.newInputStream(bundle.resolve("META-INF").resolve("MANIFEST.MF"))) {
            return new Manifest(in);
        }
    }

    /** The entries of the {@code Bundle-ClassPath} of {@code manifest} other than the bundle root. */
    private static List<String> nestedJars(Manifest manifest) {
        List<String> jars = new ArrayList<>();
        String classPath = manifest.getMainAttributes().getValue(Constants.BUNDLE_CLASSPATH);
        if (classPath != null) {
            for (String entry : classPath.split(",")) {
                String path = entry.trim();
                if (!path.isEmpty() && !path.equals(".")) {
                    jars.add(path);
                }
            }
        }
        return jars;
    }

    /** How many nested jars of the folder bundle {@code bundle} have a manifest. */
    private static int nestedJarsWithManifest(Path bundle) throws IOException {
        int count = 0;
        for (String jar : nestedJars(manifest(bundle))) {
            try (ZipFile zip = new ZipFile(bundle.resolve(jar).toFile())) {
                if (zip.getEntry("META-INF/MANIFEST.MF") != null) {
                    count++;
                }
            }
        }
        return count;
    }

    /** The lines of an Equinox log that tell of an extraction failure (none when there is no log). */
    private static List<String> extractionFailures(Path log) throws IOException {
        List<String> found = new ArrayList<>();
        if (Files.exists(log)) {
            for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
                if (EXTRACTION_FAILURES.stream().anyMatch(line::contains)) {
                    found.add(line);
                }
            }
        }
        return found;
    }

    /** How many files the configuration area {@code storage} holds as extracted bundle content. */
    static long extractedFiles(Path storage) throws IOException {
        Path osgi = storage.resolve("org.eclipse.osgi");
        if (!Files.isDirectory(osgi)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(osgi)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> osgi.relativize(file).toString().replace('\\', '/').contains("/.cp/")).count();
        }
    }

    /** The {@code T204-<KEY> <value>} lines of a child (the last value of a key). */
    private static Map<String, String> values(List<String> lines) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : lines) {
            if (line.startsWith(LINE)) {
                int space = line.indexOf(' ');
                String key = line.substring(LINE.length(), space < 0 ? line.length() : space);
                values.put(key, space < 0 ? "" : line.substring(space + 1));
            }
        }
        return values;
    }

    /** Every value of {@code key} in the {@code T204-<KEY> <value>} lines of a child. */
    private static List<String> all(List<String> lines, String key) {
        List<String> found = new ArrayList<>();
        for (String line : lines) {
            if (line.startsWith(LINE + key + " ")) {
                found.add(line.substring(LINE.length() + key.length() + 1));
            }
        }
        return found;
    }

    /**
     * Entry point of a child JVM: the wrapper location (folder or jar), the
     * Sleuthkit host location ({@code -} for none), the configuration
     * (framework storage) folder both children share, the barrier folder, the
     * name of the child and its Equinox log file.
     */
    static final class Child {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                run(args[0], args[1], Path.of(args[2]), Path.of(args[3]), args[4], Path.of(args[5]), out);
            } catch (Throwable e) {
                LoggerFactory.getLogger(Child.class).error("T204 framework child failed", e);
                out.println(LINE + "FAILED " + e);
                status = 1;
            }
            System.exit(status);
        }

        private static void run(String libsLocation, String sleuthkitLocation, Path storage, Path barrier, String name,
                Path log, PrintStream out) throws Exception {
            Framework framework = start(storage, log);
            try {
                BundleContext context = framework.getBundleContext();
                context.addFrameworkListener(event -> {
                    if (event.getType() == FrameworkEvent.ERROR || event.getType() == FrameworkEvent.WARNING) {
                        out.println(LINE + "FRAMEWORK " + (event.getType() == FrameworkEvent.ERROR ? "ERROR" : "WARNING")
                                + " " + event.getBundle() + " " + event.getThrowable());
                    }
                });
                Bundle libs = context.installBundle("reference:" + Path.of(libsLocation).toUri());
                Bundle sleuthkit = "-".equals(sleuthkitLocation) ? null
                        : context.installBundle("reference:" + Path.of(sleuthkitLocation).toUri());
                List<Bundle> bundles = new ArrayList<>(List.of(libs));
                if (sleuthkit != null) {
                    bundles.add(sleuthkit);
                }
                context.getBundle(Constants.SYSTEM_BUNDLE_ID).adapt(FrameworkWiring.class).resolveBundles(bundles);
                out.println(LINE + "STATES " + state(libs) + (sleuthkit == null ? "" : " " + state(sleuthkit)));

                // both children are past the start of their framework: load from here at the same time
                Files.createFile(barrier.resolve(name + READY));
                long deadline = System.nanoTime() + BARRIER_TIMEOUT.toNanos();
                while (!Files.exists(barrier.resolve(GO))) {
                    if (System.nanoTime() > deadline) {
                        throw new IllegalStateException("the barrier did not open in " + BARRIER_TIMEOUT);
                    }
                    Thread.sleep(2);
                }

                long start = System.currentTimeMillis();
                ClassLoader loader = libs.adapt(BundleWiring.class).getClassLoader();
                int loaded = 0;
                for (String type : LIBS_CLASSES) {
                    try {
                        Class.forName(type, false, loader);
                        loaded++;
                    } catch (ClassNotFoundException | LinkageError e) {
                        out.println(LINE + "MISSING " + type + " " + e);
                    }
                }
                int manifests = Collections.list(loader.getResources("META-INF/MANIFEST.MF")).size();
                String sleuthkitLoaded = "-";
                if (sleuthkit != null) {
                    try {
                        Class.forName(SLEUTHKIT_CLASS, false, sleuthkit.adapt(BundleWiring.class).getClassLoader());
                        sleuthkitLoaded = "1";
                    } catch (ClassNotFoundException | LinkageError e) {
                        out.println(LINE + "MISSING " + SLEUTHKIT_CLASS + " " + e);
                        sleuthkitLoaded = "0";
                    }
                }
                long end = System.currentTimeMillis();
                out.println(LINE + "LOADED " + loaded);
                out.println(LINE + "MANIFESTS " + manifests);
                out.println(LINE + "SLEUTHKIT-LOADED " + sleuthkitLoaded);
                out.println(LINE + "WINDOW " + start + " " + end);
                out.println(LINE + "EXTRACTED " + extractedFiles(storage));
            } finally {
                stop(framework);
            }
        }

        /**
         * The Equinox of the product, configured as its launcher configures
         * it ({@code EclipseStarter} defaults and the vmArgs of
         * {@code iped-ui.product}), with its log in {@code log}.
         */
        private static Framework start(Path storage, Path log) throws BundleException {
            Map<String, String> config = new HashMap<>();
            config.put(Constants.FRAMEWORK_STORAGE, storage.toString());
            config.put("osgi.framework.useSystemProperties", "true");
            config.put("osgi.compatibility.bootdelegation", "true");
            config.put(Constants.FRAMEWORK_BOOTDELEGATION, "com.sun.*,jdk.*"); // the product's, since T143
            config.put("osgi.bundlefile.limit", "2000");
            config.put("osgi.logfile", log.toString());
            Framework framework = new EquinoxFactory().newFramework(config);
            framework.start();
            return framework;
        }

        private static void stop(Framework framework) throws BundleException, InterruptedException {
            framework.stop();
            framework.waitForStop(Duration.ofMinutes(1).toMillis());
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
