package iped.rcp.views.bfac;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StackLayout;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.bfac.api.BfacApiClient;
import iped.bfac.api.Category;
import iped.bfac.api.Submission;
import iped.bfac.api.ValidationResult;
import iped.bfac.localization.Messages;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bfac.BfacClientSettings;
import iped.rcp.core.bfac.BfacHome;
import iped.rcp.core.bfac.BfacSubmissionJob;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SourceLoan;
import iped.rcp.views.SearchBarPart;

/**
 * The BFAC client of the RCP (task T114, inventory EX-05; decision (a′) of the
 * user, 2026-12-12): the port of the legacy Swing {@code iped.bfac.BfacDialog}
 * (upstream #2836) to JFace, over the client layer of {@code iped-bfac} reused
 * unchanged ({@link BfacApiClient} and its DTOs, the
 * {@code iped.bfac.config.BfacConfig} of {@link BfacHome}, the texts of the
 * catalogs {@code iped-bfac-messages*}) and with the submission of
 * {@link BfacSubmissionJob}.
 *
 * <p>
 * As the legacy one, a single modeless window ({@link #open}, from "Open BFAC
 * Client" of the context menu of the results table and of the gallery): the
 * menu used again brings it to the front with the bookmarks of the case read
 * again, none checked. Before it first shows, the reachability of the server is
 * checked behind the modal, cancelable "Connecting" dialog; an unreachable
 * server is told and nothing opens. It opens on the login page, or, with the
 * token the client keeps, on the submission page while the session is checked
 * in the background (an expired session goes back to the login; a connection
 * error is told and the window closes). The login loads the categories and the
 * open submissions ({@code BfacBackendSync} of the legacy, here Jobs of this
 * class). A submission runs in a Job on the progress page; an HTTP 401 shows
 * the legacy "session expired" message and the login page. Closing the window
 * while a submission runs asks the legacy question and cancels it on "Yes";
 * closing the application asks the application one
 * ({@code iped.rcp.app.ExitConfirmation}).
 *
 * <p>
 * The client classes load only when this window opens: the menu item does not
 * touch them (the static initializer of {@code BfacApiClient} turns off the
 * host name verification of the JDK HTTP client of the process; accepted with
 * (a′), iped-rcp/CLAUDE.md section 4.3).
 *
 * <p>
 * The case of the RCP changes at run time, which the legacy UI did not do:
 * the window lists the bookmarks of the case again when one opens, and a
 * submission running when the case closes is cancelled (the reads of its items
 * end with the session). UI thread.
 */
public final class BfacDialog extends Window {

    /** SWTBot id of the shell of the window. */
    public static final String SHELL_WIDGET_ID = "iped.rcp.views.bfac.dialog";

    /** SWTBot id of the shell of the "Connecting" dialog. */
    public static final String CONNECTING_WIDGET_ID = "iped.rcp.views.bfac.connecting";

