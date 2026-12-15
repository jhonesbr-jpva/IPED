package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;

import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.utils.DateUtil;

/**
 * Task T140 (correction (a) of the user decision DS-07 of 2026-12-08,
 * divergence DV-100): the periods of the time chart in {@code java.time}, in
 * the time zone of the chart, with daylight saving time. The documented cases
 * of a clock change:
 * <ul>
 * <li>Europe/Berlin, 2021-03-28: the clocks go from 02:00 to 03:00 (01:00 UTC);
 * the hour 02 does not exist, so the hour 01 is followed by the hour 03, and
 * the day lasts 23 hours;</li>
 * <li>Europe/Berlin, 2021-10-31: the clocks go back from 03:00 to 02:00
 * (01:00 UTC); the hour 02 happens twice, as two periods of an hour each, and
 * the day lasts 25 hours;</li>
 * <li>America/Sao_Paulo, 2018-11-04: daylight saving time started at midnight
 * (03:00 UTC), so the day starts at 01:00 local and lasts 23 hours;</li>
 * <li>America/Sao_Paulo, 2019-02-17: it ended at midnight (02:00 UTC), when
 * the clocks went back to 23:00 of the 16th, which lasts 25 hours with its
 * hour 23 twice; the zone has had no clock change since 2019.</li>
 * </ul>
 * The legacy groups by the raw offset of the time zone of the JVM, without
 * those changes, and corrupts the hours east of UTC
 * ({@code DateUtil.java:57,82-85}): here an hour east of UTC that crosses
 * midnight is the right one. A new zone groups again. Also the reading of the
 * time stamps of the index ({@link PeriodMath#parseIndexStamp}).
 */
class PeriodMathTest {

    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

    private static long at(String offsetDateTime) {
        return OffsetDateTime.parse(offsetDateTime).toInstant().toEpochMilli();
    }

    private static PeriodMath math(TimePeriodUnit unit, ZoneId zone) {
        return new PeriodMath(unit, zone, DayOfWeek.SUNDAY);
    }

    @Test
    void theScalesStartAtTheirCalendarPeriodsInUtc() {
        long t = at("2021-08-18T13:47:29.512Z");
        assertEquals(at("2021-08-18T13:47:29Z"), math(TimePeriodUnit.SECOND, UTC).floor(t));
        assertEquals(at("2021-08-18T13:47:00Z"), math(TimePeriodUnit.MINUTE, UTC).floor(t));
        assertEquals(at("2021-08-18T13:00:00Z"), math(TimePeriodUnit.HOUR, UTC).floor(t));
        assertEquals(at("2021-08-18T00:00:00Z"), math(TimePeriodUnit.DAY, UTC).floor(t));
        // 2021-08-18 is a Wednesday: the week of Sunday the 15th, or of Monday the 16th
        assertEquals(at("2021-08-15T00:00:00Z"), math(TimePeriodUnit.WEEK, UTC).floor(t));
        assertEquals(at("2021-08-16T00:00:00Z"), new PeriodMath(TimePeriodUnit.WEEK, UTC, DayOfWeek.MONDAY).floor(t));
        assertEquals(at("2021-08-01T00:00:00Z"), math(TimePeriodUnit.MONTH, UTC).floor(t));
        assertEquals(at("2021-07-01T00:00:00Z"), math(TimePeriodUnit.QUARTER, UTC).floor(t));
        assertEquals(at("2021-01-01T00:00:00Z"), math(TimePeriodUnit.YEAR, UTC).floor(t));

        assertEquals(at("2021-08-18T13:47:30Z"), math(TimePeriodUnit.SECOND, UTC).next(at("2021-08-18T13:47:29Z")));
        assertEquals(at("2021-08-22T00:00:00Z"), math(TimePeriodUnit.WEEK, UTC).next(at("2021-08-15T00:00:00Z")));
        assertEquals(at("2021-10-01T00:00:00Z"), math(TimePeriodUnit.QUARTER, UTC).next(at("2021-07-01T00:00:00Z")));
        assertEquals(at("2022-01-01T00:00:00Z"), math(TimePeriodUnit.YEAR, UTC).next(at("2021-01-01T00:00:00Z")));
        assertEquals(at("2021-08-31T23:59:59.999Z"),
                math(TimePeriodUnit.MONTH, UTC).lastMillisecond(at("2021-08-01T00:00:00Z")));
    }

