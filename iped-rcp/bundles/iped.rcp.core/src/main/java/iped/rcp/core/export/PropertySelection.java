package iped.rcp.core.export;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.task.index.IndexItem;
import iped.rcp.core.metadata.FieldGroups;

/**
 * The properties the CSV exports write (task T152, parity inventory EX-01 and
 * EX-08): the choice of the legacy "Choose Properties" dialog
 * ({@code iped.app.ui.columns.ColumnsSelectUI}), kept where the legacy keeps
 * it, so both UIs share it: a serialized {@link TreeSet} of the legacy names
 * of the properties (the bookmark and score columns by their localized
 * headers) in {@value #FILE_NAME} of the module folder of the first case.
 * Without a saved choice the dialog starts with the legacy default
 * properties ({@link #defaults()}).
 *
 * <p>
 * The file is read with a filter that admits only the classes of the legacy
 * format (a set of strings); anything else is logged and read as no choice.
 */
public final class PropertySelection {

    /** The file of the choice, relative to the module folder of the first case. */
    public static final String FILE_NAME = "data/selectedProps.dat"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(PropertySelection.class);

    /** Classes of the legacy format. */
    private static final Set<Class<?>> FILE_CLASSES = Set.of(TreeSet.class, String.class);

    private static final ObjectInputFilter FILE_FILTER = info -> {
        if (info.depth() > 4 || info.references() > 1_000_000 || info.streamBytes() > 64_000_000) {
            return ObjectInputFilter.Status.REJECTED;
        }
        Class<?> type = info.serialClass();
        if (type == null) {
            return ObjectInputFilter.Status.UNDECIDED;
        }
        return FILE_CLASSES.contains(type) ? ObjectInputFilter.Status.ALLOWED : ObjectInputFilter.Status.REJECTED;
    };

    private PropertySelection() {
    }

    /** The file of the choice of the case of {@code source}. */
    public static File file(IPEDMultiSource source) {
        return new File(source.getAtomicSources().get(0).getModuleDir(), FILE_NAME);
    }

    /**
     * The default properties of the legacy dialog
     * ({@code ColumnsSelectUI.getDefaultProperties}), by legacy name.
     */
    public static Set<String> defaults() {
        return Set.of(FieldGroups.legacyName(FieldGroups.BOOKMARK), IndexItem.NAME, IndexItem.EXT,
                IndexItem.TYPE, IndexItem.LENGTH, IndexItem.DELETED, IndexItem.CATEGORY, IndexItem.CREATED,
                IndexItem.MODIFIED, IndexItem.ACCESSED, IndexItem.CHANGED, IndexItem.HASH, IndexItem.PATH);
    }

    /**
     * The saved choice, or an empty set when there is none or it cannot be
     * read (the legacy {@code ColumnsSelectUI.loadSavedFields}).
     */
    public static TreeSet<String> load(File file) {
        TreeSet<String> names = new TreeSet<>();
        if (!file.exists()) {
            return names;
        }
        // the file stream is a resource of its own: the ObjectInputStream
        // constructor fails on a file without the serialization header, and
        // the file must not stay open then (the legacy Util.readObject leaves
        // it open, which on Windows keeps it from being deleted)
        try (InputStream fileIn = new FileInputStream(file);
                ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(fileIn))) {
            in.setObjectInputFilter(FILE_FILTER);
            Object read = in.readObject();
            if (read instanceof Set<?> set) {
                for (Object name : set) {
                    if (name instanceof String text) {
                        names.add(text);
                    }
                }
            } else {
                LOGGER.warn("Unexpected content in {}: {}", file, read == null ? null : read.getClass()); //$NON-NLS-1$
            }
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            LOGGER.warn("Error reading the chosen properties from {}", file, e); //$NON-NLS-1$
            names.clear();
        }
        return names;
    }

    /**
     * Saves the choice as the legacy dialog does on OK
     * ({@code ColumnsSelectUI.saveSelectedProps}): nothing for an empty choice.
     */
    public static void save(File file, Collection<String> names) throws IOException {
        TreeSet<String> sorted = new TreeSet<>(names);
        if (sorted.isEmpty()) {
            return;
        }
        try (OutputStream fileOut = new FileOutputStream(file);
                ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(fileOut))) {
            out.writeObject(sorted);
        }
    }
}
