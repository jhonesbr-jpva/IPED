package iped.rcp.views.bookmarks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.Icon;
import javax.swing.JLabel;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IMultiBookmarks;
import iped.rcp.core.image.ArgbImage;

/**
 * Parity of the bookmark art of the RCP with the legacy Swing painting (task
 * T110, inventory TB-05 and AR-03): {@link BookmarkIconRaster} against the
 * legacy {@code BookmarkIcon} painted by Java2D (one color and slices of
 * several), and the chip layout of {@link BookmarkChips} against the legacy
 * {@code BookmarkCellRenderer.getClippedNames} (read by reflection) for widths
 * from roomy to empty chips. Pure data: no {@code Display}.
 */
class BookmarkIconRasterTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(BookmarkIconRasterTest.class);

    /** Largest channel difference allowed on the antialiased corners (Java2D Bézier arcs versus true arcs). */
    private static final int CORNER_TOLERANCE = 64;

    /** Largest mean channel difference over the canvas. */
    private static final double MEAN_TOLERANCE = 2.0;

    private static IMultiBookmarks bookmarksWithColors(Map<String, Color> colors) {
        return (IMultiBookmarks) Proxy.newProxyInstance(IMultiBookmarks.class.getClassLoader(),
                new Class<?>[] { IMultiBookmarks.class }, (proxy, method, args) -> {
                    if ("getBookmarkColor".equals(method.getName())) {
                        return colors.get(args[0]);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    /** The legacy icon on an 18 px canvas at (1, 1), as the legacy cell centers it in an 18 px row. */
    private static BufferedImage legacyIcon(Icon icon) {
        BufferedImage canvas = new BufferedImage(BookmarkIconRaster.CANVAS, BookmarkIconRaster.CANVAS,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        JLabel label = new JLabel();
        label.setForeground(Color.BLACK);
        icon.paintIcon(label, g, 1, 1);
        g.dispose();
        return canvas;
    }

    private static Icon legacySingle(Color color) throws ReflectiveOperationException {
        Method getIcon = Class.forName("iped.app.ui.bookmarks.BookmarkIcon").getMethod("getIcon", Color.class);
        return (Icon) getIcon.invoke(null, color);
    }

    private static Icon legacyMulti(Map<String, Color> colors, String cell) throws ReflectiveOperationException {
        Method getIcon = Class.forName("iped.app.ui.bookmarks.BookmarkIcon").getMethod("getIcon",
                IMultiBookmarks.class, String.class);
        return (Icon) getIcon.invoke(null, bookmarksWithColors(colors), cell);
    }

    private static void assertSameIcon(BufferedImage legacy, ArgbImage raster, String what) {
        assertEquals(legacy.getWidth(), raster.width(), what);
        int max = 0;
        long sum = 0;
        int count = 0;
        for (int y = 0; y < raster.height(); y++) {
            for (int x = 0; x < raster.width(); x++) {
                int expected = legacy.getRGB(x, y);
                int actual = raster.pixel(x, y);
                int expectedAlpha = expected >>> 24;
                int actualAlpha = actual >>> 24;
                // the rounded corners: squares of the arc radius plus the outline
                boolean corner = (x <= 6 || x >= 12) && (y <= 6 || y >= 12);
                for (int shift = 0; shift < 32; shift += 8) {
                    if (shift < 24 && (expectedAlpha == 0 || actualAlpha == 0)) {
                        continue; // the color of a transparent pixel is not seen
                    }
                    int difference = Math.abs(((expected >>> shift) & 0xFF) - ((actual >>> shift) & 0xFF));
                    if (!corner && difference > 1) {
                        // inside, outside and on the straight outline the pictures are the same
                        throw new AssertionError(what + ": pixel (" + x + ", " + y + ") is " + Integer.toHexString(actual)
                                + ", legacy " + Integer.toHexString(expected));
                    }
                    max = Math.max(max, difference);
                    sum += difference;
                    count++;
                }
            }
        }
        double mean = sum / (double) count;
        LOGGER.info("{}: largest channel difference {}, mean {}", what, max, String.format("%.3f", mean));
        assertTrue(max <= CORNER_TOLERANCE, what + ": largest channel difference " + max);
        assertTrue(mean <= MEAN_TOLERANCE, what + ": mean channel difference " + mean);
    }

    @Test
    void oneColorIconIsTheLegacyIcon() throws ReflectiveOperationException {
        for (int rgb : new int[] { 0xCF000F, 0xB4B4F0, 0x264D8F, 0xDCDCDC, 0xFAE696 }) {
            assertSameIcon(legacyIcon(legacySingle(new Color(rgb))), BookmarkIconRaster.render(rgb, 0x000000, 100),
                    "color " + Integer.toHexString(rgb));
        }
    }

    @Test
    void slicesOfSeveralBookmarksAreTheLegacySlices() throws ReflectiveOperationException {
        Map<String, Color> colors = Map.of("a", new Color(0xCF000F), "b", new Color(0x264D8F), "c",
                new Color(0x87D37C));
        assertSameIcon(legacyIcon(legacyMulti(colors, "a | b")),
                BookmarkIconRaster.render(List.of(0xCF000F, 0x264D8F), 0x000000, 100), "two slices");
        assertSameIcon(legacyIcon(legacyMulti(colors, "a | b | c")),
                BookmarkIconRaster.render(List.of(0xCF000F, 0x264D8F, 0x87D37C), 0x000000, 100), "three slices");
    }

    @Test
    void iconScalesWithTheMonitorZoom() {
        for (int zoom : new int[] { 100, 125, 150, 200 }) {
            ArgbImage icon = BookmarkIconRaster.render(0xCF000F, 0x000000, zoom);
            int size = (int) Math.round(BookmarkIconRaster.CANVAS * zoom / 100.0);
            assertEquals(size, icon.width());
            assertEquals(0xFFCF000F, icon.pixel(size / 2, size / 2), "center at " + zoom + "%");
            assertEquals(0, icon.pixel(0, 0) >>> 24, "transparent corner at " + zoom + "%");
        }
    }

    @Test
    void chipLayoutIsTheLegacyLayout() throws Exception {
        Class<?> rendererClass = Class.forName("iped.app.ui.bookmarks.BookmarkCellRenderer");
        Method getClippedNames = rendererClass.getDeclaredMethod("getClippedNames", FontMetrics.class, Graphics2D.class,
                int.class);
        getClippedNames.setAccessible(true);
        Method setBookmarks = rendererClass.getMethod("setBookmarks", IMultiBookmarks.class, String.class);

        BufferedImage scratch = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scratch.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        FontMetrics metrics = g.getFontMetrics();

        List<List<String>> cells = List.of(List.of("Evidence"), List.of("Relevant", "Child abuse", "To review later"),
                List.of("a", "bb", "a much longer bookmark name"), List.of(" padded ", "x"));
        int compared = 0;
        for (List<String> names : cells) {
            for (int width = 0; width <= 260; width += 7) {
                // a new renderer per width: the legacy memoizes the layout by width
                Object renderer = rendererClass.getConstructor().newInstance();
                setBookmarks.invoke(renderer, bookmarksWithColors(Map.of()), String.join(" | ", names));
                Object clipped = getClippedNames.invoke(renderer, metrics, g, width);
                List<BookmarkChips.Clipped> expected = new ArrayList<>();
                for (int i = 0; i < Array.getLength(clipped); i++) {
                    Object chip = Array.get(clipped, i);
                    expected.add(new BookmarkChips.Clipped((String) field(chip, "str"), (Integer) field(chip, "w")));
                }
                List<BookmarkChips.Clipped> actual = BookmarkChips.layout(names,
                        text -> (int) metrics.getStringBounds(text, g).getWidth(), width);
                assertEquals(expected, actual, names + " in " + width + " px");
                compared++;
            }
        }
        g.dispose();
        LOGGER.info("{} chip layouts are the legacy ones", compared);
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
}
