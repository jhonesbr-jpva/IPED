package iped.rcp.core.filters;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.FieldInfos;

import iped.engine.data.IPEDMultiSource;
import iped.engine.task.index.IndexItem;
import iped.exception.QueryNodeException;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.CellText;
import iped.utils.DateUtil;

/**
 * The menu of the value of a cell of the results table, which Ctrl and the
 * right button open on the cell (task T187, inventory TB-17): the entries of
 * the legacy {@code FieldValuePopupMenu} ({@code FieldValuePopupMenu.java:69-179})
 * and the filters they make ({@code :195-243}), without a toolkit. The UI
 * shows the entries ({@code iped.rcp.views.CellValueMenu}) and puts the filter
 * of the entry chosen in the column filters ({@link ColumnFilters#set}).
 *
 * <p>
 * The value is the text of the cell ({@link CellText}, task T186), as the
 * legacy menu takes the value of the cell from the table model. The entries:
 * <ol>
 * <li>the value, with a button that copies it, when the cell has text
 * ({@link #showsValue()});</li>
 * <li>when the cell has text, "Equals"; then, for a numeric field
 * ({@link IndexItem#isNumeric}), "less than" and "greater than"; for a value
 * that reads as a date (the pattern of the cell dates of the catalog, else
 * the date of the index), "before" and "after"; for any other value, "starts
 * with", "contains" and "does not contain";</li>
 * <li>"empty" and "not empty".</li>
 * </ol>
 * In a field of several values (doc values neither of one number nor of one
 * text), a valued entry whose cell shows several values (separated by
 * {@value CellText#SEPARATOR}) is a submenu with an item per value
 * ({@code createValuedMenuItem}, {@code :152-179}).
 *
 * <p>
 * Not thread safe: the UI thread makes a menu and the filter of its entry.
 */
public final class FieldValueMenu {

    /** The entries of the menu, with the key of their text in the desktop catalog. */
    public enum Kind {
        EQUALS("FieldValuePopupMenu.Equals"), //$NON-NLS-1$
        LESS_THAN("FieldValuePopupMenu.LessThan"), //$NON-NLS-1$
        GREATER_THAN("FieldValuePopupMenu.GreaterThan"), //$NON-NLS-1$
        BEFORE("FieldValuePopupMenu.Before"), //$NON-NLS-1$
        AFTER("FieldValuePopupMenu.After"), //$NON-NLS-1$
        STARTS_WITH("FieldValuePopupMenu.StartsWith"), //$NON-NLS-1$
        CONTAINS("FieldValuePopupMenu.Contains"), //$NON-NLS-1$
        NOT_CONTAINS("FieldValuePopupMenu.NotContains"), //$NON-NLS-1$
        EMPTY("FieldValuePopupMenu.Empty"), //$NON-NLS-1$
        NON_EMPTY("FieldValuePopupMenu.NonEmpty"); //$NON-NLS-1$

        private final String key;

        Kind(String key) {
            this.key = key;
        }

        /** The key of the text of the entry in the desktop catalog. */
        public String key() {
            return key;
        }

        /** The text of the entry, as the legacy {@code Messages.get} gives it: unformatted. */
        public String text() {
            return Messages.getString(key);
        }
    }

    /**
     * An entry of the menu: one item, or, with more than one value, a submenu
     * with an item per value.
     *
     * @param values the values the entry filters by: the value of the cell, or
     *               each of its values; none for "empty" and "not empty"
     */
    public record Entry(Kind kind, List<String> values) {

        public Entry {
            Objects.requireNonNull(kind);
            values = List.copyOf(values);
        }

        /** Whether the entry is a submenu with an item per value. */
        public boolean isSubmenu() {
            return values.size() > 1;
        }
    }

    /** How the legacy menu splits the text of a cell into its values ({@code :158}). */
    private static final String VALUES_SEPARATOR = "\\s\\|\\s"; //$NON-NLS-1$

    private final String field;
    private final String value;
    private final boolean date;
    private final SimpleDateFormat cellDates;
    private final List<Entry> entries;

    private FieldValueMenu(String field, String value, boolean singleValued) {
        this.field = field;
        this.value = value;
        // the cell dates of the catalog, in the time zone of the JVM, as the
        // legacy menu makes its format (the patterns end with the zone)
        cellDates = new SimpleDateFormat(Messages.getString(CellText.DATE_FORMAT_KEY, new Object[0]));
        date = !value.isEmpty() && isDate(value);
        List<Entry> made = new ArrayList<>();
        if (!value.isEmpty()) {
            made.add(valued(Kind.EQUALS, singleValued));
            if (IndexItem.isNumeric(field)) {
                made.add(valued(Kind.LESS_THAN, singleValued));
                made.add(valued(Kind.GREATER_THAN, singleValued));
            } else if (date) {
                made.add(valued(Kind.BEFORE, singleValued));
                made.add(valued(Kind.AFTER, singleValued));
            } else {
                made.add(valued(Kind.STARTS_WITH, singleValued));
                made.add(valued(Kind.CONTAINS, singleValued));
                made.add(valued(Kind.NOT_CONTAINS, singleValued));
            }
        }
        made.add(new Entry(Kind.EMPTY, List.of()));
        made.add(new Entry(Kind.NON_EMPTY, List.of()));
        entries = List.copyOf(made);
    }

