package iped.rcp.core.timeline;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;

/**
 * The rules of the zoom of the time chart (task T140, inventory TL-01): the
 * limits of each scale and the switch of scale the legacy chart offers when a
 * zoom goes past them, which the user confirms. Pure functions of the scale,
 * the ranges and the width of the plot; the SWT view of task T141 asks the
 * confirmation and applies the answer.
 *
 * <ul>
 * <li>{@link #zoom}: the legacy {@code IpedDateAxis.canZoom}
 * ({@code IpedDateAxis.java:494-560}) — a zoom in refused at three bars or at
 * the narrowest range of the scale offers the finer scale, a zoom out refused
 * past the widest range of Hour, Minute and Second or at bars of two pixels
 * offers the coarser one;</li>
 * <li>{@link #chooseScale}: a scale chosen in the menu of the axis
 * ({@code TimePeriodSelectionPopupMenu.java:187-240});</li>
 * <li>{@link #coarsestFor}: the scale that shows a range given to the chart
 * ({@code IpedDateAxis.bestGranularityForRange}, {@code IpedDateAxis.java:431-443});</li>
 * <li>{@link #clamp} and {@link #withMargin}: the bounds of the axis
 * ({@code IpedDateAxis.java:368-381,426-430}).</li>
 * </ul>
 */
public final class ZoomRules {

    /** Bars this narrow (pixels) or narrower refuse a zoom out (legacy {@code minBarSizeInPixels}). */
    public static final double MIN_BAR_PIXELS = 2;

    /** The message of the legacy dialog that offers a finer scale. */
    public static final String ZOOM_IN_MESSAGE = "TimeLineGraph.visibleZoominForGranularity";

    /** The message of the legacy dialog that offers a coarser scale. */
    public static final String ZOOM_OUT_MESSAGE = "TimeLineGraph.visibleZoomoutForGranularity";

    /** The message of the legacy dialog of a scale chosen over a range too wide for it. */
    public static final String RANGE_TOO_WIDE_MESSAGE = "TimeLineGraph.visibleRangeToGreat";

    private ZoomRules() {
    }

    /** What a zoom does. */
    public enum Verdict {
        /** the zoom goes on in the scale */
        ALLOW,
        /** the zoom does not happen */
        REFUSE,
        /** the zoom goes on in another scale, if the user confirms the switch */
        CONFIRM_SWITCH
    }

    /**
     * The answer to a zoom.
     *
     * @param verdict    what the zoom does
     * @param switchTo   the scale to confirm ({@link Verdict#CONFIRM_SWITCH}),
     *                   else {@code null}
     * @param messageKey the catalog key of the question
     *                   ({@link #ZOOM_IN_MESSAGE}, {@link #ZOOM_OUT_MESSAGE};
     *                   its arguments the names of the scale and of
     *                   {@code switchTo}), else {@code null}
     */
    public record Decision(Verdict verdict, TimePeriodUnit switchTo, String messageKey) {

        static final Decision ALLOWED = new Decision(Verdict.ALLOW, null, null);
        static final Decision REFUSED = new Decision(Verdict.REFUSE, null, null);

        /** Whether the user is asked to confirm a switch of scale. */
        public boolean needsConfirmation() {
            return verdict == Verdict.CONFIRM_SWITCH;
        }
    }

    /**
     * The answer to a zoom of the chart from a visible range of
     * {@code currentRange} milliseconds to one of {@code newRange}, in a plot
     * {@code plotWidth} pixels wide, in {@code unit} (legacy
     * {@code IpedDateAxis.canZoom}). The legacy reads the bar size in pixels
     * under the mapping of the current range, so it is the width of a period
     * in the current range, and the zoom in stops when the new range holds
     * three periods or fewer. A pan (the same size) is always allowed.
     */
    public static Decision zoom(TimePeriodUnit unit, double currentRange, double newRange, double plotWidth) {
        Objects.requireNonNull(unit, "unit");
        boolean zoomIn = newRange < currentRange;
        boolean zoomOut = newRange > currentRange;
        // the bar size of the scale in the current range, and the width the new
        // range takes in the current one, in pixels (legacy java2dupper - java2dlower)
        double barPixels = plotWidth / currentRange * unit.nominalMillis();
        double newRangePixels = plotWidth * newRange / currentRange;
        boolean allowed = true;
        if (unit.hasRangeLimits()) {
            if (zoomOut && (newRange > unit.maxRangeMillis() || barPixels <= MIN_BAR_PIXELS)) {
                allowed = false;
            }
            if (zoomIn && (newRange < unit.minRangeMillis() || barPixels >= newRangePixels / 3)) {
                allowed = false;
            }
        } else if (zoomIn && barPixels >= newRangePixels / 3) {
            allowed = false;
        }
        if (allowed) {
            return Decision.ALLOWED;
        }
        if (zoomIn) {
            TimePeriodUnit finer = unit.smaller();
            return finer == null ? Decision.REFUSED : new Decision(Verdict.CONFIRM_SWITCH, finer, ZOOM_IN_MESSAGE);
        }
        return new Decision(Verdict.CONFIRM_SWITCH, unit.larger(), ZOOM_OUT_MESSAGE);
    }

