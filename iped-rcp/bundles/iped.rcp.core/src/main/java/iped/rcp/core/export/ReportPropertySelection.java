package iped.rcp.core.export;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;

/**
 * The properties of the items that the HTML report shows (task T190, parity
 * inventory EX-03): the choice of the legacy report properties dialog
 * ({@code iped.app.ui.columns.ColumnsSelectReportUI}, opened by the
 * "Properties" button of {@code ReportDialog}), kept where the legacy keeps
 * it, in the file the report generation reads
 * ({@code HTMLReportTask.SELECTED_PROPERTIES_FILE}): {@value #HOME_FILE} in
 * the home folder of the user ({@code user.home}), in the format of
 * {@link PropertySelection} (a serialized {@link TreeSet} of the legacy names
 * of the properties). Both UIs read and write the same file, and the report
 * the RCP launches reads it.
 *
 * <p>
 * Without a saved choice the dialog starts with the basic properties of the
 * report ({@link #BASIC}), the ones the report shows when there is no file;
 * the path and the identifier of the item in its source are always chosen
 * ({@link #REQUIRED}).
 *
 * <p>
 * The engine values are copied here instead of read from
 * {@code HTMLReportTask}: its class initializer needs the engine configuration
 * of a case, which a UI process without an open case does not have. The parity
 * harness checks the copies against the engine ({@code ReportPropertiesParityTest}).
 */
public final class ReportPropertySelection {

    /**
     * System property naming the file of the choice instead of the legacy
     * {@code ~/.iped/reportProps.dat} (tests, which must not touch the files of
     * the user).
     */
    public static final String FILE_PROP = "iped.rcp.reportprops.file";

    /**
     * The file of the choice, relative to the home folder of the user: the
     * {@code HTMLReportTask.SELECTED_PROPERTIES_FILE} of the engine.
     */
    public static final String HOME_FILE = ".iped/reportProps.dat"; //$NON-NLS-1$

    /**
     * The basic properties of the report, in the order of the engine list
     * {@code HTMLReportTask.basicReportProps}: the choice the report shows
     * without a file, and the one the legacy dialog starts with then.
     */
    public static final List<String> BASIC = List.of(BasicProps.NAME, BasicProps.PATH, BasicProps.TYPE,
            BasicProps.LENGTH, BasicProps.CREATED, BasicProps.MODIFIED, BasicProps.ACCESSED, BasicProps.DELETED,
            BasicProps.CARVED, BasicProps.HASH, IndexItem.ID_IN_SOURCE);

    /**
     * The properties the legacy report dialog always checks and does not let
     * the user uncheck ({@code ColumnsSelectReportUI.disableRequiredPropertiesCheckBoxes}):
     * the item identifier in its source, which the report links to the
     * exported file, and the path.
     */
    public static final Set<String> REQUIRED = Set.of(IndexItem.ID_IN_SOURCE, BasicProps.PATH);

    private ReportPropertySelection() {
    }

    /**
     * The file of the choice: the file of {@link #FILE_PROP} when set, else
     * {@value #HOME_FILE} in the {@code user.home} of this process, the file
     * of the legacy dialog and of {@code HTMLReportTask}.
     */
    public static File file() {
        String override = System.getProperty(FILE_PROP);
        if (override != null && !override.isBlank()) {
            return new File(override.trim());
        }
        return new File(System.getProperty("user.home"), HOME_FILE); //$NON-NLS-1$
    }

    /**
     * The choice the dialog opens with (the legacy {@code ColumnsSelectUI}
     * constructor of the report dialog): the saved one, or the basic
     * properties when there is none or it cannot be read.
     */
    public static TreeSet<String> initial(File file) {
        TreeSet<String> saved = load(file);
        return saved.isEmpty() ? new TreeSet<>(BASIC) : saved;
    }

    /**
     * The saved choice, or an empty set when there is none or it cannot be read
     * ({@link PropertySelection#load}: read with the filter of the classes of
     * the legacy format, and the file is closed also without the header of the
     * serialization).
     */
    public static TreeSet<String> load(File file) {
        return PropertySelection.load(file);
    }

    /**
     * Saves the choice as the legacy dialog does on OK
     * ({@code ColumnsSelectUI.saveSelectedProps}): a sorted set, nothing for
     * an empty choice. The folder of the file is created when it is missing
     * (the legacy writer fails then; the folder of the user exists once the
     * engine configuration of a case was loaded, which writes
     * {@code ~/.iped/ipedRoot.txt}).
     */
    public static void save(File file, Collection<String> names) throws IOException {
        if (names.isEmpty()) {
            return;
        }
        File folder = file.getAbsoluteFile().getParentFile();
        if (folder != null && !folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) {
            throw new IOException("Cannot create the folder of " + file); //$NON-NLS-1$
        }
        PropertySelection.save(file, names);
    }
}
