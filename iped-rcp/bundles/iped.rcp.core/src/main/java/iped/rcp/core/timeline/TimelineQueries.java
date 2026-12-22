package iped.rcp.core.timeline;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;

import iped.data.IIPEDSource;
import iped.engine.search.QueryBuilder;
import iped.exception.ParseException;
import iped.exception.QueryNodeException;
import iped.properties.BasicProps;
import iped.rcp.core.filters.DefinedFilter;

/**
 * The queries of the time chart (task T140, inventories TL-02, TL-06 and
 * TL-10): the filter of the chart — the intervals, OR of
 * {@code timeStamp:[a TO b]}, and the events left out of the result,
 * {@code -(timeEvent:"x" || ...)}, ANDed as the legacy
 * {@code IpedChartsPanel.getQuery} ANDs them ({@code IpedChartsPanel.java:880-944})
 * —, the query of the items of a period and event (legacy
 * {@code IpedTimelineDataset.getItems}, {@code IpedTimelineDataset.java:1026-1041})
 * and the texts of the filters the list of the applied filters shows (legacy
 * {@code IpedChartsPanel.getDefinedFilters}, {@code IpedChartsPanel.java:1104-1142}).
 * The queries go through the {@link QueryBuilder} of the engine, as the legacy
 * ones.
 *
 * <p>
 * The bounds keep the layout of the legacy ones
 * ({@code IpedDateAxis.ISO8601DateFormatUTC}, {@code IpedDateAxis.java:306-322}:
 * the year in four digits or more, without a sign, the time to the second and
 * {@code Z}), which is the layout of the time stamps of the index, so the
 * range of terms of {@code timeStamp} compares them as dates; but in true UTC
 * (correction (a) of the user decision DS-07 of 2026-12-08, DV-100): the legacy
 * takes the raw offset of the time zone of the JVM off the instant and formats
 * its local fields, one hour off during daylight saving time. The year never
 * carries the {@code +} a {@code DateTimeFormatter} of {@code uuuu} puts above
 * four digits ({@link SignStyle#NORMAL}): the range is lexicographic, and
 * {@code +} sorts before {@code 0}, so the end of "after a date"
 * ({@code Long.MAX_VALUE}, the year 292278994) would empty it. An interval
 * without a start, "before a date", has the open lower bound {@code *}, so it
 * also lists the dates before 1970 (correction (b) of DS-07, DV-101; the
 * legacy starts it at {@code new Date(0)}, {@code PlotPopupMenu.java:63,79}).
 */
public final class TimelineQueries {

    /** The field of the time stamps of the items ({@link BasicProps#TIMESTAMP}). */
    public static final String TIMESTAMP = BasicProps.TIMESTAMP;

    /** The field of the events of the time stamps ({@link BasicProps#TIME_EVENT}). */
    public static final String TIME_EVENT = BasicProps.TIME_EVENT;

    /** The legacy text of an event left out of the result ({@code IpedChartsPanel.java:1139-1143}). */
    private static final String EXCLUDED_EVENT_PREFIX = "-eventType:";

