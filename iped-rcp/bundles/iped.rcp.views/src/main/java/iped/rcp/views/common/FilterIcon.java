package iped.rcp.views.common;

import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.widgets.Display;

/**
 * The filter icon of the header of a filtered column of the results table
 * (task T187, inventory TB-18): the funnel the legacy header draws
 * ({@code FilterTableHeaderRenderer.paintFilterIcon},
 * {@code FilterTableHeaderRenderer.java:291-318}), here only on the columns
 * that have a filter and in the red of the legacy header of a filtered column
 * ({@code :111,117}), since the native header of the SWT table shows neither
 * a background of its own nor an icon on the other columns (inventory
 * divergence DV-81). Drawn without AWT nor a graphics context: the pixels of
 * the polygon of the funnel, with 4 x 4 samples per pixel for the soft edges,
 * at the size of each zoom.
 *
 * <p>
 * Pure data until {@link #create}: {@link #imageData} runs on any thread.
 */
public final class FilterIcon {

    /** The side of the icon at 100% zoom, in points. */
    static final int SIZE = 16;

    /**
     * The funnel of the legacy icon in a unit box ({@code :293-302}): the
     * rim, the cone down to the neck and the neck down to the bottom.
     */
    private static final double[][] FUNNEL = { { 0, 0 }, { 1, 0 }, { 1, 0.2 }, { 0.6, 0.6 }, { 0.6, 1 }, { 0.4, 1 },
            { 0.4, 0.6 }, { 0, 0.2 } };

    /** The colors of the legacy header of a filtered column: the light and the dark red ({@code :111,117}). */
    private static final int LIGHT = 0xF03232;
    private static final int DARK = 0xBE0000;
    /** The outline, darker than both. */
    private static final int OUTLINE = 0x780000;

    /** Samples per pixel side. */
    private static final int SAMPLES = 4;

    private FilterIcon() {
    }

    /** A new icon on {@code display}, scaled per zoom; the caller disposes it. */
    public static Image create(Display display) {
        ImageDataProvider provider = zoom -> imageData(Math.max(1, Math.round(SIZE * zoom / 100f)));
        return new Image(display, provider);
    }

    /**
     * The icon at {@code size} pixels a side: a direct 24-bit palette and the
     * alpha channel, transparent outside the funnel.
     */
    public static ImageData imageData(int size) {
        ImageData data = new ImageData(size, size, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
        byte[] alpha = new byte[size * size];
        double margin = size / 8.0;
        double box = size - 2 * margin;
        double[][] points = new double[FUNNEL.length][2];
        for (int i = 0; i < FUNNEL.length; i++) {
            points[i][0] = margin + FUNNEL[i][0] * box;
            points[i][1] = margin + FUNNEL[i][1] * box;
        }
        double outline = Math.max(1.0, size / 16.0);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int covered = 0;
                for (int sy = 0; sy < SAMPLES; sy++) {
                    for (int sx = 0; sx < SAMPLES; sx++) {
                        if (inside(points, x + (sx + 0.5) / SAMPLES, y + (sy + 0.5) / SAMPLES)) {
                            covered++;
                        }
                    }
                }
                if (covered == 0) {
                    continue;
                }
                double cx = x + 0.5;
                double cy = y + 0.5;
                int color;
                if (!inside(points, cx, cy) || distanceToEdge(points, cx, cy) < outline) {
                    color = OUTLINE;
                } else {
                    // the legacy gradient runs across the funnel, from left to right
                    color = blend(LIGHT, DARK, Math.min(1, Math.max(0, (cx - margin) / box)));
                }
                data.setPixel(x, y, color);
                alpha[y * size + x] = (byte) Math.round(255.0 * covered / (SAMPLES * SAMPLES));
            }
        }
        data.alphaData = alpha;
        return data;
    }

    /** Whether the point is inside the polygon (even-odd rule). */
    private static boolean inside(double[][] polygon, double x, double y) {
        boolean in = false;
        for (int i = 0, j = polygon.length - 1; i < polygon.length; j = i++) {
            double xi = polygon[i][0];
            double yi = polygon[i][1];
            double xj = polygon[j][0];
            double yj = polygon[j][1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) {
                in = !in;
            }
        }
        return in;
    }

    /** The distance of the point to the nearest edge of the polygon. */
    private static double distanceToEdge(double[][] polygon, double x, double y) {
        double nearest = Double.MAX_VALUE;
        for (int i = 0, j = polygon.length - 1; i < polygon.length; j = i++) {
            double ax = polygon[j][0];
            double ay = polygon[j][1];
            double dx = polygon[i][0] - ax;
            double dy = polygon[i][1] - ay;
            double length = dx * dx + dy * dy;
            double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / length));
            double px = ax + t * dx - x;
            double py = ay + t * dy - y;
            nearest = Math.min(nearest, Math.sqrt(px * px + py * py));
        }
        return nearest;
    }

    /** {@code from} blended toward {@code to} by {@code fraction}, per channel. */
    private static int blend(int from, int to, double fraction) {
        int rgb = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int a = (from >> shift) & 0xFF;
            int b = (to >> shift) & 0xFF;
            rgb |= ((int) Math.round(a + (b - a) * fraction) & 0xFF) << shift;
        }
        return rgb;
    }
}
