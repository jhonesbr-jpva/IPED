package iped.rcp.core.filters;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.QueryBuilder;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.search.IMultiSearchResult;

/**
 * The list of the values of a column of the results table, which the header of
 * the column opens (task T187, inventory TB-18): the model, without a toolkit,
 * of the legacy {@code MetadataValueSearchList}
 * ({@code MetadataValueSearchList.java:31-168}) and of the search of its
 * {@code IPEDSearchList} ({@code IPEDSearchList.java:105-150,173-191}).
 *
 * <p>
 * The values are counted over the rows the table lists, by an aggregator of
 * the list's own with the legacy defaults, the linear scale with ranges, as
 * the legacy list counts with a {@code MetadataSearch} of the column
 * ({@code TableHeaderFilterManager.getMetadataSearch}, {@code :56,100-102}): a
 * text shows each value with the number of its items, in the order of the
 * index; a number shows up to ten ranges. Each row of the list is the text of
 * the value and its count ({@code ValueCount.toString}), in the order of the
 * count, and the search box keeps the rows whose text contains the typed
 * text, case sensitive ({@link #matching}).
 *
 * <p>
 * The values chosen make a {@link ColumnFilter.Values} filter
 * ({@link #filterOf}), resolved by the same aggregator, so a range is the one
 * the list showed. The legacy list re-counts with the one {@code MetadataSearch}
 * of the column each time it opens, which also moves the ranges of the filter
 * already applied to the column; here each list counts with an aggregator of
 * its own, and a filter keeps the ranges of the list it was chosen in
 * (inventory divergence DV-81).
 *
 * <p>
 * {@link #count} reads the doc values of every listed item and the text of
 * every value, and {@link #filterOf} the terms of the chosen values: call them
 * off the UI thread. A counted list is immutable, and its rows can be read on
 * any thread.
 */
public final class ColumnValueList {

    /** Length after which the legacy filter text stops listing values ({@code ValueCountQueryFilter.java:41}). */
    static final int LABEL_LENGTH = 50;

    private final String field;
    private final MetadataAggregator aggregator;
    private final List<ValueCount> values;
    private final List<String> rows;

    private ColumnValueList(String field, MetadataAggregator aggregator, List<ValueCount> values, List<String> rows) {
        this.field = field;
        this.aggregator = aggregator;
        this.values = values;
        this.rows = rows;
    }

    /**
     * The values of {@code field} over {@code listed}, the rows the table
     * lists, read from {@code source}, the source of those rows; the text of
     * each row is read now.
     *
     * @throws IOException when the doc values of the field cannot be read
     */
    public static ColumnValueList count(IPEDMultiSource source, IMultiSearchResult listed, String field)
            throws IOException {
        Objects.requireNonNull(source);
        Objects.requireNonNull(field);
        // the defaults of the MetadataSearch of the legacy list: linear scale, ranges
        MetadataAggregator aggregator = new MetadataAggregator(source);
        return of(field, aggregator, aggregator.countValues(field, listed));
    }

    /**
     * The list of the values {@code aggregator} counted for {@code field}, in
     * their order; the text of each row is read now.
     */
    static ColumnValueList of(String field, MetadataAggregator aggregator, List<? extends ValueCount> counted) {
        List<String> texts = new ArrayList<>(counted.size());
        for (ValueCount value : counted) {
            texts.add(value.toString());
        }
        return new ColumnValueList(field, aggregator, Collections.unmodifiableList(new ArrayList<>(counted)),
                Collections.unmodifiableList(texts));
    }

    /** The field of the column, as stored in the index. */
    public String field() {
        return field;
    }

    /** The values counted, in the order of the count (the legacy {@code availableItems}). */
    public List<ValueCount> values() {
        return values;
    }

    /** The number of values counted. */
    public int size() {
        return values.size();
    }

    /** The text of the row of the value at {@code index}: the value and its count. */
    public String rowText(int index) {
        return rows.get(index);
    }

    /**
     * The rows the search box keeps for {@code text}, as indices of
     * {@link #values()} in their order: every row for an empty text, else the
     * rows whose text contains {@code text}, case sensitive, as the legacy
     * {@code FilteredList} keeps them ({@code IPEDSearchList.java:109-118}).
     */
    public int[] matching(String text) {
        int[] kept = new int[rows.size()];
        int count = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (text == null || text.isEmpty() || rows.get(i).contains(text)) {
                kept[count++] = i;
            }
        }
        return count == kept.length ? kept : Arrays.copyOf(kept, count);
    }

    /**
     * The filter of the values {@code chosen}, as the "Filter" of the legacy
     * list sets it ({@code MetadataValueSearchList.java:116-130},
     * {@code TableHeaderFilterManager.addFilter}): the ords of the chosen
     * values, resolved by the aggregator of this list. The chosen values may
     * include values checked in an earlier list of the column (the legacy
     * memory of the list, {@link ColumnChoices}): their ords count as they
     * are, as in the legacy list. Reads the index (the terms of the chosen
     * texts).
     *
     * @param chosen the values checked, in the order of the set the list
     *               keeps them in
     * @return the filter, or {@code null} when nothing is chosen (the legacy
     *         "Filter" then takes the filter of the column out)
     * @throws IOException when the chosen values cannot be read on the source
     *                     of the count
     */
    public ColumnFilter.Values filterOf(Collection<? extends ValueCount> chosen) throws IOException {
        if (chosen.isEmpty()) {
            return null;
        }
        // the legacy filter copies the checked values twice into new hash sets,
        // which give the order of its text (MetadataValueSearchList.java:122-124,
        // ValueCountQueryFilter.java:21-27): the same sizes, the same order
        Set<ValueCount> clone = new HashSet<>();
        clone.addAll(chosen);
        Set<ValueCount> kept = new HashSet<>();
        kept.addAll(clone);
        ValueCountFilter filter = ValueCountFilter.of(aggregator, field, new ArrayList<>(kept), null);
        return new ColumnFilter.Values(field, filter, label(field, kept));
    }

    /**
     * The text of the filter of {@code chosen}, as the legacy
     * {@code ValueCountQueryFilter.toString} makes it ({@code :29-48}): the
     * escaped field, a colon and, between brackets, the text of each value in
     * the order of {@code chosen}, separated by commas, stopping with
     * {@code (...)} once the text passes {@value #LABEL_LENGTH} characters.
     */
    static String label(String field, Collection<? extends ValueCount> chosen) {
        StringBuilder name = new StringBuilder();
        name.append(QueryBuilder.escape(field));
        name.append(":[");
        boolean first = true;
        for (ValueCount value : chosen) {
            if (!first) {
                name.append(',');
            }
            name.append(value.getVal());
            if (name.length() > LABEL_LENGTH) {
                name.append("(...)");
                break;
            }
            first = false;
        }
        name.append(']');
        return name.toString();
    }
}
