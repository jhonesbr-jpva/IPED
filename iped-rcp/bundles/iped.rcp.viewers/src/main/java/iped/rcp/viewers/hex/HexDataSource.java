package iped.rcp.viewers.hex;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.io.SeekableInputStream;
import iped.utils.IOUtil;

/**
 * Read-only paged view of the content the hex viewer shows (task T130,
 * inventory VW-02): the counterpart of the legacy {@code ByteArraySeekData}
 * ({@code HexViewerPlus.java:3011-3134}). Pages of 4 KiB are read on demand
 * from the item's {@link SeekableInputStream} and kept in a FIFO cache of at
 * most 2000 pages (8 MiB), so content of any size — several gigabytes
 * included — is browsed reading only the visible lines.
 *
 * <p>
 * As in the legacy class, a read failure drops the content and shows the text
 * {@code READ ERROR!} instead ({@code HexViewerPlus.java:297-310}); the viewer
 * is told through the {@linkplain #setReadErrorListener listener} so that it
 * switches to the text preview, like the legacy {@code fireReadError}.
 *
 * <p>
 * Not thread-safe: the viewer prepares it in its load Job and then uses it
 * only on the UI thread.
 */
public final class HexDataSource implements Closeable {

    private static final Logger LOGGER = LoggerFactory.getLogger(HexDataSource.class);

    /** Page size of the legacy cache ({@code 1 << 12}). */
    public static final int PAGE_SIZE = 1 << 12;
    /** Pages kept by the legacy cache ({@code MAX_MEMO}). */
    public static final int MAX_PAGES = 2000;
    /** Content shown after a read failure (legacy literal). */
    static final byte[] READ_ERROR = "READ ERROR!".getBytes(StandardCharsets.US_ASCII); //$NON-NLS-1$

    private SeekableInputStream stream;
    private long size;
    /** FIFO cache: insertion order, the eldest page is dropped first (legacy {@code fifo}). */
    private final LinkedHashMap<Long, Page> pages = new LinkedHashMap<>(256, 0.75f, false) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Page> eldest) {
            return size() > MAX_PAGES;
        }
    };
    private byte[] fallback;
    private Runnable readErrorListener;

    /** One cached page: {@code length} valid bytes (fewer at the end of the content). */
    private record Page(byte[] bytes, int length) {
    }

    /** No content. */
    public HexDataSource() {
        this.size = 0;
    }

    /**
     * Content read from {@code stream}, which this source owns and closes.
     *
     * @throws IOException when the size of the content cannot be read
     */
    public HexDataSource(SeekableInputStream stream) throws IOException {
        this.stream = stream;
        try {
            this.size = stream.size();
        } catch (IOException | RuntimeException e) {
            IOUtil.closeQuietly(stream);
            this.stream = null;
            throw e;
        }
    }

    /** Called (once) when a read fails and the content was replaced by {@code READ ERROR!}. */
    public void setReadErrorListener(Runnable listener) {
        this.readErrorListener = listener;
    }

    /** Number of bytes of the content. */
    public long size() {
        return size;
    }

    /** Whether there is nothing to show. */
    public boolean isEmpty() {
        return size == 0;
    }

    /** Whether a read failed and the content is the {@code READ ERROR!} text. */
    public boolean hasReadError() {
        return fallback != null;
    }

    /** Pages held by the cache (probe of the memory bound). */
    public int cachedPages() {
        return pages.size();
    }

    /**
     * The byte at {@code position} (0-255), or -1 outside the content or when
     * it cannot be read.
     */
    public int byteAt(long position) {
        if (position < 0 || position >= size) {
            return -1;
        }
        if (fallback != null) {
            return fallback[(int) position] & 0xFF;
        }
        Page page = page(position >>> 12);
        if (page == null) {
            return fallback != null && position < fallback.length ? fallback[(int) position] & 0xFF : -1;
        }
        int offset = (int) (position & (PAGE_SIZE - 1));
        return offset < page.length() ? page.bytes()[offset] & 0xFF : -1;
    }

    /**
     * Copies up to {@code length} bytes from {@code position} into
     * {@code target}; stops at the end of the content or at a byte that
     * cannot be read.
     *
     * @return the number of bytes copied
     */
    public int read(long position, byte[] target, int offset, int length) {
        int copied = 0;
        while (copied < length) {
            long current = position + copied;
            if (current < 0 || current >= size) {
                break;
            }
            if (fallback != null) {
                int n = (int) Math.min(length - copied, size - current);
                System.arraycopy(fallback, (int) current, target, offset + copied, n);
                copied += n;
                break;
            }
            Page page = page(current >>> 12);
            if (page == null) {
                if (fallback != null) {
                    continue; // the content became READ ERROR!: copy from it
                }
                break;
            }
            int inPage = (int) (current & (PAGE_SIZE - 1));
            int n = Math.min(length - copied, page.length() - inPage);
            if (n <= 0) {
                break;
            }
            System.arraycopy(page.bytes(), inPage, target, offset + copied, n);
            copied += n;
        }
        return copied;
    }

    private Page page(long key) {
        Page page = pages.get(key);
        if (page != null) {
            return page;
        }
        if (stream == null) {
            return null;
        }
        try {
            byte[] bytes = new byte[PAGE_SIZE];
            stream.seek(key << 12);
            int n = stream.readNBytes(bytes, 0, PAGE_SIZE);
            page = new Page(bytes, Math.max(n, 0));
            pages.put(key, page);
            return page;
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read the content of the hex viewer at {}", key << 12, e);
            switchToReadError();
            return null;
        }
    }

    /** Legacy {@code fireReadError}: the content becomes the {@code READ ERROR!} text. */
    private void switchToReadError() {
        closeStream();
        pages.clear();
        fallback = READ_ERROR;
        size = READ_ERROR.length;
        Runnable listener = readErrorListener;
        if (listener != null) {
            listener.run();
        }
    }

    private void closeStream() {
        SeekableInputStream current = stream;
        stream = null;
        IOUtil.closeQuietly(current);
    }

    /** Releases the stream and the cache; the source then shows nothing. */
    @Override
    public void close() {
        closeStream();
        pages.clear();
        fallback = null;
        size = 0;
    }
}
