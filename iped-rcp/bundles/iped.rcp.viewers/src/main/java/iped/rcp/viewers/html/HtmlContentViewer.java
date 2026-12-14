package iped.rcp.viewers.html;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.apache.tika.exception.TikaException;
import org.apache.tika.exception.WriteLimitReachedException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.html.HtmlParser;
import org.apache.tika.sax.BodyContentHandler;
import org.apache.tika.sax.WriteOutContentHandler;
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
import org.xml.sax.SAXException;

import iped.io.IStreamSource;
import iped.io.SeekableInputStream;
import iped.rcp.core.i18n.Messages;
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

/**
 * The plain HTML viewer of the preview in SWT (task T133, inventory VW-05,
 * VW-28 and VW-29; FR-011/FR-031): the counterpart of the legacy
 * {@code iped.viewers.HtmlViewer} (a JavaFX {@code WebView}) over the web
 * infrastructure of task T128, for {@code text/html},
 * {@code application/xhtml+xml}, {@code text/asp} and {@code text/aspdotnet}
 * ({@code HtmlViewer.java:90-97}). The help page of the case (task T127) is
 * shown by it too.
 *
 * <p>
 * The document goes to the {@code Browser} through the local delivery
 * ({@link ContentServer}, user decision DS-04 (a)) under the policy of the
 * viewers without page scripts ({@link ContentServer#cspWithoutPageScripts}):
 * the scripts of the page never run, as the legacy viewer turned JavaScript
 * off ({@code HtmlViewer.java:148}), and the page loads nothing from the
 * network (inventory VW-29). The only scripts that run are the ones of the
 * application, by the nonce of the policy, injected at the start of the head
 * ({@link BrowserShims}): the highlight of the query terms and the hit
 * navigation (a port of {@code HtmlViewer.java:282-614}: the text inside
 * {@code script} and {@code style} is skipped, the {@code details} holding a
 * hit open, the first hit scrolls into view; previous/next without wrapping,
 * the in-viewer search of one term with wrapping and its "N/M"), the theme
 * class {@code .ipedtheme} of the elements IPED generates (the rest of the
 * evidence HTML is shown as it is, FR-018) and the window shortcuts
 * ({@link BrowserKeyForwarder}). The engine keeps its default context menu and
 * its DevTools (user decision DS-05 (b)), and the navigation veto of
 * {@link WebSurface} keeps the page of the shown item.
 *
 * <p>
 * A document of more than {@value #MAX_SIZE} bytes ({@code HtmlViewer.MAX_SIZE})
 * is not shown: a page of the application says it is too big (legacy key
 * {@value #TOO_BIG_KEY}) and links to opening it outside
 * ({@value #OPEN_KEY}), through {@link ExternalOpenUi#openContent} (inventory
 * VW-28). Without a web engine the viewer is the degraded viewer of task T128
 * (user decision DS-03 (a)): the notice, the text of the document and "Open
 * externally".
 *
 * <p>
 * Threads, as the SPI asks: {@link #prepare} in the load Job reads the size
 * and the first bytes of the document, assembles the page and publishes it
 * under the stamp of the input; {@link #show} navigates on the UI thread.
 */
