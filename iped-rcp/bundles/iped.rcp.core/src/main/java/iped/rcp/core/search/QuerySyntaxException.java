package iped.rcp.core.search;

/**
 * A query that does not parse (task T257, inventory BU-08): the syntax error
 * the query parser of the engine reported for it, with the message of the
 * parser ({@code ParseException} or {@code QueryNodeException} of
 * {@code QueryBuilder}).
 *
 * <p>
 * A listing of the active result set whose query does not parse — a search,
 * a refresh, the refresh of a near-live reload — lists nothing, as the legacy
 * {@code AppListener.updateFileListing}, which empties the result before it
 * builds the searcher of the query and only prints the failure of that
 * searcher ({@code AppListener.java:61,88-102}): the refreshes return the
 * empty result set, and only
 * {@link SearchService#runSearch(String, SearchService.SearchCancel)} throws
 * this failure, once the empty result set is listed, so the search bar can
 * say why (divergence DV-135). The count and the search of the extension API,
 * and {@link SearchService#searchExcluding}, which install nothing, throw it
 * in place of a result.
 *
 * <p>
 * An {@link IllegalArgumentException}, as the syntax errors of the search
 * service were before (task T016), so the callers that catch those keep
 * working.
 */
public final class QuerySyntaxException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    private final String queryText;

    /**
     * @param queryText the query that does not parse ({@code null}: the empty
     *                  query)
     * @param message   the message of the parser
     * @param cause     the failure of the parser, or {@code null}
     */
    public QuerySyntaxException(String queryText, String message, Throwable cause) {
        super(message, cause);
        this.queryText = queryText == null ? "" : queryText; //$NON-NLS-1$
    }

    /** The query that does not parse. */
    public String queryText() {
        return queryText;
    }
}
