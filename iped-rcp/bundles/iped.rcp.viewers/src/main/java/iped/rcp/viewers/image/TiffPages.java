package iped.rcp.viewers.image;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemReader;
import iped.io.IStreamSource;
import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.awt.AwtPagedImage;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.core.image.ImageSize;

/**
 * Page reads of the SWT TIFF viewer (task T132, inventory VW-27), without
 * widgets nor Jobs, so that the pixel harness compares them with the legacy
 * {@code TiffViewer} in a plain JVM: the document is opened for each read
 * ({@link AwtPagedImage} reads the item content in place), the page is
 * subsampled to about 1000 pixels and the EXIF orientation of the file
 * applies to it ({@code TiffViewer.openContent} and {@code displayPage}).
 * Blocks on I/O: call it from a Job.
 */
public final class TiffPages {

    private static final Logger LOGGER = LoggerFactory.getLogger(TiffPages.class);

    /**
     * One page read.
     *
     * @param page  the decoded page ({@link ImageDecoder.Decoded#NOTHING} when
     *              it does not decode)
     * @param pages the number of pages of the document (0 when it does not
     *              open)
     */
    public record PageRead(ImageDecoder.Decoded page, int pages) {
    }

    private TiffPages() {
    }

    /** The EXIF orientation of the file ({@code TiffViewer.openContent}), or 0. */
    public static int orientationOf(IStreamSource source) {
        try (InputStream in = new BufferedInputStream(source.getSeekableInputStream())) {
            return Math.max(0, AwtImages.orientation(in));
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read the TIFF orientation: {}", e.toString());
            return 0;
        }
    }

    /**
     * Opens the document, reads page {@code index} (from 0) subsampled and
     * oriented, with the faces of the item on the first page, and closes it.
     * A failure yields no image (and no pages when the document does not
     * open).
     *
     * @param orientation the EXIF orientation of the file, from
     *                    {@link #orientationOf}
     */
    public static PageRead readPage(IStreamSource source, int index, int orientation) {
        AwtPagedImage document;
        try {
            document = AwtPagedImage.open(source.getSeekableInputStream());
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not open the TIFF document: {}", e.toString());
            return new PageRead(ImageDecoder.Decoded.NOTHING, 0);
        }
        try (document) {
            int pages = document.pageCount();
            if (index < 0 || index >= pages) {
                return new PageRead(ImageDecoder.Decoded.NOTHING, pages);
            }
            try {
                AwtPagedImage.Page page = document.readPage(index);
                ArgbImage image = page.image();
                if (orientation > 0) {
                    image = AwtImages.applyOrientation(image, orientation);
                }
                List<String> faces = List.of();
                List<String> ages = List.of();
                if (index == 0 && source instanceof IItemReader item) {
                    faces = ImageDecoder.faceLocations(item);
                    ages = ImageDecoder.faceAgeLabels(item);
                }
                // the legacy page was redrawn into an image of the screen configuration
                // (getCompatibleImage), an RGB or ARGB type its brightness does not redraw
                // (premultiplied under Direct3D: there it rounds translucent pages again)
                return new PageRead(new ImageDecoder.Decoded(image, new ImageSize(page.width(), page.height()), faces,
                        ages, null, page.alphaChannel(), false), pages);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not read page {} of the TIFF document: {}", index + 1, e.toString());
                return new PageRead(ImageDecoder.Decoded.NOTHING, pages);
            }
        }
    }

    /**
     * The legacy message of a page field that is not a number
     * ({@code TiffViewer.java:88-89}): {@code <value> } and the
     * {@code TiffViewer.InvalidPage} text followed by the number of pages.
     */
    public static String invalidPageMessage(String value, int pages) {
        return "<" + value + "> " + Messages.getString(AgeFilterMenu.VIEWER_BUNDLE, "TiffViewer.InvalidPage") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + pages;
    }
}
