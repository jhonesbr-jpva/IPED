package iped.rcp.core.filters;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

import iped.data.IItemId;

/**
 * One filter of a slot of the {@link FilterStateService}, as the list of the
 * applied filters of the filters panel shows it (task T235, inventory FI-14):
 * a filter of the legacy {@code IFilterer.getDefinedFilters}, with its text
 * (the legacy {@code toString}) and, for a similarity search of an item of the
 * case, the item it references (the legacy {@code IItemRef.getItemRefId}) and
 * its threshold (the legacy {@code IQuantifiableFilter}: the percentage of the
 * similar documents search).
 *
 * <p>
 * Whoever sets a slot and knows its filters one by one gives them with it
 * ({@link FilterStateService#setQueryFilter(String, org.apache.lucene.search.Query, String, List)},
 * {@link FilterStateService#setResultSetFilter(String, iped.viewers.api.IResultSetFilter, String, List)});
 * the label of a slot set without them is its one filter.
 *
 * @param label     the text of the filter
 * @param reference the item of the case the filter references, or
 *                  {@code null}
 * @param threshold the threshold of the filter, 0 to 100, or {@code null} for
 *                  a filter without one
 */
public record DefinedFilter(String label, IItemId reference, Integer threshold) {

    /** The lowest threshold of a filter (legacy {@code SliderMenuItem}: 0). */
    public static final int MIN_THRESHOLD = 0;

    /** The highest threshold of a filter (legacy {@code SliderMenuItem}: 100). */
    public static final int MAX_THRESHOLD = 100;

    public DefinedFilter {
        Objects.requireNonNull(label, "label");
        if (threshold != null && (threshold < MIN_THRESHOLD || threshold > MAX_THRESHOLD)) {
            throw new IllegalArgumentException("Threshold out of " + MIN_THRESHOLD + ".." + MAX_THRESHOLD + ": "
                    + threshold);
        }
    }

    /** A filter that is only its text. */
    public static DefinedFilter of(String label) {
        return new DefinedFilter(label, null, null);
    }

    /** One filter that is only its text for each of {@code labels}, in their order. */
    public static List<DefinedFilter> of(Collection<String> labels) {
        return labels.stream().map(DefinedFilter::of).toList();
    }
}
