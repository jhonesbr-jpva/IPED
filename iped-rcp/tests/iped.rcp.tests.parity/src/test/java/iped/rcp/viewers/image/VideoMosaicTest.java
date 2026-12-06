package iped.rcp.viewers.image;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

import iped.rcp.core.image.ArgbImage;
import iped.utils.ImageUtil;

/**
 * T132 (inventory VW-26) — the SWT port of the video frame mosaic
 * rearrangement ({@link VideoMosaic}) against the legacy
 * {@code ImageUtil.getBestFramesFit}, pixel by pixel, for several grids and
 * panel sizes; and where the frames go, which the face rectangles follow.
 */
class VideoMosaicTest {

    private static final int BORDER = 2;

    /** {rows, columns, frame width, frame height} of the mosaics. */
    private static final int[][] GRIDS = { { 3, 4, 160, 90 }, { 2, 5, 120, 68 }, { 4, 4, 96, 54 }, { 1, 6, 80, 45 },
            { 5, 2, 64, 120 } };

    /** Panel sizes, from tall to wide. */
    private static final int[][] PANELS = { { 800, 600 }, { 320, 900 }, { 1400, 300 }, { 640, 480 }, { 300, 1200 },
            { 2000, 2000 }, { 100, 100 }, { 1920, 200 } };

    @Test
    void rearrangesTheFramesAsTheLegacyViewer() {
        int rearranged = 0;
        for (int[] grid : GRIDS) {
            BufferedImage source = mosaic(grid[0], grid[1], grid[2], grid[3]);
            ArgbImage argb = argb(source);
            String comment = "Frames=" + grid[0] + "x" + grid[1];
            for (int[] panel : PANELS) {
                String label = comment + " in " + panel[0] + "x" + panel[1];
                BufferedImage expected = ImageUtil.getBestFramesFit(source, comment, panel[0], panel[1]);
                VideoMosaic.Layout layout = VideoMosaic.layout(source.getWidth(), source.getHeight(), comment,
                        panel[0], panel[1]);
                if (expected == source) {
                    assertNull(layout, label + ": the legacy keeps the grid");
                    continue;
                }
                assertNotNull(layout, label + ": the legacy rearranges the frames");
                ArgbImage actual = VideoMosaic.apply(argb, layout);
                assertEquals(expected.getWidth(), actual.width(), label);
                assertEquals(expected.getHeight(), actual.height(), label);
                int[] pixels = expected.getRGB(0, 0, expected.getWidth(), expected.getHeight(), null, 0,
                        expected.getWidth());
                assertArrayEquals(pixels, actual.argb(), label);
                rearranged++;
            }
        }
        assertTrue(rearranged >= GRIDS.length, "too few rearrangements compared: " + rearranged);
    }

    @Test
    void everyShownFrameTellsWhereItWent() {
        int[] grid = GRIDS[0];
        BufferedImage source = mosaic(grid[0], grid[1], grid[2], grid[3]);
        String comment = "Frames=" + grid[0] + "x" + grid[1];
        for (int[] panel : PANELS) {
            VideoMosaic.Layout layout = VideoMosaic.layout(source.getWidth(), source.getHeight(), comment, panel[0],
                    panel[1]);
            if (layout == null) {
                continue;
            }
            BufferedImage fit = ImageUtil.getBestFramesFit(source, comment, panel[0], panel[1]);
            for (VideoMosaic.Frame frame : layout.frames()) {
                // the center of the frame keeps its color at the offset the layout gives
                double cx = frame.srcX() + grid[2] / 2.0;
                double cy = frame.srcY() + grid[3] / 2.0;
                int[] offset = layout.offsetOf(cx, cy);
                assertNotNull(offset);
                int color = source.getRGB((int) cx, (int) cy);
                assertEquals(color, fit.getRGB((int) cx + offset[0], (int) cy + offset[1]),
                        "frame at " + frame.srcX() + "," + frame.srcY() + " in " + panel[0] + "x" + panel[1]);
            }
            // a point on a border belongs to no frame
            assertNull(layout.offsetOf(0, 0));
        }
    }

    @Test
    void anImageWithoutMosaicCommentIsKept() {
        assertNull(VideoMosaic.layout(500, 300, null, 800, 600));
        assertNull(VideoMosaic.layout(500, 300, "a JPEG comment", 800, 600));
        assertNull(VideoMosaic.layout(500, 300, "Frames=axb", 800, 600));
        BufferedImage plain = new BufferedImage(50, 30, BufferedImage.TYPE_INT_RGB);
        assertSame(plain, ImageUtil.getBestFramesFit(plain, "a JPEG comment", 800, 600));
    }

    /** A mosaic as the video thumbnail task draws it: frames of distinct colors and marks, black borders. */
    private static BufferedImage mosaic(int rows, int cols, int frameWidth, int frameHeight) {
        int width = cols * (frameWidth + BORDER) + 2 * BORDER;
        int height = rows * (frameHeight + BORDER) + 2 * BORDER;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int x0 = BORDER + col * (frameWidth + BORDER);
                int y0 = BORDER + row * (frameHeight + BORDER);
                int index = row * cols + col;
                for (int y = 0; y < frameHeight; y++) {
                    for (int x = 0; x < frameWidth; x++) {
                        int r = (index * 37) & 0xFF;
                        int g = x * 255 / frameWidth;
                        int b = y * 255 / frameHeight;
                        image.setRGB(x0 + x, y0 + y, r << 16 | g << 8 | b);
                    }
                }
            }
        }
        return image;
    }

    private static ArgbImage argb(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        return new ArgbImage(width, height, image.getRGB(0, 0, width, height, null, 0, width));
    }
}
