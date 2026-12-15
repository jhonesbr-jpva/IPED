package iped.rcp.specialized.timeline;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * The ticks of the date axis of the time chart (task T141, inventory TL-07):
 * the tick units of the date axis of JFreeChart
 * ({@code DateAxis.createStandardDateTickUnits}: milliseconds to a hundred
 * years, and here also 250 to 2,500 years, for the axis of the RCP that goes
 * from the year 1 to 9999), the smallest whose labels fit, and the labels in
 * two levels of the legacy axis ({@code IpedDateAxis.refreshTicksHorizontal},
 * {@code IpedDateAxis.java:94-189}): a tick whose upper calendar field changed
 * since the previous tick gets the long label of its unit, with a second line
 * ({@code d-MMM\nyyyy} on the ticks of days, {@code HH:'00'\nd-MMM-yyyy} on
 * the hours...), the others the short label of the unit. The first tick of a
 * unit is aligned to it in the time zone of the chart, the next ones follow
 * by the size of the unit, as the axis of JFreeChart steps them.
 *
 * <p>
 * No toolkit: the widths of the texts come from the caller.
 */
public final class TimeAxisTicks {

    /** The calendar fields of the tick units. */
    public enum Field {
        MILLISECOND(ChronoUnit.MILLIS, 1L, "HH:mm:ss.SSS\nd-MMM-yyyy"),
        SECOND(ChronoUnit.SECONDS, 1_000L, " HH:mm:ss\nd-MMM-yyyy"),
        MINUTE(ChronoUnit.MINUTES, 60_000L, "HH:mm\nd-MMM-yyyy"),
        HOUR(ChronoUnit.HOURS, 3_600_000L, "HH:'00'\nd-MMM-yyyy"),
        DAY(ChronoUnit.DAYS, 86_400_000L, "d-MMM\nyyyy"),
        MONTH(ChronoUnit.MONTHS, 31L * 86_400_000L, "MMM-yyyy"),
        YEAR(ChronoUnit.YEARS, 365L * 86_400_000L, "yyyy");

        private final ChronoUnit chrono;
        private final long nominalMillis;
        private final String longPattern;

        Field(ChronoUnit chrono, long nominalMillis, String longPattern) {
            this.chrono = chrono;
            this.nominalMillis = nominalMillis;
            this.longPattern = longPattern;
        }

        /** The long label of a tick of this field (legacy {@code IpedDateAxis.dateFormaters}). */
        public String longPattern() {
            return longPattern;
        }
    }

    /**
     * A tick unit.
     *
     * @param field        the calendar field
     * @param count        how many of it between two ticks
     * @param shortPattern the label of a tick whose upper field did not change
     */
    public record Unit(Field field, int count, String shortPattern) {

        /** The nominal length of the unit, in milliseconds. */
        public long nominalMillis() {
            return field.nominalMillis * count;
        }
    }

    /**
     * A tick.
     *
     * @param epochMillis its instant
     * @param label       its label, with a line break in a long label
     * @param upper       whether the label is the long one (the upper field changed)
     */
    public record Tick(long epochMillis, String label, boolean upper) {
    }

    /** The units, from the smallest. */
    public static final List<Unit> UNITS = units();

    /** Space between two labels, in points. */
    private static final int LABEL_GAP = 8;

    /** At most this many ticks. */
    private static final int MAX_TICKS = 2_000;

    private TimeAxisTicks() {
    }

    private static List<Unit> units() {
        List<Unit> units = new ArrayList<>();
        for (int n : new int[] { 1, 5, 10, 25, 50, 100, 250, 500 }) {
            units.add(new Unit(Field.MILLISECOND, n, "HH:mm:ss.SSS"));
        }
        for (int n : new int[] { 1, 5, 10, 30 }) {
            units.add(new Unit(Field.SECOND, n, "HH:mm:ss"));
        }
        for (int n : new int[] { 1, 2, 5, 10, 15, 20, 30 }) {
            units.add(new Unit(Field.MINUTE, n, "HH:mm"));
        }
        for (int n : new int[] { 1, 2, 4, 6 }) {
            units.add(new Unit(Field.HOUR, n, "HH:mm"));
        }
        units.add(new Unit(Field.HOUR, 12, "d-MMM, HH:mm"));
        for (int n : new int[] { 1, 2, 7, 15 }) {
            units.add(new Unit(Field.DAY, n, "d-MMM"));
        }
        for (int n : new int[] { 1, 2, 3, 4, 6 }) {
            units.add(new Unit(Field.MONTH, n, "MMM-yyyy"));
        }
        for (int n : new int[] { 1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500 }) {
            units.add(new Unit(Field.YEAR, n, "yyyy"));
        }
        return List.copyOf(units);
    }

