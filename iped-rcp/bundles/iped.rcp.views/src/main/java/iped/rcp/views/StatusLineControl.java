package iped.rcp.views;

import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;

import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.utils.LocalizedFormat;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

/**
 * Status line of the main window (task T150, inventory BU-04, US1 scenario
 * 1): a tool control in the bottom trim bar of {@code Application.e4xmi}
 * (tagged {@code stretch}, so it spans the window) showing how many items the
 * active result set lists, the count the legacy UI shows in the header of the
 * first results column ({@code UICaseSearchFilterListener}), with the same
 * localized digit grouping ({@link LocalizedFormat}). It follows every new
 * result set (search, filter, sort, near-live refresh and the listing of a
 * case that was just opened) and goes blank when the case closes.
 *
 * <p>
 * The count sits at the right end of the line, leaving the rest for the path
 * of the selected item (task T127).
 */
public class StatusLineControl {

    /** SWTBot widget id of the count label (contract of the UI tests). */
    public static final String COUNT_WIDGET_ID = "iped.rcp.views.statusline.count";

    @Inject
    private SearchService searchService;

    private Label countLabel;

    @PostConstruct
    public void createControls(Composite parent) {
        // the trim renderer binds the last child created in the parent
        Composite line = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginHeight = 1;
        layout.marginWidth = 6;
        line.setLayout(layout);

        countLabel = new Label(line, SWT.RIGHT);
        countLabel.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, true));
        countLabel.setData(SearchBarPart.SWTBOT_KEY, COUNT_WIDGET_ID);

        // a result set listed before the window rendered
        showCount(searchService.getCurrent());
    }

    /** New active result set: always read the current one, so a late event never shows a superseded count. */
    @Inject
    @Optional
    public void onResultsChanged(@UIEventTopic(UiEventTopics.RESULTS_CHANGED) Long generation) {
        showCount(searchService.getCurrent());
    }

    /** The result set of a closed case is gone (the service dropped it inside the close). */
    @Inject
    @Optional
    public void onCaseClosed(@UIEventTopic(UiEventTopics.CASE_CLOSED) Object payload) {
        showCount(null);
    }

    private void showCount(ResultSet current) {
        if (countLabel == null || countLabel.isDisposed()) {
            return;
        }
        String text = current == null ? "" : countText(current.size());
        if (!text.equals(countLabel.getText())) {
            countLabel.setText(text);
            countLabel.getParent().layout(true);
        }
    }

    /**
     * Status-line text for a result of {@code count} items: the catalog
     * label with the number in the UI locale's digit grouping.
     */
    public static String countText(int count) {
        // cast: a single String argument would pick the getString(bundle, key) overload
        return Messages.getString("RcpStatus.ItemCount", (Object) LocalizedFormat.format(count));
    }
}
