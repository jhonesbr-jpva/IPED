package iped.rcp.core.awt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.io.SeekableInputStream;
import iped.rcp.core.image.ArgbImage;
import iped.utils.SeekableFileInputStream;

/**
 * Headless unit tests of the page reads of the image boundary
 * ({@link AwtPagedImage}, task T132, inventory VW-27): the input stream over a
 * seekable item stream fills every read as the cached streams of ImageIO do,
 * and every TIFF reader of the engine reads uncompressed pages through it as
 * through the cached stream of the legacy viewer (the TIFF reader of
 * jai-imageio reads a strip with a single call: short reads left bands of
 * blank rows).
 *
 * <p>
 * AWT appears freely here: test classes are not scanned by the toolkit guard
 * (research R17).
 */
class AwtPagedImageTest {

    /** Page colors of the generated document. */
    private static final int[] COLORS = { 0xC81E1E, 0x1EA01E, 0x1E1EC8, 0xD2C81E };

    /** A seekable stream over bytes that returns at most {@code chunk} bytes per read. */
    private static final class ChunkedSeekableStream extends SeekableInputStream {

        private final byte[] data;
        private final int chunk;
        private int position;

        ChunkedSeekableStream(byte[] data, int chunk) {
            this.data = data;
            this.chunk = chunk;
        }

        @Override
        public int read() {
            return position < data.length ? data[position++] & 0xFF : -1;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) {
            if (length == 0) {
                return 0;
            }
            if (position >= data.length) {
                return -1;
            }
            int count = Math.min(Math.min(length, chunk), data.length - position);
            System.arraycopy(data, position, bytes, offset, count);
            position += count;
            return count;
        }

        @Override
        public void seek(long pos) {
            position = (int) pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return data.length;
        }
    }

    @Test
    void readsFillTheRequestAcrossTheBuffer() throws IOException {
        int size = 3 * AwtPagedImage.SeekableImageInputStream.BUFFER_SIZE + 123;
        byte[] data = new byte[size];
        new Random(7).nextBytes(data);
        try (ImageInputStream stream = new AwtPagedImage.SeekableImageInputStream(
                new ChunkedSeekableStream(data, 997))) {
            assertEquals(size, stream.length());
            // small reads that cross the end of the buffer
            int start = AwtPagedImage.SeekableImageInputStream.BUFFER_SIZE - 50;
            stream.seek(start);
            assertEquals(data[start] & 0xFF, stream.read());
            byte[] bytes = new byte[8100];
            assertEquals(bytes.length, stream.read(bytes, 0, bytes.length));
            assertArrayEquals(slice(data, start + 1, bytes.length), bytes);
            assertEquals(start + 1 + bytes.length, stream.getStreamPosition());
            // a read larger than the buffer, partly from it
            byte[] large = new byte[2 * AwtPagedImage.SeekableImageInputStream.BUFFER_SIZE + 10];
            long position = stream.getStreamPosition() - 20;
            stream.seek(position);
            assertEquals(large.length, stream.read(large, 5, large.length - 5) + 5);
            assertArrayEquals(slice(data, (int) position, large.length - 5), slice(large, 5, large.length - 5));
            // back into the data before the buffer, then to the end
            stream.seek(10);
            byte[] head = new byte[30];
            stream.readFully(head);
            assertArrayEquals(slice(data, 10, 30), head);
            stream.seek(size - 7);
            assertEquals(7, stream.read(new byte[100], 0, 100));
            assertEquals(-1, stream.read(new byte[100], 0, 100));
            assertEquals(-1, stream.read());
            assertEquals(0, stream.read(new byte[1], 0, 0));
        }
    }

