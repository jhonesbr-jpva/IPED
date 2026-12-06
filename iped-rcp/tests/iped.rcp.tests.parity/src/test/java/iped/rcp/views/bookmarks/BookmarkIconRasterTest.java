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
 * from roomy to empty chips. Task T171 (inventory BM-08): the icons of the
 * color grid of the bookmark edit dialog against the legacy checkable
 * {@code BookmarkIcon.getIcon(color, checked)}, with and without the check
 * mark. Pure data: no {@code Display}.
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

    /** Pixels where the antialiased edges of Java2D may differ more than elsewhere. */
    private interface Pixels {
        boolean contain(int x, int y);
    }

    private static void assertSameIcon(BufferedImage legacy, ArgbImage raster, String what) {
        // the rounded corners: squares of the arc radius plus the outline
        assertSameIcon(legacy, raster, what, (x, y) -> (x <= 6 || x >= 12) && (y <= 6 || y >= 12));
    }

    /**
     * The pictures are the same: on every pixel out of {@code tolerant} no
     * channel differs by more than 1; on the tolerant pixels (the Bézier arcs
     * of Java2D versus true arcs, the slanted edges of a stroke) by at most
     * {@link #CORNER_TOLERANCE}, and the mean difference stays under
     * {@link #MEAN_TOLERANCE}.
     */
    private static void assertSameIcon(BufferedImage legacy, ArgbImage raster, String what, Pixels tolerant) {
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
                boolean corner = tolerant.contain(x, y);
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

    /**
     * The icons of the color grid of the edit dialog (task T171): the legacy
     * {@code BookmarkIcon.getIcon(color, checked)}, 2 px larger than the table
     * icon size, painted at the origin of its own canvas as the legacy grid
     * buttons center it, with the check mark of the chosen color.
     */
    @Test
    void gridIconIsTheLegacyCheckableIcon() throws ReflectiveOperationException {
        Method getIcon = Class.forName("iped.app.ui.bookmarks.BookmarkIcon").getMethod("getIcon", Color.class,
                boolean.class);
        int size = BookmarkIconRaster.CHOICE;
        for (int rgb : new int[] { 0xCF000F, 0x446CB3, 0xFAE696, 0xDCDCDC, 0x123456, 0xB4B4F0 }) {
            for (boolean checked : new boolean[] { false, true }) {
                Icon icon = (Icon) getIcon.invoke(null, new Color(rgb), checked);
                assertEquals(size, icon.getIconWidth(), "legacy size of a grid icon");
                BufferedImage canvas = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = canvas.createGraphics();
                JLabel label = new JLabel();
                label.setForeground(Color.BLACK);
                icon.paintIcon(label, g, 0, 0);
                g.dispose();
                // the corners of the arc radius 4 and, when checked, the slanted
                // edges and the round caps of the check mark
                Pixels tolerant = (x, y) -> ((x <= 6 || x >= size - 6) && (y <= 6 || y >= size - 6))
                        || (checked && checkDistance(x + 0.5, y + 0.5) <= 2.5);
                assertSameIcon(canvas, BookmarkIconRaster.renderChoice(rgb, checked, 0x000000, 100),
                        "grid icon " + Integer.toHexString(rgb) + (checked ? " checked" : ""), tolerant);
            }
        }
    }

    /**
     * Distance of a point to the check mark of the legacy grid icon of 20 px,
     * its path normalized to the pixel centers: (5.5, 9.5), (10.5, 15.5),
     * (15.5, 5.5).
     */
    private static double checkDistance(double x, double y) {
        return Math.min(segmentDistance(x, y, 5.5, 9.5, 10.5, 15.5), segmentDistance(x, y, 10.5, 15.5, 15.5, 5.5));
    }

    private static double segmentDistance(double x, double y, double x1, double y1, double x2, double y2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double t = Math.max(0, Math.min(1, ((x - x1) * dx + (y - y1) * dy) / (dx * dx + dy * dy)));
        return Math.hypot(x - (x1 + t * dx), y - (y1 + t * dy));
    }

    @Test
    void gridIconScalesWithTheMonitorZoom() {
        for (int zoom : new int[] { 100, 125, 150, 200 }) {
            int size = (int) Math.round(BookmarkIconRaster.CHOICE * zoom / 100.0);
            ArgbImage plain = BookmarkIconRaster.renderChoice(0xCF000F, false, 0x000000, zoom);
            ArgbImage checked = BookmarkIconRaster.renderChoice(0xCF000F, true, 0x000000, zoom);
            assertEquals(size, plain.width());
            assertEquals(size, checked.width());
            assertEquals(0xFFCF000F, plain.pixel(size / 2, size / 4), "fill at " + zoom + "%");
            assertEquals(0, plain.pixel(0, 0) >>> 24, "transparent corner at " + zoom + "%");
            // the check mark in white, the text color over this color, only when checked
            assertEquals(0, pixelsOf(plain, 0xFFFFFFFF), "no check mark at " + zoom + "%");
            assertTrue(pixelsOf(checked, 0xFFFFFFFF) >= size / 2, "check mark at " + zoom + "%");
        }
    }

    private static int pixelsOf(ArgbImage image, int argb) {
        int count = 0;
        for (int y = 0; y < image.height(); y++) {
            for (int x = 0; x < image.width(); x++) {
                if (image.pixel(x, y) == argb) {
                    count++;
                }
            }
        }
        return count;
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
