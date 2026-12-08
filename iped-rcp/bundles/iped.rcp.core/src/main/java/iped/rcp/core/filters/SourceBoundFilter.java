package iped.rcp.core.filters;

import java.io.IOException;

import iped.engine.data.IPEDMultiSource;
import iped.viewers.api.IResultSetFilter;

/**
 * A result-set filter that reads the case source it was built on, rather than
 * the source of the result it filters (task T156, inventory FI-09, FR-029).
 * After a near-live reload the session reads a new source, and the replaced
 * one is closed one reload later: {@link FilterStateService} rebuilds such a
 * filter over the new source with {@link #on}, which selects again what the
 * filter selected (by name or by value), so the filter neither reads a closed
 * source nor applies to the new one the positions (doc-values ords) of the old
 * one.
 *
 * <p>
 * Filters that read the source of the result they filter
 * ({@link IResultSetFilter#filterResult} gets it from
 * {@code IMultiSearchResult.getIPEDSource()}, as {@link BookmarkFilters} and
 * {@link ComboFilters} do) need no rebuild and do not implement this.
 */
public interface SourceBoundFilter extends IResultSetFilter {

    /**
     * @return the source this filter reads, or {@code null} when it reads none
     *         (nothing to rebuild)
     */
    IPEDMultiSource source();

    /**
     * Whether a run on {@code target} applies this filter as it is: the filter
     * reads {@code target} only, or no source. A filter that reads one source
     * answers whether that source is {@code target}; a set of filters that
     * may read different sources (the column filters of the results table,
     * task T187, each value list counted on the source of its moment) answers
     * whether each of them reads {@code target} or none, so that a run on
     * either the newer or the older source rebuilds the others.
     */
    default boolean readsOnly(IPEDMultiSource target) {
        IPEDMultiSource bound = source();
        return bound == null || bound == target;
    }

    /**
     * This filter over {@code target}: the same selection resolved on that
     * source. Returns {@code this} when the filter already reads
     * {@code target} or reads no source. Reads {@code target} (and, for a
     * selection not captured yet, the source of this filter): call it off the
     * UI thread.
     *
     * @throws IOException when the selection cannot be read or resolved
     */
    IResultSetFilter on(IPEDMultiSource target) throws IOException;
}
