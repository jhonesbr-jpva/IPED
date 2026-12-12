package iped.rcp.views;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.lucene.SlowCompositeReaderWrapper;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.TimelineRowKeys;

/**
 * Task T168 (inventory TB-14 and TB-02, FR-007): what the results views keep
 * highlighted when they list a new result set in place of the one they
 * listed, as the legacy table did — nothing for the rows of another query (a
 * search or a filter clears the selection), the lead item at its new row for
 * a sort of the same rows, every highlighted item still in the rows for the
 * refresh of a near-live reload (FR-029) — and the resolution of highlighted
 * rows by position against the listed result set. The lineage of the result
 * sets that {@link SelectionCarry} reads ({@link ResultSet#relationTo}) is
 * checked with the search service in {@code SearchServiceNearLiveTest}.
 *
 * <p>
 * Task T196 (d) (inventories TB-14 and FI-11, FR-029): the rows of the
 * timeline view ({@link TimeItemId}, task T081) of two result sets expanded by
 * two readers — the commit of a near-live reload brings new time stamps and
 * event groups, which move the ordinals of the ones before — are matched by
 * the item, the text of the time stamp and the text of the event group, read
 * from the two readers ({@link TimelineRowKeys}), not by the ordinal of the
 * earlier reader, which names another time stamp of the same item in the
 * later one. The readers are two commits of an index in memory, read through
 * the {@link SlowCompositeReaderWrapper} of the engine, as the case is.
 */
class SelectionCarryTest {

    private static final long LISTING = 1;
    private static final long OTHER_LISTING = 9;

    /** Items 10..14 at rows 0..4, listing 1, no sort. */
    private static final ResultSet LISTED = resultSet(1, LISTING, ResultSet.NO_SORT, 10, 11, 12, 13, 14);

    /**
     * A result set of the {@code listing} sorted by the sort {@code lastSort},
     * with the items {@code ids} in its rows.
     */
    private static ResultSet resultSet(long generation, long listing, long lastSort, int... ids) {
        IItemId[] items = new IItemId[ids.length];
        for (int i = 0; i < ids.length; i++) {
            items[i] = new iped.engine.data.ItemId(0, ids[i]);
        }
        MultiSearchResult result = new MultiSearchResult(items, new float[ids.length]);
        return new ResultSet("q", result, generation, null, true, false, result, listing, lastSort);
    }

    private static ItemId item(int id) {
        return new ItemId(0, id);
    }

    @Test
    void theRowsOfAnotherQueryKeepNothingHighlighted() {
        ResultSet search = resultSet(2, OTHER_LISTING, ResultSet.NO_SORT, 10, 11, 12, 13, 14);

        SelectionCarry.Carried carried = SelectionCarry.carry(LISTED, new int[] { 1, 3 }, 3, search);

        assertEquals(ResultSet.Relation.UNRELATED, carried.relation());
        assertTrue(carried.isEmpty(), "a new search or filter clears the selection, even over the same items");
        assertEquals(-1, carried.lead());

        SelectionCarry.Carried first = SelectionCarry.carry(null, new int[] { 0 }, 0, search);
        assertEquals(ResultSet.Relation.UNRELATED, first.relation(), "nothing listed before");
        assertTrue(first.isEmpty());
    }

    @Test
    void aSortHighlightsTheLeadItemAloneAtItsNewRow() {
        ResultSet sorted = resultSet(2, LISTING, 2, 14, 13, 12, 11, 10);

        SelectionCarry.Carried carried = SelectionCarry.carry(LISTED, new int[] { 1, 3 }, 3, sorted);

        assertEquals(ResultSet.Relation.REORDERED, carried.relation());
        // the lead item 13 moved from row 3 to row 1
        assertArrayEquals(new int[] { 1 }, carried.rows());
        assertEquals(1, carried.lead());
    }

