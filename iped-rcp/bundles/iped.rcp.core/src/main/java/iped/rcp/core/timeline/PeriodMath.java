package iped.rcp.core.timeline;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.time.temporal.WeekFields;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.Objects;
import java.util.TimeZone;

/**
 * The periods of the time chart in {@code java.time} (task T140; correction
 * (a) of the user decision DS-07 of 2026-12-08, inventory divergence DV-100):
 * the period of an instant is the calendar period of the scale that holds it
 * in the time zone of the chart, daylight saving time included — the day of a
 * zone that skips or repeats an hour lasts 23 or 25 hours, and the two hours
 * of a repeated wall-clock hour are two periods.
 *
 * <p>
 * The legacy chart groups by the raw offset of the time zone of the JVM,
 * without daylight saving time, and corrupts the hours east of UTC
 * ({@code DateUtil.java:57,82-85}: {@code time % 24 * 3600000}); its periods
 * equal these only in a zone of fixed offset west of UTC or at UTC, with the
 * JVM and the chart in that zone. A changed zone of the chart groups again
 * here; the legacy only labels again.
 *
 * <p>
 * The periods: Second, Minute and Hour truncate the wall-clock time of the
 * zone ({@link ZonedDateTime#truncatedTo}: in a repeated hour the offset of
 * the instant stays, in a skipped one the start moves forward); Day, Week,
 * Month, Quarter and Year start at the first instant of their first day in the
 * zone ({@link LocalDate#atStartOfDay(ZoneId)}), the week on the first day of
 * the week of the locale of the chart (the legacy {@code Week} of JFreeChart
 * takes it from the {@code Calendar} of the default locale) and the quarter in
 * January, April, July or October. The calendar is the proleptic Gregorian one
 * of {@code java.time}.
 *
 * <p>
 * Instances are immutable and thread-safe.
 */
public final class PeriodMath {

    /** What {@link #parseIndexStamp} gives for a value that is not a time stamp of the index. */
    public static final long NOT_A_STAMP = Long.MIN_VALUE;

    /**
     * The first instant of the Gregorian calendar of {@code java.util}
     * (1582-10-15T00:00:00Z, {@link GregorianCalendar#getGregorianChange()}):
     * the engine writes the dates of the index with a {@code SimpleDateFormat}
     * (or the {@code Calendar} of Tika), whose calendar is Julian before it.
     */
    static final long GREGORIAN_START_MILLIS = -12_219_292_800_000L;

    private static final long SECOND_MILLIS = 1000L;
    private static final long DAY_MILLIS = 86_400_000L;

    private final TimePeriodUnit unit;
    private final ZoneId zone;
    private final DayOfWeek firstDayOfWeek;

    /**
     * @param unit           the scale
     * @param zone           the time zone of the chart
     * @param firstDayOfWeek the first day of the week of the chart
     */
    public PeriodMath(TimePeriodUnit unit, ZoneId zone, DayOfWeek firstDayOfWeek) {
        this.unit = Objects.requireNonNull(unit, "unit");
        this.zone = Objects.requireNonNull(zone, "zone");
        this.firstDayOfWeek = Objects.requireNonNull(firstDayOfWeek, "firstDayOfWeek");
    }

    /** The periods of {@code unit} in {@code zone}, with the weeks of {@code locale}. */
    public static PeriodMath of(TimePeriodUnit unit, ZoneId zone, Locale locale) {
        return new PeriodMath(unit, zone, firstDayOfWeek(locale));
    }

    /**
     * The first day of the week of {@code locale} ({@link WeekFields}), as the
     * {@code Calendar} of the legacy weeks takes it from the locale: Sunday in
     * pt-BR and en-US, Monday in most of Europe.
     */
    public static DayOfWeek firstDayOfWeek(Locale locale) {
        return WeekFields.of(locale).getFirstDayOfWeek();
    }

