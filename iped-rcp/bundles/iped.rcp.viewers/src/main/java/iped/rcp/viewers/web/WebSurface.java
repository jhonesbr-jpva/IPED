package iped.rcp.viewers.web;

import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;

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
 * top of the part, not for each item; the button reuses the legacy label
 * {@code HtmlViewer.OpenExternally} of the viewer catalog. The owner of the
 * surface fills the text ({@link #showDegradedText}) and the action of the
 * button ({@link #setOpenExternally}).
 *
 * <p>
 * UI thread only.
 */
public final class WebSurface {

    /** SWTBot widget id key. */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    /** SWTBot id of the notice of the degraded viewer. */
    public static final String NOTICE_ID = "iped.rcp.viewers.web.degraded.notice"; //$NON-NLS-1$
    /** SWTBot id of the text of the degraded viewer. */
    public static final String TEXT_ID = "iped.rcp.viewers.web.degraded.text"; //$NON-NLS-1$
    /** SWTBot id of the "Open externally" button of the degraded viewer. */
    public static final String OPEN_ID = "iped.rcp.viewers.web.degraded.open"; //$NON-NLS-1$

    /** Key of the notice in the desktop catalog. */
    static final String NOTICE_KEY = "RcpWeb.RuntimeMissing"; //$NON-NLS-1$
    /** Catalog and key of the legacy label of the button ({@code HtmlViewer}). */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$
    static final String OPEN_KEY = "HtmlViewer.OpenExternally"; //$NON-NLS-1$

    private final Composite container;
    private Browser browser;
    private Composite degraded;
    private Text text;
    private Button openButton;
    private Runnable openExternally;
    private String degradedText = ""; //$NON-NLS-1$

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

    /** Installs the browser made by the factory. */
    void useBrowser(Browser newBrowser) {
        browser = newBrowser;
        container.layout(true, true);
    }

    /**
     * Replaces the browser, if any, by the degraded viewer (the local delivery
     * could not start, or no engine: research R15.1). Logs the cause through
     * {@link BrowserFactory}, at WARN once per process. Nothing when already
     * degraded.
     */
    public void degrade(Throwable cause) {
        if (degraded != null || container.isDisposed()) {
            return;
        }
        BrowserFactory.reportDegraded(cause);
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
        return degraded == null ? null : Messages.getString(NOTICE_KEY);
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
        notice.setText(Messages.getString(NOTICE_KEY));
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
}
