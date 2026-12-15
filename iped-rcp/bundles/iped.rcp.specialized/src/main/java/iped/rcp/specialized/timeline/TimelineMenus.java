package iped.rcp.specialized.timeline;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.timeline.TimePeriodUnit;
import iped.rcp.core.timeline.TimelineState;
import iped.rcp.core.timeline.TimelineState.Interval;

/**
 * The popup menus of the time chart (task T141; inventories TL-02, TL-05,
 * TL-06, TL-07 and TL-12): native SWT menus with the items, texts and order of
 * the legacy ones — the button of the chart ({@code ChartPanelPopupMenu}), the
 * plot ({@code PlotPopupMenu}), a defined interval
 * ({@code TimelineFilterSelectionPopupMenu}), a bar ({@code DataItemPopupMenu}),
 * the date axis ({@code TimePeriodSelectionPopupMenu}: the scales and every
 * {@link ZoneId}, by region) and the legend ({@code LegendItemPopupMenu}). The
 * chart opens them on any click without a drag, the left one too, as the
 * legacy (DS-07(i), {@code IpedChartPanel.java:229-287}). The menu of the
 * range axis, which splits the chart by bookmark, is task T100's.
 *
 * <p>
 * Each kind has one menu, whose items are made again each time it opens. UI
 * thread.
 */
public final class TimelineMenus {

    /** The data key of each item: the catalog key of its text. */
    public static final String KEY = "iped.rcp.specialized.timeline.menuKey";

    /**
     * What makes a menu visible: the native popup, or, in the SWTBot harness,
     * a recorder (a visible popup menu runs a modal loop that only a real
     * click ends).
     */
    private static volatile Consumer<Menu> opener = menu -> menu.setVisible(true);

    private final TimelineCanvas canvas;
    private final TimelineActions actions;
    private final TimelineState state;
    private Menu chartMenu;
    private Menu plotMenu;
    private Menu intervalMenu;
    private Menu barMenu;
    private Menu axisMenu;
    private Menu legendMenu;

    public TimelineMenus(TimelineCanvas canvas, TimelineActions actions, TimelineState state) {
        this.canvas = canvas;
        this.actions = actions;
        this.state = state;
    }

    /**
     * Test hook of the SWTBot harness: replaces what makes a menu visible,
     * and returns the previous opener.
     */
    public static Consumer<Menu> setOpener(Consumer<Menu> next) {
        Consumer<Menu> previous = opener;
        opener = next == null ? menu -> menu.setVisible(true) : next;
        return previous;
    }

    /** Opens {@code menu} at {@code x}, {@code y} of the display. */
    static void open(Menu menu, int x, int y) {
        menu.setLocation(x, y);
        opener.accept(menu);
    }

    private static Menu renew(Menu menu, Control owner) {
        if (menu == null || menu.isDisposed()) {
            return new Menu(owner);
        }
        for (MenuItem item : menu.getItems()) {
            item.dispose();
        }
        return menu;
    }

    private static MenuItem item(Menu menu, int style, String key, String text, Runnable action) {
        MenuItem item = new MenuItem(menu, style);
        item.setText(text);
        item.setData(KEY, key);
        if (action != null) {
            item.addListener(SWT.Selection, event -> {
                if ((style & (SWT.RADIO)) != 0 && !item.getSelection()) {
                    return;
                }
                action.run();
            });
        }
        return item;
    }

    private static MenuItem item(Menu menu, String key, Runnable action) {
        return item(menu, SWT.PUSH, key, Messages.getString(key), action);
    }

    /** The menu of the button of the chart (legacy {@code ChartPanelPopupMenu}). */
    Menu chartMenu() {
        chartMenu = renew(chartMenu, canvas);
        MenuItem apply = item(chartMenu, SWT.CHECK, "TimeLineGraph.applyDefinedFilters",
                Messages.getString("TimeLineGraph.applyDefinedFilters"), null);
        apply.setSelection(state.isApplyFilters());
        apply.addListener(SWT.Selection, event -> actions.applyDefinedFilters(apply.getSelection()));
        item(chartMenu, "TimeLineGraph.clearDefinedFilters", actions::clearDefinedFilters);
        item(chartMenu, "TimeLineGraph.openIntervalsDialogMenu", canvas::openIntervalDialog);
        MenuItem sync = item(chartMenu, SWT.CHECK, "TimeLineGraph.syncTableSelectionInChartView",
                Messages.getString("TimeLineGraph.syncTableSelectionInChartView"), null);
        sync.setSelection(canvas.isShowTableHighlights());
        sync.addListener(SWT.Selection, event -> canvas.setShowTableHighlights(sync.getSelection()));
        item(chartMenu, "TimeLineGraph.resetZoom", canvas::resetZoom);
        return chartMenu;
    }

