package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.junit.jupiter.api.Test;

import iped.properties.BasicProps;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.session.InMemoryCase;
import iped.viewers.api.IQueryFilter;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T227 (inventory FI-12): the number of filters by which "Clear" of the
 * filters panel says "Clear Filter" or "Clear Filters" and goes without a
 * filter ({@link FilterStateService#getNumFilters}), the rule of the legacy
 * {@code CaseSearcherFilter.getNumFilters}: one per query leg, one per
 * result-set leg that drops rows, one for the combined tree and one for the
 * timeline view of the table when it is on. The count against the legacy
 * listing over the case copy is {@code ClearFilterCountParityTest}; the
 * button itself is the SWTBot {@code FiltersPanelTest}.
 */
class FilterStateNumFiltersTest {

    private static final IResultSetFilter KEEP_ALL = result -> result;

    @Test
    void eachLegOfEachSlotTheCombinedTreeAndTheTimelineViewCountOne() {
        FilterStateService filters = new FilterStateService();
        assertEquals(0, filters.getNumFilters(false), "no filter");
        assertEquals(1, filters.getNumFilters(true), "the timeline view alone, a legacy result-set filterer");

        filters.setQueryFilter(FilterStateService.CATEGORIES, new MatchAllDocsQuery(), "a category");
        assertEquals(1, filters.getNumFilters(false), "a query filter");
        filters.setResultSetFilter(FilterStateService.BOOKMARKS, KEEP_ALL, "a bookmark");
        assertEquals(2, filters.getNumFilters(false), "and a result-set filter");

        // the similar images: a query and a result-set leg, as the legacy filterer of both kinds
        filters.setQueryFilter(FilterStateService.SIMILAR_IMAGES, new MatchAllDocsQuery(), "similar images");
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, KEEP_ALL, "similar images");
        assertEquals(4, filters.getNumFilters(false), "a slot with both legs counts twice");
        assertEquals(5, filters.getNumFilters(true), "and the timeline view");

        // the combined tree, and a slot of a third party
        FilterTreeNode tree = FilterTreeNode.group(FilterTreeNode.Operand.OR);
        tree.add(FilterTreeNode.leaf(queryFilter(new MatchAllDocsQuery()), "everything"));
        filters.setCombinedTree(tree);
        assertEquals(5, filters.getNumFilters(false), "the combined tree");
        filters.setResultSetFilter("t227.thirdParty", KEEP_ALL, "a third party");
        assertEquals(6, filters.getNumFilters(false), "a slot of a third party");

        // one leg out, then a slot, then everything
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, null, null);
        assertEquals(5, filters.getNumFilters(false), "the query leg of the similar images stays");
        filters.clear(FilterStateService.SIMILAR_IMAGES);
        assertEquals(4, filters.getNumFilters(false), "the similar images out");
        filters.clearAll();
        assertEquals(0, filters.getNumFilters(false), "'Clear' takes every filter out");
    }

    /**
     * The column filters (task T187) as the legacy header filterer, a query
     * and a result-set filterer ({@code TableHeaderFilterManager}): an
     * expression of the menu of a cell counts its query leg alone, since the
     * legacy result-set leg gives back the result it gets without a value
     * filter or values chosen in a list; the "Equals" of a cell and the values
     * chosen in a list count the result-set leg.
     */
    @Test
    void theColumnFiltersCountAsTheLegacyHeaderFilterer() throws IOException {
        FilterStateService filters = new FilterStateService();
        Query named = new TermQuery(new Term(BasicProps.NAME, "t227"));
        ColumnFilters.set(filters, new ColumnFilter.Expression(BasicProps.NAME, BasicProps.NAME + ":t227", named));
        assertEquals(1, filters.getNumFilters(false), "an expression: the query leg alone");

        ColumnFilters.set(filters, ColumnFilters.equalTo(BasicProps.TYPE, "jpg"));
        assertEquals(2, filters.getNumFilters(false), "and the Equals of a cell: the result-set leg too");

        ColumnFilters.remove(filters, BasicProps.NAME);
        assertEquals(1, filters.getNumFilters(false), "the Equals alone: the result-set leg alone");
        ColumnFilters.remove(filters, BasicProps.TYPE);
        assertEquals(0, filters.getNumFilters(false), "no column filter");

        // values chosen in the list of a header
        ByteBuffersDirectory directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            Document document = new Document();
            document.add(new IntPoint(BasicProps.ID, 0));
            writer.addDocument(document);
        }
        try (DirectoryReader reader = DirectoryReader.open(directory)) {
            ValueCountFilter chosen = new ValueCountFilter(new MetadataAggregator(InMemoryCase.of(reader)),
                    BasicProps.LENGTH, Set.of(0));
            ColumnFilters.set(filters, new ColumnFilter.Values(BasicProps.LENGTH, chosen, BasicProps.LENGTH + "[0]"));
            assertEquals(1, filters.getNumFilters(false), "values chosen in a list: the result-set leg");
        }
        filters.clearAll();
        assertEquals(0, filters.getNumFilters(false));
    }

    private static IQueryFilter queryFilter(Query query) {
        return () -> query;
    }
}
