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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * T206 graph guard (decision DS-08 of the user, 2026-12-08: no graph in the
 * RCP GUI of this release; inventory GR-01..GR-18, divergence DV-104): the
 * product this reactor materializes ({@link MaterializedProduct}, every
 * platform) carries no part of the graph of communications.
 * <ul>
 * <li>No bundle of the {@code plugins} folder holds the class
 * {@value #GRAPH_PART_CLASS} (nor a nested class of it).</li>
 * <li>The {@code Application.e4xmi} of {@value #APP_BUNDLE} names neither the
 * part {@value #GRAPH_PART_ID} nor its class.</li>
 * <li>No graph jar is a top-level entry of {@code plugins} or an entry of the
 * {@code Bundle-ClassPath} of the engine wrapper {@value #WRAPPER}, unless the
 * baseline {@value #BASELINE} accepts it. A graph jar carries the
 * {@code META-INF/maven/<groupId>/<artifactId>/pom.properties} of a group in
 * {@link #NEO4J_GROUPS}, or has a name of {@link #NAME_RULES}
 * ({@code iped-graph-server-*}, {@code kharon-*}).</li>
 * </ul>
 * The baseline only shrinks, like the allowlist of the toolkit guard
 * ({@link RcpToolkitFreeBytecodeTest}, T121): an entry that matches no jar of
 * a platform fails the test. It started with the Neo4j, server and Kharon jars
 * the wrapper embedded then, and task T144 shrank it to
 * {@code neo4j-graphdb-api} and its dependencies, which stay dormant in the
 * wrapper until feature 010 (variant A of DS-08); the Bolt client, the server
 * zip and Kharon left the wrapper with it ({@link WrapperPruneProductTest}).
 *
 * <p>
 * Without the materialized product (a run outside the reactor build) the
 * product leg is skipped; the fixture legs below always run, and one of them
 * shows that the guard fails on a product holding an {@code org.neo4j} jar
 * outside the baseline.
 */
class RcpGraphFreeProductTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(RcpGraphFreeProductTest.class);

    /** Baseline resource, next to this class. */
    static final String BASELINE = "graph-free-baseline.txt";

    /** The part of the graph that left the e4 model in T206. */
    static final String GRAPH_PART_ID = "iped.rcp.specialized.part.graph";

    /** The class of that part, as an internal name. */
    static final String GRAPH_PART_CLASS = "iped/rcp/specialized/parts/GraphPart";

    /** The engine wrapper, whose class path entries are scanned. */
    static final String WRAPPER = "iped.rcp.libs";

    /** The bundle of the application model. */
    static final String APP_BUNDLE = "iped.rcp.app";

    /** Location of a finding: a top-level entry of {@code plugins}. */
    static final String WHERE_PLUGINS = "plugins";

    /** Maven groups of the Neo4j jars. */
    static final Set<String> NEO4J_GROUPS = Set.of("org.neo4j", "org.neo4j.driver");

    /** Name rules of the other graph files, as the baseline writes them. */
    static final List<String> NAME_RULES = List.of("iped-graph-server-*", "kharon-*");

    private static final Pattern POM_PROPERTIES = Pattern.compile("META-INF/maven/([^/]+)/([^/]+)/pom\\.properties");

    @Test
    void theMaterializedProductHasNoGraphOutsideTheBaseline() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assertFalse(folders.isEmpty(), "no plugins folder under " + root);
        Baseline baseline = Baseline.load();
        assertEquals(List.of(), baseline.errors(), "malformed lines in " + BASELINE);

        List<String> problems = new ArrayList<>();
        Set<String> found = new TreeSet<>();
        for (Path plugins : folders) {
            String platform = root.relativize(plugins).toString().replace('\\', '/');
            problems.addAll(Guard.check(plugins, baseline, platform));
            for (Finding finding : Scan.graphJars(plugins)) {
                found.add(finding.key());
            }
        }
        assertTrue(problems.isEmpty(), () -> Guard.report(problems));
        LOGGER.info("T206 graph guard: {} platform(s) of the materialized product, no {} class, no {} in the"
                + " model, {} graph jar(s), all in the {} entries of the baseline: {}", folders.size(),
                GRAPH_PART_CLASS, GRAPH_PART_ID, found.size(), baseline.entries().size(), found);
    }

    // ------------------------------------------------------------------------
    // Scan of a plugins folder
    // ------------------------------------------------------------------------

    /**
     * A graph jar: where it was found ({@value #WHERE_PLUGINS} or
     * {@value #WRAPPER}), what it is ({@code <groupId>:<artifactId>} or a name
     * rule) and the file, relative to the plugins folder.
     */
    record Finding(String where, String what, String file) {

        /** The baseline key of the finding. */
        String key() {
            return where + " -> " + what;
        }
    }

    /** Reads the graph content of the {@code plugins} folder of one platform. */
    static final class Scan {

        private Scan() {
        }

        /**
         * The graph jars among the top-level entries of {@code plugins} and the
         * entries of the {@code Bundle-ClassPath} of the wrapper, in this order.
         */
        static List<Finding> graphJars(Path plugins) throws IOException {
            List<Finding> findings = new ArrayList<>();
            for (Path entry : list(plugins)) {
                String name = entry.getFileName().toString();
                if (Files.isDirectory(entry)) {
                    findings.addAll(classify(WHERE_PLUGINS, name, name, folderGroups(entry)));
                } else if (isArchive(name)) {
                    findings.addAll(classify(WHERE_PLUGINS, name, name, archiveGroups(entry)));
                }
            }
            Path wrapper = wrapper(plugins);
            if (wrapper != null) {
                String bundle = wrapper.getFileName().toString();
                if (Files.isDirectory(wrapper)) {
                    for (String entry : classPath(manifestOfFolder(wrapper))) {
                        Path file = wrapper.resolve(entry);
                        Set<String> groups = Files.isRegularFile(file) ? archiveGroups(file) : Set.of();
                        findings.addAll(classify(WRAPPER, fileName(entry), bundle + "/" + entry, groups));
                    }
                } else {
                    try (ZipFile jar = new ZipFile(wrapper.toFile())) {
                        for (String entry : classPath(manifestOfJar(jar))) {
                            ZipEntry nested = jar.getEntry(entry);
                            Set<String> groups = Set.of();
                            if (nested != null) {
                                try (InputStream in = jar.getInputStream(nested)) {
                                    groups = streamGroups(in);
                                }
                            }
                            findings.addAll(classify(WRAPPER, fileName(entry), bundle + "!/" + entry, groups));
                        }
                    }
                }
            }
            return findings;
        }

        /** The bundles of {@code plugins} that hold the graph part class or a nested class of it. */
        static List<String> graphPartClasses(Path plugins) throws IOException {
            List<String> holders = new ArrayList<>();
            String outer = GRAPH_PART_CLASS + ".class";
            String nestedPrefix = GRAPH_PART_CLASS + "$";
            for (Path entry : list(plugins)) {
                String name = entry.getFileName().toString();
                if (Files.isDirectory(entry)) {
                    Path classFile = entry.resolve(outer);
                    Path folder = classFile.getParent();
                    boolean nested = false;
                    if (Files.isDirectory(folder)) {
                        try (Stream<Path> files = Files.list(folder)) {
                            nested = files.anyMatch(f -> f.getFileName().toString()
                                    .startsWith(nestedPrefix.substring(nestedPrefix.lastIndexOf('/') + 1)));
                        }
                    }
                    if (Files.exists(classFile) || nested) {
                        holders.add(name);
                    }
                } else if (name.endsWith(".jar")) {
                    try (ZipFile jar = new ZipFile(entry.toFile())) {
                        if (jar.stream().map(ZipEntry::getName)
                                .anyMatch(n -> n.equals(outer) || n.startsWith(nestedPrefix))) {
                            holders.add(name);
                        }
                    }
                }
            }
            return holders;
        }

        /**
         * What the {@code Application.e4xmi} of the application bundle says of
         * the graph part: the lines naming its id or its class.
         */
        static List<String> modelGraphLines(Path plugins) throws IOException {
            Path app = MaterializedProduct.bundle(plugins, APP_BUNDLE);
            String model;
            if (Files.isDirectory(app)) {
                model = Files.readString(app.resolve("Application.e4xmi"), StandardCharsets.UTF_8);
            } else {
                try (ZipFile jar = new ZipFile(app.toFile())) {
                    ZipEntry entry = jar.getEntry("Application.e4xmi");
                    if (entry == null) {
                        throw new AssertionError("no Application.e4xmi in " + app);
                    }
                    try (InputStream in = jar.getInputStream(entry)) {
                        model = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            }
            String graphClass = GRAPH_PART_CLASS.replace('/', '.');
            List<String> lines = new ArrayList<>();
            for (String line : model.split("\\R")) {
                if (line.contains(GRAPH_PART_ID) || line.contains(graphClass)) {
                    lines.add(line.trim());
                }
            }
            return lines;
        }

        /** The findings of one file: its Neo4j groups and the name rules it matches. */
        private static List<Finding> classify(String where, String name, String file, Set<String> pomGroups) {
            List<Finding> findings = new ArrayList<>();
            for (String groupArtifact : pomGroups) {
                findings.add(new Finding(where, groupArtifact, file));
            }
            for (String rule : NAME_RULES) {
                String prefix = rule.substring(0, rule.length() - 2);
                // a bundle of the plugins folder is named <symbolic name>_<version>
                if (name.startsWith(prefix + "-") || name.startsWith(prefix + "_")) {
                    findings.add(new Finding(where, rule, file));
                }
            }
            return findings;
        }

        /** The {@code <groupId>:<artifactId>} of the Neo4j groups an archive carries. */
        private static Set<String> archiveGroups(Path archive) throws IOException {
            try (ZipFile zip = new ZipFile(archive.toFile())) {
                Set<String> groups = new TreeSet<>();
                zip.stream().map(ZipEntry::getName).forEach(n -> addGroup(n, groups));
                return groups;
            } catch (java.util.zip.ZipException e) {
                // not a zip: no Maven metadata
                return Set.of();
            }
        }

        /** Same as {@link #archiveGroups}, for an archive nested in a jar. */
        private static Set<String> streamGroups(InputStream in) throws IOException {
            Set<String> groups = new TreeSet<>();
            ZipInputStream zip = new ZipInputStream(in);
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                addGroup(entry.getName(), groups);
            }
            return groups;
        }

        /** Same as {@link #archiveGroups}, for a bundle folder (its own Maven metadata). */
        private static Set<String> folderGroups(Path folder) throws IOException {
            Path maven = folder.resolve("META-INF").resolve("maven");
            Set<String> groups = new TreeSet<>();
            if (Files.isDirectory(maven)) {
                try (Stream<Path> files = Files.walk(maven)) {
                    files.forEach(f -> addGroup(folder.relativize(f).toString().replace('\\', '/'), groups));
                }
            }
            return groups;
        }

        private static void addGroup(String entryName, Set<String> groups) {
            Matcher m = POM_PROPERTIES.matcher(entryName);
            if (m.matches() && NEO4J_GROUPS.contains(m.group(1))) {
                groups.add(m.group(1) + ":" + m.group(2));
            }
        }

        private static boolean isArchive(String name) {
            return name.endsWith(".jar") || name.endsWith(".zip");
        }

        /** The entry of the wrapper in {@code plugins}, or null when there is none. */
        private static Path wrapper(Path plugins) throws IOException {
            List<Path> wrappers = new ArrayList<>();
            for (Path entry : list(plugins)) {
                if (entry.getFileName().toString().startsWith(WRAPPER + "_")) {
                    wrappers.add(entry);
                }
            }
            if (wrappers.size() > 1) {
                throw new AssertionError("more than one " + WRAPPER + " in " + plugins + ": " + wrappers);
            }
            return wrappers.isEmpty() ? null : wrappers.get(0);
        }

        private static Manifest manifestOfFolder(Path bundle) throws IOException {
            try (InputStream in = Files.newInputStream(bundle.resolve("META-INF").resolve("MANIFEST.MF"))) {
                return new Manifest(in);
            }
        }

        private static Manifest manifestOfJar(ZipFile jar) throws IOException {
            ZipEntry entry = jar.getEntry("META-INF/MANIFEST.MF");
            if (entry == null) {
                return new Manifest();
            }
            try (InputStream in = jar.getInputStream(entry)) {
                return new Manifest(in);
            }
        }

        /** The entries of the {@code Bundle-ClassPath} other than the bundle root. */
        private static List<String> classPath(Manifest manifest) {
            List<String> entries = new ArrayList<>();
            String value = manifest.getMainAttributes().getValue(Constants.BUNDLE_CLASSPATH);
            if (value != null) {
                for (String part : value.split(",")) {
                    String entry = part.trim();
                    int attributes = entry.indexOf(';');
                    if (attributes >= 0) {
                        entry = entry.substring(0, attributes).trim();
                    }
                    if (!entry.isEmpty() && !entry.equals(".")) {
                        entries.add(entry);
                    }
                }
            }
            return entries;
        }

        private static String fileName(String entry) {
            return entry.substring(entry.lastIndexOf('/') + 1);
        }

        private static List<Path> list(Path folder) throws IOException {
            try (Stream<Path> entries = Files.list(folder)) {
                return entries.sorted().toList();
            }
        }
    }

    // ------------------------------------------------------------------------
    // Baseline and guard
    // ------------------------------------------------------------------------

    /** One line of the baseline. */
    record Entry(int line, String where, String what, String reason) {

        String key() {
            return where + " -> " + what;
        }

        @Override
        public String toString() {
            return "line " + line + ": " + key() + " ; " + reason;
        }
    }

    /** The parsed baseline: its entries and the lines it could not read. */
    record Baseline(List<Entry> entries, List<String> errors) {

        private static final Pattern LINE = Pattern.compile("(\\S+)\\s*->\\s*(\\S+)\\s*;\\s*(.+)");
        private static final Pattern GROUP_ARTIFACT = Pattern.compile("([A-Za-z0-9_.\\-]+):([A-Za-z0-9_.\\-]+)");

        static Baseline load() throws IOException {
            try (InputStream in = RcpGraphFreeProductTest.class.getResourceAsStream(BASELINE)) {
                if (in == null) {
                    throw new IOException("baseline resource not found: " + BASELINE);
                }
                return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
            }
        }

        static Baseline parse(List<String> lines) {
            List<Entry> entries = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            Set<String> keys = new LinkedHashSet<>();
            for (int i = 0; i < lines.size(); i++) {
                String text = lines.get(i).strip();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                Matcher m = LINE.matcher(text);
                if (!m.matches()) {
                    errors.add("line " + (i + 1) + ": expected '<where> -> <what> ; <reason>': " + text);
                    continue;
                }
                String where = m.group(1);
                String what = m.group(2);
                String reason = m.group(3).strip();
                if (!where.equals(WHERE_PLUGINS) && !where.equals(WRAPPER)) {
                    errors.add("line " + (i + 1) + ": <where> must be " + WHERE_PLUGINS + " or " + WRAPPER + ": "
                            + text);
                    continue;
                }
                Matcher ga = GROUP_ARTIFACT.matcher(what);
                boolean neo4j = ga.matches() && NEO4J_GROUPS.contains(ga.group(1));
                if (!neo4j && !NAME_RULES.contains(what)) {
                    errors.add("line " + (i + 1) + ": <what> must be <groupId>:<artifactId> of " + NEO4J_GROUPS
                            + " or one of " + NAME_RULES + ": " + text);
                    continue;
                }
                if (reason.contains(";")) {
                    errors.add("line " + (i + 1) + ": the reason has a ';': " + text);
                    continue;
                }
                Entry entry = new Entry(i + 1, where, what, reason);
                if (!keys.add(entry.key())) {
                    errors.add("line " + (i + 1) + ": duplicate entry: " + text);
                    continue;
                }
                entries.add(entry);
            }
            return new Baseline(List.copyOf(entries), List.copyOf(errors));
        }
    }

    /** Checks one plugins folder against the baseline. */
    static final class Guard {

        private Guard() {
        }

        /**
         * The problems of the {@code plugins} folder of one platform: the
         * graph part class, the graph part in the model, each graph jar outside
         * the baseline and each baseline entry that matches no jar.
         */
        static List<String> check(Path plugins, Baseline baseline, String platform) throws IOException {
            List<String> problems = new ArrayList<>();
            for (String bundle : Scan.graphPartClasses(plugins)) {
                problems.add(platform + ": the bundle " + bundle + " holds " + GRAPH_PART_CLASS);
            }
            for (String line : Scan.modelGraphLines(plugins)) {
                problems.add(platform + ": the Application.e4xmi of " + APP_BUNDLE + " names the graph part: " + line);
            }
            Map<String, List<String>> found = new TreeMap<>();
            for (Finding finding : Scan.graphJars(plugins)) {
                found.computeIfAbsent(finding.key(), k -> new ArrayList<>()).add(finding.file());
            }
            Set<String> listed = new LinkedHashSet<>();
            for (Entry entry : baseline.entries()) {
                listed.add(entry.key());
                if (!found.containsKey(entry.key())) {
                    problems.add(platform + ": the baseline entry matches no jar (the list only shrinks: remove it)"
                            + " - " + entry);
                }
            }
            for (Map.Entry<String, List<String>> jar : found.entrySet()) {
                if (!listed.contains(jar.getKey())) {
                    problems.add(platform + ": graph jar outside the baseline: " + jar.getKey() + " " + jar.getValue());
                }
            }
            return problems;
        }

        static String report(List<String> problems) {
            return problems.size() + " problem(s) of the graph guard (T206, decision DS-08; " + BASELINE + "):\n  "
                    + String.join("\n  ", problems);
        }
    }

    // ------------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------------

    /** The guard over small product folders written by the tests. */
    @Nested
    class Fixtures {

        private static final String CLEAN_MODEL = "<application:Application elementId=\"iped.rcp.app\">\n"
                + "  <children elementId=\"iped.rcp.specialized.part.map\""
                + " contributionURI=\"bundleclass://iped.rcp.specialized/iped.rcp.specialized.parts.MapPart\"/>\n"
                + "</application:Application>\n";

        @TempDir
        Path work;

        /**
         * The Aceite fixture: every jar of the real baseline, which the guard
         * then accepts, and once more with an {@code org.neo4j} jar outside it,
         * which fails the guard naming that jar only.
         */
        @Test
        void aNeo4jJarOutsideTheRealBaselineFails() throws IOException {
            Baseline baseline = Baseline.load();
            assertEquals(List.of(), baseline.errors());
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            List<String> classPath = new ArrayList<>();
            Path wrapper = Files.createDirectories(plugins.resolve(WRAPPER + "_1.0.0"));
            for (Entry entry : baseline.entries()) {
                assertEquals(WRAPPER, entry.where(), "the baseline lists jars of the wrapper only: " + entry);
                String file;
                if (entry.what().endsWith("*")) {
                    String prefix = entry.what().substring(0, entry.what().length() - 1);
                    file = "lib/" + prefix + "1.0" + (prefix.startsWith("iped-graph-server") ? "-neo4j.zip" : ".jar");
                    zip(wrapper.resolve(file), Map.of("README", "fixture"));
                } else {
                    String[] ga = entry.what().split(":");
                    file = "lib/" + ga[1] + "-1.0.jar";
                    zip(wrapper.resolve(file), Map.of(pomProperties(ga[0], ga[1]), "version=1.0\n"));
                }
                classPath.add(file);
            }
            classPath.add("lib/commons-text-1.0.jar");
            zip(wrapper.resolve("lib/commons-text-1.0.jar"),
                    Map.of(pomProperties("org.apache.commons", "commons-text"), "version=1.0\n"));
            writeManifest(wrapper, classPath);
            appBundle(plugins, CLEAN_MODEL);

            assertEquals(List.of(), Guard.check(plugins, baseline, "fixture"),
                    "the fixture holds exactly the jars of the baseline");

            zip(wrapper.resolve("lib/neo4j-kernel-1.0.jar"),
                    Map.of(pomProperties("org.neo4j", "neo4j-kernel"), "version=1.0\n"));
            classPath.add("lib/neo4j-kernel-1.0.jar");
            writeManifest(wrapper, classPath);
            List<String> problems = Guard.check(plugins, baseline, "fixture");
            assertEquals(1, problems.size(), () -> Guard.report(problems));
            assertTrue(problems.get(0).contains("graph jar outside the baseline: " + WRAPPER + " -> org.neo4j:neo4j-kernel")
                    && problems.get(0).contains("lib/neo4j-kernel-1.0.jar"), problems.get(0));
        }

        /** An entry of the baseline without its jar fails, naming the line: the list only shrinks. */
        @Test
        void aBaselineEntryWithoutItsJarFails() throws IOException {
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            Path wrapper = Files.createDirectories(plugins.resolve(WRAPPER + "_1.0.0"));
            zip(wrapper.resolve("lib/neo4j-graphdb-api-1.0.jar"),
                    Map.of(pomProperties("org.neo4j", "neo4j-graphdb-api"), "version=1.0\n"));
            writeManifest(wrapper, List.of("lib/neo4j-graphdb-api-1.0.jar"));
            appBundle(plugins, CLEAN_MODEL);
            Baseline baseline = Baseline.parse(List.of("# fixture",
                    WRAPPER + " -> org.neo4j:neo4j-graphdb-api ; graph API",
                    WRAPPER + " -> kharon-* ; Swing graph library"));
            assertEquals(List.of(), baseline.errors());

            List<String> problems = Guard.check(plugins, baseline, "fixture");
            assertEquals(1, problems.size(), () -> Guard.report(problems));
            assertTrue(problems.get(0).contains("matches no jar") && problems.get(0).contains("line 3")
                    && problems.get(0).contains("kharon-*"), problems.get(0));
        }

        /**
         * The graph part class in a bundle (also as a nested class only) and
         * the graph part in the model fail; a top-level bundle of a Neo4j group
         * and the name rules are found in the plugins folder and in a wrapper
         * jar (the jar shape the product had before T204).
         */
        @Test
        void theGraphPartTopLevelBundlesAndTheNameRulesAreFound() throws IOException {
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            zip(plugins.resolve("iped.rcp.specialized_1.0.0.jar"),
                    Map.of(GRAPH_PART_CLASS + ".class", "", "iped/rcp/specialized/parts/MapPart.class", ""));
            Path folderBundle = Files.createDirectories(
                    plugins.resolve("iped.rcp.other_1.0.0").resolve("iped/rcp/specialized/parts"));
            Files.writeString(folderBundle.resolve("GraphPart$1.class"), "");
            zip(plugins.resolve("org.neo4j.driver_5.0.0.jar"),
                    Map.of(pomProperties("org.neo4j.driver", "neo4j-java-driver"), "version=5.0\n"));
            zip(plugins.resolve("kharon_0.1.6.jar"), Map.of("org/kharon/Graph.class", ""));
            appBundle(plugins, CLEAN_MODEL.replace("</application:Application>",
                    "  <children elementId=\"" + GRAPH_PART_ID + "\" contributionURI=\"bundleclass://iped.rcp."
                            + "specialized/iped.rcp.specialized.parts.GraphPart\"/>\n</application:Application>"));
            Map<String, String> wrapperEntries = new TreeMap<>();
            wrapperEntries.put("META-INF/MANIFEST.MF", manifestText(List.of("lib/kharon-0.1.6.jar",
                    "lib/iped-graph-server-1.0-neo4j.zip", "lib/annotations-1.0.jar")));
            wrapperEntries.put("lib/kharon-0.1.6.jar", "");
            wrapperEntries.put("lib/iped-graph-server-1.0-neo4j.zip", "");
            wrapperEntries.put("lib/annotations-1.0.jar", "");
            zip(plugins.resolve(WRAPPER + "_1.0.0.jar"), wrapperEntries);
            // the nested jars of a wrapper jar are read from its entries: a real one for annotations
            rewriteNestedJar(plugins.resolve(WRAPPER + "_1.0.0.jar"), "lib/annotations-1.0.jar",
                    pomProperties("org.neo4j", "annotations"));

            List<String> found = Scan.graphJars(plugins).stream().map(f -> f.key() + " " + f.file()).toList();
            assertEquals(List.of(WHERE_PLUGINS + " -> kharon-* kharon_0.1.6.jar",
                    WHERE_PLUGINS + " -> org.neo4j.driver:neo4j-java-driver org.neo4j.driver_5.0.0.jar",
                    WRAPPER + " -> kharon-* " + WRAPPER + "_1.0.0.jar!/lib/kharon-0.1.6.jar",
                    WRAPPER + " -> iped-graph-server-* " + WRAPPER + "_1.0.0.jar!/lib/iped-graph-server-1.0-neo4j.zip",
                    WRAPPER + " -> org.neo4j:annotations " + WRAPPER + "_1.0.0.jar!/lib/annotations-1.0.jar"), found);
            assertEquals(List.of("iped.rcp.other_1.0.0", "iped.rcp.specialized_1.0.0.jar"),
                    Scan.graphPartClasses(plugins));

            List<String> problems = Guard.check(plugins, Baseline.parse(List.of()), "fixture");
            assertEquals(2 + 1 + found.size(), problems.size(), () -> Guard.report(problems));
            assertTrue(problems.stream().anyMatch(p -> p.contains("names the graph part")), problems::toString);
        }

        /** Malformed lines of the baseline are reported with their numbers. */
        @Test
        void malformedBaselineLinesAreReported() {
            Baseline baseline = Baseline.parse(List.of(
                    WRAPPER + " -> org.neo4j:neo4j-common ; dependency of the graph API",
                    WRAPPER + " org.neo4j:neo4j-unsafe ; no arrow",
                    "lib -> org.neo4j:neo4j-unsafe ; unknown place",
                    WRAPPER + " -> org.apache.commons:commons-text ; not a Neo4j group",
                    WRAPPER + " -> neo4j-* ; not a name rule",
                    WRAPPER + " -> org.neo4j:neo4j-common ; duplicate",
                    WRAPPER + " -> kharon-* ; Swing graph library ; extra"));
            assertEquals(1, baseline.entries().size(), baseline::toString);
            List<String> errors = baseline.errors();
            assertEquals(6, errors.size(), errors::toString);
            for (int line = 2; line <= 7; line++) {
                String number = "line " + line + ":";
                assertTrue(errors.stream().anyMatch(e -> e.startsWith(number)), number + " " + errors);
            }
        }

        private void appBundle(Path plugins, String model) throws IOException {
            zip(plugins.resolve(APP_BUNDLE + "_1.0.0.jar"), Map.of("Application.e4xmi", model));
        }

        private static String pomProperties(String group, String artifact) {
            return "META-INF/maven/" + group + "/" + artifact + "/pom.properties";
        }

        private static void writeManifest(Path bundle, List<String> classPath) throws IOException {
            Path file = Files.createDirectories(bundle.resolve("META-INF")).resolve("MANIFEST.MF");
            Files.writeString(file, manifestText(classPath), StandardCharsets.UTF_8);
        }

        private static String manifestText(List<String> classPath) throws IOException {
            Manifest manifest = new Manifest();
            Attributes main = manifest.getMainAttributes();
            main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
            main.putValue(Constants.BUNDLE_SYMBOLICNAME, WRAPPER);
            main.putValue(Constants.BUNDLE_CLASSPATH, ".," + String.join(",", classPath));
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            manifest.write(out);
            return out.toString(StandardCharsets.UTF_8);
        }

        /** Writes a zip with the given entries (UTF-8 text). */
        private static void zip(Path file, Map<String, String> entries) throws IOException {
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new JarOutputStream(out)) {
                for (Map.Entry<String, String> entry : new TreeMap<>(entries).entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
        }

        /** Replaces an entry of a jar with a nested jar holding one (empty) file. */
        private static void rewriteNestedJar(Path jar, String entryName, String nestedFile) throws IOException {
            java.io.ByteArrayOutputStream nested = new java.io.ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(nested)) {
                zip.putNextEntry(new ZipEntry(nestedFile));
                zip.closeEntry();
            }
            Map<String, byte[]> entries = new TreeMap<>();
            try (ZipFile in = new ZipFile(jar.toFile())) {
                for (ZipEntry entry : java.util.Collections.list(in.entries())) {
                    try (InputStream data = in.getInputStream(entry)) {
                        entries.put(entry.getName(), data.readAllBytes());
                    }
                }
            }
            entries.put(entryName, nested.toByteArray());
            try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
                for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
        }
    }
}
