package iped.rcp.views.filters;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Scale;
import org.eclipse.swt.widgets.Shell;

import iped.rcp.core.filters.AppliedFilters.Filter;
import iped.rcp.core.filters.AppliedFilters.Filterer;
import iped.rcp.core.filters.DefinedFilter;
import iped.rcp.core.i18n.Messages;
import iped.rcp.views.SearchBarPart;

/**
 * The menu of a node of the list of the applied filters (task T235, inventory
 * FI-14): the legacy {@code FiltererMenu} ({@code FiltererMenu.java:28-105},
 * opened by {@code FiltersPanel.java:244-273}) with its slider
 * ({@code SliderMenuItem.java:25-55}), on a small popup shell, because a
 * native menu holds no slider. It holds what applies to the node, as the
 * legacy {@code setContext} shows it:
 * <ul>
 * <li>"Clear filters" ({@code FiltererMenu.clearFilters}) on a filterer with
 * filters;</li>
 * <li>"Go to the referenced item" ({@code FiltererMenu.goToItem}) on a filter
 * that references an item of the case (the similarity searches of an item,
 * the legacy {@code IItemRef} with an id);</li>
 * <li>the slider of the threshold, 0 to 100, under the text
 * {@code <Value>:<n>}, on a filter with a threshold (the minimum score of the
 * similar faces, the percentage of the similar documents; the legacy
 * {@code IQuantifiableFilter}). The threshold applies when the menu closes,
 * as the legacy lists again when its menu hides after the slider moved
 * ({@code FiltererMenu.setVisible}).</li>
 * </ul>
 * The texts are those of the legacy, read as it reads them (without
 * {@code MessageFormat}). The legacy text of the slider is the English
 * {@code "Value:"} in every language, without a key; the catalogs have no
 * key of their own for it, so the word "Value" of the desktop catalog
 * ({@code GraphAnalysis.Value}) stands for it (inventory divergence DV-130).
 * The legacy menu of a node without any of these shows only its separator;
 * here such a node opens no menu. An action chosen closes the menu, as does
 * a click elsewhere or Esc. UI thread only.
 */
public final class FiltererMenu {

    /** SWTBot id of the shell of the menu. */
    public static final String SHELL_ID = "iped.rcp.views.filters.menu";

    /** SWTBot id of "Clear filters". */
    public static final String CLEAR_WIDGET_ID = "iped.rcp.views.filters.menu.clear";

    /** SWTBot id of "Go to the referenced item". */
    public static final String GO_TO_WIDGET_ID = "iped.rcp.views.filters.menu.goto";

    /** SWTBot id of the slider of the threshold. */
    public static final String THRESHOLD_WIDGET_ID = "iped.rcp.views.filters.menu.threshold";

    /** SWTBot id of the text over the slider. */
    public static final String THRESHOLD_LABEL_WIDGET_ID = "iped.rcp.views.filters.menu.thresholdLabel";

    /** Width of the slider (the legacy item is 100 pixels wide, from the width of its menu on). */
    private static final int SLIDER_WIDTH = 150;

    /** What the menu does for the panel. */
    public interface Actions {

        /** Takes the filters of {@code filterer} out and lists again. */
        void clear(Filterer filterer);

        /** Highlights the item {@code filter} references in the results table, or says it is not listed. */
        void goTo(Filter filter);

        /** Applies {@code threshold} to {@code filter} and lists again. */
        void threshold(Filter filter, int threshold);
    }

    private FiltererMenu() {
    }

    /**
     * Whether {@code node}, a {@link Filterer} or a {@link Filter} of the
     * list, has an action in the menu.
     */
    static boolean hasActions(Object node) {
        if (node instanceof Filterer filterer) {
            return filterer.hasFilters();
        }
        return node instanceof Filter filter && (filter.item() != null || filter.threshold() != null);
    }

