package iped.rcp.viewers.cad;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The external CAD viewer of the installation (task T095; inventory VW-10 and
 * VW-35): CaffViewer, a Swing application of its own that the legacy
 * {@code CADViewer} ran in another process with {@code java -jar} — the
 * {@code java} of the PATH — on a copy of the drawing
 * ({@code CADViewer.java:40-55,77-124}). No widget, no thread: the parity
 * harness runs it.
 *
 * <ul>
 * <li><b>Root</b>: the IPED installation, from the {@code osgi.install.area} of
 * the product — the area when it holds the jar, else its parent (the product
 * lives in {@code <root>/ui/}; in a case, {@code <case>/iped/ui/}, whose
 * {@code tools/} the processing copied) —, as the Office viewer finds the
 * office zip; the system property {@value #ROOT_PROP} replaces it (a test
 * hook: the UI tests point it at the release, or at an empty folder).</li>
 * <li><b>Jar</b>: {@value #CAFFVIEWER_PATH} under the root; without it there is
 * no CAD viewer to run (the button is disabled with a notice, VW-10).</li>
 * <li><b>Java</b>: the Java runtime of the installation, {@code jre/bin/java}
 * under the root (divergence DV-20: the legacy ran the {@code java} of the
 * PATH, which may be missing or of another version), else, where the
 * installation has none (the Linux distribution model), the {@code java} of the
 * JVM of the UI.</li>
 * </ul>
 * CaffViewer is outside FR-031 under the proposal (a) of the decision line
 * INT-7 (a window of another JVM), pending the confirmation of the user; under
 * its option (b) the button becomes a divergence of the inventory, with no
 * code removed.
 */
public final class CadLauncher {

    /** Test hook: the root of the installation, in place of the one of the product. */
    public static final String ROOT_PROP = "iped.rcp.cad.installRoot"; //$NON-NLS-1$

    /** The jar of CaffViewer, relative to the root of the installation (legacy {@code CAFFVIEWER_PATH}). */
    public static final String CAFFVIEWER_PATH = "tools/caffviewer/caffviewer.jar"; //$NON-NLS-1$

    private static final String OSGI_INSTALL_AREA_PROP = "osgi.install.area"; //$NON-NLS-1$

    /**
     * The CaffViewer of an installation.
     *
     * @param root the root of the installation
     * @param jar  the jar of CaffViewer
     * @param java the Java program that runs it
     */
    public record Installation(Path root, Path jar, Path java) {

        /**
         * The command that opens {@code drawing}: {@code <java> -jar <jar>
         * <drawing>}, one argument each (spaces in the paths stay inside their
         * argument, as the legacy array did).
         */
        public List<String> command(Path drawing) {
            return List.of(java.toString(), "-jar", jar.toString(), drawing.toString()); //$NON-NLS-1$
        }
    }

    private CadLauncher() {
    }

    /**
     * The CaffViewer of the installation of the product (or of the root of
     * {@value #ROOT_PROP}), or empty when it has none. Reads the file system:
     * not on the UI thread.
     */
    public static Optional<Installation> find() {
        return at(installRoot(), Path.of(System.getProperty("java.home", "")), isWindows()); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The CaffViewer of the installation at {@code root}.
     *
     * @param root     the root of the installation, or {@code null}
     * @param javaHome the Java runtime of the UI, used when the installation has
     *                 none
     * @param windows  whether the system is Windows ({@code java.exe})
     * @return the installation, or empty when {@code root} has no CaffViewer
     */
    static Optional<Installation> at(Path root, Path javaHome, boolean windows) {
        if (root == null) {
            return Optional.empty();
        }
        Path jar = root.resolve(CAFFVIEWER_PATH).toAbsolutePath().normalize();
        if (!Files.isRegularFile(jar)) {
            return Optional.empty();
        }
        String exe = windows ? "java.exe" : "java"; //$NON-NLS-1$ //$NON-NLS-2$
        Path bundled = root.resolve("jre").resolve("bin").resolve(exe).toAbsolutePath().normalize(); //$NON-NLS-1$ //$NON-NLS-2$
        Path java = Files.isRegularFile(bundled) ? bundled
                : javaHome.resolve("bin").resolve(exe).toAbsolutePath().normalize(); //$NON-NLS-1$
        return Optional.of(new Installation(root.toAbsolutePath().normalize(), jar, java));
    }

    /**
     * The root of the installation: {@value #ROOT_PROP} when set, else the
     * {@code osgi.install.area} when it holds the jar of CaffViewer, else its
     * parent when that holds it, else the area; the working folder without
     * the property.
     */
    static Path installRoot() {
        String override = System.getProperty(ROOT_PROP);
        if (override != null && !override.isBlank()) {
            try {
                return Path.of(override.trim()).toAbsolutePath();
            } catch (InvalidPathException e) {
                return null;
            }
        }
        String area = System.getProperty(OSGI_INSTALL_AREA_PROP);
        File dir = area == null ? null : areaUrlToFile(area);
        if (dir == null) {
            return Path.of(System.getProperty("user.dir", ".")).toAbsolutePath(); //$NON-NLS-1$ //$NON-NLS-2$
        }
        File parent = dir.getParentFile();
        if (!new File(dir, CAFFVIEWER_PATH).isFile() && parent != null && new File(parent, CAFFVIEWER_PATH).isFile()) {
            return parent.toPath();
        }
        return dir.toPath();
    }

    /**
     * Converts an Equinox area URL to a folder (Equinox does not URL-encode
     * these values), as the Office viewer does; {@code null} when it is not a
     * folder.
     */
    static File areaUrlToFile(String areaUrl) {
        String path = areaUrl.trim();
        if (path.startsWith("file:")) { //$NON-NLS-1$
            path = path.substring("file:".length()); //$NON-NLS-1$
        }
        if (path.length() > 2 && path.charAt(0) == '/' && path.charAt(2) == ':') {
            path = path.substring(1);
        }
        File file = new File(path);
        return file.isDirectory() ? file.getAbsoluteFile() : null;
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }
}
