package iped.rcp.views;

import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;

import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.StatusLineTopics;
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
 * The count sits at the right end of the line. Since task T127 the rest of
 * the line shows the status text of the item the viewers show (its path, with
 * the case folder in a multicase; inventory VW-22) and, while the first
 * access to an evidence image or container opens it, the legacy "Opening
 * evidence" indicator with an indeterminate bar (VW-23; the legacy UI showed
 * it in a small modal box). Both arrive as {@link StatusLineTopics} of
 * {@code iped.rcp.core}, posted by the viewer pipeline (rule (8)).
 */
public class StatusLineControl {

    /** SWTBot widget id of the count label (contract of the UI tests). */
    public static final String COUNT_WIDGET_ID = "iped.rcp.views.statusline.count";

    /** SWTBot widget id of the item path label (task T127). */
    public static final String PATH_WIDGET_ID = "iped.rcp.views.statusline.path";

    /** SWTBot widget id of the "Opening evidence" label (task T127). */
    public static final String OPENING_WIDGET_ID = "iped.rcp.views.statusline.opening";

    @Inject
    private SearchService searchService;

    private Label countLabel;
    private Label pathLabel;
    private Composite openingBox;
    private Label openingLabel;

    @PostConstruct
    public void createControls(Composite parent) {
        // the trim renderer binds the last child created in the parent
        Composite line = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(3, false);
        layout.marginHeight = 1;
        layout.marginWidth = 6;
        line.setLayout(layout);

        pathLabel = new Label(line, SWT.LEFT);
        GridData pathData = new GridData(SWT.FILL, SWT.CENTER, true, true);
        pathData.widthHint = 0; // never widens the window: the label takes what is left
        pathLabel.setLayoutData(pathData);
        pathLabel.setData(SearchBarPart.SWTBOT_KEY, PATH_WIDGET_ID);

        openingBox = new Composite(line, SWT.NONE);
        GridLayout openingLayout = new GridLayout(2, false);
        openingLayout.marginHeight = 0;
        openingLayout.marginWidth = 0;
        openingBox.setLayout(openingLayout);
        GridData openingData = new GridData(SWT.END, SWT.CENTER, false, true);
        openingData.exclude = true;
        openingBox.setLayoutData(openingData);
        openingBox.setVisible(false);
        openingLabel = new Label(openingBox, SWT.NONE);
        openingLabel.setText(Messages.getString("FileProcessor.OpeningEvidence")); //$NON-NLS-1$
        openingLabel.setData(SearchBarPart.SWTBOT_KEY, OPENING_WIDGET_ID);
        ProgressBar openingBar = new ProgressBar(openingBox, SWT.HORIZONTAL | SWT.INDETERMINATE);
        GridData barData = new GridData(SWT.FILL, SWT.CENTER, false, false);
        barData.widthHint = 100;
        openingBar.setLayoutData(barData);

        countLabel = new Label(line, SWT.RIGHT);
        countLabel.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, true));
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
        showPath(""); //$NON-NLS-1$
        showOpening(false);
    }

    /** Status text of the item the viewers show (task T127; empty: none). */
    @Inject
    @Optional
    public void onItemPath(@UIEventTopic(StatusLineTopics.ITEM_PATH) String text) {
        showPath(text);
    }

    /** First access to an evidence started ({@code true}) or ended (task T127). */
    @Inject
    @Optional
    public void onEvidenceOpening(@UIEventTopic(StatusLineTopics.EVIDENCE_OPENING) Boolean opening) {
        showOpening(Boolean.TRUE.equals(opening));
    }

    private void showPath(String text) {
        if (pathLabel == null || pathLabel.isDisposed()) {
            return;
        }
        String shown = text == null ? "" : text; //$NON-NLS-1$
        if (!shown.equals(pathLabel.getText())) {
            pathLabel.setText(shown);
            pathLabel.setToolTipText(shown.isEmpty() ? null : shown);
        }
    }

    private void showOpening(boolean opening) {
        if (openingBox == null || openingBox.isDisposed() || openingBox.getVisible() == opening) {
            return;
        }
        ((GridData) openingBox.getLayoutData()).exclude = !opening;
        openingBox.setVisible(opening);
        openingBox.getParent().layout(true, true);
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
