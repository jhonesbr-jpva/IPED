package iped.rcp.viewers.image;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemReader;
import iped.io.IStreamSource;
import iped.io.SeekableInputStream;
import iped.properties.ExtraProperties;
import iped.properties.MediaTypes;
import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.core.image.ImageSize;
import iped.utils.ImageUtil;

/**
 * Decoding chain of the legacy image viewer ({@code ImageViewer.loadFile},
 * task T132) without AWT: every step that handles pixels goes through the
 * headless boundary {@link AwtImages} (T122).
 *
 * <ol>
 * <li>dimensions of the encoded image (ImageIO reader, then the external
 * converter), the reference of the face locations;</li>
 * <li>a case item: subsampled read through its own image stream (the media
 * type picks the JBIG2 reader), and its face locations and age labels;</li>
 * <li>otherwise, or when that fails: subsampled read of the stream;</li>
 * <li>then the external converter (ImageMagick or GraphicsMagick, high
 * density);</li>
 * <li>then the thumbnail embedded in the EXIF data;</li>
 * <li>for any image: the EXIF orientation, and the JPEG comment of a video
 * frame mosaic ({@code Frames=<rows>x<columns>}).</li>
 * </ol>
 * Any failure ends the chain with what was decoded so far, as the legacy
 * {@code catch (Exception e)} did, so the panel never keeps the previous image
 * (inventory VW-19).
 *
 * <p>
 * Blocks on I/O and on the CPU: call it from a Job, never from the UI thread.
 */
public final class ImageDecoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImageDecoder.class);

    /** Largest side of the decoded image ({@code ImageViewer.maxDim}). */
    public static final int MAX_DIM = 2400;

    /** Prefix of the JPEG comment of a video frame mosaic. */
    static final String FRAMES_COMMENT_PREFIX = "Frames="; //$NON-NLS-1$

    /**
     * What one decoding produced.
     *
     * @param image          the decoded and oriented image, or null when nothing
     *                       decodes it
     * @param original       dimensions of the encoded image, or null when
     *                       unknown (face locations are then not drawn)
     * @param faceLocations  face locations of the item, already prefixed with
     *                       {@link FaceOverlay#HIGHLIGHT_LOCATION}, never null
     * @param faceAgeLabels  age label of each face, never null
     * @param videoComment   the {@code Frames=} JPEG comment of a video frame
     *                       mosaic, or null
     * @param alphaChannel   whether the image the legacy viewer decoded had an
     *                       alpha channel, which picks the conversion of its
     *                       gray filter ({@link AwtImages.DecodedImage})
     * @param brightnessRedraw whether the legacy brightness filter would first
     *                       draw that image into a {@code TYPE_4BYTE_ABGR} one
     *                       ({@link AwtImages.DecodedImage})
     */
    public record Decoded(ArgbImage image, ImageSize original, List<String> faceLocations, List<String> faceAgeLabels,
            String videoComment, boolean alphaChannel, boolean brightnessRedraw) {

        public static final Decoded NOTHING = new Decoded(null, null, List.of(), List.of(), null, false, false);
    }

    private ImageDecoder() {
    }

    /** Decodes {@code content}; never throws: a failure yields what was decoded before it. */
    public static Decoded decode(IStreamSource content) {
        if (content == null) {
            return Decoded.NOTHING;
        }
        ImageSize original = null;
        AwtImages.DecodedImage image = null;
        List<String> faces = List.of();
        List<String> ages = List.of();
        String comment = null;
        try {
            original = loadDimension(content);
            if (content instanceof IItemReader item) {
                // the media type picks the reader of embedded JBIG2 images
                image = AwtImages.subsampledImage(item, MAX_DIM, MediaTypes.getMimeTypeString(item));
                faces = faceLocations(item);
                ages = faceAgeLabels(item);
            }
            if (image == null) {
                try (InputStream in = new BufferedInputStream(content.getSeekableInputStream())) {
                    image = AwtImages.subsampledImage(in, MAX_DIM, null);
                }
            }
            if (image == null) {
                try (SeekableInputStream sis = content.getSeekableInputStream();
                        InputStream in = new BufferedInputStream(sis)) {
                    image = AwtImages.externalImage(in, MAX_DIM, true, sis.size());
                }
            }
            if (image == null) {
                try (InputStream in = new BufferedInputStream(content.getSeekableInputStream())) {
                    image = AwtImages.exifThumbImage(in);
                }
            }
            if (image != null) {
                int orientation;
                try (InputStream in = new BufferedInputStream(content.getSeekableInputStream())) {
                    orientation = AwtImages.orientation(in);
                }
                if (orientation > 0) {
                    // ImageUtil.applyOrientation keeps the image type, and so its traits
                    image = new AwtImages.DecodedImage(AwtImages.applyOrientation(image.image(), orientation),
                            image.alphaChannel(), image.brightnessRedraw());
                }
                try (InputStream in = content.getSeekableInputStream()) {
                    comment = ImageUtil.readJpegMetaDataComment(in);
                }
                if (comment == null || !comment.startsWith(FRAMES_COMMENT_PREFIX)) {
                    comment = null;
                }
            }
        } catch (IOException | RuntimeException e) {
            // the legacy viewer printed the error and showed what it had
            LOGGER.warn("Could not decode the image: {}", e.toString());
            LOGGER.debug("Image decoding failure", e);
        }
        return image == null ? new Decoded(null, original, faces, ages, comment, false, false)
                : new Decoded(image.image(), original, faces, ages, comment, image.alphaChannel(),
                        image.brightnessRedraw());
    }

    /**
     * Dimensions of the encoded image ({@code ImageViewer.loadDimension}): the
     * ImageIO reader, then the external converter.
     */
    static ImageSize loadDimension(IStreamSource content) throws IOException {
        ImageSize size;
        try (InputStream in = content.getSeekableInputStream()) {
            size = AwtImages.dimension(in);
        }
        if (size == null) {
            try (InputStream in = content.getSeekableInputStream()) {
                size = AwtImages.externalDimension(in);
            }
        }
        return size;
    }

    /**
     * The face locations of an item ({@code ImageViewer.loadFacesAttributes}),
     * each prefixed with {@link FaceOverlay#HIGHLIGHT_LOCATION}.
     */
    static List<String> faceLocations(IItemReader item) {
        Object value = item.getExtraAttribute(ExtraProperties.FACE_LOCATIONS);
        if (value instanceof List<?> list) {
            return list.stream().map(location -> FaceOverlay.HIGHLIGHT_LOCATION + location).toList();
        }
        if (value instanceof String location) {
            return Collections.singletonList(FaceOverlay.HIGHLIGHT_LOCATION + location);
        }
        return List.of();
    }

    /** The age label of each face of an item ({@code ImageViewer.loadFacesAttributes}). */
    static List<String> faceAgeLabels(IItemReader item) {
        Object value = item.getExtraAttribute(ExtraProperties.FACE_AGE_LABELS);
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        if (value instanceof String label) {
            return Collections.singletonList(label);
        }
        return List.of();
    }
}
