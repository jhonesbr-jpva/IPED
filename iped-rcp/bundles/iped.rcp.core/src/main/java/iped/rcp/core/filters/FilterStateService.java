package iped.rcp.core.filters;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.metadata.FacetHighlight;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionReloadListener;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IQueryFilter;
import iped.viewers.api.IResultSetFilter;

/**
 * Composition service for the UI filters (task T031, FR-016, data-model
 * "FilterState"): keeps the active query filters (ANDed into the search
 * query, legacy {@code CaseSearcherFilter.getQueryWithUIFilter}), the active
 * result-set filters (applied sequentially after the search, legacy
 * {@code CaseSearcherFilter.doInBackground}) and the combined AND/OR/NOT
 * tree (legacy {@code CombinedFilterer}, evaluated with per-source bitsets).
 *
 * <p>
 * Applying filters is always a new engine query/pipeline run — never
 * filtering on the UI thread (data-model rule); {@code SearchService} calls
 * {@link #composeQuery} and {@link #postProcess} from the search job. Parts
 * mutate the filter slots (keyed by the {@code KEY_*}-style constants below)
 * and then ask {@code SearchService.refresh()}, mirroring the legacy
 * {@code updateFileListing()} discipline.
 *
 * <p>
 * Near-live reload (task T156, inventory FI-09, FR-029): the filters of the
 * slots outlive a reload of the case source. A filter that reads the source of
 * the result it filters (bookmarks, the entries of the combo) reads the new
 * one by itself. A {@link SourceBoundFilter} (the facet filter of the metadata
 * panel, and the column filters with a list of values of a header, task T187)
 * is rebuilt over the new source, with the same selection, when the reload
 * swaps it in — before the search service runs the active query again — and,
 * failing that, the first time a run on the new source applies it.
 *
 * <p>
 * A slot that loses its last filter — {@link #clear}, {@link #clearAll}, also
 * when the case session closes, or a {@code null} filter — is announced to the
 * {@link #addSlotClearedListener slot-cleared listeners} before the change
 * listeners (task T173): the search service gives back then the sort a
 * similarity search replaced by the score (inventory SI-04). Every
 * {@link #clearAll} is also announced as such to the
 * {@link #addClearAllListener clear-all listeners}, whether a slot held a
 * filter or not (task T193): the metadata facet panel empties its list of
 * values then, as the legacy "clear all filters" button has every filterer
 * clear itself (inventory MD-11).
 *
 * <p>
 * The column filters of the results table (task T187, {@link #COLUMNS}) fill
 * both legs of their slot, which {@link #updateSlot} changes as one.
 *
 * <p>
 * A slot keeps the filters it applies one by one, as the legacy filterers list
 * them in the panel of the applied filters (task T235, inventory FI-14;
 * {@link #getDefinedFilters}): those its setter gave
 * ({@link #setQueryFilter(String, Query, String, List)},
 * {@link #setResultSetFilter(String, IResultSetFilter, String, List)}), or its
 * label as its one filter.
 */
@Component(service = FilterStateService.class)
public class FilterStateService {

    // --- query filter slots (legacy IQueryFilterer registrations) ---
    public static final String CATEGORIES = "categories";
    public static final String EVIDENCE_TREE = "evidenceTree";
    public static final String AI_FILTERS = "aiFilters";
    public static final String SAVED_FILTER = "savedFilter";
    public static final String SIMILAR_IMAGES = "similarImages";
    public static final String SIMILAR_DOCUMENT = "similarDocument";

    // --- result-set filter slots (legacy IResultSetFilterer registrations) ---
    /**
     * The special entries of the legacy filter combo, {@code [Checked]} and
     * {@code [Chats with Selected Messages]} (task T112, inventory FI-08 and
     * FI-05; {@link ComboFilters}): one slot, so one entry at a time, as the
     * combo, which holds them, {@code [No filter]} and the saved filters.
     */
    public static final String COMBO = "combo";
    public static final String DUPLICATES = "duplicates";
    public static final String BOOKMARKS = "bookmarks";
    public static final String METADATA = "metadata";
    public static final String SIMILAR_FACES = "similarFaces";

    /**
     * The column filters of the results table (task T187, inventories TB-17
     * and TB-18; {@link ColumnFilters}): the legacy
     * {@code TableHeaderFilterManager}, which is a query filterer and a
     * result-set filterer ({@code App.java:846,853}). Both legs change
     * together ({@link #updateSlot}): the query leg is the AND of the query
     * filters of the columns, and the result-set leg is the
     * {@link ColumnFilters} set itself, which applies the values chosen in the
     * lists of the headers and the value filters of the menu of a cell. The
     * lists of values read the source they were counted on: the set is a
     * {@link SourceBoundFilter}, rebuilt over the source of a near-live reload
     * as the facet filter is (task T156).
     */
    public static final String COLUMNS = "columns";