    @Test
    void withoutALeadRowASortKeepsTheItemOfTheFirstHighlightedRow() {
        ResultSet sorted = resultSet(2, LISTING, 2, 14, 13, 12, 11, 10);

        // -1: no lead row; 4: a lead row that is not highlighted
        for (int lead : new int[] { -1, 4 }) {
            SelectionCarry.Carried carried = SelectionCarry.carry(LISTED, new int[] { 1, 3 }, lead, sorted);
            assertArrayEquals(new int[] { 3 }, carried.rows(), "item 11 moved from row 1 to row 3");
            assertEquals(3, carried.lead());
        }
    }

    @Test
    void aSortOfOtherRowsKeepsNothingWhenTheLeadItemIsGone() {
        ResultSet sorted = resultSet(2, LISTING, 2, 14, 12, 10);

        SelectionCarry.Carried carried = SelectionCarry.carry(LISTED, new int[] { 1, 3 }, 3, sorted);

        assertEquals(ResultSet.Relation.REORDERED, carried.relation());
        assertTrue(carried.isEmpty());
        assertEquals(-1, carried.lead());
    }

    @Test
    void aNearLiveRefreshKeepsEveryHighlightedItemStillListed() {
        // the reload added items 20 and 21 and dropped item 13
        ResultSet refreshed = resultSet(2, LISTING, ResultSet.NO_SORT, 10, 20, 11, 12, 14, 21);

        SelectionCarry.Carried carried = SelectionCarry.carry(LISTED, new int[] { 1, 3, 4 }, 4, refreshed);

        assertEquals(ResultSet.Relation.REFRESHED, carried.relation());
        assertArrayEquals(new int[] { 2, 4 }, carried.rows(), "items 11 and 14 at their new rows; 13 is gone");
        assertEquals(4, carried.lead(), "the lead item 14");
    }

    @Test
    void aNearLiveRefreshThatDroppedTheLeadItemLeadsWithTheFirstKeptRow() {
        ResultSet refreshed = resultSet(2, LISTING, ResultSet.NO_SORT, 10, 20, 11, 12, 14);

        SelectionCarry.Carried carried = SelectionCarry.carry(LISTED, new int[] { 1, 3, 4 }, 3, refreshed);

        assertArrayEquals(new int[] { 2, 4 }, carried.rows());
        assertEquals(2, carried.lead());

        ResultSet empty = resultSet(3, LISTING, ResultSet.NO_SORT);
        SelectionCarry.Carried none = SelectionCarry.carry(LISTED, new int[] { 1, 3 }, 3, empty);
        assertEquals(ResultSet.Relation.REFRESHED, none.relation());
        assertTrue(none.isEmpty());
    }

    @Test
    void aNearLiveRefreshOfASortedListingKeepsTheItemsInTheSortedRows() {
        ResultSet sorted = resultSet(2, LISTING, 2, 14, 13, 12, 11, 10);
        ResultSet refreshed = resultSet(3, LISTING, 2, 21, 14, 13, 12, 11, 10);

        SelectionCarry.Carried carried = SelectionCarry.carry(sorted, new int[] { 0, 2 }, 0, refreshed);

        assertEquals(ResultSet.Relation.REFRESHED, carried.relation());
        assertArrayEquals(new int[] { 1, 3 }, carried.rows());
        assertEquals(1, carried.lead());
    }

    @Test
    void highlightedRowsOutOfTheListedResultSetAreLeftOut() {
        ResultSet refreshed = resultSet(2, LISTING, ResultSet.NO_SORT, 10, 11, 12, 13, 14);

        SelectionCarry.Carried carried = SelectionCarry.carry(LISTED, new int[] { -1, 2, 5, 40 }, 40, refreshed);

        assertArrayEquals(new int[] { 2 }, carried.rows());
        assertEquals(2, carried.lead());
        assertTrue(SelectionCarry.carry(LISTED, new int[] { 5, 6 }, 5, refreshed).isEmpty());
        assertTrue(SelectionCarry.carry(LISTED, new int[0], -1, refreshed).isEmpty());
    }

