package iped.rcp.viewers.pdf;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.BrowserFunction;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.eclipse.swt.custom.StackLayout;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.MessageBox;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.io.IStreamSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.viewers.web.ContentServer.Content;
import iped.rcp.viewers.web.ViewerTheme;
import iped.rcp.viewers.web.WebSnapshot;
import iped.rcp.viewers.web.WebSurface;

/**
 * The PDF viewer of the preview in SWT (task T136, inventory VW-07; FR-011/
 * FR-031; user decisions DS-01 (a) and INT-8 (a) of 2026-12-08; divergence
 * DV-82): pdf.js 6.5.438 (legacy build) in the {@code Browser} of the web
 * infrastructure of task T128, the counterpart of the legacy
 * {@code iped.viewers.IcePDFViewer} (IcePDF in Swing), for
 * {@value #TYPE} (compared exactly, {@code IcePDFViewer.java:50-52}).
 *
 * <p>
 * The local delivery ({@link ContentServer}, user decision DS-04 (a)) serves,
 * under the stamp of the input, the item ({@code item/<stamp>}, read by byte
 * ranges: pdf.js asks only the ranges it needs, {@code disableAutoFetch} and
 * {@code disableStream}) and the page of pdf.js ({@link PdfJsPage}, under
 * {@code ContentServer.CSP_PDFJS}: only the scripts of the dist and of the
 * application, WebAssembly but no {@code eval}, nothing from the network). The
 * page script of the application ({@code ipedpdf.js}) sets pdf.js up like the
 * legacy viewer: the toolbar of pdf.js (save, print, sidebar with outline and
 * thumbnails, pages, zoom, fit, rotation, presentation mode), without the
 * annotation editor, scripting ({@code enableScripting:false}) or "Open file";
 * the terms of the query highlighted as whole words in any case, every match,
 * the first one in view ({@code IcePDFViewer.java:269-307}), with
 * previous/next by match instead of by page and without wrapping; the frame of
 * the viewer in the theme of IPED (the pages as they are, FR-018); the locale
 * of IPED. The toolbar of pdf.js is content, not chrome (INT-8 (a)); the
 * "show/hide toolbar" of the part hides it, as it hid the IcePDF one
 * ({@code IcePDFViewer.java:327-336}). The engine keeps its default menu and
 * DevTools (DS-05 (b)).
 *
 * <p>
 * Through {@code BrowserFunction}s the page asks the application to save a
 * copy ({@value #SAVE_FUNCTION}: the save button of pdf.js and Ctrl+S, a
 * {@link FileDialog} of SWT and a copy of the bytes of the item, as the save
 * of the IcePDF toolbar; the engine never downloads), to open a link of the
 * document ({@value #LINK_FUNCTION}: {@code http}, {@code https} and
 * {@code mailto} in the browser of the system, as the legacy annotation
 * callback did, {@code MyAnnotationCallback.java:80-82,112-114} of
 * icepdf-viewer 7.0.0; the destinations inside the document stay in pdf.js),
 * and tells it that the document cannot be opened ({@value #ERROR_FUNCTION}:
 * the legacy message {@code PDFViewer.OpenError} above an empty viewer, as the
 * legacy label), that it loaded ({@value #LOADED_FUNCTION}) and the image of
 * the current page ({@value #IMAGE_FUNCTION}, "copy viewer image": the page at
 * scale 2 with its rotation, by {@code canvas.toDataURL}, as the legacy
 * {@code copyScreen}). When pdf.js does not run in the engine (the page
 * reports it, {@value #FAILED_FUNCTION}: an engine older than
 * {@link PdfJsPage#MIN_CHROME}, or pdf.js that did not start) and when the
 * system has no web engine, the viewer shows the first page rendered by PDFBox
 * ({@link PdfRasterContentViewer}) with a localized notice.
 *
 * <p>
 * Threads, as the SPI asks: {@link #prepare} in the load Job publishes the
 * item and the page under the stamp of the input; {@link #show} navigates on
 * the UI thread. Production code never calls {@code Browser.evaluate} (an
 * evaluation pending while a page asks for a window never returns, research
 * R15.11): the page reports through the functions, and the application
 * drives it by {@code execute}.
 */
