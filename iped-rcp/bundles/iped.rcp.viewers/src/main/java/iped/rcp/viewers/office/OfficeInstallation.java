package iped.rcp.viewers.office;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.utils.IOUtil;
import iped.viewers.util.LibreOfficeFinder;
import iped.viewers.util.UNOLibFinder;

/**
 * The LibreOffice installation of the Office viewer (task T095; spike S3,
 * research R15.11), found as the legacy viewer finds it: by
 * {@code LibreOfficeFinder.getLOPath}, which reads the {@code libreOfficePath}
 * system property first and, on Windows, extracts the {@code tools/libreoffice.zip}
 * of the installation once into {@code ~/.iped/libreoffice6} when that folder
 * already exists, otherwise into {@code ~/AppData/Local/iped/libreoffice6} (the
 * folder of the legacy UI and of the engine's {@code DocThumbTask}), and
 * elsewhere asks the system. The legacy UI calls {@code getLOPath(false)}, with the Swing
 * progress dialog of the extraction; the RCP calls {@code getLOPath(true)},
 * without it, off the UI thread ({@link OfficeLookupJob}). The root of the
 * installation, where the finder looks for the zip, comes from the
 * {@code osgi.install.area} of the product, at {@code <root>/ui/} (the pattern
 * of tasks T070 and T082). Without an installation the Office viewer is not
 * registered (inventory VW-10).
 *
 * <p>
 * The UNO entries ({@link #unoEntries()}) are those the legacy
 * {@code Bootstrap} put on the class path of the Swing UI
 * ({@code UNOLibFinder.addUNOJars}: the {@code unoinfo java} entries and the
 * {@code officebean.jar}), without the officebean, the AWT bean of the office
 * (no {@code com.sun.star.comp.beans} class may load, FR-031).
 */