    public TimePeriodUnit unit() {
        return unit;
    }

    public ZoneId zone() {
        return zone;
    }

    public DayOfWeek firstDayOfWeek() {
        return firstDayOfWeek;
    }

    /**
     * The start of the period that holds the instant {@code epochMillis}, in
     * milliseconds since the epoch.
     */
    public long floor(long epochMillis) {
        Instant instant = Instant.ofEpochMilli(epochMillis);
        switch (unit) {
            case SECOND:
                return instant.atZone(zone).truncatedTo(ChronoUnit.SECONDS).toInstant().toEpochMilli();
            case MINUTE:
                return instant.atZone(zone).truncatedTo(ChronoUnit.MINUTES).toInstant().toEpochMilli();
            case HOUR:
                return instant.atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli();
            default:
                return firstDayOf(LocalDate.ofInstant(instant, zone)).atStartOfDay(zone).toInstant().toEpochMilli();
        }
    }

    /**
     * The start of the period after the one that starts at
     * {@code periodStart}, a value of {@link #floor}.
     */
    public long next(long periodStart) {
        switch (unit) {
            case SECOND:
            case MINUTE:
            case HOUR:
                // a period of a clock change can be shorter than the scale: the
                // first start after periodStart, one length on, else further
                long step = unit.nominalMillis();
                long candidate = floor(periodStart + step);
                while (candidate <= periodStart) {
                    step += unit.nominalMillis();
                    candidate = floor(periodStart + step);
                }
                return candidate;
            default:
                LocalDate first = LocalDate.ofInstant(Instant.ofEpochMilli(periodStart), zone);
                LocalDate following = switch (unit) {
                    case DAY -> first.plusDays(1);
                    case WEEK -> first.plusWeeks(1);
                    case MONTH -> first.plusMonths(1);
                    case QUARTER -> first.plusMonths(3);
                    default -> first.plusYears(1);
                };
                return firstDayOf(following).atStartOfDay(zone).toInstant().toEpochMilli();
        }
    }

    /**
     * The last millisecond of the period that starts at {@code periodStart}
     * (the end of a legacy {@code RegularTimePeriod},
     * {@code getLastMillisecond}).
     */
    public long lastMillisecond(long periodStart) {
        return next(periodStart) - 1;
    }

    /** The wall-clock date and time of {@code epochMillis} in the zone of the chart. */
    public ZonedDateTime zoned(long epochMillis) {
        return Instant.ofEpochMilli(epochMillis).atZone(zone);
    }

