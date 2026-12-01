package iped.rcp.core.image;

import java.util.Arrays;
import java.util.Objects;

/**
 * Pixels of an image as packed, non-premultiplied {@code 0xAARRGGBB} ints,
 * row after row, top to bottom (task T122, spec FR-031, data-model
 * "ArgbImage").
 *
 * <p>
 * The only pixel form that crosses the headless boundary of the RCP: it is
 * produced by {@code iped.rcp.core.awt} (decoding and filters over the headless
 * image APIs of the engine) and converted to an SWT {@code ImageData} by
 * {@code iped.rcp.views.common.SwtImageData}, so {@code iped.rcp.core} needs
 * neither SWT nor AWT types in its API.
 *
 * <p>
 * The pixel array is not copied: whoever builds an {@code ArgbImage} hands its
 * pixels over and must not change them afterwards, and readers must not
 * change {@link #argb()} either. Equality compares the pixels.
 *
 * @param width
 *            width in pixels, at least 1
 * @param height
 *            height in pixels, at least 1
 * @param argb
 *            {@code width * height} pixels, index {@code y * width + x}
 */
public record ArgbImage(int width, int height, int[] argb) {

    /** Validates the dimensions against the pixel array. */
    public ArgbImage {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Image dimensions must be positive: " + width + "x" + height);
        }
        Objects.requireNonNull(argb, "argb");
        if (argb.length != (long) width * height) {
            throw new IllegalArgumentException(
                    "Expected " + ((long) width * height) + " pixels for " + width + "x" + height + ", got " + argb.length);
        }
    }

    /** The pixel at column {@code x} and row {@code y}. */
    public int pixel(int x, int y) {
        Objects.checkIndex(x, width);
        Objects.checkIndex(y, height);
        return argb[y * width + x];
    }

    /** Whether every pixel is fully opaque (alpha 255). */
    public boolean isOpaque() {
        for (int pixel : argb) {
            if ((pixel >>> 24) != 0xFF) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ArgbImage image && width == image.width && height == image.height
                && Arrays.equals(argb, image.argb);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * width + height) + Arrays.hashCode(argb);
    }

    @Override
    public String toString() {
        return "ArgbImage[" + width + "x" + height + "]";
    }
}
