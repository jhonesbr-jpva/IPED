package iped.rcp.core.bookmarks;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The bookmark colors of the legacy UI as {@code 0xRRGGBB} ints (task T110,
 * inventory TB-05 and AR-03): the color painted for a bookmark that has none,
 * the color of "[No Bookmarks]" in the bookmark tree, the palette of standard
 * colors and the text color drawn over a bookmark color. Ported from the legacy
 * {@code BookmarkStandardColors} and {@code BookmarkColorsUtil.getForeground}
 * ({@code iped.app.ui.bookmarks}).
 *
 * <p>
 * Toolkit free, like the colors {@link BookmarkService} reads and writes: the
 * SWT side turns the values into colors.
 */
public final class BookmarkColors {

    /** Color of a bookmark without one (legacy {@code BookmarkStandardColors.defaultColor}). */
    public static final int DEFAULT = 0xB4B4F0;

    /** Color of "[No Bookmarks]" in the bookmark tree (legacy {@code BookmarkStandardColors.noBookmarksColor}). */
    public static final int NO_BOOKMARKS = 0xDCDCDC;

    /** Text color over the light bookmark colors. */
    public static final int BLACK = 0x000000;

    /** Text color over the dark bookmark colors. */
    public static final int WHITE = 0xFFFFFF;

    /**
     * Number of standard colors: the palette without its three trailing grays
     * (legacy {@code BookmarkStandardColors.numStandardColors}).
     */
    public static final int STANDARD_COUNT = 36;

    /** Legacy {@code BookmarkStandardColors.colors}, in order. */
    private static final int[] PALETTE = {
            rgb(102, 0, 6), rgb(124, 55, 19), rgb(127, 106, 16), rgb(66, 109, 54), rgb(23, 82, 38),
            rgb(27, 71, 114), rgb(32, 47, 91), rgb(46, 19, 75), rgb(78, 17, 65), rgb(207, 0, 15),
            rgb(242, 121, 53), rgb(230, 200, 40), rgb(135, 211, 124), rgb(38, 166, 91), rgb(52, 152, 219),
            rgb(68, 108, 179), rgb(102, 51, 152), rgb(131, 29, 109), rgb(240, 110, 120), rgb(250, 170, 120),
            rgb(250, 230, 150), rgb(181, 235, 170), rgb(120, 200, 150), rgb(140, 190, 240), rgb(140, 160, 220),
            rgb(180, 140, 220), rgb(190, 130, 180), rgb(245, 204, 207), rgb(252, 228, 215), rgb(253, 246, 217),
            rgb(231, 246, 229), rgb(212, 237, 222), rgb(214, 234, 248), rgb(218, 226, 240), rgb(243, 239, 248),
            rgb(230, 210, 226),
            // the three grays that are not standard colors
            rgb(100, 100, 100), rgb(200, 200, 200), rgb(220, 220, 220) };

    private BookmarkColors() {
    }

    /**
     * The palette of the legacy color choices: the {@link #STANDARD_COUNT}
     * standard colors, then three grays. A copy.
     */
    public static int[] palette() {
        return PALETTE.clone();
    }

    /** The color a bookmark is painted with: its own, or {@link #DEFAULT} when it has none. */
    public static int orDefault(Optional<Integer> color) {
        return color.map(rgb -> rgb & 0xFFFFFF).orElse(DEFAULT);
    }

    /**
     * The color of a new bookmark of the bookmark manager, as the legacy
     * {@code BookmarkColorsUtil.getInitialColor} chooses it (task T153,
     * inventory BM-07): the color the color memory keeps for the name, when it
     * keeps one; otherwise the first standard color no bookmark of the case
     * uses, from a start position given by the key of the name and going round
     * the {@link #STANDARD_COUNT} standard colors, or the color of the start
     * position when every standard color is used.
     *
     * @param memoKey
     *            the key of the name in the color memory (the legacy
     *            {@code nameToKey}: the name in lower case, then
     *            {@code hashCode})
     * @param usedColors
     *            the colors the bookmarks of the case use, {@code 0xRRGGBB}
     * @param memo
     *            the color memory: color by key, {@code 0xRRGGBB}
     * @return the color, {@code 0xRRGGBB}
     */
    public static int initialColor(int memoKey, Set<Integer> usedColors, Map<Integer, Integer> memo) {
        Integer remembered = memo.get(memoKey);
        if (remembered != null) {
            return remembered & 0xFFFFFF;
        }
        int start = (memoKey % STANDARD_COUNT + STANDARD_COUNT) % STANDARD_COUNT;
        for (int i = 0; i < STANDARD_COUNT; i++) {
            int color = PALETTE[(start + i) % STANDARD_COUNT];
            if (!usedColors.contains(color)) {
                return color;
            }
        }
        return PALETTE[start];
    }

    /**
     * The text color over a bookmark color, as the legacy
     * {@code BookmarkColorsUtil.getForeground} chooses it: over a standard color,
     * white on the first (darker) half of the standard colors and black on the
     * second half; over any other color, black when its components, sorted,
     * reach 100, 150 and 200, else white.
     *
     * @param background
     *            the bookmark color, {@code 0xRRGGBB} (higher bits ignored)
     * @return {@link #BLACK} or {@link #WHITE}
     */
    public static int foreground(int background) {
        int rgb = background & 0xFFFFFF;
        // the legacy fills a map in palette order, so a repeated color takes
        // the value of its last position
        for (int i = STANDARD_COUNT - 1; i >= 0; i--) {
            if (PALETTE[i] == rgb) {
                return i * 2 >= STANDARD_COUNT ? BLACK : WHITE;
            }
        }
        int[] components = { (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF };
        Arrays.sort(components);
        return components[0] >= 100 && components[1] >= 150 && components[2] >= 200 ? BLACK : WHITE;
    }

    private static int rgb(int red, int green, int blue) {
        return red << 16 | green << 8 | blue;
    }
}
