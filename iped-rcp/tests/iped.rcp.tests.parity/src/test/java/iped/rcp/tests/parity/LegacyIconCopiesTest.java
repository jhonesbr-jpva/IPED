package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.items.LegacyIcons;

/**
 * Task T207 (user decision PRJ-2 (a) of 2026-12-08; inventory TB-05, AR-03 and
 * WS-07): the legacy art of iped-app that the RCP shows is a byte-for-byte copy
 * in {@code icons/legacy/} of {@code iped.rcp.core}, read through
 * {@link LegacyIcons}. Compared with the resources of the iped-app classes jar
 * on the test class path, while that jar exists (it leaves the wrapper in task
 * T144; this test goes with the pruning of task T161):
 * <ul>
 * <li>the copies are exactly the art the task lists, {@link #FILES} (the window
 * icons and the toolbar art) and every file of the {@link #FOLDERS}, with the
 * bytes of the classes jar: a redesign or a new icon upstream fails here until
 * the copy is made again, and a task that starts to show another legacy icon
 * copies it and adds it to {@link #FILES} (ledger of research R4);</li>
 * <li>{@link LegacyIcons} opens and lists them on the flat class path (the
 * iped.rcp.core jar of the reactor), and refuses a path outside them;</li>
 * <li>the materialized product ships them in the iped.rcp.core jar of every
 * platform.</li>
 * </ul>
 * Under OSGi the copies are read through the bundle ({@code LegacyArtTest},
 * SWTBot).
 */
class LegacyIconCopiesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyIconCopiesTest.class);

    /** The folder of the art in the iped-app classes jar. */
    private static final String LEGACY_ROOT = "iped/app/";

    /** The copied files outside the whole folders: the window icons and the toolbar art. */
    static final List<String> FILES = List.of("icon/search16.png", "icon/search20.png", "icon/search24.png",
            "icon/search32.png", "icon/search48.png", "icon/search64.png", "ui/time.png", "ui/timeon.png",
            "ui/pin.png", "ui/prev.png", "ui/next.png", "ui/search.png", "ui/copy.png", "ui/up.png", "ui/down.png");

    /** The folders copied whole: the category icons and the item icons. */
    static final List<String> FOLDERS = List.of("ui/cat", "ui/file", "ui/mime", "ui/tree");

    /** A file of both sides, which locates the jar (or folder) of each. */
    private static final String KNOWN = "ui/tree/drive.png";

    @Test
    void theCopiesAreTheListedArtOfTheClassesJarByteForByte() throws IOException {
        Map<String, byte[]> legacy = listedLegacyArt();
        Map<String, byte[]> copies = copies();
        List<String> missing = legacy.keySet().stream().filter(path -> !copies.containsKey(path)).toList();
        List<String> extra = copies.keySet().stream().filter(path -> !legacy.containsKey(path)).toList();
        assertTrue(missing.isEmpty() && extra.isEmpty(), () -> "copy again: art without a copy " + missing
                + "; copies of no listed art " + extra);
        for (Map.Entry<String, byte[]> entry : legacy.entrySet()) {
            assertArrayEquals(entry.getValue(), copies.get(entry.getKey()),
                    () -> "the copy of " + LEGACY_ROOT + entry.getKey() + " has other bytes: copy it again");
        }
        LOGGER.info("T207: {} copies equal to the iped-app classes jar, per folder {}", copies.size(),
                countsPerFolder(copies.keySet()));
    }

    @Test
    void legacyIconsOpensAndListsTheCopies() throws IOException {
        Map<String, byte[]> copies = copies();
        Map<String, List<String>> namesPerFolder = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : copies.entrySet()) {
            String path = entry.getKey();
            try (InputStream in = LegacyIcons.open(path)) {
                assertNotNull(in, path);
                assertArrayEquals(entry.getValue(), in.readAllBytes(), path);
            }
            int slash = path.lastIndexOf('/');
            namesPerFolder.computeIfAbsent(path.substring(0, slash), k -> new ArrayList<>())
                    .add(path.substring(slash + 1));
        }
        assertEquals(Set.of("icon", "ui", "ui/cat", "ui/file", "ui/mime", "ui/tree"), namesPerFolder.keySet(),
                "the layout of iped/app/ of iped-app");
        for (Map.Entry<String, List<String>> folder : namesPerFolder.entrySet()) {
            List<String> expected = new ArrayList<>(folder.getValue());
            Collections.sort(expected);
            assertEquals(expected, LegacyIcons.list(folder.getKey()), folder.getKey());
        }
        assertTrue(LegacyIcons.list("ui/file").contains("wbmP.png"), "the names keep their case");
    }

    @Test
    void pathsOutsideTheCopiesAreRefused() throws IOException {
        assertNotNull(LegacyIcons.find("ui/time.png"));
        for (String path : Arrays.asList(null, "", "/ui/time.png", "ui//time.png", "ui/./time.png",
                "ui/../ui/time.png", "../legacy/ui/time.png", "ui\\time.png", "ui/time.png/", "ui/no-such-icon.png")) {
            assertNull(LegacyIcons.find(path), String.valueOf(path));
            assertNull(LegacyIcons.open(path), String.valueOf(path));
        }
        for (String folder : Arrays.asList(null, "", "..", "ui/..", "/ui", "ui/no-such-folder")) {
            assertEquals(List.of(), LegacyIcons.list(folder), String.valueOf(folder));
        }
    }

    @Test
    void theProductShipsTheCopiesInTheCoreJarOfEveryPlatform() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product was not materialized (a run outside the reactor build)");
        Map<String, byte[]> copies = copies();
        List<Path> pluginFolders = MaterializedProduct.pluginFolders(root);
        assertFalse(pluginFolders.isEmpty(), () -> "no plugins folder in " + root);
        for (Path plugins : pluginFolders) {
            Path core = MaterializedProduct.bundle(plugins, "iped.rcp.core");
            Map<String, byte[]> shipped = files(core, LegacyIcons.ROOT, path -> true);
            assertEquals(new TreeSet<>(copies.keySet()), new TreeSet<>(shipped.keySet()), () -> "the copies in " + core);
            for (Map.Entry<String, byte[]> entry : copies.entrySet()) {
                assertArrayEquals(entry.getValue(), shipped.get(entry.getKey()), () -> entry.getKey() + " in " + core);
            }
        }
        LOGGER.info("T207: the iped.rcp.core jar of {} platform(s) ships the {} copies", pluginFolders.size(),
                copies.size());
    }

    /**
     * The listed art in the iped-app classes jar of the test class path: path
     * under {@value #LEGACY_ROOT} to bytes. Skips the test without the jar.
     */
    private static Map<String, byte[]> listedLegacyArt() throws IOException {
        URL known = LegacyIconCopiesTest.class.getClassLoader().getResource(LEGACY_ROOT + KNOWN);
        assumeTrue(known != null, "the iped-app classes jar is not on the test class path: nothing to compare the"
                + " copies with (T207, while the jar exists)");
        Map<String, byte[]> art = files(container(known, LEGACY_ROOT + KNOWN), LEGACY_ROOT,
                path -> FILES.contains(path) || FOLDERS.contains(folderOf(path)));
        for (String file : FILES) {
            assertTrue(art.containsKey(file), () -> "the classes jar has no " + LEGACY_ROOT + file);
        }
        for (String folder : FOLDERS) {
            assertTrue(art.keySet().stream().anyMatch(path -> folderOf(path).equals(folder)),
                    () -> "the classes jar has no file in " + LEGACY_ROOT + folder);
        }
        return art;
    }

    /** The copies in the jar (or folder) where {@link LegacyIcons} finds them: path under its root to bytes. */
    private static Map<String, byte[]> copies() throws IOException {
        URL known = LegacyIcons.find(KNOWN);
        assertNotNull(known, () -> "LegacyIcons finds no " + KNOWN);
        return files(container(known, LegacyIcons.ROOT + KNOWN), LegacyIcons.ROOT, path -> true);
    }

    private static String folderOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /** The jar of a resource URL, or the class path folder of a resource in a folder. */
    private static Path container(URL resource, String name) throws IOException {
        try {
            if ("jar".equals(resource.getProtocol())) {
                return Path.of(((JarURLConnection) resource.openConnection()).getJarFileURL().toURI());
            }
            if ("file".equals(resource.getProtocol())) {
                Path folder = Path.of(resource.toURI());
                for (int segments = name.split("/").length; segments > 0; segments--) {
                    folder = folder.getParent();
                }
                return folder;
            }
        } catch (URISyntaxException e) {
            throw new IOException("Cannot locate " + resource, e);
        }
        throw new AssertionError("unexpected location of " + name + ": " + resource);
    }

    /** The files under {@code prefix} of a jar or folder that {@code keep} accepts: path under the prefix to bytes. */
    private static Map<String, byte[]> files(Path container, String prefix, Predicate<String> keep)
            throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        if (Files.isDirectory(container)) {
            Path base = container.resolve(prefix);
            if (Files.isDirectory(base)) {
                try (Stream<Path> walk = Files.walk(base)) {
                    for (Path file : walk.filter(Files::isRegularFile).toList()) {
                        String path = base.relativize(file).toString().replace(File.separatorChar, '/');
                        if (keep.test(path)) {
                            files.put(path, Files.readAllBytes(file));
                        }
                    }
                }
            }
            return files;
        }
        try (ZipFile zip = new ZipFile(container.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                String name = entry.getName();
                if (!entry.isDirectory() && name.startsWith(prefix) && keep.test(name.substring(prefix.length()))) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        files.put(name.substring(prefix.length()), in.readAllBytes());
                    }
                }
            }
        }
        return files;
    }

    private static Map<String, Integer> countsPerFolder(Set<String> paths) {
        Map<String, Integer> counts = new TreeMap<>();
        for (String path : paths) {
            counts.merge(folderOf(path), 1, Integer::sum);
        }
        return counts;
    }
}
