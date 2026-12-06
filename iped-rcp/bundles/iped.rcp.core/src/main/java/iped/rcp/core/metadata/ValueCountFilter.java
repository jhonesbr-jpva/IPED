package iped.rcp.core.metadata;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;

import iped.engine.search.MultiSearchResult;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * Filter-by-facet-values (task T030, FR-010/MD-03, legacy
 * {@code MetadataPanel} selection filtering): keeps the items of the result
 * whose field value falls in the selected ords, resolved by the SAME
 * {@link MetadataAggregator} instance that produced the counts (range ords
 * depend on its bin state).
 *
 * <p>
 * It also carries what the selected values add to the highlight of the
 * content viewers (task T096, {@link FacetHighlight}): the highlight follows
 * the facet filter, set by "Filter" and gone with "Clear", as the legacy
 * highlight followed the selection of the panel.
 */
public class ValueCountFilter implements IResultSetFilter {

    private final MetadataAggregator aggregator;
    private final String field;
    private final Set<Integer> ords;
    private final FacetHighlight highlight;

    public ValueCountFilter(MetadataAggregator aggregator, String field, Set<Integer> ords) {
        this(aggregator, field, ords, null);
    }

    /**
     * @param highlight what the selected values add to the highlight of the
     *                  viewers, or {@code null} for nothing
     */
    public ValueCountFilter(MetadataAggregator aggregator, String field, Set<Integer> ords,
            FacetHighlight highlight) {
        this.aggregator = aggregator;
        this.field = field;
        this.ords = new LinkedHashSet<>(ords);
        this.highlight = highlight;
    }

    @Override
    public IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
        return aggregator.getIdsWithOrd((MultiSearchResult) src, field, ords);
    }

    /** What the selected values add to the highlight of the viewers, or {@code null} (task T096). */
    public FacetHighlight highlight() {
        return highlight;
    }

    @Override
    public String toString() {
        return field + ":" + ords.size() + " value(s)";
    }
}
