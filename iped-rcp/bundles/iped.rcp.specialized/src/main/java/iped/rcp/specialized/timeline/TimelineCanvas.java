package iped.rcp.specialized.timeline;

import java.io.InputStream;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.accessibility.AccessibleAdapter;
import org.eclipse.swt.accessibility.AccessibleEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.graphics.Transform;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Menu;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.LegacyIcons;
import iped.rcp.core.timeline.PeriodMath;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.TimelineAggregator.Counts;
import iped.rcp.core.timeline.TimelineAggregator.Window;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.core.timeline.TimelineState.Interval;
import iped.rcp.core.timeline.ZoomRules;
import iped.rcp.views.common.SwtImageData;

/**
 * The time chart of the timeline in SWT (task T141; inventories TL-01, TL-02,
 * TL-04, TL-06 to TL-09 and TL-12; FR-012/FR-025/FR-031; user decision DS-07
 * of 2026-12-08): stacked bars of the counts of the core
 * ({@link iped.rcp.core.timeline.TimelineAggregator}) by period and event over
 * a calendar date axis with labels in two levels, the axis of the counts, the
 * intervals defined on the chart and the gestures of the legacy
 * {@code IpedChartPanel}.
 *
 * <p>
 * Drawing: the chart is drawn into an image kept until its data, range, size
 * or colors change, and each paint draws that image and then the overlay — the
 * date cursor, the band of an interval or of a zoom being dragged, the tip of
 * the bar under the mouse and the loading animation — on a double-buffered
 * canvas, never in XOR mode (research R16: no {@code GC.setXORMode} on GTK3
 * and Cocoa). The rotated texts go through a {@link Transform}; everything is
 * in points (the scaling of SWT does the monitor zoom). The colors follow the
 * theme: the background and the text of the canvas (the CSS of the theme sets
 * them), a white plot under a light theme, and the series in the default
 * colors of JFreeChart ({@link SeriesPalette}).
 *
 * <p>
 * Gestures (research R16, legacy {@code IpedChartPanel} and
 * {@code IpedTimelineMouseWheelHandler}): the wheel zooms at the mouse, both
 * axes without a modifier, the dates with Shift (or a horizontal wheel), the
 * counts with Ctrl, ten percent a notch, up to four times faster when the
 * notches come within a second, and a notch less than 25 ms after the
 * previous one is dropped; a drag zooms to the dragged dates and to the counts
 * from the base up to the mouse (a drag to the left does nothing); Ctrl+drag
 * pans the dates; Shift+drag defines an interval snapped to the periods
 * (starting inside an interval extends it); any click without a drag, the
 * left one too, opens the menu of what is under it (DS-07(i)). A zoom past
 * the limits of the scale offers another one ({@link ZoomRules}).
 *
 * <p>
 * UI thread.
 */
public final class TimelineCanvas extends Canvas {

    /** SWTBot widget-id data key. */
    static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** The SWTBot id of the chart. */
    public static final String WIDGET_ID = "iped.rcp.specialized.timeline.chart";

    /** The SWTBot id of the button of the menu of the chart. */
    public static final String MENU_BUTTON_ID = "iped.rcp.specialized.timeline.menuButton";

    private static final Logger LOGGER = LoggerFactory.getLogger(TimelineCanvas.class);

    private static final int PAD = 4;
    private static final int TICK = 4;
    private static final int GAP = 2;
    /** The legacy button of the chart shows {@code down.png} at 12 x 12 ({@code IpedChartPanel.java:161-164}). */
    private static final int BUTTON_ICON = 12;
    /** The drag distance that zooms (JFreeChart {@code zoomTriggerDistance}). */
    static final int ZOOM_TRIGGER = 10;
    /** The farthest a click may move and still open a menu. */
    static final int CLICK_TOLERANCE = 2;
    /** Wheel notches closer than this to the previous one are dropped (legacy). */
    private static final int WHEEL_DEDUP_MILLIS = 25;
    /** Notches within this of the previous one accelerate (legacy). */
    private static final int WHEEL_BURST_MILLIS = 1000;
    private static final int WHEEL_MAX_MULTIPLIER = 4;
    private static final double WHEEL_FACTOR = 1.10;
    /** The legacy fill of the intervals, {@code new Color(0, 0, 255, 43)}. */
    private static final int INTERVAL_ALPHA = 43;
    /** The fill of the zoom band of JFreeChart, {@code new Color(0, 0, 255, 63)}. */
    private static final int ZOOM_ALPHA = 63;
    private static final double Y_MARGIN = 0.10;
    private static final double Y_MIN_RANGE = 1.3;
    private static final double BAR_CUT = 0.01;

    private static final RGB BLUE = new RGB(0, 0, 255);
    private static final RGB GRAY = new RGB(128, 128, 128);
    private static final RGB LIGHT_GRID = new RGB(192, 192, 192);
    private static final RGB DARK_GRID = new RGB(80, 80, 80);
    private static final RGB WHITE = new RGB(255, 255, 255);

    /**
     * What asks the user to confirm a switch of scale: a dialog, or, in the
     * SWTBot harness, an answer given in advance (a modal dialog would hold the
     * synthetic event that opened it).
     */
    private static volatile Predicate<String> confirmer;

    private final TimelineSession chart;
    private final TimelineState state;
    private final Map<RGB, Color> colors = new HashMap<>();
    private TimelineActions actions;
    private TimelineMenus menus;
    private Runnable recount = () -> {
    };
    private Runnable highlightsShown = () -> {
    };
    private final Button menuButton;
    private Image menuImage;

    private Counts counts;
    private long[] lasts = new long[0];
    private int[] totals = new int[0];
    private double yTop = Y_MIN_RANGE;
    private boolean loading;
    private String message;
    private long installs;

    private Image buffer;
    private boolean bufferValid;
    private Rectangle plot = new Rectangle(0, 0, 0, 0);
    private int lineHeight;
    private RGB renderedBackground;
    private RGB renderedPlotBackground;
    private RGB renderedText;
    private String axisLabel = "";

    private enum Gesture {
        NONE, INTERVAL, ZOOM, PAN
    }

    private Gesture gesture = Gesture.NONE;
    private int downX;
    private int downY;
    private int downButton;
    private boolean moved;
    private Long intervalStart;
    private Long intervalEnd;
    private int intervalStartX;
    private int zoomX;
    private int zoomY;
    private int panLastX;
    private int mouseX = -1;
    private int mouseY = -1;
    private boolean shiftDown;
    private int hoverAxis;
    private String hoverText;
    private long lastWheel = Long.MIN_VALUE;
    private int wheelMultiplier;
    private int spinnerStep;

