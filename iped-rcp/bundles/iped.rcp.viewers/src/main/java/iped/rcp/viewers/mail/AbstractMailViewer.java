package iped.rcp.viewers.mail;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.part.RcpAttachmentSearcher;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.BrowserKeyForwarder;
import iped.rcp.viewers.web.BrowserShims;
import iped.rcp.viewers.web.BrowserShims.Page;
import iped.rcp.viewers.web.BrowserShims.PageBridge;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.viewers.web.ContentServer.Content;
import iped.rcp.viewers.web.ViewerTheme;
import iped.rcp.viewers.web.WebPageAssembler;
import iped.rcp.viewers.web.WebSnapshot;
import iped.rcp.viewers.web.WebSurface;
import iped.rcp.views.common.ExternalOpenUi;
import iped.utils.FileContentSource;

/**
 * Base of the SWT viewers of e-mail and Outlook messages of the preview (task
 * T135, inventory VW-05, VW-33 and VW-38; FR-011/FR-031): the counterparts of
 * the legacy {@code EmailViewer} and {@code MsgViewer}, which generated a page
 * and showed it in the JavaFX {@code WebView} of the legacy
 * {@code HtmlViewer} they extend, over the web infrastructure of task T128.
 *
 * <p>
 * {@link #prepare} (the load Job) generates the page of the message
 * ({@link #generate}: {@link EmailHtmlGenerator} or {@link MsgHtmlGenerator}),
 * publishes its parts under the stamp of the input
 * ({@link ContentServer#publishAttachments}: the {@code att/<stamp>/<n>}
 * routes the page points to, user decision DS-04 (a)) and the page itself,
 * with the head injection of {@link BrowserShims}: {@code window.app} (the
 * legacy {@code app} of the viewers: the attachments by index or query, the
 * opening of a page too big to be shown), the highlight of the query terms
 * with the hit navigation of the legacy {@code HtmlViewer} (previous/next
 * without wrapping, the in-viewer search with wrapping and its "N/M"), the
 * {@code .ipedtheme} rule of the theme (the header block of the generators
 * has that class; the rest is evidence, shown as it is) and the window
 * shortcuts. The page goes under the policy of the viewers whose pages run
 * scripts ({@link ContentServer#CSP_WITH_PAGE_SCRIPTS}, research R15.3): the
 * legacy viewers turned JavaScript on (the attachment links are inline
 * {@code onclick} handlers), and nothing loads from the network.
 * {@link #show} navigates on the UI thread.
 *
 * <p>
 * The links of the attachments keep their {@code href=""}, which reloads the
 * page of the item after the click (the navigation veto of
 * {@link WebSurface} lets the exact URL pass, as the legacy {@code WebView}
 * reloaded), and the attachment opens outside, as the legacy viewers did
 * ({@link ExternalOpenUi#openAttachment}, {@link ExternalOpenUi#openLinkedItem}).
 * The engine keeps its default menu and its DevTools (user decision DS-05
 * (b)). Without a web engine the viewer is the degraded viewer of task T128:
 * the notice, the text of the page and "Open externally", which opens a copy
 * of the page as the legacy {@code openExternal} did.
 *
 * <p>
 * The temporary files of a generated page live while the page may be shown:
 * a new load releases every other page, and {@link #clear} and
 * {@link #dispose} release them all, off the UI thread.
 */
