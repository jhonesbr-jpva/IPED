package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Constants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * T161 license guard (findings C2/C3 of the analysis of 2026-11-29; decision
 * DS-12 (b) of the user, 2026-12-08): every piece of third-party content of
 * the product this reactor materializes ({@link MaterializedProduct}, every
 * platform) has an entry in {@value #THIRD_PARTY}, or is a known gap of the
 * baseline {@value #BASELINE}.
 * <ul>
 * <li>Bundles: every entry of the {@code plugins} folder, by its
 * {@code Bundle-SymbolicName}.</li>
 * <li>Jars: every entry of the {@code Bundle-ClassPath} of an
 * {@value #OWN_BUNDLES}* bundle (today {@code iped.rcp.libs} and
 * {@code iped.rcp.sleuthkit}, folders since T204: the manifest is
 * {@code <folder>/META-INF/MANIFEST.MF}) and every other archive embedded in
 * one outside a {@value #VENDOR} folder, by its name without the version
 * ({@link JarNames}).</li>
 * <li>Assets: every child of a {@value #VENDOR} folder of an
 * {@value #OWN_BUNDLES}* bundle, where third-party web content embedded in a
 * bundle always lives (the pdf.js of T136 in {@code iped.rcp.viewers}, the
 * Leaflet and the GoogleMutant of T137 in {@code iped.rcp.specialized}).</li>
 * </ul>
 * The map {@value #MAP} gives each item the title of its entry in
 * {@value #THIRD_PARTY} ({@link CoverageMap}: by bundle symbolic name or
 * prefix, by jar name, or by {@code asset:<bsn>/<path>}); the value
 * {@value #OWN} marks the code of this repository. An item without a line
 * there must be in the baseline, which only shrinks, like the allowlist of the
 * toolkit guard ({@link RcpToolkitFreeBytecodeTest}, T121) and the baseline of
 * the graph guard ({@link RcpGraphFreeProductTest}, T206): an entry that
 * matches nothing in the product, or whose item gained a line in the map, fails
 * the test until it is deleted. The baseline holds the gaps the guard saw when
 * it was created, the jars of {@code lib/} without an entry that the wrapper
 * embeds (DS-12 (b): they stay out of feature 004 and {@code ReleaseNotes.txt}
 * cites them, T060(a)); the gaps the guard does not see (the programs of
 * {@code tools/}, the {@code plugins/} folder of the release, the phone icon of
 * the graph) are not in it, since the test would take them as entries without
 * an item.
 *
 * <p>
 * Without the materialized product (a run outside the reactor build) the
 * product leg is skipped; the leg over the real map, baseline and
 * {@value #THIRD_PARTY} and the fixture legs always run, and the fixtures show
 * that a jar, a bundle or an asset folder without a record and an obsolete
 * baseline entry fail the guard, which names them.
 */
class ThirdPartyCoverageTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ThirdPartyCoverageTest.class);

    /** Baseline resource, next to this class. */
    static final String BASELINE = "thirdparty-baseline.txt";

    /** The map of the items to the entries, relative to the repository root. */
    static final String MAP = "licenses/thirdparty-map.properties";

    /** The record of the third-party content, at the repository root. */
    static final String THIRD_PARTY = "ThirdParty.txt";

    /** Value of the map that marks the code of this repository (the license of IPED). */
    static final String OWN = "<own>";

    /** Symbolic name prefix of the bundles of this repository, whose content the guard reads. */
    static final String OWN_BUNDLES = "iped.rcp.";

    /** Location of a bundle item, in the baseline: the plugins folder. */
    static final String WHERE_PLUGINS = "plugins";

    /** The folder under which third-party content of an own bundle lives. */
    static final String VENDOR = "vendor";

    /** Prefix of the asset keys. */
    static final String ASSET = "asset:";

    /** Manifest header in which the bundle plugin lists the embedded artifacts and their coordinates. */
    static final String EMBEDDED_ARTIFACTS = "Embedded-Artifacts";

    @Test
    void everyThirdPartyItemOfTheMaterializedProductHasARecordOrABaselineEntry() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        Path repository = RepositoryFiles.root();
        assumeTrue(repository != null, THIRD_PARTY + " and " + MAP + " not found from " + System.getProperty("user.dir"));
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assertFalse(folders.isEmpty(), "no plugins folder under " + root);
        ThirdPartyEntries entries = ThirdPartyEntries.load(repository);
        assertEquals(List.of(), entries.errors(), "malformed blocks in " + THIRD_PARTY);
        CoverageMap map = CoverageMap.load(repository, entries);
        assertEquals(List.of(), map.errors(), "malformed lines in " + MAP);
        Baseline baseline = Baseline.load();
        assertEquals(List.of(), baseline.errors(), "malformed lines in " + BASELINE);

        Map<String, List<Found>> byPlatform = new TreeMap<>();
        for (Path plugins : folders) {
            byPlatform.put(root.relativize(plugins).toString().replace('\\', '/'), Scan.items(plugins));
        }
        List<String> problems = Guard.check(byPlatform, map, baseline);
        assertTrue(problems.isEmpty(), () -> Guard.report(problems));

        Map<Item, Set<String>> items = Guard.union(byPlatform).platforms();
        Map<String, Integer> counts = new TreeMap<>();
        Set<String> usedKeys = new TreeSet<>();
        for (Item item : items.keySet()) {
            Resolution resolution = map.resolve(item);
            String state = resolution == null ? "baseline" : OWN.equals(resolution.value()) ? "own" : "recorded";
            counts.merge(item.kind().name().toLowerCase(Locale.ROOT) + " " + state, 1, Integer::sum);
            if (resolution != null) {
                usedKeys.add(resolution.key());
            }
        }
        Set<String> unusedKeys = new TreeSet<>(map.keys());
        unusedKeys.removeAll(usedKeys);
        LOGGER.info("T161 license guard: {} platform(s) of the materialized product, {} item(s) {}, {} baseline"
                + " entries, {} line(s) of the map matched nothing: {}", byPlatform.size(), items.size(), counts,
                baseline.entries().size(), unusedKeys.size(), unusedKeys);
    }

    /**
     * The real files without the product: {@value #THIRD_PARTY} has no
     * malformed block, every line of the map names one of its entries (or
     * {@value #OWN}), and no baseline entry has a line in the map (it would be
     * obsolete in any product).
     */
    @Test
    void theRealMapBaselineAndRecordAreWellFormed() throws IOException {
        Path repository = RepositoryFiles.root();
        assumeTrue(repository != null, THIRD_PARTY + " and " + MAP + " not found from " + System.getProperty("user.dir"));
        ThirdPartyEntries entries = ThirdPartyEntries.load(repository);
        assertEquals(List.of(), entries.errors(), "malformed blocks in " + THIRD_PARTY);
        assertFalse(entries.titles().isEmpty(), "no entry in " + THIRD_PARTY);
        CoverageMap map = CoverageMap.load(repository, entries);
        assertEquals(List.of(), map.errors(), "malformed lines in " + MAP);
        Baseline baseline = Baseline.load();
        assertEquals(List.of(), baseline.errors(), "malformed lines in " + BASELINE);
        List<String> recorded = new ArrayList<>();
        for (Entry entry : baseline.entries()) {
            Resolution resolution = map.resolve(entry.item());
            if (resolution != null) {
                recorded.add(entry + " (" + resolution + ")");
            }
        }
        assertEquals(List.of(), recorded, "baseline entries with a line in " + MAP + ": remove them from " + BASELINE);
    }

    // ------------------------------------------------------------------------
    // Items
    // ------------------------------------------------------------------------

    /** What an item is. */
    enum Kind {
        /** A bundle of the plugins folder, keyed by its symbolic name. */
        BUNDLE,
        /** A jar embedded in an own bundle, keyed by its name without the version. */
        JAR,
        /** A child of a vendor folder of an own bundle, keyed by {@code asset:<bsn>/<path>}. */
        ASSET
    }

    /**
     * A piece of content the guard checks: what it is, where it is
     * ({@value #WHERE_PLUGINS} for a bundle, the symbolic name of the own
     * bundle that embeds a jar or holds an asset) and its key.
     */
    record Item(Kind kind, String where, String key) implements Comparable<Item> {

        private static final Comparator<Item> ORDER = Comparator.comparing(Item::id).thenComparing(Item::kind);

        /** How the baseline writes it. */
        String id() {
            return where + " -> " + key;
        }

        @Override
        public int compareTo(Item other) {
            return ORDER.compare(this, other);
        }

        @Override
        public String toString() {
            return id();
        }
    }

    /** An item found in one platform, with its file relative to the plugins folder. */
    record Found(Item item, String file) {
    }

    /** Maven coordinates of an embedded artifact, from the {@value #EMBEDDED_ARTIFACTS} header. */
    record Coordinates(String groupId, String artifactId, String version) {
    }

    /** The name of a jar without its version. */
    static final class JarNames {

        private static final Pattern VERSIONED = Pattern.compile("(.+?)-\\d.*");

        private JarNames() {
        }

        /**
         * The file name of an embedded jar without its directory, extension and
         * version: with the coordinates of the bundle plugin, the artifact id
         * followed by what comes after the version in the file name (a
         * classifier); without them, what comes before the first {@code -}
         * followed by a digit, or the whole base name.
         */
        static String withoutVersion(String path, Coordinates coordinates) {
            // a class path folder may be written with a trailing slash
            String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            String base = trimmed.substring(trimmed.lastIndexOf('/') + 1);
            String lower = base.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".jar") || lower.endsWith(".zip")) {
                base = base.substring(0, base.length() - 4);
            }
            if (coordinates != null && !coordinates.version().isEmpty() && !coordinates.artifactId().isEmpty()) {
                String prefix = coordinates.artifactId() + "-" + coordinates.version();
                if (base.startsWith(prefix)) {
                    return coordinates.artifactId() + base.substring(prefix.length());
                }
                int at = base.indexOf("-" + coordinates.version());
                if (at > 0) {
                    return base.substring(0, at) + base.substring(at + 1 + coordinates.version().length());
                }
            }
            Matcher m = VERSIONED.matcher(base);
            return m.matches() ? m.group(1) : base;
        }
    }

    /** Reads the items of the {@code plugins} folder of one platform. */
    static final class Scan {

        private Scan() {
        }

        /** The items of {@code plugins}, bundle by bundle in name order. */
        static List<Found> items(Path plugins) throws IOException {
            List<Found> found = new ArrayList<>();
            for (Path entry : list(plugins)) {
                String name = entry.getFileName().toString();
                Bundle bundle = Bundle.read(entry);
                found.add(new Found(new Item(Kind.BUNDLE, WHERE_PLUGINS, bundle.symbolicName()), name));
                if (!bundle.symbolicName().startsWith(OWN_BUNDLES)) {
                    continue;
                }
                String bsn = bundle.symbolicName();
                Map<String, Coordinates> embedded = embeddedArtifacts(bundle.manifest());
                Set<String> classPath = new LinkedHashSet<>(classPath(bundle.manifest()));
                for (String path : classPath) {
                    found.add(new Found(new Item(Kind.JAR, bsn, JarNames.withoutVersion(path, embedded.get(path))),
                            name + "/" + path));
                }
                Set<String> assets = new TreeSet<>();
                for (String path : bundle.entries()) {
                    String asset = assetOf(path);
                    if (asset != null) {
                        // an archive under a vendor folder belongs to that asset
                        assets.add(asset);
                        continue;
                    }
                    String lower = path.toLowerCase(Locale.ROOT);
                    if (!path.endsWith("/") && (lower.endsWith(".jar") || lower.endsWith(".zip"))
                            && !classPath.contains(path)) {
                        found.add(new Found(new Item(Kind.JAR, bsn, JarNames.withoutVersion(path, embedded.get(path))),
                                name + "/" + path));
                    }
                }
                for (String asset : assets) {
                    found.add(new Found(new Item(Kind.ASSET, bsn, ASSET + bsn + "/" + asset), name + "/" + asset));
                }
            }
            return found;
        }

        /**
         * The child of the first {@value #VENDOR} folder of a path (the folder
         * or file right under it), or null when the path is not under one or is
         * the vendor folder itself.
         */
        static String assetOf(String path) {
            String[] segments = segments(path);
            for (int i = 0; i < segments.length - 1; i++) {
                if (VENDOR.equals(segments[i])) {
                    return String.join("/", Arrays.copyOfRange(segments, 0, i + 2));
                }
            }
            return null;
        }

        private static String[] segments(String path) {
            String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            return trimmed.isEmpty() ? new String[0] : trimmed.split("/");
        }

        /** The entries of the {@code Bundle-ClassPath} other than the bundle root. */
        static List<String> classPath(Manifest manifest) {
            List<String> entries = new ArrayList<>();
            String value = manifest.getMainAttributes().getValue(Constants.BUNDLE_CLASSPATH);
            if (value != null) {
                for (String part : splitOutsideQuotes(value, ',')) {
                    String entry = splitOutsideQuotes(part, ';').get(0).strip();
                    if (!entry.isEmpty() && !entry.equals(".")) {
                        entries.add(entry);
                    }
                }
            }
            return entries;
        }

        /**
         * The coordinates of the embedded artifacts by their path in the
         * bundle, from {@code <path>;g="<groupId>";a="<artifactId>";v="<version>"}
         * items separated by commas.
         */
        static Map<String, Coordinates> embeddedArtifacts(Manifest manifest) {
            Map<String, Coordinates> artifacts = new HashMap<>();
            String value = manifest.getMainAttributes().getValue(EMBEDDED_ARTIFACTS);
            if (value == null) {
                return artifacts;
            }
            for (String item : splitOutsideQuotes(value, ',')) {
                List<String> parts = splitOutsideQuotes(item, ';');
                Map<String, String> attributes = new HashMap<>();
                for (String attribute : parts.subList(1, parts.size())) {
                    int equals = attribute.indexOf('=');
                    if (equals > 0) {
                        attributes.put(attribute.substring(0, equals).strip(),
                                unquote(attribute.substring(equals + 1).strip()));
                    }
                }
                artifacts.put(parts.get(0).strip(), new Coordinates(attributes.getOrDefault("g", ""),
                        attributes.getOrDefault("a", ""), attributes.getOrDefault("v", "")));
            }
            return artifacts;
        }

        private static String unquote(String text) {
            return text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")
                    ? text.substring(1, text.length() - 1)
                    : text;
        }

        private static List<String> splitOutsideQuotes(String text, char separator) {
            List<String> parts = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            boolean quoted = false;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '"') {
                    quoted = !quoted;
                }
                if (c == separator && !quoted) {
                    parts.add(current.toString());
                    current.setLength(0);
                } else {
                    current.append(c);
                }
            }
            parts.add(current.toString());
            return parts;
        }

        private static List<Path> list(Path folder) throws IOException {
            try (Stream<Path> entries = Files.list(folder)) {
                return entries.sorted().toList();
            }
        }
    }

    /** A bundle of the plugins folder: its manifest, symbolic name and entry names. */
    record Bundle(Manifest manifest, String symbolicName, List<String> entries) {

        /**
         * Reads a folder bundle (names relative to the folder, folders ending
         * with {@code /}) or a jar bundle.
         *
         * @throws AssertionError when the entry is neither, or has no manifest
         *                        or symbolic name
         */
        static Bundle read(Path entry) throws IOException {
            String name = entry.getFileName().toString();
            Manifest manifest;
            List<String> entries = new ArrayList<>();
            if (Files.isDirectory(entry)) {
                Path file = entry.resolve("META-INF").resolve("MANIFEST.MF");
                if (!Files.isRegularFile(file)) {
                    throw new AssertionError("the folder " + entry + " of the plugins folder has no manifest");
                }
                try (InputStream in = Files.newInputStream(file)) {
                    manifest = new Manifest(in);
                }
                try (Stream<Path> files = Files.walk(entry)) {
                    files.filter(f -> !f.equals(entry)).forEach(f -> entries
                            .add(entry.relativize(f).toString().replace('\\', '/') + (Files.isDirectory(f) ? "/" : "")));
                }
            } else if (name.endsWith(".jar")) {
                try (ZipFile jar = new ZipFile(entry.toFile())) {
                    ZipEntry manifestEntry = jar.getEntry("META-INF/MANIFEST.MF");
                    if (manifestEntry == null) {
                        throw new AssertionError("the jar " + entry + " of the plugins folder has no manifest");
                    }
                    try (InputStream in = jar.getInputStream(manifestEntry)) {
                        manifest = new Manifest(in);
                    }
                    jar.stream().map(ZipEntry::getName).forEach(entries::add);
                }
            } else {
                throw new AssertionError("an entry of the plugins folder that is not a bundle: " + entry);
            }
            String value = manifest.getMainAttributes().getValue(Constants.BUNDLE_SYMBOLICNAME);
            String symbolicName = value == null ? "" : value.split(";", 2)[0].strip();
            if (symbolicName.isEmpty()) {
                throw new AssertionError("no " + Constants.BUNDLE_SYMBOLICNAME + " in " + entry);
            }
            entries.sort(null);
            return new Bundle(manifest, symbolicName, entries);
        }
    }

    // ------------------------------------------------------------------------
    // The record, the map and the baseline
    // ------------------------------------------------------------------------

    /** Finds the repository root, the folder holding {@value #THIRD_PARTY} and {@value #MAP}. */
    static final class RepositoryFiles {

        private RepositoryFiles() {
        }

        /** Walks up from the working directory; null when no folder holds both files. */
        static Path root() {
            Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            while (base != null) {
                if (Files.isRegularFile(base.resolve(THIRD_PARTY)) && Files.isRegularFile(base.resolve(MAP))) {
                    return base;
                }
                base = base.getParent();
            }
            return null;
        }

        static List<String> lines(Path file) throws IOException {
            return Files.readString(file, StandardCharsets.UTF_8).lines().toList();
        }
    }

    /**
     * The entries of {@value #THIRD_PARTY}: blocks of lines separated by blank
     * lines, each entry a title (the lines before the first line that starts
     * with {@code "- "}, joined with single spaces) followed by its items;
     * blocks without an item line (the introduction and the separators) are
     * not entries.
     */
    record ThirdPartyEntries(Set<String> titles, List<String> errors) {

        static ThirdPartyEntries load(Path repository) throws IOException {
            return parse(RepositoryFiles.lines(repository.resolve(THIRD_PARTY)));
        }

        static ThirdPartyEntries parse(List<String> lines) {
            Set<String> titles = new LinkedHashSet<>();
            List<String> errors = new ArrayList<>();
            List<String> block = new ArrayList<>();
            int blockLine = 0;
            for (int i = 0; i <= lines.size(); i++) {
                String line = i < lines.size() ? lines.get(i) : "";
                if (!line.isBlank()) {
                    if (block.isEmpty()) {
                        blockLine = i + 1;
                    }
                    block.add(line);
                    continue;
                }
                if (block.isEmpty()) {
                    continue;
                }
                int firstItem = -1;
                for (int j = 0; j < block.size(); j++) {
                    if (block.get(j).strip().startsWith("- ")) {
                        firstItem = j;
                        break;
                    }
                }
                if (firstItem == 0) {
                    errors.add("line " + blockLine + ": a block starts with an item, without a title: " + block.get(0));
                } else if (firstItem > 0) {
                    String title = normalize(String.join(" ", block.subList(0, firstItem)));
                    if (!titles.add(title)) {
                        errors.add("line " + blockLine + ": a second entry with the title " + title);
                    }
                }
                block.clear();
            }
            return new ThirdPartyEntries(titles, List.copyOf(errors));
        }

        /** The text with its whitespace runs as single spaces, stripped. */
        static String normalize(String text) {
            return text.replaceAll("\\s+", " ").strip();
        }
    }

    /** The line of the map that gives an item its value. */
    record Resolution(String key, String value) {

        @Override
        public String toString() {
            return key + "=" + value;
        }
    }

    /**
     * The map {@value #MAP}: exact keys (a bundle symbolic name, a jar name
     * without its version or an {@code asset:} key) and bundle symbolic name
     * prefixes ({@code <prefix>.*}), each with the title of an entry of
     * {@value #THIRD_PARTY} or {@value #OWN}.
     */
    record CoverageMap(Map<String, String> exact, Map<String, String> prefixes, List<String> errors) {

        private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_+\\-]+(\\.[A-Za-z0-9_+\\-]+)*");
        private static final Pattern PREFIX = Pattern.compile("([A-Za-z0-9_\\-]+(\\.[A-Za-z0-9_\\-]+)*\\.)\\*");

        static CoverageMap load(Path repository, ThirdPartyEntries entries) throws IOException {
            return parse(RepositoryFiles.lines(repository.resolve(MAP)), entries.titles());
        }

        static CoverageMap parse(List<String> lines, Set<String> titles) {
            Map<String, String> exact = new LinkedHashMap<>();
            Map<String, String> prefixes = new LinkedHashMap<>();
            List<String> errors = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                String text = lines.get(i).strip();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                String where = "line " + (i + 1) + ": ";
                int equals = text.indexOf('=');
                if (equals <= 0) {
                    errors.add(where + "expected '<key>=<value>': " + text);
                    continue;
                }
                String key = text.substring(0, equals).strip();
                String value = ThirdPartyEntries.normalize(text.substring(equals + 1));
                if (!OWN.equals(value) && !titles.contains(value)) {
                    errors.add(where + "the value names no entry of " + THIRD_PARTY + " (nor is it " + OWN + "): " + text);
                    continue;
                }
                Matcher prefix = PREFIX.matcher(key);
                Map<String, String> target;
                String stored;
                if (prefix.matches()) {
                    target = prefixes;
                    stored = prefix.group(1);
                } else if (key.startsWith(ASSET) ? AssetKeys.isValid(key) : NAME.matcher(key).matches()) {
                    target = exact;
                    stored = key;
                } else {
                    errors.add(where + "the key is not a bundle symbolic name or prefix (<name>.*), a jar name or "
                            + ASSET + "<bsn>/<path of a child of " + VENDOR + "/>: " + text);
                    continue;
                }
                if (target.containsKey(stored)) {
                    errors.add(where + "a second line for the key " + key);
                    continue;
                }
                target.put(stored, value);
            }
            return new CoverageMap(exact, prefixes, List.copyOf(errors));
        }

        /**
         * The line that gives the item its value: the exact key; for a bundle
         * without one, the longest prefix of its symbolic name; null when there
         * is none (prefixes cover bundles only).
         */
        Resolution resolve(Item item) {
            String value = exact.get(item.key());
            if (value != null) {
                return new Resolution(item.key(), value);
            }
            if (item.kind() != Kind.BUNDLE) {
                return null;
            }
            String best = null;
            for (String prefix : prefixes.keySet()) {
                if (item.key().startsWith(prefix) && (best == null || prefix.length() > best.length())) {
                    best = prefix;
                }
            }
            return best == null ? null : new Resolution(best + "*", prefixes.get(best));
        }

        /** Every key of the map, as written (prefixes with their {@code *}). */
        Set<String> keys() {
            Set<String> keys = new TreeSet<>(exact.keySet());
            prefixes.keySet().forEach(p -> keys.add(p + "*"));
            return keys;
        }
    }

    /** The {@code asset:<bsn>/<path>} keys. */
    static final class AssetKeys {

        private static final Pattern KEY = Pattern
                .compile(Pattern.quote(ASSET) + "([A-Za-z0-9_\\-]+(?:\\.[A-Za-z0-9_\\-]+)*)/(.+)");

        private AssetKeys() {
        }

        /** True when the key names a child of the first vendor folder of a path of a bundle. */
        static boolean isValid(String key) {
            return bundleOf(key) != null;
        }

        /** The symbolic name in a valid key, or null. */
        static String bundleOf(String key) {
            Matcher m = KEY.matcher(key);
            if (!m.matches()) {
                return null;
            }
            String path = m.group(2);
            return path.equals(Scan.assetOf(path + "/")) && !path.endsWith("/") ? m.group(1) : null;
        }
    }

    /** One line of the baseline. */
    record Entry(int line, String where, String key, String reason) {

        /** The item the entry accepts. */
        Item item() {
            Kind kind = WHERE_PLUGINS.equals(where) ? Kind.BUNDLE : key.startsWith(ASSET) ? Kind.ASSET : Kind.JAR;
            return new Item(kind, where, key);
        }

        @Override
        public String toString() {
            return "line " + line + ": " + where + " -> " + key + " ; " + reason;
        }
    }

    /** The parsed baseline: its entries and the lines it could not read. */
    record Baseline(List<Entry> entries, List<String> errors) {

        private static final Pattern LINE = Pattern.compile("(\\S+)\\s*->\\s*(\\S+)\\s*;\\s*(.+)");
        private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_+\\-]+(\\.[A-Za-z0-9_+\\-]+)*");

        static Baseline load() throws IOException {
            try (InputStream in = ThirdPartyCoverageTest.class.getResourceAsStream(BASELINE)) {
                if (in == null) {
                    throw new IOException("baseline resource not found: " + BASELINE);
                }
                return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
            }
        }

        static Baseline parse(List<String> lines) {
            List<Entry> entries = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            Set<String> ids = new LinkedHashSet<>();
            for (int i = 0; i < lines.size(); i++) {
                String text = lines.get(i).strip();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                String at = "line " + (i + 1) + ": ";
                Matcher m = LINE.matcher(text);
                if (!m.matches()) {
                    errors.add(at + "expected '<where> -> <key> ; <reason>': " + text);
                    continue;
                }
                String where = m.group(1);
                String key = m.group(2);
                String reason = m.group(3).strip();
                if (!where.equals(WHERE_PLUGINS) && !(where.startsWith(OWN_BUNDLES) && NAME.matcher(where).matches())) {
                    errors.add(at + "<where> must be " + WHERE_PLUGINS + " or the symbolic name of an " + OWN_BUNDLES
                            + "* bundle: " + text);
                    continue;
                }
                boolean valid;
                if (where.equals(WHERE_PLUGINS)) {
                    valid = NAME.matcher(key).matches();
                } else if (key.startsWith(ASSET)) {
                    valid = where.equals(AssetKeys.bundleOf(key));
                } else {
                    valid = NAME.matcher(key).matches();
                }
                if (!valid) {
                    errors.add(at + "<key> must be a bundle symbolic name (" + WHERE_PLUGINS + "), a jar name or "
                            + ASSET + "<where>/<path of a child of " + VENDOR + "/>: " + text);
                    continue;
                }
                if (reason.contains(";")) {
                    errors.add(at + "the reason has a ';': " + text);
                    continue;
                }
                Entry entry = new Entry(i + 1, where, key, reason);
                if (!ids.add(entry.item().id())) {
                    errors.add(at + "a second entry for " + entry.item().id());
                    continue;
                }
                entries.add(entry);
            }
            return new Baseline(List.copyOf(entries), List.copyOf(errors));
        }
    }

    // ------------------------------------------------------------------------
    // Guard
    // ------------------------------------------------------------------------

    /** The items of every platform: where each was found and its files. */
    record Union(Map<Item, Set<String>> platforms, Map<Item, Set<String>> files) {
    }

    /** Checks the items of every platform against the map and the baseline. */
    static final class Guard {

        private Guard() {
        }

        static Union union(Map<String, List<Found>> byPlatform) {
            Map<Item, Set<String>> platforms = new TreeMap<>();
            Map<Item, Set<String>> files = new TreeMap<>();
            for (Map.Entry<String, List<Found>> platform : byPlatform.entrySet()) {
                for (Found found : platform.getValue()) {
                    platforms.computeIfAbsent(found.item(), k -> new TreeSet<>()).add(platform.getKey());
                    files.computeIfAbsent(found.item(), k -> new TreeSet<>()).add(found.file());
                }
            }
            return new Union(platforms, files);
        }

        /**
         * The problems of the product: each item without a line in the map nor
         * an entry in the baseline, and each baseline entry that matches no
         * item of any platform or whose item has a line in the map.
         */
        static List<String> check(Map<String, List<Found>> byPlatform, CoverageMap map, Baseline baseline) {
            Union union = union(byPlatform);
            Map<Item, Entry> listed = new HashMap<>();
            for (Entry entry : baseline.entries()) {
                listed.put(entry.item(), entry);
            }
            List<String> problems = new ArrayList<>();
            for (Map.Entry<Item, Set<String>> found : union.platforms().entrySet()) {
                Item item = found.getKey();
                if (map.resolve(item) == null && !listed.containsKey(item)) {
                    String where = found.getValue().size() == byPlatform.size() ? ""
                            : " (only in " + String.join(", ", found.getValue()) + ")";
                    problems.add("no record: " + item.kind().name().toLowerCase(Locale.ROOT) + " " + item.id() + " "
                            + union.files().get(item) + where + ": give it an entry in " + THIRD_PARTY
                            + " and a line in " + MAP);
                }
            }
            for (Entry entry : baseline.entries()) {
                Item item = entry.item();
                if (!union.platforms().containsKey(item)) {
                    problems.add("the baseline entry matches nothing in the product (the list only shrinks: remove it) - "
                            + entry);
                    continue;
                }
                Resolution resolution = map.resolve(item);
                if (resolution != null) {
                    problems.add("the baseline entry has a record now (" + resolution + "; the list only shrinks:"
                            + " remove it) - " + entry);
                }
            }
            return problems;
        }

        static String report(List<String> problems) {
            return problems.size() + " problem(s) of the license guard (T161, decision DS-12 (b); " + MAP + ", "
                    + BASELINE + "):\n  " + String.join("\n  ", problems);
        }
    }

    // ------------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------------

    /** The guard over small product folders, maps and baselines written by the tests. */
    @Nested
    class Fixtures {

        private static final String TITLE_A = "Library A 1.0";
        private static final String TITLE_B = "Library B (b-core, b-extra)";
        private static final String TITLE_WEB = "Web library 2.0";

        private static final List<String> RECORD = List.of(
                "The following libraries are distributed with IPED, detailed below:", "", TITLE_A,
                "- Site: https://example.org/a", "- License: Apache License, Version 2.0", "", "------", "",
                "Library B (b-core,", "  b-extra)", "- Site: https://example.org/b", "- License: MIT",
                "- Usage: lib/b-core-1.0.jar and", "  lib/b-extra-1.0.jar.", "", TITLE_WEB,
                "- License: BSD 2 clause");

        @TempDir
        Path work;

        /** A jar of an own bundle without a record fails, naming the jar and its file. */
        @Test
        void aJarWithoutARecordFails() throws IOException {
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            folderBundle(plugins, "iped.rcp.libs", List.of("lib/a-lib-1.0.jar", "lib/fresh-2.5.1.jar"),
                    List.of(new String[] { "lib/a-lib-1.0.jar", "org.example", "a-lib", "1.0" },
                            new String[] { "lib/fresh-2.5.1.jar", "org.example", "fresh", "2.5.1" }));
            CoverageMap map = map("iped.rcp.*=" + OWN, "a-lib=" + TITLE_A);

            List<String> problems = Guard.check(Map.of("fixture", Scan.items(plugins)), map, Baseline.parse(List.of()));
            assertEquals(1, problems.size(), () -> Guard.report(problems));
            assertTrue(problems.get(0).contains("no record: jar iped.rcp.libs -> fresh")
                    && problems.get(0).contains("lib/fresh-2.5.1.jar"), problems.get(0));
        }

        /** A bundle of the plugins folder without a record fails, naming its symbolic name. */
        @Test
        void aBundleWithoutARecordFails() throws IOException {
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            jarBundle(plugins, "org.example.core", Map.of());
            jarBundle(plugins, "com.example.fresh", Map.of());
            CoverageMap map = map("org.example.*=" + TITLE_A);

            List<String> problems = Guard.check(Map.of("fixture", Scan.items(plugins)), map, Baseline.parse(List.of()));
            assertEquals(1, problems.size(), () -> Guard.report(problems));
            assertTrue(problems.get(0).contains("no record: bundle plugins -> com.example.fresh")
                    && problems.get(0).contains("com.example.fresh_1.0.0.jar"), problems.get(0));
        }

        /**
         * A child of a vendor folder of an own bundle without a record fails,
         * naming its {@code asset:} key, in a jar bundle and in a folder bundle;
         * a loose file of a vendor folder counts as a child.
         */
        @Test
        void anAssetFolderWithoutARecordFails() throws IOException {
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            Map<String, String> viewers = new TreeMap<>();
            viewers.put("web/vendor/weblib/weblib.js", "// recorded");
            viewers.put("web/vendor/weblib/vendor/nested.js", "// inside a recorded child: covered by it");
            viewers.put("web/vendor/newlib/newlib.js", "// no record");
            viewers.put("web/viewer.html", "<html/>");
            jarBundle(plugins, "iped.rcp.viewers", viewers);
            Path specialized = folderBundle(plugins, "iped.rcp.specialized", List.of(), List.of());
            Files.createDirectories(specialized.resolve("map/vendor/maplib"));
            Files.writeString(specialized.resolve("map/vendor/LICENSE.txt"), "loose file", StandardCharsets.UTF_8);
            CoverageMap map = map("iped.rcp.*=" + OWN, "asset:iped.rcp.viewers/web/vendor/weblib=" + TITLE_WEB,
                    "asset:iped.rcp.specialized/map/vendor/maplib=" + TITLE_WEB);

            List<String> problems = Guard.check(Map.of("fixture", Scan.items(plugins)), map, Baseline.parse(List.of()));
            assertEquals(2, problems.size(), () -> Guard.report(problems));
            assertTrue(problems.stream().anyMatch(p -> p.contains(
                    "no record: asset iped.rcp.specialized -> asset:iped.rcp.specialized/map/vendor/LICENSE.txt")),
                    problems::toString);
            assertTrue(problems.stream().anyMatch(p -> p.contains(
                    "no record: asset iped.rcp.viewers -> asset:iped.rcp.viewers/web/vendor/newlib")),
                    problems::toString);
        }

        /**
         * A baseline entry fails when it matches nothing in the product, or when
         * its item has a line in the map, naming its line; an item of the
         * baseline passes.
         */
        @Test
        void anObsoleteBaselineEntryFails() throws IOException {
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            folderBundle(plugins, "iped.rcp.libs", List.of("lib/a-lib-1.0.jar", "lib/gap-3.0.jar"),
                    List.of(new String[] { "lib/a-lib-1.0.jar", "org.example", "a-lib", "1.0" },
                            new String[] { "lib/gap-3.0.jar", "org.example", "gap", "3.0" }));
            CoverageMap map = map("iped.rcp.*=" + OWN, "a-lib=" + TITLE_A);
            Baseline baseline = Baseline.parse(List.of("# fixture", "iped.rcp.libs -> gap ; a known gap",
                    "iped.rcp.libs -> gone ; a jar that left the product", "iped.rcp.libs -> a-lib ; recorded since"));
            assertEquals(List.of(), baseline.errors());

            List<String> problems = Guard.check(Map.of("fixture", Scan.items(plugins)), map, baseline);
            assertEquals(2, problems.size(), () -> Guard.report(problems));
            assertTrue(problems.stream().anyMatch(p -> p.contains("matches nothing in the product")
                    && p.contains("line 3: iped.rcp.libs -> gone")), problems::toString);
            assertTrue(problems.stream().anyMatch(p -> p.contains("has a record now (a-lib=" + TITLE_A)
                    && p.contains("line 4: iped.rcp.libs -> a-lib")), problems::toString);
        }

        /**
         * The real baseline over a product holding exactly its items passes
         * with the real map, and a new jar outside it fails, naming that jar
         * only.
         */
        @Test
        void theRealBaselineAcceptsItsItemsAndANewJarFails() throws IOException {
            Path repository = RepositoryFiles.root();
            assumeTrue(repository != null, THIRD_PARTY + " and " + MAP + " not found");
            CoverageMap map = CoverageMap.load(repository, ThirdPartyEntries.load(repository));
            Baseline baseline = Baseline.load();
            assertEquals(List.of(), baseline.errors());
            Path plugins = Files.createDirectories(work.resolve("plugins"));
            Map<String, List<String>> classPaths = new TreeMap<>();
            Map<String, List<String[]>> artifacts = new TreeMap<>();
            Map<String, Map<String, String>> assets = new TreeMap<>();
            for (Entry entry : baseline.entries()) {
                Item item = entry.item();
                switch (item.kind()) {
                case BUNDLE -> jarBundle(plugins, item.key(), Map.of());
                case JAR -> {
                    String path = "lib/" + item.key() + "-1.0.jar";
                    classPaths.computeIfAbsent(item.where(), k -> new ArrayList<>()).add(path);
                    artifacts.computeIfAbsent(item.where(), k -> new ArrayList<>())
                            .add(new String[] { path, "org.example", item.key(), "1.0" });
                }
                case ASSET -> assets.computeIfAbsent(item.where(), k -> new TreeMap<>())
                        .put(item.key().substring(item.key().indexOf('/') + 1) + "/file.js", "");
                }
            }
            Set<String> own = new TreeSet<>(classPaths.keySet());
            own.addAll(assets.keySet());
            for (String bsn : own) {
                Path folder = folderBundle(plugins, bsn, classPaths.getOrDefault(bsn, List.of()),
                        artifacts.getOrDefault(bsn, List.of()));
                for (String path : assets.getOrDefault(bsn, Map.of()).keySet()) {
                    Files.createDirectories(folder.resolve(path).getParent());
                    Files.writeString(folder.resolve(path), "", StandardCharsets.UTF_8);
                }
            }
            assertEquals(List.of(), Guard.check(Map.of("fixture", Scan.items(plugins)), map, baseline),
                    "the fixture holds exactly the items of the baseline");

            String bsn = own.isEmpty() ? "iped.rcp.libs" : own.iterator().next();
            Path folder = MaterializedProduct.bundle(plugins, bsn);
            List<String> classPath = new ArrayList<>(classPaths.getOrDefault(bsn, List.of()));
            List<String[]> embedded = new ArrayList<>(artifacts.getOrDefault(bsn, List.of()));
            classPath.add("lib/t161-fixture-new-1.0.jar");
            embedded.add(new String[] { "lib/t161-fixture-new-1.0.jar", "org.example", "t161-fixture-new", "1.0" });
            writeManifest(folder, bsn, classPath, embedded);
            List<String> problems = Guard.check(Map.of("fixture", Scan.items(plugins)), map, baseline);
            assertEquals(1, problems.size(), () -> Guard.report(problems));
            assertTrue(problems.get(0).contains("no record: jar " + bsn + " -> t161-fixture-new"), problems.get(0));
        }

        /**
         * The jar name drops the version the bundle plugin wrote in the
         * coordinates (also a version that starts with letters, and keeps a
         * classifier), and without them what follows the first {@code -} and
         * digit.
         */
        @Test
        void jarNamesDropTheirVersion() {
            assertEquals("libfqlite", JarNames.withoutVersion("lib/libfqlite-1.57.09.jar",
                    new Coordinates("io.github.fmpfeifer", "libfqlite", "1.57.09")));
            assertEquals("jsr-275", JarNames.withoutVersion("lib/jsr-275-1.0-beta-2.jar",
                    new Coordinates("net.java.dev.jsr-275", "jsr-275", "1.0-beta-2")));
            assertEquals("png-reader", JarNames.withoutVersion("lib/png-reader-jdk11+28-p1.jar",
                    new Coordinates("github.sepinf", "png-reader", "jdk11+28-p1")));
            assertEquals("RagingMoose", JarNames.withoutVersion("lib/RagingMoose-c92dba1.jar",
                    new Coordinates("com.github.horrorho", "RagingMoose", "c92dba1")));
            assertEquals("ffmpeg-windows-x86_64", JarNames.withoutVersion("lib/ffmpeg-8.1.2-1.5.14-windows-x86_64.jar",
                    new Coordinates("org.bytedeco", "ffmpeg", "8.1.2-1.5.14")));
            assertEquals("guava", JarNames.withoutVersion("lib/guava-33.8.0-jre.jar", null));
            assertEquals("jsr", JarNames.withoutVersion("lib/jsr-275-1.0-beta-2.jar", null));
            assertEquals("server-stack", JarNames.withoutVersion("lib/server-stack.zip", null));
            assertEquals("classes", JarNames.withoutVersion("lib/classes/", null));
        }

        /**
         * Titles are the lines before the first item, joined; the introduction
         * and the separators are not entries; a block that starts with an item
         * and a second entry with the same title are errors.
         */
        @Test
        void thirdPartyTitlesAreTheLinesBeforeTheFirstItem() {
            ThirdPartyEntries entries = ThirdPartyEntries.parse(RECORD);
            assertEquals(List.of(), entries.errors());
            assertEquals(List.of(TITLE_A, TITLE_B, TITLE_WEB), List.copyOf(entries.titles()));

            List<String> broken = new ArrayList<>(RECORD);
            broken.addAll(List.of("", "- License: an item without a title", "", TITLE_A, "- License: again"));
            List<String> errors = ThirdPartyEntries.parse(broken).errors();
            assertEquals(2, errors.size(), errors::toString);
            assertTrue(errors.get(0).startsWith("line " + (RECORD.size() + 2) + ":"), errors.get(0));
            assertTrue(errors.get(1).contains("a second entry with the title " + TITLE_A), errors.get(1));
        }

        /**
         * Exact keys win over prefixes and the longest prefix wins; a prefix
         * covers bundles only, and an exact key covers a bundle and a jar of the
         * same name.
         */
        @Test
        void theMapResolvesExactKeysThenTheLongestBundlePrefix() {
            CoverageMap map = map("org.example.*=" + TITLE_A, "org.example.special.*=" + TITLE_B,
                    "org.example.special.exact=" + TITLE_WEB, "shared-name=" + TITLE_A);
            assertEquals("org.example.*", map.resolve(new Item(Kind.BUNDLE, WHERE_PLUGINS, "org.example.core")).key());
            assertEquals(TITLE_B, map.resolve(new Item(Kind.BUNDLE, WHERE_PLUGINS, "org.example.special.ui")).value());
            assertEquals(TITLE_WEB,
                    map.resolve(new Item(Kind.BUNDLE, WHERE_PLUGINS, "org.example.special.exact")).value());
            assertNull(map.resolve(new Item(Kind.JAR, "iped.rcp.libs", "org.example.core")),
                    "a prefix covers bundles only");
            assertEquals(TITLE_A, map.resolve(new Item(Kind.JAR, "iped.rcp.libs", "shared-name")).value());
            assertEquals(TITLE_A, map.resolve(new Item(Kind.BUNDLE, WHERE_PLUGINS, "shared-name")).value());
            assertNull(map.resolve(new Item(Kind.BUNDLE, WHERE_PLUGINS, "org.examplex")));
        }

        /** Malformed lines of the map and of the baseline are reported with their numbers. */
        @Test
        void malformedMapAndBaselineLinesAreReported() {
            Set<String> titles = ThirdPartyEntries.parse(RECORD).titles();
            CoverageMap map = CoverageMap.parse(List.of("a-lib=" + TITLE_A, "no-equals-sign",
                    "unknown=Not A Title", "org.example*=" + TITLE_A, "asset:iped.rcp.viewers/web/lib=" + TITLE_WEB,
                    "asset:iped.rcp.viewers/web/vendor/x/y=" + TITLE_WEB, "a-lib=" + TITLE_B, "bad key=" + TITLE_A,
                    "asset:iped.rcp.viewers/web/vendor/ok=" + TITLE_WEB, "iped.rcp.*=" + OWN), titles);
            assertEquals(Set.of("a-lib", "asset:iped.rcp.viewers/web/vendor/ok"), map.exact().keySet());
            assertEquals(Set.of("iped.rcp."), map.prefixes().keySet());
            assertEquals(7, map.errors().size(), map.errors()::toString);
            for (int line = 2; line <= 8; line++) {
                String number = "line " + line + ":";
                assertTrue(map.errors().stream().anyMatch(e -> e.startsWith(number)), number + " " + map.errors());
            }

            Baseline baseline = Baseline.parse(List.of("iped.rcp.libs -> gap ; a known gap",
                    "iped.rcp.libs gap2 ; no arrow", "lib -> gap3 ; unknown place",
                    "iped.rcp.viewers -> asset:iped.rcp.other/web/vendor/x ; another bundle",
                    "iped.rcp.libs -> gap ; duplicate", "plugins -> com.example.* ; a prefix",
                    "iped.rcp.libs -> gap4 ; a reason ; with a semicolon",
                    "iped.rcp.viewers -> asset:iped.rcp.viewers/web/vendor/x ; a known asset",
                    "plugins -> com.example.gap ; a known bundle"));
            assertEquals(3, baseline.entries().size(), baseline::toString);
            assertEquals(List.of(Kind.JAR, Kind.ASSET, Kind.BUNDLE),
                    baseline.entries().stream().map(e -> e.item().kind()).toList());
            assertEquals(6, baseline.errors().size(), baseline.errors()::toString);
            for (int line = 2; line <= 7; line++) {
                String number = "line " + line + ":";
                assertTrue(baseline.errors().stream().anyMatch(e -> e.startsWith(number)),
                        number + " " + baseline.errors());
            }
        }

        private CoverageMap map(String... lines) {
            CoverageMap map = CoverageMap.parse(List.of(lines), ThirdPartyEntries.parse(RECORD).titles());
            assertEquals(List.of(), map.errors());
            return map;
        }

        /**
         * A folder bundle {@code <bsn>_1.0.0} whose class path entries are small
         * jars; {@code artifacts} are {@code {path, groupId, artifactId, version}}.
         */
        private Path folderBundle(Path plugins, String bsn, List<String> classPath, List<String[]> artifacts)
                throws IOException {
            Path folder = Files.createDirectories(plugins.resolve(bsn + "_1.0.0"));
            for (String path : classPath) {
                zip(folder.resolve(path), Map.of("README", "fixture"));
            }
            writeManifest(folder, bsn, classPath, artifacts);
            return folder;
        }

        private void jarBundle(Path plugins, String bsn, Map<String, String> entries) throws IOException {
            Map<String, String> all = new TreeMap<>(entries);
            all.put("META-INF/MANIFEST.MF", manifestText(bsn, List.of(), List.of()));
            zip(plugins.resolve(bsn + "_1.0.0.jar"), all);
        }

        private static void writeManifest(Path folder, String bsn, List<String> classPath, List<String[]> artifacts)
                throws IOException {
            Path file = Files.createDirectories(folder.resolve("META-INF")).resolve("MANIFEST.MF");
            Files.writeString(file, manifestText(bsn, classPath, artifacts), StandardCharsets.UTF_8);
        }

        private static String manifestText(String bsn, List<String> classPath, List<String[]> artifacts)
                throws IOException {
            Manifest manifest = new Manifest();
            Attributes main = manifest.getMainAttributes();
            main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
            main.putValue(Constants.BUNDLE_SYMBOLICNAME, bsn + ";singleton:=true");
            if (!classPath.isEmpty()) {
                main.putValue(Constants.BUNDLE_CLASSPATH, ".," + String.join(",", classPath));
            }
            if (!artifacts.isEmpty()) {
                List<String> items = new ArrayList<>();
                for (String[] artifact : artifacts) {
                    items.add(artifact[0] + ";g=\"" + artifact[1] + "\";a=\"" + artifact[2] + "\";v=\"" + artifact[3]
                            + "\"");
                }
                main.putValue(EMBEDDED_ARTIFACTS, String.join(",", items));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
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
    }
}