    @Test
    void theWeekStartsOnTheFirstDayOfTheWeekOfTheLocale() {
        assertEquals(DayOfWeek.SUNDAY, PeriodMath.firstDayOfWeek(Locale.forLanguageTag("pt-BR")));
        assertEquals(DayOfWeek.SUNDAY, PeriodMath.firstDayOfWeek(Locale.US));
        assertEquals(DayOfWeek.MONDAY, PeriodMath.firstDayOfWeek(Locale.GERMANY));
        // a week across the new year: Friday 2021-01-01 is in the week of Sunday 2020-12-27
        assertEquals(at("2020-12-27T00:00:00Z"),
                PeriodMath.of(TimePeriodUnit.WEEK, UTC, Locale.US).floor(at("2021-01-01T10:00:00Z")));
        assertEquals(at("2020-12-28T00:00:00Z"),
                PeriodMath.of(TimePeriodUnit.WEEK, UTC, Locale.GERMANY).floor(at("2021-01-01T10:00:00Z")));
    }

    /** Berlin, 2021-03-28: the hour 02 does not exist, and the day lasts 23 hours. */
    @Test
    void theHourSkippedInSpringAndItsShortDay() {
        PeriodMath hours = math(TimePeriodUnit.HOUR, BERLIN);
        long one = at("2021-03-28T01:00:00+01:00");
        long three = at("2021-03-28T03:00:00+02:00");
        assertEquals(one, hours.floor(at("2021-03-28T01:59:59.999+01:00")));
        assertEquals(three, hours.floor(at("2021-03-28T03:00:00+02:00")));
        assertEquals(three, hours.next(one), "the hour 01 is followed by the hour 03");
        assertEquals(Duration.ofHours(1).toMillis(), three - one);

        PeriodMath days = math(TimePeriodUnit.DAY, BERLIN);
        long day = days.floor(at("2021-03-28T12:00:00+02:00"));
        assertEquals(at("2021-03-28T00:00:00+01:00"), day);
        assertEquals(Duration.ofHours(23).toMillis(), days.next(day) - day, "the day of the change lasts 23 hours");
    }

    /** Berlin, 2021-10-31: the hour 02 happens twice, as two periods, and the day lasts 25 hours. */
    @Test
    void theHourRepeatedInAutumnIsTwoPeriodsAndItsLongDay() {
        PeriodMath hours = math(TimePeriodUnit.HOUR, BERLIN);
        long first = at("2021-10-31T02:00:00+02:00");
        long second = at("2021-10-31T02:00:00+01:00");
        assertEquals(first, hours.floor(at("2021-10-31T02:30:00+02:00")));
        assertEquals(second, hours.floor(at("2021-10-31T02:30:00+01:00")));
        assertNotEquals(first, second, "the two hours 02 are two periods");
        assertEquals(second, hours.next(first));
        assertEquals(at("2021-10-31T03:00:00+01:00"), hours.next(second));

        PeriodMath days = math(TimePeriodUnit.DAY, BERLIN);
        long day = days.floor(at("2021-10-31T12:00:00+01:00"));
        assertEquals(Duration.ofHours(25).toMillis(), days.next(day) - day, "the day of the change lasts 25 hours");
        // the month of October 2021 in Berlin: 31 days and one hour
        PeriodMath months = math(TimePeriodUnit.MONTH, BERLIN);
        long october = months.floor(at("2021-10-15T12:00:00+02:00"));
        assertEquals(at("2021-10-01T00:00:00+02:00"), october);
        assertEquals(at("2021-11-01T00:00:00+01:00"), months.next(october));
    }

    /** Sao Paulo, 2018-11-04: daylight saving time started at midnight, so the day starts at 01:00. */
    @Test
    void aDayWhoseMidnightIsSkippedStartsAtOneOClock() {
        PeriodMath days = math(TimePeriodUnit.DAY, SAO_PAULO);
        long day = days.floor(at("2018-11-04T10:00:00-02:00"));
        assertEquals(at("2018-11-04T01:00:00-02:00"), day);
        assertEquals(at("2018-11-04T03:00:00Z"), day);
        // the last instant of the 3rd, 02:59:59 UTC, is still in the 3rd
        assertEquals(at("2018-11-03T00:00:00-03:00"), days.floor(at("2018-11-04T02:59:59Z")));
        assertEquals(day, days.next(at("2018-11-03T00:00:00-03:00")));
        assertEquals(Duration.ofHours(23).toMillis(), days.next(day) - day);
        // the week of Sunday the 4th starts at 01:00 too
        assertEquals(day, math(TimePeriodUnit.WEEK, SAO_PAULO).floor(at("2018-11-07T12:00:00-02:00")));
    }

