package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.junit.jupiter.api.Test;

import iped.engine.data.IPEDSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.SessionClosedException;

/**
 * The active result set of {@link SearchService} belongs to its case session
 * (runtime case switches of feature 005: Open Case, Recent Cases, the
 * near-live open after New Case). Item ids restart at 0 in every case, so a
 * result set that outlived its session would resolve its rows to unrelated
 * items of the next case. No case on disk is needed: the sessions are fakes,
 * and the result sets are installed directly or fail before reaching the
 * engine.
 *
 * <p>
 * The initial listing of a case that was just opened (task T150) follows the
 * same rule and, besides, never replaces a result set that got listed first
 * in its session (a search or filter refresh that ended before it).
 */
class SearchServiceSessionTest {

    private static final Path CASE_A = Path.of("case-a");
    private static final Path CASE_B = Path.of("case-b");

    private static ResultSet resultSet(String queryText) {
        MultiSearchResult rows = new MultiSearchResult();
        return new ResultSet(queryText, rows, 1, null, true, false, rows);
    }

    @Test
    void searchWithoutAnOpenSessionIsACancellation() {
        SearchService search = new SearchService(new FakeSessionManager());

        SessionClosedException e = assertThrows(SessionClosedException.class, () -> search.runSearch("x"));
        // existing callers catch the former "no case session is open" type
        assertInstanceOf(IllegalStateException.class, e);
        assertNull(search.getCurrent());
        assertNull(search.sortBy("name", true), "nothing to sort without a result set");
    }

    @Test
    void closingTheSessionDropsTheResultSetAndTheTimelineView() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        // the timeline flag is set even though the refresh fails without a session
        assertThrows(SessionClosedException.class, () -> search.setTimelineView(true));
        assertTrue(search.isTimelineView());

        CaseSession session = sessions.openSession(CASE_A, null);
        ResultSet listed = resultSet("*");
        assertTrue(search.install(session, listed));
        assertSame(listed, search.getCurrent());

