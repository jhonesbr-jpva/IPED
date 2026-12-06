package iped.rcp.core.search;

import iped.engine.search.MultiSearchResult;

/**
 * Immutable snapshot of the active result set (data-model "ResultSetModel"
 * backing): the engine result plus the query/sort state that produced it.
 * Instances are swapped atomically by {@link SearchService} — the result is
 * never mutated in place on the UI thread (data-model rule).
 *
 * <p>
 * Task T168: a result set also tells where its rows come from, so the results
 * views know what stays highlighted when they list it in place of an earlier
 * one ({@link #relationTo}): the rows of another query (a search, a filter or
 * timeline refresh, the initial listing) clear the selection, as the legacy
 * table did on each new result; a sort of the same rows keeps the lead item;
 * and the refresh of a near-live reload (FR-029) keeps every highlighted item.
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
 * @param listing       the run of the query whose rows these are (task T168):
 *                      the generation of the result set that query produced.
 *                      A sort of the rows and the refresh of a near-live
 *                      reload keep it; every search, filter or timeline
 *                      refresh and initial listing starts a new one
 * @param lastSort      the generation of the sort that gave the rows their
 *                      order within the listing, or {@link #NO_SORT} when no
 *                      sort of this listing was chosen (the rows may still
 *                      follow the sort keys of the session, task T164)
 */
public record ResultSet(String queryText, MultiSearchResult result, long generation, String sortField,
        boolean sortAscending, boolean fromSort, MultiSearchResult engineOrder, long listing, long lastSort) {

    /** {@link #lastSort()} of a listing no sort was chosen for. */
    public static final long NO_SORT = Long.MIN_VALUE;

    /**
     * How the rows of a result set relate to the rows of an earlier one, the
     * one a results view listed before it (task T168).
     */
    public enum Relation {
        /** Rows of another query: nothing highlighted is kept. */
        UNRELATED,
        /** The same rows in the order of another sort: the lead item is kept. */
        REORDERED,
        /** The same query refreshed (near-live reload): every highlighted item is kept. */
        REFRESHED
    }

    /** A result set that starts a listing of its own, not sorted within it. */
    public ResultSet(String queryText, MultiSearchResult result, long generation, String sortField,
            boolean sortAscending, boolean fromSort, MultiSearchResult engineOrder) {
        this(queryText, result, generation, sortField, sortAscending, fromSort, engineOrder, generation, NO_SORT);
    }

    /** Convenience accessor: number of items in this result. */
    public int size() {
        return result.getLength();
    }

    /**
     * How these rows relate to the rows of {@code earlier} (task T168): rows
     * of another listing are {@link Relation#UNRELATED} (also when
     * {@code earlier} is null); rows of the same listing sorted by another
     * sort than {@code earlier} are {@link Relation#REORDERED}; otherwise
     * they refresh it ({@link Relation#REFRESHED}).
     */
    public Relation relationTo(ResultSet earlier) {
        if (earlier == null || listing != earlier.listing()) {
            return Relation.UNRELATED;
        }
        return lastSort == earlier.lastSort() ? Relation.REFRESHED : Relation.REORDERED;
    }

    /**
     * These rows as a refresh of {@code refreshed} (task T168): the rows of a
     * near-live reload, which keep the listing and the sort of the result set
     * they refresh.
     */
    ResultSet refreshing(ResultSet refreshed) {
        return new ResultSet(queryText, result, generation, sortField, sortAscending, fromSort, engineOrder,
                refreshed.listing(), refreshed.lastSort());
    }
}
