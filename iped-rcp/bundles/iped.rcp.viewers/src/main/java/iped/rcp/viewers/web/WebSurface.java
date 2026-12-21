package iped.rcp.viewers.web;

import java.util.Locale;
import java.util.function.Predicate;

import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.LocationEvent;
import org.eclipse.swt.browser.LocationListener;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;

/**
 * The web control of a viewer (task T128): a {@link Browser} of a supported
 * engine, made by {@link BrowserFactory}, or, without one, the degraded viewer
 * of inventory VW-10 (user decision DS-03 (a) of 2026-12-08; divergence
 * DV-85): the localized notice about the missing web engine, the text of the
 * content and "Open externally". The surface starts degraded when no
 * {@code Browser} can be created, and turns degraded later when the local
 * delivery cannot start ({@link #degrade}, research R15.1); the rest of the
 * UI keeps working either way.
 *
 * <p>
 * The notice is the same localized text for every web part
 * ({@code RcpWeb.RuntimeMissing} of the desktop catalog), shown once at the
 * top of the part, not for each item, except when the WebView2 refuses the
 * data folder because another UI uses it with other options (task T262;
 * {@link BrowserFactory#isDataFolderInUseWithOtherOptions}): then the notice
 * {@code RcpWeb.DataFolderInUse} says that another window of IPED, of another
 * version, uses the data folder of the web content, and that closing it lets
 * the content appear ({@link #noticeKeyFor}). The button reuses the legacy
 * label {@code HtmlViewer.OpenExternally} of the viewer catalog. The owner of
 * the surface fills the text ({@link #showDegradedText}) and the action of
 * the button ({@link #setOpenExternally}).
 *
 * <p>
 * Navigation (task T128 2/2; research R15.3; user decision DS-05 (b) of
 * 2026-12-08, divergence DV-87 part (1)): the owner shows content only through
 * {@link #setUrl} and {@link #setText}, which mark the navigation of the
 * application before they start it, and a {@link LocationListener} of the
 * browser vetoes every other navigation ({@link NavigationGuard}): the exact
 * URL of the last {@code setUrl} passes, again and again (the Reload of the
 * default menu of the engine, the {@code href=""} of the attachment links of
 * the e-mail generators), with any fragment of that document; the first
 * navigation after a {@code setText} passes ({@code about:blank}, or the
 * {@code data:} URL the engine gives the text), and then only its exact URL
 * and its fragments. Back/Forward to the page of another item of the same
 * origin (menu, Alt+Left/Right, the side buttons of the mouse, the gestures of
 * WebKitGTK), the links and the scripts of the page and the frames are
 * vetoed, whatever {@link LocationEvent#top} says (SWT 3.126 fills it only on
 * Edge). A {@code javascript:} URL passes: it runs in the page, under its
 * Content-Security-Policy. The vetoed URLs go to the log at DEBUG, without
 * the token of the local delivery.
 *
 * <p>
 * UI thread only.
 */
