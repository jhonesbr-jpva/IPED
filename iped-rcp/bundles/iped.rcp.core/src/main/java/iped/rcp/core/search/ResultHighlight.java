package iped.rcp.core.search;

import java.util.Set;

import org.apache.lucene.search.Query;

/**
 * What the content viewers highlight for the active result set (task T096,
 * inventory MD-05): the legacy {@code App.getHighlightTerms()} and
 * {@code App.getQuery()}, which {@code UICaseSearchFilterListener.saveHighlightTerms}
 * sets at the end of every search. Given by
 * {@link SearchService#getHighlight()}.
 *
 * @param terms the highlight terms: the leaf terms of the query of the result
 *              set and the selected values of a literal-value facet; never
 *              {@code null}, unmodifiable
 * @param query the highlight query: the query of the search, in an OR with
 *              the query of the facet values when they add terms; or
 *              {@code null}
 */
public record ResultHighlight(Set<String> terms, Query query) {

    /** Nothing to highlight: no result set, no session, or a query that does not parse. */
    public static final ResultHighlight NONE = new ResultHighlight(Set.of(), null);

    public ResultHighlight {
        terms = terms == null ? Set.of() : Set.copyOf(terms);
    }
}
