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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineState;

/**
 * Task T257 (inventory BU-08; FR-006): a listing whose query does not parse
 * lists nothing, as the legacy {@code AppListener.updateFileListing}, which
 * empties the result before it builds the searcher of the query
 * ({@code AppListener.java:61}) and only prints the failure of that searcher
 * ({@code :88-102}). Before the task a search of the bar with a syntax error
 * left the previous listing in the table, and each refresh after it (a
 * filter, a recount, a similarity search, the timeline view) failed, with the
 * filter of the refresh in its slot.
 *
 * <p>
 * Now the search and every refresh install the empty result set of the query
 * — no row, of the source the session reads, in the engine order (the sort
 * keys of the session wait for the next listing), a listing of its own, with
 * one {@code results/CHANGED} —; the refreshes return it, and the search then
 * throws the {@link QuerySyntaxException} the bar shows (divergence DV-135).
 * The refresh of a near-live reload lists nothing on the new source, a sort
 * during that refresh sorts no row of the new source, and the time chart
 * counts no item, also while it filters ({@link TimelineAggregator#base}).
 *
 * <p>
 * Over an engine double whose searches of {@link #UNPARSABLE} fail as the
 * parser of the engine does, on a session of {@link FakeSessionManager}.
 */
class SearchServiceUnparsableQueryTest {

    private static final Path CASE = Path.of("case-unparsable-query");
    private static final long WAIT_SECONDS = 30;

    /** A query that does not parse, as a user types it. */
    private static final String UNPARSABLE = "type:pdf AND (";
    /** The message of the parser for {@link #UNPARSABLE} (the double's). */
    private static final String PARSER_MESSAGE = "Cannot parse '" + UNPARSABLE + "': Encountered \"<EOF>\"";

    private FakeSessionManager sessions;
    private FilterStateService filters;
    private Engine engine;
    private SearchService search;
    private CaseSession session;

    /** Generations published with {@code results/CHANGED}, in order. */
    private final List<Long> published = new CopyOnWriteArrayList<>();

    /** One run of the engine double. */
    record Run(String operation, IPEDMultiSource source, String text, String excludedSlot) {
    }

    /**
     * Engine double: a search returns two new items, unless its query is in
     * {@link #unparsable}, which fails as the parser of the engine does
     * ({@code SearchService.doSearch}); a sort returns a copy of its rows.
     * Every run is recorded, and a hook runs before a search returns or
     * fails.
     */
    static final class Engine implements SearchService.ResultEngine {

