package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.ZoomRules;
import iped.rcp.core.timeline.ZoomRules.Decision;
import iped.rcp.core.timeline.ZoomRules.ScaleChoice;
import iped.rcp.core.timeline.ZoomRules.Verdict;

/**
 * Task T140 (inventory TL-01): the scales of the time chart and the rules of
 * its zoom, against the legacy formulas — {@code ChartTimePeriodConstraint}
 * (sizes and limits), {@code IpedDateAxis.upsize}/{@code downsize} (the order
 * of the scales, {@code IpedDateAxis.java:571-618}), {@code IpedDateAxis.canZoom}
 * ({@code :494-560}, the switch of scale the user confirms),
 * {@code TimePeriodSelectionPopupMenu.actionPerformed} ({@code :187-240}, a scale
 * chosen in the menu), {@code bestGranularityForRange} ({@code :431-443}),
 * {@code forceRange} ({@code :368-381}) and {@code putMargin} ({@code :426-430}).
 */
class ZoomRulesTest {

    private static final long SECOND = 1000L;
    private static final long MINUTE = 60 * SECOND;
    private static final long HOUR = 60 * MINUTE;
    private static final long DAY = 24 * HOUR;

    /** The width of the plot of the tests, in pixels. */
    private static final double WIDTH = 1000;

    @Test
    void theScalesHaveTheLegacySizesLimitsNamesAndOrder() {
        assertEquals(List.of(TimePeriodUnit.YEAR, TimePeriodUnit.QUARTER, TimePeriodUnit.MONTH, TimePeriodUnit.WEEK,
                TimePeriodUnit.DAY, TimePeriodUnit.HOUR, TimePeriodUnit.MINUTE, TimePeriodUnit.SECOND),
                Arrays.asList(TimePeriodUnit.values()));
        assertEquals(TimePeriodUnit.DAY, TimePeriodUnit.DEFAULT, "the legacy chart opens in Day");
        assertEquals(365 * DAY, TimePeriodUnit.YEAR.nominalMillis());
        assertEquals(90 * DAY, TimePeriodUnit.QUARTER.nominalMillis());
        assertEquals(31 * DAY, TimePeriodUnit.MONTH.nominalMillis());
        assertEquals(7 * DAY, TimePeriodUnit.WEEK.nominalMillis());
        assertEquals(DAY, TimePeriodUnit.DAY.nominalMillis());
        assertEquals(HOUR, TimePeriodUnit.HOUR.nominalMillis());
        assertEquals(MINUTE, TimePeriodUnit.MINUTE.nominalMillis());
        assertEquals(SECOND, TimePeriodUnit.SECOND.nominalMillis());

        assertEquals(30 * DAY, TimePeriodUnit.HOUR.maxRangeMillis());
        assertEquals(3 * HOUR, TimePeriodUnit.HOUR.minRangeMillis());
        assertEquals(DAY, TimePeriodUnit.MINUTE.maxRangeMillis());
        assertEquals(3 * MINUTE, TimePeriodUnit.MINUTE.minRangeMillis());
        assertEquals(3 * HOUR, TimePeriodUnit.SECOND.maxRangeMillis());
        assertEquals(3 * SECOND, TimePeriodUnit.SECOND.minRangeMillis());
        for (TimePeriodUnit unit : List.of(TimePeriodUnit.YEAR, TimePeriodUnit.QUARTER, TimePeriodUnit.MONTH,
                TimePeriodUnit.WEEK, TimePeriodUnit.DAY)) {
            assertFalse(unit.hasRangeLimits(), unit.name());
            assertEquals(Long.MAX_VALUE, unit.maxRangeMillis());
            assertEquals(0, unit.minRangeMillis());
            assertFalse(unit.isWindowed());
        }
        assertTrue(TimePeriodUnit.MINUTE.isWindowed() && TimePeriodUnit.SECOND.isWindowed());
        assertFalse(TimePeriodUnit.HOUR.isWindowed());

        // upsize: Second..Day, Month, Quarter, Year; Week and Year go to Year (the legacy else)
        assertEquals(TimePeriodUnit.MINUTE, TimePeriodUnit.SECOND.larger());
        assertEquals(TimePeriodUnit.HOUR, TimePeriodUnit.MINUTE.larger());
        assertEquals(TimePeriodUnit.DAY, TimePeriodUnit.HOUR.larger());
        assertEquals(TimePeriodUnit.MONTH, TimePeriodUnit.DAY.larger(), "Week is not in the legacy chain");
        assertEquals(TimePeriodUnit.QUARTER, TimePeriodUnit.MONTH.larger());
        assertEquals(TimePeriodUnit.YEAR, TimePeriodUnit.QUARTER.larger());
        assertEquals(TimePeriodUnit.YEAR, TimePeriodUnit.WEEK.larger());
        assertEquals(TimePeriodUnit.YEAR, TimePeriodUnit.YEAR.larger());
        // downsize: Year..Month, Day..Second; none after Second; Week goes to Day (DV-131 (c))
        assertEquals(TimePeriodUnit.QUARTER, TimePeriodUnit.YEAR.smaller());
        assertEquals(TimePeriodUnit.MONTH, TimePeriodUnit.QUARTER.smaller());
        assertEquals(TimePeriodUnit.DAY, TimePeriodUnit.MONTH.smaller());
        assertEquals(TimePeriodUnit.DAY, TimePeriodUnit.WEEK.smaller());
        assertEquals(TimePeriodUnit.HOUR, TimePeriodUnit.DAY.smaller());
        assertEquals(TimePeriodUnit.MINUTE, TimePeriodUnit.HOUR.smaller());
        assertEquals(TimePeriodUnit.SECOND, TimePeriodUnit.MINUTE.smaller());
        assertNull(TimePeriodUnit.SECOND.smaller());

        for (TimePeriodUnit unit : TimePeriodUnit.values()) {
            assertEquals("TimeLineGraph." + unit.legacyName(), unit.messageKey());
            assertEquals(unit, TimePeriodUnit.ofLegacyName(unit.legacyName().toUpperCase()));
            String name = Messages.getString(unit.messageKey());
            assertFalse(name.startsWith("!") || name.equals(unit.messageKey()), "catalog name of " + unit);
        }
        assertThrows(IllegalArgumentException.class, () -> TimePeriodUnit.ofLegacyName("Millisecond"));
    }