    /** Sao Paulo, 2019-02-17: the clocks went back to 23:00 of the 16th, which lasts 25 hours. */
    @Test
    void aDayWhoseLastHourRepeatsLastsTwentyFiveHours() {
        PeriodMath days = math(TimePeriodUnit.DAY, SAO_PAULO);
        long sixteenth = at("2019-02-16T00:00:00-02:00");
        assertEquals(sixteenth, days.floor(at("2019-02-16T23:30:00-02:00")));
        assertEquals(sixteenth, days.floor(at("2019-02-16T23:30:00-03:00")), "the second hour 23 is still the 16th");
        assertEquals(at("2019-02-17T00:00:00-03:00"), days.next(sixteenth));
        assertEquals(Duration.ofHours(25).toMillis(), days.next(sixteenth) - sixteenth);

        PeriodMath hours = math(TimePeriodUnit.HOUR, SAO_PAULO);
        assertEquals(at("2019-02-16T23:00:00-02:00"), hours.floor(at("2019-02-16T23:59:59-02:00")));
        assertEquals(at("2019-02-16T23:00:00-03:00"), hours.floor(at("2019-02-16T23:00:00-03:00")));
        assertEquals(at("2019-02-16T23:00:00-03:00"), hours.next(at("2019-02-16T23:00:00-02:00")));
    }

    /**
     * East of UTC the hour is the right one also when the local time crosses
     * midnight: 22:00:01 UTC is 01:00:01 of the next day at UTC+3. The legacy
     * reads it as {@code (time % 24) * 3600000} past midnight
     * ({@code DateUtil.java:84-85}), 90001000 % 24 = 16, the hour 16.
     */
    @Test
    void theHoursEastOfUtcAreRight() {
        ZoneId plusThree = ZoneId.of("Etc/GMT-3");
        long t = at("2021-01-01T22:00:01Z");
        assertEquals(at("2021-01-02T01:00:00+03:00"), math(TimePeriodUnit.HOUR, plusThree).floor(t));
        assertEquals(at("2021-01-02T00:00:00+03:00"), math(TimePeriodUnit.DAY, plusThree).floor(t));
        assertEquals(16, (int) ((22L * 3600000 + 1000 + 3L * 3600000) % 24), "the legacy hour of this instant");
    }

    /** A new zone groups again: an instant of the first hours of a day in UTC is the day before west of it. */
    @Test
    void anotherZoneGroupsAgain() {
        long t = at("2021-01-01T02:00:00Z");
        assertEquals(at("2021-01-01T00:00:00Z"), math(TimePeriodUnit.DAY, UTC).floor(t));
        assertEquals(at("2020-12-31T00:00:00-03:00"), math(TimePeriodUnit.DAY, SAO_PAULO).floor(t));
        assertEquals(at("2020-01-01T00:00:00-03:00"), math(TimePeriodUnit.YEAR, SAO_PAULO).floor(t));
        assertEquals(at("2021-01-01T00:00:00+01:00"), math(TimePeriodUnit.YEAR, BERLIN).floor(t));
    }

    /**
     * For random instants from 1583 to 2100, in many zones and every scale:
     * the period holds the instant, a period start is its own period, the
     * next period starts right after the last millisecond of this one, and the
     * period is the one plain {@code java.time} gives (the wall clock truncated
     * for the clock scales, the first day of the period at its start of day for
     * the date scales).
     */
    @Test
    void periodsHoldTheirInstantsAndFollowEachOther() {
        SplittableRandom random = new SplittableRandom(20261215);
        List<ZoneId> zones = List.of(UTC, BERLIN, SAO_PAULO, ZoneId.of("Etc/GMT+3"), ZoneId.of("Etc/GMT-3"),
                ZoneId.of("Asia/Kolkata"), ZoneId.of("Australia/Lord_Howe"), ZoneId.of("America/New_York"),
                ZoneId.of("Pacific/Chatham"), ZoneId.of("Asia/Kathmandu"));
        long from = at("1583-01-01T00:00:00Z");
        long to = at("2100-01-01T00:00:00Z");
        int checked = 0;
        for (ZoneId zone : zones) {
            for (TimePeriodUnit unit : TimePeriodUnit.values()) {
                PeriodMath math = new PeriodMath(unit, zone, DayOfWeek.MONDAY);
                for (int i = 0; i < 400; i++) {
                    long t = random.nextLong(from, to);
                    long start = math.floor(t);
                    long next = math.next(start);
                    assertTrue(start <= t && t < next, unit + " " + zone + " " + Instant.ofEpochMilli(t));
                    assertEquals(start, math.floor(start), "a start is its own period");
                    assertEquals(next, math.floor(next), "the next start is a period start");
                    assertEquals(plainPeriod(unit, zone, t), start, unit + " " + zone + " " + Instant.ofEpochMilli(t));
                    checked++;
                }
            }
        }
        assertEquals(zones.size() * TimePeriodUnit.values().length * 400, checked);
    }