    /**
     * What choosing {@code chosen} in the menu of the axis does with the
     * visible range {@code [start, end]} in a plot {@code plotWidth} pixels
     * wide (legacy {@code TimePeriodSelectionPopupMenu.actionPerformed}).
     *
     * @param unit              the scale chosen
     * @param needsConfirmation whether the user confirms it first (the range
     *                          is wider than the scale takes: the question
     *                          {@link #RANGE_TOO_WIDE_MESSAGE}, its arguments
     *                          the name of the scale and the UTC text of
     *                          {@code center}); without the confirmation
     *                          nothing changes
     * @param messageKey        the catalog key of the question, or
     *                          {@code null}
     * @param rangeStart        the new visible range, or {@code null} when it
     *                          stays
     * @param rangeEnd          its end, or {@code null}
     * @param center            the middle of the visible range
     */
    public record ScaleChoice(TimePeriodUnit unit, boolean needsConfirmation, String messageKey, Long rangeStart,
            Long rangeEnd, long center) {
    }

    /** The legacy choice of a scale in the menu (see {@link ScaleChoice}). */
    public static ScaleChoice chooseScale(TimePeriodUnit chosen, long start, long end, double plotWidth) {
        Objects.requireNonNull(chosen, "chosen");
        long rangeSize = end - start;
        long center = start + rangeSize / 2;
        double newBarPixels = plotWidth / rangeSize * chosen.nominalMillis();
        if (chosen.hasRangeLimits() && rangeSize > chosen.maxRangeMillis()) {
            double half = chosen.maxRangeMillis() / 2.0;
            return new ScaleChoice(chosen, true, RANGE_TOO_WIDE_MESSAGE, (long) Math.floor(center - half),
                    (long) Math.ceil(center + half), center);
        }
        if (chosen.hasRangeLimits() && rangeSize < chosen.minRangeMillis()) {
            double half = chosen.minRangeMillis() / 2.0;
            return new ScaleChoice(chosen, false, null, (long) Math.floor(center - half),
                    (long) Math.ceil(center + half), center);
        }
        if (newBarPixels > plotWidth / 3) {
            // a period wider than a third of the plot: one period on each side of the middle
            return new ScaleChoice(chosen, false, null, center - chosen.nominalMillis(),
                    center + chosen.nominalMillis(), center);
        }
        return new ScaleChoice(chosen, false, null, null, null, center);
    }

    /**
     * The scale that shows a range of {@code rangeSize} milliseconds from
     * {@code current}: the coarser scales, one at a time, while the range is
     * wider than the scale takes (legacy {@code bestGranularityForRange}; a
     * scale without limits takes any range).
     */
    public static TimePeriodUnit coarsestFor(TimePeriodUnit current, long rangeSize) {
        TimePeriodUnit unit = current;
        while (unit.hasRangeLimits() && unit.maxRangeMillis() < rangeSize) {
            unit = unit.larger();
        }
        return unit;
    }

    /**
     * The range {@code [start, end]} inside the axis of the legacy chart, from
     * the first instant of 1900 to the last of 9999 in {@code zone} (legacy
     * {@code IpedDateAxis.forceRange}).
     *
     * @return {@code {start, end}} clamped
     */
    public static long[] clamp(long start, long end, ZoneId zone) {
        long min = LocalDateTime.of(1900, 1, 1, 0, 0).atZone(zone).toInstant().toEpochMilli();
        long max = LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_000_000).atZone(zone).toInstant().toEpochMilli();
        return new long[] { Math.max(start, min), Math.min(end, max) };
    }

    /**
     * {@code [start, end]} widened by 2% of its length on each side (legacy
     * {@code IpedDateAxis.putMargin}, the margin of the range that shows the
     * highlights of the table, inventory TL-08).
     */
    public static long[] withMargin(long start, long end) {
        long margin = (end - start) * 2 / 100;
        return new long[] { start - margin, end + margin };
    }
}
