package iped.rcp.core.search;

/**
 * A query that does not parse (task T257, inventory BU-08): the syntax error
 * the query parser of the engine reported for it, with the message of the
 * parser ({@code ParseException} or {@code QueryNodeException} of
 * {@code QueryBuilder}).
 *
 * <p>
 * The listings of the active result set never fail with it: a search, a
 * refresh or the refresh of a near-live reload whose query does not parse
 * lists nothing, as the legacy {@code AppListener.updateFileListing}, which
 * empties the result before it builds the searcher of the query and only
 * prints the failure of that searcher ({@code AppListener.java:61,88-102}).
 * {@link SearchService#runSearch(String, SearchService.SearchCancel)} throws
 * it after the empty result set is listed, so the search bar can say why
 * (divergence DV-135); the count and the search of the extension API, and
 * {@link SearchService#searchExcluding}, throw it in place of a result.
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
