package iped.rcp.core.search;

import iped.engine.search.MultiSearchResult;

/**
 * Immutable snapshot of the active result set (data-model "ResultSetModel"
 * backing): the engine result plus the query/sort state that produced it.
 * Instances are swapped atomically by {@link SearchService} — the result is
 * never mutated in place on the UI thread (data-model rule).
 *
 * @param queryText     the query text that produced this result (empty =
 *                      match-all)
 * @param result        the engine result, in the order the views list it;
 *                      treat as read-only
 * @param generation    monotonically increasing token, published with
 *                      {@code iped/rcp/results/CHANGED} so parts can ignore
 *                      stale refreshes
 * @param sortField     index field (or special {@link ResultSorter} key) the
 *                      result is ordered by, or {@code null} for the engine
 *                      order
 * @param sortAscending sort direction (meaningless when {@code sortField} is
 *                      null)
 * @param fromSort      origin marker (task T164): true only for a result set
 *                      that a sort of the listed rows produced
 *                      ({@link SearchService#sortBy}, a click on a column
 *                      header); false for a search, the initial listing, a
 *                      filter or timeline refresh and the refresh of a
 *                      near-live reload, also when they carry the sort keys
 *                      of the session
 * @param engineOrder   the same rows in the order the engine listed them (the
 *                      query with its filters and the timeline view, before
 *                      any sort): the order the legacy table model keeps
 *                      under its sorted view, and the one the automatic
 *                      columns sample (task T162); {@code result} itself when
 *                      {@code sortField} is null
 */
public record ResultSet(String queryText, MultiSearchResult result, long generation, String sortField,
        boolean sortAscending, boolean fromSort, MultiSearchResult engineOrder) {

    /** Convenience accessor: number of items in this result. */
    public int size() {
        return result.getLength();
    }
}
