package iped.rcp.core.awt;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.stream.ImageInputStream;

import iped.rcp.core.image.ArgbImage;
import iped.utils.IOUtil;

/**
 * Multi-page image (TIFF) read page by page through its ImageIO reader, as the
 * legacy TIFF viewer reads it ({@code TiffViewer.openContent} and
 * {@code displayPage}, task T132): the reader stays open between pages, and each
 * page is subsampled while reading so that its larger side gets close to
 * {@link #PAGE_TARGET_SIZE} pixels. Unlike the legacy viewer, the page is not
 * converted into a screen-compatible image ({@code getCompatibleImage} needs a
 * display and throws {@code HeadlessException} on a headless JVM); its pixels
 * cross as an {@link ArgbImage}, read as {@link AwtImages} reads every image.
 *
 * <p>
 * Part of the headless image boundary of the RCP (T122): only this package may
 * name the ImageIO reader API. Not thread-safe: one Job at a time reads a
 * document, never the UI thread.
 */
public final class AwtPagedImage implements AutoCloseable {

    /** Size the legacy TIFF viewer subsamples the pages to ({@code TiffViewer.displayPage}). */
    public static final int PAGE_TARGET_SIZE = 1000;

    /** One decoded page: its pixels and the dimensions of the page in the file. */
    public record Page(ArgbImage image, int width, int height) {
    }

    private final InputStream in;
    private final ImageInputStream iis;
    private final ImageReader reader;
    private final int pageCount;

    private AwtPagedImage(InputStream in, ImageInputStream iis, ImageReader reader, int pageCount) {
        this.in = in;
        this.iis = iis;
        this.reader = reader;
        this.pageCount = pageCount;
    }

    /**
     * Opens a multi-page image with the first ImageIO reader that recognizes it
     * and counts its pages. Takes ownership of {@code in}: it is closed by
     * {@link #close()}, or right away when the image cannot be opened.
     *
     * @throws IOException
     *             when no reader recognizes the data or the reader fails
     */
    public static AwtPagedImage open(InputStream in) throws IOException {
        ImageInputStream iis = null;
        ImageReader reader = null;
        try {
            iis = ImageIO.createImageInputStream(in);
            if (iis == null) {
                throw new IOException("No ImageIO input stream for the data");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new IOException("No ImageIO reader recognizes the data");
            }
            reader = readers.next();
            reader.setInput(iis, false, true);
            int pages = reader.getNumImages(true);
            return new AwtPagedImage(in, iis, reader, pages);
        } catch (IOException | RuntimeException e) {
            if (reader != null) {
                reader.dispose();
            }
            IOUtil.closeQuietly(iis);
            IOUtil.closeQuietly(in);
            throw e;
        }
    }

    /** Number of pages. */
    public int pageCount() {
        return pageCount;
    }

    /**
     * Reads a page subsampled by {@code max(width, height) / 1000} (at least 1)
     * into an image of the first type the reader offers for it, as the legacy
     * TIFF viewer does.
     *
     * @param index
     *            page index, from 0
     * @throws IOException
     *             when the reader fails on the page
     */
    public Page readPage(int index) throws IOException {
        int width = reader.getWidth(index);
        int height = reader.getHeight(index);
        int sampling = (width > height ? width : height) / PAGE_TARGET_SIZE;
        if (sampling < 1) {
            sampling = 1;
        }
        int finalWidth = (int) Math.ceil((float) width / sampling);
        int finalHeight = (int) Math.ceil((float) height / sampling);
        ImageReadParam params = reader.getDefaultReadParam();
        params.setSourceSubsampling(sampling, sampling, 0, 0);
        Iterator<ImageTypeSpecifier> types = reader.getImageTypes(index);
        if (!types.hasNext()) {
            throw new IOException("No image type for page " + index);
        }
        BufferedImage image = types.next().createBufferedImage(finalWidth, finalHeight);
        params.setDestination(image);
        reader.read(index, params);
        return new Page(AwtImages.toArgb(image), width, height);
    }

    @Override
    public void close() {
        try {
            reader.dispose();
        } catch (RuntimeException e) {
            // already released
        }
        IOUtil.closeQuietly(iis);
        IOUtil.closeQuietly(in);
    }
}
