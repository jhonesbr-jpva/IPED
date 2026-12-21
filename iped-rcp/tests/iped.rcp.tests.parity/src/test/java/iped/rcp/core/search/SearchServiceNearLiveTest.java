package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.ToIntFunction;

import org.apache.lucene.store.AlreadyClosedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.SessionClosedException;

/**
 * T163 (FR-029; found in the T150 review, iped-rcp/CLAUDE.md section 4.3): in
 * near-live mode the commit monitor swaps the source of the session on each
 * index commit, and a search that ran across the swap installed the result
 * computed on the replaced source. Worse, the refresh that the reload runs
 * (the previous query on the new source) and the search raced, and the last
 * to install won: the table could go back to the previous query while the
 * search bar showed the new one.
 *
 * <p>
 * Now a result set is installed only when it was computed on the source the
 * session reads at that moment: a search, listing or sort that a reload
 * overtook runs again on the new source, and the refresh of the reload never
 * replaces a result set that a newer request installed. Deterministic: the
 * engine is a double that records each run with the source it read, and the
 * reload lands at a chosen point of a run — inside it (the double calls
 * {@link FakeSessionManager#reload}) or on another thread held by latches.
 *
 * <p>
 * T164: the sort chosen on a column header follows every new result set. The
 * field and the direction of the last sort installed are the sort keys of the
 * session, and the rows of a search, a filter refresh and the refresh of a
 * near-live reload arrive sorted by them, with a single
 * {@code results/CHANGED}, marked as not coming from a sort (the automatic
 * columns of T162 follow them) and keeping their engine order. The
 * {@link ResultSorter} order itself is checked against the reference case by
 * {@code SearchParityTest}.
 */
class SearchServiceNearLiveTest {

    private static final Path CASE = Path.of("case-near-live");
    private static final long WAIT_SECONDS = 30;

    private FakeSessionManager sessions;
    private RecordingEngine engine;
    private SearchService search;
    private IPEDMultiSource s1;
    private IPEDMultiSource s2;
    private ExecutorService threads;

    /** Generations published with {@code results/CHANGED}, in order. */
    private final List<Long> published = new CopyOnWriteArrayList<>();

    /** One run of the engine double: what it ran on and what it returned. */
    record Run(String operation, IPEDMultiSource source, String text, MultiSearchResult input,
            MultiSearchResult output) {
    }

    /**
     * Engine double: every run returns a new result and is recorded, in start
     * order, with the source it read; a hook runs before it returns. A search
     * returns {@link #rowsOf} new items (none by default); a sort returns a
     * copy of its rows, recorded as "field asc" or "field desc".
     */
    static final class RecordingEngine implements SearchService.ResultEngine {

        final List<Run> runs = new CopyOnWriteArrayList<>();
        volatile BiConsumer<IPEDMultiSource, String> onSearch = (source, text) -> {
        };
        volatile BiConsumer<IPEDMultiSource, MultiSearchResult> onSort = (source, rows) -> {
        };
        volatile ToIntFunction<String> rowsOf = text -> 0;
        private final AtomicInteger nextId = new AtomicInteger();

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            int length = rowsOf.applyAsInt(queryText);
            IItemId[] ids = new IItemId[length];
            for (int i = 0; i < length; i++) {
                ids[i] = new ItemId(0, nextId.getAndIncrement());
            }
            MultiSearchResult result = new MultiSearchResult(ids, new float[length]);
            runs.add(new Run("search", source, queryText, null, result));
            onSearch.accept(source, queryText);
            return result;
        }

