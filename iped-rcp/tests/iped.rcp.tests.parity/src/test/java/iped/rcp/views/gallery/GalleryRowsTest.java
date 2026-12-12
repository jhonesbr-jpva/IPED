package iped.rcp.views.gallery;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

/**
 * Task T183 (inventory GA-09 and DV-25): the rows the menu and the keys of
 * the gallery act on. The gallery selects at most
 * {@link GalleryPart#MAX_SELECTED_CELLS} cells; a larger selection of the rows
 * it lists (Ctrl+A in the gallery or in the results table it follows) keeps at
 * most one cell, which stands for the whole selection, and the actions act on
 * every row of it, as the legacy gallery, whose cells are the rows of the
 * table, acts on every selected row. Up to the limit nothing changes: the
 * actions act on the selected cells. The SWTBot side, on the 502,283 rows of
 * the case copy, is {@code FiltersGalleryTest}.
 */
class GalleryRowsTest {

    private static final int MAX = GalleryPart.MAX_SELECTED_CELLS;
    private static final long LISTED = 7;

    /** Rows 0..n-1. */
    private static int[] rows(int n) {
        int[] rows = new int[n];
        Arrays.setAll(rows, i -> i);
        return rows;
    }

    @Test
    void upToTheLimitTheCellsHoldTheWholeSelection() {
        assertNull(GalleryRows.sharedOf(LISTED, rows(MAX), MAX), "the cells hold them all");
        assertNull(GalleryRows.sharedOf(LISTED, rows(1), MAX));
        assertNull(GalleryRows.sharedOf(LISTED, new int[0], MAX));
        GalleryRows.Shared shared = GalleryRows.sharedOf(LISTED, rows(MAX + 1), MAX);
        assertNotNull(shared, "one row more than the cells hold");
        assertArrayEquals(rows(MAX + 1), shared.rows());
    }

    @Test
    void withoutASelectionAboveTheLimitTheActionsActOnTheSelectedCells() {
        int[] cells = { 3, 4, 9 };
        assertSame(cells, GalleryRows.actedOn(cells, null, LISTED));
        int[] none = {};
        assertSame(none, GalleryRows.actedOn(none, null, LISTED));
    }

    @Test
    void aboveTheLimitTheActionsActOnEveryRowOfTheSelection() {
        int[] all = rows(502_283);
        GalleryRows.Shared shared = GalleryRows.sharedOf(LISTED, all, MAX);
        // the lead cell stands for the selection
        assertSame(all, GalleryRows.actedOn(new int[] { 17 }, shared, LISTED));
        // no cell: the table had no lead row (Ctrl+A of the table with nothing highlighted)
        assertSame(all, GalleryRows.actedOn(new int[0], shared, LISTED));
        // a right click made another cell of the selection stand for it
        assertSame(all, GalleryRows.actedOn(new int[] { 502_282 }, shared, LISTED));
    }

    @Test
    void cellsOfTheirOwnAreTheSelectionAgain() {
        int[] some = rows(20_000);
        GalleryRows.Shared shared = GalleryRows.sharedOf(LISTED, some, MAX);
        // a cell out of the selection (a right click selected it alone)
        int[] outside = { 30_000 };
        assertSame(outside, GalleryRows.actedOn(outside, shared, LISTED));
        // more than the one cell that stands for the selection
        int[] two = { 1, 2 };
        assertSame(two, GalleryRows.actedOn(two, shared, LISTED));
    }

    @Test
    void aSelectionOfAnotherListingActsOnNothingOfIt() {
        GalleryRows.Shared shared = GalleryRows.sharedOf(LISTED, rows(MAX + 5), MAX);
        int[] cells = { 2 };
        assertSame(cells, GalleryRows.actedOn(cells, shared, LISTED + 1), "rows of a result set no longer listed");
    }

    @Test
    void upToTheLimitEveryRowHasItsCell() {
        int[] some = { 1, 4, 9 };
        assertSame(some, GalleryRows.cellsOf(some, 4, null), "the cells hold the whole selection");
        // the lead row a Ctrl+click took out stays the lead, without a cell, as before
        assertSame(some, GalleryRows.cellsOf(some, 5, null));
        assertSame(some, GalleryRows.cellsOf(some, -1, null));
    }

    /**
     * Review of task T183: above the limit only the lead row keeps a cell,
     * standing for the selection, and only while it is one of its rows. A
     * Ctrl+click in the results table took the lead row out of a selection of
     * every row: the gallery, which followed the table, selected the cell of
     * that row, and its menu and keys acted on that row alone, which was no
     * longer highlighted.
     */
    @Test
    void aboveTheLimitOnlyALeadRowOfTheSelectionKeepsACell() {
        int[] all = rows(502_283);
        GalleryRows.Shared shared = GalleryRows.sharedOf(LISTED, all, MAX);
        assertArrayEquals(new int[] { 17 }, GalleryRows.cellsOf(all, 17, shared), "the lead cell stands for it");
        assertArrayEquals(new int[0], GalleryRows.cellsOf(all, -1, shared), "no lead row, no cell");

        // a Ctrl+click in the table on row 17: every row but 17, the lead row still 17
        int[] left = new int[all.length - 1];
        System.arraycopy(all, 0, left, 0, 17);
        System.arraycopy(all, 18, left, 17, all.length - 18);
        GalleryRows.Shared after = GalleryRows.sharedOf(LISTED, left, MAX);
        int[] cells = GalleryRows.cellsOf(left, 17, after);
        assertArrayEquals(new int[0], cells, "the row taken out keeps no cell");
        assertSame(left, GalleryRows.actedOn(cells, after, LISTED), "the actions act on every row left");
        // the same click again puts the row back, and its cell stands for the selection again
        assertArrayEquals(new int[] { 17 }, GalleryRows.cellsOf(all, 17, shared));
    }

    @Test
    void theSelectionKnowsItsRows() {
        GalleryRows.Shared shared = GalleryRows.sharedOf(LISTED, new int[] { 2, 5, 10_000, 10_001, 40_000 }, 4);
        assertTrue(shared.contains(2));
        assertTrue(shared.contains(40_000));
        assertFalse(shared.contains(3));
        assertFalse(shared.contains(-1));
        assertFalse(shared.contains(40_001));
    }
}
