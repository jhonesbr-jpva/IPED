package iped.rcp.tests.parity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * The product this reactor materializes ({@code products/iped.rcp.product},
 * {@code target/products/iped.rcp.product/<os>/<ws>/<arch>/}, the folder the
 * release copies as {@code ui/}): its plugin folders and the entry a bundle
 * has in them (task T204, inventory CI-08).
 *
 * <p>
 * The product module comes before this one in the reactor, so a build of the
 * whole reactor (the only way this module runs, iped-rcp/CLAUDE.md §12.1) has
 * materialized it when these tests run; without it (a run outside the reactor
 * build) the tests that need it are skipped.
 */
final class MaterializedProduct {

    /**
     * System property with the {@code target/products/iped.rcp.product} folder
     * of the product module, set by the surefire configuration of this module.
     */
    static final String DIR_PROPERTY = "iped.rcp.test.product.dir";

    private MaterializedProduct() {
    }

    /** The folder of the materialized products, or null when it is not there. */
    static Path root() {
        String value = System.getProperty(DIR_PROPERTY);
        if (value == null || value.isBlank() || value.contains("${")) {
            return null;
        }
        Path root = Path.of(value).toAbsolutePath().normalize();
        return Files.isDirectory(root) ? root : null;
    }

    /**
     * The {@code plugins} folder of every materialized platform: the
     * {@code <os>/<ws>/<arch>/plugins} of Windows and Linux and the
     * {@code <os>/<ws>/<arch>/<name>.app/Contents/Eclipse/plugins} of macOS.
     */
    static List<Path> pluginFolders(Path root) throws IOException {
        List<Path> folders = new ArrayList<>();
        for (Path os : children(root)) {
            for (Path ws : children(os)) {
                for (Path arch : children(ws)) {
                    Path plugins = arch.resolve("plugins");
                    if (Files.isDirectory(plugins)) {
                        folders.add(plugins);
                        continue;
                    }
                    for (Path app : children(arch)) {
                        Path appPlugins = app.resolve("Contents").resolve("Eclipse").resolve("plugins");
                        if (app.getFileName().toString().endsWith(".app") && Files.isDirectory(appPlugins)) {
                            folders.add(appPlugins);
                        }
                    }
                }
            }
        }
        return folders;
    }

    /**
     * The {@code plugins} folder of the platform of this JVM, or else the
     * first one there is; null when the product was not materialized.
     */
    static Path currentPluginFolder() throws IOException {
        Path root = root();
        if (root == null) {
            return null;
        }
        List<Path> folders = pluginFolders(root);
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String platform = os.contains("win") ? "win32" : os.contains("mac") ? "macosx" : "linux";
        for (Path folder : folders) {
            if (root.relativize(folder).getName(0).toString().equals(platform)) {
                return folder;
            }
        }
        return folders.isEmpty() ? null : folders.get(0);
    }

    /**
     * The entry of {@code symbolicName} in {@code plugins}
     * ({@code <symbolicName>_<version>}, a folder or a jar), which must be the
     * only one.
     *
     * @throws AssertionError when there is none or more than one
     */
    static Path bundle(Path plugins, String symbolicName) throws IOException {
        List<Path> entries = new ArrayList<>();
        try (Stream<Path> list = Files.list(plugins)) {
            list.filter(entry -> entry.getFileName().toString().startsWith(symbolicName + "_")).forEach(entries::add);
        }
        if (entries.size() != 1) {
            throw new AssertionError("expected one entry of " + symbolicName + " in " + plugins + ": " + entries);
        }
        return entries.get(0);
    }

    private static List<Path> children(Path folder) throws IOException {
        List<Path> children = new ArrayList<>();
        try (Stream<Path> list = Files.list(folder)) {
            list.filter(Files::isDirectory).sorted().forEach(children::add);
        }
        return children;
    }
}
