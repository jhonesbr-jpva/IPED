package iped.rcp.viewers.image;

import java.util.ArrayList;
import java.util.List;

import iped.rcp.core.image.ArgbImage;

/**
 * Rearrangement of a video frame mosaic to the size of the panel (task T132,
 * inventory VW-26): a port of {@code ImageUtil.getBestFramesFit} on
 * {@link ArgbImage} pixels, which also tells where each frame went, so that
 * the face rectangles drawn over the mosaic follow their frames. The pixels
 * are those of the legacy method: the frames are copied unscaled into a light
 * gray image with a dark one-pixel outline.
 *
 * <p>
 * The legacy image viewer rearranged the mosaic when it loaded it and after
 * each tool; the SWT viewer also does it when the panel is resized.
 */
public final class VideoMosaic {

    /** Border around and between the frames of a mosaic ({@code ImageUtil.getBestFramesFit}). */
    private static final int BORDER = 2;
    private static final int BACKGROUND = 0xFF000000 | 222 << 16 | 222 << 8 | 222;
    private static final int OUTLINE = 0xFF000000 | 22 << 16 | 22 << 8 | 22;

    /** One frame copied from the source mosaic to the rearranged one (top-left corners). */
    public record Frame(int srcX, int srcY, int dstX, int dstY) {
    }

    /**
     * A rearrangement: the size of the new mosaic, the size of a frame and the
     * frames it shows, in order.
     */
    public record Layout(int width, int height, int frameWidth, int frameHeight, List<Frame> frames) {

        /**
         * Where a point of the source mosaic lands in the rearranged one, as the
         * offset of the frame containing it, or null when that frame is not
         * shown or the point lies on a border.
         */
        int[] offsetOf(double x, double y) {
            for (Frame frame : frames) {
                if (x >= frame.srcX() && x < frame.srcX() + frameWidth && y >= frame.srcY()
                        && y < frame.srcY() + frameHeight) {
                    return new int[] { frame.dstX() - frame.srcX(), frame.dstY() - frame.srcY() };
                }
            }
            return null;
        }
    }

    private VideoMosaic() {
    }

    /**
     * The best rearrangement of a {@code width} x {@code height} mosaic described
     * by {@code comment} ({@code Frames=<rows>x<columns>}) for a panel of
     * {@code targetWidth} x {@code targetHeight}, or null when the comment does
     * not describe a mosaic or its grid is already the best one.
     */
    static Layout layout(int width, int height, String comment, int targetWidth, int targetHeight) {
        int[] grid = grid(comment);
        if (grid == null) {
            return null;
        }
        int nRows = grid[0];
        int nCols = grid[1];
        int frameWidth = (width - 2 * BORDER - BORDER * nCols) / nCols;
        int frameHeight = (height - 2 * BORDER - BORDER * nRows) / nRows;
        if (frameWidth <= 0 || frameHeight <= 0) {
            return null;
        }

        int totalFrames = nCols * nRows;
        int maxFrames = totalFrames;
        int bestRows = nCols;
        int bestCols = nRows;
        int minFrames = (int) Math.ceil(maxFrames * 0.8);
        double maxUsage = 0;
        for (int cols = 1; cols <= maxFrames; cols++) {
            int maxRows = Math.max(1, maxFrames / cols);
            int minRows = Math.max(1, minFrames / cols);
            for (int rows = minRows; rows <= maxRows; rows++) {
                int nf = rows * cols;
                if (nf < minFrames || nf > totalFrames) {
                    continue;
                }
                int ww = (frameWidth + 1) * cols + BORDER * 2;
                int hh = (frameHeight + 1) * rows + BORDER * 2;
                double z = Math.min(targetWidth / (double) ww, targetHeight / (double) hh);
                double currUsage = ww * z * hh * z + nf;
                if (currUsage > maxUsage) {
                    maxUsage = currUsage;
                    bestRows = rows;
                    bestCols = cols;
                }
            }
        }
        if (bestRows == nRows && bestCols == nCols) {
            return null;
        }

        double rate = totalFrames / (double) (bestRows * bestCols);
        List<Frame> frames = new ArrayList<>(bestRows * bestCols);
        double pos = rate * 0.5;
        for (int row = 0; row < bestRows; row++) {
            int y = row * (frameHeight + 1) + BORDER;
            for (int col = 0; col < bestCols; col++) {
                int x = col * (frameWidth + 1) + BORDER;
                int idx = (int) pos;
                int sx = BORDER + (BORDER + frameWidth) * (idx % nCols);
                int sy = BORDER + (BORDER + frameHeight) * (idx / nCols);
                frames.add(new Frame(sx, sy, x, y));
                pos += rate;
            }
        }
        return new Layout(bestCols * (frameWidth + 1) + BORDER * 2, bestRows * (frameHeight + 1) + BORDER * 2,
                frameWidth, frameHeight, List.copyOf(frames));
    }

    /**
     * The rearranged mosaic: a light gray image with a dark outline and the
     * frames of {@code layout} copied from {@code source}. Translucent source
     * pixels are composited over the gray, as drawing them into the opaque image
     * of the legacy method does.
     */
    static ArgbImage apply(ArgbImage source, Layout layout) {
        int width = layout.width();
        int height = layout.height();
        int[] pixels = new int[width * height];
        java.util.Arrays.fill(pixels, BACKGROUND);
        for (int x = 0; x < width; x++) {
            pixels[x] = OUTLINE;
            pixels[(height - 1) * width + x] = OUTLINE;
        }
        for (int y = 0; y < height; y++) {
            pixels[y * width] = OUTLINE;
            pixels[y * width + width - 1] = OUTLINE;
        }
        int[] src = source.argb();
        int srcWidth = source.width();
        int fw = layout.frameWidth();
        int fh = layout.frameHeight();
        for (Frame frame : layout.frames()) {
            for (int row = 0; row < fh; row++) {
                int from = (frame.srcY() + row) * srcWidth + frame.srcX();
                int to = (frame.dstY() + row) * width + frame.dstX();
                for (int col = 0; col < fw; col++) {
                    int pixel = src[from + col];
                    pixels[to + col] = (pixel >>> 24) == 0xFF ? pixel : over(pixel, pixels[to + col]);
                }
            }
        }
        return new ArgbImage(width, height, pixels);
    }

    /** The grid {rows, columns} of a {@code Frames=<rows>x<columns>} comment, or null. */
    static int[] grid(String comment) {
        if (comment == null || !comment.startsWith("Frames")) { //$NON-NLS-1$
            return null;
        }
        int p1 = comment.indexOf('=');
        int p2 = comment.indexOf('x');
        if (p1 <= 0 || p2 <= 0) {
            return null;
        }
        try {
            int rows = Integer.parseInt(comment.substring(p1 + 1, p2));
            int cols = Integer.parseInt(comment.substring(p2 + 1));
            return rows > 0 && cols > 0 ? new int[] { rows, cols } : null;
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            return null;
        }
    }

    /** {@code pixel} composited over the opaque {@code background}. */
    private static int over(int pixel, int background) {
        int alpha = pixel >>> 24;
        int result = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int s = (pixel >> shift) & 0xFF;
            int d = (background >> shift) & 0xFF;
            result |= ((s * alpha + d * (255 - alpha) + 127) / 255) << shift;
        }
        return result;
    }
}
