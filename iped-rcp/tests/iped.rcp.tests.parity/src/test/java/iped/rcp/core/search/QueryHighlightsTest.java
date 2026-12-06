package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.LowerCaseFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.miscellaneous.ASCIIFoldingFilter;
import org.apache.lucene.analysis.standard.StandardTokenizer;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.FuzzyQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.search.highlight.DefaultEncoder;
import org.apache.lucene.search.highlight.Highlighter;
import org.apache.lucene.search.highlight.NullFragmenter;
import org.apache.lucene.search.highlight.QueryScorer;
import org.apache.lucene.search.highlight.SimpleHTMLFormatter;
import org.apache.lucene.search.highlight.TextFragment;
import org.apache.lucene.search.highlight.TokenSources;
import org.junit.jupiter.api.Test;

import iped.rcp.core.search.QueryHighlights.Span;

/**
 * Parity of {@link QueryHighlights} with the name highlight of the legacy
 * results table (task T110, inventory TB-05): the marks of the spans are
 * exactly the marks the legacy {@code TextHighlighter.getHighlightedFrags(false,
 * value, NAME, 0)} writes (same scorer, fragmenter and limits; the legacy
 * {@code ResultTableModel} keeps the plain value when the fragment score is
 * 0). The legacy encoder only escapes HTML, so values without markup compare
 * as they are. The analyzer folds to lower case ASCII like the default analyzer
 * of the case index ({@code AppAnalyzer}, {@code StandardASCIIAnalyzer}, which
 * needs the localization of a release to build its token streams); the marks
 * depend on the token offsets, not on the analyzer.
 */
class QueryHighlightsTest {

    /** {@code ATextViewer.HIGHLIGHT_START_TAG}. */
    private static final String START = "<font color=\"black\" bgcolor=\"yellow\">";

    /** {@code ATextViewer.HIGHLIGHT_END_TAG}. */
    private static final String END = "</font>";

    private static final String NAME = "name";

    private static final List<String> NAMES = List.of("Annual Report 2020.pdf", "report-report_final.txt",
            "Relatório Anual.docx", "IMG_0001.JPG", "no hits here.txt", "annual.report.annual.zip", "a",
            "Report");

    private static Analyzer analyzer() {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                StandardTokenizer tokenizer = new StandardTokenizer();
                return new TokenStreamComponents(tokenizer, new ASCIIFoldingFilter(new LowerCaseFilter(tokenizer)));
            }
        };
    }

    private static List<Query> queries() {
        PhraseQuery phrase = new PhraseQuery(NAME, "annual", "report");
        BooleanQuery mixed = new BooleanQuery.Builder().add(new TermQuery(new Term(NAME, "final")), Occur.SHOULD)
                .add(new TermQuery(new Term("content", "report")), Occur.MUST).build();
        return List.of(new TermQuery(new Term(NAME, "report")), new PrefixQuery(new Term(NAME, "rep")),
                new WildcardQuery(new Term(NAME, "*nua*")), phrase, mixed,
                new FuzzyQuery(new Term(NAME, "reprot")), new TermQuery(new Term(NAME, "relatorio")),
                new TermQuery(new Term("content", "report")), new MatchAllDocsQuery(),
                new TermQuery(new Term(NAME, "jpg")));
    }

    /**
     * What the legacy writes in the cell (without its HTML wrapper), with the
     * deprecated {@code TokenSources.getTokenStream} the legacy calls.
     */
    @SuppressWarnings("deprecation")
    private static String legacy(Query query, Analyzer analyzer, String text) throws Exception {
        TokenStream stream = TokenSources.getTokenStream(NAME, text, analyzer);
        Highlighter highlighter = new Highlighter(new SimpleHTMLFormatter(START, END), new DefaultEncoder(),
                new QueryScorer(query, NAME));
        highlighter.setTextFragmenter(new NullFragmenter());
        highlighter.setMaxDocCharsToAnalyze(Integer.MAX_VALUE);
        TextFragment[] fragments = highlighter.getBestTextFragments(stream, text, false, 1);
        return fragments[0].getScore() > 0 ? fragments[0].toString() : text;
    }

    /** The value with the spans marked as the legacy would. */
    private static String marked(List<Span> spans, String text) {
        StringBuilder out = new StringBuilder();
        int position = 0;
        for (Span span : spans) {
            out.append(text, position, span.start()).append(START).append(text, span.start(), span.end())
                    .append(END);
            position = span.end();
        }
        return out.append(text.substring(position)).toString();
    }

    @Test
    void spansMarkWhatTheLegacyMarks() throws Exception {
        Analyzer analyzer = analyzer();
        int marked = 0;
        for (Query query : queries()) {
            for (String name : NAMES) {
                List<Span> spans = QueryHighlights.spans(query, analyzer, NAME, name);
                assertEquals(legacy(query, analyzer, name), marked(spans, name), () -> query + " on " + name);
                if (!spans.isEmpty()) {
                    marked++;
                }
            }
        }
        assertTrue(marked >= 8, "the cases must mark something: " + marked);
    }

    @Test
    void phraseAndFoldedHits() {
        Analyzer analyzer = analyzer();
        assertEquals(List.of(new Span(0, 6), new Span(7, 13)),
                QueryHighlights.spans(new PhraseQuery(NAME, "annual", "report"), analyzer, NAME,
                        "Annual Report 2020.pdf"));
        assertEquals(List.of(new Span(0, 9)), QueryHighlights.spans(new TermQuery(new Term(NAME, "relatorio")),
                analyzer, NAME, "Relatório Anual.docx"));
    }

    @Test
    void nothingToMarkWithoutQueryTextOrHit() {
        Analyzer analyzer = analyzer();
        Query query = new TermQuery(new Term(NAME, "report"));
        assertTrue(QueryHighlights.spans(null, analyzer, NAME, "report - final").isEmpty());
        assertTrue(QueryHighlights.spans(query, analyzer, NAME, "").isEmpty());
        assertTrue(QueryHighlights.spans(query, analyzer, NAME, null).isEmpty());
        assertTrue(QueryHighlights.spans(query, analyzer, "path", "report - final").isEmpty(), "other field");
        assertFalse(QueryHighlights.spans(query, analyzer, NAME, "report - final").isEmpty());
        assertEquals(null, QueryHighlights.queryOf(null));
    }
}
