package iped.rcp.viewers.image;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import iped.rcp.core.image.ImageSize;
import iped.utils.ImageUtil;

/**
 * T132 (inventory VW-12) — geometry of the face rectangles the SWT image viewer
 * draws over the image instead of burning them into it as the legacy viewer
 * did ({@code ImageViewer.drawRectangles}): the parsing of the highlight
 * locations, the scale and stroke of the legacy, and the placement through the
 * rotations ({@code ImageUtil.rotate}) and the video mosaic
 * ({@code ImageUtil.getBestFramesFit}), checked against where the legacy
 * methods move a marked pixel.
 */
class FaceOverlayTest {

    private static final int WIDTH = 300;
    private static final int HEIGHT = 200;

    @Test
    void parsesTheLegacyHighlightLocations() {
        assertEquals("iped.viewers.ImageViewerHighlightLocation:", FaceOverlay.HIGHLIGHT_LOCATION);
        assertArrayEquals(new double[] { 10, 80, 60, 20 },
                FaceOverlay.parse(FaceOverlay.HIGHLIGHT_LOCATION + "[10, 80, 60, 20]"));
        assertNull(FaceOverlay.parse("[10, 80, 60, 20]"));
        assertNull(FaceOverlay.parse(FaceOverlay.HIGHLIGHT_LOCATION + "[10, 80, 60]"));
        assertNull(FaceOverlay.parse(FaceOverlay.HIGHLIGHT_LOCATION + "[a, b, c, d]"));
        assertNull(FaceOverlay.parse("some search term"));
    }

    @Test
    void scalesAndStrokesAsTheLegacyViewer() {
        // ImageViewer.getZoom: largest decoded side over largest original side
        assertEquals(0.5, FaceOverlay.scale(new ImageSize(4800, 3200), 2400, 1600));
        assertEquals(0, FaceOverlay.scale(null, 2400, 1600));
        // 0.5% of the smaller side, at least 2
        assertEquals(2, FaceOverlay.strokeWidth(300, 200));
        assertEquals(8, FaceOverlay.strokeWidth(2400, 1600));

        // a similar-faces location: scaled, then grown by the stroke, clamped at the top-left corner
        List<FaceOverlay.Box> boxes = FaceOverlay.boxes(
                Set.of(FaceOverlay.HIGHLIGHT_LOCATION + "[2, 200, 100, 40]", "not a location"), 0.5, 4,
                FaceOverlay.SIMILAR_FACE, true);
        assertEquals(1, boxes.size());
        FaceOverlay.Box box = boxes.get(0);
        assertEquals(16, box.left());
        assertEquals(0, box.top());
        assertEquals(104, box.right());
        assertEquals(54, box.bottom());
        assertTrue(FaceOverlay.boxes(Set.of(FaceOverlay.HIGHLIGHT_LOCATION + "[2, 200, 100, 40]"), 0, 4,
                FaceOverlay.SIMILAR_FACE, true).isEmpty(), "no rectangle without the original size");
    }

    @Test
    void detectedFacesTakeTheColorOfTheirSelectedAge() {
        List<String> locations = List.of(FaceOverlay.HIGHLIGHT_LOCATION + "[0, 20, 20, 0]",
                FaceOverlay.HIGHLIGHT_LOCATION + "[30, 60, 60, 30]");
        List<FaceOverlay.Box> byAge = FaceOverlay.detectedBoxes(locations, List.of("Child", "Adult"),
                Set.of("Adult"), 1, 2);
        assertEquals(1, byAge.size());
        assertEquals(FaceOverlay.ageColor("Adult"), byAge.get(0).color());
        // without one age per face, all in green
        List<FaceOverlay.Box> all = FaceOverlay.detectedBoxes(locations, List.of(), Set.of(), 1, 2);
        assertEquals(2, all.size());
        assertEquals(FaceOverlay.DETECTED_FACE, all.get(0).color());
    }

