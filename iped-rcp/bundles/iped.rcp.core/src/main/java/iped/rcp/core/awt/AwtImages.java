package iped.rcp.core.awt;

import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.awt.image.RescaleOp;
import java.awt.image.WritableRaster;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemReader;
import iped.engine.task.similarity.ImageSimilarity;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.core.image.ImageSize;
import iped.utils.ExternalImageConverter;
import iped.utils.ImageUtil;
import iped.viewers.util.ImageMetadataUtil;

/**
 * Headless image boundary of the RCP (task T122, spec FR-031, research R4 and
 * R17): thin facades over the headless image APIs of the engine that hand the
 * pixels out as {@link ArgbImage}, never as {@code BufferedImage}.
 *
 * <p>
 * The package {@code iped.rcp.core.awt} is the only one of the RCP allowed to
 * name {@code java.awt.*}, {@code javax.imageio.*},
 * {@code javax.swing.KeyStroke} and {@code iped.viewers.util.ImageMetadataUtil},
 * and to call the methods of {@code iped.utils.ImageUtil} and
 * {@code iped.utils.ExternalImageConverter} that take or return a
 * {@code BufferedImage}: the toolkit guard of T121 accepts these references
 * only from here, as {@code boundary} entries of its allowlist. Nothing here
 * needs a display: the JVM of the UI may run with
 * {@code -Djava.awt.headless=true} (T145).
 *
 * <p>
 * Pixels cross as {@link BufferedImage#getRGB(int, int, int, int, int[], int, int)},
 * without {@code Graphics2D}, except for the gray and 16-bit RGB image types,
 * whose color model would convert them differently from the Java2D blit loops
 * that painted them in the legacy UI ({@code getRGB} maps the linear gray of
 * {@code TYPE_BYTE_GRAY} to sRGB and brightens it, the loops copy the gray
 * value): those are read from the raster as the loops read them, so a
 * thumbnail keeps the pixels of the legacy {@code Graphics2D} conversion.
 *
 * <p>
 * Decoding and filtering block on I/O or on the CPU: call these methods from
 * Jobs or worker threads, never from the UI thread. They are thread-safe.
 */