    @Test
    void inRangeKeepsThePositionsOfTheResultSetAscending() {
        int[] rows = { 4, -1, 0, 5, 2, 9 };

        assertArrayEquals(new int[] { 0, 2, 4 }, SelectionCarry.inRange(rows, LISTED));
        assertArrayEquals(new int[] { 4, -1, 0, 5, 2, 9 }, rows, "the rows of the caller are not changed");
        assertArrayEquals(new int[] { 0, 1 }, SelectionCarry.inRange(new int[] { 1, 0 }, LISTED));
        assertArrayEquals(new int[0], SelectionCarry.inRange(rows, null), "no result set listed");
        assertArrayEquals(new int[0], SelectionCarry.inRange(new int[0], LISTED));
        assertArrayEquals(new int[0], SelectionCarry.inRange(new int[] { 5, -3 }, LISTED));
    }

    @Test
    void allRowsAreEveryRowAscending() {
        assertArrayEquals(new int[] { 0, 1, 2, 3 }, SelectionCarry.allRows(4));
        assertArrayEquals(new int[0], SelectionCarry.allRows(0));
        assertArrayEquals(new int[0], SelectionCarry.allRows(-1));
    }

    /**
     * The rows a view takes out after highlighting every row, when most of
     * the rows stay highlighted (the refresh of a near-live reload after
     * Ctrl+A): the rows of the result set not among the highlighted ones.
     */
    @Test
    void complementHasTheOtherRowsAscending() {
        assertArrayEquals(new int[] { 0, 2, 5 }, SelectionCarry.complement(new int[] { 1, 3, 4, 6 }, 7));
        assertArrayEquals(new int[0], SelectionCarry.complement(new int[] { 0, 1, 2 }, 3), "every row");
        assertArrayEquals(new int[] { 0, 1, 2 }, SelectionCarry.complement(new int[0], 3), "no row");
        assertArrayEquals(new int[] { 1, 3 }, SelectionCarry.complement(new int[] { -2, 0, 0, 2, 2, 4, 5, 9 }, 5),
                "repeated rows and rows out of range are ignored");
        assertArrayEquals(new int[0], SelectionCarry.complement(new int[] { 0, 1 }, 0), "no rows in the result set");

        int size = 502_283;
        int[] kept = SelectionCarry.complement(new int[] { 7, size - 1 }, size);
        int[] others = SelectionCarry.complement(kept, size);
        assertArrayEquals(new int[] { 7, size - 1 }, others, "the complement of the complement");
        assertEquals(size - 2, kept.length);
    }

    /**
     * Review of task T183: the rows a view changes to go from one highlight
     * to another (a Ctrl+click in the gallery over a range of the table takes
     * one row out of it or puts one in), or none when too many rows differ.
     */
    @Test
    void theDifferenceHasTheRowsToTakeOutAndToPutIn() {
        SelectionCarry.Difference one = SelectionCarry.difference(new int[] { 1, 2, 3, 4 }, new int[] { 1, 2, 4 }, 5);
        assertArrayEquals(new int[] { 3 }, one.out(), "a row taken out");
        assertArrayEquals(new int[0], one.in());
        SelectionCarry.Difference added = SelectionCarry.difference(new int[] { 1, 4 }, new int[] { 0, 1, 4, 9 }, 5);
        assertArrayEquals(new int[0], added.out());
        assertArrayEquals(new int[] { 0, 9 }, added.in(), "rows put in, at both ends");
        SelectionCarry.Difference both = SelectionCarry.difference(new int[] { 1, 3, 5 }, new int[] { 2, 3, 6 }, 4);
        assertArrayEquals(new int[] { 1, 5 }, both.out());
        assertArrayEquals(new int[] { 2, 6 }, both.in());
        SelectionCarry.Difference same = SelectionCarry.difference(new int[] { 1, 2 }, new int[] { 1, 2 }, 0);
        assertArrayEquals(new int[0], same.out(), "no row differs");
        assertArrayEquals(new int[0], same.in());
        assertNull(SelectionCarry.difference(new int[] { 1, 3, 5 }, new int[] { 2, 3, 6 }, 3), "four rows differ");
        assertNull(SelectionCarry.difference(new int[0], new int[] { 1, 2, 3 }, 2), "more rows than the most");
        assertArrayEquals(new int[] { 1, 2, 3 }, SelectionCarry.difference(new int[0], new int[] { 1, 2, 3 }, 3).in());

        int range = 100_000;
        int[] rows = SelectionCarry.allRows(range);
        int[] left = SelectionCarry.complement(new int[] { 3 }, range);
        SelectionCarry.Difference ctrlClick = SelectionCarry.difference(rows, left, 1_000);
        assertArrayEquals(new int[] { 3 }, ctrlClick.out(), "a Ctrl+click on row 3 of a range of 100,000 rows");
        assertArrayEquals(new int[0], ctrlClick.in());
        assertArrayEquals(new int[] { 3 }, SelectionCarry.difference(left, rows, 1_000).in(), "and back");
    }

