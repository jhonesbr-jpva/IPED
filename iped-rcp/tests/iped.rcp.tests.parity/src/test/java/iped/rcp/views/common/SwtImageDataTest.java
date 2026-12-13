package iped.rcp.views.common;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.image.ArgbImage;

/**
 * Unit tests of {@link SwtImageData} (task T122, FR-031): the image data of
 * {@link ArgbImage} pixels keeps the layout of the pre-T122 {@code SwtImages}
 * conversion, and the pure Java area-averaging scaler that replaced its bicubic
 * AWT scaling keeps colors, alpha and the transparent palette index of the
 * icons the views scale per monitor zoom. Pure data: no {@code Display}.
 */
class SwtImageDataTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(SwtImageDataTest.class);

    /** Zooms the manual check of T122 uses (proposed factors, decision A6). */
    private static final int[] ZOOMS = { 100, 150, 200 };

    /** The image data the pre-T122 {@code SwtImages.toImageData} built from a {@code TYPE_INT_ARGB} image. */
    private static ImageData legacyImageData(BufferedImage argb) {
        int width = argb.getWidth();
        int height = argb.getHeight();
        int[] pixels = ((DataBufferInt) argb.getRaster().getDataBuffer()).getData();
        ImageData data = new ImageData(width, height, 32, new PaletteData(0x00FF0000, 0x0000FF00, 0x000000FF));
        for (int y = 0; y < height; y++) {
            data.setPixels(0, y, width, pixels, y * width);
        }
        byte[] alpha = new byte[width * height];
        for (int i = 0; i < alpha.length; i++) {
            alpha[i] = (byte) ((pixels[i] >> 24) & 0xFF);
        }
        data.alphaData = alpha;
        return data;
    }

    private static ImageData argbData(int width, int height, int... pixels) {
        return SwtImageData.toImageData(new ArgbImage(width, height, pixels));
    }

    /** The {@code 0xAARRGGBB} of a pixel of any image data (direct or indexed, alpha or transparent pixel). */
    static int argbAt(ImageData data, int x, int y) {
        int pixel = data.getPixel(x, y);
        RGB rgb = data.palette.getRGB(pixel);
        int alpha;
        if (data.getTransparencyType() == SWT.TRANSPARENCY_PIXEL) {
            alpha = pixel == data.transparentPixel ? 0 : 255;
        } else {
            alpha = data.getAlpha(x, y);
        }
        return alpha << 24 | rgb.red << 16 | rgb.green << 8 | rgb.blue;
    }

    @Test
    void imageDataKeepsTheLayoutOfThePreBoundaryConversion() {
        Random random = new Random(26);
        BufferedImage argb = new BufferedImage(13, 7, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = new int[13 * 7];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = random.nextInt();
            argb.setRGB(i % 13, i / 13, pixels[i]);
        }
        ImageData expected = legacyImageData(argb);
        ImageData actual = SwtImageData.toImageData(new ArgbImage(13, 7, pixels));
        assertEquals(expected.width, actual.width);
        assertEquals(expected.height, actual.height);
        assertEquals(expected.depth, actual.depth);
        assertEquals(expected.bytesPerLine, actual.bytesPerLine);
        assertEquals(expected.palette.redMask, actual.palette.redMask);
        assertEquals(expected.palette.greenMask, actual.palette.greenMask);
        assertEquals(expected.palette.blueMask, actual.palette.blueMask);
        assertEquals(expected.transparentPixel, actual.transparentPixel);
        assertArrayEquals(expected.data, actual.data);
        assertArrayEquals(expected.alphaData, actual.alphaData);
        assertEquals(SWT.TRANSPARENCY_ALPHA, actual.getTransparencyType());
        for (int i = 0; i < pixels.length; i++) {
            assertEquals(pixels[i], argbAt(actual, i % 13, i / 13));
        }
    }

    @Test
    void scaledToReturnsTheSourceAtItsSize() {
        ImageData source = argbData(2, 1, 0xFF000000, 0xFFFFFFFF);
        assertSame(source, SwtImageData.scaledTo(source, 2, 1));
    }

    @Test
    void downscaleAveragesTheCoveredArea() {
        // 4x2 -> 2x1: each target pixel is the mean of a 2x2 block
        ImageData source = argbData(4, 2, //
                0xFF000000, 0xFF0000FF, 0xFFFF0000, 0xFFFF0000, //
                0xFF00FF00, 0xFFFFFFFF, 0xFFFF0000, 0xFFFF0000);
        ImageData scaled = SwtImageData.scaledTo(source, 2, 1);
        assertEquals(2, scaled.width);
        assertEquals(1, scaled.height);
        // (0 + 0 + 0 + 255) / 4, (0 + 0 + 255 + 255) / 4, (0 + 255 + 0 + 255) / 4
        assertEquals(0xFF000000 | 64 << 16 | 128 << 8 | 128, argbAt(scaled, 0, 0));
        assertEquals(0xFFFF0000, argbAt(scaled, 1, 0));
    }

    @Test
    void transparentPixelsLendNoColor() {
        // opaque red next to a transparent green: the mean is a half-transparent red, not brown
        ImageData source = argbData(2, 1, 0xFFFF0000, 0x0000FF00);
        assertEquals(0x80FF0000, argbAt(SwtImageData.scaledTo(source, 1, 1), 0, 0));
    }

    @Test
    void uniformIconsStayUniformAtEveryZoom() {
        int[] pixels = new int[48 * 48];
        Arrays.fill(pixels, 0xC0336699);
        ImageData source = argbData(48, 48, pixels);
        for (int size : new int[] { 16, 20, 24, 30, 32, 36, 40, 48 * 2 }) {
            ImageData scaled = SwtImageData.scaledTo(source, size, size);
            assertEquals(size, scaled.width);
            assertEquals(size, scaled.height);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    assertEquals(0xC0336699, argbAt(scaled, x, y), size + "px at " + x + "," + y);
                }
            }
        }
    }

    @Test
    void exactUpscaleReplicatesPixels() {
        ImageData source = argbData(2, 1, 0xFF102030, 0x80405060);
        ImageData scaled = SwtImageData.scaledTo(source, 4, 2);
        for (int y = 0; y < 2; y++) {
            assertEquals(0xFF102030, argbAt(scaled, 0, y));
            assertEquals(0xFF102030, argbAt(scaled, 1, y));
            assertEquals(0x80405060, argbAt(scaled, 2, y));
            assertEquals(0x80405060, argbAt(scaled, 3, y));
        }
    }

    @Test
    void opaqueIndexedImagesAreAveragedWithoutAlpha() {
        PaletteData palette = new PaletteData(new RGB[] { new RGB(0, 0, 0), new RGB(200, 100, 50) });
        ImageData source = new ImageData(2, 2, 8, palette);
        source.setPixel(0, 0, 0);
        source.setPixel(1, 0, 1);
        source.setPixel(0, 1, 1);
        source.setPixel(1, 1, 1);
        assertEquals(SWT.TRANSPARENCY_NONE, source.getTransparencyType());
        ImageData scaled = SwtImageData.scaledTo(source, 1, 1);
        assertNull(scaled.alphaData, "an opaque source stays opaque");
        assertEquals(SWT.TRANSPARENCY_NONE, scaled.getTransparencyType());
        assertEquals(0xFF000000 | 150 << 16 | 75 << 8 | 38, argbAt(scaled, 0, 0));
    }

    @Test
    void paletteTransparencyGoesToTheNativeScaler() {
        // a transparent index painted in a literal cyan, as the legacy plus/minus icons
        PaletteData palette = new PaletteData(new RGB[] { new RGB(0, 255, 255), new RGB(255, 0, 0) });
        ImageData source = new ImageData(4, 4, 8, palette);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                source.setPixel(x, y, x == y ? 1 : 0);
            }
        }
        source.transparentPixel = 0;
        ImageData scaled = SwtImageData.scaledTo(source, 8, 8);
        ImageData expected = source.scaledTo(8, 8);
        assertEquals(SWT.TRANSPARENCY_PIXEL, scaled.getTransparencyType());
        assertEquals(0, scaled.transparentPixel);
        assertArrayEquals(expected.data, scaled.data);
    }

    /**
     * The legacy icons the views scale per monitor zoom (category icons, the
     * timeline toggle, the gallery zoom buttons) at the proposed zooms: right
     * size, the alpha icons keep their transparent corners, the palette ones
     * their transparent index. Also writes a sheet with the icons before
     * (bicubic AWT, pre-T122) and after (area averaging) at each zoom to
     * {@code target/t122-icon-scaling.png}, an aid to the manual check of T122.
     */
    @Test
    void legacyIconsAtTheProposedZooms() throws IOException {
        record Icon(String resource, int sizeAt100) {
        }
        // the legacy art of iped-app as the views read it since task T207: its copies in iped.rcp.core
        List<Icon> icons = List.of(new Icon("/icons/legacy/ui/time.png", 16),
                new Icon("/icons/legacy/ui/timeon.png", 16), new Icon("/icons/zoom_in.png", 24),
                new Icon("/icons/zoom_out.png", 24), new Icon("/icons/legacy/ui/cat/Images.png", 20),
                new Icon("/icons/legacy/ui/cat/Documents.png", 20), new Icon("/icons/legacy/ui/cat/Categories.png", 20),
                new Icon("/icons/legacy/ui/cat/blank.png", 20));
        List<ImageData[]> rows = new ArrayList<>();
        for (Icon icon : icons) {
            ImageData source;
            try (InputStream in = SwtImageDataTest.class.getResourceAsStream(icon.resource())) {
                assertNotNull(in, icon.resource());
                source = new ImageData(in);
            }
            ImageData[] row = new ImageData[ZOOMS.length * 2];
            for (int z = 0; z < ZOOMS.length; z++) {
                int size = Math.max(1, Math.round(icon.sizeAt100() * ZOOMS[z] / 100f));
                ImageData scaled = SwtImageData.scaledTo(source, size, size);
                assertEquals(size, scaled.width, icon.resource());
                assertEquals(size, scaled.height, icon.resource());
                int transparency = source.getTransparencyType();
                if (transparency == SWT.TRANSPARENCY_PIXEL) {
                    assertEquals(SWT.TRANSPARENCY_PIXEL, scaled.getTransparencyType(), icon.resource());
                    assertEquals(source.transparentPixel, scaled.transparentPixel, icon.resource());
                } else if (transparency == SWT.TRANSPARENCY_ALPHA) {
                    assertEquals(SWT.TRANSPARENCY_ALPHA, scaled.getTransparencyType(), icon.resource());
                    // the corner pixel covers less than 4x4 source pixels at these sizes
                    if (transparentCorner(source)) {
                        assertEquals(0, argbAt(scaled, 0, 0) >>> 24, icon.resource() + " corner stays transparent");
                    }
                } else {
                    assertNull(scaled.alphaData, icon.resource() + " stays opaque");
                }
                row[z * 2] = legacyBicubic(source, size);
                row[z * 2 + 1] = scaled;
            }
            rows.add(row);
        }
        Path sheet = writeSheet(rows);
        LOGGER.info("T122 icon scaling sheet (bicubic AWT before, area averaging after, at 100/150/200%): {}", sheet);
    }

    private static boolean transparentCorner(ImageData source) {
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (argbAt(source, x, y) >>> 24 != 0) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The pre-T122 alpha path of {@code SwtImages.scaledTo}: bicubic AWT, the legacy {@code QualityIcon} hints. */
    private static ImageData legacyBicubic(ImageData source, int size) {
        if (source.getTransparencyType() != SWT.TRANSPARENCY_ALPHA) {
            return source.scaledTo(size, size);
        }
        BufferedImage image = new BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < source.height; y++) {
            for (int x = 0; x < source.width; x++) {
                image.setRGB(x, y, argbAt(source, x, y));
            }
        }
        BufferedImage scaled = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.drawImage(image, 0, 0, size, size, null);
        } finally {
            graphics.dispose();
        }
        return legacyImageData(scaled);
    }

    /** Lays the icons out over a light background, one row per icon, before/after per zoom. */
    private static Path writeSheet(List<ImageData[]> rows) throws IOException {
        int cell = 56;
        int width = cell * ZOOMS.length * 2;
        int height = cell * rows.size();
        int[] canvas = new int[width * height];
        Arrays.fill(canvas, 0xFFF0F0F0);
        for (int r = 0; r < rows.size(); r++) {
            ImageData[] row = rows.get(r);
            for (int c = 0; c < row.length; c++) {
                ImageData icon = row[c];
                int x0 = c * cell + (cell - icon.width) / 2;
                int y0 = r * cell + (cell - icon.height) / 2;
                for (int y = 0; y < icon.height; y++) {
                    for (int x = 0; x < icon.width; x++) {
                        int pixel = argbAt(icon, x, y);
                        int alpha = pixel >>> 24;
                        int index = (y0 + y) * width + x0 + x;
                        int back = canvas[index];
                        int blended = 0xFF000000;
                        for (int shift = 0; shift <= 16; shift += 8) {
                            int value = (((pixel >> shift) & 0xFF) * alpha + ((back >> shift) & 0xFF) * (255 - alpha)
                                    + 127) / 255;
                            blended |= value << shift;
                        }
                        canvas[index] = blended;
                    }
                }
            }
        }
        ImageData sheet = SwtImageData.toImageData(new ArgbImage(width, height, canvas));
        sheet.alphaData = null;
        Path target = Path.of("target");
        Files.createDirectories(target);
        Path file = target.resolve("t122-icon-scaling.png").toAbsolutePath();
        ImageLoader loader = new ImageLoader();
        loader.data = new ImageData[] { sheet };
        loader.save(file.toString(), SWT.IMAGE_PNG);
        assertTrue(Files.size(file) > 0);
        return file;
    }
}