    /** SWTBot ids of the widgets of the pages. */
    public static final String SERVER_URL_WIDGET_ID = BfacLoginPage.SERVER_URL_WIDGET_ID;
    public static final String USERNAME_WIDGET_ID = BfacLoginPage.USERNAME_WIDGET_ID;
    public static final String PASSWORD_WIDGET_ID = BfacLoginPage.PASSWORD_WIDGET_ID;
    public static final String LOGIN_WIDGET_ID = BfacLoginPage.LOGIN_WIDGET_ID;
    public static final String LOGIN_STATUS_WIDGET_ID = BfacLoginPage.STATUS_WIDGET_ID;
    public static final String USER_WIDGET_ID = BfacSubmissionPage.USER_WIDGET_ID;
    public static final String LOGOUT_WIDGET_ID = BfacSubmissionPage.LOGOUT_WIDGET_ID;
    public static final String BOOKMARKS_WIDGET_ID = BfacSubmissionPage.BOOKMARKS_WIDGET_ID;
    public static final String NEW_SUBMISSION_WIDGET_ID = BfacSubmissionPage.NEW_SUBMISSION_WIDGET_ID;
    public static final String EXISTING_SUBMISSION_WIDGET_ID = BfacSubmissionPage.EXISTING_SUBMISSION_WIDGET_ID;
    public static final String SUBMISSIONS_WIDGET_ID = BfacSubmissionPage.SUBMISSIONS_WIDGET_ID;
    public static final String REFRESH_WIDGET_ID = BfacSubmissionPage.REFRESH_WIDGET_ID;
    public static final String NAME_WIDGET_ID = BfacSubmissionPage.NAME_WIDGET_ID;
    public static final String CATEGORY_WIDGET_ID = BfacSubmissionPage.CATEGORY_WIDGET_ID;
    public static final String COMMENT_WIDGET_ID = BfacSubmissionPage.COMMENT_WIDGET_ID;
    public static final String UPLOAD_FILES_WIDGET_ID = BfacSubmissionPage.UPLOAD_FILES_WIDGET_ID;
    public static final String CREATE_WIDGET_ID = BfacSubmissionPage.CREATE_WIDGET_ID;
    public static final String PROGRESS_WIDGET_ID = BfacProgressPage.PROGRESS_WIDGET_ID;
    public static final String PERCENT_WIDGET_ID = BfacProgressPage.PERCENT_WIDGET_ID;
    public static final String ELAPSED_WIDGET_ID = BfacProgressPage.ELAPSED_WIDGET_ID;
    public static final String BYTES_WIDGET_ID = BfacProgressPage.BYTES_WIDGET_ID;
    public static final String LOG_WIDGET_ID = BfacProgressPage.LOG_WIDGET_ID;
    public static final String CANCEL_WIDGET_ID = BfacProgressPage.CANCEL_WIDGET_ID;
    public static final String CLOSE_WIDGET_ID = BfacProgressPage.CLOSE_WIDGET_ID;

    /** The data key of a row of the bookmark table: its color, {@code 0xRRGGBB}. */
    public static final String BOOKMARK_COLOR_KEY = BfacSubmissionPage.COLOR_KEY;

    /** The header of the check column of the bookmark table, unchecked and checked. */
    public static final String UNCHECKED_HEADER = BfacSubmissionPage.UNCHECKED_HEADER;
    public static final String CHECKED_HEADER = BfacSubmissionPage.CHECKED_HEADER;

    /** The pages of the window ({@link #currentPage()}). */
    public enum Page {
        LOGIN, SUBMISSION, PROGRESS
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(BfacDialog.class);

    /** The window of the process, or {@code null} (the legacy singleton). UI thread. */
    private static BfacDialog instance;

    private final Shell owner;
    private final ICaseSessionManager sessions;
    private final BookmarkService bookmarks;
    private final IEventBroker broker;
    private final BfacApiClient apiClient;
    private UiEventSubscriptions subscriptions;
    private Composite cards;
    private StackLayout stack;
    private BfacLoginPage loginPage;
    private BfacSubmissionPage submissionPage;
    private BfacProgressPage progressPage;
    private Page page = Page.LOGIN;
    private Map<String, Integer> caseBookmarks = Map.of();
    private BfacSubmissionJob currentSubmission;
    private boolean connectionErrorShown;
    private boolean disposed;

    private BfacDialog(Shell owner, ICaseSessionManager sessions, BookmarkService bookmarks, IEventBroker broker) {
        super(owner);
        this.owner = owner;
        this.sessions = sessions;
        this.bookmarks = bookmarks;
        this.broker = broker;
        setShellStyle(SWT.DIALOG_TRIM | SWT.RESIZE | SWT.MODELESS);
        setBlockOnOpen(false);
        // the folder of the client first: its configuration reads user.home once
        BfacHome.config();
        this.apiClient = new BfacApiClient();
    }

    /**
     * "Open BFAC Client" (legacy {@code MenuListener.java:445-455}): the window
     * of the process, made when there is none, with the bookmarks of the open
     * case, brought to the front or opened after the server answered. UI
     * thread.
     *
     * @param owner the shell of the view of the menu
     */
    public static void open(Shell owner, ICaseSessionManager sessions, BookmarkService bookmarks,
            IEventBroker broker) {
        if (!BfacClientSettings.isEnabled()) {
            LOGGER.warn("BFAC Client is disabled in configuration"); //$NON-NLS-1$
            return;
        }
        if (instance == null || instance.disposed) {
            instance = new BfacDialog(owner, sessions, bookmarks, broker);
        }
        instance.showDialog();
    }

