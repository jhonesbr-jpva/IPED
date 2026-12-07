package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T173 (inventory SI-04): clearing the similar images or the similar
 * faces filter gives back the sort the session had before the similarity
 * search sorted it by score, if it is still sorted by score, as the legacy
 * {@code SimilarImagesFilterActions} and {@code SimilarFacesFilterActions} do
 * ({@code SimilarImagesFilterActions.java:39-51,131-140},
 * {@code SimilarFacesFilterActions.java:69-82,182-193}).
 * {@link SearchService#refreshByScore} keeps the sort keys of the session by
 * the slot of the filter of the search before it sorts by score (unless the
 * session is already sorted by score), and the slot-cleared listeners of
 * {@link FilterStateService} give them back. The keys show in the result set
 * of the refresh that follows a clear, as the legacy {@code updateFileListing}
 * follows it.
 *
 * <p>
 * No case: the engine is a double that ignores the filters and records the
 * sorts, as in {@code SearchServiceNearLiveTest}, whose T164 tests cover how
 * the sort keys of the session follow each new result set.
 */
class SearchServiceScoreSortTest {

    private static final Path CASE = Path.of("case-score-sort");
    private static final String NAME = "name";
    private static final String SIZE = "size";
    private static final String SCORE = ResultSorter.FIELD_SCORE;
    private static final List<String> SLOTS = List.of(FilterStateService.SIMILAR_IMAGES,
            FilterStateService.SIMILAR_FACES);

    /** The score leg of a similarity filter (the double ignores it). */
    private static final IResultSetFilter SIMILAR = result -> result;

    /** The candidate query of the similar images filter. */
    private static final Query CANDIDATES = new TermQuery(new Term("similarity", "candidates"));

    private FakeSessionManager sessions;
    private FilterStateService filters;
    private SortEngine engine;
    private SearchService search;
    private CaseSession session;

    /** Generations published with {@code results/CHANGED}, in order. */
    private final List<Long> published = new CopyOnWriteArrayList<>();

    /**
     * Engine double: a search returns two new items; a sort returns a copy of
     * its rows and is recorded as "field asc" or "field desc".
     */
    static final class SortEngine implements SearchService.ResultEngine {

        final List<String> sorts = new CopyOnWriteArrayList<>();
        private final AtomicInteger nextId = new AtomicInteger();

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            IItemId[] ids = { new ItemId(0, nextId.getAndIncrement()), new ItemId(0, nextId.getAndIncrement()) };
            return new MultiSearchResult(ids, new float[ids.length]);
        }

        @Override
        public MultiSearchResult sort(IPEDMultiSource source, MultiSearchResult result, String field,
                boolean ascending) {
            sorts.add(field + (ascending ? " asc" : " desc"));
            return result.clone();
        }

        String lastSort() {
            return sorts.isEmpty() ? null : sorts.get(sorts.size() - 1);
        }
    }

    @BeforeEach
    void openSession() {
        sessions = new FakeSessionManager();
        // the filters first: their session listener clears them when the case closes
        filters = new FilterStateService(sessions);
        engine = new SortEngine();
        search = new SearchService(sessions, filters, engine, SearchService.MAX_RESORTED_ROWS, (topic, data) -> {
            if (UiEventTopics.RESULTS_CHANGED.equals(topic)) {
                published.add((Long) data);
            }
        });
        session = sessions.openSession(CASE, FakeSessionManager.emptySource());
        search.runSearch("");
    }

    /** What File > Open Case does with the same case: the session closes and opens again, listed. */
    private void reopen() {
        sessions.close();
        session = sessions.openSession(CASE, FakeSessionManager.emptySource());
        search.runSearch("");
    }

    /**
     * A similarity search with its filter in {@code slot}, as the
     * {@code SimilarityActions} run it: the filter, then the refresh by score.
     */
    private ResultSet similar(String slot) {
        if (FilterStateService.SIMILAR_IMAGES.equals(slot)) {
            filters.setQueryFilter(slot, CANDIDATES, "similar images");
        }
        filters.setResultSetFilter(slot, SIMILAR, slot);
        return search.refreshByScore(session, slot);
    }

    /** The clear of the filters panel: the slot, then the listing (legacy {@code updateFileListing}). */
    private ResultSet clear(String slot) {
        ResultSet before = search.getCurrent();
        filters.clear(slot);
        assertSame(before, search.getCurrent(), "a clear installs nothing by itself");
        return search.refresh();
    }

    private static void assertSortedBy(String field, boolean ascending, ResultSet listed, String message) {
        assertEquals(field, listed.sortField(), message + ": sort field");
        assertEquals(ascending, listed.sortAscending(), message + ": sort direction");
        assertFalse(listed.fromSort(), message + ": a result set of a query is not a sort");
    }

    private static void assertEngineOrder(ResultSet listed, String message) {
        assertNull(listed.sortField(), message + ": the engine order");
        assertSame(listed.engineOrder(), listed.result(), message + ": the rows of the engine");
    }

    /**
     * Sorted by name, a similarity search lists by score, best first, in one
     * result set, and clearing its filter gives the name sort back.
     */
    @Test
    void clearingTheFilterGivesBackTheSortOfBefore() {
        for (String slot : SLOTS) {
            search.sortBy(NAME, true);
            int changes = published.size();

            ResultSet byScore = similar(slot);
            assertSortedBy(SCORE, false, byScore, slot + " search");
            assertEquals(SCORE + " desc", engine.lastSort(), slot + ": the rows sorted by score, best first");
            assertSame(byScore, search.getCurrent());
            assertEquals(List.of(byScore.generation()), published.subList(changes, published.size()),
                    slot + ": a single results/CHANGED");

            assertSortedBy(NAME, true, clear(slot), slot + " cleared");
            assertSortedBy(NAME, true, search.refresh(), slot + " cleared, next refresh");
            reopen();
        }
    }

    /** A sort chosen while the filter is on stays when it is cleared. */
    @Test
    void aSortChosenDuringTheFilterStays() {
        for (String slot : SLOTS) {
            search.sortBy(NAME, true);
            similar(slot);
            search.sortBy(SIZE, false);

            assertSortedBy(SIZE, false, clear(slot), slot + " cleared");
            reopen();
        }
    }

    /** In the engine order before the search, the engine order comes back. */
    @Test
    void withoutASortTheEngineOrderComesBack() {
        for (String slot : SLOTS) {
            assertEngineOrder(search.getCurrent(), slot + " before the search");
            assertSortedBy(SCORE, false, similar(slot), slot + " search");

            assertEngineOrder(clear(slot), slot + " cleared");
            assertEngineOrder(search.refresh(), slot + " cleared, next refresh");
            reopen();
        }
    }

    /** Still sorted by score, in either direction (the header clicked again): the sort of before comes back. */
    @Test
    void theScoreInEitherDirectionGivesTheSortBack() {
        for (String slot : SLOTS) {
            search.sortBy(NAME, false);
            similar(slot);
            search.sortBy(SCORE, true);

            assertSortedBy(NAME, false, clear(slot), slot + " cleared");
            reopen();
        }
    }

    /**
     * Already sorted by score, the search keeps that sort, in its direction,
     * and keeps no keys: clearing the filter changes nothing.
     */
    @Test
    void alreadySortedByScoreTheSortStays() {
        for (String slot : SLOTS) {
            search.sortBy(SCORE, true);
            assertSortedBy(SCORE, true, similar(slot), slot + " search");

            assertSortedBy(SCORE, true, clear(slot), slot + " cleared");
            reopen();
        }
    }

    /**
     * A second search of the same slot while it is still sorted by score keeps
     * the keys of before the first; sorted by another column, it keeps that
     * column in their place.
     */
    @Test
    void aSecondSearchKeepsTheKeysOfBeforeTheFirst() {
        for (String slot : SLOTS) {
            search.sortBy(NAME, true);
            similar(slot);
            similar(slot);
            assertSortedBy(NAME, true, clear(slot), slot + " searched twice, cleared");

            similar(slot);
            search.sortBy(SIZE, true);
            assertSortedBy(SCORE, false, similar(slot), slot + " searched again after a sort by size");
            assertSortedBy(SIZE, true, clear(slot), slot + " cleared");
            reopen();
        }
    }

    /**
     * Each slot keeps its own keys: a search of one slot while the other one
     * sorts by score keeps nothing, and the clear that finds the session
     * still sorted by score gives back the keys of before the first search.
     */
    @Test
    void eachSlotKeepsItsOwnKeys() {
        search.sortBy(NAME, true);
        similar(FilterStateService.SIMILAR_IMAGES);
        similar(FilterStateService.SIMILAR_FACES);
        assertSortedBy(SCORE, false, clear(FilterStateService.SIMILAR_FACES), "faces cleared first");
        assertSortedBy(NAME, true, clear(FilterStateService.SIMILAR_IMAGES), "images cleared next");
        reopen();

        search.sortBy(NAME, true);
        similar(FilterStateService.SIMILAR_FACES);
        similar(FilterStateService.SIMILAR_IMAGES);
        assertSortedBy(SCORE, false, clear(FilterStateService.SIMILAR_IMAGES), "images cleared first");
        assertSortedBy(NAME, true, clear(FilterStateService.SIMILAR_FACES), "faces cleared next");
    }

    /**
     * Clear all (the filters panel, the legacy clear button) clears the
     * similar images before the similar faces, as the legacy filterers: with
     * both on, the session gets back the keys of before the first search.
     */
    @Test
    void clearAllGivesBackTheKeysOfBeforeTheFirstSearch() {
        search.sortBy(NAME, true);
        similar(FilterStateService.SIMILAR_FACES);
        similar(FilterStateService.SIMILAR_IMAGES);
        filters.clearAll();
        assertSortedBy(NAME, true, search.refresh(), "faces then images, all cleared");
        reopen();

        // the images kept the name, the faces the size chosen in between:
        // the images are cleared first and give the name back, and the faces
        // find the session sorted by name and keep it (as the legacy clear)
        search.sortBy(NAME, true);
        similar(FilterStateService.SIMILAR_IMAGES);
        search.sortBy(SIZE, true);
        similar(FilterStateService.SIMILAR_FACES);
        filters.clearAll();
        assertSortedBy(NAME, true, search.refresh(), "images, size, faces, all cleared");
    }

    /** A {@code null} filter that empties the slot clears it too. */
    @Test
    void aNullFilterThatEmptiesTheSlotGivesTheSortBack() {
        search.sortBy(NAME, true);
        similar(FilterStateService.SIMILAR_IMAGES);
        filters.setQueryFilter(FilterStateService.SIMILAR_IMAGES, null, null);
        assertSortedBy(SCORE, false, search.refresh(), "the score leg is still on");
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, null, null);
        assertSortedBy(NAME, true, search.refresh(), "images emptied");

        similar(FilterStateService.SIMILAR_FACES);
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, null, null);
        assertSortedBy(NAME, true, search.refresh(), "faces emptied");
    }

    /**
     * A filter cleared before the search refreshed (the filters panel cleared
     * it meanwhile): the refresh keeps the sort of the session and keeps
     * nothing.
     */
    @Test
    void aFilterClearedBeforeTheRefreshKeepsTheSort() {
        search.sortBy(NAME, true);
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, SIMILAR, "faces");
        filters.clear(FilterStateService.SIMILAR_FACES);
        assertSortedBy(NAME, true, search.refreshByScore(session, FilterStateService.SIMILAR_FACES),
                "refreshed without its filter");

        search.sortBy(SIZE, true);
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, SIMILAR, "faces");
        assertSortedBy(SIZE, true, clear(FilterStateService.SIMILAR_FACES), "nothing kept");
    }

    /**
     * The kept keys belong to the session: closing it drops them, and a
     * search of a session that is gone neither sorts nor keeps anything.
     */
    @Test
    void theKeptKeysBelongToTheSession() {
        search.sortBy(NAME, true);
        similar(FilterStateService.SIMILAR_IMAGES);
        CaseSession closed = session;
        reopen();
        assertEngineOrder(search.getCurrent(), "the reopened case");
        assertFalse(filters.hasFilters(), "closing the case clears the filters");

        search.sortBy(SIZE, true);
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, SIMILAR, "images");
        int changes = published.size();
        assertThrows(SessionClosedException.class,
                () -> search.refreshByScore(closed, FilterStateService.SIMILAR_IMAGES));
        assertEquals(changes, published.size(), "nothing installed for a session that is gone");
        assertSortedBy(SIZE, true, clear(FilterStateService.SIMILAR_IMAGES), "nothing kept");
    }

    /**
     * The slot-cleared listeners of the filters: each slot that loses its
     * last filter, once, before the change listeners; the slots of the
     * similar images (with a query leg) before those of the similar faces in
     * a clear all, whatever the order they were set in.
     */
    @Test
    void theSlotClearedListenersHearEachSlotThatLostItsFilter() {
        FilterStateService slots = new FilterStateService();
        List<String> heard = new CopyOnWriteArrayList<>();
        Runnable stop = slots.addSlotClearedListener(slot -> heard.add("cleared " + slot));
        slots.addChangeListener(() -> heard.add("changed"));

        slots.clear(FilterStateService.SIMILAR_FACES);
        assertEquals(List.of(), heard, "an empty slot is not cleared");

        slots.setQueryFilter(FilterStateService.SIMILAR_IMAGES, CANDIDATES, "images");
        slots.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, SIMILAR, "images");
        heard.clear();
        slots.clear(FilterStateService.SIMILAR_IMAGES);
        assertEquals(List.of("cleared " + FilterStateService.SIMILAR_IMAGES, "changed"), heard,
                "both legs, one clear");

        slots.setQueryFilter(FilterStateService.SIMILAR_IMAGES, CANDIDATES, "images");
        slots.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, SIMILAR, "images");
        heard.clear();
        slots.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, null, null);
        assertEquals(List.of("changed"), heard, "the query leg is still on");
        heard.clear();
        slots.setQueryFilter(FilterStateService.SIMILAR_IMAGES, null, null);
        assertEquals(List.of("cleared " + FilterStateService.SIMILAR_IMAGES, "changed"), heard,
                "the last leg taken out");

        slots.setResultSetFilter(FilterStateService.SIMILAR_FACES, SIMILAR, "faces");
        slots.setResultSetFilter(FilterStateService.DUPLICATES, SIMILAR, "duplicates");
        slots.setQueryFilter(FilterStateService.SIMILAR_IMAGES, CANDIDATES, "images");
        slots.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, SIMILAR, "images");
        heard.clear();
        slots.clearAll();
        assertEquals(List.of("cleared " + FilterStateService.SIMILAR_IMAGES,
                "cleared " + FilterStateService.SIMILAR_FACES, "cleared " + FilterStateService.DUPLICATES, "changed"),
                heard, "clear all");

        slots.setResultSetFilter(FilterStateService.SIMILAR_FACES, SIMILAR, "faces");
        heard.clear();
        slots.without(FilterStateService.DUPLICATES).clear(FilterStateService.SIMILAR_FACES);
        assertEquals(List.of(), heard, "a detached copy notifies nobody");

        stop.run();
        slots.clear(FilterStateService.SIMILAR_FACES);
        assertEquals(List.of("changed"), heard, "unsubscribed");
    }
}
