package iped.rcp.core.search;

import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.highlight.DefaultEncoder;
import org.apache.lucene.search.highlight.Formatter;
import org.apache.lucene.search.highlight.Highlighter;
import org.apache.lucene.search.highlight.NullFragmenter;
import org.apache.lucene.search.highlight.QueryScorer;
import org.apache.lucene.search.highlight.TextFragment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.search.IPEDSearcher;

/**
 * The hits of the query in a field value, for the hit highlight of the results
 * table (task T110, inventory TB-05): the legacy {@code ResultTableModel} marks
 * them in the name column with the black on yellow of the text viewer, from
 * {@code TextHighlighter.getHighlightedFrags(false, value, field, 0)} (a
 * {@link QueryScorer} over the query, the whole value as one fragment, the
 * case analyzer). This class runs the same highlighter, with a formatter that
 * records where the marks would go instead of writing HTML, so the SWT table
 * can paint them.
 */
public final class QueryHighlights {

    private static final Logger LOGGER = LoggerFactory.getLogger(QueryHighlights.class);

    /** A marked span of the value: {@code [start, end)} in chars. */
    public record Span(int start, int end) {
    }

    private QueryHighlights() {
    }

    /**
     * The query that highlights the hits of a result set: the query of its
     * search (legacy {@code App.getQuery()}, set from the searcher of each
     * search), or {@code null} when the result set has none.
     */
    public static Query queryOf(ResultSet resultSet) {
        IPEDSearcher searcher = resultSet == null ? null : resultSet.result().getIpedSearcher();
        return searcher == null ? null : searcher.getQuery();
    }

    /**
     * The spans of {@code text} that the legacy highlight marks, in order and
     * without overlaps; empty when the query does not hit the value (the
     * legacy keeps the plain value when the fragment score is 0) or the
     * highlighter fails.
     *
     * @param query
     *            the query, may be {@code null}
     * @param analyzer
     *            the analyzer of the case
     * @param field
     *            the field the value comes from
     * @param text
     *            the value as displayed
     */
    public static List<Span> spans(Query query, Analyzer analyzer, String field, String text) {
        if (query == null || analyzer == null || text == null || text.isEmpty()) {
            return List.of();
        }
        List<Span> spans = new ArrayList<>();
        // the highlighter calls the formatter once per token group, in text
        // order; a group with a score is what SimpleHTMLFormatter would wrap
        Formatter recorder = (originalText, group) -> {
            if (group.getTotalScore() > 0 && group.getEndOffset() > group.getStartOffset()) {
                spans.add(new Span(group.getStartOffset(), group.getEndOffset()));
            }
            return originalText;
        };
        try {
            // what TokenSources.getTokenStream(field, text, analyzer) of the legacy returns
            TokenStream stream = analyzer.tokenStream(field, text);
            Highlighter highlighter = new Highlighter(recorder, new DefaultEncoder(), new QueryScorer(query, field));
            highlighter.setTextFragmenter(new NullFragmenter());
            highlighter.setMaxDocCharsToAnalyze(Integer.MAX_VALUE);
            TextFragment[] fragments = highlighter.getBestTextFragments(stream, text, false, 1);
            if (fragments.length == 0 || fragments[0] == null || fragments[0].getScore() <= 0) {
                return List.of();
            }
        } catch (Exception e) {
            // the legacy shows an error text in the cell; the table keeps the plain value
            LOGGER.debug("Could not highlight the hits of field {}", field, e);
            return List.of();
        }
        return normalized(spans, text.length());
    }

    /** Sorted, clamped to the text and merged where they touch or overlap. */
    private static List<Span> normalized(List<Span> spans, int length) {
        spans.sort((a, b) -> Integer.compare(a.start(), b.start()));
        List<Span> merged = new ArrayList<>(spans.size());
        for (Span span : spans) {
            int start = Math.max(0, Math.min(span.start(), length));
            int end = Math.max(start, Math.min(span.end(), length));
            if (end == start) {
                continue;
            }
            Span last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && start <= last.end()) {
                merged.set(merged.size() - 1, new Span(last.start(), Math.max(last.end(), end)));
            } else {
                merged.add(new Span(start, end));
            }
        }
        return List.copyOf(merged);
    }
}
