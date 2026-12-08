package iped.rcp.core.metadata;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CancellationException;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;

/**
 * The recount of the metadata facet panel (task T175, parity inventory MD-07),
 * as the legacy {@code MetadataPanel} recounts on "Update", on another
 * property and on another scale.
 *
 * <p>
 * <b>The rows counted.</b> With values chosen, the legacy panel lists the
 * case again with its own filter suspended ({@code populateList} with
 * {@code updatingResult} and {@code futureUpdateFileListing},
 * {@code MetadataPanel.java:278-322}; {@code isFiltering} answers false
 * meanwhile, {@code :395-402}) and counts over that listing, which the table
 * then shows. The facet filter of the RCP panel is the
 * {@link FilterStateService#METADATA} slot, which "Filter" sets (DV-46): a
 * recount started while the slot is set clears it, lists the case again
 * without it ({@link SearchService#refreshWithout}) and counts over that
 * listing. Otherwise the active result set already lists the case without the
 * facet filter, and the count reads it. A recount started while the listing
 * of an earlier recount has not been installed yet lists the case again too,
 * so a count never reads the rows the facet filter still narrowed. The rows
 * are counted in the order the engine listed them. A listing of a recount
 * that a newer listing request superseded, as a "Filter" requested while it
 * ran, counts nothing (task T194, {@link #rows}).
 *
 * <p>
 * <b>The values chosen after the count.</b> The legacy {@code updateList}
 * ({@code :324-348}) replaces the values, which clears the selection, and
 * chooses again the values equal to the chosen ones ({@link #restoredRows})
 * unless the last action of the panel was "Update": the flag
 * {@code updateAction}, which "Update" sets and every other action event of
 * the panel clears (another property, another group, "Clear", the value
 * filter and the copy, {@code :350-358}); another scale, a change listener,
 * leaves it as it is ({@code :502-511}). Values chosen again do not filter
 * the table: the legacy panel chooses them while it ignores its own selection
 * events, and the RCP filters only on "Filter" (DV-46, DV-64).
 *
 * <p>
 * One instance keeps the state of one panel. The methods synchronize, so the
 * count Job may list the case from its own thread.
 */
public final class FacetRecount {

    /** The action of the panel that counts the values. */
    public enum Trigger {

        /** "Update": the values counted again are left unchosen. */
        UPDATE,

        /** Another property: the values equal to the chosen ones are chosen again. */
        PROPERTY,

        /** Another scale: as the last action of the panel. */
        SCALE
    }

    /**
     * What one count reads.
     *
     * @param relist     whether the case is listed again without the facet
     *                   filter before the count
     * @param suspension the number of the last suspension of the facet filter
     *                   when the count started: the listing of the count lists
     *                   the case without the filter of every suspension up to
     *                   it
     */
    public record Request(boolean relist, long suspension) {
    }

    /** The legacy {@code updateAction}: whether the last action of the panel was "Update". */
    private boolean updateAction;

    /** Suspensions of the facet filter: recounts that cleared the slot. */
    private long suspensions;

    /** The last suspension whose listing without the facet filter was installed. */
    private long listed;

    /**
     * Starts the count of {@code trigger}: records the action ("Update" sets
     * the legacy flag, another property clears it, another scale leaves it)
     * and suspends the facet filter, clearing the slot when it is set. UI
     * thread: listeners of {@code filters} run on it.
     *
     * @param filters the filter composition of the session, or null
     * @return what the count reads
     */
    public Request start(Trigger trigger, FilterStateService filters) {
        boolean suspend = filters != null && filters.getResultSetFilter(FilterStateService.METADATA) != null;
        if (suspend) {
            // outside the lock: the listeners of the filters run here
            filters.clear(FilterStateService.METADATA);
        }
        synchronized (this) {
            if (trigger == Trigger.UPDATE) {
                updateAction = true;
            } else if (trigger == Trigger.PROPERTY) {
                updateAction = false;
            }
            if (suspend) {
                suspensions++;
            }
            return new Request(listed < suspensions, suspensions);
        }
    }