    @Test
    void everyTiffReaderReadsUncompressedPagesAsThroughTheCachedStream(@TempDir Path tmp) throws IOException {
        Path file = uncompressedTiff(tmp.resolve("pages.tif"));
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("tiff");
        assertTrue(readers.hasNext(), "no TIFF reader");
        List<String> names = new ArrayList<>();
        while (readers.hasNext()) {
            ImageReader reader = readers.next();
            String name = reader.getClass().getName();
            names.add(name);
            try {
                List<BufferedImage> cached;
                try (InputStream in = Files.newInputStream(file);
                        ImageInputStream iis = ImageIO.createImageInputStream(in)) {
                    cached = pages(reader, iis);
                }
                List<BufferedImage> seekable;
                try (ImageInputStream iis = new AwtPagedImage.SeekableImageInputStream(
                        new SeekableFileInputStream(file.toFile()))) {
                    seekable = pages(reader, iis);
                }
                assertEquals(COLORS.length, cached.size(), name);
                assertEquals(cached.size(), seekable.size(), name);
                for (int page = 0; page < cached.size(); page++) {
                    assertEquals(0, wrongPixels(cached.get(page), page), name + ": page " + (page + 1) + " cached");
                    assertEquals(0, wrongPixels(seekable.get(page), page), name + ": page " + (page + 1) + " seekable");
                }
            } finally {
                reader.dispose();
            }
        }
        assertFalse(names.isEmpty());
    }

    @Test
    void pagesOfASeekableItemStreamReadInFull(@TempDir Path tmp) throws IOException {
        Path file = uncompressedTiff(tmp.resolve("pages.tif"));
        byte[] data = Files.readAllBytes(file);
        for (int page = 0; page < COLORS.length; page++) {
            // a new document for each page, as the SWT viewer reads them
            try (AwtPagedImage document = AwtPagedImage.open(new ChunkedSeekableStream(data, 4096))) {
                assertEquals(COLORS.length, document.pageCount());
                AwtPagedImage.Page read = document.readPage(page);
                assertEquals(300, read.width());
                assertEquals(200, read.height());
                assertFalse(read.alphaChannel());
                assertEquals(0, wrongPixels(read.image(), page), "page " + (page + 1));
            }
        }
    }

    /** A TIFF of four 300 x 200 RGB pages without compression (strips cross the buffer of the stream). */
    private static Path uncompressedTiff(Path file) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("tiff").next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            for (int page = 0; page < COLORS.length; page++) {
                writer.writeToSequence(new IIOImage(page(page), null, null), writer.getDefaultWriteParam());
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        assertTrue(Files.size(file) > 2L * COLORS.length * AwtPagedImage.SeekableImageInputStream.BUFFER_SIZE,
                "the pages are not compressed");
        return file;
    }

    private static BufferedImage page(int page) {
        BufferedImage image = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(new Color(COLORS[page]));
        graphics.fillRect(0, 0, 300, 200);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(10, 10, 40 + 20 * page, 20);
        graphics.dispose();
        return image;
    }

    private static List<BufferedImage> pages(ImageReader reader, ImageInputStream iis) throws IOException {
        reader.setInput(iis, false, true);
        List<BufferedImage> pages = new ArrayList<>();
        int count = reader.getNumImages(true);
        for (int page = 0; page < count; page++) {
            ImageReadParam params = reader.getDefaultReadParam();
            BufferedImage image = reader.getImageTypes(page).next().createBufferedImage(reader.getWidth(page),
                    reader.getHeight(page));
            params.setDestination(image);
            reader.read(page, params);
            pages.add(image);
        }
        return pages;
    }

    private static int wrongPixels(BufferedImage image, int page) {
        return wrongPixels(AwtImages.toArgb(image), page);
    }

    private static int wrongPixels(ArgbImage image, int page) {
        int wrong = 0;
        for (int y = 0; y < image.height(); y++) {
            for (int x = 0; x < image.width(); x++) {
                boolean white = x >= 10 && x < 50 + 20 * page && y >= 10 && y < 30;
                int expected = white ? 0xFFFFFF : COLORS[page];
                if ((image.pixel(x, y) & 0xFFFFFF) != expected) {
                    wrong++;
                }
            }
        }
        return wrong;
    }

    private static byte[] slice(byte[] data, int from, int length) {
        byte[] slice = new byte[length];
        System.arraycopy(data, from, slice, 0, length);
        return slice;
    }
}
