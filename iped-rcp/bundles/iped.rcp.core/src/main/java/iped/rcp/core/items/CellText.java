package iped.rcp.core.items;

import java.io.IOException;
import java.text.Collator;
import java.text.DecimalFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import org.apache.lucene.document.Document;
import org.apache.lucene.util.BytesRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.datasource.SleuthkitReader;
import iped.engine.localization.CategoryLocalization;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.engine.task.index.IndexItem;
import iped.localization.LocalizedProperties;
import iped.properties.BasicProps;
import iped.rcp.core.i18n.Messages;
import iped.utils.DateUtil;
import iped.utils.LocalizedFormat;

/**
 * The text of a cell of the results table (task T186, inventory TB-16): the
 * rules of the legacy {@code ResultTableModel.getValueAt}
 * ({@code ResultTableModel.java:225-359}) without a toolkit, for the table,
 * for its type-to-find, which compares the text the table shows, and for the
 * harness that compares both with the legacy model.
 *
 * <p>
 * The text of a field of the index ({@link #of}):
 * <ol>
 * <li>a row of the timeline view shows its own time stamp and event in the
 * {@code timeStamp} and {@code timeEvent} columns ({@code :260-268});</li>
 * <li>the stored values of the field, sorted when there are several: by their
 * numeric value in a numeric field ({@link IndexItem#isNumeric}), else, or
 * when a value is no number, by the collator of the default locale at primary
 * strength ({@code :270-290});</li>
 * <li>a field without text values shows its binary values, each one as
 * {@link BytesRef#toString()} ({@code :292-300});</li>
 * <li>the categories in the language of the case ({@code :302-306});</li>
 * <li>each value of a numeric field in the localized pattern
 * {@value #NUMBER_PATTERN} ({@code :69,309-312}); the values joined by
 * {@value #SEPARATOR}, the tenth one followed by {@value #CUT_MARK} and none
 * after it ({@code :313-321}); the text trimmed ({@code :323});</li>
 * <li>the four dates of a file ({@link #FILE_DATES}) in the
 * {@code ResultTableModel.DateFormat} of the catalog, in UTC, and the access
 * date of an item of a FAT file system in the {@code ResultTableModel.FATDateFormat}
 * ({@code :67-68,131-132,328-339}); a text that is no date stays as it is;</li>
 * <li>a value that cannot be read or formatted shows
 * {@code ResultTableModel.Error} ({@code :241-243,356-358}).</li>
 * </ol>
 * The name of an item shows without the highlight of the hits, which the
 * table paints over the text ({@link iped.rcp.core.search.QueryHighlights});
 * the legacy cell is then an HTML fragment with the text escaped
 * ({@code :341-354}, inventory divergence DV-76). The other columns have their
 * own texts: the row number ({@link #rowNumber}), the score ({@link #score})
 * and the bookmarks ({@link #bookmarks}).
 *
 * <p>
 * As in the legacy model, which makes its formats once, after the
 * configuration of the case was loaded, an instance keeps the formats of the
 * moment it was made ({@link #create()}): the date patterns of the catalog of
 * the UI, the number symbols of the language of the engine
 * ({@link LocalizedFormat}) and the default locale of the JVM, which the
 * configuration of the case sets, for the date symbols and the collator. The
 * formats are not thread safe: each thread uses an instance of its own.
 */
public final class CellText {

    private static final Logger LOGGER = LoggerFactory.getLogger(CellText.class);

    /** The four dates of a file, in the legacy order ({@code basicDateFields}, {@code :61}). */
    public static final List<String> FILE_DATES = List.of(BasicProps.ACCESSED, BasicProps.MODIFIED,
            BasicProps.CREATED, BasicProps.CHANGED);

    /**
     * The stored field that marks an item of a FAT file system, whose access
     * date shows without the time ({@code :331-334}). The table loads it with
     * the access date ({@link #storedFields}).
     */
    public static final String IN_FAT_FS = SleuthkitReader.IN_FAT_FS;

