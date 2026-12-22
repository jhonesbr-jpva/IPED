package iped.rcp.specialized.timeline;

import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.eclipse.e4.core.contexts.IEclipseContext;

import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.timeline.TimelineAggregator;
import iped.rcp.core.timeline.TimelineState;

/**
 * What the time chart keeps for the open case session (task T141): the
 * {@link TimelineState} of the core (scale, zone, visible range, intervals,
 * events left out and hidden), bound to the slot of the chart in the filter
 * service, the aggregator of its counts, the colors given to the series, the
 * range of the first display (the legacy "Reset zoom" goes back to it,
 * {@code IpedChartsPanel.java:836-838,872-875,1097-1101}) and whether the
 * chart shows the highlights of the table. One per application, kept in the
 * application context: the part of the chart can be created again (the
 * "Restore layout" of the window) without losing the filter the chart put in
 * its slot. A new case session starts a new chart
 * ({@link #follow(CaseSession)}).
 *
 * <p>
 * Thread-safe.
 */
public final class TimelineSession {

    private static final String CONTEXT_KEY = TimelineSession.class.getName();

    private final TimelineState state;
    private final TimelineAggregator aggregator;
    private final Map<String, Integer> colors = new HashMap<>();
    private CaseSession session;
    private long[] firstRange;
    private boolean showTableHighlights;

    private TimelineSession(ICaseSessionManager sessions, FilterStateService filters) {
        state = new TimelineState(ZoneId.systemDefault(), Messages.getLocale());
        aggregator = new TimelineAggregator(sessions);
        if (filters != null) {
            // the slot of the chart is cleared from outside: the intervals and
            // the events left out go (T140, legacy clearFilter)
            state.bind(filters);
        }
        // a closed session is not kept until the next one opens (with it the
        // source of the closed case); the next session starts a new chart all the
        // same (review of wave 5 lane E)
        sessions.addSessionListener(open -> {
            if (!open) {
                release();
            }
        });
    }

    /** Forgets the session the chart was drawn for, which closed. */
    private synchronized void release() {
        session = null;
    }

    /**
     * The chart of the application of {@code context}, made on first use.
     * Runs on the UI thread (the context of the application).
     */
    public static synchronized TimelineSession of(IEclipseContext context, ICaseSessionManager sessions,
            FilterStateService filters) {
        Object kept = context.get(CONTEXT_KEY);
        if (kept instanceof TimelineSession chart) {
            return chart;
        }
        TimelineSession chart = new TimelineSession(Objects.requireNonNull(sessions, "sessions"), filters);
        context.set(CONTEXT_KEY, chart);
        return chart;
    }

    public TimelineState state() {
        return state;
    }

    public TimelineAggregator aggregator() {
        return aggregator;
    }

    /**
     * Follows the open case session: a session other than the one the chart
     * was drawn for starts a new chart (the default scale, the whole extent,
     * no interval, no event left out or hidden, the colors given again, no
     * first range, the highlights of the table not shown), in the zone the
     * user chose.
     *
     * @return whether the chart was started again
     */
    public boolean follow(CaseSession current) {
        synchronized (this) {
            if (current == null || current == session) {
                return false;
            }
            session = current;
            colors.clear();
            firstRange = null;
            showTableHighlights = false;
        }
        state.reset();
        return true;
    }

    /**
     * The index of the color of the series of {@code event} in the
     * {@link SeriesPalette}: the next one the first time the session meets the
     * event (inventory divergence DV-18).
     */
    public synchronized int colorOf(String event) {
        return colors.computeIfAbsent(event, key -> colors.size());
    }

    /** The visible range of the first display of the session, or {@code null}. */
    public synchronized long[] firstRange() {
        return firstRange == null ? null : firstRange.clone();
    }

    /** Keeps {@code range} as the range of the first display, unless one is kept. */
    public synchronized void keepFirstRange(long[] range) {
        if (firstRange == null && range != null) {
            firstRange = range.clone();
        }
    }

    /** Whether the chart shows the highlights of the table (inventory TL-08). */
    public synchronized boolean isShowTableHighlights() {
        return showTableHighlights;
    }

    public synchronized void setShowTableHighlights(boolean show) {
        showTableHighlights = show;
    }
}
