package iped.rcp.views.gallery;

import java.util.Arrays;

/**
 * The rows the gallery acts on (task T183, inventory GA-09 and DV-25). The
 * gallery selects at most {@link GalleryPart#MAX_SELECTED_CELLS} cells, so a
 * larger selection of the rows it lists — Ctrl+A in the gallery, or a
 * selection of the results table it follows, a Ctrl+A of the table among them
 * — keeps at most one cell selected in the widget, the lead cell, which stands
 * for the whole selection ({@link Shared}). The menu and the keys of the
 * gallery then act on every row of that selection, resolved against the
 * result set the gallery lists, as the legacy gallery, whose cells are the
 * rows of the results table, acts on every selected row: it passes its mouse
 * releases and its keys to the listeners of the table, which act on the
 * selected rows of the table ({@code GalleryListener.java:87-99},
 * {@code ResultTableListener.java:155-171,186-205}), and its selection has no
 * limit ({@code GalleryTable}: a {@code BitSet}). Toolkit free.
 */
final class GalleryRows {

    private GalleryRows() {
    }

    /**
     * A selection of more than {@link GalleryPart#MAX_SELECTED_CELLS} rows
     * (ascending) of the result set of {@code generation}, for which the
     * gallery selects at most one cell.
     */
    record Shared(long generation, int[] rows) {

        /** Whether {@code row} is one of the rows of the selection. */
        boolean contains(int row) {
            return Arrays.binarySearch(rows, row) >= 0;
        }
    }

    /**
     * The selection the gallery holds for {@code rows} (ascending) of the
     * result set of {@code generation}: a {@link Shared} selection when they
     * are more than {@code maxCells}, otherwise {@code null}, the cells
     * holding them all.
     */
    static Shared sharedOf(long generation, int[] rows, int maxCells) {
        return rows.length > maxCells ? new Shared(generation, rows) : null;
    }

    /**
     * The rows whose cells the gallery selects for a selection of {@code rows}
     * (ascending) whose lead row is {@code lead} ({@code -1}: none): every row
     * while the cells hold them all ({@code shared} is {@code null}); above
     * that the lead row alone when it is one of {@code rows}, its cell standing
     * for the whole selection, and no row when it is not one of them — a
     * Ctrl+click in the results table or in the gallery took it out of the
     * selection, and the legacy gallery shows the cell of that row unselected
     * while it acts on the rows still selected (review of task T183: the cell
     * of a row taken out by a Ctrl+click in the table stood for the selection,
     * and the menu and the keys acted on that row alone).
     */
    static int[] cellsOf(int[] rows, int lead, Shared shared) {
        if (shared == null) {
            return rows;
        }
        return lead >= 0 && shared.contains(lead) ? new int[] { lead } : new int[0];
    }

    /**
     * The rows the menu and the keys of the gallery act on: every row of
     * {@code shared} while it is a selection of the result set the gallery
     * lists ({@code listedGeneration}) and the gallery holds at most one cell,
     * a row of that selection, for it; otherwise the rows of the selected
     * cells, {@code cells} (ascending).
     */
    static int[] actedOn(int[] cells, Shared shared, long listedGeneration) {
        if (shared == null || shared.generation() != listedGeneration || cells.length > 1
                || (cells.length == 1 && !shared.contains(cells[0]))) {
            return cells;
        }
        return shared.rows();
    }
}
