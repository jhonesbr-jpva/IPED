package iped.rcp.core.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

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
import iped.rcp.api.ISearchService;
import iped.rcp.api.ItemId;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.IUiEventPublisher;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SessionReloadListener;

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
 */
@Component(service = { ISearchService.class, SearchService.class })
public class SearchService implements ISearchService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchService.class);

    private final AtomicLong generation = new AtomicLong();

    /** Guards {@link #active} and {@link #lastQueryText} against a concurrent session close. */
    private final Object installLock = new Object();
    private volatile Active active;
    private volatile String lastQueryText;

    /** The active result set and the session it was computed on. */
    private record Active(ResultSet resultSet, CaseSession session) {
    }

    /**
     * Timeline table view (legacy {@code TimelineListener}): when on, the
     * active result set is expanded to one row per timestamp/event of each item
     * ({@link TimelineResults#expandTimestamps}). It is a view mode of the
     * active result only, so it is applied in {@link #runSearch} (not in the
     * {@link ISearchService} count/search API used by third parties).
     */
    private volatile boolean timelineView;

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

    /**
     * Near-live integration (T063, FR-029): when the commit monitor swaps the
     * session source, re-run the last query so the active result set reflects
     * the new consolidation and {@code results/CHANGED} reaches the parts.
     * Runs on the monitor thread (never the UI thread). Before the first
     * search there is nothing to refresh — parts resolve the source
     * dynamically on the first run anyway.
     */
    private final SessionReloadListener reloadListener = new SessionReloadListener() {
        @Override
        public void afterReload() {
            if (lastQueryText != null) {
                try {
                    refresh();
                } catch (SessionClosedException e) {
                    // the session closed while the refresh ran: nothing to refresh
                    LOGGER.debug("Near-live result refresh skipped: {}", e.getMessage());
                } catch (RuntimeException e) {
                    LOGGER.error("Near-live result refresh failed", e);
                }
            }
        }
    };

    /** DS constructor. */
    public SearchService() {
    }

    /** Headless harness constructor (no OSGi injection). */
    public SearchService(ICaseSessionManager sessionManager) {
        this.sessionManager = sessionManager;
        activate();
    }

    /** Headless harness constructor with filter composition (T025). */
    public SearchService(ICaseSessionManager sessionManager, FilterStateService filterState) {
        this.sessionManager = sessionManager;
        this.filterState = filterState;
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
    }

    @Override
    public long count(String query) {
        return doSearch(activeSource(), query).getLength();
    }

    @Override
    public List<ItemId> search(String query, int offset, int limit) {
        MultiSearchResult result = doSearch(activeSource(), query);
        return page(result, offset, limit);
    }

    /**
     * Runs the query and makes the outcome the active result set, publishing
     * {@code results/CHANGED}.
     *
     * @throws SessionClosedException when no session is open, or when the
     *                                session was closed or replaced before
     *                                the search finished (nothing installed)
     */
    public ResultSet runSearch(String queryText) {
        CaseSession session = requireSession();
        ResultSet next = searchOn(session, queryText);
        if (!install(session, next)) {
            throw new SessionClosedException("The case session was closed during the search");
        }
        publishResultsChanged(next);
        return next;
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
        ResultSet next = searchOn(session, "");
        if (!installIfUnlisted(session, next)) {
            if (!isCurrentSession(session)) {
                throw new SessionClosedException("The case session was closed during the initial listing");
            }
            LOGGER.debug("Initial listing dropped: the session already lists a result set");
            return null;
        }
        publishResultsChanged(next);
        return next;
    }

    /**
     * Runs {@code queryText} on {@code session} (timeline view applied, if
     * on) without installing the outcome. A failure caused by the session
     * being closed or replaced meanwhile becomes a
     * {@link SessionClosedException}.
     */
    private ResultSet searchOn(CaseSession session, String queryText) {
        String text = queryText == null ? "" : queryText;
        MultiSearchResult result;
        try {
            result = doSearch(session.getSource(), text);
            if (timelineView) {
                result = expandTimeline(session, result);
            }
        } catch (RuntimeException e) {
            throw closedDuring(session, e, "search");
        }
        return new ResultSet(text, result, generation.incrementAndGet(), null, true);
    }

    /** Whether the timeline table view is active. */
    public boolean isTimelineView() {
        return timelineView;
    }

    /**
     * Toggles the timeline table view and re-runs the active query so the
     * result set is (un)expanded. No-op when the flag does not change.
     */
    public ResultSet setTimelineView(boolean enabled) {
        if (timelineView == enabled) {
            return getCurrent();
        }
        timelineView = enabled;
        return refresh();
    }

    /**
     * Expands each item of the result into one row per timestamp/event
     * (legacy {@code TimelineResults}). Cases without indexed time events have
     * no expansion data — fall back to the original result (logged) instead of
     * failing the listing.
     */
    private MultiSearchResult expandTimeline(CaseSession session, MultiSearchResult result) {
        try {
            IPEDMultiSource source = session.getSource();
            MultiSearchResult expanded = new TimelineResults(source).expandTimestamps(result);
            expanded.setIPEDSource(source);
            return expanded;
        } catch (Exception e) {
            if (!isCurrentSession(session)) {
                throw new SessionClosedException("The case session was closed during the search", e);
            }
            LOGGER.error("Could not expand the timeline table view; showing the plain result", e);
            return result;
        }
    }

    /**
     * Re-runs the last executed query with the current filter composition
     * (legacy {@code updateFileListing()} discipline — parts call this after
     * mutating {@link FilterStateService} slots). Match-all when no search
     * ran yet.
     */
    public ResultSet refresh() {
        String text = lastQueryText;
        return runSearch(text == null ? "" : text);
    }

    /**
     * Reorders the active result set by an indexed field (or a special
     * {@link ResultSorter} key), engine-side. No-op returning the current set
     * when no search ran yet.
     *
     * @throws SessionClosedException when the session was closed or replaced
     *                                before the sort finished (nothing
     *                                installed)
     */
    public ResultSet sortBy(String field, boolean ascending) {
        Active base = active;
        if (base == null || !isCurrentSession(base.session())) {
            return null;
        }
        CaseSession session = base.session();
        MultiSearchResult sorted;
        try {
            IPEDMultiSource source = session.getSource();
            sorted = ResultSorter.sort(source, base.resultSet().result(), field, ascending);
            sorted.setIPEDSource(source);
        } catch (IOException e) {
            throw closedDuring(session, new IllegalStateException("Error sorting results by " + field, e), "sort");
        } catch (RuntimeException e) {
            throw closedDuring(session, e, "sort");
        }
        ResultSet next = new ResultSet(base.resultSet().queryText(), sorted, generation.incrementAndGet(), field,
                ascending);
        if (!install(session, next)) {
            throw new SessionClosedException("The case session was closed during the sort");
        }
        publishResultsChanged(next);
        return next;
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
     * Clears the active result set, the last query and the timeline view mode.
     * Runs when the case session closes.
     */
    public void clear() {
        synchronized (installLock) {
            active = null;
            lastQueryText = null;
            timelineView = false;
        }
    }

    /**
     * Makes {@code next} the active result set, unless {@code session} is no
     * longer the open session: a search or sort that finishes after its
     * session was closed or replaced must not install its result set. The
     * check and the install share the lock of {@link #clear()}, so a result
     * set installed right before the session closed is still dropped by the
     * close.
     *
     * @return false when the result set was dropped
     */
    boolean install(CaseSession session, ResultSet next) {
        synchronized (installLock) {
            if (!isCurrentSession(session)) {
                return false;
            }
            active = new Active(next, session);
            lastQueryText = next.queryText();
            return true;
        }
    }

    /**
     * {@link #install} for the initial listing: also drops {@code next} when
     * {@code session} already lists a result set, so the listing never
     * replaces a search, filter refresh or sort that installed first.
     *
     * @return false when the result set was dropped (session closed or
     *         replaced, or something already listed in it)
     */
    boolean installIfUnlisted(CaseSession session, ResultSet next) {
        synchronized (installLock) {
            Active current = active;
            if (current != null && current.session() == session) {
                return false;
            }
            return install(session, next);
        }
    }

    /**
     * Highlight terms (leaf terms of the current query) for the content viewers
     * — the legacy {@code App.getHighlightTerms()}, derived from the query via
     * {@link QueryBuilder#getQueryStrings(String)}. Empty when there is no
     * query, no open session, or the query cannot be parsed. Never throws.
     */
    public Set<String> getHighlightTerms() {
        String text = lastQueryText;
        if (text == null || text.isBlank()) {
            return Collections.emptySet();
        }
        try {
            return new QueryBuilder(activeSource()).getQueryStrings(text);
        } catch (Exception e) {
            LOGGER.debug("Could not derive highlight terms from query '{}'", text, e);
            return Collections.emptySet();
        }
    }

    private MultiSearchResult doSearch(IPEDMultiSource source, String queryText) {
        String text = queryText == null ? "" : queryText;
        long start = System.currentTimeMillis();
        FilterStateService filters = filterState;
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
            MultiSearchResult result = searcher.multiSearch();
            result.setIpedSearcher(searcher);
            result.setIPEDSource(source);
            if (filters != null && filters.hasResultSetFilters()) {
                result = filters.postProcess(source, result);
                result.setIpedSearcher(searcher);
                result.setIPEDSource(source);
            }
            LOGGER.info("Search took {}ms, {} hits", System.currentTimeMillis() - start, result.getLength());
            return result;
        } catch (ParseException | QueryNodeException e) {
            // QueryBuilder throws checked exceptions for syntax errors
            throw new IllegalArgumentException(e.getMessage(), e);
        } catch (RuntimeException e) {
            // IPEDSearcher wraps query syntax errors in RuntimeException
            Throwable cause = e.getCause();
            if (cause instanceof ParseException || cause instanceof QueryNodeException) {
                throw new IllegalArgumentException(cause.getMessage(), cause);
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
     * A failure of an operation that ran on {@code session}: when that session
     * was closed or replaced meanwhile, the failure is most likely the close
     * itself (a closed index reader) and the operation is moot, so it becomes
     * a {@link SessionClosedException}. Otherwise the failure is returned as
     * is.
     */
    private RuntimeException closedDuring(CaseSession session, RuntimeException failure, String operation) {
        if (failure instanceof SessionClosedException || isCurrentSession(session)) {
            return failure;
        }
        return new SessionClosedException("The case session was closed during the " + operation, failure);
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
        IUiEventPublisher publisher = eventPublisher;
        if (publisher != null) {
            publisher.post(UiEventTopics.RESULTS_CHANGED, resultSet.generation());
        }
    }
}
