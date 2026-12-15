package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.roaringbitmap.RoaringBitmap;

import iped.data.IItem;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.Category;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.MultiBitmapBookmarks;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.ImageSimilarityLowScoreFilter;
import iped.engine.search.ImageSimilarityScorer;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.SimilarDocumentSearch;
import iped.engine.task.index.IndexItem;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.properties.BasicProps;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.DefinedFilter;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.FilterTreeNode;
import iped.rcp.core.filters.SavedFiltersStore;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.RangeCount;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IQueryFilter;
import iped.viewers.api.IResultSetFilter;

/**
 * Filter/similarity parity harness (task T025, US2, SC-001/FR-010/FR-013/
 * FR-016): counts produced by the new UI filter composition
 * ({@code FilterStateService} + {@code SearchService}) must match the engine
 * code paths used by the current UI ({@code CaseSearcherFilter} +
 * {@code CategoryTreeListener}/{@code MetadataPanel}/{@code App} filterers).
 *
 * <p>
 * Requires {@code -Dcase.dir=<reference-case>} (skipped without it).
 * Similarity legs depend on optional processing features and are skipped via
 * assumptions when the reference case lacks the indexed fields.
 *
 * <p>
 * One test instance per class: the session is opened over
 * {@link #caseDirs()}, which {@link MulticaseFilterLegs} overrides to run every
 * leg again on a multicase session (task T158, FR-002).
 */
@TestInstance(Lifecycle.PER_CLASS)
class FilterParityTest {

    private ICaseSessionManager manager;
    CaseSession session;
    IPEDMultiSource source;
    FilterStateService filterState;
    SearchService searchService;
    long total;

    /**
     * The case folders the legs run on: {@code -Dcase.dir}, or an aborted
     * class (JUnit assumption) when it is not set.
     */
    List<Path> caseDirs() {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping filter parity tests");
        return List.of(Path.of(caseDir));
    }

    @BeforeAll
    void openCase() throws Exception {
        List<Path> caseDirs = caseDirs();
        manager = new CaseSessionService();
        session = manager.open(caseDirs);
        source = session.getSource();
        filterState = new FilterStateService(manager);
        searchService = new SearchService(manager, filterState);
        total = baselineCount(new IPEDSearcher(source, "").multiSearch());
    }

    @AfterEach
    void clearFilters() {
        if (filterState != null) {
            filterState.clearAll();
        }
    }

    @AfterAll
    void closeCase() {
        if (manager != null) {
            manager.close();
        }
    }

    // ------------------------------------------------------------------
    // Categories (FR-009/AR-02)
    // ------------------------------------------------------------------

