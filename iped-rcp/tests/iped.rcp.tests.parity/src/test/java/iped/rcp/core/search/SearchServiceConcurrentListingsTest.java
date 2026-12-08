package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.UiEventTopics;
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

    /** Generations published with {@code results/CHANGED}, in order. */
    private final List<Long> published = new CopyOnWriteArrayList<>();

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
     * Engine double: a search returns two new items, a sort a copy of its
     * rows; each run is recorded with its number, and a run with a gate waits
     * at it before it returns.
     */
    static final class GatedEngine implements SearchService.ResultEngine {

        final List<Run> runs = new CopyOnWriteArrayList<>();
        private final Map<Integer, Gate> gates = new ConcurrentHashMap<>();
        private final AtomicInteger numbers = new AtomicInteger();
        private final AtomicInteger nextId = new AtomicInteger();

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
            IItemId[] ids = { new ItemId(0, nextId.getAndIncrement()), new ItemId(0, nextId.getAndIncrement()) };
            MultiSearchResult rows = new MultiSearchResult(ids, new float[ids.length]);
            runs.add(new Run(number, "search", queryText, excludedSlot, null, rows));
            pass(number);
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

        /** Runs the request; a search runs the query {@code text}, the others the last query. */
        ResultSet request(SearchService search, CaseSession session, String text) {
            return switch (this) {
                case SEARCH -> search.runSearch(text);
                case FILTER -> search.refresh();
                case RECOUNT -> search.refreshWithout(FilterStateService.METADATA);
                case SIMILARITY -> search.refreshByScore(session, FilterStateService.SIMILAR_IMAGES);
            };
        }

        /** The query the request runs when the last query listed is {@link #BASE}. */
        String queryOf(String text) {
            return this == SEARCH ? text : BASE;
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

    @BeforeEach
    void openListedSession() {
        sessions = new FakeSessionManager();
        engine = new GatedEngine();
        search = new SearchService(sessions, engine, SearchService.MAX_RESORTED_ROWS, (topic, data) -> {
            if (UiEventTopics.RESULTS_CHANGED.equals(topic)) {
                published.add((Long) data);
            }
        });
        session = sessions.openSession(CASE, FakeSessionManager.emptySource());
        search.runSearch(BASE);
        threads = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopThreads() {
        // a failed test may leave runs held
        engine.gates.values().forEach(Gate::letGo);
        threads.shutdownNow();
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

    /** A listing request held in the engine. */
    private record Held(Listing listing, String text, Gate gate, Future<ResultSet> request) {

        /** Lets the run go and returns what the request returned. */
        ResultSet end() throws Exception {
            gate.letGo();
            return get(request);
        }

        /** Checks that the run held is the query of this request. */
        void assertRun(GatedEngine engine) {
            Run run = engine.run(gate.number);
            assertEquals("search", run.operation());
            assertEquals(listing.queryOf(text), run.text(), "query of the " + listing);
            assertEquals(listing.excludedSlot(), run.excludedSlot(), "slot left out by the " + listing);
        }
    }

    /**
     * The defect: the older listing ends last. The newer one stays listed, the
     * older one returns null and publishes nothing, and the next refresh runs
     * the query of the newer one.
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
        older.assertRun(engine);
        newer.assertRun(engine);
        assertEquals(newer.gate().number, engine.runOf(listed.engineOrder()).number(), "rows listed");
        assertEquals(listed.queryText(), search.refresh().queryText(), "query of the next refresh");
    }

    /** The other order, fine before the task too: the older listing ends first and the newer one replaces it. */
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
     * listing of before over the newer one.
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
        assertEquals(List.of("search BASE", "sort name asc", "search BASE", "sort name asc"),
                engine.runs.stream().map(run -> run.operation() + " " + run.text()).toList());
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
}
