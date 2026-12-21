package iped.rcp.views;

import java.lang.ref.WeakReference;
import java.util.List;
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
import org.eclipse.swt.widgets.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.bookmarks.CheckedCount;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.export.TriageMode;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.QueryChoices;
import iped.rcp.core.search.QuerySyntaxException;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.common.ProgressPopup;
import iped.rcp.views.export.ExportActions;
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
 * Before the history the combo lists the keywords of the open case, then the
 * legacy separator (task T200, inventory BU-02; legacy
 * {@code BookmarksController.updateUIHistory}, {@link QueryChoices}): a job
 * reads them when a case opens, is switched or reloaded near-live, and the
 * combo drops them when the case closes. An entry chosen in the list (a
 * keyword or a query of the history) is searched at once, as the legacy
 * {@code comboBoxChanged} does ({@code AppListener.java:122-142}); the keys
 * and the mouse wheel only show the entries in the field, and Enter searches
 * for the one shown, also the Enter that closes the open list. The separator
 * is no query: choosing it, or Enter or the run button with its text, empties
 * the field and searches for nothing (divergence DV-116: the legacy then lists
 * the case with the empty query). A keyword of the case, a blank query and
 * the separator never enter the history ({@code addToRecentSearches},
 * {@code BookmarksController.java:60-62}). A query is searched, kept in the
 * history and shown in the field without the blanks at its ends, as the legacy
 * trims it (task T222, inventory BU-02; {@code AppListener.java:130-132}); the
 * separator is compared as it is, as in the legacy.
 *
 * <p>
 * A search of the bar (Enter in the field or the run button) shows the
 * progress window of the legacy searches when it lasts (task T151, inventory
 * BU-03; legacy {@code UICaseSearchFilterListener.onStart}): "Searching..."
 * with a bar and a cancel button ({@link ProgressPopup}). The cancel stops the
 * search ({@link SearchService.SearchCancel}) and the listing stays as it was,
 * as in the legacy; the run button is enabled again at once.
 *
 * <p>
 * A query that does not parse lists nothing (task T257, inventory BU-08): the
 * service lists its empty result set, as the legacy listing
 * ({@code AppListener.java:61,88-102}), and the bar shows the error dialog of
 * the legacy searcher with the message of the parser
 * ({@code UISearcher.Error.Title}, {@code UISearcher.Error.Msg}; divergence
 * DV-135: the legacy shows none for the search). The query stays the query of
 * the listings (task T222), so the listings after it — a filter, a recount,
 * the timeline view — list nothing either, without a dialog, until a search
 * that parses.
 *
 * <p>
 * At the end of the bar, as at the end of the legacy {@code topPanel}
 * ({@code App.java:554,598}), the "check/uncheck all" box (task T185,
 * inventory TB-15): its text counts the checked items and the items of the
 * case, {@code "checked / total"} in the localized number format
 * ({@link CheckedCount}, legacy {@code BookmarksController.updateUI},
 * {@code BookmarksController.java:97-99}; in a multicase the totals of every
 * case), and it is ticked while some item is checked. It shows the count anew
 * at every {@code bookmarks/CHANGED} and when a case opens, is switched,
 * reloaded near-live or closed; without a case it is off, with the
 * {@code "0"} the legacy box shows before a case loads. A click with no item
 * checked checks every item of the case, also the ones the listing does not
 * show; with some item checked it asks the legacy question
 * ({@code AppListener.UncheckAll}) and unchecks every item on "Yes" only
 * ({@code AppListener.java:166-181}). Either runs in a job, the box off until
 * it ends, with one save and one {@code bookmarks/CHANGED}, which the results
 * views repaint ({@link BookmarkService#checkAll}, {@link BookmarkService#clearChecked}).
 *
 * <p>
 * In the triage mode of the legacy UI ({@code -DenableTriageGui},
 * {@link TriageMode}, read when the bar is created), the button "Export
 * checked items to ZIP" ({@code App.ExportZip}) comes before the box, as in
 * the legacy {@code topPanel} ({@code App.java:553,596-597,797-800}): it runs
 * "Export checked file tree to ZIP" of the whole case, the item of the
 * results menu ({@link ExportActions#exportTree}; legacy
 * {@code AppListener.java:189-191}), whose ZIP gets the {@code _MD5_<hash>}
 * suffix of the mode (task T191, inventory WS-10). Like the legacy button it
 * is always enabled, and without a case it does nothing. Without the mode the
 * bar has no such button.
 *
 * <p>
 * The list of the applied filters of the filters panel takes the search out
 * as a filter (task T235, inventory FI-14; legacy {@code App.SearchFilterer.clearFilter},
 * {@code App.java:2100-2105}): it sends {@link #CLEAR_QUERY_TOPIC}, on which
 * the field empties, and lists the case without a query itself, so that the
 * listing does not depend on this part.
 */
public class SearchBarPart {

    /** SWTBot widget ids (consumed by TriageFlowTest - T014). */
    public static final String QUERY_WIDGET_ID = "iped.rcp.views.searchbar.query";
    public static final String RUN_WIDGET_ID = "iped.rcp.views.searchbar.run";

    /** SWTBot widget id of the "check/uncheck all" box (task T185). */
    public static final String CHECK_ALL_WIDGET_ID = "iped.rcp.views.searchbar.checkAll";

    /** SWTBot widget id of the "Export checked items to ZIP" button of the triage mode (task T191). */
    public static final String EXPORT_ZIP_WIDGET_ID = "iped.rcp.views.searchbar.exportZip";

    /** SWT data key SWTBot uses to look widgets up (shared by all parts). */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    /** Text of the box without a case: the one of the legacy box before a case loads ({@code App.java:554}). */
    public static final String NO_CASE_TEXT = "0"; //$NON-NLS-1$

    /**
     * Topic on which the field of the bar empties, sent on the UI thread by
     * the filters panel when it takes the search out (task T235); the sender
     * lists the case without a query.
     */
    public static final String CLEAR_QUERY_TOPIC = "iped/rcp/views/searchbar/CLEAR_QUERY"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchBarPart.class);

    @Inject
    private SearchService searchService;

    @Inject
    private BookmarkService bookmarkService;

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
    /** The "check/uncheck all" box with the counter (task T185). */
    private Button checkAllBox;

    /** UI thread only: a job of the box checks or unchecks every item; the box waits for it. */
    private boolean checkAllRunning;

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

    /** The separator between the keywords of the case and the history (task T200). */
    private String separator;

    /** UI thread only: the keywords of the open case, listed before the history; none without a case (task T200). */
    private List<String> caseKeywords = List.of();

    /** UI thread only: the newest read of the keywords of the case; an older read that ends later shows nothing. */
    private long keywordsRead;

    /**
     * UI thread only: a key or the mouse wheel is changing the entry the field
     * shows, until the event loop runs again; the selection it makes in the
     * list chooses nothing (task T200).
     */
    private boolean browsingEntries;

    /** UI thread only: how many searches the bar was asked for (Enter, the run button, a chosen entry). */
    private long searchesAsked;

    @PostConstruct
    public void createComposite(Composite parent) {
        // the triage mode adds its export button before the box (T191)
        boolean triageMode = TriageMode.isOn();
        Composite bar = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(triageMode ? 4 : 3, false);
        layout.marginHeight = 4;
        bar.setLayout(layout);

        separator = QueryChoices.separator();
        queryCombo = new Combo(bar, SWT.DROP_DOWN);
        queryCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        queryCombo.setData(SWTBOT_KEY, QUERY_WIDGET_ID);
        queryCombo.setToolTipText(Messages.getString("SearchBar.Hint"));
        showEntries();
        Runnable stopListening = SearchHistory.addListener(this::showEntries);
        queryCombo.addListener(SWT.Dispose, event -> stopListening.run());
        // T200: an entry chosen in the list is searched at once (legacy
        // comboBoxChanged); a key or the wheel only shows another entry: the
        // selection they make arrives while the key or the wheel event is
        // being handled, before the event loop runs again
        queryCombo.addListener(SWT.KeyDown, this::onComboKey);
        queryCombo.addListener(SWT.MouseWheel, event -> browseEntries());
        queryCombo.addListener(SWT.Selection, event -> onEntryChosen());
        queryCombo.addListener(SWT.DefaultSelection, event -> runSearch());

        runButton = new Button(bar, SWT.PUSH);
        runButton.setText(Messages.getString("SearchBar.Run"));
        runButton.setData(SWTBOT_KEY, RUN_WIDGET_ID);
        runButton.addListener(SWT.Selection, event -> runSearch());

        if (triageMode) {
            // legacy exportToZip, visible only in the triage mode, before the
            // box: the checked file tree of the whole case to a ZIP (T191)
            Button exportZip = new Button(bar, SWT.PUSH);
            exportZip.setText(Messages.getString("App.ExportZip", new Object[0])); //$NON-NLS-1$
            exportZip.setData(SWTBOT_KEY, EXPORT_ZIP_WIDGET_ID);
            exportZip.addListener(SWT.Selection,
                    event -> ExportActions.exportTree(exportZip.getShell(), sessionManager, null, true, true));
        }

        // the box at the end of the bar, as at the end of the legacy topPanel (T185)
        checkAllBox = new Button(bar, SWT.CHECK);
        checkAllBox.setData(SWTBOT_KEY, CHECK_ALL_WIDGET_ID);
        checkAllBox.addListener(SWT.Selection, event -> onCheckAllBox());

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while it was being
        // delivered); a case passed on the command line opens before the
        // workbench renders: its case/OPENED went out before this part existed
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::onCaseOpened)
                .on(UiEventTopics.BOOKMARKS_CHANGED, Object.class, payload -> showCheckedCount())
                .on(UiEventTopics.CASE_RELOADED, Object.class, payload -> onCaseReloadedOrClosed())
                .on(UiEventTopics.CASE_CLOSED, Object.class, payload -> onCaseReloadedOrClosed())
                .on(CLEAR_QUERY_TOPIC, Object.class, payload -> clearQuery());
        listOpenCase();
        showCheckedCount();
        readCaseKeywords();
    }

    /**
     * The filters panel took the search out (task T235): the field empties,
     * as the legacy {@code SearchFilterer.clearFilter} empties the combo
     * without a search of its own. UI thread.
     */
    private void clearQuery() {
        if (queryCombo != null && !queryCombo.isDisposed()) {
            queryCombo.deselectAll();
            queryCombo.setText(""); //$NON-NLS-1$
        }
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
        showCheckedCount();
        readCaseKeywords();
    }

    /**
     * A near-live reload replaced the source of the session, which read the
     * keyword file again (the processing keeps only the keywords with hits
     * when it ends), or the case closed: the counter and the keywords follow.
     */
    private void onCaseReloadedOrClosed() {
        showCheckedCount();
        readCaseKeywords();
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
        searchesAsked++;
        String typed = queryCombo.getText();
        if (QueryChoices.isSeparator(typed, separator)) {
            // the separator is no query (legacy AppListener.java:126-128): the
            // field is emptied, as the legacy empties it, and nothing is
            // searched (task T200; the legacy lists the case with the empty
            // query: divergence DV-116)
            queryCombo.deselectAll();
            queryCombo.setText(""); //$NON-NLS-1$
            return;
        }
        // the query without the blanks at its ends is searched, kept in the
        // history and shown in the field, as the legacy trims it (task T222;
        // AppListener.java:130-132)
        String queryText = typed.trim();
        if (!queryText.equals(typed)) {
            queryCombo.setText(queryText);
        }
        // the keywords of the case the search is asked in: a keyword never
        // enters the history (legacy addToRecentSearches, decided at Enter too)
        CaseSession askedIn = sessionManager.getSession();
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
                // a keyword of the case, a blank query or the separator stays
                // out of the history (task T200)
                boolean remembered = QueryChoices.entersHistory(queryText, QueryChoices.keywordsOf(askedIn),
                        separator);
                uiSync.asyncExec(() -> {
                    if (remembered && !queryCombo.isDisposed()) {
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
            } catch (QuerySyntaxException e) {
                // T257: the query does not parse, so the service listed its empty result
                // set, as the legacy lists nothing; the dialog says why (DV-135, to be
                // approved at T058: refused, it goes). The query stays out of the history,
                // as a search that fails (DV-74)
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

    // ------------------------------------------------------------------
    // "check/uncheck all" box (task T185)

    /**
     * Shows the checked items and the items of the open case in the box,
     * ticked while some item is checked; without a case the box is off and
     * shows {@link #NO_CASE_TEXT} (legacy {@code BookmarksController.updateUI},
     * which reads the counts on the event thread too). UI thread.
     *
     * @return the counts shown, or {@code null} without a case or when they
     *         could not be read
     */
    private CheckedCount showCheckedCount() {
        if (checkAllBox == null || checkAllBox.isDisposed()) {
            return null;
        }
        CheckedCount count;
        try {
            count = bookmarkService.checkedCount();
        } catch (RuntimeException e) {
            // the checked items read while another job changed them, or the
            // case closing: that change publishes bookmarks/CHANGED (or
            // case/CLOSED) when it ends, which shows the box again
            LOGGER.debug("The checked items were not counted: {}", e.toString());
            return null;
        }
        String text = count == null ? NO_CASE_TEXT : count.text();
        if (!text.equals(checkAllBox.getText())) {
            checkAllBox.setText(text);
            checkAllBox.requestLayout();
        }
        checkAllBox.setSelection(count != null && count.anyChecked());
        checkAllBox.setEnabled(count != null && !checkAllRunning);
        return count;
    }

    /**
     * A click on the box (legacy {@code AppListener.java:166-181}): with no
     * item checked, checks every item of the case; with some item checked,
     * asks the legacy question and unchecks every item on "Yes" only. The
     * click flipped the tick: the box shows the state of the case again at
     * once, as the legacy {@code updateUI} does, until the job changes it.
     * UI thread.
     */
    private void onCheckAllBox() {
        CheckedCount count = showCheckedCount();
        CaseSession session = sessionManager.getSession();
        if (count == null || session == null || checkAllRunning) {
            return;
        }
        boolean check = !count.anyChecked();
        if (!check && !MessageDialog.openQuestion(checkAllBox.getShell(),
                Messages.getString("AppListener.UncheckAll.Title"), //$NON-NLS-1$
                Messages.getString("AppListener.UncheckAll"))) { //$NON-NLS-1$
            return;
        }
        runCheckAll(session, check);
    }

    /**
     * Checks ({@code check}) or unchecks every item of {@code session} in a
     * job: {@code IMultiBookmarks.checkAll} goes over the whole case. The box
     * waits until it ends; a case closed or switched before it acts cancels
     * it, and nothing is written. UI thread.
     */
    private void runCheckAll(CaseSession session, boolean check) {
        checkAllRunning = true;
        checkAllBox.setEnabled(false);
        Job job = Job.create(Messages.getString("App.Wait"), (IProgressMonitor monitor) -> { //$NON-NLS-1$
            try {
                if (check) {
                    bookmarkService.checkAll(session);
                } else {
                    bookmarkService.clearChecked(session);
                }
                return Status.OK_STATUS;
            } catch (SessionClosedException e) {
                // the case was closed or switched before the items were changed
                LOGGER.debug("{} of every item cancelled: {}", check ? "Check" : "Uncheck", e.getMessage());
                return Status.CANCEL_STATUS;
            } catch (RuntimeException e) {
                LOGGER.error("{} of every item failed", check ? "Check" : "Uncheck", e);
                return Status.error(e.getMessage(), e);
            } finally {
                uiSync.asyncExec(() -> {
                    checkAllRunning = false;
                    showCheckedCount();
                });
            }
        });
        job.setUser(true);
        job.schedule();
    }

    // ------------------------------------------------------------------
    // the entries of the combo (task T200)

    /**
     * Lists in the combo the keywords of the open case, then the separator and
     * the {@link SearchHistory} when it has a query (legacy
     * {@code BookmarksController.updateUIHistory}; the history most recent
     * first, without duplicates, capped), keeping the text of the field.
     */
    private void showEntries() {
        if (queryCombo == null || queryCombo.isDisposed()) {
            return;
        }
        String text = queryCombo.getText();
        queryCombo.removeAll();
        for (String entry : QueryChoices.entries(caseKeywords, SearchHistory.load(), separator)) {
            queryCombo.add(entry);
        }
        queryCombo.setText(text);
    }

    /**
     * Reads the keywords of the open case in a job and lists them before the
     * history: when a case opens, is switched or reloaded near-live; when the
     * case closes the combo drops them. Only the newest read is shown, and
     * only while its session is still the open one. UI thread.
     */
    private void readCaseKeywords() {
        if (queryCombo == null || queryCombo.isDisposed()) {
            return;
        }
        long read = ++keywordsRead;
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            showCaseKeywords(read, null, List.of());
            return;
        }
        Job job = Job.create("Read the keywords of the case", (IProgressMonitor monitor) -> { //$NON-NLS-1$
            List<String> keywords;
            try {
                keywords = QueryChoices.keywordsOf(session);
            } catch (RuntimeException e) {
                LOGGER.warn("The keywords of the case could not be read", e);
                keywords = List.of();
            }
            List<String> found = keywords;
            LOGGER.debug("The case lists {} keywords in the search bar", found.size());
            uiSync.asyncExec(() -> showCaseKeywords(read, session, found));
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /**
     * Lists {@code keywords}, read for {@code session}, before the history,
     * unless a newer read was asked or another session opened meanwhile. UI
     * thread.
     */
    private void showCaseKeywords(long read, CaseSession session, List<String> keywords) {
        if (read != keywordsRead || queryCombo == null || queryCombo.isDisposed()
                || sessionManager.getSession() != session) {
            return;
        }
        if (!keywords.equals(caseKeywords)) {
            caseKeywords = keywords;
            showEntries();
        }
    }

    /**
     * A key in the field (UI thread). A key other than a modifier alone may
     * show another entry (the arrows and the page keys in the closed list on
     * Windows, the keys in the open list): the selection it makes chooses
     * nothing. Enter in the open list closes it without a default selection
     * (win32 {@code Combo.wmKeyDown}): the entry it shows is searched once the
     * list closed, as the legacy searches the entry chosen in its list, unless
     * the bar searched meanwhile (a platform that sends the default selection
     * there too).
     */
    private void onComboKey(Event event) {
        if (event.keyCode == SWT.SHIFT || event.keyCode == SWT.CTRL || event.keyCode == SWT.ALT
                || event.keyCode == SWT.COMMAND) {
            return;
        }
        browseEntries();
        if ((event.keyCode == SWT.CR || event.keyCode == SWT.KEYPAD_CR) && queryCombo.getListVisible()) {
            long asked = searchesAsked;
            queryCombo.getDisplay().asyncExec(() -> {
                if (!queryCombo.isDisposed() && searchesAsked == asked) {
                    runSearch();
                }
            });
        }
    }

    /** The entry the field shows changes by a key or the wheel until the event loop runs again (UI thread). */
    private void browseEntries() {
        if (!browsingEntries) {
            browsingEntries = true;
            queryCombo.getDisplay().asyncExec(() -> browsingEntries = false);
        }
    }

    /**
     * An entry was selected in the list (UI thread): unless a key or the wheel
     * selected it, the user chose it, and it is searched at once (the
     * separator empties the field, {@link #runSearch()}).
     */
    private void onEntryChosen() {
        if (browsingEntries) {
            return;
        }
        int index = queryCombo.getSelectionIndex();
        if (index >= 0 && !queryCombo.getItem(index).equals(queryCombo.getText())) {
            queryCombo.setText(queryCombo.getItem(index));
        }
        runSearch();
    }
}
