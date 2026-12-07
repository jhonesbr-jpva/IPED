package iped.rcp.views.similarity;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import iped.rcp.core.filters.ReferenceFaces;

/**
 * The choice of the faces of the similar faces options dialog (task T174,
 * inventory SI-05), toolkit free: which faces of the reference are selected,
 * the rules by which the legacy {@code SimilarFacesOptionsDialog} enables its
 * controls ({@code SimilarFacesOptionsDialog.java:262-330,353-378}) and the
 * geometry of its picture ({@code :204-259}).
 *
 * <ul>
 * <li>every face starts selected;</li>
 * <li>with more than one face the faces can be chosen: a click toggles one,
 * "All" and "None" select all or none, and the dialog shows the count;</li>
 * <li>OK needs a selected face, and the modes OR/AND more than one;</li>
 * <li>with one face or none nothing can be chosen and OK is always
 * enabled.</li>
 * </ul>
 * Not thread-safe: the UI thread of the dialog.
 */
public final class FaceSelection {

    /** Arc width and height of the rounded face rectangles (legacy {@code RoundRectangle2D} arcs). */
    public static final int ARC = 10;

    /** Height the picture leaves free for the margins of the image (legacy {@code getHeight() - 16}). */
    static final int VERTICAL_MARGINS = 16;

    /** Largest zoom of the picture (legacy 2). */
    static final double MAX_ZOOM = 2;

    /** Bounds of the preferred side of the picture (legacy 96 and 480). */
    static final int MIN_PREFERRED = 96;
    static final int MAX_PREFERRED = 480;

    private final int count;
    private final BitSet selected = new BitSet();

    /** @param count number of faces of the reference, all selected */
    public FaceSelection(int count) {
        this.count = count;
        selected.set(0, count);
    }

    /** Number of faces of the reference. */
    public int count() {
        return count;
    }

    /**
     * Whether the faces can be chosen (legacy {@code rects.size() > 1}): the
     * modes, the count, "All", "None" and the clicks on the faces exist only
     * then.
     */
    public boolean choosable() {
        return count > 1;
    }

    /** Whether the face {@code index} is selected. */
    public boolean isSelected(int index) {
        return selected.get(index);
    }

    /** Number of selected faces. */
    public int selectedCount() {
        return selected.cardinality();
    }

    /** The selected faces, in ascending order. */
    public Set<Integer> selected() {
        Set<Integer> faces = new TreeSet<>();
        selected.stream().forEach(faces::add);
        return Collections.unmodifiableSet(faces);
    }

    /**
     * Toggles the face {@code index} when the faces can be chosen.
     *
     * @return whether it changed
     */
    public boolean toggle(int index) {
        if (!choosable() || index < 0 || index >= count) {
            return false;
        }
        selected.flip(index);
        return true;
    }

    /** Selects every face (legacy "All"). */
    public void selectAll() {
        selected.set(0, count);
    }

    /** Selects no face (legacy "None"). */
    public void selectNone() {
        selected.clear();
    }

    /** Whether OK is enabled: always, unless the faces can be chosen and none is selected. */
    public boolean okEnabled() {
        return !choosable() || !selected.isEmpty();
    }

    /** Whether the modes OR and AND are enabled: more than one face selected. */
    public boolean modesEnabled() {
        return selected.cardinality() > 1;
    }

    /**
     * The count of the selected faces (legacy {@code getSelText}):
     * {@code "<label>: <selected> / <faces>"}.
     *
     * @param label
     *            the text of {@code FaceSimilarity.SelectedFaces}
     */
    public String countText(String label) {
        return label + ": " + selectedCount() + " / " + count;
    }

    // ------------------------------------------------------------------
    // Geometry of the picture

    /**
     * Where the image of the reference is drawn on the picture: scaled to fit
     * the picture less {@value #VERTICAL_MARGINS} points of height, at most
     * twice its size, centered.
     *
     * @param zoom
     *            scale from the pixels of the image to the picture
     */
    public record Fit(double zoom, int x, int y, int width, int height) {

        /** Whether there is room to draw the image. */
        public boolean visible() {
            return width > 0 && height > 0;
        }
    }

    /**
     * The fit of an image of {@code imageWidth} x {@code imageHeight} pixels on
     * a picture of {@code width} x {@code height} points (legacy
     * {@code paintComponent}).
     */
    public static Fit fit(int width, int height, int imageWidth, int imageHeight) {
        double zoomWidth = (double) width / imageWidth;
        double zoomHeight = (double) (height - VERTICAL_MARGINS) / imageHeight;
        double zoom = Math.min(MAX_ZOOM, Math.min(zoomWidth, zoomHeight));
        int drawnWidth = (int) (imageWidth * zoom);
        int drawnHeight = (int) (imageHeight * zoom);
        return new Fit(zoom, (width - drawnWidth) / 2, (height - drawnHeight) / 2, drawnWidth, drawnHeight);
    }

