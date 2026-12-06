package iped.rcp.views;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.IJobChangeListener;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Event;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.search.ResultSet;

/**
 * Task T168 (inventory TB-14, FR-007): the checked-state keys of the results
 * views act on rows of the result set the view lists, and a row out of its
 * range (a row of a bigger result set the view no longer lists, or the
 * {@code -1} of no row) is left out instead of reading another item or failing:
 * Space with only such rows checks nothing, and with rows in range the first
 * row in range decides the new state (legacy first-row semantics). Before
 * T168, {@code toggleChecked} read {@code getItem(rows[0])} without a range
 * check. Task T170: the check items of the context menu set the rows in range
 * to one value.
 */
class CheckActionsTest {

    /** Items 10, 11 and 12 at rows 0, 1 and 2. */
    private static final ResultSet THREE_ROWS = resultSet(10, 11, 12);

    private final CheckedStates bookmarks = new CheckedStates();
    private final DirectUi ui = new DirectUi();
    private int repaints;

    /** The checked states of a session in memory, with every bulk write recorded. */
    private static final class CheckedStates extends BookmarkService {

        final Set<ItemId> checked = new HashSet<>();
        final List<String> writes = new ArrayList<>();

        @Override
        public boolean isChecked(ItemId item) {
            return checked.contains(item);
        }

        @Override
        public void setCheckedEngine(Collection<IItemId> engineIds, boolean value) {
            List<Integer> ids = new ArrayList<>();
            for (IItemId engineId : engineIds) {
                ItemId item = new ItemId(engineId.getSourceId(), engineId.getId());
                if (value) {
                    checked.add(item);
                } else {
                    checked.remove(item);
                }
                ids.add(engineId.getId());
            }
            writes.add(ids + " " + value);
        }
    }

    /** Runs what the views post to the UI thread at once. */
    private static final class DirectUi extends UISynchronize {

        @Override
        public void syncExec(Runnable runnable) {
            runnable.run();
        }

        @Override
        public void asyncExec(Runnable runnable) {
            runnable.run();
        }

        @Override
        protected boolean isUIThread(Thread thread) {
            return true;
        }

        @Override
        protected void showBusyWhile(Runnable runnable) {
            runnable.run();
        }

        @Override
        protected boolean dispatchEvents() {
            return false;
        }
    }

    private static ResultSet resultSet(int... ids) {
        IItemId[] items = new IItemId[ids.length];
        for (int i = 0; i < ids.length; i++) {
            items[i] = new iped.engine.data.ItemId(0, ids[i]);
        }
        MultiSearchResult result = new MultiSearchResult(items, new float[ids.length]);
        return new ResultSet("q", result, 1, null, true, false, result);
    }

    private void toggle(int... rows) {
        CheckActions.toggleChecked(rows, THREE_ROWS, bookmarks, () -> repaints++, ui);
    }

    @Test
    void spaceOnARowOutOfTheListedResultSetChecksNothing() {
        // rows 3 and 7: rows of a bigger result set the view no longer lists
        toggle(3);
        toggle(7);
        toggle(Integer.MAX_VALUE);

        assertTrue(bookmarks.writes.isEmpty(), "no item may be checked: " + bookmarks.writes);
        assertTrue(bookmarks.checked.isEmpty());
        assertEquals(0, repaints, "nothing changed, nothing to repaint");
    }

    @Test
    void spaceOnNoRowChecksNothing() {
        toggle(-1);
        toggle();
        CheckActions.toggleChecked(new int[] { 0 }, null, bookmarks, () -> repaints++, ui);

        assertTrue(bookmarks.writes.isEmpty(), "no item may be checked: " + bookmarks.writes);
        assertEquals(0, repaints);
    }

    @Test
    void rowsOutOfRangeAreLeftOutAndTheFirstRowInRangeDecides() {
        bookmarks.checked.add(new ItemId(0, 11));

        // row 1 (item 11, checked) is the first row in range: every row in range is unchecked
        toggle(-1, 1, 2, 3, 9);

        assertEquals(List.of("[11, 12] false"), bookmarks.writes);
        assertTrue(bookmarks.checked.isEmpty());
        assertEquals(1, repaints);
    }

    @Test
    void spaceTogglesTheRowsFromTheStateOfTheFirstRow() {
        bookmarks.checked.add(new ItemId(0, 12));

        // row 0 (item 10) is unchecked: every row is checked, row 2 included
        toggle(0, 2);
        assertEquals(List.of("[10, 12] true"), bookmarks.writes);
        assertEquals(Set.of(new ItemId(0, 10), new ItemId(0, 12)), bookmarks.checked);

        // now row 0 is checked: both are unchecked
        toggle(0, 2);
        assertEquals(List.of("[10, 12] true", "[10, 12] false"), bookmarks.writes);
        assertTrue(bookmarks.checked.isEmpty());
        assertEquals(2, repaints);
    }

