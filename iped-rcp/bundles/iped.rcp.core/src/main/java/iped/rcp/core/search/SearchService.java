package iped.rcp.core.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.TimelineResults;
import iped.exception.ParseException;
import iped.exception.QueryNodeException;
import iped.properties.BasicProps;
import iped.rcp.api.ISearchService;
import iped.rcp.api.ItemId;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.IUiEventPublisher;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.FacetHighlight;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SessionReloadListener;
import iped.rcp.core.session.SourceSnapshot;

/**
 * Search service over the open case session (tasks T015/T016, FR-006): same
 * query syntax and engine code path as the current UI
 * ({@code CaseSearcherFilter} without UI filters — composed filters arrive
 * with US2/T031).
 *
 * <p>
 * Besides the provisional extension API ({@link ISearchService}), this
 * service owns the ACTIVE result set of the workbench (data-model
 * "ResultSetModel" backing): {@link #runSearch(String)},
 * {@link #runInitialListing()} (the listing of a case that was just opened)
 * and {@link #sortBy(String, boolean)} swap an immutable {@link ResultSet}
 * atomically and publish {@link UiEventTopics#RESULTS_CHANGED} with the new
 * generation. All are synchronous and potentially slow — UI callers run
 * them off the UI thread (Jobs); the parity harness calls them directly.
 *
 * <p>
 * The active result set belongs to the case session it was computed on. Its
 * item ids only mean something in that session: item ids restart at 0 in
 * every case, so ids of a closed case resolve to unrelated items of the next
 * one. The result set (with the last query, which also drives the highlight
 * terms, and the timeline view mode) is therefore dropped when the session
 * closes, {@link #getCurrent()} never returns a result set of another
 * session, and a search or sort that finishes after its session was closed or
 * replaced installs nothing and throws {@link SessionClosedException}.
 * Near-live reloads keep the session, and item ids are stable across them.
 *
 * <p>
 * A result set is also installed only when it was computed on the source the
 * session reads at that moment (task T163): in near-live mode the commit
 * monitor swaps the source of the session on each index commit. A search,
 * listing or sort that a reload overtook runs again on the new source (at
 * most {@link #MAX_RUNS} runs), and the refresh that a reload runs (the query
 * of the active result set, on the new source) never replaces a result set
 * that a newer request installed meanwhile, in whatever order the two end.
 *
 * <p>
 * The same rule holds between the listing requests themselves (task T194,
 * inventory BU-03 and MD-07): of two searches, initial listings, filter,
 * timeline or similarity refreshes and listings without a slot that run at
 * once, the newer one stays listed, in whatever order the two end. Each takes
 * a ticket when it starts, and one that ends after a newer listing request
 * installed its result set installs nothing and returns {@code null}:
 * superseded, without an error. The legacy UI ran one listing at a time
 * behind its modal progress window, so the listing requested last always
 * stayed in the table (DV-67). A sort orders the rows the session lists when
 * it ends: when a newer listing was installed while it ran, it runs again on
 * that listing.
 *
 * <p>
 * The sort the user chose follows every new result set (task T164), as in the
 * legacy UI, which takes the sort keys of the table when each listing starts
 * and puts them back on the new result ({@code AppListener.updateFileListing},
 * {@code UICaseSearchFilterListener.onDone}): the field and the direction of
 * the last sort installed ({@link #sortBy}) are the sort keys of the session,
 * and a search, the initial listing, a filter or timeline refresh and the
 * refresh of a near-live reload sort their rows by them before the install,
 * so the new result set arrives sorted, with a single
 * {@code results/CHANGED}. Like the legacy UI, a result of
 * {@link #MAX_RESORTED_ROWS} rows or more keeps the engine order, and the keys
 * wait for the next one. The keys belong to the session, like the result set:
 * closing it drops them. A result set says where it comes from
 * ({@link ResultSet#fromSort()}): the columns that follow each search (task
 * T162) skip only the sorts.
 *
 * <p>
 * A similarity search lists its results by score through
 * {@link #refreshByScore} (task T173, inventory SI-04), which keeps the sort
 * keys the score replaced for the slot of its filter, and clearing that slot
 * gives them back while the session is still sorted by score, as the legacy
 * {@code SimilarImagesFilterActions} and {@code SimilarFacesFilterActions} do.
 *
 * <p>
 * The timeline view of the results table changes the sort keys too (task T153,
 * inventory TB-08; legacy {@code TimelineListener.updateSortingColumn},
 * {@code TimelineListener.java:71-96}): turning it on sorts by the time stamp,
 * oldest first, unless the session is already sorted by it, and keeps the keys
 * it replaced; turning it off gives them back while the session is still
 * sorted by the time stamp, and forgets them either way. "Clear all filters"
 * turns the view off ({@link #clearTimelineView()}) before its own listing,
 * as the legacy {@code TimelineListener} is a filterer of the clear-all
 * ({@code TimelineListener.java:41-44}, {@code App.java:852-859}). The view
 * expands the rows at the place of that legacy filterer in the result-set
 * pipeline (task T224, {@code App.java:847-854}): after the duplicates,
 * bookmarks and similarity filters, before the column filters and the facet
 * filter, which keep or drop each row of the view, a row of the time events
 * by its own event. The count and the search of the extension API
 * ({@link ISearchService}) never expand.
 *
 * <p>
 * The refreshes run the query of the newest search (task T222, inventory
 * BU-03; legacy {@code AppListener.searchText}, {@code AppListener.java:91,122-134}):
 * a search sets the query of the listings when it starts, with its ticket,
 * and every refresh requested after it (a filter, a recount, a similarity
 * search, the timeline view) runs that query, also while the search still
 * runs, so the table never lists the query of before with the filter of a
 * refresh requested after the search. A canceled or failed search leaves its
 * query as the query of the listings, the one the search bar shows, as the
 * legacy {@code searchText}, which no cancel gives back
 * ({@code UICaseSearchFilterListener.onCancel}). The sorts follow their
 * tickets too: of two sorts of the same listing, the newer one stays, in
 * whatever order the two end, and a sort that ends after a newer request set
 * the sort keys (the timeline view, a similarity search by score, the keys
 * given back when the view goes off or a similarity filter is cleared)
 * installs nothing, so the order of the newer request stays (the legacy runs
 * one sort at a time behind its modal progress window,
 * {@code ResultTableRowSorter.java:98-108}).
 *
 * <p>
 * The time chart counts over the listing without its own filter (task T140):
 * {@link #searchExcluding} runs the query of the listings through every UI
 * filter but one slot, without installing nor publishing the result.
 *
 * <p>
 * A listing whose query does not parse lists nothing (task T257, inventory
 * BU-08), as the legacy {@code AppListener.updateFileListing}, which empties
 * the result before it builds the searcher of the query ({@code :61}) and
 * only prints the failure of that searcher ({@code :88-102}): a search, a
 * refresh (a filter, a recount, a similarity search, the timeline view) and
 * the refresh of a near-live reload install the empty result set of the query,
 * in the engine order, so the sort keys of the session wait for the next
 * listing, as the legacy keeps them ({@code resultSortKeys}), and publish
 * {@code results/CHANGED} as any listing; the log gets one WARN with the
 * message of the parser, without the stack. The refreshes return the empty
 * result set, as no legacy listing shows a dialog, and
 * {@link #runSearch(String, SearchCancel)} throws a
 * {@link QuerySyntaxException} once it is listed, which the search bar shows
 * (DV-135). The query stays the query of the listings (task T222), so every
 * listing after it lists nothing too, until a search that parses.
 */
