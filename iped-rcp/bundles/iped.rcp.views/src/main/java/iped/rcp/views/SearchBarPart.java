package iped.rcp.views;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.osgi.service.prefs.BackingStoreException;
import org.osgi.service.prefs.Preferences;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import jakarta.annotation.PostConstruct;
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
 */
public class SearchBarPart {

    /** SWTBot widget ids (consumed by TriageFlowTest - T014). */
    public static final String QUERY_WIDGET_ID = "iped.rcp.views.searchbar.query";
    public static final String RUN_WIDGET_ID = "iped.rcp.views.searchbar.run";

    /** SWT data key SWTBot uses to look widgets up (shared by all parts). */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchBarPart.class);

    private static final String PREFS_NODE = "iped.rcp.views";
    private static final String PREF_HISTORY = "search.history";
    private static final String HISTORY_SEPARATOR = "\n";
    private static final int HISTORY_LIMIT = 50;

    @Inject
    private SearchService searchService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private UISynchronize uiSync;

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
        for (String entry : loadHistory()) {
            queryCombo.add(entry);
        }
        queryCombo.addListener(SWT.DefaultSelection, event -> runSearch());

        runButton = new Button(bar, SWT.PUSH);
        runButton.setText(Messages.getString("SearchBar.Run"));
        runButton.setData(SWTBOT_KEY, RUN_WIDGET_ID);
        runButton.addListener(SWT.Selection, event -> runSearch());

        // a case passed on the command line opens before the workbench
        // renders: its case/OPENED may have gone out before this part existed
        listOpenCase();
    }

    /**
     * A case session reached READY: at boot, on File ▸ Open Case or Recent
     * Cases, or on the near-live open after New Case. It is listed like the
     * legacy UI lists a case it loads.
     */
    @Inject
    @Optional
    public void onCaseOpened(@UIEventTopic(UiEventTopics.CASE_OPENED) Object payload) {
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
        Job job = Job.create(Messages.getString("SearchBar.Searching"), (IProgressMonitor monitor) -> {
            try {
                searchService.runSearch(queryText);
                uiSync.asyncExec(() -> {
                    if (!queryCombo.isDisposed()) {
                        addToHistory(queryText);
                    }
                    searchEnded();
                });
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                // no case open, or the case was closed or switched while the
                // search ran (Open Case, Recent Cases, near-live open after
                // New Case, shutdown): nothing to show, a cancellation
                LOGGER.debug("Search '{}' cancelled: {}", queryText, e.getMessage());
                uiSync.asyncExec(this::searchEnded);
                return Status.CANCEL_STATUS;
            } catch (IllegalArgumentException e) {
                uiSync.asyncExec(() -> {
                    searchEnded();
                    if (!runButton.isDisposed()) {
                        MessageDialog.openError(runButton.getShell(),
                                Messages.getString("UISearcher.Error.Title"),
                                Messages.getString("UISearcher.Error.Msg") + " " + e.getMessage());
                    }
                });
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("Search failed", e);
                uiSync.asyncExec(this::searchEnded);
                return new Status(IStatus.ERROR, "iped.rcp.views", e.getMessage(), e);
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

    /** Most recent first, no duplicates, capped (QueryComboBox parity). */
    private void addToHistory(String queryText) {
        if (queryText == null || queryText.isBlank()) {
            return;
        }
        List<String> history = new ArrayList<>(List.of(queryCombo.getItems()));
        history.remove(queryText);
        history.add(0, queryText);
        while (history.size() > HISTORY_LIMIT) {
            history.remove(history.size() - 1);
        }
        String text = queryCombo.getText();
        queryCombo.removeAll();
        for (String entry : history) {
            queryCombo.add(entry);
        }
        queryCombo.setText(text);
        saveHistory(history);
    }

    private List<String> loadHistory() {
        String stored = prefs().get(PREF_HISTORY, "");
        List<String> history = new ArrayList<>();
        for (String entry : stored.split(HISTORY_SEPARATOR)) {
            if (!entry.isBlank()) {
                history.add(entry);
            }
        }
        return history;
    }

    private void saveHistory(List<String> history) {
        Preferences prefs = prefs();
        prefs.put(PREF_HISTORY, String.join(HISTORY_SEPARATOR, history));
        try {
            prefs.flush();
        } catch (BackingStoreException e) {
            LOGGER.warn("Could not persist search history", e);
        }
    }

    private static Preferences prefs() {
        return InstanceScope.INSTANCE.getNode(PREFS_NODE);
    }
}
