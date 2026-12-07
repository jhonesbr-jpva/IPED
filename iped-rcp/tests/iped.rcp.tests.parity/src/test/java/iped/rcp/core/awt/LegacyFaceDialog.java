package iped.rcp.core.awt;

import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.tika.mime.MediaType;

import iped.data.IItem;
import iped.engine.preview.PreviewRepository;
import iped.engine.preview.PreviewRepositoryManager;
import iped.engine.search.SimilarFacesSearch;
import iped.io.SeekableInputStream;
import iped.rcp.core.filters.ReferenceFaces;
import iped.rcp.core.image.ArgbImage;
import iped.utils.ExternalImageConverter;
import iped.utils.ImageUtil;

/**
 * The legacy reading of the reference of the similar faces options dialog
 * (task T174, inventory SI-05), the oracle of the parity tests of
 * {@link ReferenceFaces}: the image and the face rectangles the legacy
 * {@code SimilarFacesOptionsDialog} shows. Its chain runs in the constructor
 * of a {@code JDialog}, which a headless test cannot build, so it is copied
 * here with the legacy APIs ({@code SimilarFacesOptionsDialog.java:141-196},
 * {@code getDimension} at {@code :390-418}); the rectangles come from the
 * legacy {@code toRectList} and {@code getZoom} themselves, called by
 * reflection. The pixels are compared as the boundary of the RCP converts them
 * ({@link AwtImages#toArgb}), hence the package.
 */
public final class LegacyFaceDialog {

    private static final String LEGACY_DIALOG = "iped.app.ui.SimilarFacesOptionsDialog";

    private LegacyFaceDialog() {
    }

    /**
     * What the legacy dialog shows.
     *
     * @param image
     *            the image of the reference, or null when nothing decodes it
     * @param rects
     *            the rectangles of the faces on the image
     */
    public record Shown(BufferedImage image, List<Rectangle2D> rects) {

        /** The pixels of the image as the boundary of the RCP converts them, or null. */
        public ArgbImage pixels() {
            return image == null ? null : AwtImages.toArgb(image);
        }
    }