    @Test
    void aZoomInsideTheLimitsGoesOnAndAPanAlways() {
        assertEquals(Verdict.ALLOW, ZoomRules.zoom(TimePeriodUnit.DAY, 365 * DAY, 30 * DAY, WIDTH).verdict());
        assertEquals(Verdict.ALLOW, ZoomRules.zoom(TimePeriodUnit.DAY, 30 * DAY, 365 * DAY, WIDTH).verdict());
        assertEquals(Verdict.ALLOW, ZoomRules.zoom(TimePeriodUnit.HOUR, 2 * DAY, 10 * HOUR, WIDTH).verdict());
        for (TimePeriodUnit unit : TimePeriodUnit.values()) {
            assertEquals(Verdict.ALLOW, ZoomRules.zoom(unit, 7 * DAY, 7 * DAY, WIDTH).verdict(), "pan in " + unit);
        }
        // the scales without limits zoom out at will
        assertEquals(Verdict.ALLOW, ZoomRules.zoom(TimePeriodUnit.YEAR, 100 * 365 * DAY, 9000 * 365 * DAY, WIDTH)
                .verdict());
    }

    /** A zoom in to three periods or fewer offers the finer scale (the bar a third of the plot). */
    @Test
    void aZoomInToThreePeriodsOffersTheFinerScale() {
        Decision day = ZoomRules.zoom(TimePeriodUnit.DAY, 10 * DAY, 3 * DAY, WIDTH);
        assertEquals(Verdict.CONFIRM_SWITCH, day.verdict());
        assertTrue(day.needsConfirmation());
        assertEquals(TimePeriodUnit.HOUR, day.switchTo());
        assertEquals(ZoomRules.ZOOM_IN_MESSAGE, day.messageKey());
        assertEquals(Verdict.ALLOW, ZoomRules.zoom(TimePeriodUnit.DAY, 10 * DAY, 3 * DAY + 1, WIDTH).verdict());

        Decision year = ZoomRules.zoom(TimePeriodUnit.YEAR, 30 * 365 * DAY, 2 * 365 * DAY, WIDTH);
        assertEquals(TimePeriodUnit.QUARTER, year.switchTo());
        assertEquals(TimePeriodUnit.DAY, ZoomRules.zoom(TimePeriodUnit.MONTH, 12 * 31 * DAY, 60 * DAY, WIDTH)
                .switchTo(), "Month to Day: Week is not in the legacy chain");
        assertEquals(TimePeriodUnit.DAY, ZoomRules.zoom(TimePeriodUnit.WEEK, 20 * 7 * DAY, 14 * DAY, WIDTH)
                .switchTo(), "Week to Day, not the Millisecond of the legacy (DV-131 (c))");
        // the narrowest range of a limited scale
        Decision hour = ZoomRules.zoom(TimePeriodUnit.HOUR, 2 * DAY, 3 * HOUR - 1, WIDTH);
        assertEquals(TimePeriodUnit.MINUTE, hour.switchTo());
        assertEquals(ZoomRules.ZOOM_IN_MESSAGE, hour.messageKey());
        // Second, the finest, refuses without asking
        Decision second = ZoomRules.zoom(TimePeriodUnit.SECOND, HOUR, 2 * SECOND, WIDTH);
        assertEquals(Verdict.REFUSE, second.verdict());
        assertFalse(second.needsConfirmation());
        assertNull(second.switchTo());
    }

