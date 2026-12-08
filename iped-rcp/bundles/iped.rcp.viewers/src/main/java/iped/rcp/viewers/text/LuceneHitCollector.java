package iped.rcp.viewers.text;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.highlight.DefaultEncoder;
import org.apache.lucene.search.highlight.Formatter;
import org.apache.lucene.search.highlight.Fragmenter;
import org.apache.lucene.search.highlight.Highlighter;
import org.apache.lucene.search.highlight.InvalidTokenOffsetsException;
import org.apache.lucene.search.highlight.QueryScorer;
import org.apache.lucene.search.highlight.TextFragment;
import org.apache.lucene.search.highlight.TokenGroup;
import org.apache.lucene.search.highlight.TokenSources;

import iped.engine.task.index.IndexItem;

/**
 * Hits of the Text and Hits parts (task T129, inventory VW-01, finding C9): a
 * port of the legacy {@code TextHighlighter.getHighlightedFrags}
 * ({@code iped-app/.../TextHighlighter.java:39-63}) that returns plain offsets
 * instead of HTML markup.
 *
 * <p>
 * The text of an item is cut into fragments by the port of the legacy
 * {@code TextFragmenter(100)} and scored by the Lucene {@link Highlighter} with
 * a {@link QueryScorer} on the {@code content} field, the analyzer of the case
 * and no merging of contiguous fragments, exactly as the legacy viewer did; a
 * hit is a fragment with a score above zero ({@code TextParser.java:333}). The
 * legacy formatter wrapped the scoring token groups in HTML tags; here a
 * {@link Formatter} records their offsets (they only draw the highlight inside
 * the fragment) and the fragmenter records where each fragment ends, so the
 * fragments are the same as the legacy ones without parsing any markup.
 *
 * <p>
 * No Eclipse or toolkit type: the parity harness runs it in a plain JVM.
 * Not thread-safe; one instance per parse.
 */
public final class LuceneHitCollector {

    /** Minimum fragment size of the legacy text viewer ({@code App.FRAG_SIZE}). */
    public static final int FRAGMENT_SIZE = 100;

    /** Most hits the legacy viewer listed for one item ({@code App.MAX_HITS}). */
    public static final int MAX_HITS = 10_000;

    private final Query query;
    private final Analyzer analyzer;
    private final String field;

    /**
     * @param query    query whose hits are highlighted (legacy
     *                 {@code App.getQuery()}); {@code null} gives the same
     *                 fragments without any hit
     * @param analyzer analyzer of the case (legacy {@code appCase.getAnalyzer()})
     */
    public LuceneHitCollector(Query query, Analyzer analyzer) {
        this.query = query == null ? new MatchAllDocsQuery() : query;
        this.analyzer = analyzer;
        this.field = IndexItem.CONTENT;
    }

    /**
     * One fragment of a text, in text offsets.
     *
     * @param start   first character of the fragment
     * @param end     end of the fragment (exclusive)
     * @param score   score of the fragment; a hit when above zero
     * @param matches offsets of the scoring token groups inside the fragment,
     *                in pairs {@code start, end}, ascending
     */
    public record Fragment(int start, int end, float score, int[] matches) {

        /** Whether the fragment is a hit (legacy {@code frag.getScore() > 0}). */
        public boolean isHit() {
            return score > 0;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Fragment f && f.start == start && f.end == end
                    && Float.compare(f.score, score) == 0 && Arrays.equals(f.matches, matches);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * start + end) + Arrays.hashCode(matches);
        }

