package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.IPEDSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineAggregator.Counts;
import iped.rcp.core.timeline.TimelineAggregator.Request;

/**
 * Multicase filter parity legs (task T158, FR-002, inventory BU-05): every leg
 * of {@link FilterParityTest} runs again on one session over two cases, opened
 * like {@code iped-ui -multicases} opens them ({@code -Dcase.dir} first, then
 * {@code -Dcase.dir2}), against the engine code paths of the current UI over
 * the same {@code IPEDMultiSource}. The legs below check what is specific to a
 * multicase: both cases are in the session, in the given order, a filter
 * keeps items of both of them, and the time chart of the SWT timeline counts
 * the items of both of them.
 *
 * <p>
 * Not a surefire test class (its name matches no surefire pattern):
 * {@link MulticaseFilterParityTest} runs it in a child JVM where this
 * multicase is the first case session, as in the product started with
 * {@code -multicases}. In the JVM the tests of this module share, the
 * single-case sessions of the other classes come first, and the engine then
 * maps the items of the second case to documents of the first (gap of the
 * runtime switch into a multicase, see {@link MulticaseLuceneIdTest}).
 *
 * <p>
 * Skipped without {@code -Dcase.dir2}. The harness runs it on two copies of
 * the same case: the counts of each case are then the same, and a leg that
 * reads the index documents of the items (the metadata facets) cannot tell the
 * documents of one copy from the ones of the other. That the items of every
 * case map to their own documents is checked by {@link MulticaseLuceneIdTest}.
 */
class MulticaseFilterLegs extends FilterParityTest {

    @Override
    List<Path> caseDirs() {
        List<Path> caseDirs = new ArrayList<>(super.caseDirs());
        String caseDir2 = System.getProperty("case.dir2");
        assumeTrue(caseDir2 != null && !caseDir2.isBlank(), "-Dcase.dir2 not set, skipping multicase filter parity");
        caseDirs.add(Path.of(caseDir2));
        return caseDirs;
    }

    @Test
    void theSessionListsTheItemsOfBothCases() throws Exception {
        List<Path> expected = caseDirs();
        List<Path> opened = session.getCasePaths();
        assertEquals(expected.size(), opened.size(), "the session must open every case of the list");
        for (int i = 0; i < expected.size(); i++) {
            assertTrue(Files.isSameFile(expected.get(i), opened.get(i)),
                    "case " + i + " of the session is " + opened.get(i) + ", expected " + expected.get(i));
        }

        // the match-all listing holds the items of every case, as each case
        // alone lists them (engine path of the current UI per atomic case)
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        assertEquals(total, all.getLength());
        long[] perSource = new long[source.getAtomicSources().size()];
        for (IItemId item : all.getIterator()) {
            perSource[item.getSourceId()]++;
        }
        long sum = 0;
        for (IPEDSource atomic : source.getAtomicSources()) {
            long alone = new IPEDSearcher(atomic, "").luceneSearch().getLength();
            assertTrue(alone > 0, "case " + atomic.getSourceId() + " has no items");
            assertEquals(alone, perSource[atomic.getSourceId()],
                    "items of case " + atomic.getSourceId() + " in the multicase listing diverged from the case alone");
            sum += alone;
        }
        assertEquals(total, sum, "the multicase listing must be the union of the cases");

        // the RCP listing of the multicase session gives the same total
        assertEquals(total, searchService.runSearch("").size());
    }

