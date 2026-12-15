package iped.rcp.core.filters;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedNumericDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.NumericUtils;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.localization.CategoryLocalization;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.search.IMultiSearchResult;

/**
 * One filter of a column of the results table (task T187, inventories TB-17
 * and TB-18): what the legacy {@code TableHeaderFilterManager} keeps for a
 * field, one filter per field ({@code TableHeaderFilterManager.java:36-38}).
 * {@link ColumnFilters} holds them, in the {@link FilterStateService#COLUMNS}
 * slot, and makes them ({@link ColumnFilters#contains} and the other
 * factories), as the legacy {@code add*Filter} methods make them.
 *
 * <p>
 * Three kinds, as in the legacy UI:
 * <ul>
 * <li>{@link Expression}: a query the search adds to its own (contains, does
 * not contain, less than, greater than, empty and not empty), the legacy
 * {@code addQueryFilter} ({@code :61-85});</li>
 * <li>{@link ValueFilter}: a filter of the listed items by the doc values of
 * the field, the legacy {@code EqualsFilter} and {@code StartsWithFilter}
 * ({@code iped.app.ui.filters}), which read the source of the result they
 * filter, so a near-live reload needs no rebuild (task T156);</li>
 * <li>{@link Values}: the values chosen in the list of the header of the
 * column, the legacy {@code ValueCountQueryFilter} ({@code :123-129}),
 * applied by the ords of the count the list showed, outside the query; it
 * reads the source of that count, so a near-live reload rebuilds it
 * ({@link ColumnFilters#on}, task T156).</li>
 * </ul>
 */
public sealed interface ColumnFilter permits ColumnFilter.Expression, ColumnFilter.ValueFilter, ColumnFilter.Values {

    /** The field of the column, as stored in the index (not escaped). */
    String field();

    /**
     * The text of the filter in the active filters, the {@code toString} of
     * the legacy filter: the expression of a query filter,
     * {@code field="value"} and {@code field=value*} for the value filters.
     */
    String label();

    /**
     * The query this filter adds to the query of the search, or {@code null}
     * for a filter of the listed items.
     */
    default Query query() {
        return null;
    }

    /**
     * A filter of the search query (legacy {@code addQueryFilter}): the
     * expression the legacy method builds, parsed by the {@code QueryBuilder}
     * of the case, as the legacy filter parses it at the first search.
     *
     * @param field      the field of the column
     * @param expression the expression, with the field and the value escaped
     * @param query      the expression parsed
     */
    record Expression(String field, String expression, Query query) implements ColumnFilter {

        public Expression {
            Objects.requireNonNull(field);
            Objects.requireNonNull(expression);
            Objects.requireNonNull(query);
        }

        @Override
        public String label() {
            return expression;
        }
    }

    /**
     * A filter of the listed items by the doc values of the field: the port
     * without the {@code App} singleton of the legacy {@code ValueFilter}
     * ({@code ValueFilter.java:27-108}) and of the doc values it reads
     * ({@code MetadataSearchable.loadDocValues}). The numbers are read from
     * the text of the cell when the filter is made, as the legacy constructor
     * reads them, so a text that is no number fails there
     * ({@link NumberFormatException}). The doc values are read, and the value
     * looked up, each time the filter applies, on the source of the result it
     * filters, in the order of that result.
     */
    abstract sealed class ValueFilter implements ColumnFilter permits Equals, StartsWith {

        private final String field;
        private final String value;
        final boolean numeric;
        final long refVal;

        ValueFilter(String field, String value) {
            this.field = Objects.requireNonNull(field);
            this.value = Objects.requireNonNull(value);
            numeric = IndexItem.isNumeric(field);
            long ref = 0;
            if (numeric) {
                if (IndexItem.isFloat(field)) {
                    ref = NumericUtils.floatToSortableInt(Float.valueOf(value));
                } else if (IndexItem.isDouble(field)) {
                    ref = NumericUtils.doubleToSortableLong(Double.valueOf(value));
                } else {
                    // the legacy drops the separators of the localized text
                    ref = Long.valueOf(value.replace(",", "").replace(".", ""));
                }
            }
            refVal = ref;
        }

        @Override
        public String field() {
            return field;
        }

        /** The value of the filter, the text of the cell or one of its values. */
        public String value() {
            return value;
        }

        /**
         * The value as the index keeps the doc values of the field
         * ({@code ValueFilter.normalize}): the hash as it is, a category not
         * localized and without diacritics, any other text in lower case and
         * without diacritics.
         */
        String normalize(String text) {
            if (BasicProps.HASH.equals(field)) {
                return text;
            } else if (BasicProps.CATEGORY.equals(field)) {
                String category = CategoryLocalization.getInstance().getNonLocalizedCategory(text);
                return IndexItem.normalize(category, false);
            }
            return IndexItem.normalize(text, true);
        }