    /**
     * Opens the menu of {@code node} at {@code location} (display
     * coordinates), over {@code parent}; nothing when the node has no action.
     *
     * @return the shell of the menu, or {@code null}
     */
    static Shell open(Shell parent, Point location, Object node, Actions actions) {
        if (!hasActions(node)) {
            return null;
        }
        Shell popup = new Shell(parent, SWT.ON_TOP | SWT.TOOL | SWT.NO_TRIM);
        popup.setData(SearchBarPart.SWTBOT_KEY, SHELL_ID);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 4;
        layout.marginHeight = 4;
        layout.verticalSpacing = 2;
        popup.setLayout(layout);

        if (node instanceof Filterer filterer) {
            Button clear = item(popup, Messages.getString("FiltererMenu.clearFilters"), CLEAR_WIDGET_ID); //$NON-NLS-1$
            clear.addListener(SWT.Selection, event -> {
                popup.dispose();
                actions.clear(filterer);
            });
        }
        if (node instanceof Filter filter) {
            Scale slider = null;
            if (filter.item() != null) {
                Button goTo = item(popup, Messages.getString("FiltererMenu.goToItem"), GO_TO_WIDGET_ID); //$NON-NLS-1$
                goTo.addListener(SWT.Selection, event -> {
                    popup.dispose();
                    actions.goTo(filter);
                });
            }
            if (filter.threshold() != null) {
                slider = slider(popup, filter.threshold());
            }
            if (slider != null) {
                // the threshold applies when the menu closes, whatever closes it
                Scale threshold = slider;
                int start = filter.threshold();
                int[] value = { start };
                threshold.addListener(SWT.Selection, event -> value[0] = threshold.getSelection());
                popup.addListener(SWT.Dispose, event -> {
                    if (value[0] != start) {
                        actions.threshold(filter, value[0]);
                    }
                });
            }
        }

        popup.pack();
        popup.setLocation(onScreen(popup, location));
        popup.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_ESCAPE) {
                event.doit = false;
                popup.dispose();
            }
        });
        // a click elsewhere closes the menu, after the event that deactivated it
        popup.addListener(SWT.Deactivate, event -> popup.getDisplay().asyncExec(() -> {
            if (!popup.isDisposed()) {
                popup.dispose();
            }
        }));
        popup.open();
        return popup;
    }

    /** An item of the menu: a flat push button with the text on the left. */
    private static Button item(Shell popup, String text, String widgetId) {
        Button button = new Button(popup, SWT.PUSH | SWT.FLAT);
        button.setAlignment(SWT.LEFT);
        button.setText(text);
        button.setData(SearchBarPart.SWTBOT_KEY, widgetId);
        button.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        return button;
    }

    /**
     * The slider of the threshold, 0 to 100, at {@code threshold}, after a
     * separator, under its text (legacy {@code SliderMenuItem}: the text above
     * the slider, which follows it).
     */
    private static Scale slider(Shell popup, int threshold) {
        Label separator = new Label(popup, SWT.SEPARATOR | SWT.HORIZONTAL);
        separator.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Label text = new Label(popup, SWT.NONE);
        text.setData(SearchBarPart.SWTBOT_KEY, THRESHOLD_LABEL_WIDGET_ID);
        text.setText(thresholdText(threshold));
        text.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Scale slider = new Scale(popup, SWT.HORIZONTAL);
        slider.setMinimum(DefinedFilter.MIN_THRESHOLD);
        slider.setMaximum(DefinedFilter.MAX_THRESHOLD);
        slider.setIncrement(1);
        slider.setPageIncrement(10);
        slider.setSelection(threshold);
        slider.setData(SearchBarPart.SWTBOT_KEY, THRESHOLD_WIDGET_ID);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = SLIDER_WIDTH;
        slider.setLayoutData(data);
        slider.addListener(SWT.Selection, event -> {
            text.setText(thresholdText(slider.getSelection()));
            text.requestLayout();
        });
        return slider;
    }

    /** The text over the slider: {@code <Value>:<n>}, as the legacy {@code "Value:" + n}. */
    static String thresholdText(int threshold) {
        return Messages.getString("GraphAnalysis.Value") + ":" + threshold; //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** {@code location}, moved so that the whole menu is on the monitor of the parent. */
    private static Point onScreen(Shell popup, Point location) {
        Rectangle area = popup.getParent() != null ? popup.getParent().getMonitor().getClientArea()
                : popup.getDisplay().getPrimaryMonitor().getClientArea();
        Point size = popup.getSize();
        int x = Math.max(area.x, Math.min(location.x, area.x + area.width - size.x));
        int y = Math.max(area.y, Math.min(location.y, area.y + area.height - size.y));
        return new Point(x, y);
    }
}