    /** The window of the process, or {@code null} (UI thread; for the tests). */
    public static BfacDialog current() {
        return instance;
    }

    /** The page shown (UI thread). */
    public Page currentPage() {
        return page;
    }

    /** The base URL of the client of the window (UI thread). */
    public String baseUrl() {
        return apiClient.getBaseUrl();
    }

    /** Whether a submission of this window runs (legacy {@code isUploadInProgress}). */
    public boolean isUploadInProgress() {
        return currentSubmission != null && !currentSubmission.isFinished();
    }

    /** The legacy {@code showDialog}: the bookmarks read again; to the front, or opened once the server answers. */
    private void showDialog() {
        readCaseBookmarks();
        if (owner != null && !owner.isDisposed() && owner.getMinimized()) {
            owner.setMinimized(false);
        }
        Shell shell = getShell();
        if (shell != null && !shell.isDisposed() && shell.isVisible()) {
            if (shell.getMinimized()) {
                shell.setMinimized(false);
            }
            shell.forceActive();
            return;
        }

        ConnectingDialog connecting = new ConnectingDialog(owner, apiClient.getBaseUrl());
        AtomicReference<String> error = new AtomicReference<>();
        AtomicBoolean answered = new AtomicBoolean();
        Display display = owner != null ? owner.getDisplay() : Display.getCurrent();
        Job check = Job.create("BFAC server check", monitor -> { //$NON-NLS-1$
            String failure;
            try {
                failure = apiClient.checkServerReachable();
            } catch (RuntimeException e) {
                failure = e.toString();
            }
            error.set(failure);
            answered.set(true);
            asyncOnUi(display, connecting::answered);
            return Status.OK_STATUS;
        });
        check.setSystem(true);
        connecting.setBlockOnOpen(true);
        connecting.create();
        check.schedule();
        // modal: the event loop runs here until the check answers or the user cancels
        int code = connecting.open();
        if (code != Window.OK || !answered.get()) {
            closeAndCleanup();
            return;
        }
        if (error.get() == null) {
            openAfterConnectionCheck();
        } else {
            showServerUnreachableAndClose();
        }
    }

    private void openAfterConnectionCheck() {
        if (getShell() == null) {
            create();
        }
        checkStoredSessionOnOpen();
        open();
        getShell().forceActive();
    }

