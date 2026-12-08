package iped.rcp.views;

import java.lang.ref.WeakReference;
import java.util.concurrent.CancellationException;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.common.ProgressPopup;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Search bar part (task T016, FR-006): query field with the current syntax
 * and execution history (parity {@code QueryComboBox}), running searches
 * through {@link SearchService} off the UI thread (Jobs API, Principle V).
 * Each successful run swaps the active result set and publishes
 * {@code iped/rcp/results/CHANGED} (done inside the service).
 *
 * <p>
 * The bar also lists every item of a case as soon as it opens (task T150,
 * inventory BU-04; legacy {@code UICaseDataLoader}): on {@code case/OPENED},
 * which a runtime case switch also publishes, and at creation when the
 * session opened before the workbench rendered (a case passed on the command
 * line). The run button stays disabled while any search of the bar runs, the
 * listing included.
 *
 * <p>
 * The history of the combo is the {@link SearchHistory}, which the context
 * menu of the results views also writes (task T153: "Import keywords" and
 * "Clear search history"); the combo shows it anew after each change.
 *
 * <p>
 * A search of the bar (Enter in the field or the run button) shows the
 * progress window of the legacy searches when it lasts (task T151, inventory
 * BU-03; legacy {@code UICaseSearchFilterListener.onStart}): "Searching..."
 * with a bar and a cancel button ({@link ProgressPopup}). The cancel stops the
 * search ({@link SearchService.SearchCancel}) and the listing stays as it was,
 * as in the legacy; the run button is enabled again at once.
 */
public class SearchBarPart {

    /** SWTBot widget ids (consumed by TriageFlowTest - T014). */
    public static final String QUERY_WIDGET_ID = "iped.rcp.views.searchbar.query";
    public static final String RUN_WIDGET_ID = "iped.rcp.views.searchbar.run";

