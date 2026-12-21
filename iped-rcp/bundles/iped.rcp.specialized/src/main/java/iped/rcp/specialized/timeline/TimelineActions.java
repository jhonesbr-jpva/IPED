package iped.rcp.specialized.timeline;

import java.lang.reflect.InvocationTargetException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineAggregator.Bars;
import iped.rcp.core.timeline.TimelineAggregator.Base;
import iped.rcp.core.timeline.TimelineAggregator.Request;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.core.timeline.TimelineState.Interval;

/**
 * What the menus and the gestures of the time chart do (task T141;
 * inventories TL-02, TL-05, TL-06, TL-08, TL-10 and TL-12): the filter of the
 * chart put in its slot and the listing done again, as the legacy
 * {@code filterSelection} and {@code updateFileListing}
 * ({@code IpedChartPanel.java:925-932}); the items of the bars highlighted in
 * the table — a {@link SelectionContext} published with the origin
 * {@link #ORIGIN}, which the results table follows (legacy
 * {@code BitSetHighlightWorker}, {@code HighlightWorker.java:42-76}) — or
 * checked through {@link BookmarkService#setCheckedEngine} (legacy
 * {@code CheckWorker} and {@code EventPeriodCheckWorker}); and the range of the
 * highlights of the table (legacy {@code showSelection}).
 *
 * <p>
 * The items of the bars are read from the doc values of the fields of the
 * events over the items the table lists ({@link TimelineAggregator#items}): the
 * legacy reads the items of each bar from the base of the chart and acts on
 * the rows of the table that hold one, which are those items. The work runs
 * behind a {@link ProgressMonitorDialog}, cancelable, as the legacy modal
 * progress dialog; the listing in a Job. UI thread, unless a method says
 * otherwise.
 *
 * <p>
 * Split by bookmark (task T100), the actions take the items of the bookmarks
 * of the subplots they act on ({@link TimelineAggregator#items(Base, Request, Bars, Collection, java.util.function.BooleanSupplier)}):
 * the legacy subplots read the items of their bars from their own datasets,
 * each filtered by its bookmark.
 *
 * <p>
 * No text of an exception reaches the screen (task T261; inventories TL-04 and
 * TL-06): the legacy chart only prints its failures — the count
 * ({@code IpedChartsPanel.createDataSets}), the query of the chart that does
 * not parse ({@code IpedChartsPanel.getQuery}) and the workers that highlight
 * and check ({@code BitSetHighlightWorker.java:160-161,190-191}). A filter of
 * the chart that does not parse leaves its slot and the listing goes on
 * without it ({@link #listAgain}); a failure reading the items of the bars
 * goes to the log ({@link #listedItems(Bars, String)}); the count that fails is
 * the part's ({@code TimelinePart}). Insufficient memory keeps the warning of
 * the catalogs (DV-16). The SWTBot harness forces each failure through
 * {@link #setFailureHook}.
 */
public final class TimelineActions {

    /** The origin of the selections the chart publishes ({@code iped.rcp.specialized.*}, followed by the table). */
    public static final String ORIGIN = TimelineState.SLOT;

    /** What a check does to each item. */
    public enum CheckMode {
        /** every item checked (legacy {@code EventPeriodCheckWorker} of a bar, the legend "check") */
        CHECK,
        /** every item unchecked (the legend "uncheck") */
        UNCHECK,
        /** each item the opposite of what it was (legacy {@code CheckWorker}, DS-07(e)) */
        TOGGLE
    }

    /** Where the test hook of the SWTBot harness can force a failure of the chart (task T261). */
    public enum FailurePoint {
        /** the count of the chart, at the start of its Job ({@code TimelinePart}) */
        COUNT,
        /**
         * the filter of the chart, in the Job of {@link #listAgain}, right before
         * it goes to its slot: an {@link IllegalArgumentException} thrown there
         * is a filter that does not parse, as {@code TimelineQueries.filterQuery}
         * throws it
         */
        FILTER,
        /** the reading of the items of the bars, behind the progress dialog, before the items are read */
        BAR_ITEMS
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(TimelineActions.class);

    /** The test hook of the SWTBot harness, or {@code null} (task T261). */
    private static volatile Consumer<FailurePoint> failureHook;

    private final TimelineSession chart;
    private final ICaseSessionManager sessions;
    private final SearchService search;
    private final FilterStateService filters;
    private final BookmarkService bookmarks;
    private final ESelectionService selection;
    private final IEclipseContext applicationContext;
    private final Supplier<Shell> shell;

    /** The number of the newest request of {@link #rangeOf}: an older one applies nothing. */
    private final AtomicLong rangeRequests = new AtomicLong();