public final class OfficeInstallation {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeInstallation.class);

    /** The system property the finder reads first; the tests point it at an extracted office. */
    public static final String PATH_PROP = "libreOfficePath"; //$NON-NLS-1$

    /** The zip of the office in a Windows installation, relative to its root. */
    static final String OFFICE_ZIP = "tools/libreoffice.zip"; //$NON-NLS-1$

    private static final String OSGI_INSTALL_AREA_PROP = "osgi.install.area"; //$NON-NLS-1$

    /** The AWT bean of the office, which {@code UNOLibFinder.addUNOJars} adds. */
    static final String OFFICEBEAN_JAR = "officebean.jar"; //$NON-NLS-1$

    /**
     * The number of files of a complete extraction of the office zip: the
     * legacy {@code LOExtractor.numSubitens}, under which the extraction folder
     * is deleted and extracted again.
     */
    static final int EXTRACTED_FILES = 2876;

    private final Path home;
    private final boolean windows;

    private OfficeInstallation(Path home, boolean windows) {
        this.home = home;
        this.windows = windows;
    }

    /**
     * @param home    the folder of an office installation
     * @param windows whether the system is Windows
     * @return the installation, or empty when {@code home} has no
     *         {@code program/soffice} program
     */
    static Optional<OfficeInstallation> at(Path home, boolean windows) {
        if (home == null) {
            return Optional.empty();
        }
        OfficeInstallation installation = new OfficeInstallation(home.toAbsolutePath().normalize(), windows);
        return Files.isRegularFile(installation.binary()) ? Optional.of(installation) : Optional.empty();
    }

    /**
     * Finds the installation, as described in the class comment. Blocking (the
     * first call on Windows may extract the zip of the office): never on the
     * UI thread.
     *
     * @return the installation, or empty when there is none
     */
    public static Optional<OfficeInstallation> find() {
        boolean windows = isWindows();
        String explicit = System.getProperty(PATH_PROP);
        if (explicit != null && !explicit.isBlank()) {
            // what the finder returns first; the finder itself is not touched, so no
            // run with the property reads or writes the extraction folder of the home
            Optional<OfficeInstallation> found = at(Path.of(explicit.trim()), windows);
            if (found.isEmpty()) {
                LOGGER.warn("No LibreOffice in -D{}={}", PATH_PROP, explicit); //$NON-NLS-1$
            }
            return found;
        }
        File root = installRoot();
        String path = new LibreOfficeFinder(root).getLOPath(true);
        Optional<OfficeInstallation> found = path == null ? Optional.empty() : at(Path.of(path), windows);
        if (found.isEmpty()) {
            LOGGER.info("No LibreOffice found (installation root {}): the Office viewer is not registered", root); //$NON-NLS-1$
        }
        return found;
    }

    /**
     * Whether {@link #find()} extracts the office zip first (task T095, step
     * 4/4: the Preview shows the legacy label of the extraction meanwhile,
     * {@link OfficeLookupViewer}): on Windows, without {@code -DlibreOfficePath}
     * (which the finder also sets once it found an office), with the zip in the
     * installation and without a complete extraction in the folder of the
     * legacy finder, as {@code LibreOfficeFinder.getLOPath} and
     * {@code LOExtractor.decompressLO} decide ({@code LibreOfficeFinder.java:26-33,61-67},
     * {@code LOExtractor.java:37-46}). Counts the files of the extraction
     * folder: never on the UI thread.
     */
    static boolean willExtract() {
        return willExtract(isWindows(), System.getProperty(PATH_PROP), installRoot(),
                System.getProperty("user.home")); //$NON-NLS-1$
    }

    /**
     * @param windows  whether the system is Windows
     * @param explicit the {@code libreOfficePath} property, or {@code null}
     * @param root     the root of the IPED installation
     * @param userHome the home folder of the user
     * @return whether the lookup extracts the office zip of {@code root}
     */
    static boolean willExtract(boolean windows, String explicit, File root, String userHome) {
        if (!windows || (explicit != null && !explicit.isBlank()) || root == null || userHome == null) {
            return false;
        }
        if (!new File(root, OFFICE_ZIP).isFile()) {
            return false;
        }
        File target = extractionFolder(userHome);
        return !(target.exists() && IOUtil.countSubFiles(target) >= EXTRACTED_FILES);
    }

    /**
     * The folder the legacy finder extracts the office into:
     * {@code ~/.iped/libreoffice6}, or {@code ~/AppData/Local/iped/libreoffice6}
     * when the former does not exist ({@code LibreOfficeFinder.getWinLOTarget}).
     */
    static File extractionFolder(String userHome) {
        File path = new File(userHome + "/.iped/libreoffice6"); //$NON-NLS-1$
        if (!path.exists()) {
            path = new File(userHome + "/AppData/Local/iped/libreoffice6"); //$NON-NLS-1$
        }
        return path;
    }

    /**
     * The root of the IPED installation of the product: the
     * {@code osgi.install.area} when it holds the office zip, else its parent
     * (the product lives in {@code <root>/ui/}); the working folder without the
     * property.
     */
    static File installRoot() {
        String area = System.getProperty(OSGI_INSTALL_AREA_PROP);
        File dir = area == null ? null : areaUrlToFile(area);
        if (dir == null) {
            return new File(System.getProperty("user.dir")).getAbsoluteFile(); //$NON-NLS-1$
        }
        if (new File(dir, OFFICE_ZIP).isFile() || dir.getParentFile() == null) {
            return dir;
        }
        return dir.getParentFile();
    }

    /**
     * Converts an Equinox area URL to a folder (Equinox does not URL-encode
     * these values), as {@code iped.rcp.core.i18n.Messages} does.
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

    /** The folder of the installation. */
    public Path home() {
        return home;
    }

    /** The {@code program} folder of the installation. */
    public Path program() {
        return home.resolve("program"); //$NON-NLS-1$
    }

    /**
     * The office program itself, {@code program/soffice.bin} on Windows (the
     * {@code soffice.exe} launcher starts it as a child and waits for it) and
     * {@code program/soffice.bin} elsewhere as well when it is there (the
     * {@code soffice} script of a system installation runs it), else
     * {@code program/soffice}.
     */
    public Path binary() {
        Path bin = program().resolve("soffice.bin"); //$NON-NLS-1$
        if (windows || Files.isRegularFile(bin)) {
            return bin;
        }
        return program().resolve("soffice"); //$NON-NLS-1$
    }

    /** The launcher of the office: {@code soffice.exe} on Windows, the {@code soffice} script elsewhere. */
    public Path launcher() {
        return program().resolve(windows ? "soffice.exe" : "soffice"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The UNO entries of the installation: what {@code unoinfo java} prints
     * (the {@code ridl}, {@code jurt}, {@code juh} and {@code unoil} jars and
     * the {@code program} folder, where the native {@code jpipe} is), through
     * {@code UNOLibFinder.addUNOJars}, without the officebean. Runs
     * {@code unoinfo}: never on the UI thread.
     */
    public List<URL> unoEntries() {
        List<File> files = new ArrayList<>();
        try {
            UNOLibFinder.addUNOJars(home.toString(), files);
        } catch (URISyntaxException | RuntimeException e) {
            LOGGER.warn("The UNO entries of {} could not be listed: {}", home, e.toString()); //$NON-NLS-1$
        }
        List<URL> urls = new ArrayList<>();
        for (File file : files) {
            if (file.getName().toLowerCase(Locale.ROOT).equals(OFFICEBEAN_JAR)) {
                continue;
            }
            try {
                urls.add(file.toURI().toURL());
            } catch (MalformedURLException e) {
                LOGGER.warn("Bad UNO entry {}: {}", file, e.toString()); //$NON-NLS-1$
            }
        }
        if (urls.stream().noneMatch(url -> url.getPath().endsWith("/program/"))) { //$NON-NLS-1$
            // unoinfo failed: the program folder still holds jpipe
            try {
                urls.add(program().toUri().toURL());
            } catch (MalformedURLException e) {
                LOGGER.warn("Bad program folder {}: {}", program(), e.toString()); //$NON-NLS-1$
            }
        }
        return urls;
    }

    /**
     * The class loader of the wrapper bundle ({@code iped.rcp.libs}), which
     * embeds the legacy viewers and the UNO runtime jar: the one of
     * {@code LibreOfficeFinder}.
     */
    static ClassLoader wrapperClassLoader() {
        return LibreOfficeFinder.class.getClassLoader();
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    @Override
    public String toString() {
        return home.toString();
    }
}
