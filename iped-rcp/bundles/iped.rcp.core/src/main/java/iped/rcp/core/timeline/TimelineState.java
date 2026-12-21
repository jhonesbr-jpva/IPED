package iped.rcp.core.timeline;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.apache.lucene.search.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IIPEDSource;
import iped.rcp.core.filters.AppliedFilters;
import iped.rcp.core.filters.DefinedFilter;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * What the time chart of a case session shows and filters (task T140,
 * data-model "TimelineState"; inventories TL-01, TL-02, TL-05, TL-07 and
 * TL-10): the scale, the time zone and the locale of its weeks, the visible
 * range, the intervals defined on it and whether they filter the result, the
 * events left out of the result and the series hidden from the chart, and the
 * split by bookmark. One per case session, kept in memory only: nothing of it
 * is written to the case nor to the user's folder (the legacy chart keeps the
 * same state in its Swing panel, {@code IpedChartPanel.java:88-118}).
 *
 * <p>
 * Its filter is the slot {@link #SLOT} of the {@link FilterStateService}, set
 * by {@link #publish}: the query of the intervals and of the events left out,
 * with the filters the list of the applied filters shows, one per interval and
 * one per event, in the legacy texts (inventory FI-14, divergence DV-130 (f);
 * {@link TimelineQueries#definedFilters}). The caller lists the results again
 * after it, as the legacy {@code filterSelection} calls
 * {@code updateFileListing}.
 *
 * <p>
 * The state follows the slot ({@link #bind}, a change listener of the filter
 * service, task T140): when the slot loses the filter the state put there —
 * the button that clears all the filters, the check box or the menu of the
 * chart in the list of the applied filters (task T235), the close of the case
 * session —, the intervals and the events left out go and the filter is off,
 * as the legacy {@code clearFilter} of the chart removes them
 * ({@code IpedChartsPanel.java:1024-1029}, {@code IpedChartPanel.java:848-870}),
 * without a new listing (the one that cleared lists). The hidden series stay
 * hidden: the legacy shows every series until its chart is drawn again with the
 * listing the clear starts, which hides those of the hidden events again.
 *
 * <p>
 * Thread-safe. The listeners run on the thread that changed the state,
 * outside its lock.
 */
public final class TimelineState {

    /**
     * The slot of the filter of the chart (the legacy filterer
     * {@code IpedChartsPanel}; {@link AppliedFilters#TIME_CHART_SLOT}).
     */
    public static final String SLOT = AppliedFilters.TIME_CHART_SLOT;

    /** The label of the slot: the legacy title of the chart ({@code IpedChartsPanel.getTitle}). */
    public static final String SLOT_LABEL = "Timeline";

    private static final Logger LOGGER = LoggerFactory.getLogger(TimelineState.class);

    /**
     * An interval of the chart: its first and its last instant, in
     * milliseconds since the epoch, both included, as the legacy pair of dates
     * ({@code IpedChartPanel.definedFilters}). Without a start (correction (b)
     * of the user decision DS-07, DV-101), "before a date": the legacy starts
     * it at {@code new Date(0)}; "after a date" ends at {@link Long#MAX_VALUE},
     * as in the legacy.
     *
     * @param start the first instant, or {@code null} for an open start
     * @param end   the last instant
     */
    public record Interval(Long start, long end) {

        public Interval {
            if (start != null && start > end) {
                throw new IllegalArgumentException("Interval starts after it ends: " + start + " > " + end);
            }
        }

        /** {@code [start, end]}. */
        public static Interval of(long start, long end) {
            return new Interval(start, end);
        }

        /** "Before a date": from any time up to {@code end} (DS-07(b)). */
        public static Interval before(long end) {
            return new Interval(null, end);
        }

        /** "After a date": from {@code start} on, up to {@link Long#MAX_VALUE} as in the legacy. */
        public static Interval after(long start) {
            return new Interval(start, Long.MAX_VALUE);
        }

        /** Whether the interval has no start. */
        public boolean openStart() {
            return start == null;
        }

        /** Whether {@code epochMillis} is in the interval. */
        public boolean contains(long epochMillis) {
            return (start == null || start <= epochMillis) && epochMillis <= end;
        }
    }

    private final Object lock = new Object();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private TimePeriodUnit unit = TimePeriodUnit.DEFAULT;
    private ZoneId zone;
    private Locale locale;
    /** The visible range, or {@code null} for the whole extent of the counts. */
    private Long visibleStart;
    private Long visibleEnd;
    private final List<Interval> intervals = new ArrayList<>();
    private boolean applyFilters;
    private final Set<String> excludedEvents = new LinkedHashSet<>();
    private final Set<String> hiddenEvents = new LinkedHashSet<>();
    private boolean splitByBookmark = true;
    /** Whether the filter of this state is in the slot, as {@link #publish} put it. */
    private boolean published;

    /** A state in the time zone and the locale of the JVM, as the legacy chart starts. */
    public TimelineState() {
        this(ZoneId.systemDefault(), Locale.getDefault());
    }

    /** A state in {@code zone}, with the weeks of {@code locale}. */
    public TimelineState(ZoneId zone, Locale locale) {
        this.zone = Objects.requireNonNull(zone, "zone");
        this.locale = Objects.requireNonNull(locale, "locale");
    }

    // ------------------------------------------------------------------
    // what the chart shows

    public TimePeriodUnit getUnit() {
        synchronized (lock) {
            return unit;
        }
    }

    public void setUnit(TimePeriodUnit unit) {
        Objects.requireNonNull(unit, "unit");
        synchronized (lock) {
            if (this.unit == unit) {
                return;
            }
            this.unit = unit;
        }
        fireChanged();
    }

    public ZoneId getZone() {
        synchronized (lock) {
            return zone;
        }
    }

    /** A new zone of the chart groups the periods again (DS-07(a), DV-100). */
    public void setZone(ZoneId zone) {
        Objects.requireNonNull(zone, "zone");
        synchronized (lock) {
            if (this.zone.equals(zone)) {
                return;
            }
            this.zone = zone;
        }
        fireChanged();
    }

    public Locale getLocale() {
        synchronized (lock) {
            return locale;
        }
    }

    /** The periods of the scale, zone and weeks of the chart. */
    public PeriodMath periodMath() {
        synchronized (lock) {
            return PeriodMath.of(unit, zone, locale);
        }
    }

    /** The visible range {@code {start, end}}, or {@code null} for the whole extent of the counts. */
    public long[] getVisibleRange() {
        synchronized (lock) {
            return visibleStart == null ? null : new long[] { visibleStart, visibleEnd };
        }
    }

    /** Sets the visible range; {@code null} bounds for the whole extent. */
    public void setVisibleRange(Long start, Long end) {
        if ((start == null) != (end == null) || (start != null && start > end)) {
            throw new IllegalArgumentException("Invalid visible range: " + start + " to " + end);
        }
        synchronized (lock) {
            if (Objects.equals(visibleStart, start) && Objects.equals(visibleEnd, end)) {
                return;
            }
            visibleStart = start;
            visibleEnd = end;
        }
        fireChanged();
    }

    public boolean isSplitByBookmark() {
        synchronized (lock) {
            return splitByBookmark;
        }
    }

    /** The split of the chart by bookmark, on by default (inventory TL-03). */
    public void setSplitByBookmark(boolean split) {
        synchronized (lock) {
            if (splitByBookmark == split) {
                return;
            }
            splitByBookmark = split;
        }
        fireChanged();
    }

    /** The events whose series the chart hides (they stay in the result). */
    public Set<String> getHiddenEvents() {
        synchronized (lock) {
            return Collections.unmodifiableSet(new LinkedHashSet<>(hiddenEvents));
        }
    }

    public void setHidden(String event, boolean hidden) {
        boolean changed;
        synchronized (lock) {
            changed = hidden ? hiddenEvents.add(event) : hiddenEvents.remove(event);
        }
        if (changed) {
            fireChanged();
        }
    }

    // ------------------------------------------------------------------
    // the filter of the chart

    /** The intervals of the chart, in the order they were defined. */
    public List<Interval> getIntervals() {
        synchronized (lock) {
            return List.copyOf(intervals);
        }
    }

    /** Adds an interval (it filters once {@link #setApplyFilters} is on and the state is published). */
    public void addInterval(Interval interval) {
        Objects.requireNonNull(interval, "interval");
        synchronized (lock) {
            intervals.add(interval);
        }
        fireChanged();
    }

    /** Removes an interval; whether it was there. */
    public boolean removeInterval(Interval interval) {
        boolean removed;
        synchronized (lock) {
            removed = intervals.remove(interval);
        }
        if (removed) {
            fireChanged();
        }
        return removed;
    }

    /** Replaces the intervals (the dialog of the intervals). */
    public void setIntervals(List<Interval> next) {
        synchronized (lock) {
            intervals.clear();
            intervals.addAll(next);
        }
        fireChanged();
    }

    /** The events left out of the result, in the order they were left out. */
    public Set<String> getExcludedEvents() {
        synchronized (lock) {
            return Collections.unmodifiableSet(new LinkedHashSet<>(excludedEvents));
        }
    }

    /** Leaves {@code event} out of the result, or includes it again. */
    public void setExcluded(String event, boolean excluded) {
        boolean changed;
        synchronized (lock) {
            changed = excluded ? excludedEvents.add(event) : excludedEvents.remove(event);
        }
        if (changed) {
            fireChanged();
        }
    }

    /** Whether the defined intervals and events filter the result (legacy {@code applyFilters}). */
    public boolean isApplyFilters() {
        synchronized (lock) {
            return applyFilters;
        }
    }

    public void setApplyFilters(boolean apply) {
        synchronized (lock) {
            if (applyFilters == apply) {
                return;
            }
            applyFilters = apply;
        }
        fireChanged();
    }

    /** Whether intervals or events left out are defined (legacy {@code hasFilters}). */
    public boolean hasFilters() {
        synchronized (lock) {
            return !intervals.isEmpty() || !excludedEvents.isEmpty();
        }
    }

    /** Whether the state filters the result: applied and with something to filter (legacy {@code getQuery != null}). */
    public boolean isFiltering() {
        synchronized (lock) {
            return filteringLocked();
        }
    }

    private boolean filteringLocked() {
        return applyFilters && (!intervals.isEmpty() || !excludedEvents.isEmpty());
    }

    /** The filters of the slot as the list of the applied filters shows them (legacy texts). */
    public List<DefinedFilter> definedFilters() {
        synchronized (lock) {
            return TimelineQueries.definedFilters(intervals, excludedEvents);
        }
    }

    /** The query of the filter of the chart, or {@code null} when it does not filter. */
    public Query filterQuery(IIPEDSource source) {
        synchronized (lock) {
            return filteringLocked() ? TimelineQueries.filterQuery(source, intervals, excludedEvents) : null;
        }
    }

    /**
     * Puts the filter of the chart in slot {@link #SLOT} of {@code filters}:
     * the query with the legacy texts of the intervals and of the events, or
     * the slot cleared when the chart does not filter. The caller lists the
     * results again, as the legacy {@code updateFileListing}.
     *
     * @param source the source the query is built for (its analyzer)
     */
    public void publish(FilterStateService filters, IIPEDSource source) {
        publish(filters, source, SLOT_LABEL);
    }

    /**
     * {@link #publish(FilterStateService, IIPEDSource)} with the label the
     * slot shows (the SWT view of task T141 passes the label of its catalog).
     *
     * @param label the label of the slot, {@link #SLOT_LABEL} by default
     */
    public void publish(FilterStateService filters, IIPEDSource source, String label) {
        Objects.requireNonNull(label, "label");
        synchronized (lock) {
            Query query = filteringLocked() ? TimelineQueries.filterQuery(source, intervals, excludedEvents) : null;
            published = query != null;
            // under the lock, so a clear of the slot that runs meanwhile on another
            // thread sees the state it clears (the filter service runs its
            // listeners outside its own lock)
            if (query == null) {
                filters.clear(SLOT);
            } else {
                filters.setQueryFilter(SLOT, query, label, TimelineQueries.definedFilters(intervals, excludedEvents));
            }
        }
    }

    /**
     * {@link #publish(FilterStateService, IIPEDSource, String)} for the chart
     * of the case session {@code session}, the session the user acted on
     * (review of wave 5 lane E, the rule of the similarity filters of task
     * T156): nothing when {@code session} is no longer the open session of
     * {@code sessions}; and when it was closed or replaced while the filter
     * went to the slot — the close clears every slot, and this publish can
     * come after that clear —, the slot is cleared again, so a filter of a case
     * that is gone never reaches the case opened since. Any thread (the caller
     * runs it in a Job).
     *
     * @return whether the filter of the chart stays for {@code session}: the
     *         caller then lists the results again
     */
    public boolean publishFor(ICaseSessionManager sessions, CaseSession session, FilterStateService filters,
            String label) {
        Objects.requireNonNull(sessions, "sessions");
        if (session == null || sessions.getSession() != session) {
            LOGGER.debug("The filter of the time chart was not applied: its case session is no longer open");
            return false;
        }
        publish(filters, session.getSource(), label);
        if (sessions.getSession() != session) {
            filters.clear(SLOT);
            LOGGER.debug("The filter of the time chart was taken out: its case session closed while it was applied");
            return false;
        }
        return true;
    }

    /**
     * Takes the filter of the chart out of slot {@link #SLOT} of
     * {@code filters} and keeps the intervals and the events left out (task
     * T261): the filter of the chart that does not parse
     * ({@link TimelineQueries#filterQuery} threw), for which the legacy
     * {@code getQuery} prints the failure and gives no filter, its intervals
     * kept. This state no longer counts its filter as published, so
     * {@link #bind} does not take its intervals for a filter cleared from
     * outside. The caller lists the results again. Any thread.
     */
    public void withdraw(FilterStateService filters) {
        Objects.requireNonNull(filters, "filters");
        synchronized (lock) {
            // under the lock, as in publish: the listener of bind sees the state it follows
            published = false;
            filters.clear(SLOT);
        }
    }

    /**
     * Follows the slot of {@code filters} (task T140): once the filter this
     * state published leaves the slot from outside, the intervals and the
     * events left out go ({@link #clearFilters}). Returns the unsubscriber.
     */
    public Runnable bind(FilterStateService filters) {
        Objects.requireNonNull(filters, "filters");
        return filters.addChangeListener(() -> slotChanged(filters));
    }

    private void slotChanged(FilterStateService filters) {
        boolean cleared;
        synchronized (lock) {
            cleared = published && !filters.getActiveFilters().containsKey(SLOT);
            if (cleared) {
                clearFiltersLocked();
            }
        }
        if (cleared) {
            LOGGER.debug("The filter of the time chart left its slot: intervals and events left out cleared");
            fireChanged();
        }
    }

    /**
     * Clears the filter of the chart, as the legacy {@code removeAllFilters}:
     * the intervals and the events left out go and the filter is off; the
     * hidden series stay hidden. It does not touch the slot: the caller
     * publishes or clears it.
     */
    public void clearFilters() {
        boolean changed;
        synchronized (lock) {
            changed = applyFilters || !intervals.isEmpty() || !excludedEvents.isEmpty();
            clearFiltersLocked();
        }
        if (changed) {
            fireChanged();
        }
    }

    private void clearFiltersLocked() {
        intervals.clear();
        excludedEvents.clear();
        applyFilters = false;
        published = false;
    }

    /**
     * The state of a chart that was just opened, for a new case session: the
     * default scale, the whole extent, no filter, no hidden series, split by
     * bookmark; the zone and the locale stay.
     */
    public void reset() {
        synchronized (lock) {
            unit = TimePeriodUnit.DEFAULT;
            visibleStart = null;
            visibleEnd = null;
            clearFiltersLocked();
            hiddenEvents.clear();
            splitByBookmark = true;
        }
        fireChanged();
    }

    // ------------------------------------------------------------------
    // listeners

    /** Told after each change of the state, on the thread that made it; returns the unsubscriber. */
    public Runnable addListener(Runnable listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    private void fireChanged() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                LOGGER.error("Timeline state listener failed", e);
            }
        }
    }
}