public final class AwtImages {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwtImages.class);

    /**
     * The external reference image of a similar images search is read
     * subsampled to this many times the similarity size
     * ({@code SimilarImagesFilterActions.sampleFactor}).
     */
    private static final int SIMILARITY_SAMPLE_FACTOR = 3;

    /** Converter of the images ImageIO cannot decode, created on first use. */
    private static ExternalImageConverter externalConverter;

    /**
     * A decoded image and the traits of the type of the decoded
     * {@code BufferedImage} that its pixels do not keep, by which the filters
     * of the legacy image viewer pick their conversions.
     *
     * @param image
     *            the pixels
     * @param alphaChannel
     *            whether the color model of the decoded image has alpha, also
     *            when every pixel is opaque (an RGBA PNG, a GIF with a
     *            transparent color): the gray filter picks its conversion by it
     *            ({@code ImageUtil.grayscale}; see
     *            {@link #grayscale(ArgbImage, boolean)})
     * @param brightnessRedraw
     *            whether the type is one the brightness filter first draws into
     *            a {@code TYPE_4BYTE_ABGR} image (custom, indexed and
     *            premultiplied types, {@code ImageViewPanel.adjustBrightness}),
     *            which rounds the colors of the translucent pixels; see
     *            {@link #brightness(ArgbImage, float, boolean)}
     */
    public record DecodedImage(ArgbImage image, boolean alphaChannel, boolean brightnessRedraw) {
    }

    /**
     * The reference of a similar images search computed from an image file
     * outside the case (task T107, inventory SI-01).
     *
     * @param thumbnail
     *            the JPEG of the reference as the legacy UI keeps it in the
     *            reference item ({@code Item.setThumb}), or null when the JPEG
     *            writer failed
     * @param features
     *            the image similarity features of the reference
     *            ({@code ImageSimilarity.extractFeatures}), searched by the
     *            engine as those of an item of the case
     */
    public record SimilarImageReference(byte[] thumbnail, byte[] features) {
    }

    private AwtImages() {
    }

    // ------------------------------------------------------------------
    // Decoding
    // ------------------------------------------------------------------

    /**
     * Decodes an encoded image with ImageIO and the reader plugins of the
     * engine (TwelveMonkeys WebP, PSD, BMP and TIFF, JBIG2, the patched PNG
     * reader), as the legacy gallery decodes the thumbnails of the index.
     *
     * @return the image, or null when no reader decodes the data
     * @throws IOException
     *             when a reader fails on the data
     */
    public static ArgbImage decode(byte[] data) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(data));
        return image == null ? null : toArgb(image);
    }

    /**
     * Decodes an image subsampled while reading, so that its larger side gets
     * close to {@code targetSize} ({@code ImageUtil.getSubSampledImage}: the
     * widest image of a multi-image icon, the JBIG2 reader by media type).
     *
     * @param mimeType
     *            media type of the item, or null
     * @return the image, or null when no reader decodes the stream (decoding
     *         errors also yield null, as in the engine)
     */
    public static ArgbImage subsampled(InputStream in, int targetSize, String mimeType) {
        return pixels(subsampledImage(in, targetSize, mimeType));
    }

    /**
     * {@link #subsampled(InputStream, int, String)} with the alpha channel trait
     * of the decoded image, for the image viewer.
     *
     * @return the image, or null when no reader decodes the stream
     */
    public static DecodedImage subsampledImage(InputStream in, int targetSize, String mimeType) {
        return decoded(ImageUtil.getSubSampledImage(in, targetSize, mimeType));
    }

    /**
     * Decodes the image of a case item subsampled while reading, through the
     * item's own {@code ImageInputStream}, as the legacy image viewer reads
     * items ({@code ImageUtil.getSubSampledImage(item, size, mimeType)}; the
     * media type selects the JBIG2 reader of embedded images).
     *
     * @param mimeType
     *            media type of the item, or null
     * @return the image and its alpha channel trait, or null when no reader
     *         decodes the item (decoding errors also yield null, as in the
     *         engine)
     */
    public static DecodedImage subsampledImage(IItemReader item, int targetSize, String mimeType) {
        return decoded(ImageUtil.getSubSampledImage(item, targetSize, mimeType));
    }

    /**
     * {@link #subsampled(InputStream, int, String)} of an image file, read
     * through a file image stream ({@code ImageUtil.getSubSampledImage(File,
     * int, String)}), as the legacy similar faces options dialog reads the
     * view file of the reference item (task T174).
     *
     * @param mimeType
     *            media type of the item, or null
     * @return the image, or null when no reader decodes the file (decoding
     *         errors also yield null, as in the engine)
     */
    public static ArgbImage subsampled(Path file, int targetSize, String mimeType) {
        return pixels(decoded(ImageUtil.getSubSampledImage(file.toFile(), targetSize, mimeType)));
    }

    /**
     * The dimensions of an encoded image as its ImageIO reader reports them,
     * without decoding the pixels ({@code ImageUtil.getImageFileDimension}).
     *
     * @return the dimensions, or null when no reader recognizes the data
     */
    public static ImageSize dimension(InputStream in) {
        Dimension dimension = ImageUtil.getImageFileDimension(in);
        return dimension == null ? null : new ImageSize(dimension.width, dimension.height);
    }

    /**
     * {@link #dimension(InputStream)} of an image file, read through a file
     * image stream, as the legacy similar faces options dialog measures the
     * view file of the reference item (task T174).
     *
     * @return the dimensions, or null when no reader recognizes the file
     */
    public static ImageSize dimension(Path file) {
        Dimension dimension = ImageUtil.getImageFileDimension(file.toFile());
        return dimension == null ? null : new ImageSize(dimension.width, dimension.height);
    }

    /**
     * The dimensions of an image ImageIO cannot read, as ImageMagick (or
     * GraphicsMagick) reports them ({@code ExternalImageConverter.getDimension}).
     *
     * @return the dimensions, or null when the converter is disabled or fails
     */
    public static ImageSize externalDimension(InputStream in) {
        Dimension dimension = externalConverter().getDimension(in);
        return dimension == null ? null : new ImageSize(dimension.width, dimension.height);
    }

    /**
     * Converts an image ImageIO cannot decode through ImageMagick (or
     * GraphicsMagick) at the low density of the gallery thumbnails, as the
     * legacy gallery does.
     *
     * @param imageSize
     *            size of the encoded image in bytes, for the timeout, or null
     * @return the image, or null when the converter is disabled, fails or
     *         times out
     * @see #external(InputStream, int, boolean, Long)
     */
    public static ArgbImage external(InputStream in, int maxDimension, Long imageSize) {
        return external(in, maxDimension, false, imageSize);
    }

    /**
     * Converts an image ImageIO cannot decode through ImageMagick (or
     * GraphicsMagick) into at most {@code maxDimension} pixels per side;
     * {@code highRes} selects the high density and doubles the timeout, as the
     * legacy image viewer asks. The converter is shared and created on first
     * use, after the {@code extImgConv.*} system properties the lifecycle sets
     * at boot.
     *
     * @return the image, or null when the converter is disabled, fails or
     *         times out
     */
    public static ArgbImage external(InputStream in, int maxDimension, boolean highRes, Long imageSize) {
        return pixels(externalImage(in, maxDimension, highRes, imageSize));
    }

    /**
     * {@link #external(InputStream, int, boolean, Long)} with the alpha channel
     * trait of the converted image (the PNG the converter writes), for the
     * image viewer.
     *
     * @return the image, or null when the converter is disabled, fails or
     *         times out
     */
    public static DecodedImage externalImage(InputStream in, int maxDimension, boolean highRes, Long imageSize) {
        return decoded(externalConverter().getImage(in, maxDimension, highRes, imageSize));
    }

    /**
     * The thumbnail embedded in the EXIF data of a JPEG
     * ({@code ImageMetadataUtil.getThumb}), cropped to the aspect of the main
     * image.
     *
     * @return the thumbnail, or null when there is none, when its orientation
     *         disagrees with the image or when the data is unreadable
     */
    public static ArgbImage exifThumb(InputStream in) {
        return pixels(exifThumbImage(in));
    }

    /**
     * {@link #exifThumb(InputStream)} with the alpha channel trait of the
     * thumbnail, for the image viewer.
     *
     * @return the thumbnail, or null as {@link #exifThumb(InputStream)}
     */
    public static DecodedImage exifThumbImage(InputStream in) {
        return decoded(ImageMetadataUtil.getThumb(in));
    }

    /**
     * The EXIF orientation of an image ({@code ImageMetadataUtil.getOrientation}),
     * for {@link #applyOrientation(ArgbImage, int)}.
     *
     * @return the orientation tag (1 to 8), or -1 when absent or unreadable
     */
    public static int orientation(InputStream in) {
        return ImageMetadataUtil.getOrientation(in);
    }

    // ------------------------------------------------------------------
    // Transforms and filters
    // ------------------------------------------------------------------

    /**
     * Fits an image into {@code maxSize} x {@code maxSize}, keeping its aspect
     * ({@code ImageUtil.resizeImage}, bilinear), when a side is larger;
     * otherwise returns it unchanged.
     */
    public static ArgbImage resizeIfLarger(ArgbImage image, int maxSize) {
        if (image.width() <= maxSize && image.height() <= maxSize) {
            return image;
        }
        return toArgb(ImageUtil.resizeImage(toBufferedImage(image), maxSize, maxSize));
    }

    /**
     * Blur filter of the legacy gallery and image viewer ({@code ImageUtil.blur}):
     * box blur of a copy scaled into at most {@code maxSize} pixels per side.
     *
     * @param intensity
     *            blur window relative to the image dimensions, typically 0.01 to
     *            0.05
     */
    public static ArgbImage blur(ArgbImage image, int maxSize, double intensity) {
        return toArgb(ImageUtil.blur(toBufferedImage(image), maxSize, intensity));
    }

    /**
     * Gray filter of the legacy gallery and image viewer
     * ({@code ImageUtil.grayscale}) for an image without the alpha channel
     * trait: an opaque image goes through the 8-bit gray conversion the legacy
     * applies to the decoded images that have no alpha; a translucent one
     * through the color conversion that keeps its alpha.
     *
     * @see #grayscale(ArgbImage, boolean)
     */
    public static ArgbImage grayscale(ArgbImage image) {
        return grayscale(image, false);
    }

    /**
     * Gray filter of the legacy image viewer ({@code ImageUtil.grayscale}) for
     * an image whose legacy type had an alpha channel or not: with one, the
     * conversion into the gray color space that keeps the alpha, also when
     * every pixel is opaque; without, the 8-bit gray conversion of the Java2D
     * loops. A translucent image always takes the first.
     *
     * @param alphaChannel
     *            whether the image the legacy viewer would gray has an alpha
     *            channel (see {@link DecodedImage})
     */
    public static ArgbImage grayscale(ArgbImage image, boolean alphaChannel) {
        boolean alpha = alphaChannel || !image.isOpaque();
        BufferedImage source = toBufferedImage(image, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        return toArgb(ImageUtil.grayscale(source));
    }

    /**
     * Rotates an image by quarter turns clockwise, as the rotate buttons of the
     * legacy image viewer ({@code ImageUtil.rotate}).
     *
     * @param quarterTurns
     *            0 to 3; any other value returns the image unchanged
     */
    public static ArgbImage rotate(ArgbImage image, int quarterTurns) {
        BufferedImage source = toBufferedImage(image);
        BufferedImage rotated = ImageUtil.rotate(source, quarterTurns);
        return rotated == source ? image : toArgb(rotated);
    }

    /**
     * Applies an EXIF orientation ({@code ImageUtil.applyOrientation}): flips
     * and rotations of the tags 2 to 8; any other value returns the image
     * unchanged.
     *
     * @see #orientation(InputStream)
     */
    public static ArgbImage applyOrientation(ArgbImage image, int orientation) {
        BufferedImage source = toBufferedImage(image);
        BufferedImage oriented = ImageUtil.applyOrientation(source, orientation);
        return oriented == source ? image : toArgb(oriented);
    }

    /**
     * The frames of a video thumbnail mosaic ({@code ImageUtil.getFrames}),
     * row by row.
     *
     * @param comment
     *            the JPEG comment of the mosaic ({@code Frames=<rows>x<columns>},
     *            read with {@code ImageUtil.readJpegMetaDataComment})
     * @return the frames, or an empty list when the comment does not describe a
     *         mosaic or the frames would be too small
     */
    public static List<ArgbImage> videoFrames(ArgbImage mosaic, String comment) {
        List<BufferedImage> frames = ImageUtil.getFrames(toBufferedImage(mosaic), comment);
        if (frames == null) {
            return List.of();
        }
        List<ArgbImage> result = new ArrayList<>(frames.size());
        for (BufferedImage frame : frames) {
            result.add(toArgb(frame));
        }
        return result;
    }

    /**
     * Rearranges the frames of a video thumbnail mosaic into the grid that best
     * fills {@code targetWidth} x {@code targetHeight}, as the legacy image
     * viewer does on resize ({@code ImageUtil.getBestFramesFit}).
     *
     * @return the rearranged mosaic, or {@code mosaic} itself when the comment
     *         does not describe a mosaic or its grid is already the best one
     */
    public static ArgbImage bestFramesFit(ArgbImage mosaic, String comment, int targetWidth, int targetHeight) {
        BufferedImage source = toBufferedImage(mosaic);
        BufferedImage fit = ImageUtil.getBestFramesFit(source, comment, targetWidth, targetHeight);
        return fit == source ? mosaic : toArgb(fit);
    }

    /**
     * Brightness filter of the legacy image viewer
     * ({@code ImageViewPanel.adjustBrightness}): for {@code 0 < factor <= 100},
     * the color channels are scaled by {@code 1 + factor * factor / 2000} and
     * offset by {@code factor / 1.5} with a {@code RescaleOp}, alpha unchanged;
     * any other factor returns the image unchanged.
     *
     * @see #brightness(ArgbImage, float, boolean)
     */
    public static ArgbImage brightness(ArgbImage image, float factor) {
        return brightness(image, factor, false);
    }

    /**
     * {@link #brightness(ArgbImage, float)} of an image whose legacy type the
     * filter first draws into a {@code TYPE_4BYTE_ABGR} image, or not: that
     * blend rounds the colors of the translucent pixels (a pixel of alpha 1
     * keeps no color), and the filter then scales the rounded colors.
     *
     * @param redraw
     *            whether the image the legacy viewer would brighten has a
     *            custom, indexed or premultiplied type (see
     *            {@link DecodedImage})
     */
    public static ArgbImage brightness(ArgbImage image, float factor, boolean redraw) {
        if (!(factor > 0 && factor <= 100)) {
            return image;
        }
        float scale = 1 + factor * factor / 2000f;
        float offset = factor / 1.5f;
        BufferedImage source = toBufferedImage(image);
        if (redraw && !image.isOpaque()) {
            // the blend changes only translucent pixels: an opaque image is drawn as it is
            source = ImageUtil.getImageFromType(source, BufferedImage.TYPE_4BYTE_ABGR);
        }
        RescaleOp op = new RescaleOp(new float[] { scale, scale, scale, 1 }, new float[] { offset, offset, offset, 0 },
                null);
        return toArgb(op.filter(source, null));
    }

    // ------------------------------------------------------------------
    // Similarity
    // ------------------------------------------------------------------

    /**
     * The similar images reference of an image file outside the case, as the
     * "External image..." search of the legacy UI computes it
     * ({@code SimilarImagesFilterActions.searchSimilarImages(true)}, task
     * T107): the file decoded by ImageIO subsampled to three times the
     * similarity size ({@code ImageSimilarity.maxDim}), or else converted by
     * ImageMagick into that size, drawn into a {@code TYPE_INT_RGB} image of at
     * most {@code maxDim} pixels per side, then encoded as JPEG for the
     * thumbnail and reduced to its similarity features. Every step runs on the
     * decoded {@code BufferedImage}, as in the legacy UI, so the features are
     * the legacy ones bit for bit.
     *
     * @return the reference, or null when neither ImageIO nor the external
     *         converter decodes the file (the legacy "Unable to open the
     *         selected image")
     */
    public static SimilarImageReference similarImageReference(Path file) {
        BufferedImage image = null;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            image = ImageUtil.getSubSampledImage(in, ImageSimilarity.maxDim * SIMILARITY_SAMPLE_FACTOR);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("ImageIO could not read the external similar image {}: {}", file, e.toString());
        }
        if (image == null) {
            try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
                image = externalConverter().getImage(in, ImageSimilarity.maxDim, false, Files.size(file));
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("The external converter could not read the external similar image {}: {}", file,
                        e.toString());
            }
        }
        if (image == null) {
            return null;
        }
        BufferedImage reference = ImageUtil.resizeImage(image, ImageSimilarity.maxDim, ImageSimilarity.maxDim,
                BufferedImage.TYPE_INT_RGB);
        byte[] thumbnail = null;
        try {
            // an opaque TYPE_INT_RGB image: the same pixels and JPEG as ImageIO.write of the legacy
            thumbnail = toJpeg(toArgb(reference));
        } catch (IOException e) {
            LOGGER.warn("Could not encode the thumbnail of the external similar image {}: {}", file, e.toString());
        }
        return new SimilarImageReference(thumbnail, new ImageSimilarity().extractFeatures(reference));
    }

    // ------------------------------------------------------------------
    // Encoding
    // ------------------------------------------------------------------

    /**
     * Encodes an image as JPEG with the default quality of ImageIO, as the
     * legacy external similar-image search encodes the thumbnail of its
     * reference image ({@code SimilarImagesFilterActions}). Translucent pixels
     * are composited over black, as drawing into the {@code TYPE_INT_RGB} image
     * that the legacy encodes does.
     *
     * @throws IOException
     *             when no JPEG writer is available or the writer fails
     */
    public static byte[] toJpeg(ArgbImage image) throws IOException {
        int[] argb = image.argb();
        int[] rgb = new int[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int pixel = argb[i];
            int alpha = pixel >>> 24;
            if (alpha == 0xFF) {
                rgb[i] = pixel & 0xFFFFFF;
            } else {
                rgb[i] = overBlack(alpha, (pixel >> 16) & 0xFF) << 16 | overBlack(alpha, (pixel >> 8) & 0xFF) << 8
                        | overBlack(alpha, pixel & 0xFF);
            }
        }
        BufferedImage opaque = new BufferedImage(image.width(), image.height(), BufferedImage.TYPE_INT_RGB);
        opaque.setRGB(0, 0, image.width(), image.height(), rgb, 0, image.width());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(opaque, "jpg", out)) {
            throw new IOException("No ImageIO writer for JPEG");
        }
        return out.toByteArray();
    }

    /** One color channel composited over black: {@code round(alpha * value / 255)}. */
    private static int overBlack(int alpha, int value) {
        return (alpha * value + 127) / 255;
    }

    // ------------------------------------------------------------------
    // Conversions
    // ------------------------------------------------------------------

    /** The pixels and the type traits of a decoded image, or null. */
    private static DecodedImage decoded(BufferedImage image) {
        return image == null ? null
                : new DecodedImage(toArgb(image), image.getColorModel().hasAlpha(),
                        isRedrawnByBrightness(image.getType()));
    }

    /**
     * The image types the legacy brightness filter draws into a
     * {@code TYPE_4BYTE_ABGR} image before scaling them
     * ({@code ImageViewPanel.adjustBrightness}).
     */
    private static boolean isRedrawnByBrightness(int type) {
        return type == BufferedImage.TYPE_BYTE_INDEXED || type == BufferedImage.TYPE_CUSTOM
                || type == BufferedImage.TYPE_INT_ARGB_PRE || type == BufferedImage.TYPE_4BYTE_ABGR_PRE;
    }

    private static ArgbImage pixels(DecodedImage decoded) {
        return decoded == null ? null : decoded.image();
    }

    /**
     * The pixels of a {@code BufferedImage}: {@code getRGB}, except the gray and
     * 16-bit RGB types, read from the raster as the Java2D blit loops read them
     * (see the class comment).
     */
    static ArgbImage toArgb(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] argb = switch (image.getType()) {
            case BufferedImage.TYPE_BYTE_GRAY -> grayPixels(image, 0);
            case BufferedImage.TYPE_USHORT_GRAY -> grayPixels(image, 8);
            case BufferedImage.TYPE_USHORT_565_RGB -> packedRgbPixels(image, true);
            case BufferedImage.TYPE_USHORT_555_RGB -> packedRgbPixels(image, false);
            default -> image.getRGB(0, 0, width, height, null, 0, width);
        };
        return new ArgbImage(width, height, argb);
    }

    /** An opaque gray pixel per sample, as the Java2D ByteGray and UshortGray loops load it. */
    private static int[] grayPixels(BufferedImage image, int shift) {
        WritableRaster raster = image.getRaster();
        int[] pixels = raster.getSamples(0, 0, image.getWidth(), image.getHeight(), 0, (int[]) null);
        for (int i = 0; i < pixels.length; i++) {
            int gray = (pixels[i] >>> shift) & 0xFF;
            pixels[i] = 0xFF000000 | gray << 16 | gray << 8 | gray;
        }
        return pixels;
    }

    /**
     * Opaque pixels of a 5-6-5 or 5-5-5 image, each channel widened by bit
     * replication, as the Java2D Ushort565Rgb and Ushort555Rgb loops load them.
     */
    private static int[] packedRgbPixels(BufferedImage image, boolean sixBitGreen) {
        WritableRaster raster = image.getRaster();
        int width = image.getWidth();
        int height = image.getHeight();
        int[] red = raster.getSamples(0, 0, width, height, 0, (int[]) null);
        int[] green = raster.getSamples(0, 0, width, height, 1, (int[]) null);
        int[] blue = raster.getSamples(0, 0, width, height, 2, (int[]) null);
        for (int i = 0; i < red.length; i++) {
            int g = sixBitGreen ? (green[i] << 2) | (green[i] >> 4) : widen5(green[i]);
            red[i] = 0xFF000000 | widen5(red[i]) << 16 | g << 8 | widen5(blue[i]);
        }
        return red;
    }

    private static int widen5(int value) {
        return (value << 3) | (value >> 2);
    }

    /** A {@code TYPE_INT_ARGB} copy of the pixels, input of the engine image APIs. */
    static BufferedImage toBufferedImage(ArgbImage image) {
        return toBufferedImage(image, BufferedImage.TYPE_INT_ARGB);
    }

    private static BufferedImage toBufferedImage(ArgbImage image, int type) {
        BufferedImage buffered = new BufferedImage(image.width(), image.height(), type);
        buffered.setRGB(0, 0, image.width(), image.height(), image.argb(), 0, image.width());
        return buffered;
    }

    private static synchronized ExternalImageConverter externalConverter() {
        // lazily: the converter freezes its command line from the extImgConv.*
        // system properties when it is constructed
        if (externalConverter == null) {
            externalConverter = new ExternalImageConverter();
        }
        return externalConverter;
    }
}