    @Test
    void followsTheLegacyRotation() {
        int x = 37;
        int y = 21;
        BufferedImage image = marked(WIDTH, HEIGHT, x, y);
        FaceOverlay.Box box = new FaceOverlay.Box(x, y, x + 1, y + 1, FaceOverlay.SIMILAR_FACE);
        for (int rotation = 0; rotation < 4; rotation++) {
            BufferedImage rotated = ImageUtil.rotate(image, rotation);
            int[] mark = find(rotated);
            FaceOverlay.Placement placement = new FaceOverlay.Placement(WIDTH, HEIGHT, null, rotation,
                    rotated.getWidth(), rotated.getHeight());
            double[] rect = FaceOverlay.place(box, placement);
            assertArrayEquals(new double[] { mark[0], mark[1], mark[0] + 1, mark[1] + 1 }, rect,
                    "rotation " + rotation);
            assertEquals(1.0, FaceOverlay.shownScale(placement));
        }
    }

    @Test
    void followsItsFrameOfTheMosaic() {
        int rows = 3;
        int cols = 4;
        int frameWidth = 70;
        int frameHeight = 40;
        int width = cols * (frameWidth + 2) + 4;
        int height = rows * (frameHeight + 2) + 4;
        String comment = "Frames=" + rows + "x" + cols;
        // a mark inside the frame of row 1, column 2
        int x = 2 + 2 * (frameWidth + 2) + 25;
        int y = 2 + (frameHeight + 2) + 13;
        BufferedImage image = marked(width, height, x, y);
        FaceOverlay.Box box = new FaceOverlay.Box(x, y, x + 1, y + 1, FaceOverlay.SIMILAR_FACE);
        int placed = 0;
        for (int[] panel : new int[][] { { 200, 700 }, { 900, 120 }, { 500, 500 } }) {
            BufferedImage fit = ImageUtil.getBestFramesFit(image, comment, panel[0], panel[1]);
            VideoMosaic.Layout layout = VideoMosaic.layout(width, height, comment, panel[0], panel[1]);
            if (layout == null) {
                continue;
            }
            for (int rotation = 0; rotation < 4; rotation++) {
                BufferedImage shown = ImageUtil.rotate(fit, rotation);
                FaceOverlay.Placement placement = new FaceOverlay.Placement(width, height, layout, rotation,
                        shown.getWidth(), shown.getHeight());
                double[] rect = FaceOverlay.place(box, placement);
                int[] mark = find(shown);
                String label = panel[0] + "x" + panel[1] + " rotation " + rotation;
                if (mark == null) {
                    assertNull(rect, label + ": the frame of the face is not shown");
                    continue;
                }
                assertNotNull(rect, label);
                assertArrayEquals(new double[] { mark[0], mark[1], mark[0] + 1, mark[1] + 1 }, rect, label);
                placed++;
            }
        }
        assertTrue(placed > 0, "no rearrangement showed the frame of the face");
    }

    @Test
    void scalesWithTheShrunkBlurredImage() {
        // the blur shrinks the shown image into 512 pixels: the box and its stroke follow
        FaceOverlay.Box box = new FaceOverlay.Box(100, 50, 200, 150, FaceOverlay.SIMILAR_FACE);
        FaceOverlay.Placement placement = new FaceOverlay.Placement(1024, 768, null, 1, 384, 512);
        assertArrayEquals(new double[] { 309, 50, 359, 100 }, FaceOverlay.place(box, placement));
        assertEquals(0.5, FaceOverlay.shownScale(placement));
    }

    /** A black image with one white pixel. */
    private static BufferedImage marked(int width, int height, int x, int y) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        image.setRGB(x, y, 0xFFFFFF);
        return image;
    }

    /** {x, y} of the white pixel, or null. */
    private static int[] find(BufferedImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xFFFFFF) == 0xFFFFFF) {
                    return new int[] { x, y };
                }
            }
        }
        return null;
    }
}