    /** The first day of the period of the date scales that holds {@code date}. */
    private LocalDate firstDayOf(LocalDate date) {
        return switch (unit) {
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(firstDayOfWeek));
            case MONTH -> date.withDayOfMonth(1);
            case QUARTER -> LocalDate.of(date.getYear(), (date.getMonthValue() - 1) / 3 * 3 + 1, 1);
            case YEAR -> date.withDayOfYear(1);
            default -> date;
        };
    }

    // ------------------------------------------------------------------
    // the time stamps of the index

    /**
     * The instant of a time stamp of the index, in milliseconds since the
     * epoch, or {@link #NOT_A_STAMP}. The engine indexes the dates as UTC
     * text, {@code yyyy-MM-dd'T'HH:mm:ss'Z'} ({@code DateUtil.dateToString},
     * Tika {@code DateUtils.formatDate}); this reads that layout with a year of
     * four or more digits and, for robustness, an optional fraction of a
     * second, in the calendar the engine wrote it with: the one of
     * {@code java.util}, Julian before 15 October 1582 (a date of year 1, as
     * the minimum date of .NET, is the instant {@code java.util} gives it, two
     * days before the proleptic Gregorian one of {@code java.time}). The empty
     * value (an item without that date) and any other text is not a time
     * stamp. The legacy reads the fields at fixed positions without checking
     * them, into a {@code java.util.Date} ({@code DateUtil.java:59-69,75-92}),
     * which is the same for every value of that layout with a year of four
     * digits.
     */
    public static long parseIndexStamp(byte[] bytes, int offset, int length) {
        int end = offset + length;
        int i = offset;
        int year = 0;
        int yearDigits = 0;
        while (i < end && isDigit(bytes[i]) && yearDigits < 9) {
            year = year * 10 + (bytes[i++] - '0');
            yearDigits++;
        }
        // year digits, then -MM-ddTHH:mm:ss and Z: 15 bytes at least
        if (yearDigits < 4 || end - i < 16 || bytes[i] != '-' || bytes[i + 3] != '-' || bytes[i + 6] != 'T'
                || bytes[i + 9] != ':' || bytes[i + 12] != ':') {
            return NOT_A_STAMP;
        }
        int month = twoDigits(bytes, i + 1);
        int day = twoDigits(bytes, i + 4);
        int hour = twoDigits(bytes, i + 7);
        int minute = twoDigits(bytes, i + 10);
        int second = twoDigits(bytes, i + 13);
        if (month < 1 || month > 12 || day < 1 || hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0
                || second > 59) {
            return NOT_A_STAMP;
        }
        i += 15;
        int millis = 0;
        if (bytes[i] == '.') {
            i++;
            int fractionDigits = 0;
            while (i < end && isDigit(bytes[i])) {
                if (fractionDigits < 3) {
                    millis = millis * 10 + (bytes[i] - '0');
                }
                fractionDigits++;
                i++;
            }
            if (fractionDigits == 0) {
                return NOT_A_STAMP;
            }
            for (int digits = fractionDigits; digits < 3; digits++) {
                millis *= 10;
            }
        }
        if (i != end - 1 || bytes[i] != 'Z') {
            return NOT_A_STAMP;
        }
        if (year < 1582 || (year == 1582 && (month < 10 || (month == 10 && day < 15)))) {
            return julianStamp(year, month, day, hour, minute, second, millis);
        }
        try {
            long epochDay = LocalDate.of(year, month, day).toEpochDay();
            long seconds = Math.addExact(Math.multiplyExact(epochDay, DAY_MILLIS / SECOND_MILLIS),
                    hour * 3600L + minute * 60L + second);
            return Math.addExact(Math.multiplyExact(seconds, SECOND_MILLIS), millis);
        } catch (DateTimeException | ArithmeticException e) {
            // an invalid day of the month, or beyond the instants of a long
            return NOT_A_STAMP;
        }
    }

    /** A date before the Gregorian reform, in the calendar of {@code java.util}, as the engine wrote it. */
    private static long julianStamp(int year, int month, int day, int hour, int minute, int second, int millis) {
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.ROOT);
        calendar.clear();
        calendar.setLenient(false);
        calendar.set(year, month - 1, day, hour, minute, second);
        calendar.set(Calendar.MILLISECOND, millis);
        try {
            return calendar.getTimeInMillis();
        } catch (IllegalArgumentException e) {
            // a field out of its range (the year 0, a day of the month that does not exist)
            return NOT_A_STAMP;
        }
    }

    /** {@link #parseIndexStamp(byte[], int, int)} of a whole string. */
    public static long parseIndexStamp(String stamp) {
        if (stamp == null) {
            return NOT_A_STAMP;
        }
        byte[] bytes = stamp.getBytes(StandardCharsets.US_ASCII);
        return parseIndexStamp(bytes, 0, bytes.length);
    }

    private static boolean isDigit(byte b) {
        return b >= '0' && b <= '9';
    }

    /** The number of two digits at {@code at}, or -1. */
    private static int twoDigits(byte[] bytes, int at) {
        byte high = bytes[at];
        byte low = bytes[at + 1];
        if (!isDigit(high) || !isDigit(low)) {
            return -1;
        }
        return (high - '0') * 10 + (low - '0');
    }
}
