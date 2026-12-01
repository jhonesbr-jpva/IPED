package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.util.function.BiConsumer;

import org.apache.lucene.store.AlreadyClosedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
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

    /** One run of the engine double: what it ran on and what it returned. */
    record Run(String operation, IPEDMultiSource source, String text, MultiSearchResult input,
            MultiSearchResult output) {
    }

    /**
     * Engine double: every run returns a new, empty result and is recorded, in
     * start order, with the source it read; a hook runs before it returns.
     */
    static final class RecordingEngine implements SearchService.ResultEngine {

        final List<Run> runs = new CopyOnWriteArrayList<>();
        volatile BiConsumer<IPEDMultiSource, String> onSearch = (source, text) -> {
        };
        volatile BiConsumer<IPEDMultiSource, MultiSearchResult> onSort = (source, rows) -> {
        };

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            MultiSearchResult result = new MultiSearchResult();
            runs.add(new Run("search", source, queryText, null, result));
            onSearch.accept(source, queryText);
            return result;
        }

        @Override
        public MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult rows, String field,
                boolean ascending) {
            MultiSearchResult sorted = new MultiSearchResult();
            runs.add(new Run("sort", source, field, rows, sorted));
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
        search = new SearchService(sessions, engine);
        s1 = FakeSessionManager.emptySource();
        s2 = FakeSessionManager.emptySource();
        sessions.openSession(CASE, s1);
        threads = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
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

    /** A failure on the source the session still reads is real: no new run, nothing installed. */
    @Test
    void aFailureOnTheCurrentSourceIsNotRunAgain() {
        engine.onSearch = (source, text) -> {
            throw new IllegalArgumentException("syntax error");
        };

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> search.runSearch("Q("));
        assertEquals("syntax error", e.getMessage());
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
        assertEquals(List.of("search s1 Q1", "sort s1 name", "search s2 Q1", "sort s2 name"), runs());
        assertFalse(sort.input() == q1.result());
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
            assertEquals(List.of("search s1 Q1", "search s2 Q1", "search s2 Q1", "sort s2 name"), runs());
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
}
