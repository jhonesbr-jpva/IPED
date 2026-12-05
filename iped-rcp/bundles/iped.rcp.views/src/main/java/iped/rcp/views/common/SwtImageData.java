package iped.rcp.views.common;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.RGB;

import iped.rcp.core.image.ArgbImage;

/**
 * SWT side of the headless image boundary (task T122, spec FR-031, data-model
 * "ArgbImage"): turns the {@link ArgbImage} pixels that
 * {@code iped.rcp.core.awt} decodes into SWT {@link ImageData}, and scales
 * image data per monitor zoom in pure Java. Replaces the {@code SwtImages}
 * of T026/T069, which converted through {@code Graphics2D} and scaled with
 * the bicubic AWT interpolation.
 *
 * <p>
 * Pure data, no {@code Display}: safe on worker threads, used by the gallery
 * decoders, the icon providers of the views and, later, the viewers and the
 * specialized views.
 */
public final class SwtImageData {

    private SwtImageData() {
    }

    /**
     * Image data of the pixels: depth 32 with a direct
     * {@code 0xFF0000/0xFF00/0xFF} palette, each pixel stored as its
     * {@code 0xAARRGGBB} int, and the alpha channel in {@code alphaData}, the
     * layout the gallery has used since T026.
     */
    public static ImageData toImageData(ArgbImage image) {
        int width = image.width();
        int height = image.height();
        int[] pixels = image.argb();
        ImageData data = new ImageData(width, height, 32, new PaletteData(0x00FF0000, 0x0000FF00, 0x000000FF));
        for (int y = 0; y < height; y++) {
            data.setPixels(0, y, width, pixels, y * width);
        }
        byte[] alpha = new byte[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            alpha[i] = (byte) (pixels[i] >>> 24);
        }
        data.alphaData = alpha;
        return data;
    }

