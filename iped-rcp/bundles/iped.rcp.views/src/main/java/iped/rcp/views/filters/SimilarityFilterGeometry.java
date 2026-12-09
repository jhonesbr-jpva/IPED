package iped.rcp.views.filters;

/**
 * Geometry of the control of a similarity filter in the filters panel (task
 * T199, inventory SI-06): the one of the legacy {@code SimilarImagesFilterPanel}
 * ({@code SimilarImagesFilterPanel.java:30-32,84-123}), whose lines are
 * inline in its {@code paintComponent}. A panel of {@value #WIDTH} x
 * {@value #HEIGHT}; a rounded rectangle inset by one, filled light and
 * outlined in red; the thumbnail of the reference fitted to the square of the
 * height at the left and centered in it; and an "x" centered between the
 * right edge of the thumbnail and the right edge of the panel. Left of the
 * right edge of the thumbnail the tip is the one of the reference, from it on
 * the one of the "x". Toolkit-free, for the headless tests.
 */
public final class SimilarityFilterGeometry {

    /** Width of the legacy panel ({@code setPreferredSize(new Dimension(50, 32))}, also its minimum and maximum). */
    public static final int WIDTH = 50;

    /** Height of the legacy panel. */
    public static final int HEIGHT = 32;

    /** Inset of the rounded rectangle on the left and top (legacy {@code RoundRectangle2D(1, 1, pw - 3, ph - 2)}). */
    public static final int INSET = 1;

    /** Arc width and height of the corners of the rounded rectangle (legacy {@code 4, 4}). */
    public static final int ARC = 4;

    /** Width of the red outline (legacy {@code BasicStroke(3.0f)}). */
    public static final int OUTLINE_WIDTH = 3;

    /** Half the side of the "x" (legacy {@code closeSize}). */
    public static final int CLOSE_SIZE = 3;

    private SimilarityFilterGeometry() {
    }

    /**
     * Where the parts of the control go.
     *
     * @param imageX      left of the thumbnail
     * @param imageY      top of the thumbnail
     * @param imageWidth  width of the thumbnail, 0 without one
     * @param imageHeight height of the thumbnail, 0 without one
     * @param split       the right edge of the thumbnail (legacy {@code xc}):
     *                    the tip of the reference left of it, the one of the
     *                    "x" from it on
     * @param closeX      center of the "x"
     * @param closeY      center of the "x"
     */
    public record Placement(int imageX, int imageY, int imageWidth, int imageHeight, int split, int closeX,
            int closeY) {

        /** Whether the pointer at {@code x} is over the reference, not over the "x" (legacy {@code e.getX() < xc}). */
        public boolean onReference(int x) {
            return x < split;
        }
    }

    /**
     * The placement of a control of {@code panelWidth} x {@code panelHeight}
     * with a thumbnail of {@code thumbnailWidth} x {@code thumbnailHeight}:
     * the lines of the legacy {@code paintComponent}
     * ({@code SimilarImagesFilterPanel.java:93-119}). Without a thumbnail (a
     * size of 0) the square of the height stays empty and the "x" is where a
     * square thumbnail would put it; the legacy draws nothing then (inventory
     * divergence DV-113).
     */
    public static Placement of(int panelWidth, int panelHeight, int thumbnailWidth, int thumbnailHeight) {
        int pw = panelWidth;
        int ph = panelHeight;
        int x = 0;
        int y = 0;
        int w = 0;
        int h = 0;
        int xc = ph;
        if (thumbnailWidth > 0 && thumbnailHeight > 0) {
            double zoom = ph / (double) Math.max(thumbnailWidth, thumbnailHeight);
            w = (int) Math.round(thumbnailWidth * zoom);
            h = (int) Math.round(thumbnailHeight * zoom);
            x = w >= ph ? 0 : (ph - w) / 2;
            y = h >= ph ? 0 : (ph - h) / 2;
            xc = x + w;
        }
        return new Placement(x, y, w, h, xc, (xc + pw) / 2 - 1, ph / 2);
    }
}
