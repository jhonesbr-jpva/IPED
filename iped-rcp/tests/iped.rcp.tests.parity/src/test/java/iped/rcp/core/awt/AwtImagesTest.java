package iped.rcp.core.awt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.IndexColorModel;
import java.awt.image.RescaleOp;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;

import org.junit.jupiter.api.Test;

import iped.rcp.core.image.ArgbImage;
import iped.utils.ImageUtil;

/**
 * Headless unit tests of the image boundary {@link AwtImages} (task T122, FR-031):
 * decoding of PNG, JPEG (color and gray) and WebP through the TwelveMonkeys
 * plugin of the engine, the pixel conversion against the {@code Graphics2D}
 * conversion of the pre-T122 gallery ({@code SwtImages}) and of the legacy
 * Swing painting, the resize of the gallery thumbnails, the EXIF thumbnail and
 * orientation, and the filters later tasks use (T105, T107, T132).
 *
 * <p>
 * AWT appears freely here: test classes are not scanned by the toolkit guard
 * (research R17), and the legacy conversion is the reference.
 */
class AwtImagesTest {

    /** Same pattern as the WebP fixtures, written by ImageMagick (lossless, exact). */
    private static int pattern(int x, int y) {
        int alpha = (x == 7 && y == 0) ? 0 : (x == 6 && y == 5) ? 128 : 255;
        return alpha << 24 | (x * 32) << 16 | (y * 40) << 8 | ((x + y) * 16);
    }

