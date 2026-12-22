package iped.rcp.core.timeline;

/**
 * The scales of the time chart of the timeline (task T140, inventory TL-01;
 * FR-012): the legacy {@code TimePeriod} classes the chart offers, Year to
 * Second, Day by default ({@code IpedChartsPanel.java:129-130},
 * {@code TimePeriodSelectionPopupMenu.java:99-163}; the Millisecond of the
 * legacy menu is commented out there), with the sizes and limits of the
 * legacy {@code ChartTimePeriodConstraint} and the order of its
 * {@code upsize}/{@code downsize} ({@code IpedDateAxis.java:571-618}).
 *
 * <p>
 * No toolkit: the SWT view of task T141 and the parity harness read it.
 */
public enum TimePeriodUnit {

    YEAR("Year", 365L * Millis.DAY), QUARTER("Quarter", 90L * Millis.DAY), MONTH("Month", 31L * Millis.DAY),
    WEEK("Week", 7L * Millis.DAY), DAY("Day", Millis.DAY), HOUR("Hour", Millis.HOUR),
    MINUTE("Minute", Millis.MINUTE), SECOND("Second", Millis.SECOND);

    /** The scale of a chart that was just opened (legacy {@code Day.class}). */
    public static final TimePeriodUnit DEFAULT = DAY;

    /** Millisecond lengths, for the constants above. */
    private static final class Millis {
        static final long SECOND = 1000L;
        static final long MINUTE = 60L * SECOND;
        static final long HOUR = 60L * MINUTE;
        static final long DAY = 24L * HOUR;
    }

    private final String legacyName;
    private final long nominalMillis;

    TimePeriodUnit(String legacyName, long nominalMillis) {
        this.legacyName = legacyName;
        this.nominalMillis = nominalMillis;
    }

    /**
     * The simple name of the legacy {@code TimePeriod} class, which names the
     * scale in the catalogs ({@link #messageKey()}) and in the legacy menu
     * commands.
     */
    public String legacyName() {
        return legacyName;
    }

    /**
     * The catalog key of the name of the scale ({@code TimeLineGraph.<name>},
     * legacy {@code DateUtil.getTimePeriodName}).
     */
    public String messageKey() {
        return "TimeLineGraph." + legacyName;
    }

    /**
     * The nominal length of one period, in milliseconds (legacy
     * {@code ChartTimePeriodConstraint.getTimePeriodUnit}: a year of 365 days,
     * a quarter of 90 and a month of 31), which the zoom rules compare with
     * the visible range ({@link ZoomRules}). The periods themselves follow
     * the calendar ({@link PeriodMath}).
     */
    public long nominalMillis() {
        return nominalMillis;
    }

    /**
     * Whether the scale limits the visible range (legacy
     * {@code IpedChartPanel.java:134-149}): Hour, Minute and Second.
     */
    public boolean hasRangeLimits() {
        return this == HOUR || this == MINUTE || this == SECOND;
    }

    /**
     * The widest visible range of the scale, in milliseconds, or
     * {@link Long#MAX_VALUE} for a scale without limits (legacy
     * {@code ChartTimePeriodConstraint}: 30 days for Hour, a day for Minute,
     * 3 hours for Second).
     */
    public long maxRangeMillis() {
        return switch (this) {
            case HOUR -> 30L * Millis.DAY;
            case MINUTE -> Millis.DAY;
            case SECOND -> 3L * Millis.HOUR;
            default -> Long.MAX_VALUE;
        };
    }

    /**
     * The narrowest visible range of the scale, in milliseconds, or 0 for a
     * scale without limits (legacy {@code ChartTimePeriodConstraint}: three
     * periods for Hour, Minute and Second).
     */
    public long minRangeMillis() {
        return hasRangeLimits() ? 3L * nominalMillis : 0L;
    }

    /**
     * Whether the counts of the scale cover a window around the visible range
     * instead of the whole case (task T140: Minute and Second, the windows of
     * the legacy dataset, {@code IpedTimelineDataset.java:274-300,367-381};
     * {@link TimelineAggregator.Window}).
     */
    public boolean isWindowed() {
        return this == MINUTE || this == SECOND;
    }

    /**
     * The next coarser scale (legacy {@code IpedDateAxis.upsize}): Second to
     * Minute to Hour to Day to Month to Quarter to Year; Week and Year go to
     * Year, as the legacy {@code else} branch.
     */
    public TimePeriodUnit larger() {
        return switch (this) {
            case SECOND -> MINUTE;
            case MINUTE -> HOUR;
            case HOUR -> DAY;
            case DAY -> MONTH;
            case MONTH -> QUARTER;
            case QUARTER, WEEK, YEAR -> YEAR;
        };
    }

    /**
     * The next finer scale (legacy {@code IpedDateAxis.downsize}): Year to
     * Quarter to Month to Day to Hour to Minute to Second; none for Second,
     * where the legacy zoom asks nothing. Week goes to Day: the legacy
     * {@code else} branch offers the Millisecond scale, which its chart cannot
     * draw (no time cache of it; inventory divergence DV-131).
     *
     * @return the finer scale, or {@code null} for Second
     */
    public TimePeriodUnit smaller() {
        return switch (this) {
            case YEAR -> QUARTER;
            case QUARTER -> MONTH;
            case MONTH, WEEK -> DAY;
            case DAY -> HOUR;
            case HOUR -> MINUTE;
            case MINUTE -> SECOND;
            case SECOND -> null;
        };
    }

    /**
     * The scale of a legacy name ({@link #legacyName()}), case-insensitive.
     *
     * @throws IllegalArgumentException for an unknown name
     */
    public static TimePeriodUnit ofLegacyName(String name) {
        for (TimePeriodUnit unit : values()) {
            if (unit.legacyName.equalsIgnoreCase(name)) {
                return unit;
            }
        }
        throw new IllegalArgumentException("Unknown time scale: " + name);
    }
}