        /**
         * Keeps the items of {@code src} whose document matches, with their
         * scores, in their order ({@code ValueFilter.filterResult}).
         *
         * @throws IOException when the doc values cannot be read, or the field
         *                     has no text doc values for a text value (the
         *                     legacy filter then lets the result through:
         *                     {@link ColumnFilters#filterResult})
         */
        IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
            if (!(src.getIPEDSource() instanceof IPEDMultiSource source)) {
                throw new IOException("The result to filter by " + field + " has no case source");
            }
            Matcher matcher = matcher(DocValues.of(source.getLeafReader(), field));
            List<IItemId> kept = new ArrayList<>();
            List<Float> scores = new ArrayList<>();
            int i = 0;
            for (IItemId item : src.getIterator()) {
                if (matcher.matches(source.getLuceneId(item))) {
                    kept.add(item);
                    scores.add(src.getScore(i));
                }
                i++;
            }
            float[] primitive = new float[scores.size()];
            for (int k = 0; k < primitive.length; k++) {
                primitive[k] = scores.get(k);
            }
            return new MultiSearchResult(kept.toArray(new IItemId[0]), primitive);
        }

        /** What matches a document, over the doc values of the field read now. */
        abstract Matcher matcher(DocValues values) throws IOException;

        /**
         * The ord of the normalized value among the text doc values of the
         * field ({@code ValueFilter.loadDocValues}): the ord when the index
         * has the value, else a negative number, as {@code lookupTerm} gives.
         *
         * @throws IOException when the field has no text doc values
         */
        long lookup(DocValues values, String text) throws IOException {
            BytesRef term = new BytesRef(normalize(text));
            if (values.single != null) {
                return values.single.lookupTerm(term);
            } else if (values.multiple != null) {
                return values.multiple.lookupTerm(term);
            }
            throw new IOException("No String DocValues found for field " + field);
        }

