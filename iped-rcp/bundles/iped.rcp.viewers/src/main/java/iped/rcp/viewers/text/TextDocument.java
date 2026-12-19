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
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.SessionTempFiles;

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
 * Growth: the document exists from the start of the parse and grows block by
 * block, as the legacy viewer showed every block of 1,000,000 characters with
 * the hits found in it while the parse went on ({@code TextParser.java:257-374}:
 * the rows and the hits inserted after each block). Every block the
 * {@link Builder} appends publishes a new immutable {@link State} — the counts
 * of the text, lines, hits and matches so far over append-only arrays — and
 * the accessors of the document read the latest state. A viewer keeps the
 * state it shows and moves to a newer one on the UI thread
 * ({@link #addGrowthListener}): the document posts one notification at a time
 * through the UI executor of its builder and, after the viewers moved, makes
 * the first hit the current one as soon as it is there (legacy
 * {@code TextParserListener.java:57-62}). A document built without a UI
 * executor (the parity harness) starts on its first hit once built.
 *
 * <p>
 * Life cycle: the creator holds one reference, released by {@link #close()}
 * (the coordinator closes the shared document when it moves past its stamp;
 * the parse stops at its next block then, {@link #isAbandoned()}); the builder
 * holds one until the document is built; every viewer showing the document
 * holds one more ({@link #retain()}, {@link #release()}). The temporary file is
 * deleted when the last reference goes. Reads are synchronized; the current
 * hit and the listeners belong to the UI thread.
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
    /** Runs the growth notifications on the UI thread; {@code null}: none (harness). */
    private final Executor uiExecutor;
    private volatile State state;

    private final AtomicInteger references;
    private final AtomicBoolean ownerReleased = new AtomicBoolean();
    private boolean released;
    private final Map<Integer, char[]> pages = new LinkedHashMap<>(CACHED_PAGES, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, char[]> eldest) {
            return size() > CACHED_PAGES;
        }
    };

    /** A growth notification is on its way to the UI thread. */
    private final AtomicBoolean uiPosted = new AtomicBoolean();
    /** UI thread (or the builder before the document is handed out, without a UI executor). */
    private int currentHit = -1;
    /** UI thread. */
    private boolean firstHitSelected;
    /** UI thread. */
    private final List<IntConsumer> hitListeners = new ArrayList<>();
    /** UI thread. */
    private final List<Consumer<State>> growthListeners = new ArrayList<>();

    private TextDocument(Path file, FileChannel channel, Executor uiExecutor, int references, State state) {
        this.file = file;
        this.channel = channel;
        this.uiExecutor = uiExecutor;
        this.references = new AtomicInteger(references);
        this.state = state;
    }

    /** A complete document without text, file or hits (nothing to show). */
    public static TextDocument empty() {
        return new TextDocument(null, null, null, 1, State.EMPTY);
    }

    /**
     * A builder writing a new document into a temporary file of
     * {@code directory} ({@code null}: the session folder,
     * {@link SessionTempFiles#folder()}).
     */
    public static Builder builder(Path directory) throws IOException {
        return builder(directory, null);
    }

    /**
     * A builder writing a new document into a temporary file of
     * {@code directory} ({@code null}: the session folder), whose growth is
     * announced to the viewers through {@code uiExecutor} (runs a task on the
     * UI thread; {@code null}: no announcement). Task T229: the default is the
     * session folder of {@link SessionTempFiles}, never the folder of
     * {@code Files.createTempFile} without a folder, which is the
     * {@code java.io.tmpdir} the JVM started with (the temporary folder of the
     * system when the UI was not started by a launcher of the fork).
     */
    public static Builder builder(Path directory, Executor uiExecutor) throws IOException {
        Path file = Files.createTempFile(directory == null ? SessionTempFiles.folder() : directory, "iped-text-", //$NON-NLS-1$
                ".tmp"); //$NON-NLS-1$
        try {
            return new Builder(file, FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE),
                    uiExecutor);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(file);
            throw e;
        }
    }

    // ------------------------------------------------------------------
    // state

    /** The latest state: what the parse appended so far. Any thread. */
    public State state() {
        return state;
    }

    /** Whether the parse ended (the whole text, or canceled): the document does not grow any more. */
    public boolean isComplete() {
        return state.complete;
    }

    /** Whether the parse stopped before the end of the text: the document holds the text read until then. */
    public boolean isCanceled() {
        return state.canceled;
    }

    /** Whether the text was cut because it does not fit in a document. */
    public boolean isTruncated() {
        return state.truncated;
    }

    // ------------------------------------------------------------------
    // text

    /** Number of characters of the document (the text plus the added line breaks). */
    public int charCount() {
        return state.charCount;
    }

    /** Number of characters of the parsed text itself. */
    public long textLength() {
        return state.textLength;
    }

    /** Number of lines (at least one). */
    public int lineCount() {
        return state.lineCount;
    }

    /** Document offset of the first character of {@code line}. */
    public int lineStart(int line) {
        return state.lineStart(line);
    }

    /** Document offset where {@code line} ends, its line break excluded. */
    public synchronized int lineEnd(int line) {
        return lineEnd(state, line);
    }

    /** The line holding document offset {@code offset} (the last line for {@link #charCount()}). */
    public int lineAtOffset(int offset) {
        return state.lineAtOffset(offset);
    }

    /** The characters of the document in {@code [start, start + length)}, as they are. */
    public synchronized String text(int start, int length) {
        int count = state.charCount;
        if (start < 0 || length < 0 || start + length > count) {
            throw new IndexOutOfBoundsException(start + "+" + length + " of " + count); //$NON-NLS-1$ //$NON-NLS-2$
        }
        StringBuilder text = new StringBuilder(length);
        int offset = start;
        int end = start + length;
        while (offset < end) {
            char[] page = page(offset / PAGE_CHARS);
            int from = offset % PAGE_CHARS;
            int read = Math.min(end - offset, page.length - from);
            if (read <= 0) {
                break; // the file is gone: no more text
            }
            text.append(page, from, read);
            offset += read;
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
     * {@code ATextViewer.java:235}).
     */
    public synchronized String line(int line) {
        return line(state, line);
    }

    /** The text of {@code line} of {@code shown} (a state of this document) as the viewers show it. */
    public synchronized String line(State shown, int line) {
        int start = shown.lineStart(line);
        return displayText(text(start, lineEnd(shown, line) - start));
    }

    /**
     * The lines from {@code firstLine} to {@code lastLine} as the legacy text
     * viewer copied its selected rows ({@code ATextViewer.java:235,256-275}):
     * each line with the characters of the line break that ends it in the text
     * ({@code '\n'}, and a {@code '\r'} before it) as spaces — a break the
     * document added copies nothing, as it ended no row of the legacy viewer —
     * and every other character as it is ({@link #copyText}), followed by
     * CRLF; at most {@link #MAX_COPY_CHARS} characters.
     */
    public synchronized String copyLines(int firstLine, int lastLine) {
        return copyLines(state, firstLine, lastLine);
    }

    /** {@link #copyLines(int, int)} over the lines of {@code shown} (a state of this document). */
    public synchronized String copyLines(State shown, int firstLine, int lastLine) {
        StringBuilder copy = new StringBuilder();
        for (int line = Math.max(0, firstLine); line <= Math.min(lastLine, shown.lineCount - 1); line++) {
            int start = shown.lineStart(line);
            int end = line + 1 < shown.lineCount ? shown.lineStart(line + 1) : shown.charCount;
            if (end > start && shown.isAddedBreak(end - 1)) {
                end--; // the document added this break: no character of the text
            }
            int length = end - start;
            if (copy.length() + length + COPY_LINE_SEPARATOR.length() > MAX_COPY_CHARS) {
                LOGGER.warn("Copy of lines {} to {} cut at line {}: more than {} characters", firstLine, lastLine,
                        line, MAX_COPY_CHARS);
                break;
            }
            copy.append(copyText(text(start, length))).append(COPY_LINE_SEPARATOR);
        }
        return copy.toString();
    }

    /**
     * The text of a line as the legacy viewer copied it: {@code '\n'} and
     * {@code '\r'} as spaces, as its rows showed them
     * ({@code ATextViewer.java:235}), every other character as it is (the
     * copy took the text of the row model, not what the table drew,
     * {@code ATextViewer.java:265-269}).
     */
    public static String copyText(String text) {
        return text.replace('\n', ' ').replace('\r', ' ');
    }

    /**
     * Offset in the parsed text of document offset {@code offset}: the line
     * breaks the document added before it are not counted.
     */
    public long textOffset(int offset) {
        return state.textOffset(offset);
    }

    /** Number of line breaks the document added to the text. */
    public int addedBreakCount() {
        return state.addedBreakCount;
    }

    /**
     * The parsed text between document offsets {@code start} and {@code end},
     * without the line breaks the document added: the characters the parser
     * gave.
     */
    public synchronized String parsedText(int start, int end) {
        State current = state;
        String text = text(start, end - start);
        int first = Arrays.binarySearch(current.addedBreaks, 0, current.addedBreakCount, start);
        first = first >= 0 ? first : -first - 1;
        if (first >= current.addedBreakCount || current.addedBreaks[first] >= end) {
            return text;
        }
        StringBuilder parsed = new StringBuilder(text.length());
        int from = 0;
        for (int b = first; b < current.addedBreakCount && current.addedBreaks[b] < end; b++) {
            parsed.append(text, from, current.addedBreaks[b] - start);
            from = current.addedBreaks[b] - start + 1;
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
        return (c < 0x20 && c != '\t') || (c >= 0x7F && c <= 0x9F) || c == ' ' || c == ' ';
    }

    /** Under the monitor. */
    private int lineEnd(State shown, int line) {
        int start = shown.lineStart(line);
        int end = line + 1 < shown.lineCount ? shown.lineStart(line + 1) : shown.charCount;
        if (end > start && charAt(end - 1) == '\n') {
            end--;
            if (end > start && charAt(end - 1) == '\r') {
                end--;
            }
        }
        return end;
    }

    /** Under the monitor. */
    private char charAt(int offset) {
        char[] page = page(offset / PAGE_CHARS);
        int index = offset % PAGE_CHARS;
        return index < page.length ? page[index] : ' ';
    }

    /**
     * The characters of page {@code index} the latest state has. A page read
     * while it was the last, partial one is read again once the document grew
     * past it. Under the monitor.
     */
    private char[] page(int index) {
        int start = index * PAGE_CHARS;
        int count = Math.max(0, Math.min(PAGE_CHARS, state.charCount - start));
        char[] page = pages.get(index);
        if (page != null && page.length >= count) {
            return page;
        }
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
        return state.hitCount;
    }

    /** Document offset where hit {@code hit} (its whole fragment) starts. */
    public int hitStart(int hit) {
        return state.hitStart(hit);
    }

    /** Document offset where hit {@code hit} ends (exclusive). */
    public int hitEnd(int hit) {
        return state.hitEnd(hit);
    }

    /** Offset of hit {@code hit} in the parsed text (without the added line breaks). */
    public long hitTextOffset(int hit) {
        return state.hitTextOffset(hit);
    }

    /** The fragment of hit {@code hit} as one line: line breaks and control characters as spaces. */
    public synchronized String hitText(int hit) {
        State current = state;
        int start = current.hitStart(hit);
        return displayText(text(start, current.hitEnd(hit) - start));
    }

    /** Number of kept matches (scoring token groups), in document order. */
    public int matchCount() {
        return state.matchCount;
    }

    public int matchStart(int match) {
        return state.matchStart(match);
    }

    public int matchEnd(int match) {
        return state.matchEnd(match);
    }

    /** Index of the first match that ends after {@code offset}, or {@link #matchCount()}. */
    public int firstMatchEndingAfter(int offset) {
        return state.firstMatchEndingAfter(offset);
    }

    /** Index of the hit holding document offset {@code offset}, or -1. */
    public int hitAt(int offset) {
        return state.hitAt(offset);
    }

    // ------------------------------------------------------------------
    // current hit and growth (UI thread)

    /** The current hit (the first one once it arrived, legacy auto-selection), or -1 without hits. */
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

    /**
     * Calls {@code listener} on the UI thread with the latest state whenever
     * the document grew (more text, hits, or the end of the parse). A state
     * may arrive that is not newer than the one the listener shows already:
     * compare {@link State#version()}. UI thread.
     */
    public void addGrowthListener(Consumer<State> listener) {
        growthListeners.add(listener);
    }

    /** UI thread. */
    public void removeGrowthListener(Consumer<State> listener) {
        growthListeners.remove(listener);
    }

    /** Publishes the state of the builder and announces it to the UI thread, one notification at a time. */
    private void publish(State next) {
        state = next;
        if (uiExecutor != null && uiPosted.compareAndSet(false, true)) {
            try {
                uiExecutor.execute(this::grownOnUi);
            } catch (RuntimeException e) {
                // the display is gone: nobody shows the document any more
                uiPosted.set(false);
                LOGGER.debug("Could not announce the growth of the text to the viewers: {}", e.toString());
            }
        }
    }

    /** UI thread: the viewers move to the latest state, then the first hit becomes current once it is there. */
    private void grownOnUi() {
        uiPosted.set(false);
        State current = state;
        for (Consumer<State> listener : List.copyOf(growthListeners)) {
            try {
                listener.accept(current);
            } catch (RuntimeException e) {
                LOGGER.warn("Text growth listener failed", e);
            }
        }
        if (!firstHitSelected && currentHit < 0 && current.hitCount > 0) {
            firstHitSelected = true;
            setCurrentHit(0);
        }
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

    /**
     * Gives back the reference of the creator (once; later calls do nothing).
     * A parse still writing the document stops at its next block
     * ({@link #isAbandoned()}).
     */
    @Override
    public void close() {
        if (ownerReleased.compareAndSet(false, true)) {
            release();
        }
    }

    /** Whether the creator gave back its reference: nobody waits for more text. */
    public boolean isAbandoned() {
        return ownerReleased.get();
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
     * What a document holds at one moment of its parse: its text, lines, hits
     * and matches so far. Immutable and safe on any thread: it reads the
     * append-only arrays of the builder only below its own counts, published
     * after the text they describe was written to the file.
     */
    public static final class State {

        static final State EMPTY = new State(0, 0, 0, new long[] { 0 }, 1, new long[0], new int[0], new int[0], 0,
                new int[0], new int[0], 0, new int[0], 0, true, false, false);

        private final long version;
        final int charCount;
        final long textLength;
        private final long[] lineStarts;
        final int lineCount;
        private final long[] hitTextStarts;
        private final int[] hitStarts;
        private final int[] hitEnds;
        final int hitCount;
        private final int[] matchStarts;
        private final int[] matchEnds;
        final int matchCount;
        final int[] addedBreaks;
        final int addedBreakCount;
        final boolean complete;
        final boolean canceled;
        final boolean truncated;

        State(long version, int charCount, long textLength, long[] lineStarts, int lineCount, long[] hitTextStarts,
                int[] hitStarts, int[] hitEnds, int hitCount, int[] matchStarts, int[] matchEnds, int matchCount,
                int[] addedBreaks, int addedBreakCount, boolean complete, boolean canceled, boolean truncated) {
            this.version = version;
            this.charCount = charCount;
            this.textLength = textLength;
            this.lineStarts = lineStarts;
            this.lineCount = lineCount;
            this.hitTextStarts = hitTextStarts;
            this.hitStarts = hitStarts;
            this.hitEnds = hitEnds;
            this.hitCount = hitCount;
            this.matchStarts = matchStarts;
            this.matchEnds = matchEnds;
            this.matchCount = matchCount;
            this.addedBreaks = addedBreaks;
            this.addedBreakCount = addedBreakCount;
            this.complete = complete;
            this.canceled = canceled;
            this.truncated = truncated;
        }

        /** This state marked as the end of the parse, as {@code newVersion}. */
        State completed(long newVersion, boolean wasCanceled) {
            return new State(newVersion, charCount, textLength, lineStarts, lineCount, hitTextStarts, hitStarts,
                    hitEnds, hitCount, matchStarts, matchEnds, matchCount, addedBreaks, addedBreakCount, true,
                    wasCanceled, truncated);
        }

        /** Grows with every published state of a document: a higher version holds more. */
        public long version() {
            return version;
        }

        /** Number of characters (the text plus the added line breaks). */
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
            return (int) lineStarts[Objects.checkIndex(line, lineCount)];
        }

        /** The line holding document offset {@code offset} (the last line for {@link #charCount()}). */
        public int lineAtOffset(int offset) {
            int index = Arrays.binarySearch(lineStarts, 0, lineCount, offset);
            if (index >= 0) {
                return index;
            }
            return Math.max(0, -index - 2);
        }

        /** Offset in the parsed text of document offset {@code offset} (the added breaks before it not counted). */
        public long textOffset(int offset) {
            int index = Arrays.binarySearch(addedBreaks, 0, addedBreakCount, offset);
            int before = index >= 0 ? index : -index - 1;
            return (long) offset - before;
        }

        /** Number of line breaks the document added to the text. */
        public int addedBreakCount() {
            return addedBreakCount;
        }

        /** Whether the character at document offset {@code offset} is a line break the document added. */
        public boolean isAddedBreak(int offset) {
            return Arrays.binarySearch(addedBreaks, 0, addedBreakCount, offset) >= 0;
        }

        /** Number of hits. */
        public int hitCount() {
            return hitCount;
        }

        /** Document offset where hit {@code hit} (its whole fragment) starts. */
        public int hitStart(int hit) {
            return hitStarts[Objects.checkIndex(hit, hitCount)];
        }

        /** Document offset where hit {@code hit} ends (exclusive). */
        public int hitEnd(int hit) {
            return hitEnds[Objects.checkIndex(hit, hitCount)];
        }

        /** Offset of hit {@code hit} in the parsed text. */
        public long hitTextOffset(int hit) {
            return hitTextStarts[Objects.checkIndex(hit, hitCount)];
        }

        /** Index of the hit holding document offset {@code offset}, or -1. */
        public int hitAt(int offset) {
            int index = Arrays.binarySearch(hitStarts, 0, hitCount, offset);
            int hit = index >= 0 ? index : -index - 2;
            return hit >= 0 && offset < hitEnds[hit] ? hit : -1;
        }

        /** Number of kept matches (scoring token groups), in document order. */
        public int matchCount() {
            return matchCount;
        }

        public int matchStart(int match) {
            return matchStarts[Objects.checkIndex(match, matchCount)];
        }

        public int matchEnd(int match) {
            return matchEnds[Objects.checkIndex(match, matchCount)];
        }

        /** Index of the first match that ends after {@code offset}, or {@link #matchCount()}. */
        public int firstMatchEndingAfter(int offset) {
            int low = 0;
            int high = matchCount;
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

        /** Whether the parse ended: no state comes after this one. */
        public boolean isComplete() {
            return complete;
        }

        /** Whether the parse stopped before the end of the text. */
        public boolean isCanceled() {
            return canceled;
        }

        /** Whether the text was cut because it does not fit in a document. */
        public boolean isTruncated() {
            return truncated;
        }

        @Override
        public String toString() {
            return "State[v" + version + ", " + charCount + " chars, " + lineCount + " lines, " + hitCount //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    + " hits" + (complete ? (canceled ? ", canceled" : ", complete") : "") + "]"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        }
    }

    // ------------------------------------------------------------------

    /**
     * Writes a document block by block (the parse of {@link TextParseJob}),
     * publishing a {@link State} after each block. Not thread-safe; the
     * document exists from the start ({@link #document()}). {@link #abort()}
     * deletes the file of a document nobody got.
     */
    public static final class Builder implements Closeable {

        /** Largest document: offsets of the SWT text widget are {@code int}s. */
        static final long MAX_DOC_LENGTH = Integer.MAX_VALUE - 64L * 1024 * 1024;

        private final TextDocument document;
        private final Path file;
        private final FileChannel channel;
        private final CharBuffer out = CharBuffer.allocate(64 * 1024);
        private final ByteBuffer bytes = ByteBuffer.allocate(out.capacity() * 2);
        private long version;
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

        private Builder(Path file, FileChannel channel, Executor uiExecutor) {
            this.file = file;
            this.channel = channel;
            // the creator's reference and this builder's, given back once built
            this.document = new TextDocument(file, channel, uiExecutor, 2,
                    new State(0, 0, 0, lineStarts, 1, hitTextStarts, hitStarts, hitEnds, 0, new int[0], new int[0], 0,
                            new int[0], 0, false, false, false));
        }

        /**
         * The document being written: it shows the blocks appended so far. The
         * caller owns the creator's reference ({@link TextDocument#close()}).
         */
        public TextDocument document() {
            return document;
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

        /** Whether the document was built (or aborted): the builder must not be used any more. */
        public boolean isBuilt() {
            return built;
        }

        /**
         * Appends a block of the text with its fragments (in text order,
         * covering the block), keeps their hits, up to
         * {@link LuceneHitCollector#MAX_HITS} for the whole document, and
         * publishes the new state.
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
            publish(false, false);
            return !truncated;
        }

        /**
         * Appends {@code notice} on a line of its own after the text (the
         * notice of a cut text), outside the text: no hit, no match, not
         * counted in {@link #textLength()}. Published with the next state.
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
                    // new arrays: the published states keep reading the old ones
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
                // a new array: the published states keep reading the old one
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

        /** Writes what is pending to the file, then makes the text so far visible as a new state. */
        private void publish(boolean complete, boolean canceled) throws IOException {
            if (channel != null) {
                flush();
            }
            document.publish(new State(++version, (int) docLength, textLength, lineStarts, lineCount, hitTextStarts,
                    hitStarts, hitEnds, hitCount, matchStarts.array(), matchEnds.array(), matchStarts.size(),
                    addedBreaks.array(), addedBreaks.size(), complete, canceled, truncated));
        }

        /**
         * Ends the document and publishes its last state; the builder must not
         * be used any more.
         *
         * @param canceled whether the parse stopped before the end of the text
         * @return the document (the caller still owns the creator's reference)
         */
        public TextDocument build(boolean canceled) throws IOException {
            if (built) {
                throw new IllegalStateException("The text document was already built"); //$NON-NLS-1$
            }
            try {
                if (document.uiExecutor == null && hitCount > 0) {
                    // no UI thread to select the first hit when it arrives
                    document.currentHit = 0;
                }
                publish(true, canceled);
            } catch (IOException | RuntimeException e) {
                endWithLastBlock();
                throw e;
            } finally {
                built = true;
                document.release(); // the builder's reference
            }
            return document;
        }

        /**
         * Ends the document of a parse that failed after the document was
         * handed out: it keeps the text published until then, marked as
         * canceled. Never throws.
         */
        public void buildAfterFailure() {
            if (built) {
                return;
            }
            try {
                publish(true, true);
            } catch (IOException | RuntimeException e) {
                LOGGER.debug("Could not write the end of the text of the viewer: {}", e.toString());
                endWithLastBlock();
            } finally {
                built = true;
                document.release(); // the builder's reference
            }
        }

        /** The characters not written are lost: the last published block ends the document, as canceled. */
        private void endWithLastBlock() {
            document.publish(document.state.completed(++version, true));
        }

        /** Deletes the file of a document that nobody got (the builder's and the creator's references go). */
        public void abort() {
            if (built) {
                return;
            }
            built = true;
            document.release();
            document.close();
        }

        @Override
        public void close() {
            abort();
        }
    }
}