    /**
     * The menu of the plot at {@code date} (legacy {@code PlotPopupMenu}): the
     * date in {@code dd/MM/yyyy} in the zone of the chart (DS-07(a)/(b),
     * DV-100 and DV-101), "before" with an open start, "after" up to
     * {@link Long#MAX_VALUE}.
     */
    Menu plotMenu(long date) {
        plotMenu = renew(plotMenu, canvas);
        String day = TimelineFormats.menuDate(date, state.getZone());
        item(plotMenu, "TimeLineGraph.openIntervalsDialogMenu", canvas::openIntervalDialog);
        item(plotMenu, SWT.PUSH, "TimeLineGraph.filterBefore",
                Messages.getString("TimeLineGraph.filterBefore") + " " + day,
                () -> actions.filter(Interval.before(date)));
        item(plotMenu, SWT.PUSH, "TimeLineGraph.selectBefore",
                Messages.getString("TimeLineGraph.selectBefore") + " " + day,
                () -> actions.highlightNew(Interval.before(date)));
        item(plotMenu, SWT.PUSH, "TimeLineGraph.filterAfter",
                Messages.getString("TimeLineGraph.filterAfter") + " " + day,
                () -> actions.filter(Interval.after(date)));
        item(plotMenu, SWT.PUSH, "TimeLineGraph.selectAfter",
                Messages.getString("TimeLineGraph.selectAfter") + " " + day,
                () -> actions.highlightNew(Interval.after(date)));
        return plotMenu;
    }

    /** The menu of a defined interval (legacy {@code TimelineFilterSelectionPopupMenu}). */
    Menu intervalMenu(Interval interval) {
        intervalMenu = renew(intervalMenu, canvas);
        item(intervalMenu, "TimeLineGraph.filterAllDefinedIntervals", actions::filterIntervals);
        item(intervalMenu, "TimeLineGraph.selectItensOnThisInterval",
                () -> actions.highlight(actions.drawnBars(interval.start(), interval.end()), false));
        item(intervalMenu, "TimeLineGraph.deleteInterval", () -> actions.deleteInterval(interval));
        // the legacy item only closes the menu, so the user goes on dragging intervals
        item(intervalMenu, "TimeLineGraph.continueIntervalSelection", () -> {
        });
        return intervalMenu;
    }

    /** The menu of the bar of {@code event} in the period that starts at {@code periodStart} (legacy {@code DataItemPopupMenu}). */
    Menu barMenu(long periodStart, String event) {
        barMenu = renew(barMenu, canvas);
        item(barMenu, "TimeLineGraph.highlightEventItensOnPeriod",
                () -> actions.highlight(TimelineActions.bar(periodStart, event), true));
        item(barMenu, "TimeLineGraph.highlightItensOnPeriod",
                () -> actions.highlight(actions.dayOfBars(periodStart), true));
        item(barMenu, "TimeLineGraph.checkEventItensOnPeriod",
                () -> actions.check(TimelineActions.bar(periodStart, event), TimelineActions.CheckMode.CHECK));
        item(barMenu, "TimeLineGraph.checkItensOnPeriod",
                () -> actions.check(actions.periodBars(periodStart), TimelineActions.CheckMode.TOGGLE));
        return barMenu;
    }

