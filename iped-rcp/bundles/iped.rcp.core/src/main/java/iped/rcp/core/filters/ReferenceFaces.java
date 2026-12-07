package iped.rcp.core.filters;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.preview.PreviewRepositoryManager;
import iped.engine.search.SimilarFacesSearch;
import iped.io.SeekableInputStream;
import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.core.image.ImageSize;

/**
 * The reference of a similar faces search as its options dialog shows it
 * (task T174, inventory SI-05): the image of the reference item and the
 * rectangles of its faces on that image, in the order of the faces of the
 * item, as the legacy {@code SimilarFacesOptionsDialog} reads them
 * ({@code SimilarFacesOptionsDialog.java:141-196,381-454}).
 *
 * <p>
 * The image, at most {@value #MAX_SIZE} pixels per side, is the first of the
 * legacy chain that decodes: the view file of the processing, else its
 * preview; else the item itself, turned by its TIFF orientation; else the
 * external converter (ImageMagick or GraphicsMagick, high density). The faces
 * are the {@code face_locations} of the item ({@code [top, right, bottom,
 * left]}, as texts from the index or as lists of numbers from the face
 * recognition), clamped to the dimensions of the encoded image — of the view
 * file or preview when there is one, else of the item — and scaled to the
 * decoded image. Without an image, without those dimensions or without
 * locations there is no face; locations that cannot be read give no face
 * either (the legacy dialog failed on them).
 *
 * <p>
 * Pixels go through the headless boundary {@link AwtImages} (T122): toolkit
 * free. {@link #of} reads the item and blocks: call it from a Job, never from
 * the UI thread.
 *
 * @param image
 *            the image of the reference, or null when nothing decodes it
 * @param faces
 *            the faces, on the pixels of {@code image}; empty without image
 */