    /**
     * The menu of the cell of {@code field} that shows {@code value}, with
     * the field types of {@code fieldInfos} (cheap: the field infos of the
     * index are read when it opens).
     *
     * @param fieldInfos the field infos of the case index (its leaf reader),
     *                   which tell a field of one value (numeric or text doc
     *                   values: the legacy {@code isSingleValuedField}) from a
     *                   field of several
     * @param field      the field of the column
     * @param value      the text of the cell; {@code null} counts as empty
     */
    public static FieldValueMenu of(FieldInfos fieldInfos, String field, String value) {
        Objects.requireNonNull(field);
        return new FieldValueMenu(field, value == null ? "" : value, isSingleValued(fieldInfos, field));
    }

    /**
     * Whether the field has the doc values of one number or one text per item
     * ({@code MetadataSearchable.isSingleValuedField}, which reads the doc
     * values themselves).
     */
    static boolean isSingleValued(FieldInfos fieldInfos, String field) {
        FieldInfo info = fieldInfos == null ? null : fieldInfos.fieldInfo(field);
        if (info == null) {
            return false;
        }
        DocValuesType type = info.getDocValuesType();
        return type == DocValuesType.NUMERIC || type == DocValuesType.SORTED;
    }

    public String field() {
        return field;
    }

    /** The text of the cell. */
    public String value() {
        return value;
    }

    /** Whether the menu shows the value, with its copy button: the cell has text. */
    public boolean showsValue() {
        return !value.isEmpty();
    }

    /** Whether the value reads as a date (before and after; the dates of the range filters). */
    public boolean isDate() {
        return date;
    }

    /** The entries, in the legacy order. */
    public List<Entry> entries() {
        return entries;
    }

    /**
     * The filter of {@code kind} for {@code chosen} (legacy
     * {@code actionPerformed}, {@code :195-243}): "equals" and "starts with"
     * filter the listed items by the value as it is; "contains" and "does not
     * contain" add a phrase of the value to the query; "empty" and "not empty"
     * add whether the field is there; the ranges ("less than" and "greater
     * than", "before" and "after") add the range up to or from the value, a
     * value of a date menu first turned into the date of the index when it
     * reads in the pattern of the cell dates.
     *
     * @param chosen the value of the entry: the value of the cell, or the
     *               value of the submenu item chosen; ignored by "empty" and
     *               "not empty"
     * @throws NumberFormatException         "equals" in a numeric field over a
     *                                       text that is no number (the legacy
     *                                       action ends there: nothing changes)
     * @throws UnsupportedOperationException "starts with" in a numeric field
     * @throws iped.exception.ParseException when the expression of a query
     *                                       filter does not parse
     * @throws QueryNodeException            likewise
     */
    public ColumnFilter filterOf(Kind kind, String chosen, IPEDMultiSource source)
            throws iped.exception.ParseException, QueryNodeException {
        return switch (kind) {
            case EQUALS -> ColumnFilters.equalTo(field, chosen);
            case STARTS_WITH -> ColumnFilters.startsWith(field, chosen);
            default -> ColumnFilters.expression(source, field, expressionOf(kind, chosen));
        };
    }

    /**
     * The expression of a query filter of {@code kind} for {@code chosen}, as
     * the legacy manager builds it; {@code null} for the value filters
     * ("equals" and "starts with").
     */
    String expressionOf(Kind kind, String chosen) {
        return switch (kind) {
            case EQUALS, STARTS_WITH -> null;
            case CONTAINS -> ColumnFilters.containsExpression(field, chosen);
            case NOT_CONTAINS -> ColumnFilters.notContainsExpression(field, chosen);
            case EMPTY -> ColumnFilters.emptyExpression(field);
            case NON_EMPTY -> ColumnFilters.nonEmptyExpression(field);
            case LESS_THAN, BEFORE -> ColumnFilters.lessThanExpression(field, rangeValue(chosen));
            case GREATER_THAN, AFTER -> ColumnFilters.greaterThanExpression(field, rangeValue(chosen));
        };
    }

    /**
     * The value of a range filter: in a date menu, the date of the index of a
     * value in the pattern of the cell dates (a value that does not read in it
     * stays as it is: the date of the index of a timeline row, for instance),
     * as the legacy action ({@code :226-237}).
     */
    private String rangeValue(String chosen) {
        if (date) {
            try {
                return DateUtil.dateToString(cellDates.parse(chosen));
            } catch (ParseException e) {
                // the legacy checks the date of the index and keeps the value
            }
        }
        return chosen;
    }

    /** An entry with the value, or with each of the values of a field of several ({@code :152-179}). */
    private Entry valued(Kind kind, boolean singleValued) {
        if (!singleValued) {
            String[] values = value.split(VALUES_SEPARATOR);
            if (values.length > 1) {
                return new Entry(kind, List.of(values));
            }
        }
        return new Entry(kind, List.of(value));
    }

    /**
     * Whether a text reads as a date ({@code :181-193}): in the pattern of the
     * cell dates, else as a date of the index.
     */
    private boolean isDate(String text) {
        try {
            cellDates.parse(text);
            return true;
        } catch (ParseException | RuntimeException e) {
            try {
                DateUtil.stringToDate(text);
                return true;
            } catch (ParseException | RuntimeException e1) {
                return false;
            }
        }
    }
}
