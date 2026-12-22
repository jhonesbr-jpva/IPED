package iped.rcp.core.timeline;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.util.BytesRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.search.IMultiSearchResult;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.QuerySyntaxException;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.core.session.SessionReloadListener;
import iped.rcp.core.session.SourceSnapshot;

/**
 * The counts of the time chart (task T140; inventory TL-04, TL-13; finding G11,
 * US3-AS3; FR-012/FR-029): for each period of the scale and each event of the
 * case, the distinct items of the base result that have a time stamp of that
 * event in that period — the bars of the chart.
 *
 * <p>
 * The legacy chart counts the same ({@code IpedTimelineDataset.java:162,243-262,329-341}):
 * the series are the events of the {@code timeEvent} field, each read from the
 * field whose name is the event without case ({@code IpedChartsPanel.java:708-736}),
 * and a bar is the items of the result in the time cache of its period and
 * event. Here the values of each field are read from its doc values over the
 * base, with no time cache: nothing is written to the case nor to the user's
 * folder (correction (g) of the user decision DS-07 of 2026-12-08, DV-103; the
 * legacy writes {@code <case>/iped/data/timecache}, or {@code ~/.iped/timecache}
 * for a case on read-only media, {@code CachePersistance.java:70-136}). The
 * periods are those of {@link PeriodMath}, in the time zone of the chart with
 * daylight saving time (correction (a) of DS-07, DV-100).
 *
 * <p>
 * The base result ({@link #base}) is the listing of the session without the
 * filter of the chart: the active result set, or, while the chart filters, the
 * query of the listings with every filter but the chart's
 * ({@link SearchService#searchExcluding}), as the legacy dataset searches the
 * case with the filters of the other filterers ({@code applyUIQueryFilters(exceptThis)},
 * {@code IpedTimelineDataset.java:329-341}). Unlike the legacy, the search of
 * the bar is part of it (inventory divergence DV-131 (a)), so a query of the
 * bar that does not parse leaves the base without items, as the listings of
 * that query (task T257).
 *
 * <p>
 * Split by bookmark (task T100; inventory TL-03), the chart has one subplot
 * per bookmark selected in the bookmark tree, each counted over the items of
 * the base in that bookmark ({@link #count(Base, Request, List, BooleanSupplier)}):
 * the base intersected with {@code MultiBitmapBookmarks.getBookmarksUnions({name})},
 * as the legacy dataset of a bookmark filters its search with those unions
 * ({@code IpedTimelineDataset.java:180-190,333-341}, {@code CaseSearcherFilter.addBitmapFilter}).
 *
 * <p>
 * Minute and Second count a window of the case, two visible widths on each
 * side of the visible range ({@link Window#around}), as the legacy loads the
 * periods around the visible range ({@code IpedTimelineDataset.java:274-300,367-381});
 * the other scales count every period.
 *
 * <p>
 * The values of the fields, parsed once per source, are kept for the source
 * of the session that read them, and dropped when a near-live reload replaces
 * that source or the session closes (the counts of the next listing read the
 * new source). A count runs in the thread of its caller — a cancelable Job of
 * the view —, stops with a {@link CancellationException} when its cancel
 * check says so, and ends with a {@link SessionClosedException} (a
 * cancellation) when the session it counts for closed or was replaced
 * meanwhile. A source replaced by a near-live reload during the count is not
 * an error: the caller installs the counts only while their
 * {@link Counts#basis()} is current ({@link SourceSnapshot#isCurrent}).
 *
 * <p>
 * No toolkit. Thread-safe: counts may run in parallel.
 */
public final class TimelineAggregator {

    private static final Logger LOGGER = LoggerFactory.getLogger(TimelineAggregator.class);

    /** Documents between two checks of the cancel. */
    private static final int CHECK_EVERY = 4096;

    private static final long DAY_MILLIS = 86_400_000L;

    private final ICaseSessionManager sessions;
    private final Runnable reloadUnsubscriber;
    private final Runnable sessionUnsubscriber;
    private final AtomicReference<SourceValues> values = new AtomicReference<>();