    /** The period of {@code t} by plain {@code java.time}, the weeks on Monday. */
    private static long plainPeriod(TimePeriodUnit unit, ZoneId zone, long t) {
        ZonedDateTime zoned = Instant.ofEpochMilli(t).atZone(zone);
        LocalDate date = zoned.toLocalDate();
        ZonedDateTime start = switch (unit) {
            case SECOND -> zoned.truncatedTo(ChronoUnit.SECONDS);
            case MINUTE -> zoned.truncatedTo(ChronoUnit.MINUTES);
            case HOUR -> zoned.truncatedTo(ChronoUnit.HOURS);
            case DAY -> date.atStartOfDay(zone);
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone);
            case MONTH -> date.withDayOfMonth(1).atStartOfDay(zone);
            case QUARTER -> date.withMonth(date.getMonth().firstMonthOfQuarter().getValue()).withDayOfMonth(1)
                    .atStartOfDay(zone);
            case YEAR -> date.withDayOfYear(1).atStartOfDay(zone);
        };
        return start.toInstant().toEpochMilli();
    }

    @Test
    void timeStampsOfTheIndexAreRead() throws ParseException {
        assertEquals(at("2021-03-28T01:30:00Z"), PeriodMath.parseIndexStamp("2021-03-28T01:30:00Z"));
        assertEquals(at("1601-01-01T00:00:00Z"), PeriodMath.parseIndexStamp("1601-01-01T00:00:00Z"));
        assertEquals(at("1969-12-31T23:59:59Z"), PeriodMath.parseIndexStamp("1969-12-31T23:59:59Z"));
        // before 1582-10-15 the engine writes the Julian date of java.util: it is read back so
        assertEquals(DateUtil.stringToDate("0001-01-01T00:00:00Z").getTime(),
                PeriodMath.parseIndexStamp("0001-01-01T00:00:00Z"));
        assertEquals(at("0000-12-30T00:00:00Z"), PeriodMath.parseIndexStamp("0001-01-01T00:00:00Z"),
                "Julian 0001-01-01 is the proleptic Gregorian 0000-12-30");
        assertEquals(DateUtil.stringToDate("1500-03-01T12:00:00Z").getTime(),
                PeriodMath.parseIndexStamp("1500-03-01T12:00:00Z"));
        assertEquals(at("1582-10-15T00:00:00Z"), PeriodMath.parseIndexStamp("1582-10-15T00:00:00Z"),
                "the first Gregorian day");
        assertEquals(at("1582-10-14T23:59:59Z"), PeriodMath.parseIndexStamp("1582-10-04T23:59:59Z"),
                "the last Julian second is the one before it");
        assertEquals(LocalDateTime.of(12021, 1, 2, 3, 4, 5).toInstant(ZoneOffset.UTC).toEpochMilli(),
                PeriodMath.parseIndexStamp("12021-01-02T03:04:05Z"), "a year of five digits, without a sign");
        assertEquals(at("2021-03-28T01:30:00.125Z"), PeriodMath.parseIndexStamp("2021-03-28T01:30:00.125Z"));
        assertEquals(at("2021-03-28T01:30:00.500Z"), PeriodMath.parseIndexStamp("2021-03-28T01:30:00.5Z"));
        for (String notAStamp : new String[] { "", "2021-03-28", "2021-02-30T00:00:00Z", "2021-13-01T00:00:00Z",
                "2021-03-28T24:00:00Z", "2021-03-28T01:30:00", "2021-03-28T01:30:00+01:00", "21-03-28T01:30:00Z",
                "2021-03-28 01:30:00Z", "2021-03-28T01:30:00.Z", "abcd-03-28T01:30:00Z" }) {
            assertEquals(PeriodMath.NOT_A_STAMP, PeriodMath.parseIndexStamp(notAStamp), notAStamp);
        }
        byte[] padded = "xx2021-03-28T01:30:00Zyy".getBytes(StandardCharsets.US_ASCII);
        assertEquals(at("2021-03-28T01:30:00Z"), PeriodMath.parseIndexStamp(padded, 2, 20), "an offset in a buffer");
    }
}
