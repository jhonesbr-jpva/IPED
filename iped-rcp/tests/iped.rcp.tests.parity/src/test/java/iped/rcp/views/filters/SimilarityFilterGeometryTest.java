package iped.rcp.views.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;

import javax.imageio.ImageIO;
import javax.swing.JComponent;

import org.junit.jupiter.api.Test;

import iped.data.IItem;
import iped.engine.data.Item;

/**
 * Task T199 (inventory SI-06): the control of a similarity filter in the
 * filters panel has the geometry of the legacy {@code SimilarImagesFilterPanel}
 * ({@link SimilarityFilterGeometry}): its size, and for thumbnails of every
 * shape the right edge of the thumbnail that splits the two tips (the legacy
 * {@code xc}) and the center of the "x", against the legacy panel itself,
 * painted without a display into an image, its {@code xc} read after the
 * paint and the "x" found on its pixels. Without a thumbnail the legacy paints
 * nothing, and the control keeps the square of the height empty (inventory
 * divergence DV-113).
 */
class SimilarityFilterGeometryTest {

    private static final String LEGACY_PANEL = "iped.app.ui.SimilarImagesFilterPanel";

    /** Thumbnails of every shape: the external image of the searches (256 x 192), portrait, square, extremes. */
    private static final int[][] THUMBNAILS = { { 256, 192 }, { 192, 256 }, { 160, 160 }, { 300, 10 }, { 10, 300 },
            { 1, 1 }, { 33, 31 }, { 1000, 999 } };

    @Test
    void theControlHasTheSizeOfTheLegacyPanel() throws Exception {
        JComponent panel = legacyPanel();
        assertEquals(new Dimension(SimilarityFilterGeometry.WIDTH, SimilarityFilterGeometry.HEIGHT),
                panel.getPreferredSize());
        assertEquals(panel.getPreferredSize(), panel.getMinimumSize());
        assertEquals(panel.getPreferredSize(), panel.getMaximumSize());
    }

    @Test
    void theThumbnailAndTheXAreWhereTheLegacyPanelPaintsThem() throws Exception {
        int width = SimilarityFilterGeometry.WIDTH;
        int height = SimilarityFilterGeometry.HEIGHT;
        for (int[] thumbnail : THUMBNAILS) {
            String shape = thumbnail[0] + "x" + thumbnail[1];
            JComponent panel = legacyPanel();
            panel.setSize(width, height);
            IItem item = new Item();
            item.setName("reference.png");
            item.setThumb(png(thumbnail[0], thumbnail[1]));
            panel.getClass().getMethod("setCurrentItem", IItem.class, boolean.class).invoke(panel, item, true);
            BufferedImage painted = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = painted.createGraphics();
            try {
                // the printing path paints the component straight into the graphics, without the
                // double buffer of the repaint manager, which needs a displayable component
                panel.print(graphics);
            } finally {
                graphics.dispose();
            }

            SimilarityFilterGeometry.Placement placement = SimilarityFilterGeometry.of(width, height, thumbnail[0],
                    thumbnail[1]);
            assertEquals(legacyXc(panel), placement.split(), shape + ": the right edge of the thumbnail (xc)");
            assertEquals(placement.imageX() + placement.imageWidth(), placement.split(), shape);
            assertTrue(placement.imageWidth() <= height && placement.imageHeight() <= height,
                    shape + ": the thumbnail fits the square of the height");
            assertTrue(placement.onReference(placement.split() - 1), shape);
            assertFalse(placement.onReference(placement.split()), shape + ": the tip of the x from xc on");

            // the "x" of the legacy panel: two antialiased dark gray diagonals of 7 x 7 around the center
            int x = placement.closeX();
            int y = placement.closeY();
            int inner = SimilarityFilterGeometry.CLOSE_SIZE - 1;
            for (int[] point : new int[][] { { x, y }, { x - inner, y - inner }, { x + inner, y + inner },
                    { x + inner, y - inner }, { x - inner, y + inner } }) {
                assertTrue(darkGrayNear(painted, point[0], point[1]),
                        shape + ": the x of the legacy panel near " + point[0] + "," + point[1]);
            }
            int above = y - SimilarityFilterGeometry.CLOSE_SIZE - 3;
            assertFalse(darkGrayNear(painted, x, above), shape + ": the x ends below " + x + "," + above);
        }
    }

    @Test
    void withoutAThumbnailTheSquareOfTheHeightStaysEmpty() {
        SimilarityFilterGeometry.Placement placement = SimilarityFilterGeometry.of(50, 32, 0, 0);
        assertEquals(0, placement.imageWidth());
        assertEquals(0, placement.imageHeight());
        assertEquals(32, placement.split(), "as a square thumbnail");
        assertEquals(SimilarityFilterGeometry.of(50, 32, 160, 160).closeX(), placement.closeX());
        assertEquals(16, placement.closeY());
    }

    /** A new legacy panel. */
    private static JComponent legacyPanel() throws ReflectiveOperationException {
        return (JComponent) Class.forName(LEGACY_PANEL).getDeclaredConstructor().newInstance();
    }

    /** The right edge of the thumbnail the legacy panel computed in its last paint. */
    private static int legacyXc(JComponent panel) throws ReflectiveOperationException {
        Field xc = Class.forName(LEGACY_PANEL).getDeclaredField("xc");
        xc.setAccessible(true);
        return xc.getInt(panel);
    }

    /** Whether a pixel within one of {@code x}, {@code y} is the dark gray of the "x". */
    private static boolean darkGrayNear(BufferedImage painted, int x, int y) {
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (darkGray(painted.getRGB(x + dx, y + dy))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether a pixel is the dark gray of the "x" (legacy {@code Color.darkGray}), antialiased. */
    private static boolean darkGray(int argb) {
        int alpha = argb >>> 24;
        int red = (argb >> 16) & 0xFF;
        int green = (argb >> 8) & 0xFF;
        int blue = argb & 0xFF;
        return alpha > 0x40 && red < 0xB0 && Math.abs(red - green) < 0x10 && Math.abs(green - blue) < 0x10;
    }

    /** A PNG of {@code width} x {@code height}, light green, so that no pixel of it looks gray. */
    private static byte[] png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(0x60, 0xE0, 0x60));
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }
}
