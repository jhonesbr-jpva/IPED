package iped.rcp.core.metadata;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.lucene.index.SortedSetDocValues;

import iped.rcp.core.search.ResultSorter;

/**
 * The values of one count of the metadata facet panel and the order the panel
 * shows them in (task T109, parity inventory MD-06): toolkit-free port of the
 * legacy {@code MetadataPanel.sortAndUpdateList}. Immutable; sorting and
 * filtering return a new instance.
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
 *
 * <p>
 * The value filter of the panel (task T176, parity inventory MD-09) keeps the
 * values whose text contains the typed text, ignoring case
 * ({@link #filterOf}, {@link #filteredBy}). As the legacy panel, which keeps
 * the counted values ({@code array}) apart from the filtered ones
 * ({@code filteredArray}), the filter always starts from the counted values;
 * an empty text keeps the counted values themselves, so that the in-place
 * sort of money and categories then sorts the counted values too, while the
 * in-place sort of filtered values leaves the counted ones in their order.
 * {@link #clipboardText()} is the text the copy button puts on the clipboard
 * (MD-10).
 *
 * <p>
 * The clear of all the filters empties the list of the panel and keeps the
 * values (task T193, parity inventory MD-11; {@link #cleared()}), as the
 * legacy {@code clearFilter} empties the list and keeps both arrays.
 */
public final class FacetValues {

    /** Token of {@link #EMPTY}: no count. */
    private static final Object NO_COUNT = new Object();

    /** No values (no property counted). */
    public static final FacetValues EMPTY = new FacetValues(NO_COUNT, List.of(), List.of(), true, null, List.of(),
            FacetSort.COUNT);

    /**
     * Token of the count these values come from: a {@link ValueFilter}
     * computed over the values of one count applies only to values of that
     * count.
     */
    private final Object count;

    /** The values counted, in the legacy {@code array} order. */
    private final List<ValueCount> counted;

    /** The values the value filter keeps, in the legacy {@code filteredArray} order. */
    private final List<ValueCount> values;

    /**
     * Whether {@link #values} are the counted values themselves (the legacy
     * {@code filteredArray == array}, after a filter with an empty text): an
     * in-place sort of them sorts the counted values too.
     */
    private final boolean unfiltered;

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

    private FacetValues(Object count, List<ValueCount> counted, List<ValueCount> values, boolean unfiltered,
            int[] categoryOrds, List<ValueCount> shown, FacetSort sort) {
        this.count = count;
        this.counted = counted;
        this.values = values;
        this.unfiltered = unfiltered;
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
        return of(values, categoryOrds);
    }

    /**
     * Values of a count in their order, the categories ranked by
     * {@code categoryOrds} (or none): the tests build values without a case.
     */
    static FacetValues of(List<ValueCount> values, int[] categoryOrds) {
        List<ValueCount> copy = Collections.unmodifiableList(new ArrayList<>(values));
        return new FacetValues(new Object(), copy, copy, true, categoryOrds, copy, null);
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
            return new FacetValues(count, counted, values, unfiltered, categoryOrds,
                    Collections.unmodifiableList(byCount), order);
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
        // the legacy code sorted its array in place: the next sort starts from
        // it, and so does the next value filter when it is the counted array
        return new FacetValues(count, unfiltered ? sorted : counted, sorted, unfiltered, categoryOrds, sorted, order);
    }