public abstract class AbstractMailViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractMailViewer.class);

    private static final long UI_POLL_MS = 100;

    /** A media type that may go into the header of a response of the local delivery. */
    private static final Pattern MEDIA_TYPE = Pattern.compile("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+"); //$NON-NLS-1$

    /** A charset name that may go into the header of a response of the local delivery. */
    private static final Pattern CHARSET = Pattern.compile("[A-Za-z0-9!#$%&+^_`{}~.-]+"); //$NON-NLS-1$

    private Display display;
    private ViewerHost host;
    private WebSurface surface;
    private RcpAttachmentSearcher searcher;
    /** Key configuration of the keyboard shim of the pages ({@code null}: none). */
    private volatile String keyConfig;
    /** What the last {@link #prepare} made, for the {@link #show} of the same stamp. */
    private volatile Prepared prepared;
    /** The input shown, or {@code null}. UI thread. */
    private ViewerInput shown;
    /** The page shown, or {@code null}. UI thread, read by the bridge. */
    private volatile GeneratedMail shownMail;
    private volatile boolean disposed;
    /** Every page generated and not released yet. */
    private final List<GeneratedMail> generated = new ArrayList<>();

    /** What {@link #prepare} made for one input. */
    record Prepared(long stamp, String url, String degradedText, GeneratedMail mail, boolean tooBig, boolean blank) {
    }

    /** The state of the UI that {@link #prepare} needs, read on the UI thread. */
    record UiState(ViewerTheme theme, boolean degraded) {
    }

    /**
     * Generates the page of the message of {@code input} (the Job of the
     * load), its parts at the URLs of {@code linker}.
     *
     * @throws CancellationException when {@code monitor} is canceled
     */
    protected abstract GeneratedMail generate(ViewerInput input, EmailHtmlGenerator.PartLinker linker,
            File tempDir, IProgressMonitor monitor) throws IOException;

    /**
     * Whether a page of {@code size} bytes is shown as the page of a document
     * too big to be shown (legacy {@code getMaxHtmlSize()}).
     */
    protected abstract boolean isTooBig(long size);

    /**
     * {@code app.open(...)} of the page (legacy {@code AttachmentOpen.open}):
     * runs inside the call of the page, on the UI thread; posts the opening.
     */
    protected abstract void open(Object[] arguments, GeneratedMail mail);

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        display = viewerHost.getDisplay();
        host = viewerHost;
        ICaseSessionManager sessions = viewerHost.getService(ICaseSessionManager.class);
        searcher = sessions == null ? null : new RcpAttachmentSearcher(sessions);
        surface = BrowserFactory.create(parent);
        Browser browser = surface.browser();
        if (browser != null) {
            BrowserShims.installBridge(browser, new Bridge());
            // the hit position function exists before the first page loads
            BrowserShims.hits(surface);
            BrowserKeyForwarder forwarder = BrowserKeyForwarder.of(browser);
            keyConfig = forwarder == null ? null : forwarder.keyConfig();
        }
        surface.setOpenExternally(null);
        return surface.control();
    }

    // ------------------------------------------------------------------
    // loading

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        prepared = null;
        UiState ui = uiState(monitor);
        releaseAllBut(shownMail);
        long stamp = input.stamp();
        ContentServer server = ContentServer.get();
        GeneratedMail mail;
        try {
            mail = generate(input, index -> partUrl(server, stamp, index), tempDir(), monitor);
        } catch (CancellationException e) {
            throw new OperationCanceledException();
        }
        synchronized (generated) {
            generated.add(mail);
        }
        checkCanceled(monitor);
        if (mail.html() == null) {
            // the message could not be read: the empty page, as the legacy viewer showed
            prepared = new Prepared(stamp, null, null, mail, false, true);
            return;
        }
        boolean tooBig = isTooBig(mail.html().length());
        if (ui.degraded()) {
            prepared = new Prepared(stamp, null, degradedText(mail, tooBig), mail, tooBig, false);
            return;
        }
        Content page;
        String policy;
        if (tooBig) {
            String nonce = ContentServer.newNonce();
            page = WebPageAssembler.assemble(HtmlContentViewer.tooBigPage(nonce).getBytes(StandardCharsets.UTF_8),
                    BrowserShims.headInjection(Page.of(nonce).withApp().withTheme(ui.theme()).withKeys(keyConfig)));
            policy = ContentServer.cspWithoutPageScripts(nonce);
        } else {
            page = WebPageAssembler.assemble(new FileContentSource(mail.html()),
                    BrowserShims.headInjection(Page.of(null).withApp()
                            .withTerms(HtmlContentViewer.legacyTermOrder(input.highlightTerms()))
                            .withTheme(ui.theme()).withKeys(keyConfig)));
            policy = ContentServer.CSP_WITH_PAGE_SCRIPTS;
        }
        checkCanceled(monitor);
        List<Content> parts = new ArrayList<>();
        for (GeneratedMail.Part part : mail.parts()) {
            parts.add(Content.ofSource(part.content(), servedType(part)));
        }
        if (!server.publishAttachments(stamp, parts) || !server.publishDocument(stamp, page, policy)) {
            // the coordinator retired the stamp: a newer input superseded this one
            throw new OperationCanceledException();
        }
        String url;
        try {
            url = server.documentUri(stamp).toString();
        } catch (IOException e) {
            // the local delivery cannot start: the surface degrades when shown (research R15.1)
            LOGGER.warn("The local content delivery could not start", e); //$NON-NLS-1$
            prepared = new Prepared(stamp, null, degradedText(mail, tooBig), mail, tooBig, false);
            return;
        }
        prepared = new Prepared(stamp, url, null, mail, tooBig, false);
    }

    @Override
    public void show(ViewerInput input) {
        Prepared ready = prepared;
        prepared = null;
        if (ready == null || ready.stamp() != input.stamp()) {
            showNothing();
            return;
        }
        shown = input;
        shownMail = ready.mail();
        if (ready.blank()) {
            showNothing();
            return;
        }
        if (ready.url() == null && !surface.isDegraded()) {
            surface.degrade(new IOException("The local content delivery could not start")); //$NON-NLS-1$
        }
        GeneratedMail mail = ready.mail();
        if (surface.isDegraded()) {
            surface.showDegradedText(ready.degradedText());
            surface.setOpenExternally(() -> openPageExternally(mail));
            return;
        }
        surface.setOpenExternally(() -> openPageExternally(mail));
        surface.setUrl(ready.url());
    }

    @Override
    public void clear() {
        prepared = null;
        shown = null;
        shownMail = null;
        showNothing();
        releaseLater(null);
    }

    /** The empty page of the theme (legacy {@code UiUtil.getUIEmptyHtml}), or the empty degraded viewer. */
    private void showNothing() {
        if (surface == null || surface.control().isDisposed()) {
            return;
        }
        surface.setOpenExternally(null);
        if (surface.isDegraded()) {
            surface.showDegradedText(""); //$NON-NLS-1$
        } else {
            surface.setText(ViewerTheme.of(surface.control()).emptyPage());
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        prepared = null;
        shown = null;
        shownMail = null;
        releaseLater(null);
    }

    // ------------------------------------------------------------------
    // chrome

    @Override
    public HitNavigator hits() {
        if (surface == null || surface.isDegraded() || surface.browser() == null) {
            return null;
        }
        return BrowserShims.hits(surface);
    }

    /** The in-viewer search of the legacy HTML family ({@code HtmlViewer.isSearchSupported}). */
    @Override
    public boolean supportsSearchInViewer() {
        return surface != null && !surface.isDegraded() && surface.browser() != null;
    }

    /** The page as it is on the screen ({@link WebSnapshot}); {@code null} without a page. */
    @Override
    public ImageData snapshot() {
        if (shown == null || surface == null || surface.isDegraded() || surface.browser() == null) {
            return null;
        }
        return WebSnapshot.of(surface.browser());
    }

    // ------------------------------------------------------------------
    // helpers

    /** The attachment searcher of the open case (legacy {@code AttachmentSearcherImpl}), or {@code null}. */
    protected RcpAttachmentSearcher searcher() {
        return searcher;
    }

    /** The shell of the viewer, or {@code null} once disposed. UI thread. */
    protected Shell shell() {
        return surface == null || surface.control().isDisposed() ? null : surface.control().getShell();
    }

    /** The URL of part {@code index} of {@code stamp} in the local delivery, which it starts if needed. */
    private static String partUrl(ContentServer server, long stamp, int index) {
        try {
            return server.attachmentUri(stamp, index).toString();
        } catch (IOException e) {
            // the page then degrades when it is published: any URL will do for now
            LOGGER.debug("The local delivery could not give the URL of a part: {}", e.toString()); //$NON-NLS-1$
            return URI.create("about:blank").toString(); //$NON-NLS-1$
        }
    }

    /**
     * The media type a part is served with: the type the message declares
     * when it is a plain media type (with the charset of the bytes of a text
     * part), else {@code application/octet-stream}; the engine sniffs the
     * images itself.
     */
    static String servedType(GeneratedMail.Part part) {
        String type = part.mediaType();
        if (type == null || !MEDIA_TYPE.matcher(type).matches()) {
            return "application/octet-stream"; //$NON-NLS-1$
        }
        if (type.regionMatches(true, 0, "text/", 0, 5) && part.charset() != null //$NON-NLS-1$
                && CHARSET.matcher(part.charset()).matches()) {
            return type + "; charset=" + part.charset(); //$NON-NLS-1$
        }
        return type;
    }

    /** The temporary folder of the process now (the one of the engine once a case is open, task T156). */
    private static File tempDir() {
        return new File(System.getProperty("java.io.tmpdir")); //$NON-NLS-1$
    }

    /** The text of the degraded viewer: the legacy "too big" text, or the text of the page. */
    private static String degradedText(GeneratedMail mail, boolean tooBig) {
        if (tooBig) {
            return EmailHtmlGenerator.message("HtmlViewer.TooBigToOpen"); //$NON-NLS-1$
        }
        return HtmlContentViewer.textOf(new FileContentSource(mail.html()));
    }

    private static void checkCanceled(IProgressMonitor monitor) {
        if (monitor != null && monitor.isCanceled()) {
            throw new OperationCanceledException();
        }
    }

    /**
     * The theme and the state of the surface, read on the UI thread without
     * blocking it: the load Job waits for an {@code asyncExec}, giving up when
     * its monitor is canceled.
     */
    private UiState uiState(IProgressMonitor monitor) throws InterruptedException {
        Display uiDisplay = display;
        if (uiDisplay == null || uiDisplay.isDisposed() || disposed) {
            throw new OperationCanceledException();
        }
        CompletableFuture<UiState> state = new CompletableFuture<>();
        try {
            uiDisplay.asyncExec(() -> {
                if (disposed || surface == null || surface.control().isDisposed()) {
                    state.complete(null);
                } else {
                    state.complete(new UiState(ViewerTheme.of(surface.control()), surface.isDegraded()));
                }
            });
        } catch (SWTException e) {
            throw new OperationCanceledException();
        }
        while (true) {
            checkCanceled(monitor);
            try {
                UiState value = state.get(UI_POLL_MS, TimeUnit.MILLISECONDS);
                if (value == null) {
                    throw new OperationCanceledException();
                }
                return value;
            } catch (TimeoutException e) {
                // ask the monitor again
            } catch (ExecutionException e) {
                throw new IllegalStateException(e.getCause());
            }
        }
    }

    /** Releases every generated page but {@code keep}. Any thread. */
    private void releaseAllBut(GeneratedMail keep) {
        takeAllBut(keep).forEach(GeneratedMail::release);
    }

    /**
     * Releases in a Job (deleting files never runs on the UI thread) every
     * page generated so far but {@code keep}: the pages are taken now, so a
     * page a later load generates is never released by this Job.
     */
    private void releaseLater(GeneratedMail keep) {
        List<GeneratedMail> stale = takeAllBut(keep);
        if (stale.isEmpty()) {
            return;
        }
        Job job = Job.create("Release the pages of the mail viewer", monitor -> { //$NON-NLS-1$
            stale.forEach(GeneratedMail::release);
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /** Takes out of the generated pages every one but {@code keep}. Any thread. */
    private List<GeneratedMail> takeAllBut(GeneratedMail keep) {
        List<GeneratedMail> stale = new ArrayList<>();
        synchronized (generated) {
            generated.removeIf(mail -> {
                if (mail != keep) {
                    stale.add(mail);
                    return true;
                }
                return false;
            });
        }
        return stale;
    }

    /**
     * Opens a copy of the page outside (the link of the page of a page too big
     * to be shown, the button of the degraded viewer; legacy
     * {@code FileHandler.openExternal}, which opened the copy of the page the
     * viewer loaded). UI thread.
     */
    private void openPageExternally(GeneratedMail mail) {
        Shell shell = shell();
        if (mail == null || mail.html() == null || shell == null || mail.isReleased()) {
            return;
        }
        ExternalOpenUi.openContent(shell, null, new FileContentSource(mail.html()));
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** The web surface of the viewer. */
    public WebSurface surface() {
        return surface;
    }

    /** The input shown, or {@code null}. */
    public ViewerInput shownInput() {
        return shown;
    }

    /** The page shown, or {@code null}. */
    public GeneratedMail shownMail() {
        return shownMail;
    }

    /** The host of the viewer. */
    ViewerHost host() {
        return host;
    }

    // ------------------------------------------------------------------

    /**
     * The Java side of {@code window.app} of the pages: {@code open} (the
     * attachments) and {@code openExternal} (the link of a page too big to be
     * shown). Runs inside the call of the page, on the UI thread: answers at
     * once and posts the rest.
     */
    private final class Bridge implements PageBridge {

        @Override
        public Object open(Object[] arguments) {
            GeneratedMail mail = shownMail;
            Display uiDisplay = display;
            if (mail == null || disposed || uiDisplay == null || uiDisplay.isDisposed()) {
                return null;
            }
            Object[] copy = arguments.clone();
            uiDisplay.asyncExec(() -> {
                if (!disposed && shownMail == mail && !mail.isReleased()) {
                    AbstractMailViewer.this.open(copy, mail);
                }
            });
            return null;
        }

        @Override
        public Object openExternal(Object[] arguments) {
            GeneratedMail mail = shownMail;
            Display uiDisplay = display;
            if (mail == null || disposed || uiDisplay == null || uiDisplay.isDisposed()) {
                return null;
            }
            uiDisplay.asyncExec(() -> {
                if (!disposed && shownMail == mail) {
                    openPageExternally(mail);
                }
            });
            return null;
        }
    }
}
