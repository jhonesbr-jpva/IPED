package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.ResultSorter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Search parity harness (task T015, US1, SC-001/FR-006): counts returned by
 * the new UI search path ({@code SearchService}) must equal the engine
 * baseline used by the current UI ({@code IPEDSearcher.multiSearch()} without
 * UI filters, the exact code path of {@code CaseSearcherFilter}).
 *
 * <p>
 * Requires {@code -Dcase.dir=<reference-case>}; the multicase scenario
 * (FR-002) additionally requires {@code -Dcase.dir2=<second-case>} and is
 * skipped without it. Skipping keeps CI green without case data.
 */
class SearchParityTest {

    /**
     * Query set frozen for the parity baseline (parity-inventory.md, area
     * "busca"): match-all, term, field, range, boolean and phrase syntax.
     */
    private static final String[] PARITY_QUERIES = {
            "",
            "*",
            "a",
            BasicProps.NAME + ":a*",
            BasicProps.LENGTH + ":[0 TO 1000]",
            BasicProps.ISDIR + ":true",
            "category:\"Other files\" OR " + BasicProps.NAME + ":*.txt",
            BasicProps.NAME + ":(a AND NOT b)",
    };

    private static ICaseSessionManager manager;
    private static CaseSession session;
    private static SearchService searchService;

