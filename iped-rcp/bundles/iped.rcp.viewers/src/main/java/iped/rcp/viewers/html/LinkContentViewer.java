package iped.rcp.viewers.html;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.ProgressListener;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IMultiBookmarks;
import iped.io.IStreamSource;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.part.RcpAttachmentSearcher;
import iped.rcp.viewers.part.RcpMessageSelector;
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
 * The viewer of the chats and of the previews with links in SWT (task T134,
 * inventory VW-05, VW-31, VW-38, TA-05 and TA-06; task T112, inventory VW-15;
 * FR-011/FR-031): the counterpart of the legacy
 * {@code iped.viewers.HtmlLinkViewer} (a JavaFX {@code WebView}) over the web
 * infrastructure of task T128, for the chats of WhatsApp, Threema, Skype,
 * Telegram and Discord, the Skype file transfers, the e-mails of Windows 10
 * Mail, the Shareaza downloads, the HTML reports of UFED and the previews with
 * links of the processing ({@link #TYPES}, compared exactly as
 * {@code HtmlLinkViewer.java:117-128}; the subtypes, such as the chat
 * previews of UFED, through the parent types of the {@code SwtMultiViewer}).
 *
 * <p>
 * The page is the item itself, read in ranges by the local delivery (user
 * decision DS-04 (a)), with no size limit (legacy {@code getMaxHtmlSize}),
 * under the policy of the viewers whose pages run scripts
 * ({@link ContentServer#CSP_WITH_PAGE_SCRIPTS}, research R15.3): the legacy
 * turned JavaScript on, and the attachment links and boxes are inline
 * handlers; nothing loads from the network. The head injection of
 * {@link BrowserShims} gives the page the user agent with {@code " JavaFX"}
 * before its scripts ({@code chat.js} and {@code threema.js} keep the
 * attachment boxes and do not navigate to the exported files, research
 * R15.6), {@code window.app} and {@code window.msgApp} over the bridge of
 * {@link AttachmentBridge}, the highlight of the query terms with the hit
 * navigation of the legacy {@code HtmlViewer} (previous/next without
 * wrapping, the in-viewer search with wrapping and its "N/M", inventory
 * VW-38), the scroll to the element the view of the selection asked for
 * ({@link ViewerScroll}: the entry chosen in the "referenced by" table, the
 * message of "go to chat"), the {@code .ipedtheme} rule and the window
 * shortcuts. Opening an attachment, checking it, "go to chat" and the
 * selection of messages go through the bridge functions, never through a
 * navigation of the page (the veto of task T128 only lets the URL the
 * application set and its fragments pass); the engine keeps its default menu
 * and its DevTools (DV-86).
 *
 * <p>
 * Once a page is loaded the viewer runs the sync of {@link AttachmentBridge}:
 * the attachment boxes take the checked state of the case from the selection
 * cache built in the load Job ({@link RcpAttachmentSearcher#updateSelectionCache},
 * one question for every hash of the page), the selected messages are marked
 * and the scroll target comes into view again; the boxes then follow every
 * change of the checked state made elsewhere ({@link AttachmentBridge#mirror()},
 * registered with the bookmarks of the open case and moved to the bookmarks
 * of the new source on a near-live reload and on a case switch, legacy
 * {@code UICaseDataLoader.java:98}). The messages a page selects are the
 * messages of the active item of the shared selection
 * ({@link RcpMessageSelector}, task T112).
 *
 * <p>
 * Without a web engine the viewer is the degraded viewer of task T128 (user
 * decision DS-03 (a)): the notice, the text of the page and "Open externally".
 */
public final class LinkContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(LinkContentViewer.class);

    /** The media types of the viewer, compared exactly (legacy {@code HtmlLinkViewer.isSupportedType}). */
    public static final Set<String> TYPES = Set.of("application/x-whatsapp-chat", //$NON-NLS-1$
            "application/x-threema-chat", //$NON-NLS-1$
            "application/x-skype-conversation", //$NON-NLS-1$
            "message/x-skype-filetransfer", //$NON-NLS-1$
            "application/x-ufed-html-report", //$NON-NLS-1$
            "application/x-preview-with-links", //$NON-NLS-1$
            "application/x-telegram-chat", //$NON-NLS-1$
            "message/x-win10-mail-msg", //$NON-NLS-1$
            "application/x-discord-chat", //$NON-NLS-1$
            "application/x-shareaza-download"); //$NON-NLS-1$

    private static final long UI_POLL_MS = 100;

    private Display display;
    private ViewerHost host;
    private WebSurface surface;
    private RcpAttachmentSearcher searcher;
    private AttachmentBridge bridge;
    private UiEventSubscriptions subscriptions;
    /** The bookmarks the mirror of the boxes listens to, or {@code null}. UI thread. */
    private IMultiBookmarks mirrored;
    /** Key configuration of the keyboard shim of the pages ({@code null}: none). */
    private volatile String keyConfig;
    /** What the last {@link #prepare} made, for the {@link #show} of the same stamp. */
    private volatile Prepared prepared;
    /** The input shown, or {@code null}. UI thread. */
    private ViewerInput shown;
    /** What was shown for {@link #shown}, or {@code null}. UI thread. */
    private Prepared shownPage;
    private volatile boolean disposed;

    /** What {@link #prepare} made for one input. */
    record Prepared(long stamp, String url, String degradedText, String scrollId, String scrollName) {
    }

    /** The state of the UI that {@link #prepare} needs, read on the UI thread. */
    record UiState(ViewerTheme theme, boolean degraded) {
    }

    @Override
    public String id() {
        return "htmllink"; //$NON-NLS-1$
    }

    @Override
    public boolean supports(String mediaType) {
        return mediaType != null && TYPES.contains(mediaType);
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
            RcpMessageSelector selector = new RcpMessageSelector(this::activeItem,
                    () -> viewerHost.getService(BookmarkService.class));
            bridge = new AttachmentBridge(browser, () -> searcher, selector,
                    () -> viewerHost.getService(BookmarkService.class), this::shell, this::openShownExternally);
            BrowserShims.installBridge(browser, bridge);
            // the hit position function exists before the first page loads
            BrowserShims.hits(surface);
            BrowserKeyForwarder forwarder = BrowserKeyForwarder.of(browser);
            keyConfig = forwarder == null ? null : forwarder.keyConfig();
            browser.addProgressListener(ProgressListener.completedAdapter(event -> pageCompleted()));
            IEventBroker broker = viewerHost.getService(IEventBroker.class);
            if (broker != null) {
                // T195: the case topics through the broker, never @UIEventTopic
                subscriptions = new UiEventSubscriptions(broker)
                        .on(UiEventTopics.CASE_OPENED, Object.class, payload -> mirrorTheOpenCase())
                        .on(UiEventTopics.CASE_RELOADED, Object.class, payload -> mirrorTheOpenCase())
                        .on(UiEventTopics.CASE_CLOSED, Object.class, payload -> stopMirroring());
            }
            mirrorTheOpenCase();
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
        IStreamSource source = input.stream();
        // legacy HtmlLinkViewer.loadFile: the selection cache of the attachments, at every load
        if (searcher != null && source != null) {
            searcher.updateSelectionCache();
        }
        checkCanceled(monitor);
        String scrollId = ViewerScroll.idOf(input.scrollTarget());
        String scrollName = ViewerScroll.nameOf(input.scrollTarget());
        if (ui.degraded()) {
            prepared = new Prepared(input.stamp(), null, HtmlContentViewer.textOf(source), scrollId, scrollName);
            return;
        }
        Page page = Page.of(null).withApp().withMsgApp()
                .withTerms(HtmlContentViewer.legacyTermOrder(input.highlightTerms())).withTheme(ui.theme())
                .withKeys(keyConfig);
        if (scrollId != null) {
            page = page.withScrollToId(scrollId);
        } else if (scrollName != null) {
            page = page.withScrollToName(scrollName);
        }
        Content content = WebPageAssembler.assemble(source, BrowserShims.headInjection(page));
        checkCanceled(monitor);
        ContentServer server = ContentServer.get();
        if (!server.publishDocument(input.stamp(), content, ContentServer.CSP_WITH_PAGE_SCRIPTS)) {
            // the coordinator retired the stamp: a newer input superseded this one
            throw new OperationCanceledException();
        }
        String url;
        try {
            url = server.documentUri(input.stamp()).toString();
        } catch (IOException e) {
            // the local delivery cannot start: the surface degrades when shown (research R15.1)
            LOGGER.warn("The local content delivery could not start", e); //$NON-NLS-1$
            prepared = new Prepared(input.stamp(), null, HtmlContentViewer.textOf(source), scrollId, scrollName);
            return;
        }
        prepared = new Prepared(input.stamp(), url, null, scrollId, scrollName);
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
        shownPage = ready;
        if (bridge != null) {
            bridge.pageShown();
        }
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
        shownPage = null;
        if (bridge != null) {
            bridge.pageShown();
        }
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
        shownPage = null;
        if (subscriptions != null) {
            subscriptions.close();
        }
        stopMirroring();
    }

    /**
     * The page of the shown input finished loading (also after a reload by
     * the menu of the engine): the sync of {@link AttachmentBridge} runs in
     * it, after the selection cache is built again when the checked state
     * changed since the load Job built it. UI thread.
     */
    private void pageCompleted() {
        Prepared page = shownPage;
        Browser browser = surface == null ? null : surface.browser();
        if (disposed || page == null || page.url() == null || browser == null || browser.isDisposed()
                || !samePage(browser.getUrl(), page.url())) {
            return;
        }
        String script = AttachmentBridge.syncScript(page.scrollId(), page.scrollName());
        RcpAttachmentSearcher items = searcher;
        if (items == null || items.isSelectionCacheCurrent()) {
            browser.execute(script);
            return;
        }
        Job job = Job.create("Read the checked attachments of a chat", monitor -> { //$NON-NLS-1$
            items.updateSelectionCache();
            try {
                display.asyncExec(() -> {
                    if (!disposed && shownPage == page && !browser.isDisposed()) {
                        browser.execute(script);
                    }
                });
            } catch (SWTException e) {
                // the display is gone
            }
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    /** Whether {@code url} is the page {@code expected}, fragments aside. */
    static boolean samePage(String url, String expected) {
        return url != null && expected != null && withoutFragment(url).equals(withoutFragment(expected));
    }

    private static String withoutFragment(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    // ------------------------------------------------------------------
    // the checked state of the case (legacy UICaseDataLoader.java:98)

    /**
     * Registers the mirror of the boxes with the bookmarks of the open case
     * (at creation, when a case opens and after a near-live reload, which
     * swaps the source and its bookmarks). The bookmarks of a source that was
     * replaced are left alone: a check still running on them must not meet a
     * change of their listeners. UI thread.
     */
    private void mirrorTheOpenCase() {
        if (bridge == null || disposed) {
            return;
        }
        ICaseSessionManager sessions = host.getService(ICaseSessionManager.class);
        CaseSession session = sessions == null ? null : sessions.getSession();
        IMultiBookmarks marks;
        try {
            marks = session == null ? null : session.getSource().getMultiBookmarks();
        } catch (RuntimeException e) {
            LOGGER.debug("Bookmarks of the open case unavailable: {}", e.toString()); //$NON-NLS-1$
            marks = null;
        }
        if (marks == mirrored) {
            return;
        }
        mirrored = marks;
        if (searcher != null) {
            searcher.invalidateSelectionCache();
        }
        if (marks != null) {
            marks.addSelectionListener(bridge.mirror());
        }
    }

    /** No case is open, or the viewer goes: the mirror leaves the bookmarks it listened to. UI thread. */
    private void stopMirroring() {
        IMultiBookmarks marks = mirrored;
        mirrored = null;
        if (marks != null && bridge != null) {
            try {
                marks.removeSelectionListener(bridge.mirror());
            } catch (RuntimeException e) {
                LOGGER.debug("Mirror of the attachment boxes not removed: {}", e.toString()); //$NON-NLS-1$
            }
        }
    }

    /** The active item of the shared selection (legacy {@code App.getLastSelectedDoc}), or {@code null}. Any thread. */
    private ItemId activeItem() {
        MApplication application = host == null ? null : host.getService(MApplication.class);
        Object selection = application == null ? null : application.getContext().get(UiEventTopics.SELECTION_KEY);
        return selection instanceof SelectionContext context ? context.activeItem() : null;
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

    /** {@code app.openExternal()} of a page: the page shown, opened outside. UI thread. */
    private void openShownExternally() {
        ViewerInput input = shown;
        if (!disposed && input != null) {
            openExternally(input);
        }
    }

    /**
     * Opens the shown page outside (the button of the degraded viewer, legacy
     * {@code FileHandler.openExternal}: a copy of the page with the double-click
     * policy decided on its true extension). UI thread.
     */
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

    /** The bridge of the pages, or {@code null} without a web engine. */
    public AttachmentBridge bridge() {
        return bridge;
    }

    /** The attachment searcher of the open case, or {@code null}. */
    public RcpAttachmentSearcher searcher() {
        return searcher;
    }

    /** The bookmarks the mirror of the boxes listens to, or {@code null}. */
    public IMultiBookmarks mirroredBookmarks() {
        return mirrored;
    }
}