    /** Pattern of the numbers ({@code numberFormat}, {@code :69}). */
    public static final String NUMBER_PATTERN = "#,###.############";

    /** How many values a cell shows before it is cut ({@code :315}). */
    public static final int MAX_VALUES = 10;

    /** What follows the last value shown of a cut cell ({@code :316}). */
    public static final String CUT_MARK = " ...";

    /** Between two values of a cell ({@code :319}). */
    public static final String SEPARATOR = " | ";

    /** Key of the date pattern in the desktop catalog ({@code :67}). */
    public static final String DATE_FORMAT_KEY = "ResultTableModel.DateFormat";

    /** Key of the pattern of the access date of a FAT item in the desktop catalog ({@code :68}). */
    public static final String FAT_DATE_FORMAT_KEY = "ResultTableModel.FATDateFormat";

    /** Key of the text of a cell that cannot be read ({@code :243,358}). */
    public static final String ERROR_KEY = "ResultTableModel.Error";

    private final SimpleDateFormat dateFormat;
    private final SimpleDateFormat fatDateFormat;
    private final DecimalFormat numberFormat;
    private final Collator collator;

    /** Numeric order of the values of a numeric field ({@code :277-282}). */
    private final Comparator<String> numericOrder = (a, b) -> Double.valueOf(a).compareTo(Double.valueOf(b));

    /** The fields whose error was logged as a warning: the cells repaint, the warning is logged once. */
    private final Set<String> reportedErrors = new HashSet<>();

    private CellText(String datePattern, String fatDatePattern) {
        dateFormat = new SimpleDateFormat(datePattern);
        dateFormat.setTimeZone(TimeZone.getTimeZone("UTC"));
        fatDateFormat = new SimpleDateFormat(fatDatePattern);
        fatDateFormat.setTimeZone(TimeZone.getTimeZone("UTC"));
        numberFormat = LocalizedFormat.getDecimalInstance(NUMBER_PATTERN);
        collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
    }

    /**
     * An instance with the formats of this moment, for one thread: the date
     * patterns of the desktop catalog, the number symbols of the language of
     * the engine and the default locale of the JVM. Make it after the case
     * configuration was loaded, as the legacy model is made.
     */
    public static CellText create() {
        return new CellText(catalogText(DATE_FORMAT_KEY), catalogText(FAT_DATE_FORMAT_KEY));
    }

    /**
     * A text of the desktop catalog as the legacy {@code Messages.getString}
     * gives it to the model: formatted by {@link java.text.MessageFormat}
     * without arguments.
     */
    private static String catalogText(String key) {
        return Messages.getString(key, new Object[0]);
    }

    /**
     * The stored fields to read for cells of {@code fields}: the fields
     * themselves, and the FAT mark when the access date is one of them.
     *
     * @return a new mutable set
     */
    public static Set<String> storedFields(Collection<String> fields) {
        Set<String> load = new HashSet<>(fields);
        if (fields.contains(BasicProps.ACCESSED)) {
            load.add(IN_FAT_FS);
        }
        return load;
    }

    /** The text of the row number column: the position from 1, in the localized format ({@code :227-228}). */
    public static String rowNumber(int row) {
        return LocalizedFormat.format(row + 1);
    }

    /** The text of the score column: the score as the legacy table shows the value ({@code :252-254}). */
    public static String score(float score) {
        return Float.toString(score);
    }

