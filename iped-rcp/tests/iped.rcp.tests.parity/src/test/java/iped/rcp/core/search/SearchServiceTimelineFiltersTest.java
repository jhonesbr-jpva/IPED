package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.ColumnFilters;
import iped.rcp.core.filters.ColumnValueList;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.InMemoryCase;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * Task T224 (inventories TB-08, TB-18 and MD-03; divergence DV-04): with the
 * timeline view of the results table on, the engine expands the rows at the
 * place of the legacy filterer of the view in the result-set pipeline, after
 * the duplicates, bookmarks and similarity filters and before the column
 * filters and the facet filter ({@code App.java:847-854}), so a filter of an
 * event, by the list of the header of the time events or by the facet panel,
 * lists only the rows of that event, as many as the list counted, as the
 * legacy {@code TableHeaderFilterManager} and {@code MetadataPanel} list them
 * ({@code MetadataSearch.java:275-284}). Without the view nothing changes.
 * Only the listings of the active result set expand (a search, a refresh, a
 * listing without a slot, the refresh of a near-live reload); the count and
 * the search of the extension API count and list items, with the view on as
 * without it.
 *
 * <p>
 * The real {@link SearchService} and {@link FilterStateService} search an
 * in-memory index ({@link InMemoryCase}): every item has one to three time
 * stamps of the events created, modified and accessed, some sharing a time
 * stamp. The comparison with the legacy filters over the case copy is in
 * {@code ColumnFilterParityTest} and {@code FacetPanelParityTest}, and the UI
 * leg in the SWTBot {@code TimelineTableViewTest}.
 */
class SearchServiceTimelineFiltersTest {

    private static final Path CASE = Path.of("case-timeline-filters");
    private static final int DOCS = 60;
    private static final String TIME_EVENT = BasicProps.TIME_EVENT;

    private Directory directory;
    private DirectoryReader reader;
    private IPEDMultiSource source;
    private FakeSessionManager sessions;
    private FilterStateService filters;
    private SearchService search;

