package iped.rcp.views;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.ref.Reference;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;

/**
 * The last selection of the results views ({@link ResultSelectionLink}), as
 * what is created after it takes it: a results view, the one another view made
 * (task T233, inventory GA-04); the related items part, which lists no result
 * set, the one of any view (task T256, inventory TA-01); and neither, the one
 * of a case closed since (task T256). The parts themselves are in the SWTBot
 * {@code ResultsSelectionTest} and {@code AuxTablesTest}.
 */
class ResultSelectionLinkTest {

    private static final long GENERATION = 7;

    /** Two results views, by identity. */
    private final ResultSelectionLink.Listener table = new View();
    private final ResultSelectionLink.Listener gallery = new View();

    @BeforeEach
    @AfterEach
    void noSelection() {
        // the link is one per JVM
        ResultSelectionLink.caseClosed();
    }

    @Test
    void whatListsNoResultSetTakesTheLastSelectionOfAnyView() {
        assertNull(ResultSelectionLink.lastSelected(null), "no view selected anything");

        SelectionContext ofTheTable = selection(1);
        ResultSelectionLink.selected(table, GENERATION, new int[] { 3 }, 3, ofTheTable);
        assertSame(ofTheTable, ResultSelectionLink.lastSelected(null).selection());

        SelectionContext ofTheGallery = selection(2);
        ResultSelectionLink.selected(gallery, GENERATION, new int[] { 4, 5 }, 5, ofTheGallery);
        ResultSelectionLink.LinkedRows last = ResultSelectionLink.lastSelected(null);
        assertSame(ofTheGallery, last.selection(), "the last one, not the first");
        assertEquals(GENERATION, last.generation());
        assertArrayEquals(new int[] { 4, 5 }, last.rows());
        assertEquals(5, last.lead());
        Reference.reachabilityFence(ofTheTable);
        Reference.reachabilityFence(ofTheGallery);
    }

    @Test
    void aResultsViewTakesTheSelectionOfAnotherViewOnly() {
        SelectionContext ofTheTable = selection(1);
        ResultSelectionLink.selected(table, GENERATION, new int[] { 3 }, 3, ofTheTable);
        assertNull(ResultSelectionLink.lastSelected(table), "its own selection");
        assertSame(ofTheTable, ResultSelectionLink.lastSelected(gallery).selection());
        Reference.reachabilityFence(ofTheTable);
    }

    /** The item selection of the closed case is still held, here by the test: only the close ends it. */
    @Test
    void theSelectionOfAClosedCaseIsGivenNoMore() {
        SelectionContext ofTheClosedCase = selection(1);
        ResultSelectionLink.selected(table, GENERATION, new int[] { 3 }, 3, ofTheClosedCase);
        ResultSelectionLink.caseClosed();
        assertNull(ResultSelectionLink.lastSelected(null));
        assertNull(ResultSelectionLink.lastSelected(gallery));

        SelectionContext ofTheNextCase = selection(1);
        ResultSelectionLink.selected(table, GENERATION + 1, new int[] { 0 }, 0, ofTheNextCase);
        assertSame(ofTheNextCase, ResultSelectionLink.lastSelected(null).selection());
        Reference.reachabilityFence(ofTheClosedCase);
        Reference.reachabilityFence(ofTheNextCase);
    }

    private static SelectionContext selection(int id) {
        ItemId item = new ItemId(0, id);
        return new SelectionContext(item, List.of(item), "iped.rcp.views.part.results");
    }

    /** A results view that only names itself as the source of its selections. */
    private static final class View implements ResultSelectionLink.Listener {

        @Override
        public void rowsSelected(long generation, int[] rows, int lead, SelectionContext selection) {
            // not registered: nothing follows
        }
    }
}
