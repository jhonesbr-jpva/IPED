package iped.rcp.core.awt;

import java.awt.image.BufferedImage;
import java.io.EOFException;
import java.io.IOException;

import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import iped.io.IStreamSource;
import iped.io.SeekableInputStream;
import iped.rcp.core.image.ArgbImage;

/**
 * Pages of a PDF rendered by PDFBox (task T136, inventory VW-07; user decision
 * DS-01 (a) of 2026-12-08): the degraded mode of the PDF viewer of the preview,
 * which shows the first page as an image when the system has no web engine or
 * when pdf.js does not run in it. Part of the headless boundary of the RCP
 * (task T122): {@code PDFRenderer} answers a {@code BufferedImage}, converted
 * here to {@link ArgbImage} pixels.
 *
 * <p>
 * The document is read in place through the engine API
 * ({@link IStreamSource#getSeekableInputStream()}, by byte ranges, so the
 * content of an item of a forensic image is read through the
 * {@code SleuthkitClient}), never copied to a file nor read whole into memory
 * before the parse. Thread-safe; long work: call it off the UI thread.
 */
public final class AwtPdfPages {

    private AwtPdfPages() {
    }

    /** A rendered page and the page count of its document. */
    public record RenderedPage(ArgbImage image, int pageCount) {
    }

    /**
     * Renders the first page of the PDF of {@code source}, scaled so that its
     * longest side has at most {@code maxPixels} pixels (and never above
     * {@code maxScale}), rotated as the page says.
     *
     * @return the page and the page count, or {@code null} when the document
     *         has no page
     * @throws IOException when the document cannot be read or parsed (an
     *                     invalid PDF)
     */
    public static RenderedPage firstPage(IStreamSource source, int maxPixels, float maxScale) throws IOException {
        try (SeekableInputStream in = source.getSeekableInputStream();
                StreamRandomAccess access = new StreamRandomAccess(in)) {
            PDFParser parser = new PDFParser(access);
            parser.parse();
            try (PDDocument document = parser.getPDDocument()) {
                int pages = document.getNumberOfPages();
                if (pages <= 0) {
                    return null;
                }
                PDPage page = document.getPage(0);
                float scale = scaleFor(page, maxPixels, maxScale);
                BufferedImage image = new PDFRenderer(document).renderImage(0, scale, ImageType.RGB);
                return new RenderedPage(AwtImages.toArgb(image), pages);
            }
        }
    }

    /** The scale that fits the longest side of the (rotated) crop box of {@code page} in {@code maxPixels}. */
    static float scaleFor(PDPage page, int maxPixels, float maxScale) {
        PDRectangle box = page.getCropBox();
        float longest = Math.max(box.getWidth(), box.getHeight());
        if (longest <= 0) {
            return 1f;
        }
        return Math.max(0.01f, Math.min(maxScale, maxPixels / longest));
    }

    /**
     * The random access PDFBox reads a document through, over a seekable
     * stream of the engine. Not thread-safe (PDFBox reads one document from
     * one thread).
     */
    static final class StreamRandomAccess implements RandomAccessRead {

        private final SeekableInputStream in;
        private final long length;
        private boolean closed;

        StreamRandomAccess(SeekableInputStream in) throws IOException {
            this.in = in;
            this.length = in.size();
        }

        @Override
        public int read() throws IOException {
            checkOpen();
            return in.read();
        }

        @Override
        public int read(byte[] buffer) throws IOException {
            return read(buffer, 0, buffer.length);
        }

        @Override
        public int read(byte[] buffer, int offset, int count) throws IOException {
            checkOpen();
            if (count == 0) {
                return 0;
            }
            return in.read(buffer, offset, count);
        }

        @Override
        public long getPosition() throws IOException {
            checkOpen();
            return in.position();
        }

        @Override
        public void seek(long position) throws IOException {
            checkOpen();
            if (position < 0) {
                throw new IOException("Invalid position " + position); //$NON-NLS-1$
            }
            in.seek(Math.min(position, length));
        }

        @Override
        public long length() throws IOException {
            checkOpen();
            return length;
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public int peek() throws IOException {
            checkOpen();
            long position = in.position();
            int value = in.read();
            if (value >= 0) {
                in.seek(position);
            }
            return value;
        }

        @Override
        public void rewind(int bytes) throws IOException {
            checkOpen();
            seek(in.position() - bytes);
        }

        @Override
        public byte[] readFully(int count) throws IOException {
            checkOpen();
            byte[] bytes = new byte[count];
            int done = 0;
            while (done < count) {
                int read = in.read(bytes, done, count - done);
                if (read < 0) {
                    throw new EOFException("Premature end of the PDF, " + (count - done) + " bytes missing"); //$NON-NLS-1$ //$NON-NLS-2$
                }
                done += read;
            }
            return bytes;
        }

        @Override
        public boolean isEOF() throws IOException {
            checkOpen();
            return in.position() >= length;
        }

        @Override
        public int available() throws IOException {
            checkOpen();
            return (int) Math.min(Integer.MAX_VALUE, Math.max(0, length - in.position()));
        }

        @Override
        public void close() {
            // the stream belongs to the caller, which closes it
            closed = true;
        }

        private void checkOpen() throws IOException {
            if (closed) {
                throw new IOException("The PDF source is closed"); //$NON-NLS-1$
            }
        }
    }
}
