package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import iped.data.IItem;
import iped.engine.data.Item;
import iped.engine.data.ItemId;
import iped.engine.task.index.IndexItem;
import iped.rcp.core.filters.AppliedFilters.Filter;
import iped.rcp.core.filters.AppliedFilters.Filterer;
import iped.rcp.core.filters.AppliedFilters.Kind;
import iped.rcp.core.filters.SimilarityFilters.SimilarFacesFilter;
import iped.rcp.core.i18n.Messages;
import iped.viewers.api.IQueryFilter;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T235 (inventory FI-14): the model of the list of the applied filters of
 * the filters panel ({@link AppliedFilters}), without a case: a filterer for
 * each legacy filterer the RCP has, in the legacy order, by the key
 * {@code <class>.filtererName}; the filters each one applies, one by one, with
 * the legacy texts (the normalized categories of the query, the query of the
 * evidence tree and none for the root, one per bookmark and the items without
 * bookmarks, each column filter, the fixed texts of the duplicates and of the
 * timeline view, the query of the search unless empty, {@code *} or
 * {@code *:*}), the reference, the item and the threshold of the similarity
 * searches; the defined filters a setter gives with its slot
 * ({@link FilterStateService#getDefinedFilters}); a slot of a third party
 * after the legacy filterers; and the clear of one filterer, which takes out
 * only its slots. The names against the legacy {@code IFilterer.getFilterName}
 * in the six languages are {@code AppliedFiltersParityTest}; the list in the
 * window is the SWTBot {@code FiltersPanelTest}.
 */
class AppliedFiltersTest {

    private static final IResultSetFilter KEEP_ALL = result -> result;

    /** The legacy filterers of the list, in the order the legacy registers them. */
    private static final List<String> LEGACY_ORDER = List.of("iped.app.ui.ComboFilterer",
            "iped.app.timelinegraph.IpedChartsPanel", "iped.app.ui.App$SearchFilterer",
            "iped.app.ui.CategoryTreeListener", "iped.app.ui.ai.AIFiltersTreeListener", "iped.app.ui.TreeListener",
            "iped.app.ui.App$SimilarImagesQueryFilterer", "iped.app.ui.App$SimilarDocumentFilterer",
            "iped.app.ui.TableHeaderFilterManager", "iped.app.ui.BookmarksTreeListener",
            "iped.app.ui.App$DuplicatesFilterer", "iped.app.ui.App$SimilarFacesSearchFilterer",
            "iped.app.ui.TimelineListener", "iped.app.ui.MetadataPanel",
            "iped.app.ui.filterdecisiontree.CombinedFilterer");

    private final FilterStateService filters = new FilterStateService();

    @AfterEach
    void resetTheFaceOptions() {
        // the minimum score of the similar faces is process-wide
        SimilarityFilters.resetFaceOptions();
    }

    @Test
    void theFilterersAreTheLegacyOnesInTheLegacyOrderByTheirNames() {
        List<Filterer> list = AppliedFilters.of(filters, null, false);
        assertEquals(LEGACY_ORDER, list.stream().map(Filterer::id).toList(), "the legacy filterers, in order");
        assertEquals(LEGACY_ORDER, AppliedFilters.LEGACY_IDS);
        for (Filterer filterer : list) {
            assertEquals(Messages.getString(filterer.id().replace('$', '.') + ".filtererName"), filterer.name());
            assertFalse(filterer.name().startsWith("!"), "a missing key: " + filterer.name());
            assertFalse(filterer.hasFilters(), "no filter yet: " + filterer.id());
        }
        assertEquals(Kind.SEARCH, byId(list).get("iped.app.ui.App$SearchFilterer").kind());
        assertEquals(Kind.TIMELINE_VIEW, byId(list).get("iped.app.ui.TimelineListener").kind());
        assertEquals(Kind.COMBINED, byId(list).get("iped.app.ui.filterdecisiontree.CombinedFilterer").kind());
        assertEquals(List.of(FilterStateService.SAVED_FILTER, FilterStateService.COMBO),
                byId(list).get("iped.app.ui.ComboFilterer").slots(), "the saved filters and the entries of the combo");
        assertEquals(List.of(AppliedFilters.TIME_CHART_SLOT),
                byId(list).get("iped.app.timelinegraph.IpedChartsPanel").slots());
    }

    @Test
    void theFiltersOfTheTreesAreTheLegacyOnes() {
        // the categories: the normalized names the query searches (legacy CategoryTreeListener)
        BooleanQuery.Builder categories = new BooleanQuery.Builder();
        for (String name : List.of("Compressed Archives", "Imagens")) {
            categories.add(new TermQuery(new Term(IndexItem.CATEGORY, IndexItem.normalize(name, true))), Occur.SHOULD);
        }
        filters.setQueryFilter(FilterStateService.CATEGORIES, categories.build(), "Compressed Archives, Imagens");
        assertEquals(List.of("compressed archives", "imagens"), labels("iped.app.ui.CategoryTreeListener"));

        // the evidence tree: the query of the nodes; none for the root, which the legacy applies without filters
        filters.setQueryFilter(FilterStateService.EVIDENCE_TREE, new TermQuery(new Term(IndexItem.ISROOT, "true")), "");
        assertEquals(List.of(), labels("iped.app.ui.TreeListener"), "the root lists the evidences without filters");
        assertEquals(2, filters.getNumFilters(false), "the query of the root still counts, as in the legacy");
        Query nodes = new TermQuery(new Term(IndexItem.PARENTIDs, "7"));
        filters.setQueryFilter(FilterStateService.EVIDENCE_TREE, nodes, "folder");
        assertEquals(List.of(nodes.toString()), labels("iped.app.ui.TreeListener"));

        // the bookmarks: [name] for each one, then the items without bookmarks
        filters.setResultSetFilter(FilterStateService.BOOKMARKS,
                BookmarkFilters.selection(new LinkedHashSet<>(List.of("B1", "B, 2")), true), "[B1, B, 2]");
        assertEquals(List.of("[B1]", "[B, 2]", Messages.getString("BookmarksTreeModel.NoBookmarks", new Object[0])),
                labels("iped.app.ui.BookmarksTreeListener"));

        // the AI filters: one by one, as the tree gives them with its slot
        filters.setQueryFilter(FilterStateService.AI_FILTERS, new MatchAllDocsQuery(), "Nudez, Armas",
                DefinedFilter.of(List.of("Nudez", "Armas")));
        assertEquals(List.of("Nudez", "Armas"), labels("iped.app.ui.ai.AIFiltersTreeListener"));
        assertEquals(List.of(DefinedFilter.of("Nudez"), DefinedFilter.of("Armas")),
                filters.getDefinedFilters(FilterStateService.AI_FILTERS));
    }

    @Test
    void theFiltersOfTheOtherSlotsAreTheirLegacyTexts() throws Exception {
        // a saved filter, then an entry of the combo: the one predefined filter
        filters.setQueryFilter(FilterStateService.SAVED_FILTER, new MatchAllDocsQuery(), "Arquivos grandes");
        assertEquals(List.of("Arquivos grandes"), labels("iped.app.ui.ComboFilterer"));
        ComboFilters.apply(filters, ComboFilters.Entry.CHECKED);
        assertEquals(List.of(ComboFilters.Entry.CHECKED.label()), labels("iped.app.ui.ComboFilterer"));

        // the column filters, each with its text
        ColumnFilters.set(filters, ColumnFilters.equalTo("type", "h"));
        ColumnFilters.set(filters, ColumnFilters.startsWith("name", "ab"));
        assertEquals(ColumnFilters.of(filters).filters().stream().map(ColumnFilter::label).toList(),
                labels("iped.app.ui.TableHeaderFilterManager"));
        assertEquals(2, labels("iped.app.ui.TableHeaderFilterManager").size());

        // the duplicates and the timeline view: the fixed texts of the legacy filters
        filters.setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(null), "dup");
        assertEquals(List.of(Messages.getString("FilterValue.Duplicates")), labels("iped.app.ui.App$DuplicatesFilterer"));
        assertEquals(List.of(), labels("iped.app.ui.TimelineListener"), "the view is off");
        assertEquals(List.of(Messages.getString("FilterValue.TimelineView")),
                labels(AppliedFilters.of(filters, null, true), "iped.app.ui.TimelineListener"));

        // the metadata and the time chart: the label of the slot
        filters.setResultSetFilter(FilterStateService.METADATA, KEEP_ALL, "type: pdf");
        assertEquals(List.of("type: pdf"), labels("iped.app.ui.MetadataPanel"));
        filters.setQueryFilter(AppliedFilters.TIME_CHART_SLOT, new MatchAllDocsQuery(), "Timeline");
        assertEquals(List.of("Timeline"), labels("iped.app.timelinegraph.IpedChartsPanel"));

        // the combined tree, described
        FilterTreeNode root = FilterTreeNode.group(FilterTreeNode.Operand.AND);
        root.add(FilterTreeNode.leaf(queryFilter(), "a"));
        FilterTreeNode negated = FilterTreeNode.leaf(queryFilter(), "b");
        negated.setNegated(true);
        root.add(negated);
        filters.setCombinedTree(root);
        assertEquals(List.of("a AND NOT b"), labels("iped.app.ui.filterdecisiontree.CombinedFilterer"));
    }

    @Test
    void theSearchIsAFilterUnlessItListsEverything() {
        for (String everything : new String[] { null, "", "  ", "*", "*:*" }) {
            assertEquals(List.of(), labels(AppliedFilters.of(filters, everything, false), "iped.app.ui.App$SearchFilterer"),
                    "the query '" + everything + "'");
        }
        assertEquals(List.of("name:a*"),
                labels(AppliedFilters.of(filters, "name:a*", false), "iped.app.ui.App$SearchFilterer"));
    }

    @Test
    void theSimilaritySearchesHaveTheirReferenceItemAndThreshold() {
        IItem image = item("ref.jpg");
        ItemId imageId = new ItemId(0, 5);
        filters.setQueryFilter(FilterStateService.SIMILAR_IMAGES, new MatchAllDocsQuery(), "Imagens Similares: ref.jpg");
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES,
                SimilarityFilters.similarImagesRescore(null, image, imageId), "Imagens Similares: ref.jpg");
        Filter images = filter("iped.app.ui.App$SimilarImagesQueryFilterer");
        assertEquals("Imagens Similares: ref.jpg", images.label());
        assertNotNull(images.reference(), "the thumbnail of the reference");
        assertSame(image, images.reference().item());
        assertEquals(imageId, images.item(), "goes to the reference");
        assertNull(images.threshold(), "no threshold for the images, as the legacy");

        // an external face: no item to go to; the minimum score of the searches as the threshold
        IItem face = item("face.png");
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(face, null), "faces");
        // a score the engine keeps exactly (it keeps the squared distance, as a float)
        SimilarityFilters.setFacesMinScore(75);
        Filter faces = filter("iped.app.ui.App$SimilarFacesSearchFilterer");
        assertNull(faces.item(), "an external reference");
        assertEquals(75, faces.threshold());
        assertEquals(75, SimilarityFilters.facesMinScore());
        assertThrows(IllegalArgumentException.class, () -> SimilarityFilters.setFacesMinScore(101));

        // the similar documents: the reference and the percentage given with the slot
        ItemId documentId = new ItemId(0, 9);
        String label = SimilarityFilters.similarDocumentLabel(70, "doc.txt");
        assertEquals(Messages.getString("FilterValue.SimilarDocument") + " (70%): doc.txt", label);
        filters.setQueryFilter(FilterStateService.SIMILAR_DOCUMENT, new MatchAllDocsQuery(), label,
                List.of(new DefinedFilter(label, documentId, 70)));
        Filter documents = filter("iped.app.ui.App$SimilarDocumentFilterer");
        assertEquals(label, documents.label());
        assertEquals(documentId, documents.item());
        assertEquals(70, documents.threshold());
        assertEquals(new DefinedFilter(label, documentId, 70), SimilarityFilters.similarDocumentFilter(filters));
        assertThrows(IllegalArgumentException.class, () -> new DefinedFilter("x", null, 101));
    }

    @Test
    void aSlotOfAThirdPartyComesAfterTheLegacyFilterers() {
        filters.setQueryFilter("t235.plugin", new MatchAllDocsQuery(), "Plugin filter");
        List<Filterer> list = AppliedFilters.of(filters, null, false);
        Filterer last = list.get(list.size() - 1);
        assertEquals("t235.plugin", last.id());
        assertEquals(List.of("t235.plugin"), last.slots());
        assertEquals(List.of("Plugin filter"), last.filters().stream().map(Filter::label).toList());
        assertEquals(LEGACY_ORDER.size() + 1, list.size());
    }

    @Test
    void clearingAFiltererTakesOutOnlyItsSlots() {
        filters.setQueryFilter(FilterStateService.CATEGORIES, new MatchAllDocsQuery(), "a category");
        filters.setResultSetFilter(FilterStateService.BOOKMARKS, KEEP_ALL, "a bookmark");
        filters.setResultSetFilter(FilterStateService.DUPLICATES, KEEP_ALL, "dup");
        filters.setQueryFilter(FilterStateService.SAVED_FILTER, new MatchAllDocsQuery(), "saved");

        assertTrue(AppliedFilters.clear(filterer("iped.app.ui.CategoryTreeListener"), filters));
        assertEquals(List.of(FilterStateService.SAVED_FILTER, FilterStateService.BOOKMARKS,
                FilterStateService.DUPLICATES), List.copyOf(filters.getActiveFilters().keySet()));
        assertFalse(AppliedFilters.clear(filterer("iped.app.ui.CategoryTreeListener"), filters), "nothing more");

        assertTrue(AppliedFilters.clear(filterer("iped.app.ui.BookmarksTreeListener"), filters));
        assertEquals(List.of(FilterStateService.SAVED_FILTER, FilterStateService.DUPLICATES),
                List.copyOf(filters.getActiveFilters().keySet()));

        // the predefined filter: the saved filter or the entry of the combo
        assertTrue(AppliedFilters.clear(filterer("iped.app.ui.ComboFilterer"), filters));
        ComboFilters.apply(filters, ComboFilters.Entry.CHECKED);
        assertTrue(AppliedFilters.clear(filterer("iped.app.ui.ComboFilterer"), filters));
        assertEquals(List.of(FilterStateService.DUPLICATES), List.copyOf(filters.getActiveFilters().keySet()));

        // the combined tree goes, and the search and the timeline view are not in the state
        FilterTreeNode root = FilterTreeNode.group(FilterTreeNode.Operand.OR);
        root.add(FilterTreeNode.leaf(queryFilter(), "a"));
        filters.setCombinedTree(root);
        assertTrue(AppliedFilters.clear(filterer("iped.app.ui.filterdecisiontree.CombinedFilterer"), filters));
        assertNull(filters.getCombinedTree());
        assertFalse(AppliedFilters.clear(filterer("iped.app.ui.App$SearchFilterer"), filters));
        assertFalse(AppliedFilters.clear(filterer("iped.app.ui.TimelineListener"), filters));
        assertEquals(List.of(FilterStateService.DUPLICATES), List.copyOf(filters.getActiveFilters().keySet()));
    }

    @Test
    void theDefinedFiltersOfASlotAreItsLabelUnlessGiven() {
        assertEquals(List.of(), filters.getDefinedFilters(FilterStateService.CATEGORIES), "an empty slot");
        filters.setResultSetFilter(FilterStateService.METADATA, KEEP_ALL, "type: pdf");
        assertEquals(List.of(DefinedFilter.of("type: pdf")), filters.getDefinedFilters(FilterStateService.METADATA));
        filters.setQueryFilter(FilterStateService.EVIDENCE_TREE, new MatchAllDocsQuery(), "root", List.of());
        assertEquals(List.of(), filters.getDefinedFilters(FilterStateService.EVIDENCE_TREE), "given empty");
        assertNotNull(filters.getQueryFilter(FilterStateService.EVIDENCE_TREE));
        assertNull(filters.getQueryFilter(FilterStateService.METADATA), "a result-set slot has no query");
        // the query leg wins, as its label in the active filters
        filters.setQueryFilter(FilterStateService.SIMILAR_IMAGES, new MatchAllDocsQuery(), "q",
                List.of(DefinedFilter.of("query leg")));
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, KEEP_ALL, "r",
                List.of(DefinedFilter.of("result leg")));
        assertEquals(List.of(DefinedFilter.of("query leg")), filters.getDefinedFilters(FilterStateService.SIMILAR_IMAGES));
        filters.clear(FilterStateService.SIMILAR_IMAGES);
        assertEquals(List.of(), filters.getDefinedFilters(FilterStateService.SIMILAR_IMAGES));
    }

    // ------------------------------------------------------------------

    private Map<String, Filterer> byId(List<Filterer> list) {
        return list.stream().collect(Collectors.toMap(Filterer::id, Function.identity()));
    }

    private Filterer filterer(String id) {
        return byId(AppliedFilters.of(filters, null, false)).get(id);
    }

    private Filter filter(String id) {
        List<Filter> found = filterer(id).filters();
        assertEquals(1, found.size(), id + ": " + found);
        return found.get(0);
    }

    private List<String> labels(String id) {
        return labels(AppliedFilters.of(filters, null, false), id);
    }

    private List<String> labels(List<Filterer> list, String id) {
        Filterer filterer = byId(list).get(id);
        assertNotNull(filterer, id);
        return filterer.filters().stream().map(Filter::label).toList();
    }

    private static IQueryFilter queryFilter() {
        return MatchAllDocsQuery::new;
    }

    private static IItem item(String name) {
        Item item = new Item();
        item.setName(name);
        return item;
    }
}
