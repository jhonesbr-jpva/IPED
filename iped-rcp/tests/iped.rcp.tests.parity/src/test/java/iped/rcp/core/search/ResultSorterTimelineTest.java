package iped.rcp.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.properties.BasicProps;

/**
 * The rows of the timeline view of the table (task T081: one
 * {@link TimeItemId} per time stamp and event of an item) sorted by
 * {@link BasicProps#TIMESTAMP} or {@link BasicProps#TIME_EVENT} follow their
 * own value, as the legacy {@code RowComparator} sorts them
 * ({@code RowComparator.java:259-267}), and not every value of their item: the
 * sort the session puts back on each new result set (task T164) reaches the
 * timeline view through its toggle. Only the rows are read: no source is
 * needed.
 */
class ResultSorterTimelineTest {

    /**
     * The engine order of the expansion: the rows of each item together, in
     * the order of its time stamps. Item 1 has the time stamps of ordinals 1
     * and 5, item 2 those of ordinals 3 and 5, item 3 the one of ordinal 0.
     */
    private static MultiSearchResult expanded() {
        IItemId[] rows = { row(1, 1, 7), row(1, 5, 2), row(2, 3, 4), row(2, 5, 9), row(3, 0, 2) };
        float[] scores = { 0.1f, 0.2f, 0.3f, 0.4f, 0.5f };
        return new MultiSearchResult(rows, scores);
    }

    private static TimeItemId row(int id, int timeStampOrd, int timeEventOrd) {
        return new TimeItemId(null, 0, id, timeStampOrd, timeEventOrd);
    }

    @Test
    void timeStampSortsEachRowByItsOwnTimeStamp() throws IOException {
        MultiSearchResult input = expanded();
        MultiSearchResult sorted = ResultSorter.sort(null, input, BasicProps.TIMESTAMP, true);
        // ties (ordinal 5) keep the engine order
        assertRows(sorted, input, 4, 0, 2, 1, 3);
        assertEquals(0, ((TimeItemId) sorted.getItem(0)).getTimeStampOrd());
        assertEquals(5, ((TimeItemId) sorted.getItem(4)).getTimeStampOrd());
    }

    @Test
    void descendingIsTheExactReverse() throws IOException {
        MultiSearchResult input = expanded();
        MultiSearchResult sorted = ResultSorter.sort(null, input, BasicProps.TIMESTAMP, false);
        // inventory DV-01: the exact reverse of the ascending order, ties included
        assertRows(sorted, input, 3, 1, 2, 0, 4);
    }

    @Test
    void timeEventSortsEachRowByItsOwnEvent() throws IOException {
        MultiSearchResult input = expanded();
        MultiSearchResult sorted = ResultSorter.sort(null, input, BasicProps.TIME_EVENT, true);
        assertRows(sorted, input, 1, 4, 2, 0, 3);
    }

    /** {@code sorted} lists the rows of {@code input} at {@code order}, the very objects, with their scores. */
    private static void assertRows(MultiSearchResult sorted, MultiSearchResult input, int... order) {
        assertEquals(order.length, sorted.getLength());
        for (int i = 0; i < order.length; i++) {
            assertSame(input.getItem(order[i]), sorted.getItem(i), "row " + i);
            assertEquals(input.getScore(order[i]), sorted.getScore(i), "score of row " + i);
        }
    }
}
