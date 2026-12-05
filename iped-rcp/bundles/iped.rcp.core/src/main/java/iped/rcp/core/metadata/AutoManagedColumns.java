package iped.rcp.core.metadata;

import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.config.AnalysisConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.LoadIndexFields;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;

/**
 * Columns managed automatically after each search (task T162, parity
 * inventory TB-13): toolkit-free port of the legacy
 * {@code ColumnsManagerUI.updateDinamicCols()} and
 * {@code ColumnsManager.getUsedCols()}, which live in the Swing UI module and
 * work on the {@code JTable} of the {@code App} singleton. Same rule, same
 * sample, same order. Any change here is a parity break (SC-001).
 *
 * <p>
 * The rule, after a search whose result is neither the whole case nor empty
 * ({@link #appliesTo}), with the option on ({@code autoManageCols} of
 * {@code conf/AnalysisConfig.txt}, on by default, or the check box of the
 * columns dialog):
 * <ol>
 * <li>{@link #usedFields}: the index fields with a stored value in a sample
 * of the result, one item every {@code max(1, size / 50)}, as a set that
 * ignores case and accents ({@code Collator.PRIMARY});</li>
 * <li>{@link #arrange}: the visible columns that the sample does not use are
 * hidden, except the first {@value #DEFAULT_PINNED_COLUMNS} (pinned) and
 * {@code size}; the used fields that are not visible are appended, in the
 * order of the set; then message and communication columns go right after the
 * pinned ones, the new ones followed by the new UFED columns, and the
 * message and communication columns that were already visible move before
 * them.</li>
 * </ol>
 *
 * <p>
 * Quirks kept from the legacy code: a pinned column is recognized by its
 * header (the localized label with the first letter in upper case) compared,
 * ignoring case, with the field name, so a column whose label is localized
 * (in pt-BR, for instance, {@code name} is "Nome") is not kept by its
 * position; and the stride of the sample can take up to about twice
 * {@value #MAX_ITEMS_TO_CHECK} items. Where the legacy code would fail (a
 * column moved past the end of a table with fewer columns than the pinned
 * ones), the column goes to the end instead.
 */
public final class AutoManagedColumns {

    /** Items the legacy code samples per search, at least (the stride is size / 50). */
    public static final int MAX_ITEMS_TO_CHECK = 50;

    /**
     * Columns of the results table that are never hidden: the legacy
     * {@code ColumnsManagerUI.firstColsToPin} (10, counting the row number and
     * check box columns of the legacy table) without the two fixed columns.
     * Adjustable in the legacy UI ({@code MenuClass.PinFirstCols}, task T153).
     */
    public static final int DEFAULT_PINNED_COLUMNS = 8;

    private static final Logger LOGGER = LoggerFactory.getLogger(AutoManagedColumns.class);

    private AutoManagedColumns() {
    }

    /**
     * Whether columns are managed automatically by default: the
     * {@code autoManageCols} option of the open case's configuration (legacy
     * {@code ColumnsManager} constructor); true, the legacy default, when no
     * configuration is loaded yet.
     */
    public static boolean enabledByConfiguration() {
        ConfigurationManager configuration = ConfigurationManager.get();
        AnalysisConfig analysis = configuration == null ? null : configuration.findObject(AnalysisConfig.class);
        return analysis == null || analysis.isAutoManageCols();
    }

    /**
     * Whether a search result changes the columns: not when it lists the whole
     * case or nothing (legacy {@code updateDinamicCols()}).
     */
    public static boolean appliesTo(int resultSize, int totalItems) {
        return resultSize != totalItems && resultSize != 0;
    }

    /**
     * The index fields with a stored value in the sample of {@code result}
     * (legacy {@code getUsedCols}), in a set that ignores case and accents.
     *
     * @param canceled checked before each sampled item
     * @return the fields, or {@code null} when canceled
     */
    public static NavigableSet<String> usedFields(IPEDMultiSource source, MultiSearchResult result,
            BooleanSupplier canceled) {
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        TreeSet<String> used = new TreeSet<>(collator);
        String[] indexFields = LoadIndexFields.getFields(source.getAtomicSources());
        IndexReader reader = source.getReader();
        int length = result.getLength();
        int interval = Math.max(1, length / MAX_ITEMS_TO_CHECK);
        for (int i = 0; i < length; i += interval) {
            if (canceled.getAsBoolean()) {
                return null;
            }
            IItemId item = result.getItem(i);
            try {
                Document doc = reader.document(source.getLuceneId(item));
                for (String field : indexFields) {
                    if (doc.getField(field) != null) {
                        used.add(field);
                    }
                }
            } catch (IOException e) {
                // as the legacy code: the item is left out of the sample
                LOGGER.warn("Could not read the fields of item {} for the automatic columns", item, e);
            }
        }
        return used;
    }

    /**
     * The visible columns after a search (legacy
     * {@code updateDinamicCols(Set)}).
     *
     * @param visible the visible fields, in display order (the score and
     *                bookmark pseudo-fields of {@link FieldGroups} included)
     * @param used    the result of {@link #usedFields}
     * @param pinned  how many of the first columns are never hidden
     * @return the fields to show, in display order
     */
    public static List<String> arrange(List<String> visible, Set<String> used, int pinned) {
        List<String> columns = new ArrayList<>(visible);

        // pinned: the headers of the first columns, compared with field names
        Set<String> pinnedHeaders = new HashSet<>();
        for (int i = 0; i < Math.min(pinned, columns.size()); i++) {
            pinnedHeaders.add(header(columns.get(i)).toLowerCase());
        }

        // hide the columns the sample does not use
        for (String field : visible) {
            String legacy = FieldGroups.legacyName(field);
            if (!used.contains(legacy) && !pinnedHeaders.contains(legacy.toLowerCase())
                    && !legacy.equals(BasicProps.LENGTH)) {
                columns.remove(field);
            }
        }

        // show the used fields, at the end
        int newColStart = columns.size();
        for (String field : used) {
            if (!columns.contains(field)) {
                columns.add(field);
            }
        }

        // move important new columns to the front
        int newPosEmail = pinned;
        int newPosOther = pinned;
        for (int i = newColStart; i < columns.size(); i++) {
            String header = header(columns.get(i));
            if (isCommunication(header)) {
                move(columns, i, newPosEmail++);
                newPosOther++;
            } else if (header.toLowerCase().startsWith(ExtraProperties.UFED_META_PREFIX)) {
                move(columns, i, newPosOther++);
            }
        }

        // move important old columns to the front
        int lastOldCol = newColStart - 1 + newPosOther - pinned;
        newPosEmail = pinned;
        for (int i = newPosOther; i <= lastOldCol && i < columns.size(); i++) {
            if (isCommunication(header(columns.get(i)))) {
                move(columns, i, newPosEmail++);
            }
        }
        return columns;
    }

    /** Header of the column of a field in the legacy table: its label, first letter in upper case. */
    static String header(String field) {
        String label = FieldGroups.labelOf(field);
        return label.isEmpty() ? label : label.substring(0, 1).toUpperCase() + label.substring(1);
    }

    private static boolean isCommunication(String header) {
        return header.startsWith(ExtraProperties.MESSAGE_PREFIX)
                || header.startsWith(ExtraProperties.COMMUNICATION_PREFIX);
    }

    /**
     * The legacy {@code TableColumnModel.moveColumn(from, to)}, with
     * {@code to} kept inside the list (the legacy table would fail there).
     */
    private static void move(List<String> columns, int from, int to) {
        String field = columns.remove(from);
        columns.add(Math.min(to, columns.size()), field);
    }
}