    /**
     * The value filter of {@code text} over the counted values (task T176,
     * parity inventory MD-09), as the legacy {@code MetadataPanel.filter}
     * computes it: the values whose text ({@link ValueCount#getVal()}) contains
     * {@code text}, both in lower case; every value for an empty text. The
     * text is taken as typed, not trimmed. Reads the text of every value
     * counted (the doc values of the field): call it off the UI thread;
     * applying the filter ({@link #filteredBy(ValueFilter)}) is cheap.
     */
    public ValueFilter filterOf(String text) {
        if (text == null || text.isEmpty()) {
            return new ValueFilter(count, "", null); //$NON-NLS-1$
        }
        String lower = text.toLowerCase();
        Set<ValueCount> kept = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ValueCount value : counted) {
            String val = value.getVal();
            if (val != null && val.toLowerCase().contains(lower)) {
                kept.add(value);
            }
        }
        return new ValueFilter(count, text, kept);
    }

    /** Whether {@code filter} was computed over the values of the count these come from. */
    public boolean accepts(ValueFilter filter) {
        return filter.count == count;
    }

    /**
     * The counted values {@code filter} keeps, in the order of the counted
     * values, not sorted yet (legacy {@code filteredArray = filter(array)},
     * which {@code sortAndUpdateList} then sorts): call {@link #sortedBy}. An
     * empty text keeps the counted values themselves.
     *
     * @throws IllegalArgumentException when {@code filter} was computed over
     *                                  the values of another count
     */
    public FacetValues filteredBy(ValueFilter filter) {
        if (!accepts(filter)) {
            throw new IllegalArgumentException("A value filter of another count"); //$NON-NLS-1$
        }
        if (filter.kept == null) {
            return new FacetValues(count, counted, counted, true, categoryOrds, counted, null);
        }
        List<ValueCount> kept = new ArrayList<>();
        for (ValueCount value : counted) {
            if (filter.kept.contains(value)) {
                kept.add(value);
            }
        }
        List<ValueCount> filtered = Collections.unmodifiableList(kept);
        return new FacetValues(count, counted, filtered, false, categoryOrds, filtered, null);
    }

    /**
     * {@link #filteredBy(ValueFilter)} of {@link #filterOf(String)}: reads the
     * text of every value counted, so not on the UI thread.
     */
    public FacetValues filteredBy(String text) {
        return filteredBy(filterOf(text));
    }

    /**
     * The same values with none shown (task T193, parity inventory MD-11), as
     * the legacy {@code MetadataPanel.clearFilter} leaves the panel when every
     * filter is cleared ({@code MetadataPanel.java:494-499}): it empties the
     * list and keeps the counted values ({@code array}) and the values the
     * value filter kept ({@code filteredArray}). So another sort shows the
     * kept values again, a value filter starts from the counted values, and
     * the copy copies nothing, as in the legacy panel; the same sort shows
     * nothing ({@link #sortedBy} of the order shown). This instance when it
     * shows nothing already.
     */
    public FacetValues cleared() {
        if (shown.isEmpty()) {
            return this;
        }
        return new FacetValues(count, counted, values, unfiltered, categoryOrds, List.of(), sort);
    }

    /**
     * The text the copy button of the legacy panel puts on the clipboard (task
     * T176, parity inventory MD-10; {@code MetadataPanel.copyResultsToClipboard}):
     * the text of each value shown, in the order shown, each followed by the
     * line separator of the platform; values without text are left out. Reads
     * the text of every value shown (the doc values of the field): call it off
     * the UI thread.
     */
    public String clipboardText() {
        StringBuilder text = new StringBuilder();
        for (ValueCount value : shown) {
            String val = value.getVal();
            if (val != null && !val.isEmpty()) {
                text.append(val);
                text.append(System.lineSeparator());
            }
        }
        return text.toString();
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

    /**
     * The value filter of the panel computed over the values of one count
     * ({@link #filterOf}): the text typed and the counted values it keeps.
     */
    public static final class ValueFilter {

        private final Object count;
        private final String text;

        /** The counted values kept, by identity, or {@code null}: every value. */
        private final Set<ValueCount> kept;

        private ValueFilter(Object count, String text, Set<ValueCount> kept) {
            this.count = count;
            this.text = text;
            this.kept = kept;
        }

        /** The text of the filter, as typed; empty when every value is kept. */
        public String text() {
            return text;
        }
    }
}