    /**
     * The rows {@code request} counts, in the order the engine listed them:
     * the case listed again without the facet filter, which becomes the
     * active result set (the table shows it, as the legacy table shows the
     * listing the panel starts), or the active result set, or the whole case
     * before the first listing. Runs in the count Job.
     *
     * <p>
     * A newer listing request that is installed before the listing of the
     * count — a "Filter" of the panel requested while it ran, for one — stays
     * in the table, and the count is abandoned (task T194): the panel keeps
     * the values it lists, which the newer filter was chosen from, and a later
     * count lists the case again.
     *
     * @throws iped.rcp.core.session.SessionClosedException when the session
     *                                                      closed or changed
     *                                                      meanwhile
     * @throws CancellationException                        when a newer
     *                                                      listing superseded
     *                                                      the listing of the
     *                                                      count
     */
    public MultiSearchResult rows(Request request, SearchService search, IPEDMultiSource source)
            throws IOException {
        ResultSet base;
        if (request.relist()) {
            base = search.refreshWithout(FilterStateService.METADATA);
            if (base == null) {
                throw new CancellationException(
                        "A newer listing was installed before the listing of the count: the count is abandoned");
            }
            listed(request);
        } else {
            base = search.getCurrent();
        }
        // the engine order: the legacy panel counted App.ipedResult, which a
        // sort of the table never reorders, and the aggregator reads the doc
        // values forward, so rows sorted by a column (kept for every new
        // result set since task T164) would make it fail
        return base != null ? base.engineOrder() : new IPEDSearcher(source, "").multiSearch();
    }

    /** The listing of {@code request} was installed: later counts read the active result set. */
    private synchronized void listed(Request request) {
        listed = Math.max(listed, request.suspension());
    }

    /**
     * Another action of the panel that does not count the values (another
     * group, the value filter, the copy; task T176): the values counted next
     * are chosen again, as every action event other than "Update" clears the
     * legacy flag.
     */
    public synchronized void otherAction() {
        updateAction = false;
    }

    /**
     * Whether the values counted now are chosen again: false only when the
     * last action of the panel was "Update". Read when the values are shown,
     * as the legacy {@code updateList} reads the flag.
     */
    public synchronized boolean keepsSelection() {
        return !updateAction;
    }

    /**
     * The panel was reset ("Clear", a case opened or closed): the flag is
     * cleared, as the legacy reset button clears it, and no listing is
     * pending (the refresh of "Clear" lists the case without the facet
     * filter).
     */
    public synchronized void reset() {
        updateAction = false;
        listed = suspensions;
    }

    /**
     * The rows of {@code shown} the legacy {@code updateList} chooses again,
     * in ascending order: the rows whose value equals one of {@code chosen}
     * by the equality of {@link ValueCount} (the {@code ord}; the bounds of a
     * {@link RangeCount}), the value of the row being the receiver of
     * {@code equals}, as in the {@code HashSet.contains} of the legacy code.
     * Values of another property or scale are compared the same way, so the
     * rows chosen again may hold values unrelated to the chosen ones.
     *
     * <p>
     * The legacy code passes an array as long as the distinct chosen values,
     * filled from its start: when only some of them are listed again, the
     * zeros left at its end choose the first row too. It would fail on more
     * equal rows than chosen values, which the values of one count never
     * have; here those rows are left out.
     *
     * @param chosen the values chosen before the count
     * @param shown  the values counted, in the order the panel lists them
     */
    public static int[] restoredRows(Collection<? extends ValueCount> chosen, List<? extends ValueCount> shown) {
        HashSet<ValueCount> chosenSet = new HashSet<>();
        chosenSet.addAll(chosen);
        int[] rows = new int[chosenSet.size()];
        int matched = 0;
        for (int row = 0; row < shown.size() && matched < rows.length; row++) {
            if (chosenSet.contains(shown.get(row))) {
                rows[matched++] = row;
            }
        }
        if (matched == 0) {
            return new int[0];
        }
        if (matched == rows.length || rows[0] == 0) {
            return Arrays.copyOf(rows, matched);
        }
        int[] withFirst = new int[matched + 1];
        System.arraycopy(rows, 0, withFirst, 1, matched);
        return withFirst;
    }
}