@Component(service = { ISearchService.class, SearchService.class })
public class SearchService implements ISearchService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchService.class);

    /**
     * Runs of one search, listing or sort, at most, while near-live reloads
     * keep replacing the source it reads (task T163). A reload follows an
     * index commit of the processing, minutes apart by default, so even a
     * second run is rare. Also the arrangements of the rows of one run, at
     * most, while sorts chosen meanwhile keep changing the sort keys (task
     * T164).
     */
    static final int MAX_RUNS = 4;

    /**
     * Rows from which a new result set keeps the engine order instead of the
     * sort keys of the session (task T164): the legacy UI puts the sort keys
     * back on a new result only below {@code 1 << 24} rows
     * ({@code UICaseSearchFilterListener.java:52-54}) and keeps them for the
     * next listing. A click on a column header sorts any size.
     */
    static final int MAX_RESORTED_ROWS = 1 << 24;

    private final AtomicLong generation = new AtomicLong();

    /**
     * Request tickets, in start order: every search, initial listing, filter
     * refresh, timeline toggle, listing without a slot, similarity refresh and
     * sort takes one. A listing request installs nothing once a newer one has
     * installed its result set (task T194), and a sort installs nothing once a
     * newer request has set the sort keys (task T222). The refresh of a
     * near-live reload keeps the ticket of the result set it refreshes.
     */
    private final AtomicLong requests = new AtomicLong();

    /**
     * Guards {@link #active}, {@link #lastQueryText}, {@link #sortKeys},
     * {@link #keysRequest}, {@link #keysBeforeScore}, {@link #keysBeforeTimeline}
     * and the changes of {@link #timelineView} against a concurrent session
     * close, the reads of the near-live refresh against a concurrent install,
     * and the query of the listings with the ticket of the request that sets
     * or reads it (task T222).
     */
    private final Object installLock = new Object();
    private volatile Active active;

    /**
     * The query of the listings (task T222, inventory BU-03; legacy
     * {@code AppListener.searchText}): the query of the newest search, set
     * when the search starts, with its ticket, and run by every refresh
     * requested after it, also while the search runs. A canceled or failed
     * search leaves it, as no legacy cancel gives {@code searchText} back.
     * Null before the first search of the session: the empty query. Guarded
     * by {@link #installLock}.
     */
    private String lastQueryText;

    /**
     * The sort keys of the session (task T164): those of the last result set
     * installed in a sorted order, or null while no sort was chosen; also the
     * score a similarity search sorts by, and the keys clearing its filter
     * gives back (task T173). Written under {@link #installLock}.
     */
    private volatile SortKeys sortKeys;

    /**
     * The ticket of the request that set the sort keys of the session (task
     * T222): a sort installed; the timeline view turned on (also over a sort
     * by the time stamp chosen before), or turned off when it gives back the
     * keys it kept; a similarity search listed by score (also over a sort by
     * score chosen before); the keys given back when the filter of a
     * similarity search is cleared. A sort with an older ticket that ends
     * later installs nothing: the order of the newer request stays. Zero
     * before any. Guarded by {@link #installLock}.
     */
    private long keysRequest;

    /** The sort key of a similarity search: the score, best first (task T173). */
    private static final SortKeys BY_SCORE = new SortKeys(ResultSorter.FIELD_SCORE, false);

    /**
     * The sort keys a similarity search replaced by the score, by the slot of
     * its filter (task T173; legacy {@code App.similarImagesPrevSortKeys} and
     * {@code App.similarFacesPrevSortKeys}). A slot without entry kept
     * nothing. Guarded by {@link #installLock}.
     */
    private final Map<String, KeptKeys> keysBeforeScore = new HashMap<>();

    /** The sort key of the timeline view of the table: the time stamp, oldest first (task T153). */
    private static final SortKeys BY_TIME_STAMP = new SortKeys(BasicProps.TIMESTAMP, true);

    /**
     * The sort keys the timeline view replaced by the time stamp when it was
     * turned on (task T153, inventory TB-08; legacy
     * {@code TimelineListener.timelinePrevSortKeys}), or null when it kept
     * none: the session was already sorted by the time stamp, or the view is
     * off. Guarded by {@link #installLock}.
     */
    private KeptKeys keysBeforeTimeline;

    /**
     * Listeners of the timeline view mode (task T153): told after each change,
     * on the thread that changed it, outside {@link #installLock}.
     */
    private final List<Runnable> timelineViewListeners = new CopyOnWriteArrayList<>();

    /** {@link #MAX_RESORTED_ROWS}; smaller in the headless tests. */
    private final int maxResortedRows;

    /**
     * The active result set, the session and the source it was computed on,
     * the ticket of the request it answers and the ticket of the listing
     * request whose rows it lists (task T194): the request itself for a
     * search, a refresh and the initial listing, the listing a sort ordered,
     * the listing the refresh of a near-live reload refreshed.
     */
    private record Active(ResultSet resultSet, CaseSession session, IPEDMultiSource source, long request,
            long listingRequest) {
    }

    /**
     * The field (or special {@link ResultSorter} key) and the direction of a
     * sort (task T164).
     */
    private record SortKeys(String field, boolean ascending) {

        /** Whether these keys sort by score, in either direction (legacy column 2). */
        boolean byScore() {
            return ResultSorter.FIELD_SCORE.equals(field);
        }
    }

    /**
     * The sort keys of the session before a similarity search sorted it by
     * score (task T173): {@code keys} null is the engine order.
     */
    private record KeptKeys(SortKeys keys) {
    }

    /**
     * The query a refresh runs and the ticket of its request, taken together
     * under {@link #installLock} (task T222): a refresh that takes its ticket
     * after a search started runs the query of that search.
     */
    private record ListingRequest(String queryText, long ticket) {
    }

    /** How {@link #install} treats the result set the session already lists. */
    private enum Mode {
        /** a search, filter refresh, timeline toggle or sort: replaces it */
        REPLACE,
        /** the initial listing: never replaces a result set listed first */
        IF_UNLISTED,
        /** the refresh of a near-live reload: only replaces the result set it refreshes */
        REFRESH
    }

    /** What {@link #install} did with a result set. */
    private enum Outcome {
        INSTALLED, SESSION_CLOSED, SOURCE_REPLACED, ALREADY_LISTED,
        /**
         * a newer request took the place of the result set: of the refresh of a
         * near-live reload, any request (task T163); of a listing request, a
         * newer listing request (task T194); of a sort, a newer sort or a newer
         * request that set the sort keys (task T222)
         */
        SUPERSEDED,
        /** a sort was installed while the rows were arranged by the previous keys (task T164) */
        KEYS_CHANGED,
        /** a newer listing replaced the rows a sort ordered while it ran (task T194) */
        LISTING_REPLACED
    }

    /**
     * A run that failed after a near-live reload replaced the source it read
     * (the replaced source is closed one reload later): the run goes again on
     * the new source.
     */
    private static final class SourceReplacedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        SourceReplacedException(RuntimeException cause) {
            super("A near-live reload replaced the case source during the run", cause);
        }
    }

    /**
     * Engine operations behind the result sets: the query and the sort. A seam
     * for the headless tests that drive a search or a sort across a near-live
     * reload without an index (task T163). A search of a query that does not
     * parse throws a {@link QuerySyntaxException} (task T257), which the
     * listings turn into the empty result set of the query.
     */
    interface ResultEngine {

        MultiSearchResult search(IPEDMultiSource source, String queryText);

        /**
         * {@link #search(IPEDMultiSource, String)} without the UI filter of slot
         * {@code excludedSlot} (task T175); a null slot leaves out nothing. The
         * test doubles that ignore the UI filters keep this default.
         */
        default MultiSearchResult search(IPEDMultiSource source, String queryText, String excludedSlot) {
            return search(source, queryText);
        }

        /**
         * {@link #search(IPEDMultiSource, String, String)} with the expansion
         * of the timeline view of the results table, {@code timelineView}
         * (task T224), run at its legacy place in the result-set pipeline:
         * after the duplicates, bookmarks and similarity filters, before the
         * column filters and the facet filter
         * ({@link FilterStateService#postProcess(IPEDMultiSource, MultiSearchResult, UnaryOperator)}).
         * {@code null} expands nothing. Only the listings of the active result
         * set pass an expansion, never the count and the search of the
         * extension API. The test doubles that ignore the UI filters keep this
         * default, which expands the rows of their search.
         */
        default MultiSearchResult search(IPEDMultiSource source, String queryText, String excludedSlot,
                UnaryOperator<MultiSearchResult> timelineView) {
            MultiSearchResult rows = excludedSlot == null ? search(source, queryText)
                    : search(source, queryText, excludedSlot);
            return timelineView == null ? rows : timelineView.apply(rows);
        }

        MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult result, String field, boolean ascending)
                throws IOException;
    }

    private final ResultEngine engine;

    /**
     * Stops a search of {@link SearchService#runSearch(String, SearchCancel)}
     * (task T151, inventory BU-03; legacy
     * {@code UICaseSearchFilterListener.onCancel}, which cancels the
     * {@code IPEDSearcher} of the search): the engine stops collecting hits,
     * and the result set the search computes is not installed, so the
     * listing stays as it was. Thread-safe.
     */
    public static final class SearchCancel {

        private volatile boolean canceled;
        private volatile IPEDSearcher searcher;

        /** Stops the search; its result set is not installed. Any thread. */
        public void cancel() {
            canceled = true;
            IPEDSearcher running = searcher;
            if (running != null) {
                running.cancel();
            }
        }

        /** Whether {@link #cancel()} was called. */
        public boolean isCanceled() {
            return canceled;
        }

        /** The engine searcher of the search, canceled at once when the search already was. */
        void running(IPEDSearcher next) {
            searcher = next;
            if (canceled) {
                next.cancel();
            }
        }

        /** Throws when the search was canceled: nothing is installed after the call. */
        void check() {
            if (canceled) {
                throw new CancellationException("The search was canceled");
            }
        }
    }

    /**
     * The stop of the search the calling thread runs
     * ({@link #runSearch(String, SearchCancel)}), which the engine searcher
     * of {@link #doSearch} registers with.
     */
    private static final ThreadLocal<SearchCancel> RUNNING_SEARCH = new ThreadLocal<>();

    /**
     * Timeline table view (legacy {@code TimelineListener}): when on, the
     * active result set is expanded to one row per timestamp/event of each item
     * ({@link TimelineResults#expandTimestamps}). It is a view mode of the
     * active result only, so it is applied in the listings of the active
     * result set ({@link #queryOn}: the searches, the initial listing, the
     * refreshes, the listing without a slot, the similarity refresh and the
     * near-live refresh), at the place of the legacy filterer of the view in
     * the result-set pipeline (task T224), and never in the
     * {@link ISearchService} count/search API used by third parties. Changed
     * under {@link #installLock}, with the sort keys that follow it (task
     * T153); read without it.
     */
    private volatile boolean timelineView;

    /**
     * Test hook (task T222): told the field of each sort of the active result
     * set ({@link #setSortProbe}); null: none.
     */
    private volatile Consumer<String> sortProbe;

    @Reference
    private ICaseSessionManager sessionManager;

    /** Optional so the service also runs headless (parity harness). */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.STATIC)
    private IUiEventPublisher eventPublisher;

    /**
     * Filter composition (US2/T031); optional so the plain search path of US1
     * keeps working without it (greedy: binds whenever the service exists).
     */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.STATIC, policyOption = ReferencePolicyOption.GREEDY)
    private FilterStateService filterState;

    private Runnable reloadUnsubscriber;
    private Runnable sessionUnsubscriber;
    private Runnable slotUnsubscriber;

    /**
     * Near-live integration (T063, FR-029): when the commit monitor swaps the
     * session source, re-run the query of the active result set on the new
     * source so it reflects the new consolidation and {@code results/CHANGED}
     * reaches the parts. Runs on the monitor thread (never the UI thread).
     * Before the first search or listing there is nothing to refresh: one that
     * is still running when the source is swapped runs again on the new source
     * when it ends (T163).
     */
    private final SessionReloadListener reloadListener = new SessionReloadListener() {
        @Override
        public void afterReload() {
            try {
                refreshAfterReload();
            } catch (SessionClosedException e) {
                // the session closed while the refresh ran: nothing to refresh
                LOGGER.debug("Near-live result refresh skipped: {}", e.getMessage());
            } catch (RuntimeException e) {
                LOGGER.error("Near-live result refresh failed", e);
            }
        }
    };

    /** DS constructor. */
    public SearchService() {
        this.engine = new IndexEngine();
        this.maxResortedRows = MAX_RESORTED_ROWS;
    }

    /** Headless harness constructor (no OSGi injection). */
    public SearchService(ICaseSessionManager sessionManager) {
        this();
        this.sessionManager = sessionManager;
        activate();
    }

    /** Headless harness constructor with filter composition (T025). */
    public SearchService(ICaseSessionManager sessionManager, FilterStateService filterState) {
        this();
        this.sessionManager = sessionManager;
        this.filterState = filterState;
        activate();
    }

    /**
     * Headless test constructor: {@code engine} stands in for the index (task
     * T163).
     */
    SearchService(ICaseSessionManager sessionManager, ResultEngine engine) {
        this(sessionManager, engine, MAX_RESORTED_ROWS, null);
    }

    /**
     * Headless test constructor: {@code engine} stands in for the index (task
     * T163), the sort keys of the session are put back on results below
     * {@code maxResortedRows} rows and {@code eventPublisher} receives the
     * events (task T164).
     */
    SearchService(ICaseSessionManager sessionManager, ResultEngine engine, int maxResortedRows,
            IUiEventPublisher eventPublisher) {
        this(sessionManager, null, engine, maxResortedRows, eventPublisher);
    }

    /**
     * Headless test constructor: {@code engine} stands in for the index (task
     * T163), the sort keys of the session are put back on results below
     * {@code maxResortedRows} rows, {@code eventPublisher} receives the events
     * (task T164) and clearing a slot of {@code filterState} gives back the
     * sort keys a similarity search replaced by the score (task T173). The
     * engine double decides whether the filters narrow its results.
     */
    SearchService(ICaseSessionManager sessionManager, FilterStateService filterState, ResultEngine engine,
            int maxResortedRows, IUiEventPublisher eventPublisher) {
        this.engine = engine;
        this.maxResortedRows = maxResortedRows;
        this.sessionManager = sessionManager;
        this.filterState = filterState;
        this.eventPublisher = eventPublisher;
        activate();
    }

    @Activate
    void activate() {
        if (sessionManager != null) {
            reloadUnsubscriber = sessionManager.addReloadListener(reloadListener);
            // session listeners run inside close(), before case/CLOSED is
            // published: parts handling that event already see no result set
            sessionUnsubscriber = sessionManager.addSessionListener(open -> {
                if (!open) {
                    clear();
                }
            });
        }
        if (filterState != null) {
            slotUnsubscriber = filterState.addSlotClearedListener(this::slotCleared);
        }
    }

    @Deactivate
    void deactivate() {
        if (reloadUnsubscriber != null) {
            reloadUnsubscriber.run();
            reloadUnsubscriber = null;
        }
        if (sessionUnsubscriber != null) {
            sessionUnsubscriber.run();
            sessionUnsubscriber = null;
        }
        if (slotUnsubscriber != null) {
            slotUnsubscriber.run();
            slotUnsubscriber = null;
        }
    }

    /**
     * The items of {@code query} through the UI filters (extension API): the
     * items, never the rows of the timeline view of the table, also while it
     * is on (task T224).
     */
    @Override
    public long count(String query) {
        return engine.search(activeSource(), query).getLength();
    }

    /**
     * A page of the items of {@code query} through the UI filters (extension
     * API): the items, never the rows of the timeline view of the table, also
     * while it is on (task T224).
     */
    @Override
    public List<ItemId> search(String query, int offset, int limit) {
        MultiSearchResult result = engine.search(activeSource(), query);
        return page(result, offset, limit);
    }

    /**
     * Runs the query and makes the outcome the active result set, publishing
     * {@code results/CHANGED}. A near-live reload that replaces the source
     * before the outcome is installed makes the query run again on the new
     * source (T163). The rows arrive sorted by the sort keys of the session,
     * if any (T164). A newer listing request that installed its result set
     * first keeps it: this search installs nothing (T194). The query is the
     * query of the listings from the start of the search on, also when the
     * search is canceled, fails or is superseded: every refresh requested
     * after it runs it (T222). A query that does not parse lists nothing
     * (T257): its empty result set is installed, unless a newer listing
     * request installed first, and then the {@link QuerySyntaxException} is
     * thrown.
     *
     * @return the installed result set, or {@code null} when a newer listing
     *         request installed its result set first (superseded, T194)
     * @throws QuerySyntaxException   when the query does not parse, after its
     *                                empty result set was installed (or
     *                                superseded); the message is the parser's
     * @throws SessionClosedException when no session is open, or when the
     *                                session was closed or replaced before
     *                                the search finished (nothing installed)
     * @throws IllegalStateException  when near-live reloads replaced the
     *                                source during each of {@link #MAX_RUNS}
     *                                runs, or sorts chosen meanwhile changed
     *                                the sort keys during each of
     *                                {@link #MAX_RUNS} arrangements (nothing
     *                                installed)
     */
    public ResultSet runSearch(String queryText) {
        return runSearch(queryText, null);
    }

    /**
     * {@link #runSearch(String)} that {@code cancel} can stop (task T151,
     * inventory BU-03): once it is canceled, the engine stops collecting hits
     * and nothing is installed, so the active result set stays as it was; its
     * query stays the query of the listings, which the next refresh runs, as
     * the legacy cancel leaves {@code searchText} (task T222).
     *
     * @param cancel the stop of the search, or {@code null}
     * @throws CancellationException when {@code cancel} stopped the search
     *                               (nothing installed)
     * @throws QuerySyntaxException  when the query does not parse, after its
     *                               empty result set was installed (task T257)
     * @see #runSearch(String)
     */
    public ResultSet runSearch(String queryText, SearchCancel cancel) {
        CaseSession session = requireSession();
        String text = queryText == null ? "" : queryText;
        long request;
        synchronized (installLock) {
            if (!isCurrentSession(session)) {
                throw new SessionClosedException("The case session was closed before the search started");
            }
            // the query of the listings from now on, as the legacy searchText,
            // which the search sets when it is requested and no cancel gives
            // back (T222): the refreshes that take their tickets after this
            // one run it
            lastQueryText = text;
            request = requests.incrementAndGet();
        }
        RUNNING_SEARCH.set(cancel);
        try {
            // the search bar says why a query that does not parse lists nothing (T257, DV-135)
            return computeAndInstall(session, Mode.REPLACE, "search", basis -> searchOn(basis, text), cancel,
                    request, true);
        } finally {
            RUNNING_SEARCH.remove();
        }
    }

    /**
     * Initial listing of a case that was just opened (task T150, inventory
     * BU-04, US1 scenario 1): the empty query, that is match-all through the
     * active UI filters, as the legacy UI lists every item when a case loads
     * ({@code UICaseDataLoader}: {@code UICaseSearcherFilter} over a
     * {@code MatchAllDocsQuery}). Publishes {@code results/CHANGED} like
     * {@link #runSearch(String)}, and from then on near-live reloads refresh
     * the listing.
     *
     * <p>
     * The listing yields to whatever got listed in the session meanwhile: a
     * search, a filter refresh or a timeline toggle that installed its result
     * set first wins, and the listing then installs and publishes nothing (the
     * legacy UI ran one search at a time, so a later search always replaced
     * the listing).
     *
     * @return the installed result set, or {@code null} when the session
     *         already lists another result set
     * @throws SessionClosedException when no session is open, or when the
     *                                session was closed or replaced before
     *                                the listing finished (nothing installed)
     */
    public ResultSet runInitialListing() {
        CaseSession session = requireSession();
        // the empty query, which is not the query of the listings: a search
        // requested meanwhile keeps its query for the refreshes (T222)
        ResultSet listed = computeAndInstall(session, Mode.IF_UNLISTED, "initial listing",
                basis -> searchOn(basis, ""), null, requests.incrementAndGet(), false);
        if (listed == null) {
            LOGGER.debug("Initial listing dropped: the session already lists a result set");
        }
        return listed;
    }

    /**
     * Computes a result set on the source the session reads now and installs
     * it, publishing {@code results/CHANGED} (task T163): when a near-live
     * reload replaced that source before the install, the computation runs
     * again on the new source, at most {@link #MAX_RUNS} times, so a result set
     * computed on a replaced source is never installed. The rows of a query
     * are sorted by the sort keys of the session before the install (task
     * T164); a sort chosen meanwhile makes them sorted again by its keys, at
     * most {@link #MAX_RUNS} times, without running the query again.
     *
     * <p>
     * The request took its ticket when it started (task T194): a listing
     * request installs nothing once a newer one has installed its result set,
     * a sort installs nothing once a newer request has set the sort keys
     * (task T222), and a sort whose rows a newer listing replaced while it ran
     * runs again on the rows the session lists, at most {@link #MAX_RUNS}
     * runs in all.
     *
     * A canceled {@code cancel} (task T151) installs nothing.
     *
     * <p>
     * A listing whose query does not parse — the computation of a search or
     * of a refresh throws a {@link QuerySyntaxException} on the source the
     * session reads — installs the empty result set of the query
     * ({@link #unparsableListing}) in the engine order, as any listing, with
     * one WARN once its outcome is decided (task T257).
     *
     * @param cancel          the stop of a search of the search bar, or
     *                        {@code null}
     * @param request         the ticket of the request, taken when it started
     * @param throwUnparsable whether a query that does not parse ends with its
     *                        {@link QuerySyntaxException}, after its empty
     *                        result set was installed or superseded (a search,
     *                        whose bar shows it), instead of returning the
     *                        empty result set (the refreshes)
     * @return the installed result set, or {@code null} when the computation
     *         had nothing to compute (a sort without result set), the session
     *         already lists another result set ({@link Mode#IF_UNLISTED}), a
     *         newer listing request installed its result set first (task T194)
     *         or, of a sort, a newer request set the sort keys (task T222)
     * @throws CancellationException when {@code cancel} was canceled before
     *                               the install
     * @throws QuerySyntaxException  when the query does not parse and
     *                               {@code throwUnparsable} is set
     */
    private ResultSet computeAndInstall(CaseSession session, Mode mode, String operation,
            Function<SourceSnapshot, ResultSet> computation, SearchCancel cancel, long request,
            boolean throwUnparsable) {
        for (int run = 1;; run++) {
            SourceSnapshot basis = new SourceSnapshot(session, session.getSource());
            ResultSet next = null;
            QuerySyntaxException unparsable = null;
            Outcome outcome;
            try {
                ResultSet computed;
                try {
                    computed = computation.apply(basis);
                } catch (QuerySyntaxException e) {
                    // T257: as the legacy listing, which empties the result before the
                    // searcher of the query fails, a query that does not parse lists nothing
                    unparsable = e;
                    computed = unparsableListing(basis, e);
                }
                if (computed == null) {
                    return null;
                }
                int arrangements = 0;
                do {
                    SortKeys keys = sortKeys;
                    // the empty result set of a query that does not parse stays in the engine
                    // order: the sort keys wait for the next listing, as the legacy keeps its
                    // resultSortKeys (T257)
                    next = computed.fromSort() || unparsable != null ? computed : arranged(basis, computed, keys);
                    if (cancel != null) {
                        cancel.check();
                    }
                    outcome = install(basis, next, request, mode, keys);
                } while (outcome == Outcome.KEYS_CHANGED && ++arrangements < MAX_RUNS);
            } catch (SourceReplacedException e) {
                outcome = Outcome.SOURCE_REPLACED;
            }
            switch (outcome) {
                case INSTALLED:
                    publishResultsChanged(next);
                    if (unparsable != null) {
                        unparsableListed(unparsable, throwUnparsable);
                    }
                    return next;
                case SESSION_CLOSED:
                    throw new SessionClosedException("The case session was closed during the " + operation);
                case ALREADY_LISTED:
                    return null;
                case SUPERSEDED:
                    if (next.fromSort()) {
                        // a newer sort, or a newer request that set the sort keys (the
                        // timeline view, a similarity search by score, the keys given
                        // back), set them first (task T222): its order stays, as the
                        // legacy UI kept the order requested last
                        LOGGER.info("The sort by {} of '{}' ended after a newer sort or change of the sort keys:"
                                + " superseded, not listed", next.sortField(), next.queryText());
                    } else {
                        // a newer listing request installed its result set first (task T194):
                        // the table keeps it, as the legacy UI kept the listing requested last
                        LOGGER.info("The {} of '{}' ended after a newer listing was installed: superseded, not listed",
                                operation, next.queryText());
                    }
                    if (unparsable != null) {
                        unparsableListed(unparsable, throwUnparsable);
                    }
                    return null;
                case SOURCE_REPLACED:
                    if (run >= MAX_RUNS) {
                        throw new IllegalStateException("Near-live reloads replaced the case source during each of the "
                                + MAX_RUNS + " runs of the " + operation);
                    }
                    LOGGER.debug("A near-live reload replaced the case source during the {}, running it again",
                            operation);
                    break;
                case LISTING_REPLACED:
                    if (run >= MAX_RUNS) {
                        throw new IllegalStateException("Newer listings replaced the listed rows during each of the "
                                + MAX_RUNS + " runs of the " + operation);
                    }
                    LOGGER.debug("A newer listing replaced the listed rows during the {}, running it on them",
                            operation);
                    break;
                case KEYS_CHANGED:
                    throw new IllegalStateException("New sort keys arrived during each of the " + MAX_RUNS
                            + " arrangements of the rows of the " + operation);
                default:
                    throw new IllegalStateException("Unexpected install outcome of the " + operation + ": " + outcome);
            }
        }
    }

    /**
     * The result set of a listing whose query does not parse (task T257,
     * inventory BU-08): no row — the legacy {@code new MultiSearchResult()}
     * that {@code AppListener.updateFileListing} lists before it builds the
     * searcher of the query ({@code AppListener.java:61}) —, on the source of
     * {@code basis}, without the searcher of a query (no hit to mark), in the
     * engine order, a listing of its own. Its query is the query that does
     * not parse: the refresh of a near-live reload runs it again.
     */
    private ResultSet unparsableListing(SourceSnapshot basis, QuerySyntaxException unparsable) {
        MultiSearchResult none = new MultiSearchResult();
        none.setIPEDSource(basis.source());
        return new ResultSet(unparsable.queryText(), none, generation.incrementAndGet(), null, true, false, none);
    }

    /**
     * A listing whose query does not parse ended, its empty result set listed
     * or superseded (task T257): the log gets one WARN with the message of the
     * parser, without the stack (the legacy only prints the failure,
     * {@code AppListener.java:99-101}); then a search of the search bar
     * ({@code rethrow}) ends with the failure, which the bar shows in its
     * dialog (DV-135).
     *
     * @throws QuerySyntaxException {@code unparsable}, when {@code rethrow}
     */
    private static void unparsableListed(QuerySyntaxException unparsable, boolean rethrow) {
        LOGGER.warn("The query of the listings does not parse, so they list no item: {}", unparsable.getMessage());
        if (rethrow) {
            throw unparsable;
        }
    }

    /**
     * Runs {@code queryText} on the source of {@code basis} (timeline view
     * applied, if on) without installing the outcome. The rows keep the
     * engine order: {@link #arranged} sorts them.
     *
     * @throws SessionClosedException  when the run failed because the session
     *                                 was closed or replaced meanwhile
     * @throws SourceReplacedException when the run failed after a near-live
     *                                 reload replaced its source
     * @throws QuerySyntaxException    when the query does not parse on the
     *                                 source the session reads (task T257:
     *                                 the listing lists nothing)
     */
    private ResultSet searchOn(SourceSnapshot basis, String queryText) {
        return searchOn(basis, queryText, null);
    }

    /**
     * {@link #searchOn(SourceSnapshot, String)} without the UI filter of slot
     * {@code excludedSlot} (task T175); a null slot leaves out nothing.
     */
    private ResultSet searchOn(SourceSnapshot basis, String queryText, String excludedSlot) {
        String text = queryText == null ? "" : queryText;
        try {
            MultiSearchResult rows = queryOn(basis, text, excludedSlot);
            return new ResultSet(text, rows, generation.incrementAndGet(), null, true, false, rows);
        } catch (RuntimeException e) {
            throw failureOf(basis, e, "search");
        }
    }

    /**
     * The rows of {@code queried}, a result set of a query (a search, the
     * initial listing, a filter or timeline refresh, the refresh of a
     * near-live reload), sorted by the sort keys of the session (task T164),
     * as the legacy UI puts the sort keys of the table back on every new
     * result ({@code UICaseSearchFilterListener.java:52-54}). Without keys,
     * or from {@link #MAX_RESORTED_ROWS} rows on (the legacy limit), the
     * engine order. A sort that fails on the source the session still reads
     * leaves the engine order too, logged, and the keys wait for the next
     * result set: the query is not lost.
     *
     * @param keys the sort keys of the session when the rows were ready, or
     *             null
     * @throws SessionClosedException  when the sort failed because the
     *                                 session was closed or replaced meanwhile
     * @throws SourceReplacedException when the sort failed after a near-live
     *                                 reload replaced its source
     */
    private ResultSet arranged(SourceSnapshot basis, ResultSet queried, SortKeys keys) {
        if (keys == null || queried.size() >= maxResortedRows) {
            return queried;
        }
        MultiSearchResult sorted;
        try {
            sorted = engine.sort(basis.source(), queried.result(), keys.field(), keys.ascending());
        } catch (IOException | RuntimeException e) {
            RuntimeException failure = failureOf(basis, e instanceof RuntimeException runtime ? runtime
                    : new IllegalStateException("Error sorting results by " + keys.field(), e), "search");
            if (failure instanceof SessionClosedException || failure instanceof SourceReplacedException) {
                throw failure;
            }
            LOGGER.error("Could not sort the new result by {}; listing it in the engine order", keys.field(), e);
            return queried;
        }
        // the same rows, so the same listing (task T168)
        return new ResultSet(queried.queryText(), sorted, generation.incrementAndGet(), keys.field(),
                keys.ascending(), false, queried.result(), queried.listing(), queried.lastSort());
    }

    /** The engine result of {@code text} on the source of {@code basis}, timeline view applied, if on. */
    private MultiSearchResult queryOn(SourceSnapshot basis, String text) {
        return queryOn(basis, text, null);
    }

    /**
     * {@link #queryOn(SourceSnapshot, String)} without the UI filter of slot
     * {@code excludedSlot} (task T175); a null slot leaves out nothing. With
     * the timeline view on, the engine expands the rows at the place of the
     * legacy filterer of the view in the result-set pipeline (task T224,
     * inventories TB-08, TB-18 and MD-03; {@code App.java:847-854}): the
     * column filters and the facet filter keep or drop each row of the view,
     * a row of the time events by its own event, as the legacy header and
     * metadata panel filter the rows the legacy view expanded. The listings of
     * the active result set are the only callers: the count and the search of
     * the extension API never expand.
     */
    private MultiSearchResult queryOn(SourceSnapshot basis, String text, String excludedSlot) {
        UnaryOperator<MultiSearchResult> timeline = timelineView ? rows -> expandTimeline(basis, rows) : null;
        return engine.search(basis.source(), text, excludedSlot, timeline);
    }

    /** Whether the timeline table view is active. */
    public boolean isTimelineView() {
        return timelineView;
    }

    /**
     * Toggles the timeline table view and re-runs the active query so the
     * result set is (un)expanded. No-op when the flag does not change. The
     * sort keys of the session follow the view (task T153, inventory TB-08):
     * turning it on sorts by the time stamp, oldest first, unless the session
     * is already sorted by it, and keeps the keys it replaced; turning it off
     * gives them back while the session is still sorted by the time stamp
     * ({@link #switchTimelineView}). The listing arrives sorted by the new
     * keys, with a single {@code results/CHANGED}, and runs the query of the
     * newest search (T222). A sort requested before the toggle that ends
     * after it installs nothing: the order of the view, or the keys it gives
     * back, stays (T222). A query of the listings that does not parse lists
     * nothing, as {@link #refresh()} (T257).
     *
     * @return the result set listed, or {@code null} when a newer listing
     *         request installed its result set first (superseded, T194)
     * @throws SessionClosedException when no session is open (the mode
     *                                changes anyway, and a case opened next
     *                                lists in it), or when the session was
     *                                closed or replaced before the listing
     *                                finished
     */
    public ResultSet setTimelineView(boolean enabled) {
        if (!switchTimelineView(enabled)) {
            return getCurrent();
        }
        return refresh();
    }

    /**
     * Turns the timeline table view off without listing (task T153, inventory
     * TB-08): "Clear all filters" of the filters panel calls it before its own
     * refresh, so the view goes off within that single listing, as the legacy
     * {@code TimelineListener} is a filterer of the clear-all
     * ({@code clearFilter}, {@code TimelineListener.java:41-44};
     * {@code App.java:852-859}). The sort keys it kept come back as
     * {@link #setTimelineView(boolean) setTimelineView(false)} gives them back;
     * the caller lists the results again.
     *
     * @return whether the view was on
     */
    public boolean clearTimelineView() {
        return switchTimelineView(false);
    }

    /**
     * Sets the timeline view mode and the sort keys that follow it (task T153,
     * inventory TB-08; legacy {@code TimelineListener.updateSortingColumn},
     * {@code TimelineListener.java:71-96}): on, when the first sort key of the
     * session is not the time stamp, in either direction, its keys (none: the
     * engine order) are kept and the time stamp, oldest first, becomes the sort
     * key; off, the kept keys are the sort keys again if the time stamp is
     * still the first one (a sort chosen while the view was on stays), and are
     * forgotten either way. Installs nothing; the listeners of the mode hear
     * of the change.
     *
     * <p>
     * Turning the view on, and turning it off when it gives the kept keys
     * back, set the sort keys of the session with a ticket of their own (task
     * T222): a sort requested before that ends later installs nothing, so the
     * order of the view (the time stamp, also over a sort by the time stamp
     * chosen before it) or the keys given back stay.
     *
     * @return whether the mode changed
     */
    private boolean switchTimelineView(boolean enabled) {
        synchronized (installLock) {
            if (timelineView == enabled) {
                return false;
            }
            timelineView = enabled;
            SortKeys keys = sortKeys;
            boolean byTimeStamp = keys != null && BY_TIME_STAMP.field().equals(keys.field());
            if (enabled) {
                if (!byTimeStamp) {
                    keysBeforeTimeline = new KeptKeys(keys);
                    sortKeys = BY_TIME_STAMP;
                }
                // the order of the view from now on (T222)
                keysRequest = requests.incrementAndGet();
            } else if (keysBeforeTimeline != null) {
                if (byTimeStamp) {
                    sortKeys = keysBeforeTimeline.keys();
                    keysRequest = requests.incrementAndGet();
                    LOGGER.debug("Timeline view off: sort keys {} given back in place of {}",
                            keysBeforeTimeline.keys(), keys);
                }
                keysBeforeTimeline = null;
            }
        }
        timelineViewChanged();
        return true;
    }

    /**
     * {@code listener} hears of each change of the timeline view mode (task
     * T153), on the thread that changed it (a job, or the thread that closed
     * the session), outside the locks of the service: the results table shows
     * the mode on its toggle, whatever changed it (the toggle, the context
     * menu, "Clear all filters", a case close).
     *
     * @return the action that stops the listening
     */
    public Runnable addTimelineViewListener(Runnable listener) {
        timelineViewListeners.add(listener);
        return () -> timelineViewListeners.remove(listener);
    }

    private void timelineViewChanged() {
        for (Runnable listener : timelineViewListeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                LOGGER.warn("A listener of the timeline view mode failed", e);
            }
        }
    }

    /**
     * Expands each item of the result into one row per timestamp/event
     * (legacy {@code TimelineResults}): the step of the timeline view in the
     * result-set pipeline (task T224), which gets the rows the duplicates,
     * bookmarks and similarity filters kept. Cases without indexed time events
     * have no expansion data — fall back to the original result (logged)
     * instead of failing the listing.
     */
    private MultiSearchResult expandTimeline(SourceSnapshot basis, MultiSearchResult result) {
        try {
            IPEDMultiSource source = basis.source();
            MultiSearchResult expanded = new TimelineResults(source).expandTimestamps(result);
            expanded.setIPEDSource(source);
            // the query still marks the hits (T110: results table, viewers)
            expanded.setIpedSearcher(result.getIpedSearcher());
            return expanded;
        } catch (Exception e) {
            RuntimeException failure = failureOf(basis,
                    new IllegalStateException("Could not expand the timeline table view", e), "search");
            if (failure instanceof SessionClosedException || failure instanceof SourceReplacedException) {
                throw failure;
            }
            LOGGER.error("Could not expand the timeline table view; showing the plain result", e);
            return result;
        }
    }

    /**
     * Re-runs the query of the listings with the current filter composition
     * (legacy {@code updateFileListing()} discipline — parts call this after
     * mutating {@link FilterStateService} slots): the query of the newest
     * search, also while that search still runs, and the query of a search
     * that was canceled or failed (task T222; legacy
     * {@code new UICaseSearcherFilter(searchText)}, {@code AppListener.java:91}).
     * Match-all when no search ran yet. A query of the listings that does not
     * parse lists nothing, without a failure (task T257): its empty result set
     * is installed and returned, with a WARN in the log, as the legacy listing
     * lists nothing and shows no dialog ({@code AppListener.java:61,88-102}).
     *
     * @return the installed result set, or {@code null} when a newer listing
     *         request installed its result set first (superseded, T194)
     * @throws SessionClosedException when no session is open, or when the
     *                                session was closed or replaced before
     *                                the refresh finished (nothing installed)
     */
    public ResultSet refresh() {
        CaseSession session = requireSession();
        ListingRequest listing = refreshRequest(session);
        return computeAndInstall(session, Mode.REPLACE, "search", basis -> searchOn(basis, listing.queryText()),
                null, listing.ticket(), false);
    }

    /**
     * The query of the listings and the ticket of a refresh of
     * {@code session}, taken together (task T222): a refresh whose ticket is
     * newer than a search runs the query of that search.
     *
     * @throws SessionClosedException when {@code session} is no longer the
     *                                open one
     */
    private ListingRequest refreshRequest(CaseSession session) {
        synchronized (installLock) {
            if (!isCurrentSession(session)) {
                throw new SessionClosedException("The case session was closed before the refresh started");
            }
            return new ListingRequest(lastQueryText == null ? "" : lastQueryText, requests.incrementAndGet());
        }
    }

    /**
     * {@link #refresh()} without the UI filter of slot {@code slot} (task
     * T175): re-runs the query of the listings (the query of the newest
     * search, task T222) with the filter composition minus that slot, makes
     * the outcome the active result set and returns it. The metadata facet
     * panel recounts over this listing, as the legacy
     * {@code MetadataPanel.populateList} counts over the listing it starts
     * with its own filter suspended, which the table then shows. The panel
     * clears its slot first; the slot is left out even when it is set again
     * while the query runs, so the count never reads the rows its own filter
     * narrows. Match-all when no search ran yet. A query of the listings that
     * does not parse lists nothing, as {@link #refresh()} (task T257): the
     * panel counts no value.
     *
     * @return the installed result set, or {@code null} when a newer listing
     *         request — a "Filter" of the panel requested while this listing
     *         ran, for one — installed its result set first (superseded,
     *         T194)
     * @throws SessionClosedException when no session is open, or when the
     *                                session was closed or replaced before
     *                                the search finished (nothing installed)
     */
    public ResultSet refreshWithout(String slot) {
        CaseSession session = requireSession();
        ListingRequest listing = refreshRequest(session);
        return computeAndInstall(session, Mode.REPLACE, "search",
                basis -> searchOn(basis, listing.queryText(), slot), null, listing.ticket(), false);
    }

    /**
     * The items of the query of the listings (the query of the newest search,
     * task T222; match-all before any) through every UI filter but the one of
     * slot {@code slot} (task T140): what {@link #refreshWithout} lists, but
     * neither installed nor published — the active result set stays, and no
     * {@code results/CHANGED} is posted. The time chart counts over it while
     * its own filter narrows the listing, as the legacy dataset searches the
     * case with the filters of every other filterer
     * ({@code IpedTimelineDataset.java:333-345}). The items, never the rows of
     * the timeline view of the table. A run that a near-live reload overtook
     * runs again on the new source, at most {@link #MAX_RUNS} times, so the
     * result is of the source the session reads when it ends
     * ({@link MultiSearchResult#getIPEDSource()}). Blocking: never on the UI
     * thread. Unlike the listings, a query that does not parse is a failure
     * here, with nothing installed: the time chart makes it a base without
     * items, as the listing of that query lists none (task T257,
     * {@code TimelineAggregator.base}).
     *
     * @throws SessionClosedException when no session is open, or when the
     *                                session was closed or replaced during the
     *                                search
     * @throws QuerySyntaxException   when the query of the listings does not
     *                                parse (task T257)
     * @throws IllegalStateException  when near-live reloads replaced the
     *                                source during each of {@link #MAX_RUNS}
     *                                runs
     */
    public MultiSearchResult searchExcluding(String slot) {
        CaseSession session = requireSession();
        String text;
        synchronized (installLock) {
            if (!isCurrentSession(session)) {
                throw new SessionClosedException("The case session was closed before the search started");
            }
            text = lastQueryText == null ? "" : lastQueryText;
        }
        for (int run = 1;; run++) {
            SourceSnapshot basis = new SourceSnapshot(session, session.getSource());
            MultiSearchResult rows;
            try {
                rows = engine.search(basis.source(), text, slot);
            } catch (RuntimeException e) {
                RuntimeException failure = failureOf(basis, e, "search without a filter");
                if (!(failure instanceof SourceReplacedException) || run >= MAX_RUNS) {
                    throw failure instanceof SourceReplacedException
                            ? new IllegalStateException("Near-live reloads replaced the case source during each of the "
                                    + MAX_RUNS + " runs of the search without a filter", failure)
                            : failure;
                }
                continue;
            }
            if (!isCurrentSession(session)) {
                throw new SessionClosedException("The case session was closed during the search without a filter");
            }
            if (session.getSource() == basis.source()) {
                return rows;
            }
            if (run >= MAX_RUNS) {
                throw new IllegalStateException("Near-live reloads replaced the case source during each of the "
                        + MAX_RUNS + " runs of the search without a filter");
            }
            LOGGER.debug("A near-live reload replaced the case source during the search without a filter, running it"
                    + " again");
        }
    }

    /**
     * The refresh of a similarity search (task T173, inventory SI-04): lists
     * the last query again, through the filter the search has just set in slot
     * {@code slot} ({@link FilterStateService#SIMILAR_IMAGES},
     * {@link FilterStateService#SIMILAR_FACES}), sorted by score, as the
     * legacy {@code SimilarImagesFilterActions} and
     * {@code SimilarFacesFilterActions} do
     * ({@code SimilarImagesFilterActions.java:131-140},
     * {@code SimilarFacesFilterActions.java:182-193}):
     * <ul>
     * <li>a session not sorted by score gets the score as its sort key,
     * descending (best first), and its keys of before (none: the engine
     * order) are kept for {@code slot}, in place of any kept before;</li>
     * <li>a session already sorted by score keeps that sort, in its
     * direction, and {@code slot} keeps what it kept, if anything;</li>
     * <li>when the slot is cleared, the kept keys are the sort keys of the
     * session again if it is still sorted by score, in either direction, and
     * a sort chosen meanwhile stays; the slot forgets them either way
     * ({@code SimilarImagesFilterActions.java:39-51},
     * {@code SimilarFacesFilterActions.java:69-82}). The caller of the clear
     * lists the results again, as the legacy {@code updateFileListing}.</li>
     * </ul>
     * One result set is installed, already sorted, with a single
     * {@code results/CHANGED}, of the query of the listings (the query of the
     * newest search, task T222). When the slot was cleared before this call
     * (the filter it refreshes is gone), the sort keys stay as they are.
     * Otherwise the score is the order of this request, also over a sort by
     * score chosen before it: a sort requested before it that ends later
     * installs nothing (task T222). A query of the listings that does not
     * parse lists nothing, as {@link #refresh()} (task T257); the score stays
     * the sort key of the next listing.
     *
     * @param session the session the search ran in
     * @param slot    the slot of the filter of the search
     * @return the installed result set, or {@code null} when a newer listing
     *         request installed its result set first (superseded, T194)
     * @throws SessionClosedException when {@code session} is no longer the
     *                                open one, or was closed or replaced
     *                                before the refresh finished (nothing
     *                                installed)
     */
    public ResultSet refreshByScore(CaseSession session, String slot) {
        String text;
        long request;
        synchronized (installLock) {
            if (!isCurrentSession(session)) {
                throw new SessionClosedException(
                        "The case session was closed before the similarity search listed its results");
            }
            FilterStateService filters = filterState;
            boolean filtered = filters == null || filters.getActiveFilters().containsKey(slot);
            SortKeys keys = sortKeys;
            request = requests.incrementAndGet();
            if (filtered) {
                if (keys == null || !keys.byScore()) {
                    keysBeforeScore.put(slot, new KeptKeys(keys));
                    sortKeys = BY_SCORE;
                }
                // the order of this search from now on (T222)
                keysRequest = request;
            }
            text = lastQueryText == null ? "" : lastQueryText;
        }
        return computeAndInstall(session, Mode.REPLACE, "search", basis -> searchOn(basis, text), null, request,
                false);
    }

    /**
     * Slot {@code slot} of the filters lost its filter (task T173): the sort
     * keys {@link #refreshByScore} kept for it are the sort keys of the session
     * again if the session is still sorted by score, in either direction, and
     * the slot forgets them. Runs on the thread that cleared the slot, before
     * the refresh its caller runs, and installs nothing: the next result set of
     * a query is arranged by the keys given back. A close of the session drops
     * the keys anyway ({@link #clear()}). The keys given back are set with a
     * ticket of their own (task T222): a sort requested before that ends later
     * installs nothing.
     */
    private void slotCleared(String slot) {
        synchronized (installLock) {
            KeptKeys kept = keysBeforeScore.remove(slot);
            SortKeys keys = sortKeys;
            if (kept != null && keys != null && keys.byScore()) {
                sortKeys = kept.keys();
                keysRequest = requests.incrementAndGet();
                LOGGER.debug("Filter {} cleared: sort keys {} given back in place of {}", slot, kept.keys(), keys);
            }
        }
    }

    /**
     * Reorders the active result set by an indexed field (or a special
     * {@link ResultSorter} key), engine-side. No-op returning the current set
     * when no search ran yet. Like a search, a sort that a near-live reload
     * overtook runs again on the new source (T163), and a sort whose rows a
     * newer listing replaced while it ran sorts the rows of that listing
     * (T194). Once installed, its field and direction are the sort keys of the
     * session, which every new result set of a query follows (T164). The sort
     * takes its ticket when it starts, and installs nothing when it ends after
     * a newer request set the sort keys (T222): a newer sort, also of the same
     * listing, the timeline view turned on, or off when it gives keys back, a
     * similarity search listed by score, or the keys given back when the
     * filter of a similarity search is cleared; the order of the newer request
     * stays, as the legacy sorts ran one at a time behind a modal window
     * ({@code ResultTableRowSorter.java:98-108}).
     *
     * @return the installed result set, or {@code null} when the session lists
     *         nothing to sort or a newer request set the sort keys first
     *         (superseded, T222)
     * @throws SessionClosedException when the session was closed or replaced
     *                                before the sort finished (nothing
     *                                installed)
     */
    public ResultSet sortBy(String field, boolean ascending) {
        Active start = active;
        if (start == null || !isCurrentSession(start.session())) {
            return null;
        }
        return computeAndInstall(start.session(), Mode.REPLACE, "sort", basis -> sortOn(basis, field, ascending),
                null, requests.incrementAndGet(), false);
    }

    /**
     * Test hook (task T222): {@code probe} is told the field of each sort of
     * the active result set ({@link #sortBy}), on the thread of the sort,
     * after the sort took its ticket and before it orders the rows, on each
     * run of the sort; the UI tests hold two sorts there and end them in the
     * order they choose. {@code null} removes it.
     *
     * @return the previous probe, or {@code null}
     */
    public Consumer<String> setSortProbe(Consumer<String> probe) {
        Consumer<String> previous = sortProbe;
        sortProbe = probe;
        return previous;
    }

    /**
     * Sorts the active result set on the source of {@code basis}. When the
     * active result set was computed on an older source (a near-live reload
     * swapped it and its refresh has not landed yet), its query runs again on
     * this source first, so the sorted rows are those of this source; a query
     * that does not parse has no row there either (task T257). The result set
     * is marked as coming from a sort ({@link ResultSet#fromSort()}, task
     * T164) and keeps the engine order of the rows it sorts.
     *
     * @return the sorted result set, or {@code null} when the session lists
     *         nothing to sort
     */
    private ResultSet sortOn(SourceSnapshot basis, String field, boolean ascending) {
        Active base = active;
        if (base == null || base.session() != basis.session()) {
            if (!isCurrentSession(basis.session())) {
                throw new SessionClosedException("The case session was closed during the sort");
            }
            return null;
        }
        ResultSet listed = base.resultSet();
        Consumer<String> probe = sortProbe;
        if (probe != null) {
            probe.accept(field);
        }
        try {
            MultiSearchResult rows;
            MultiSearchResult engineOrder;
            if (base.source() == basis.source()) {
                rows = listed.result();
                engineOrder = listed.engineOrder();
            } else {
                try {
                    rows = queryOn(basis, listed.queryText() == null ? "" : listed.queryText());
                } catch (QuerySyntaxException e) {
                    // the listed query does not parse: no row on this source either (T257)
                    rows = new MultiSearchResult();
                    rows.setIPEDSource(basis.source());
                }
                engineOrder = rows;
            }
            MultiSearchResult sorted = engine.sort(basis.source(), rows, field, ascending);
            // the rows of the listing in the order of this sort (task T168)
            long sortGeneration = generation.incrementAndGet();
            return new ResultSet(listed.queryText(), sorted, sortGeneration, field, ascending, true, engineOrder,
                    listed.listing(), sortGeneration);
        } catch (IOException e) {
            throw failureOf(basis, new IllegalStateException("Error sorting results by " + field, e), "sort");
        } catch (RuntimeException e) {
            throw failureOf(basis, e, "sort");
        }
    }

    /**
     * The refresh of a near-live reload (T063, T163): the query of the active
     * result set on the source the reload just swapped in, installed only if
     * the active result set is still the one it refreshes. It keeps that
     * result set's request ticket, so a search, listing or sort requested
     * after it wins whatever the order in which the two end; one that was
     * running when the source was swapped runs again on the new source when it
     * ends. The new rows are sorted by the sort keys of the session when the
     * refresh started (T164): a sort installed after that supersedes the
     * refresh anyway. Nothing listed yet: nothing to refresh. A query that
     * does not parse lists nothing on the new source either, with a WARN
     * (T257), so the active result set is always of the source the session
     * reads.
     */
    private void refreshAfterReload() {
        Active base;
        SortKeys keys;
        synchronized (installLock) {
            // under the lock of install: a result set computed on the old source
            // is either already active (and refreshed here) or not installed yet
            // (and its install sees the swap and runs it again)
            base = active;
            keys = sortKeys;
        }
        if (base == null || base.resultSet().queryText() == null || !isCurrentSession(base.session())) {
            return;
        }
        SourceSnapshot basis = new SourceSnapshot(base.session(), base.session().getSource());
        ResultSet next;
        QuerySyntaxException unparsable = null;
        try {
            ResultSet queried;
            try {
                queried = arranged(basis, searchOn(basis, base.resultSet().queryText()), keys);
            } catch (QuerySyntaxException e) {
                // T257: the empty result set, in the engine order, as the listings of that query
                unparsable = e;
                queried = unparsableListing(basis, e);
            }
            // the rows of the same listing, which the results views keep highlighted (task T168)
            next = queried.refreshing(base.resultSet());
        } catch (SourceReplacedException e) {
            LOGGER.debug("Near-live result refresh overtaken by another reload");
            return;
        }
        switch (install(basis, next, base.request(), Mode.REFRESH, keys)) {
            case INSTALLED:
                publishResultsChanged(next);
                if (unparsable != null) {
                    unparsableListed(unparsable, false);
                }
                break;
            case SESSION_CLOSED:
                throw new SessionClosedException("The case session was closed during the near-live refresh");
            default:
                LOGGER.debug("Near-live result refresh dropped: a newer result set or source took its place");
        }
    }

    /**
     * The active result set, or null before the first search. Also null once
     * the session it was computed on is no longer the open one: a result set
     * never outlives its case session.
     */
    public ResultSet getCurrent() {
        Active current = active;
        return current != null && isCurrentSession(current.session()) ? current.resultSet() : null;
    }

    /**
     * Clears the active result set, the query of the listings (task T222), the
     * sort keys (task T164) with the ones kept by the similarity searches
     * (task T173) and by the timeline view (task T153), and the timeline view
     * mode. Runs when the case session closes.
     */
    public void clear() {
        boolean timelineWasOn;
        synchronized (installLock) {
            active = null;
            lastQueryText = null;
            sortKeys = null;
            keysBeforeScore.clear();
            keysBeforeTimeline = null;
            timelineWasOn = timelineView;
            timelineView = false;
            // the cached highlight holds the result set, and through its
            // searcher the source, of the closed case (task T096)
            highlightCache.set(null);
            highlightQueryCache.set(null);
        }
        if (timelineWasOn) {
            timelineViewChanged();
        }
    }

    /**
     * Makes {@code next} the active result set as a new request (tests), unless
     * {@code session} is no longer the open session: see
     * {@link #install(SourceSnapshot, ResultSet, long, Mode, SortKeys)}.
     *
     * @return false when the result set was dropped
     */
    boolean install(CaseSession session, ResultSet next) {
        return install(new SourceSnapshot(session, session.getSource()), next, requests.incrementAndGet(),
                Mode.REPLACE, sortKeys) == Outcome.INSTALLED;
    }

    /**
     * {@link #install(CaseSession, ResultSet)} for the initial listing: also
     * drops {@code next} when {@code session} already lists a result set, so
     * the listing never replaces a search, filter refresh or sort that
     * installed first.
     *
     * @return false when the result set was dropped (session closed or
     *         replaced, or something already listed in it)
     */
    boolean installIfUnlisted(CaseSession session, ResultSet next) {
        return install(new SourceSnapshot(session, session.getSource()), next, requests.incrementAndGet(),
                Mode.IF_UNLISTED, sortKeys) == Outcome.INSTALLED;
    }

    /**
     * Makes {@code next}, computed on {@code basis}, the active result set,
     * unless its session is no longer the open session (a search or sort that
     * finishes after its session was closed or replaced) or a near-live reload
     * replaced its source (task T163), and as {@code mode} says about the
     * result set the session already lists. A result set of a query must have
     * been arranged by the sort keys the session still has (task T164):
     * otherwise a sort was installed meanwhile, and its rows are sorted again
     * by the new keys. A result set in a sorted order makes its field and
     * direction the sort keys of the session; one in the engine order (no
     * keys, or a result above the legacy limit) keeps them. The checks and
     * the install share the lock of {@link #clear()}, so a result set
     * installed right before the session closed is still dropped by the close.
     *
     * <p>
     * Only the newest listing request stays listed (task T194): the result set
     * of a listing request ({@link Mode#REPLACE}, not a sort) is dropped once
     * the session lists the rows of a newer listing request, and the result
     * set of a sort is dropped when the session no longer lists the rows it
     * ordered (a newer listing was installed meanwhile), so the sort runs
     * again on them. A sort installed while a listing runs is no newer
     * listing: its rows are those of the listing it ordered.
     *
     * <p>
     * A sort is also dropped when a newer request set the sort keys (task
     * T222): a newer sort, the timeline view, a similarity search by score or
     * the keys given back ({@link #keysRequest}). It does not run again: the
     * order of the newer request stays. The query of the listings is not
     * changed by an install: a search sets it when it starts (task T222).
     *
     * @param arrangedBy the sort keys {@code next} was arranged by (null: none),
     *                   ignored for a result set of a sort
     */
    private Outcome install(SourceSnapshot basis, ResultSet next, long request, Mode mode, SortKeys arrangedBy) {
        synchronized (installLock) {
            CaseSession session = basis.session();
            if (!isCurrentSession(session)) {
                return Outcome.SESSION_CLOSED;
            }
            if (session.getSource() != basis.source()) {
                return Outcome.SOURCE_REPLACED;
            }
            Active current = active;
            boolean listed = current != null && current.session() == session;
            if (mode == Mode.IF_UNLISTED && listed) {
                return Outcome.ALREADY_LISTED;
            }
            if (mode == Mode.REFRESH && (!listed || current.request() != request)) {
                return Outcome.SUPERSEDED;
            }
            if (next.fromSort()) {
                if (request < keysRequest) {
                    // a newer request set the sort keys: its order stays (task T222)
                    return Outcome.SUPERSEDED;
                }
                if (!listed || current.resultSet().listing() != next.listing()) {
                    // the rows it ordered are no longer listed (task T194)
                    return Outcome.LISTING_REPLACED;
                }
            } else if (mode == Mode.REPLACE && listed && current.listingRequest() > request) {
                // the rows of a newer listing request are listed (task T194)
                return Outcome.SUPERSEDED;
            }
            if (!next.fromSort() && !Objects.equals(sortKeys, arrangedBy)) {
                return Outcome.KEYS_CHANGED;
            }
            // a sort and a near-live refresh list the rows of the listing request of before
            long listingRequest = next.fromSort() || mode == Mode.REFRESH ? current.listingRequest() : request;
            active = new Active(next, session, basis.source(), request, listingRequest);
            if (next.sortField() != null) {
                sortKeys = new SortKeys(next.sortField(), next.sortAscending());
            }
            if (next.fromSort()) {
                // the keys of this sort, until a newer request sets them (task T222)
                keysRequest = request;
            }
            return Outcome.INSTALLED;
        }
    }

    /**
     * The highlight of the result set it was last computed for, with the facet
     * it was computed with (task T096): computed once per result set and facet,
     * as the legacy UI computed it once per search.
     */
    private final AtomicReference<CachedHighlight> highlightCache = new AtomicReference<>();

    private record CachedHighlight(ResultSet resultSet, FacetHighlight facet, ResultHighlight highlight) {
    }

    /**
     * The highlight query of the result set it was last asked for by
     * {@link #getHighlightQuery(ResultSet)}, with the facet it was built with.
     */
    private final AtomicReference<CachedQuery> highlightQueryCache = new AtomicReference<>();

    private record CachedQuery(ResultSet resultSet, FacetHighlight facet, Query query) {
    }

    /**
     * Highlight terms for the content viewers: the terms of
     * {@link #getHighlight()} (the legacy {@code App.getHighlightTerms()}), in
     * a new set the caller may change. Never throws.
     */
    public Set<String> getHighlightTerms() {
        return new HashSet<>(getHighlight().terms());
    }

    /**
     * What the content viewers highlight for the active result set (task T096,
     * inventory MD-05): the legacy {@code App.getHighlightTerms()} and
     * {@code App.getQuery()}, which {@code UICaseSearchFilterListener.saveHighlightTerms}
     * sets at the end of every search ({@code UICaseSearchFilterListener.java:75-89}):
     * <ul>
     * <li>the terms are the leaf terms of the query of the result set
     * ({@link QueryBuilder#getQueryStrings(String)}) plus the selected values
     * of a facet of literal values filtered in the metadata panel
     * ({@link FacetHighlight}: regex matches, named entities, YARA matched
     * strings; at most {@value FacetHighlight#MAX_TERMS_TO_HIGHLIGHT});</li>
     * <li>the query is the query of the searcher of the result set, in an OR
     * with the query of the facet values when they add terms.</li>
     * </ul>
     * The facet is the one the filters hold now
     * ({@link FilterStateService#facetHighlight()}): filtering by a facet and
     * clearing it refresh the result set, and a new search keeps the facet
     * filter, as the legacy panel kept its selection across searches.
     *
     * <p>
     * A result set without a searcher has no query and gives no term of its
     * query text: the empty result set of a query that does not parse (task
     * T257), which the legacy never highlights (its listing fails before
     * {@code saveHighlightTerms}) and whose text the engine parser would only
     * fail to read, printing each failure on the console
     * ({@code QueryBuilder.getQueryStrings}; review of wave 6 lane D).
     *
     * @return the highlight, or {@link ResultHighlight#NONE} when there is no
     *         result set or no open session, or the highlight cannot be
     *         derived; never throws
     */
    public ResultHighlight getHighlight() {
        ResultSet current = getCurrent();
        if (current == null) {
            // also drops a highlight that a call racing the close cached
            highlightCache.set(null);
            return ResultHighlight.NONE;
        }
        FilterStateService filters = filterState;
        FacetHighlight facet = filters == null ? null : filters.facetHighlight();
        CachedHighlight cached = highlightCache.get();
        if (cached != null && cached.resultSet() == current && cached.facet() == facet) {
            return cached.highlight();
        }
        ResultHighlight highlight;
        try {
            highlight = highlightOf(current, facet, activeSource());
        } catch (RuntimeException e) {
            LOGGER.debug("Could not derive the highlight of query '{}'", current.queryText(), e);
            return ResultHighlight.NONE;
        }
        highlightCache.set(new CachedHighlight(current, facet, highlight));
        return highlight;
    }

    /**
     * The highlight query of {@code resultSet}: the query of
     * {@link #getHighlight()} for the result set a view renders, which may
     * already have been replaced by a newer one. The results table marks the
     * hits in the names with it (task T110), as the legacy table marked them
     * with {@code App.getQuery()} ({@code ResultTableModel.java:341-342},
     * {@code TextHighlighter.java:41}), the query that
     * {@code UICaseSearchFilterListener.saveHighlightTerms} also gives the
     * viewers: the query of the search in an OR with the query of the values
     * of a facet of literal values (task T096).
     *
     * <p>
     * Unlike {@link #getHighlight()}, it does not enumerate the terms of the
     * query in the index, so the UI thread may call it: the query is built
     * once per result set and facet, and the search job builds it before it
     * publishes the result set ({@code results/CHANGED}), so the table paints
     * without parsing the facet values.
     *
     * <p>
     * Only the active result set of the open session is cached, with a query
     * built on the source it was computed on. A result set that a newer one
     * or a case switch replaced, also between its install and its
     * publication, gets its query built on the source the session reads, and
     * the cache never keeps it, its searcher or its source reachable.
     *
     * @param resultSet the result set the view renders, or {@code null}
     * @return the query, or {@code null} without result set or open session,
     *         for a result set without a query, or when the query cannot be
     *         built; never throws
     */
    public Query getHighlightQuery(ResultSet resultSet) {
        CaseSession session = sessionManager == null ? null : sessionManager.getSession();
        if (resultSet == null || session == null) {
            return null;
        }
        FilterStateService filters = filterState;
        FacetHighlight facet = filters == null ? null : filters.facetHighlight();
        CachedHighlight highlight = highlightCache.get();
        if (highlight != null && highlight.resultSet() == resultSet && highlight.facet() == facet) {
            return highlight.highlight().query();
        }
        CachedQuery cached = highlightQueryCache.get();
        if (cached != null && cached.resultSet() == resultSet && cached.facet() == facet) {
            return cached.query();
        }
        Active current = active;
        boolean activeOne = current != null && current.resultSet() == resultSet && current.session() == session;
        Query query;
        try {
            query = highlightQuery(resultSet, facet, activeOne ? current.source() : session.getSource());
        } catch (RuntimeException e) {
            LOGGER.debug("Could not build the highlight query of '{}'", resultSet.queryText(), e);
            return null;
        }
        if (activeOne) {
            // under the lock of clear(): a close that lands after the check
            // above must not find the result set of its session cached
            synchronized (installLock) {
                Active now = active;
                if (now == current && isCurrentSession(now.session())) {
                    highlightQueryCache.set(new CachedQuery(resultSet, facet, query));
                }
            }
        }
        return query;
    }

    /** The result set whose highlight query is cached, or {@code null} (tests). */
    ResultSet cachedHighlightQueryResultSet() {
        CachedQuery cached = highlightQueryCache.get();
        return cached == null ? null : cached.resultSet();
    }

    /**
     * The highlight of {@code resultSet} and {@code facet} on {@code source}
     * ({@code UICaseSearchFilterListener.saveHighlightTerms}).
     */
    private static ResultHighlight highlightOf(ResultSet resultSet, FacetHighlight facet, IPEDMultiSource source) {
        Set<String> terms = new HashSet<>();
        String text = resultSet.queryText();
        // no searcher, no query to take terms from: the empty result set of a query that does not
        // parse (T257), whose text the engine parser would only fail to read, printing the failures
        if (text != null && !text.isBlank() && resultSet.result().getIpedSearcher() != null) {
            terms.addAll(new QueryBuilder(source).getQueryStrings(text));
        }
        if (facet != null) {
            terms.addAll(facet.terms());
        }
        return new ResultHighlight(terms, highlightQuery(resultSet, facet, source));
    }

    /**
     * The highlight query of {@code resultSet} and {@code facet} on
     * {@code source} ({@code UICaseSearchFilterListener.saveHighlightTerms}):
     * the query of the searcher of the result set, in an OR with the query of
     * the facet values when they add terms.
     */
    private static Query highlightQuery(ResultSet resultSet, FacetHighlight facet, IPEDMultiSource source) {
        IPEDSearcher searcher = resultSet.result().getIpedSearcher();
        Query query = searcher == null ? null : searcher.getQuery();
        if (facet != null && !facet.isEmpty()) {
            BooleanQuery.Builder builder = new BooleanQuery.Builder();
            builder.add(facet.query(source), Occur.SHOULD);
            if (query != null) {
                builder.add(query, Occur.SHOULD);
            }
            query = builder.build();
        }
        return query;
    }

    private MultiSearchResult doSearch(IPEDMultiSource source, String queryText) {
        return doSearch(source, queryText, null, null);
    }

    /**
     * The engine result of {@code queryText} through the UI filters, without
     * the filter of slot {@code excludedSlot} (task T175; null leaves out
     * nothing), with the rows of the timeline view expanded by
     * {@code timelineView} at its place in the result-set pipeline (task
     * T224; null expands nothing).
     *
     * @throws QuerySyntaxException when {@code queryText} does not parse (the
     *                              message of the parser; task T257)
     */
    private MultiSearchResult doSearch(IPEDMultiSource source, String queryText, String excludedSlot,
            UnaryOperator<MultiSearchResult> timelineView) {
        String text = queryText == null ? "" : queryText;
        long start = System.currentTimeMillis();
        FilterStateService filters = excludedSlot == null || filterState == null ? filterState
                : filterState.without(excludedSlot);
        try {
            IPEDSearcher searcher;
            if (filters != null && filters.hasQueryFilters()) {
                // legacy CaseSearcherFilter path: parse the text and AND the
                // active UI query filters into it
                Query base = new QueryBuilder(source).getQuery(text);
                searcher = new IPEDSearcher(source, filters.composeQuery(base));
            } else {
                // verbatim text path (T015 learning: ""/"*" parse differently)
                searcher = new IPEDSearcher(source, text);
            }
            SearchCancel cancel = RUNNING_SEARCH.get();
            if (cancel != null) {
                // a search of the search bar the user can stop (T151)
                cancel.running(searcher);
            }
            MultiSearchResult result = searcher.multiSearch();
            result.setIpedSearcher(searcher);
            result.setIPEDSource(source);
            if (filters != null && (filters.hasResultSetFilters() || timelineView != null)) {
                result = filters.postProcess(source, result, timelineView);
                result.setIpedSearcher(searcher);
                result.setIPEDSource(source);
            } else if (timelineView != null) {
                // no filter composition (the plain search path of US1): the view alone
                result = timelineView.apply(result);
                result.setIpedSearcher(searcher);
                result.setIPEDSource(source);
            }
            LOGGER.info("Search took {}ms, {} hits", System.currentTimeMillis() - start, result.getLength());
            return result;
        } catch (ParseException | QueryNodeException e) {
            // QueryBuilder throws checked exceptions for syntax errors
            throw new QuerySyntaxException(text, e.getMessage(), e);
        } catch (RuntimeException e) {
            // IPEDSearcher wraps query syntax errors in RuntimeException
            Throwable cause = e.getCause();
            if (cause instanceof ParseException || cause instanceof QueryNodeException) {
                throw new QuerySyntaxException(text, cause.getMessage(), cause);
            }
            throw e;
        } catch (IOException e) {
            throw new IllegalStateException("Search failed: " + e.getMessage(), e);
        }
    }

    private IPEDMultiSource activeSource() {
        return requireSession().getSource();
    }

    private CaseSession requireSession() {
        CaseSession session = sessionManager != null ? sessionManager.getSession() : null;
        if (session == null) {
            throw new SessionClosedException("No case session is open");
        }
        return session;
    }

    private boolean isCurrentSession(CaseSession session) {
        return session != null && sessionManager != null && sessionManager.getSession() == session;
    }

    /**
     * A failure of an operation that read {@code basis}. When its session was
     * closed or replaced meanwhile, the failure is most likely the close
     * itself (a closed index reader) and the operation is moot: a
     * {@link SessionClosedException}. When a near-live reload replaced only
     * the source (closed one reload later), a {@link SourceReplacedException}:
     * the operation runs again on the new source. Otherwise the failure is
     * returned as is.
     */
    private RuntimeException failureOf(SourceSnapshot basis, RuntimeException failure, String operation) {
        if (failure instanceof SessionClosedException || failure instanceof SourceReplacedException) {
            return failure;
        }
        if (!isCurrentSession(basis.session())) {
            return new SessionClosedException("The case session was closed during the " + operation, failure);
        }
        if (basis.session().getSource() != basis.source()) {
            return new SourceReplacedException(failure);
        }
        return failure;
    }

    private static List<ItemId> page(MultiSearchResult result, int offset, int limit) {
        int from = Math.max(0, offset);
        long to = Math.min(result.getLength(), (long) from + Math.max(0, limit));
        List<ItemId> page = new ArrayList<>((int) (to - from));
        for (int i = from; i < to; i++) {
            IItemId item = result.getItem(i);
            page.add(new ItemId(item.getSourceId(), item.getId()));
        }
        return page;
    }

    private void publishResultsChanged(ResultSet resultSet) {
        // the results table marks the names with the highlight query on the
        // UI thread: build it here, in the job that computed the result set
        // (the query of the values of a facet parses each value)
        getHighlightQuery(resultSet);
        IUiEventPublisher publisher = eventPublisher;
        if (publisher != null) {
            publisher.post(UiEventTopics.RESULTS_CHANGED, resultSet.generation());
        }
    }

    /** The index behind the result sets: the engine search and {@link ResultSorter}. */
    private final class IndexEngine implements ResultEngine {

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            return doSearch(source, queryText);
        }

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText, String excludedSlot) {
            return doSearch(source, queryText, excludedSlot, null);
        }

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText, String excludedSlot,
                UnaryOperator<MultiSearchResult> timelineView) {
            return doSearch(source, queryText, excludedSlot, timelineView);
        }

        @Override
        public MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult result, String field,
                boolean ascending) throws IOException {
            MultiSearchResult sorted = ResultSorter.sort(source, result, field, ascending);
            sorted.setIPEDSource(source);
            // a sort keeps the query that marks the hits (T110: results table, viewers)
            sorted.setIpedSearcher(result.getIpedSearcher());
            return sorted;
        }
    }
}
