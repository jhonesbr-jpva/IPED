package iped.rcp.core.metadata;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.filters.SourceBoundFilter;
import iped.search.IMultiSearchResult;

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
 *
 * <p>
 * Near-live reload (task T156, inventory FI-09): the ords hold only for the
 * index they were counted on, and the aggregator reads the source of the
 * count, which a reload replaces and closes one reload later. The filter keeps
 * what its ords select in a form that outlives the index
 * ({@link FacetSelection}: the terms, the bins or the values), read when the
 * panel builds it ({@link #of}) or, for a filter built from ords, the first
 * time it is rebuilt; {@code FilterStateService} rebuilds it over the new
 * source with {@link #on}, which selects the same terms, ranges and values
 * there. Until it is rebuilt, the filter applies its ords as the legacy panel
 * does.
 *
 * <p>
 * Two listings may apply the same filter at once (task T223, inventory MD-03:
 * the listings of the RCP overlap since task T194, and only the newer one
 * stays listed): {@link #filterResult} needs no lock, because each call of the
 * aggregator reads doc values of its own, and gives each listing the rows it
 * gives alone.
 */
public class ValueCountFilter implements SourceBoundFilter {

    private final MetadataAggregator aggregator;
    private final String field;
    private final Set<Integer> ords;
    private final FacetHighlight highlight;
    /** What the ords select, in a form that outlives the index; {@code null} until read. */
    private volatile FacetSelection selection;
    /**
     * Whether the filter finds the values of {@link #selection} in each result
     * it filters (a facet without ranges rebuilt over another source) instead
     * of applying {@link #ords}.
     */
    private final boolean byValues;

    public ValueCountFilter(MetadataAggregator aggregator, String field, Set<Integer> ords) {
        this(aggregator, field, ords, null);
    }

    /**
     * @param highlight what the selected values add to the highlight of the
     *                  viewers, or {@code null} for nothing
     */
    public ValueCountFilter(MetadataAggregator aggregator, String field, Set<Integer> ords,
            FacetHighlight highlight) {
        this(aggregator, field, ords, highlight, null, false);
    }

    private ValueCountFilter(MetadataAggregator aggregator, String field, Set<Integer> ords, FacetHighlight highlight,
            FacetSelection selection, boolean byValues) {
        this.aggregator = aggregator;
        this.field = field;
        this.ords = new LinkedHashSet<>(ords);
        this.highlight = highlight;
        this.selection = selection;
        this.byValues = byValues;
    }

    /**
     * The filter of the values {@code chosen} of a count of
     * {@code aggregator}, as the facet panel builds it: their ords, and what
     * they select read now (task T156), so the filter can be rebuilt after a
     * near-live reload even once the source of the count is closed. What they
     * select comes from what the count kept (task T196: the kind of the values
     * and, when the aggregator kept them, their terms), so the values of a
     * count made before two near-live reloads still build their filter;
     * without the terms kept it reads the index, one term per chosen value of
     * a facet of terms.
     *
     * @param chosen    the chosen values, from the count of {@code aggregator}
     * @param highlight what the chosen values add to the highlight of the
     *                  viewers, or {@code null} for nothing
     * @throws IOException when the values cannot be read, as when they are
     *                     terms counted without keeping them on a source that
     *                     a near-live reload closed since
     */
    public static ValueCountFilter of(MetadataAggregator aggregator, String field, List<? extends ValueCount> chosen,
            FacetHighlight highlight) throws IOException {
        Set<Integer> ords = new LinkedHashSet<>();
        for (ValueCount value : chosen) {
            ords.add(value.getOrd());
        }
        FacetSelection selection = aggregator.selection(field, ords, chosen);
        return new ValueCountFilter(aggregator, field, ords, highlight, selection, false);
    }

    @Override
    public IMultiSearchResult filterResult(IMultiSearchResult src) throws IOException {
        MultiSearchResult result = (MultiSearchResult) src;
        Set<Integer> chosen = byValues ? aggregator.positionsOf(result, field, selection.values()) : ords;
        return aggregator.getIdsWithOrd(result, field, chosen);
    }

    /** The source of the aggregator the filter reads, or {@code null} without one. */
    @Override
    public IPEDMultiSource source() {
        return aggregator != null ? aggregator.source() : null;
    }

    /**
     * This filter over {@code target} (task T156): an aggregator over it with
     * the bin state of the count, and the same selection resolved there — the
     * terms looked up again, the bins as they are, the values of a facet
     * without ranges found in each result it filters. The highlight is the
     * same.
     *
     * @throws IOException when the selection of a filter built from ords is
     *                     read for the first time and its source cannot be
     *                     read, or when {@code target} cannot be read
     */
    @Override
    public ValueCountFilter on(IPEDMultiSource target) throws IOException {
        if (aggregator == null || target == null || aggregator.source() == target) {
            return this;
        }
        FacetSelection chosen = selection();
        MetadataAggregator rebased = aggregator.on(target);
        if (chosen.kind() == FacetSelection.Kind.VALUES) {
            return new ValueCountFilter(rebased, field, ords, highlight, chosen, true);
        }
        return new ValueCountFilter(rebased, field, rebased.ordsOf(field, chosen), highlight, chosen, false);
    }

    /** {@link #selection}, read from the source of the aggregator the first time when the filter was built from ords. */
    private FacetSelection selection() throws IOException {
        FacetSelection read = selection;
        if (read == null) {
            read = aggregator.selection(field, ords, null);
            selection = read;
        }
        return read;
    }

    /** What the selected values add to the highlight of the viewers, or {@code null} (task T096). */
    public FacetHighlight highlight() {
        return highlight;
    }

    @Override
    public String toString() {
        int size = byValues ? selection.values().size() : ords.size();
        return field + ":" + size + " value(s)";
    }
}