    /**
     * "Check highlighted items" and "Uncheck highlighted items" of the context
     * menu of the results views (task T170, legacy
     * {@code ResultTableListener.itemSelection(value)}): every highlighted row
     * takes the value, whatever the state of the first row, in one bulk write,
     * and rows out of the listed result set are left out.
     */
    @Test
    void theMenuItemsSetEveryHighlightedRowWhateverItsState() {
        bookmarks.checked.add(new ItemId(0, 10));

        // row 0 (item 10) is already checked: "check" still checks every row in range
        CheckActions.setChecked(new int[] { -1, 0, 2, 5 }, THREE_ROWS, true, bookmarks, () -> repaints++, ui);
        assertEquals(List.of("[10, 12] true"), bookmarks.writes);
        assertEquals(Set.of(new ItemId(0, 10), new ItemId(0, 12)), bookmarks.checked);

        // row 1 (item 11) is unchecked: "uncheck" still unchecks every row
        CheckActions.setChecked(new int[] { 1, 0 }, THREE_ROWS, false, bookmarks, () -> repaints++, ui);
        assertEquals(List.of("[10, 12] true", "[11, 10] false"), bookmarks.writes);
        assertEquals(Set.of(new ItemId(0, 12)), bookmarks.checked);
        assertEquals(2, repaints);
    }

    @Test
    void theMenuItemsWithoutARowInRangeSetNothing() {
        CheckActions.setChecked(new int[] { 3, 7 }, THREE_ROWS, true, bookmarks, () -> repaints++, ui);
        CheckActions.setChecked(new int[0], THREE_ROWS, false, bookmarks, () -> repaints++, ui);
        CheckActions.setChecked(new int[] { 0 }, null, true, bookmarks, () -> repaints++, ui);

        assertTrue(bookmarks.writes.isEmpty(), "no item may be set: " + bookmarks.writes);
        assertTrue(bookmarks.checked.isEmpty());
        assertEquals(0, repaints, "nothing changed, nothing to repaint");
    }

    /**
     * Ctrl/Alt+R/P/F/D on rows out of range: nothing is resolved, so no job
     * is scheduled (the job would read the items of the rows in the session).
     */
    @Test
    void checkWithRelatedOnRowsOutOfRangeSchedulesNothing() {
        Thread caller = Thread.currentThread();
        List<String> scheduled = new ArrayList<>();
        IJobChangeListener listener = new JobChangeAdapter() {
            @Override
            public void scheduled(IJobChangeEvent event) {
                if (Thread.currentThread() == caller) {
                    scheduled.add(event.getJob().getName());
                }
            }
        };
        Job.getJobManager().addJobChangeListener(listener);
        try {
            for (CheckActions.Related related : CheckActions.Related.values()) {
                CheckActions.checkWithRelated(new int[] { 3, 4 }, THREE_ROWS, related, true, null, bookmarks,
                        () -> repaints++, ui);
                CheckActions.checkWithRelated(new int[] { -1 }, THREE_ROWS, related, false, null, bookmarks,
                        () -> repaints++, ui);
                CheckActions.checkWithRelated(new int[] { 0 }, null, related, true, null, bookmarks,
                        () -> repaints++, ui);
            }
        } finally {
            Job.getJobManager().removeJobChangeListener(listener);
        }

        assertTrue(scheduled.isEmpty(), "no job may be scheduled: " + scheduled);
        assertTrue(bookmarks.writes.isEmpty());
        assertEquals(0, repaints);
    }

    /**
     * The Space key of a results view goes through {@link ResultKeyActions}
     * with the rows and the result set the view lists: a row out of that
     * result set checks nothing, but the key is still taken (the native
     * single-row check of the table must not run).
     */
    @Test
    void theSpaceKeyOfAViewTakesTheKeyAndLeavesRowsOutOfRangeOut() {
        Event outOfRange = space();
        assertTrue(ResultKeyActions.handle(outOfRange,
                new ResultKeyActions.Target(new int[] { 5 }, THREE_ROWS, () -> repaints++), bookmarks, null, ui));
        assertFalse(outOfRange.doit, "the key is taken");
        assertTrue(bookmarks.writes.isEmpty(), "no item may be checked: " + bookmarks.writes);
        assertEquals(0, repaints);

        Event inRange = space();
        assertTrue(ResultKeyActions.handle(inRange,
                new ResultKeyActions.Target(new int[] { 1 }, THREE_ROWS, () -> repaints++), bookmarks, null, ui));
        assertFalse(inRange.doit);
        assertEquals(List.of("[11] true"), bookmarks.writes, "the item of row 1 of the listed result set");
        assertEquals(1, repaints);
    }

    private static Event space() {
        Event event = new Event();
        event.character = ' ';
        event.keyCode = ' ';
        event.stateMask = SWT.NONE;
        event.doit = true;
        return event;
    }
}
