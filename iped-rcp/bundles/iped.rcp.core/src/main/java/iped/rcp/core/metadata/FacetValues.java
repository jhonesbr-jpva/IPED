package iped.rcp.core.metadata;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.lucene.index.SortedSetDocValues;

import iped.rcp.core.search.ResultSorter;

/**
 * The values of one count of the metadata facet panel and the order the panel
 * shows them in (task T109, parity inventory MD-06): toolkit-free port of the
 * legacy {@code MetadataPanel.sortAndUpdateList}. Immutable; sorting returns a
 * new instance.
 *
 * <p>
 * As in the legacy panel, the sort by count shows a sorted copy and keeps the
 * values in their order, ties in that order. The alphanumeric sort shows the
 * values in the order of the aggregator (ascending ranges and numbers, the
 * index order for text), except two fields that the legacy code sorts in place:
 * money amounts, largest first ({@link MoneyCount}), and categories, by
 * localized name. Since the legacy code sorts its array in place, a later sort
 * by count of those two fields breaks ties in the alphanumeric order: here the
 * alphanumeric sort replaces the values with the sorted ones.
 */
public final class FacetValues {

    /** No values (no property counted). */
    public static final FacetValues EMPTY = new FacetValues(List.of(), null, List.of(), FacetSort.COUNT);

    /** The values, in the legacy {@code filteredArray} order. */
    private final List<ValueCount> values;

    /**
     * Rank of each category ordinal by localized name (legacy
     * {@code RowComparator.getLocalizedCategoryOrd}), or {@code null} when the
     * values are not categories.
     */
    private final int[] categoryOrds;

    /** What the panel shows: the values in the order of {@link #sort}. */
    private final List<ValueCount> shown;

    /** Order of {@link #shown}, or {@code null} before the first sort. */
    private final FacetSort sort;

    private FacetValues(List<ValueCount> values, int[] categoryOrds, List<ValueCount> shown, FacetSort sort) {
        this.values = values;
        this.categoryOrds = categoryOrds;
        this.shown = shown;
        this.sort = sort;
    }

    /**
     * The values {@code aggregator} has just counted, in its order. Reads the
     * category names from the doc values of the aggregator when it counted the
     * categories, so call it in the thread that counted, before the aggregator
     * is shared with a filter (Lucene doc values are not thread-safe).
     */
    public static FacetValues counted(List<ValueCount> values, MetadataAggregator aggregator) throws IOException {
        int[] categoryOrds = null;
        SortedSetDocValues categories = aggregator.getDocValuesSet();
        if (aggregator.isCategory() && categories != null) {
            categoryOrds = ResultSorter.localizedCategoryOrds(categories);
        }
        List<ValueCount> copy = Collections.unmodifiableList(new ArrayList<>(values));
        return new FacetValues(copy, categoryOrds, copy, null);
    }

    /**
     * The same values shown in {@code order} (legacy
     * {@code MetadataPanel.sortAndUpdateList}); this instance when they are
     * already shown in that order.
     */
    public FacetValues sortedBy(FacetSort order) {
        if (order == sort) {
            return this;
        }
        if (order == FacetSort.COUNT) {
            List<ValueCount> byCount = new ArrayList<>(values);
            // List.sort is the stable Arrays.sort of the legacy code
            byCount.sort(new CountComparator());
            return new FacetValues(values, categoryOrds, Collections.unmodifiableList(byCount), order);
        }
        List<ValueCount> sorted = values;
        if (!values.isEmpty() && values.get(0) instanceof MoneyCount) {
            List<ValueCount> byAmount = new ArrayList<>(values);
            byAmount.sort((a, b) -> ((MoneyCount) a).compareTo((MoneyCount) b));
            sorted = Collections.unmodifiableList(byAmount);
        } else if (categoryOrds != null) {
            int[] ranks = categoryOrds;
            List<ValueCount> byName = new ArrayList<>(values);
            byName.sort((a, b) -> ranks[a.getOrd()] - ranks[b.getOrd()]);
            sorted = Collections.unmodifiableList(byName);
        }
        // the legacy code sorted its array in place: the next sort starts from it
        return new FacetValues(sorted, categoryOrds, sorted, order);
    }

    /** The values in the order the panel shows them. */
    public List<ValueCount> shown() {
        return shown;
    }

    /** Order of {@link #shown()}, or {@code null} before the first {@link #sortedBy}. */
    public FacetSort sort() {
        return sort;
    }

    /** Number of values. */
    public int size() {
        return shown.size();
    }
}