    private static BufferedImage patternImage() {
        BufferedImage image = new BufferedImage(8, 6, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 8; x++) {
                image.setRGB(x, y, pattern(x, y));
            }
        }
        return image;
    }

    private static int[] patternPixels() {
        int[] pixels = new int[8 * 6];
        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 8; x++) {
                pixels[y * 8 + x] = pattern(x, y);
            }
        }
        return pixels;
    }

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, out), "no ImageIO writer for " + format);
        return out.toByteArray();
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = AwtImagesTest.class.getResourceAsStream(name)) {
            assertNotNull(in, name + " not found");
            return in.readAllBytes();
        }
    }

    /**
     * The pre-T122 conversion of the gallery ({@code SwtImages.toImageData}) and
     * of the legacy Swing painting: draw into a {@code TYPE_INT_ARGB} image.
     */
    static int[] legacyArgb(BufferedImage image) {
        BufferedImage argb;
        if (image.getType() == BufferedImage.TYPE_INT_ARGB) {
            argb = image;
        } else {
            argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = argb.createGraphics();
            try {
                graphics.drawImage(image, 0, 0, null);
            } finally {
                graphics.dispose();
            }
        }
        return ((DataBufferInt) argb.getRaster().getDataBuffer()).getData().clone();
    }

    /** {@code round(alpha * channel / 255)}, the premultiplication of the Java2D loops. */
    private static int mul8(int alpha, int value) {
        return (alpha * value + 127) / 255;
    }

    /**
     * Whether two pixels show the same on screen: equal alpha and equal
     * premultiplied color. The legacy conversion drew with SrcOver onto a
     * transparent image, which rounds the color of translucent pixels and drops
     * it where alpha is 0; opaque pixels are compared exactly.
     */
    static boolean sameOnScreen(int expected, int actual) {
        int alpha = expected >>> 24;
        if (alpha != actual >>> 24) {
            return false;
        }
        for (int shift = 0; shift <= 16; shift += 8) {
            if (mul8(alpha, (expected >> shift) & 0xFF) != mul8(alpha, (actual >> shift) & 0xFF)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Decoding
    // ------------------------------------------------------------------

    @Test
    void decodesPngWithItsAlpha() throws IOException {
        ArgbImage image = AwtImages.decode(encode(patternImage(), "png"));
        assertNotNull(image);
        assertEquals(8, image.width());
        assertEquals(6, image.height());
        assertArrayEquals(patternPixels(), image.argb());
        assertTrue(!image.isOpaque());
    }

    @Test
    void decodesJpegLikeTheLegacyConversion() throws IOException {
        Random random = new Random(122);
        BufferedImage color = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        BufferedImage gray = new BufferedImage(40, 30, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < 30; y++) {
            for (int x = 0; x < 40; x++) {
                color.setRGB(x, y, random.nextInt(0x1000000));
                gray.getRaster().setSample(x, y, 0, (x * 6 + y * 3) & 0xFF);
            }
        }
        for (BufferedImage source : List.of(color, gray)) {
            byte[] jpeg = encode(source, "jpg");
            BufferedImage legacyDecode = ImageIO.read(new ByteArrayInputStream(jpeg));
            ArgbImage image = AwtImages.decode(jpeg);
            assertNotNull(image);
            assertEquals(source.getType() == BufferedImage.TYPE_BYTE_GRAY ? BufferedImage.TYPE_BYTE_GRAY
                    : BufferedImage.TYPE_3BYTE_BGR, legacyDecode.getType());
            // exact: opaque pixels, read as the Java2D loops read them
            assertArrayEquals(legacyArgb(legacyDecode), image.argb(), "type " + legacyDecode.getType());
        }
    }

    @Test
    void decodesWebpThroughTwelveMonkeys() throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReadersBySuffix("webp");
        assertTrue(readers.hasNext(), "no WebP reader registered");
        String reader = readers.next().getClass().getName();
        assertTrue(reader.startsWith("com.twelvemonkeys."), reader);

        // lossless with alpha: exact pixels, including the color under alpha 0
        ArgbImage lossless = AwtImages.decode(resource("lossless-rgba-8x6.webp"));
        assertNotNull(lossless);
        assertEquals(8, lossless.width());
        assertEquals(6, lossless.height());
        assertArrayEquals(patternPixels(), lossless.argb());

        // lossy: opaque, colors close to the source halves (red 0xC81E1E, blue 0x1E3CC8)
        ArgbImage lossy = AwtImages.decode(resource("lossy-16x12.webp"));
        assertNotNull(lossy);
        assertEquals(16, lossy.width());
        assertEquals(12, lossy.height());
        assertTrue(lossy.isOpaque());
        assertClose(0xC81E1E, lossy.pixel(2, 6), 8);
        assertClose(0x1E3CC8, lossy.pixel(13, 6), 8);
    }

    @Test
    void undecodableDataIsNull() throws IOException {
        assertNull(AwtImages.decode(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 }));
        assertNull(AwtImages.subsampled(new ByteArrayInputStream(new byte[16]), 100, null));
    }

    @Test
    void subsampledDecodeApproachesTheTargetSize() throws IOException {
        BufferedImage source = new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB);
        ArgbImage image = AwtImages.subsampled(new ByteArrayInputStream(encode(source, "png")), 100, "image/png");
        assertNotNull(image);
        // sampling factor 400 / 100 = 4: ceil(400 / 4) x ceil(300 / 4)
        assertEquals(100, image.width());
        assertEquals(75, image.height());
    }

    @Test
    void exifThumbnailAndOrientation() throws IOException {
        BufferedImage main = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
        BufferedImage thumb = new BufferedImage(16, 12, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 12; y++) {
            for (int x = 0; x < 16; x++) {
                thumb.setRGB(x, y, 0x2040C0);
            }
        }
        byte[] jpeg = jpegWithExif(encode(main, "jpg"), encode(thumb, "jpg"), 6);

        ArgbImage exif = AwtImages.exifThumb(new ByteArrayInputStream(jpeg));
        assertNotNull(exif, "EXIF thumbnail not found");
        assertEquals(16, exif.width());
        assertEquals(12, exif.height());
        assertClose(0x2040C0, exif.pixel(8, 6), 12);
        assertEquals(6, AwtImages.orientation(new ByteArrayInputStream(jpeg)));

        byte[] plain = encode(main, "jpg");
        assertNull(AwtImages.exifThumb(new ByteArrayInputStream(plain)));
        assertEquals(-1, AwtImages.orientation(new ByteArrayInputStream(plain)));
    }

    // ------------------------------------------------------------------
    // Conversion
    // ------------------------------------------------------------------

    /**
     * Every standard image type converts to the pixels the legacy
     * {@code Graphics2D} conversion gave: exactly for the opaque types, the same
     * on screen for the translucent ones (see {@link #sameOnScreen}).
     */
    @Test
    void conversionMatchesTheLegacyGraphicsConversionForEveryType() {
        int[] types = { BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_ARGB_PRE,
                BufferedImage.TYPE_INT_BGR, BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_4BYTE_ABGR,
                BufferedImage.TYPE_4BYTE_ABGR_PRE, BufferedImage.TYPE_USHORT_565_RGB, BufferedImage.TYPE_USHORT_555_RGB,
                BufferedImage.TYPE_BYTE_GRAY, BufferedImage.TYPE_USHORT_GRAY, BufferedImage.TYPE_BYTE_BINARY,
                BufferedImage.TYPE_BYTE_INDEXED };
        Random random = new Random(565);
        for (int type : types) {
            BufferedImage image = new BufferedImage(37, 23, type);
            WritableRaster raster = image.getRaster();
            boolean premultiplied = image.isAlphaPremultiplied();
            int alphaBand = image.getColorModel().hasAlpha() ? raster.getNumBands() - 1 : -1;
            for (int y = 0; y < 23; y++) {
                for (int x = 0; x < 37; x++) {
                    int alpha = random.nextInt(256);
                    for (int band = 0; band < raster.getNumBands(); band++) {
                        int max = (1 << image.getSampleModel().getSampleSize(band)) - 1;
                        int sample = band == alphaBand ? alpha : random.nextInt(max + 1);
                        if (premultiplied && band != alphaBand) {
                            sample = sample * alpha / 255; // valid premultiplied data
                        }
                        raster.setSample(x, y, band, sample);
                    }
                }
            }
            int[] expected = legacyArgb(image);
            int[] actual = AwtImages.toArgb(image).argb();
            boolean opaque = !image.getColorModel().hasAlpha();
            for (int i = 0; i < expected.length; i++) {
                if (opaque) {
                    assertEquals(expected[i], actual[i], "type " + type + ", pixel " + i);
                } else {
                    final int index = i;
                    assertTrue(sameOnScreen(expected[i], actual[i]), () -> "type " + type + ", pixel " + index
                            + ": legacy " + Integer.toHexString(expected[index]) + ", boundary "
                            + Integer.toHexString(actual[index]));
                }
            }
        }
    }

    @Test
    void conversionOfASubimageReadsItsOwnArea() {
        BufferedImage gray = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < 10; y++) {
            for (int x = 0; x < 10; x++) {
                gray.getRaster().setSample(x, y, 0, x * 10 + y);
            }
        }
        BufferedImage sub = gray.getSubimage(3, 4, 5, 2);
        assertArrayEquals(legacyArgb(sub), AwtImages.toArgb(sub).argb());
    }

    @Test
    void indexedTransparencyKeepsAlpha() {
        byte[] reds = { (byte) 255, 0 };
        byte[] zeros = { 0, 0 };
        IndexColorModel model = new IndexColorModel(1, 2, reds, zeros, zeros, 1); // index 1 transparent
        BufferedImage image = new BufferedImage(2, 1, BufferedImage.TYPE_BYTE_BINARY, model);
        image.getRaster().setSample(1, 0, 0, 1);
        ArgbImage argb = AwtImages.toArgb(image);
        assertEquals(0xFFFF0000, argb.pixel(0, 0));
        assertEquals(0, argb.pixel(1, 0) >>> 24);
    }

    // ------------------------------------------------------------------
    // Transforms and filters
    // ------------------------------------------------------------------

    @Test
    void resizeIfLargerFitsTheLargerSide() {
        ArgbImage small = new ArgbImage(80, 40, new int[80 * 40]);
        assertSame(small, AwtImages.resizeIfLarger(small, 100));
        ArgbImage wide = new ArgbImage(400, 200, new int[400 * 200]);
        ArgbImage resized = AwtImages.resizeIfLarger(wide, 100);
        assertEquals(100, resized.width());
        assertEquals(50, resized.height());
    }

    /**
     * The gallery path (decode, then resize when larger than twice the thumb
     * size) gives the pixels the legacy gave by resizing the decoded
     * {@code BufferedImage} itself: color, gray and translucent sources.
     */
    @Test
    void resizeMatchesTheLegacyResizeOfTheDecodedImage() throws IOException {
        Random random = new Random(160);
        BufferedImage color = new BufferedImage(700, 500, BufferedImage.TYPE_INT_RGB);
        BufferedImage gray = new BufferedImage(700, 500, BufferedImage.TYPE_BYTE_GRAY);
        BufferedImage translucent = new BufferedImage(700, 500, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 500; y++) {
            for (int x = 0; x < 700; x++) {
                color.setRGB(x, y, ((x * 3 + random.nextInt(40)) & 0xFF) << 16 | (y * 5 & 0xFF) << 8 | random.nextInt(256));
                gray.getRaster().setSample(x, y, 0, (x + y + random.nextInt(30)) & 0xFF);
                translucent.setRGB(x, y, random.nextInt(256) << 24 | random.nextInt(0x1000000));
            }
        }
        List<byte[]> encoded = new ArrayList<>();
        encoded.add(encode(color, "jpg"));
        encoded.add(encode(gray, "jpg"));
        encoded.add(encode(translucent, "png"));
        for (byte[] data : encoded) {
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(data));
            int[] expected = legacyArgb(ImageUtil.resizeImage(decoded, 160, 160));
            ArgbImage actual = AwtImages.resizeIfLarger(AwtImages.decode(data), 160);
            assertEquals(160, actual.width());
            assertEquals(114, actual.height());
            for (int i = 0; i < expected.length; i++) {
                final int index = i;
                assertTrue(sameOnScreen(expected[i], actual.argb()[i]),
                        () -> "type " + decoded.getType() + ", pixel " + index + ": legacy "
                                + Integer.toHexString(expected[index]) + ", boundary "
                                + Integer.toHexString(actual.argb()[index]));
            }
        }
    }

    @Test
    void rotateTurnsClockwise() {
        // 3x2: top-left red, top-right green, bottom-left blue
        int[] pixels = { 0xFFFF0000, 0xFF000000, 0xFF00FF00, 0xFF0000FF, 0xFF000000, 0xFF000000 };
        ArgbImage image = new ArgbImage(3, 2, pixels);
        assertSame(image, AwtImages.rotate(image, 0));
        assertSame(image, AwtImages.rotate(image, 4));
        ArgbImage turned = AwtImages.rotate(image, 1);
        assertEquals(2, turned.width());
        assertEquals(3, turned.height());
        assertEquals(0xFFFF0000, turned.pixel(1, 0), "top-left goes to top-right");
        assertEquals(0xFF0000FF, turned.pixel(0, 0), "bottom-left goes to top-left");
        assertEquals(0xFF00FF00, turned.pixel(1, 2), "top-right goes to bottom-right");
        assertEquals(AwtImages.applyOrientation(image, 6), turned, "a clockwise turn is EXIF orientation 6");
        assertSame(image, AwtImages.applyOrientation(image, 1));
        assertSame(image, AwtImages.applyOrientation(image, -1));
    }

    @Test
    void blurAndGrayscaleKeepUniformImagesUniform() {
        int[] pixels = new int[30 * 20];
        java.util.Arrays.fill(pixels, 0xFF336699);
        ArgbImage image = new ArgbImage(30, 20, pixels);

        ArgbImage blurred = AwtImages.blur(image, 512, 0.02);
        assertEquals(30, blurred.width());
        assertEquals(20, blurred.height());
        for (int pixel : blurred.argb()) {
            assertEquals(0xFF336699, pixel);
        }
        ArgbImage smaller = AwtImages.blur(image, 15, 0.02);
        assertEquals(15, smaller.width());
        assertEquals(10, smaller.height());

        ArgbImage gray = AwtImages.grayscale(image);
        int first = gray.argb()[0];
        for (int pixel : gray.argb()) {
            assertEquals(first, pixel);
        }
        assertEquals((first >> 16) & 0xFF, first & 0xFF, "gray: red == blue");
        assertEquals((first >> 8) & 0xFF, first & 0xFF, "gray: green == blue");
        // the legacy 8-bit gray conversion of an opaque image (Java2D luminance)
        BufferedImage legacy = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        legacy.setRGB(0, 0, 0x336699);
        assertEquals(legacyArgb(ImageUtil.grayscale(legacy))[0], first);

        int[] translucent = { 0x80FF0000, 0x8000FF00 };
        ArgbImage grayTranslucent = AwtImages.grayscale(new ArgbImage(2, 1, translucent));
        assertEquals(0x80, grayTranslucent.pixel(0, 0) >>> 24, "alpha kept");
    }

    @Test
    void videoFramesAndBestFit() {
        // engine mosaic layout of "Frames=2x3": 2 rows, 3 columns of 10x8 frames, 2 px borders
        int columns = 3;
        int rows = 2;
        int frameWidth = 10;
        int frameHeight = 8;
        int width = columns * frameWidth + 2 + 2 * (columns + 1);
        int height = rows * frameHeight + 2 + 2 * (rows + 1);
        int[] pixels = new int[width * height];
        java.util.Arrays.fill(pixels, 0xFFDEDEDE);
        int[] colors = new int[rows * columns];
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                int color = 0xFF000000 | (row * 100 + col * 50 + 40) << 16 | (col * 70) << 8 | row * 120;
                colors[row * columns + col] = color;
                int x0 = col * (frameWidth + 2) + 3;
                int y0 = row * (frameHeight + 2) + 3;
                for (int y = y0; y < y0 + frameHeight; y++) {
                    for (int x = x0; x < x0 + frameWidth; x++) {
                        pixels[y * width + x] = color;
                    }
                }
            }
        }
        ArgbImage mosaic = new ArgbImage(width, height, pixels);

        List<ArgbImage> frames = AwtImages.videoFrames(mosaic, "Frames=2x3");
        assertEquals(6, frames.size());
        for (int i = 0; i < frames.size(); i++) {
            ArgbImage frame = frames.get(i);
            assertEquals(frameWidth, frame.width());
            assertEquals(frameHeight, frame.height());
            for (int pixel : frame.argb()) {
                assertEquals(colors[i], pixel, "frame " + i);
            }
        }
        assertTrue(AwtImages.videoFrames(mosaic, "no mosaic").isEmpty());
        assertTrue(AwtImages.videoFrames(mosaic, null).isEmpty());

        assertSame(mosaic, AwtImages.bestFramesFit(mosaic, "no mosaic", 300, 100));
        // a tall target rearranges the 2x3 grid
        ArgbImage tall = AwtImages.bestFramesFit(mosaic, "Frames=2x3", 40, 400);
        assertTrue(tall.height() > tall.width(), tall.toString());
    }

    @Test
    void brightnessFollowsTheLegacyFormula() {
        int[] pixels = { 0xFF64C800, 0x80102030 };
        ArgbImage image = new ArgbImage(2, 1, pixels);
        assertSame(image, AwtImages.brightness(image, 0));
        assertSame(image, AwtImages.brightness(image, 101));
        ArgbImage bright = AwtImages.brightness(image, 30);
        // scale 1 + 30 * 30 / 2000 = 1.45, offset 30 / 1.5 = 20, truncated and clamped
        assertEquals(0xFF000000 | 165 << 16 | 255 << 8 | 20, bright.pixel(0, 0));
        int translucent = bright.pixel(1, 0);
        assertEquals(0x80, translucent >>> 24, "alpha unchanged");
        assertEquals((int) (0x10 * 1.45f + 20), (translucent >> 16) & 0xFF);
    }

    @Test
    void brightnessOfARedrawnTypeRoundsTranslucentColorsAsTheLegacy() {
        // T132: the legacy brightness first draws custom, indexed and premultiplied
        // types into a TYPE_4BYTE_ABGR image; at alpha 1 the blend keeps no color
        int[] pixels = { 0xFF64C800, 0x013B3B3B, 0x80102030 };
        ArgbImage image = new ArgbImage(3, 1, pixels);
        BufferedImage legacy = new BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB);
        legacy.setRGB(0, 0, 3, 1, pixels, 0, 3);
        BufferedImage redrawn = ImageUtil.getImageFromType(legacy, BufferedImage.TYPE_4BYTE_ABGR);
        RescaleOp op = new RescaleOp(new float[] { 1.8f, 1.8f, 1.8f, 1 },
                new float[] { 40 / 1.5f, 40 / 1.5f, 40 / 1.5f, 0 }, null);
        BufferedImage expected = op.filter(redrawn, null);
        ArgbImage actual = AwtImages.brightness(image, 40, true);
        for (int x = 0; x < 3; x++) {
            assertEquals(expected.getRGB(x, 0), actual.pixel(x, 0), "pixel " + x);
        }
        // alpha 1, color 0x3B: the redraw drops it to 0, then the offset of 26
        assertEquals(0x011A1A1A, actual.pixel(1, 0));
        // without the redraw the color is scaled as it is
        assertEquals(0x01848484, AwtImages.brightness(image, 40, false).pixel(1, 0));
        // an opaque image is not changed by the redraw
        ArgbImage opaque = new ArgbImage(1, 1, new int[] { 0xFF64C800 });
        assertEquals(AwtImages.brightness(opaque, 40, false).pixel(0, 0),
                AwtImages.brightness(opaque, 40, true).pixel(0, 0));
    }

    @Test
    void jpegEncodingRoundTripsAndCompositesOverBlack() throws IOException {
        int[] pixels = new int[16 * 8];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = i % 16 < 8 ? 0xFFC81E1E : 0x80FFFFFF; // right half: 50% white
        }
        byte[] jpeg = AwtImages.toJpeg(new ArgbImage(16, 8, pixels));
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
        assertNotNull(decoded);
        assertEquals(16, decoded.getWidth());
        assertEquals(8, decoded.getHeight());
        assertClose(0xC81E1E, decoded.getRGB(2, 4), 12);
        assertClose(0x808080, decoded.getRGB(13, 4), 12);
    }

    private static void assertClose(int expectedRgb, int actual, int tolerance) {
        for (int shift = 0; shift <= 16; shift += 8) {
            int e = (expectedRgb >> shift) & 0xFF;
            int a = (actual >> shift) & 0xFF;
            assertTrue(Math.abs(e - a) <= tolerance, "expected ~" + Integer.toHexString(expectedRgb) + ", got "
                    + Integer.toHexString(actual));
        }
    }

    // ------------------------------------------------------------------
    // Fixture: JPEG with an EXIF thumbnail
    // ------------------------------------------------------------------

    /**
     * Inserts after the SOI of {@code main} an APP1 Exif segment (big-endian
     * TIFF) with the orientation in IFD0 and {@code thumbnail} as the JPEG
     * thumbnail of IFD1 (tags 0x0201/0x0202, offset from the TIFF header).
     */
    static byte[] jpegWithExif(byte[] main, byte[] thumbnail, int orientation) {
        int ifd0 = 8;
        int ifd1 = ifd0 + 2 + 12 + 4;
        int thumbOffset = ifd1 + 2 + 2 * 12 + 4;
        ByteBuffer tiff = ByteBuffer.allocate(thumbOffset + thumbnail.length); // big endian
        tiff.put((byte) 'M').put((byte) 'M').putShort((short) 0x2A).putInt(ifd0);
        tiff.putShort((short) 1);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        tiff.putInt(ifd1);
        tiff.putShort((short) 2);
        tiff.putShort((short) 0x0201).putShort((short) 4).putInt(1).putInt(thumbOffset);
        tiff.putShort((short) 0x0202).putShort((short) 4).putInt(1).putInt(thumbnail.length);
        tiff.putInt(0);
        tiff.put(thumbnail);

        byte[] preamble = { 'E', 'x', 'i', 'f', 0, 0 };
        int payload = preamble.length + tiff.capacity();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(0xD8);
        out.write(0xFF);
        out.write(0xE1);
        out.write((payload + 2) >> 8);
        out.write((payload + 2) & 0xFF);
        out.write(preamble, 0, preamble.length);
        out.write(tiff.array(), 0, tiff.capacity());
        out.write(main, 2, main.length - 2);
        return out.toByteArray();
    }
}