public final class HtmlContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(HtmlContentViewer.class);

    /** Largest document shown (bytes; legacy {@code HtmlViewer.MAX_SIZE}, {@code HtmlViewer.java:45}). */
    public static final long MAX_SIZE = 10_000_000;

    /** The media types of the viewer, compared exactly (legacy {@code HtmlViewer.isSupportedType}). */
    public static final Set<String> TYPES = Set.of("text/html", "application/xhtml+xml", "text/asp", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "text/aspdotnet"); //$NON-NLS-1$

    /** Catalog of the legacy texts of the viewer. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$
    /** Legacy key of the text of the page of a document too big to be shown. */
    static final String TOO_BIG_KEY = "HtmlViewer.TooBigToOpen"; //$NON-NLS-1$
    /** Legacy key of the link of that page. */
    static final String OPEN_KEY = "HtmlViewer.OpenExternally"; //$NON-NLS-1$

    /** Element id of the link of the page of a document too big to be shown. */
    public static final String OPEN_LINK_ID = "ipedOpenExternally"; //$NON-NLS-1$

    /** Characters of text the degraded viewer shows at most. */
    static final int DEGRADED_TEXT_LIMIT = 1_000_000;

    private static final long UI_POLL_MS = 100;

    private Display display;
    private ViewerHost host;
    private WebSurface surface;
    /** Key configuration of the keyboard shim of the pages ({@code null}: none). */
    private volatile String keyConfig;
    /** What the last {@link #prepare} made, for the {@link #show} of the same stamp. */
    private volatile Prepared prepared;
    /** The input shown, or {@code null}. UI thread. */
    private ViewerInput shown;
    private volatile boolean disposed;

    /** What {@link #prepare} made for one input. */
    record Prepared(long stamp, String url, String degradedText, boolean tooBig) {
    }

    /** The state of the UI that {@link #prepare} needs, read on the UI thread. */
    record UiState(ViewerTheme theme, boolean degraded) {
    }

    @Override
    public String id() {
        return "html"; //$NON-NLS-1$
    }

    @Override
    public boolean supports(String mediaType) {
        return mediaType != null && TYPES.contains(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        display = viewerHost.getDisplay();
        host = viewerHost;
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
        IStreamSource source = input.stream();
        long size = sizeOf(source);
        boolean tooBig = size > MAX_SIZE;
        checkCanceled(monitor);
        if (ui.degraded()) {
            prepared = new Prepared(input.stamp(), null, degradedText(source, tooBig, monitor), tooBig);
            return;
        }
        String nonce = ContentServer.newNonce();
        Page page = Page.of(nonce).withTheme(ui.theme()).withKeys(keyConfig);
        Content content;
        if (tooBig) {
            content = WebPageAssembler.assemble(tooBigPage(nonce).getBytes(StandardCharsets.UTF_8),
                    BrowserShims.headInjection(page.withApp()));
        } else {
            content = WebPageAssembler.assemble(source,
                    BrowserShims.headInjection(page.withTerms(legacyTermOrder(input.highlightTerms()))));
        }
        checkCanceled(monitor);
        ContentServer server = ContentServer.get();
        if (!server.publishDocument(input.stamp(), content, ContentServer.cspWithoutPageScripts(nonce))) {
            // the coordinator retired the stamp: a newer input superseded this one
            throw new OperationCanceledException();
        }
        String url;
        try {
            url = server.documentUri(input.stamp()).toString();
        } catch (IOException e) {
            // the local delivery cannot start: the surface degrades when shown (research R15.1)
            LOGGER.warn("The local content delivery could not start", e); //$NON-NLS-1$
            prepared = new Prepared(input.stamp(), null, degradedText(source, tooBig, monitor), tooBig);
            return;
        }
        prepared = new Prepared(input.stamp(), url, null, tooBig);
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
        if (ready.url() == null && !surface.isDegraded()) {
            surface.degrade(new IOException("The local content delivery could not start")); //$NON-NLS-1$
        }
        if (surface.isDegraded()) {
            surface.showDegradedText(ready.degradedText());
            surface.setOpenExternally(() -> openExternally(input));
            return;
        }
        surface.setOpenExternally(() -> openExternally(input));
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

    @Override
    public HitNavigator hits() {
        if (surface == null || surface.isDegraded() || surface.browser() == null) {
            return null;
        }
        return BrowserShims.hits(surface);
    }

    /** The in-viewer search of the legacy HTML viewer ({@code HtmlViewer.isSearchSupported}). */
    @Override
    public boolean supportsSearchInViewer() {
        return surface != null && !surface.isDegraded() && surface.browser() != null;
    }

    /**
     * The page as it is on the screen ({@code copyScreen()} of the legacy
     * viewer painted its panel): a capture of the browser that renders the
     * composited content of the engine ({@link WebSnapshot}); {@code null}
     * without a page or where the engine cannot be captured.
     */
    @Override
    public ImageData snapshot() {
        if (shown == null || surface == null || surface.isDegraded() || surface.browser() == null) {
            return null;
        }
        return WebSnapshot.of(surface.browser());
    }

    // ------------------------------------------------------------------
    // helpers

    /**
     * The terms in the order the legacy viewer walked them: the iteration
     * order of the {@code HashSet} the legacy {@code FileProcessor} filled
     * with the highlight terms ({@code FileProcessor.java:189-190}). The first
     * term of that order wins when two terms start at the same position of a
     * text, as in the legacy {@code highlightNode}.
     */
    public static List<String> legacyTermOrder(Set<String> terms) {
        Set<String> legacy = new HashSet<>();
        if (terms != null) {
            legacy.addAll(terms);
        }
        return new ArrayList<>(legacy);
    }

    /**
     * The page shown for a document too big to be shown (legacy
     * {@code LARGE_FILE_MSG}, {@code HtmlViewer.java:50-54}): the legacy text,
     * then the link that opens the document outside. The body has the theme
     * class, as the other pages IPED generates. The link calls
     * {@code app.openExternal()} from its click, through the nonce script of
     * the page, since the policy of the viewer keeps inline handlers off. The
     * MSG viewer of task T135 shows it too (the legacy {@code MsgViewer}
     * extends {@code HtmlViewer} and has its limit).
     */
    public static String tooBigPage(String nonce) {
        return "<html><head><meta charset=\"utf-8\"></head><body class=\"ipedtheme\">" //$NON-NLS-1$
                + escape(Messages.getString(VIEWER_BUNDLE, TOO_BIG_KEY)) + "<br><br><a id=\"" + OPEN_LINK_ID //$NON-NLS-1$
                + "\" href=\"#\">" + escape(Messages.getString(VIEWER_BUNDLE, OPEN_KEY)) + "</a>" //$NON-NLS-1$ //$NON-NLS-2$
                + "<script nonce=\"" + nonce + "\">(function () {" //$NON-NLS-1$ //$NON-NLS-2$
                + "var link = document.getElementById('" + OPEN_LINK_ID + "');" //$NON-NLS-1$ //$NON-NLS-2$
                + "link.addEventListener('click', function (event) { event.preventDefault();" //$NON-NLS-1$
                + " if (window.app && window.app.openExternal) { window.app.openExternal(); } });" //$NON-NLS-1$
                + "})();</script></body></html>"; //$NON-NLS-1$
    }

    /** The text of the degraded viewer: the legacy "too big" text, or the text of the document. */
    private static String degradedText(IStreamSource source, boolean tooBig, IProgressMonitor monitor) {
        if (tooBig) {
            return Messages.getString(VIEWER_BUNDLE, TOO_BIG_KEY);
        }
        checkCanceled(monitor);
        return textOf(source);
    }

    /**
     * The text of an HTML document, at most {@value #DEGRADED_TEXT_LIMIT}
     * characters (the HTML parser of Tika), or an empty text when it cannot be
     * read. The degraded viewers of the e-mail and MSG pages of task T135 show
     * it too.
     */
    public static String textOf(IStreamSource source) {
        WriteOutContentHandler out = new WriteOutContentHandler(DEGRADED_TEXT_LIMIT);
        try (InputStream in = source.getSeekableInputStream()) {
            parseText(in, out);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read the text of an HTML document: {}", e.toString()); //$NON-NLS-1$
        }
        return out.toString().strip();
    }

    /**
     * The text of an HTML page held in memory, as {@link #textOf(IStreamSource)}
     * gives it (the audio card of task T134 without a web engine).
     */
    public static String textOf(byte[] html) {
        WriteOutContentHandler out = new WriteOutContentHandler(DEGRADED_TEXT_LIMIT);
        try (InputStream in = new ByteArrayInputStream(html)) {
            parseText(in, out);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read the text of an HTML document: {}", e.toString()); //$NON-NLS-1$
        }
        return out.toString().strip();
    }

    /** Parses the text of an HTML document into {@code out}, up to its write limit. */
    private static void parseText(InputStream in, WriteOutContentHandler out) throws IOException {
        try {
            new HtmlParser().parse(in, new BodyContentHandler(out), new Metadata(), new ParseContext());
        } catch (SAXException e) {
            if (!WriteLimitReachedException.isWriteLimitReached(e)) {
                LOGGER.debug("Could not read the text of an HTML document: {}", e.toString()); //$NON-NLS-1$
            }
        } catch (TikaException e) {
            LOGGER.debug("Could not read the text of an HTML document: {}", e.toString()); //$NON-NLS-1$
        }
    }

    private static long sizeOf(IStreamSource source) throws IOException {
        try (SeekableInputStream in = source.getSeekableInputStream()) {
            return in.size();
        }
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    }

    private static void checkCanceled(IProgressMonitor monitor) {
        if (monitor != null && monitor.isCanceled()) {
            throw new OperationCanceledException();
        }
    }

    /**
     * The theme and the state of the surface, read on the UI thread without
     * blocking it: the load Job waits for an {@code asyncExec}, giving up when
     * its monitor is canceled (a {@code syncExec} from a Job can deadlock with
     * a UI thread that waits for the jobs, as at shutdown).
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

    /** Opens the shown content outside (the link of the "too big" page, the button of the degraded viewer). UI thread. */
    private void openExternally(ViewerInput input) {
        if (input == null || input.stream() == null || surface == null || surface.control().isDisposed()) {
            return;
        }
        Shell shell = surface.control().getShell();
        ExternalOpenUi.openContent(shell, input.name(), input.stream());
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

    // ------------------------------------------------------------------

    /**
     * The Java side of {@code window.app} of the "too big" page: its link
     * calls {@code app.openExternal()} (legacy {@code FileHandler.openExternal}).
     * Runs inside the call of the page: posts the opening.
     */
    private final class Bridge implements PageBridge {
        @Override
        public Object openExternal(Object[] arguments) {
            Display uiDisplay = display;
            if (uiDisplay != null && !uiDisplay.isDisposed()) {
                uiDisplay.asyncExec(() -> {
                    ViewerInput input = shown;
                    if (!disposed && input != null) {
                        openExternally(input);
                    }
                });
            }
            return null;
        }
    }
}