    /**
     * @param parent the composite of the chart
     * @param chart  what the chart keeps for the session
     */
    public TimelineCanvas(Composite parent, TimelineSession chart) {
        super(parent, SWT.DOUBLE_BUFFERED | SWT.NO_BACKGROUND);
        this.chart = chart;
        this.state = chart.state();
        setData(SWTBOT_KEY, WIDGET_ID);

        menuButton = new Button(this, SWT.PUSH);
        menuButton.setData(SWTBOT_KEY, MENU_BUTTON_ID);
        menuImage = buttonImage();
        if (menuImage != null) {
            menuButton.setImage(menuImage);
        } else {
            menuButton.setText("\u25BE");
        }
        menuButton.addListener(SWT.Selection, event -> openChartMenu());

        addListener(SWT.Paint, this::paint);
        addListener(SWT.Resize, event -> {
            Point size = menuButton.computeSize(SWT.DEFAULT, SWT.DEFAULT);
            menuButton.setBounds(GAP, GAP, size.x, size.y);
            invalidate();
        });
        addListener(SWT.MouseDown, this::mouseDown);
        addListener(SWT.MouseMove, this::mouseMove);
        addListener(SWT.MouseUp, this::mouseUp);
        addListener(SWT.MouseExit, event -> {
            mouseX = -1;
            mouseY = -1;
            hoverText = null;
            setHoverAxis(0);
            redraw();
        });
        addListener(SWT.MouseVerticalWheel, event -> wheel(event, false));
        addListener(SWT.MouseHorizontalWheel, event -> wheel(event, true));
        addListener(SWT.KeyDown, event -> shift(event, true));
        addListener(SWT.KeyUp, event -> shift(event, false));
        addListener(SWT.MenuDetect, event -> {
            // the mouse opens the menus on its button up; the menu key opens the menu of the plot
            event.doit = false;
            if (event.detail == SWT.MENU_KEYBOARD) {
                Point at = mouseX >= 0 ? new Point(mouseX, mouseY) : new Point(plot.x + plot.width / 2, plot.y + 4);
                openMenuAt(at.x, at.y);
            }
        });
        addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_TAB_NEXT || event.detail == SWT.TRAVERSE_TAB_PREVIOUS) {
                event.doit = true;
            }
        });
        getAccessible().addAccessibleListener(new AccessibleAdapter() {
            @Override
            public void getName(AccessibleEvent e) {
                e.result = Messages.getString("RcpParts.Timeline") + ": " + axisLabel;
            }
        });
        addListener(SWT.Dispose, event -> disposeResources());
    }

    /** The image of the button of the chart: the copy of the legacy {@code down.png} (WS-07, T207), at 12 points. */
    private Image buttonImage() {
        try (InputStream in = LegacyIcons.open(LegacyIcons.UI + "/down.png")) {
            ImageData source = new ImageData(in);
            return new Image(getDisplay(), (org.eclipse.swt.graphics.ImageDataProvider) zoom -> {
                int size = Math.max(1, Math.round(BUTTON_ICON * zoom / 100f));
                return SwtImageData.scaledTo(source, size, size);
            });
        } catch (Exception e) {
            LOGGER.warn("Could not load the icon of the button of the time chart", e);
            return null;
        }
    }

    private void disposeResources() {
        if (menuImage != null) {
            menuImage.dispose();
        }
        if (buffer != null) {
            buffer.dispose();
        }
        for (Color color : colors.values()) {
            color.dispose();
        }
        colors.clear();
        if (menus != null) {
            menus.dispose();
        }
    }

    /** Wires the actions, the menus and what the chart asks of its part: a new count, the highlights of the table. */
    public void wire(TimelineActions actions, TimelineMenus menus, Runnable recount, Runnable highlightsShown) {
        this.actions = actions;
        this.menus = menus;
        this.recount = recount;
        this.highlightsShown = highlightsShown;
    }

    /**
     * Test hook of the SWTBot harness: answers the confirmations of a switch
     * of scale instead of a dialog ({@code null} for the dialog); returns the
     * previous one.
     */
    public static Predicate<String> setConfirmer(Predicate<String> next) {
        Predicate<String> previous = confirmer;
        confirmer = next;
        return previous;
    }

    // ------------------------------------------------------------------
    // data

    /**
     * Shows {@code next}: the bars, the range of the counts from zero to the
     * highest stack plus ten percent (legacy {@code IpedNumberAxis}, rescaled
     * only when the data loads), the first visible range when none is set.
     */
    public void showCounts(Counts next) {
        counts = next;
        PeriodMath math = next.request().periodMath();
        int n = next.periodCount();
        lasts = new long[n];
        totals = new int[n];
        int highest = 0;
        for (int p = 0; p < n; p++) {
            lasts[p] = math.lastMillisecond(next.periodStart(p));
            int total = 0;
            for (int e = 0; e < next.events().size(); e++) {
                total += next.count(p, e);
            }
            totals[p] = total;
            highest = Math.max(highest, total);
        }
        yTop = Math.max(Y_MIN_RANGE, highest * (1 + Y_MARGIN));
        if (state.getVisibleRange() == null) {
            long[] extent = extent();
            if (extent != null) {
                chart.keepFirstRange(extent);
                state.setVisibleRange(extent[0], extent[1]);
            }
        }
        loading = false;
        message = null;
        installs++;
        invalidate();
    }

    /**
     * The whole extent of the counts with the legacy margins of one percent
     * on each side, inside the axis ({@link #axisBounds}), or {@code null}
     * without counts.
     */
    long[] extent() {
        if (counts == null || counts.isEmpty()) {
            return null;
        }
        long first = counts.periodStart(0);
        long last = lasts[lasts.length - 1];
        long margin = Math.max(1, (last - first) / 100);
        long[] bounds = axisBounds();
        return new long[] { Math.max(bounds[0], first - margin), Math.min(bounds[1], last + margin) };
    }

    /**
     * The bounds of the date axis: from the first day of the year 1 to the
     * end of 9999 in the zone of the chart (the legacy axis goes from 1900,
     * {@code IpedDateAxis.forceRange}; the counts of the core keep the dates
     * before 1900 in their true periods, DV-131 (b), and the axis shows them).
     */
    long[] axisBounds() {
        ZoneId zone = state.getZone();
        long min = LocalDate.of(1, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli();
        long max = LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_000_000).atZone(zone).toInstant().toEpochMilli();
        return new long[] { min, max };
    }

    /** Empties the chart, without bars and without text (the case closed; a count failed, task T261). */
    public void clearCounts() {
        counts = null;
        lasts = new long[0];
        totals = new int[0];
        loading = false;
        message = null;
        hoverText = null;
        invalidate();
    }

    public void setLoading(boolean loading) {
        this.loading = loading;
        if (loading) {
            message = null;
            animate();
        }
        redraw();
    }

    /**
     * A message drawn in place of the chart: a text of the catalogs (the
     * warning of insufficient memory, DV-16), never the text of an exception
     * (task T261).
     */
    public void setMessage(String text) {
        message = text;
        loading = false;
        redraw();
    }

    /** The chart must be drawn again (its data, range, colors or state changed). */
    public void invalidate() {
        bufferValid = false;
        if (!isDisposed()) {
            redraw();
        }
    }

    private void animate() {
        if (isDisposed() || !loading) {
            return;
        }
        spinnerStep = (spinnerStep + 1) % 12;
        redraw();
        getDisplay().timerExec(90, this::animate);
    }

    // ------------------------------------------------------------------
    // what the menus ask

    void openIntervalDialog() {
        IntervalDialog dialog = new IntervalDialog(getShell(), state.getIntervals(), state.getZone(),
                state.periodMath());
        dialog.open();
        List<Interval> edited = dialog.getIntervals();
        if (!edited.equals(state.getIntervals())) {
            boolean filtering = state.isApplyFilters();
            state.setIntervals(edited);
            if (filtering) {
                // the legacy dialog edits the live list, which the next listing reads;
                // the slot of the RCP takes it now (DV-132)
                if (!state.hasFilters()) {
                    state.setApplyFilters(false);
                }
                actions.listAgain();
            }
        }
        invalidate();
    }

    /** "Reset zoom" (legacy {@code resetZoom}): the scale Day and the range of the first display. */
    void resetZoom() {
        state.setUnit(TimePeriodUnit.DEFAULT);
        long[] first = chart.firstRange();
        state.setVisibleRange(first == null ? null : first[0], first == null ? null : first[1]);
        recount.run();
    }

    /** A scale chosen in the menu of the date axis (legacy {@code TimePeriodSelectionPopupMenu}). */
    void chooseScale(TimePeriodUnit unit) {
        long[] visible = state.getVisibleRange();
        if (visible == null) {
            state.setUnit(unit);
            recount.run();
            return;
        }
        ZoomRules.ScaleChoice choice = ZoomRules.chooseScale(unit, visible[0], visible[1], Math.max(1, plot.width));
        if (choice.needsConfirmation()) {
            String text = String.format(Messages.getString(choice.messageKey()), scaleName(unit),
                    iped.utils.DateUtil.dateToString(new java.util.Date(choice.center())));
            if (!confirm(text)) {
                return;
            }
        }
        if (choice.rangeStart() != null) {
            setRange(choice.rangeStart(), choice.rangeEnd());
        }
        state.setUnit(unit);
        recount.run();
    }

    /** A time zone chosen in the menu of the date axis: the periods are grouped again (DS-07(a), DV-100). */
    void chooseZone(ZoneId zone) {
        state.setZone(zone);
        recount.run();
    }

    boolean isShowTableHighlights() {
        return chart.isShowTableHighlights();
    }

    void setShowTableHighlights(boolean show) {
        chart.setShowTableHighlights(show);
        if (show) {
            highlightsShown.run();
        }
    }

    /**
     * Widens the visible range to show {@code [min, max]}, with a margin of
     * two percent, in a coarser scale when the range is too wide for the
     * scale (inventory TL-08; legacy {@code IpedDateAxis.garanteeShowRange},
     * {@code IpedDateAxis.java:454-481}).
     */
    public void guaranteeShowRange(long min, long max) {
        long[] visible = state.getVisibleRange();
        if (visible == null) {
            return;
        }
        long[] next;
        if (visible[0] > min) {
            next = visible[1] < max ? new long[] { min, max } : new long[] { min, visible[1] };
        } else if (visible[1] < max) {
            next = new long[] { visible[0], max };
        } else {
            return;
        }
        next = ZoomRules.withMargin(next[0], next[1]);
        TimePeriodUnit unit = ZoomRules.coarsestFor(state.getUnit(), next[1] - next[0]);
        boolean recountNeeded = unit != state.getUnit();
        state.setUnit(unit);
        recountNeeded |= setRange(next[0], next[1]);
        if (recountNeeded) {
            recount.run();
        }
    }

    // ------------------------------------------------------------------
    // the range of the dates

    /**
     * Sets the visible range inside the bounds of the axis; returns whether
     * the counts must be read again (a windowed scale left its window).
     */
    private boolean setRange(double start, double end) {
        long[] bounds = axisBounds();
        long from = (long) Math.max(bounds[0], Math.floor(start));
        long to = (long) Math.min(bounds[1], Math.ceil(end));
        if (to <= from) {
            to = from + 1;
        }
        state.setVisibleRange(from, to);
        invalidate();
        return state.getUnit().isWindowed() && !insideCountedWindow(from, to);
    }

    private boolean insideCountedWindow(long from, long to) {
        if (counts == null || counts.request().unit() != state.getUnit()) {
            return false;
        }
        Window window = counts.request().window();
        return window == null || (from >= window.first() && to <= window.last());
    }

    /**
     * A zoom of the dates to {@code [start, end]} through the rules of the
     * scale: done, refused, or done in another scale the user confirms
     * (legacy {@code IpedDateAxis.canZoom}).
     */
    private void zoomDates(double start, double end) {
        long[] visible = state.getVisibleRange();
        if (visible == null || end <= start) {
            return;
        }
        ZoomRules.Decision decision = ZoomRules.zoom(state.getUnit(), visible[1] - visible[0], end - start,
                Math.max(1, plot.width));
        switch (decision.verdict()) {
            case ALLOW -> {
                if (setRange(start, end)) {
                    recount.run();
                }
            }
            case REFUSE -> {
                // the legacy zoom asks nothing at the finest scale
            }
            case CONFIRM_SWITCH -> {
                String text = String.format(Messages.getString(decision.messageKey()), scaleName(state.getUnit()),
                        scaleName(decision.switchTo()));
                if (confirm(text)) {
                    state.setUnit(decision.switchTo());
                    setRange(start, end);
                    recount.run();
                }
            }
        }
    }

    private boolean confirm(String text) {
        Predicate<String> answer = confirmer;
        if (answer != null) {
            return answer.test(text);
        }
        return MessageDialog.openConfirm(getShell(), Messages.getString("TimeLineGraph.confirmTitle"), text);
    }

    static String scaleName(TimePeriodUnit unit) {
        return Messages.getString(unit.messageKey());
    }

    // ------------------------------------------------------------------
    // geometry

    /** The x of the instant {@code epochMillis} (the plot of the last paint). */
    public int xOf(long epochMillis) {
        long[] visible = state.getVisibleRange();
        if (visible == null || plot.width <= 0) {
            return -1;
        }
        double span = Math.max(1, (double) visible[1] - visible[0]);
        double x = plot.x + ((double) epochMillis - visible[0]) / span * plot.width;
        return (int) Math.round(Math.max(-1e6, Math.min(1e6, x)));
    }

    private double xOfExact(long epochMillis, long[] visible) {
        double span = Math.max(1, (double) visible[1] - visible[0]);
        return plot.x + ((double) epochMillis - visible[0]) / span * plot.width;
    }

    /** The instant at {@code x} (the plot of the last paint). */
    public long valueAt(int x) {
        long[] visible = state.getVisibleRange();
        if (visible == null || plot.width <= 0) {
            return 0;
        }
        double span = (double) visible[1] - visible[0];
        return (long) Math.floor(visible[0] + (x - plot.x) * span / plot.width);
    }

    private double yOf(double count) {
        return plot.y + plot.height - count / yTop * plot.height;
    }

    private boolean insidePlot(int x, int y) {
        return plot.width > 0 && x >= plot.x && x <= plot.x + plot.width && y >= plot.y && y <= plot.y + plot.height;
    }

    private boolean insideDateAxis(int x, int y) {
        return plot.width > 0 && x >= plot.x && x <= plot.x + plot.width && y > plot.y + plot.height;
    }

    private boolean insideRangeAxis(int x, int y) {
        return plot.width > 0 && x < plot.x && y >= plot.y && y <= plot.y + plot.height;
    }

    private int clampX(int x) {
        return Math.max(plot.x, Math.min(plot.x + plot.width, x));
    }

    /** A bar under the mouse: the period and the event. */
    public record Bar(long periodStart, String event, int count, Rectangle bounds) {
    }

    /** The bars drawn now, in the order they are drawn. */
    List<Bar> drawnBars() {
        List<Bar> bars = new ArrayList<>();
        long[] visible = state.getVisibleRange();
        if (counts == null || visible == null || plot.width <= 0) {
            return bars;
        }
        Set<String> hidden = state.getHiddenEvents();
        int first = firstVisiblePeriod(visible[0]);
        for (int p = first; p < lasts.length && counts.periodStart(p) <= visible[1]; p++) {
            addBars(bars, p, visible, hidden);
        }
        return bars;
    }

    /**
     * The bars of period {@code p}, stacked in the order of the series from
     * the base, the hidden ones left out (legacy
     * {@code IpedStackedXYBarRenderer.drawItem}): the period less a cut of one
     * percent, one point wide at least.
     */
    private void addBars(List<Bar> bars, int p, long[] visible, Set<String> hidden) {
        List<String> events = counts.events();
        double x0 = xOfExact(counts.periodStart(p), visible);
        double x1 = xOfExact(lasts[p], visible);
        double width = Math.max(1, Math.abs(x1 - x0));
        double cut = width * BAR_CUT;
        width -= cut;
        double x = Math.min(x0, x1) + cut / 2;
        double base = 0;
        for (int e = 0; e < events.size(); e++) {
            int value = counts.count(p, e);
            if (value <= 0 || hidden.contains(events.get(e))) {
                continue;
            }
            double y0 = yOf(base);
            double y1 = yOf(base + value);
            base += value;
            int left = (int) Math.round(x);
            int right = Math.max(left + 1, (int) Math.round(x + width));
            int top = (int) Math.round(y1);
            int bottom = Math.max(top + 1, (int) Math.round(y0));
            bars.add(new Bar(counts.periodStart(p), events.get(e), value,
                    new Rectangle(left, top, right - left, bottom - top)));
        }
    }

    /** The first period whose end is at or after {@code from}. */
    private int firstVisiblePeriod(long from) {
        int index = Arrays.binarySearch(lasts, from);
        return index >= 0 ? index : -index - 1;
    }

    /** The bar under {@code (x, y)}, the last drawn first, or {@code null}. */
    public Bar barAt(int x, int y) {
        long[] visible = state.getVisibleRange();
        if (!insidePlot(x, y) || counts == null || visible == null) {
            return null;
        }
        // the periods that can cover x: one point wide at least, so two points around it
        int from = firstVisiblePeriod(valueAt(x - 2));
        long to = valueAt(x + 2);
        Set<String> hidden = state.getHiddenEvents();
        List<Bar> bars = new ArrayList<>();
        for (int p = from; p < lasts.length && counts.periodStart(p) <= to; p++) {
            addBars(bars, p, visible, hidden);
        }
        for (int i = bars.size() - 1; i >= 0; i--) {
            Rectangle r = bars.get(i).bounds();
            if (x >= r.x && x <= r.x + r.width && y >= r.y && y <= r.y + r.height) {
                return bars.get(i);
            }
        }
        return null;
    }

    /** The defined interval under {@code x} (legacy {@code getDefinedFilter}), or {@code null}. */
    Interval intervalAt(int x) {
        for (Interval interval : state.getIntervals()) {
            double start = interval.start() == null ? Double.NEGATIVE_INFINITY : xOf(interval.start());
            double end = xOf(interval.end());
            if (start <= x && x <= end) {
                return interval;
            }
        }
        return null;
    }

    /** The defined interval that holds {@code at}, one millisecond around (legacy {@code findDefinedFilterDates}). */
    private Interval intervalHolding(Long at) {
        for (Interval interval : state.getIntervals()) {
            if (at == null) {
                if (interval.start() == null) {
                    return interval;
                }
                continue;
            }
            boolean afterStart = interval.start() == null || interval.start() - 1 <= at;
            if (afterStart && at <= saturatedAdd(interval.end(), 1)) {
                return interval;
            }
        }
        return null;
    }

    private static long saturatedAdd(long value, long add) {
        long sum = value + add;
        return ((value ^ sum) & (add ^ sum)) < 0 ? Long.MAX_VALUE : sum;
    }

    // ------------------------------------------------------------------
    // mouse and keys

    private void mouseDown(Event e) {
        setFocus();
        render();
        downX = e.x;
        downY = e.y;
        downButton = e.button;
        moved = false;
        gesture = Gesture.NONE;
        if (e.button != 1 || !insidePlot(e.x, e.y) || state.getVisibleRange() == null || counts == null) {
            return;
        }
        if ((e.stateMask & SWT.SHIFT) != 0) {
            startInterval(e.x);
        } else if ((e.stateMask & SWT.CTRL) != 0) {
            gesture = Gesture.PAN;
            panLastX = e.x;
        } else {
            gesture = Gesture.ZOOM;
            zoomX = e.x;
            zoomY = e.y;
        }
    }

    private void startInterval(int x) {
        PeriodMath math = state.periodMath();
        Long start = math.floor(valueAt(clampX(x)));
        Interval holding = intervalHolding(start);
        if (holding != null) {
            start = holding.start();
        }
        intervalStart = start;
        intervalEnd = null;
        intervalStartX = start == null ? plot.x : clampX(xOf(start));
        gesture = Gesture.INTERVAL;
        setCursor(getDisplay().getSystemCursor(SWT.CURSOR_SIZEWE));
    }

    private void mouseMove(Event e) {
        mouseX = e.x;
        mouseY = e.y;
        shiftDown = (e.stateMask & SWT.SHIFT) != 0;
        boolean dragging = gesture != Gesture.NONE && (e.stateMask & SWT.BUTTON1) != 0;
        if (dragging) {
            if (Math.abs(e.x - downX) > CLICK_TOLERANCE || Math.abs(e.y - downY) > CLICK_TOLERANCE) {
                moved = true;
            }
            switch (gesture) {
                case INTERVAL -> intervalEnd = state.periodMath()
                        .lastMillisecond(state.periodMath().floor(valueAt(clampX(e.x))));
                case ZOOM -> {
                    zoomX = e.x;
                    zoomY = e.y;
                }
                case PAN -> pan(e.x);
                default -> {
                }
            }
        }
        hover(e.x, e.y);
        redraw();
    }

    private void pan(int x) {
        long[] visible = state.getVisibleRange();
        if (visible == null || plot.width <= 0 || x == panLastX) {
            return;
        }
        // a pan keeps the width to the millisecond
        long width = visible[1] - visible[0];
        long shift = Math.round(-(x - panLastX) * (double) width / plot.width);
        panLastX = x;
        long[] bounds = axisBounds();
        long start = Math.max(bounds[0], Math.min(bounds[1] - width, visible[0] + shift));
        state.setVisibleRange(start, start + width);
        invalidate();
        if (state.getUnit().isWindowed() && !insideCountedWindow(start, start + width)) {
            recount.run();
        }
    }

    private void hover(int x, int y) {
        int axis = insideDateAxis(x, y) ? 1 : insideRangeAxis(x, y) ? 2 : 0;
        setHoverAxis(axis);
        Bar bar = gesture == Gesture.NONE ? barAt(x, y) : null;
        hoverText = bar == null ? null : bar.event() + ":" + bar.count();
        if (gesture == Gesture.INTERVAL || (shiftDown && insidePlot(x, y))) {
            setCursor(getDisplay().getSystemCursor(SWT.CURSOR_SIZEWE));
        } else if (axis != 0) {
            setCursor(getDisplay().getSystemCursor(SWT.CURSOR_HAND));
        } else {
            setCursor(null);
        }
    }

    private void setHoverAxis(int axis) {
        if (hoverAxis != axis) {
            hoverAxis = axis;
            invalidate();
        }
    }

    private void shift(Event e, boolean down) {
        if (e.keyCode == SWT.SHIFT) {
            shiftDown = down;
            if (mouseX >= 0) {
                hover(mouseX, mouseY);
            }
        }
    }

    private void mouseUp(Event e) {
        render();
        Gesture done = gesture;
        gesture = Gesture.NONE;
        boolean click = !moved && e.button == downButton && Math.abs(e.x - downX) <= CLICK_TOLERANCE
                && Math.abs(e.y - downY) <= CLICK_TOLERANCE;
        if (done == Gesture.INTERVAL && moved && intervalEnd != null) {
            finishInterval(e.x);
        } else if (done == Gesture.ZOOM && moved) {
            finishZoom(e.x);
        }
        intervalEnd = null;
        hover(e.x, e.y);
        redraw();
        if (click) {
            openMenuAt(e.x, e.y);
        }
    }

    /**
     * The end of a Shift+drag (legacy {@code IpedChartPanel.mouseReleased}):
     * the intervals that hold its start or its end go, and the new one is
     * added — filtering at once when the chart filters, else offering its
     * menu; a drag to the left adds nothing.
     */
    private void finishInterval(int x) {
        Long start = intervalStart;
        long end = intervalEnd;
        if (start == null || end >= start) {
            Interval holding = intervalHolding(start);
            if (holding != null) {
                state.removeInterval(holding);
            }
            holding = intervalHolding(end);
            if (holding != null) {
                state.removeInterval(holding);
            }
        }
        if (x < intervalStartX || (start != null && end < start)) {
            return;
        }
        Interval interval = new Interval(start, end);
        state.addInterval(interval);
        if (state.isApplyFilters()) {
            actions.filterIntervals();
        } else {
            Point at = toDisplay(x, mouseY < 0 ? downY : mouseY);
            TimelineMenus.open(menus.intervalMenu(interval), at.x, at.y);
        }
    }

    /**
     * The end of a drag zoom: the dates from the start to the end of the drag
     * and the counts from the base up to the mouse (legacy, the zoom anchored
     * at the base); a drag to the left or shorter than the trigger does
     * nothing.
     */
    private void finishZoom(int x) {
        if (x - downX < ZOOM_TRIGGER) {
            return;
        }
        int bottom = plot.y + plot.height;
        int top = Math.max(plot.y, Math.min(bottom, zoomY));
        if (bottom - top >= 2) {
            yTop = yTop * (bottom - top) / Math.max(1, plot.height);
            invalidate();
        }
        zoomDates(valueAt(clampX(downX)), valueAt(clampX(x)));
    }

    private void wheel(Event e, boolean horizontal) {
        e.doit = false;
        render();
        long when = e.time & 0xFFFFFFFFL;
        boolean handle = lastWheel == Long.MIN_VALUE || lastWheel < when - WHEEL_DEDUP_MILLIS;
        if (handle && insidePlot(e.x, e.y) && state.getVisibleRange() != null && counts != null && e.count != 0) {
            double factor = WHEEL_FACTOR;
            if (e.count > 0) {
                factor = 1 / factor;
            }
            if (lastWheel != Long.MIN_VALUE && lastWheel != when && when - lastWheel < WHEEL_BURST_MILLIS) {
                wheelMultiplier = Math.min(WHEEL_MAX_MULTIPLIER, wheelMultiplier + 1);
                factor = factor > 1 ? 1 + (factor - 1) * wheelMultiplier : 1 - (1 - factor) * wheelMultiplier;
            } else {
                wheelMultiplier = 0;
            }
            boolean shift = horizontal || (e.stateMask & SWT.SHIFT) != 0;
            boolean ctrl = (e.stateMask & SWT.CTRL) != 0;
            if (shift || !ctrl) {
                long[] visible = state.getVisibleRange();
                double anchor = valueAt(e.x);
                zoomDates(anchor - (anchor - visible[0]) * factor, anchor + (visible[1] - anchor) * factor);
            }
            if (ctrl || !shift) {
                yTop = Math.max(1e-6, yTop * factor);
                invalidate();
            }
        }
        lastWheel = when;
    }

    // ------------------------------------------------------------------
    // menus

    private void openChartMenu() {
        if (menus == null) {
            return;
        }
        Rectangle bounds = menuButton.getBounds();
        Point at = toDisplay(bounds.x, bounds.y + bounds.height);
        TimelineMenus.open(menus.chartMenu(), at.x, at.y);
    }

    /** Opens the menu of what is under {@code (x, y)}: the date axis, a bar, an interval or the plot. */
    void openMenuAt(int x, int y) {
        if (menus == null || counts == null || state.getVisibleRange() == null) {
            return;
        }
        Menu menu = null;
        if (insideDateAxis(x, y)) {
            menu = menus.axisMenu();
        } else if (insidePlot(x, y)) {
            Bar bar = barAt(x, y);
            Interval interval = bar == null ? intervalAt(x) : null;
            if (bar != null) {
                menu = menus.barMenu(bar.periodStart(), bar.event());
            } else if (interval != null) {
                menu = menus.intervalMenu(interval);
            } else {
                menu = menus.plotMenu(valueAt(x));
            }
        }
        // the range axis splits the chart by bookmark: task T100
        if (menu != null) {
            Point at = toDisplay(x, y);
            TimelineMenus.open(menu, at.x, at.y);
        }
    }

    // ------------------------------------------------------------------
    // paint

    private void paint(Event e) {
        if (render()) {
            e.gc.drawImage(buffer, 0, 0);
            e.gc.setFont(getFont());
            drawOverlay(e.gc);
        }
    }

    /**
     * Draws the chart into its image when its data, range, size or colors
     * changed, which also lays out the plot the gestures and the probes read;
     * false when the canvas has no area. UI thread (the SWTBot harness calls
     * it to read the geometry without waiting for a paint).
     */
    public boolean render() {
        Rectangle area = getClientArea();
        if (area.width <= 0 || area.height <= 0) {
            return false;
        }
        RGB background = themeBackground(this).getRGB();
        Rectangle bounds = new Rectangle(0, 0, area.width, area.height);
        if (buffer == null || !bufferValid || !buffer.getBounds().equals(bounds)
                || !background.equals(renderedBackground)) {
            if (buffer != null && !buffer.getBounds().equals(bounds)) {
                buffer.dispose();
                buffer = null;
            }
            if (buffer == null) {
                buffer = new Image(getDisplay(), area.width, area.height);
            }
            GC gc = new GC(buffer);
            try {
                gc.setFont(getFont());
                gc.setAntialias(SWT.ON);
                gc.setTextAntialias(SWT.ON);
                renderChart(gc, area);
            } finally {
                gc.dispose();
            }
            bufferValid = true;
        }
        return true;
    }

    private Color color(RGB rgb) {
        return colors.computeIfAbsent(rgb, key -> new Color(getDisplay(), key));
    }

    private Color seriesColor(String event) {
        int rgb = SeriesPalette.rgb(chart.colorOf(event));
        return color(new RGB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF));
    }

    /**
     * The background of the theme: that of the composite the chart lies in.
     * The CSS engine of e4 matches a type selector by the simple class name of
     * the widget only ({@code WidgetElement.computeLocalName}), so the
     * {@code Canvas} rule of the dark theme does not reach a subclass of
     * {@code Canvas}; it reaches the {@code SashForm} that holds the chart.
     */
    static Color themeBackground(org.eclipse.swt.widgets.Control control) {
        Composite parent = control.getParent();
        return parent == null ? control.getBackground() : parent.getBackground();
    }

    /** The text color of the theme: that of the composite the chart lies in ({@link #themeBackground}). */
    static Color themeForeground(org.eclipse.swt.widgets.Control control) {
        Composite parent = control.getParent();
        return parent == null ? control.getForeground() : parent.getForeground();
    }

    /** Whether {@code rgb} is a dark background (perceived luminance below the middle). */
    static boolean isDark(RGB rgb) {
        return (rgb.red * 299 + rgb.green * 587 + rgb.blue * 114) / 1000 < 128;
    }

    private void renderChart(GC gc, Rectangle area) {
        Color background = themeBackground(this);
        Color text = themeForeground(this);
        boolean dark = isDark(background.getRGB());
        Color plotBackground = dark ? background : getDisplay().getSystemColor(SWT.COLOR_LIST_BACKGROUND);
        renderedBackground = background.getRGB();
        renderedPlotBackground = plotBackground.getRGB();
        renderedText = text.getRGB();
        gc.setBackground(background);
        gc.fillRectangle(area);
        lineHeight = gc.getFontMetrics().getHeight();

        TimePeriodUnit unit = state.getUnit();
        ZoneId zone = state.getZone();
        Instant now = Instant.now();
        axisLabel = Messages.getString("TimeLineGraph.dateAxisLabel", scaleName(unit),
                TimelineFormats.zoneName(zone, Messages.getLocale()), TimelineFormats.offset(zone, now));
        long[] visible = state.getVisibleRange();

        // the range axis: integer ticks from zero
        double yUnit = yTickUnit();
        DecimalFormat format = new DecimalFormat(yUnit >= 1000 ? "#,##0" : "0",
                DecimalFormatSymbols.getInstance(Messages.getLocale()));
        int yLabelWidth = 0;
        for (double v = 0; v <= yTop; v += yUnit) {
            yLabelWidth = Math.max(yLabelWidth, gc.textExtent(format.format(v)).x);
        }
        int left = PAD + lineHeight + GAP * 2 + yLabelWidth + GAP + TICK;
        int bottomSpace = TICK + GAP + 2 * lineHeight + GAP * 2 + lineHeight + PAD;
        Point button = menuButton.getSize();
        int top = Math.max(PAD, GAP + button.y + GAP);
        plot = new Rectangle(left, top, Math.max(0, area.width - left - PAD * 3),
                Math.max(0, area.height - top - bottomSpace));
        if (plot.width <= 0 || plot.height <= 0) {
            return;
        }
        yUnit = yTickUnit();

        // hover of the axes (legacy MouseResponsiveChartEntity)
        if (hoverAxis != 0) {
            RGB b = background.getRGB();
            int delta = b.red >= 240 ? -20 : 20;
            gc.setBackground(color(new RGB(clamp(b.red + delta), clamp(b.green + delta), clamp(b.blue + delta))));
            if (hoverAxis == 1) {
                gc.fillRectangle(plot.x, plot.y + plot.height, plot.width, area.height - plot.y - plot.height);
            } else {
                gc.fillRectangle(0, plot.y, plot.x, plot.height);
            }
        }

        gc.setBackground(plotBackground);
        gc.fillRectangle(plot);
        if (visible == null) {
            drawOutline(gc);
            return;
        }

        List<TimeAxisTicks.Tick> ticks = TimeAxisTicks.ticks(
                TimeAxisTicks.choose(visible[0], visible[1], plot.width, line -> gc.textExtent(line).x, zone,
                        Messages.getLocale()),
                visible[0], visible[1], zone, Messages.getLocale());

        gc.setClipping(plot);
        // the intervals, behind the bars
        gc.setAlpha(INTERVAL_ALPHA);
        gc.setBackground(color(BLUE));
        for (Interval interval : state.getIntervals()) {
            double start = interval.start() == null ? plot.x : Math.max(plot.x, xOfExact(interval.start(), visible));
            double end = Math.min(plot.x + plot.width, xOfExact(interval.end(), visible));
            if (end > start) {
                gc.fillRectangle((int) Math.round(start), plot.y, (int) Math.round(end - start), plot.height);
            }
        }
        gc.setAlpha(255);
        // the gridlines (JFreeChart: light gray, dashed)
        gc.setForeground(color(dark ? DARK_GRID : LIGHT_GRID));
        gc.setLineStyle(SWT.LINE_DOT);
        gc.setLineWidth(1);
        for (TimeAxisTicks.Tick tick : ticks) {
            int x = (int) Math.round(xOfExact(tick.epochMillis(), visible));
            gc.drawLine(x, plot.y, x, plot.y + plot.height);
        }
        for (double v = yUnit; v <= yTop; v += yUnit) {
            int y = (int) Math.round(yOf(v));
            gc.drawLine(plot.x, y, plot.x + plot.width, y);
        }
        gc.setLineStyle(SWT.LINE_SOLID);
        // the bars
        for (Bar bar : drawnBars()) {
            gc.setBackground(seriesColor(bar.event()));
            Rectangle r = bar.bounds();
            gc.fillRectangle(r.x, r.y, r.width, r.height);
        }
        gc.setClipping((Rectangle) null);
        // the dates of the intervals, rotated (legacy IpedXYPlot.drawDefinedFiltersDates)
        gc.setForeground(text);
        for (Interval interval : state.getIntervals()) {
            int start = interval.start() == null ? plot.x
                    : (int) Math.max(plot.x, Math.round(xOfExact(interval.start(), visible)));
            int end = (int) Math.min(plot.x + plot.width, Math.round(xOfExact(interval.end(), visible)));
            if (end < plot.x || start > plot.x + plot.width) {
                continue;
            }
            if (interval.start() != null) {
                drawDown(gc, TimelineFormats.iso(interval.start(), zone), start + GAP, plot.y + lineHeight + GAP);
            }
            drawDown(gc, TimelineFormats.iso(interval.end(), zone), end + GAP, plot.y + lineHeight + GAP);
        }
        drawOutline(gc);

        // the date axis: ticks and labels in two levels, then the label of the axis
        gc.setForeground(color(GRAY));
        int axisY = plot.y + plot.height;
        for (TimeAxisTicks.Tick tick : ticks) {
            int x = (int) Math.round(xOfExact(tick.epochMillis(), visible));
            gc.drawLine(x, axisY, x, axisY + TICK);
        }
        gc.setForeground(text);
        for (TimeAxisTicks.Tick tick : ticks) {
            int x = (int) Math.round(xOfExact(tick.epochMillis(), visible));
            int y = axisY + TICK + GAP;
            for (String line : tick.label().split("\n")) {
                Point size = gc.textExtent(line);
                gc.drawString(line, x - size.x / 2, y, true);
                y += lineHeight;
            }
        }
        Point labelSize = gc.textExtent(axisLabel);
        gc.drawString(axisLabel, plot.x + (plot.width - labelSize.x) / 2,
                axisY + TICK + GAP + 2 * lineHeight + GAP * 2, true);

        // the range axis
        gc.setForeground(color(GRAY));
        for (double v = 0; v <= yTop; v += yUnit) {
            int y = (int) Math.round(yOf(v));
            gc.drawLine(plot.x - TICK, y, plot.x, y);
        }
        gc.setForeground(text);
        for (double v = 0; v <= yTop; v += yUnit) {
            String label = format.format(v);
            Point size = gc.textExtent(label);
            gc.drawString(label, plot.x - TICK - GAP - size.x, (int) Math.round(yOf(v)) - size.y / 2, true);
        }
        String items = Messages.getString("TimeLineGraph.itemsSeries");
        drawUp(gc, items, PAD, plot.y + plot.height / 2 + gc.textExtent(items).x / 2);
    }

    private void drawOutline(GC gc) {
        gc.setForeground(color(GRAY));
        gc.setLineWidth(1);
        gc.drawRectangle(plot.x, plot.y, plot.width, plot.height);
    }

    private static int clamp(int channel) {
        return Math.max(0, Math.min(255, channel));
    }

    /** The integer tick unit of the counts: 1, 2 or 5 times a power of ten, at least a line apart. */
    private double yTickUnit() {
        int height = Math.max(1, plot.height);
        double minimum = Math.max(1, lineHeight) + 2;
        for (double magnitude = 1; magnitude < 1e15; magnitude *= 10) {
            for (double m : new double[] { 1, 2, 5 }) {
                double unit = m * magnitude;
                if (height * unit / yTop >= minimum) {
                    return unit;
                }
            }
        }
        return Math.max(1, yTop);
    }

    /** Text running down from {@code (x, y)}, its glyphs to the right (legacy font rotated 90 degrees). */
    private void drawDown(GC gc, String text, int x, int y) {
        Transform transform = new Transform(getDisplay());
        try {
            transform.translate(x, y);
            transform.rotate(90);
            gc.setTransform(transform);
            gc.drawString(text, 0, -gc.getFontMetrics().getAscent(), true);
        } finally {
            gc.setTransform(null);
            transform.dispose();
        }
    }

    /** Text running up from {@code (x, y)}, its glyphs to the right (the label of the range axis). */
    private void drawUp(GC gc, String text, int x, int y) {
        Transform transform = new Transform(getDisplay());
        try {
            transform.translate(x, y);
            transform.rotate(-90);
            gc.setTransform(transform);
            gc.drawString(text, 0, 0, true);
        } finally {
            gc.setTransform(null);
            transform.dispose();
        }
    }

    private void drawOverlay(GC gc) {
        long[] visible = state.getVisibleRange();
        Color text = themeForeground(this);
        if (visible != null && plot.width > 0 && counts != null) {
            if (gesture == Gesture.INTERVAL && intervalEnd != null) {
                // the band being dragged: gray, the start inside it, a line and the end after it
                int end = Math.min(plot.x + plot.width, (int) Math.round(xOfExact(intervalEnd, visible)));
                if (end > intervalStartX) {
                    gc.setAlpha(128);
                    gc.setBackground(color(GRAY));
                    gc.fillRectangle(intervalStartX, plot.y, end - intervalStartX, plot.height);
                    gc.setAlpha(255);
                    if (intervalStart != null) {
                        gc.setForeground(color(WHITE));
                        drawDown(gc, TimelineFormats.iso(intervalStart, state.getZone()), intervalStartX + GAP,
                                plot.y + GAP);
                    }
                    gc.setForeground(text);
                    gc.setLineWidth(3);
                    gc.drawLine(end, plot.y, end, plot.y + plot.height);
                    gc.setLineWidth(1);
                    drawDown(gc, TimelineFormats.iso(intervalEnd, state.getZone()), end + GAP,
                            plot.y + lineHeight + GAP);
                }
            } else if (gesture == Gesture.ZOOM && moved && zoomX > downX) {
                int right = Math.min(plot.x + plot.width, zoomX);
                int top = Math.max(plot.y, Math.min(plot.y + plot.height, zoomY));
                gc.setAlpha(ZOOM_ALPHA);
                gc.setBackground(color(BLUE));
                gc.fillRectangle(downX, top, right - downX, plot.y + plot.height - top);
                gc.setAlpha(255);
                gc.setForeground(color(BLUE));
                gc.drawRectangle(downX, top, right - downX, plot.y + plot.height - top);
            } else if (mouseX > plot.x && mouseX < plot.x + plot.width && mouseY >= 0) {
                // the date cursor: the start of the period under the mouse (legacy drawDateCursor)
                gc.setForeground(text);
                gc.drawLine(mouseX, plot.y, mouseX, plot.y + plot.height);
                long period = state.periodMath().floor(valueAt(mouseX));
                drawDown(gc, TimelineFormats.iso(period, state.getZone()), mouseX + GAP, plot.y + GAP);
            }
            if (hoverText != null && mouseX >= 0) {
                drawTip(gc, hoverText, mouseX + 12, mouseY + 16);
            }
        }
        if (loading) {
            drawSpinner(gc);
        } else if (message != null) {
            Rectangle area = getClientArea();
            Point size = gc.textExtent(message);
            gc.setForeground(text);
            gc.drawString(message, Math.max(PAD, (area.width - size.x) / 2), Math.max(PAD, (area.height - size.y) / 2),
                    true);
        }
    }

    /** The tip of a bar ({@code <event>:<count>}), drawn at once (the legacy tooltips have no delay). */
    private void drawTip(GC gc, String tip, int x, int y) {
        Rectangle area = getClientArea();
        Point size = gc.textExtent(tip);
        int width = size.x + 2 * GAP + 2;
        int height = size.y + 2 * GAP;
        int left = Math.min(x, area.width - width - 1);
        int top = Math.min(y, area.height - height - 1);
        gc.setBackground(getDisplay().getSystemColor(SWT.COLOR_INFO_BACKGROUND));
        gc.fillRectangle(left, top, width, height);
        gc.setForeground(getDisplay().getSystemColor(SWT.COLOR_INFO_FOREGROUND));
        gc.drawRectangle(left, top, width, height);
        gc.drawString(tip, left + GAP + 1, top + GAP, true);
    }

    /** The loading animation (legacy {@code loading.gif}): a turning arc and the text, centered. */
    private void drawSpinner(GC gc) {
        Rectangle area = getClientArea();
        String label = Messages.getString("TimeLineGraph.loading");
        Point size = gc.textExtent(label);
        int radius = 12;
        int cx = area.width / 2;
        int cy = area.height / 2 - size.y;
        gc.setForeground(themeForeground(this));
        gc.setLineWidth(3);
        gc.drawArc(cx - radius, cy - radius, 2 * radius, 2 * radius, -spinnerStep * 30, 270);
        gc.setLineWidth(1);
        gc.drawString(label, cx - size.x / 2, cy + radius + GAP * 2, true);
    }

    // ------------------------------------------------------------------
    // probes of the SWTBot harness (SWTBot does not see drawings)

    /** The counts shown, or {@code null}. */
    public Counts counts() {
        return counts;
    }

    /** How many counts the chart showed since it was made (a new one each install). */
    public long installs() {
        return installs;
    }

    public boolean isLoading() {
        return loading;
    }

    /** The message drawn in place of the chart, or {@code null}. */
    public String message() {
        return message;
    }

    /** The plot of the last paint. */
    public Rectangle plotArea() {
        return new Rectangle(plot.x, plot.y, plot.width, plot.height);
    }

    /** The top of the range axis. */
    public double yTop() {
        return yTop;
    }

    /** The label of the date axis of the last paint. */
    public String axisLabel() {
        return axisLabel;
    }

    /** The tip drawn for the bar under the mouse, or {@code null}. */
    public String hoverText() {
        return hoverText;
    }

    /**
     * The colors of the last paint: the background of the canvas, of the
     * plot, and the text (null before a paint).
     */
    public RGB[] themeColors() {
        return new RGB[] { renderedBackground, renderedPlotBackground, renderedText };
    }

    /** The bars drawn now (period, event, count and bounds). */
    public List<Bar> bars() {
        return drawnBars();
    }
}
