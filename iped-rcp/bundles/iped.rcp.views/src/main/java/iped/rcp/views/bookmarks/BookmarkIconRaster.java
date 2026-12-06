package iped.rcp.views.bookmarks;

import java.util.List;

import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.image.ArgbImage;

/**
 * Pure Java painter of the legacy bookmark icon (task T110, inventory TB-05
 * and AR-03): the rounded square of {@code bookmarks/BookmarkIcon.java} that
 * the legacy shows in the bookmark icon column of the auxiliary tables and in
 * the bookmark tree, filled with the bookmark color (or with vertical slices
 * of the colors of several bookmarks) and outlined with the text color at
 * alpha 64.
 *
 * <p>
 * The legacy paints it with Java2D antialiasing: an icon of the table icon
 * size minus 2 (16 px at the default 18), a rounded square inset by 1 px with
 * the corner arc {@code size / 3 + 2}, normalized paths (the Java2D default)
 * and pixel-snapped slices. This
 * painter computes the same shapes with supersampled coverage, so the icon has
 * no AWT dependency (FR-031), and scales them to the monitor zoom. The icon is
 * centered on a canvas of the table icon size, the size of every other image
 * of the tables and trees, which share one image size per control.
 *
 * <p>
 * Task T171 (inventory BM-08) adds the icons of the color grid of the bookmark
 * edit dialog ({@link #renderChoice(int, boolean, int, int)}): the checkable
 * variant of the same icon, 2 px larger than the table icon size, with a check
 * mark on the chosen color.
 */
public final class BookmarkIconRaster {

    /** Canvas size at 100%: the legacy table icon size ({@code IconManager.defaultSize}). */
    public static final int CANVAS = 18;

    /** Icon size at 100%: legacy {@code BookmarkIcon.getIconWidth()}, the icon size minus 2. */
    static final int ICON = CANVAS - 2;

    /** Alpha of the outline (legacy: the component foreground with alpha 64). */
    static final int BORDER_ALPHA = 64;

    /**
     * Canvas size at 100% of the icons of the color grid of the edit dialog:
     * legacy {@code BookmarkIcon.getIconWidth()} of a checkable icon, the table
     * icon size plus 2.
     */
    public static final int CHOICE = CANVAS + 2;

    /** Width of the check mark of the chosen color (legacy {@code strokeChecked}). */
    private static final double CHECK_WIDTH = 2.5;

    /** Subsamples per pixel and axis. */
    private static final int SAMPLES = 16;

    private BookmarkIconRaster() {
    }

