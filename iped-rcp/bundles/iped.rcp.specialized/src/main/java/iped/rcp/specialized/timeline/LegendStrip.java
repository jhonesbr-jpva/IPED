package iped.rcp.specialized.timeline;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.accessibility.ACC;
import org.eclipse.swt.accessibility.AccessibleAdapter;
import org.eclipse.swt.accessibility.AccessibleControlAdapter;
import org.eclipse.swt.accessibility.AccessibleControlEvent;
import org.eclipse.swt.accessibility.AccessibleEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.ScrollBar;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.timeline.TimelineState;

/**
 * The legend of the time chart (task T141; inventory TL-05; user decision
 * DS-07(j)): as the legacy legend, a list of the series whose items flow from
 * left to right and wrap into lines, all as wide as the widest (the
 * {@code JList} {@code HORIZONTAL_WRAP} of the legacy,
 * {@code IpedChartsPanel.java:291-298}), with the color sample of each series,
 * the text in red for a series hidden from the chart and struck through for
 * an event left out of the result ({@code IpedChartsPanel.java:200-274}); more
 * than one item selected at once (click, Ctrl+click, Shift+click and the arrow
 * keys, as a list), the selection kept by name when the series are drawn
 * again, and the right button adding the item under the mouse to the
 * selection and opening the menu of the legend
 * ({@code IpedChartsPanel.java:299-315}). Drawn on its own canvas, scrolled
 * vertically, with the keys and the {@code Accessible} of a list.
 *
 * <p>
 * UI thread.
 */
public final class LegendStrip extends Canvas {

    /** The SWTBot id of the legend. */
    public static final String WIDGET_ID = "iped.rcp.specialized.timeline.legend";

    private static final int CELL_PAD = 4;
    /** The color sample of the legacy legend: a square of six points. */
    private static final int SAMPLE = 6;
    private static final int SAMPLE_GAP = 4;
    private static final RGB SELECTED_BACKGROUND = new RGB(0, 0, 255);
    private static final RGB SELECTED_FOREGROUND = new RGB(255, 255, 255);
    private static final RGB HIDDEN_FOREGROUND = new RGB(255, 0, 0);

    private final TimelineSession chart;
    private final TimelineState state;
    private final Map<RGB, Color> colors = new HashMap<>();
    private TimelineMenus menus;
    private List<String> items = List.of();
    private final LinkedHashSet<String> selection = new LinkedHashSet<>();
    private int anchor = -1;
    private int lead = -1;
    private int cellWidth = 1;
    private int cellHeight = 1;
    private int columns = 1;
    private int scrollY;

