package iped.rcp.core.awt;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Objects;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageInputStreamImpl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.io.SeekableInputStream;
import iped.rcp.core.image.ArgbImage;
import iped.utils.IOUtil;

/**
 * Multi-page image (TIFF) read page by page through its ImageIO reader, as the
 * legacy TIFF viewer reads it ({@code TiffViewer.openContent} and
 * {@code displayPage}, task T132): the first reader that recognizes the data,
 * and each page subsampled while reading so that its larger side gets close to
 * {@link #PAGE_TARGET_SIZE} pixels. Unlike the legacy viewer, the page is not
 * converted into a screen-compatible image ({@code getCompatibleImage} needs a
 * display and throws {@code HeadlessException} on a headless JVM); its pixels
 * cross as an {@link ArgbImage}, read as {@link AwtImages} reads every image.
 *
 * <p>
 * A {@link SeekableInputStream} (the content of a case item or of a file) is
 * read in place, seeking to the directories and pages the reader asks for, so
 * that opening a document again for each page costs only what that page
 * needs; any other stream goes through the cached stream of ImageIO, as in
 * the legacy viewer.
 *
 * <p>
 * Part of the headless image boundary of the RCP (T122): only this package may
 * name the ImageIO reader API. Not thread-safe: one Job at a time reads a
 * document, never the UI thread.
 */
public final class AwtPagedImage implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwtPagedImage.class);

    /** Size the legacy TIFF viewer subsamples the pages to ({@code TiffViewer.displayPage}). */
    public static final int PAGE_TARGET_SIZE = 1000;

    /**
     * One decoded page.
     *
     * @param image
     *            its pixels
     * @param width
     *            width of the page in the file
     * @param height
     *            height of the page in the file
     * @param alphaChannel
     *            whether the page image has an alpha channel (the legacy viewer
     *            copied it into a translucent screen image then; see
     *            {@link AwtImages.DecodedImage})
     */
    public record Page(ArgbImage image, int width, int height, boolean alphaChannel) {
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
            iis = in instanceof SeekableInputStream seekable ? new SeekableImageInputStream(seekable)
                    : ImageIO.createImageInputStream(in);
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
     * TIFF viewer does. When the reader fails on the pixels of the page, the
     * page holds what it decoded before failing, as the legacy viewer showed
     * it (a truncated or damaged page shows its readable part).
     *
     * @param index
     *            page index, from 0
     * @throws IOException
     *             when the reader cannot tell the dimensions or the image type
     *             of the page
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
        try {
            reader.read(index, params);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read all of page {} of the image: {}", index + 1, e.toString());
        }
        return new Page(AwtImages.toArgb(image), width, height, image.getColorModel().hasAlpha());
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

    /**
     * An {@code ImageInputStream} over a {@link SeekableInputStream}: seeks are
     * forwarded instead of caching every byte before the position, and reads go
     * through a buffer, since the readers fetch their directories a few bytes
     * at a time. Closing it closes the seekable stream. Package-private for its
     * unit test.
     */
    static final class SeekableImageInputStream extends ImageInputStreamImpl {

        static final int BUFFER_SIZE = 1 << 16;

        private final SeekableInputStream in;
        private final byte[] buffer = new byte[BUFFER_SIZE];
        /** Stream position of {@code buffer[0]}. */
        private long bufferStart;
        /** Valid bytes in the buffer. */
        private int bufferLength;

        SeekableImageInputStream(SeekableInputStream in) {
            this.in = in;
        }

        @Override
        public int read() throws IOException {
            checkClosed();
            bitOffset = 0;
            if (!fill()) {
                return -1;
            }
            int value = buffer[(int) (streamPos - bufferStart)] & 0xFF;
            streamPos++;
            return value;
        }

        /**
         * Reads all {@code length} bytes unless the stream ends first, as the
         * cached streams of ImageIO do: some decoders read a whole strip with
         * a single call and leave what it did not return blank (the TIFF
         * reader of jai-imageio does so for uncompressed strips). Requests of
         * a buffer or more that the buffer does not hold go straight into
         * {@code bytes}.
         */
        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            checkClosed();
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) {
                return 0;
            }
            bitOffset = 0;
            int total = 0;
            while (total < length) {
                int count;
                if (streamPos >= bufferStart && streamPos < bufferStart + bufferLength) {
                    count = (int) Math.min(length - total, bufferStart + bufferLength - streamPos);
                    System.arraycopy(buffer, (int) (streamPos - bufferStart), bytes, offset + total, count);
                } else if (length - total >= BUFFER_SIZE) {
                    in.seek(streamPos);
                    count = in.readNBytes(bytes, offset + total, length - total);
                    if (count <= 0) {
                        break;
                    }
                } else if (fill()) {
                    continue;
                } else {
                    break;
                }
                streamPos += count;
                total += count;
            }
            return total == 0 ? -1 : total;
        }

        /** Makes the buffer hold the current position; false at the end of the stream. */
        private boolean fill() throws IOException {
            if (streamPos >= bufferStart && streamPos < bufferStart + bufferLength) {
                return true;
            }
            in.seek(streamPos);
            bufferStart = streamPos;
            bufferLength = Math.max(0, in.readNBytes(buffer, 0, BUFFER_SIZE));
            return bufferLength > 0;
        }

        @Override
        public long length() {
            try {
                return in.size();
            } catch (IOException e) {
                return -1;
            }
        }

        @Override
        public void close() throws IOException {
            super.close();
            in.close();
        }
    }
}