    /**
     * The key of the combined AND/OR/NOT tree among the active filters
     * ({@link #getActiveFilters}): not a slot, the tree has its own setter
     * ({@link #setCombinedTree}).
     */
    public static final String COMBINED = "combined";

    /**
     * The place of the expansion of the timeline view of the results table in
     * {@link #RESULT_SET_ORDER} (task T224): a step of the pipeline, not a
     * slot. {@link #postProcess(IPEDMultiSource, MultiSearchResult, UnaryOperator)}
     * runs the expansion it is given there.
     */
    private static final String TIMELINE_VIEW = "timelineView";

    /**
     * Deterministic application order of the result-set pipeline. The combo
     * slot comes first, as the legacy combo filterer, registered before every
     * other filterer ({@code FilterManager} constructor, task T112). The
     * similar-images re-scorer comes after the duplicates, bookmarks and faces
     * slots, so it scores the result they narrowed. Then the expansion of the
     * timeline view of the table, when the listing asks for it (task T224),
     * the column filters (task T187) and the facet filter of the metadata
     * panel, last, as the legacy filterers of the timeline view, of the table
     * header and of the metadata panel come after those of the duplicates and
     * of the similar images and faces, in that order ({@code App.java:847-854}):
     * the re-scorer spreads the scores of the best images over the result it
     * gets, which the column and facet filters do not narrow; the column and
     * facet filters keep or drop each row of the timeline view, one per time
     * stamp and event, a row of the time events by its own event
     * ({@code MetadataSearch.java:275-284}); and the facet filter of a number
     * without ranges finds its values among those of the result it gets, which
     * is the listing its panel counted, without its own filter (inventory
     * divergence DV-04).
     */
    private static final String[] RESULT_SET_ORDER = { COMBO, DUPLICATES, BOOKMARKS, SIMILAR_FACES, SIMILAR_IMAGES,
            TIMELINE_VIEW, COLUMNS, METADATA };

    private static final Logger LOGGER = LoggerFactory.getLogger(FilterStateService.class);

    private final Object lock = new Object();
    private final Map<String, Entry<Query>> queryFilters = new LinkedHashMap<>();
    private final Map<String, Entry<IResultSetFilter>> resultSetFilters = new LinkedHashMap<>();
    private FilterTreeNode combinedRoot;

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    /** Listeners of the slots that lost their last filter (task T173). */
    private final List<Consumer<String>> slotClearedListeners = new CopyOnWriteArrayList<>();

    /** Listeners of every clear of all the filters (task T193). */
    private final List<Runnable> clearAllListeners = new CopyOnWriteArrayList<>();

    /** What takes the session and reload listeners of this service out ({@link #deactivate}). */
    private final List<Runnable> sessionUnsubscribers = new CopyOnWriteArrayList<>();

    /**
     * A leg of a slot: its filter, its label and the filters it applies one
     * by one (task T235), {@code null} for the label as the one filter.
     */
    private record Entry<T>(T value, String label, List<DefinedFilter> defined) {

        Entry(T value, String label) {
            this(value, label, null);
        }
    }

    @Reference
    private ICaseSessionManager sessionManager;

    /** DS constructor. */
    public FilterStateService() {
    }

    /** Headless harness constructor (no OSGi injection). */
    public FilterStateService(ICaseSessionManager sessionManager) {
        this.sessionManager = sessionManager;
        watchSession();
    }

    @Activate
    void activate() {
        watchSession();
    }

    /**
     * Takes the session and reload listeners out, as the search and bookmark
     * services do (review of the wave 3 integration): a component deactivated
     * and activated again must not leave the old instance rebasing its slots.
     */
    @Deactivate
    void deactivate() {
        sessionUnsubscribers.forEach(Runnable::run);
        sessionUnsubscribers.clear();
    }

    /**
     * Filters never survive the case session (legacy behavior); they survive a
     * near-live reload of its source, rebuilt over the new source (task T156).
     * The reload listener runs on the monitor thread, before the one of the
     * search service that runs the active query again when both are
     * registered in that order (the search service needs this service).
     */
    private void watchSession() {
        if (sessionManager != null) {
            sessionUnsubscribers.add(sessionManager.addSessionListener(open -> {
                if (!open) {
                    clearAll();
                }
            }));
            sessionUnsubscribers.add(sessionManager.addReloadListener(new SessionReloadListener() {
                @Override
                public void afterReload() {
                    CaseSession session = sessionManager.getSession();
                    if (session != null) {
                        rebase(session.getSource());
                    }
                }
            }));
        }
    }