        @Override
        public MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult rows, String field,
                boolean ascending) {
            MultiSearchResult sorted = rows.clone();
            runs.add(new Run("sort", source, field + (ascending ? " asc" : " desc"), rows, sorted));
            onSort.accept(source, rows);
            return sorted;
        }

        /** The run that returned {@code result}. */
        Run runOf(MultiSearchResult result) {
            return runs.stream().filter(run -> run.output() == result).findFirst()
                    .orElseThrow(() -> new AssertionError("no run returned " + result));
        }
    }

    @BeforeEach
    void openNearLiveSession() {
        sessions = new FakeSessionManager();
        engine = new RecordingEngine();
        useSearchService(SearchService.MAX_RESORTED_ROWS);
        s1 = FakeSessionManager.emptySource();
        s2 = FakeSessionManager.emptySource();
        sessions.openSession(CASE, s1);
        threads = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    /**
     * A new search service over the engine double that puts the sort keys
     * back on results below {@code maxResortedRows} rows, in place of the
     * current one (unsubscribed from the sessions).
     */
    private void useSearchService(int maxResortedRows) {
        if (search != null) {
            search.deactivate();
        }
        search = new SearchService(sessions, engine, maxResortedRows, (topic, data) -> {
            if (UiEventTopics.RESULTS_CHANGED.equals(topic)) {
                published.add((Long) data);
            }
        });
    }

    /** The runs as "operation source text", the sources named s1, s2 and s3. */
    private List<String> runs(IPEDMultiSource... more) {
        Map<IPEDMultiSource, String> names = new IdentityHashMap<>();
        names.put(s1, "s1");
        names.put(s2, "s2");
        for (int i = 0; i < more.length; i++) {
            names.put(more[i], "s" + (i + 3));
        }
        return engine.runs.stream().map(run -> run.operation() + " " + names.getOrDefault(run.source(), "?") + " "
                + run.text()).toList();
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

    /**
     * The search runs while the source is swapped, and the refresh of the
     * reload (the previous query on the new source) ends first: the search
     * runs again on the new source and its result set is installed.
     */
    @Test
    void aSearchOvertakenByAReloadRunsAgainOnTheNewSource() {
        search.runSearch("Q1");
        engine.onSearch = (source, text) -> {
            if (source == s1 && text.equals("Q2")) {
                sessions.reload(s2);
            }
        };

        ResultSet q2 = search.runSearch("Q2");

        assertSame(q2, search.getCurrent());
        assertEquals("Q2", q2.queryText());
        Run installed = engine.runOf(q2.result());
        assertSame(s2, installed.source(), "the search must run again on the new source");
        assertEquals("Q2", installed.text());
        assertEquals(List.of("search s1 Q1", "search s1 Q2", "search s2 Q1", "search s2 Q2"), runs());
    }

    /**
     * The other order (the race of the T150 review): the search ends first,
     * runs again on the new source and installs; the refresh of the previous
     * query, still running on the reload thread, ends later and must not take
     * the table back to the previous query.
     */
    @Test
    void theNearLiveRefreshNeverReplacesANewerSearch() throws Exception {
        search.runSearch("Q1");
        CountDownLatch searchRunning = new CountDownLatch(1);
        CountDownLatch searchMayEnd = new CountDownLatch(1);
        CountDownLatch refreshRunning = new CountDownLatch(1);
        CountDownLatch refreshMayEnd = new CountDownLatch(1);
        engine.onSearch = (source, text) -> {
            if (source == s1 && text.equals("Q2")) {
                searchRunning.countDown();
                await(searchMayEnd);
            } else if (source == s2 && text.equals("Q1")) {
                refreshRunning.countDown();
                await(refreshMayEnd);
            }
        };
        try {
            Future<ResultSet> user = threads.submit(() -> search.runSearch("Q2"));
            await(searchRunning);
            Future<?> monitor = threads.submit(() -> sessions.reload(s2));
            await(refreshRunning); // the source is swapped, the refresh of Q1 runs on s2

            searchMayEnd.countDown(); // Q2 ends on the replaced source
            ResultSet q2 = user.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertSame(q2, search.getCurrent());

            refreshMayEnd.countDown(); // the refresh of Q1 ends after it
            monitor.get(WAIT_SECONDS, TimeUnit.SECONDS);

            assertSame(q2, search.getCurrent(), "the refresh of the previous query must not replace the search");
            Run installed = engine.runOf(q2.result());
            assertSame(s2, installed.source());
            assertEquals("Q2", installed.text());
            assertEquals(List.of("search s1 Q1", "search s1 Q2", "search s2 Q1", "search s2 Q2"), runs());
        } finally {
            searchMayEnd.countDown();
            refreshMayEnd.countDown();
        }
    }

    /**
     * Nothing was listed yet (the first search): the reload has nothing to
     * refresh, and the search alone runs again on the new source.
     */
    @Test
    void aFirstSearchOvertakenByAReloadRunsAgainOnTheNewSource() {
        engine.onSearch = (source, text) -> {
            if (source == s1) {
                sessions.reload(s2);
            }
        };

        ResultSet q = search.runSearch("Q");

        assertSame(q, search.getCurrent());
        assertSame(s2, engine.runOf(q.result()).source());
        assertEquals(List.of("search s1 Q", "search s2 Q"), runs());
    }

    /** The initial listing of T150 overtaken by a reload runs again on the new source too. */
    @Test
    void anInitialListingOvertakenByAReloadRunsAgainOnTheNewSource() {
        engine.onSearch = (source, text) -> {
            if (source == s1) {
                sessions.reload(s2);
            }
        };

        ResultSet listing = search.runInitialListing();

        assertNotNull(listing);
        assertSame(listing, search.getCurrent());
        assertSame(s2, engine.runOf(listing.result()).source());
        assertEquals(List.of("search s1 ", "search s2 "), runs());
    }

    /**
     * Running again does not change the rule of T150: a listing overtaken by
     * a reload still yields to a search installed in the meantime.
     */
    @Test
    void anOvertakenListingStillYieldsToASearchListedFirst() {
        engine.onSearch = (source, text) -> {
            if (source == s1 && text.isEmpty()) {
                sessions.reload(s2);
                search.runSearch("Q"); // the user searched while the listing ran
            }
        };

        assertNull(search.runInitialListing(), "the listing must yield to the search");
        ResultSet current = search.getCurrent();
        assertEquals("Q", current.queryText());
        assertSame(s2, engine.runOf(current.result()).source());
        assertEquals(List.of("search s1 ", "search s2 Q", "search s2 "), runs());
    }

    /**
     * A run that fails because the replaced source got closed (the reload
     * after next closes it) is moot, not an error: it runs again on the new
     * source.
     */
    @Test
    void aRunThatFailsOnAReplacedSourceRunsAgain() {
        engine.onSearch = (source, text) -> {
            if (source == s1) {
                sessions.reload(s2);
                throw new AlreadyClosedException("this IndexReader is closed");
            }
        };

        ResultSet q = search.runSearch("Q");

        assertSame(q, search.getCurrent());
        assertSame(s2, engine.runOf(q.result()).source());
    }

    /**
     * A failure on the source the session still reads is real: no new run,
     * nothing installed. (A query that does not parse is no such failure: its
     * listing lists the empty result set, task T257,
     * {@link SearchServiceUnparsableQueryTest}.)
     */
    @Test
    void aFailureOnTheCurrentSourceIsNotRunAgain() {
        engine.onSearch = (source, text) -> {
            throw new IllegalStateException("engine failure");
        };

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> search.runSearch("Q"));
        assertEquals("engine failure", e.getMessage());
        assertNull(search.getCurrent());
        assertEquals(1, engine.runs.size(), runs()::toString);
    }

    /** A close during the run is a cancellation, also after a reload: never a new run on another case. */
    @Test
    void aCloseAfterAReloadIsACancellation() {
        engine.onSearch = (source, text) -> {
            sessions.reload(s2);
            sessions.close();
        };

        assertThrows(SessionClosedException.class, () -> search.runSearch("Q"));
        assertNull(search.getCurrent());
        assertEquals(1, engine.runs.size(), runs()::toString);
    }

    /**
     * A reload that keeps landing during every run: after
     * {@link SearchService#MAX_RUNS} runs the search gives up and installs
     * nothing (a reload follows an index commit, minutes apart: this is a
     * bound, not a case).
     */
    @Test
    void aSearchOvertakenByEveryReloadGivesUpWithoutInstalling() {
        engine.onSearch = (source, text) -> sessions.reload(FakeSessionManager.emptySource());

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> search.runSearch("Q"));
        assertTrue(e.getMessage().contains(SearchService.MAX_RUNS + " runs of the search"), e.getMessage());
        assertFalse(e instanceof SessionClosedException);
        assertNull(search.getCurrent());
        assertEquals(SearchService.MAX_RUNS, engine.runs.size(), runs()::toString);
    }

    /** A sort overtaken by a reload sorts again, the rows of the refreshed result set on the new source. */
    @Test
    void aSortOvertakenByAReloadSortsTheRowsOfTheNewSource() {
        ResultSet q1 = search.runSearch("Q1");
        engine.onSort = (source, rows) -> {
            if (source == s1) {
                sessions.reload(s2); // the refresh installs Q1 run on s2
            }
        };

        ResultSet sorted = search.sortBy("name", true);

        assertSame(sorted, search.getCurrent());
        assertEquals("name", sorted.sortField());
        Run sort = engine.runOf(sorted.result());
        assertSame(s2, sort.source());
        Run rows = engine.runOf(sort.input());
        assertSame(s2, rows.source(), "the rows sorted must be those of the new source");
        assertEquals("Q1", rows.text());
        assertEquals(List.of("search s1 Q1", "sort s1 name asc", "search s2 Q1", "sort s2 name asc"), runs());
        assertFalse(sort.input() == q1.result());
        assertTrue(sorted.fromSort());
        assertSame(sort.input(), sorted.engineOrder(), "the sort keeps the engine order of the rows it sorts");
    }

    /**
     * The sort starts after the swap but before the refresh of the reload
     * installed the new rows: it sorts a run of the query on the new source,
     * not the rows of the replaced one, and the refresh that ends later does
     * not undo the sort.
     */
    @Test
    void aSortDuringTheNearLiveRefreshSortsARunOnTheNewSource() throws Exception {
        search.runSearch("Q1");
        CountDownLatch refreshRunning = new CountDownLatch(1);
        CountDownLatch refreshMayEnd = new CountDownLatch(1);
        AtomicBoolean refreshHeld = new AtomicBoolean();
        engine.onSearch = (source, text) -> {
            if (source == s2 && refreshHeld.compareAndSet(false, true)) {
                refreshRunning.countDown();
                await(refreshMayEnd);
            }
        };
        try {
            Future<?> monitor = threads.submit(() -> sessions.reload(s2));
            await(refreshRunning);

            ResultSet sorted = search.sortBy("name", false);

            refreshMayEnd.countDown();
            monitor.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertSame(sorted, search.getCurrent(), "the refresh must not undo the sort");
            Run sort = engine.runOf(sorted.result());
            assertSame(s2, sort.source());
            Run rows = engine.runOf(sort.input());
            assertSame(s2, rows.source(), "the rows sorted must be those of the new source");
            assertEquals(List.of("search s1 Q1", "search s2 Q1", "search s2 Q1", "sort s2 name desc"), runs());
            assertSame(sort.input(), sorted.engineOrder());
        } finally {
            refreshMayEnd.countDown();
        }
    }

    /** Baseline: a reload with no search running refreshes the latest search on the new source. */
    @Test
    void aReloadRefreshesTheLatestSearchOnTheNewSource() {
        search.runSearch("Q1");
        search.runSearch("Q2");

        sessions.reload(s2);

        ResultSet current = search.getCurrent();
        assertEquals("Q2", current.queryText());
        assertSame(s2, engine.runOf(current.result()).source());
        assertEquals(List.of("search s1 Q1", "search s1 Q2", "search s2 Q2"), runs());
    }

    /**
     * Checks that {@code listed} holds the rows of a run of {@code queryText}
     * sorted by {@code keys} ("field asc|desc"), keeps their engine order and
     * is not marked as a sort; returns the run of the query.
     */
    private Run assertListedByTheSortKeys(ResultSet listed, String queryText, String keys) {
        assertFalse(listed.fromSort(), "a result set of a query is not a sort, even sorted");
        assertEquals(keys, listed.sortField() + (listed.sortAscending() ? " asc" : " desc"));
        Run sort = engine.runOf(listed.result());
        assertEquals("sort", sort.operation());
        assertEquals(keys, sort.text());
        Run query = engine.runOf(sort.input());
        assertEquals("search", query.operation());
        assertEquals(queryText, query.text());
        assertSame(query.output(), listed.engineOrder(), "the engine order of the rows is kept");
        assertEquals(query.output().getLength(), listed.size());
        return query;
    }

    /** T164: after a sort, a new search arrives sorted by the same keys, with one results/CHANGED. */
    @Test
    void aNewSearchIsListedByTheSortKeysOfTheSession() {
        engine.rowsOf = text -> 3;
        ResultSet q1 = search.runSearch("Q1");
        ResultSet sorted = search.sortBy("name", false);
        assertTrue(sorted.fromSort(), "a sort is marked as such");
        assertSame(q1.result(), sorted.engineOrder());
        published.clear();

        ResultSet q2 = search.runSearch("Q2");

        assertSame(q2, search.getCurrent());
        assertEquals("Q2", q2.queryText());
        assertListedByTheSortKeys(q2, "Q2", "name desc");
        assertEquals(List.of(q2.generation()), published, "one results/CHANGED for the sorted search");
        assertEquals(List.of("search s1 Q1", "sort s1 name desc", "search s1 Q2", "sort s1 name desc"), runs());
    }

    /**
     * T164: a filter refresh (what the filter parts run after changing a
     * filter, {@link SearchService#refresh()}) arrives sorted by the keys too.
     */
    @Test
    void aFilterRefreshIsListedByTheSortKeysOfTheSession() {
        engine.rowsOf = text -> 3;
        search.runSearch("Q");
        search.sortBy("length", true);
        published.clear();

        ResultSet refreshed = search.refresh();

        assertSame(refreshed, search.getCurrent());
        assertListedByTheSortKeys(refreshed, "Q", "length asc");
        assertEquals(List.of(refreshed.generation()), published);
        assertEquals(List.of("search s1 Q", "sort s1 length asc", "search s1 Q", "sort s1 length asc"), runs());
    }

    /** T164: the refresh of a near-live reload lists the rows of the new source by the sort keys. */
    @Test
    void theRefreshOfANearLiveReloadListsTheNewRowsByTheSortKeys() {
        engine.rowsOf = text -> 3;
        search.runSearch("Q");
        search.sortBy("name", true);
        published.clear();

        sessions.reload(s2);

        ResultSet refreshed = search.getCurrent();
        assertEquals("Q", refreshed.queryText());
        Run query = assertListedByTheSortKeys(refreshed, "Q", "name asc");
        assertSame(s2, query.source(), "the rows of the new source");
        assertSame(s2, engine.runOf(refreshed.result()).source());
        assertEquals(List.of(refreshed.generation()), published);
        assertEquals(List.of("search s1 Q", "sort s1 name asc", "search s2 Q", "sort s2 name asc"), runs());
    }

    /** T164: with no sort chosen, every new result set keeps the engine order. */
    @Test
    void withoutASortTheEngineOrderIsKept() {
        engine.rowsOf = text -> 3;
        search.runInitialListing();
        search.runSearch("Q");
        search.refresh();
        sessions.reload(s2);

        ResultSet current = search.getCurrent();
        assertNull(current.sortField());
        assertFalse(current.fromSort());
        assertSame(current.result(), current.engineOrder());
        assertEquals(List.of("search s1 ", "search s1 Q", "search s1 Q", "search s2 Q"), runs(), "no sort without keys");
    }

    /** T164: the sort keys belong to the session: the next case lists its rows in the engine order. */
    @Test
    void closingTheCaseDropsTheSortKeys() {
        engine.rowsOf = text -> 3;
        search.runSearch("Q1");
        search.sortBy("name", false);

        sessions.close();
        sessions.openSession(CASE, s2);
        ResultSet listing = search.runInitialListing();
        ResultSet q2 = search.runSearch("Q2");

        assertNull(listing.sortField());
        assertNull(q2.sortField());
        assertSame(q2.result(), q2.engineOrder());
        assertEquals(List.of("search s1 Q1", "sort s1 name desc", "search s2 ", "search s2 Q2"), runs());
    }

    /**
     * T164, legacy limit ({@code UICaseSearchFilterListener}): a result of
     * {@link SearchService#MAX_RESORTED_ROWS} rows or more keeps the engine
     * order, and the keys wait for the next result; a click on a header still
     * sorts it. The limit is 3 rows here.
     */
    @Test
    void aResultOfTheLegacyLimitKeepsTheEngineOrderAndTheKeysWaitForTheNextOne() {
        useSearchService(3);
        engine.rowsOf = text -> text.equals("BIG") ? 3 : 2;
        search.runSearch("Q1");
        search.sortBy("name", true);

        ResultSet big = search.runSearch("BIG");
        assertNull(big.sortField(), "from the limit on, the engine order");
        assertFalse(big.fromSort());
        assertSame(big.result(), big.engineOrder());

        ResultSet q2 = search.runSearch("Q2");
        assertListedByTheSortKeys(q2, "Q2", "name asc");

        ResultSet bigAgain = search.runSearch("BIG");
        ResultSet header = search.sortBy("size", false);
        assertTrue(header.fromSort());
        assertEquals("size", header.sortField());
        assertFalse(header.sortAscending());
        assertSame(bigAgain.result(), header.engineOrder());

        assertEquals(List.of("search s1 Q1", "sort s1 name asc", "search s1 BIG", "search s1 Q2", "sort s1 name asc",
                "search s1 BIG", "sort s1 size desc"), runs());
    }

    /**
     * T164: a sort installed while the rows of a search are sorted by the
     * previous keys (two jobs of the user at once): the rows are sorted again
     * by the new keys, without running the query again, and the search still
     * publishes a single results/CHANGED.
     */
    @Test
    void aSortInstalledWhileTheRowsOfASearchAreSortedSortsThemByItsKeys() {
        engine.rowsOf = text -> 2;
        search.runSearch("Q1");
        search.sortBy("name", true);
        AtomicBoolean clicked = new AtomicBoolean();
        engine.onSort = (source, rows) -> {
            if ("Q2".equals(engine.runOf(rows).text()) && clicked.compareAndSet(false, true)) {
                search.sortBy("size", false); // installs while the Q2 rows are sorted by name
            }
        };
        published.clear();

        ResultSet q2 = search.runSearch("Q2");

        assertSame(q2, search.getCurrent());
        assertListedByTheSortKeys(q2, "Q2", "size desc");
        assertEquals(2, published.size(), "one results/CHANGED for the sort, one for the search");
        assertEquals(q2.generation(), published.get(1));
        assertEquals(List.of("search s1 Q1", "sort s1 name asc", "search s1 Q2", "sort s1 name asc",
                "sort s1 size desc", "sort s1 size desc"), runs());
    }

    /**
     * T164: a sort installed while the query of a search runs: the rows are
     * sorted once, by the keys of that sort.
     */
    @Test
    void aSortInstalledWhileASearchRunsListsItsRowsByTheNewKeys() {
        engine.rowsOf = text -> 2;
        search.runSearch("Q1");
        search.sortBy("name", true);
        engine.onSearch = (source, text) -> {
            if (text.equals("Q2")) {
                search.sortBy("size", true);
            }
        };

        ResultSet q2 = search.runSearch("Q2");

        assertListedByTheSortKeys(q2, "Q2", "size asc");
        assertEquals(List.of("search s1 Q1", "sort s1 name asc", "search s1 Q2", "sort s1 size asc",
                "sort s1 size asc"), runs());
    }

    /**
     * A sort installed during each arrangement of the rows of a search: after
     * {@link SearchService#MAX_RUNS} arrangements the search gives up and
     * installs nothing (a bound, like the one of the reloads).
     */
    @Test
    void sortsInstalledDuringEveryArrangementGiveUpWithoutInstalling() {
        engine.rowsOf = text -> 2;
        search.runSearch("Q1");
        search.sortBy("name", true);
        AtomicInteger clicks = new AtomicInteger();
        engine.onSort = (source, rows) -> {
            if ("Q2".equals(engine.runOf(rows).text())) {
                search.sortBy("size", clicks.incrementAndGet() % 2 == 0);
            }
        };

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> search.runSearch("Q2"));

        assertTrue(e.getMessage().contains(SearchService.MAX_RUNS + " arrangements"), e.getMessage());
        assertEquals(SearchService.MAX_RUNS, clicks.get());
        ResultSet current = search.getCurrent();
        assertTrue(current.fromSort(), "the last sort stays listed");
        assertEquals("Q1", current.queryText());
    }

    /**
     * T168: the lineage of the result sets, which tells the results views what
     * stays highlighted when they list a new one ({@link ResultSet#relationTo}):
     * a sort keeps the listing of the rows it orders (the lead item stays), the
     * refresh of a near-live reload keeps the listing and its sort (every
     * highlighted item stays), and a filter refresh or a new search starts a
     * listing of its own (nothing stays), also when it arrives sorted by the
     * sort keys of the session (T164).
     */
    @Test
    void sortsAndNearLiveRefreshesKeepTheListingAndNewQueriesStartOne() {
        engine.rowsOf = text -> 3;
        ResultSet q = search.runSearch("Q");
        assertEquals(q.generation(), q.listing(), "a search starts a listing of its own");
        assertEquals(ResultSet.NO_SORT, q.lastSort());
        assertEquals(ResultSet.Relation.UNRELATED, q.relationTo(null));

        ResultSet byName = search.sortBy("name", true);
        assertEquals(q.listing(), byName.listing(), "a sort orders the rows of the listing");
        assertEquals(byName.generation(), byName.lastSort());
        assertEquals(ResultSet.Relation.REORDERED, byName.relationTo(q));

        sessions.reload(s2);
        ResultSet refreshed = search.getCurrent();
        assertNotSame(byName, refreshed);
        assertFalse(refreshed.fromSort());
        assertEquals("name", refreshed.sortField(), "the refresh arrives sorted by the keys (T164)");
        assertEquals(q.listing(), refreshed.listing(), "a near-live refresh keeps the listing");
        assertEquals(byName.lastSort(), refreshed.lastSort(), "and the sort of its rows");
        assertEquals(ResultSet.Relation.REFRESHED, refreshed.relationTo(byName));
        assertEquals(ResultSet.Relation.REORDERED, refreshed.relationTo(q), "sorted since q was listed");

        ResultSet bySize = search.sortBy("size", false);
        assertEquals(q.listing(), bySize.listing());
        assertEquals(ResultSet.Relation.REORDERED, bySize.relationTo(refreshed));
        ResultSet bySizeAgain = search.sortBy("size", false);
        assertEquals(ResultSet.Relation.REORDERED, bySizeAgain.relationTo(bySize), "every sort is a new order");

        ResultSet filtered = search.refresh();
        assertEquals("size", filtered.sortField(), "the filter refresh arrives sorted by the keys (T164)");
        assertNotEquals(q.listing(), filtered.listing(), "a filter refresh starts a listing of its own");
        assertEquals(ResultSet.NO_SORT, filtered.lastSort());
        assertEquals(ResultSet.Relation.UNRELATED, filtered.relationTo(bySizeAgain));

        ResultSet q2 = search.runSearch("Q2");
        assertNotEquals(filtered.listing(), q2.listing());
        assertEquals(ResultSet.Relation.UNRELATED, q2.relationTo(filtered));
    }

    /** T168: the refresh of a listing no sort was chosen for refreshes it, reload after reload. */
    @Test
    void nearLiveRefreshesOfAListingWithoutASortRefreshIt() {
        engine.rowsOf = text -> 3;
        ResultSet q = search.runSearch("Q");
        sessions.reload(s2);
        ResultSet first = search.getCurrent();
        IPEDMultiSource s3 = FakeSessionManager.emptySource();
        sessions.reload(s3);
        ResultSet second = search.getCurrent();

        assertNotSame(q, first);
        assertNotSame(first, second);
        assertEquals(ResultSet.Relation.REFRESHED, first.relationTo(q));
        assertEquals(ResultSet.Relation.REFRESHED, second.relationTo(first));
        assertEquals(ResultSet.Relation.REFRESHED, second.relationTo(q));
        assertEquals(ResultSet.NO_SORT, second.lastSort());
        assertEquals(List.of("search s1 Q", "search s2 Q", "search s3 Q"), runs(s3));
    }
}
