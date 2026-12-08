package iped.rcp.views.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.Test;

/**
 * Task T187, second step (inventory TB-18): the filter icon of the header of a
 * filtered column ({@link FilterIcon}), drawn without AWT nor a display: the
 * funnel of the legacy icon, opaque inside, transparent around it, red, at
 * each size of a zoom.
 */
class FilterIconTest {

    @Test
    void theFunnelIsDrawnInRedOnATransparentSquare() {
        for (int size : new int[] { 16, 24, 32 }) {
            ImageData data = FilterIcon.imageData(size);
            assertEquals(size, data.width);
            assertEquals(size, data.height);
            assertNotNull(data.alphaData);
            // the corners of the square and the sides of the neck are transparent
            assertEquals(0, data.getAlpha(0, 0), "top left corner at " + size);
            assertEquals(0, data.getAlpha(size - 1, size - 1), "bottom right corner at " + size);
            assertEquals(0, data.getAlpha(size / 8 + 1, size - size / 8 - 2), "beside the neck at " + size);
            // the middle of the rim and of the neck are opaque and red
            int rimY = size / 8 + size / 10 + 1;
            assertOpaqueRed(data, size / 2, rimY);
            assertOpaqueRed(data, size / 2, size - size / 8 - 2);
            // fewer pixels drawn than the square holds: a funnel, not a box
            int drawn = 0;
            for (byte alpha : data.alphaData) {
                if (alpha != 0) {
                    drawn++;
                }
            }
            assertTrue(drawn > size * size / 6 && drawn < size * size * 2 / 3, drawn + " pixels drawn at " + size);
        }
    }

    private static void assertOpaqueRed(ImageData data, int x, int y) {
        assertEquals(255, data.getAlpha(x, y), "opaque at " + x + "," + y);
        RGB rgb = data.palette.getRGB(data.getPixel(x, y));
        assertTrue(rgb.red > 100 && rgb.red > 2 * rgb.green && rgb.red > 2 * rgb.blue,
                "red at " + x + "," + y + ": " + rgb);
    }
}