    /**
     * Rebuilds the {@link SourceBoundFilter}s of the result-set slots over
     * {@code source}, the one a near-live reload swapped in (task T156). A
     * filter that cannot be rebuilt now stays in its slot: the next run on the
     * new source tries again ({@link #postProcess}) and reports the failure.
     */
    private void rebase(IPEDMultiSource source) {
        Map<String, Entry<IResultSetFilter>> snapshot;
        synchronized (lock) {
            snapshot = new LinkedHashMap<>(resultSetFilters);
        }
        snapshot.forEach((key, entry) -> {
            if (entry.value() instanceof SourceBoundFilter bound) {
                try {
                    rebuilt(key, bound, source);
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("The filter of slot {} could not be rebuilt over the reloaded case source: {}", key,
                            e.toString());
                }
            }
        });
    }

    /**
     * {@code filter} over {@code source} (task T156): itself when it reads
     * that source only, or none ({@link SourceBoundFilter#readsOnly}), else
     * its rebuild ({@link SourceBoundFilter#on}).
     * The rebuild takes the place of {@code filter} in slot {@code key} when
     * {@code source} is the one of the open session and the slot still holds
     * {@code filter}; a run on another source (a search that a reload
     * overtook, which runs again) and a detached copy ({@link #without}) use it
     * for that run only.
     *
     * @param key the slot of {@code filter}, or {@code null} for a leaf of the
     *            combined tree
     */
    private IResultSetFilter rebuilt(String key, SourceBoundFilter filter, IPEDMultiSource source)
            throws IOException {
        if (filter.readsOnly(source)) {
            return filter;
        }
        IResultSetFilter rebuilt = filter.on(source);
        if (key != null && rebuilt != filter && isSessionSource(source)) {
            synchronized (lock) {
                Entry<IResultSetFilter> current = resultSetFilters.get(key);
                if (current != null && current.value() == filter) {
                    resultSetFilters.put(key, new Entry<>(rebuilt, current.label(), current.defined()));
                }
            }
            LOGGER.debug("Filter of slot {} rebuilt over the reloaded case source", key);
        }
        return rebuilt;
    }

    /** Whether {@code source} is the source of the open session. */
    private boolean isSessionSource(IPEDMultiSource source) {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        return session != null && session.getSource() == source;
    }

    // ------------------------------------------------------------------
    // mutation (UI thread / harness)
    // ------------------------------------------------------------------

    /**
     * Sets/replaces a query filter slot; {@code null} query clears its query
     * leg (the slot is cleared when it has no result-set leg either).
     */
    public void setQueryFilter(String key, Query query, String label) {
        setQueryFilter(key, query, label, null);
    }

    /**
     * {@link #setQueryFilter(String, Query, String)} with the filters the
     * query applies one by one, as the list of the applied filters shows them
     * (task T235; {@link #getDefinedFilters}): {@code null} for the label as
     * the one filter, an empty list for a query that the list shows without a
     * filter (a legacy filterer whose query applies while it has no filters to
     * list).
     */
    public void setQueryFilter(String key, Query query, String label, List<DefinedFilter> defined) {
        List<DefinedFilter> copy = defined == null ? null : List.copyOf(defined);
        boolean emptied = false;
        synchronized (lock) {
            if (query == null) {
                emptied = queryFilters.remove(key) != null && !resultSetFilters.containsKey(key);
            } else {
                queryFilters.put(key, new Entry<>(query, label, copy));
            }
        }
        if (emptied) {
            fireSlotsCleared(List.of(key));
        }
        fireChanged();
    }

    /**
     * Sets/replaces a result-set filter slot; {@code null} filter clears its
     * result-set leg (the slot is cleared when it has no query leg either).
     */
    public void setResultSetFilter(String key, IResultSetFilter filter, String label) {
        setResultSetFilter(key, filter, label, null);
    }

    /**
     * {@link #setResultSetFilter(String, IResultSetFilter, String)} with the
     * filters it applies one by one, as the list of the applied filters shows
     * them (task T235; {@link #getDefinedFilters}): {@code null} for the label
     * as the one filter.
     */
    public void setResultSetFilter(String key, IResultSetFilter filter, String label,
            List<DefinedFilter> defined) {
        List<DefinedFilter> copy = defined == null ? null : List.copyOf(defined);
        boolean emptied = false;
        synchronized (lock) {
            if (filter == null) {
                emptied = resultSetFilters.remove(key) != null && !queryFilters.containsKey(key);
            } else {
                resultSetFilters.put(key, new Entry<>(filter, label, copy));
            }
        }
        if (emptied) {
            fireSlotsCleared(List.of(key));
        }
        fireChanged();
    }