        @Override
        public boolean equals(Object other) {
            return other != null && other.getClass() == getClass() && field.equals(((ValueFilter) other).field)
                    && value.equals(((ValueFilter) other).value);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getClass(), field, value);
        }

        @Override
        public String toString() {
            return label();
        }
    }

    /**
     * The items whose field has the value (legacy {@code EqualsFilter}): the
     * number of a numeric field, else the ord of the normalized text, in the
     * doc values of one value or of several.
     */
    final class Equals extends ValueFilter {

        /**
         * @throws NumberFormatException when the field is numeric and
         *                               {@code value} is no number, as the
         *                               legacy constructor throws
         */
        public Equals(String field, String value) {
            super(field, value);
        }

        @Override
        Matcher matcher(DocValues values) throws IOException {
            long refOrd = numeric ? 0 : lookup(values, value());
            return doc -> {
                if (numeric && values.number != null) {
                    if (values.number.advanceExact(doc)) {
                        // the legacy compares the long as a double
                        double current = values.number.longValue();
                        return current == refVal;
                    }
                } else if (numeric && values.numbers != null) {
                    if (values.numbers.advanceExact(doc)) {
                        for (int i = 0; i < values.numbers.docValueCount(); i++) {
                            if (values.numbers.nextValue() == refVal) {
                                return true;
                            }
                        }
                    }
                } else if (values.single != null) {
                    return values.single.advanceExact(doc) && values.single.ordValue() == refOrd;
                } else if (values.multiple != null) {
                    if (values.multiple.advanceExact(doc)) {
                        long ord;
                        while ((ord = values.multiple.nextOrd()) != SortedSetDocValues.NO_MORE_ORDS) {
                            if (ord == refOrd) {
                                return true;
                            }
                        }
                    }
                }
                return false;
            };
        }

        @Override
        public String label() {
            return field() + "=\"" + value() + "\"";
        }
    }

    /**
     * The items whose field starts with the value (legacy
     * {@code StartsWithFilter}): the ords from the one of the normalized
     * value to the one of the value followed by {@code 邹}, in the text doc
     * values of one value or of several. Never for a numeric field.
     */
    final class StartsWith extends ValueFilter {

        /** The character after the values of the prefix, as the legacy filter appends it. */
        static final String STOP = "邹";

        /**
         * @throws UnsupportedOperationException for a numeric field, as the
         *                                       legacy constructor throws
         */
        public StartsWith(String field, String value) {
            super(field, value);
            if (numeric) {
                throw new UnsupportedOperationException(
                        StartsWith.class.getSimpleName() + " cannot be used with numeric values");
            }
        }

        @Override
        Matcher matcher(DocValues values) throws IOException {
            // as the legacy filter, which only turns the stop ord into an
            // insertion point: a value the index does not have keeps a
            // negative start, so every ord below the stop matches
            long refOrd = lookup(values, value());
            long found = lookup(values, value() + STOP);
            long stopOrd = found < 0 ? -1 - found : found;
            return doc -> {
                if (values.single != null) {
                    if (values.single.advanceExact(doc)) {
                        int ord = values.single.ordValue();
                        return ord >= refOrd && ord < stopOrd;
                    }
                } else if (values.multiple != null) {
                    if (values.multiple.advanceExact(doc)) {
                        long ord;
                        while ((ord = values.multiple.nextOrd()) != SortedSetDocValues.NO_MORE_ORDS) {
                            if (ord >= refOrd && ord < stopOrd) {
                                return true;
                            }
                        }
                    }
                }
                return false;
            };
        }

        @Override
        public String label() {
            return field() + "=" + value() + "*";
        }
    }

    /**
     * The values chosen in the list of the header of a column (task T187,
     * inventory TB-18): the legacy {@code ValueCountQueryFilter} that the
     * "Filter" of the list sets ({@code TableHeaderFilterManager.java:123-129},
     * {@code MetadataValueSearchList.java:116-130}). As the legacy manager, it
     * adds nothing to the query ({@code :176}) and keeps the listed items whose
     * value falls in the ords of the chosen values, resolved by the aggregator
     * that counted the list ({@code :242-255},
     * {@code MetadataSearch.getIdsWithOrd}): the bins of that count for a
     * number, the doc-values ords for a text. Those ords hold for the source of
     * the count: {@link #on} rebuilds the filter over another source with the
     * same ranges or terms (task T156, {@link ValueCountFilter#on}).
     * {@link ColumnValueList#filterOf} makes it.
     */
    final class Values implements ColumnFilter {

        private final String field;
        private final ValueCountFilter filter;
        private final String label;

        Values(String field, ValueCountFilter filter, String label) {
            this.field = Objects.requireNonNull(field);
            this.filter = Objects.requireNonNull(filter);
            this.label = Objects.requireNonNull(label);
        }

        @Override
        public String field() {
            return field;
        }

        /**
         * The text of the legacy {@code ValueCountQueryFilter}: the escaped
         * field, then the chosen values between brackets, separated by commas,
         * cut with {@code (...)} once the text passes 50 characters
         * ({@code ValueCountQueryFilter.java:29-48}).
         */
        @Override
        public String label() {
            return label;
        }

        /**
         * Keeps the items of {@code src} whose value falls in the chosen ords,
         * in their order, with their scores; a row of the timeline view of
         * the time events by its own event. Two listings may run it at once:
         * each run of the aggregator reads doc values of its own (task T223).
         */
        IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
            return filter.filterResult(src);
        }

        /** The source of the count the ords come from. */
        IPEDMultiSource source() {
            return filter.source();
        }

        /** This filter over {@code target}: the same ranges or terms (task T156); itself when already there. */
        Values on(IPEDMultiSource target) throws IOException {
            ValueCountFilter rebuilt = filter.on(target);
            return rebuilt == filter ? this : new Values(field, rebuilt, label);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** Whether a document matches a value filter; documents in increasing order. */
    @FunctionalInterface
    interface Matcher {
        boolean matches(int doc) throws IOException;
    }

    /**
     * The doc values of a field as the legacy {@code MetadataSearchable}
     * reads them ({@code MetadataSearchable.java:35-49}): a number, numbers, a
     * text and texts (the texts of the locations under their prefix).
     */
    final class DocValues {

        final NumericDocValues number;
        final SortedNumericDocValues numbers;
        final SortedDocValues single;
        final SortedSetDocValues multiple;

        private DocValues(NumericDocValues number, SortedNumericDocValues numbers, SortedDocValues single,
                SortedSetDocValues multiple) {
            this.number = number;
            this.numbers = numbers;
            this.single = single;
            this.multiple = multiple;
        }

        static DocValues of(LeafReader reader, String field) throws IOException {
            String prefix = ExtraProperties.LOCATIONS.equals(field) ? IndexItem.GEO_SSDV_PREFIX : "";
            return new DocValues(reader.getNumericDocValues(field), reader.getSortedNumericDocValues(field),
                    reader.getSortedDocValues(field), reader.getSortedSetDocValues(prefix + field));
        }
    }
}
