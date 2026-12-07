package iped.rcp.views;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.IJobChangeListener;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Event;
import org.junit.jupiter.api.Test;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.FakeSessionManager;

/**
 * Task T168 (inventory TB-14, FR-007): the checked-state keys of the results
 * views act on rows of the result set the view lists, and a row out of its
 * range (a row of a bigger result set the view no longer lists, or the
 * {@code -1} of no row) is left out instead of reading another item or failing:
 * Space with only such rows checks nothing, and with rows in range the first
 * row in range decides the new state (legacy first-row semantics). Before
 * T168, {@code toggleChecked} read {@code getItem(rows[0])} without a range
 * check. Task T170: the check items of the context menu set the rows in range
 * to one value. Review of the wave 3 integration: the loop of the check with
 * the related items (Ctrl/Alt+R/P/F/D and the "advanced check" submenu) stops
 * at a cancel keeping the rows done, follows the source of the session row by
 * row, and writes nothing into a case that replaced the one of the action.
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
                        () -> repaints++, ui, null);
                CheckActions.checkWithRelated(new int[] { -1 }, THREE_ROWS, related, false, null, bookmarks,
                        () -> repaints++, ui, null);
                CheckActions.checkWithRelated(new int[] { 0 }, null, related, true, null, bookmarks,
                        () -> repaints++, ui, null);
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

    // ------------------------------------------------------------------
    // the loop of the check with the related items (review of the wave 3 integration)

    /** Item {@code id} of source 0. */
    private static IItemId engineItem(int id) {
        return new iped.engine.data.ItemId(0, id);
    }

    /** The related items of the loop tests: item {@code n} has the items {@code 100 + n} and {@code 200 + n}. */
    private static Iterable<IItemId> twoRelated(IItemId item) {
        return List.of(engineItem(100 + item.getId()), engineItem(200 + item.getId()));
    }

    /** A progress that cancels when asked for the {@code cancelAt}-th time (counted from 1), and keeps the steps. */
    private static final class Steps implements CheckActions.Progress {

        private final int cancelAt;
        private int asked;
        long max = -1;
        final List<Long> done = new ArrayList<>();

        Steps(int cancelAt) {
            this.cancelAt = cancelAt;
        }

        @Override
        public boolean isCanceled() {
            return ++asked >= cancelAt;
        }

        @Override
        public void setMaximum(long newMax) {
            max = newMax;
        }

        @Override
        public void setProgress(long step) {
            done.add(step);
        }
    }

    @Test
    void theLoopWritesEachRowWithItsRelatedItemsOnce() {
        FakeSessionManager sessions = new FakeSessionManager();
        CaseSession session = sessions.openSession(Path.of("case"), FakeSessionManager.emptySource());
        Steps steps = new Steps(Integer.MAX_VALUE);

        IStatus status = CheckActions.checkWithRelated(session, List.of(engineItem(10), engineItem(11)),
                CheckActions.Related.SUBITEMS, true, sessions, bookmarks, (source, item, related) -> twoRelated(item),
                steps);

        assertTrue(status.isOK(), status.toString());
        assertEquals(List.of("[10, 110, 210, 11, 111, 211] true"), bookmarks.writes, "one write, in the legacy order");
        assertEquals(2, steps.max, "one step per highlighted row");
        assertEquals(List.of(1L, 2L), steps.done);
    }

    /**
     * The cancel of the legacy progress stops before the next row and keeps
     * the rows done until then, with their related items, as the legacy loop
     * ({@code ResultTableListener.java:317-367}) does.
     */
    @Test
    void aCancelKeepsTheRowsDoneWithTheirRelatedItems() {
        FakeSessionManager sessions = new FakeSessionManager();
        CaseSession session = sessions.openSession(Path.of("case"), FakeSessionManager.emptySource());

        IStatus status = CheckActions.checkWithRelated(session,
                List.of(engineItem(10), engineItem(11), engineItem(12)), CheckActions.Related.PARENT, false,
                sessions, bookmarks, (source, item, related) -> twoRelated(item), new Steps(2));

        assertTrue(status.isOK(), status.toString());
        assertEquals(List.of("[10, 110, 210] false"), bookmarks.writes, "the first row only");

        bookmarks.writes.clear();
        status = CheckActions.checkWithRelated(session, List.of(engineItem(10)), CheckActions.Related.PARENT, true,
                sessions, bookmarks, (source, item, related) -> twoRelated(item), new Steps(1));
        assertEquals(IStatus.CANCEL, status.getSeverity(), "canceled before the first row");
        assertTrue(bookmarks.writes.isEmpty(), "nothing to write: " + bookmarks.writes);
    }

    /**
     * A case that replaced the one of the action while the loop runs: nothing
     * is written (the items of the old case would be other items of the new
     * one), and the loop stops at the next row; a failure of a row after the
     * switch is the cancellation, not an error.
     */
    @Test
    void aCaseReplacedDuringTheLoopWritesNothing() {
        FakeSessionManager sessions = new FakeSessionManager();
        CaseSession session = sessions.openSession(Path.of("case"), FakeSessionManager.emptySource());
        List<Integer> resolved = new ArrayList<>();

        IStatus status = CheckActions.checkWithRelated(session,
                List.of(engineItem(10), engineItem(11), engineItem(12)), CheckActions.Related.REFERENCING, true,
                sessions, bookmarks, (source, item, related) -> {
                    resolved.add(item.getId());
                    if (item.getId() == 11) {
                        sessions.replaceSilently(Path.of("other"), FakeSessionManager.emptySource());
                    }
                    return twoRelated(item);
                }, CheckActions.NO_PROGRESS);

        assertEquals(IStatus.CANCEL, status.getSeverity(), status.toString());
        assertTrue(bookmarks.writes.isEmpty(), "nothing may be written into the other case: " + bookmarks.writes);
        assertEquals(List.of(10, 11), resolved, "the loop stops at the next row");

        // the last row read, then the case replaced: nothing written either
        FakeSessionManager again = new FakeSessionManager();
        CaseSession first = again.openSession(Path.of("case"), FakeSessionManager.emptySource());
        status = CheckActions.checkWithRelated(first, List.of(engineItem(10)), CheckActions.Related.SUBITEMS, true,
                again, bookmarks, (source, item, related) -> {
                    again.replaceSilently(Path.of("other"), FakeSessionManager.emptySource());
                    return twoRelated(item);
                }, CheckActions.NO_PROGRESS);
        assertEquals(IStatus.CANCEL, status.getSeverity());
        assertTrue(bookmarks.writes.isEmpty(), "nothing may be written into the other case: " + bookmarks.writes);

        // a row that fails because the case went away: a cancellation, nothing written
        FakeSessionManager failing = new FakeSessionManager();
        CaseSession closing = failing.openSession(Path.of("case"), FakeSessionManager.emptySource());
        status = CheckActions.checkWithRelated(closing, List.of(engineItem(10)), CheckActions.Related.SUBITEMS, true,
                failing, bookmarks, (source, item, related) -> {
                    failing.replaceSilently(Path.of("other"), FakeSessionManager.emptySource());
                    throw new IOException("this IndexReader is closed");
                }, CheckActions.NO_PROGRESS);
        assertEquals(IStatus.CANCEL, status.getSeverity(), status.toString());
        assertTrue(bookmarks.writes.isEmpty());

        // a failure in the open session is an error, and nothing is written
        status = CheckActions.checkWithRelated(failing.getSession(), List.of(engineItem(10)),
                CheckActions.Related.SUBITEMS, true, failing, bookmarks, (source, item, related) -> {
                    throw new IOException("a broken index");
                }, CheckActions.NO_PROGRESS);
        assertEquals(IStatus.ERROR, status.getSeverity(), status.toString());
        assertTrue(bookmarks.writes.isEmpty());
    }

    /**
     * Each row is read in the source of the session at that row: a near-live
     * reload during the loop swaps it (the replaced one is closed one reload
     * later), and the rows after it go to the new one.
     */
    @Test
    void eachRowIsReadInTheSourceOfTheSessionAtThatRow() {
        FakeSessionManager sessions = new FakeSessionManager();
        IPEDMultiSource before = FakeSessionManager.emptySource();
        IPEDMultiSource after = FakeSessionManager.emptySource();
        CaseSession session = sessions.openSession(Path.of("case"), before);
        List<IPEDMultiSource> read = new ArrayList<>();

        IStatus status = CheckActions.checkWithRelated(session, List.of(engineItem(10), engineItem(11)),
                CheckActions.Related.REFERENCED_BY, true, sessions, bookmarks, (source, item, related) -> {
                    read.add(source);
                    if (item.getId() == 10) {
                        sessions.reload(after);
                    }
                    return List.of();
                }, CheckActions.NO_PROGRESS);

        assertTrue(status.isOK(), status.toString());
        assertEquals(2, read.size());
        assertTrue(read.get(0) == before && read.get(1) == after, "the second row is read in the reloaded source");
        assertEquals(List.of("[10, 11] true"), bookmarks.writes, "a reload keeps the session: the rows are written");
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