    @Test
    void bookmarkSelectionKeepsTheItemsOfBothCases() throws Exception {
        String name = "T158 filtro multicaso temporário";
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        Set<IItemId> members = new LinkedHashSet<>();
        int[] taken = new int[source.getAtomicSources().size()];
        for (IItemId item : all.getIterator()) {
            if (taken[item.getSourceId()] < 3) {
                taken[item.getSourceId()]++;
                members.add(item);
            }
        }
        for (int sourceId = 0; sourceId < taken.length; sourceId++) {
            assumeTrue(taken[sourceId] == 3, "case " + sourceId + " too small for the bookmark leg");
        }
        // in-memory only: no saveState() is invoked, the case dirs are untouched
        source.getMultiBookmarks().newBookmark(name);
        try {
            source.getMultiBookmarks().addBookmark(members, name);

            // engine path of the current UI: the bookmark filter over the listing
            Set<String> engineKeys = itemKeys(source.getMultiBookmarks().filterBookmarks(all, Set.of(name)));

            filterState.setResultSetFilter(FilterStateService.BOOKMARKS,
                    BookmarkFilters.selection(Set.of(name), false), name);
            ResultSet result = searchService.runSearch("");
            Set<String> rcpKeys = itemKeys(result.result());

            assertEquals(members.size(), engineKeys.size(), "the engine filter must keep every member");
            assertEquals(engineKeys, rcpKeys, "bookmark selection filter diverged from the engine filter");
        } finally {
            source.getMultiBookmarks().delBookmark(name);
        }
    }

    /**
     * The counts of the time chart of the SWT timeline over the multicase
     * (task T141; wave 5 integration, 2026-12-18, finding of the cross-lane
     * audit): the core ({@link TimelineAggregator}) reads the events of the
     * items through the leaf reader of the multicase, with the ords of every
     * case merged, and the documents of the items through {@code getLuceneId};
     * for one request its counts are the sum of the brute-force counts of each
     * case over its own index ({@link TimelineOracle}).
     */
    @Test
    void theTimeChartCountsTheItemsOfBothCases() throws Exception {
        searchService.runSearch("");
        Base base = TimelineAggregator.base(manager, searchService, filterState);
        TimelineAggregator aggregator = new TimelineAggregator(manager);
        Counts counts;
        try {
            counts = aggregator.count(base,
                    Request.of(TimePeriodUnit.DAY, ZoneId.of("UTC"), Locale.forLanguageTag("pt-BR"), null), null);
        } finally {
            aggregator.dispose();
        }
        assumeTrue(!counts.isEmpty(), "the cases have no item with a time stamp");

        // each case: the documents of its items in the listing, in its own index
        List<IPEDSource> cases = source.getAtomicSources();
        BitSet[] docs = new BitSet[cases.size()];
        for (int sourceId = 0; sourceId < docs.length; sourceId++) {
            docs[sourceId] = new BitSet();
        }
        MultiSearchResult rows = base.result();
        for (int i = 0; i < rows.getLength(); i++) {
            IItemId item = rows.getItem(i);
            docs[item.getSourceId()].set(cases.get(item.getSourceId()).getLuceneId(item.getId()));
        }
        Map<String, Map<Long, Integer>> expected = new TreeMap<>();
        for (int sourceId = 0; sourceId < docs.length; sourceId++) {
            assertTrue(docs[sourceId].cardinality() > 0, "case " + sourceId + " has no item in the listing");
            Map<String, Map<Long, Integer>> alone = TimelineOracle.Values
                    .of(cases.get(sourceId).getLeafReader(), docs[sourceId])
                    .counts(TimePeriodUnit.DAY, ZoneId.of("UTC"), DayOfWeek.SUNDAY, Long.MIN_VALUE, Long.MAX_VALUE);
            alone.forEach((event, periods) -> periods.forEach((period, count) -> expected
                    .computeIfAbsent(event, e -> new TreeMap<>()).merge(period, count, Integer::sum)));
        }
        Map<String, Map<Long, Integer>> counted = new TreeMap<>();
        counts.byEvent().forEach((event, periods) -> counted.put(event, new TreeMap<>(periods)));
        assertEquals(expected, counted,
                "the counts of the time chart over the multicase must be the sum of the counts of each case");
        System.out.println("T141 multicase: the counts of Day over " + counts.items() + " items of "
                + cases.size() + " cases equal the sum of the counts of each case alone");
    }
}
