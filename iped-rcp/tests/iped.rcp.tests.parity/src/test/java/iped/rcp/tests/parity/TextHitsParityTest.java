package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.highlight.Fragmenter;
import org.apache.lucene.search.highlight.Highlighter;
import org.apache.lucene.search.highlight.QueryScorer;
import org.apache.lucene.search.highlight.SimpleHTMLFormatter;
import org.apache.lucene.search.highlight.TextFragment;
import org.apache.lucene.search.highlight.TokenSources;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.ParseContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.ConfigurationManager;
import iped.engine.core.QueuesProcessingOrder;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.io.ParsingReader;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.ParsingTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.index.IndexTask;
import iped.parsers.fork.ForkParser;
import iped.parsers.standard.StandardParser;
import iped.parsers.util.MetadataUtil;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.text.TextDocument;
import iped.rcp.viewers.text.TextParseJob;
import iped.viewers.ATextViewer;
import iped.viewers.util.LuceneSimpleHTMLEncoder;

/**
 * T129 (inventory VW-01, finding C9) and T116 (inventory VW-17): the text and
 * the hits of the SWT Text and Hits parts ({@link TextParseJob},
 * {@link TextDocument}) against the legacy text viewer, over the case copy.
 *
 * <p>
 * The oracle ({@link LegacyOracle}) is the legacy computation ported as it is:
 * the read loop of {@code TextParser.parseText} (blocks of 1,000,000
 * characters, the blanks at the start of the first one trimmed) and
 * {@code TextHighlighter.getHighlightedFrags} with the legacy formatter,
 * encoder and fragmenter ({@link SimpleHTMLFormatter} with the highlight tags
 * of {@code ATextViewer}, {@link LuceneSimpleHTMLEncoder},
 * {@code TextFragmenter(100)}, {@code getBestTextFragments} without merging,
 * the case analyzer, the {@code content} field). The fragments are taken in
 * fragment order, a hit is a fragment with a score above zero, at most 10,000
 * ({@code TextParser.java:286-336}). The text of each fragment and the
 * offsets of its highlighted terms come from its HTML (tags stripped,
 * entities decoded). For every sampled item the RCP document must hold the
 * same text (without the line breaks it adds), the same hits (count and start
 * offset of each fragment in the text) and the same highlighted terms.
 *
 * <p>
 * The growth (2026-12-08): the document is taken when the parse starts, as the
 * Text and Hits parts take it, and must show after each block the text, hits
 * and highlighted terms the legacy viewer showed after the same block (the
 * rows and hits it inserted block by block, {@code TextParser.java:344-372});
 * the copy of a line is the legacy text of the line with its line break as
 * spaces, followed by CRLF ({@code ATextViewer.java:235,256-275}); and, on an
 * item of several blocks, a Cancel after the first block keeps that block with
 * its hits, as does closing the document, which also stops the parse and
 * deletes the file.
 *
 * <p>
 * The highlight query is the one the RCP gives the viewers: the query of an
 * {@link IPEDSearcher} built from the search text, as
 * {@code SearchService.getHighlight} reads it from the active result set when
 * no facet filter adds terms (legacy
 * {@code UICaseSearchFilterListener.saveHighlightTerms}; the values of a facet,
 * task T096, are {@code FacetHighlightParityTest}). Searches: a
 * term, a phrase, a wildcard ("curinga") and a prefix ("radical": the IPED
 * analyzers have no stemmer, so a search by the stem of a word is a prefix
 * search), each over {@value #SMALL_ITEMS} items of moderate text and one item
 * whose text is longer than the 2,000,000-character cut of the bridged viewer.
 *
 * <p>
 * T116: with external parsing enabled ({@link ForkParser} enabled with a plugin
 * folder), the parse of items of the types the external parser would take
 * (processing queue 0 and a specific parser: {@code StandardParser.java:241})
 * never creates the {@link ForkParser}: the parser of the viewers has the fork
 * disallowed (legacy {@code UICaseDataLoader.java:120-124}), and the text is
 * the one the in-process parse gives.
 *
 * <p>
 * Item content is read in child JVMs whose only case is the copy
 * ({@link ChildJvm}, iped-rcp/CLAUDE.md §4.3). Needs {@code -Dcase.dir} (a
 * disposable copy of the reference case); skipped without it.
 */
class TextHitsParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TextHitsParityTest.class);

    /** Searches of the comparison: term, phrase, wildcard, prefix. */
    static final List<String> SEARCHES = List.of("content:linux", "content:\"free software\"", "content:licen?e",
            "content:licens*");

    /** Items of moderate text compared per search. */
    static final int SMALL_ITEMS = 4;

    /** Longest text of the moderate items. */
    static final long MAX_SMALL_TEXT = 300_000;

    /** The cut of the bridged viewer: the large item of each search has a longer text. */
    static final long BRIDGED_CUT = 2_000_000;

    /** Longest text of the large item (bounds the run). */
    static final long MAX_LARGE_TEXT = 9_000_000;

    /** Results of a search looked at to find the items. */
    static final int MAX_SCANNED = 20_000;

    /** Items of the fork test. */
    static final int FORK_ITEMS = 3;

    /** Largest item of the fork test (bounds the run). */
    static final long MAX_FORK_ITEM_BYTES = 5_000_000;

    private static final long CHILD_TIMEOUT_MINUTES = 15;

    static final String RESULT_LINE = "T129-TEXT-HITS ";
    static final String FORK_LINE = "T116-NO-FORK ";
    static final String SKIP_LINE = "T129-TEXT-SKIP ";
    static final String FAILED_LINE = "T129-TEXT-FAILED ";

    @Test
    void hitsAndTextMatchTheLegacyViewer(@TempDir Path tmp) throws Exception {
        String result = runChild("hits", tmp, RESULT_LINE);
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T129 text and hits: " + result);
    }

    @Test
    void viewersNeverParseInAnExternalProcess(@TempDir Path tmp) throws Exception {
        String result = runChild("fork", tmp, FORK_LINE);
        System.out.println("T116 no external parsing: " + result);
    }

    private static String runChild(String mode, Path tmp, String resultLine) throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the text and hits test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), mode, caseDir,
                tmp.toString());
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        return lineStartingWith(lines, resultLine).map(line -> line.substring(resultLine.length())).orElseThrow(
                () -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: {@code <mode> <case> <tmp>}, mode
     * {@code hits} or {@code fork}. Prints the result line, or the reason to
     * skip; on a failure it prints the failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                Path caseDir = Path.of(args[1]);
                Path tmp = Path.of(args[2]);
                out.println("hits".equals(args[0]) ? compareHits(caseDir, tmp) : parseWithoutFork(caseDir, tmp));
            } catch (Throwable e) {
                LOGGER.error("T129/T116 text comparison failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }
    }

    // ------------------------------------------------------------------
    // T129

    private static String compareHits(Path caseDir, Path tmp) throws Exception {
        ICaseSessionManager manager = new CaseSessionService();
        try {
            CaseSession session = manager.open(List.of(caseDir));
            IPEDMultiSource source = session.getSource();
            Analyzer analyzer = source.getAnalyzer();
            List<String> report = new ArrayList<>();
            int items = 0;
            int hits = 0;
            long longest = 0;
            int mostBlocks = 0;
            int copiedLines = 0;
            int breakLines = 0;
            String canceled = null;
            for (String search : SEARCHES) {
                Query query = new IPEDSearcher(source, search).getQuery();
                List<IItemId> sample = sample(source, search);
                int searchHits = 0;
                for (IItemId id : sample) {
                    Compared compared = compare(source, id, analyzer, query, tmp);
                    searchHits += compared.hits();
                    longest = Math.max(longest, compared.textLength());
                    mostBlocks = Math.max(mostBlocks, compared.blocks());
                    copiedLines += compared.copiedLines();
                    breakLines += compared.breakLines();
                    items++;
                    if (canceled == null && compared.blocks() >= 2) {
                        canceled = cancelKeepsTheTextRead(source, id, analyzer, query, tmp);
                    }
                }
                hits += searchHits;
                report.add(search + ": " + sample.size() + " items, " + searchHits + " hits");
            }
            if (items == 0) {
                return SKIP_LINE + "no item of the case matches the searches";
            }
            assertTrue(longest > BRIDGED_CUT,
                    "no compared item has a text longer than the bridged cut; longest " + longest);
            assertTrue(canceled != null, "no compared item has more than one block of text");
            assertTrue(breakLines > 0, "no copied line ends with a line break of the text");
            return RESULT_LINE + String.format(Locale.ROOT,
                    "%d items, %d hits, longest text %d characters in %d blocks, all equal to the legacy highlighter"
                            + " block by block (%s); copy of %d lines (%d ended by a line break) as the legacy rows;"
                            + " %s",
                    items, hits, longest, mostBlocks, String.join("; ", report), copiedLines, breakLines, canceled);
        } finally {
            manager.close();
        }
    }

    /**
     * Up to {@value #SMALL_ITEMS} items of moderate text and one item with a
     * text longer than the bridged cut among the results of {@code search},
     * in result order; images, audio and video are left out (their text would
     * come from OCR or transcription).
     */
    private static List<IItemId> sample(IPEDMultiSource source, String search) throws Exception {
        MultiSearchResult result = new IPEDSearcher(source, search).multiSearch();
        List<IItemId> small = new ArrayList<>();
        IItemId large = null;
        for (int i = 0; i < Math.min(result.getLength(), MAX_SCANNED); i++) {
            if (small.size() >= SMALL_ITEMS && large != null) {
                break;
            }
            IItemId id = result.getItem(i);
            Document doc = source.getReader().document(source.getLuceneId(id));
            String size = doc.get(IndexTask.TEXT_SIZE);
            String type = doc.get(IndexItem.CONTENTTYPE);
            if (size == null || type == null || type.startsWith("image/") || type.startsWith("audio/")
                    || type.startsWith("video/")) {
                continue;
            }
            long textSize = Long.parseLong(size);
            if (textSize > 0 && textSize <= MAX_SMALL_TEXT && small.size() < SMALL_ITEMS) {
                small.add(id);
            } else if (textSize > BRIDGED_CUT && textSize <= MAX_LARGE_TEXT && large == null
                    && type.startsWith("text/")) {
                large = id;
            }
        }
        if (large != null) {
            small.add(large);
        }
        return small;
    }

    /**
     * The hits, text length, blocks and copied lines of a compared item.
     *
     * @param blocks      blocks of text the document showed before its parse
     *                    ended (as the legacy rows and hits came block by
     *                    block)
     * @param copiedLines lines whose copy was compared with the legacy rule
     * @param breakLines  of those, lines ended by a line break of the text
     *                    (copied with its spaces)
     */
    record Compared(int hits, long textLength, int blocks, int copiedLines, int breakLines) {
    }

    /** Most lines from the start of a text whose copy is compared (besides the lines of every hit). */
    static final int COPIED_LINES = 2_000;

    /**
     * Parses the text of {@code id} as the Text and Hits parts do and as the
     * legacy viewer did ({@link LegacyOracle}), with {@code query} as the
     * highlight query, and asserts that both give the same text, hits and
     * highlighted terms (also used by {@code FacetHighlightParityTest}).
     *
     * <p>
     * The document is taken when the parse starts, as the parts take it, and
     * every state it announces is compared with what the legacy viewer showed
     * after the same block ({@link LegacyOracle#blocks}): the text, hits and
     * highlighted terms grow block by block, the first state has no text and
     * only the last one ends the parse. The copy of each line
     * ({@link TextDocument#copyLines}) is the legacy text of the line with the
     * characters of its line break as spaces, followed by CRLF
     * ({@code ATextViewer.java:235,256-275}).
     */
    static Compared compare(IPEDMultiSource source, IItemId id, Analyzer analyzer, Query query, Path tmp)
            throws Exception {
        IItem item = source.getItemByItemId(id);
        IPEDSource atomic = source.getAtomicSourceBySourceId(id.getSourceId());
        String name = item.getPath() + " (" + item.getMediaType() + ")";
        List<TextDocument.State> states = new ArrayList<>();
        // the announcements run on the parse thread here, in the order they were made
        TextParseJob job = new TextParseJob(item, atomic, analyzer, query, tmp).setUiExecutor(Runnable::run);
        try (TextDocument document = job.run(() -> false, started -> {
            states.add(started.state());
            started.addGrowthListener(states::add);
        })) {
            LegacyOracle oracle = LegacyOracle.parse(item, atomic, analyzer, query);
            String text = document.parsedText(0, document.charCount());
            assertEquals(oracle.text.length(), text.length(), "text length of " + name);
            int difference = firstDifference(oracle.text, text);
            assertEquals(-1, difference, "text of " + name + " differs at " + difference);

            assertEquals(oracle.hitStarts.size(), document.hitCount(), "hits of " + name);
            for (int hit = 0; hit < document.hitCount(); hit++) {
                assertEquals(oracle.hitStarts.get(hit).longValue(), document.hitTextOffset(hit),
                        "start of hit " + hit + " of " + name);
                long start = document.textOffset(document.hitStart(hit));
                assertEquals(oracle.hitStarts.get(hit).longValue(), start,
                        "document start of hit " + hit + " of " + name);
            }

            assertEquals(oracle.matchStarts.size(), document.matchCount(), "highlighted terms of " + name);
            for (int m = 0; m < document.matchCount(); m++) {
                assertEquals(oracle.matchStarts.get(m).longValue(), document.textOffset(document.matchStart(m)),
                        "start of highlighted term " + m + " of " + name);
                assertEquals(oracle.matchEnds.get(m).longValue(), document.textOffset(document.matchEnd(m)),
                        "end of highlighted term " + m + " of " + name);
            }
            assertGrewLikeTheLegacy(document, states, oracle, name);
            int[] copied = assertCopiesLikeTheLegacy(document, oracle, name);
            return new Compared(document.hitCount(), text.length(), oracle.blocks.size(), copied[0], copied[1]);
        } finally {
            item.dispose();
        }
    }

    /**
     * The states a document announced while it was parsed: the first one
     * without text, then one per block with the text, hits and highlighted
     * terms the legacy viewer showed after that block, and the end of the
     * parse last.
     */
    private static void assertGrewLikeTheLegacy(TextDocument document, List<TextDocument.State> states,
            LegacyOracle oracle, String name) {
        assertFalse(states.isEmpty(), "the document of " + name + " was not handed out when the parse started");
        TextDocument.State first = states.get(0);
        assertEquals(0, first.charCount(), "text of " + name + " before the first block");
        assertFalse(first.isComplete(), "the parse of " + name + " ended before the document was handed out");
        TextDocument.State last = states.get(states.size() - 1);
        assertTrue(last.isComplete() && !last.isCanceled(), "last state of " + name + ": " + last);
        assertEquals(document.state().version(), last.version(), "the end of the parse of " + name
                + " was not announced");
        for (int i = 1; i < states.size(); i++) {
            assertTrue(states.get(i).version() > states.get(i - 1).version(),
                    "states of " + name + " out of order: " + states);
        }
        // the blocks: every state between the first and the end of the parse
        List<TextDocument.State> blocks = states.subList(1, states.size() - 1);
        assertEquals(oracle.blocks.size(), blocks.size(),
                "blocks of " + name + " shown while the parse went on: " + blocks);
        for (int b = 0; b < blocks.size(); b++) {
            TextDocument.State state = blocks.get(b);
            LegacyOracle.BlockEnd expected = oracle.blocks.get(b);
            assertFalse(state.isComplete(), "block " + b + " of " + name + " ended the parse");
            assertEquals(expected.textLength(), state.textLength(), "text after block " + b + " of " + name);
            assertEquals(expected.hits(), state.hitCount(), "hits after block " + b + " of " + name);
            assertEquals(expected.matches(), state.matchCount(),
                    "highlighted terms after block " + b + " of " + name);
            // the text shown then is the legacy text of those blocks
            String shown = document.parsedText(0, state.charCount());
            assertEquals(expected.textLength(), shown.length(), "text shown after block " + b + " of " + name);
            int difference = firstDifference(oracle.text.subSequence(0, (int) expected.textLength()), shown);
            assertEquals(-1, difference, "text shown after block " + b + " of " + name + " differs at " + difference);
        }
        assertEquals(oracle.text.length(), last.textLength(), "text at the end of the parse of " + name);
    }

    /**
     * Compares the copy of the first {@value #COPIED_LINES} lines and of the
     * lines of every hit with the legacy rule over the legacy text of the
     * line.
     *
     * @return the lines compared and, of those, the ones ended by a line break
     *         of the text
     */
    private static int[] assertCopiesLikeTheLegacy(TextDocument document, LegacyOracle oracle, String name) {
        SortedSet<Integer> lines = new TreeSet<>();
        for (int line = 0; line < Math.min(document.lineCount(), COPIED_LINES); line++) {
            lines.add(line);
        }
        for (int hit = 0; hit < document.hitCount(); hit++) {
            lines.add(document.lineAtOffset(document.hitStart(hit)));
        }
        int withBreak = 0;
        for (int line : lines) {
            int start = document.lineStart(line);
            int next = line + 1 < document.lineCount() ? document.lineStart(line + 1) : document.charCount();
            // the legacy text of the line: its own line break included, a break the document added not
            String legacy = oracle.text.substring((int) document.textOffset(start), (int) document.textOffset(next));
            String expected = legacy.replace('\n', ' ').replace('\r', ' ') + "\r\n";
            assertEquals(expected, document.copyLines(line, line), "copy of line " + line + " of " + name);
            if (legacy.endsWith("\n")) {
                withBreak++;
            }
        }
        return new int[] { lines.size(), withBreak };
    }

    /**
     * The legacy Cancel ({@code TextParser.java:172-194}) keeps the text read
     * until then: a parse canceled after its first block ends with that block,
     * its hits and highlighted terms. Closing the document (a newer item in
     * the viewers) stops the parse the same way and deletes its file once the
     * parse let go of it.
     *
     * @return a description of what was checked
     */
    static String cancelKeepsTheTextRead(IPEDMultiSource source, IItemId id, Analyzer analyzer, Query query,
            Path tmp) throws Exception {
        IItem item = source.getItemByItemId(id);
        IPEDSource atomic = source.getAtomicSourceBySourceId(id.getSourceId());
        String name = item.getPath() + " (" + item.getMediaType() + ")";
        try {
            LegacyOracle oracle = LegacyOracle.parse(item, atomic, analyzer, query);
            assertTrue(oracle.blocks.size() >= 2, name + " has a single block of text");
            LegacyOracle.BlockEnd firstBlock = oracle.blocks.get(0);

            // Cancel after the first block
            AtomicReference<TextDocument> handed = new AtomicReference<>();
            TextParseJob canceled = new TextParseJob(item, atomic, analyzer, query, tmp);
            try (TextDocument document = canceled.run(
                    () -> handed.get() != null && handed.get().state().textLength() > 0, handed::set)) {
                assertTrue(document.isComplete() && document.isCanceled(), "canceled parse of " + name);
                assertEquals(firstBlock.textLength(), document.textLength(), "text kept by the Cancel of " + name);
                assertEquals(firstBlock.hits(), document.hitCount(), "hits kept by the Cancel of " + name);
                assertEquals(firstBlock.matches(), document.matchCount(),
                        "highlighted terms kept by the Cancel of " + name);
                String kept = document.parsedText(0, document.charCount());
                int difference = firstDifference(oracle.text.subSequence(0, (int) firstBlock.textLength()), kept);
                assertEquals(-1, difference, "text kept by the Cancel of " + name + " differs at " + difference);
            }

            // the document closed after the first block: the parse stops and the file goes
            AtomicReference<TextDocument> closed = new AtomicReference<>();
            TextParseJob abandoned = new TextParseJob(item, atomic, analyzer, query, tmp).setUiExecutor(Runnable::run);
            TextDocument document = abandoned.run(() -> false, started -> {
                closed.set(started);
                started.addGrowthListener(state -> {
                    if (state.textLength() > 0 && !state.isComplete()) {
                        started.close();
                    }
                });
            });
            assertTrue(document == closed.get() && document.isAbandoned(), "the document of " + name + " was not closed");
            assertTrue(document.isComplete() && document.isCanceled(), "parse of the closed document of " + name);
            assertEquals(firstBlock.textLength(), document.textLength(),
                    "the parse of the closed document of " + name + " went on");
            assertTrue(document.isReleased(), "the file of the closed document of " + name + " was kept");
            return name + ": " + oracle.blocks.size() + " blocks, Cancel and close after the first kept "
                    + firstBlock.textLength() + " characters and " + firstBlock.hits() + " hits";
        } finally {
            item.dispose();
        }
    }

    private static int firstDifference(CharSequence a, CharSequence b) {
        int length = Math.min(a.length(), b.length());
        for (int i = 0; i < length; i++) {
            if (a.charAt(i) != b.charAt(i)) {
                return i;
            }
        }
        return a.length() == b.length() ? -1 : length;
    }

    // ------------------------------------------------------------------
    // T116

    private static String parseWithoutFork(Path caseDir, Path tmp) throws Exception {
        ICaseSessionManager manager = new CaseSessionService();
        try {
            CaseSession session = manager.open(List.of(caseDir));
            IPEDMultiSource source = session.getSource();
            Analyzer analyzer = source.getAnalyzer();

            Path plugins = Files.createDirectories(tmp.resolve("fork-plugins"));
            ForkParser.setPluginDir(plugins.toString());
            ForkParser.setEnabled(true);
            assertNull(forkInstance(), "the external parser must not exist before the parse");
            assertFalse(forkAllowed(TextParseJob.newParser()), "the parser of the viewers allows the fork");
            assertTrue(forkAllowed(new StandardParser()), "the fork is not allowed by default any more");

            StandardParser viewerParser = TextParseJob.newParser();
            List<String> parsed = new ArrayList<>();
            for (String type : List.of("pdf", "html", "msword", "officedocument")) {
                MultiSearchResult result = new IPEDSearcher(source, IndexItem.CONTENTTYPE + ":" + type).multiSearch();
                for (int i = 0; i < Math.min(result.getLength(), 200) && parsed.size() < FORK_ITEMS; i++) {
                    IItemId id = result.getItem(i);
                    IItem item = source.getItemByItemId(id);
                    try {
                        if (!forkWouldTake(item, viewerParser)) {
                            continue;
                        }
                        IPEDSource atomic = source.getAtomicSourceBySourceId(id.getSourceId());
                        try (TextDocument document = new TextParseJob(item, atomic, analyzer, null, tmp)
                                .run(() -> false)) {
                            String text = document.parsedText(0, document.charCount());
                            String inProcess = LegacyOracle.parse(item, atomic, analyzer, null).text.toString();
                            assertEquals(-1, firstDifference(inProcess, text), "text of " + item.getPath());
                            parsed.add(item.getMediaType() + " (" + text.length() + " characters)");
                        }
                        assertNull(forkInstance(), "the parse of " + item.getPath() + " created the external parser");
                    } finally {
                        item.dispose();
                    }
                }
            }
            if (parsed.isEmpty()) {
                return SKIP_LINE + "no item of a type the external parser would take";
            }
            assertTrue(ForkParser.isEnabled(), "external parsing was turned off during the test");
            return FORK_LINE + "with external parsing enabled, " + parsed.size()
                    + " items of types the external parser takes were parsed in process, without creating it: "
                    + parsed;
        } finally {
            ForkParser.setEnabled(false);
            manager.close();
        }
    }

    /** Whether the external parser would take {@code item} if the fork were allowed ({@code StandardParser.java:241}). */
    private static boolean forkWouldTake(IItem item, StandardParser parser) {
        if (item.isDir() || item.getLength() == null || item.getLength() == 0
                || item.getLength() > MAX_FORK_ITEM_BYTES || item.getMediaType() == null) {
            return false;
        }
        Metadata metadata = MetadataUtil.clone(item.getMetadata());
        ParsingTask.fillMetadata(item, metadata);
        return QueuesProcessingOrder.getProcessingQueue(item.getMediaType()) == 0
                && parser.hasSpecificParser(metadata);
    }

    private static Object forkInstance() throws ReflectiveOperationException {
        Field instance = ForkParser.class.getDeclaredField("instance");
        instance.setAccessible(true);
        return instance.get(null);
    }

    private static boolean forkAllowed(StandardParser parser) throws ReflectiveOperationException {
        Field allowed = StandardParser.class.getDeclaredField("forkParserAllowed");
        allowed.setAccessible(true);
        return allowed.getBoolean(parser);
    }

    // ------------------------------------------------------------------

    /**
     * The legacy text viewer ported as it is: the read loop of
     * {@code TextParser.parseText} and {@code TextHighlighter.getHighlightedFrags}
     * (iped-app/.../ui/TextParser.java:222-392, TextHighlighter.java:39-86).
     */
    static final class LegacyOracle {

        /** {@code App.TEXT_BREAK_SIZE}. */
        static final int TEXT_BREAK_SIZE = 1_000_000;
        /** {@code App.FRAG_SIZE}. */
        static final int FRAG_SIZE = 100;
        /** {@code App.MAX_HITS}. */
        static final int MAX_HITS = 10_000;

        final StringBuilder text = new StringBuilder();
        final List<Long> hitStarts = new ArrayList<>();
        final List<Long> matchStarts = new ArrayList<>();
        final List<Long> matchEnds = new ArrayList<>();
        /**
         * What the legacy viewer showed after each block with text (the rows
         * and hits it inserted then, {@code TextParser.java:344-372}): the
         * characters, hits and highlighted terms so far.
         */
        final List<BlockEnd> blocks = new ArrayList<>();

        /** The text, hits and highlighted terms after one block. */
        record BlockEnd(long textLength, int hits, int matches) {
        }

        static LegacyOracle parse(IItem item, IPEDSource source, Analyzer analyzer, Query query) throws Exception {
            StandardParser parser = new StandardParser();
            parser.setForkParserAllowed(false); // UICaseDataLoader.java:120-124
            Metadata metadata = MetadataUtil.clone(item.getMetadata());
            ParsingTask.fillMetadata(item, metadata);
            ParsingTask expander = new ParsingTask(item, parser);
            expander.init(ConfigurationManager.get());
            ParseContext context = expander.getTikaContext(source);
            expander.setExtractEmbedded(false);

            LegacyOracle oracle = new LegacyOracle();
            ParsingReader textReader = new ParsingReader(parser, item.getTikaStream(), metadata, context);
            try {
                textReader.startBackgroundParsing();
                int read = 0;
                boolean first = true;
                while (read != -1) {
                    char[] buf = new char[TEXT_BREAK_SIZE];
                    int off = 0;
                    while (off != buf.length && (read = textReader.read(buf, off, buf.length - off)) != -1) {
                        off += read;
                    }
                    String contents = new String(buf, 0, off);
                    if (first) {
                        int lastIndex = contents.length() - 1;
                        if (lastIndex > 0) {
                            contents = contents.substring(0, lastIndex).trim() + contents.charAt(lastIndex);
                        }
                        first = false;
                    }
                    oracle.block(contents, analyzer, query);
                }
            } finally {
                textReader.close();
            }
            return oracle;
        }

        /** One block of the legacy loop: its fragments in order, appended. */
        private void block(String contents, Analyzer analyzer, Query query) throws Exception {
            if (query == null) {
                // legacy getHighlightedFrags without a query: no fragment (the
                // viewer showed nothing); the text is kept for the fork test
                text.append(contents);
                if (!contents.isEmpty()) {
                    blocks.add(new BlockEnd(text.length(), hitStarts.size(), matchStarts.size()));
                }
                return;
            }
            TextFragment[] fragments = getHighlightedFrags(contents, IndexItem.CONTENT, FRAG_SIZE, analyzer, query);
            TreeMap<Integer, TextFragment> sortedFrags = new TreeMap<>();
            for (TextFragment fragment : fragments) {
                sortedFrags.put(fragment.getFragNum(), fragment);
            }
            for (TextFragment fragment : sortedFrags.values()) {
                long start = text.length();
                decode(fragment.toString());
                if (hitStarts.size() < MAX_HITS && fragment.getScore() > 0) {
                    hitStarts.add(start);
                }
            }
            if (!contents.isEmpty()) {
                blocks.add(new BlockEnd(text.length(), hitStarts.size(), matchStarts.size()));
            }
        }

        /** Appends the text of a fragment, recording its highlighted terms. */
        private void decode(String html) {
            String startTag = ATextViewer.HIGHLIGHT_START_TAG;
            String endTag = ATextViewer.HIGHLIGHT_END_TAG;
            int i = 0;
            long termStart = -1;
            while (i < html.length()) {
                if (html.startsWith(startTag, i)) {
                    termStart = text.length();
                    i += startTag.length();
                } else if (html.startsWith(endTag, i)) {
                    matchStarts.add(termStart);
                    matchEnds.add((long) text.length());
                    i += endTag.length();
                } else if (html.charAt(i) == '&') {
                    int end = html.indexOf(';', i);
                    String entity = html.substring(i, end + 1);
                    text.append(LuceneSimpleHTMLEncoder.htmlDecode(entity));
                    i = end + 1;
                } else {
                    text.append(html.charAt(i));
                    i++;
                }
            }
        }

        /** {@code TextHighlighter.getHighlightedFrags} with the case analyzer and the highlight query. */
        static TextFragment[] getHighlightedFrags(String text, String fieldName, int minFragmentSize,
                Analyzer analyzer, Query query) throws Exception {
            TokenStream stream = TokenSources.getTokenStream(fieldName, text, analyzer);
            QueryScorer scorer = new QueryScorer(query, fieldName);
            SimpleHTMLFormatter formatter = new SimpleHTMLFormatter(ATextViewer.HIGHLIGHT_START_TAG,
                    ATextViewer.HIGHLIGHT_END_TAG);
            Fragmenter fragmenter = new TextFragmenter(minFragmentSize);
            int maxFragments = 1 + text.length() / minFragmentSize;
            Highlighter highlighter = new Highlighter(formatter, new LuceneSimpleHTMLEncoder(), scorer);
            highlighter.setTextFragmenter(fragmenter);
            highlighter.setMaxDocCharsToAnalyze(Integer.MAX_VALUE);
            return highlighter.getBestTextFragments(stream, text, false, maxFragments);
        }

        /** {@code TextHighlighter.TextFragmenter}. */
        private static final class TextFragmenter implements Fragmenter {

            private final int minFragmentSize;
            private OffsetAttribute offsetAtt;
            private int lastFragEnd = 0;
            private int prevTokenEnd = 0;

            TextFragmenter(int minFragmentSize) {
                this.minFragmentSize = minFragmentSize;
            }

            @Override
            public void start(String originalText, TokenStream stream) {
                offsetAtt = stream.addAttribute(OffsetAttribute.class);
            }

            @Override
            public boolean isNewFragment() {
                int currTokenEnd = offsetAtt.endOffset();
                boolean isNewFrag = prevTokenEnd - lastFragEnd >= minFragmentSize;
                if (isNewFrag) {
                    lastFragEnd = prevTokenEnd;
                }
                prevTokenEnd = currTokenEnd;
                return isNewFrag;
            }
        }
    }
}