    /** The rows read by position resolve every highlighted row, also the ones a virtual table never painted. */
    @Test
    void itemsOfResolvesEveryRowByPosition() {
        assertEquals(List.of(item(13), item(10), item(14)), SelectionCarry.itemsOf(LISTED, new int[] { 3, 0, 4 }));
        assertEquals(List.of(item(11)), SelectionCarry.itemsOf(LISTED, new int[] { -1, 1, 5 }));
        assertEquals(List.of(), SelectionCarry.itemsOf(null, new int[] { 0 }));

        int rows = 150_000;
        int[] ids = new int[rows];
        int[] all = new int[rows];
        for (int i = 0; i < rows; i++) {
            ids[i] = i;
            all[i] = i;
        }
        List<ItemId> items = SelectionCarry.itemsOf(resultSet(5, 5, ResultSet.NO_SORT, ids), all);
        assertEquals(rows, items.size(), "every row of a select-all");
        assertEquals(item(rows - 1), items.get(rows - 1));
    }

    @Test
    void leadRowIsTheRowOfTheItemAmongTheRows() {
        assertEquals(3, SelectionCarry.leadRow(LISTED, new int[] { 1, 3 }, item(13)));
        assertEquals(1, SelectionCarry.leadRow(LISTED, new int[] { 1, 3 }, item(12)), "not highlighted: the first row");
        assertEquals(1, SelectionCarry.leadRow(LISTED, new int[] { 1, 3 }, null));
        assertEquals(1, SelectionCarry.leadRow(null, new int[] { 1, 3 }, item(13)));
        assertEquals(-1, SelectionCarry.leadRow(LISTED, new int[0], item(13)));
        assertEquals(1, SelectionCarry.leadRow(LISTED, new int[] { 1, 3 }, new ItemId(1, 13)), "another source");
    }

    @Test
    void contextOfSelectsTheItemsOfTheRowsWithTheLeadActive() {
        SelectionContext context = SelectionCarry.contextOf(LISTED, new int[] { 1, 3 }, 3, "origin", null);

        assertEquals(item(13), context.activeItem());
        assertEquals(List.of(item(11), item(13)), context.selectedItems());
        assertEquals("origin", context.originPartId());

        SelectionContext noLead = SelectionCarry.contextOf(LISTED, new int[] { 1, 3 }, -1, "origin", null);
        assertEquals(item(11), noLead.activeItem(), "without a lead row, the first item");

        SelectionContext empty = SelectionCarry.contextOf(LISTED, new int[0], -1, "origin", null);
        assertNull(empty.activeItem(), "nothing highlighted: the empty selection that empties the viewers");
        assertTrue(empty.selectedItems().isEmpty());

        // task T151, inventory TB-02: the legacy table shows the item of its
        // lead row, also a row a Ctrl+click just deselected, while rows remain
        SelectionContext deselectedLead = SelectionCarry.contextOf(LISTED, new int[] { 1 }, 3, "origin", null);
        assertEquals(item(13), deselectedLead.activeItem(), "the lead row deselected: still the active item");
        assertEquals(List.of(item(11)), deselectedLead.selectedItems());

        // and clears the viewers when no row is left (ResultTableListener.java:82-89)
        SelectionContext emptiedWithLead = SelectionCarry.contextOf(LISTED, new int[0], 3, "origin", null);
        assertNull(emptiedWithLead.activeItem(), "no row left: no active item, whatever the lead row");
        assertTrue(emptiedWithLead.selectedItems().isEmpty());
    }

