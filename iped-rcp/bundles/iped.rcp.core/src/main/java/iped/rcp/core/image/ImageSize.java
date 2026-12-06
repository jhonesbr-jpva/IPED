package iped.rcp.core.image;

/**
 * Pixel dimensions of an encoded image, as its reader or the external converter
 * reports them without decoding the pixels (task T132): what the boundary
 * {@code iped.rcp.core.awt} hands out instead of a {@code java.awt.Dimension}.
 *
 * @param width
 *            width in pixels
 * @param height
 *            height in pixels
 */
public record ImageSize(int width, int height) {

    /** The larger side. */
    public int maxSide() {
        return Math.max(width, height);
    }
}