public record ReferenceFaces(ArgbImage image, List<Face> faces) {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReferenceFaces.class);

    /** Larger side of the decoded image (legacy 1024). */
    public static final int MAX_SIZE = 1024;

    /** Metadata of the orientation applied to an image decoded from the item itself. */
    static final String ORIENTATION = "image:tiff:Orientation";

    /**
     * A face: its rectangle on the image of the reference, in pixels (legacy
     * {@code Rectangle2D} of {@code toRect}).
     */
    public record Face(double x, double y, double width, double height) {
    }

    public ReferenceFaces {
        faces = image == null ? List.of() : List.copyOf(faces);
    }

    /**
     * The image and the faces of {@code item}, read as the legacy options
     * dialog reads them. Blocks on I/O.
     */
    public static ReferenceFaces of(IItem item) {
        MediaType mediaType = item.getMediaType();
        String mime = mediaType != null ? mediaType.toString() : null;
        ArgbImage image = null;
        File view = existingView(item);
        if (view != null) {
            image = AwtImages.subsampled(view.toPath(), MAX_SIZE, mime);
        } else if (item.hasPreview()) {
            image = fromPreview(item, in -> AwtImages.subsampled(in, MAX_SIZE, mime));
        }
        if (image == null) {
            AwtImages.DecodedImage decoded = AwtImages.subsampledImage(item, MAX_SIZE, mime);
            image = decoded == null ? null : oriented(decoded.image(), item.getMetadata());
        }
        if (image == null) {
            image = external(item);
        }
        if (image == null) {
            LOGGER.debug("No image of the similar faces reference {}", item.getName());
            return new ReferenceFaces(null, List.of());
        }
        return new ReferenceFaces(image, faces(item, image));
    }

    /** The view file of the item, when it exists (legacy {@code view != null && view.exists()}). */
    private static File existingView(IItem item) {
        File view = item.getViewFile();
        return view != null && view.exists() ? view : null;
    }

    /**
     * What {@code reader} reads from the preview of the item, or null when the
     * repository fails (the legacy printed the failure and went on).
     */
    private static <T> T fromPreview(IItem item, Function<InputStream, T> reader) {
        AtomicReference<T> value = new AtomicReference<>();
        try {
            PreviewRepositoryManager.get(item.getPreviewBaseFolder()).consumePreview(item,
                    in -> value.set(reader.apply(in)));
        } catch (SQLException | IOException | RuntimeException e) {
            LOGGER.warn("Could not read the preview of the similar faces reference {}: {}", item.getName(),
                    e.toString());
        }
        return value.get();
    }

    /** The image turned by the TIFF orientation of the metadata, when it is above 1. */
    private static ArgbImage oriented(ArgbImage image, Metadata metadata) {
        String value = metadata == null ? null : metadata.get(ORIENTATION);
        if (image == null || value == null) {
            return image;
        }
        try {
            int orientation = Integer.parseInt(value);
            return orientation > 1 ? AwtImages.applyOrientation(image, orientation) : image;
        } catch (RuntimeException e) {
            // legacy: an orientation that cannot be applied leaves the image as decoded
            LOGGER.debug("Orientation {} of the similar faces reference not applied: {}", value, e.toString());
            return image;
        }
    }

    /** The image converted by the external converter, or null (legacy: any failure ignored). */
    private static ArgbImage external(IItem item) {
        try (SeekableInputStream in = item.getSeekableInputStream()) {
            return AwtImages.external(new BufferedInputStream(in), MAX_SIZE, true, in.size());
        } catch (Exception e) {
            LOGGER.debug("The external converter did not decode the similar faces reference {}: {}",
                    item.getName(), e.toString());
            return null;
        }
    }

    /** The faces of the item on {@code image}, empty when they cannot be placed. */
    private static List<Face> faces(IItem item, ArgbImage image) {
        Object locations = item.getExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS);
        if (locations == null) {
            return List.of();
        }
        ImageSize original;
        try {
            original = dimension(item);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("No dimensions of the similar faces reference {}: {}", item.getName(), e.toString());
            return List.of();
        }
        if (original == null) {
            return List.of();
        }
        double zoom = zoom(original, image.width(), image.height());
        if (zoom == 0) {
            return List.of();
        }
        try {
            return faces(locations, zoom, original.width(), original.height());
        } catch (RuntimeException e) {
            LOGGER.warn("The face locations of the similar faces reference {} cannot be read: {}", item.getName(),
                    e.toString());
            return List.of();
        }
    }

    /**
     * The dimensions of the encoded image (legacy {@code getDimension}): of the
     * view file, else of the preview, else of the item, by its ImageIO reader
     * and then by the external converter.
     */
    private static ImageSize dimension(IItem item) throws IOException {
        ImageSize size = null;
        File view = existingView(item);
        if (view != null) {
            size = AwtImages.dimension(view.toPath());
        } else if (item.hasPreview()) {
            size = fromPreview(item, AwtImages::dimension);
        }
        if (size == null) {
            try (InputStream in = item.getSeekableInputStream()) {
                size = AwtImages.dimension(in);
            }
        }
        if (size == null) {
            try (InputStream in = item.getSeekableInputStream()) {
                size = AwtImages.externalDimension(in);
            }
        }
        return size;
    }

    /**
     * The scale from the encoded image to the decoded one (legacy
     * {@code getZoom}): the ratio of their larger sides, 0 when either is 0.
     */
    static double zoom(ImageSize original, int width, int height) {
        int originalMax = Math.max(original.width(), original.height());
        int displayed = Math.max(width, height);
        if (originalMax != 0 && displayed != 0) {
            return displayed / (double) originalMax;
        }
        return 0;
    }

    /**
     * The faces of the locations (legacy {@code toRectList}): a list of
     * {@code "[top, right, bottom, left]"} texts or of lists of four numbers,
     * or one text; other values are skipped, as in the legacy.
     *
     * @param width
     *            width of the encoded image, which bounds the right sides
     * @param height
     *            height of the encoded image, which bounds the bottoms
     * @throws RuntimeException
     *             when a location cannot be read (the legacy dialog failed)
     */
    static List<Face> faces(Object locations, double zoom, int width, int height) {
        List<Face> faces = new ArrayList<>();
        if (locations instanceof List<?> list) {
            for (Object location : list) {
                if (location instanceof String text) {
                    faces.add(face(text, zoom, width, height));
                } else if (location instanceof List<?> values) {
                    faces.add(face(values, zoom, width, height));
                }
            }
        } else if (locations instanceof String text) {
            faces.add(face(text, zoom, width, height));
        }
        return faces;
    }

    private static Face face(String location, double zoom, int width, int height) {
        String[] values = location.substring(1, location.length() - 1).split(", ");
        return face(Integer.parseInt(values[0]), Integer.parseInt(values[1]), Integer.parseInt(values[2]),
                Integer.parseInt(values[3]), zoom, width, height);
    }

    private static Face face(List<?> location, double zoom, int width, int height) {
        return face(((Number) location.get(0)).intValue(), ((Number) location.get(1)).intValue(),
                ((Number) location.get(2)).intValue(), ((Number) location.get(3)).intValue(), zoom, width, height);
    }

    /** Legacy {@code toRect}: the sides clamped to the encoded image, then scaled. */
    private static Face face(int top, int right, int bottom, int left, double zoom, int width, int height) {
        double scaledTop = Math.max(0, top) * zoom;
        double scaledRight = Math.min(width, right) * zoom;
        double scaledBottom = Math.min(height, bottom) * zoom;
        double scaledLeft = Math.max(0, left) * zoom;
        return new Face(scaledLeft, scaledTop, scaledRight - scaledLeft, scaledBottom - scaledTop);
    }
}
