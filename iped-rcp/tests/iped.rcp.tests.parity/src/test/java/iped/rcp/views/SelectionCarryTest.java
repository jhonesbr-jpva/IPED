package iped.rcp.views;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.core.search.ResultSet;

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
}
