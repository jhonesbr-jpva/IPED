package iped.rcp.core.metadata;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import org.apache.lucene.queryparser.complexPhrase.ComplexPhraseQueryParser;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.QueryBuilder;
import iped.engine.task.NamedEntityTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.regex.RegexTask;
import iped.properties.ExtraProperties;

/**
 * What the values a facet filters by add to the highlight of the content
 * viewers (task T096, inventory MD-05): a port of the legacy
 * {@code MetadataPanel.getHighlightTerms} and {@code getHighlightQuery}
 * ({@code iped-app/.../ui/MetadataPanel.java:419-492}), which
 * {@code UICaseSearchFilterListener.saveHighlightTerms} adds to the terms and
 * to the query of every search ({@code UICaseSearchFilterListener.java:75-89}).
 *
 * <p>
 * Only the facets of fields that store literal values contribute: the regex
 * matches ({@link RegexTask#REGEX_PREFIX}), the named entities
 * ({@link NamedEntityTask#NER_PREFIX}) and the matched strings of each YARA
 * rule ({@link ExtraProperties#YARA_MATCH_PREFIX}), one value per match. Their
 * selected values become highlight terms, at most
 * {@value #MAX_TERMS_TO_HIGHLIGHT} distinct ones in the order the panel lists
 * them, and each one a clause of the highlight query: the value with every
 * character that is not a letter or a digit turned into a space, between
 * wildcards ({@code *value*}), parsed by the {@link QueryBuilder} of the case,
 * or as a phrase by a {@link ComplexPhraseQueryParser} on the {@code content}
 * field when it holds a space. The facets of other fields add nothing.
 *
 * <p>
 * Immutable, except for the query, built once per case source. No Eclipse or
 * toolkit type: the parity harness runs it in a plain JVM.
 */
public final class FacetHighlight {

    /** Most values of a facet that highlight (legacy {@code MetadataPanel.MAX_TERMS_TO_HIGHLIGHT}). */
    public static final int MAX_TERMS_TO_HIGHLIGHT = 1024;

    private static final Logger LOGGER = LoggerFactory.getLogger(FacetHighlight.class);

    private final String field;
    private final Set<String> terms;

    /** The highlight query of {@link #terms} on the last source asked for. */
    private volatile SourceQuery query;

    private record SourceQuery(IPEDMultiSource source, Query query) {
    }

    private FacetHighlight(String field, Set<String> terms) {
        this.field = field;
        this.terms = terms;
    }

    /**
     * The highlight of the values selected in the facet of {@code field}.
     *
     * @param field          the field as the panel lists it (the legacy
     *                       panel checks the prefix of the name it lists; the
     *                       literal-value fields have no localized name)
     * @param selectedValues the selected values in the order the panel lists
     *                       them, read only up to the cap and only for a
     *                       literal-value field; {@code null} values are
     *                       skipped
     */
    public static FacetHighlight of(String field, Iterable<String> selectedValues) {
        Set<String> terms = new LinkedHashSet<>();
        if (field != null && selectedValues != null && isLiteralValueField(field)) {
            for (String value : selectedValues) {
                if (value == null) {
                    continue;
                }
                terms.add(value);
                if (terms.size() >= MAX_TERMS_TO_HIGHLIGHT) {
                    break;
                }
            }
        }
        return new FacetHighlight(field, Collections.unmodifiableSet(terms));
    }

    /**
     * Whether the selected values of the facet of {@code field} highlight:
     * a field of regex matches, of named entities or of the matched strings
     * of a YARA rule ({@code MetadataPanel.java:431-433}).
     */
    public static boolean isLiteralValueField(String field) {
        return field.startsWith(RegexTask.REGEX_PREFIX) || field.startsWith(NamedEntityTask.NER_PREFIX)
                || field.startsWith(ExtraProperties.YARA_MATCH_PREFIX);
    }

    /** The field of the facet, as the panel lists it. */
    public String field() {
        return field;
    }

    /**
     * The highlight terms: the selected values, at most
     * {@value #MAX_TERMS_TO_HIGHLIGHT}, in the order the panel lists them;
     * empty for a field that does not store literal values. Unmodifiable.
     */
    public Set<String> terms() {
        return terms;
    }

    /** Whether the facet adds nothing to the highlight. */
    public boolean isEmpty() {
        return terms.isEmpty();
    }

    /**
     * The highlight query of the selected values on {@code source} (legacy
     * {@code MetadataPanel.getHighlightQuery}): one clause per term that
     * parses, all {@link Occur#SHOULD}; {@code null} without terms. A term
     * that does not parse is left out, as in the legacy panel.
     */
    public Query query(IPEDMultiSource source) {
        if (terms.isEmpty()) {
            return null;
        }
        SourceQuery built = query;
        if (built == null || built.source() != source) {
            built = new SourceQuery(source, buildQuery(source, terms));
            query = built;
        }
        return built.query();
    }

    private static Query buildQuery(IPEDMultiSource source, Set<String> terms) {
        QueryBuilder stdParser = new QueryBuilder(source);
        ComplexPhraseQueryParser complexPhraseParser = new ComplexPhraseQueryParser(IndexItem.CONTENT,
                source.getAnalyzer());
        stdParser.setAllowLeadingWildcard(true);
        complexPhraseParser.setAllowLeadingWildcard(true);

        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (String term : terms) {
            try {
                String queryStr = "*" + removeIllegalChars(term).trim() + "*"; //$NON-NLS-1$ //$NON-NLS-2$
                Query query;
                if (queryStr.contains(" ")) { //$NON-NLS-1$
                    query = complexPhraseParser.parse("\"" + queryStr + "\""); //$NON-NLS-1$ //$NON-NLS-2$
                } else {
                    query = stdParser.getQuery(queryStr);
                }
                builder.add(query, Occur.SHOULD);
            } catch (Exception e) {
                LOGGER.warn("Facet value '{}' left out of the highlight query: {}", term, e.toString());
            }
        }
        return builder.build();
    }

    /**
     * Every character that is not a letter or a digit becomes a space
     * ({@code MetadataPanel.removeIllegalChars}, ported as it is: it walks the
     * UTF-16 units, so the low surrogate of a supplementary letter also
     * becomes a space).
     */
    static String removeIllegalChars(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            int c = s.codePointAt(i);
            if (!Character.isLetterOrDigit(c)) {
                sb.append(' ');
            } else {
                sb.appendCodePoint(c);
            }
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return "FacetHighlight[" + field + ", " + terms.size() + " term(s)]"; //$NON-NLS-1$ //$NON-NLS-2$
    }
}