        sessions.close();
        assertNull(search.getCurrent(), "the result set must not outlive its session");
        assertFalse(search.isTimelineView(), "the timeline view mode is reset with the result set");
        assertTrue(search.getHighlightTerms().isEmpty(), "the closed case's query must not drive highlights");
    }

    @Test
    void aResultSetOfAClosedSessionIsNeverInstalledInTheNextOne() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession caseA = sessions.openSession(CASE_A, null);
        sessions.close();
        CaseSession caseB = sessions.openSession(CASE_B, null);

        // a search of case A that finishes after the switch
        assertFalse(search.install(caseA, resultSet("from A")), "A's result set must be dropped");
        assertNull(search.getCurrent());

        ResultSet fromB = resultSet("from B");
        assertTrue(search.install(caseB, fromB));
        assertSame(fromB, search.getCurrent());
    }

    @Test
    void theResultSetIsHiddenAsSoonAsItsSessionIsNoLongerTheOpenOne() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession caseA = sessions.openSession(CASE_A, null);
        assertTrue(search.install(caseA, resultSet("from A")));

        // even when the close notification was missed
        sessions.replaceSilently(CASE_B, null);
        assertNull(search.getCurrent(), "case B must never see case A's result set");
        assertNull(search.sortBy("name", true), "nor sort it");
    }

    @Test
    void aNearLiveReloadKeepsTheResultSet() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession session = sessions.openSession(CASE_A, FakeSessionManager.emptySource());
        // no query text: the reload does not re-run a search on the source double
        ResultSet listed = resultSet(null);
        assertTrue(search.install(session, listed));

        // a reload swaps the source but keeps the session, and item ids are
        // stable across reloads: the result set stays valid
        sessions.reload(FakeSessionManager.emptySource());
        assertSame(listed, search.getCurrent());
    }

    @Test
    void aSearchInterruptedByACloseIsACancellation() {
        FakeSessionManager sessions = new FakeSessionManager();
        // the close lands while the search runs (Recent Cases, near-live
        // open, shutdown): the filter check is the first step of the search
        FilterStateService filters = new FilterStateService(sessions) {
            @Override
            public boolean hasQueryFilters() {
                sessions.close();
                return false;
            }
        };
        SearchService search = new SearchService(sessions, filters);
        sessions.openSession(CASE_A, null);

        SessionClosedException e = assertThrows(SessionClosedException.class, () -> search.runSearch("x"));
        assertTrue(e.getMessage().contains("closed during the search"), e.getMessage());
        assertNull(search.getCurrent());
    }

    @Test
    void theInitialListingFillsASessionThatListsNothingYet() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession session = sessions.openSession(CASE_A, null);

        ResultSet listing = resultSet("");
        assertTrue(search.installIfUnlisted(session, listing));
        assertSame(listing, search.getCurrent());
    }

    @Test
    void theInitialListingNeverReplacesAResultSetListedFirst() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession session = sessions.openSession(CASE_A, null);
        // the user searched (or a filter refreshed) before the listing ended
        ResultSet searched = resultSet("name:a*");
        assertTrue(search.install(session, searched));

        assertFalse(search.installIfUnlisted(session, resultSet("")), "the listing must yield to the search");
        assertSame(searched, search.getCurrent());
    }

    @Test
    void theInitialListingOfAClosedSessionIsDropped() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession caseA = sessions.openSession(CASE_A, null);
        sessions.close();
        CaseSession caseB = sessions.openSession(CASE_B, null);

        // the listing of case A ends after the switch to case B
        assertFalse(search.installIfUnlisted(caseA, resultSet("")), "A's listing must be dropped");
        assertNull(search.getCurrent());

        ResultSet listingB = resultSet("");
        assertTrue(search.installIfUnlisted(caseB, listingB), "B lists on its own");
        assertSame(listingB, search.getCurrent());
    }

    @Test
    void theInitialListingAfterAMissedCloseFillsTheNewSession() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession caseA = sessions.openSession(CASE_A, null);
        assertTrue(search.install(caseA, resultSet("from A")));

        // A's result set belongs to another session: it never blocks B's listing
        CaseSession caseB = sessions.replaceSilently(CASE_B, null);
        ResultSet listingB = resultSet("");
        assertTrue(search.installIfUnlisted(caseB, listingB));
        assertSame(listingB, search.getCurrent());
    }

    @Test
    void anInitialListingWithoutAnOpenSessionIsACancellation() {
        SearchService search = new SearchService(new FakeSessionManager());

        assertThrows(SessionClosedException.class, search::runInitialListing);
        assertNull(search.getCurrent());
    }

    @Test
    void anInitialListingInterruptedByACloseIsACancellation() {
        FakeSessionManager sessions = new FakeSessionManager();
        // the close lands while the listing runs: the filter check is the
        // first step of the search
        FilterStateService filters = new FilterStateService(sessions) {
            @Override
            public boolean hasQueryFilters() {
                sessions.close();
                return false;
            }
        };
        SearchService search = new SearchService(sessions, filters);
        sessions.openSession(CASE_A, null);

        assertThrows(SessionClosedException.class, search::runInitialListing);
        assertNull(search.getCurrent());
    }

    @Test
    void anInitialListingFailureWhileTheSessionStaysOpenIsNotHidden() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        sessions.openSession(CASE_A, null); // no engine source: the listing fails

        RuntimeException e = assertThrows(RuntimeException.class, search::runInitialListing);
        assertFalse(e instanceof SessionClosedException, "a real failure must not pass for a cancellation: " + e);
        assertNull(search.getCurrent());
    }

    @Test
    void aFailureWhileTheSessionStaysOpenIsNotHidden() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        sessions.openSession(CASE_A, null); // no engine source: the search fails

        RuntimeException e = assertThrows(RuntimeException.class, () -> search.runSearch("x"));
        assertFalse(e instanceof SessionClosedException, "a real failure must not pass for a cancellation: " + e);
        assertNull(search.getCurrent());
    }

    /**
     * The results table marks the names with the highlight query of the
     * result set it renders (task T110 with T096): the query the viewers get
     * from {@link SearchService#getHighlight()} while that result set is the
     * active one, still its own query when a newer result set replaced it
     * before the table repainted, and nothing once its session closed. The
     * facet values in that query are covered over a case by
     * {@code FacetHighlightParityTest}.
     */
    @Test
    void theTableHighlightQueryIsTheQueryOfTheRenderedResultSet() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession session = sessions.openSession(CASE_A, null);
        assertNull(search.getHighlightQuery(null));
        assertNull(search.getHighlightQuery(resultSet("*")), "a result set without a searcher has no query");

        Query first = new TermQuery(new Term("name", "report"));
        ResultSet listed = searchedBy(first);
        assertTrue(search.install(session, listed));
        assertSame(first, search.getHighlightQuery(listed));
        assertSame(search.getHighlight().query(), search.getHighlightQuery(listed),
                "the table and the viewers highlight the same query");

        ResultSet next = searchedBy(new TermQuery(new Term("name", "final")));
        assertTrue(search.install(session, next));
        assertSame(first, search.getHighlightQuery(listed), "the rows on screen keep the query they were listed by");
        assertSame(next.result().getIpedSearcher().getQuery(), search.getHighlightQuery(next));

        sessions.close();
        assertNull(search.getHighlightQuery(next), "the closed case's query must not mark names");
    }

    /**
     * Only the active result set of the open session keeps its highlight query
     * in the cache. The search job builds the query of a result set right after
     * installing it, before publishing it: when the session closes in between
     * (a case switch), or a newer result set replaced it, the query is still
     * answered, but the cache does not keep the result set, its searcher or
     * its source reachable.
     */
    @Test
    void onlyTheActiveResultSetKeepsItsHighlightQueryCached() {
        FakeSessionManager sessions = new FakeSessionManager();
        SearchService search = new SearchService(sessions);
        CaseSession caseA = sessions.openSession(CASE_A, null);

        Query first = new TermQuery(new Term("name", "report"));
        ResultSet listed = searchedBy(first);
        assertTrue(search.install(caseA, listed));
        assertSame(first, search.getHighlightQuery(listed));
        assertSame(listed, search.cachedHighlightQueryResultSet(), "the active result set keeps its query");

        // a newer result set of the same session: the one it replaced is answered, not cached
        ResultSet next = searchedBy(new TermQuery(new Term("name", "final")));
        assertTrue(search.install(caseA, next));
        assertSame(next.result().getIpedSearcher().getQuery(), search.getHighlightQuery(next));
        assertSame(next, search.cachedHighlightQueryResultSet());
        assertSame(first, search.getHighlightQuery(listed), "the replaced result set keeps its own query");
        assertSame(next, search.cachedHighlightQueryResultSet(), "the replaced result set must not be cached");

        // the case switches between the install of a result set and its publication
        ResultSet installed = searchedBy(new TermQuery(new Term("name", "draft")));
        assertTrue(search.install(caseA, installed));
        sessions.close();
        assertNull(search.cachedHighlightQueryResultSet(), "closing the case empties the cache");
        sessions.openSession(CASE_B, null);
        assertSame(installed.result().getIpedSearcher().getQuery(), search.getHighlightQuery(installed),
                "what the publication of the result set of the closed case asks");
        assertNull(search.cachedHighlightQueryResultSet(), "a result set of the closed case must not be cached");
    }

    /** A result set of a search by {@code query}, without query text (no term to enumerate). */
    private static ResultSet searchedBy(Query query) {
        MultiSearchResult rows = new MultiSearchResult();
        rows.setIpedSearcher(new IPEDSearcher((IPEDSource) null, query));
        return new ResultSet(null, rows, 1, null, true, false, rows);
    }
}