    /**
     * A face on the picture: a rectangle with corners rounded by
     * {@value FaceSelection#ARC} points (legacy {@code RoundRectangle2D}).
     */
    public record ScreenFace(double x, double y, double width, double height) {

        /**
         * Whether the point is in the rounded rectangle, the test of the
         * legacy click ({@code RoundRectangle2D.contains}): in the bounds,
         * left and top inclusive, and in the ellipse of the corner when it is
         * in a corner.
         */
        public boolean contains(double px, double py) {
            if (width <= 0 || height <= 0) {
                return false;
            }
            double x0 = x;
            double y0 = y;
            double x1 = x0 + width;
            double y1 = y0 + height;
            if (px < x0 || py < y0 || px >= x1 || py >= y1) {
                return false;
            }
            double arcWidth = Math.min(width, ARC) / 2.0;
            double arcHeight = Math.min(height, ARC) / 2.0;
            // between the corners horizontally or vertically: inside
            x0 += arcWidth;
            if (px >= x0) {
                x0 = x1 - arcWidth;
                if (px < x0) {
                    return true;
                }
            }
            y0 += arcHeight;
            if (py >= y0) {
                y0 = y1 - arcHeight;
                if (py < y0) {
                    return true;
                }
            }
            // in a corner: (x0, y0) is the center of its ellipse
            double dx = (px - x0) / arcWidth;
            double dy = (py - y0) / arcHeight;
            return dx * dx + dy * dy <= 1.0;
        }
    }

    /** The faces of the reference on the picture, for the {@code fit} of its image. */
    public static List<ScreenFace> screenFaces(Fit fit, List<ReferenceFaces.Face> faces) {
        List<ScreenFace> screen = new ArrayList<>(faces.size());
        for (ReferenceFaces.Face face : faces) {
            screen.add(new ScreenFace(fit.x() + face.x() * fit.zoom(), fit.y() + face.y() * fit.zoom(),
                    face.width() * fit.zoom(), face.height() * fit.zoom()));
        }
        return screen;
    }

    /**
     * The outline of a face as a polygon of whole points, clockwise from the
     * top of its top right corner, with {@code cornerSteps} segments per
     * rounded corner: the shape cut out of the lightening of the picture (the
     * legacy subtracts the rounded rectangles of the selected faces from the
     * area of the image, {@code Area.subtract}).
     *
     * @return the x and y of each vertex, in turn
     */
    public static int[] polygon(ScreenFace face, int cornerSteps) {
        double radiusX = Math.min(face.width(), ARC) / 2.0;
        double radiusY = Math.min(face.height(), ARC) / 2.0;
        double left = face.x() + radiusX;
        double right = face.x() + face.width() - radiusX;
        double top = face.y() + radiusY;
        double bottom = face.y() + face.height() - radiusY;
        // centers of the corners clockwise from the top right one, and where each arc starts (y downwards)
        double[][] centers = { { right, top }, { right, bottom }, { left, bottom }, { left, top } };
        double[] startDegrees = { -90, 0, 90, 180 };
        int[] points = new int[centers.length * (cornerSteps + 1) * 2];
        int k = 0;
        for (int corner = 0; corner < centers.length; corner++) {
            for (int step = 0; step <= cornerSteps; step++) {
                double angle = Math.toRadians(startDegrees[corner] + 90.0 * step / cornerSteps);
                points[k++] = (int) Math.round(centers[corner][0] + radiusX * Math.cos(angle));
                points[k++] = (int) Math.round(centers[corner][1] + radiusY * Math.sin(angle));
            }
        }
        return points;
    }

    /** The first face containing the point (legacy click), or -1. */
    public static int faceAt(List<ScreenFace> faces, double x, double y) {
        for (int i = 0; i < faces.size(); i++) {
            if (faces.get(i).contains(x, y)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Preferred width and height of the picture for an image of
     * {@code imageWidth} x {@code imageHeight} pixels (legacy
     * {@code setPreferredSize}): the width of the image within 96 and 480
     * points, and the height of that width at the aspect of the image, within
     * the same bounds.
     */
    public static int[] preferredSize(int imageWidth, int imageHeight) {
        int width = Math.max(MIN_PREFERRED, Math.min(MAX_PREFERRED, imageWidth));
        int height = Math.max(MIN_PREFERRED, Math.min(MAX_PREFERRED, width * imageHeight / imageWidth));
        return new int[] { width, height };
    }
}