    /**
     * The same selection is the same object, so publishing it again changes
     * nothing in the application context and the viewers do not reload (a
     * near-live refresh that keeps the highlighted items as they were).
     */
    @Test
    void contextOfKeepsThePreviousSelectionWhenItSelectsTheSameItems() {
        SelectionContext previous = new SelectionContext(item(13), List.of(item(11), item(13)), "another part");
        ResultSet refreshed = resultSet(2, LISTING, ResultSet.NO_SORT, 20, 10, 11, 12, 13, 14);

        assertSame(previous, SelectionCarry.contextOf(refreshed, new int[] { 2, 4 }, 4, "origin", previous));

        SelectionContext otherActive = SelectionCarry.contextOf(refreshed, new int[] { 2, 4 }, 2, "origin", previous);
        assertNotSame(previous, otherActive);
        assertEquals(item(11), otherActive.activeItem());
        assertEquals("origin", otherActive.originPartId());

        SelectionContext otherItems = SelectionCarry.contextOf(refreshed, new int[] { 4 }, 4, "origin", previous);
        assertNotSame(previous, otherItems);
        assertEquals(List.of(item(13)), otherItems.selectedItems());

        SelectionContext emptied = new SelectionContext(null, List.of(), "origin");
        assertSame(emptied, SelectionCarry.contextOf(refreshed, new int[0], -1, "origin", emptied));
    }

    // ------------------------------------------------------------------
    // T196 (d): rows of the timeline view of two readers

    private static final String TS_2020 = "2020-01-01 10:00:00";
    private static final String TS_MAY = "2021-05-01 10:00:00";
    private static final String TS_JUNE = "2021-06-01 10:00:00";
    private static final String TS_JULY = "2021-07-01 10:00:00";
    private static final String ACCESSED = "Accessed";
    private static final String CREATED = "Created";
    private static final String MODIFIED = "Modified";

    /** The ordinal of {@code term} in the sorted set doc values of {@code field} of {@code reader}. */
    private static int ord(LeafReader reader, String field, String term) throws IOException {
        SortedSetDocValues values = reader.getSortedSetDocValues(field);
        long ord = values.lookupTerm(new BytesRef(term));
        assertTrue(ord >= 0, term + " in " + field);
        return (int) ord;
    }

    /** A row of the timeline view of item {@code id} at {@code timeStamp}, for {@code event}, as {@code reader} expanded it. */
    private static TimeItemId row(TimelineResults expansion, LeafReader reader, int id, String timeStamp,
            String event) throws IOException {
        return new TimeItemId(expansion, 0, id, ord(reader, BasicProps.TIMESTAMP, timeStamp),
                ord(reader, ExtraProperties.TIME_EVENT_GROUPS, event));
    }

    /** One document with {@code timeStamp} and {@code event}: their terms join the doc values. */
    private static void add(IndexWriter writer, String timeStamp, String event) throws IOException {
        Document doc = new Document();
        doc.add(new SortedSetDocValuesField(BasicProps.TIMESTAMP, new BytesRef(timeStamp)));
        doc.add(new SortedSetDocValuesField(ExtraProperties.TIME_EVENT_GROUPS, new BytesRef(event)));
        writer.addDocument(doc);
    }

    private static ResultSet timeline(long generation, long listing, long lastSort, IItemId... rows) {
        MultiSearchResult result = new MultiSearchResult(rows, new float[rows.length]);
        return new ResultSet("q", result, generation, null, true, false, result, listing, lastSort);
    }