    /** The Job of the newest {@link #rangeOf}, canceled by the next request. UI thread. */
    private Job rangeJob;

    /**
     * @param filters the filter service, {@code null} when the workbench has
     *                none (the chart then cannot filter)
     */
    public TimelineActions(TimelineSession chart, ICaseSessionManager sessions, SearchService search,
            FilterStateService filters, BookmarkService bookmarks, ESelectionService selection,
            IEclipseContext applicationContext, Supplier<Shell> shell) {
        this.chart = chart;
        this.sessions = sessions;
        this.search = search;
        this.filters = filters;
        this.bookmarks = bookmarks;
        this.selection = selection;
        this.applicationContext = applicationContext;
        this.shell = shell;
    }

    private TimelineState state() {
        return chart.state();
    }

    /** The label of the slot of the chart (inventory DV-16: the legacy title "Timeline" from the catalogs). */
    public static String slotLabel() {
        return Messages.getString("TimeLineGraph.filterLabel");
    }

    /**
     * Test hook of the SWTBot harness (task T261): {@code hook} runs at each
     * {@link FailurePoint}, on the thread of the work, and may throw there to
     * force the failure of that path; {@code null} for none (the default).
     *
     * @return the previous hook
     */
    public static Consumer<FailurePoint> setFailureHook(Consumer<FailurePoint> hook) {
        Consumer<FailurePoint> previous = failureHook;
        failureHook = hook;
        return previous;
    }

    /** Runs the test hook at {@code point}, if there is one ({@link #setFailureHook}). Any thread. */
    public static void failurePoint(FailurePoint point) {
        Consumer<FailurePoint> hook = failureHook;
        if (hook != null) {
            hook.accept(point);
        }
    }

    // ------------------------------------------------------------------
    // the filter of the chart