    /**
     * Both legs of a slot and its label, as {@link #updateSlot} reads and
     * writes them (task T187).
     *
     * @param query  the query leg, or {@code null}
     * @param filter the result-set leg, or {@code null}
     * @param label  the label of the slot in the active filters, or
     *               {@code null} for an empty slot
     */
    public record SlotFilters(Query query, IResultSetFilter filter, String label) {

        /** A slot without filters. */
        public static final SlotFilters EMPTY = new SlotFilters(null, null, null);

        /** Whether the slot has no filter on either leg. */
        public boolean isEmpty() {
            return query == null && filter == null;
        }
    }

    /**
     * Replaces both legs of slot {@code key} by what {@code update} makes of
     * the filters the slot holds, as one change (task T187: the column
     * filters, whose query and result-set legs change together): a listener
     * never sees one leg changed without the other, and a clear running on
     * another thread is not undone by an update made from the filters before
     * it. {@code update} runs under the lock of this service: it must be quick
     * and must not call this service. An empty result, or {@code null},
     * clears the slot, which is then announced as cleared when it held a
     * filter.
     */
    public void updateSlot(String key, UnaryOperator<SlotFilters> update) {
        boolean emptied;
        boolean changed;
        synchronized (lock) {
            Entry<Query> query = queryFilters.get(key);
            Entry<IResultSetFilter> filter = resultSetFilters.get(key);
            boolean had = query != null || filter != null;
            String label = query != null ? query.label() : filter != null ? filter.label() : null;
            SlotFilters next = update.apply(new SlotFilters(query == null ? null : query.value(),
                    filter == null ? null : filter.value(), label));
            if (next == null) {
                next = SlotFilters.EMPTY;
            }
            if (next.query() != null) {
                queryFilters.put(key, new Entry<>(next.query(), next.label()));
            } else {
                queryFilters.remove(key);
            }
            if (next.filter() != null) {
                resultSetFilters.put(key, new Entry<>(next.filter(), next.label()));
            } else {
                resultSetFilters.remove(key);
            }
            emptied = had && next.isEmpty();
            changed = had || !next.isEmpty();
        }
        if (emptied) {
            fireSlotsCleared(List.of(key));
        }
        if (changed) {
            fireChanged();
        }
    }

    /** Sets the combined AND/OR/NOT tree; {@code null} or empty disables it. */
    public void setCombinedTree(FilterTreeNode root) {
        synchronized (lock) {
            combinedRoot = root != null && !root.isEmpty() ? root : null;
        }
        fireChanged();
    }

    public FilterTreeNode getCombinedTree() {
        synchronized (lock) {
            return combinedRoot;
        }
    }

    /** Clears both legs of a slot (some slots carry query + result-set). */
    public void clear(String key) {
        boolean changed;
        synchronized (lock) {
            changed = queryFilters.remove(key) != null;
            changed |= resultSetFilters.remove(key) != null;
        }
        if (changed) {
            fireSlotsCleared(List.of(key));
            fireChanged();
        }
    }

    /**
     * Clears every slot and the combined tree. The slots are announced as
     * cleared in the order of the legacy "clear all filters" button, which
     * clears the filterers in the order they were registered, the query ones
     * before the result-set ones ({@code App.java:840-861}; so the similar
     * images before the similar faces): the slots with a query leg first, then
     * the other ones, each group in the order its filters were set. Then the
     * clear of all the filters itself is announced (task T193), also when no
     * slot held a filter, and last the change.
     */
    public void clearAll() {
        Set<String> cleared = new LinkedHashSet<>();
        synchronized (lock) {
            cleared.addAll(queryFilters.keySet());
            cleared.addAll(resultSetFilters.keySet());
            queryFilters.clear();
            resultSetFilters.clear();
            combinedRoot = null;
        }
        fireSlotsCleared(cleared);
        fireClearedAll();
        fireChanged();
    }

    public boolean hasQueryFilters() {
        synchronized (lock) {
            return !queryFilters.isEmpty();
        }
    }

    public boolean hasResultSetFilters() {
        synchronized (lock) {
            return !resultSetFilters.isEmpty() || combinedRoot != null;
        }
    }

    public boolean hasFilters() {
        return hasQueryFilters() || hasResultSetFilters();
    }

