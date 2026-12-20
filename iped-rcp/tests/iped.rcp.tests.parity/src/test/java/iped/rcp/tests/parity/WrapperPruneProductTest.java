package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

import org.junit.jupiter.api.Test;
import org.osgi.framework.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ClassRefs;
import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ConstantPoolReader;
import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ScannedClass;

/**
 * Task T144 (finding C2; FR-031; decisions PRJ-2 (a), INT-9 (a), DS-02 (a) and
 * DS-08 of the user, 2026-12-08): the engine wrapper {@value #WRAPPER} embeds
 * iped-engine, iped-geo and iped-bfac with their dependency trees, without the
 * {@code classes} jar of iped-app and without the jars that only the legacy
 * Swing UI, the NOA office bean or the processing use
 * ({@code iped-rcp/bundles/iped.rcp.libs/pom.xml}).
 * <ul>
 * <li>{@link #theMaterializedProductCarriesThePrunedWrapper()}: in every
 * platform the reactor materializes ({@link MaterializedProduct}), the
 * {@code Bundle-ClassPath} of the wrapper folder
 * ({@code plugins/iped.rcp.libs_<version>/META-INF/MANIFEST.MF}) has none of
 * the {@link #PRUNED} jars (among them {@code iped-app-*-classes.jar},
 * {@code officebean-*.jar}, {@code swt-4.527.jar} and
 * {@code neo4j-java-driver-*.jar}), has every {@link #KEPT} jar, and the
 * wrapper exports no package of a pruned jar ({@link #PRUNED_EXPORTS}).</li>
 * <li>{@link #theWrapperArtifactIsPruned()}: the same over the artifact of the
 * wrapper module (the {@code jar tf} of the task), whose {@code lib/} entries
 * are exactly its {@code Bundle-ClassPath}.</li>
 * <li>{@link #noRcpClassReferencesNeo4jNoaNorIpedApp()}: the scan of the task
 * over the production classes of the RCP modules (the reader of
 * {@link RcpToolkitFreeBytecodeTest}): no type, member owner or class name in
 * a string of {@code org.neo4j.*} (the graph left the RCP GUI, DS-08; the
 * graph API stays dormant in the wrapper until feature 010) or of
 * {@code ag.ion.*} (NOA; the Office viewer embeds LibreOffice through UNO,
 * DS-02 (a)), nor of the packages of the other pruned jars
 * ({@link #DENIED_PACKAGES}); and, outside {@value #PROGRESS_MODULE} (which
 * runs in the processing JVM over {@code iped.jar}), no type of iped-app, whose
 * classes are no longer in the wrapper.</li>
 * </ul>
 * Without the materialized product (a run outside the reactor build) the
 * product leg is skipped, and so is the artifact leg without the path of the
 * artifact; the fixture legs always run and show that the guard fails on a
 * wrapper with a pruned jar or without a kept one, and that the scan finds the
 * denied references.
 */
class WrapperPruneProductTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WrapperPruneProductTest.class);

    /** The engine wrapper. */
    static final String WRAPPER = "iped.rcp.libs";

    /** The module that runs in the processing JVM, over the jars of the release's {@code lib/}. */
    static final String PROGRESS_MODULE = "iped.rcp.progress";

    /**
     * System property with the artifact of the wrapper module, set by the
     * surefire configuration of this module (also read by
     * {@link WrapperBundleShapeTest}).
     */
    static final String LIBS_JAR_PROPERTY = "iped.rcp.test.libs.jar";

    /** A jar of the wrapper, by the file name the bundle plugin gives it, and why it is (not) there. */
    record Rule(String label, Pattern fileName) {

        boolean matches(String classPathEntry) {
            return fileName.matcher(classPathEntry.substring(classPathEntry.lastIndexOf('/') + 1)).matches();
        }

        static Rule of(String label, String regex) {
            return new Rule(label, Pattern.compile(regex));
        }
    }

    /**
     * The jars T144 takes out of the wrapper: the iped-app classes jar and what
     * came only through it, the Swing-only jars of the engine tree, the NOA
     * window and bean, the FFmpeg of the processing, the test libraries and
     * the Bolt client of Neo4j with what only it brings.
     */
    static final List<Rule> PRUNED = List.of(Rule.of("iped-app classes jar", "iped-app-\\d.*\\.jar"),
            Rule.of("zip of the Neo4j server stack", "iped-graph-server-.*"),
            Rule.of("DockingFrames", "docking-frames-(common|core)-\\d.*\\.jar"),
            Rule.of("Kharon", "kharon-\\d.*\\.jar"), Rule.of("JFreeChart", "jfreechart-\\d.*\\.jar"),
            Rule.of("IPED JFreeChart extensions", "jfreechartextensions-.+\\.jar"),
            Rule.of("jcalendar", "jcalendar-\\d.*\\.jar"), Rule.of("IcePDF viewer", "icepdf-viewer-\\d.*\\.jar"),
            Rule.of("DeltaHex Swing", "deltahex-(highlight-)?swing-\\d.*\\.jar"),
            Rule.of("SWT 4.527 of NOA", "swt-\\d.*\\.jar"), Rule.of("officebean of NOA", "officebean-\\d.*\\.jar"),
            Rule.of("FFmpeg of JavaCPP", "ffmpeg-\\d.*\\.jar"), Rule.of("JavaCPP", "javacpp-\\d.*\\.jar"),
            Rule.of("JUnit 4", "junit-\\d.*\\.jar"), Rule.of("Hamcrest", "hamcrest(-core)?-\\d.*\\.jar"),
            Rule.of("Neo4j Java Driver (Bolt client)", "neo4j-java-driver-\\d.*\\.jar"),
            Rule.of("Reactor", "reactor-core-\\d.*\\.jar"), Rule.of("Reactive Streams", "reactive-streams-\\d.*\\.jar"),
            Rule.of("Netty", "netty-.+\\.jar"));

    /**
     * Jars the wrapper keeps: the modules the engine depends on, with their
     * Swing classes dormant (INT-9 (a)), the explicit dependencies of PRJ-2 (a),
     * the PDF core, the UNO runtime the Office viewer reads as a file (DS-02
     * (a), spike S3), the NOA classes with which LibreOfficeFinder finds the
     * LibreOffice of the system on Linux, the graph API dormant until feature
     * 010 (DS-08) and the eclipse-collections of BitmapBookmarks.
     */
    static final List<Rule> KEPT = List.of(Rule.of("iped-engine", "iped-engine-\\d.*\\.jar"),
            Rule.of("iped-geo", "iped-geo-\\d.*\\.jar"), Rule.of("iped-bfac", "iped-bfac-\\d.*\\.jar"),
            Rule.of("iped-viewers-api", "iped-viewers-api-\\d.*\\.jar"),
            Rule.of("iped-viewers-impl", "iped-viewers-impl-\\d.*\\.jar"),
            Rule.of("iped-utils", "iped-utils-\\d.*\\.jar"),
            Rule.of("GeoTools of the GeofileParser", "gt-main-\\d.*\\.jar"),
            Rule.of("icepdf-core", "icepdf-core-\\d.*\\.jar"), Rule.of("UNO runtime", "libreoffice-\\d.*\\.jar"),
            Rule.of("noa-libre", "noa-libre-\\d.*\\.jar"), Rule.of("com.ice registry", "registry-\\d.*\\.jar"),
            Rule.of("neo4j-graphdb-api", "neo4j-graphdb-api-\\d.*\\.jar"),
            Rule.of("eclipse-collections", "eclipse-collections-\\d.*\\.jar"),
            Rule.of("eclipse-collections-api", "eclipse-collections-api-\\d.*\\.jar"));

    /** Packages of pruned jars that the wrapper must not export (prefixes, dotted). */
    static final List<String> PRUNED_EXPORTS = List.of("iped.app", "iped.jfextensions", "bibliothek", "org.jfree",
            "org.kharon", "com.toedter", "org.icepdf.ri", "org.exbin.deltahex.swing",
            "org.exbin.deltahex.highlight.swing", "org.eclipse.swt", "com.sun.star.comp.beans", "org.bytedeco",
            "junit", "org.junit", "org.hamcrest", "org.neo4j.driver", "reactor", "org.reactivestreams", "io.netty");

    /**
     * Packages no RCP class may reference (internal names): the two of the
     * task, Neo4j and NOA, and those of the other jars that left the wrapper.
     * Their dotted forms are denied in string constants too.
     */
    static final List<String> DENIED_PACKAGES = List.of("org/neo4j/", "ag/ion/", "com/sun/star/comp/beans/",
            "org/bytedeco/", "io/netty/", "reactor/core/", "org/reactivestreams/");

    /** The iped-app packages, denied outside {@value #PROGRESS_MODULE}. */
    static final String IPED_APP = "iped/app/";

    @Test
    void theMaterializedProductCarriesThePrunedWrapper() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assertFalse(folders.isEmpty(), "no plugins folder under " + root);
        List<String> problems = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        for (Path plugins : folders) {
            String platform = root.relativize(plugins).toString().replace('\\', '/');
            Path wrapper = MaterializedProduct.bundle(plugins, WRAPPER);
            assertTrue(Files.isDirectory(wrapper), wrapper + " is a folder (T204)");
            Manifest manifest;
            try (InputStream in = Files.newInputStream(wrapper.resolve(JarFile.MANIFEST_NAME))) {
                manifest = new Manifest(in);
            }
            List<String> classPath = Guard.classPath(manifest);
            for (String entry : classPath) {
                if (!Files.isRegularFile(wrapper.resolve(entry))) {
                    problems.add(platform + ": " + entry + " of the Bundle-ClassPath is not a file of " + wrapper);
                }
            }
            problems.addAll(Guard.check(platform, classPath, manifest));
            checked.add(platform + " (" + classPath.size() + " nested jars)");
        }
        assertTrue(problems.isEmpty(), () -> Guard.report(problems));
        LOGGER.info("T144 wrapper of the materialized product: {}; no pruned jar ({} rules), the {} kept jars, no"
                + " export of a pruned jar", checked, PRUNED.size(), KEPT.size());
    }

    @Test
    void theWrapperArtifactIsPruned() throws IOException {
        String jar = System.getProperty(LIBS_JAR_PROPERTY);
        assumeTrue(jar != null && !jar.isBlank() && !jar.contains("${") && Files.isRegularFile(Path.of(jar)),
                "the wrapper jar of the reactor build is not set, skipping");
        List<String> libEntries = new ArrayList<>();
        Manifest manifest;
        try (JarFile artifact = new JarFile(jar)) {
            manifest = artifact.getManifest();
            for (ZipEntry entry : Collections.list(artifact.entries())) {
                String name = entry.getName();
                if (name.startsWith("lib/") && !entry.isDirectory()) {
                    libEntries.add(name);
                }
            }
        }
        assertTrue(manifest != null, "no manifest in " + jar);
        List<String> classPath = Guard.classPath(manifest);
        assertEquals(new TreeSet<>(classPath), new TreeSet<>(libEntries),
                "the lib/ entries of " + jar + " are its Bundle-ClassPath");
        List<String> problems = Guard.check(Path.of(jar).getFileName().toString(), classPath, manifest);
        assertTrue(problems.isEmpty(), () -> Guard.report(problems));
        LOGGER.info("T144 wrapper artifact {}: {} nested jars, no pruned jar, the {} kept jars", jar,
                libEntries.size(), KEPT.size());
    }

    @Test
    void noRcpClassReferencesNeo4jNoaNorIpedApp() throws IOException {
        List<ScannedClass> classes = RcpToolkitFreeBytecodeTest.rcpClasses();
        assertFalse(classes.isEmpty(), "no production class of the RCP modules was read");
        List<String> problems = Scan.check(classes);
        assertTrue(problems.isEmpty(), () -> problems.size() + " reference(s) of RCP classes to packages the"
                + " pruned wrapper no longer carries or that the RCP must not use (T144):\n  "
                + String.join("\n  ", problems));
        LOGGER.info("T144 scan: {} production classes of the RCP modules, no reference to {} nor, outside {}, to {}",
                classes.size(), DENIED_PACKAGES, PROGRESS_MODULE, IPED_APP);
    }

    // ------------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------------

    @Test
    void theGuardFailsOnAWrapperWithPrunedJarsOrWithoutKeptOnes() throws IOException {
        List<String> classPath = new ArrayList<>();
        for (Rule kept : KEPT) {
            classPath.add("lib/" + sample(kept));
        }
        Manifest clean = manifest(classPath, "iped.engine;x-internal:=true,org.apache.lucene.index;x-internal:=true");
        assertEquals(List.of(), Guard.check("fixture", classPath, clean), "a wrapper with exactly the kept jars");

        List<String> dirty = new ArrayList<>(classPath);
        dirty.remove("lib/noa-libre-3.0-20190212.jar");
        dirty.addAll(List.of("lib/iped-app-4.4.0-SNAPSHOT-classes.jar", "lib/officebean-7.2.2.jar", "lib/swt-4.527.jar",
                "lib/neo4j-java-driver-5.26.0.jar", "lib/netty-tcnative-classes-2.0.66.Final.jar",
                "lib/iped-graph-server-4.4.0-SNAPSHOT-neo4j.zip", "lib/jfreechartextensions-5d6b903557.jar"));
        Manifest stale = manifest(dirty, "iped.engine;x-internal:=true,iped.app.ui;x-internal:=true,"
                + "io.netty.util.internal.shaded.org.jctools.maps;version=\"4.4.0\"");
        List<String> problems = Guard.check("fixture", dirty, stale);
        String all = String.join("\n", problems);
        assertEquals(10, problems.size(), all);
        for (String expected : List.of("lib/iped-app-4.4.0-SNAPSHOT-classes.jar (iped-app classes jar)",
                "lib/officebean-7.2.2.jar (officebean of NOA)", "lib/swt-4.527.jar (SWT 4.527 of NOA)",
                "lib/neo4j-java-driver-5.26.0.jar (Neo4j Java Driver (Bolt client))",
                "lib/netty-tcnative-classes-2.0.66.Final.jar (Netty)",
                "lib/iped-graph-server-4.4.0-SNAPSHOT-neo4j.zip (zip of the Neo4j server stack)",
                "lib/jfreechartextensions-5d6b903557.jar (IPED JFreeChart extensions)", "no noa-libre jar",
                "exports iped.app.ui", "exports io.netty.util.internal.shaded.org.jctools.maps")) {
            assertTrue(all.contains(expected), expected + " in\n" + all);
        }
        // names close to the rules that are not pruned
        assertFalse(rule(PRUNED, "lib/eclipse-collections-api-11.1.0.jar"));
        assertFalse(rule(PRUNED, "lib/deltahex-core-0.1.3.jar"));
        assertFalse(rule(PRUNED, "lib/icepdf-core-7.0.0.jar"));
        assertFalse(rule(PRUNED, "lib/jsr305-3.0.2.jar"));
        assertFalse(rule(PRUNED, "lib/neo4j-graphdb-api-5.26.0.jar"));
        assertTrue(rule(KEPT, "lib/eclipse-collections-11.1.0.jar"));
        assertTrue(rule(KEPT, "lib/eclipse-collections-api-11.1.0.jar"));
    }

    @Test
    void theScanFindsNeo4jNoaAndIpedAppReferences() throws IOException {
        ClassRefs neo4j = read(Neo4jFixture.class);
        ClassRefs noa = read(NoaFixture.class);
        ClassRefs ipedApp = read(IpedAppFixture.class);
        List<ScannedClass> classes = List.of(new ScannedClass("iped.rcp.core", neo4j),
                new ScannedClass("iped.rcp.viewers", noa), new ScannedClass(PROGRESS_MODULE, ipedApp),
                new ScannedClass("iped.rcp.views", ipedApp));
        List<String> problems = Scan.check(classes);
        String all = String.join("\n", problems);
        assertTrue(all.contains(neo4j.name() + " -> org/neo4j/graphdb/Label"), all);
        assertTrue(all.contains(noa.name() + " -> \"ag.ion.bion.officelayer.application.IOfficeApplication\""), all);
        assertTrue(all.contains("iped.rcp.views: " + ipedApp.name() + " -> iped/app/bootstrap/Bootstrap"), all);
        assertFalse(all.contains(PROGRESS_MODULE + ":"), "the progress module may name iped-app: " + all);
        assertEquals(3, problems.size(), all);
    }

    /** References a type of the graph API (dormant in the wrapper; no RCP class may use it). */
    static final class Neo4jFixture {
        static Class<?> type() {
            return org.neo4j.graphdb.Label.class;
        }
    }

    /** Names a NOA class in a string (reflection). */
    static final class NoaFixture {
        static String name() {
            return "ag.ion.bion.officelayer.application.IOfficeApplication";
        }
    }

    /** References a type of iped-app (the classes jar is in the class path of this harness only). */
    static final class IpedAppFixture {
        static Class<?> type() {
            return iped.app.bootstrap.Bootstrap.class;
        }
    }

    private static ClassRefs read(Class<?> fixture) throws IOException {
        String resource = fixture.getName().substring(fixture.getPackageName().length() + 1) + ".class";
        try (InputStream in = fixture.getResourceAsStream(resource)) {
            assertTrue(in != null, () -> resource + " not found");
            return ConstantPoolReader.read(in.readAllBytes());
        }
    }

    private static boolean rule(List<Rule> rules, String entry) {
        return rules.stream().anyMatch(r -> r.matches(entry));
    }

    /** A file name each kept rule accepts, as the bundle plugin names the jar. */
    private static String sample(Rule kept) {
        return switch (kept.label()) {
        case "noa-libre" -> "noa-libre-3.0-20190212.jar";
        case "com.ice registry" -> "registry-3.1.3.jar";
        case "UNO runtime" -> "libreoffice-7.2.2.jar";
        case "GeoTools of the GeofileParser" -> "gt-main-19.2.jar";
        default -> kept.label().replace(' ', '-') + "-1.0.jar";
        };
    }

    private static Manifest manifest(List<String> classPath, String exports) {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.putValue(Constants.BUNDLE_SYMBOLICNAME, WRAPPER);
        main.putValue(Constants.BUNDLE_CLASSPATH, ".," + String.join(",", classPath));
        main.putValue(Constants.EXPORT_PACKAGE, exports);
        return manifest;
    }

    // ------------------------------------------------------------------------
    // the guard and the scan
    // ------------------------------------------------------------------------

    /** Checks the class path and the exports of one wrapper. */
    static final class Guard {

        private Guard() {
        }

        /** The entries of the {@code Bundle-ClassPath} other than the bundle root. */
        static List<String> classPath(Manifest manifest) {
            List<String> entries = new ArrayList<>();
            String value = manifest.getMainAttributes().getValue(Constants.BUNDLE_CLASSPATH);
            if (value != null) {
                for (String clause : RcpBridgeFreeProductTest.Guard.clauses(value)) {
                    int attributes = clause.indexOf(';');
                    String entry = (attributes < 0 ? clause : clause.substring(0, attributes)).strip();
                    if (!entry.isEmpty() && !entry.equals(".")) {
                        entries.add(entry);
                    }
                }
            }
            return entries;
        }

        /**
         * The problems of one wrapper: each pruned jar of its class path, each
         * kept jar it lacks and each exported package of a pruned jar.
         */
        static List<String> check(String where, List<String> classPath, Manifest manifest) {
            List<String> problems = new ArrayList<>();
            for (String entry : classPath) {
                for (Rule pruned : PRUNED) {
                    if (pruned.matches(entry)) {
                        problems.add(where + ": pruned jar in the Bundle-ClassPath: " + entry + " (" + pruned.label()
                                + ")");
                    }
                }
            }
            for (Rule kept : KEPT) {
                if (classPath.stream().noneMatch(kept::matches)) {
                    problems.add(where + ": no " + kept.label() + " jar in the Bundle-ClassPath");
                }
            }
            String exports = manifest.getMainAttributes().getValue(Constants.EXPORT_PACKAGE);
            Set<String> packages = new TreeSet<>();
            if (exports != null) {
                for (String clause : RcpBridgeFreeProductTest.Guard.clauses(exports)) {
                    int semicolon = clause.indexOf(';');
                    packages.add((semicolon < 0 ? clause : clause.substring(0, semicolon)).strip());
                }
            }
            for (String exported : packages) {
                for (String prefix : PRUNED_EXPORTS) {
                    if (exported.equals(prefix) || exported.startsWith(prefix + '.')) {
                        problems.add(where + ": " + WRAPPER + " exports " + exported);
                    }
                }
            }
            return problems;
        }

        static String report(List<String> problems) {
            return problems.size() + " problem(s) of the pruned wrapper (T144):\n  " + String.join("\n  ", problems);
        }
    }

    /** The scan of the task over production classes of the RCP modules. */
    static final class Scan {

        private Scan() {
        }

        static List<String> check(List<ScannedClass> classes) {
            List<String> problems = new ArrayList<>();
            for (ScannedClass scanned : classes) {
                ClassRefs refs = scanned.refs();
                Set<String> found = new TreeSet<>();
                for (String type : refs.types()) {
                    if (denied(type) || (!PROGRESS_MODULE.equals(scanned.module()) && type.startsWith(IPED_APP))) {
                        found.add(type);
                    }
                }
                for (String member : refs.members()) {
                    String owner = member.substring(0, member.indexOf('#'));
                    if (denied(owner)) {
                        found.add(owner);
                    }
                }
                for (String value : refs.strings()) {
                    if (DENIED_PACKAGES.stream()
                            .anyMatch(p -> value.contains(p) || value.contains(p.replace('/', '.')))) {
                        found.add('"' + value + '"');
                    }
                }
                for (String target : found) {
                    problems.add(scanned.module() + ": " + refs.name() + " -> " + target);
                }
            }
            return problems;
        }

        private static boolean denied(String type) {
            return DENIED_PACKAGES.stream().anyMatch(type::startsWith);
        }
    }
}