    /** SWT data key SWTBot uses to look widgets up (shared by all parts). */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchBarPart.class);

    @Inject
    private SearchService searchService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private IEventBroker eventBroker;

    /** The topics of the bar (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    private Combo queryCombo;
    private Button runButton;

    /**
     * UI thread only: the session whose initial listing was scheduled (one
     * listing per session). Weak because the parts never keep a session: once
     * its case closes, the session (and the closed engine source it still
     * holds) must not stay reachable from this part until the next case
     * opens, which may never happen (an Open Case that fails after closing
     * the case that was open). An open session is held by the session
     * service, so the reference never clears while the session is open.
     */
    private WeakReference<CaseSession> listedSession = new WeakReference<>(null);

    /** UI thread only: searches of this bar still running; the run button is enabled at zero. */
    private int runningSearches;

    @PostConstruct
    public void createComposite(Composite parent) {
        Composite bar = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(2, false);
        layout.marginHeight = 4;
        bar.setLayout(layout);

        queryCombo = new Combo(bar, SWT.DROP_DOWN);
        queryCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        queryCombo.setData(SWTBOT_KEY, QUERY_WIDGET_ID);
        queryCombo.setToolTipText(Messages.getString("SearchBar.Hint"));
        showHistory();
        Runnable stopListening = SearchHistory.addListener(this::showHistory);
        queryCombo.addListener(SWT.Dispose, event -> stopListening.run());
        queryCombo.addListener(SWT.DefaultSelection, event -> runSearch());

        runButton = new Button(bar, SWT.PUSH);
        runButton.setText(Messages.getString("SearchBar.Run"));
        runButton.setData(SWTBOT_KEY, RUN_WIDGET_ID);
        runButton.addListener(SWT.Selection, event -> runSearch());

        // T195: the topic through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while it was being
        // delivered); a case passed on the command line opens before the
        // workbench renders: its case/OPENED went out before this part existed
        subscriptions = new UiEventSubscriptions(eventBroker).on(UiEventTopics.CASE_OPENED, Object.class,
                this::onCaseOpened);
        listOpenCase();
    }

    /** The part goes: no event reaches it any more (task T195). */
    @PreDestroy
    void unsubscribe() {
        if (subscriptions != null) {
            subscriptions.close();
        }
    }

    /**
     * A case session reached READY: at boot, on File ▸ Open Case or Recent
     * Cases, or on the near-live open after New Case. It is listed like the
     * legacy UI lists a case it loads.
     */
    private void onCaseOpened(Object payload) {
        listOpenCase();
    }

    /**
     * Lists every item of the open case (the empty query: match-all through
     * the active filters) off the UI thread, once per session. The service
     * drops the listing when a search or a filter refresh got listed first.
     */
    private void listOpenCase() {
        if (runButton == null || runButton.isDisposed()) {
            return;
        }
        CaseSession session = sessionManager.getSession();
        if (session == null || session == listedSession.get()) {
            return;
        }
        listedSession = new WeakReference<>(session);
        searchStarted();
        Job job = Job.create(Messages.getString("SearchBar.Searching"), (IProgressMonitor monitor) -> {
            try {
                searchService.runInitialListing();
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                // the case was closed or switched before its listing ended
                LOGGER.debug("Initial listing cancelled: {}", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Initial listing of the case failed", e);
                return Status.error(e.getMessage(), e);
            } finally {
                uiSync.asyncExec(this::searchEnded);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void runSearch() {
        String queryText = queryCombo.getText();
        searchStarted();
        // the progress window of the legacy searches, with its cancel (T151)
        SearchService.SearchCancel cancel = new SearchService.SearchCancel();
        ProgressPopup progress = new ProgressPopup(runButton.getDisplay(),
                () -> runButton.isDisposed() ? null : runButton.getShell(), ProgressPopup.searchingNote());
        progress.setIndeterminate();
        // the search ends once for the run button: at the cancel, or when the job ends (UI thread)
        boolean[] ended = new boolean[1];
        Runnable end = () -> {
            if (!ended[0]) {
                ended[0] = true;
                searchEnded();
            }
        };
        progress.onCancel(() -> {
            cancel.cancel();
            end.run();
        });
        progress.schedule();
        Job job = Job.create(Messages.getString("SearchBar.Searching"), (IProgressMonitor monitor) -> {
            try {
                if (searchService.runSearch(queryText, cancel) == null) {
                    // a newer listing was installed first and stays in the table
                    // (task T194); the query ran, so the history keeps it
                    LOGGER.debug("Search '{}' superseded by a newer listing", queryText);
                }
                uiSync.asyncExec(() -> {
                    if (!queryCombo.isDisposed()) {
                        SearchHistory.add(queryText);
                    }
                    end.run();
                });
                return Status.OK_STATUS;
            } catch (CancellationException e) {
                // the cancel of the progress window: the listing stays as it was
                LOGGER.info("Search '{}' canceled by the user", queryText);
                uiSync.asyncExec(end);
                return Status.CANCEL_STATUS;
            } catch (SessionClosedException e) {
                // no case open, or the case was closed or switched while the
                // search ran (Open Case, Recent Cases, near-live open after
                // New Case, shutdown): nothing to show, a cancellation
                LOGGER.debug("Search '{}' cancelled: {}", queryText, e.getMessage());
                uiSync.asyncExec(end);
                return Status.CANCEL_STATUS;
            } catch (IllegalArgumentException e) {
                uiSync.asyncExec(() -> {
                    end.run();
                    if (!runButton.isDisposed()) {
                        MessageDialog.openError(runButton.getShell(),
                                Messages.getString("UISearcher.Error.Title"),
                                Messages.getString("UISearcher.Error.Msg") + " " + e.getMessage());
                    }
                });
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Search failed", e);
                uiSync.asyncExec(end);
                return new Status(IStatus.ERROR, "iped.rcp.views", e.getMessage(), e);
            } finally {
                progress.close();
            }
        });
        job.setUser(true);
        job.schedule();
    }

    /** A search of this bar starts (UI thread): the run button waits for all of them to end. */
    private void searchStarted() {
        runningSearches++;
        runButton.setEnabled(false);
    }

    /** A search of this bar ended (UI thread). */
    private void searchEnded() {
        runningSearches = Math.max(0, runningSearches - 1);
        if (!runButton.isDisposed()) {
            runButton.setEnabled(runningSearches == 0);
        }
    }

    /**
     * Lists the {@link SearchHistory} in the combo, keeping the text of the
     * field (QueryComboBox parity: most recent first, no duplicates, capped).
     */
    private void showHistory() {
        if (queryCombo == null || queryCombo.isDisposed()) {
            return;
        }
        String text = queryCombo.getText();
        queryCombo.removeAll();
        for (String entry : SearchHistory.load()) {
            queryCombo.add(entry);
        }
        queryCombo.setText(text);
    }
}
