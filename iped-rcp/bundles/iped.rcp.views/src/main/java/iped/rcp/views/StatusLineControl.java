package iped.rcp.views;

import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.StatusLineTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.utils.LocalizedFormat;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Named;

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
 * the line shows the status text of the selected item (its path, with the
 * case folder in a multicase; inventory VW-22), read off the UI thread from
 * the shared selection ({@link UiEventTopics#SELECTION_KEY}) through
 * {@link ItemAccessService#statusText}, so it follows every selection that
 * loads the viewers even while no viewer part is open; and, while the first
 * access to an evidence image or container opens it, the legacy "Opening
 * evidence" indicator with an indeterminate bar (VW-23; the legacy UI showed
 * it in a small modal box), which the viewer pipeline posts as
 * {@link StatusLineTopics#EVIDENCE_OPENING} of {@code iped.rcp.core} (rule
 * (8): this bundle does not depend on the viewers).
 *
 * <p>
 * The control takes its topics through the event broker
 * ({@link UiEventSubscriptions}, task T195), never through
 * {@code @UIEventTopic}: the e4 supplier of that annotation could fail the
 * creation of the control when one of its topics was being delivered to
 * another subscriber (the {@code results/CHANGED} of the listing of the case,
 * which runs in a job while the window renders), and the window then had no
 * status line until it closed.
 */
public class StatusLineControl {

    /** SWTBot widget id of the count label (contract of the UI tests). */
    public static final String COUNT_WIDGET_ID = "iped.rcp.views.statusline.count";

    /** SWTBot widget id of the item path label (task T127). */
    public static final String PATH_WIDGET_ID = "iped.rcp.views.statusline.path";

    /** SWTBot widget id of the "Opening evidence" label (task T127). */
    public static final String OPENING_WIDGET_ID = "iped.rcp.views.statusline.opening";

    private static final Logger LOGGER = LoggerFactory.getLogger(StatusLineControl.class);

    @Inject
    private SearchService searchService;

    @Inject
    private ItemAccessService itemAccess;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private IEventBroker eventBroker;

    /** The topics of the line (task T195); closed when the control goes. */
    private UiEventSubscriptions subscriptions;

    /** Stamp of the latest selection: the path read for an older one is dropped. */
    private final AtomicLong pathStamp = new AtomicLong();
    /** Job reading the path of the latest selection. UI thread. */
    private Job pathJob;
    /** Path text to show, kept for a selection injected before the controls exist. UI thread. */
    private String currentPath = ""; //$NON-NLS-1$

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
        showPath(currentPath);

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

        // T195: the topics through the broker (never @UIEventTopic), then the
        // result set of the moment: one listed before the window rendered, or
        // before the subscription, sends no event to this control (the opening
        // indicator has no state to read: the viewers open an evidence only for
        // a selection, and the window has no selection when it creates its trim)
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.RESULTS_CHANGED, Long.class, this::onResultsChanged)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed)
                .on(StatusLineTopics.EVIDENCE_OPENING, Boolean.class, this::onEvidenceOpening);
        showCount(searchService.getCurrent());
    }

    /** The control goes (the window closes): no event reaches it any more (task T195). */
    @PreDestroy
    void unsubscribe() {
        if (subscriptions != null) {
            subscriptions.close();
        }
    }

    /** New active result set: always read the current one, so a late event never shows a superseded count. */
    private void onResultsChanged(Long generation) {
        showCount(searchService.getCurrent());
    }

    /** The result set of a closed case is gone (the service dropped it inside the close). */
    private void onCaseClosed(Object payload) {
        showCount(null);
        clearPath();
        showOpening(false);
    }

    /**
     * New shared item selection (task T127, inventory VW-22): the line shows
     * the status text of its active item, read in a job (the stored document,
     * and the case folder in a multicase); a selection without an active item
     * empties it. Every part that loads the viewers publishes through this
     * key, on the UI thread.
     */
    @Inject
    @Optional
    public void onSelection(@Named(UiEventTopics.SELECTION_KEY) @Optional SelectionContext selection) {
        ItemId active = selection == null ? null : selection.activeItem();
        if (active == null || itemAccess == null) {
            clearPath();
            return;
        }
        long stamp = cancelPathJob();
        Job job = Job.create("Read the status-line path of the selected item", monitor -> { //$NON-NLS-1$
            String text = statusText(active);
            if (!monitor.isCanceled() && stamp == pathStamp.get()) {
                uiSync.asyncExec(() -> {
                    if (stamp == pathStamp.get()) {
                        showPath(text);
                    }
                });
            }
        });
        job.setSystem(true);
        job.setPriority(Job.INTERACTIVE);
        pathJob = job;
        job.schedule();
    }

    /** First access to an evidence started ({@code true}) or ended (task T127). */
    private void onEvidenceOpening(Boolean opening) {
        showOpening(Boolean.TRUE.equals(opening));
    }

    /**
     * Status text of {@code item}; a failure (the case closed or was swapped
     * during the read) leaves the line empty. Job thread.
     */
    private String statusText(ItemId item) {
        try {
            return itemAccess.statusText(item);
        } catch (RuntimeException e) {
            LOGGER.debug("No status text for item {}: {}", item, e.toString());
            return ""; //$NON-NLS-1$
        }
    }

    /** Drops the path read in progress and empties the line. UI thread. */
    private void clearPath() {
        cancelPathJob();
        showPath(""); //$NON-NLS-1$
    }

    /** Cancels the path read in progress; returns the stamp of the new selection. UI thread. */
    private long cancelPathJob() {
        long stamp = pathStamp.incrementAndGet();
        if (pathJob != null) {
            pathJob.cancel();
            pathJob = null;
        }
        return stamp;
    }

    private void showPath(String text) {
        currentPath = text == null ? "" : text; //$NON-NLS-1$
        if (pathLabel == null || pathLabel.isDisposed()) {
            return;
        }
        if (!currentPath.equals(pathLabel.getText())) {
            pathLabel.setText(currentPath);
            pathLabel.setToolTipText(currentPath.isEmpty() ? null : currentPath);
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