    /**
     * Item 10 has a row in May (created) and one in July (modified), item 11
     * one in July (modified). The commit of the reload brings item 12, with a
     * time stamp of 2020 accessed: every time stamp and event group of the
     * first commit moves one ordinal up, and the ordinal of the July row of
     * item 10 in the first reader names its May row in the second. The July
     * rows stay highlighted at their new rows, the lead row too.
     */
    @Test
    void aNearLiveRefreshKeepsTheTimelineRowsOfTheSameTimeStampsAndEvents() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, TS_MAY, CREATED);
            add(writer, TS_JULY, MODIFIED);
            try (DirectoryReader first = DirectoryReader.open(writer)) {
                LeafReader before = SlowCompositeReaderWrapper.wrap(first);
                TimelineResults firstExpansion = new TimelineResults(null);
                TimeItemId mayOf10 = row(firstExpansion, before, 10, TS_MAY, CREATED);
                TimeItemId julyOf10 = row(firstExpansion, before, 10, TS_JULY, MODIFIED);
                TimeItemId julyOf11 = row(firstExpansion, before, 11, TS_JULY, MODIFIED);
                ResultSet listed = timeline(1, LISTING, ResultSet.NO_SORT, mayOf10, julyOf10, julyOf11);

                add(writer, TS_2020, ACCESSED);
                try (DirectoryReader second = DirectoryReader.open(writer)) {
                    LeafReader after = SlowCompositeReaderWrapper.wrap(second);
                    assertTrue(second.leaves().size() > 1, "the commit added a segment");
                    TimelineResults secondExpansion = new TimelineResults(null);
                    TimeItemId accessedOf12 = row(secondExpansion, after, 12, TS_2020, ACCESSED);
                    TimeItemId newMayOf10 = row(secondExpansion, after, 10, TS_MAY, CREATED);
                    TimeItemId newJulyOf10 = row(secondExpansion, after, 10, TS_JULY, MODIFIED);
                    TimeItemId newJulyOf11 = row(secondExpansion, after, 11, TS_JULY, MODIFIED);
                    ResultSet refreshed = timeline(2, LISTING, ResultSet.NO_SORT, accessedOf12, newMayOf10,
                            newJulyOf10, newJulyOf11);
                    // the trap: the ordinal of the July row of the first reader is
                    // the one of the May row in the second, the item the same
                    assertEquals(julyOf10.getTimeStampOrd(), newMayOf10.getTimeStampOrd());
                    assertEquals(julyOf10, newMayOf10, "the engine compares the rows by the ordinal");

                    Map<ResultSet, LeafReader> readers = Map.of(listed, before, refreshed, after);
                    SelectionCarry.Carried carried = SelectionCarry.carry(listed, new int[] { 1, 2 }, 1, refreshed,
                            readers::get);

                    assertEquals(ResultSet.Relation.REFRESHED, carried.relation());
                    assertArrayEquals(new int[] { 2, 3 }, carried.rows(), "the July rows, not the May row of item 10");
                    assertEquals(2, carried.lead(), "the July row of item 10 leads");

                    // a row whose time stamp the new reader lacks is not kept (here: none);
                    // the keys of the first rows in the terms of the second
                    List<TimelineRowKeys.Key> keys = TimelineRowKeys.keysIn(List.of(mayOf10, julyOf10), before,
                            after);
                    assertEquals(List.of(TimelineRowKeys.keyOf(newMayOf10), TimelineRowKeys.keyOf(newJulyOf10)),
                            keys);
                }
            }
        }
    }

    /**
     * A sort of the rows listed by the second reader in place of the rows of
     * the first (a sort chosen before the view listed the refresh): the lead
     * row is found again by its time stamp and event, not by its ordinal.
     */
    @Test
    void aSortOfRowsOfAnotherReaderKeepsTheLeadTimelineRow() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, TS_MAY, CREATED);
            add(writer, TS_JULY, MODIFIED);
            try (DirectoryReader first = DirectoryReader.open(writer)) {
                LeafReader before = SlowCompositeReaderWrapper.wrap(first);
                TimelineResults firstExpansion = new TimelineResults(null);
                ResultSet listed = timeline(1, LISTING, ResultSet.NO_SORT,
                        row(firstExpansion, before, 10, TS_MAY, CREATED),
                        row(firstExpansion, before, 10, TS_JULY, MODIFIED));

                add(writer, TS_JUNE, ACCESSED);
                try (DirectoryReader second = DirectoryReader.open(writer)) {
                    LeafReader after = SlowCompositeReaderWrapper.wrap(second);
                    TimelineResults secondExpansion = new TimelineResults(null);
                    // sorted by time stamp, newest first
                    ResultSet sorted = timeline(3, LISTING, 3, row(secondExpansion, after, 10, TS_JULY, MODIFIED),
                            row(secondExpansion, after, 12, TS_JUNE, ACCESSED),
                            row(secondExpansion, after, 10, TS_MAY, CREATED));

                    Map<ResultSet, LeafReader> readers = Map.of(listed, before, sorted, after);
                    SelectionCarry.Carried carried = SelectionCarry.carry(listed, new int[] { 1 }, 1, sorted,
                            readers::get);

                    assertEquals(ResultSet.Relation.REORDERED, carried.relation());
                    assertArrayEquals(new int[] { 0 }, carried.rows(), "the July row of item 10, now first");
                    assertEquals(0, carried.lead());
                }
            }
        }
    }

    /**
     * The reader of the rows listed before was closed (two reloads came before
     * the view listed the refresh): nothing of the timeline stays highlighted,
     * rather than rows that show other time stamps.
     */
    @Test
    void timelineRowsOfAClosedReaderKeepNothingHighlighted() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, TS_MAY, CREATED);
            add(writer, TS_JULY, MODIFIED);
            DirectoryReader first = DirectoryReader.open(writer);
            LeafReader before = SlowCompositeReaderWrapper.wrap(first);
            TimelineResults firstExpansion = new TimelineResults(null);
            ResultSet listed = timeline(1, LISTING, ResultSet.NO_SORT,
                    row(firstExpansion, before, 10, TS_MAY, CREATED),
                    row(firstExpansion, before, 10, TS_JULY, MODIFIED));
            first.close();

            add(writer, TS_2020, ACCESSED);
            try (DirectoryReader second = DirectoryReader.open(writer)) {
                LeafReader after = SlowCompositeReaderWrapper.wrap(second);
                TimelineResults secondExpansion = new TimelineResults(null);
                ResultSet refreshed = timeline(2, LISTING, ResultSet.NO_SORT,
                        row(secondExpansion, after, 12, TS_2020, ACCESSED),
                        row(secondExpansion, after, 10, TS_MAY, CREATED),
                        row(secondExpansion, after, 10, TS_JULY, MODIFIED));

                Map<ResultSet, LeafReader> readers = Map.of(listed, before, refreshed, after);
                SelectionCarry.Carried carried = SelectionCarry.carry(listed, new int[] { 1 }, 1, refreshed,
                        readers::get);

                assertEquals(ResultSet.Relation.REFRESHED, carried.relation());
                assertTrue(carried.isEmpty(), "nothing highlighted rather than the row of another time stamp");
            }
        }
    }

    /** The timeline rows of one reader (a sort, a refresh without reload) match by the engine ids, as before. */
    @Test
    void timelineRowsOfTheSameReaderMatchByTheirIds() throws IOException {
        try (Directory directory = new ByteBuffersDirectory();
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig())) {
            add(writer, TS_MAY, CREATED);
            add(writer, TS_JULY, MODIFIED);
            try (DirectoryReader first = DirectoryReader.open(writer)) {
                LeafReader reader = SlowCompositeReaderWrapper.wrap(first);
                TimelineResults expansion = new TimelineResults(null);
                TimeItemId may = row(expansion, reader, 10, TS_MAY, CREATED);
                TimeItemId july = row(expansion, reader, 10, TS_JULY, MODIFIED);
                ResultSet listed = timeline(1, LISTING, ResultSet.NO_SORT, may, july);
                ResultSet refreshed = timeline(2, LISTING, ResultSet.NO_SORT, july, may);

                SelectionCarry.Carried carried = SelectionCarry.carry(listed, new int[] { 1 }, 1, refreshed,
                        resultSet -> reader);

                assertArrayEquals(new int[] { 0 }, carried.rows());
                assertEquals(0, carried.lead());
            }
        }
    }
}