    /**
     * The result-set filter of slot {@code key}, or {@code null} when the slot
     * has none (e.g. the reference item of the similar faces search, task
     * T094: {@link SimilarityFilters#similarFacesReference}).
     */
    public IResultSetFilter getResultSetFilter(String key) {
        synchronized (lock) {
            Entry<IResultSetFilter> entry = resultSetFilters.get(key);
            return entry == null ? null : entry.value();
        }
    }

    /**
     * The query filter of slot {@code key}, or {@code null} when the slot has
     * none (task T235: the list of the applied filters reads the categories of
     * the category filter and the nodes of the evidence tree filter from it).
     */
    public Query getQueryFilter(String key) {
        synchronized (lock) {
            Entry<Query> entry = queryFilters.get(key);
            return entry == null ? null : entry.value();
        }
    }

    /**
     * The filters slot {@code key} applies one by one (task T235, inventory
     * FI-14): those its query leg was set with, else those of its result-set
     * leg, as the label of the query leg wins in {@link #getActiveFilters};
     * the label of that leg as its one filter when it was set without them;
     * empty when the slot is empty, or when it was set with an empty list.
     */
    public List<DefinedFilter> getDefinedFilters(String key) {
        Entry<?> entry;
        synchronized (lock) {
            entry = queryFilters.get(key);
            if (entry == null) {
                entry = resultSetFilters.get(key);
            }
        }
        if (entry == null) {
            return List.of();
        }
        if (entry.defined() != null) {
            return entry.defined();
        }
        return List.of(DefinedFilter.of(entry.label() == null ? "" : entry.label()));
    }

    /**
     * The number of filters the listings apply, counted as the legacy
     * {@code CaseSearcherFilter.getNumFilters} counts them for the button
     * that clears all the filters (task T227, inventory FI-12;
     * {@code CaseSearcherFilter.java:101-129,182-289},
     * {@code UICaseSearchFilterListener.java:44}): one for each slot with a
     * query leg, as each legacy query filterer whose query is not
     * {@code null}; one for each slot with a result-set leg that drops rows,
     * as each legacy result-set filterer whose filter makes a new result (the
     * column filters only with a value filter of a cell or values chosen in
     * the list of a header: otherwise the legacy header filterer gives back
     * the result it gets, {@code TableHeaderFilterManager.java:236-268}); one
     * for the combined tree; and one for the timeline view of the results
     * table when it is on, a legacy result-set filterer too
     * ({@code TimelineListener}). A slot with both legs counts twice, as a
     * legacy filterer of both kinds (the similar images, the column filters).
     * The search of the bar, which the legacy counts as well, and the legacy
     * count that stops at a listing already empty are left out (inventory
     * divergence DV-129).
     *
     * @param timelineView whether the timeline view of the results table is on
     *                     ({@code SearchService.isTimelineView})
     */
    public int getNumFilters(boolean timelineView) {
        int count = timelineView ? 1 : 0;
        synchronized (lock) {
            count += queryFilters.size();
            for (Entry<IResultSetFilter> entry : resultSetFilters.values()) {
                if (!(entry.value() instanceof ColumnFilters columns) || columns.dropsRows()) {
                    count++;
                }
            }
            if (combinedRoot != null) {
                count++;
            }
        }
        return count;
    }

    /** Active slots with their user-presentable labels (filters panel). */
    public Map<String, String> getActiveFilters() {
        Map<String, String> result = new LinkedHashMap<>();
        synchronized (lock) {
            queryFilters.forEach((key, entry) -> result.put(key, entry.label()));
            resultSetFilters.forEach((key, entry) -> result.merge(key, entry.label(), (a, b) -> a));
            if (combinedRoot != null) {
                result.put(COMBINED, combinedRoot.toString());
            }
        }
        return result;
    }

    /**
     * What the facet filter of the metadata panel adds to the highlight of the
     * content viewers (task T096): the {@link FacetHighlight} of the
     * {@link ValueCountFilter} in the {@link #METADATA} slot, or {@code null}
     * when that slot is empty. The highlight follows the filter: set with it,
     * gone when the slot is cleared, also when the case session closes.
     */
    public FacetHighlight facetHighlight() {
        synchronized (lock) {
            Entry<IResultSetFilter> entry = resultSetFilters.get(METADATA);
            return entry != null && entry.value() instanceof ValueCountFilter facet ? facet.highlight() : null;
        }
    }

