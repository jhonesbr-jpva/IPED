package iped.rcp.views.bookmarks;

import java.util.ArrayList;
import java.util.List;

import iped.rcp.core.bookmarks.BookmarkColors;

/**
 * The cells of the color grid of the bookmark edit dialog (task T171,
 * inventory BM-08), laid out as the legacy {@code BookmarkEditDialog} lays out
 * its color buttons ({@code BookmarkEditDialog.java:100-135}): {@link #ROWS}
 * rows of {@link #COLUMNS} cells, filled row by row. The first nine columns
 * hold the {@link BookmarkColors#STANDARD_COUNT} standard colors, nine per row,
 * and the last column the three grays of the palette and, in its last row, the
 * current color of the bookmark when the palette does not have it. The cell
 * of the current color is the chosen one. Toolkit free.
 */
public final class BookmarkColorGrid {

    /** Cells per row (legacy {@code GridLayout(numStandardColors / 9, 10, 2, 2)}). */
    public static final int COLUMNS = 10;

    /** Rows of the grid. */
    public static final int ROWS = BookmarkColors.STANDARD_COUNT / 9;

    /** Gap between two cells, in points (the legacy grid gaps). */
    public static final int GAP = 2;

    /** Standard colors per row: the cells before the last column. */
    private static final int STANDARD_PER_ROW = 9;

    /** A cell: its column, its row and its color, {@code 0xRRGGBB}. */
    public record Cell(int column, int row, int color) {
    }

    private final List<Cell> cells;
    private final int current;

    private BookmarkColorGrid(List<Cell> cells, int current) {
        this.cells = List.copyOf(cells);
        this.current = current;
    }

    /**
     * The grid of a bookmark color, as the legacy dialog fills it: the palette
     * colors, then the color itself in an extra cell when the palette does not
     * have it.
     *
     * @param currentColor
     *            the color of the bookmark, {@code 0xRRGGBB} (the default color
     *            for a bookmark without one, {@link BookmarkColors#orDefault})
     */
    public static BookmarkColorGrid of(int currentColor) {
        int[] palette = BookmarkColors.palette();
        int rgb = currentColor & 0xFFFFFF;
        List<Cell> cells = new ArrayList<>(palette.length + 1);
        int chosen = -1;
        boolean seen = false;
        int column = 0;
        int row = 0;
        for (int i = 0; i <= palette.length; i++) {
            int index = column < STANDARD_PER_ROW ? column + row * STANDARD_PER_ROW
                    : BookmarkColors.STANDARD_COUNT + row;
            int color;
            boolean checked = false;
            if (index >= palette.length) {
                if (seen) {
                    break;
                }
                // a color out of the palette gets the extra cell
                color = rgb;
                checked = true;
            } else {
                color = palette[index];
                if (color == rgb) {
                    checked = true;
                    seen = true;
                }
            }
            if (checked) {
                // legacy: the last checked button is the selected one
                chosen = cells.size();
            }
            cells.add(new Cell(column, row, color));
            if (++column == COLUMNS) {
                column = 0;
                row++;
            }
        }
        return new BookmarkColorGrid(cells, chosen);
    }

    /** The cells, row by row. */
    public List<Cell> cells() {
        return cells;
    }

    /** The colors of the cells, row by row, {@code 0xRRGGBB}. */
    public int[] colors() {
        return cells.stream().mapToInt(Cell::color).toArray();
    }

    /** Position in {@link #cells()} of the cell of the current color. */
    public int currentIndex() {
        return current;
    }

    /** Position in {@link #cells()} of the cell at a column and a row, or -1 when there is none. */
    public int indexAt(int column, int row) {
        if (column < 0 || column >= COLUMNS || row < 0) {
            return -1;
        }
        int index = row * COLUMNS + column;
        return index < cells.size() ? index : -1;
    }
}