    /**
     * The smallest unit whose labels fit between two ticks on an axis of
     * {@code width} points showing {@code [start, end]}: the widest line of
     * the long labels of the ends, measured by {@code lineWidth}, plus a gap.
     */
    public static Unit choose(long start, long end, double width, ToIntFunction<String> lineWidth, ZoneId zone,
            Locale locale) {
        Objects.requireNonNull(lineWidth, "lineWidth");
        double span = Math.max(1, (double) end - start);
        for (Unit unit : UNITS) {
            double unitWidth = width * unit.nominalMillis() / span;
            if (unitWidth < 4) {
                continue;
            }
            int labelWidth = 0;
            for (long at : new long[] { start, end }) {
                for (String line : label(unit, at, true, zone, locale).split("\n")) {
                    labelWidth = Math.max(labelWidth, lineWidth.applyAsInt(line));
                }
            }
            if (unitWidth >= labelWidth + LABEL_GAP) {
                return unit;
            }
        }
        return UNITS.get(UNITS.size() - 1);
    }

    /** The ticks of {@code unit} in {@code [start, end]}, with their labels in two levels. */
    public static List<Tick> ticks(Unit unit, long start, long end, ZoneId zone, Locale locale) {
        List<Tick> ticks = new ArrayList<>();
        if (end < start) {
            return ticks;
        }
        ZonedDateTime tick = firstAtOrAfter(unit, start, zone);
        int lastUpper = Integer.MIN_VALUE;
        while (tick != null && ticks.size() < MAX_TICKS) {
            long at = tick.toInstant().toEpochMilli();
            if (at > end) {
                break;
            }
            int upper = upperValue(unit.field(), tick);
            boolean isUpper = upper != lastUpper;
            lastUpper = upper;
            ticks.add(new Tick(at, label(unit, at, isUpper, zone, locale), isUpper));
            ZonedDateTime next = tick.plus(unit.count(), unit.field().chrono);
            tick = next.isAfter(tick) ? next : null;
        }
        return ticks;
    }

    /** The label of a tick: the long one when its upper field changed, else the short one. */
    static String label(Unit unit, long epochMillis, boolean upper, ZoneId zone, Locale locale) {
        String pattern = upper ? unit.field().longPattern() : unit.shortPattern();
        return DateTimeFormatter.ofPattern(pattern, locale).format(Instant.ofEpochMilli(epochMillis).atZone(zone));
    }

    /**
     * The value of the upper calendar field of a tick (legacy
     * {@code DateUtil.getUpperCalendarField}): the month for the days, the day
     * of the month for the hours, the hour of the half day
     * ({@code Calendar.HOUR}) for the minutes, the minute for the seconds, the
     * second for the milliseconds, the year for the months and the years.
     */
    private static int upperValue(Field field, ZonedDateTime tick) {
        return switch (field) {
            case DAY -> tick.getMonthValue();
            case HOUR -> tick.getDayOfMonth();
            case MINUTE -> tick.getHour() % 12;
            case SECOND -> tick.getMinute();
            case MILLISECOND -> tick.getSecond();
            case MONTH, YEAR -> tick.getYear();
        };
    }

    /** The first tick of {@code unit} at or after {@code start}: the aligned instant, then the next ones. */
    private static ZonedDateTime firstAtOrAfter(Unit unit, long start, ZoneId zone) {
        ZonedDateTime at = Instant.ofEpochMilli(start).atZone(zone);
        int n = unit.count();
        ZonedDateTime aligned = switch (unit.field()) {
            case MILLISECOND -> at.truncatedTo(ChronoUnit.MILLIS).with(ChronoField.MILLI_OF_SECOND,
                    at.get(ChronoField.MILLI_OF_SECOND) / n * n);
            case SECOND -> at.truncatedTo(ChronoUnit.SECONDS).withSecond(at.getSecond() / n * n);
            case MINUTE -> at.truncatedTo(ChronoUnit.MINUTES).withMinute(at.getMinute() / n * n);
            case HOUR -> at.truncatedTo(ChronoUnit.HOURS).withHour(at.getHour() / n * n);
            case DAY -> at.toLocalDate().withDayOfMonth((at.getDayOfMonth() - 1) / n * n + 1).atStartOfDay(zone);
            case MONTH -> at.toLocalDate().withDayOfMonth(1).withMonth((at.getMonthValue() - 1) / n * n + 1)
                    .atStartOfDay(zone);
            case YEAR -> at.toLocalDate().withDayOfYear(1).withYear(Math.max(1, at.getYear() / n * n))
                    .atStartOfDay(zone);
        };
        int guard = 0;
        while (aligned.toInstant().toEpochMilli() < start && guard++ < 10_000) {
            aligned = aligned.plus(n, unit.field().chrono);
        }
        return aligned;
    }
}