    private static final DateTimeFormatter BOUND = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR, 4, 10, SignStyle.NORMAL).appendLiteral('-')
            .appendValue(ChronoField.MONTH_OF_YEAR, 2).appendLiteral('-').appendValue(ChronoField.DAY_OF_MONTH, 2)
            .appendLiteral('T').appendValue(ChronoField.HOUR_OF_DAY, 2).appendLiteral(':')
            .appendValue(ChronoField.MINUTE_OF_HOUR, 2).appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2)
            .appendLiteral('Z').toFormatter(Locale.ROOT).withZone(ZoneOffset.UTC);

    private TimelineQueries() {
    }

    /**
     * The bound of a range of time stamps for the instant {@code epochMillis}:
     * its UTC date and time to the second, in the layout of the index and of
     * the legacy bounds (the milliseconds are dropped, as the legacy drops
     * them) — the text the engine writes for that instant
     * ({@code DateUtil.dateToString}), so the range of terms selects the
     * instants between its bounds: in the calendar of {@code java.util}, Julian
     * before 15 October 1582 ({@link PeriodMath#parseIndexStamp}).
     */
    public static String formatBound(long epochMillis) {
        if (epochMillis < PeriodMath.GREGORIAN_START_MILLIS) {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.format(new Date(epochMillis));
        }
        return BOUND.format(Instant.ofEpochMilli(epochMillis));
    }

    /**
     * The range of time stamps of {@code interval}:
     * {@code timeStamp:[a TO b]}, or {@code timeStamp:[* TO b]} without a
     * start (DS-07(b)).
     */
    public static String intervalText(TimelineState.Interval interval) {
        return TIMESTAMP + ":[" + bounds(interval) + "]";
    }

    /**
     * The OR of the ranges of {@code intervals}, in parentheses, as the legacy
     * writes it ({@code IpedChartsPanel.java:892-905}).
     */
    public static String intervalsText(List<TimelineState.Interval> intervals) {
        List<String> ranges = new ArrayList<>(intervals.size());
        for (TimelineState.Interval interval : intervals) {
            ranges.add(intervalText(interval));
        }
        return "(" + String.join(" || ", ranges) + ")";
    }

    /**
     * The events {@code events} left out of the result:
     * {@code -(timeEvent:"x" || timeEvent:"y")}, as the legacy writes it
     * ({@code IpedChartsPanel.java:913-925}).
     */
    public static String excludedEventsText(Collection<String> events) {
        List<String> terms = new ArrayList<>(events.size());
        for (String event : events) {
            terms.add(TIME_EVENT + ":\"" + quoted(event) + "\"");
        }
        return "-(" + String.join(" || ", terms) + ")";
    }

    /**
     * The items of one period and one event (legacy
     * {@code IpedTimelineDataset.getItems}, {@code IpedTimelineDataset.java:1031-1038}):
     * {@code timeStamp:[start TO last]&& timeEvent:"event"}, the bounds the first
     * and the last millisecond of the period. The legacy then keeps the items
     * whose value of the field of the event falls in the period.
     */
    public static String periodEventText(long periodStart, long periodLast, String event) {
        return TIMESTAMP + ":[" + formatBound(periodStart) + " TO " + formatBound(periodLast) + "]&& " + TIME_EVENT
                + ":\"" + quoted(event) + "\"";
    }

    /**
     * The filter of the chart: the intervals and the events left out, ANDed
     * with the match-all query as the legacy {@code getQuery} ANDs them; or
     * {@code null} when there is neither.
     *
     * @throws IllegalArgumentException when the engine cannot parse a query
     *                                  (an event name the query parser
     *                                  refuses)
     */
    public static Query filterQuery(IIPEDSource source, List<TimelineState.Interval> intervals,
            Collection<String> excludedEvents) {
        if (intervals.isEmpty() && excludedEvents.isEmpty()) {
            return null;
        }
        QueryBuilder builder = new QueryBuilder(source);
        try {
            Query result = builder.getQuery("");
            if (!intervals.isEmpty()) {
                result = and(builder.getQuery(intervalsText(intervals)), result);
            }
            if (!excludedEvents.isEmpty()) {
                result = and(builder.getQuery(excludedEventsText(excludedEvents)), result);
            }
            return result;
        } catch (ParseException | QueryNodeException e) {
            throw new IllegalArgumentException("The filter of the time chart does not parse: " + e.getMessage(), e);
        }
    }

    /**
     * The filters the list of the applied filters shows for the chart (task
     * T140 with task T235, inventory FI-14): one per interval, its bounds
     * ({@code <a> TO <b>}, {@code * TO <b>} without a start), and one per event
     * left out ({@code -eventType:<event>}), as the legacy
     * {@code IpedChartsPanel.getDefinedFilters} lists them.
     */
    public static List<DefinedFilter> definedFilters(List<TimelineState.Interval> intervals,
            Collection<String> excludedEvents) {
        List<DefinedFilter> defined = new ArrayList<>(intervals.size() + excludedEvents.size());
        for (TimelineState.Interval interval : intervals) {
            defined.add(DefinedFilter.of(bounds(interval)));
        }
        for (String event : excludedEvents) {
            defined.add(DefinedFilter.of(EXCLUDED_EVENT_PREFIX + event));
        }
        return defined;
    }

    /** {@code <a> TO <b>}, {@code * TO <b>} without a start. */
    private static String bounds(TimelineState.Interval interval) {
        String start = interval.start() == null ? "*" : formatBound(interval.start());
        return start + " TO " + formatBound(interval.end());
    }

    /** {@code text} inside the quotes of a phrase: the quote and the backslash escaped. */
    private static String quoted(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** The legacy AND of two queries: {@code filter} MUST, {@code result} MUST. */
    private static Query and(Query filter, Query result) {
        BooleanQuery.Builder bool = new BooleanQuery.Builder();
        bool.add(filter, Occur.MUST);
        bool.add(result, Occur.MUST);
        return bool.build();
    }
}