    /**
     * A detached copy of the composition without slot {@code key} (task
     * T175): the query and result-set filters of the other slots and the
     * combined tree, for one search that suspends the filter of that slot (the
     * metadata facet panel recounting without its own filter, as the legacy
     * {@code MetadataPanel.isFiltering} answers false while the panel lists
     * the case again). The copy watches no session and notifies no listener,
     * and later changes of this service do not reach it.
     */
    public FilterStateService without(String key) {
        FilterStateService copy = new FilterStateService();
        synchronized (lock) {
            copy.queryFilters.putAll(queryFilters);
            copy.resultSetFilters.putAll(resultSetFilters);
            copy.combinedRoot = combinedRoot != null ? combinedRoot.snapshot() : null;
        }
        copy.queryFilters.remove(key);
        copy.resultSetFilters.remove(key);
        return copy;
    }

    /**
     * Subscribes to filter mutations; returns the unsubscriber. The listener
     * runs on the thread that mutated the filters (the UI thread or a Job).
     */
    public Runnable addChangeListener(Runnable listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    /**
     * Subscribes to the slots that lose their last filter (task T173): the
     * listener gets the key of each slot that held a filter, on either leg,
     * and holds none any more — after {@link #clear}, {@link #clearAll} (also
     * when the case session closes) or a {@code null} filter — once per slot,
     * before the change listeners, on the thread that cleared it, outside the
     * lock of this service. Returns the unsubscriber.
     */
    public Runnable addSlotClearedListener(Consumer<String> listener) {
        slotClearedListeners.add(listener);
        return () -> slotClearedListeners.remove(listener);
    }

    /**
     * Subscribes to every {@link #clearAll} (task T193, inventory MD-11): the
     * legacy "clear all filters" button calls the {@code clearFilter} of every
     * filterer, whether it filters or not ({@code ClearFilterButton.java:55-62}),
     * and the one of the metadata facet panel empties its list of values
     * ({@code MetadataPanel.clearFilter}, {@code MetadataPanel.java:494-499}),
     * which the slot-cleared listeners would not tell without a facet filter.
     * The listener runs once per clear of all the filters, also when no slot
     * held a filter and when the case session closes, after the slot-cleared
     * listeners and before the change listeners, on the thread that cleared,
     * outside the lock of this service; {@link #clear}, a {@code null} filter
     * and {@link #updateSlot} do not run it. Returns the unsubscriber.
     */
    public Runnable addClearAllListener(Runnable listener) {
        clearAllListeners.add(listener);
        return () -> clearAllListeners.remove(listener);
    }

    private void fireClearedAll() {
        for (Runnable listener : clearAllListeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                LOGGER.error("Clear-all listener failed", e);
            }
        }
    }

    private void fireSlotsCleared(Collection<String> keys) {
        for (String key : keys) {
            for (Consumer<String> listener : slotClearedListeners) {
                try {
                    listener.accept(key);
                } catch (RuntimeException e) {
                    LOGGER.error("Slot cleared listener failed for slot {}", key, e);
                }
            }
        }
    }

