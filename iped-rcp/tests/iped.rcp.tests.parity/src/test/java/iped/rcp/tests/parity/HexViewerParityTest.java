package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import org.exbin.deltahex.CodeAreaUtils;
import org.exbin.deltahex.HexCharactersCase;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.app.ui.viewers.HexSearcherImpl;
import iped.io.SeekableInputStream;
import iped.rcp.tests.parity.RcpToolkitFreeBytecodeTest.ScannedClass;
import iped.rcp.viewers.hex.HexCanvas.ScrollMap;
import iped.rcp.viewers.hex.HexDataSource;
import iped.rcp.viewers.hex.HexSearchJob;
import iped.rcp.viewers.hex.HexSearchJob.Algorithm;
import iped.rcp.viewers.hex.HexSearchJob.Match;
import iped.rcp.viewers.hex.HexSettings;
import iped.rcp.viewers.hex.HexSettings.CodeType;
import iped.rcp.viewers.hex.HexSettings.NumberFormat;

/**
 * T130 (inventory VW-02; FR-011/FR-031) — the SWT hex viewer against the
 * legacy {@code HexViewerPlus} and {@code HexSearcherImpl}, headless, on
 * synthetic data only (no case, no item content, so it runs in this JVM):
 * <ul>
 * <li><b>search</b>: on a fixed set of contents (seeded random bytes with the
 * terms planted around the 4 KiB buffer edges and at the end),
 * {@link Algorithm#search} finds the same matches — positions, lengths and
 * order — as the loop of the legacy {@code GetResultsSearch.doInBackground}
 * ({@code HexSearcherImpl.java:96-262}, transcribed below) running the
 * legacy KMP itself ({@link HexSearcherImpl#searchBytes}, from the
 * {@code iped-app} jar): text terms in UTF-8, UTF-16LE, ISO-8859-1 and
 * windows-1252 and hexadecimal terms, from the start or from a cursor, all
 * matches or up to N, case sensitive or not, canceled or not;</li>
 * <li><b>KMP</b>: the same matches and partial match tables as the legacy
 * one on random words;</li>
 * <li><b>4 GiB and more</b>: {@link HexDataSource} reads the right bytes
 * anywhere in a virtual 5 GiB content keeping at most 2000 pages of 4 KiB, and
 * shows {@code READ ERROR!} after a failed read; {@link ScrollMap} fits lines
 * beyond {@code int} into the scroll bar and reaches the last line;</li>
 * <li><b>formats</b>: codes, "copy hexadecimal" text, line numbers and header
 * equal to the DeltaHex {@code CodeAreaUtils}; the position and selection
 * bars as the legacy {@code String.format}; the unprintable characters as
 * DeltaHex {@code buildUnprintableCharactersMapping};</li>
 * <li><b>no DeltaHex</b>: no class of the RCP refers to
 * {@code org.exbin.deltahex} (T130 Aceite);</li>
 * <li><b>labels</b>: the hex viewer reuses legacy keys present in the six
 * catalogs.</li>
 * </ul>
 * The SWTBot {@code HexViewerTest} checks the viewer itself (Ctrl+F/G/C on the
 * canvas, dialogs, a 5 GiB content in the canvas).
 */
class HexViewerParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(HexViewerParityTest.class);

    private static final int BUFFER = HexSearchJob.BUFFER_LENGTH;

    // ------------------------------------------------------------------------
    // search: same matches as the legacy loop with the legacy KMP
    // ------------------------------------------------------------------------

    @Nested
    class SearchPositions {

        /** Sizes around the buffer edges, an empty content and a multi-buffer one. */
        private final int[] sizes = { 0, 1, 7, BUFFER - 1, BUFFER, BUFFER + 1, 2 * BUFFER + 5, 3 * BUFFER + 17,
                16 * BUFFER + 3 };
        private final List<String> charsets = List.of("UTF-8", "UTF-16LE", "ISO-8859-1", "windows-1252");
        private final List<String> textTerms = List.of("IPED", "ação", "Hex Viewer", "aAa", "zz");
        private final List<String> hexTerms = List.of("DEADBEEF", "de ad", "0d0a", "f", "00 00", "41");
        private final int[] maxHits = { HexSearchJob.MAX_TERMS, 1, 2, 5 };

        @Test
        void textSearchFindsTheLegacyPositionsInEachCharset() throws IOException {
            long searches = 0;
            long matches = 0;
            int charsetsSearched = 0;
            for (String name : charsets) {
                if (!Charset.isSupported(name)) {
                    LOGGER.warn("T130 text search parity: charset {} is not available in this JVM", name);
                    continue;
                }
                charsetsSearched++;
                Charset charset = Charset.forName(name);
                for (int size : sizes) {
                    byte[] content = content(size, name.hashCode(), plants(textTerms, charset));
                    for (String term : textTerms) {
                        for (boolean ignoreCase : new boolean[] { false, true }) {
                            for (long offset : offsets(size)) {
                                for (int max : maxHits) {
                                    matches += compare(content, charset, term, offset, true, ignoreCase, max, -1);
                                    searches++;
                                }
                            }
                        }
                    }
                }
            }
            LOGGER.info("T130 text search parity: {} searches, {} matches equal to the legacy loop", searches,
                    matches);
            assertTrue(charsetsSearched >= 3, "UTF-8, UTF-16LE and ISO-8859-1 are standard charsets");
            assertTrue(matches > 1000, "the fixed set must produce matches, found " + matches);
        }

        @Test
        void hexSearchFindsTheLegacyPositions() throws IOException {
            List<byte[]> plants = new ArrayList<>();
            for (String term : hexTerms) {
                plants.add(Algorithm.hexStringToByteArray(term));
            }
            long searches = 0;
            long matches = 0;
            for (int size : sizes) {
                byte[] content = content(size, 16, plants);
                for (String term : hexTerms) {
                    for (long offset : offsets(size)) {
                        for (int max : maxHits) {
                            // the case option has no effect on a hexadecimal search
                            matches += compare(content, StandardCharsets.UTF_8, term, offset, false, true, max, -1);
                            searches++;
                        }
                    }
                }
            }
            LOGGER.info("T130 hex search parity: {} searches, {} matches equal to the legacy loop", searches,
                    matches);
            assertTrue(matches > 1000, "the fixed set must produce matches, found " + matches);
        }

        @Test
        void hexTermsKeepTheLegacyBufferWindow() throws IOException {
            // the window of each buffer counts the digits of a hexadecimal term:
            // a match just after a buffer edge is found by two buffers, as in
            // the legacy viewer
            byte[] content = new byte[3 * BUFFER];
            byte[] needle = Algorithm.hexStringToByteArray("CAFEBABE");
            System.arraycopy(needle, 0, content, BUFFER + 1, needle.length);
            List<Match> found = Algorithm.search(new MemoryStream(content), StandardCharsets.UTF_8,
                    Set.of("CAFEBABE"), 0, false, false, HexSearchJob.MAX_TERMS, HexSearchJob.Monitor.NONE);
            assertEquals(legacy(content, StandardCharsets.UTF_8, "CAFEBABE", 0, false, false, HexSearchJob.MAX_TERMS,
                    -1), found);
            assertEquals(List.of(new Match(BUFFER + 1, 4), new Match(BUFFER + 1, 4)), found);
        }

        @Test
        void searchStopsAtTheLegacyLimitOfMatches() throws IOException {
            // one match per byte: the search stops at MAX_TERMS (legacy "all")
            byte[] zeros = new byte[3 << 20];
            for (String term : List.of("00", "00 00")) {
                List<Match> found = Algorithm.search(new MemoryStream(zeros), StandardCharsets.UTF_8, Set.of(term), 0,
                        false, false, HexSearchJob.MAX_TERMS, HexSearchJob.Monitor.NONE);
                assertEquals(HexSearchJob.MAX_TERMS, found.size());
                assertEquals(legacy(zeros, StandardCharsets.UTF_8, term, 0, false, false, HexSearchJob.MAX_TERMS, -1),
                        found);
            }
        }

        @Test
        void aCanceledSearchKeepsTheMatchesFoundSoFar() throws IOException {
            byte[] content = content(16 * BUFFER + 3, 7, plants(textTerms, StandardCharsets.UTF_8));
            byte[] iped = "IPED".getBytes(StandardCharsets.US_ASCII);
            for (int at : new int[] { 100, BUFFER + 100, 2 * BUFFER + 100, 6 * BUFFER + 100 }) {
                System.arraycopy(iped, 0, content, at, iped.length);
            }
            for (int buffers : new int[] { 1, 2, 5 }) {
                AtomicInteger progress = new AtomicInteger();
                List<Match> found = Algorithm.search(new MemoryStream(content), StandardCharsets.UTF_8,
                        Set.of("IPED"), 0, true, true, HexSearchJob.MAX_TERMS, new HexSearchJob.Monitor() {
                            @Override
                            public boolean isCanceled() {
                                return progress.get() >= buffers;
                            }

                            @Override
                            public void progress(long position, long size, int hits, long timeLeftMillis) {
                                progress.incrementAndGet();
                            }
                        });
                List<Match> expected = legacy(content, StandardCharsets.UTF_8, "IPED", 0, true, true,
                        HexSearchJob.MAX_TERMS, buffers);
                assertEquals(expected, found, "canceled after " + buffers + " buffers");
                assertFalse(found.isEmpty(), "the first buffers have planted matches");
                assertEquals(buffers, progress.get(), "one progress call per buffer");
            }
        }

        @Test
        void theTimeLeftKeepsTheLegacyFormat() {
            for (long millis : new long[] { 0, 999, 1_000, 59_999, 3_723_000, 359_999_000L, 3_600_000_000L }) {
                assertEquals(legacyFormatTime(millis), Algorithm.formatTime(millis), "time " + millis);
            }
            assertEquals("99:59:59", Algorithm.formatTime(359_999_000L));
            assertEquals("01:02:03", Algorithm.formatTime(3_723_000));
        }

        /** Searches with the algorithm and with the legacy loop, asserts the same matches and returns how many. */
        private int compare(byte[] content, Charset charset, String term, long offset, boolean text,
                boolean ignoreCase, int max, int cancelAfter) throws IOException {
            List<Match> found = Algorithm.search(new MemoryStream(content), charset, Set.of(term), offset, text,
                    ignoreCase, max, HexSearchJob.Monitor.NONE);
            List<Match> expected = legacy(content, charset, term, offset, text, ignoreCase, max, cancelAfter);
            assertEquals(expected, found, () -> String.format(Locale.ROOT,
                    "%s term \"%s\" in %s, %d bytes, from %d, ignore case %s, at most %d", text ? "text" : "hex",
                    term, charset, content.length, offset, ignoreCase, max));
            return found.size();
        }

        private List<byte[]> plants(List<String> terms, Charset charset) {
            List<byte[]> plants = new ArrayList<>();
            for (String term : terms) {
                plants.add(term.getBytes(charset));
                plants.add(term.toUpperCase(Locale.ROOT).getBytes(charset));
                plants.add(term.toLowerCase(Locale.ROOT).getBytes(charset));
            }
            return plants;
        }
    }

    /** Offsets of the fixed set: the start, the cursor around a buffer edge, the middle and the end. */
    private static long[] offsets(int size) {
        return new long[] { 0, 1, BUFFER - 3, BUFFER, size / 2, size };
    }

    /**
     * A fixed content: random bytes of {@code seed}, half of them from an
     * alphabet of letters and control bytes, with each plant written across
     * the buffer edges, in the middle and at the end.
     */
    private static byte[] content(int size, long seed, List<byte[]> plants) {
        Random random = new Random(seed * 31 + size);
        byte[] alphabet = "aAzZ iIpPeEdD\r\n\0çã".getBytes(StandardCharsets.ISO_8859_1);
        byte[] content = new byte[size];
        for (int i = 0; i < size; i++) {
            content[i] = random.nextBoolean() ? alphabet[random.nextInt(alphabet.length)] : (byte) random.nextInt();
        }
        int[] anchors = { 0, BUFFER - 1, BUFFER, 2 * BUFFER - 2, 2 * BUFFER + 1, 3 * BUFFER, size / 2, size };
        int turn = 0;
        for (byte[] plant : plants) {
            for (int anchor : anchors) {
                // the plant starts before the anchor (it straddles an edge) or at it
                int at = anchor - (turn++ % (plant.length + 1));
                if (at >= 0 && at + plant.length <= size) {
                    System.arraycopy(plant, 0, content, at, plant.length);
                }
            }
        }
        return content;
    }

    /**
     * The loop of the legacy {@code HexSearcherImpl.GetResultsSearch.doInBackground}
     * ({@code HexSearcherImpl.java:96-262}) with the legacy KMP
     * ({@link HexSearcherImpl#searchBytes}) and its sort, without the
     * progress window; {@code cancelAfter} buffers stand for the cancel
     * button (-1: never).
     */
    private static List<Match> legacy(byte[] content, Charset charset, String term, long offset, boolean searchString,
            boolean ignoreCaseSearch, int maxHits, int cancelAfter) throws IOException {
        int maxTerms = 10000;
        SeekableInputStream data = new MemoryStream(content);
        long dataSize = data.size();
        boolean interromper = false;
        List<Match> hitsEncontrados = new ArrayList<>();
        long posicao = offset;
        byte[] bufferTexto;
        int maxTermLength = -1;
        int bufferLength = 4 * 1024;
        Set<String> palavras = new HashSet<>();
        palavras.add(term);
        for (String texto : palavras) {
            if (maxTermLength < texto.length()) {
                maxTermLength = texto.length();
            }
        }
        if (maxTermLength > bufferLength) {
            bufferLength = maxTermLength;
        }
        byte[] buffer = new byte[bufferLength + maxTermLength];
        int tempLength;
        int buffers = 0;

        SEARCH: while (posicao < dataSize - bufferLength) {
            tempLength = bufferLength + maxTermLength;
            data.seek(posicao);
            int n = data.readNBytes(buffer, 0, tempLength);
            for (String texto : palavras) {
                if (n > 0) {
                    bufferTexto = searchString ? texto.getBytes(charset) : legacyHexStringToByteArray(texto);
                    List<Integer> hitsKMP = HexSearcherImpl.searchBytes(bufferTexto, buffer,
                            bufferLength + texto.length() - 1, searchString && ignoreCaseSearch);
                    for (int off : hitsKMP) {
                        Match match = new Match(posicao + off, searchString ? texto.length() : bufferTexto.length);
                        if (hitsEncontrados.size() != maxTerms) {
                            hitsEncontrados.add(match);
                        }
                        if (hitsEncontrados.size() == maxHits) {
                            interromper = true;
                            break SEARCH;
                        }
                    }
                }
            }
            posicao += bufferLength;
            if (cancelAfter >= 0 && ++buffers >= cancelAfter) {
                interromper = true;
                break;
            }
        }

        tempLength = (int) (dataSize - posicao);
        LEFT: if (!interromper && tempLength > 0) {
            data.seek(posicao);
            int n = data.readNBytes(buffer, 0, tempLength);
            if (n > 0) {
                for (String texto : palavras) {
                    bufferTexto = searchString ? texto.getBytes(charset) : legacyHexStringToByteArray(texto);
                    List<Integer> hitsKMP = HexSearcherImpl.searchBytes(bufferTexto, buffer, tempLength,
                            searchString && ignoreCaseSearch);
                    for (int off : hitsKMP) {
                        Match match = new Match(posicao + off, searchString ? texto.length() : bufferTexto.length);
                        if (hitsEncontrados.size() != maxTerms) {
                            hitsEncontrados.add(match);
                        }
                        if (hitsEncontrados.size() == maxHits) {
                            break LEFT;
                        }
                    }
                }
            }
        }
        // legacy SearchMatchComparator (Collections.sort is stable)
        hitsEncontrados.sort((a, b) -> Long.valueOf(a.position()).compareTo(Long.valueOf(b.position())));
        return hitsEncontrados;
    }

    /** Legacy {@code GetResultsSearch.hexStringToByteArray} (an instance method, transcribed). */
    private static byte[] legacyHexStringToByteArray(String s) {
        s = s.replace(" ", "");
        if (s.length() % 2 != 0) {
            s = "0" + s;
        }
        int len = s.length();
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            data[i / 2] = (byte) ((Character.digit(s.charAt(i), 16) << 4) + Character.digit(s.charAt(i + 1), 16));
        }
        return data;
    }

    /** Legacy {@code GetResultsSearch.formatTime} (private, transcribed). */
    private static String legacyFormatTime(long time) {
        time /= 1000;
        long t1 = time / 3600;
        long t2 = ((time % 3600) / 60);
        long t3 = time % 60;
        String s1 = (t1 < 10) ? ("0" + t1) : t1 + "";
        String s2 = (t2 < 10) ? ("0" + t2) : t2 + "";
        String s3 = (t3 < 10) ? ("0" + t3) : t3 + "";
        return s1 + ":" + s2 + ":" + s3;
    }

    // ------------------------------------------------------------------------
    // KMP
    // ------------------------------------------------------------------------

    @Nested
    class Kmp {

        @Test
        void sameMatchesAndTablesAsTheLegacyKmp() {
            Random random = new Random(2382245);
            byte[] alphabet = { 'a', 'b', 'A', 'B', 0, (byte) 0xFF, (byte) 0xE9, (byte) 0xC9 };
            int compared = 0;
            for (int i = 0; i < 5000; i++) {
                byte[] word = randomBytes(random, alphabet, 1 + random.nextInt(i % 7 == 0 ? 40 : 6));
                byte[] sentence = randomBytes(random, alphabet, random.nextInt(400));
                if (i % 5 == 0 && sentence.length > word.length) {
                    // a word made of repeats of its own prefix (the hard case of the table)
                    System.arraycopy(word, 0, sentence, random.nextInt(sentence.length - word.length + 1),
                            word.length);
                }
                int length = sentence.length == 0 ? 0 : random.nextInt(sentence.length + 1);
                assertEquals(HexSearcherImpl.createPartialMatchTable(word), Algorithm.createPartialMatchTable(word),
                        () -> "table of " + Arrays.toString(word));
                for (boolean ignoreCase : new boolean[] { false, true }) {
                    assertEquals(HexSearcherImpl.searchBytes(word, sentence, length, ignoreCase),
                            Algorithm.searchBytes(word, sentence, length, ignoreCase),
                            () -> Arrays.toString(word) + " in " + Arrays.toString(sentence) + " up to " + length);
                    compared++;
                }
            }
            for (String word : List.of("aaaa", "abab", "aabaa", "abcabd", "AaA")) {
                byte[] bytes = word.getBytes(StandardCharsets.US_ASCII);
                byte[] sentence = "aaaaabababaabaaabcabdAaAaaA".getBytes(StandardCharsets.US_ASCII);
                for (boolean ignoreCase : new boolean[] { false, true }) {
                    assertEquals(HexSearcherImpl.searchBytes(bytes, sentence, sentence.length, ignoreCase),
                            Algorithm.searchBytes(bytes, sentence, sentence.length, ignoreCase), word);
                }
            }
            LOGGER.info("T130 KMP parity: {} searches equal to the legacy KMP", compared);
        }

        private byte[] randomBytes(Random random, byte[] alphabet, int length) {
            byte[] bytes = new byte[length];
            for (int i = 0; i < length; i++) {
                bytes[i] = alphabet[random.nextInt(alphabet.length)];
            }
            return bytes;
        }
    }

    // ------------------------------------------------------------------------
    // contents of 4 GiB and more
    // ------------------------------------------------------------------------

    @Nested
    class HugeContent {

        private static final long SIZE = 5L << 30;

        @Test
        void anyPositionOfFiveGigabytesIsReadWithBoundedMemory() throws IOException {
            VirtualStream stream = new VirtualStream(SIZE);
            HexDataSource source = new HexDataSource(stream);
            try {
                assertEquals(SIZE, source.size());
                List<Long> positions = new ArrayList<>(List.of(0L, 1L, 4095L, 4096L, (1L << 31) - 1, 1L << 31,
                        (1L << 32) - 1, 1L << 32, (1L << 32) + 1, SIZE - 4097, SIZE - 1));
                Random random = new Random(130);
                for (int i = 0; i < 5000; i++) {
                    positions.add((random.nextLong() >>> 1) % SIZE);
                }
                for (long position : positions) {
                    assertEquals(VirtualStream.valueAt(position), source.byteAt(position), "byte at " + position);
                    assertTrue(source.cachedPages() <= HexDataSource.MAX_PAGES,
                            "the cache holds " + source.cachedPages() + " pages");
                }
                assertEquals(HexDataSource.MAX_PAGES, source.cachedPages(),
                        "more than 2000 pages were read: the cache is full, not larger");
                assertTrue(stream.pagesRead() <= positions.size(), "one page read per new page at most");

                // a line as the canvas reads it, across the 4 GiB boundary
                byte[] line = new byte[32];
                long at = (1L << 32) - 16;
                assertEquals(32, source.read(at, line, 0, 32));
                for (int i = 0; i < 32; i++) {
                    assertEquals((byte) VirtualStream.valueAt(at + i), line[i], "byte at " + (at + i));
                }
                // the last bytes, and nothing after them
                assertEquals(3, source.read(SIZE - 3, line, 0, 32));
                assertEquals(-1, source.byteAt(SIZE));
                assertFalse(source.hasReadError());
            } finally {
                source.close();
            }
            assertTrue(stream.closed, "closing the source closes the stream");
            assertEquals(0, source.cachedPages());
        }

        @Test
        void aFailedReadShowsReadError() throws IOException {
            VirtualStream stream = new VirtualStream(1 << 20);
            stream.failFrom = 70_000;
            HexDataSource source = new HexDataSource(stream);
            AtomicInteger notified = new AtomicInteger();
            source.setReadErrorListener(notified::incrementAndGet);
            assertEquals(VirtualStream.valueAt(10), source.byteAt(10));
            assertFalse(source.hasReadError());

            assertEquals(-1, source.byteAt(80_000));
            assertTrue(source.hasReadError());
            assertEquals(1, notified.get(), "the viewer is told once");
            assertTrue(stream.closed, "the failed stream is released");
            byte[] all = new byte[64];
            int n = source.read(0, all, 0, all.length);
            assertEquals("READ ERROR!", new String(all, 0, n, StandardCharsets.US_ASCII));
            assertEquals(n, source.size());
            source.close();
        }
    }

    @Nested
    class ScrollBar {

        @Test
        void linesBeyondIntFitTheScrollBarAndTheLastLineIsReachable() {
            for (long size : new long[] { 4L << 30, 5L << 30, 64L << 30 }) {
                for (int bytesPerLine : new int[] { 1, 3, 16, 999 }) {
                    // HexCanvas.totalLines: the caret line after the last byte included
                    long lines = size / bytesPerLine + 1;
                    for (int visible : new int[] { 1, 10, 40, 200 }) {
                        ScrollMap map = new ScrollMap(lines, visible);
                        String context = size + " bytes, " + bytesPerLine + " per line, " + visible + " visible";
                        assertTrue(map.maximum() > 0 && map.maximum() <= ScrollMap.MAX, context);
                        assertTrue(map.thumb() >= 1 && map.thumb() <= map.maximum(), context);
                        long maxTop = ScrollMap.maxTop(lines, visible);
                        assertEquals(0, map.top(0), context);
                        assertEquals(maxTop, map.top(map.maximum()), context);
                        if (visible >= map.scale()) {
                            // the end of the scroll bar shows the last page
                            assertEquals(maxTop, map.top(map.maximum() - map.thumb()), context);
                        }
                        long previous = -1;
                        long[] tops = { 0, 1, lines / 3, (1L << 31) + 5, maxTop - 1, maxTop };
                        Arrays.sort(tops);
                        for (long top : tops) {
                            if (top < 0 || top > maxTop) {
                                continue;
                            }
                            int selection = map.selection(top);
                            assertTrue(selection >= 0 && selection <= map.maximum(), context);
                            long back = map.top(selection);
                            assertTrue(back <= top && top - back < map.scale(), context + ", top " + top);
                            assertTrue(back >= previous, context + ": the mapping keeps the order");
                            previous = back;
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // formats
    // ------------------------------------------------------------------------

    @Nested
    class Formats {

        @Test
        void codesAndCopyHexadecimalAreTheDeltaHexOnes() {
            byte[] all = new byte[256];
            for (int i = 0; i < all.length; i++) {
                all[i] = (byte) i;
            }
            for (CodeType type : CodeType.values()) {
                org.exbin.deltahex.CodeType legacy = org.exbin.deltahex.CodeType.valueOf(type.name());
                assertEquals(legacy.getMaxDigits(), type.digits(), type.name());
                for (boolean lower : new boolean[] { false, true }) {
                    HexCharactersCase hexCase = lower ? HexCharactersCase.LOWER : HexCharactersCase.UPPER;
                    // DefaultCodeAreaCommandHandler.CodeDataClipboardData.getTransferData
                    int cell = legacy.getMaxDigits() + 1;
                    char[] expected = new char[all.length * cell - 1];
                    Arrays.fill(expected, ' ');
                    for (int i = 0; i < all.length; i++) {
                        CodeAreaUtils.byteToCharsCode(all[i], legacy, expected, i * cell, hexCase);
                        char[] one = new char[legacy.getMaxDigits()];
                        CodeAreaUtils.byteToCharsCode(all[i], legacy, one, 0, hexCase);
                        assertEquals(new String(one), HexSettings.code(all[i], type, lower));
                    }
                    assertEquals(new String(expected), HexSettings.codeText(all, all.length, type, lower),
                            type + (lower ? " lower" : " upper"));
                }
            }
            assertEquals("", HexSettings.codeText(new byte[0], 0, CodeType.HEXADECIMAL, false));
        }

        @Test
        void lineNumbersAndHeaderAreTheDeltaHexOnes() {
            Random random = new Random(130);
            for (int radix : new int[] { 8, 10, 16 }) {
                for (boolean lower : new boolean[] { false, true }) {
                    for (int i = 0; i < 3000; i++) {
                        long value = i < 300 ? i : (random.nextLong() >>> 1) >>> random.nextInt(63);
                        int width = 1 + random.nextInt(22);
                        char[] expected = new char[width];
                        CodeAreaUtils.longToBaseCode(expected, 0, value, radix, width, true, !lower);
                        assertEquals(new String(expected), HexSettings.position(value, radix, width, lower),
                                value + " in base " + radix + " on " + width);
                    }
                }
            }
            // a header column beyond the digits of a code keeps its lowest digits, as in DeltaHex
            assertEquals("00", HexSettings.position(256, 16, 2, false));
        }

        @Test
        void lineNumbersAreNeverShorterThanTheLegacyOnes() {
            Random random = new Random(1300);
            for (int radix : new int[] { 8, 10, 16 }) {
                for (int i = 0; i < 2000; i++) {
                    long size = i < 100 ? i : (random.nextLong() >>> 1) >>> random.nextInt(63);
                    int legacy = size > 0 ? Math.max(1, (int) Math.ceil(Math.log(size) / Math.log(radix))) : 1;
                    int digits = HexSettings.positionDigits(size, radix);
                    assertTrue(digits >= legacy, size + " in base " + radix);
                    assertEquals(Long.toString(size, radix).length(), digits, size + " in base " + radix);
                }
            }
        }

        @Test
        void barsWriteThePositionAsTheLegacyFormats() {
            for (long value : new long[] { 0, 1, 255, 4096, 1L << 32, (5L << 30) - 1, Long.MAX_VALUE }) {
                assertEquals(String.format(Locale.ROOT, "%s", Long.toBinaryString(value)).toUpperCase(Locale.ROOT),
                        NumberFormat.BINARY.format(value));
                assertEquals(String.format(Locale.ROOT, "%o", value).toUpperCase(Locale.ROOT),
                        NumberFormat.OCTAL.format(value));
                assertEquals(String.format(Locale.ROOT, "%d", value).toUpperCase(Locale.ROOT),
                        NumberFormat.DECIMAL.format(value));
                assertEquals(String.format(Locale.ROOT, "%x", value).toUpperCase(Locale.ROOT),
                        NumberFormat.HEXADECIMAL.format(value));
            }
        }

        @Test
        void unprintableCharactersAreTheDeltaHexOnes() {
            // DefaultCodeAreaPainter.buildUnprintableCharactersMapping
            for (char c = 0; c < 32; c++) {
                char expected = switch (c) {
                    case '\t' -> '»';
                    case '\r' -> '¤';
                    case '\n' -> '¶';
                    default -> (char) (0x2400 + c);
                };
                assertEquals(expected, HexSettings.printable(c, true), "control " + (int) c);
                assertEquals(' ', HexSettings.printable(c, false), "control " + (int) c);
            }
            assertEquals('·', HexSettings.printable(' ', true));
            assertEquals(' ', HexSettings.printable(' ', false));
            assertEquals('°', HexSettings.printable((char) 127, true));
            assertEquals(' ', HexSettings.printable((char) 127, false));
            assertEquals(' ', HexSettings.printable('\u0085', true), "C1 control characters are blank");
            assertEquals('A', HexSettings.printable('A', true));
            assertEquals('ç', HexSettings.printable('ç', false));
        }

        @Test
        void defaultsAreTheLegacyOnes() {
            // HVPSettings: mode 0, codeType 3, positionCodeType 2, backGround 2, formatoNumero 3, cursor 6
            HexSettings settings = HexSettings.defaults();
            assertEquals(HexSettings.ViewMode.DUAL, settings.mode);
            assertEquals(CodeType.HEXADECIMAL, settings.codeType);
            assertEquals(HexSettings.PositionCodeType.HEXADECIMAL, settings.positionCodeType);
            assertEquals(HexSettings.BackgroundMode.STRIPPED, settings.background);
            assertEquals(NumberFormat.HEXADECIMAL, settings.positionFormat);
            assertEquals(HexSettings.CursorShape.DOUBLE_LEFT, settings.cursorShape);
            assertEquals(13, settings.fontSize);
            assertEquals(450, settings.cursorBlink);
            assertEquals(16, settings.bytesPerLine);
            assertTrue(settings.lineBreak && settings.showHeader && settings.showLineNumbers
                    && settings.lineNumberBackground && settings.showPositionBar && settings.showSelectionBar);
            assertFalse(settings.hexLowerCase || settings.showUnprintables || settings.hasCustomColors());
            assertEquals(20, HexSettings.CursorShape.values().length);
            assertEquals(15, HexSettings.ColorKey.values().length);
        }
    }

    // ------------------------------------------------------------------------
    // no DeltaHex in the RCP, labels in the catalogs
    // ------------------------------------------------------------------------

    @Nested
    class Bytecode {

        @Test
        void noRcpClassRefersToDeltaHex() throws IOException {
            List<String> offenders = new ArrayList<>();
            boolean hexViewerScanned = false;
            for (ScannedClass scanned : RcpToolkitFreeBytecodeTest.rcpClasses()) {
                RcpToolkitFreeBytecodeTest.ClassRefs refs = scanned.refs();
                hexViewerScanned |= refs.name().equals("iped/rcp/viewers/hex/HexCanvas");
                boolean deltaHex = refs.types().stream().anyMatch(t -> t.startsWith("org/exbin/deltahex/"))
                        || refs.members().stream().anyMatch(m -> m.startsWith("org/exbin/deltahex/"))
                        || refs.strings().stream().anyMatch(s -> s.contains("org.exbin.deltahex")
                                || s.contains("org/exbin/deltahex"));
                if (deltaHex) {
                    offenders.add(refs.name());
                }
            }
            assertTrue(hexViewerScanned, "the scan must include the SWT hex viewer");
            assertTrue(offenders.isEmpty(), () -> "RCP classes referring to DeltaHex: " + offenders);
        }

        @Test
        void hexViewerLabelsAreLegacyKeysOfTheSixCatalogs() throws IOException {
            Path dir = findLocalizationDir();
            assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
            Set<String> viewerKeys = new TreeSet<>();
            Set<String> desktopKeys = new TreeSet<>();
            for (ScannedClass scanned : RcpToolkitFreeBytecodeTest.rcpClasses()) {
                if (!scanned.refs().name().startsWith("iped/rcp/viewers/hex/")) {
                    continue;
                }
                for (String constant : scanned.refs().strings()) {
                    if (constant.startsWith("HexViewerPlus.") || constant.startsWith("ProgressDialog.")) {
                        viewerKeys.add(constant);
                    } else if (constant.startsWith("HexSearcherImpl.")) {
                        desktopKeys.add(constant);
                    }
                }
            }
            assertTrue(viewerKeys.size() > 50, "labels of the hex viewer: " + viewerKeys);
            assertTrue(desktopKeys.containsAll(List.of("HexSearcherImpl.hit", "HexSearcherImpl.of",
                    "HexSearcherImpl.noHits", "HexSearcherImpl.hits", "HexSearcherImpl.timeLeft")), desktopKeys::toString);
            for (String locale : List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT")) {
                Properties viewer = load(dir.resolve("iped-viewer-messages" + locale + ".properties"));
                Properties desktop = load(dir.resolve("iped-desktop-messages" + locale + ".properties"));
                for (String key : viewerKeys) {
                    String value = viewer.getProperty(key);
                    assertNotNull(value, "missing in iped-viewer-messages" + locale + ": " + key);
                    assertFalse(value.isBlank(), "blank in iped-viewer-messages" + locale + ": " + key);
                }
                for (String key : desktopKeys) {
                    String value = desktop.getProperty(key);
                    assertNotNull(value, "missing in iped-desktop-messages" + locale + ": " + key);
                    // read plain here, formatted by the legacy Messages: the same text
                    assertFalse(value.isBlank() || value.contains("'") || value.contains("{"),
                            "iped-desktop-messages" + locale + ": " + key + " is not format neutral: " + value);
                }
            }
        }

        private Properties load(Path file) throws IOException {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            return properties;
        }

        private Path findLocalizationDir() {
            Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            while (base != null) {
                Path dir = base.resolve("iped-app/resources/localization");
                if (Files.isDirectory(dir)) {
                    return dir;
                }
                base = base.getParent();
            }
            return null;
        }
    }

    // ------------------------------------------------------------------------
    // streams
    // ------------------------------------------------------------------------

    /** A seekable stream over bytes in memory. */
    static final class MemoryStream extends SeekableInputStream {

        private final byte[] content;
        private long position;

        MemoryStream(byte[] content) {
            this.content = content;
        }

        @Override
        public void seek(long pos) {
            position = pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return content.length;
        }

        @Override
        public int read() {
            return position < content.length ? content[(int) position++] & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (len == 0) {
                return 0;
            }
            if (position >= content.length) {
                return -1;
            }
            int n = (int) Math.min(len, content.length - position);
            System.arraycopy(content, (int) position, b, off, n);
            position += n;
            return n;
        }
    }

    /**
     * A content of any size computed from the position (no memory), which
     * counts the reads and can fail from a position on.
     */
    static final class VirtualStream extends SeekableInputStream {

        private final long size;
        private long position;
        private long reads;
        long failFrom = Long.MAX_VALUE;
        boolean closed;

        VirtualStream(long size) {
            this.size = size;
        }

        /** The byte at {@code position}: a hash of all its bits, so that positions 4 GiB apart differ. */
        static int valueAt(long position) {
            return (int) ((position * 0x9E3779B97F4A7C15L) >>> 56);
        }

        long pagesRead() {
            return reads;
        }

        @Override
        public void seek(long pos) {
            position = pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == 1 ? one[0] & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (closed) {
                throw new IOException("closed");
            }
            if (len == 0) {
                return 0;
            }
            if (position >= size) {
                return -1;
            }
            if (position + len > failFrom) {
                throw new IOException("read error at " + position);
            }
            int n = (int) Math.min(len, size - position);
            for (int i = 0; i < n; i++) {
                b[off + i] = (byte) valueAt(position + i);
            }
            position += n;
            reads++;
            return n;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
