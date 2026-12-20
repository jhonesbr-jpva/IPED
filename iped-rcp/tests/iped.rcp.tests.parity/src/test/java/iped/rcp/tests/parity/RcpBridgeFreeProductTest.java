package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Task T143 (inventory AN-08; FR-031, research R4 and R17): the SWT_AWT bridge
 * is gone from the product this reactor materializes
 * ({@link MaterializedProduct}, every platform).
 * <ul>
 * <li>No bundle of the {@code plugins} folder — a jar, the files of a folder
 * bundle or a jar a folder bundle carries — holds a class of the bridge
 * ({@link #isBridgeClass}: the packages {@code iped.rcp.viewers.bridge} and
 * {@code iped.rcp.specialized.bridge} and the classes
 * {@code AbstractBridgedViewerPart}, {@code LegacyPreviewFallbackViewer} and
 * {@code AbstractBridgedPart}, with their nested classes): the {@code jar tf}
 * of the task.</li>
 * <li>The launcher configuration ({@code iped-ui.ini}) boot-delegates exactly
 * {@code com.sun.*} and {@code jdk.*} ({@value #BOOT_DELEGATION}), without
 * the {@code javafx.*} of the bridge, and sets no
 * {@code sun.awt.xembedserver}.</li>
 * <li>The bundles {@code iped.rcp.viewers} and {@code iped.rcp.specialized}
 * export no package of the bridge, and the wrapper {@value #WRAPPER} exports
 * neither DockingFrames ({@code bibliothek.*}) nor DeltaHex
 * ({@code org.exbin.deltahex.*}): no RCP class uses them since the bridge and
 * the bridged hex viewer left (the DockingFrames and DeltaHex Swing jars left
 * the wrapper in task T144, {@link WrapperPruneProductTest}; deltahex-core and
 * deltahex-delta stay, dormant).</li>
 * </ul>
 * Without the materialized product (a run outside the reactor build) the
 * product leg is skipped; the fixture leg always runs and shows that the guard
 * fails on a product that still has the bridge. The same check over the
 * production classes of the reactor modules is
 * {@code PreviewWithoutJavaFxTest.theBridgeAndTheLegacyFallbackOfThePreviewAreGoneSinceT143},
 * and the run-time leg (the product starts without {@code javafx.*} in the
 * boot delegation and no {@code JavaFX Application Thread} appears) is a
 * manual leg of the task.
 */
class RcpBridgeFreeProductTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(RcpBridgeFreeProductTest.class);

    /** The packages of the bridge, deleted whole in task T143 (internal names). */
    static final List<String> BRIDGE_PACKAGES = List.of("iped/rcp/viewers/bridge/", "iped/rcp/specialized/bridge/");

    /** The base parts and the preview fallback of the bridge, deleted in task T143 (internal names). */
    static final List<String> BRIDGE_CLASSES = List.of("iped/rcp/viewers/part/AbstractBridgedViewerPart",
            "iped/rcp/viewers/part/LegacyPreviewFallbackViewer", "iped/rcp/specialized/parts/AbstractBridgedPart");

    /** The exported packages of the bridge, deleted from the manifests in task T143. */
    static final List<String> BRIDGE_EXPORTS = List.of("iped.rcp.viewers.bridge", "iped.rcp.specialized.bridge");

    /** The packages the wrapper no longer exports since task T143. */
    static final List<String> WRAPPER_DROPPED_EXPORTS = List.of("bibliothek", "org.exbin.deltahex");

    /** The bundles whose manifests exported a package of the bridge. */
    static final List<String> BRIDGE_BUNDLES = List.of("iped.rcp.viewers", "iped.rcp.specialized");

    /** The engine wrapper. */
    static final String WRAPPER = "iped.rcp.libs";

    /** The boot delegation of the product since task T143. */
    static final String BOOT_DELEGATION = "com.sun.*,jdk.*";

    private static final String BOOT_DELEGATION_ARG = "-Dorg.osgi.framework.bootdelegation=";
    private static final String XEMBED_ARG = "-Dsun.awt.xembedserver";
    private static final String LAUNCHER_INI = "iped-ui.ini";

    @TempDir
    Path work;

    /** Whether {@code internalName} (a class, nested or not, or a package folder) belongs to the bridge. */
    static boolean isBridgeClass(String internalName) {
        if (BRIDGE_PACKAGES.stream().anyMatch(internalName::startsWith)) {
            return true;
        }
        for (String bridge : BRIDGE_CLASSES) {
            if (internalName.equals(bridge) || internalName.startsWith(bridge + '$')) {
                return true;
            }
        }
        return false;
    }

    @Test
    void theMaterializedProductHasNoBridge() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assertFalse(folders.isEmpty(), "no plugins folder under " + root);
        List<String> problems = new ArrayList<>();
        int archives = 0;
        for (Path plugins : folders) {
            String platform = root.relativize(plugins).toString().replace('\\', '/');
            Scan scan = Guard.check(plugins, platform);
            problems.addAll(scan.problems());
            archives += scan.archives();
        }
        assertTrue(problems.isEmpty(), () -> "the bridge deleted in T143 is still in the product:\n  "
                + String.join("\n  ", problems));
        LOGGER.info("T143 bridge guard: {} platform(s) of the materialized product, {} archives and folder bundles"
                + " listed, no class of the bridge; boot delegation {}; no bridge export, and the wrapper exports"
                + " no {}", folders.size(), archives, BOOT_DELEGATION, WRAPPER_DROPPED_EXPORTS);
    }

    @Test
    void theGuardFailsOnAProductThatStillHasTheBridge() throws IOException {
        Path plugins = work.resolve("win32/win32/x86_64/plugins");
        Files.createDirectories(plugins);
        // a jar bundle with a class of the bridge and the old export
        jar(plugins.resolve("iped.rcp.viewers_4.4.0.qualifier.jar"),
                manifest("iped.rcp.viewers", "iped.rcp.viewers;x-internal:=true,iped.rcp.viewers.bridge;x-internal:=true"),
                "iped/rcp/viewers/SwtMultiViewer.class", "iped/rcp/viewers/bridge/SwtAwtBridgeHost.class");
        jar(plugins.resolve("iped.rcp.specialized_4.4.0.qualifier.jar"),
                manifest("iped.rcp.specialized", "iped.rcp.specialized.map;x-internal:=true"),
                "iped/rcp/specialized/parts/MapPart.class");
        // a folder bundle that carries a jar with a nested class of a bridged base part, and old exports
        Path wrapper = plugins.resolve("iped.rcp.libs_4.4.0.SNAPSHOT");
        Files.createDirectories(wrapper.resolve("META-INF"));
        Files.createDirectories(wrapper.resolve("lib"));
        try (OutputStream out = Files.newOutputStream(wrapper.resolve("META-INF/MANIFEST.MF"))) {
            manifest(WRAPPER, "iped.engine;x-internal:=true,bibliothek.gui.dock;x-internal:=true,"
                    + "org.exbin.deltahex.swing;version=\"[1,2)\";x-internal:=true").write(out);
        }
        jar(wrapper.resolve("lib/stale.jar"), null, "iped/rcp/specialized/parts/AbstractBridgedPart$1.class");
        Files.write(plugins.getParent().resolve(LAUNCHER_INI),
                List.of("-nosplash", "-vmargs", BOOT_DELEGATION_ARG + "javafx.*,com.sun.*,jdk.*", XEMBED_ARG + "=true"),
                StandardCharsets.UTF_8);

        Scan scan = Guard.check(plugins, "win32/win32/x86_64/plugins");
        List<String> problems = scan.problems();
        String all = String.join("\n", problems);
        assertEquals(6, problems.size(), all);
        assertTrue(all.contains("iped.rcp.viewers_4.4.0.qualifier.jar: iped/rcp/viewers/bridge/SwtAwtBridgeHost.class"),
                all);
        assertTrue(all.contains("iped.rcp.libs_4.4.0.SNAPSHOT/lib/stale.jar: iped/rcp/specialized/parts/AbstractBridgedPart$1.class"),
                all);
        assertTrue(all.contains("boot delegation javafx.*,com.sun.*,jdk.*"), all);
        assertTrue(all.contains(XEMBED_ARG), all);
        assertTrue(all.contains("iped.rcp.viewers exports iped.rcp.viewers.bridge"), all);
        assertTrue(all.contains(WRAPPER + " exports [bibliothek.gui.dock, org.exbin.deltahex.swing]"), all);
        assertFalse(all.contains("MapPart") || all.contains("SwtMultiViewer"), all);
        assertEquals(List.of("a", "b;version=\"[1,2)\"", "c;uses:=\"x,y\""),
                Guard.clauses("a, b;version=\"[1,2)\",c;uses:=\"x,y\""));
    }

    // ------------------------------------------------------------------------
    // the guard
    // ------------------------------------------------------------------------

    /** The problems found in one plugins folder and how many archives and folder bundles were listed. */
    record Scan(List<String> problems, int archives) {
    }

    /** Lists the bundles of one {@code plugins} folder, its launcher configuration and the manifests. */
    static final class Guard {

        private Guard() {
        }

        static Scan check(Path plugins, String platform) throws IOException {
            List<String> problems = new ArrayList<>();
            int archives = 0;
            List<Path> entries;
            try (Stream<Path> list = Files.list(plugins)) {
                entries = list.sorted().toList();
            }
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if (Files.isDirectory(entry)) {
                    archives++;
                    List<Path> files;
                    try (Stream<Path> walk = Files.walk(entry)) {
                        files = walk.filter(Files::isRegularFile).sorted().toList();
                    }
                    for (Path file : files) {
                        String relative = entry.relativize(file).toString().replace('\\', '/');
                        if (relative.endsWith(".jar")) {
                            archives++;
                            problems.addAll(zipped(file, platform + "/" + name + "/" + relative));
                        } else if (relative.endsWith(".class") && isBridgeClass(strip(relative))) {
                            problems.add(platform + "/" + name + ": " + relative);
                        }
                    }
                } else if (name.endsWith(".jar")) {
                    archives++;
                    problems.addAll(zipped(entry, platform + "/" + name));
                }
            }
            problems.addAll(launcher(plugins.getParent().resolve(LAUNCHER_INI), platform));
            for (String bundle : BRIDGE_BUNDLES) {
                Set<String> exported = exports(MaterializedProduct.bundle(plugins, bundle));
                for (String export : BRIDGE_EXPORTS) {
                    if (exported.contains(export)) {
                        problems.add(platform + ": " + bundle + " exports " + export);
                    }
                }
            }
            Set<String> dropped = new TreeSet<>();
            for (String export : exports(MaterializedProduct.bundle(plugins, WRAPPER))) {
                for (String prefix : WRAPPER_DROPPED_EXPORTS) {
                    if (export.equals(prefix) || export.startsWith(prefix + '.')) {
                        dropped.add(export);
                    }
                }
            }
            if (!dropped.isEmpty()) {
                problems.add(platform + ": " + WRAPPER + " exports " + dropped);
            }
            return new Scan(problems, archives);
        }

        /** The entries of a jar that are classes of the bridge. */
        private static List<String> zipped(Path jar, String where) throws IOException {
            List<String> found = new ArrayList<>();
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String entry = entries.nextElement().getName();
                    if ((entry.endsWith(".class") && isBridgeClass(strip(entry)))
                            || (entry.endsWith("/") && isBridgeClass(entry))) {
                        found.add(where + ": " + entry);
                    }
                }
            }
            return found;
        }

        /** The boot delegation and the toolkit arguments of the launcher configuration. */
        private static List<String> launcher(Path ini, String platform) throws IOException {
            List<String> problems = new ArrayList<>();
            if (!Files.isRegularFile(ini)) {
                problems.add(platform + ": no launcher configuration " + ini);
                return problems;
            }
            List<String> lines = Files.readAllLines(ini, StandardCharsets.UTF_8).stream().map(String::strip).toList();
            List<String> delegations = lines.stream().filter(l -> l.startsWith(BOOT_DELEGATION_ARG)).toList();
            if (delegations.size() != 1) {
                problems.add(platform + ": expected one boot delegation in " + ini + ": " + delegations);
            } else {
                String value = delegations.get(0).substring(BOOT_DELEGATION_ARG.length());
                if (!Set.of(value.split(",")).equals(Set.of(BOOT_DELEGATION.split(",")))) {
                    problems.add(platform + ": boot delegation " + value + ", expected " + BOOT_DELEGATION);
                }
            }
            lines.stream().filter(l -> l.startsWith(XEMBED_ARG)).forEach(l -> problems.add(platform + ": " + l));
            return problems;
        }

        /** The packages a bundle (a jar or a folder) exports. */
        static Set<String> exports(Path bundle) throws IOException {
            Manifest manifest;
            if (Files.isDirectory(bundle)) {
                try (InputStream in = Files.newInputStream(bundle.resolve(JarFile.MANIFEST_NAME))) {
                    manifest = new Manifest(in);
                }
            } else {
                try (JarFile jar = new JarFile(bundle.toFile())) {
                    manifest = jar.getManifest();
                }
            }
            Set<String> packages = new TreeSet<>();
            String header = manifest == null ? null : manifest.getMainAttributes().getValue(Constants.EXPORT_PACKAGE);
            if (header != null) {
                for (String clause : clauses(header)) {
                    int semicolon = clause.indexOf(';');
                    packages.add((semicolon < 0 ? clause : clause.substring(0, semicolon)).strip());
                }
            }
            return packages;
        }

        /** The clauses of a manifest header: split at the commas outside double quotes. */
        static List<String> clauses(String header) {
            List<String> clauses = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            boolean quoted = false;
            for (char c : header.toCharArray()) {
                if (c == '"') {
                    quoted = !quoted;
                }
                if (c == ',' && !quoted) {
                    clauses.add(current.toString().strip());
                    current.setLength(0);
                } else {
                    current.append(c);
                }
            }
            if (!current.toString().isBlank()) {
                clauses.add(current.toString().strip());
            }
            return clauses;
        }

        private static String strip(String classFile) {
            return classFile.substring(0, classFile.length() - ".class".length());
        }
    }

    // ------------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------------

    private static Manifest manifest(String symbolicName, String exports) {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.putValue(Constants.BUNDLE_MANIFESTVERSION, "2");
        main.putValue(Constants.BUNDLE_SYMBOLICNAME, symbolicName);
        main.putValue(Constants.EXPORT_PACKAGE, exports);
        return manifest;
    }

    private static void jar(Path file, Manifest manifest, String... entries) throws IOException {
        try (OutputStream out = Files.newOutputStream(file);
                JarOutputStream jar = manifest == null ? new JarOutputStream(out) : new JarOutputStream(out, manifest)) {
            for (String entry : entries) {
                jar.putNextEntry(new ZipEntry(entry));
                jar.write(new byte[] { (byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE });
                jar.closeEntry();
            }
        }
    }
}
