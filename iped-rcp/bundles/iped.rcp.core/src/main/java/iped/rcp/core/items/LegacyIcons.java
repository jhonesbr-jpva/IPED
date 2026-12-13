package iped.rcp.core.items;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import org.osgi.framework.BundleReference;
import org.osgi.framework.wiring.BundleWiring;

/**
 * The legacy art of iped-app that the RCP shows (task T207, user decision
 * PRJ-2 (a) of 2026-12-08; inventory TB-05, AR-03 and WS-07). Toolkit free:
 * the SWT side decodes the streams.
 *
 * <p>
 * The PNGs are byte-for-byte copies of the resources of iped-app
 * ({@code iped-app/src/main/resources/iped/app/}) under {@value #ROOT} of this
 * bundle, in the same layout: {@code icon/search{16,20,24,32,48,64}.png} (the
 * window icon), {@code ui/} ({@code time} and {@code timeon} of the timeline
 * toggle of the results table; {@code pin}, {@code prev}, {@code next},
 * {@code search}, {@code copy}, {@code up} and {@code down} of the chrome of the
 * viewer parts), {@code ui/cat/} (the category icons) and {@code ui/file/},
 * {@code ui/mime/} and {@code ui/tree/} (the item icons of {@link ItemIcons}).
 * A path names a copy as the legacy names its resource under
 * {@code /iped/app/}: {@code ui/time.png} is the copy of
 * {@code /iped/app/ui/time.png}. The prefix of the folder keeps the copies
 * apart, on the flat class path of the parity harness, from the resources of
 * the iped-app classes jar and from the {@code icons/} of the other bundles.
 *
 * <p>
 * The copies are read through this bundle: its class loader resolves and opens
 * them (the bundle class path under OSGi; on the flat class path of the
 * harness, the jar of this class, the only one with the prefix), and a folder
 * is listed by the wiring of this bundle under OSGi, or by the jar (or folder)
 * of this class on a flat class path. The RCP reads no art from the iped-app
 * classes jar, which leaves the {@code iped.rcp.libs} wrapper in task T144: the
 * toolkit guard of task T121 denies the path of that art in a string of a
 * production class outside {@code iped.rcp.progress}, whose progress window
 * runs in the processing JVM and reads the {@code icon/} art of
 * {@code iped.jar}. A redesign of a copied icon upstream needs a new copy, and a
 * task that starts to show another legacy icon copies it here in the same
 * change (ledger of research R4; {@code LegacyIconCopiesTest} of the parity
 * harness compares the copies with the classes jar while that jar exists).
 */
public final class LegacyIcons {

    /** Folder of the copies in this bundle, with the trailing slash. */
    public static final String ROOT = "icons/legacy/";

    /** Folder of the window icons ({@code search16.png} to {@code search64.png}). */
    public static final String ICON = "icon";

    /** Folder of the toolbar art ({@code <name>.png}). */
    public static final String UI = "ui";

    /** Folder of the category icons ({@code <category name>.png}). */
    public static final String CATEGORIES = "ui/cat";

    private LegacyIcons() {
    }

    /**
     * The URL of a copy.
     *
     * @param path
     *            the path of the copy under {@link #ROOT}, such as
     *            {@code ui/time.png}
     * @return the URL, or {@code null} when there is no such copy or the path
     *         is not a relative path inside the copies
     */
    public static URL find(String path) {
        return isRelative(path) ? LegacyIcons.class.getResource('/' + ROOT + path) : null;
    }

    /**
     * Opens a copy; the caller closes the stream.
     *
     * @param path
     *            the path of the copy under {@link #ROOT}, such as
     *            {@code ui/time.png}
     * @return the stream, or {@code null} when there is no such copy or the
     *         path is not a relative path inside the copies
     * @throws IOException
     *             when the copy cannot be opened
     */
    public static InputStream open(String path) throws IOException {
        URL url = find(path);
        return url == null ? null : url.openStream();
    }

    /**
     * The names of the files directly in a folder of the copies, sorted.
     *
     * @param folder
     *            the folder under {@link #ROOT}, such as {@code ui/cat}
     * @return the file names, without the folder; empty when the folder holds
     *         no file or is not a relative path inside the copies
     * @throws IOException
     *             when the jar or the folder of the copies cannot be read
     */
    public static List<String> list(String folder) throws IOException {
        if (!isRelative(folder)) {
            return List.of();
        }
        String path = ROOT + folder + '/';
        List<String> names = new ArrayList<>();
        if (LegacyIcons.class.getClassLoader() instanceof BundleReference reference) {
            // OSGi: the resources of this bundle's own class path
            BundleWiring wiring = reference.getBundle().adapt(BundleWiring.class);
            if (wiring != null) {
                for (String resource : wiring.listResources(path, "*", BundleWiring.LISTRESOURCES_LOCAL)) {
                    if (!resource.endsWith("/")) {
                        names.add(resource.substring(resource.lastIndexOf('/') + 1));
                    }
                }
            }
        } else {
            listOnFlatClassPath(path, names);
        }
        Collections.sort(names);
        return names;
    }

    /**
     * Flat class path: the entries of the jar of this class, or the files of
     * the folder of this class's class root.
     */
    private static void listOnFlatClassPath(String path, List<String> names) throws IOException {
        URL self = LegacyIcons.class.getResource(LegacyIcons.class.getSimpleName() + ".class");
        if (self == null) {
            return;
        }
        try {
            if ("jar".equals(self.getProtocol())) {
                URL jarUrl = ((JarURLConnection) self.openConnection()).getJarFileURL();
                try (JarFile jar = new JarFile(new File(jarUrl.toURI()))) {
                    Enumeration<JarEntry> entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!entry.isDirectory() && name.startsWith(path) && name.length() > path.length()
                                && name.indexOf('/', path.length()) < 0) {
                            names.add(name.substring(path.length()));
                        }
                    }
                }
            } else if ("file".equals(self.getProtocol())) {
                // <class root>/iped/rcp/core/items/LegacyIcons.class
                Path classRoot = Path.of(self.toURI()).getParent();
                for (int level = 0; level < 4 && classRoot != null; level++) {
                    classRoot = classRoot.getParent();
                }
                Path directory = classRoot == null ? null : classRoot.resolve(path);
                if (directory != null && Files.isDirectory(directory)) {
                    try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
                        for (Path file : files) {
                            if (Files.isRegularFile(file)) {
                                names.add(file.getFileName().toString());
                            }
                        }
                    }
                }
            }
        } catch (URISyntaxException e) {
            throw new IOException("Cannot locate the jar of " + self, e);
        }
    }

    /**
     * A path inside the copies: not empty, relative, with {@code /} as the
     * separator and no empty, {@code .} or {@code ..} segment.
     */
    private static boolean isRelative(String path) {
        if (path == null || path.isEmpty() || path.indexOf('\\') >= 0) {
            return false;
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }
}