    /**
     * Puts the filter of the chart in its slot, or clears the slot, and lists
     * the results again, in a Job (legacy {@code filterSelection}), for the
     * case session open when the user acted: a session closed or replaced
     * before the Job runs, or while it puts the filter, gets no filter
     * ({@link TimelineState#publishFor}).
     *
     * <p>
     * Only a failure to put the filter is the chart's own: a filter of the
     * chart that does not parse ({@code TimelineQueries.filterQuery}). As the
     * legacy, whose {@code getQuery} then prints the failure and gives no
     * filter, and with no dialog (task T261), the filter of the chart leaves
     * its slot ({@link TimelineState#withdraw}: the intervals and the events
     * left out stay, as the legacy keeps them), the ERROR goes to the log, and
     * the listing goes on without it. A listing that fails after the filter is
     * in its slot is not the chart's: the query of the listings, the newest
     * search of the bar (task T222), may not parse. The filter of the chart
     * then stays in its slot, as the filters of the other filterers do, and no
     * dialog opens, as the legacy listings show none
     * ({@code AppListener.updateFileListing}); one WARN with the message of the
     * parser (wave 5 integration, 2026-12-18; the empty listing of such a
     * query is task T257).
     */
    public void listAgain() {
        if (filters == null) {
            LOGGER.warn("No filter service: the filter of the time chart is not applied to the listing");
            return;
        }
        CaseSession session = sessions.getSession();
        if (session == null) {
            return;
        }
        Job job = Job.create("timeline-filter", monitor -> {
            try {
                failurePoint(FailurePoint.FILTER);
                if (!state().publishFor(sessions, session, filters, slotLabel())) {
                    return Status.CANCEL_STATUS;
                }
            } catch (SessionClosedException e) {
                LOGGER.debug("Time chart filter not applied: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (IllegalArgumentException e) {
                // T261: the filter that does not parse leaves its slot, and the listing goes on without it
                LOGGER.error("The filter of the time chart does not parse: the listing goes on without it", e);
                if (sessions.getSession() != session) {
                    return Status.CANCEL_STATUS;
                }
                state().withdraw(filters);
            } catch (RuntimeException e) {
                LOGGER.error("Error applying the filter of the time chart", e);
                return Status.error(String.valueOf(e.getMessage()), e);
            }
            try {
                search.refresh();
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                LOGGER.debug("Listing after the filter of the time chart not done: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (IllegalArgumentException e) {
                LOGGER.warn("Listing after the filter of the time chart not done: the query of the listings does not"
                        + " parse: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Error listing the results after the filter of the time chart", e);
                return Status.error(String.valueOf(e.getMessage()), e);
            }
        });
        job.setSystem(true);
        job.schedule();
    }

    /** "Filter before/after a date" (legacy {@code PlotPopupMenu}): the interval, applied. */
    public void filter(Interval interval) {
        state().addInterval(interval);
        state().setApplyFilters(true);
        listAgain();
    }

    /**
     * "Highlight before/after a date": the interval is added, as the legacy
     * {@code addFilter}, and the items of the bars drawn in it are added to
     * the highlighted ones; the slot changes at the next listing of the chart.
     *
     * @param bookmarks the bookmarks of the subplots drawn, whose items the
     *                  bars take (task T100), or {@code null} for the single
     *                  series
     */
    public void highlightNew(Interval interval, Collection<String> bookmarks) {
        state().addInterval(interval);
        highlight(drawnBars(interval.start(), interval.end()), false, bookmarks);
    }

    /** "Filter defined ranges" and the Shift+drag of a chart that filters: apply and list. */
    public void filterIntervals() {
        state().setApplyFilters(true);
        listAgain();
    }

    /** "Delete range": the interval goes, the filter is off without filters, and the listing follows. */
    public void deleteInterval(Interval interval) {
        state().removeInterval(interval);
        if (!state().hasFilters()) {
            state().setApplyFilters(false);
        }
        listAgain();
    }

    /** "Apply defined filters" of the menu of the chart: only with something to filter (legacy). */
    public void applyDefinedFilters(boolean apply) {
        if (!state().hasFilters()) {
            return;
        }
        state().setApplyFilters(apply);
        listAgain();
    }

    /** "Clear defined filters" (legacy {@code removeAllFilters}): intervals and events left out go. */
    public void clearDefinedFilters() {
        state().clearFilters();
        listAgain();
    }

    /** "Remove from / Reinclude in result set" of the legend: the events, and the filter follows. */
    public void exclude(Collection<String> events, boolean exclude) {
        for (String event : events) {
            state().setExcluded(event, exclude);
        }
        state().setApplyFilters(state().hasFilters());
        listAgain();
    }

    /** "Hide on chart"/"Show" of the legend. */
    public void hide(Collection<String> events, boolean hide) {
        for (String event : events) {
            state().setHidden(event, hide);
        }
    }

    // ------------------------------------------------------------------
    // the bars an action takes

    /**
     * The bars drawn in {@code [first, last]} (DS-07(c), as the entities of
     * the legacy rendering the {@code HighlightWorker} walks,
     * {@code HighlightWorker.java:52-63}): the periods that start in it and
     * meet the visible range, of the series not hidden.
     *
     * @param first the first instant, or {@code null} for an open start
     * @param last  the last instant
     */
    public Bars drawnBars(Long first, long last) {
        PeriodMath math = state().periodMath();
        long[] visible = state().getVisibleRange();
        Set<String> hidden = state().getHiddenEvents();
        long from = first == null ? Long.MIN_VALUE : first;
        Map<Long, Long> ends = new HashMap<>();
        return (periodStart, event) -> {
            if (periodStart < from || periodStart > last || hidden.contains(event)) {
                return false;
            }
            if (visible == null) {
                return true;
            }
            if (periodStart > visible[1]) {
                return false;
            }
            long end = ends.computeIfAbsent(periodStart, math::lastMillisecond);
            return end >= visible[0];
        };
    }

    /**
     * The bars of "highlight items in range" of a bar: those drawn from its
     * period start to one day later in the zone of the chart, both included
     * (DS-07(d), legacy {@code DataItemPopupMenu.java:89-94}).
     */
    public Bars dayOfBars(long periodStart) {
        long dayLater = Instant.ofEpochMilli(periodStart).atZone(state().getZone()).plusDays(1).toInstant()
                .toEpochMilli();
        return drawnBars(periodStart, dayLater);
    }

    /** The bars of the period of a bar, of every series drawn (legacy "check items in range"). */
    public Bars periodBars(long periodStart) {
        return drawnBars(periodStart, state().periodMath().lastMillisecond(periodStart));
    }

    /** One bar. */
    public static Bars bar(long periodStart, String event) {
        return (start, name) -> start == periodStart && name.equals(event);
    }

    /** Every bar of {@code events}, any period (legacy {@code bitSetItems} of the legend). */
    public static Bars ofEvents(Collection<String> events) {
        Set<String> names = Set.copyOf(events);
        return (start, name) -> names.contains(name);
    }

    // ------------------------------------------------------------------
    // highlight and check

    /**
     * Highlights in the table the items of {@code bars} it lists, after the
     * ones highlighted when {@code clearPrevious} is false (legacy
     * {@code BitSetHighlightWorker}).
     *
     * @param bookmarks the bookmarks whose items the bars take — those of the
     *                  subplots of a chart split by bookmark (task T100) — or
     *                  {@code null} for every listed item
     */
    public void highlight(Bars bars, boolean clearPrevious, Collection<String> bookmarks) {
        List<IItemId> items = listedItems(bars, bookmarks,
                Messages.getString("TimeLineGraph.highlightingItemsProgressLabel"));
        if (items == null) {
            return;
        }
        List<ItemId> found = new ArrayList<>(items.size());
        for (IItemId item : items) {
            found.add(new ItemId(item.getSourceId(), item.getId()));
        }
        LinkedHashSet<ItemId> selected = new LinkedHashSet<>();
        ItemId active = null;
        if (!clearPrevious && applicationContext.get(UiEventTopics.SELECTION_KEY) instanceof SelectionContext current) {
            selected.addAll(current.selectedItems());
            active = current.activeItem();
        }
        selected.addAll(found);
        if (!found.isEmpty()) {
            // the legacy lead row is the last one the worker added
            active = found.get(found.size() - 1);
        }
        SelectionContext context = new SelectionContext(active, new ArrayList<>(selected), ORIGIN);
        selection.setSelection(context);
        // the table follows the shared selection of the application (as the bridge publishes it)
        applicationContext.set(UiEventTopics.SELECTION_KEY, context);
        LOGGER.info("Time chart highlighted {} items ({} selected)", found.size(), selected.size());
    }

    /**
     * Checks, unchecks or toggles the items of {@code bars} the table lists,
     * and saves the bookmarks.
     *
     * @param bookmarks the bookmarks whose items the bars take (task T100), or
     *                  {@code null} for every listed item
     */
    public void check(Bars bars, CheckMode mode, Collection<String> bookmarks) {
        List<IItemId> items = listedItems(bars, bookmarks,
                Messages.getString("TimeLineGraph.checkingItemsProgressLabel"));
        if (items == null || items.isEmpty()) {
            return;
        }
        Job job = Job.create("timeline-check", monitor -> {
            try {
                if (mode == CheckMode.TOGGLE) {
                    List<IItemId> on = new ArrayList<>();
                    List<IItemId> off = new ArrayList<>();
                    for (IItemId item : items) {
                        (bookmarks.isChecked(new ItemId(item.getSourceId(), item.getId())) ? off : on).add(item);
                    }
                    bookmarks.setCheckedEngine(on, true);
                    bookmarks.setCheckedEngine(off, false);
                } else {
                    bookmarks.setCheckedEngine(items, mode == CheckMode.CHECK);
                }
                LOGGER.info("Time chart {} {} items", mode, items.size());
                return Status.OK_STATUS;
            } catch (IllegalStateException e) {
                // SessionClosedException included: the case closed
                LOGGER.debug("Time chart check canceled: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            }
        });
        job.setSystem(true);
        job.schedule();
    }

    /**
     * The items the table lists with a time stamp in {@code bars}, in the
     * order of the rows, each once, read behind a cancelable progress dialog;
     * {@code null} when canceled or failed. A failure goes to the log, with no
     * dialog, as the legacy workers only print theirs (task T261); insufficient
     * memory shows the warning of the catalogs (DV-16), the one of the count.
     */
    private List<IItemId> listedItems(Bars bars, Collection<String> bookmarks, String task) {
        AtomicReference<List<IItemId>> found = new AtomicReference<>();
        Request request = Request.of(state());
        try {
            new ProgressMonitorDialog(shell.get()).run(true, true, monitor -> {
                monitor.beginTask(task, IProgressMonitor.UNKNOWN);
                try {
                    failurePoint(FailurePoint.BAR_ITEMS);
                    found.set(listedItems(bars, request, bookmarks, monitor));
                } catch (CancellationException | SessionClosedException e) {
                    throw new InterruptedException(e.getMessage());
                } finally {
                    monitor.done();
                }
            });
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof OutOfMemoryError) {
                LOGGER.error("Insufficient memory to read the items of the time chart", cause);
                error(Messages.getString("TimeLineGraph.insufficientMemory"));
            } else {
                LOGGER.error("Error reading the items of the time chart", cause);
            }
            return null;
        } catch (InterruptedException e) {
            LOGGER.debug("Time chart action canceled: {}", e.getMessage());
            return null;
        }
        return found.get();
    }

    /**
     * The listed items of {@code bars}, of {@code bookmarks} only when not
     * {@code null} (task T100). Any thread.
     */
    List<IItemId> listedItems(Bars bars, Request request, Collection<String> bookmarks, IProgressMonitor monitor) {
        CaseSession session = sessions.getSession();
        ResultSet listing = search.getCurrent();
        if (session == null || listing == null) {
            return List.of();
        }
        MultiSearchResult rows = listing.result();
        IPEDMultiSource source = rows.getIPEDSource() instanceof IPEDMultiSource multi ? multi : session.getSource();
        Base base = new Base(new SourceSnapshot(session, source), rows);
        BitSet docs = chart.aggregator().items(base, request, bars, bookmarks, monitor::isCanceled);
        BitSet emitted = new BitSet(docs.size());
        List<IItemId> items = new ArrayList<>();
        for (int i = 0; i < rows.getLength(); i++) {
            if ((i & 4095) == 0 && monitor.isCanceled()) {
                throw new CancellationException("The action of the time chart was canceled");
            }
            IItemId item = rows.getItem(i);
            int doc = source.getLuceneId(item);
            if (doc >= 0 && docs.get(doc) && !emitted.get(doc)) {
                emitted.set(doc);
                items.add(item);
            }
        }
        return items;
    }

    // ------------------------------------------------------------------
    // the highlights of the table

    /**
     * The range of the time stamps of the items of {@code shown}, given to
     * {@code then} on the UI thread (legacy {@code showSelection}), in a Job,
     * for the case session open when the selection came. Only the newest
     * selection widens the range (wave 5 integration, 2026-12-18): each call
     * cancels the Job of the call before, which stops reading, and a range
     * read for an older selection, or for a session closed or replaced
     * meanwhile, is dropped, so a slow Job of a large selection (Ctrl+A) that
     * ends after the Job of a newer one applies nothing. UI thread.
     */
    public void rangeOf(SelectionContext shown, Display display, Consumer<long[]> then) {
        long request = nextRangeRequest();
        List<ItemId> items = shown.selectedItems();
        CaseSession session = sessions.getSession();
        if (items.isEmpty() || session == null) {
            return;
        }
        Job job = Job.create("timeline-highlights", monitor -> {
            if (!isCurrentRange(request, session)) {
                return Status.CANCEL_STATUS;
            }
            try {
                IPEDMultiSource source = session.getSource();
                int[] docs = new int[items.size()];
                for (int i = 0; i < docs.length; i++) {
                    if ((i & 4095) == 0 && (monitor.isCanceled() || !isCurrentRange(request, session))) {
                        return Status.CANCEL_STATUS;
                    }
                    ItemId item = items.get(i);
                    docs[i] = source.getLuceneId(new iped.engine.data.ItemId(item.sourceId(), item.id()));
                }
                if (monitor.isCanceled() || !isCurrentRange(request, session)) {
                    return Status.CANCEL_STATUS;
                }
                long[] range = TimelineAggregator.timeStampRange(source.getLeafReader(), docs);
                if (range != null && !display.isDisposed()) {
                    display.asyncExec(() -> {
                        if (isCurrentRange(request, session)) {
                            then.accept(range);
                        }
                    });
                }
                return Status.OK_STATUS;
            } catch (RuntimeException e) {
                if (!isCurrentRange(request, session)) {
                    return Status.CANCEL_STATUS;
                }
                LOGGER.warn("Could not read the time stamps of the highlighted items", e);
                return Status.CANCEL_STATUS;
            }
        });
        job.setSystem(true);
        rangeJob = job;
        job.schedule();
    }

    /**
     * Drops the range {@link #rangeOf} still reads for an older selection: a
     * newer selection came that widens nothing (no item, the chart's own
     * highlights, or the highlights of the table not shown). UI thread.
     */
    public void cancelRange() {
        nextRangeRequest();
    }

    /** A new request of the range: the Job of the one before is canceled, and its range is dropped. UI thread. */
    private long nextRangeRequest() {
        long request = rangeRequests.incrementAndGet();
        Job previous = rangeJob;
        rangeJob = null;
        if (previous != null) {
            previous.cancel();
        }
        return request;
    }

    /** Whether {@code request} is still the newest request of the range, of the session open now. Any thread. */
    private boolean isCurrentRange(long request, CaseSession session) {
        return rangeRequests.get() == request && sessions.getSession() == session;
    }

    // ------------------------------------------------------------------

    /**
     * An error dialog with the title of the chart, on the UI thread: a text of
     * the catalogs, never the text of an exception (task T261). Any thread.
     */
    void error(String message) {
        Shell parent = shell.get();
        if (parent == null || parent.isDisposed()) {
            return;
        }
        parent.getDisplay().asyncExec(() -> {
            if (!parent.isDisposed()) {
                MessageDialog.openError(parent, Messages.getString("TimeLineGraph.errorTitle"), message);
            }
        });
    }
}