    /** A zoom out past the widest range of Hour, Minute or Second, or at bars of two pixels, offers the coarser one. */
    @Test
    void aZoomOutPastTheLimitsOffersTheCoarserScale() {
        Decision hour = ZoomRules.zoom(TimePeriodUnit.HOUR, 10 * DAY, 30 * DAY + 1, WIDTH);
        assertEquals(Verdict.CONFIRM_SWITCH, hour.verdict());
        assertEquals(TimePeriodUnit.DAY, hour.switchTo());
        assertEquals(ZoomRules.ZOOM_OUT_MESSAGE, hour.messageKey());
        assertEquals(Verdict.ALLOW, ZoomRules.zoom(TimePeriodUnit.HOUR, 10 * DAY, 30 * DAY, WIDTH).verdict());
        assertEquals(TimePeriodUnit.HOUR, ZoomRules.zoom(TimePeriodUnit.MINUTE, HOUR, DAY + 1, WIDTH).switchTo());
        assertEquals(TimePeriodUnit.MINUTE, ZoomRules.zoom(TimePeriodUnit.SECOND, HOUR, 3 * HOUR + 1, WIDTH)
                .switchTo());
        // bars of two pixels (1000 px for 500 hours) refuse any zoom out, also inside the widest range
        Decision narrowBars = ZoomRules.zoom(TimePeriodUnit.HOUR, 500 * HOUR, 501 * HOUR, WIDTH);
        assertEquals(TimePeriodUnit.DAY, narrowBars.switchTo());
        assertEquals(Verdict.ALLOW, ZoomRules.zoom(TimePeriodUnit.HOUR, 499 * HOUR, 500 * HOUR, WIDTH).verdict());
    }

    /** A scale chosen in the menu of the axis. */
    @Test
    void aScaleChosenInTheMenu() {
        long start = at("2021-06-10T00:00:00Z");
        // Minute over ten days: the user confirms, then a day around the middle
        ScaleChoice minute = ZoomRules.chooseScale(TimePeriodUnit.MINUTE, start, start + 10 * DAY, WIDTH);
        assertTrue(minute.needsConfirmation());
        assertEquals(ZoomRules.RANGE_TOO_WIDE_MESSAGE, minute.messageKey());
        assertEquals(start + 5 * DAY, minute.center());
        assertEquals(start + 5 * DAY - DAY / 2, minute.rangeStart());
        assertEquals(start + 5 * DAY + DAY / 2, minute.rangeEnd());
        // Hour over an hour: three hours around the middle, without asking
        ScaleChoice hour = ZoomRules.chooseScale(TimePeriodUnit.HOUR, start, start + HOUR, WIDTH);
        assertFalse(hour.needsConfirmation());
        assertEquals(start + HOUR / 2 - 3 * HOUR / 2, hour.rangeStart());
        assertEquals(start + HOUR / 2 + 3 * HOUR / 2, hour.rangeEnd());
        // Year over a day: a period wider than a third of the plot, one period on each side of the middle
        ScaleChoice year = ZoomRules.chooseScale(TimePeriodUnit.YEAR, start, start + DAY, WIDTH);
        assertFalse(year.needsConfirmation());
        assertEquals(start + DAY / 2 - 365 * DAY, year.rangeStart());
        assertEquals(start + DAY / 2 + 365 * DAY, year.rangeEnd());
        // Day over a month: the range stays
        ScaleChoice day = ZoomRules.chooseScale(TimePeriodUnit.DAY, start, start + 30 * DAY, WIDTH);
        assertFalse(day.needsConfirmation());
        assertNull(day.rangeStart());
        assertNull(day.rangeEnd());
        assertEquals(TimePeriodUnit.DAY, day.unit());
    }

    @Test
    void theScaleOfARangeGivenToTheChart() {
        assertEquals(TimePeriodUnit.SECOND, ZoomRules.coarsestFor(TimePeriodUnit.SECOND, HOUR));
        assertEquals(TimePeriodUnit.HOUR, ZoomRules.coarsestFor(TimePeriodUnit.SECOND, 2 * DAY));
        assertEquals(TimePeriodUnit.DAY, ZoomRules.coarsestFor(TimePeriodUnit.MINUTE, 31 * DAY));
        assertEquals(TimePeriodUnit.WEEK, ZoomRules.coarsestFor(TimePeriodUnit.WEEK, 100 * 365 * DAY),
                "a scale without limits takes any range");
    }

    @Test
    void theAxisBoundsAndItsMargin() {
        ZoneId utc = ZoneOffset.UTC;
        long min = at("1900-01-01T00:00:00Z");
        long max = at("9999-12-31T23:59:59.999Z");
        assertArrayEquals(new long[] { min, max }, ZoomRules.clamp(at("1601-01-01T00:00:00Z"), Long.MAX_VALUE, utc));
        long a = at("2021-01-01T00:00:00Z");
        long b = at("2022-01-01T00:00:00Z");
        assertArrayEquals(new long[] { a, b }, ZoomRules.clamp(a, b, utc));
        // in the zone of the chart
        assertEquals(at("1900-01-01T00:00:00+01:00"),
                ZoomRules.clamp(Long.MIN_VALUE, b, ZoneId.of("Etc/GMT-1"))[0]);
        long margin = (b - a) * 2 / 100;
        assertArrayEquals(new long[] { a - margin, b + margin }, ZoomRules.withMargin(a, b));
    }

    private static long at(String offsetDateTime) {
        return OffsetDateTime.parse(offsetDateTime).toInstant().toEpochMilli();
    }
}
