package iped.rcp.views.bfac;

import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.bfac.api.BfacApiClient;
import iped.bfac.api.LoginResult;
import iped.rcp.views.SearchBarPart;

/**
 * The login page of the BFAC dialog (task T114, inventory EX-05): the port of
 * the legacy {@code iped.bfac.ui.LoginPanel} to SWT. The URL of the server,
 * the user name (the one the client keeps, filled in) and the password; the
 * login runs in a Job ({@code apiClient.login}), with the fields and the button
 * disabled and the busy cursor meanwhile, and Enter in the password field logs
 * in too. The status line shows the legacy messages in the legacy colors: red
 * for an error, blue while logging in, orange after the session expired. UI
 * thread.
 */
final class BfacLoginPage {

    /** SWTBot ids of the widgets of the page. */
    static final String SERVER_URL_WIDGET_ID = "iped.rcp.views.bfac.serverUrl";
    static final String USERNAME_WIDGET_ID = "iped.rcp.views.bfac.username";
    static final String PASSWORD_WIDGET_ID = "iped.rcp.views.bfac.password";
    static final String LOGIN_WIDGET_ID = "iped.rcp.views.bfac.login";
    static final String STATUS_WIDGET_ID = "iped.rcp.views.bfac.loginStatus";

    private static final Logger LOGGER = LoggerFactory.getLogger(BfacLoginPage.class);

    /** The colors of the legacy status line ({@code java.awt.Color.RED}, {@code BLUE} and {@code ORANGE}). */
    private static final Color RED = new Color(255, 0, 0);
    private static final Color BLUE = new Color(0, 0, 255);
    private static final Color ORANGE = new Color(255, 200, 0);

    /** What the page tells the dialog. */
    interface Listener {

        /** The login succeeded (UI thread). */
        void onLoginSuccess(String username);
    }

    private final Composite control;
    private final BfacApiClient apiClient;
    private final Listener listener;
    private final Label serverUrlLabel;
    private final Text usernameField;
    private final Text passwordField;
    private final Button loginButton;
    private final Label statusLabel;

    BfacLoginPage(Composite parent, BfacApiClient apiClient, Listener listener) {
        this.apiClient = apiClient;
        this.listener = listener;
        control = new Composite(parent, SWT.NONE);
        GridLayout outer = new GridLayout(1, false);
        outer.marginWidth = 20;
        outer.marginHeight = 20;
        control.setLayout(outer);

        // the legacy GridBagLayout centers the form in the card
        Composite form = new Composite(control, SWT.NONE);
        form.setLayoutData(new GridData(SWT.CENTER, SWT.CENTER, true, true));
        form.setLayout(new GridLayout(2, false));

        Label title = new Label(form, SWT.CENTER);
        title.setText(BfacDialog.text("BfacDialog.LoginTitle"));
        BfacDialog.useDerivedFont(title, 6, SWT.BOLD);
        GridData titleData = new GridData(SWT.CENTER, SWT.CENTER, true, false, 2, 1);
        title.setLayoutData(titleData);
        Label gap = new Label(form, SWT.NONE);
        GridData gapData = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
        gapData.heightHint = 12;
        gap.setLayoutData(gapData);

        label(form, BfacDialog.text("BfacDialog.ServerUrl"));
        serverUrlLabel = new Label(form, SWT.NONE);
        serverUrlLabel.setText(apiClient.getBaseUrl());
        serverUrlLabel.setFont(JFaceResources.getTextFont());
        serverUrlLabel.setData(SearchBarPart.SWTBOT_KEY, SERVER_URL_WIDGET_ID);
        serverUrlLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        label(form, BfacDialog.text("BfacDialog.Username"));
        usernameField = new Text(form, SWT.BORDER | SWT.SINGLE);
        usernameField.setData(SearchBarPart.SWTBOT_KEY, USERNAME_WIDGET_ID);
        usernameField.setLayoutData(fieldData(usernameField));

        label(form, BfacDialog.text("BfacDialog.Password"));
        passwordField = new Text(form, SWT.BORDER | SWT.SINGLE | SWT.PASSWORD);
        passwordField.setData(SearchBarPart.SWTBOT_KEY, PASSWORD_WIDGET_ID);
        passwordField.setLayoutData(fieldData(passwordField));
        // Enter in the password field logs in, as the legacy action listener
        passwordField.addListener(SWT.DefaultSelection, event -> onLogin());

        loginButton = new Button(form, SWT.PUSH);
        loginButton.setText(BfacDialog.text("BfacDialog.Login"));
        loginButton.setData(SearchBarPart.SWTBOT_KEY, LOGIN_WIDGET_ID);
        GridData buttonData = new GridData(SWT.CENTER, SWT.CENTER, false, false, 2, 1);
        buttonData.verticalIndent = 15;
        loginButton.setLayoutData(buttonData);
        loginButton.addListener(SWT.Selection, event -> onLogin());

        statusLabel = new Label(form, SWT.CENTER | SWT.WRAP);
        statusLabel.setText(" "); //$NON-NLS-1$
        statusLabel.setForeground(RED);
        statusLabel.setData(SearchBarPart.SWTBOT_KEY, STATUS_WIDGET_ID);
        GridData statusData = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
        statusData.verticalIndent = 8;
        statusData.widthHint = 420;
        statusLabel.setLayoutData(statusData);

        String storedUsername = apiClient.getStoredUsername();
        if (storedUsername != null && !storedUsername.isEmpty()) {
            usernameField.setText(storedUsername);
        }
    }