    private void fireChanged() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                LOGGER.error("Filter change listener failed", e);
            }
        }
    }

    // ------------------------------------------------------------------
    // evaluation (search job / harness)
    // ------------------------------------------------------------------

    /**
     * ANDs the active query filters into the base query — exact composition
     * of the legacy {@code CaseSearcherFilter.getQueryWithUIFilter}.
     */
    public Query composeQuery(Query base) {
        return composeQueryExcept(base, null);
    }

    /**
     * {@link #composeQuery} without the query filter of slot {@code slot}
     * (task T140): the legacy {@code CaseSearcherFilter.applyUIQueryFilters}
     * with the filterer of the time chart as its exception
     * ({@code IpedTimelineDataset.java:329-332}, {@code exceptThis}), for the
     * searches of the chart that leave its own filter out. A {@code null}
     * slot leaves out nothing.
     */
    public Query composeQueryExcept(Query base, String slot) {
        List<Query> snapshot;
        synchronized (lock) {
            snapshot = queryFilters.entrySet().stream().filter(entry -> !entry.getKey().equals(slot))
                    .map(entry -> entry.getValue().value()).toList();
        }
        Query result = base;
        for (Query filterQuery : snapshot) {
            BooleanQuery.Builder builder = new BooleanQuery.Builder();
            builder.add(filterQuery, Occur.MUST);
            builder.add(result, Occur.MUST);
            result = builder.build();
        }
        return result;
    }

    /**
     * Applies the result-set pipeline and the combined tree to a search
     * result, engine-side (legacy {@code CaseSearcherFilter.doInBackground} +
     * {@code CombinedFilterer.getSearchResult}). A {@link SourceBoundFilter}
     * built on another source than {@code source} is applied rebuilt over
     * {@code source} (task T156). The rows are not expanded into the rows of
     * the timeline view: the count and the search of the extension API
     * ({@code ISearchService}) never are (task T224).
     */
    public MultiSearchResult postProcess(IPEDMultiSource source, MultiSearchResult result) {
        return postProcess(source, result, null);
    }

    /**
     * {@link #postProcess(IPEDMultiSource, MultiSearchResult)} with the
     * expansion of the timeline view of the results table (task T224,
     * inventories TB-08, TB-18 and MD-03): {@code timelineView} turns the rows
     * into the rows of the view, one per time stamp and event of an item, at
     * the place of the legacy filterer of the view in the pipeline
     * ({@link #RESULT_SET_ORDER}; {@code App.java:847-854}) — after the
     * duplicates, bookmarks and similarity filters, before the column filters
     * and the facet filter, which then keep or drop each row of the view, a row
     * of the time events by its own event, as the legacy
     * {@code TableHeaderFilterManager} and {@code MetadataPanel} do. Only the
     * listings of the active result set pass an expansion
     * ({@code SearchService}). A runtime exception of the expansion reaches
     * the caller as it is; the failures of the filters are wrapped, as in the
     * method above.
     *
     * @param timelineView the expansion of the timeline view, or {@code null}
     *                     for none
     */
    public MultiSearchResult postProcess(IPEDMultiSource source, MultiSearchResult result,
            UnaryOperator<MultiSearchResult> timelineView) {
        List<Step> pipeline = orderedResultSetFilters();
        FilterTreeNode tree;
        synchronized (lock) {
            tree = combinedRoot != null ? combinedRoot.snapshot() : null;
        }

        MultiSearchResult current = result;
        for (Step step : pipeline) {
            if (current.getLength() == 0) {
                break;
            }
            if (step.filter() == null) {
                if (timelineView != null) {
                    // the rows of the timeline view, at the place of its legacy filterer (task T224)
                    current = timelineView.apply(current);
                    current.setIPEDSource(source);
                }
                continue;
            }
            current = applied(source, step, current);
        }
        if (tree != null && current.getLength() > 0) {
            try {
                BitSet[] bits = evaluate(source, tree, null);
                current = applyBits(source, current, bits);
                current.setIPEDSource(source);
            } catch (Exception e) {
                throw new IllegalStateException("Error applying UI filters: " + e.getMessage(), e);
            }
        }
        return current;
    }

    /** The filter of {@code step} applied to {@code current}, rebuilt over {@code source} when bound to another. */
    private MultiSearchResult applied(IPEDMultiSource source, Step step, MultiSearchResult current) {
        try {
            IResultSetFilter filter = step.filter();
            if (filter instanceof SourceBoundFilter bound) {
                filter = rebuilt(step.key(), bound, source);
            }
            MultiSearchResult next = toMulti(filter.filterResult(current));
            next.setIPEDSource(source);
            return next;
        } catch (Exception e) {
            throw new IllegalStateException("Error applying UI filters: " + e.getMessage(), e);
        }
    }

    /**
     * A step of the result-set pipeline: a slot and its filter, or the place
     * of the expansion of the timeline view ({@link #TIMELINE_VIEW}, a
     * {@code null} filter; task T224).
     */
    private record Step(String key, IResultSetFilter filter) {
    }

    /**
     * The steps of the pipeline in {@link #RESULT_SET_ORDER}, the place of the
     * timeline view among them, then the slots of third parties, in the order
     * they were set.
     */
    private List<Step> orderedResultSetFilters() {
        Map<String, Entry<IResultSetFilter>> snapshot;
        synchronized (lock) {
            snapshot = new LinkedHashMap<>(resultSetFilters);
        }
        List<Step> ordered = new ArrayList<>();
        for (String key : RESULT_SET_ORDER) {
            if (TIMELINE_VIEW.equals(key)) {
                ordered.add(new Step(key, null));
                continue;
            }
            Entry<IResultSetFilter> entry = snapshot.remove(key);
            if (entry != null) {
                ordered.add(new Step(key, entry.value()));
            }
        }
        // unknown slots (third-party) keep their insertion order at the end
        snapshot.forEach((key, entry) -> ordered.add(new Step(key, entry.value())));
        return ordered;
    }

    /**
     * Evaluates a combined-tree node to one bitset per atomic source
     * (semantics of {@code CombinedFilterer.getBitSet}, with
     * {@code java.util.BitSet} instead of RoaringBitmap).
     */
    private BitSet[] evaluate(IPEDMultiSource source, FilterTreeNode node, MultiSearchResult[] matchAllHolder)
            throws Exception {
        if (matchAllHolder == null) {
            matchAllHolder = new MultiSearchResult[1];
        }
        BitSet[] result;
        if (node.isGroup()) {
            result = node.getOperand() == FilterTreeNode.Operand.AND ? allSet(source) : emptySet(source);
            boolean first = true;
            for (FilterTreeNode child : node.getChildren()) {
                if (child.isEmpty()) {
                    continue;
                }
                BitSet[] childBits = evaluate(source, child, matchAllHolder);
                if (first && node.getOperand() == FilterTreeNode.Operand.AND) {
                    // start AND from the first child to keep all-set semantics
                    result = childBits;
                    first = false;
                    continue;
                }
                first = false;
                for (int i = 0; i < result.length; i++) {
                    if (node.getOperand() == FilterTreeNode.Operand.AND) {
                        result[i].and(childBits[i]);
                    } else {
                        result[i].or(childBits[i]);
                    }
                }
            }
        } else {
            IMultiSearchResult base;
            if (node.getFilter() instanceof IQueryFilter queryFilter && queryFilter.getQuery() != null) {
                MultiSearchResult queryResult = new IPEDSearcher(source, queryFilter.getQuery()).multiSearch();
                queryResult.setIPEDSource(source);
                base = queryResult;
            } else {
                if (matchAllHolder[0] == null) {
                    matchAllHolder[0] = new IPEDSearcher(source, "").multiSearch();
                    matchAllHolder[0].setIPEDSource(source);
                }
                base = matchAllHolder[0];
            }
            if (node.getFilter() instanceof IResultSetFilter resultSetFilter) {
                IResultSetFilter filter = resultSetFilter instanceof SourceBoundFilter bound
                        ? rebuilt(null, bound, source)
                        : resultSetFilter;
                base = filter.filterResult(base);
            }
            result = emptySet(source);
            for (IItemId item : base.getIterator()) {
                result[item.getSourceId()].set(item.getId());
            }
        }
        if (node.isNegated()) {
            for (IPEDSource atomic : source.getAtomicSources()) {
                if (atomic.getLastId() >= 0) {
                    result[atomic.getSourceId()].flip(0, atomic.getLastId() + 1);
                }
            }
        }
        return result;
    }

    private static BitSet[] emptySet(IPEDMultiSource source) {
        return newSets(source, false);
    }

    private static BitSet[] allSet(IPEDMultiSource source) {
        return newSets(source, true);
    }

    private static BitSet[] newSets(IPEDMultiSource source, boolean allSet) {
        int maxSourceId = 0;
        for (IPEDSource atomic : source.getAtomicSources()) {
            maxSourceId = Math.max(maxSourceId, atomic.getSourceId());
        }
        BitSet[] sets = new BitSet[maxSourceId + 1];
        for (int i = 0; i < sets.length; i++) {
            sets[i] = new BitSet();
        }
        if (allSet) {
            for (IPEDSource atomic : source.getAtomicSources()) {
                if (atomic.getLastId() >= 0) {
                    sets[atomic.getSourceId()].set(0, atomic.getLastId() + 1);
                }
            }
        }
        return sets;
    }

    /** Keeps the input order/scores, retaining only items present in the bits. */
    private static MultiSearchResult applyBits(IPEDMultiSource source, MultiSearchResult input, BitSet[] bits) {
        List<IItemId> ids = new ArrayList<>();
        List<Float> scores = new ArrayList<>();
        for (int i = 0; i < input.getLength(); i++) {
            IItemId item = input.getItem(i);
            if (item.getSourceId() < bits.length && bits[item.getSourceId()].get(item.getId())) {
                ids.add(item);
                scores.add(input.getScore(i));
            }
        }
        float[] primitive = new float[scores.size()];
        for (int i = 0; i < primitive.length; i++) {
            primitive[i] = scores.get(i);
        }
        return new MultiSearchResult(ids.toArray(new IItemId[0]), primitive);
    }

    private static MultiSearchResult toMulti(IMultiSearchResult result) {
        if (result instanceof MultiSearchResult multi) {
            return multi;
        }
        // defensive: engine filters return MultiSearchResult today
        List<IItemId> ids = new ArrayList<>(result.getLength());
        float[] scores = new float[result.getLength()];
        int i = 0;
        for (IItemId item : result.getIterator()) {
            ids.add(item);
            scores[i] = result.getScore(i);
            i++;
        }
        return new MultiSearchResult(ids.toArray(new IItemId[0]), scores);
    }
}