        final List<Run> runs = new CopyOnWriteArrayList<>();
        final Set<String> unparsable = ConcurrentHashMap.newKeySet();
        volatile BiConsumer<IPEDMultiSource, String> onSearch = (source, text) -> {
        };
        private final AtomicInteger nextId = new AtomicInteger();

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            return search(source, queryText, null);
        }

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText, String excludedSlot) {
            runs.add(new Run("search", source, queryText, excludedSlot));
            onSearch.accept(source, queryText);
            if (unparsable.contains(queryText)) {
                throw new QuerySyntaxException(queryText, PARSER_MESSAGE, null);
            }
            IItemId[] ids = { new ItemId(0, nextId.getAndIncrement()), new ItemId(0, nextId.getAndIncrement()) };
            return new MultiSearchResult(ids, new float[ids.length]);
        }

        @Override
        public MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult rows, String field,
                boolean ascending) {
            runs.add(new Run("sort", source, field + (ascending ? " asc" : " desc"), null));
            return rows.clone();
        }

        /** The last run. */
        Run lastRun() {
            return runs.get(runs.size() - 1);
        }

        /** The sorts run so far. */
        long sorts() {
            return runs.stream().filter(run -> "sort".equals(run.operation())).count();
        }
    }

    /** A refresh, as the parts run it after the search that does not parse. */
    enum Refresh {

        /** a filter refresh ({@code SearchJobs.refresh}), as a category chosen in the tree */
        FILTER,

        /** the listing of a recount of the facet panel, without its slot ({@code FacetRecount}) */
        RECOUNT,

        /** the refresh of a similarity search, by score ({@code SimilarityActions}) */
        SIMILARITY,

        /** the timeline view of the table turned on ({@code SearchJobs.setTimelineView}) */
        TIMELINE_VIEW;

        ResultSet request(SearchService search, FilterStateService filters, CaseSession session) {
            return switch (this) {
                case FILTER -> {
                    filters.setQueryFilter(FilterStateService.CATEGORIES, new MatchAllDocsQuery(), "T257 category");
                    yield search.refresh();
                }
                case RECOUNT -> search.refreshWithout(FilterStateService.METADATA);
                case SIMILARITY -> {
                    filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, result -> result, "T257 similar");
                    yield search.refreshByScore(session, FilterStateService.SIMILAR_IMAGES);
                }
                case TIMELINE_VIEW -> search.setTimelineView(true);
            };
        }

        /** The slot of the filters the refresh leaves out. */
        String excludedSlot() {
            return this == RECOUNT ? FilterStateService.METADATA : null;
        }
    }

    @BeforeEach
    void openListedSession() {
        sessions = new FakeSessionManager();
        filters = new FilterStateService(sessions);
        engine = new Engine();
        engine.unparsable.add(UNPARSABLE);
        search = new SearchService(sessions, filters, engine, SearchService.MAX_RESORTED_ROWS, (topic, data) -> {
            if (UiEventTopics.RESULTS_CHANGED.equals(topic)) {
                published.add((Long) data);
            }
        });
        session = sessions.openSession(CASE, FakeSessionManager.emptySource());
        search.runSearch("BASE");
    }

    @AfterEach
    void closeSession() {
        sessions.close();
        search.deactivate();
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

    /** The search of the bar with {@link #UNPARSABLE}: it fails, after its empty result set was listed. */
    private ResultSet searchTheUnparsableQuery() {
        assertThrows(QuerySyntaxException.class, () -> search.runSearch(UNPARSABLE));
        return search.getCurrent();
    }

    /** Asserts that {@code listed} is an empty result set of {@link #UNPARSABLE} on {@code source}. */
    private static void assertEmptyListing(String what, ResultSet listed, IPEDMultiSource source) {
        assertNotNull(listed, what + ": nothing installed");
        assertEquals(0, listed.size(), what + ": rows");
        assertEquals(UNPARSABLE, listed.queryText(), what + ": the query of the listings");
        assertNull(listed.sortField(), what + ": the engine order");
        assertFalse(listed.fromSort(), what + ": a listing, not a sort");
        assertSame(listed.result(), listed.engineOrder(), what + ": the engine order");
        assertSame(source, listed.result().getIPEDSource(), what + ": the source the session reads");
        assertNull(listed.result().getIpedSearcher(), what + ": no query to mark the hits with");
    }

    /**
     * The search of the bar lists the empty result set of the query, with one
     * {@code results/CHANGED}, in place of the previous listing, whose rows it
     * does not keep highlighted (the views empty the viewers), then fails with
     * the message of the parser, which the bar shows; the failure is an
     * {@link IllegalArgumentException}, as the syntax errors of the service
     * were since task T016.
     */
    @Test
    void aSearchThatDoesNotParseListsTheEmptyResultSetThenFails() {
        ResultSet before = search.getCurrent();
        assertEquals(2, before.size());
        published.clear();

        QuerySyntaxException failure = assertThrows(QuerySyntaxException.class, () -> search.runSearch(UNPARSABLE));

        assertEquals(PARSER_MESSAGE, failure.getMessage(), "the message of the parser, for the dialog of the bar");
        assertEquals(UNPARSABLE, failure.queryText());
        assertInstanceOf(IllegalArgumentException.class, failure);
        ResultSet listed = search.getCurrent();
        assertNotSame(before, listed, "the previous listing must not stay in the table");
        assertEmptyListing("the search", listed, session.getSource());
        assertEquals(ResultSet.Relation.UNRELATED, listed.relationTo(before),
                "the rows of another query: nothing stays highlighted");
        assertEquals(List.of(listed.generation()), published, "one results/CHANGED, as any listing");
        assertEquals(new Run("search", session.getSource(), UNPARSABLE, null), engine.lastRun());
    }

    /**
     * Each refresh after the search — a filter, the recount of the facet
     * panel, a similarity search, the timeline view — runs the query of the
     * listings, the one of the search, and lists the empty result set of it,
     * returned without a failure (no dialog), with one {@code results/CHANGED}.
     */
    @ParameterizedTest
    @EnumSource(Refresh.class)
    void everyRefreshAfterItListsNothingWithoutFailing(Refresh refresh) {
        ResultSet afterSearch = searchTheUnparsableQuery();
        published.clear();

        ResultSet listed = refresh.request(search, filters, session);

        assertSame(listed, search.getCurrent(), "the " + refresh + " installs its result set");
        assertNotSame(afterSearch, listed, "a listing of its own");
        assertEmptyListing("the " + refresh, listed, session.getSource());
        assertEquals(List.of(listed.generation()), published, "one results/CHANGED for the " + refresh);
        assertEquals(new Run("search", session.getSource(), UNPARSABLE, refresh.excludedSlot()), engine.lastRun(),
                "the " + refresh + " runs the query of the listings");
    }

    /**
     * The empty result set stays in the engine order: the sort keys of the
     * session wait for the next listing, as the legacy keeps its
     * {@code resultSortKeys} while the listing that fails shows no sort; a
     * search that parses then lists its rows by them, and the refreshes run
     * its query.
     */
    @Test
    void theSortKeysWaitForTheNextSearchThatParses() {
        ResultSet byName = search.sortBy(BasicProps.NAME, true);
        assertEquals(BasicProps.NAME, byName.sortField());
        long sorts = engine.sorts();

        assertNull(searchTheUnparsableQuery().sortField(), "the empty result set in the engine order");
        assertNull(search.refresh().sortField(), "the refresh in the engine order");
        assertEquals(sorts, engine.sorts(), "no row to sort");

        ResultSet fixed = search.runSearch("FIXED");
        assertSame(fixed, search.getCurrent());
        assertEquals(2, fixed.size());
        assertEquals(BasicProps.NAME, fixed.sortField(), "the next listing that parses follows the sort keys");
        assertTrue(fixed.sortAscending());
        ResultSet refreshed = search.refresh();
        assertEquals("FIXED", refreshed.queryText(), "the refreshes run the query of the new search");
        assertEquals(2, refreshed.size());
    }

    /**
     * The refresh of a near-live reload runs the query of the empty result set
     * on the new source and lists nothing there either: the active result set
     * is of the source the session reads, a refresh of the same listing.
     */
    @Test
    void theRefreshOfANearLiveReloadListsNothingOnTheNewSource() {
        ResultSet empty = searchTheUnparsableQuery();
        published.clear();
        IPEDMultiSource next = FakeSessionManager.emptySource();

        sessions.reload(next);

        ResultSet refreshed = search.getCurrent();
        assertNotSame(empty, refreshed);
        assertEmptyListing("the near-live refresh", refreshed, next);
        assertEquals(ResultSet.Relation.REFRESHED, refreshed.relationTo(empty), "a refresh of the same listing");
        assertEquals(List.of(refreshed.generation()), published);
        assertEquals(new Run("search", next, UNPARSABLE, null), engine.lastRun());
    }

    /**
     * A sort that starts after a near-live reload swapped the source, before
     * its refresh installed the new rows, runs the query on the new source:
     * it does not parse there either, so the sort orders no row of the new
     * source, and the refresh that ends later does not undo it.
     */
    @Test
    void aSortDuringTheNearLiveRefreshSortsNoRowOfTheNewSource() throws Exception {
        searchTheUnparsableQuery();
        IPEDMultiSource next = FakeSessionManager.emptySource();
        CountDownLatch refreshRunning = new CountDownLatch(1);
        CountDownLatch refreshMayEnd = new CountDownLatch(1);
        AtomicBoolean held = new AtomicBoolean();
        engine.onSearch = (source, text) -> {
            if (source == next && held.compareAndSet(false, true)) {
                refreshRunning.countDown();
                await(refreshMayEnd);
            }
        };
        ExecutorService monitorThread = Executors.newSingleThreadExecutor();
        try {
            Future<?> monitor = monitorThread.submit(() -> sessions.reload(next));
            await(refreshRunning);

            ResultSet sorted = search.sortBy(BasicProps.NAME, false);

            refreshMayEnd.countDown();
            monitor.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertSame(sorted, search.getCurrent(), "the refresh must not undo the sort");
            assertTrue(sorted.fromSort());
            assertEquals(0, sorted.size());
            assertEquals(BasicProps.NAME, sorted.sortField());
            assertSame(next, sorted.engineOrder().getIPEDSource(), "no row of the new source");
            assertEquals(List.of("search " + UNPARSABLE, "search " + UNPARSABLE, "sort name desc"),
                    engine.runs.stream().filter(run -> run.source() == next)
                            .map(run -> run.operation() + " " + run.text()).toList());
        } finally {
            refreshMayEnd.countDown();
            monitorThread.shutdownNow();
        }
    }

    /**
     * The base of the time chart over a query that does not parse has no
     * item: the empty result set while the chart does not filter, and, while
     * it filters, the query of the listings without its slot, which fails
     * ({@link SearchService#searchExcluding}) and leaves the base empty, on
     * the source of the session, without a failure.
     */
    @Test
    void theBaseOfTheTimeChartHasNoItem() {
        ResultSet listed = searchTheUnparsableQuery();

        Base notFiltering = TimelineAggregator.base(sessions, search, filters);
        assertSame(listed.result(), notFiltering.result(), "the listing, which lists nothing");
        assertEquals(0, notFiltering.result().getLength());

        filters.setQueryFilter(TimelineState.SLOT, new MatchAllDocsQuery(), "T257 chart");
        QuerySyntaxException failure = assertThrows(QuerySyntaxException.class,
                () -> search.searchExcluding(TimelineState.SLOT));
        assertEquals(PARSER_MESSAGE, failure.getMessage());
        assertSame(listed, search.getCurrent(), "the search without the slot installs nothing");

        Base filtering = TimelineAggregator.base(sessions, search, filters);
        assertEquals(0, filtering.result().getLength(), "no item to count while the chart filters");
        assertSame(session, filtering.basis().session());
        assertSame(session.getSource(), filtering.basis().source());
        assertEquals(new Run("search", session.getSource(), UNPARSABLE, TimelineState.SLOT), engine.lastRun());
    }

    /**
     * The empty result set of a query that does not parse has no searcher, so
     * the highlight of the viewers takes no term of its query and has no query
     * (review of wave 6 lane D): the engine parser, which would only fail to
     * read the text and print each failure on the console
     * ({@code QueryBuilder.getQueryStrings}), is not asked. The legacy never
     * highlights a listing that failed: its {@code saveHighlightTerms} runs
     * only at the end of a search.
     */
    @Test
    void theHighlightOfTheEmptyListingTakesNoTermOfItsQuery() {
        ResultSet listed = searchTheUnparsableQuery();
        assertNull(listed.result().getIpedSearcher(), "the empty listing has no searcher");
        PrintStream console = System.err;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        ResultHighlight highlight;
        try {
            System.setErr(new PrintStream(printed, true, StandardCharsets.UTF_8));
            highlight = search.getHighlight();
        } finally {
            System.setErr(console);
        }
        assertTrue(highlight.terms().isEmpty(), "no term of the query that does not parse: " + highlight.terms());
        assertNull(highlight.query(), "no query to mark the hits with");
        assertEquals("", printed.toString(StandardCharsets.UTF_8), "nothing printed on the console");
    }
}