public final class PdfJsContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(PdfJsContentViewer.class);

    /** The media type of the viewer (legacy {@code IcePDFViewer.isSupportedType}). */
    public static final String TYPE = "application/pdf"; //$NON-NLS-1$

    /** Catalog of the legacy texts of the viewers. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$
    /** Legacy key of the message of a PDF that cannot be opened. */
    static final String OPEN_ERROR_KEY = "PDFViewer.OpenError"; //$NON-NLS-1$
    /** Legacy key of "Open externally". */
    static final String OPEN_EXTERNALLY_KEY = "HtmlViewer.OpenExternally"; //$NON-NLS-1$
    /** Message of a copy that could not be saved. */
    static final String SAVE_FAILED_KEY = "RcpPdf.SaveFailed"; //$NON-NLS-1$
    /** Title of that message. */
    static final String SAVE_FAILED_TITLE_KEY = "RcpPdf.SaveFailed.Title"; //$NON-NLS-1$

    /** The save button of pdf.js: a copy saved by the application. */
    public static final String SAVE_FUNCTION = "__ipedSavePdf"; //$NON-NLS-1$
    /** A link of the document to another page. */
    public static final String LINK_FUNCTION = "__ipedPdfLink"; //$NON-NLS-1$
    /** pdf.js does not run in this engine. */
    public static final String FAILED_FUNCTION = "__ipedPdfFailed"; //$NON-NLS-1$
    /** The document cannot be opened. */
    public static final String ERROR_FUNCTION = "__ipedPdfError"; //$NON-NLS-1$
    /** The document loaded. */
    public static final String LOADED_FUNCTION = "__ipedPdfLoaded"; //$NON-NLS-1$
    /** A part of the image of the current page. */
    public static final String IMAGE_FUNCTION = "__ipedPdfImage"; //$NON-NLS-1$

    /** SWTBot widget id key. */
    static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    /** SWTBot id of the message of a PDF that cannot be opened. */
    public static final String ERROR_ID = "iped.rcp.viewers.pdf.error"; //$NON-NLS-1$

    /**
     * Test hook (also to see the degraded mode in a release with the engine):
     * the page reports the engine as older than any version pdf.js supports.
     */
    public static final String FORCE_PDFJS_FAILURE_PROP = "iped.rcp.pdfjs.forceFailure"; //$NON-NLS-1$

    /** Schemes of the links the browser of the system opens. */
    static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    /** How long "copy viewer image" waits for the page (legacy fallback viewer: 10 s). */
    static final long SNAPSHOT_TIMEOUT_MS = 10_000;

    private static final long UI_POLL_MS = 100;

    /** Why pdf.js does not run in the engine of this process, once a page reported it. */
    private static final AtomicReference<String> ENGINE_FAILURE = new AtomicReference<>();

    private static volatile Predicate<String> linkLauncher = Program::launch;
    private static volatile BiFunction<Shell, String, String> saveTarget = PdfJsContentViewer::askSaveTarget;
    private static volatile Function<Locale, String> localeOverride;

    private final PdfRasterContentViewer raster = new PdfRasterContentViewer();
    private Display display;
    private Composite root;
    private StackLayout stack;
    private Composite webPage;
    private Label errorLabel;
    private WebSurface surface;
    private Control rasterControl;
    /** What the last {@link #prepare} made, for the {@link #show} of the same stamp. */
    private volatile Prepared prepared;
    /** The input shown, or {@code null}. UI thread. */
    private ViewerInput shown;
    /** Whether the raster of the first page is shown. UI thread. */
    private boolean rasterShown;
    /** Pages of the shown document once pdf.js loaded it, else -1. UI thread. */
    private int loadedPages = -1;
    /** Why pdf.js could not open the shown document, or {@code null}. UI thread. */
    private String openFailure;
    /** Whether the toolbar of pdf.js is shown (the "show/hide toolbar" of the part). UI thread. */
    private boolean toolbarVisible = true;
    private volatile boolean disposed;
    private Job rasterJob;
    private PageImage pageImage;
    private long pageImageRequests;
    private boolean snapshotting;

    /** What {@link #prepare} made for one input: the URL of the page, or the raster. */
    record Prepared(long stamp, String url, boolean raster, boolean deliveryDown) {
    }

    /** The state of the UI that {@link #prepare} needs, read on the UI thread. */
    record UiState(boolean dark, boolean degraded, boolean toolbar) {
    }

    /** The image of the current page the page sends in parts. UI thread. */
    private static final class PageImage {
        final long request;
        final String stamp;
        StringBuilder data = new StringBuilder();
        int received;
        int count = -1;
        boolean done;

        PageImage(long request, String stamp) {
            this.request = request;
            this.stamp = stamp;
        }
    }

    @Override
    public String id() {
        return "pdf"; //$NON-NLS-1$
    }

    @Override
    public boolean supports(String mediaType) {
        return TYPE.equals(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        display = viewerHost.getDisplay();
        root = new Composite(parent, SWT.NONE);
        stack = new StackLayout();
        root.setLayout(stack);

        webPage = new Composite(root, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        webPage.setLayout(layout);
        errorLabel = new Label(webPage, SWT.CENTER | SWT.WRAP);
        errorLabel.setText(PdfRasterContentViewer.openError());
        errorLabel.setData(SWTBOT_KEY, ERROR_ID);
        GridData errorData = new GridData(SWT.FILL, SWT.TOP, true, false);
        errorData.heightHint = 50; // legacy label height (IcePDFViewer.java:82)
        errorData.exclude = true;
        errorLabel.setLayoutData(errorData);
        errorLabel.setVisible(false);

        surface = BrowserFactory.create(webPage);
        surface.control().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        surface.setOpenExternally(null);
        Browser browser = surface.browser();
        if (browser != null) {
            installFunctions(browser);
        }

        rasterControl = raster.createControl(root, viewerHost);
        stack.topControl = surface.isDegraded() ? rasterControl : webPage;
        rasterShown = surface.isDegraded();
        return root;
    }

    // ------------------------------------------------------------------
    // loading

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        prepared = null;
        UiState ui = uiState(monitor);
        if (ui.degraded() || ENGINE_FAILURE.get() != null || input.stream() == null) {
            raster.prepare(input, monitor);
            prepared = new Prepared(input.stamp(), null, true, false);
            return;
        }
        ContentServer server = ContentServer.get();
        String base;
        String file;
        String script;
        String style;
        try {
            base = server.pdfjsUri("").toString(); //$NON-NLS-1$
            file = server.itemUri(input.stamp()).toString();
            script = server.resourceUri(PdfJsPage.SCRIPT).toString();
            style = server.resourceUri(PdfJsPage.STYLE).toString();
        } catch (IOException e) {
            // the local delivery cannot start: the surface degrades when shown (research R15.1)
            LOGGER.warn("The local content delivery could not start", e); //$NON-NLS-1$
            raster.prepare(input, monitor);
            prepared = new Prepared(input.stamp(), null, true, true);
            return;
        }
        int minChrome = Boolean.getBoolean(FORCE_PDFJS_FAILURE_PROP) ? Integer.MAX_VALUE : PdfJsPage.MIN_CHROME;
        PdfJsPage.Config config = new PdfJsPage.Config(base, file, input.stamp(), locale(), ui.dark(),
                PdfJsPage.terms(input.highlightTerms()), ui.toolbar(), minChrome);
        byte[] page = PdfJsPage.assemble(PdfJsPage.viewerHtml(), config, script, style);
        checkCanceled(monitor);
        if (!server.publishItem(input.stamp(), Content.ofSource(input.stream(), TYPE))
                || !server.publishDocument(input.stamp(), Content.ofBytes(page, "text/html; charset=UTF-8"), //$NON-NLS-1$
                        ContentServer.CSP_PDFJS)) {
            // the coordinator retired the stamp: a newer input superseded this one
            throw new OperationCanceledException();
        }
        prepared = new Prepared(input.stamp(), server.documentUri(input.stamp()).toString(), false, false);
    }

    @Override
    public void show(ViewerInput input) {
        Prepared ready = prepared;
        prepared = null;
        cancelRasterJob();
        if (ready == null || ready.stamp() != input.stamp()) {
            clear();
            return;
        }
        shown = input;
        loadedPages = -1;
        openFailure = null;
        pageImage = null;
        hideError();
        if (ready.raster()) {
            if (ready.deliveryDown() && !surface.isDegraded()) {
                surface.degrade(new IOException("The local content delivery could not start")); //$NON-NLS-1$
            }
            showRaster();
            raster.show(input);
            return;
        }
        rasterShown = false;
        stack.topControl = webPage;
        root.layout(true, true);
        surface.setUrl(ready.url());
    }

    @Override
    public void clear() {
        prepared = null;
        shown = null;
        loadedPages = -1;
        openFailure = null;
        pageImage = null;
        cancelRasterJob();
        raster.clear();
        if (root == null || root.isDisposed()) {
            return;
        }
        hideError();
        if (!surface.isDegraded() && surface.browser() != null) {
            surface.setText(ViewerTheme.of(surface.control()).emptyPage());
            if (ENGINE_FAILURE.get() == null) {
                rasterShown = false;
                stack.topControl = webPage;
                root.layout(true, true);
            }
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        prepared = null;
        shown = null;
        cancelRasterJob();
        raster.dispose();
    }

    // ------------------------------------------------------------------
    // chrome

    /**
     * Previous/next match of the terms (legacy {@code getHitsSupported() == 0}:
     * enabled when the input has terms), by match and without wrapping; none
     * in the raster of the first page.
     */
    @Override
    public HitNavigator hits() {
        if (rasterShown || surface == null || surface.browser() == null) {
            return null;
        }
        return new HitNavigator() {
            @Override
            public int support() {
                return SUPPORT_QUERY_HITS;
            }

            @Override
            public void next(boolean forward) {
                execute("window.__ipedPdf.next(" + forward + ");"); //$NON-NLS-1$ //$NON-NLS-2$
            }
        };
    }

    /** The toolbar of pdf.js (legacy {@code getToolbarSupported() == 1}), not in the raster. */
    @Override
    public boolean hasToolbar() {
        return !rasterShown && surface != null && surface.browser() != null;
    }

    @Override
    public boolean isToolbarVisible() {
        return toolbarVisible;
    }

    @Override
    public void setToolbarVisible(boolean visible) {
        toolbarVisible = visible;
        execute("window.__ipedPdf.setToolbar(" + visible + ");"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * "Copy viewer image": the current page at scale 2 with its rotation, as
     * the legacy {@code IcePDFViewer.copyScreen} copied it, drawn by pdf.js
     * and read with {@code canvas.toDataURL}; the page sends it through
     * {@value #IMAGE_FUNCTION} while this method runs the event loop for at
     * most {@value #SNAPSHOT_TIMEOUT_MS} ms (a {@code BrowserFunction} is
     * answered on the UI thread; nothing is evaluated). Without the image of
     * the page in time, the capture of the browser ({@link WebSnapshot}), as
     * the legacy fallback copied the view. The first page in the raster.
     */
    @Override
    public ImageData snapshot() {
        if (shown == null) {
            return null;
        }
        if (rasterShown) {
            return raster.snapshot();
        }
        Browser browser = surface == null ? null : surface.browser();
        if (browser == null || browser.isDisposed() || snapshotting) {
            return null;
        }
        if (loadedPages <= 0 || openFailure != null) {
            return WebSnapshot.of(browser);
        }
        snapshotting = true;
        try {
            PageImage request = new PageImage(++pageImageRequests, Long.toString(shown.stamp()));
            pageImage = request;
            if (!browser.execute("if(window.__ipedPdf){window.__ipedPdf.snapshot(" + request.request + ");}")) { //$NON-NLS-1$ //$NON-NLS-2$
                return WebSnapshot.of(browser);
            }
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SNAPSHOT_TIMEOUT_MS);
            while (!request.done && !browser.isDisposed() && System.nanoTime() - deadline < 0) {
                if (!display.readAndDispatch()) {
                    display.timerExec(50, () -> {
                        // wakes the loop up to look at the deadline
                    });
                    display.sleep();
                }
            }
            ImageData image = request.done ? decode(request.data.toString()) : null;
            if (pageImage == request) {
                pageImage = null;
            }
            if (image == null) {
                LOGGER.debug("No image of the current PDF page in time: the browser is captured instead"); //$NON-NLS-1$
                return browser.isDisposed() ? null : WebSnapshot.of(browser);
            }
            return image;
        } finally {
            snapshotting = false;
        }
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** The web surface of the viewer. */
    public WebSurface surface() {
        return surface;
    }

    /** The raster viewer of the degraded mode. */
    public PdfRasterContentViewer raster() {
        return raster;
    }

    /** The input shown, or {@code null}. */
    public ViewerInput shownInput() {
        return shown;
    }

    /** Whether the raster of the first page is shown. */
    public boolean isRasterShown() {
        return rasterShown;
    }

    /** Pages of the shown document once pdf.js loaded it, else -1. */
    public int loadedPages() {
        return loadedPages;
    }

    /** Whether the legacy message of a PDF that cannot be opened is shown. */
    public boolean isOpenErrorShown() {
        return errorLabel != null && !errorLabel.isDisposed() && errorLabel.isVisible();
    }

    /** The text of that message. */
    public String openErrorText() {
        return errorLabel == null || errorLabel.isDisposed() ? null : errorLabel.getText();
    }

    /** Why pdf.js does not run in the engine of this process, or {@code null}. */
    public static String engineFailure() {
        return ENGINE_FAILURE.get();
    }

    /** Test hook: forgets a failure of pdf.js reported by a page. */
    public static void resetEngineFailure() {
        ENGINE_FAILURE.set(null);
    }

    /**
     * Test hook: replaces what opens a link of a document (default
     * {@link Program#launch}); answers the previous one.
     */
    public static Predicate<String> setLinkLauncher(Predicate<String> launcher) {
        Predicate<String> previous = linkLauncher;
        linkLauncher = launcher == null ? Program::launch : launcher;
        return previous;
    }

    /**
     * Test hook: replaces the dialog that asks where to save a copy (shell and
     * suggested file name to a path, or {@code null} to cancel); answers the
     * previous one.
     */
    public static BiFunction<Shell, String, String> setSaveTarget(BiFunction<Shell, String, String> target) {
        BiFunction<Shell, String, String> previous = saveTarget;
        saveTarget = target == null ? PdfJsContentViewer::askSaveTarget : target;
        return previous;
    }

    /**
     * Test hook: the locale of pdf.js from the locale of the UI ({@code null}:
     * {@link PdfJsPage#localeOf}); answers the previous one.
     */
    public static Function<Locale, String> setLocaleOverride(Function<Locale, String> override) {
        Function<Locale, String> previous = localeOverride;
        localeOverride = override;
        return previous;
    }

    // ------------------------------------------------------------------
    // the functions the page calls (UI thread, inside the call of the page:
    // they only record and post the rest)

    private void installFunctions(Browser browser) {
        function(browser, SAVE_FUNCTION, arguments -> {
            String stamp = text(arguments, 0);
            post(() -> {
                if (isShown(stamp)) {
                    saveCopy();
                }
            });
            return null;
        });
        function(browser, LINK_FUNCTION, arguments -> {
            String stamp = text(arguments, 0);
            String url = text(arguments, 1);
            post(() -> {
                if (isShown(stamp)) {
                    openLink(url);
                }
            });
            return null;
        });
        function(browser, FAILED_FUNCTION, arguments -> {
            String stamp = text(arguments, 0);
            String reason = text(arguments, 1);
            post(() -> {
                if (isShown(stamp) && !rasterShown) {
                    engineFailed(reason);
                }
            });
            return null;
        });
        function(browser, ERROR_FUNCTION, arguments -> {
            String stamp = text(arguments, 0);
            String reason = text(arguments, 1);
            post(() -> {
                if (isShown(stamp) && !rasterShown) {
                    showOpenError(reason);
                }
            });
            return null;
        });
        function(browser, LOADED_FUNCTION, arguments -> {
            if (isShown(text(arguments, 0))) {
                loadedPages = number(arguments, 1);
            }
            return null;
        });
        function(browser, IMAGE_FUNCTION, arguments -> {
            receiveImagePart(arguments);
            return null;
        });
        browser.addProgressListener(new ProgressAdapter() {
            @Override
            public void completed(ProgressEvent event) {
                // the functions exist once the page loaded: send what waits in its queue
                if (!browser.isDisposed()) {
                    browser.execute("if(window.__ipedPdf){window.__ipedPdf.flush();}"); //$NON-NLS-1$
                }
            }
        });
    }

    private static void function(Browser browser, String name, Function<Object[], Object> handler) {
        new BrowserFunction(browser, name) {
            @Override
            public Object function(Object[] arguments) {
                try {
                    return handler.apply(arguments == null ? new Object[0] : arguments);
                } catch (RuntimeException e) {
                    LOGGER.warn("Function {} of the PDF page failed", name, e); //$NON-NLS-1$
                    return null;
                }
            }
        };
    }

    private void receiveImagePart(Object[] arguments) {
        PageImage request = pageImage;
        if (request == null || request.done || !request.stamp.equals(text(arguments, 0))
                || number(arguments, 1) != request.request) {
            return;
        }
        int index = number(arguments, 2);
        int count = number(arguments, 3);
        if (count <= 0 || index != request.received) {
            // an empty answer (no page) or a part out of order: no image
            request.data = new StringBuilder();
            request.done = true;
            return;
        }
        request.count = count;
        request.data.append(text(arguments, 4));
        request.received++;
        request.done = request.received >= request.count;
    }

    /** The PNG of a base64 data URL body as image data, or {@code null}. */
    static ImageData decode(String base64) {
        if (base64 == null || base64.isEmpty()) {
            return null;
        }
        try {
            byte[] png = Base64.getDecoder().decode(base64);
            ImageData[] images = new ImageLoader().load(new ByteArrayInputStream(png));
            return images.length == 0 ? null : images[0];
        } catch (IllegalArgumentException | SWTException e) {
            LOGGER.debug("The image of the PDF page could not be decoded: {}", e.toString()); //$NON-NLS-1$
            return null;
        }
    }

    private boolean isShown(String stamp) {
        ViewerInput input = shown;
        return input != null && Long.toString(input.stamp()).equals(stamp);
    }

    /** The document cannot be opened: the legacy message above an empty viewer ({@code IcePDFViewer.java:217-221}). */
    private void showOpenError(String reason) {
        openFailure = reason == null ? "" : reason; //$NON-NLS-1$
        LOGGER.info("pdf.js could not open {}: {}", shown == null ? null : shown.name(), reason); //$NON-NLS-1$
        ((GridData) errorLabel.getLayoutData()).exclude = false;
        errorLabel.setVisible(true);
        ((GridData) surface.control().getLayoutData()).exclude = true;
        surface.control().setVisible(false);
        webPage.layout(true, true);
    }

    private void hideError() {
        if (errorLabel == null || errorLabel.isDisposed()) {
            return;
        }
        ((GridData) errorLabel.getLayoutData()).exclude = true;
        errorLabel.setVisible(false);
        ((GridData) surface.control().getLayoutData()).exclude = false;
        surface.control().setVisible(true);
        webPage.layout(true, true);
    }

    /** pdf.js does not run in the engine: the first page from now on, in this process. */
    private void engineFailed(String reason) {
        if (ENGINE_FAILURE.compareAndSet(null, reason == null ? "" : reason)) { //$NON-NLS-1$
            LOGGER.warn("pdf.js does not run in the web engine ({}): the PDF viewer shows the first page only", //$NON-NLS-1$
                    reason);
        }
        ViewerInput input = shown;
        if (input == null) {
            return;
        }
        surface.setText(ViewerTheme.of(surface.control()).emptyPage());
        showRaster();
        raster.clear();
        Job job = new Job("PDF first page") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    raster.prepare(input, monitor);
                } catch (OperationCanceledException e) {
                    return Status.CANCEL_STATUS;
                } catch (Exception e) {
                    LOGGER.warn("The first page of {} could not be rendered", input.name(), e); //$NON-NLS-1$
                    return Status.OK_STATUS;
                }
                post(() -> {
                    if (shown == input && rasterShown) {
                        raster.show(input);
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        rasterJob = job;
        job.schedule();
    }

    private void showRaster() {
        rasterShown = true;
        // the notice of the degraded surface: no engine, or (task T262) the
        // data folder another UI uses with other options
        raster.setNotice(surface.isDegraded() ? surface.noticeKey() : PdfRasterContentViewer.ENGINE_FAILED_KEY);
        stack.topControl = rasterControl;
        root.layout(true, true);
    }

    private void cancelRasterJob() {
        Job job = rasterJob;
        rasterJob = null;
        if (job != null) {
            job.cancel();
        }
    }

    /**
     * Opens a link of the document in the browser of the system, as the legacy
     * annotation callback did: only {@code http}, {@code https} and
     * {@code mailto}.
     */
    private void openLink(String url) {
        String scheme = schemeOf(url);
        if (scheme == null || !LINK_SCHEMES.contains(scheme)) {
            LOGGER.info("A link of a PDF with the scheme {} was not opened: only http, https and mailto", scheme); //$NON-NLS-1$
            return;
        }
        LOGGER.debug("Opening a link of a PDF in the browser of the system"); //$NON-NLS-1$
        if (!linkLauncher.test(url)) {
            LOGGER.warn("No program opened a link of a PDF (scheme {})", scheme); //$NON-NLS-1$
        }
    }

    /** The lower-case scheme of an absolute URL, or {@code null}. */
    static String schemeOf(String url) {
        if (url == null) {
            return null;
        }
        try {
            String scheme = new URI(url).getScheme();
            return scheme == null ? null : scheme.toLowerCase(Locale.ROOT);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /**
     * Saves a copy of the shown document where the user says (the save of the
     * IcePDF toolbar): the bytes of the item, in a Job.
     */
    private void saveCopy() {
        ViewerInput input = shown;
        if (input == null || input.stream() == null || root == null || root.isDisposed()) {
            return;
        }
        Shell shell = root.getShell();
        String target = saveTarget.apply(shell, suggestedName(input.name()));
        if (target == null) {
            return;
        }
        IStreamSource source = input.stream();
        String name = input.name();
        Job job = new Job("Save a copy of a PDF") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try (InputStream in = source.getSeekableInputStream()) {
                    Files.copy(in, Path.of(target), StandardCopyOption.REPLACE_EXISTING);
                    LOGGER.info("Saved a copy of {}", name); //$NON-NLS-1$
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Could not save a copy of {}", name, e); //$NON-NLS-1$
                    post(() -> {
                        if (!shell.isDisposed()) {
                            MessageBox box = new MessageBox(shell, SWT.ICON_ERROR | SWT.OK);
                            box.setText(Messages.getString(SAVE_FAILED_TITLE_KEY));
                            box.setMessage(Messages.getString(SAVE_FAILED_KEY));
                            box.open();
                        }
                    });
                }
                return Status.OK_STATUS;
            }
        };
        job.schedule();
    }

    /** The file name the save dialog suggests: the name of the item, ending with {@code .pdf}. */
    static String suggestedName(String name) {
        if (name == null || name.isBlank()) {
            return "document.pdf"; //$NON-NLS-1$
        }
        return name.toLowerCase(Locale.ROOT).endsWith(".pdf") ? name : name + ".pdf"; //$NON-NLS-1$ //$NON-NLS-2$
    }

    private static String askSaveTarget(Shell shell, String fileName) {
        FileDialog dialog = new FileDialog(shell, SWT.SAVE);
        dialog.setFilterExtensions(new String[] { "*.pdf", "*.*" }); //$NON-NLS-1$ //$NON-NLS-2$
        dialog.setFileName(fileName);
        dialog.setOverwrite(true);
        return dialog.open();
    }

    private String locale() {
        Locale ui = Messages.getLocale();
        Function<Locale, String> override = localeOverride;
        return override != null ? override.apply(ui) : PdfJsPage.localeOf(ui);
    }

    private void execute(String call) {
        Browser browser = surface == null ? null : surface.browser();
        if (browser != null && !browser.isDisposed() && !rasterShown) {
            browser.execute("if(window.__ipedPdf){" + call + "}"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    private void post(Runnable action) {
        Display uiDisplay = display;
        if (uiDisplay != null && !uiDisplay.isDisposed()) {
            uiDisplay.asyncExec(() -> {
                if (!disposed && root != null && !root.isDisposed()) {
                    action.run();
                }
            });
        }
    }

    private static String text(Object[] arguments, int index) {
        return arguments.length > index && arguments[index] != null ? String.valueOf(arguments[index]) : null;
    }

    private static int number(Object[] arguments, int index) {
        return arguments.length > index && arguments[index] instanceof Number number ? number.intValue() : -1;
    }

    private static void checkCanceled(IProgressMonitor monitor) {
        if (monitor != null && monitor.isCanceled()) {
            throw new OperationCanceledException();
        }
    }

    /**
     * The theme, the state of the surface and the toolbar, read on the UI
     * thread without blocking it: the load Job waits for an {@code asyncExec},
     * giving up when its monitor is canceled (a {@code syncExec} from a Job
     * can deadlock with a UI thread that waits for the jobs, as at shutdown).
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
                    state.complete(new UiState(ViewerTheme.of(surface.control()).isDark(), surface.isDegraded(),
                            toolbarVisible));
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
}