    @BeforeEach
    void openSession() throws IOException {
        directory = new ByteBuffersDirectory();
        try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            for (int doc = 0; doc < DOCS; doc++) {
                writer.addDocument(document(doc));
            }
        }
        reader = DirectoryReader.open(directory);
        source = InMemoryCase.of(reader);
        sessions = new FakeSessionManager();
        // the filters first: their reload listener rebuilds the facet filter before the refresh of the search
        filters = new FilterStateService(sessions);
        search = new SearchService(sessions, filters);
        sessions.openSession(CASE, source);
        search.runSearch("");
    }

    @AfterEach
    void closeSession() throws IOException {
        sessions.close();
        reader.close();
        directory.close();
    }

    /**
     * Item {@code doc}: the point of its id (the empty query lists it) and its
     * time stamps: created, with modified at the same time stamp for even
     * items; accessed a year later but for every third item; modified two
     * years later for every fourth item.
     */
    private static Document document(int doc) {
        Document document = new Document();
        document.add(new IntPoint(BasicProps.ID, doc));
        List<String> stamps = new ArrayList<>();
        String created = String.format("2020-01-%02dT00:00:00Z", doc % 28 + 1);
        stamps.addAll(List.of(created, "Created"));
        if (doc % 2 == 0) {
            stamps.addAll(List.of(created, "Modified"));
        }
        if (doc % 3 != 0) {
            stamps.addAll(List.of(String.format("2021-%02d-01T00:00:00Z", doc % 12 + 1), "Accessed"));
        }
        if (doc % 4 == 0) {
            stamps.addAll(List.of(String.format("2022-%02d-15T00:00:00Z", doc % 12 + 1), "Modified"));
        }
        InMemoryCase.addTimeline(document, stamps.toArray(String[]::new));
        return document;
    }

    /**
     * With the view on, "Filter" of an event in the facet panel, counted over
     * the rows of the view, lists only the rows of that event, as many as the
     * panel counted, in the engine order of the view.
     */
    @Test
    void theFacetFilterOfAnEventListsOnlyTheRowsOfThatEventWithTheViewOn() throws IOException {
        ResultSet on = search.setTimelineView(true);
        assertTrue(on.size() > DOCS && on.result().getItem(0) instanceof TimeItemId, "the rows of the view");
        for (String event : List.of("accessed", "modified", "created")) {
            MetadataAggregator aggregator = new MetadataAggregator(source);
            List<ValueCount> counted = aggregator.countValues(TIME_EVENT, search.getCurrent().engineOrder());
            ValueCount value = valueOf(counted, event);
            filters.setResultSetFilter(FilterStateService.METADATA,
                    ValueCountFilter.of(aggregator, TIME_EVENT, List.of(value), null), TIME_EVENT);
            ResultSet listed = search.refresh();
            assertEquals(value.getCount(), listed.size(), event + ": the rows the panel counted");
            assertEquals(rowsOfEvent(event), rows(listed.engineOrder()), event + ": the rows of the event");
            assertTrue(listed.size() < on.size(), event + ": not every row of the view");
            filters.clear(FilterStateService.METADATA);
            assertEquals(on.size(), search.refresh().size(), event + ": every row of the view again");
        }
    }

    /**
     * With the view on, the list of the header of the time events counts the
     * rows of the view, and its "Filter" of an event lists only the rows of
     * that event, as many as the list counted.
     */
    @Test
    void theListOfTheHeaderOfTheEventsFiltersTheRowsOfAnEventWithTheViewOn() throws IOException {
        ResultSet on = search.setTimelineView(true);
        ColumnValueList list = ColumnValueList.count(source, on.engineOrder(), TIME_EVENT);
        int counted = 0;
        for (ValueCount value : list.values()) {
            counted += value.getCount();
        }
        assertTrue(counted >= on.size(), "the list counts each event of each row of the view");
        for (String event : List.of("accessed", "modified")) {
            ValueCount value = valueOf(list.values(), event);
            ColumnFilters.set(filters, list.filterOf(List.of(value)));
            ResultSet listed = search.refresh();
            assertEquals(value.getCount(), listed.size(), event + ": the rows the list counted");
            assertEquals(rowsOfEvent(event), rows(listed.engineOrder()), event + ": the rows of the event");
            ColumnFilters.remove(filters, TIME_EVENT);
            assertEquals(on.size(), search.refresh().size(), event + ": every row of the view again");
        }
    }

    /**
     * Without the view nothing changes: the filter of an event, by the facet
     * panel and by the list of the header, lists the items with the event, as
     * many as counted over the items.
     */
    @Test
    void withoutTheViewTheFiltersOfAnEventListTheItemsWithIt() throws IOException {
        ResultSet items = search.refresh();
        assertEquals(DOCS, items.size());
        assertFalse(items.result().getItem(0) instanceof TimeItemId, "items, not rows of the view");

        MetadataAggregator aggregator = new MetadataAggregator(source);
        ValueCount accessed = valueOf(aggregator.countValues(TIME_EVENT, items.engineOrder()), "accessed");
        filters.setResultSetFilter(FilterStateService.METADATA,
                ValueCountFilter.of(aggregator, TIME_EVENT, List.of(accessed), null), TIME_EVENT);
        ResultSet byPanel = search.refresh();
        assertEquals(itemsOfEvent("accessed"), rows(byPanel.engineOrder()), "the facet filter: the items accessed");
        assertEquals(accessed.getCount(), byPanel.size(), "as many as the panel counted");
        filters.clear(FilterStateService.METADATA);

        ColumnValueList list = ColumnValueList.count(source, search.refresh().engineOrder(), TIME_EVENT);
        ValueCount modified = valueOf(list.values(), "modified");
        ColumnFilters.set(filters, list.filterOf(List.of(modified)));
        ResultSet byHeader = search.refresh();
        assertEquals(itemsOfEvent("modified"), rows(byHeader.engineOrder()), "the header list: the items modified");
        assertEquals(modified.getCount(), byHeader.size(), "as many as the list counted");
    }

    /**
     * The listings of the active result set expand the rows with the view on,
     * through the facet filter of an event: a search, a refresh, the refresh
     * of a near-live reload; the listing without the facet slot (the recount
     * of the panel) lists every row of the view. The count and the search of
     * the extension API count and list the items with the event, with the view
     * on as without it.
     */
    @Test
    void onlyTheListingsOfTheActiveResultExpandTheRows() throws IOException {
        MetadataAggregator aggregator = new MetadataAggregator(source);
        ValueCount accessed = valueOf(aggregator.countValues(TIME_EVENT, search.getCurrent().engineOrder()),
                "accessed");
        filters.setResultSetFilter(FilterStateService.METADATA,
                ValueCountFilter.of(aggregator, TIME_EVENT, List.of(accessed), null), TIME_EVENT);
        long items = search.count("");
        assertEquals(itemsOfEvent("accessed").size(), items, "the API counts the items accessed");
        assertEquals(items, search.search("", 0, DOCS * 10).size(), "the API lists the items accessed");

        search.setTimelineView(true);
        List<String> expected = rowsOfEvent("accessed");
        assertEquals(expected, rows(search.runSearch("").engineOrder()), "a search: the rows accessed");
        assertEquals(expected, rows(search.refresh().engineOrder()), "a refresh: the rows accessed");
        assertEquals(allRows(), rows(search.refreshWithout(FilterStateService.METADATA).engineOrder()),
                "the listing without the facet slot: every row of the view");
        search.refresh();
        // a near-live reload: a new source over the same index, the facet filter rebuilt over it
        sessions.reload(InMemoryCase.of(reader));
        assertEquals(expected, rows(search.getCurrent().engineOrder()), "the near-live refresh: the rows accessed");

        assertEquals(items, search.count(""), "the API counts the same items with the view on");
        List<iped.rcp.api.ItemId> page = search.search("", 0, DOCS * 10);
        assertEquals(items, page.size(), "the API lists the same items with the view on");
        assertEquals(items, new HashSet<>(page).size(), "each item once, not a row per time stamp");
    }

    /**
     * The order of the pipeline with the view on: the combo, the duplicates,
     * the bookmarks and the similar faces and images filter items; the column
     * filters, the facet filter and the slots of third parties filter the rows
     * of the view, in that order. Without the view, and in the count of the
     * extension API, all filter items.
     */
    @Test
    void theRowsOfTheViewComeAfterTheSimilarityFiltersAndBeforeTheColumnAndFacetFilters() {
        List<String> applied = new CopyOnWriteArrayList<>();
        List<String> slots = List.of(FilterStateService.METADATA, FilterStateService.COLUMNS,
                FilterStateService.SIMILAR_IMAGES, FilterStateService.SIMILAR_FACES, FilterStateService.BOOKMARKS,
                FilterStateService.DUPLICATES, FilterStateService.COMBO, "t224:extension");
        // set in another order than the pipeline's
        for (String slot : slots) {
            filters.setResultSetFilter(slot, probe(slot, applied), slot);
        }

        search.setTimelineView(true);
        assertEquals(List.of(FilterStateService.COMBO + " items", FilterStateService.DUPLICATES + " items",
                FilterStateService.BOOKMARKS + " items", FilterStateService.SIMILAR_FACES + " items",
                FilterStateService.SIMILAR_IMAGES + " items", FilterStateService.COLUMNS + " rows of the view",
                FilterStateService.METADATA + " rows of the view", "t224:extension rows of the view"), applied,
                "the listing with the view on");

        applied.clear();
        search.count("");
        assertTrue(applied.stream().allMatch(step -> step.endsWith(" items")) && applied.size() == slots.size(),
                "the count of the extension API filters items: " + applied);

        applied.clear();
        search.setTimelineView(false);
        assertTrue(applied.stream().allMatch(step -> step.endsWith(" items")) && applied.size() == slots.size(),
                "the listing with the view off filters items: " + applied);
    }

    // ------------------------------------------------------------------

    /** A filter of slot {@code slot} that keeps every row and records whether it got items or rows of the view. */
    private static IResultSetFilter probe(String slot, List<String> applied) {
        return result -> {
            boolean view = result.getLength() > 0 && result.getItem(0) instanceof TimeItemId;
            applied.add(slot + (view ? " rows of the view" : " items"));
            return result;
        };
    }

    /** The counted value whose text is {@code text}. */
    private static ValueCount valueOf(List<? extends ValueCount> counted, String text) {
        for (ValueCount value : counted) {
            if (text.equals(value.getVal())) {
                return value;
            }
        }
        throw new AssertionError("no value " + text + " among " + counted);
    }

    /** Every row of the view, in the engine order: the expansion of every item. */
    private List<String> allRows() throws IOException {
        return rows(new TimelineResults(source).expandTimestamps(allItems()));
    }

    /** The rows of the view whose group of events holds {@code event}, in the engine order. */
    private List<String> rowsOfEvent(String event) throws IOException {
        MultiSearchResult expanded = new TimelineResults(source).expandTimestamps(allItems());
        SortedSetDocValues groups = source.getLeafReader().getSortedSetDocValues(ExtraProperties.TIME_EVENT_GROUPS);
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < expanded.getLength(); i++) {
            TimeItemId row = (TimeItemId) expanded.getItem(i);
            List<String> events = Arrays.asList(row.getTimeEventValue(groups).split(MetadataAggregator.EVENT_SEPARATOR));
            if (events.contains(event)) {
                rows.add(row(row));
            }
        }
        assertFalse(rows.isEmpty(), "some rows of " + event);
        return rows;
    }

    /** The items with the event {@code event}, in the engine order. */
    private List<String> itemsOfEvent(String event) throws IOException {
        Set<Integer> with = new HashSet<>();
        for (String row : rowsOfEvent(event)) {
            with.add(Integer.parseInt(row.substring(row.indexOf('/') + 1, row.indexOf(' '))));
        }
        List<String> items = new ArrayList<>();
        for (int doc = 0; doc < DOCS; doc++) {
            if (with.contains(doc)) {
                items.add(row(new ItemId(0, doc)));
            }
        }
        return items;
    }

    private static MultiSearchResult allItems() {
        IItemId[] ids = new IItemId[DOCS];
        float[] scores = new float[DOCS];
        for (int doc = 0; doc < DOCS; doc++) {
            ids[doc] = new ItemId(0, doc);
            scores[doc] = 1f;
        }
        return new MultiSearchResult(ids, scores);
    }

    private static List<String> rows(IMultiSearchResult result) {
        List<String> rows = new ArrayList<>(result.getLength());
        for (int i = 0; i < result.getLength(); i++) {
            rows.add(row(result.getItem(i)));
        }
        return rows;
    }

    /** An item, and the time stamp and event of a row of the view. */
    private static String row(IItemId item) {
        String row = item.getSourceId() + "/" + item.getId() + " ";
        if (item instanceof TimeItemId time) {
            row += "at " + time.getTimeStampOrd() + " of " + time.getTimeEventOrd();
        }
        return row;
    }
}