    public LegendStrip(Composite parent, TimelineSession chart) {
        super(parent, SWT.V_SCROLL | SWT.DOUBLE_BUFFERED | SWT.NO_BACKGROUND);
        this.chart = chart;
        this.state = chart.state();
        setData(TimelineCanvas.SWTBOT_KEY, WIDGET_ID);
        addListener(SWT.Paint, this::paint);
        addListener(SWT.Resize, event -> relayout());
        addListener(SWT.MouseDown, this::mouseDown);
        addListener(SWT.MouseUp, this::mouseUp);
        addListener(SWT.KeyDown, this::keyDown);
        addListener(SWT.MenuDetect, event -> {
            event.doit = false;
            if (event.detail == SWT.MENU_KEYBOARD && menus != null) {
                Rectangle cell = lead >= 0 ? cell(lead) : new Rectangle(0, 0, 0, 0);
                Point at = toDisplay(cell.x + cell.width / 2, cell.y + cell.height);
                TimelineMenus.open(menus.legendMenu(this), at.x, at.y);
            }
        });
        addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_TAB_NEXT || event.detail == SWT.TRAVERSE_TAB_PREVIOUS) {
                event.doit = true;
            }
        });
        addListener(SWT.FocusIn, event -> redraw());
        addListener(SWT.FocusOut, event -> redraw());
        ScrollBar bar = getVerticalBar();
        if (bar != null) {
            bar.addListener(SWT.Selection, event -> {
                scrollY = bar.getSelection();
                redraw();
            });
        }
        addListener(SWT.MouseVerticalWheel, event -> {
            if (bar != null && bar.isVisible()) {
                scrollTo(scrollY - event.count * cellHeight);
            }
        });
        accessible();
        addListener(SWT.Dispose, event -> {
            for (Color color : colors.values()) {
                color.dispose();
            }
            colors.clear();
        });
    }

    public void setMenus(TimelineMenus menus) {
        this.menus = menus;
    }

    // ------------------------------------------------------------------
    // items and selection

    /** Shows the series {@code next}, keeping the selection of the names still shown. */
    public void setItems(List<String> next) {
        String leadName = lead >= 0 && lead < items.size() ? items.get(lead) : null;
        String anchorName = anchor >= 0 && anchor < items.size() ? items.get(anchor) : null;
        items = List.copyOf(next);
        selection.retainAll(items);
        lead = leadName == null ? -1 : items.indexOf(leadName);
        anchor = anchorName == null ? -1 : items.indexOf(anchorName);
        relayout();
    }

    public List<String> getItems() {
        return items;
    }

    /** The selected series, in the order of the legend. */
    public List<String> getSelection() {
        List<String> selected = new ArrayList<>();
        for (String item : items) {
            if (selection.contains(item)) {
                selected.add(item);
            }
        }
        return selected;
    }

    /** Selects {@code names} only (test probe and the keys). */
    public void setSelection(Collection<String> names) {
        selection.clear();
        for (String name : names) {
            if (items.contains(name)) {
                selection.add(name);
            }
        }
        redraw();
        getAccessible().selectionChanged();
    }

    /** "Select all event types" of the legacy menu. */
    public void selectAll() {
        selection.addAll(items);
        redraw();
        getAccessible().selectionChanged();
    }

    /** "Unselect all event types" of the legacy menu. */
    public void deselectAll() {
        selection.clear();
        redraw();
        getAccessible().selectionChanged();
    }

    /** The lines the items take now (the legend wraps them). */
    public int rows() {
        return items.isEmpty() ? 0 : (items.size() + columns - 1) / columns;
    }

    /** The items of a line. */
    public int columns() {
        return columns;
    }

    /** The bounds of item {@code index}, in the coordinates of the legend. */
    public Rectangle cell(int index) {
        int row = index / Math.max(1, columns);
        int column = index % Math.max(1, columns);
        return new Rectangle(column * cellWidth, row * cellHeight - scrollY, cellWidth, cellHeight);
    }

    /** The item at {@code (x, y)}, or the nearest one (as the legacy {@code locationToIndex}), or -1 without items. */
    public int itemAt(int x, int y) {
        if (items.isEmpty()) {
            return -1;
        }
        int row = Math.max(0, (y + scrollY) / Math.max(1, cellHeight));
        int column = Math.max(0, Math.min(columns - 1, x / Math.max(1, cellWidth)));
        return Math.min(items.size() - 1, row * columns + column);
    }

    // ------------------------------------------------------------------
    // layout and paint

    private void relayout() {
        GC gc = new GC(this);
        int widest = 0;
        int height;
        try {
            gc.setFont(getFont());
            for (String item : items) {
                widest = Math.max(widest, gc.textExtent(item).x);
            }
            height = gc.getFontMetrics().getHeight();
        } finally {
            gc.dispose();
        }
        cellWidth = CELL_PAD + SAMPLE + SAMPLE_GAP + widest + CELL_PAD;
        cellHeight = Math.max(height, SAMPLE) + CELL_PAD;
        Rectangle area = getClientArea();
        columns = Math.max(1, area.width / Math.max(1, cellWidth));
        ScrollBar bar = getVerticalBar();
        int total = rows() * cellHeight;
        if (bar != null) {
            bar.setValues(Math.min(scrollY, Math.max(0, total - area.height)), 0, Math.max(total, 1),
                    Math.max(1, Math.min(total, area.height)), cellHeight, Math.max(cellHeight, area.height));
            bar.setVisible(total > area.height);
            scrollY = bar.isVisible() ? bar.getSelection() : 0;
        }
        redraw();
    }

    private void scrollTo(int y) {
        ScrollBar bar = getVerticalBar();
        if (bar == null) {
            return;
        }
        bar.setSelection(Math.max(0, y));
        scrollY = bar.getSelection();
        redraw();
    }

    private void reveal(int index) {
        if (index < 0) {
            return;
        }
        Rectangle cell = cell(index);
        Rectangle area = getClientArea();
        if (cell.y < 0) {
            scrollTo(scrollY + cell.y);
        } else if (cell.y + cell.height > area.height) {
            scrollTo(scrollY + cell.y + cell.height - area.height);
        }
    }

    private Color color(RGB rgb) {
        return colors.computeIfAbsent(rgb, key -> new Color(getDisplay(), key));
    }

    /**
     * The background the legend paints: the theme's under a dark theme, the
     * background of a list under a light one (the legacy {@code Viewer.background}).
     */
    public Color paintBackground() {
        Color themed = TimelineCanvas.themeBackground(this);
        return TimelineCanvas.isDark(themed.getRGB()) ? themed : getDisplay().getSystemColor(SWT.COLOR_LIST_BACKGROUND);
    }

    private void paint(Event e) {
        GC gc = e.gc;
        Rectangle area = getClientArea();
        Color background = paintBackground();
        gc.setBackground(background);
        gc.fillRectangle(area);
        Set<String> hidden = state.getHiddenEvents();
        Set<String> excluded = state.getExcludedEvents();
        int ascent = gc.getFontMetrics().getAscent();
        for (int i = 0; i < items.size(); i++) {
            Rectangle cell = cell(i);
            if (cell.y + cell.height < 0 || cell.y > area.height) {
                continue;
            }
            String item = items.get(i);
            boolean selected = selection.contains(item);
            Color foreground = selected ? color(SELECTED_FOREGROUND) : TimelineCanvas.themeForeground(this);
            if (selected) {
                gc.setBackground(color(SELECTED_BACKGROUND));
                gc.fillRectangle(cell);
            }
            if (hidden.contains(item)) {
                foreground = color(HIDDEN_FOREGROUND);
            }
            int rgb = SeriesPalette.rgb(chart.colorOf(item));
            gc.setBackground(color(new RGB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF)));
            int sampleY = cell.y + (cell.height - SAMPLE) / 2;
            gc.fillRectangle(cell.x + CELL_PAD, sampleY, SAMPLE, SAMPLE);
            int textX = cell.x + CELL_PAD + SAMPLE + SAMPLE_GAP;
            int textY = cell.y + CELL_PAD / 2;
            gc.setForeground(foreground);
            gc.drawString(item, textX, textY, true);
            if (excluded.contains(item)) {
                // struck through, as the legacy TextAttribute.STRIKETHROUGH
                int width = gc.textExtent(item).x;
                int y = textY + ascent * 2 / 3;
                gc.drawLine(textX, y, textX + width, y);
            }
            if (i == lead && isFocusControl()) {
                gc.setForeground(TimelineCanvas.themeForeground(this));
                gc.drawFocus(cell.x, cell.y, cell.width, cell.height);
            }
        }
    }

    // ------------------------------------------------------------------
    // mouse and keys

    private void mouseDown(Event e) {
        setFocus();
        int index = itemAt(e.x, e.y);
        if (index < 0) {
            return;
        }
        if (e.button == 3) {
            // the legacy right button adds the item under the mouse to the selection
            selection.add(items.get(index));
            lead = index;
            if (anchor < 0) {
                anchor = index;
            }
        } else if (e.button == 1) {
            boolean ctrl = (e.stateMask & SWT.MOD1) != 0;
            boolean shift = (e.stateMask & SWT.SHIFT) != 0;
            if (shift && anchor >= 0) {
                if (!ctrl) {
                    selection.clear();
                }
                selectRange(anchor, index);
            } else if (ctrl) {
                String item = items.get(index);
                if (!selection.remove(item)) {
                    selection.add(item);
                }
                anchor = index;
            } else {
                selection.clear();
                selection.add(items.get(index));
                anchor = index;
            }
            lead = index;
        }
        redraw();
        getAccessible().setFocus(lead);
        getAccessible().selectionChanged();
    }

    private void mouseUp(Event e) {
        if (e.button == 3 && menus != null && !items.isEmpty()) {
            Point at = toDisplay(e.x, e.y);
            TimelineMenus.open(menus.legendMenu(this), at.x, at.y);
        }
    }

    private void selectRange(int from, int to) {
        for (int i = Math.min(from, to); i <= Math.max(from, to); i++) {
            selection.add(items.get(i));
        }
    }

    private void keyDown(Event e) {
        if (items.isEmpty()) {
            return;
        }
        boolean ctrl = (e.stateMask & SWT.MOD1) != 0;
        boolean shift = (e.stateMask & SWT.SHIFT) != 0;
        if (ctrl && (e.keyCode == 'a' || e.keyCode == 'A')) {
            selectAll();
            return;
        }
        int next;
        switch (e.keyCode) {
            case SWT.ARROW_LEFT -> next = lead - 1;
            case SWT.ARROW_RIGHT -> next = lead + 1;
            case SWT.ARROW_UP -> next = lead - columns;
            case SWT.ARROW_DOWN -> next = lead < 0 ? 0 : lead + columns;
            case SWT.HOME -> next = 0;
            case SWT.END -> next = items.size() - 1;
            default -> {
                if (e.character == ' ' && lead >= 0) {
                    String item = items.get(lead);
                    if (ctrl) {
                        if (!selection.remove(item)) {
                            selection.add(item);
                        }
                    } else {
                        selection.clear();
                        selection.add(item);
                    }
                    anchor = lead;
                    redraw();
                    getAccessible().selectionChanged();
                }
                return;
            }
        }
        next = Math.max(0, Math.min(items.size() - 1, next));
        if (shift && anchor >= 0) {
            selection.clear();
            selectRange(anchor, next);
        } else if (!ctrl) {
            selection.clear();
            selection.add(items.get(next));
            anchor = next;
        }
        lead = next;
        reveal(lead);
        redraw();
        getAccessible().setFocus(lead);
        getAccessible().selectionChanged();
        e.doit = false;
    }

    // ------------------------------------------------------------------
    // accessibility: a list of items

    private void accessible() {
        getAccessible().addAccessibleListener(new AccessibleAdapter() {
            @Override
            public void getName(AccessibleEvent e) {
                if (e.childID == ACC.CHILDID_SELF) {
                    e.result = Messages.getString("TimeLineGraph.legend");
                } else if (e.childID >= 0 && e.childID < items.size()) {
                    e.result = items.get(e.childID);
                }
            }
        });
        getAccessible().addAccessibleControlListener(new AccessibleControlAdapter() {
            @Override
            public void getChildAtPoint(AccessibleControlEvent e) {
                Point point = toControl(e.x, e.y);
                int index = getClientArea().contains(point) ? itemAt(point.x, point.y) : -1;
                e.childID = index < 0 ? ACC.CHILDID_SELF : index;
            }

            @Override
            public void getChildCount(AccessibleControlEvent e) {
                e.detail = items.size();
            }

            @Override
            public void getChildren(AccessibleControlEvent e) {
                Object[] children = new Object[items.size()];
                for (int i = 0; i < children.length; i++) {
                    children[i] = Integer.valueOf(i);
                }
                e.children = children;
            }

            @Override
            public void getFocus(AccessibleControlEvent e) {
                e.childID = isFocusControl() ? (lead >= 0 ? lead : ACC.CHILDID_SELF) : ACC.CHILDID_NONE;
            }

            @Override
            public void getLocation(AccessibleControlEvent e) {
                Rectangle bounds = e.childID >= 0 && e.childID < items.size() ? cell(e.childID) : getClientArea();
                Point at = toDisplay(bounds.x, bounds.y);
                e.x = at.x;
                e.y = at.y;
                e.width = bounds.width;
                e.height = bounds.height;
            }

            @Override
            public void getRole(AccessibleControlEvent e) {
                e.detail = e.childID == ACC.CHILDID_SELF ? ACC.ROLE_LIST : ACC.ROLE_LISTITEM;
            }

            @Override
            public void getSelection(AccessibleControlEvent e) {
                List<String> selected = LegendStrip.this.getSelection();
                if (selected.isEmpty()) {
                    e.childID = ACC.CHILDID_NONE;
                } else if (selected.size() == 1) {
                    e.childID = items.indexOf(selected.get(0));
                } else {
                    Object[] children = new Object[selected.size()];
                    for (int i = 0; i < children.length; i++) {
                        children[i] = Integer.valueOf(items.indexOf(selected.get(i)));
                    }
                    e.children = children;
                }
            }

            @Override
            public void getState(AccessibleControlEvent e) {
                if (e.childID == ACC.CHILDID_SELF) {
                    e.detail = ACC.STATE_NORMAL | (isFocusControl() ? ACC.STATE_FOCUSED : 0);
                    return;
                }
                int state = ACC.STATE_SELECTABLE | ACC.STATE_FOCUSABLE;
                if (e.childID >= 0 && e.childID < items.size() && selection.contains(items.get(e.childID))) {
                    state |= ACC.STATE_SELECTED;
                }
                if (e.childID == lead && isFocusControl()) {
                    state |= ACC.STATE_FOCUSED;
                }
                e.detail = state;
            }

            @Override
            public void getValue(AccessibleControlEvent e) {
                if (e.childID >= 0 && e.childID < items.size()) {
                    String item = items.get(e.childID);
                    StringBuilder value = new StringBuilder();
                    if (LegendStrip.this.state.getHiddenEvents().contains(item)) {
                        value.append(Messages.getString("TimeLineGraph.hideSeriesOnChart"));
                    }
                    if (LegendStrip.this.state.getExcludedEvents().contains(item)) {
                        if (value.length() > 0) {
                            value.append("; ");
                        }
                        value.append(Messages.getString("TimeLineGraph.filterEventFromResultSet"));
                    }
                    e.result = value.toString();
                }
            }
        });
    }
}