    Control control() {
        return control;
    }

    void setServerUrl(String url) {
        serverUrlLabel.setText(url);
    }

    void setUsername(String username) {
        usernameField.setText(username);
    }

    void clearPassword() {
        passwordField.setText(""); //$NON-NLS-1$
    }

    /** The legacy orange "Session expired. Please log in again." */
    void showSessionExpiredMessage() {
        setStatus(ORANGE, BfacDialog.text("BfacDialog.SessionExpiredLoginAgain"));
    }

    void resetStatus() {
        setStatus(RED, " "); //$NON-NLS-1$
    }

    /** The legacy {@code LoginPanel.onLogin}: the login in a Job, the page disabled meanwhile. */
    private void onLogin() {
        if (!loginButton.isEnabled()) {
            return;
        }
        String username = usernameField.getText().trim();
        String password = passwordField.getText();
        if (username.isEmpty() || password.isEmpty()) {
            setStatus(RED, BfacDialog.text("BfacDialog.EnterCredentials"));
            return;
        }
        setEnabled(false);
        Shell shell = control.getShell();
        shell.setCursor(control.getDisplay().getSystemCursor(SWT.CURSOR_WAIT));
        setStatus(BLUE, BfacDialog.text("BfacDialog.LoggingIn"));

        Display display = control.getDisplay();
        Job job = Job.create("BFAC login", monitor -> { //$NON-NLS-1$
            LoginResult result;
            String failure = null;
            try {
                result = apiClient.login(username, password);
            } catch (RuntimeException e) {
                LOGGER.warn("BFAC login failed", e); //$NON-NLS-1$
                result = null;
                failure = e.getMessage();
            }
            LoginResult outcome = result;
            String error = failure;
            BfacDialog.asyncOnUi(display, () -> finishLogin(username, outcome, error));
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /** The legacy {@code done()} of the login worker (UI thread). */
    private void finishLogin(String username, LoginResult result, String failure) {
        if (control.isDisposed()) {
            return;
        }
        try {
            if (result == null) {
                setStatus(RED, BfacDialog.text("BfacDialog.Error", failure));
            } else if (result.isSuccess()) {
                passwordField.setText(""); //$NON-NLS-1$
                statusLabel.setText(" "); //$NON-NLS-1$
                listener.onLoginSuccess(username);
            } else {
                setStatus(RED, result.getMessage());
            }
        } finally {
            if (!control.isDisposed()) {
                setEnabled(true);
                control.getShell().setCursor(null);
            }
        }
    }

    private void setEnabled(boolean enabled) {
        loginButton.setEnabled(enabled);
        usernameField.setEnabled(enabled);
        passwordField.setEnabled(enabled);
    }

    private void setStatus(Color color, String text) {
        statusLabel.setForeground(color);
        statusLabel.setText(text == null ? "" : text); //$NON-NLS-1$
        statusLabel.getParent().layout(true);
    }

    private static void label(Composite parent, String text) {
        Label label = new Label(parent, SWT.NONE);
        label.setText(text);
        label.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
    }

    /** A field 25 columns wide, as the legacy {@code JTextField(25)}. */
    private static GridData fieldData(Text field) {
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = BfacDialog.columnsWidth(field, 25);
        return data;
    }
}