    /**
     * The icon at a monitor zoom.
     *
     * @param colors
     *            the bookmark colors, {@code 0xRRGGBB}: one for a bookmark,
     *            several for the slices of an item in several bookmarks
     * @param border
     *            the text color of the control, {@code 0xRRGGBB}, drawn at
     *            alpha 64 as the outline
     * @param zoom
     *            the monitor zoom in percent (100 = the legacy size)
     * @return a canvas of {@code round(18 * zoom / 100)} pixels
     */
    public static ArgbImage render(List<Integer> colors, int border, int zoom) {
        if (colors.isEmpty()) {
            throw new IllegalArgumentException("A bookmark icon needs at least one color");
        }
        double scale = zoom / 100.0;
        int size = Math.max(1, (int) Math.round(CANVAS * scale));
        int[] argb = new int[size * size];

        // the icon box sits at (1, 1) of the canvas, as the legacy cell centers
        // a 16 px icon in an 18 px row; the square is inset by 1 more pixel
        double inset = (CANVAS - ICON) / 2.0 + 1;
        double side = ICON - 2;
        double radius = (ICON / 3 + 2) / 2.0;
        // Java2D normalizes antialiased paths: the fill keeps whole pixels and
        // the 1 px outline goes through the pixel centers (measured on the
        // legacy icon: fill on pixels 2..15 of the canvas, outline on 2 and 16)
        double fillStart = Math.floor(inset * scale + 0.5);
        double fillEnd = Math.floor((inset + side) * scale + 0.5);
        RoundSquare fill = new RoundSquare(fillStart, fillStart, fillEnd, fillEnd, radius * scale);
        double strokeStart = Math.floor(inset * scale) + 0.5;
        double strokeEnd = Math.floor((inset + side) * scale) + 0.5;
        RoundSquare outline = new RoundSquare(strokeStart, strokeStart, strokeEnd, strokeEnd, radius * scale);
        double halfStroke = 0.5 * scale;

        // fill: one color, or vertical slices whose pixel columns are chosen by
        // the pixel centers, as Java2D snaps a rectangular clip
        double sliceStart = inset * scale;
        double sliceWidth = side * scale / colors.size();
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int color;
                if (colors.size() == 1) {
                    color = colors.get(0);
                } else {
                    double offset = (x + 0.5 - sliceStart) / sliceWidth;
                    if (offset < 0 || offset >= colors.size()) {
                        continue;
                    }
                    color = colors.get((int) offset);
                }
                double coverage = coverage(fill, x, y, Double.NEGATIVE_INFINITY, 0);
                if (coverage > 0) {
                    argb[y * size + x] = over(argb[y * size + x], color & 0xFFFFFF, coverage);
                }
            }
        }
        // outline over the fill
        int borderColor = border & 0xFFFFFF;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double coverage = coverage(outline, x, y, -halfStroke, halfStroke);
                if (coverage > 0) {
                    argb[y * size + x] = over(argb[y * size + x], borderColor, coverage * BORDER_ALPHA / 255.0);
                }
            }
        }
        return new ArgbImage(size, size, argb);
    }

    /** The icon of one bookmark color at a monitor zoom ({@link #render(List, int, int)}). */
    public static ArgbImage render(int color, int border, int zoom) {
        return render(List.of(color), border, zoom);
    }

    /**
     * The icon of a color of the color grid of the bookmark edit dialog (task
     * T171, inventory BM-08): the legacy {@code BookmarkIcon.getIcon(color,
     * checked)} ({@code BookmarkEditDialog.java:129}), 2 px larger than the
     * table icon size (20 px at the default 18), the rounded square inset by
     * 1 px with the corner arc {@code size / 3 + 2}, and, on the chosen color,
     * the check mark of the legacy: a polyline 2.5 px wide with round caps and
     * joins, in the text color over the bookmark color
     * ({@link BookmarkColors#foreground(int)}), under the outline. Java2D
     * normalizes the stroked paths to the pixel centers, as for the outline.
     *
     * @param color
     *            the color, {@code 0xRRGGBB}
     * @param checked
     *            whether the cell is the chosen color
     * @param border
     *            the text color of the control, {@code 0xRRGGBB}, drawn at
     *            alpha 64 as the outline
     * @param zoom
     *            the monitor zoom in percent (100 = the legacy size)
     * @return a canvas of {@code round(20 * zoom / 100)} pixels
     */
    public static ArgbImage renderChoice(int color, boolean checked, int border, int zoom) {
        double scale = zoom / 100.0;
        int size = Math.max(1, (int) Math.round(CHOICE * scale));
        int[] argb = new int[size * size];

        double inset = 1;
        double side = CHOICE - 2;
        double radius = (CHOICE / 3 + 2) / 2.0;
        // fills keep whole pixels, strokes go through the pixel centers (see render)
        double fillStart = Math.floor(inset * scale + 0.5);
        double fillEnd = Math.floor((inset + side) * scale + 0.5);
        RoundSquare fill = new RoundSquare(fillStart, fillStart, fillEnd, fillEnd, radius * scale);
        double strokeStart = Math.floor(inset * scale) + 0.5;
        double strokeEnd = Math.floor((inset + side) * scale) + 0.5;
        RoundSquare outline = new RoundSquare(strokeStart, strokeStart, strokeEnd, strokeEnd, radius * scale);

        int fillColor = color & 0xFFFFFF;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double coverage = coverage(fill::distance, x, y, Double.NEGATIVE_INFINITY, 0);
                if (coverage > 0) {
                    argb[y * size + x] = over(argb[y * size + x], fillColor, coverage);
                }
            }
        }
        if (checked) {
            // legacy path: (1 + s/5, 1 + 2s/5), (s/2, 4s/5 - 1), (4s/5 - 1, 1 + s/5)
            double[] points = { 1 + CHOICE / 5.0, 1 + CHOICE * 2 / 5.0, CHOICE / 2.0, CHOICE * 4 / 5.0 - 1,
                    CHOICE * 4 / 5.0 - 1, 1 + CHOICE / 5.0 };
            for (int i = 0; i < points.length; i++) {
                points[i] = Math.floor(points[i] * scale) + 0.5;
            }
            Polyline check = new Polyline(points);
            double halfWidth = CHECK_WIDTH / 2 * scale;
            int checkColor = BookmarkColors.foreground(fillColor);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    double coverage = coverage(check::distance, x, y, Double.NEGATIVE_INFINITY, halfWidth);
                    if (coverage > 0) {
                        argb[y * size + x] = over(argb[y * size + x], checkColor, coverage);
                    }
                }
            }
        }
        int borderColor = border & 0xFFFFFF;
        double halfStroke = 0.5 * scale;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double coverage = coverage(outline::distance, x, y, -halfStroke, halfStroke);
                if (coverage > 0) {
                    argb[y * size + x] = over(argb[y * size + x], borderColor, coverage * BORDER_ALPHA / 255.0);
                }
            }
        }
        return new ArgbImage(size, size, argb);
    }

    /** A signed distance of a point to the outline of a shape (negative inside). */
    private interface Distance {
        double of(double x, double y);
    }

    /**
     * Fraction of the pixel whose signed distance to the shape outline lies in
     * {@code [min, max]}: the fill is {@code (-inf, 0]}, the outline
     * {@code [-w/2, w/2]}.
     */
    private static double coverage(RoundSquare shape, int x, int y, double min, double max) {
        return coverage(shape::distance, x, y, min, max);
    }

    private static double coverage(Distance shape, int x, int y, double min, double max) {
        int inside = 0;
        for (int sy = 0; sy < SAMPLES; sy++) {
            double py = y + (sy + 0.5) / SAMPLES;
            for (int sx = 0; sx < SAMPLES; sx++) {
                double px = x + (sx + 0.5) / SAMPLES;
                double distance = shape.of(px, py);
                if (distance >= min && distance <= max) {
                    inside++;
                }
            }
        }
        return inside / (double) (SAMPLES * SAMPLES);
    }

    /** Source over of a color with alpha {@code alpha} (0..1) on a non-premultiplied ARGB pixel. */
    private static int over(int destination, int rgb, double alpha) {
        double sourceAlpha = Math.min(1, Math.max(0, alpha));
        double destinationAlpha = (destination >>> 24) / 255.0;
        double outAlpha = sourceAlpha + destinationAlpha * (1 - sourceAlpha);
        if (outAlpha <= 0) {
            return 0;
        }
        int red = blend((rgb >> 16) & 0xFF, (destination >> 16) & 0xFF, sourceAlpha, destinationAlpha, outAlpha);
        int green = blend((rgb >> 8) & 0xFF, (destination >> 8) & 0xFF, sourceAlpha, destinationAlpha, outAlpha);
        int blue = blend(rgb & 0xFF, destination & 0xFF, sourceAlpha, destinationAlpha, outAlpha);
        int a = (int) Math.round(outAlpha * 255);
        return a << 24 | red << 16 | green << 8 | blue;
    }

    private static int blend(int source, int destination, double sourceAlpha, double destinationAlpha,
            double outAlpha) {
        double value = (source * sourceAlpha + destination * destinationAlpha * (1 - sourceAlpha)) / outAlpha;
        return (int) Math.max(0, Math.min(255, Math.round(value)));
    }

    /** An open polyline, with the distance of a point to it (as stroked with round caps and joins). */
    private static final class Polyline {

        private final double[] points;

        /** @param points the vertices, {@code x0, y0, x1, y1, ...} */
        Polyline(double[] points) {
            this.points = points.clone();
        }

        double distance(double x, double y) {
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i + 3 < points.length; i += 2) {
                best = Math.min(best, segment(x, y, points[i], points[i + 1], points[i + 2], points[i + 3]));
            }
            return best;
        }

        private static double segment(double x, double y, double x1, double y1, double x2, double y2) {
            double dx = x2 - x1;
            double dy = y2 - y1;
            double lengthSquared = dx * dx + dy * dy;
            double t = lengthSquared == 0 ? 0 : ((x - x1) * dx + (y - y1) * dy) / lengthSquared;
            t = Math.max(0, Math.min(1, t));
            return Math.hypot(x - (x1 + t * dx), y - (y1 + t * dy));
        }
    }

    /** A rounded rectangle, with the signed distance of a point to its outline (negative inside). */
    private record RoundSquare(double left, double top, double right, double bottom, double radius) {

        double distance(double x, double y) {
            double centerX = (left + right) / 2;
            double centerY = (top + bottom) / 2;
            double qx = Math.abs(x - centerX) - ((right - left) / 2 - radius);
            double qy = Math.abs(y - centerY) - ((bottom - top) / 2 - radius);
            double outside = Math.hypot(Math.max(qx, 0), Math.max(qy, 0));
            return outside + Math.min(Math.max(qx, qy), 0) - radius;
        }
    }
}