    /**
     * The menu of the date axis (legacy {@code TimePeriodSelectionPopupMenu}):
     * the scales, the current one chosen, and every time zone of
     * {@link ZoneId#getAvailableZoneIds()}, by region ({@code America/...}),
     * as {@code <zone>(±HH:MM)}, sorted by name.
     */
    Menu axisMenu() {
        axisMenu = renew(axisMenu, canvas);
        MenuItem scales = item(axisMenu, SWT.CASCADE, "TimeLineGraph.PeriodGranularity",
                Messages.getString("TimeLineGraph.PeriodGranularity"), null);
        Menu scaleMenu = new Menu(scales);
        scales.setMenu(scaleMenu);
        TimePeriodUnit current = state.getUnit();
        for (TimePeriodUnit unit : TimePeriodUnit.values()) {
            MenuItem item = item(scaleMenu, SWT.RADIO, unit.messageKey(), Messages.getString(unit.messageKey()),
                    () -> canvas.chooseScale(unit));
            item.setSelection(unit == current);
        }

        MenuItem zones = item(axisMenu, SWT.CASCADE, "TimeLineGraph.Timezone",
                Messages.getString("TimeLineGraph.Timezone"), null);
        Menu zoneMenu = new Menu(zones);
        zones.setMenu(zoneMenu);
        Map<String, Set<String>> byRegion = new TreeMap<>();
        for (String id : ZoneId.getAvailableZoneIds()) {
            String region = id.split("/")[0];
            byRegion.computeIfAbsent(region, key -> new TreeSet<>()).add(id);
        }
        String chosen = state.getZone().getId();
        Instant now = Instant.now();
        for (Map.Entry<String, Set<String>> region : byRegion.entrySet()) {
            MenuItem regionItem = new MenuItem(zoneMenu, SWT.CASCADE);
            regionItem.setText(region.getKey());
            Menu regionMenu = new Menu(regionItem);
            regionItem.setMenu(regionMenu);
            for (String id : region.getValue()) {
                ZoneId zone = ZoneId.of(id);
                MenuItem item = item(regionMenu, SWT.RADIO, null, TimelineFormats.zoneItem(zone, now),
                        () -> canvas.chooseZone(zone));
                item.setSelection(id.equals(chosen));
            }
        }
        return axisMenu;
    }

    /**
     * The menu of the legend over the series {@code selected} of the
     * {@code total} it shows (legacy {@code LegendItemPopupMenu}), with the
     * items enabled as the legacy {@code show} enables them.
     */
    Menu legendMenu(LegendStrip legend) {
        legendMenu = renew(legendMenu, legend);
        List<String> selected = new ArrayList<>(legend.getSelection());
        Set<String> excluded = state.getExcludedEvents();
        Set<String> hidden = state.getHiddenEvents();
        boolean anyExcluded = selected.stream().anyMatch(excluded::contains);
        boolean anyIncluded = selected.stream().anyMatch(event -> !excluded.contains(event));
        boolean anyHidden = selected.stream().anyMatch(hidden::contains);
        boolean anyShown = selected.stream().anyMatch(event -> !hidden.contains(event));

        item(legendMenu, "TimeLineGraph.hideSeriesOnChart", () -> actions.hide(selected, true))
                .setEnabled(anyShown);
        item(legendMenu, "TimeLineGraph.showSeriesOnChart", () -> actions.hide(selected, false))
                .setEnabled(anyHidden);
        item(legendMenu, "TimeLineGraph.filterEventFromResultSet", () -> actions.exclude(selected, true))
                .setEnabled(anyIncluded);
        item(legendMenu, "TimeLineGraph.unfilterEventFromResultSet", () -> actions.exclude(selected, false))
                .setEnabled(anyExcluded);
        item(legendMenu, "TimeLineGraph.selectAllEventTypes", legend::selectAll)
                .setEnabled(selected.size() < legend.getItems().size());
        item(legendMenu, "TimeLineGraph.unselectAllEventTypes", legend::deselectAll).setEnabled(!selected.isEmpty());
        item(legendMenu, "TimeLineGraph.checkEventItems", () -> {
            if (!selected.isEmpty()) {
                actions.check(TimelineActions.ofEvents(selected), TimelineActions.CheckMode.CHECK);
            }
        });
        item(legendMenu, "TimeLineGraph.uncheckEventItems", () -> {
            if (!selected.isEmpty()) {
                actions.check(TimelineActions.ofEvents(selected), TimelineActions.CheckMode.UNCHECK);
            }
        });
        return legendMenu;
    }

    /** Disposes the menus. */
    void dispose() {
        for (Menu menu : new Menu[] { chartMenu, plotMenu, intervalMenu, barMenu, axisMenu, legendMenu }) {
            if (menu != null && !menu.isDisposed()) {
                menu.dispose();
            }
        }
    }
}
