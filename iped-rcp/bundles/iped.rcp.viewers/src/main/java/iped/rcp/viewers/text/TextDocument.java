package iped.rcp.viewers.text;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The parsed text of one item with its hits (task T129, inventory VW-01): what
 * the Text part shows and the Hits part lists, shared by both for one stamp of
 * the viewer coordinator.
 *
 * <p>
 * The text lives in a temporary file (UTF-16 code units, so a character offset
 * is a file position), not in memory, without the 2,000,000-character cut of
 * the bridged viewer: the legacy viewer also kept it on disk
 * ({@code TextParser.java:242-245}). A {@code long[]} index gives the start of
 * every line. Lines break after every {@code '\n'} of the text and, as the
 * legacy rows did ({@code TextParser.java:303-322,359-362}), after every
 * fragment of the highlighter that has no line break of its own: that
 * <em>virtual</em> break is a {@code '\n'} the document adds, so a long line
 * without line breaks becomes rows of about one fragment each. A line still
 * longer than {@link #MAX_LINE_LENGTH} characters (a run without any token) is
 * broken the same way, so that no line is too long to draw.
 *
 * <p>
 * A hit is a fragment with a score above zero (legacy
 * {@code TextParser.java:333-336}), up to {@link LuceneHitCollector#MAX_HITS};
 * the scoring token groups of every fragment, hit or not, are kept as
 * <em>matches</em> to draw the highlight (the legacy viewer highlighted the
 * terms of every fragment it wrote). Offsets are document offsets (the text
 * plus the added breaks); {@link #hitTextOffset} gives the offset of a hit in
 * the text itself.
 *
 * <p>
 * Life cycle: the creator holds one reference, released by {@link #close()}
 * (the coordinator closes the shared document when it moves past its stamp);
 * every viewer showing the document holds one more ({@link #retain()},
 * {@link #release()}). The temporary file is deleted when the last reference
 * goes. Reads are synchronized; the current hit and its listeners belong to
 * the UI thread.
 *
 * <p>
 * No Eclipse or toolkit type: the parity harness runs it in a plain JVM.
 */
public final class TextDocument implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(TextDocument.class);

    /** Longest line before a break is added (a run of text without any token). */
    public static final int MAX_LINE_LENGTH = 4_096;

    /**
     * Most matches kept to draw the highlight (8 bytes each). A query matching
     * every word of a text of hundreds of megabytes would otherwise keep them
     * all; past this number the hits are still listed, only drawn without
     * highlight.
     */
    public static final int MAX_MATCHES = 4_000_000;

    /** Most characters a copy of lines puts on the clipboard. */
    public static final int MAX_COPY_CHARS = 64 << 20;

    /** Line separator of the copied lines (legacy {@code ATextViewer.java:270}). */
    public static final String COPY_LINE_SEPARATOR = "\r\n"; //$NON-NLS-1$

    private static final int PAGE_CHARS = 16 * 1024;
    private static final int CACHED_PAGES = 64;

    private final Path file;
    private final FileChannel channel;
    private final int charCount;
    private final long textLength;
    private final long[] lineStarts;
    private final int lineCount;
    private final long[] hitTextStarts;
    private final int[] hitStarts;
    private final int[] hitEnds;
    private final int[] matchStarts;
    private final int[] matchEnds;
    /** Document offsets of the line breaks the document added, ascending. */
    private final int[] addedBreaks;
    private final boolean canceled;
    private final boolean truncated;

    private final AtomicInteger references = new AtomicInteger(1);
    private final AtomicBoolean ownerReleased = new AtomicBoolean();
    private boolean released;
    private final Map<Integer, char[]> pages = new LinkedHashMap<>(CACHED_PAGES, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, char[]> eldest) {
            return size() > CACHED_PAGES;
        }
    };

    /** UI thread. */
    private int currentHit;
    /** UI thread. */
    private final List<IntConsumer> hitListeners = new ArrayList<>();

    private TextDocument(Builder builder, boolean canceled) {
        this.file = builder.file;
        this.channel = builder.channel;
        this.charCount = (int) builder.docLength;
        this.textLength = builder.textLength;
        this.lineStarts = Arrays.copyOf(builder.lineStarts, builder.lineCount);
        this.lineCount = builder.lineCount;
        this.hitTextStarts = Arrays.copyOf(builder.hitTextStarts, builder.hitCount);
        this.hitStarts = Arrays.copyOf(builder.hitStarts, builder.hitCount);
        this.hitEnds = Arrays.copyOf(builder.hitEnds, builder.hitCount);
        this.matchStarts = builder.matchStarts.toArray();
        this.matchEnds = builder.matchEnds.toArray();
        this.addedBreaks = builder.addedBreaks.toArray();
        this.canceled = canceled;
        this.truncated = builder.truncated;
        this.currentHit = builder.hitCount > 0 ? 0 : -1;
    }

    /** A document without text, file or hits (nothing to show). */
    public static TextDocument empty() {
        return new TextDocument(new Builder(), false);
    }

    /** A builder writing a new document into a temporary file of {@code directory} ({@code null}: the default). */
    public static Builder builder(Path directory) throws IOException {
        Path file = directory == null ? Files.createTempFile("iped-text-", ".tmp") //$NON-NLS-1$ //$NON-NLS-2$
                : Files.createTempFile(directory, "iped-text-", ".tmp"); //$NON-NLS-1$ //$NON-NLS-2$
        try {
            return new Builder(file, FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE));
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(file);
            throw e;
        }
    }

    // ------------------------------------------------------------------
    // text

    /** Number of characters of the document (the text plus the added line breaks). */
    public int charCount() {
        return charCount;
    }

    /** Number of characters of the parsed text itself. */
    public long textLength() {
        return textLength;
    }

    /** Number of lines (at least one). */
    public int lineCount() {
        return lineCount;
    }

    /** Document offset of the first character of {@code line}. */
    public int lineStart(int line) {
        return (int) lineStarts[line];
    }

    /** Document offset where {@code line} ends, its line break excluded. */
    public synchronized int lineEnd(int line) {
        int start = lineStart(line);
        int end = line + 1 < lineCount ? lineStart(line + 1) : charCount;
        if (end > start && charAt(end - 1) == '\n') {
            end--;
            if (end > start && charAt(end - 1) == '\r') {
                end--;
            }
        }
        return end;
    }

    /** The line holding document offset {@code offset} (the last line for {@link #charCount()}). */
    public int lineAtOffset(int offset) {
        int index = Arrays.binarySearch(lineStarts, 0, lineCount, offset);
        if (index >= 0) {
            return index;
        }
        return Math.max(0, -index - 2);
    }

    /** The characters of the document in {@code [start, start + length)}, as they are. */
    public synchronized String text(int start, int length) {
        if (start < 0 || length < 0 || start + length > charCount) {
            throw new IndexOutOfBoundsException(start + "+" + length + " of " + charCount); //$NON-NLS-1$ //$NON-NLS-2$
        }
        StringBuilder text = new StringBuilder(length);
        int offset = start;
        int end = start + length;
        while (offset < end) {
            char[] page = page(offset / PAGE_CHARS);
            int from = offset % PAGE_CHARS;
            int count = Math.min(end - offset, page.length - from);
            if (count <= 0) {
                break; // the file is gone: no more text
            }
            text.append(page, from, count);
            offset += count;
        }
        while (text.length() < length) {
            text.append(' ');
        }
        return text.toString();
    }

    /**
     * The text of {@code line} as the viewers show it: without its line break,
     * and with every control character but the tab drawn as a space (the legacy
     * rows showed {@code '\r'} and {@code '\n'} as spaces,
     * {@code ATextViewer.java:222}).
     */
    public synchronized String line(int line) {
        int start = lineStart(line);
        return displayText(text(start, lineEnd(line) - start));
    }

    /**
     * The lines from {@code firstLine} to {@code lastLine}, each followed by
     * CRLF, as the legacy text viewer copied the selected rows
     * ({@code ATextViewer.java:256-275}); at most {@link #MAX_COPY_CHARS}
     * characters.
     */
    public synchronized String copyLines(int firstLine, int lastLine) {
        StringBuilder copy = new StringBuilder();
        for (int line = Math.max(0, firstLine); line <= Math.min(lastLine, lineCount - 1); line++) {
            int start = lineStart(line);
            int length = lineEnd(line) - start;
            if (copy.length() + length + COPY_LINE_SEPARATOR.length() > MAX_COPY_CHARS) {
                LOGGER.warn("Copy of lines {} to {} cut at line {}: more than {} characters", firstLine, lastLine,
                        line, MAX_COPY_CHARS);
                break;
            }
            copy.append(displayText(text(start, length))).append(COPY_LINE_SEPARATOR);
        }
        return copy.toString();
    }

    /**
     * Offset in the parsed text of document offset {@code offset}: the line
     * breaks the document added before it are not counted.
     */
    public long textOffset(int offset) {
        int index = Arrays.binarySearch(addedBreaks, offset);
        int before = index >= 0 ? index : -index - 1;
        return (long) offset - before;
    }

    /** Number of line breaks the document added to the text. */
    public int addedBreakCount() {
        return addedBreaks.length;
    }

    /**
     * The parsed text between document offsets {@code start} and {@code end},
     * without the line breaks the document added: the characters the parser
     * gave.
     */
    public synchronized String parsedText(int start, int end) {
        String text = text(start, end - start);
        int first = Arrays.binarySearch(addedBreaks, start);
        first = first >= 0 ? first : -first - 1;
        if (first >= addedBreaks.length || addedBreaks[first] >= end) {
            return text;
        }
        StringBuilder parsed = new StringBuilder(text.length());
        int from = 0;
        for (int b = first; b < addedBreaks.length && addedBreaks[b] < end; b++) {
            parsed.append(text, from, addedBreaks[b] - start);
            from = addedBreaks[b] - start + 1;
        }
        parsed.append(text, from, text.length());
        return parsed.toString();
    }

    /** {@code text} with every control character but the tab as a space (same length). */
    public static String displayText(String text) {
        char[] chars = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isHidden(c)) {
                if (chars == null) {
                    chars = text.toCharArray();
                }
                chars[i] = ' ';
            }
        }
        return chars == null ? text : new String(chars);
    }

    private static boolean isHidden(char c) {
        return (c < 0x20 && c != '\t') || (c >= 0x7F && c <= 0x9F) || c == '\u2028' || c == '\u2029';
    }

    private char charAt(int offset) {
        char[] page = page(offset / PAGE_CHARS);
        int index = offset % PAGE_CHARS;
        return index < page.length ? page[index] : ' ';
    }

    private char[] page(int index) {
        char[] page = pages.get(index);
        if (page != null) {
            return page;
        }
        int start = index * PAGE_CHARS;
        int count = Math.max(0, Math.min(PAGE_CHARS, charCount - start));
        page = new char[count];
        if (count > 0 && !released && channel != null) {
            ByteBuffer bytes = ByteBuffer.allocate(count * 2);
            try {
                long position = (long) start * 2;
                while (bytes.hasRemaining()) {
                    int read = channel.read(bytes, position + bytes.position());
                    if (read < 0) {
                        break;
                    }
                }
            } catch (IOException e) {
                LOGGER.warn("Could not read the text of the viewer at offset {}", start, e);
                return new char[0];
            }
            bytes.flip();
            bytes.asCharBuffer().get(page, 0, Math.min(count, bytes.remaining() / 2));
        }
        pages.put(index, page);
        return page;
    }

    // ------------------------------------------------------------------
    // hits and matches

    /** Number of hits (fragments with a score above zero, at most {@link LuceneHitCollector#MAX_HITS}). */
    public int hitCount() {
        return hitStarts.length;
    }

    /** Document offset where hit {@code hit} (its whole fragment) starts. */
    public int hitStart(int hit) {
        return hitStarts[hit];
    }

    /** Document offset where hit {@code hit} ends (exclusive). */
    public int hitEnd(int hit) {
        return hitEnds[hit];
    }

    /** Offset of hit {@code hit} in the parsed text (without the added line breaks). */
    public long hitTextOffset(int hit) {
        return hitTextStarts[hit];
    }

    /** The fragment of hit {@code hit} as one line: line breaks and control characters as spaces. */
    public synchronized String hitText(int hit) {
        return displayText(text(hitStarts[hit], hitEnds[hit] - hitStarts[hit]));
    }

    /** Number of kept matches (scoring token groups), in document order. */
    public int matchCount() {
        return matchStarts.length;
    }

    public int matchStart(int match) {
        return matchStarts[match];
    }

    public int matchEnd(int match) {
        return matchEnds[match];
    }

    /** Index of the first match that ends after {@code offset}, or {@link #matchCount()}. */
    public int firstMatchEndingAfter(int offset) {
        int low = 0;
        int high = matchEnds.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (matchEnds[mid] <= offset) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /** Index of the hit holding document offset {@code offset}, or -1. */
    public int hitAt(int offset) {
        int index = Arrays.binarySearch(hitStarts, offset);
        int hit = index >= 0 ? index : -index - 2;
        return hit >= 0 && offset < hitEnds[hit] ? hit : -1;
    }

    /** Whether the parse was canceled: the document holds the text read until then. */
    public boolean isCanceled() {
        return canceled;
    }

    /** Whether the text was cut because it does not fit in a document. */
    public boolean isTruncated() {
        return truncated;
    }

    // ------------------------------------------------------------------
    // current hit (UI thread)

    /** The current hit (the first one after the parse, legacy auto-selection), or -1 without hits. */
    public int currentHit() {
        return currentHit;
    }

    /** Makes {@code hit} the current hit and tells the listeners when it changed. UI thread. */
    public void setCurrentHit(int hit) {
        if (hit < -1 || hit >= hitCount() || hit == currentHit) {
            return;
        }
        currentHit = hit;
        for (IntConsumer listener : List.copyOf(hitListeners)) {
            try {
                listener.accept(hit);
            } catch (RuntimeException e) {
                LOGGER.warn("Hit listener failed", e);
            }
        }
    }

    /** UI thread. */
    public void addHitListener(IntConsumer listener) {
        hitListeners.add(listener);
    }

    /** UI thread. */
    public void removeHitListener(IntConsumer listener) {
        hitListeners.remove(listener);
    }

    // ------------------------------------------------------------------
    // references

    /**
     * Takes a reference for a viewer that shows the document.
     *
     * @return {@code false} when the document was already released (its file
     *         is gone): it must not be shown
     */
    public boolean retain() {
        while (true) {
            int count = references.get();
            if (count <= 0) {
                return false;
            }
            if (references.compareAndSet(count, count + 1)) {
                return true;
            }
        }
    }

    /** Gives back a reference taken by {@link #retain()}. */
    public void release() {
        if (references.decrementAndGet() == 0) {
            dispose();
        }
    }

    /** Gives back the reference of the creator (once; later calls do nothing). */
    @Override
    public void close() {
        if (ownerReleased.compareAndSet(false, true)) {
            release();
        }
    }

    /** Whether the temporary file was already deleted. */
    public synchronized boolean isReleased() {
        return released;
    }

    private synchronized void dispose() {
        released = true;
        pages.clear();
        if (channel != null) {
            try {
                channel.close();
            } catch (IOException e) {
                LOGGER.debug("Could not close the text file {}", file, e);
            }
        }
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                LOGGER.warn("Could not delete the text file {}", file, e);
            }
        }
    }

    // ------------------------------------------------------------------

    /**
     * Writes a document block by block (the parse of {@link TextParseJob}).
     * Not thread-safe; {@link #abort()} deletes the file when the document is
     * not built.
     */
    public static final class Builder implements Closeable {

        /** Largest document: offsets of the SWT text widget are {@code int}s. */
        static final long MAX_DOC_LENGTH = Integer.MAX_VALUE - 64L * 1024 * 1024;

        private final Path file;
        private final FileChannel channel;
        private final CharBuffer out = CharBuffer.allocate(64 * 1024);
        private final ByteBuffer bytes = ByteBuffer.allocate(out.capacity() * 2);
        private long docLength;
        private long textLength;
        private long[] lineStarts = new long[1024];
        private int lineCount = 1;
        private int lineLength;
        private boolean pendingBreak;
        private long[] hitTextStarts = new long[64];
        private int[] hitStarts = new int[64];
        private int[] hitEnds = new int[64];
        private int hitCount;
        private final LuceneHitCollector.IntList matchStarts = new LuceneHitCollector.IntList();
        private final LuceneHitCollector.IntList matchEnds = new LuceneHitCollector.IntList();
        private final LuceneHitCollector.IntList addedBreaks = new LuceneHitCollector.IntList();
        private boolean matchesCut;
        private boolean truncated;
        private boolean built;

        /** Empty document. */
        private Builder() {
            this.file = null;
            this.channel = null;
        }

        private Builder(Path file, FileChannel channel) {
            this.file = file;
            this.channel = channel;
        }

        /** Number of hits so far. */
        public int hitCount() {
            return hitCount;
        }

        /** Whether the text was cut (the document is full). */
        public boolean isTruncated() {
            return truncated;
        }

        /** Characters of the text appended so far. */
        public long textLength() {
            return textLength;
        }

        /**
         * Appends a block of the text with its fragments (in text order,
         * covering the block) and keeps their hits, up to
         * {@link LuceneHitCollector#MAX_HITS} for the whole document.
         *
         * @return {@code false} when the document is full and the block was
         *         cut: nothing more can be appended
         */
        public boolean append(String block, List<LuceneHitCollector.Fragment> fragments) throws IOException {
            if (truncated) {
                return false;
            }
            long blockOffset = textLength;
            int appended = 0;
            for (LuceneHitCollector.Fragment fragment : fragments) {
                if (docLength + (fragment.end() - fragment.start()) * 2L + 2 > MAX_DOC_LENGTH) {
                    truncated = true;
                    LOGGER.warn("Text of more than {} characters cut for the viewer", docLength);
                    break;
                }
                appendFragment(block, fragment, blockOffset);
                appended = fragment.end();
            }
            textLength = blockOffset + (truncated ? appended : block.length());
            return !truncated;
        }

        /**
         * Appends {@code notice} on a line of its own after the text (the
         * notice of a cut text), outside the text: no hit, no match, not
         * counted in {@link #textLength()}.
         */
        public void appendNotice(String notice) throws IOException {
            if (notice == null || notice.isEmpty() || channel == null) {
                return;
            }
            if (lineLength > 0 || pendingBreak) {
                writeBreak();
                pendingBreak = false;
            }
            for (int i = 0; i < notice.length(); i++) {
                char c = notice.charAt(i);
                write(c == '\n' ? ' ' : c);
            }
        }

        private void appendFragment(String block, LuceneHitCollector.Fragment fragment, long blockOffset)
                throws IOException {
            if (pendingBreak) {
                // the previous fragment had no line break: a virtual one
                // (legacy rows, TextParser.java:359-362)
                writeBreak();
                pendingBreak = false;
            }
            int[] matches = fragment.matches();
            int nextStart = 0; // index of the next match start to map
            int nextEnd = 1; // index of the next match end to map
            int[] docMatches = new int[matches.length];
            boolean hasNewLine = false;
            int fragmentStart = (int) docLength;
            char previous = 0;
            for (int i = fragment.start(); i < fragment.end(); i++) {
                while (nextEnd < matches.length && matches[nextEnd] <= i) {
                    docMatches[nextEnd] = (int) docLength;
                    nextEnd += 2;
                }
                char c = block.charAt(i);
                if (lineLength >= MAX_LINE_LENGTH && c != '\n'
                        && !(Character.isLowSurrogate(c) && Character.isHighSurrogate(previous))) {
                    writeBreak();
                }
                while (nextStart < matches.length && matches[nextStart] <= i) {
                    docMatches[nextStart] = (int) docLength;
                    nextStart += 2;
                }
                write(c);
                if (c == '\n') {
                    newLine();
                    hasNewLine = true;
                }
                previous = c;
            }
            while (nextStart < matches.length) {
                docMatches[nextStart] = (int) docLength;
                nextStart += 2;
            }
            while (nextEnd < matches.length) {
                docMatches[nextEnd] = (int) docLength;
                nextEnd += 2;
            }
            int fragmentEnd = (int) docLength;
            pendingBreak = !hasNewLine && fragment.end() > fragment.start();

            for (int m = 0; m + 1 < docMatches.length; m += 2) {
                if (matchStarts.size() >= MAX_MATCHES) {
                    if (!matchesCut) {
                        matchesCut = true;
                        LOGGER.info("More than {} highlighted terms in the text: the rest is not highlighted",
                                MAX_MATCHES);
                    }
                    break;
                }
                if (docMatches[m + 1] > docMatches[m]) {
                    matchStarts.add(docMatches[m]);
                    matchEnds.add(docMatches[m + 1]);
                }
            }
            if (fragment.isHit() && hitCount < LuceneHitCollector.MAX_HITS) {
                if (hitCount == hitStarts.length) {
                    hitTextStarts = Arrays.copyOf(hitTextStarts, hitCount * 2);
                    hitStarts = Arrays.copyOf(hitStarts, hitCount * 2);
                    hitEnds = Arrays.copyOf(hitEnds, hitCount * 2);
                }
                hitTextStarts[hitCount] = blockOffset + fragment.start();
                hitStarts[hitCount] = fragmentStart;
                hitEnds[hitCount] = fragmentEnd;
                hitCount++;
            }
        }

        private void writeBreak() throws IOException {
            addedBreaks.add((int) docLength);
            write('\n');
            newLine();
        }

        private void write(char c) throws IOException {
            if (!out.hasRemaining()) {
                flush();
            }
            out.put(c);
            docLength++;
            lineLength++;
        }

        private void newLine() {
            if (lineCount == lineStarts.length) {
                lineStarts = Arrays.copyOf(lineStarts, lineCount * 2);
            }
            lineStarts[lineCount++] = docLength;
            lineLength = 0;
        }

        private void flush() throws IOException {
            out.flip();
            bytes.clear();
            bytes.asCharBuffer().put(out);
            bytes.limit(out.limit() * 2);
            out.clear();
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
        }

        /**
         * Builds the document; the builder must not be used any more.
         *
         * @param canceled whether the parse stopped before the end of the text
         */
        public TextDocument build(boolean canceled) throws IOException {
            if (channel != null) {
                flush();
            }
            built = true;
            return new TextDocument(this, canceled);
        }

        /** Deletes the file of a document that will not be built. */
        public void abort() {
            if (built || channel == null) {
                return;
            }
            built = true;
            try {
                channel.close();
            } catch (IOException e) {
                LOGGER.debug("Could not close the text file {}", file, e);
            }
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                LOGGER.warn("Could not delete the text file {}", file, e);
            }
        }

        @Override
        public void close() {
            abort();
        }
    }
}