    /** The legacy constructor of the dialog, up to the rectangles of the faces. */
    public static Shown read(IItem item) throws IOException, ReflectiveOperationException {
        try (ExternalImageConverter externalImageConverter = new ExternalImageConverter()) {
            BufferedImage img = null;
            MediaType mime = item.getMediaType();
            String mimeStr = (mime != null) ? mime.toString() : null;
            File view = item.getViewFile();
            if (view != null && view.exists()) {
                img = ImageUtil.getSubSampledImage(view, 1024, mimeStr);
            } else if (item.hasPreview()) {
                try {
                    PreviewRepository previewRepo = PreviewRepositoryManager.get(item.getPreviewBaseFolder());
                    AtomicReference<BufferedImage> reference = new AtomicReference<>();
                    previewRepo.consumePreview(item, inputStream -> {
                        reference.set(ImageUtil.getSubSampledImage(inputStream, 1024, mimeStr));
                    });
                    img = reference.get();
                } catch (SQLException | IOException e) {
                    // legacy: e.printStackTrace()
                }
            }
            if (img == null) {
                img = ImageUtil.getSubSampledImage(item, 1024, mimeStr);
                String str = item.getMetadata().get("image:tiff:Orientation");
                if (str != null) {
                    try {
                        int rot = Integer.parseInt(str);
                        if (rot > 1) {
                            img = ImageUtil.applyOrientation(img, rot);
                        }
                    } catch (Exception e) {
                    }
                }
            }
            if (img == null) {
                try (SeekableInputStream sis = item.getSeekableInputStream()) {
                    BufferedInputStream in = new BufferedInputStream(sis);
                    img = externalImageConverter.getImage(in, 1024, true, sis.size());
                } catch (Exception e) {
                }
            }
            List<Rectangle2D> rects = new ArrayList<>();
            if (img != null) {
                try {
                    Dimension d = getDimension(item, externalImageConverter);
                    if (d != null) {
                        Object locations = item.getExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS);
                        if (locations != null) {
                            double zoom = getZoom(d, img);
                            if (zoom != 0) {
                                rects = toRectList(locations, zoom, d.width, d.height);
                            }
                        }
                    }
                } catch (IOException e) {
                }
            }
            return new Shown(img, rects);
        }
    }

    /** Legacy {@code getDimension} ({@code SimilarFacesOptionsDialog.java:390-418}). */
    private static Dimension getDimension(IItem item, ExternalImageConverter externalImageConverter)
            throws IOException {
        Dimension d = null;
        File view = item.getViewFile();
        if (view != null && view.exists()) {
            d = ImageUtil.getImageFileDimension(view);
        } else if (item.hasPreview()) {
            try {
                PreviewRepository previewRepo = PreviewRepositoryManager.get(item.getPreviewBaseFolder());
                AtomicReference<Dimension> reference = new AtomicReference<>();
                previewRepo.consumePreview(item, inputStream -> {
                    reference.set(ImageUtil.getImageFileDimension(inputStream));
                });
                d = reference.get();
            } catch (SQLException | IOException e) {
                // legacy: e.printStackTrace()
            }
        }
        if (d == null) {
            try (InputStream is = item.getSeekableInputStream()) {
                d = ImageUtil.getImageFileDimension(is);
            }
        }
        if (d == null) {
            try (InputStream is = item.getSeekableInputStream()) {
                d = externalImageConverter.getDimension(is);
            }
        }
        return d;
    }

    /** The legacy {@code getZoom}, by reflection. */
    public static double getZoom(Dimension d, BufferedImage img) throws IOException, ReflectiveOperationException {
        Method method = legacyMethod("getZoom", Dimension.class, BufferedImage.class);
        try {
            return (Double) method.invoke(null, d, img);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw e;
        }
    }

    /**
     * The legacy {@code toRectList}, by reflection.
     *
     * @throws InvocationTargetException
     *             with the exception of the legacy code (a location it cannot
     *             read)
     */
    @SuppressWarnings("unchecked")
    public static List<Rectangle2D> toRectList(Object faceLocations, double zoom, int w, int h)
            throws ReflectiveOperationException {
        Method method = legacyMethod("toRectList", Object.class, double.class, int.class, int.class);
        return (List<Rectangle2D>) method.invoke(null, faceLocations, zoom, w, h);
    }

    private static Method legacyMethod(String name, Class<?>... parameters) throws ReflectiveOperationException {
        Method method = Class.forName(LEGACY_DIALOG).getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    /**
     * Compares what the RCP reads with what the legacy dialog shows: the image
     * (size and pixels) and each face rectangle, exactly.
     *
     * @return a summary for the test report
     * @throws AssertionError
     *             on the first difference
     */
    public static String compare(Shown legacy, ReferenceFaces rcp, String what) {
        ArgbImage legacyPixels = legacy.pixels();
        ArgbImage rcpPixels = rcp.image();
        if (legacyPixels == null || rcpPixels == null) {
            if (legacyPixels != rcpPixels) {
                throw new AssertionError(what + ": image " + (legacyPixels == null ? "absent" : "present")
                        + " in the legacy, " + (rcpPixels == null ? "absent" : "present") + " in the RCP");
            }
        } else {
            if (legacyPixels.width() != rcpPixels.width() || legacyPixels.height() != rcpPixels.height()) {
                throw new AssertionError(what + ": image of " + legacyPixels.width() + "x" + legacyPixels.height()
                        + " in the legacy, " + rcpPixels.width() + "x" + rcpPixels.height() + " in the RCP");
            }
            if (!Arrays.equals(legacyPixels.argb(), rcpPixels.argb())) {
                throw new AssertionError(what + ": the pixels of the image differ");
            }
        }
        List<ReferenceFaces.Face> faces = rcp.faces();
        if (legacy.rects().size() != faces.size()) {
            throw new AssertionError(what + ": " + legacy.rects().size() + " faces in the legacy, " + faces.size()
                    + " in the RCP");
        }
        for (int i = 0; i < faces.size(); i++) {
            Rectangle2D rect = legacy.rects().get(i);
            ReferenceFaces.Face face = faces.get(i);
            if (rect.getX() != face.x() || rect.getY() != face.y() || rect.getWidth() != face.width()
                    || rect.getHeight() != face.height()) {
                throw new AssertionError(what + ": face " + i + " is " + rect + " in the legacy, " + face
                        + " in the RCP");
            }
        }
        return (rcpPixels == null ? "no image" : "image " + rcpPixels.width() + "x" + rcpPixels.height()) + ", "
                + faces.size() + " faces";
    }
}
