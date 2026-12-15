package iped.rcp.tests.parity;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.util.BytesRef;

import iped.properties.BasicProps;
import iped.rcp.core.timeline.TimePeriodUnit;

/**
 * The brute-force {@code java.time} oracle of the counts of the time chart
 * (task T140, correction (a) of the user decision DS-07, DV-100): written
 * apart from {@code TimelineAggregator} and {@code PeriodMath}. It reads, for
 * every item of a base and every time event of the case, each value of the
 * field of the event by {@code advanceExact} on that item, parses it with a
 * {@link DateTimeFormatter}, takes its period by plain {@code java.time} on the
 * wall clock of the zone ({@link ZonedDateTime#truncatedTo} for the clock
 * scales, {@link LocalDate#atStartOfDay(ZoneId)} of the first day for the date
 * scales) and puts the item in a set per period and event: the count is the
 * size of the set.
 */
final class TimelineOracle {

    /** The layout of the dates of the index, any year of four digits or more, an optional fraction. */
    private static final DateTimeFormatter INDEX = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR, 4, 10, SignStyle.NORMAL).appendLiteral('-')
            .appendValue(ChronoField.MONTH_OF_YEAR, 2).appendLiteral('-').appendValue(ChronoField.DAY_OF_MONTH, 2)
            .appendLiteral('T').appendValue(ChronoField.HOUR_OF_DAY, 2).appendLiteral(':')
            .appendValue(ChronoField.MINUTE_OF_HOUR, 2).appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2)
            .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true).optionalEnd().appendLiteral('Z')
            .toFormatter(Locale.ROOT).withZone(ZoneOffset.UTC).withResolverStyle(ResolverStyle.STRICT)
            .withChronology(IsoChronology.INSTANCE);

    private TimelineOracle() {
    }

    /** The instant of a value of the index, in milliseconds, or {@link Long#MIN_VALUE}. */
    static long millis(String value) {
        if (value == null || value.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            return Instant.from(INDEX.parse(value)).toEpochMilli();
        } catch (DateTimeParseException | ArithmeticException e) {
            return Long.MIN_VALUE;
        }
    }

    /** The period of {@code millis} by plain {@code java.time}. */
    static long period(long millis, TimePeriodUnit unit, ZoneId zone, DayOfWeek firstDayOfWeek) {
        ZonedDateTime zoned = Instant.ofEpochMilli(millis).atZone(zone);
        LocalDate date = zoned.toLocalDate();
        ZonedDateTime start = switch (unit) {
            case SECOND -> zoned.truncatedTo(ChronoUnit.SECONDS);
            case MINUTE -> zoned.truncatedTo(ChronoUnit.MINUTES);
            case HOUR -> zoned.truncatedTo(ChronoUnit.HOURS);
            case DAY -> date.atStartOfDay(zone);
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(firstDayOfWeek)).atStartOfDay(zone);
            case MONTH -> date.withDayOfMonth(1).atStartOfDay(zone);
            case QUARTER -> date.withMonth(date.getMonth().firstMonthOfQuarter().getValue()).withDayOfMonth(1)
                    .atStartOfDay(zone);
            case YEAR -> date.withDayOfYear(1).atStartOfDay(zone);
        };
        return start.toInstant().toEpochMilli();
    }

    /**
     * The events of the case (the terms of {@code timeEvent}) and the field of
     * each: the field with sorted doc values whose name in lower case is the
     * event, the one named as the event first, else the first by name.
     */
    static Map<String, String> eventFields(LeafReader reader) throws IOException {
        Map<String, String> fieldOf = new TreeMap<>();
        List<String> names = new ArrayList<>();
        for (FieldInfo info : reader.getFieldInfos()) {
            DocValuesType type = info.getDocValuesType();
            if (type == DocValuesType.SORTED || type == DocValuesType.SORTED_SET) {
                names.add(info.name);
            }
        }
        names.sort(null);
        for (String name : names) {
            String lower = name.toLowerCase(Locale.ROOT);
            String known = fieldOf.get(lower);
            if (known == null || (!known.equals(lower) && name.equals(lower))) {
                fieldOf.put(lower, name);
            }
        }
        Map<String, String> events = new LinkedHashMap<>();
        SortedSetDocValues timeEvents = reader.getSortedSetDocValues(BasicProps.TIME_EVENT);
        if (timeEvents != null) {
            for (long ord = 0; ord < timeEvents.getValueCount(); ord++) {
                String event = timeEvents.lookupOrd(ord).utf8ToString();
                if (!event.isEmpty() && fieldOf.containsKey(event)) {
                    events.put(event, fieldOf.get(event));
                }
            }
        }
        return events;
    }

    /** The values of the events of the base, parsed once: per event, the items and their instants. */
    static final class Values {

        /** Per event: pairs of an item (lucene id) and an instant, in item order. */
        final Map<String, int[]> docs = new LinkedHashMap<>();
        final Map<String, long[]> instants = new LinkedHashMap<>();

        static Values of(LeafReader reader, BitSet base) throws IOException {
            Values values = new Values();
            for (Map.Entry<String, String> entry : eventFields(reader).entrySet()) {
                String field = entry.getValue();
                List<Integer> docs = new ArrayList<>();
                List<Long> instants = new ArrayList<>();
                Map<Long, Long> parsed = new HashMap<>();
                SortedDocValues sorted = reader.getSortedDocValues(field);
                SortedSetDocValues set = sorted == null ? reader.getSortedSetDocValues(field) : null;
                for (int doc = base.nextSetBit(0); doc >= 0; doc = base.nextSetBit(doc + 1)) {
                    if (sorted != null) {
                        if (sorted.advanceExact(doc)) {
                            SortedDocValues single = sorted;
                            add(docs, instants, parsed, doc, sorted.ordValue(), ord -> single.lookupOrd((int) ord));
                        }
                    } else if (set != null && set.advanceExact(doc)) {
                        for (long ord = set.nextOrd(); ord != SortedSetDocValues.NO_MORE_ORDS; ord = set.nextOrd()) {
                            add(docs, instants, parsed, doc, ord, set::lookupOrd);
                        }
                    }
                }
                values.docs.put(entry.getKey(), docs.stream().mapToInt(Integer::intValue).toArray());
                values.instants.put(entry.getKey(), instants.stream().mapToLong(Long::longValue).toArray());
            }
            return values;
        }

        private static void add(List<Integer> docs, List<Long> instants, Map<Long, Long> parsed, int doc, long ord,
                LongLookup lookup) throws IOException {
            Long millis = parsed.get(ord);
            if (millis == null) {
                millis = millis(lookup.lookup(ord).utf8ToString());
                parsed.put(ord, millis);
            }
            if (millis != Long.MIN_VALUE) {
                docs.add(doc);
                instants.add(millis);
            }
        }

        private interface LongLookup {
            BytesRef lookup(long ord) throws IOException;
        }

        /**
         * The counts by event and period start: the distinct items per period
         * and event, for the periods that meet {@code [first, last]} (all of
         * them for {@link Long#MIN_VALUE} and {@link Long#MAX_VALUE}).
         */
        Map<String, Map<Long, Integer>> counts(TimePeriodUnit unit, ZoneId zone, DayOfWeek firstDayOfWeek, long first,
                long last) {
            long firstPeriod = first == Long.MIN_VALUE ? Long.MIN_VALUE : period(first, unit, zone, firstDayOfWeek);
            Map<String, Map<Long, Integer>> counts = new LinkedHashMap<>();
            for (Map.Entry<String, int[]> entry : docs.entrySet()) {
                int[] items = entry.getValue();
                long[] times = instants.get(entry.getKey());
                // the values of an item are next to each other: the distinct periods of
                // each item, then one more in each
                Map<Long, Integer> perPeriod = new TreeMap<>();
                Set<Long> periodsOfItem = new HashSet<>();
                for (int i = 0; i < items.length; i++) {
                    if (i > 0 && items[i] != items[i - 1]) {
                        periodsOfItem.forEach(period -> perPeriod.merge(period, 1, Integer::sum));
                        periodsOfItem.clear();
                    }
                    long period = period(times[i], unit, zone, firstDayOfWeek);
                    if (period >= firstPeriod && period <= last) {
                        periodsOfItem.add(period);
                    }
                }
                periodsOfItem.forEach(period -> perPeriod.merge(period, 1, Integer::sum));
                if (!perPeriod.isEmpty()) {
                    counts.put(entry.getKey(), perPeriod);
                }
            }
            return counts;
        }
    }
}
