package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.IUiEventPublisher;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.FacetRecount;
import iped.rcp.core.metadata.FacetRecount.Request;
import iped.rcp.core.metadata.FacetRecount.Trigger;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.FakeSessionManager;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T194 (inventory BU-03 and MD-07; found in task T175): the listings of
 * the RCP run in Jobs, without the modal progress window of the legacy UI
 * (DV-67), so two listings requested one after the other run at once, and
 * the one that ended last stayed in the table even when it was requested
 * first: a "Filter" of the facet panel requested while the listing of a
 * recount ran could end first, and the table was left without the filter
 * while its slot was set; the same for a search and a filter requested one
 * after the other.
 *
 * <p>
 * Now every listing request — a search, a filter refresh, a listing without a
 * slot ({@link SearchService#refreshWithout}, the recount of the facet panel),
 * a similarity refresh ({@link SearchService#refreshByScore}), the initial
 * listing — takes a ticket when it starts, and only the newest one installs
 * its result set: an older one that ends later returns {@code null}
 * (superseded), publishes nothing and leaves the query of the later refreshes
 * alone, like the refresh of a near-live reload that a newer request
 * supersedes (task T163). The sorts keep the rules of tasks T163 and T164: a
 * sort installed while a listing runs is no newer listing (the listing then
 * arrives sorted by its keys), and a sort whose rows a newer listing replaced
 * while it ran sorts the rows of that listing. The recount of the facet panel
 * whose listing a "Filter" superseded counts nothing ({@link FacetRecount#rows}
 * throws {@link CancellationException}).
 *
 * <p>
 * Task T222 (inventory BU-03, TB-01; findings (a) and (b) of task T194): the
 * refreshes (a filter, a recount, a similarity search, the timeline view) ran
 * the query of the last listing installed, not the one of a search still
 * running, so a filter requested during a search listed the query of before
 * with the new filter; and of two sorts of the same listing, or of a sort and
 * a newer request that set the sort keys (the timeline view, a similarity
 * search by score, the keys given back), the one that ended last stayed. Now
 * a search sets the query of the listings when it starts, which every refresh
 * requested after it runs, also when the search is canceled or fails, as the
 * legacy {@code AppListener.searchText}; and a sort that ends after a newer
 * request set the sort keys installs nothing, so the order of the newer
 * request stays.
 *
 * <p>
 * Deterministic: the engine is a double whose runs a test holds at gates, as
 * the latches of {@code SearchServiceNearLiveTest}; each request runs on a
 * thread of its own and reaches the engine before the next one starts, so
 * the order of the tickets is the order of the requests.
 */
class SearchServiceConcurrentListingsTest {

    private static final Path CASE = Path.of("case-concurrent-listings");
    private static final long WAIT_SECONDS = 30;

    /** The query of the listing each test starts from. */
    private static final String BASE = "BASE";

    /** The facet filter of the recounts (the double ignores the filters). */
    private static final IResultSetFilter FACET_FILTER = result -> result;

    private FakeSessionManager sessions;
    private GatedEngine engine;
    private SearchService search;
    private CaseSession session;
    private ExecutorService threads;

    /** The index a session opened by {@link #reopenOverAnIndex()} reads, or null. */
    private Directory directory;
    private DirectoryReader reader;

    /** Generations published with {@code results/CHANGED}, in order. */
    private final List<Long> published = new CopyOnWriteArrayList<>();

    /** Records the generations of {@code results/CHANGED} in {@link #published}. */
    private final IUiEventPublisher publisher = (topic, data) -> {
        if (UiEventTopics.RESULTS_CHANGED.equals(topic)) {
            published.add((Long) data);
        }
    };

    /** One run of the engine double, numbered in start order. */
    record Run(int number, String operation, String text, String excludedSlot, MultiSearchResult input,
            MultiSearchResult output) {
    }

    /** A run of the engine held at its end until the test lets it go. */
    static final class Gate {

        final int number;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        Gate(int number) {
            this.number = number;
        }

        /** The run arrived: waits until it is let go. */
        void pass() {
            reached.countDown();
            await(release);
        }

        /** Waits until the run is held. */
        void awaitReached() {
            await(reached);
        }

        void letGo() {
            release.countDown();
        }
    }

    /**
     * Engine double: a search returns two new items (none while
     * {@link #noRows} is on), a sort a copy of its rows; each run is recorded
     * with its number, and a run with a gate waits at it before it returns. A
     * search of a query in {@link #failing} fails as a syntax error does, after
     * its gate.
     */
    static final class GatedEngine implements SearchService.ResultEngine {

        final List<Run> runs = new CopyOnWriteArrayList<>();
        private final Map<Integer, Gate> gates = new ConcurrentHashMap<>();
        private final AtomicInteger numbers = new AtomicInteger();
        private final AtomicInteger nextId = new AtomicInteger();

        /** The queries whose search fails as a syntax error ({@link QuerySyntaxException}, tasks T222 and T257). */
        final Set<String> failing = ConcurrentHashMap.newKeySet();

        /**
         * The searches list no row: the timeline view then expands nothing
         * over the index of {@link SearchServiceConcurrentListingsTest#reopenOverAnIndex()}.
         */
        volatile boolean noRows;

        /**
         * Holds the next run of the engine, a search or a sort. Called while
         * no run is starting: the held ones were counted already.
         */
        Gate holdNextRun() {
            Gate gate = new Gate(numbers.get() + 1);
            gates.put(gate.number, gate);
            return gate;
        }

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            return search(source, queryText, null);
        }

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText, String excludedSlot) {
            int number = numbers.incrementAndGet();
            IItemId[] ids = noRows ? new IItemId[0]
                    : new IItemId[] { new ItemId(0, nextId.getAndIncrement()), new ItemId(0, nextId.getAndIncrement()) };
            MultiSearchResult rows = new MultiSearchResult(ids, new float[ids.length]);
            runs.add(new Run(number, "search", queryText, excludedSlot, null, rows));
            pass(number);
            if (failing.contains(queryText)) {
                throw new QuerySyntaxException(queryText, "syntax error in " + queryText, null);
            }
            return rows;
        }

        @Override
        public MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult rows, String field,
                boolean ascending) {
            int number = numbers.incrementAndGet();
            MultiSearchResult sorted = rows.clone();
            runs.add(new Run(number, "sort", field + (ascending ? " asc" : " desc"), null, rows, sorted));
            pass(number);
            return sorted;
        }

        private void pass(int number) {
            Gate gate = gates.remove(number);
            if (gate != null) {
                gate.pass();
            }
        }

        /** The run that returned {@code output}. */
        Run runOf(MultiSearchResult output) {
            return runs.stream().filter(run -> run.output() == output).findFirst()
                    .orElseThrow(() -> new AssertionError("no run returned " + output));
        }

        /** The run of number {@code number}. */
        Run run(int number) {
            return runs.stream().filter(run -> run.number() == number).findFirst()
                    .orElseThrow(() -> new AssertionError("no run " + number));
        }

        /** The last run. */
        Run lastRun() {
            return runs.get(runs.size() - 1);
        }

        /** The runs as {@code "<operation> <text>"}, in start order. */
        List<String> described() {
            return runs.stream().map(run -> run.operation() + " " + run.text()).toList();
        }
    }

    /** A listing request, as the parts run it. */
    enum Listing {

        /** a search of the search bar ({@code SearchBarPart}) */
        SEARCH,

        /** a filter refresh ({@code SearchJobs.refresh}) */
        FILTER,

        /** the listing of a recount of the facet panel, without its slot ({@code FacetRecount}) */
        RECOUNT,

        /** the refresh of a similarity search, by score ({@code SimilarityActions}) */
        SIMILARITY;

        /** Runs the request; a search runs the query {@code text}, the others the query of the listings. */
        ResultSet request(SearchService search, CaseSession session, String text) {
            return switch (this) {
                case SEARCH -> search.runSearch(text);
                case FILTER -> search.refresh();
                case RECOUNT -> search.refreshWithout(FilterStateService.METADATA);
                case SIMILARITY -> search.refreshByScore(session, FilterStateService.SIMILAR_IMAGES);
            };
        }

        /**
         * The query the request runs: a search its own, the others the query
         * of the listings, the one of the newest search requested before them
         * (task T222), {@code listingQuery}.
         */
        String queryOf(String text, String listingQuery) {
            return this == SEARCH ? text : listingQuery;
        }

        /** The slot of the filters the request leaves out. */
        String excludedSlot() {
            return this == RECOUNT ? FilterStateService.METADATA : null;
        }
    }

    /** Every pair of listing requests: the older one first. */
    static Stream<Arguments> pairs() {
        List<Arguments> pairs = new ArrayList<>();
        for (Listing older : Listing.values()) {
            for (Listing newer : Listing.values()) {
                pairs.add(Arguments.of(older, newer));
            }
        }
        return pairs.stream();
    }

    /** A refresh requested during a search (task T222), as the parts run it. */
    enum Refresh {

        /** a filter refresh ({@code SearchJobs.refresh}) */
        FILTER,

        /** the listing of a recount of the facet panel ({@code FacetRecount}) */
        RECOUNT,

        /** the refresh of a similarity search ({@code SimilarityActions}) */
        SIMILARITY,

        /** the timeline view turned on ({@code SearchJobs.setTimelineView}) */
        TIMELINE;

        ResultSet request(SearchService search, CaseSession session) {
            return switch (this) {
                case FILTER -> search.refresh();
                case RECOUNT -> search.refreshWithout(FilterStateService.METADATA);
                case SIMILARITY -> search.refreshByScore(session, FilterStateService.SIMILAR_IMAGES);
                case TIMELINE -> search.setTimelineView(true);
            };
        }
    }

    /** Every refresh with both orders of end: the search ends last, or first. */
    static Stream<Arguments> refreshesAndEndOrders() {
        List<Arguments> cases = new ArrayList<>();
        for (Refresh refresh : Refresh.values()) {
            cases.add(Arguments.of(refresh, true));
            cases.add(Arguments.of(refresh, false));
        }
        return cases.stream();
    }

    /** A request that sets the sort keys of the session with a listing of its own (task T222). */
    enum KeysRequest {

        /** the timeline view turned on: the time stamp, oldest first */
        TIMELINE_ON(BasicProps.TIMESTAMP, true),

        /** a similarity search: the score, best first */
        SIMILARITY(ResultSorter.FIELD_SCORE, false);

        final String field;
        final boolean ascending;

        KeysRequest(String field, boolean ascending) {
            this.field = field;
            this.ascending = ascending;
        }

        ResultSet request(SearchService search, CaseSession session) {
            return switch (this) {
                case TIMELINE_ON -> search.setTimelineView(true);
                case SIMILARITY -> search.refreshByScore(session, FilterStateService.SIMILAR_IMAGES);
            };
        }
    }

    /** Every request that sets the keys with both orders of end: the sort ends after its listing, or before. */
    static Stream<Arguments> keysRequestsAndEndOrders() {
        List<Arguments> cases = new ArrayList<>();
        for (KeysRequest request : KeysRequest.values()) {
            cases.add(Arguments.of(request, true));
            cases.add(Arguments.of(request, false));
        }
        return cases.stream();
    }

    @BeforeEach
    void openListedSession() {
        sessions = new FakeSessionManager();
        engine = new GatedEngine();
        search = new SearchService(sessions, engine, SearchService.MAX_RESORTED_ROWS, publisher);
        session = sessions.openSession(CASE, FakeSessionManager.emptySource());
        search.runSearch(BASE);
        threads = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopThreads() throws IOException {
        // a failed test may leave runs held
        engine.gates.values().forEach(Gate::letGo);
        threads.shutdownNow();
        sessions.close();
        if (reader != null) {
            reader.close();
            directory.close();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("latch not released in " + WAIT_SECONDS + " s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted", e);
        }
    }

    private static <T> T get(Future<T> request) throws Exception {
        return request.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    /** Starts {@code listing} on a thread of its own and waits until its engine run is held. */
    private Held start(Listing listing, String text) {
        Gate gate = engine.holdNextRun();
        Future<ResultSet> request = threads.submit(() -> listing.request(search, session, text));
        gate.awaitReached();
        return new Held(listing, text, gate, request);
    }

    /** Starts a sort of the active result set on a thread of its own and waits until its engine run is held. */
    private HeldSort startSort(String field, boolean ascending) {
        Gate gate = engine.holdNextRun();
        Future<ResultSet> request = threads.submit(() -> search.sortBy(field, ascending));
        gate.awaitReached();
        assertEquals("sort", engine.run(gate.number).operation());
        return new HeldSort(gate, request);
    }

    /** A listing request held in the engine. */
    private record Held(Listing listing, String text, Gate gate, Future<ResultSet> request) {

        /** Lets the run go and returns what the request returned. */
        ResultSet end() throws Exception {
            gate.letGo();
            return get(request);
        }

        /**
         * Checks that the run held is the query of this request, with
         * {@code listingQuery} the query of the listings when it started.
         */
        void assertRun(GatedEngine engine, String listingQuery) {
            Run run = engine.run(gate.number);
            assertEquals("search", run.operation());
            assertEquals(listing.queryOf(text, listingQuery), run.text(), "query of the " + listing);
            assertEquals(listing.excludedSlot(), run.excludedSlot(), "slot left out by the " + listing);
        }
    }

    /** A sort held in the engine. */
    private record HeldSort(Gate gate, Future<ResultSet> request) {

        /** Lets the run go and returns what the sort returned. */
        ResultSet end() throws Exception {
            gate.letGo();
            return get(request);
        }
    }

    /**
     * The defect: the older listing ends last. The newer one stays listed, the
     * older one returns null and publishes nothing, and the next refresh runs
     * the query of the newer one. A refresh requested after a search runs the
     * query of the search, which the search set when it started (task T222):
     * the table lists the query of the search with the refresh, also when the
     * search ends last.
     */
    @ParameterizedTest(name = "{0} requested first, {1} next, the first ends last")
    @MethodSource("pairs")
    void theOlderListingEndingLastLeavesTheNewerOneListed(Listing first, Listing second) throws Exception {
        Held older = start(first, "OLDER");
        Held newer = start(second, "NEWER");
        published.clear();

        ResultSet listed = newer.end();
        assertNotNull(listed, "the newer " + second + " must be listed");
        assertSame(listed, search.getCurrent());

        assertNull(older.end(), "the older " + first + ", ended last, must be superseded");
        assertSame(listed, search.getCurrent(), "the older " + first + " replaced the newer " + second);
        assertEquals(List.of(listed.generation()), published, "results/CHANGED of the superseded listing");
        older.assertRun(engine, BASE);
        String listingQuery = first.queryOf("OLDER", BASE);
        newer.assertRun(engine, listingQuery);
        assertEquals(newer.gate().number, engine.runOf(listed.engineOrder()).number(), "rows listed");
        assertEquals(second.queryOf("NEWER", listingQuery), listed.queryText(), "query listed");
        assertEquals(listed.queryText(), search.refresh().queryText(), "query of the next refresh");
    }

    /**
     * The other order, fine before the task too: the older listing ends first
     * and the newer one replaces it. A refresh requested after a search runs
     * the query of the search (task T222).
     */
    @ParameterizedTest(name = "{0} requested first, {1} next, the first ends first")
    @MethodSource("pairs")
    void theOlderListingEndingFirstIsReplacedByTheNewerOne(Listing first, Listing second) throws Exception {
        Held older = start(first, "OLDER");
        Held newer = start(second, "NEWER");
        published.clear();

        ResultSet olderListed = older.end();
        assertNotNull(olderListed, "the older " + first + " ended first: nothing newer is listed");
        assertSame(olderListed, search.getCurrent());
        ResultSet listed = newer.end();
        assertNotNull(listed, "the newer " + second + " must be listed");

        assertSame(listed, search.getCurrent());
        assertEquals(List.of(olderListed.generation(), listed.generation()), published);
        assertEquals(older.gate().number, engine.runOf(olderListed.engineOrder()).number());
        assertEquals(newer.gate().number, engine.runOf(listed.engineOrder()).number());
        older.assertRun(engine, BASE);
        String listingQuery = first.queryOf("OLDER", BASE);
        newer.assertRun(engine, listingQuery);
        assertEquals(second.queryOf("NEWER", listingQuery), listed.queryText(), "query listed");
    }

    /**
     * T222, finding (a) of task T194: a refresh requested while a search runs
     * (a filter, a recount, a similarity search, the timeline view) runs the
     * query of the search, which the search bar shows, not the query listed
     * before it, as every legacy listing runs {@code AppListener.searchText}
     * ({@code AppListener.java:91,122-134}); in both orders of end the table
     * lists the query of the search with the refresh, and the next refresh
     * runs it too.
     */
    @ParameterizedTest(name = "{0} requested during a search; the search ends last: {1}")
    @MethodSource("refreshesAndEndOrders")
    void aRefreshRequestedDuringASearchListsTheQueryOfTheSearch(Refresh refresh, boolean searchEndsLast)
            throws Exception {
        if (refresh == Refresh.TIMELINE) {
            reopenOverAnIndex();
        }
        Held searching = start(Listing.SEARCH, "SEARCHED");
        Gate gate = engine.holdNextRun();
        Future<ResultSet> refreshing = threads.submit(() -> refresh.request(search, session));
        gate.awaitReached();
        assertEquals("SEARCHED", engine.run(gate.number).text(), "the " + refresh + " must run the query of the search");
        published.clear();

        ResultSet listed;
        if (searchEndsLast) {
            gate.letGo();
            listed = get(refreshing);
            assertNull(searching.end(), "the search, ended last, must yield to the newer " + refresh);
        } else {
            assertNotNull(searching.end(), "the search ended first: nothing newer is listed");
            gate.letGo();
            listed = get(refreshing);
        }
        assertNotNull(listed, "the " + refresh + " must be listed");
        assertSame(listed, search.getCurrent());
        assertEquals("SEARCHED", listed.queryText(), "the table lists the query of the search with the " + refresh);
        assertEquals(listed.generation(), published.get(published.size() - 1));
        assertEquals("SEARCHED", search.refresh().queryText(), "query of the next refresh");
    }

    /**
     * T222: a canceled search leaves its query as the query of the listings,
     * the one the search bar shows: the listing stays as it was (task T151),
     * and the next refresh lists the query of the canceled search, as the
     * legacy, whose cancel ({@code UICaseSearchFilterListener.onCancel},
     * {@code UICaseSearchFilterListener.java:93-104}) gives
     * {@code searchText} back to nothing, and whose next listing runs it
     * ({@code AppListener.java:91}).
     */
    @Test
    void afterACanceledSearchTheNextRefreshListsItsQuery() throws Exception {
        ResultSet before = search.getCurrent();
        SearchService.SearchCancel cancel = new SearchService.SearchCancel();
        Gate gate = engine.holdNextRun();
        Future<ResultSet> canceled = threads.submit(() -> search.runSearch("CANCELED", cancel));
        gate.awaitReached();
        published.clear();

        cancel.cancel();
        gate.letGo();
        ExecutionException e = assertThrows(ExecutionException.class, () -> get(canceled));
        assertInstanceOf(CancellationException.class, e.getCause(), "the canceled search");
        assertSame(before, search.getCurrent(), "the canceled search must list nothing");
        assertEquals(List.of(), published);

        ResultSet refreshed = search.refresh();
        assertEquals("CANCELED", engine.runOf(refreshed.engineOrder()).text(),
                "the refresh must run the query of the canceled search");
        assertEquals("CANCELED", refreshed.queryText());
        assertSame(refreshed, search.getCurrent());
        assertEquals(List.of(refreshed.generation()), published);
    }

    /**
     * T222: a filter requested during a search that is then canceled lists
     * the query of the search, and the cancel does not give the query of
     * before back: the next refresh runs the query of the canceled search.
     */
    @Test
    void aFilterRequestedDuringASearchThatIsCanceledListsTheQueryOfTheSearch() throws Exception {
        SearchService.SearchCancel cancel = new SearchService.SearchCancel();
        Gate searchGate = engine.holdNextRun();
        Future<ResultSet> canceled = threads.submit(() -> search.runSearch("CANCELED", cancel));
        searchGate.awaitReached();
        Held filter = start(Listing.FILTER, null);

        ResultSet filtered = filter.end();
        cancel.cancel();
        searchGate.letGo();
        ExecutionException e = assertThrows(ExecutionException.class, () -> get(canceled));
        assertInstanceOf(CancellationException.class, e.getCause());

        assertSame(filtered, search.getCurrent());
        filter.assertRun(engine, "CANCELED");
        assertEquals("CANCELED", filtered.queryText());
        assertEquals("CANCELED", search.refresh().queryText(), "query of the next refresh");
    }

    /**
     * T222: a search that fails (a syntax error) leaves its query as the query
     * of the listings, as the legacy {@code searchText}: the next refresh runs
     * it, and a new search gives the refreshes its query. Since task T257 the
     * failed search and the refresh after it list the empty result set of that
     * query, as the legacy listing, and the refresh does not fail
     * ({@link SearchServiceUnparsableQueryTest}).
     */
    @Test
    void afterAFailedSearchTheNextRefreshRunsItsQuery() throws Exception {
        ResultSet before = search.getCurrent();
        engine.failing.add("FAILED(");
        assertThrows(QuerySyntaxException.class, () -> search.runSearch("FAILED("));
        ResultSet failed = search.getCurrent();
        assertNotSame(before, failed, "the failed search must list its empty result set (T257)");
        assertEquals(0, failed.size());

        ResultSet refreshed = search.refresh();
        assertEquals("FAILED(", engine.lastRun().text(), "the refresh must run the query of the failed search");
        assertSame(refreshed, search.getCurrent());
        assertEquals("FAILED(", refreshed.queryText());
        assertEquals(0, refreshed.size(), "the refresh lists nothing either (T257)");

        ResultSet searched = search.runSearch("FIXED");
        assertSame(searched, search.getCurrent());
        assertEquals("FIXED", search.refresh().queryText(), "the refreshes run the query of the new search");
    }

    /**
     * The initial listing of a case keeps the rule of task T150: it never
     * replaces a result set listed first in its session, so the older one,
     * ended last, installs nothing either.
     */
    @Test
    void anInitialListingEndingLastYieldsToTheNewerListing() throws Exception {
        reopenUnlisted();
        Gate gate = engine.holdNextRun();
        Future<ResultSet> initial = threads.submit(search::runInitialListing);
        gate.awaitReached();
        Held newer = start(Listing.FILTER, null);

        ResultSet listed = newer.end();
        gate.letGo();

        assertNull(get(initial), "the initial listing, ended last, must yield");
        assertSame(listed, search.getCurrent());
    }

    /**
     * The initial listing requested after a listing still running: ended
     * first, it lists the case, and the older listing installs nothing;
     * ended last, it yields to the older listing listed first (task T150).
     */
    @Test
    void anInitialListingRequestedAfterAListingFollowsItsOwnRule() throws Exception {
        reopenUnlisted();
        Held older = start(Listing.SEARCH, "OLDER");
        Gate gate = engine.holdNextRun();
        Future<ResultSet> initial = threads.submit(search::runInitialListing);
        gate.awaitReached();

        gate.letGo();
        ResultSet listing = get(initial);
        assertNotNull(listing, "the initial listing of an unlisted session");
        assertNull(older.end(), "the older search, ended last, must be superseded");
        assertSame(listing, search.getCurrent());

        reopenUnlisted();
        older = start(Listing.SEARCH, "OLDER");
        gate = engine.holdNextRun();
        initial = threads.submit(search::runInitialListing);
        gate.awaitReached();

        ResultSet searched = older.end();
        assertNotNull(searched);
        gate.letGo();
        assertNull(get(initial), "the initial listing must yield to the search listed first (T150)");
        assertSame(searched, search.getCurrent());
    }

    /**
     * A sort whose rows a newer listing replaced while it ran sorts the rows
     * of that listing: before the task, it installed the sorted rows of the
     * listing of before over the newer one. Revised in task T222: a filter
     * refresh sets no sort keys, so the sort, still the newest change of the
     * keys, runs again on the new rows and its keys stay; a sort that ends
     * after a newer request set the keys installs nothing instead (the tests
     * below).
     */
    @Test
    void aSortWhoseRowsANewerListingReplacedSortsTheNewRows() throws Exception {
        ResultSet base = search.getCurrent();
        Gate sortGate = engine.holdNextRun();
        Future<ResultSet> sort = threads.submit(() -> search.sortBy("name", true));
        sortGate.awaitReached();
        assertSame(base.result(), engine.run(sortGate.number).input(), "the sort orders the rows listed");
        Held newer = start(Listing.FILTER, null);

        ResultSet listed = newer.end();
        assertSame(listed, search.getCurrent());
        sortGate.letGo();
        ResultSet sorted = get(sort);

        assertNotNull(sorted, "the sort must sort the rows of the newer listing");
        assertSame(sorted, search.getCurrent());
        assertTrue(sorted.fromSort());
        assertEquals("name", sorted.sortField());
        assertSame(listed.engineOrder(), sorted.engineOrder(), "rows of the newer listing");
        assertSame(listed.result(), engine.runOf(sorted.result()).input(), "the rows sorted again");
        assertEquals(listed.listing(), sorted.listing());
        assertEquals(List.of("search BASE", "sort name asc", "search BASE", "sort name asc"), engine.described());
        assertEquals("name", search.refresh().sortField(), "the keys of the sort follow the next listing");
    }

    /**
     * A sort requested while a listing runs is no newer listing (tasks T164,
     * T194): it sorts the rows listed, and the listing, ended later, is
     * installed with its rows sorted by the keys of the sort.
     */
    @Test
    void aSortInstalledWhileAListingRunsLeavesItListed() throws Exception {
        Held listing = start(Listing.FILTER, null);
        ResultSet sorted = search.sortBy("name", false);
        assertSame(sorted, search.getCurrent());

        ResultSet listed = listing.end();

        assertNotNull(listed, "the listing requested before the sort must be listed");
        assertSame(listed, search.getCurrent());
        assertFalse(listed.fromSort());
        assertEquals("name", listed.sortField(), "the rows arrive sorted by the keys of the sort");
        assertFalse(listed.sortAscending());
        assertEquals(listing.gate().number, engine.runOf(listed.engineOrder()).number());
    }

    /**
     * T222, finding (b) of task T194: of two sorts of the same listing that
     * run at once (two clicks on different headers of a large result), the
     * newer one stays, with its keys, in both orders of end; the older one,
     * ended last, returns null, publishes nothing and does not run again. The
     * legacy sorts one at a time behind its modal window
     * ({@code ResultTableRowSorter.java:98-108}), so the sort clicked last
     * stays.
     */
    @ParameterizedTest(name = "the older sort ends last: {0}")
    @ValueSource(booleans = { true, false })
    void ofTwoSortsOfTheSameListingTheNewerStays(boolean olderEndsLast) throws Exception {
        ResultSet base = search.getCurrent();
        HeldSort older = startSort("name", true);
        HeldSort newer = startSort("size", false);
        published.clear();

        ResultSet sorted;
        if (olderEndsLast) {
            sorted = newer.end();
            assertNotNull(sorted, "the newer sort must be listed");
            assertNull(older.end(), "the older sort, ended last, must be superseded");
            assertEquals(List.of(sorted.generation()), published, "results/CHANGED of the superseded sort");
        } else {
            ResultSet first = older.end();
            assertNotNull(first, "the older sort ended first: nothing newer is listed");
            sorted = newer.end();
            assertNotNull(sorted, "the newer sort must be listed");
            assertEquals(List.of(first.generation(), sorted.generation()), published);
        }
        assertSame(sorted, search.getCurrent());
        assertTrue(sorted.fromSort());
        assertEquals("size", sorted.sortField(), "the field of the newer sort, which the indicator shows");
        assertFalse(sorted.sortAscending(), "the direction of the newer sort");
        assertSame(base.result(), engine.run(newer.gate().number).input(), "the newer sort ordered the rows listed");
        assertSame(base.engineOrder(), sorted.engineOrder());
        assertEquals(base.listing(), sorted.listing());
        assertEquals(List.of("search BASE", "sort name asc", "sort size desc"), engine.described(),
                "the superseded sort must not run again");

        ResultSet next = search.refresh();
        assertEquals("size", next.sortField(), "the keys of the newer sort follow the next listing");
        assertFalse(next.sortAscending());
        assertEquals("sort size desc", engine.described().get(engine.runs.size() - 1));
    }

    /**
     * T222 (note of 2026-12-12 of the audit of the integration of wave 4): a
     * sort requested before a request that sets the sort keys (the timeline
     * view turned on, task T153; a similarity search listed by score, task
     * T173) installs nothing when it ends after that request set them, before
     * or after its listing ended: the order of the newer request (the time
     * stamp, the score) stays. Before the task the sort ran again on the rows
     * of the newer listing ({@code LISTING_REPLACED}) or made the newer
     * listing arrive by its keys ({@code KEYS_CHANGED}), and its field
     * stayed.
     */
    @ParameterizedTest(name = "a sort, then {0}; the sort ends after the listing of it: {1}")
    @MethodSource("keysRequestsAndEndOrders")
    void aSortEndingAfterANewerRequestSetTheSortKeysInstallsNothing(KeysRequest newer, boolean afterTheListing)
            throws Exception {
        if (newer == KeysRequest.TIMELINE_ON) {
            reopenOverAnIndex();
        }
        HeldSort sort = startSort("name", true);
        Gate listingGate = engine.holdNextRun();
        Future<ResultSet> listing = threads.submit(() -> newer.request(search, session));
        listingGate.awaitReached();
        assertEquals("search", engine.run(listingGate.number).operation(), "the listing of the " + newer);
        published.clear();

        ResultSet listed;
        if (afterTheListing) {
            listingGate.letGo();
            listed = get(listing);
            assertNotNull(listed, "the listing of the " + newer + " must be listed");
            assertNull(sort.end(), "the older sort, ended last, must be superseded");
        } else {
            assertNull(sort.end(), "the older sort, ended after the " + newer + " set the keys, must be superseded");
            listingGate.letGo();
            listed = get(listing);
            assertNotNull(listed, "the listing of the " + newer + " must be listed");
        }
        assertSame(listed, search.getCurrent());
        assertFalse(listed.fromSort());
        assertEquals(newer.field, listed.sortField(), "the order of the " + newer + " must stay");
        assertEquals(newer.ascending, listed.sortAscending());
        assertEquals(List.of(listed.generation()), published, "results/CHANGED of the superseded sort");
        assertEquals(1, engine.described().stream().filter("sort name asc"::equals).count(),
                "the superseded sort must not run again: " + engine.described());

        ResultSet next = search.refresh();
        assertEquals(newer.field, next.sortField(), "the keys of the " + newer + " follow the next listing");
        assertEquals(newer.ascending, next.sortAscending());
    }

    /**
     * T222: turning the timeline view off gives back the sort keys it kept
     * (task T153); a sort requested before that ends later installs nothing,
     * so the keys given back stay.
     */
    @Test
    void aSortEndingAfterTheTimelineViewGaveItsKeysBackInstallsNothing() throws Exception {
        reopenOverAnIndex();
        search.sortBy("size", false);
        search.setTimelineView(true);
        HeldSort sort = startSort("name", true);

        ResultSet off = search.setTimelineView(false);
        assertEquals("size", off.sortField(), "the view off gives the keys it kept back");
        assertFalse(off.sortAscending());

        assertNull(sort.end(), "the older sort, ended last, must be superseded");
        assertSame(off, search.getCurrent());
        assertEquals("size", search.refresh().sortField(), "the keys given back stay");
    }

    /**
     * T222: clearing the filter of a similarity search gives back the sort
     * keys of before it (task T173), here the engine order; a sort requested
     * before that ends later installs nothing, so the order given back stays.
     */
    @Test
    void aSortEndingAfterTheFilterOfASimilaritySearchWasClearedInstallsNothing() throws Exception {
        FilterStateService filters = useFilters();
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, FACET_FILTER, "similar images");
        assertEquals(ResultSorter.FIELD_SCORE,
                search.refreshByScore(session, FilterStateService.SIMILAR_IMAGES).sortField());
        HeldSort sort = startSort("name", true);

        // the clear of the filter, then the refresh of its part
        filters.clear(FilterStateService.SIMILAR_IMAGES);
        ResultSet cleared = search.refresh();
        assertNull(cleared.sortField(), "the engine order of before the similarity search comes back");

        assertNull(sort.end(), "the older sort, ended last, must be superseded");
        assertSame(cleared, search.getCurrent());
        assertNull(search.refresh().sortField(), "the order given back stays");
    }

    /**
     * The defect of task T175: the listing of a recount runs (the facet filter
     * suspended) and a "Filter" of the panel, requested meanwhile, ends
     * first. The filtered listing stays, and the count is abandoned; a later
     * count lists the case again.
     */
    @Test
    void aFilterRequestedDuringTheListingOfARecountStaysListed() throws Exception {
        FilterStateService filters = new FilterStateService();
        filters.setResultSetFilter(FilterStateService.METADATA, FACET_FILTER, "facet");
        FacetRecount recount = new FacetRecount();
        Request request = recount.start(Trigger.UPDATE, filters);
        assertTrue(request.relist(), "the recount lists the case without the facet filter");
        assertNull(filters.getResultSetFilter(FilterStateService.METADATA), "the facet filter is suspended");
        IPEDMultiSource source = session.getSource();
        Gate gate = engine.holdNextRun();
        Future<MultiSearchResult> counted = threads.submit(() -> recount.rows(request, search, source));
        gate.awaitReached();

        // "Filter": the slot, then the refresh of the filter parts
        filters.setResultSetFilter(FilterStateService.METADATA, FACET_FILTER, "facet");
        ResultSet filtered = search.refresh();
        assertSame(filtered, search.getCurrent());
        gate.letGo();

        ExecutionException e = assertThrows(ExecutionException.class, () -> get(counted));
        assertInstanceOf(CancellationException.class, e.getCause(), "the count of the superseded listing");
        assertSame(filtered, search.getCurrent(), "the listing of the recount replaced the filtered one");
        assertEquals(FilterStateService.METADATA, engine.run(gate.number).excludedSlot());
        assertNull(engine.runOf(filtered.engineOrder()).excludedSlot());
        assertTrue(recount.start(Trigger.SCALE, filters).relist(), "the next recount must list the case again");
    }

    /**
     * A recount whose listing a newer search superseded lists the case again
     * on the next count, even with no facet filter set: its listing without
     * the filter was never installed.
     */
    @Test
    void aRecountWhoseListingWasSupersededListsAgainNextTime() throws Exception {
        FilterStateService filters = new FilterStateService();
        filters.setResultSetFilter(FilterStateService.METADATA, FACET_FILTER, "facet");
        FacetRecount recount = new FacetRecount();
        Request request = recount.start(Trigger.PROPERTY, filters);
        IPEDMultiSource source = session.getSource();
        Gate gate = engine.holdNextRun();
        Future<MultiSearchResult> counted = threads.submit(() -> recount.rows(request, search, source));
        gate.awaitReached();

        ResultSet searched = search.runSearch("NEWER");
        gate.letGo();

        ExecutionException e = assertThrows(ExecutionException.class, () -> get(counted));
        assertInstanceOf(CancellationException.class, e.getCause());
        assertSame(searched, search.getCurrent());
        Request next = recount.start(Trigger.SCALE, filters);
        assertNull(filters.getResultSetFilter(FilterStateService.METADATA));
        assertTrue(next.relist(), "the listing of the superseded recount counted as installed");
        int runs = engine.runs.size();
        assertNotNull(recount.rows(next, search, source));
        assertEquals(runs + 1, engine.runs.size(), "the next recount did not list the case");
        assertSame(engine.runs.get(runs).output(), search.getCurrent().engineOrder());
    }

    /** Closes the session and opens it again with nothing listed, as File > Open Case does. */
    private void reopenUnlisted() {
        sessions.close();
        session = sessions.openSession(CASE, FakeSessionManager.emptySource());
        assertNull(search.getCurrent());
    }

    /**
     * Opens the case again over a source whose leaf reader the expansion of
     * the timeline view reads, an index of one document without time stamps
     * ({@link SearchServiceTimelineSortTest#sourceOf}), with an engine that
     * lists no row, so the view expands nothing; then lists {@link #BASE}.
     */
    private void reopenOverAnIndex() throws IOException {
        directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            Document document = new Document();
            document.add(new StringField(BasicProps.NAME, "no time stamp", Field.Store.NO));
            writer.addDocument(document);
        }
        reader = DirectoryReader.open(directory);
        engine.noRows = true;
        sessions.close();
        session = sessions.openSession(CASE, SearchServiceTimelineSortTest.sourceOf(reader));
        search.runSearch(BASE);
    }

    /**
     * Replaces the service by one with filters, whose cleared slots give back
     * the sort keys a similarity search replaced (task T173), and lists
     * {@link #BASE} with it.
     */
    private FilterStateService useFilters() {
        search.deactivate();
        FilterStateService filters = new FilterStateService();
        search = new SearchService(sessions, filters, engine, SearchService.MAX_RESORTED_ROWS, publisher);
        search.runSearch(BASE);
        return filters;
    }
}