    @Test
    void categoryFilterMatchesLegacyQueryPathAndTreeCounts() throws Exception {
        List<Category> categories = leafCategoriesWithItems(3);
        assumeTrue(!categories.isEmpty(), "case has no categorized items");

        for (Category category : categories) {
            filterState.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery(List.of(category)),
                    category.getName());
            ResultSet result = searchService.runSearch("");

            // legacy baseline 1: the count displayed on the category tree
            // (engine countNumItems, the number the user sees)
            assertEquals(category.getNumItems(), result.size(),
                    "category filter count diverged from the tree count for " + category.getName());

            // legacy baseline 2: CaseSearcherFilter composition (match-all
            // MUST category-term)
            assertEquals(baselineCount(composedBaseline("", categoryQuery(List.of(category)))), result.size(),
                    "category filter count diverged from the legacy composed query for " + category.getName());
        }
    }

    @Test
    void composedQueryFiltersMatchBooleanBaseline() throws Exception {
        List<Category> categories = leafCategoriesWithItems(1);
        assumeTrue(!categories.isEmpty(), "case has no categorized items");
        Category category = categories.get(0);
        String queryText = BasicProps.ISDIR + ":false";

        filterState.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery(List.of(category)),
                category.getName());
        ResultSet result = searchService.runSearch(queryText);

        assertEquals(baselineCount(composedBaseline(queryText, categoryQuery(List.of(category)))), result.size(),
                "query text AND category filter diverged from the boolean baseline");
    }

    // ------------------------------------------------------------------
    // Combined AND/OR/NOT tree (FR-016/FI-01)
    // ------------------------------------------------------------------

    @Test
    void combinedTreeAlgebraMatchesSetOperations() throws Exception {
        List<Category> categories = leafCategoriesWithItems(2);
        assumeTrue(categories.size() >= 2, "case needs two non-empty categories for the combined-tree leg");
        Category catA = categories.get(0);
        Category catB = categories.get(1);

        Set<String> setA = itemKeys(new IPEDSearcher(source, categoryQuery(List.of(catA))).multiSearch());
        Set<String> setB = itemKeys(new IPEDSearcher(source, categoryQuery(List.of(catB))).multiSearch());

        // OR
        FilterTreeNode or = FilterTreeNode.group(FilterTreeNode.Operand.OR);
        or.add(FilterTreeNode.leaf(queryFilter(categoryQuery(List.of(catA))), catA.getName()));
        or.add(FilterTreeNode.leaf(queryFilter(categoryQuery(List.of(catB))), catB.getName()));
        filterState.setCombinedTree(or);
        Set<String> union = new HashSet<>(setA);
        union.addAll(setB);
        assertEquals(union.size(), searchService.runSearch("").size(), "OR tree diverged from set union");

        // AND
        FilterTreeNode and = FilterTreeNode.group(FilterTreeNode.Operand.AND);
        and.add(FilterTreeNode.leaf(queryFilter(categoryQuery(List.of(catA))), catA.getName()));
        and.add(FilterTreeNode.leaf(queryFilter(categoryQuery(List.of(catB))), catB.getName()));
        filterState.setCombinedTree(and);
        Set<String> intersection = new HashSet<>(setA);
        intersection.retainAll(setB);
        assertEquals(intersection.size(), searchService.runSearch("").size(), "AND tree diverged from intersection");

        // NOT (negated leaf inside an AND group)
        FilterTreeNode not = FilterTreeNode.group(FilterTreeNode.Operand.AND);
        FilterTreeNode negated = FilterTreeNode.leaf(queryFilter(categoryQuery(List.of(catA))), catA.getName());
        negated.setNegated(true);
        not.add(negated);
        filterState.setCombinedTree(not);
        assertEquals(total - setA.size(), searchService.runSearch("").size(),
                "negated leaf diverged from set complement");

        // mixed leaf types: OR(result-set duplicates, query catA)
        FilterTreeNode mixed = FilterTreeNode.group(FilterTreeNode.Operand.OR);
        mixed.add(FilterTreeNode.leaf(SimilarityFilters.duplicates(source), "duplicates"));
        mixed.add(FilterTreeNode.leaf(queryFilter(categoryQuery(List.of(catA))), catA.getName()));
        filterState.setCombinedTree(mixed);
        Set<String> dupKeys = itemKeys(
                SimilarityFilters.duplicates(source).filterResult(new IPEDSearcher(source, "").multiSearch()));
        Set<String> mixedUnion = new HashSet<>(dupKeys);
        mixedUnion.addAll(setA);
        assertEquals(mixedUnion.size(), searchService.runSearch("").size(),
                "OR tree with result-set leaf diverged from set union");
    }

    // ------------------------------------------------------------------
    // Duplicates (FI-04) and bookmarks selection filter (AR-03)
    // ------------------------------------------------------------------

    @Test
    void duplicatesFilterAppliedThroughPipeline() throws Exception {
        IMultiSearchResult baseline = SimilarityFilters.duplicates(source)
                .filterResult(new IPEDSearcher(source, "").multiSearch());

        filterState.setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(source),
                "duplicates");
        ResultSet result = searchService.runSearch("");

        assertEquals(baseline.getLength(), result.size(), "duplicates filter diverged from DynamicDuplicateFilter");
        assertTrue(result.size() <= total);
    }

    @Test
    void bookmarkSelectionFilterMatchesEngineFilter() throws Exception {
        String name = "T025 filtro temporário";
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        assumeTrue(all.getLength() >= 5, "case too small for the bookmark leg");
        Set<IItemId> members = new LinkedHashSet<>();
        for (int i = 0; i < 5; i++) {
            members.add(all.getItem(i));
        }
        // in-memory only: no saveState() is invoked, the case dir is untouched
        source.getMultiBookmarks().newBookmark(name);
        try {
            source.getMultiBookmarks().addBookmark(members, name);

            filterState.setResultSetFilter(FilterStateService.BOOKMARKS,
                    BookmarkFilters.selection(Set.of(name), false), name);
            assertEquals(5, searchService.runSearch("").size(), "bookmark selection filter diverged");
        } finally {
            source.getMultiBookmarks().delBookmark(name);
        }
    }

    /**
     * A bookmark with "[No Bookmarks]" (task T151, inventory BM-04 and DV-05)
     * lists the items without a bookmark and the items of the bookmark, as the
     * legacy bitmap path: {@code NoBookMarkFilter} filters out the union of
     * every bookmark minus the selected ones
     * ({@code BookmarksTreeListener.java:186-195,264-279}, copied here), and
     * the listing keeps the engine order. The engine's
     * {@code filterBookmarksOrNoBookmarks}, which the RCP used before, keeps
     * only the items without a bookmark below an id as large as the item
     * counts; its count is logged. In memory only: no {@code saveState()} is
     * invoked, the case dirs are untouched.
     */
    @Test
    void bookmarkWithNoBookmarksListsTheUnionOfTheLegacyBitmapPath() throws Exception {
        String name = "T151 com sem marcadores";
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        assumeTrue(all.getLength() >= 5, "case too small for the bookmark leg");
        IMultiBookmarks marks = source.getMultiBookmarks();
        assumeTrue(marks instanceof MultiBitmapBookmarks, "the legacy bitmap path needs the current bookmark format");
        MultiBitmapBookmarks bitmaps = (MultiBitmapBookmarks) marks;
        // the first and the last items: items of both cases of a multicase session
        Set<IItemId> members = new LinkedHashSet<>();
        for (int i = 0; i < 4; i++) {
            members.add(all.getItem(i));
        }
        members.add(all.getItem(all.getLength() - 1));
        marks.newBookmark(name);
        try {
            marks.addBookmark(members, name);

            // NoBookMarkFilter.getBitmap: every bookmark minus the selected ones, filtered out
            RoaringBitmap[] filteredOut = bitmaps.getBookmarksUnions();
            RoaringBitmap[] selection = bitmaps.getBookmarksUnions(Set.of(name));
            for (int i = 0; i < filteredOut.length; i++) {
                filteredOut[i].andNot(selection[i]);
            }
            List<String> expected = new ArrayList<>();
            for (IItemId item : all.getIterator()) {
                if (!filteredOut[item.getSourceId()].contains(item.getId())) {
                    expected.add(item.getSourceId() + ":" + item.getId());
                }
            }

            filterState.setResultSetFilter(FilterStateService.BOOKMARKS,
                    BookmarkFilters.selection(Set.of(name), true), name);
            ResultSet result = searchService.runSearch("");
            List<String> listed = new ArrayList<>(result.size());
            for (IItemId item : result.result().getIterator()) {
                listed.add(item.getSourceId() + ":" + item.getId());
            }
            assertEquals(expected.size(), listed.size(), "[No Bookmarks] with a bookmark: the count of the legacy path");
            assertEquals(expected, listed, "[No Bookmarks] with a bookmark: the items of the legacy path, in order");
            assertTrue(listed.containsAll(itemKeys(marks.filterBookmarks(all, Set.of(name)))),
                    "the items of the bookmark are listed");
            System.out.printf("T151 BM-04: [No Bookmarks] with a bookmark of %d items lists %d items; the engine's"
                    + " filterBookmarksOrNoBookmarks lists %d%n", members.size(), listed.size(),
                    marks.filterBookmarksOrNoBookmarks(all, Set.of(name)).getLength());
        } finally {
            marks.delBookmark(name);
        }
    }

    // ------------------------------------------------------------------
    // Special entries of the filter combo (task T112, FI-05/FI-08)
    // ------------------------------------------------------------------

    /**
     * {@code [Checked]} (FI-08): the combo slot lists what the engine
     * {@code filterChecked} (legacy {@code CheckedFilter}) lists over the whole
     * case, and it runs before the other result-set slots, as the legacy combo
     * filterer: the filter of the duplicates slot gets the checked items, and
     * the duplicates filter with it lists what the legacy order lists. In
     * memory only: no {@code saveState()}, the case dirs are untouched, and the
     * checked states are put back.
     */
    @Test
    void checkedEntryMatchesTheEngineFilterAndRunsFirst() throws Exception {
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        all.setIPEDSource(source);
        assumeTrue(all.getLength() >= 3, "case too small for the [Checked] leg");
        IMultiBookmarks marks = source.getMultiBookmarks();
        // the first and the last items: items of both cases of a multicase session
        List<IItemId> items = List.of(all.getItem(0), all.getItem(1), all.getItem(all.getLength() - 1));
        Map<IItemId, Boolean> before = new LinkedHashMap<>();
        for (IItemId item : items) {
            before.putIfAbsent(item, marks.isChecked(item));
            marks.setChecked(true, item);
        }
        try {
            ComboFilters.apply(filterState, ComboFilters.Entry.CHECKED);
            assertEquals(ComboFilters.Entry.CHECKED, ComboFilters.active(filterState));
            IMultiSearchResult baseline = marks.filterChecked(all);
            ResultSet result = searchService.runSearch("");
            assertEquals(baseline.getLength(), result.size(), "[Checked] count diverged from filterChecked");
            Set<String> keys = itemKeys(result.result());
            assertEquals(itemKeys(baseline), keys, "[Checked] listed other items than filterChecked");
            for (IItemId item : items) {
                assertTrue(keys.contains(item.getSourceId() + ":" + item.getId()), "checked item missing: " + item);
            }

            // the combo slot runs first: the filter of the duplicates slot gets the checked items
            InputProbe probe = new InputProbe();
            filterState.setResultSetFilter(FilterStateService.DUPLICATES, probe, "probe");
            searchService.runSearch("");
            assertEquals(itemKeys(baseline), probe.input, "the combo slot must run before the duplicates slot");

            // the legacy order: the combo filterer, then the duplicates filterer
            filterState.setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(source),
                    "duplicates");
            IMultiSearchResult legacyOrder = SimilarityFilters.duplicates(source).filterResult(baseline);
            assertEquals(itemKeys(legacyOrder), itemKeys(searchService.runSearch("").result()),
                    "[Checked] with duplicates diverged from the legacy order");
        } finally {
            before.forEach((item, checked) -> marks.setChecked(checked, item));
        }
    }

    /**
     * {@code [Chats with Selected Messages]} (FI-05): the combo slot lists what
     * the engine {@code filterChatsWithSelectedMessages} (legacy
     * {@code ChatsSelMessagesFilter}) lists over the whole case; a chat whose
     * messages were all unselected is not listed, and a saved filter and the
     * entry replace each other in the combo. In memory only, as the
     * {@code [Checked]} leg: the engine does not check that the marked items
     * are chats.
     */
    @Test
    void chatsEntryMatchesTheEngineFilter() throws Exception {
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        all.setIPEDSource(source);
        assumeTrue(all.getLength() >= 3, "case too small for the chats leg");
        IMultiBookmarks marks = source.getMultiBookmarks();
        IItemId chatA = all.getItem(1);
        IItemId chatB = all.getItem(all.getLength() - 1);
        IItemId chatC = all.getItem(2);
        String message = "T112-parity";
        try {
            marks.setChatMessageSelected(true, chatA, message);
            marks.setChatMessageSelected(true, chatB, message);
            marks.setChatMessageSelected(true, chatC, message);
            marks.setChatMessageSelected(false, chatC, message);

            ComboFilters.apply(filterState, ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES);
            IMultiSearchResult baseline = marks.filterChatsWithSelectedMessages(all);
            ResultSet result = searchService.runSearch("");
            assertEquals(baseline.getLength(), result.size(),
                    "[Chats with Selected Messages] count diverged from filterChatsWithSelectedMessages");
            Set<String> keys = itemKeys(result.result());
            assertEquals(itemKeys(baseline), keys, "[Chats with Selected Messages] listed other items");
            assertTrue(keys.contains(chatA.getSourceId() + ":" + chatA.getId()), "chat with a selected message");
            assertTrue(keys.contains(chatB.getSourceId() + ":" + chatB.getId()), "chat with a selected message");
            assertFalse(keys.contains(chatC.getSourceId() + ":" + chatC.getId()),
                    "a chat whose messages were all unselected must not be listed");

            // one entry at a time, as the combo: a saved filter replaces the entry, and the other way round
            Query folders = new QueryBuilder(source).getQuery(BasicProps.ISDIR + ":true");
            ComboFilters.apply(filterState, null);
            filterState.setQueryFilter(FilterStateService.SAVED_FILTER, folders, "folders");
            assertNull(ComboFilters.active(filterState), "a saved filter must replace the entry of the combo");
            ComboFilters.apply(filterState, ComboFilters.Entry.CHATS_WITH_SELECTED_MESSAGES);
            assertFalse(filterState.getActiveFilters().containsKey(FilterStateService.SAVED_FILTER),
                    "an entry of the combo must replace the saved filter");
            assertEquals(baseline.getLength(), searchService.runSearch("").size());
        } finally {
            marks.setChatMessageSelected(false, chatA, message);
            marks.setChatMessageSelected(false, chatB, message);
        }
    }

    /** A result-set filter that lets its input through and records the items of it. */
    private static final class InputProbe implements IResultSetFilter {

        private Set<String> input;

        @Override
        public IMultiSearchResult filterResult(IMultiSearchResult src) {
            input = itemKeys(src);
            return src;
        }
    }

    // ------------------------------------------------------------------
    // Metadata facets (FR-010/MD-01..03)
    // ------------------------------------------------------------------

    @Test
    void metadataValueFacetsMatchLegacyQueryPath() throws Exception {
        MetadataAggregator aggregator = new MetadataAggregator(source);
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        all.setIPEDSource(source);
        List<ValueCount> values = aggregator.countValues(BasicProps.CONTENTTYPE, all);
        assertFalse(values.isEmpty(), "contentType facet must produce values");

        // contentType is single-valued and always present: counts partition
        // the result
        long sum = values.stream().mapToLong(ValueCount::getCount).sum();
        assertEquals(total, sum, "facet counts of a single-valued field must partition the result");

        // each value count == legacy filter-by-value query path
        // (ValueCountQueryFilter builds field:"value" through QueryBuilder)
        int checked = 0;
        for (ValueCount value : values) {
            if (checked++ >= 5) {
                break;
            }
            Query baseline = new QueryBuilder(source)
                    .getQuery(BasicProps.CONTENTTYPE + ":\"" + value.getVal() + "\"");
            assertEquals(baselineCount(new IPEDSearcher(source, baseline).multiSearch()), (long) value.getCount(),
                    "facet count diverged from the legacy query for value " + value.getVal());
        }

        // filtering by the two first values keeps exactly their items
        Set<Integer> ords = new LinkedHashSet<>();
        long expected = 0;
        for (int i = 0; i < Math.min(2, values.size()); i++) {
            ords.add(values.get(i).getOrd());
            expected += values.get(i).getCount();
        }
        filterState.setResultSetFilter(FilterStateService.METADATA,
                new ValueCountFilter(aggregator, BasicProps.CONTENTTYPE, ords), "contentType");
        assertEquals(expected, searchService.runSearch("").size(),
                "value filter diverged from the sum of the selected facet counts");
    }

    @Test
    void metadataRangeFacetsMatchRangeQueries() throws Exception {
        MetadataAggregator aggregator = new MetadataAggregator(source);
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        all.setIPEDSource(source);
        List<ValueCount> ranges = aggregator.countValues(BasicProps.LENGTH, all);
        assumeTrue(!ranges.isEmpty(), "case has no items with size for the range leg");

        long sum = 0;
        for (ValueCount value : ranges) {
            assertTrue(value instanceof RangeCount, "numeric facet must produce ranges");
            RangeCount range = (RangeCount) value;
            sum += range.getCount();

            // integer field: actualMin/actualMax are exact inclusive bounds
            Query baseline = new QueryBuilder(source).getQuery(BasicProps.LENGTH + ":[" + (long) range.getStart()
                    + " TO " + (long) range.getEnd() + "]");
            assertEquals(baselineCount(new IPEDSearcher(source, baseline).multiSearch()), (long) range.getCount(),
                    "range count diverged from the legacy range query for " + range.getVal());
        }

        // filtering by the first range keeps exactly its items
        RangeCount first = (RangeCount) ranges.get(0);
        filterState.setResultSetFilter(FilterStateService.METADATA,
                new ValueCountFilter(aggregator, BasicProps.LENGTH, Set.of(first.getOrd())), "size");
        assertEquals(first.getCount(), searchService.runSearch("").size(),
                "range filter diverged from the facet count");
        assertTrue(sum <= total, "range counts cannot exceed the result size");
    }

    // ------------------------------------------------------------------
    // Saved filters in the current format (FR-005/FI-02/FI-03)
    // ------------------------------------------------------------------

    @Test
    void savedFiltersLoadCurrentFormatAndCompose() throws Exception {
        SavedFiltersStore store = new SavedFiltersStore(source);
        Map<String, String> filters = store.getAll();
        assumeTrue(!filters.isEmpty(), "case ships no DefaultFilters.txt and user has no saved filters");

        int checked = 0;
        for (Map.Entry<String, String> entry : filters.entrySet()) {
            if (checked >= 5) {
                break;
            }
            Query query;
            try {
                query = new QueryBuilder(source).getQuery(entry.getValue());
            } catch (Exception e) {
                continue; // filters referencing unsupported syntax are out of scope here
            }
            checked++;
            filterState.setQueryFilter(FilterStateService.SAVED_FILTER, query, entry.getKey());
            assertEquals(baselineCount(composedBaseline("", query)), (long) searchService.runSearch("").size(),
                    "saved filter count diverged for " + entry.getKey());
        }
        assumeTrue(checked > 0, "no saved filter expression was parseable in this case");
    }

    // ------------------------------------------------------------------
    // Similarity (FR-013/SI-01..03) — guarded by case capabilities
    // ------------------------------------------------------------------

    @Test
    void similarImagesMatchesLegacyScorePipeline() throws Exception {
        IItem refItem = findItemWithExtraAttribute(ImageSimilarityTask.IMAGE_FEATURES, 200);
        assumeTrue(refItem != null, "case has no imageSimilarity features (task disabled?)");

        IQueryFilter queryLeg = SimilarityFilters.similarImagesQuery(refItem);
        assertNotNull(queryLeg.getQuery());

        // legacy pipeline: candidates by query, engine scorer, low-score cut
        MultiSearchResult candidates = new IPEDSearcher(source, queryLeg.getQuery()).multiSearch();
        candidates.setIPEDSource(source);
        new ImageSimilarityScorer(source, candidates, refItem).score();
        MultiSearchResult baseline = ImageSimilarityLowScoreFilter.filter(candidates);

        filterState.setQueryFilter(FilterStateService.SIMILAR_IMAGES, queryLeg.getQuery(), refItem.getName());
        filterState.setResultSetFilter(FilterStateService.SIMILAR_IMAGES,
                SimilarityFilters.similarImagesRescore(source, refItem), refItem.getName());
        ResultSet result = searchService.runSearch("");

        assertEquals(baseline.getLength(), result.size(), "similar images count diverged from the legacy pipeline");
        assertTrue(result.size() >= 1, "the reference image itself must be in the result");
    }

    @Test
    void similarFacesMatchesEngineFilter() throws Exception {
        IItem refItem = findItemWithExtraAttribute(iped.engine.search.SimilarFacesSearch.FACE_FEATURES, 200);
        assumeTrue(refItem != null, "case has no face features (face recognition disabled?)");

        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        all.setIPEDSource(source);
        MultiSearchResult baseline = new iped.engine.search.SimilarFacesSearch(source, refItem).filter(all);

        filterState.setResultSetFilter(FilterStateService.SIMILAR_FACES,
                SimilarityFilters.similarFaces(source, refItem), refItem.getName());
        assertEquals(baseline.getLength(), searchService.runSearch("").size(),
                "similar faces count diverged from SimilarFacesSearch");
    }

    @Test
    void similarDocumentMatchesLegacyQuery() throws Exception {
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        assumeTrue(all.getLength() > 0, "empty case");
        IItemId refId = all.getItem(0);

        Query query;
        try {
            IQueryFilter filter = SimilarityFilters.similarDocument(source, refId, 70);
            query = filter.getQuery();
        } catch (RuntimeException e) {
            assumeTrue(false, "similar document search unavailable: " + e.getMessage());
            return;
        }
        assumeTrue(query != null, "no term vectors stored for similar document search");

        filterState.setQueryFilter(FilterStateService.SIMILAR_DOCUMENT, query, "similarDoc");
        assertEquals(baselineCount(composedBaseline("", query)), (long) searchService.runSearch("").size(),
                "similar document count diverged from the legacy query");
    }

    /**
     * T235 (inventory FI-14): the threshold of the similar documents search,
     * set in the menu of the list of the applied filters, makes the search
     * again with the new percentage and the same reference, as the legacy
     * {@code SimilarDocumentFilter.setQuantityValue} makes its query again
     * ({@code App.java:2141-2147,2178-2182}): at 50% the slot holds the query
     * of {@code SimilarDocumentSearch.getQueryForSimilarDocs} with 50% and
     * lists what the legacy composition lists with it. Guarded by the
     * capability of the index, as {@link #similarDocumentMatchesLegacyQuery}:
     * a reference whose term vectors give the legacy search enough terms. Not
     * by {@code SimilarityFilters.isSimilarDocumentsEnabled}, which reads the
     * engine configuration of the JVM: in the parity JVM shared by the
     * classes, that is the configuration of the first case any class opened,
     * and the full suite skipped the leg there (review of wave 5, lane D).
     */
    @Test
    void similarDocumentThresholdMakesTheLegacyQueryAgain() throws Exception {
        SimilarDocumentSearch legacy = new SimilarDocumentSearch();
        IItemId reference = null;
        for (String candidates : List.of(BasicProps.TYPE + ":txt", BasicProps.TYPE + ":html", BasicProps.TYPE + ":pdf")) {
            MultiSearchResult found = new IPEDSearcher(source, candidates).multiSearch();
            for (int i = 0; i < Math.min(found.getLength(), 40) && reference == null; i++) {
                if (legacy.getQueryForSimilarDocs(found.getItem(i), 70, source) instanceof BooleanQuery bool
                        && bool.clauses().size() >= 8) {
                    reference = found.getItem(i);
                }
            }
            if (reference != null) {
                break;
            }
        }
        assumeTrue(reference != null, "no document with enough terms of its own among the text documents");
        String name = source.getItemByItemId(reference).getName();

        assertTrue(SimilarityFilters.setSimilarDocument(filterState, source, reference, name, 70));
        long at70 = searchService.runSearch("").size();
        assertEquals(SimilarityFilters.similarDocumentLabel(70, name),
                filterState.getActiveFilters().get(FilterStateService.SIMILAR_DOCUMENT));

        assertTrue(SimilarityFilters.setSimilarDocumentPercent(filterState, source, 50));
        Query legacy50 = legacy.getQueryForSimilarDocs(reference, 50, source);
        assertEquals(legacy50, filterState.getQueryFilter(FilterStateService.SIMILAR_DOCUMENT),
                "the query of the legacy search with 50%");
        DefinedFilter filter = SimilarityFilters.similarDocumentFilter(filterState);
        assertNotNull(filter);
        assertEquals(50, filter.threshold());
        assertEquals(reference.getSourceId(), filter.reference().getSourceId());
        assertEquals(reference.getId(), filter.reference().getId());
        assertEquals(SimilarityFilters.similarDocumentLabel(50, name),
                filterState.getActiveFilters().get(FilterStateService.SIMILAR_DOCUMENT));
        long at50 = searchService.runSearch("").size();
        assertEquals(baselineCount(composedBaseline("", legacy50)), at50,
                "the listing at 50% diverged from the legacy query with 50%");
        assertTrue(at50 >= at70, "a lower percentage lists at least the items of a higher one");
        System.out.println("T235 similar documents of " + name + ": " + at70 + " items at 70%, " + at50
                + " at 50% (" + ((BooleanQuery) legacy50).clauses().size() + " terms)");
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** Exactly the query the legacy CategoryTreeListener builds. */
    private static Query categoryQuery(List<Category> categories) {
        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (Category category : categories) {
            String name = IndexItem.normalize(category.getName(), true);
            builder.add(new TermQuery(new Term(IndexItem.CATEGORY, name)), Occur.SHOULD);
        }
        return builder.build();
    }

    /** Legacy CaseSearcherFilter composition: parsed text MUST filter query. */
    private MultiSearchResult composedBaseline(String queryText, Query filterQuery) throws Exception {
        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        builder.add(filterQuery, Occur.MUST);
        builder.add(new QueryBuilder(source).getQuery(queryText), Occur.MUST);
        return new IPEDSearcher(source, builder.build()).multiSearch();
    }

    static long baselineCount(MultiSearchResult result) {
        return result.getLength();
    }

    private static IQueryFilter queryFilter(Query query) {
        return new IQueryFilter() {
            @Override
            public Query getQuery() {
                return query;
            }
        };
    }

    static Set<String> itemKeys(IMultiSearchResult result) {
        Set<String> keys = new HashSet<>();
        for (IItemId item : result.getIterator()) {
            keys.add(item.getSourceId() + ":" + item.getId());
        }
        return keys;
    }

    /** Leaf categories with items, ordered by the tree order (legacy). */
    private List<Category> leafCategoriesWithItems(int max) {
        List<Category> result = new ArrayList<>();
        collectLeaves(source.getCategoryTree(), result, max);
        return result;
    }

    private static void collectLeaves(Category node, List<Category> out, int max) {
        if (node == null || out.size() >= max) {
            return;
        }
        if (node.getChildren().isEmpty() && node.getParent() != null && node.getNumItems() > 0) {
            out.add(node);
            return;
        }
        for (Category child : new TreeSet<>(node.getChildren())) {
            collectLeaves(child, out, max);
        }
    }

    /** Scans the first items of the case for one carrying an extra attribute. */
    private IItem findItemWithExtraAttribute(String attribute, int maxScan) throws Exception {
        MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
        int limit = Math.min(maxScan, all.getLength());
        for (int i = 0; i < limit; i++) {
            IItemId itemId = all.getItem(i);
            IItem item = source.getItemByItemId(itemId);
            if (item != null && item.getExtraAttribute(attribute) != null) {
                return item;
            }
        }
        return null;
    }
}
