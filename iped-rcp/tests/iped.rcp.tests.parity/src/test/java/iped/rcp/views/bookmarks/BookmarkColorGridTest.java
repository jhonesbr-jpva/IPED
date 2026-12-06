package iped.rcp.views.bookmarks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.awt.Color;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import iped.rcp.core.bookmarks.BookmarkColors;

/**
 * Task T171 (inventory BM-08): the color grid of the bookmark edit dialog
 * ({@link BookmarkColorGrid}) has the cells of the legacy
 * {@code BookmarkEditDialog} ({@code BookmarkEditDialog.java:100-135}): a grid
 * of 4 rows of 10 cells filled row by row, where the cell of column {@code x}
 * and row {@code y} has the color {@code x + 9y} of the legacy palette
 * ({@code BookmarkStandardColors.colors}, read by reflection) when {@code x <
 * 9}, the color {@code 36 + y} in the last column, and, at the last cell, the
 * color of the bookmark when the palette does not have it. The cell of the
 * color of the bookmark is the chosen one. No display.
 */
class BookmarkColorGridTest {

    private static final String LEGACY_COLORS = "iped.app.ui.bookmarks.BookmarkStandardColors";

    private static Object legacyStatic(String fieldName) throws ReflectiveOperationException {
        Field field = Class.forName(LEGACY_COLORS).getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(null);
    }

    /** The legacy palette, {@code 0xRRGGBB}. */
    private static int[] legacyPalette() throws ReflectiveOperationException {
        return Arrays.stream((Color[]) legacyStatic("colors")).mapToInt(color -> color.getRGB() & 0xFFFFFF).toArray();
    }

    /** The legacy palette position of a cell ({@code idx} of the legacy loop). */
    private static int legacyIndex(int column, int row, int standardCount) {
        return column < 9 ? column + row * 9 : standardCount + row;
    }

    @Test
    void theCellsHaveThePaletteColorsOfTheLegacyPositions() throws ReflectiveOperationException {
        int[] palette = legacyPalette();
        int standardCount = (Integer) legacyStatic("numStandardColors");
        BookmarkColorGrid grid = BookmarkColorGrid.of(palette[0]);
        List<BookmarkColorGrid.Cell> cells = grid.cells();
        assertEquals(palette.length, cells.size(), "a palette color needs no extra cell");
        for (int i = 0; i < cells.size(); i++) {
            BookmarkColorGrid.Cell cell = cells.get(i);
            assertEquals(i % BookmarkColorGrid.COLUMNS, cell.column(), "column of cell " + i);
            assertEquals(i / BookmarkColorGrid.COLUMNS, cell.row(), "row of cell " + i);
            assertEquals(palette[legacyIndex(cell.column(), cell.row(), standardCount)], cell.color(),
                    "color of the cell at (" + cell.column() + ", " + cell.row() + ")");
            assertEquals(i, grid.indexAt(cell.column(), cell.row()));
        }
        assertEquals(standardCount / 9, BookmarkColorGrid.ROWS, "legacy GridLayout(numStandardColors / 9, 10)");
    }

    @Test
    void everyPaletteColorIsCheckedInItsOwnCell() throws ReflectiveOperationException {
        int[] palette = legacyPalette();
        int standardCount = (Integer) legacyStatic("numStandardColors");
        for (int i = 0; i < palette.length; i++) {
            BookmarkColorGrid grid = BookmarkColorGrid.of(palette[i]);
            assertEquals(palette.length, grid.cells().size(), "no extra cell for palette color " + i);
            BookmarkColorGrid.Cell chosen = grid.cells().get(grid.currentIndex());
            assertEquals(palette[i], chosen.color(), "the chosen cell of palette color " + i);
            assertEquals(i, legacyIndex(chosen.column(), chosen.row(), standardCount),
                    "the legacy position of palette color " + i);
        }
    }

    @Test
    void aColorOutOfThePaletteIsCheckedInTheExtraCell() throws ReflectiveOperationException {
        int[] palette = legacyPalette();
        int defaultColor = ((Color) legacyStatic("defaultColor")).getRGB() & 0xFFFFFF;
        assertFalse(Arrays.stream(palette).anyMatch(color -> color == defaultColor),
                "the default color of a bookmark without one is out of the palette");
        for (int color : new int[] { 0x123456, defaultColor, 0xFFFFFF, 0x000000 }) {
            BookmarkColorGrid grid = BookmarkColorGrid.of(color);
            List<BookmarkColorGrid.Cell> cells = grid.cells();
            assertEquals(palette.length + 1, cells.size(), "an extra cell for " + Integer.toHexString(color));
            assertEquals(palette.length, grid.currentIndex(), "the extra cell is chosen");
            assertEquals(new BookmarkColorGrid.Cell(BookmarkColorGrid.COLUMNS - 1, BookmarkColorGrid.ROWS - 1, color),
                    cells.get(palette.length), "the extra cell is the last cell of the last column");
            assertEquals(Arrays.toString(BookmarkColorGrid.of(palette[0]).colors()),
                    Arrays.toString(Arrays.copyOf(grid.colors(), palette.length)), "the palette cells do not change");
        }
        // higher bits are not part of the color
        assertEquals(palette.length, BookmarkColorGrid.of(0xFF000000 | palette[5]).cells().size());
        assertEquals(BookmarkColors.palette().length, palette.length);
    }

    @Test
    void positionsOutOfTheGridHaveNoCell() {
        BookmarkColorGrid palette = BookmarkColorGrid.of(BookmarkColors.palette()[0]);
        BookmarkColorGrid extra = BookmarkColorGrid.of(0x123456);
        for (int[] position : new int[][] { { -1, 0 }, { 0, -1 }, { BookmarkColorGrid.COLUMNS, 0 },
                { 0, BookmarkColorGrid.ROWS } }) {
            assertEquals(-1, palette.indexAt(position[0], position[1]), Arrays.toString(position));
            assertEquals(-1, extra.indexAt(position[0], position[1]), Arrays.toString(position));
        }
        // the last cell exists only with a color out of the palette
        assertEquals(-1, palette.indexAt(BookmarkColorGrid.COLUMNS - 1, BookmarkColorGrid.ROWS - 1));
        assertEquals(BookmarkColorGrid.COLUMNS * BookmarkColorGrid.ROWS - 1,
                extra.indexAt(BookmarkColorGrid.COLUMNS - 1, BookmarkColorGrid.ROWS - 1));
    }
}
