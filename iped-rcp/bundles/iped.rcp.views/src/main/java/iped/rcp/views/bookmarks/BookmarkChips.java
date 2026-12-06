package iped.rcp.views.bookmarks;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToIntFunction;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Rectangle;

import iped.rcp.core.bookmarks.BookmarkColors;

/**
 * The bookmark cell of the results table as the legacy
 * {@code bookmarks/BookmarkCellRenderer.java} paints it (task T110, inventory
 * TB-05): one rounded chip per bookmark of the item, in the bookmark color, with
 * the name in black or white ({@link BookmarkColors#foreground(int)}); when the
 * cell is narrower than the chips, the widest name loses one char at a time,
 * ending in "...", until the chips fit or every chip is an empty 8 px chip.
 */
public final class BookmarkChips {

    /** Chip padding: the text starts 3 px into the chip, which is 6 px wider than the text. */
    static final int PADDING = 3;

    /** Gap between chips. */
    static final int GAP = 1;

    /** Narrowest chip: an empty one. */
    static final int MIN_WIDTH = 8;

    private static final String ELLIPSIS = "...";

    /** A bookmark of the cell: its name and its color ({@code 0xRRGGBB}). */
    public record Chip(String name, int color) {
    }

    /** A chip as laid out: the text shown and the chip width. */
    public record Clipped(String text, int width) {
    }

    private BookmarkChips() {
    }

    /**
     * The legacy layout ({@code BookmarkCellRenderer.getClippedNames}): each
     * chip is its trimmed name plus 6 px, chips are 1 px apart, and while they
     * do not fit in {@code available} the widest chip with text loses its last
     * char before the "..." (or gets the "..."), and becomes empty when the text
     * is gone or narrower than 8 px.
     *
     * @param names
     *            the bookmark names, in cell order
     * @param textWidth
     *            the width of a text in the cell font
     * @param available
     *            the cell width
     */
    public static List<Clipped> layout(List<String> names, ToIntFunction<String> textWidth, int available) {
        List<String> texts = new ArrayList<>(names.size());
        List<Integer> widths = new ArrayList<>(names.size());
        int used = 0;
        for (String name : names) {
            String text = name.trim();
            int width = textWidth.applyAsInt(text) + 2 * PADDING;
            texts.add(text);
            widths.add(width);
            used += width + GAP;
        }
        used -= GAP;
        while (used > available) {
            int widest = -1;
            int widestWidth = MIN_WIDTH;
            for (int i = 0; i < texts.size(); i++) {
                if (widths.get(i) > widestWidth && !texts.get(i).isEmpty()) {
                    widestWidth = widths.get(i);
                    widest = i;
                }
            }
            if (widest == -1) {
                break;
            }
            String text = shortened(texts.get(widest));
            int width;
            if (text.isEmpty()) {
                width = MIN_WIDTH;
            } else {
                width = textWidth.applyAsInt(text) + 2 * PADDING;
                if (width < MIN_WIDTH) {
                    width = MIN_WIDTH;
                    text = "";
                }
            }
            texts.set(widest, text);
            widths.set(widest, width);
            used -= widestWidth - width;
        }
        List<Clipped> clipped = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            clipped.add(new Clipped(texts.get(i), widths.get(i)));
        }
        return clipped;
    }

    /** One step of the legacy shortening: drop the char before the "...", or append it. */
    private static String shortened(String text) {
        if (text.length() <= 1) {
            return "";
        }
        if (text.endsWith(ELLIPSIS)) {
            if (text.length() <= ELLIPSIS.length() + 1) {
                return text.substring(0, 1).trim();
            }
            return text.substring(0, text.length() - 1 - ELLIPSIS.length()).trim() + ELLIPSIS;
        }
        return text.substring(0, text.length() - 1).trim() + ELLIPSIS;
    }

    /**
     * Paints the chips in a cell, over the background the table already
     * painted: rounded chips 1 px inside the cell height (corner arc of half
     * the height), names vertically centered.
     *
     * @param gc
     *            the cell GC, with the cell font
     * @param cell
     *            the cell bounds
     * @param chips
     *            the bookmarks of the item
     * @param colors
     *            the SWT color of an {@code 0xRRGGBB} value, owned by the caller
     */
    public static void paint(GC gc, Rectangle cell, List<Chip> chips, Function<Integer, Color> colors) {
        List<String> names = new ArrayList<>(chips.size());
        for (Chip chip : chips) {
            names.add(chip.name());
        }
        List<Clipped> clipped = layout(names, text -> gc.stringExtent(text).x, cell.width);
        int height = cell.height;
        Color foreground = gc.getForeground();
        Color background = gc.getBackground();
        Rectangle clip = gc.getClipping();
        boolean advanced = gc.getAdvanced();
        // antialiased chips, as the legacy; the names then go back to the
        // plain text rendering of the table (leaving the advanced mode resets
        // the clipping, which is the cell)
        gc.setAntialias(SWT.ON);
        int x = cell.x;
        for (int i = 0; i < clipped.size(); i++) {
            gc.setBackground(colors.apply(chips.get(i).color()));
            gc.fillRoundRectangle(x, cell.y + 1, clipped.get(i).width(), height - 2, height / 2, height / 2);
            x += clipped.get(i).width() + GAP;
        }
        if (!advanced) {
            gc.setAdvanced(false);
            gc.setClipping(clip);
        }
        int textTop = cell.y + (height - gc.getFontMetrics().getHeight()) / 2;
        x = cell.x;
        for (int i = 0; i < clipped.size(); i++) {
            Clipped chip = clipped.get(i);
            if (!chip.text().isEmpty()) {
                gc.setForeground(colors.apply(BookmarkColors.foreground(chips.get(i).color())));
                gc.drawString(chip.text(), x + PADDING, textTop, true);
            }
            x += chip.width() + GAP;
        }
        gc.setForeground(foreground);
        gc.setBackground(background);
    }
}
