package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.data.IIPEDSource;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.lucene.SlowCompositeReaderWrapper;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.FakeSessionManager;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T153 (inventory TB-08, decision DS-07(k) of the user, 2026-12-08): the
 * sort keys of the session follow the timeline view of the results table, as
 * the legacy {@code TimelineListener.updateSortingColumn} does
 * ({@code TimelineListener.java:71-96}). Turning the view on sorts by the time
 * stamp, oldest first, unless the session is already sorted by it, and keeps
 * the keys it replaced; turning it off gives them back while the time stamp
 * is still the first key, and forgets them either way. "Clear all filters"
 * turns the view off without a listing of its own
 * ({@link SearchService#clearTimelineView()}, legacy
 * {@code TimelineListener.clearFilter}), its refresh lists with the keys given
 * back, and a case close forgets them. The listeners of the mode (the toggle of
 * the table) hear of each change.
 *
 * <p>
 * No case: the engine is a double that returns no row and records the sorts
 * (the expansion of the timeline view reads an index of one document without
 * time stamps), as in {@code SearchServiceScoreSortTest}. The SWTBot side, on
 * the case copy, is {@code TimelineTableViewTest}.
 */
class SearchServiceTimelineSortTest {

    private static final Path CASE = Path.of("case-timeline-sort");
    private static final String NAME = BasicProps.NAME;
    private static final String SIZE = BasicProps.LENGTH;
    private static final String TIME_STAMP = BasicProps.TIMESTAMP;

    /** The score leg of a similarity filter (the double ignores it). */
    private static final IResultSetFilter SIMILAR = result -> result;

    private Directory directory;
    private DirectoryReader reader;
    private FakeSessionManager sessions;
    private FilterStateService filters;
    private SortEngine engine;
    private SearchService search;
    private CaseSession session;

    /** Generations published with {@code results/CHANGED}, in order. */
    private final List<Long> published = new CopyOnWriteArrayList<>();

    /** Engine double: a search returns no row; a sort returns a copy of its rows and is recorded. */
    static final class SortEngine implements SearchService.ResultEngine {

        final List<String> sorts = new CopyOnWriteArrayList<>();
        final AtomicInteger searches = new AtomicInteger();

        @Override
        public MultiSearchResult search(IPEDMultiSource source, String queryText) {
            searches.incrementAndGet();
            return new MultiSearchResult(new IItemId[0], new float[0]);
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
    void openSession() throws IOException {
        directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            Document document = new Document();
            document.add(new StringField(BasicProps.NAME, "no time stamp", Field.Store.NO));
            writer.addDocument(document);
        }
        reader = DirectoryReader.open(directory);
        sessions = new FakeSessionManager();
        // the filters first: their session listener clears them when the case closes
        filters = new FilterStateService(sessions);
        engine = new SortEngine();
        search = new SearchService(sessions, filters, engine, SearchService.MAX_RESORTED_ROWS, (topic, data) -> {
            if (UiEventTopics.RESULTS_CHANGED.equals(topic)) {
                published.add((Long) data);
            }
        });
        reopen();
    }

    @AfterEach
    void closeIndex() throws IOException {
        sessions.close();
        reader.close();
        directory.close();
    }

    /** What File > Open Case does with the same case: the session closes and opens again, listed. */
    private void reopen() throws IOException {
        sessions.close();
        session = sessions.openSession(CASE, sourceOf(reader));
        search.runSearch("");
    }

    /**
     * A source over {@code reader} whose leaf reader the timeline expansion
     * reads: no document has time stamps, so the view lists no row. Also used
     * by {@code SearchServiceConcurrentListingsTest} (task T222).
     */
    static IPEDMultiSource sourceOf(IndexReader reader) throws IOException {
        LeafReader leaf = SlowCompositeReaderWrapper.wrap(reader);
        return new IPEDMultiSource(new ArrayList<IIPEDSource>()) {
            @Override
            public void init() {
                // nothing to open: no atomic sources, no configuration loaded
            }

            @Override
            public IndexReader getReader() {
                return reader;
            }

            @Override
            public LeafReader getAtomicReader() {
                return leaf;
            }
        };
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

    /** The result sets published since {@code from} events had been published. */
    private List<Long> publishedSince(int from) {
        return published.subList(from, published.size());
    }

    /**
     * Sorted by name, turning the view on lists sorted by the time stamp,
     * oldest first, in one result set, and turning it off gives the name sort
     * back, in one result set too.
     */
    @Test
    void turningTheViewOnSortsByTheTimeStampAndOffGivesTheSortBack() {
        search.sortBy(NAME, true);
        int changes = published.size();

        ResultSet on = search.setTimelineView(true);
        assertTrue(search.isTimelineView());
        assertSortedBy(TIME_STAMP, true, on, "view on");
        assertEquals(TIME_STAMP + " asc", engine.lastSort(), "the rows sorted by the time stamp, oldest first");
        assertEquals(List.of(on.generation()), publishedSince(changes), "a single results/CHANGED");

        changes = published.size();
        ResultSet off = search.setTimelineView(false);
        assertFalse(search.isTimelineView());
        assertSortedBy(NAME, true, off, "view off");
        assertEquals(NAME + " asc", engine.lastSort());
        assertEquals(List.of(off.generation()), publishedSince(changes), "a single results/CHANGED");
        assertSortedBy(NAME, true, search.refresh(), "view off, next refresh");
    }

    /** A sort chosen while the view is on stays when the view goes off. */
    @Test
    void aSortChosenWhileTheViewIsOnStays() {
        search.sortBy(NAME, true);
        search.setTimelineView(true);
        search.sortBy(SIZE, false);

        assertSortedBy(SIZE, false, search.setTimelineView(false), "view off");
        assertSortedBy(SIZE, false, search.refresh(), "view off, next refresh");
    }

    /** In the engine order before the view, the engine order comes back. */
    @Test
    void withoutASortTheEngineOrderComesBack() {
        assertEngineOrder(search.getCurrent(), "before the view");
        assertSortedBy(TIME_STAMP, true, search.setTimelineView(true), "view on");

        assertEngineOrder(search.setTimelineView(false), "view off");
        assertEngineOrder(search.refresh(), "view off, next refresh");
    }

    /**
     * Already sorted by the time stamp, in either direction, the view keeps
     * that sort and keeps no keys: turning it off changes nothing.
     */
    @Test
    void alreadySortedByTheTimeStampTheSortStays() throws IOException {
        for (boolean ascending : new boolean[] { true, false }) {
            search.sortBy(NAME, true);
            search.sortBy(TIME_STAMP, ascending);
            assertSortedBy(TIME_STAMP, ascending, search.setTimelineView(true), "view on");
            assertSortedBy(TIME_STAMP, ascending, search.setTimelineView(false), "view off");
            reopen();
        }
    }

    /** Sorted by the time stamp again (the header clicked) while the view is on: the sort of before comes back. */
    @Test
    void theTimeStampInEitherDirectionGivesTheSortBack() {
        search.sortBy(NAME, false);
        search.setTimelineView(true);
        search.sortBy(TIME_STAMP, false);

        assertSortedBy(NAME, false, search.setTimelineView(false), "view off");
    }

    /**
     * "Clear all filters": the view goes off without a listing of its own,
     * and the refresh that follows lists without it, with the sort given
     * back, in a single result set.
     */
    @Test
    void clearingAllTheFiltersTurnsTheViewOffInTheSameListing() {
        search.sortBy(NAME, true);
        ResultSet on = search.setTimelineView(true);
        int changes = published.size();
        int searches = engine.searches.get();

        assertTrue(search.clearTimelineView(), "the view was on");
        assertFalse(search.isTimelineView());
        assertSame(on, search.getCurrent(), "nothing is listed by the clear itself");
        assertEquals(List.of(), publishedSince(changes), "no results/CHANGED of its own");
        assertEquals(searches, engine.searches.get(), "no query of its own");

        ResultSet listed = search.refresh();
        assertSortedBy(NAME, true, listed, "the refresh of the clear");
        assertEquals(List.of(listed.generation()), publishedSince(changes), "a single listing");
        assertFalse(search.clearTimelineView(), "the view is off already");
    }

    /**
     * The clear-all of the legacy clears the similarity filterers before the
     * timeline listener ({@code App.java:848-852}): sorted by name, a
     * similarity search sorts by score, the view by the time stamp, and the
     * clear of the slot finds the session sorted by the time stamp (it forgets
     * the name), so the view gives back the score, as the legacy does.
     */
    @Test
    void theSimilarityFiltersAreClearedBeforeTheView() {
        search.sortBy(NAME, true);
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, SIMILAR, "similar images");
        assertSortedBy(ResultSorter.FIELD_SCORE, false,
                search.refreshByScore(session, FilterStateService.SIMILAR_IMAGES), "similarity search");
        search.setTimelineView(true);

        filters.clearAll();
        search.clearTimelineView();
        assertSortedBy(ResultSorter.FIELD_SCORE, false, search.refresh(), "everything cleared");
    }

    /** A case close forgets the kept keys with the view. */
    @Test
    void closingTheSessionForgetsTheKeptKeys() throws IOException {
        search.sortBy(NAME, true);
        search.setTimelineView(true);
        reopen();
        assertFalse(search.isTimelineView(), "the view is off in the case opened next");
        assertEngineOrder(search.getCurrent(), "the case opened next");

        // sorted by the time stamp, the view keeps nothing: had the name kept
        // before the close stayed, turning the view off would give it back
        search.sortBy(TIME_STAMP, true);
        search.setTimelineView(true);
        assertSortedBy(TIME_STAMP, true, search.setTimelineView(false), "view off in the case opened next");
    }

    /** The listeners of the mode hear of each change, from any of the ways to change it. */
    @Test
    void theListenersHearEachChangeOfTheMode() throws IOException {
        AtomicInteger heard = new AtomicInteger();
        Runnable stop = search.addTimelineViewListener(heard::incrementAndGet);

        search.setTimelineView(true);
        assertEquals(1, heard.get(), "on");
        search.setTimelineView(true);
        assertEquals(1, heard.get(), "no change, no word");
        search.setTimelineView(false);
        assertEquals(2, heard.get(), "off");
        search.clearTimelineView();
        assertEquals(2, heard.get(), "already off");
        search.setTimelineView(true);
        search.clearTimelineView();
        assertEquals(4, heard.get(), "on, then off by the clear of all filters");
        search.setTimelineView(true);
        sessions.close();
        assertEquals(6, heard.get(), "on, then off by the close of the case");

        stop.run();
        reopen();
        search.setTimelineView(true);
        assertEquals(6, heard.get(), "no word after the listening stopped");
    }
}