    /**
     * The text of the bookmark column ({@code :256-258}): the names of the
     * bookmarks of the item in the order given, each {@code |} doubled, joined
     * by {@value #SEPARATOR} (the legacy {@code Util.concatStrings} with
     * escape); the cell paints them apart.
     */
    public static String bookmarks(List<String> names) {
        if (names == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) {
                text.append(SEPARATOR);
            }
            text.append(names.get(i).replace("|", "||"));
        }
        return text.toString();
    }

    /** The text of a cell whose value cannot be read: {@code ResultTableModel.Error}. */
    public static String error() {
        return catalogText(ERROR_KEY);
    }

    /**
     * The text of the cell of an index field for an item.
     *
     * @param item  the item of the row: a row of the timeline view shows its
     *              own time stamp and event
     * @param doc   the stored fields of the item, read with at least
     *              {@link #storedFields} of the column
     * @param field the field of the column (not the score or the bookmark
     *              column)
     * @return the text, or {@link #error()} when a value cannot be read or
     *         formatted
     */
    public String of(IItemId item, Document doc, String field) {
        try {
            if (item instanceof TimeItemId timeItem) {
                if (BasicProps.TIMESTAMP.equals(field)) {
                    return timeItem.getTimeStampValue();
                }
                if (BasicProps.TIME_EVENT.equals(field)) {
                    return timeItem.getTimeEventValue();
                }
            }
            return ofDocument(doc, field);
        } catch (IOException | RuntimeException e) {
            if (reportedErrors.add(field)) {
                LOGGER.warn("Error rendering field {}", field, e);
            } else {
                LOGGER.debug("Error rendering field {}", field, e);
            }
            return error();
        }
    }

    private String ofDocument(Document doc, String field) {
        boolean numeric = IndexItem.isNumeric(field);
        String[] values = doc.getValues(field);
        if (values.length > 1) {
            sort(values, numeric);
        }
        if (values.length == 0) {
            BytesRef[] bytes = doc.getBinaryValues(field);
            if (bytes.length > 0) {
                values = new String[bytes.length];
                for (int i = 0; i < bytes.length; i++) {
                    values[i] = bytes[i].toString();
                }
            }
        }
        if (isCategoryColumn(field)) {
            for (int i = 0; i < values.length; i++) {
                values[i] = CategoryLocalization.getInstance().getLocalizedCategory(values[i]);
            }
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (numeric) {
                values[i] = numberFormat.format(Double.valueOf(values[i]));
            }
            text.append(values[i]);
            if (i != values.length - 1) {
                if (i == MAX_VALUES - 1) {
                    text.append(CUT_MARK);
                    break;
                }
                text.append(SEPARATOR);
            }
        }
        String value = text.toString().trim();
        if (value.isEmpty() || !FILE_DATES.contains(field)) {
            return value;
        }
        try {
            // the legacy parse reads the first date of the text and ignores the rest
            Date date = DateUtil.stringToDate(value);
            if (BasicProps.ACCESSED.equals(field) && doc.get(IN_FAT_FS) != null) {
                return fatDateFormat.format(date);
            }
            return dateFormat.format(date);
        } catch (ParseException | RuntimeException e) {
            // a text that is no date shows as it is (:337-339)
            return value;
        }
    }

    /**
     * Sorts the values of a cell as the legacy model: numerically in a
     * numeric field, and when a value is no number (or the field is not
     * numeric) by the collator, from the order the numeric sort left.
     */
    private void sort(String[] values, boolean numeric) {
        if (numeric) {
            try {
                Arrays.sort(values, numericOrder);
                return;
            } catch (NumberFormatException e) {
                // sorted by the collator below, as the legacy model does
            }
        }
        Arrays.sort(values, collator);
    }

    /**
     * Whether the column of {@code field} is the category column: the legacy
     * model compares the header of the column, the localized name of its
     * field with the first letter in upper case ({@code updateCols},
     * {@code :119-122}), with the localized name of the category field,
     * ignoring case ({@code :302}).
     */
    private static boolean isCategoryColumn(String field) {
        String localized = LocalizedProperties.getLocalizedField(field);
        String header = localized.isEmpty() ? localized
                : localized.substring(0, 1).toUpperCase() + localized.substring(1);
        return LocalizedProperties.getLocalizedField(BasicProps.CATEGORY).equalsIgnoreCase(header);
    }
}
