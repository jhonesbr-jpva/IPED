package iped.rcp.viewers.html;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemReader;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.part.RcpAttachmentSearcher;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.BrowserKeyForwarder;
import iped.rcp.viewers.web.BrowserShims;
import iped.rcp.viewers.web.BrowserShims.Page;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.viewers.web.ContentServer.Content;
import iped.rcp.viewers.web.ViewerTheme;
import iped.rcp.viewers.web.WebPageAssembler;
import iped.rcp.viewers.web.WebSnapshot;
import iped.rcp.viewers.web.WebSurface;
import iped.rcp.views.common.ExternalOpenUi;

/**
 * The audio viewer of the preview in SWT (task T134, inventory VW-04 and
 * VW-38; FR-011/FR-031): the counterpart of the legacy
 * {@code iped.viewers.AudioViewer} ({@code AudioViewer.java:33-260}), for
 * every {@code audio/*} type. It shows the card of the transcription of the
 * item ({@link AudioCard}: the transcription, its confidence, the duration and
 * the type) with the play button, which opens the item in the program of the
 * system through {@code app.open('hash:<hash>')}
 * ({@link ExternalOpenUi#openLinkedItem}, the legacy
 * {@code HtmlLinkViewer.AttachmentHandler.open} of the viewer inside the
 * legacy one): there is no player in the viewer, as in the legacy. The card
 * follows the theme (rule (5) of the subsection "UI somente SWT/JFace").
 *
 * <p>
 * The query terms are highlighted in the card and previous/next go through
 * them (the legacy delegated {@code scrollToNextHit} to its inner viewer,
 * {@code AudioViewer.java:257-258}); there is no in-viewer search, as in the
 * legacy ({@code AbstractViewer.isSearchSupported} is {@code false}). The page
 * is generated, so it goes to the browser through the local delivery under
 * the policy of the viewers whose pages run scripts
 * ({@link ContentServer#CSP_WITH_PAGE_SCRIPTS}: the play button is an inline
 * handler; the icon is a {@code data:} image). Content that is not an item
 * shows the empty page, as the legacy did. Without a web engine, the degraded
 * viewer of task T128 shows the text of the card and opens the item outside.
 */
public final class AudioContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(AudioContentViewer.class);

    private static final long UI_POLL_MS = 100;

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
    private volatile boolean disposed;

    /** What {@link #prepare} made for one input; no URL nor text: the empty page. */
    record Prepared(long stamp, String url, String degradedText) {
    }

    /** The state of the UI that {@link #prepare} needs, read on the UI thread. */
    record UiState(ViewerTheme theme, boolean degraded) {
    }

    @Override
    public String id() {
        return "audio"; //$NON-NLS-1$
    }

    /** Every audio type (legacy {@code contentType.startsWith("audio/")}). */
    @Override
    public boolean supports(String mediaType) {
        return mediaType != null && mediaType.startsWith("audio/"); //$NON-NLS-1$
    }

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        display = viewerHost.getDisplay();
        host = viewerHost;
        ICaseSessionManager sessions = viewerHost.getService(ICaseSessionManager.class);
        searcher = sessions == null ? null : new RcpAttachmentSearcher(sessions);
        surface = BrowserFactory.create(parent);
        Browser browser = surface.browser();
        if (browser != null) {
            // window.app of the card: the play button (no msgApp, no check box)
            BrowserShims.installBridge(browser, new AttachmentBridge(browser, () -> searcher, null,
                    () -> viewerHost.getService(BookmarkService.class), this::shell, null));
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
        if (!(input.stream() instanceof IItemReader item)) {
            // legacy: only an item has a card; anything else shows the empty page
            prepared = new Prepared(input.stamp(), null, null);
            return;
        }
        String card = AudioCard.html(item, ui.theme(), AudioCard.playIconBase64());
        checkCanceled(monitor);
        if (ui.degraded()) {
            prepared = new Prepared(input.stamp(), null, textOf(card));
            return;
        }
        Content content = WebPageAssembler.assemble(card.getBytes(StandardCharsets.UTF_8),
                BrowserShims.headInjection(Page.of(null).withApp()
                        .withTerms(HtmlContentViewer.legacyTermOrder(input.highlightTerms())).withTheme(ui.theme())
                        .withKeys(keyConfig)));
        ContentServer server = ContentServer.get();
        if (!server.publishDocument(input.stamp(), content, ContentServer.CSP_WITH_PAGE_SCRIPTS)) {
            // the coordinator retired the stamp: a newer input superseded this one
            throw new OperationCanceledException();
        }
        try {
            prepared = new Prepared(input.stamp(), server.documentUri(input.stamp()).toString(), null);
        } catch (IOException e) {
            // the local delivery cannot start: the surface degrades when shown (research R15.1)
            LOGGER.warn("The local content delivery could not start", e); //$NON-NLS-1$
            prepared = new Prepared(input.stamp(), null, textOf(card));
        }
    }

    @Override
    public void show(ViewerInput input) {
        Prepared ready = prepared;
        prepared = null;
        if (ready == null || ready.stamp() != input.stamp() || (ready.url() == null && ready.degradedText() == null)) {
            showNothing();
            return;
        }
        shown = input;
        if (ready.url() == null && !surface.isDegraded()) {
            surface.degrade(new IOException("The local content delivery could not start")); //$NON-NLS-1$
        }
        surface.setOpenExternally(() -> openExternally(input));
        if (surface.isDegraded()) {
            surface.showDegradedText(ready.degradedText());
            return;
        }
        surface.setUrl(ready.url());
    }

    @Override
    public void clear() {
        prepared = null;
        shown = null;
        showNothing();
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
    }

    // ------------------------------------------------------------------
    // chrome

    /** Previous/next through the highlighted terms of the card (legacy {@code AudioViewer.scrollToNextHit}). */
    @Override
    public HitNavigator hits() {
        if (surface == null || surface.isDegraded() || surface.browser() == null) {
            return null;
        }
        return BrowserShims.hits(surface);
    }

    /** No in-viewer search, as the legacy audio viewer ({@code AbstractViewer.isSearchSupported}). */
    @Override
    public boolean supportsSearchInViewer() {
        return false;
    }

    /** The card as it is on the screen ({@link WebSnapshot}); {@code null} without a card. */
    @Override
    public ImageData snapshot() {
        if (shown == null || surface == null || surface.isDegraded() || surface.browser() == null) {
            return null;
        }
        return WebSnapshot.of(surface.browser());
    }

    // ------------------------------------------------------------------
    // helpers

    /** The text of the card for the degraded viewer. */
    private static String textOf(String card) {
        return HtmlContentViewer.textOf(card.getBytes(StandardCharsets.UTF_8));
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

    /** The shell of the viewer, or {@code null} once disposed. UI thread. */
    private Shell shell() {
        return surface == null || surface.control().isDisposed() ? null : surface.control().getShell();
    }

    /** Opens the item of the card outside (the button of the degraded viewer). UI thread. */
    private void openExternally(ViewerInput input) {
        Shell parent = shell();
        if (input == null || input.stream() == null || parent == null) {
            return;
        }
        ExternalOpenUi.openContent(parent, input.name(), input.stream());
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

    /** The host of the viewer. */
    ViewerHost host() {
        return host;
    }
}