    @BeforeAll
    static void openCase() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping search parity tests");
        manager = new CaseSessionService();
        session = manager.open(List.of(Path.of(caseDir)));
        searchService = new SearchService(manager);
    }

    @AfterAll
    static void closeCase() {
        if (manager != null) {
            manager.close();
        }
    }

    @Test
    void countsMatchEngineBaseline() throws Exception {
        for (String query : PARITY_QUERIES) {
            long baseline = baselineCount(session, query);
            long uiCount = searchService.count(query);
            assertEquals(baseline, uiCount, "count diverged from engine baseline for query: " + query);
        }
    }

    @Test
    void resultSetMatchesCountAndPaging() throws Exception {
        for (String query : PARITY_QUERIES) {
            long count = searchService.count(query);
            List<ItemId> all = searchService.search(query, 0, Integer.MAX_VALUE);
            assertEquals(count, all.size(), "search() size diverged from count() for query: " + query);

            // paging concatenation must reproduce the full result, in order
            List<ItemId> paged = new ArrayList<>();
            int pageSize = Math.max(1, all.size() / 3);
            for (int offset = 0; offset < all.size(); offset += pageSize) {
                paged.addAll(searchService.search(query, offset, pageSize));
            }
            assertEquals(all, paged, "paged result diverged from full result for query: " + query);
        }
    }

    @Test
    void activeResultLifecycleAndSorting() throws Exception {
        ResultSet active = searchService.runSearch("*");
        assertNotNull(active.result());
        assertEquals(baselineCount(session, "*"), active.result().getLength());

        // engine-side sort (FR-007): same item set, new order, new generation
        ResultSet sorted = searchService.sortBy(BasicProps.NAME, true);
        assertEquals(active.result().getLength(), sorted.result().getLength(), "sorting must not change the item set");
        assertTrue(sorted.generation() > active.generation(), "sort must publish a new result generation");
        assertEquals(searchService.getCurrent().generation(), sorted.generation());

        ResultSet reversed = searchService.sortBy(BasicProps.NAME, false);
        assertEquals(sorted.result().getLength(), reversed.result().getLength());
        if (sorted.result().getLength() > 1) {
            assertEquals(sorted.result().getItem(0).getId(),
                    reversed.result().getItem(reversed.result().getLength() - 1).getId(),
                    "descending order must be the exact reverse of ascending");
        }
    }

    /**
     * T150 (inventory BU-04, US1 scenario 1): a case that was just opened
     * lists the same items as the legacy UI does when it loads a case
     * ({@code UICaseDataLoader}: {@code UICaseSearcherFilter} over a
     * {@code MatchAllDocsQuery}, no UI filter active yet), and a second
     * listing of the same session yields to the result set already listed.
     */
    @Test
    void initialListingMatchesTheLegacyListingOfALoadedCase() throws Exception {
        // a service of its own: nothing is listed in it yet
        SearchService listing = new SearchService(manager);
        ResultSet listed = listing.runInitialListing();
        assertNotNull(listed, "nothing was listed yet: the initial listing must install");
        assertEquals("", listed.queryText(), "the initial listing is the empty (match-all) query");
        long legacy = new IPEDSearcher(session.getSource(), new MatchAllDocsQuery()).multiSearch().getLength();
        assertTrue(legacy > 0, "the reference case must have items");
        assertEquals(legacy, listed.size(), "the initial listing diverged from the legacy listing of the case");
        assertSame(listed, listing.getCurrent());

        assertNull(listing.runInitialListing(), "a second listing must yield to the result set already listed");
        assertSame(listed, listing.getCurrent());
    }

    /**
     * T164 (TB-01): once a sort was chosen, the rows of a new search and of a
     * filter refresh arrive in the order of {@link ResultSorter} with the same
     * keys over the engine result of the same query (the sort this harness
     * compares with the legacy sorter in
     * {@link #activeResultLifecycleAndSorting()}; ties of the descending order
     * per DV-01), not marked as a sort, and keep the engine order of the query
     * (the order the automatic columns of T162 sample).
     */
    @Test
    void newResultsAreSortedByTheKeysOfTheLastSort() throws Exception {
        // a service of its own: the sort keys of the shared one stay untouched
        SearchService sorting = new SearchService(manager);
        String folders = BasicProps.ISDIR + ":true";
        String namesWithA = BasicProps.NAME + ":a*";
        sorting.runSearch(folders);
        ResultSet byName = sorting.sortBy(BasicProps.NAME, true);
        assertTrue(byName.fromSort(), "a click on a header is a sort");

        assertSortedByTheKeys(sorting.runSearch(namesWithA), namesWithA, BasicProps.NAME, true);
        assertSortedByTheKeys(sorting.refresh(), namesWithA, BasicProps.NAME, true);

        sorting.sortBy(BasicProps.LENGTH, false);
        assertSortedByTheKeys(sorting.runSearch(folders), folders, BasicProps.LENGTH, false);
        assertSortedByTheKeys(sorting.runSearch("a"), "a", BasicProps.LENGTH, false);
    }

    private static void assertSortedByTheKeys(ResultSet listed, String query, String field, boolean ascending)
            throws Exception {
        assertEquals(query, listed.queryText());
        assertFalse(listed.fromSort(), "a result set of a query is not a sort, even sorted");
        assertEquals(field, listed.sortField());
        assertEquals(ascending, listed.sortAscending());
        MultiSearchResult engine = new IPEDSearcher(session.getSource(), query).multiSearch();
        assertTrue(engine.getLength() > 1, "the reference case must have rows to sort for " + query);
        assertSameOrder("engine order of " + query, engine, listed.engineOrder());
        MultiSearchResult reference = ResultSorter.sort(session.getSource(), engine, field, ascending);
        assertSameOrder(query + " sorted by " + field + (ascending ? " ascending" : " descending"), reference,
                listed.result());
    }

    /**
     * T164 with the timeline view of the table (T081): a sort by the time
     * stamp chosen before the toggle reaches the rows of the view, one per
     * time stamp and event of an item, each in the order of its own time
     * stamp, as the legacy {@code RowComparator} sorts them
     * ({@code RowComparator.java:259-267}), and not the rows of each item
     * together; the rows are those of the expansion of the same query.
     */
    @Test
    void aTimeStampSortReachesTheTimelineViewRowByRow() throws Exception {
        SearchService sorting = new SearchService(manager);
        String folders = BasicProps.ISDIR + ":true";
        sorting.runSearch(folders);
        sorting.sortBy(BasicProps.TIMESTAMP, true);
        ResultSet timeline = sorting.setTimelineView(true);
        assertNotNull(timeline);
        assertFalse(timeline.fromSort(), "the timeline toggle refreshes the query");
        assertEquals(BasicProps.TIMESTAMP, timeline.sortField());
        assertTrue(timeline.sortAscending());

        MultiSearchResult expanded = new TimelineResults(session.getSource())
                .expandTimestamps(new IPEDSearcher(session.getSource(), folders).multiSearch());
        assertTrue(expanded.getLength() > 1, "the reference case must have time stamps of folders");
        assertSameOrder("engine order of the timeline view", expanded, timeline.engineOrder());
        assertEquals(expanded.getLength(), timeline.size());
        int previous = Integer.MIN_VALUE;
        for (int i = 0; i < timeline.size(); i++) {
            int ord = ((TimeItemId) timeline.result().getItem(i)).getTimeStampOrd();
            if (ord < previous) {
                fail("row " + i + " of the timeline view has the time stamp ordinal " + ord + " after " + previous);
            }
            previous = ord;
        }
    }

    private static void assertSameOrder(String message, MultiSearchResult expected, MultiSearchResult actual) {
        assertEquals(expected.getLength(), actual.getLength(), message + ": number of rows");
        for (int i = 0; i < expected.getLength(); i++) {
            IItemId want = expected.getItem(i);
            IItemId got = actual.getItem(i);
            if (want.getSourceId() != got.getSourceId() || want.getId() != got.getId()) {
                fail(message + ": row " + i + " holds " + got.getSourceId() + "/" + got.getId() + ", expected "
                        + want.getSourceId() + "/" + want.getId());
            }
        }
    }

    /**
     * T169 (inventory KB-08): the sorts that are in the order of a text, on
     * which the type-to-find of the results table depends, are those of the
     * legacy {@code RowComparator.isStringComparator}: the fields with sorted
     * or sorted-set doc values (names, categories, and also the file dates,
     * indexed as ISO text: divergence DV-49) and the bookmark names; never a
     * number, the score, the checked state or a field without doc values.
     */
    @Test
    void textSortsAreTheStringComparatorsOfTheLegacy() {
        for (String field : List.of(BasicProps.NAME, BasicProps.EXT, BasicProps.TYPE, BasicProps.PATH,
                BasicProps.CATEGORY, BasicProps.TIME_EVENT, BasicProps.CREATED, BasicProps.TIMESTAMP,
                ResultSorter.FIELD_BOOKMARK)) {
            assertTrue(ResultSorter.isTextSort(session.getSource(), field), field);
        }
        for (String field : List.of(BasicProps.LENGTH, ResultSorter.FIELD_SCORE, ResultSorter.FIELD_CHECKED,
                "t169:noSuchField")) {
            assertFalse(ResultSorter.isTextSort(session.getSource(), field), field);
        }
    }

    @Test
    void querySyntaxErrorIsUserPresentable() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> searchService.count("name:[unclosed TO"));
        assertNotNull(error.getMessage());
    }

    /**
     * T158 (FR-002, inventory BU-05): on a session over two cases, opened like
     * {@code iped-ui -multicases} opens them, the count of every query of the
     * frozen set equals the engine path of the current UI over the same
     * {@code IPEDMultiSource} and the sum of the counts of each case opened
     * alone, and the match-all listing holds exactly the items of each case.
     */
    @Test
    void multicaseCountsMatchSumOfSingles() throws Exception {
        String caseDir2 = System.getProperty("case.dir2");
        assumeTrue(caseDir2 != null && !caseDir2.isBlank(), "-Dcase.dir2 not set, skipping multicase parity");

        // single-case baselines, opened separately (current UI behavior for
        // each case alone)
        long[] single1 = baselineCounts(session);
        ICaseSessionManager manager2 = new CaseSessionService();
        CaseSession session2 = manager2.open(List.of(Path.of(caseDir2)));
        long[] single2;
        try {
            single2 = baselineCounts(session2);
        } finally {
            manager2.close();
        }

        // multicase session over both cases (FR-002)
        ICaseSessionManager multiManager = new CaseSessionService();
        CaseSession multiSession = multiManager.open(
                List.of(Path.of(System.getProperty("case.dir")), Path.of(caseDir2)));
        try {
            assertEquals(2, multiSession.getCasePaths().size());
            SearchService multiSearch = new SearchService(multiManager);
            for (int i = 0; i < PARITY_QUERIES.length; i++) {
                String query = PARITY_QUERIES[i];
                long count = multiSearch.count(query);
                assertEquals(baselineCount(multiSession, query), count,
                        "multicase count diverged from the engine baseline for query: " + query);
                assertEquals(single1[i] + single2[i], count,
                        "multicase count must equal the sum of the single-case counts for query: " + query);
            }

            // PARITY_QUERIES[0] is the match-all listing: every item belongs to
            // one of the two cases, as many as each case alone lists
            List<ItemId> all = multiSearch.search(PARITY_QUERIES[0], 0, Integer.MAX_VALUE);
            long first = all.stream().filter(item -> item.sourceId() == 0).count();
            long second = all.stream().filter(item -> item.sourceId() == 1).count();
            assertEquals(single1[0], first, "items of the first case in the multicase listing");
            assertEquals(single2[0], second, "items of the second case in the multicase listing");
            assertEquals(all.size(), first + second, "the multicase listing has items of other sources");
        } finally {
            multiManager.close();
        }
    }

    /** {@link #baselineCount} of every query of {@link #PARITY_QUERIES}, in order. */
    private static long[] baselineCounts(CaseSession caseSession) throws Exception {
        long[] counts = new long[PARITY_QUERIES.length];
        for (int i = 0; i < counts.length; i++) {
            counts[i] = baselineCount(caseSession, PARITY_QUERIES[i]);
        }
        return counts;
    }

    /**
     * The engine search path of the current UI (CaseSearcherFilter without
     * UI filters). The query text is passed verbatim: blank maps to
     * match-all inside QueryBuilder, exactly like the service under test
     * (note: "*" parses to a slightly different query than blank - both
     * sides must take the same path for the comparison to be meaningful).
     */
    private static long baselineCount(CaseSession caseSession, String query) throws Exception {
        IPEDSearcher searcher = new IPEDSearcher(caseSession.getSource(), query);
        MultiSearchResult result = searcher.multiSearch();
        return result.getLength();
    }
}
