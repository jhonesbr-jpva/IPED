package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.FacetRecount;
import iped.rcp.core.metadata.FacetRecount.Request;
import iped.rcp.core.metadata.FacetRecount.Trigger;
import iped.rcp.core.session.FakeSessionManager;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T175 (inventory MD-07): the metadata facet panel recounts over the
 * result of the search without its own filter, as the legacy panel recounts
 * over the listing it starts with its filter suspended.
 * {@link SearchService#refreshWithout} runs the last query without the filter
 * of one slot and installs the outcome; {@link FacetRecount#rows} lists the
 * case so only while the listing of a suspension of the facet filter is
 * pending, and reads the rows in the engine order. The composition without a
 * slot is {@link FilterStateService#without}. No case: the engine is a double
 * that records each search with the slot it left out, as
 * {@code SearchServiceNearLiveTest} does for the near-live reloads.
 */
class SearchServiceRefreshWithoutTest {

    private static final Path CASE = Path.of("case-refresh-without");
    private static final IResultSetFilter FACET_FILTER = result -> result;
    private static final IResultSetFilter DUPLICATES_FILTER = result -> result;

    private SlotEngine engine;
    private SearchService search;
    private IPEDMultiSource source;
    private final List<Long> published = new CopyOnWriteArrayList<>();

    /** One search of the engine double: the text and the slot it left out (null: none). */
    record Search(String text, String excludedSlot, MultiSearchResult rows) {
    }

    /** Engine double: each search returns two new items and is recorded; a sort returns a copy. */
    static final class SlotEngine implements SearchService.ResultEngine {

        final List<Search> searches = new CopyOnWriteArrayList<>();
        private final AtomicInteger nextId = new AtomicInteger();

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            return search(source, queryText, null);
        }

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText, String excludedSlot) {
            IItemId[] ids = { new ItemId(0, nextId.getAndIncrement()), new ItemId(0, nextId.getAndIncrement()) };
            MultiSearchResult rows = new MultiSearchResult(ids, new float[ids.length]);
            searches.add(new Search(queryText, excludedSlot, rows));
            return rows;
        }

        @Override
        public MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult result, String field,
                boolean ascending) {
            return result.clone();
        }

        Search last() {
            return searches.get(searches.size() - 1);
        }
    }

    @BeforeEach
    void openSession() {
        FakeSessionManager sessions = new FakeSessionManager();
        engine = new SlotEngine();
        search = new SearchService(sessions, engine, SearchService.MAX_RESORTED_ROWS, (topic, data) -> {
            if (UiEventTopics.RESULTS_CHANGED.equals(topic)) {
                published.add((Long) data);
            }
        });
        source = FakeSessionManager.emptySource();
        sessions.openSession(CASE, source);
    }

    @Test
    void theLastQueryRunsWithoutTheSlotAndIsListed() {
        ResultSet searched = search.runSearch("content:linux");
        assertNull(engine.last().excludedSlot(), "a search leaves out no filter");

        ResultSet listed = search.refreshWithout(FilterStateService.METADATA);
        Search run = engine.last();
        assertEquals("content:linux", run.text(), "query of the listing");
        assertEquals(FilterStateService.METADATA, run.excludedSlot(), "filter left out");
        assertSame(listed, search.getCurrent(), "the listing is the active result set");
        assertSame(run.rows(), listed.engineOrder(), "rows of the listing");
        assertEquals("content:linux", listed.queryText());
        assertTrue(listed.generation() > searched.generation(), "a new result set");
        assertEquals(List.of(searched.generation(), listed.generation()), published, "results/CHANGED");

        // the next refresh runs with the whole composition again
        search.refresh();
        assertNull(engine.last().excludedSlot(), "a refresh leaves out no filter");
    }

    @Test
    void beforeAnySearchTheCaseIsListed() {
        ResultSet listed = search.refreshWithout(FilterStateService.METADATA);
        assertEquals("", engine.last().text(), "match-all");
        assertSame(listed, search.getCurrent());
    }

    /**
     * Sorted by a column, the listing keeps the sort keys of the session (task
     * T164), and the count reads its rows in the engine order.
     */
    @Test
    void theRowsAreCountedInTheEngineOrder() throws IOException {
        search.runSearch("");
        ResultSet sorted = search.sortBy("name", true);
        assertNotSame(sorted.engineOrder(), sorted.result(), "the sort reorders the rows");
        FacetRecount recount = new FacetRecount();

        Request plain = recount.start(Trigger.PROPERTY, new FilterStateService());
        assertFalse(plain.relist());
        int searches = engine.searches.size();
        assertSame(sorted.engineOrder(), recount.rows(plain, search, source), "rows of the active result set");
        assertEquals(searches, engine.searches.size(), "the case was listed again");

        FilterStateService filters = new FilterStateService();
        filters.setResultSetFilter(FilterStateService.METADATA, FACET_FILTER, "facet");
        Request suspended = recount.start(Trigger.UPDATE, filters);
        MultiSearchResult rows = recount.rows(suspended, search, source);
        ResultSet listed = search.getCurrent();
        assertEquals("name", listed.sortField(), "the listing keeps the sort of the session");
        assertNotSame(listed.engineOrder(), listed.result(), "the listing is sorted");
        assertSame(listed.engineOrder(), rows, "rows of the listing");
        assertSame(engine.last().rows(), rows, "the listing was not counted in the engine order");
    }

    /**
     * Only a recount that started with the facet filter applied, or before
     * the listing of such a recount was installed, lists the case again.
     */
    @Test
    void theCaseIsListedAgainUntilTheListingWithoutTheFacetFilterIsInstalled() throws IOException {
        search.runSearch("x");
        FilterStateService filters = new FilterStateService();
        filters.setResultSetFilter(FilterStateService.METADATA, FACET_FILTER, "facet");
        FacetRecount recount = new FacetRecount();

        Request first = recount.start(Trigger.UPDATE, filters);
        Request second = recount.start(Trigger.SCALE, filters);
        assertTrue(first.relist() && second.relist(), "the listing of the first recount is not installed yet");

        int searches = engine.searches.size();
        recount.rows(second, search, source);
        assertEquals(searches + 1, engine.searches.size(), "the second recount did not list the case");
        assertEquals(FilterStateService.METADATA, engine.last().excludedSlot());

        Request third = recount.start(Trigger.PROPERTY, filters);
        assertFalse(third.relist(), "the listing without the facet filter is installed");
        assertSame(search.getCurrent().engineOrder(), recount.rows(third, search, source));
        assertEquals(searches + 1, engine.searches.size(), "the third recount listed the case");
    }

    /** The composition without a slot: a detached copy of the other slots. */
    @Test
    void theCompositionWithoutASlotIsADetachedCopy() {
        FilterStateService filters = new FilterStateService();
        AtomicInteger changes = new AtomicInteger();
        filters.addChangeListener(changes::incrementAndGet);
        Query categories = new TermQuery(new Term("category", "Images"));
        filters.setQueryFilter(FilterStateService.CATEGORIES, categories, "categories");
        filters.setResultSetFilter(FilterStateService.DUPLICATES, DUPLICATES_FILTER, "duplicates");
        filters.setResultSetFilter(FilterStateService.METADATA, FACET_FILTER, "facet");
        changes.set(0);

        FilterStateService without = filters.without(FilterStateService.METADATA);
        assertEquals(List.of(FilterStateService.CATEGORIES, FilterStateService.DUPLICATES),
                List.copyOf(without.getActiveFilters().keySet()), "slots of the copy");
        assertNull(without.getResultSetFilter(FilterStateService.METADATA));
        assertSame(DUPLICATES_FILTER, without.getResultSetFilter(FilterStateService.DUPLICATES));
        Query base = new TermQuery(new Term("content", "linux"));
        assertEquals(filters.composeQuery(base), without.composeQuery(base), "query filters of the copy");
        assertSame(FACET_FILTER, filters.getResultSetFilter(FilterStateService.METADATA), "the slot left the service");
        assertEquals(0, changes.get(), "the copy notified the listeners of the service");

        filters.clear(FilterStateService.DUPLICATES);
        assertNotNull(without.getResultSetFilter(FilterStateService.DUPLICATES), "a change reached the copy");
        assertFalse(filters.without(FilterStateService.CATEGORIES).hasQueryFilters(),
                "the query filter of the slot left out stays in the copy");
    }
}
