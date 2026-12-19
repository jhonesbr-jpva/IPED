package iped.rcp.core.export;

import java.io.File;
import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The triage mode of the legacy analysis UI, {@code -DenableTriageGui} (task
 * T191, parity inventory WS-10). Toolkit-free, so the unit tests run the same
 * code as the export jobs of the UI.
 *
 * <p>
 * The legacy UI turns the mode on when the system property
 * {@value #PROPERTY} exists, whatever its value ({@code App.triageGui},
 * {@code App.java:199}); no launcher of the release sets it, so it is set by
 * hand: for the RCP, a {@code -DenableTriageGui} line after {@code -vmargs} in
 * {@code ui/iped-ui.ini}, on the command line of the launcher (after
 * {@code -vmargs}; the product appends it to its own VM arguments since task
 * T228), or, since T228, a line of the {@code IPED-SearchApp.l4j.ini} next to
 * the {@code IPED-SearchApp.exe} of a case (a leading argument of
 * {@code IPED-SearchApp.sh} on Linux): the case shims forward the system
 * properties given to them to the JVM of the UI, as the legacy
 * {@code BootstrapUI} does. In the mode:
 * <ul>
 * <li>the search bar shows the button "Export checked items to ZIP"
 * ({@code App.ExportZip}), the "Export checked file tree to ZIP" of the whole
 * case ({@code App.java:553,596-597,797-800}, {@code AppListener.java:189-191});</li>
 * <li>the ZIP of a file tree export and the ZIP of the checked items get the
 * suffix {@code _MD5_<hash>} in their name once written, with the MD5 the
 * export shows at its end ({@link #appendHashSuffix}; legacy
 * {@code ExportFileTree.appendHashSuffixIfTriageMode}, called from the
 * {@code done} of {@code ExportFileTree} and of {@code ExportFilesToZip}),
 * while the MD5 window shows the path of before the rename, as the legacy
 * one does.</li>
 * </ul>
 * The vertical layout of the legacy mode ({@code verticalLayout}, the layout
 * of "change disposition") is not ported: it follows the decision on the
 * divergence DV-22.
 *
 * <p>
 * The legacy reads the property once, when its window class loads; here it is
 * read when it is needed (when the search bar is created, when an export
 * starts), which gives the same answer, since nothing in the process changes
 * it.
 */
public final class TriageMode {

    /** The system property of the legacy triage mode ({@code App.java:199}). */
    public static final String PROPERTY = "enableTriageGui"; //$NON-NLS-1$

    /** What the legacy puts between the name of the ZIP and its MD5 ({@code ExportFileTree.java:372}). */
    static final String HASH_SUFFIX = "_MD5_"; //$NON-NLS-1$

    private static final String ZIP_EXTENSION = ".zip"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(TriageMode.class);

    private TriageMode() {
    }

    /** Whether the triage mode is on: the system property {@value #PROPERTY} exists, with any value, as in the legacy. */
    public static boolean isOn() {
        return System.getProperty(PROPERTY) != null;
    }

    /**
     * The name the triage mode gives to the ZIP {@code zip} with the MD5
     * {@code md5}: {@code _MD5_<md5>} before the {@code .zip} extension of its
     * name, in the folder of the file, as the legacy puts it
     * ({@code ExportFileTree.java:370-372}). The extension is the one the name
     * has, in its case: the legacy looks for {@code .zip} in lower case in the
     * whole path, so with another case it failed, or took a {@code .zip} of a
     * folder of the path (divergence DV-117). A name without the extension
     * (the exports always add it) gets the suffix and the extension at its
     * end.
     *
     * @param md5 the MD5 of the file, as the export shows it (upper case)
     */
    public static File withHashSuffix(File zip, String md5) {
        Objects.requireNonNull(md5, "md5"); //$NON-NLS-1$
        String name = zip.getName();
        boolean hasExtension = name.toLowerCase(Locale.ROOT).endsWith(ZIP_EXTENSION);
        String stem = hasExtension ? name.substring(0, name.length() - ZIP_EXTENSION.length()) : name;
        String extension = hasExtension ? name.substring(stem.length()) : ZIP_EXTENSION;
        return new File(zip.getAbsoluteFile().getParentFile(), stem + HASH_SUFFIX + md5 + extension);
    }

    /**
     * Renames the written ZIP {@code zip} to {@link #withHashSuffix its name
     * with the MD5}, as the legacy does at the end of a ZIP export in the
     * triage mode, with {@link File#renameTo} like it. A rename that fails
     * (the file is gone, or the name is taken on a system that does not
     * replace it) leaves the file as it is, as in the legacy, which ignores
     * the failure; here it is logged.
     *
     * @return the file under its final name: the new one, or {@code zip}
     *         when the rename failed
     */
    public static File appendHashSuffix(File zip, String md5) {
        File renamed = withHashSuffix(zip, md5);
        if (zip.renameTo(renamed)) {
            LOGGER.info("Triage mode: {} renamed to {}", zip.getAbsolutePath(), renamed.getName()); //$NON-NLS-1$
            return renamed;
        }
        LOGGER.warn("Triage mode: {} could not be renamed to {}", zip.getAbsolutePath(), renamed.getName()); //$NON-NLS-1$
        return zip;
    }
}