        @Override
        public String toString() {
            return "Fragment[" + start + ", " + end + ", score=" + score + ", matches=" + Arrays.toString(matches)
                    + "]";
        }
    }

    /**
     * The fragments of {@code text} in text order, covering it from the first
     * to the last character (an empty text has one empty fragment), as the
     * legacy {@code getBestTextFragments(stream, text, false, 1 + length / 100)}
     * cut and scored them.
     */
    public List<Fragment> fragments(String text) throws IOException {
        TokenStream stream = TokenSources.getTokenStream(field, text, analyzer);
        RecordingFormatter formatter = new RecordingFormatter();
        BoundaryFragmenter fragmenter = new BoundaryFragmenter(FRAGMENT_SIZE, formatter);
        Highlighter highlighter = new Highlighter(formatter, new DefaultEncoder(), new QueryScorer(query, field));
        highlighter.setTextFragmenter(fragmenter);
        highlighter.setMaxDocCharsToAnalyze(Integer.MAX_VALUE);
        int maxFragments = 1 + text.length() / FRAGMENT_SIZE;
        TextFragment[] scored;
        try {
            scored = highlighter.getBestTextFragments(stream, text, false, maxFragments);
        } catch (InvalidTokenOffsetsException e) {
            throw new IOException("Token offsets out of the text being highlighted", e);
        }

        int count = fragmenter.boundaries.size() + 1;
        float[] scores = new float[count];
        for (TextFragment fragment : scored) {
            if (fragment != null && fragment.getFragNum() < count) {
                scores[fragment.getFragNum()] = fragment.getScore();
            }
        }
        List<Fragment> fragments = new ArrayList<>(count);
        int[] matches = formatter.matches.toArray();
        int match = 0;
        int start = 0;
        for (int i = 0; i < count; i++) {
            int end = i < fragmenter.boundaries.size() ? fragmenter.boundaries.get(i) : text.length();
            int first = match;
            // the formatter sees a group before the fragmenter closes the
            // fragment that holds it, so the groups of a fragment end at its end
            while (match < matches.length && matches[match] < end) {
                match += 2;
            }
            fragments.add(new Fragment(start, end, scores[i], Arrays.copyOfRange(matches, first, match)));
            start = end;
        }
        return fragments;
    }

    /**
     * Records the scoring token groups and the end of the last group the
     * highlighter wrote ({@code lastEndOffset} of
     * {@code Highlighter.getBestTextFragments}).
     */
    private static final class RecordingFormatter implements Formatter {

        final IntList matches = new IntList();
        int lastEnd;

        @Override
        public String highlightTerm(String originalText, TokenGroup group) {
            int start = group.getStartOffset();
            int end = group.getEndOffset();
            if (group.getTotalScore() > 0 && end > start) {
                matches.add(start);
                matches.add(end);
            }
            lastEnd = Math.max(lastEnd, end);
            return originalText;
        }
    }

    /**
     * Port of the legacy {@code TextHighlighter.TextFragmenter}: a new
     * fragment starts once the previous token ended at least
     * {@code minFragmentSize} characters after the start of the current
     * fragment. It also records where each fragment ends: the end of the last
     * token group the highlighter wrote into it.
     */
    private static final class BoundaryFragmenter implements Fragmenter {

        private final int minFragmentSize;
        private final RecordingFormatter formatter;
        final List<Integer> boundaries = new ArrayList<>();
        private OffsetAttribute offsetAtt;
        private int lastFragEnd;
        private int prevTokenEnd;

        BoundaryFragmenter(int minFragmentSize, RecordingFormatter formatter) {
            this.minFragmentSize = minFragmentSize;
            this.formatter = formatter;
        }

        @Override
        public void start(String originalText, TokenStream stream) {
            offsetAtt = stream.addAttribute(OffsetAttribute.class);
            lastFragEnd = 0;
            prevTokenEnd = 0;
        }

        @Override
        public boolean isNewFragment() {
            int currTokenEnd = offsetAtt.endOffset();
            boolean isNewFrag = prevTokenEnd - lastFragEnd >= minFragmentSize;
            if (isNewFrag) {
                lastFragEnd = prevTokenEnd;
                boundaries.add(formatter.lastEnd);
            }
            prevTokenEnd = currTokenEnd;
            return isNewFrag;
        }
    }

    /**
     * Growable {@code int} array. Values are only appended, and growing makes
     * a new array, so an {@link #array()} read before keeps its values below
     * the {@link #size()} read with it.
     */
    static final class IntList {
        private int[] values = new int[16];
        private int size;

        void add(int value) {
            if (size == values.length) {
                values = Arrays.copyOf(values, size * 2);
            }
            values[size++] = value;
        }

        int size() {
            return size;
        }

        int[] toArray() {
            return Arrays.copyOf(values, size);
        }

        /** The current backing array (not a copy): its first {@link #size()} values. */
        int[] array() {
            return values;
        }
    }
}