public final class WebSurface {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebSurface.class);

    /** SWTBot widget id key. */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    /** SWTBot id of the notice of the degraded viewer. */
    public static final String NOTICE_ID = "iped.rcp.viewers.web.degraded.notice"; //$NON-NLS-1$
    /** SWTBot id of the text of the degraded viewer. */
    public static final String TEXT_ID = "iped.rcp.viewers.web.degraded.text"; //$NON-NLS-1$
    /** SWTBot id of the "Open externally" button of the degraded viewer. */
    public static final String OPEN_ID = "iped.rcp.viewers.web.degraded.open"; //$NON-NLS-1$

    /** Key of the notice in the desktop catalog: no usable web engine (or no local delivery). */
    public static final String NOTICE_KEY = "RcpWeb.RuntimeMissing"; //$NON-NLS-1$
    /**
     * Key of the notice in the desktop catalog when another UI uses the data
     * folder of the engine with other options (task T262).
     */
    public static final String DATA_FOLDER_NOTICE_KEY = "RcpWeb.DataFolderInUse"; //$NON-NLS-1$
    /** Catalog and key of the legacy label of the button ({@code HtmlViewer}). */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$
    static final String OPEN_KEY = "HtmlViewer.OpenExternally"; //$NON-NLS-1$

    private final Composite container;
    private final NavigationGuard guard = new NavigationGuard();
    private Browser browser;
    private Composite degraded;
    private Text text;
    private Button openButton;
    private Runnable openExternally;
    private String degradedText = ""; //$NON-NLS-1$
    private String noticeKey = NOTICE_KEY;

    /** A surface in {@code container}, which has a {@link FillLayout}. */
    WebSurface(Composite container) {
        this.container = container;
    }

    /** The control to lay out in the viewer. */
    public Control control() {
        return container;
    }

    /** The browser, or {@code null} once the surface is degraded. */
    public Browser browser() {
        return browser;
    }

    /** Whether the surface shows the degraded viewer. */
    public boolean isDegraded() {
        return degraded != null;
    }

    /** Installs the browser made by the factory, under the navigation veto. */
    void useBrowser(Browser newBrowser) {
        browser = newBrowser;
        browser.addLocationListener(guard);
        container.layout(true, true);
    }

    /**
     * Shows the page at {@code url} (a URL of the local delivery): marks it as
     * the navigation of the application, then navigates.
     *
     * @return {@code false} when the surface is degraded or the engine refused
     *         the navigation
     */
    public boolean setUrl(String url) {
        if (browser == null || browser.isDisposed()) {
            return false;
        }
        guard.expectUrl(url);
        return browser.setUrl(url);
    }

    /**
     * Shows {@code html} as a page of its own ({@code Browser.setText}: origin
     * {@code about:blank}, at most 2 MB on Edge): marks it as the navigation
     * of the application, then navigates.
     *
     * @return {@code false} when the surface is degraded or the engine refused
     *         the text
     */
    public boolean setText(String html) {
        if (browser == null || browser.isDisposed()) {
            return false;
        }
        guard.expectText();
        return browser.setText(html);
    }

    /**
     * Lets the navigations {@code rule} accepts pass the veto too: the frames
     * of the map page in the Google mode (task T137 keeps their origins);
     * never used by the viewers of evidence. {@code null} restores the strict
     * veto.
     */
    public void allowNavigation(Predicate<String> rule) {
        guard.extra = rule;
    }

    /**
     * Replaces the browser, if any, by the degraded viewer (the local delivery
     * could not start, or no engine: research R15.1), with the notice of
     * {@code cause} ({@link #noticeKeyFor}). Logs the cause through
     * {@link BrowserFactory}, at WARN once per process. Nothing when already
     * degraded.
     */
    public void degrade(Throwable cause) {
        if (degraded != null || container.isDisposed()) {
            return;
        }
        BrowserFactory.reportDegraded(cause);
        noticeKey = noticeKeyFor(cause);
        if (browser != null && !browser.isDisposed()) {
            browser.dispose();
        }
        browser = null;
        // a Browser that failed inside its constructor is left by SWT; the
        // factory drops it, and nothing else may stay beside the degraded view
        for (Control child : container.getChildren()) {
            child.dispose();
        }
        createDegraded();
        container.layout(true, true);
    }

    /**
     * Shows {@code content} as the text of the degraded viewer (the owner
     * gives the text of the item; the PDF viewer gives its own form); nothing
     * when the surface has a browser.
     */
    public void showDegradedText(String content) {
        degradedText = content == null ? "" : content; //$NON-NLS-1$
        if (text != null && !text.isDisposed()) {
            text.setText(degradedText);
        }
    }

    /**
     * Sets what "Open externally" of the degraded viewer opens; {@code null}
     * disables the button (no item shown).
     */
    public void setOpenExternally(Runnable action) {
        openExternally = action;
        if (openButton != null && !openButton.isDisposed()) {
            openButton.setEnabled(action != null);
        }
    }

    /** The notice shown by the degraded viewer, or {@code null} when not degraded. */
    public String noticeText() {
        return degraded == null ? null : Messages.getString(noticeKey);
    }

    /**
     * The catalog key of the notice shown by the degraded viewer
     * ({@link #NOTICE_KEY} or {@link #DATA_FOLDER_NOTICE_KEY}), or {@code null}
     * when not degraded.
     */
    public String noticeKey() {
        return degraded == null ? null : noticeKey;
    }

    /**
     * The catalog key of the notice of a surface degraded by {@code cause}
     * (task T262): {@link #DATA_FOLDER_NOTICE_KEY} when the WebView2 refused
     * the data folder another UI uses with other options
     * ({@link BrowserFactory#isDataFolderInUseWithOtherOptions}), else
     * {@link #NOTICE_KEY} (no engine, an engine that is not supported, the
     * local delivery that could not start, the test hook).
     */
    public static String noticeKeyFor(Throwable cause) {
        return BrowserFactory.isDataFolderInUseWithOtherOptions(cause) ? DATA_FOLDER_NOTICE_KEY : NOTICE_KEY;
    }

    private void createDegraded() {
        degraded = new Composite(container, SWT.NONE);
        GridLayout layout = new GridLayout(2, false);
        layout.marginWidth = 6;
        layout.marginHeight = 6;
        degraded.setLayout(layout);

        Label icon = new Label(degraded, SWT.NONE);
        // a system image of the display: never disposed here
        icon.setImage(degraded.getDisplay().getSystemImage(SWT.ICON_WARNING));
        icon.setLayoutData(new GridData(SWT.BEGINNING, SWT.BEGINNING, false, false));

        Label notice = new Label(degraded, SWT.WRAP);
        notice.setText(Messages.getString(noticeKey));
        notice.setData(SWTBOT_KEY, NOTICE_ID);
        GridData noticeData = new GridData(SWT.FILL, SWT.BEGINNING, true, false);
        noticeData.widthHint = 200;
        notice.setLayoutData(noticeData);

        text = new Text(degraded, SWT.MULTI | SWT.READ_ONLY | SWT.WRAP | SWT.V_SCROLL | SWT.BORDER);
        text.setData(SWTBOT_KEY, TEXT_ID);
        text.setText(degradedText);
        text.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 2, 1));

        openButton = new Button(degraded, SWT.PUSH);
        openButton.setText(Messages.getString(VIEWER_BUNDLE, OPEN_KEY));
        openButton.setData(SWTBOT_KEY, OPEN_ID);
        openButton.setEnabled(openExternally != null);
        openButton.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false, 2, 1));
        openButton.addListener(SWT.Selection, event -> {
            Runnable action = openExternally;
            if (action != null) {
                action.run();
            }
        });
    }

    /**
     * The navigation veto of a surface (task T128; research R15.3): see the
     * class comment. The decision is the pure function {@link #decide}.
     */
    static final class NavigationGuard implements LocationListener {

        /** How a navigation is decided. */
        enum Decision {
            /** The URL of the application, a fragment of its document, a {@code javascript:} URL or an extra rule. */
            ALLOW,
            /** The first navigation after a {@code setText}: passes, and its URL becomes the one allowed. */
            ALLOW_TEXT,
            /** Anything else. */
            VETO
        }

        private static final String ABOUT_BLANK = "about:blank"; //$NON-NLS-1$
        private static final int LOGGED_LENGTH = 200;

        /** The exact URL allowed, without fragment, or {@code null}. */
        private String allowed;
        /** A {@code setText} was called and its navigation has not started yet. */
        private boolean textPending;
        /** Navigations the owner lets pass too (task T137), or {@code null}. */
        Predicate<String> extra;

        void expectUrl(String url) {
            allowed = withoutFragment(url);
            textPending = false;
        }

        void expectText() {
            allowed = null;
            textPending = true;
        }

        @Override
        public void changing(LocationEvent event) {
            if (apply(event.location) == Decision.VETO) {
                event.doit = false;
                LOGGER.debug("Navigation vetoed: {}", loggable(event.location)); //$NON-NLS-1$
            }
        }

        /** Decides a navigation to {@code location} and keeps the URL of a {@code setText} once it navigates. */
        Decision apply(String location) {
            Decision decision = decide(location, allowed, textPending);
            if (decision == Decision.VETO && extra != null && location != null && extra.test(location)) {
                decision = Decision.ALLOW;
            }
            if (decision == Decision.ALLOW_TEXT) {
                allowed = withoutFragment(location);
                textPending = false;
            }
            return decision;
        }

        @Override
        public void changed(LocationEvent event) {
            // nothing: the veto decides in changing
        }

        /**
         * The decision on a navigation to {@code location} while
         * {@code allowed} (without fragment) is the URL of the application and
         * {@code textPending} tells whether a {@code setText} has not navigated
         * yet.
         */
        static Decision decide(String location, String allowed, boolean textPending) {
            if (location == null || location.isEmpty()) {
                return Decision.VETO;
            }
            String lower = location.toLowerCase(Locale.ROOT);
            if (lower.startsWith("javascript:")) { //$NON-NLS-1$
                return Decision.ALLOW;
            }
            if (textPending && (withoutFragment(lower).equals(ABOUT_BLANK) || lower.startsWith("data:text/html"))) { //$NON-NLS-1$
                return Decision.ALLOW_TEXT;
            }
            if (allowed != null && withoutFragment(location).equals(allowed)) {
                return Decision.ALLOW;
            }
            return Decision.VETO;
        }

        /** {@code url} without its fragment. */
        static String withoutFragment(String url) {
            if (url == null) {
                return null;
            }
            int hash = url.indexOf('#');
            return hash < 0 ? url : url.substring(0, hash);
        }

        /** A URL for the log: without the token of the delivery, and short. */
        static String loggable(String url) {
            String redacted = ContentServer.redact(url);
            if (redacted != null && redacted.length() > LOGGED_LENGTH) {
                return redacted.substring(0, LOGGED_LENGTH) + "..."; //$NON-NLS-1$
            }
            return redacted;
        }
    }
}
