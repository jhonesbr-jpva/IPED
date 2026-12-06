package iped.rcp.core.bookmarks;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Color;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Parity of {@link BookmarkColors} with the legacy {@code BookmarkStandardColors}
 * and {@code BookmarkColorsUtil.getForeground} (task T110, inventory TB-05 and
 * AR-03): same default and "[No Bookmarks]" colors, same palette in the same
 * order, and the same black or white text over every standard color and over
 * a grid of other colors. The legacy classes are read by reflection (their
 * members are package private); no case is needed.
 */
class BookmarkColorsTest {

    private static final String LEGACY_COLORS = "iped.app.ui.bookmarks.BookmarkStandardColors";
    private static final String LEGACY_UTIL = "iped.app.ui.bookmarks.BookmarkColorsUtil";

    private static Object legacyStatic(String className, String fieldName) throws ReflectiveOperationException {
        Field field = Class.forName(className).getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(null);
    }

    private static int rgb(Color color) {
        return color.getRGB() & 0xFFFFFF;
    }

    @Test
    void defaultAndNoBookmarksColorsAreTheLegacyOnes() throws ReflectiveOperationException {
        assertEquals(rgb((Color) legacyStatic(LEGACY_COLORS, "defaultColor")), BookmarkColors.DEFAULT);
        assertEquals(rgb((Color) legacyStatic(LEGACY_COLORS, "noBookmarksColor")), BookmarkColors.NO_BOOKMARKS);
        assertEquals(legacyStatic(LEGACY_COLORS, "numStandardColors"), BookmarkColors.STANDARD_COUNT);
    }

    @Test
    void paletteIsTheLegacyPaletteInOrder() throws ReflectiveOperationException {
        Color[] legacy = (Color[]) legacyStatic(LEGACY_COLORS, "colors");
        int[] expected = new int[legacy.length];
        for (int i = 0; i < legacy.length; i++) {
            expected[i] = rgb(legacy[i]);
        }
        assertArrayEquals(expected, BookmarkColors.palette());
    }

    @Test
    void textColorIsTheLegacyOneOverEveryColor() throws ReflectiveOperationException {
        Method legacy = Class.forName(LEGACY_UTIL).getDeclaredMethod("getForeground", Color.class);
        legacy.setAccessible(true);
        int checked = 0;
        for (int color : BookmarkColors.palette()) {
            assertForeground(legacy, color);
            checked++;
        }
        assertForeground(legacy, BookmarkColors.DEFAULT);
        assertForeground(legacy, BookmarkColors.NO_BOOKMARKS);
        for (int red = 0; red <= 255; red += 15) {
            for (int green = 0; green <= 255; green += 15) {
                for (int blue = 0; blue <= 255; blue += 15) {
                    assertForeground(legacy, red << 16 | green << 8 | blue);
                    checked++;
                }
            }
        }
        assertEquals(39 + 18 * 18 * 18, checked);
    }

    private static void assertForeground(Method legacy, int color) throws ReflectiveOperationException {
        Color expected = (Color) legacy.invoke(null, new Color(color));
        assertEquals(rgb(expected), BookmarkColors.foreground(color),
                () -> "text color over " + Integer.toHexString(color));
    }

    /**
     * Task T153 (BM-07): the rules of the initial color of a new bookmark; the
     * comparison with the legacy class, whose color memory is the one of the
     * user, runs in child JVMs ({@code BookmarkInitialColorParityTest}).
     */
    @Test
    void theInitialColorFollowsTheLegacyRules() {
        int[] palette = BookmarkColors.palette();
        int n = BookmarkColors.STANDARD_COUNT;
        // the start position is the key modulo the standard colors, also for a negative key
        assertEquals(palette[5], BookmarkColors.initialColor(5, Set.of(), Map.of()));
        assertEquals(palette[n - 1], BookmarkColors.initialColor(-1, Set.of(), Map.of()));
        assertEquals(palette[(Integer.MIN_VALUE % n + n) % n],
                BookmarkColors.initialColor(Integer.MIN_VALUE, Set.of(), Map.of()));
        // the first color not used, going round
        assertEquals(palette[7], BookmarkColors.initialColor(5, Set.of(palette[5], palette[6]), Map.of()));
        assertEquals(palette[0], BookmarkColors.initialColor(n - 1, Set.of(palette[n - 1]), Map.of()));
        // the grays out of the standard colors are never chosen
        Set<Integer> allStandard = new HashSet<>();
        for (int i = 0; i < n; i++) {
            allStandard.add(palette[i]);
        }
        assertEquals(palette[5], BookmarkColors.initialColor(5, allStandard, Map.of()),
                "every standard color used: the start color");
        // the memory wins, used or not
        assertEquals(0x10A0F0, BookmarkColors.initialColor(5, Set.of(), Map.of(5, 0xFF10A0F0)));
        assertEquals(palette[5], BookmarkColors.initialColor(5, Set.of(palette[5]), Map.of(5, palette[5])));
        assertEquals(palette[6], BookmarkColors.initialColor(5, Set.of(palette[5]), Map.of(6, palette[9])),
                "the memory of another name does not count");
    }

    @Test
    void aBookmarkWithoutColorIsPaintedWithTheDefault() {
        assertEquals(BookmarkColors.DEFAULT, BookmarkColors.orDefault(Optional.empty()));
        assertEquals(0x123456, BookmarkColors.orDefault(Optional.of(0xFF123456)));
    }
}