    private void showServerUnreachableAndClose() {
        MessageDialog.openWarning(owner, text("BfacDialog.ServerUnreachableTitle"),
                text("BfacDialog.ServerUnreachable", apiClient.getBaseUrl()));
        closeAndCleanup();
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(text("BfacDialog.Title"));
        shell.setData(SearchBarPart.SWTBOT_KEY, SHELL_WIDGET_ID);
        // Esc does not close the window, as in the legacy JDialog: a half-filled form stays
        shell.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_ESCAPE) {
                event.doit = false;
            }
        });
        shell.addListener(SWT.Dispose, event -> cleanUp());
    }

    @Override
    protected Point getInitialSize() {
        // the legacy setSize(600, 550), never smaller than the pages need
        Point preferred = getShell().computeSize(SWT.DEFAULT, SWT.DEFAULT, true);
        return new Point(Math.max(600, preferred.x), Math.max(550, preferred.y));
    }

    @Override
    protected Control createContents(Composite parent) {
        cards = new Composite(parent, SWT.NONE);
        cards.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        stack = new StackLayout();
        cards.setLayout(stack);

        loginPage = new BfacLoginPage(cards, apiClient, this::onLoginSuccess);
        loginPage.setServerUrl(apiClient.getBaseUrl());
        submissionPage = new BfacSubmissionPage(cards, new BfacSubmissionPage.Listener() {
            @Override
            public void onLogout() {
                BfacDialog.this.onLogout();
            }

            @Override
            public void onRefreshSubmissions() {
                loadOpenSubmissions();
            }

            @Override
            public void onCreateSubmission(BfacSubmissionPage.Input input) {
                BfacDialog.this.onCreateSubmission(input);
            }
        });
        submissionPage.setBookmarks(caseBookmarks);
        progressPage = new BfacProgressPage(cards, new BfacProgressPage.Listener() {
            @Override
            public void onCancel() {
                BfacDialog.this.onCancel();
            }

            @Override
            public void onClose() {
                BfacDialog.this.onClose();
            }
        });
        show(Page.LOGIN);

        if (broker != null) {
            // the case of the RCP changes at run time (UI thread)
            subscriptions = new UiEventSubscriptions(broker)
                    .onEvent(UiEventTopics.CASE_CLOSED, event -> onCaseClosed())
                    .onEvent(UiEventTopics.CASE_OPENED, event -> {
                        readCaseBookmarks();
                    });
        }
        return cards;
    }

    /** Closing the window (legacy {@code handleWindowClosing}): the legacy question while a submission runs. */
    @Override
    protected void handleShellCloseEvent() {
        if (isUploadInProgress()) {
            if (askYesNo(getShell(), text("BfacDialog.UploadInProgressTitle"),
                    text("BfacDialog.UploadInProgressConfirm"))) {
                currentSubmission.cancel();
                closeAndCleanup();
            }
        } else {
            closeAndCleanup();
        }
    }

    /** The legacy {@code closeAndCleanup}: the window goes, and the next menu use makes a new one. */
    private void closeAndCleanup() {
        if (instance == this) {
            instance = null;
        }
        disposed = true;
        Shell shell = getShell();
        if (shell != null && !shell.isDisposed()) {
            close();
        } else {
            cleanUp();
        }
    }

    private void cleanUp() {
        disposed = true;
        if (instance == this) {
            instance = null;
        }
        if (subscriptions != null) {
            subscriptions.close();
            subscriptions = null;
        }
    }

    /** The bookmarks of the open case with their colors (none without a case). */
    private void readCaseBookmarks() {
        Map<String, Integer> colors = new LinkedHashMap<>();
        if (sessions != null && sessions.getSession() != null && bookmarks != null) {
            try {
                for (String name : bookmarks.getBookmarkNames()) {
                    colors.put(name, BookmarkColors.orDefault(bookmarks.getColor(name)));
                }
            } catch (RuntimeException e) {
                // the case closed meanwhile: no bookmark
                LOGGER.debug("BFAC: could not read the bookmarks of the case", e); //$NON-NLS-1$
                colors.clear();
            }
        }
        caseBookmarks = colors;
        if (submissionPage != null && !submissionPage.control().isDisposed()) {
            submissionPage.setBookmarks(colors);
        }
    }

    /** The case closed: no bookmark to list, and a submission that reads its items stops. */
    private void onCaseClosed() {
        if (isUploadInProgress() && !currentSubmission.isCancelled()) {
            LOGGER.info("BFAC submission cancelled: the case closed"); //$NON-NLS-1$
            currentSubmission.cancel();
            progressPage.appendLog(text("BfacDialog.CancellingOperation"));
            progressPage.setCancelEnabled(false);
        }
        readCaseBookmarks();
    }

    /** The legacy {@code checkStoredSessionOnOpen}. */
    private void checkStoredSessionOnOpen() {
        String storedUsername = apiClient.getStoredUsername();
        if (storedUsername != null && !storedUsername.isEmpty()) {
            loginPage.setUsername(storedUsername);
        }
        if (apiClient.hasStoredCredentials()) {
            apiClient.reloadStoredCredentials();
            submissionPage.setLoggedInUser(storedUsername != null ? storedUsername : text("BfacDialog.DefaultUser"));
            show(Page.SUBMISSION);
            validateSession();
        } else {
            show(Page.LOGIN);
        }
    }

    /** The legacy {@code showLoginAfterSessionExpired}: logged out, back to the login with the message. */
    private void showLoginAfterSessionExpired(boolean showModalMessage) {
        if (getShell() == null || getShell().isDisposed()) {
            return;
        }
        apiClient.logout();
        String storedUsername = apiClient.getStoredUsername();
        if (storedUsername != null && !storedUsername.isEmpty()) {
            loginPage.setUsername(storedUsername);
        }
        if (showModalMessage) {
            MessageDialog.openWarning(getShell(), text("BfacDialog.SessionExpiredTitle"),
                    text("BfacDialog.SessionExpired"));
        }
        if (getShell().isDisposed()) {
            return;
        }
        loginPage.showSessionExpiredMessage();
        show(Page.LOGIN);
    }

    /** The legacy {@code showBackendConnectionErrorAndClose}, told once. */
    private void showBackendConnectionErrorAndClose(String detailMessage) {
        if (connectionErrorShown || getShell() == null || getShell().isDisposed()) {
            return;
        }
        connectionErrorShown = true;
        StringBuilder message = new StringBuilder(text("BfacDialog.BackendConnectionError"));
        message.append("\n\n").append(text("BfacDialog.BackendUrl", apiClient.getBaseUrl())); //$NON-NLS-1$
        if (detailMessage != null && !detailMessage.isEmpty()) {
            message.append("\n\n").append(text("BfacDialog.ConnectionDetails", detailMessage)); //$NON-NLS-1$
        }
        MessageDialog.openError(getShell(), text("BfacDialog.BackendConnectionErrorTitle"), message.toString());
        closeAndCleanup();
    }

    private void onLoginSuccess(String username) {
        submissionPage.setLoggedInUser(username);
        loadCategories();
        loadOpenSubmissions();
        show(Page.SUBMISSION);
    }

    private void onLogout() {
        apiClient.logout();
        loginPage.clearPassword();
        loginPage.resetStatus();
        show(Page.LOGIN);
    }

    /** The legacy {@code onCreateSubmission}: the progress page and the submission in a Job. */
    private void onCreateSubmission(BfacSubmissionPage.Input input) {
        show(Page.PROGRESS);
        progressPage.reset();
        progressPage.startTracking();

        CaseSession session = sessions == null ? null : sessions.getSession();
        SourceLoan loan = session == null ? null : sessions.borrowSource(session);
        Pump pump = new Pump(getShell().getDisplay());
        BfacSubmissionJob submission = new BfacSubmissionJob(apiClient, loan == null ? null : loan.source(),
                new BfacSubmissionJob.Request(input.newSubmission(), input.submissionId(), input.name(),
                        input.comment(), input.categoryName(), input.bookmarks(), input.uploadFiles()),
                BfacClientSettings.maxConcurrentUploads(), pump);
        currentSubmission = submission;
        // the active submission from now: an exit asked before the job starts sees it
        submission.begin();
        Display display = getShell().getDisplay();
        Job job = Job.create("BFAC submission", monitor -> { //$NON-NLS-1$
            BfacSubmissionJob.Outcome outcome;
            try {
                outcome = submission.run();
            } finally {
                if (loan != null) {
                    loan.close();
                }
            }
            BfacSubmissionJob.Outcome ended = outcome;
            asyncOnUi(display, () -> onSubmissionEnd(submission, ended, pump));
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /** The legacy {@code onComplete} and {@code onAuthenticationError} (UI thread). */
    private void onSubmissionEnd(BfacSubmissionJob submission, BfacSubmissionJob.Outcome outcome, Pump pump) {
        if (progressPage == null || progressPage.control().isDisposed()) {
            return;
        }
        pump.drain();
        progressPage.stopTracking();
        progressPage.setCancelEnabled(false);
        progressPage.setCloseEnabled(true);
        if (currentSubmission == submission) {
            currentSubmission = null;
        }
        if (outcome.authenticationError() && !outcome.cancelled()) {
            showLoginAfterSessionExpired(true);
        }
    }

    /** The legacy {@code onCancel}: cancels the submission that runs, or goes back to the submission page. */
    private void onCancel() {
        if (isUploadInProgress()) {
            currentSubmission.cancel();
            progressPage.appendLog(text("BfacDialog.CancellingOperation"));
            progressPage.setCancelEnabled(false);
            return;
        }
        progressPage.stopTracking();
        progressPage.reset();
        show(Page.SUBMISSION);
    }

    /** The legacy {@code onClose}: back to the submission page, the form cleared. */
    private void onClose() {
        progressPage.stopTracking();
        progressPage.reset();
        show(Page.SUBMISSION);
        submissionPage.resetForm();
    }

    private void show(Page shown) {
        page = shown;
        Control top = switch (shown) {
            case LOGIN -> loginPage.control();
            case SUBMISSION -> submissionPage.control();
            case PROGRESS -> progressPage.control();
        };
        stack.topControl = top;
        cards.layout(true, true);
    }

    // ---- the legacy BfacBackendSync, as Jobs that answer on the UI thread ----

    /** The legacy {@code validateSession}: the token checked, then the categories and the submissions. */
    private void validateSession() {
        Display display = getShell().getDisplay();
        Job job = Job.create("BFAC session check", monitor -> { //$NON-NLS-1$
            ValidationResult result = apiClient.validateSession();
            boolean connectionError = apiClient.wasLastCallConnectionError();
            asyncOnUi(display, () -> {
                if (disposed) {
                    return;
                }
                if (result.isValid()) {
                    loadCategories();
                    loadOpenSubmissions();
                } else if (result.getStatusCode() == 401) {
                    showLoginAfterSessionExpired(false);
                } else if (result.getStatusCode() == -1 || connectionError) {
                    showBackendConnectionErrorAndClose(result.getMessage());
                } else {
                    loadCategories();
                    loadOpenSubmissions();
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /** The legacy {@code loadCategories}. */
    private void loadCategories() {
        Display display = getShell().getDisplay();
        Job job = Job.create("BFAC categories", monitor -> { //$NON-NLS-1$
            List<Category> categories = apiClient.getCategories();
            boolean unauthorized = apiClient.wasLastCallUnauthorized();
            boolean connectionError = apiClient.wasLastCallConnectionError();
            asyncOnUi(display, () -> {
                if (disposed) {
                    return;
                }
                if (unauthorized) {
                    showLoginAfterSessionExpired(false);
                } else if (connectionError) {
                    showBackendConnectionErrorAndClose(null);
                } else {
                    submissionPage.setCategories(categories);
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /** The legacy {@code loadOpenSubmissions}: the list disabled while it loads. */
    private void loadOpenSubmissions() {
        submissionPage.setSubmissionsLoading(true);
        Display display = getShell().getDisplay();
        Job job = Job.create("BFAC submissions", monitor -> { //$NON-NLS-1$
            List<Submission> submissions = apiClient.getOpenSubmissions();
            boolean unauthorized = apiClient.wasLastCallUnauthorized();
            boolean connectionError = apiClient.wasLastCallConnectionError();
            asyncOnUi(display, () -> {
                if (disposed) {
                    return;
                }
                try {
                    if (unauthorized) {
                        showLoginAfterSessionExpired(false);
                    } else if (connectionError) {
                        showBackendConnectionErrorAndClose(null);
                    } else {
                        submissionPage.setSubmissions(submissions != null ? submissions : List.of());
                    }
                } finally {
                    if (!disposed && !submissionPage.control().isDisposed()) {
                        submissionPage.setSubmissionsLoading(false);
                    }
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /**
     * What a submission reports, handed to the UI thread as the
     * {@code publish}/{@code process} of the legacy {@code SwingWorker} did:
     * the lines, the last progress and the last bytes of a burst go in one
     * {@code asyncExec}.
     */
    private final class Pump implements BfacSubmissionJob.Listener {

        private final Display display;
        private final ConcurrentLinkedQueue<String> lines = new ConcurrentLinkedQueue<>();
        private final AtomicInteger progress = new AtomicInteger(-1);
        private final AtomicReference<long[]> bytes = new AtomicReference<>();
        private final AtomicBoolean scheduled = new AtomicBoolean();

        Pump(Display display) {
            this.display = display;
        }

        @Override
        public void log(String message) {
            lines.add(message);
            schedule();
        }

        @Override
        public void progress(int percent) {
            progress.set(percent);
            schedule();
        }

        @Override
        public void uploadBytes(long uploaded, long total) {
            bytes.set(new long[] { uploaded, total });
            schedule();
        }

        private void schedule() {
            if (scheduled.compareAndSet(false, true)) {
                asyncOnUi(display, this::drain);
            }
        }

        /** Shows what arrived (UI thread). */
        void drain() {
            scheduled.set(false);
            if (progressPage == null || progressPage.control().isDisposed()) {
                return;
            }
            List<String> batch = new ArrayList<>();
            String line;
            while ((line = lines.poll()) != null) {
                batch.add(line);
            }
            progressPage.appendLog(batch);
            int percent = progress.getAndSet(-1);
            if (percent >= 0) {
                progressPage.setProgress(percent);
            }
            long[] uploaded = bytes.getAndSet(null);
            if (uploaded != null) {
                progressPage.setUploadBytes(uploaded[0], uploaded[1]);
            }
        }
    }

    /**
     * The modal "Connecting" dialog of the legacy {@code createConnectingDialog}:
     * the message, the URL of the server, an indeterminate bar and "Cancel";
     * closing it cancels too.
     */
    private static final class ConnectingDialog extends Dialog {

        private final String baseUrl;

        ConnectingDialog(Shell parent, String baseUrl) {
            super(parent);
            this.baseUrl = baseUrl;
            setShellStyle(SWT.DIALOG_TRIM | SWT.APPLICATION_MODAL);
        }

        @Override
        protected void configureShell(Shell shell) {
            super.configureShell(shell);
            shell.setText(text("BfacDialog.ConnectingTitle"));
            shell.setData(SearchBarPart.SWTBOT_KEY, CONNECTING_WIDGET_ID);
        }

        @Override
        protected Control createDialogArea(Composite parent) {
            Composite area = (Composite) super.createDialogArea(parent);
            Composite content = new Composite(area, SWT.NONE);
            content.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
            GridLayout layout = new GridLayout(1, false);
            layout.verticalSpacing = 6;
            content.setLayout(layout);
            new Label(content, SWT.NONE).setText(text("BfacDialog.ConnectingMessage"));
            new Label(content, SWT.NONE).setText(text("BfacDialog.BackendUrl", baseUrl));
            ProgressBar bar = new ProgressBar(content, SWT.HORIZONTAL | SWT.INDETERMINATE);
            GridData barData = new GridData(SWT.FILL, SWT.CENTER, true, false);
            barData.widthHint = 340;
            barData.verticalIndent = 6;
            bar.setLayoutData(barData);
            return area;
        }

        @Override
        protected void createButtonsForButtonBar(Composite parent) {
            createButton(parent, IDialogConstants.CANCEL_ID, text("BfacDialog.Cancel"), true);
        }

        /** The check answered: the dialog closes with OK, unless the user cancelled it. */
        void answered() {
            Shell shell = getShell();
            if (shell != null && !shell.isDisposed()) {
                setReturnCode(OK);
                close();
            }
        }
    }

    // ---- helpers of the pages ----

    /** A text of the catalogs {@code iped-bfac-messages*}, formatted as the legacy {@code Messages} formats it. */
    static String text(String key, Object... args) {
        return Messages.getString(key, args);
    }

    /** {@code runnable} on the UI thread, unless the display is gone. */
    static void asyncOnUi(Display display, Runnable runnable) {
        if (display != null && !display.isDisposed()) {
            try {
                display.asyncExec(runnable);
            } catch (org.eclipse.swt.SWTException e) {
                // the display went away meanwhile: nothing to show
                LOGGER.debug("BFAC: the display is gone", e); //$NON-NLS-1$
            }
        }
    }

    /** The legacy Yes/No warning question ({@code JOptionPane.YES_NO_OPTION}, {@code WARNING_MESSAGE}). */
    static boolean askYesNo(Shell parent, String title, String message) {
        MessageDialog dialog = new MessageDialog(parent, title, null, message, MessageDialog.WARNING, 0,
                IDialogConstants.YES_LABEL, IDialogConstants.NO_LABEL);
        return dialog.open() == 0;
    }

    /** A font {@code heightDelta} points larger, in {@code style}, disposed with {@code control}. */
    static void useDerivedFont(Control control, int heightDelta, int style) {
        FontData[] data = control.getFont().getFontData();
        for (FontData fontData : data) {
            fontData.setHeight(fontData.getHeight() + heightDelta);
            fontData.setStyle(style);
        }
        Font font = new Font(control.getDisplay(), data);
        control.setFont(font);
        control.addListener(SWT.Dispose, event -> font.dispose());
    }

    /** The width of {@code columns} average characters of the font of {@code control}. */
    static int columnsWidth(Control control, int columns) {
        GC gc = new GC(control);
        try {
            return (int) Math.ceil(gc.getFontMetrics().getAverageCharacterWidth() * columns);
        } finally {
            gc.dispose();
        }
    }
}