    /**
     * Scales image data to {@code width} x {@code height}, for the
     * {@code ImageDataProvider} of an icon at a monitor zoom. Returns the source
     * when it already has that size.
     *
     * <p>
     * Images with an alpha channel and opaque ones are scaled by area averaging
     * in pure Java: each target pixel is the mean of the source area it covers,
     * weighted by the covered fraction of each source pixel, with the colors
     * premultiplied by their alpha so that transparent pixels lend no color to
     * the edges. Images with a transparent palette index or a mask go through
     * the native SWT scaler, which keeps the transparent pixel (lesson of T069:
     * the transparent index of the legacy plus/minus icons is a literal cyan,
     * which any interpolation would paint as a cyan halo).
     */
    public static ImageData scaledTo(ImageData source, int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Target size must be positive: " + width + "x" + height);
        }
        if (source.width == width && source.height == height) {
            return source;
        }
        int transparency = source.getTransparencyType();
        if (transparency == SWT.TRANSPARENCY_PIXEL || transparency == SWT.TRANSPARENCY_MASK) {
            return source.scaledTo(width, height);
        }
        return areaAverage(source, width, height);
    }

    private static ImageData areaAverage(ImageData source, int width, int height) {
        int sourceWidth = source.width;
        int sourceHeight = source.height;
        boolean hasAlpha = source.alphaData != null || source.alpha != -1;

        // premultiplied channels of the source: alpha, red, green and blue
        double[][] planes = new double[4][sourceWidth * sourceHeight];
        int[] row = new int[sourceWidth];
        for (int y = 0; y < sourceHeight; y++) {
            source.getPixels(0, y, sourceWidth, row, 0);
            for (int x = 0; x < sourceWidth; x++) {
                int index = y * sourceWidth + x;
                int rgb = rgb(source.palette, row[x]);
                double alpha = alphaAt(source, index);
                double weight = alpha / 255.0;
                planes[0][index] = alpha;
                planes[1][index] = ((rgb >> 16) & 0xFF) * weight;
                planes[2][index] = ((rgb >> 8) & 0xFF) * weight;
                planes[3][index] = (rgb & 0xFF) * weight;
            }
        }

        Axis columns = new Axis(sourceWidth, width);
        Axis rows = new Axis(sourceHeight, height);
        double[][] horizontal = new double[4][width * sourceHeight];
        for (int channel = 0; channel < 4; channel++) {
            double[] in = planes[channel];
            double[] out = horizontal[channel];
            for (int y = 0; y < sourceHeight; y++) {
                for (int x = 0; x < width; x++) {
                    out[y * width + x] = columns.average(in, y * sourceWidth, 1, x);
                }
            }
        }

        int[] argb = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double alpha = rows.average(horizontal[0], x, width, y);
                int a = clamp(alpha);
                int r = 0;
                int g = 0;
                int b = 0;
                if (alpha > 0) {
                    double unpremultiply = 255.0 / alpha;
                    r = clamp(rows.average(horizontal[1], x, width, y) * unpremultiply);
                    g = clamp(rows.average(horizontal[2], x, width, y) * unpremultiply);
                    b = clamp(rows.average(horizontal[3], x, width, y) * unpremultiply);
                }
                argb[y * width + x] = a << 24 | r << 16 | g << 8 | b;
            }
        }
        ImageData scaled = toImageData(new ArgbImage(width, height, argb));
        if (!hasAlpha) {
            scaled.alphaData = null;
        }
        return scaled;
    }

    /** The {@code 0xRRGGBB} of a pixel value, for direct and indexed palettes. */
    private static int rgb(PaletteData palette, int pixel) {
        if (palette.isDirect) {
            return channel(pixel, palette.redMask, palette.redShift) << 16
                    | channel(pixel, palette.greenMask, palette.greenShift) << 8
                    | channel(pixel, palette.blueMask, palette.blueShift);
        }
        RGB color = pixel >= 0 && pixel < palette.colors.length ? palette.colors[pixel] : null;
        return color == null ? 0 : color.red << 16 | color.green << 8 | color.blue;
    }

    /** One channel of a direct palette, as {@code PaletteData.getRGB} extracts it. */
    private static int channel(int pixel, int mask, int shift) {
        int value = pixel & mask;
        return (shift < 0 ? value >>> -shift : value << shift) & 0xFF;
    }

    private static int alphaAt(ImageData data, int index) {
        if (data.alphaData != null) {
            return data.alphaData[index] & 0xFF;
        }
        return data.alpha != -1 ? data.alpha : 0xFF;
    }

    private static int clamp(double value) {
        long rounded = Math.round(value);
        return rounded < 0 ? 0 : rounded > 255 ? 255 : (int) rounded;
    }

    /**
     * Coverage of one axis: target pixel {@code t} covers the source interval
     * {@code [t * s / d, (t + 1) * s / d)}; each source pixel it touches weighs
     * the length it covers, normalized so that the weights add up to 1.
     */
    private static final class Axis {

        private final int[] first;
        private final double[][] weights;

        Axis(int sourceLength, int targetLength) {
            first = new int[targetLength];
            weights = new double[targetLength][];
            double scale = (double) sourceLength / targetLength;
            for (int t = 0; t < targetLength; t++) {
                double start = t * scale;
                double end = Math.min(sourceLength, (t + 1) * scale);
                int from = (int) Math.floor(start);
                int to = Math.min(sourceLength, (int) Math.ceil(end));
                double[] w = new double[Math.max(1, to - from)];
                for (int s = from; s < from + w.length; s++) {
                    w[s - from] = (Math.min(end, s + 1) - Math.max(start, s)) / (end - start);
                }
                first[t] = from;
                weights[t] = w;
            }
        }

        /**
         * Weighted mean, for target pixel {@code target}, of the values at
         * {@code values[offset + s * stride]} for the source pixels {@code s} it
         * covers.
         */
        double average(double[] values, int offset, int stride, int target) {
            double[] w = weights[target];
            int index = offset + first[target] * stride;
            double sum = 0;
            for (double weight : w) {
                sum += values[index] * weight;
                index += stride;
            }
            return sum;
        }
    }
}