    /**
     * An aggregator of the counts of the time chart over the sessions of
     * {@code sessions}, whose values it drops on each near-live reload and
     * when a session closes. {@link #dispose} takes its listeners out.
     */
    public TimelineAggregator(ICaseSessionManager sessions) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        reloadUnsubscriber = sessions.addReloadListener(new SessionReloadListener() {
            @Override
            public void afterReload() {
                discard("a near-live reload replaced the source");
            }
        });
        sessionUnsubscriber = sessions.addSessionListener(open -> {
            if (!open) {
                discard("the case session closed");
            }
        });
    }

    /** Takes the listeners of the sessions out and drops the values. */
    public void dispose() {
        reloadUnsubscriber.run();
        sessionUnsubscriber.run();
        values.set(null);
    }

    /** Drops the values read from the source (the next count reads them again). */
    private void discard(String why) {
        if (values.getAndSet(null) != null) {
            LOGGER.debug("Values of the time chart dropped: {}", why);
        }
    }

    /** The source whose values are kept, or {@code null} (test probe of the caches of a source). */
    public IPEDMultiSource cachedSource() {
        SourceValues kept = values.get();
        return kept == null ? null : kept.source;
    }

    // ------------------------------------------------------------------
    // what to count

    /**
     * The periods counted by a windowed scale ({@link TimePeriodUnit#isWindowed}):
     * those that meet {@code [first, last]}.
     *
     * @param first the first instant, in milliseconds since the epoch
     * @param last  the last instant
     */
    public record Window(long first, long last) {

        public Window {
            if (first > last) {
                throw new IllegalArgumentException("Window starts after it ends: " + first + " > " + last);
            }
        }

        /**
         * The window of a visible range {@code [start, end]}: two visible
         * widths on each side of it, inside the instants of a long.
         */
        public static Window around(long start, long end) {
            long width;
            try {
                width = Math.max(0, Math.subtractExact(end, start));
            } catch (ArithmeticException e) {
                width = Long.MAX_VALUE;
            }
            long reach = width > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : 2 * width;
            long first = start < Long.MIN_VALUE + reach ? Long.MIN_VALUE : start - reach;
            long last = end > Long.MAX_VALUE - reach ? Long.MAX_VALUE : end + reach;
            return new Window(first, last);
        }
    }

    /**
     * What a count groups by.
     *
     * @param unit           the scale
     * @param zone           the time zone of the chart
     * @param firstDayOfWeek the first day of the weeks of the chart
     * @param window         the periods to count of a windowed scale
     *                       (required there), or {@code null} for every
     *                       period
     */
    public record Request(TimePeriodUnit unit, ZoneId zone, DayOfWeek firstDayOfWeek, Window window) {

        public Request {
            Objects.requireNonNull(unit, "unit");
            Objects.requireNonNull(zone, "zone");
            Objects.requireNonNull(firstDayOfWeek, "firstDayOfWeek");
            if (unit.isWindowed() && window == null) {
                throw new IllegalArgumentException("The scale " + unit + " counts a window of the case");
            }
        }

        /** A request with the weeks of {@code locale}. */
        public static Request of(TimePeriodUnit unit, ZoneId zone, Locale locale, Window window) {
            return new Request(unit, zone, PeriodMath.firstDayOfWeek(locale), window);
        }

        /** A request of what {@code state} shows, with the window of its visible range for a windowed scale. */
        public static Request of(TimelineState state) {
            TimePeriodUnit unit = state.getUnit();
            long[] visible = state.getVisibleRange();
            Window window = null;
            if (unit.isWindowed()) {
                if (visible == null) {
                    throw new IllegalStateException("The scale " + unit + " needs a visible range");
                }
                window = Window.around(visible[0], visible[1]);
            }
            return of(unit, state.getZone(), state.getLocale(), window);
        }

        /** The periods of this request. */
        public PeriodMath periodMath() {
            return new PeriodMath(unit, zone, firstDayOfWeek);
        }
    }

    /**
     * The base result of a count and the session and source it reads.
     *
     * @param basis  the session and the source of {@code result}
     * @param result the items to count (rows of the timeline view of the
     *               table count once per item)
     */
    public record Base(SourceSnapshot basis, MultiSearchResult result) {

        public Base {
            Objects.requireNonNull(basis, "basis");
            Objects.requireNonNull(result, "result");
        }
    }

    /**
     * The base of the counts of the chart (task T140): the listing of the
     * session without the filter of the chart — the active result set, or,
     * while the slot of the chart ({@link TimelineState#SLOT}) has a filter, or
     * before any listing, the query of the listings with every filter but that
     * slot ({@link SearchService#searchExcluding}). Runs a search in the
     * second case: never on the UI thread.
     *
     * <p>
     * A query of the listings that does not parse gives a base without items
     * (task T257, inventory BU-08): the listings of that query list nothing
     * (the empty result set of {@link SearchService}), so the chart counts
     * nothing either, also while it filters, with a WARN in the log and no
     * error.
     *
     * @throws SessionClosedException when no session is open, or it closed
     *                                during the search
     */
    public static Base base(ICaseSessionManager sessions, SearchService search, FilterStateService filters) {
        CaseSession session = sessions.getSession();
        if (session == null) {
            throw new SessionClosedException("No case session is open");
        }
        MultiSearchResult result = null;
        if (filters == null || !filters.getActiveFilters().containsKey(TimelineState.SLOT)) {
            ResultSet current = search.getCurrent();
            result = current == null ? null : current.result();
        }
        if (result == null) {
            try {
                result = search.searchExcluding(TimelineState.SLOT);
            } catch (QuerySyntaxException e) {
                // T257: as the listings of the query, which list nothing
                LOGGER.warn("The time chart counts no item: the query of the listings does not parse: {}",
                        e.getMessage());
                result = new MultiSearchResult();
                result.setIPEDSource(session.getSource());
            }
        }
        IPEDMultiSource source = result.getIPEDSource() instanceof IPEDMultiSource multi ? multi : session.getSource();
        return new Base(new SourceSnapshot(session, source), result);
    }

    // ------------------------------------------------------------------
    // the counts

    /**
     * The counts of a request: the periods that have items, in time order,
     * and the events that have items, in the order of their names, with the
     * number of distinct items of each pair; of the whole base, or of the
     * items of the base in one bookmark ({@link #bookmark()}, task T100).
     */
    public static final class Counts {

        private final SourceSnapshot basis;
        private final Request request;
        private final String bookmark;
        private final List<String> events;
        /** The position of each event among the events of the case (the merge of the legends). */
        private final int[] ranks;
        private final long[] periods;
        private final int[][] counts;
        private final int items;

        Counts(SourceSnapshot basis, Request request, String bookmark, List<String> events, int[] ranks,
                long[] periods, int[][] counts, int items) {
            this.basis = basis;
            this.request = request;
            this.bookmark = bookmark;
            this.events = List.copyOf(events);
            this.ranks = ranks;
            this.periods = periods;
            this.counts = counts;
            this.items = items;
        }

        /** The session and source counted. */
        public SourceSnapshot basis() {
            return basis;
        }

        public Request request() {
            return request;
        }

        /**
         * The bookmark whose items of the base these counts are (a subplot of
         * the chart split by bookmark, task T100), or {@code null} for the
         * whole base (the single series "Items").
         */
        public String bookmark() {
            return bookmark;
        }

        /** The events with items, in the order of their names (the series). */
        public List<String> events() {
            return events;
        }

        /** The number of periods with items. */
        public int periodCount() {
            return periods.length;
        }

        /** The start of period {@code index}, in milliseconds since the epoch. */
        public long periodStart(int index) {
            return periods[index];
        }

        /** The starts of the periods with items, in time order. */
        public long[] periodStarts() {
            return periods.clone();
        }

        /** The distinct items of period {@code period} with a time stamp of event {@code event}. */
        public int count(int period, int event) {
            return counts[period][event];
        }

        /** The count of the period that starts at {@code periodStart} and of {@code event}, 0 when none. */
        public int countOf(long periodStart, String event) {
            int period = Arrays.binarySearch(periods, periodStart);
            int column = events.indexOf(event);
            return period < 0 || column < 0 ? 0 : counts[period][column];
        }

        /** The distinct items of the base (of the base in the bookmark, for a subplot). */
        public int items() {
            return items;
        }

        /** Whether no item of the base has a time stamp of an event. */
        public boolean isEmpty() {
            return periods.length == 0;
        }

        /**
         * The counts by event and by period start, in the order of the events
         * and of the periods (tests and the oracle comparisons).
         */
        public Map<String, Map<Long, Integer>> byEvent() {
            Map<String, Map<Long, Integer>> result = new LinkedHashMap<>();
            for (int e = 0; e < events.size(); e++) {
                Map<Long, Integer> perPeriod = new TreeMap<>();
                for (int p = 0; p < periods.length; p++) {
                    if (counts[p][e] > 0) {
                        perPeriod.put(periods[p], counts[p][e]);
                    }
                }
                result.put(events.get(e), Collections.unmodifiableMap(perPeriod));
            }
            return Collections.unmodifiableMap(result);
        }
    }

    /**
     * The events of the legend of the subplots {@code subplots}, made by one
     * count (task T100): each event with items in any of them, once, in the
     * order of the events of the case, as the legend of the legacy combined
     * plot lists each series once ({@code IpedLegendItemCollection.getLegendItems});
     * for one subplot, its {@link Counts#events()}.
     */
    public static List<String> legendEvents(List<Counts> subplots) {
        TreeMap<Integer, String> byRank = new TreeMap<>();
        for (Counts counts : subplots) {
            for (int e = 0; e < counts.events.size(); e++) {
                byRank.putIfAbsent(counts.ranks[e], counts.events.get(e));
            }
        }
        return List.copyOf(byRank.values());
    }

    /**
     * Counts {@code base} as {@code request} asks.
     *
     * @param canceled checked as the count goes; once it says true, the count
     *                 stops with a {@link CancellationException}
     * @throws SessionClosedException when the session of the base closed or
     *                                was replaced during the count
     * @throws CancellationException  when {@code canceled} stopped it
     */
    public Counts count(Base base, Request request, BooleanSupplier canceled) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(request, "request");
        BooleanSupplier cancel = canceled == null ? () -> false : canceled;
        SourceSnapshot basis = base.basis();
        long start = System.currentTimeMillis();
        Counts counts = inSession(basis, () -> {
            IPEDMultiSource source = basis.source();
            LeafReader reader = source.getLeafReader();
            SourceValues kept = valuesOf(source, reader);
            BitSet docs = docsOf(source, base.result(), reader.maxDoc(), cancel);
            return counted(basis, request, kept, reader, docs, null, cancel);
        });
        LOGGER.info("Time chart counted in {}ms: {} items, {} periods of {}, {} events",
                System.currentTimeMillis() - start, counts.items(), counts.periodCount(), request.unit(),
                counts.events().size());
        return counts;
    }

    /**
     * Counts {@code base} split by bookmark, as {@code request} asks (task
     * T100; inventory TL-03): one {@link Counts} per name of {@code bookmarks},
     * in their order, each of the items of the base in that bookmark — the
     * base intersected with {@code MultiBitmapBookmarks.getBookmarksUnions({name})},
     * through the engine's {@code filterBookmarks}, which reads those unions,
     * as the legacy dataset of each selected bookmark filters its search with
     * them ({@code IpedTimelineDataset.java:180-190,333-341};
     * {@code CaseSearcherFilter.addBitmapFilter}, {@code FilterManager.applyFilter}).
     * An item in two of the bookmarks counts in both subplots; a bookmark the
     * source does not have, or without items in the base, gives empty counts.
     *
     * @param bookmarks the names of the subplots, in the order they are drawn
     * @param canceled  checked as the count goes; once it says true, the count
     *                  stops with a {@link CancellationException}
     * @throws SessionClosedException when the session of the base closed or
     *                                was replaced during the count
     * @throws CancellationException  when {@code canceled} stopped it
     */
    public List<Counts> count(Base base, Request request, List<String> bookmarks, BooleanSupplier canceled) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(bookmarks, "bookmarks");
        BooleanSupplier cancel = canceled == null ? () -> false : canceled;
        SourceSnapshot basis = base.basis();
        long start = System.currentTimeMillis();
        List<Counts> subplots = inSession(basis, () -> {
            IPEDMultiSource source = basis.source();
            LeafReader reader = source.getLeafReader();
            SourceValues kept = valuesOf(source, reader);
            List<Counts> made = new ArrayList<>(bookmarks.size());
            for (String bookmark : bookmarks) {
                checkCanceled(cancel);
                BitSet docs = docsOf(source, inBookmarks(source, base.result(), Set.of(bookmark)), reader.maxDoc(),
                        cancel);
                made.add(counted(basis, request, kept, reader, docs, bookmark, cancel));
            }
            return List.copyOf(made);
        });
        if (LOGGER.isInfoEnabled()) {
            List<Integer> items = new ArrayList<>();
            for (Counts counts : subplots) {
                items.add(counts.items());
            }
            LOGGER.info("Time chart counted by bookmark in {}ms: {} subplots of {} items, {}",
                    System.currentTimeMillis() - start, subplots.size(), items, request.unit());
        }
        return subplots;
    }

    /**
     * The items of {@code result} in one of {@code names}: {@code result}
     * intersected with {@code MultiBitmapBookmarks.getBookmarksUnions(names)}
     * of the source, in the order of {@code result} (the engine's
     * {@code filterBookmarks}; legacy {@code FilterManager.applyFilter} over
     * those unions).
     */
    private static IMultiSearchResult inBookmarks(IPEDMultiSource source, IMultiSearchResult result,
            Set<String> names) {
        return source.getMultiBookmarks().filterBookmarks(result, names);
    }

    /**
     * Runs {@code work}, the reading of the source of {@code basis}: a failure
     * while the session closed or was replaced is a
     * {@link SessionClosedException} (a cancellation), and so is a session
     * gone by the end.
     */
    private <T> T inSession(SourceSnapshot basis, java.util.function.Supplier<T> work) {
        T result;
        try {
            result = work.get();
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            if (sessions.getSession() != basis.session()) {
                throw new SessionClosedException("The case session closed during the count of the time chart", e);
            }
            throw e;
        }
        if (sessions.getSession() != basis.session()) {
            throw new SessionClosedException("The case session closed during the count of the time chart");
        }
        return result;
    }

    /**
     * The counts of the items {@code docs} (lucene ids of the source of
     * {@code basis}), of the whole base or of a bookmark of it.
     */
    private static Counts counted(SourceSnapshot basis, Request request, SourceValues kept, LeafReader reader,
            BitSet docs, String bookmark, BooleanSupplier cancel) {
        PeriodOf periodOf = new PeriodOf(request);
        Window window = request.window();
        long firstPeriod = window == null ? Long.MIN_VALUE : periodOf.math.floor(window.first());
        long lastPeriod = window == null ? Long.MAX_VALUE : window.last();
        List<EventField> events = kept.events;
        Map<Long, int[]> byPeriod = new HashMap<>();
        long[] docPeriods = new long[8];
        for (int e = 0; e < events.size(); e++) {
            EventField event = events.get(e);
            long[] stamps = kept.stamps(event, reader, cancel);
            try {
                if (event.type() == DocValuesType.SORTED) {
                    SortedDocValues dv = reader.getSortedDocValues(event.field());
                    if (dv == null) {
                        continue;
                    }
                    int checked = 0;
                    int doc = dv.nextDoc();
                    int wanted = docs.nextSetBit(0);
                    while (doc != DocIdSetIterator.NO_MORE_DOCS && wanted >= 0) {
                        if (doc < wanted) {
                            doc = dv.advance(wanted);
                        } else if (doc > wanted) {
                            wanted = docs.nextSetBit(doc);
                        } else {
                            if ((++checked & (CHECK_EVERY - 1)) == 0) {
                                checkCanceled(cancel);
                            }
                            long stamp = stamps[dv.ordValue()];
                            if (stamp != PeriodMath.NOT_A_STAMP) {
                                long period = periodOf.of(stamp);
                                if (period >= firstPeriod && period <= lastPeriod) {
                                    byPeriod.computeIfAbsent(period, key -> new int[events.size()])[e]++;
                                }
                            }
                            doc = dv.nextDoc();
                            wanted = doc == DocIdSetIterator.NO_MORE_DOCS ? -1 : docs.nextSetBit(doc);
                        }
                    }
                } else {
                    SortedSetDocValues dv = reader.getSortedSetDocValues(event.field());
                    if (dv == null) {
                        continue;
                    }
                    int checked = 0;
                    int doc = dv.nextDoc();
                    int wanted = docs.nextSetBit(0);
                    while (doc != DocIdSetIterator.NO_MORE_DOCS && wanted >= 0) {
                        if (doc < wanted) {
                            doc = dv.advance(wanted);
                        } else if (doc > wanted) {
                            wanted = docs.nextSetBit(doc);
                        } else {
                            if ((++checked & (CHECK_EVERY - 1)) == 0) {
                                checkCanceled(cancel);
                            }
                            // the distinct periods of the values of this item: it counts once in each
                            int found = 0;
                            for (long ord = dv.nextOrd(); ord != SortedSetDocValues.NO_MORE_ORDS; ord = dv.nextOrd()) {
                                long stamp = stamps[(int) ord];
                                if (stamp == PeriodMath.NOT_A_STAMP) {
                                    continue;
                                }
                                long period = periodOf.of(stamp);
                                if (period < firstPeriod || period > lastPeriod || contains(docPeriods, found, period)) {
                                    continue;
                                }
                                if (found == docPeriods.length) {
                                    docPeriods = Arrays.copyOf(docPeriods, found * 2);
                                }
                                docPeriods[found++] = period;
                            }
                            for (int p = 0; p < found; p++) {
                                byPeriod.computeIfAbsent(docPeriods[p], key -> new int[events.size()])[e]++;
                            }
                            doc = dv.nextDoc();
                            wanted = doc == DocIdSetIterator.NO_MORE_DOCS ? -1 : docs.nextSetBit(doc);
                        }
                    }
                }
            } catch (IOException e1) {
                throw new UncheckedIOException("Error reading the values of " + event.field(), e1);
            }
        }
        checkCanceled(cancel);
        return counts(basis, request, bookmark, events, byPeriod, docs.cardinality());
    }

    private static boolean contains(long[] values, int length, long value) {
        for (int i = 0; i < length; i++) {
            if (values[i] == value) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // the items of bars (task T141)

    /**
     * The bars an action of the chart takes (task T141): a period, by its
     * start, and an event.
     */
    @FunctionalInterface
    public interface Bars {

        /** Whether the bar of the period that starts at {@code periodStart} and of {@code event} is taken. */
        boolean takes(long periodStart, String event);
    }

    /**
     * The items of {@code base} with a time stamp of an event in a period that
     * {@code bars} takes, as lucene ids of the source of the base (task T141):
     * the items the actions of the chart highlight or check, the union of the
     * items of each bar taken, as the legacy {@code IpedTimelineDataset.getItems}
     * gives the items of a bar — those whose value of the field of the event
     * falls in the period ({@code IpedTimelineDataset.java:1026-1106}) — and
     * {@code bitSetItems} those of an event ({@code :1001-1024}). The periods
     * are those of {@code request}; its window, for a windowed scale, does not
     * apply: {@code bars} names the periods.
     *
     * @param canceled checked as the pass goes; once it says true, the pass
     *                 stops with a {@link CancellationException}
     * @throws SessionClosedException when the session of the base closed or
     *                                was replaced during the pass
     * @throws CancellationException  when {@code canceled} stopped it
     */
    public BitSet items(Base base, Request request, Bars bars, BooleanSupplier canceled) {
        return items(base, request, bars, null, canceled);
    }

    /**
     * {@link #items(Base, Request, Bars, BooleanSupplier)} over the items of
     * {@code base} in one of {@code bookmarks} (task T100): the bars of the
     * subplots of the chart split by bookmark, whose items are those of their
     * bookmark in the base, as each legacy subplot reads the items of its bars
     * from its own dataset ({@code DataItemPopupMenu.java:76-83},
     * {@code HighlightWorker.java:52-73}).
     *
     * @param bookmarks the bookmarks whose items count, or {@code null} for
     *                  every item of the base
     */
    public BitSet items(Base base, Request request, Bars bars, Collection<String> bookmarks,
            BooleanSupplier canceled) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(bars, "bars");
        BooleanSupplier cancel = canceled == null ? () -> false : canceled;
        SourceSnapshot basis = base.basis();
        BitSet taken;
        try {
            taken = itemsOf(basis, base.result(), request, bars, bookmarks, cancel);
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            if (sessions.getSession() != basis.session()) {
                throw new SessionClosedException("The case session closed while the items of the time chart were read",
                        e);
            }
            throw e;
        }
        if (sessions.getSession() != basis.session()) {
            throw new SessionClosedException("The case session closed while the items of the time chart were read");
        }
        return taken;
    }

    private BitSet itemsOf(SourceSnapshot basis, MultiSearchResult base, Request request, Bars bars,
            Collection<String> bookmarks, BooleanSupplier cancel) {
        IPEDMultiSource source = basis.source();
        LeafReader reader = source.getLeafReader();
        SourceValues kept = valuesOf(source, reader);
        IMultiSearchResult within = bookmarks == null ? base : inBookmarks(source, base, new HashSet<>(bookmarks));
        BitSet docs = docsOf(source, within, reader.maxDoc(), cancel);
        PeriodOf periodOf = new PeriodOf(request);
        BitSet taken = new BitSet(reader.maxDoc());
        for (EventField event : kept.events) {
            long[] stamps = kept.stamps(event, reader, cancel);
            String name = event.event();
            try {
                if (event.type() == DocValuesType.SORTED) {
                    SortedDocValues dv = reader.getSortedDocValues(event.field());
                    if (dv == null) {
                        continue;
                    }
                    int checked = 0;
                    for (int doc = docs.nextSetBit(0); doc >= 0; doc = docs.nextSetBit(doc + 1)) {
                        if ((++checked & (CHECK_EVERY - 1)) == 0) {
                            checkCanceled(cancel);
                        }
                        if (taken.get(doc) || !dv.advanceExact(doc)) {
                            continue;
                        }
                        long stamp = stamps[dv.ordValue()];
                        if (stamp != PeriodMath.NOT_A_STAMP && bars.takes(periodOf.of(stamp), name)) {
                            taken.set(doc);
                        }
                    }
                } else {
                    SortedSetDocValues dv = reader.getSortedSetDocValues(event.field());
                    if (dv == null) {
                        continue;
                    }
                    int checked = 0;
                    for (int doc = docs.nextSetBit(0); doc >= 0; doc = docs.nextSetBit(doc + 1)) {
                        if ((++checked & (CHECK_EVERY - 1)) == 0) {
                            checkCanceled(cancel);
                        }
                        if (taken.get(doc) || !dv.advanceExact(doc)) {
                            continue;
                        }
                        for (long ord = dv.nextOrd(); ord != SortedSetDocValues.NO_MORE_ORDS; ord = dv.nextOrd()) {
                            long stamp = stamps[(int) ord];
                            if (stamp != PeriodMath.NOT_A_STAMP && bars.takes(periodOf.of(stamp), name)) {
                                taken.set(doc);
                                break;
                            }
                        }
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException("Error reading the values of " + event.field(), e);
            }
        }
        checkCanceled(cancel);
        return taken;
    }

    /** The lucene ids of the items of {@code base}, once each (rows of the timeline view count once). */
    private static BitSet docsOf(IPEDMultiSource source, IMultiSearchResult base, int maxDoc, BooleanSupplier cancel) {
        BitSet docs = new BitSet(maxDoc);
        for (int i = 0; i < base.getLength(); i++) {
            if ((i & (CHECK_EVERY - 1)) == 0) {
                checkCanceled(cancel);
            }
            int doc = source.getLuceneId(base.getItem(i));
            if (doc >= 0) {
                docs.set(doc);
            }
        }
        return docs;
    }

    /**
     * The first and the last instant of the time stamps ({@link BasicProps#TIMESTAMP})
     * of the items {@code docs} of {@code reader}, or {@code null} when none
     * has one (task T141): the range the chart widens its visible range to
     * when it shows the highlights of the table (inventory TL-08; legacy
     * {@code IpedChartsPanel.showSelection}, {@code IpedChartsPanel.java:646-695}).
     */
    public static long[] timeStampRange(LeafReader reader, int[] docs) {
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        int[] sorted = docs.clone();
        Arrays.sort(sorted);
        try {
            SortedSetDocValues values = reader.getSortedSetDocValues(BasicProps.TIMESTAMP);
            if (values == null) {
                return null;
            }
            int last = -1;
            for (int doc : sorted) {
                if (doc < 0 || doc == last || doc >= reader.maxDoc()) {
                    continue;
                }
                last = doc;
                if (!values.advanceExact(doc)) {
                    continue;
                }
                for (long ord = values.nextOrd(); ord != SortedSetDocValues.NO_MORE_ORDS; ord = values.nextOrd()) {
                    BytesRef term = values.lookupOrd(ord);
                    long stamp = PeriodMath.parseIndexStamp(term.bytes, term.offset, term.length);
                    if (stamp != PeriodMath.NOT_A_STAMP) {
                        min = Math.min(min, stamp);
                        max = Math.max(max, stamp);
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Error reading the time stamps of the selected items", e);
        }
        return min > max ? null : new long[] { min, max };
    }

    /** The counts in time order, with the events that have items only. */
    private static Counts counts(SourceSnapshot basis, Request request, String bookmark, List<EventField> events,
            Map<Long, int[]> byPeriod, int items) {
        long[] periods = byPeriod.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
        int[] totals = new int[events.size()];
        for (int[] row : byPeriod.values()) {
            for (int e = 0; e < row.length; e++) {
                totals[e] += row[e];
            }
        }
        List<String> names = new ArrayList<>();
        int[] columns = new int[events.size()];
        for (int e = 0; e < events.size(); e++) {
            if (totals[e] > 0) {
                columns[names.size()] = e;
                names.add(events.get(e).event());
            }
        }
        int[][] counts = new int[periods.length][names.size()];
        for (int p = 0; p < periods.length; p++) {
            int[] row = byPeriod.get(periods[p]);
            for (int c = 0; c < names.size(); c++) {
                counts[p][c] = row[columns[c]];
            }
        }
        return new Counts(basis, request, bookmark, names, Arrays.copyOf(columns, names.size()), periods, counts,
                items);
    }

    private static void checkCanceled(BooleanSupplier cancel) {
        if (cancel.getAsBoolean()) {
            throw new CancellationException("The count of the time chart was canceled");
        }
    }

    /**
     * The period of an instant for a request: {@link PeriodMath#floor}, with
     * the start of the wall-clock hour, minute or second taken from the offset
     * of the instant when the zone has that offset there (every instant but
     * those of an hour of an odd clock change), and the start of a day, week,
     * month, quarter or year kept for each local day already seen.
     */
    private static final class PeriodOf {

        /** Instants farther from the epoch than this go to {@link PeriodMath#floor} directly. */
        private static final long SAFE_MILLIS = Long.MAX_VALUE / 4;

        private final PeriodMath math;
        private final TimePeriodUnit unit;
        private final ZoneRules rules;
        private final boolean fixedOffset;
        private final long offsetMillis;
        private final Map<Long, Long> startOfLocalDay = new HashMap<>();

        PeriodOf(Request request) {
            math = request.periodMath();
            unit = request.unit();
            rules = request.zone().getRules();
            fixedOffset = rules.isFixedOffset();
            offsetMillis = fixedOffset ? rules.getOffset(Instant.EPOCH).getTotalSeconds() * 1000L : 0;
        }

        long of(long epochMillis) {
            if (epochMillis > SAFE_MILLIS || epochMillis < -SAFE_MILLIS) {
                // the arithmetic below would overflow: java.time works in seconds
                return math.floor(epochMillis);
            }
            long offset = fixedOffset ? offsetMillis
                    : rules.getOffset(Instant.ofEpochMilli(epochMillis)).getTotalSeconds() * 1000L;
            long local = epochMillis + offset;
            switch (unit) {
                case SECOND:
                case MINUTE:
                case HOUR:
                    long size = unit.nominalMillis();
                    long start = Math.floorDiv(local, size) * size - offset;
                    // the wall-clock start keeps the offset of the instant unless a clock
                    // change falls inside the period: then the java.time truncation
                    if (fixedOffset || rules.getOffset(Instant.ofEpochMilli(start)).getTotalSeconds() * 1000L == offset) {
                        return start;
                    }
                    return math.floor(epochMillis);
                default:
                    long localDay = Math.floorDiv(local, DAY_MILLIS);
                    Long known = startOfLocalDay.get(localDay);
                    if (known == null) {
                        known = math.floor(epochMillis);
                        startOfLocalDay.put(localDay, known);
                    }
                    return known;
            }
        }
    }

    // ------------------------------------------------------------------
    // the values of the fields of the events, per source

    /** An event of the case and the field of its dates. */
    record EventField(String event, String field, DocValuesType type) {
    }

    /** The values of a source: its events and, per field, the instant of each value. */
    private static final class SourceValues {

        final IPEDMultiSource source;
        final List<EventField> events;
        private final Map<String, long[]> stamps = new ConcurrentHashMap<>();

        SourceValues(IPEDMultiSource source, List<EventField> events) {
            this.source = source;
            this.events = events;
        }

        /** The instant of each value (by ord) of the field of {@code event}, parsed once. */
        long[] stamps(EventField event, LeafReader reader, BooleanSupplier cancel) {
            long[] parsed = stamps.get(event.field());
            if (parsed == null) {
                parsed = parse(event, reader, cancel);
                long[] raced = stamps.putIfAbsent(event.field(), parsed);
                if (raced != null) {
                    parsed = raced;
                }
            }
            return parsed;
        }

        private static long[] parse(EventField event, LeafReader reader, BooleanSupplier cancel) {
            try {
                TermsEnum terms;
                long valueCount;
                if (event.type() == DocValuesType.SORTED) {
                    SortedDocValues dv = reader.getSortedDocValues(event.field());
                    if (dv == null) {
                        return new long[0];
                    }
                    terms = dv.termsEnum();
                    valueCount = dv.getValueCount();
                } else {
                    SortedSetDocValues dv = reader.getSortedSetDocValues(event.field());
                    if (dv == null) {
                        return new long[0];
                    }
                    terms = dv.termsEnum();
                    valueCount = dv.getValueCount();
                }
                long[] parsed = new long[Math.toIntExact(valueCount)];
                int ord = 0;
                for (BytesRef term = terms.next(); term != null && ord < parsed.length; term = terms.next()) {
                    if ((ord & (CHECK_EVERY - 1)) == 0) {
                        checkCanceled(cancel);
                    }
                    parsed[ord++] = PeriodMath.parseIndexStamp(term.bytes, term.offset, term.length);
                }
                return parsed;
            } catch (IOException e) {
                throw new UncheckedIOException("Error reading the values of " + event.field(), e);
            }
        }
    }

    /** The values of {@code source}, read again when the kept ones are of another source. */
    private SourceValues valuesOf(IPEDMultiSource source, LeafReader reader) {
        SourceValues kept = values.get();
        if (kept != null && kept.source == source) {
            return kept;
        }
        SourceValues read = new SourceValues(source, eventFields(reader));
        // keep the values of the source of the session only (a count of a
        // replaced source reads its own, once)
        CaseSession session = sessions.getSession();
        if (session != null && session.getSource() == source) {
            values.set(read);
        }
        return read;
    }

    /**
     * The events of the case — the terms of {@link BasicProps#TIME_EVENT}, in
     * their order — with the field of each: the field with sorted doc values
     * whose name is the event without case, as the legacy matches the indexed
     * fields ({@code IpedChartsPanel.java:712-732}); the field named exactly as
     * the event first, then the others by name. An event without such a field
     * has no series, as in the legacy, whose loader of that event fails.
     */
    static List<EventField> eventFields(LeafReader reader) {
        Map<String, FieldInfo> byLowerName = new TreeMap<>();
        List<FieldInfo> infos = new ArrayList<>();
        reader.getFieldInfos().forEach(infos::add);
        infos.sort((a, b) -> a.name.compareTo(b.name));
        for (FieldInfo info : infos) {
            DocValuesType type = info.getDocValuesType();
            if (type != DocValuesType.SORTED && type != DocValuesType.SORTED_SET) {
                continue;
            }
            String lower = info.name.toLowerCase(Locale.ROOT);
            FieldInfo known = byLowerName.get(lower);
            if (known == null || (!known.name.equals(lower) && info.name.equals(lower))) {
                byLowerName.put(lower, info);
            }
        }
        List<EventField> events = new ArrayList<>();
        try {
            SortedSetDocValues timeEvents = reader.getSortedSetDocValues(BasicProps.TIME_EVENT);
            if (timeEvents == null) {
                return events;
            }
            TermsEnum terms = timeEvents.termsEnum();
            for (BytesRef term = terms.next(); term != null; term = terms.next()) {
                String event = term.utf8ToString();
                FieldInfo field = event.isEmpty() ? null : byLowerName.get(event);
                if (field != null) {
                    events.add(new EventField(event, field.name, field.getDocValuesType()));
                } else if (!event.isEmpty()) {
                    LOGGER.debug("Time event without a field of dates: {}", event);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Error reading the time events", e);
        }
        return events;
    }
}
