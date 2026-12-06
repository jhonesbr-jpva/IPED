package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.IPEDSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.ResultSet;

/**
 * Multicase filter parity legs (task T158, FR-002, inventory BU-05): every leg
 * of {@link FilterParityTest} runs again on one session over two cases, opened
 * like {@code iped-ui -multicases} opens them ({@code -Dcase.dir} first, then
 * {@code -Dcase.dir2}), against the engine code paths of the current UI over
 * the same {@code IPEDMultiSource}. The legs below check what is specific to a
 * multicase: both cases are in the session, in the given order, and a filter
 * keeps items of both of them.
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
                    BookmarkFilters.selection(source, Set.of(name), false), name);
            ResultSet result = searchService.runSearch("");
            Set<String> rcpKeys = itemKeys(result.result());

            assertEquals(members.size(), engineKeys.size(), "the engine filter must keep every member");
            assertEquals(engineKeys, rcpKeys, "bookmark selection filter diverged from the engine filter");
        } finally {
            source.getMultiBookmarks().delBookmark(name);
        }
    }
}
