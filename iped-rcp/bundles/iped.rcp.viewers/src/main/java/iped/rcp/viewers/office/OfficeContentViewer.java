package iped.rcp.viewers.office;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.custom.StackLayout;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Listener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.common.ExternalOpenUi;

/**
 * The Office viewer of the Preview (task T095, step 2/4; inventory VW-06 and
 * VW-34; decision DS-02 (a) of the user, 2026-12-08): the legacy
 * {@code LibreOfficeViewer} without NOA, officebean nor AWT (FR-031) — the
 * window of LibreOffice embedded through UNO in a composite of SWT
 * ({@link OfficeHost}), with the toolkit-free runtime of task T095 (1/4).
 *
 * <ul>
 * <li><b>Types</b>: those of the legacy viewer ({@link OfficeTypes}); the
 * Preview registers it last and only with an office
 * ({@code PreviewViewerPart}), so it wins over the image viewer for
 * {@code image/x-pcx}, {@code image/vnd.dxf} and {@code image/cdr} and is the
 * one of {@code text/csv}.</li>
 * <li><b>Office</b>: started in its controller ({@link OfficeController})
 * when the viewer is created, as the legacy viewer started it when it was
 * registered; stopped with its whole process tree when the control or the
 * display is disposed and by the shutdown hook of the runtime.</li>
 * <li><b>Load</b>: {@link #prepare} copies the content into the session folder
 * ({@link OfficeCopies}; slide shows as presentations, so they do not run),
 * {@link #show} hands the copy to the controller, which loads it read-only
 * (macros never run, links never updated, no lock file) in the frame, hides
 * the bars of the office and zooms a text to the page width, off the UI
 * thread; the Preview goes on meanwhile. {@link #clear} puts the blank
 * document in the frame, which hides its window, as the legacy
 * {@code cleanDocument}; the window of the office is a child of the composite
 * of the viewer, so it is hidden as soon as the Preview shows another viewer
 * or another tab of the stack comes to the front.</li>
 * <li><b>Watchdog and restarts</b>: {@link OfficeWatchdog} and the
 * controller; a restart shows the legacy message
 * {@code LibreOfficeViewer.RestartingViewer} of the viewer catalog.</li>
 * <li><b>Copy viewer image</b>: {@link #snapshot()} takes the image of the
 * window of the office through UNO on the worker of the controller
 * ({@code XDevice.createBitmap} and {@code getDIB}, legacy {@code copyScreen})
 * and decodes the BMP with the {@code ImageLoader} of SWT, running the event
 * loop meanwhile (never a UNO call on the UI thread); LibreOffice 6.1.5 ends
 * by itself at the next load after such an image, so the controller restarts
 * that office before the next document.</li>
 * <li><b>Hits</b> (step 3/4): the query hits, as the legacy viewer
 * ({@code getHitsSupported() == 0}): once a document with highlight terms is
 * loaded, the controller highlights them and shows the first hit (Writer: the
 * search of the document, yellow, and the view cursor on the first range;
 * Calc: yellow cells with the term in red, bold and underlined, the first cell
 * selected, on the writable copy of a spreadsheet of less than 20 MB; Impress:
 * the term in red, bold and underlined, the first slide shown), and the
 * previous/next of the part move one hit at a time — an occurrence, a cell,
 * a slide — without wrapping, keeping the position "N/M" ({@link #currentHit()},
 * {@link #hitCount()}).</li>
 * </ul>
 * Without an office the Preview registers {@link OfficeMissingViewer} instead
 * (inventory VW-10). Where the window of the office cannot be embedded — a
 * native Wayland session, GDK not on X11 ({@link OfficeEmbedding}; decision
 * "DS-02 (Wayland)" (a) of the user, 2026-12-08; divergence DV-83) — the
 * viewer is degraded from its creation (step 3/4): it starts no office, shows
 * the localized notice {@value #WAYLAND_KEY} with the remedy
 * ({@code GDK_BACKEND=x11}) and "Open externally" for the item shown, by the
 * policy of the double click of the case (task T127, {@code ExternalOpenUi.openItem}),
 * leaves the image types to the image viewer, as without an office, and the
 * Text part goes on showing the content.
 */
public final class OfficeContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeContentViewer.class);

    /** The id of the viewer. */
    public static final String ID = "office"; //$NON-NLS-1$

    /** SWTBot widget id key. */
    static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$

    /** SWTBot id of the composite that holds the window of the office. */
    public static final String HOST_ID = "iped.rcp.viewers.office.host"; //$NON-NLS-1$

    /** SWTBot id of the message of the viewer (restart, office not available). */
    public static final String MESSAGE_ID = "iped.rcp.viewers.office.message"; //$NON-NLS-1$

    /** The catalog of the legacy texts of the viewers. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** The legacy message of a restart ({@code LibreOfficeViewer.RESTART_MSG}). */
    public static final String RESTARTING_KEY = "LibreOfficeViewer.RestartingViewer"; //$NON-NLS-1$

    /** The notice of the degraded viewer in a native Wayland session (desktop catalogs, no {@code MessageFormat}). */
    public static final String WAYLAND_KEY = "RcpOffice.WaylandNative"; //$NON-NLS-1$

    /** The legacy label of "Open externally" of the viewer catalog, as the degraded web viewer. */
    static final String OPEN_KEY = "HtmlViewer.OpenExternally"; //$NON-NLS-1$

    /** SWTBot id of the notice of the degraded viewer. */
    public static final String DEGRADED_NOTICE_ID = "iped.rcp.viewers.office.degraded.notice"; //$NON-NLS-1$

    /** SWTBot id of the "Open externally" button of the degraded viewer. */
    public static final String DEGRADED_OPEN_ID = "iped.rcp.viewers.office.degraded.open"; //$NON-NLS-1$

    /** How long a probe waits for the worker of the office. */
    static final long PROBE_TIMEOUT_MILLIS = 60_000;

    /** How long "copy viewer image" waits for the image of the office. */
    static final long SNAPSHOT_TIMEOUT_MILLIS = 10_000;

    private final OfficeInstallation installation;
    private final OfficeEmbedding embedding;
    private final Object preparedLock = new Object();
    private final AtomicInteger restartMessages = new AtomicInteger();
    private final HitNavigator hits = new OfficeHits();

    private Display display;
    private ViewerHost host;
    private Composite root;
    private StackLayout stack;
    private OfficeHost officeHost;
    private Label message;
    private OfficeController controller;
    private OfficeWatchdog watchdog;
    private Listener displayListener;
    private volatile boolean shutDown;
    /** The window of the office cannot be embedded here: the notice of a native Wayland session, no office. */
    private volatile boolean degraded;
    private Composite degradedPage;
    private Button openButton;
    private ViewerInput shown;
    /** The copy of the last {@link #prepare}, until {@link #show} hands it to the controller. */
    private OfficeDocument prepared;

    /**
     * @param installation the office the viewer runs
     */
    public OfficeContentViewer(OfficeInstallation installation) {
        this(installation, OfficeEmbedding.current());
    }

    /**
     * @param installation the office the viewer runs
     * @param embedding    whether the window of the office can be embedded
     *                     here (the platform and the backend of GDK; the tests
     *                     simulate them)
     */
    public OfficeContentViewer(OfficeInstallation installation, OfficeEmbedding embedding) {
        this.installation = installation;
        this.embedding = embedding;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean supports(String mediaType) {
        // degraded, the images go to the image viewer, as without an office
        return degraded ? OfficeTypes.isSupportedWithoutOffice(mediaType) : OfficeTypes.isSupported(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        display = parent.getDisplay();
        host = viewerHost;
        root = new Composite(parent, SWT.NONE);
        stack = new StackLayout();
        root.setLayout(stack);
        officeHost = new OfficeHost(root);
        officeHost.control().setData(SWTBOT_KEY, HOST_ID);
        message = new Label(root, SWT.WRAP | SWT.CENTER);
        message.setData(SWTBOT_KEY, MESSAGE_ID);
        stack.topControl = officeHost.control();
        if (!embedding.supportsEmbedding()) {
            degraded = true;
            LOGGER.info("The window of LibreOffice cannot be embedded here (platform {}, GDK backend {}):" //$NON-NLS-1$
                    + " the Office viewer shows the notice of a native Wayland session and starts no office", //$NON-NLS-1$
                    embedding.platform(), embedding.gdkBackend());
            showDegradedPage(null);
            return root;
        }
        controller = new OfficeController(installation, SessionTempFiles::folder, new ControllerListener());
        // the office goes before SWT hides and unparents its window (Composite.releaseWidget),
        // which a hung office could not answer
        root.addListener(SWT.Dispose, event -> shutDown());
        displayListener = event -> shutDown();
        display.addListener(SWT.Dispose, displayListener);
        controller.start();
        watchdog = new OfficeWatchdog(display, controller);
        watchdog.start();
        return root;
    }

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        if (degraded) {
            return; // nothing to load: the notice is the same for every document
        }
        OfficeDocument document = OfficeCopies.stage(input, SessionTempFiles.folder(), monitor);
        OfficeDocument stale;
        synchronized (preparedLock) {
            if (shutDown || monitor.isCanceled()) {
                stale = document;
            } else {
                stale = prepared;
                prepared = document;
            }
        }
        if (stale != null) {
            // a copy that will never be shown: its input was superseded
            OfficeCopies.delete(stale.file());
        }
    }

    @Override
    public void show(ViewerInput input) {
        if (degraded) {
            shown = input;
            showDegradedPage(input);
            return;
        }
        OfficeDocument document;
        synchronized (preparedLock) {
            document = prepared != null && prepared.stamp() == input.stamp() ? prepared : null;
            if (document != null) {
                prepared = null;
            }
        }
        if (document == null || shutDown) {
            LOGGER.debug("No copy of '{}' for the Office viewer", input.name()); //$NON-NLS-1$
            return;
        }
        shown = input;
        long handle = officeHost.nativeHandle();
        if (!embedding.canEmbed(handle)) {
            // no native window to embed in now (no X11 socket): the notice for this document
            LOGGER.warn("The Office viewer has no native window to embed LibreOffice in (handle {}): {} is not shown", //$NON-NLS-1$
                    handle, input.name());
            OfficeCopies.delete(document.file());
            if (controller != null) {
                controller.clear();
            }
            showDegradedPage(input);
            return;
        }
        showDocumentPage();
        controller.load(document, handle);
    }

    @Override
    public void clear() {
        shown = null;
        setOpenExternally(null);
        if (degraded) {
            return;
        }
        dropPrepared();
        if (controller != null) {
            controller.clear();
        }
    }

    @Override
    public void dispose() {
        shutDown();
    }

    @Override
    public HitNavigator hits() {
        // degraded, nothing of the document is shown
        return degraded ? null : hits;
    }

    @Override
    public ImageData snapshot() {
        if (degraded || shown == null || controller == null || shutDown) {
            return null;
        }
        Future<byte[]> image = controller.snapshot();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SNAPSHOT_TIMEOUT_MILLIS);
        while (!image.isDone() && !display.isDisposed() && System.nanoTime() - deadline < 0) {
            if (!display.readAndDispatch()) {
                display.timerExec(50, () -> {
                    // wakes the loop up to look at the image and the deadline
                });
                display.sleep();
            }
        }
        if (!image.isDone()) {
            LOGGER.debug("No image of the office window in time"); //$NON-NLS-1$
            return null;
        }
        try {
            return decode(image.get());
        } catch (ExecutionException e) {
            LOGGER.debug("No image of the office window: {}", e.getCause() == null ? e : e.getCause().toString()); //$NON-NLS-1$
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** The BMP of the office decoded by SWT, or {@code null}. */
    static ImageData decode(byte[] bmp) {
        if (bmp == null || bmp.length == 0) {
            return null;
        }
        try {
            ImageData[] images = new ImageLoader().load(new ByteArrayInputStream(bmp));
            return images.length == 0 ? null : images[0];
        } catch (SWTException e) {
            LOGGER.debug("The image of the office window could not be decoded: {}", e.toString()); //$NON-NLS-1$
            return null;
        }
    }

    // ------------------------------------------------------------------

    private void dropPrepared() {
        OfficeDocument stale;
        synchronized (preparedLock) {
            stale = prepared;
            prepared = null;
        }
        if (stale != null) {
            OfficeCopies.delete(stale.file());
        }
    }

    /** Stops the watchdog and the office and deletes the copies. Idempotent. */
    private void shutDown() {
        if (shutDown) {
            return;
        }
        shutDown = true;
        if (watchdog != null) {
            watchdog.stop();
        }
        if (controller != null) {
            controller.close();
        }
        dropPrepared();
        if (display != null && !display.isDisposed() && displayListener != null) {
            display.removeListener(SWT.Dispose, displayListener);
        }
    }

    /**
     * Shows the page of the degraded viewer, made the first time, with "Open
     * externally" for the item of {@code input} ({@code null}: none). UI
     * thread.
     */
    private void showDegradedPage(ViewerInput input) {
        if (root == null || root.isDisposed()) {
            return;
        }
        if (degradedPage == null) {
            createDegradedPage();
        }
        setOpenExternally(input);
        if (stack.topControl != degradedPage) {
            stack.topControl = degradedPage;
            root.layout(true, true);
        }
    }

    /**
     * The page of the degraded viewer (inventory VW-10; divergence DV-83), as
     * the degraded web viewer: the warning icon and the notice with the remedy,
     * then "Open externally". UI thread.
     */
    private void createDegradedPage() {
        degradedPage = new Composite(root, SWT.NONE);
        GridLayout layout = new GridLayout(2, false);
        layout.marginWidth = 6;
        layout.marginHeight = 6;
        degradedPage.setLayout(layout);
        Label icon = new Label(degradedPage, SWT.NONE);
        // a system image of the display: never disposed here
        icon.setImage(degradedPage.getDisplay().getSystemImage(SWT.ICON_WARNING));
        icon.setLayoutData(new GridData(SWT.BEGINNING, SWT.BEGINNING, false, false));
        Label notice = new Label(degradedPage, SWT.WRAP);
        notice.setText(Messages.getString(WAYLAND_KEY));
        notice.setData(SWTBOT_KEY, DEGRADED_NOTICE_ID);
        GridData noticeData = new GridData(SWT.FILL, SWT.BEGINNING, true, false);
        noticeData.widthHint = 200;
        notice.setLayoutData(noticeData);
        openButton = new Button(degradedPage, SWT.PUSH);
        openButton.setText(Messages.getString(VIEWER_BUNDLE, OPEN_KEY));
        openButton.setData(SWTBOT_KEY, DEGRADED_OPEN_ID);
        openButton.setEnabled(false);
        openButton.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false, 2, 1));
        openButton.addListener(SWT.Selection, event -> openExternally());
    }

    /** What "Open externally" of the degraded viewer opens: the item of {@code input}, or nothing. UI thread. */
    private void setOpenExternally(ViewerInput input) {
        if (openButton != null && !openButton.isDisposed()) {
            openButton.setEnabled(input != null && input.itemId() != null);
        }
    }

    /**
     * Opens the item shown outside, as a double click does: the policy of the
     * case and its confirmation (task T127, {@link ExternalOpenUi#openItem}).
     * UI thread.
     */
    private void openExternally() {
        ViewerInput input = shown;
        if (input == null || input.itemId() == null || root == null || root.isDisposed()) {
            return;
        }
        ICaseSessionManager sessions = host == null ? null : host.getService(ICaseSessionManager.class);
        if (sessions == null) {
            LOGGER.debug("No case session to open {} externally", input.name()); //$NON-NLS-1$
            return;
        }
        ExternalOpenUi.openItem(root.getShell(), input.itemId(), sessions);
    }

    /** UI thread. */
    private void showDocumentPage() {
        if (root == null || root.isDisposed() || degraded) {
            return;
        }
        setOpenExternally(null);
        if (stack.topControl != officeHost.control()) {
            stack.topControl = officeHost.control();
            root.layout(true, true);
        }
    }

    /** UI thread. */
    private void showMessage(String text) {
        if (root == null || root.isDisposed() || degraded) {
            return;
        }
        message.setText(text);
        stack.topControl = message;
        root.layout(true, true);
    }

    private void ui(Runnable runnable) {
        Display current = display;
        if (current == null || current.isDisposed()) {
            return;
        }
        try {
            current.asyncExec(() -> {
                if (!shutDown) {
                    runnable.run();
                }
            });
        } catch (SWTException e) {
            // the display is gone
        }
    }

    /** The news of the controller, moved to the UI thread. */
    private final class ControllerListener implements OfficeController.Listener {

        @Override
        public void restarting() {
            restartMessages.incrementAndGet();
            ui(() -> showMessage(Messages.getString(VIEWER_BUNDLE, RESTARTING_KEY)));
        }

        @Override
        public void unavailable() {
            ui(() -> showMessage(Messages.getString(OfficeMissingViewer.MISSING_KEY)));
        }

        @Override
        public void ready() {
            ui(OfficeContentViewer.this::showDocumentPage);
        }

        @Override
        public void loaded(OfficeLoad load) {
            ui(() -> {
                showDocumentPage();
                if (host != null) {
                    host.chromeChanged(OfficeContentViewer.this);
                }
            });
        }

        @Override
        public void loadFailed(OfficeDocument document) {
            ui(OfficeContentViewer.this::showDocumentPage);
        }
    }

    /**
     * The query hits of the shown document (legacy {@code getHitsSupported() == 0}):
     * enabled by the part when the input has highlight terms; each previous/next
     * moves one hit on the worker of the controller, without wrapping.
     */
    private final class OfficeHits implements HitNavigator {

        @Override
        public int support() {
            return SUPPORT_QUERY_HITS;
        }

        @Override
        public void next(boolean forward) {
            if (controller != null) {
                controller.nextHit(forward);
            }
        }
    }

    // ------------------------------------------------------------------
    // probes (SWTBot)

    /** The last document loaded in the frame, or {@code null}. Any thread. */
    public OfficeLoad lastLoad() {
        return controller == null ? null : controller.lastLoad();
    }

    /** The documents loaded. Any thread. */
    public int loads() {
        return controller == null ? 0 : controller.loads();
    }

    /** The offices that ended by themselves (not killed by the viewer). Any thread. */
    public int deaths() {
        return controller == null ? 0 : controller.deaths();
    }

    /** The restarts of the office. Any thread. */
    public int restarts() {
        return controller == null ? 0 : controller.restarts();
    }

    /** The reloads after a restart. Any thread. */
    public int reloads() {
        return controller == null ? 0 : controller.reloads();
    }

    /** The restart messages shown (asked of the UI thread). Any thread. */
    public int restartMessages() {
        return restartMessages.get();
    }

    /** The UI freezes the watchdog handled. Any thread. */
    public int freezes() {
        return watchdog == null ? 0 : watchdog.freezes();
    }

    /** How long each start of the office took, in order. Any thread. */
    public List<Long> startMillis() {
        return controller == null ? List.of() : controller.startMillis();
    }

    /** The processes of the office that runs now. Any thread. */
    public Set<ProcessHandle> processes() {
        return controller == null ? Set.of() : controller.processes();
    }

    /** The folder of the office that runs now (profile and temporary folder), or {@code null}. Any thread. */
    public Path runtimeFolder() {
        OfficeRuntime runtime = controller == null ? null : controller.runtime();
        return runtime == null ? null : runtime.folder();
    }

    /** The copies of the viewer not deleted yet. Any thread. */
    public Set<Path> copies() {
        return controller == null ? Set.of() : controller.copies();
    }

    /** The native window of the frame of the office, 0 without a frame. Any thread. */
    public long frameWindow() {
        return controller == null ? 0 : controller.frameWindow();
    }

    /** The native window of the composite that holds the office. UI thread. */
    public long hostWindow() {
        return officeHost == null ? 0 : officeHost.nativeHandle();
    }

    /** The composite that holds the office. UI thread. */
    public Composite hostControl() {
        return officeHost == null ? null : officeHost.control();
    }

    /** The message shown instead of the office, or {@code null} while the office shows. UI thread. */
    public String shownMessage() {
        return stack != null && stack.topControl == message ? message.getText() : null;
    }

    /** Whether the viewer was shut down. Any thread. */
    public boolean isShutDown() {
        return shutDown;
    }

    /** The hits of the document shown, the M of "N/M" (0 without hits). Any thread. */
    public int hitCount() {
        return controller == null ? 0 : controller.hitCount();
    }

    /** The hit shown, the N of "N/M" (1-based; 0 without hits). Any thread. */
    public int currentHit() {
        return controller == null ? 0 : controller.currentHit() + 1;
    }

    /**
     * The hits of the document shown, with their highlight read over UNO on the
     * worker of the office. Never on the UI thread (the worker may wait for it).
     */
    public List<OfficeHit> describeHits() throws Exception {
        OfficeUiThread.requireNotUiThread("wait for the hits of the office"); //$NON-NLS-1$
        return controller == null ? List.of() : controller.describeHits().get(PROBE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** What the view of the office shows, read over UNO on its worker; {@code null} without a document. Never on the UI thread. */
    public OfficeView view() throws Exception {
        OfficeUiThread.requireNotUiThread("wait for the view of the office"); //$NON-NLS-1$
        return controller == null ? null : controller.view().get(PROBE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** The state of the document of the office now, read over UNO on its worker. Never on the UI thread. */
    public OfficeDocumentState documentState() throws Exception {
        OfficeUiThread.requireNotUiThread("wait for the state of the office document"); //$NON-NLS-1$
        return controller == null ? null
                : controller.documentState().get(PROBE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** Whether the viewer is degraded (the window of the office cannot be embedded here). Any thread. */
    public boolean isDegraded() {
        return degraded;
    }

    /** The "Open externally" button of the degraded viewer, {@code null} when not degraded. UI thread. */
    public Button degradedOpenButton() {
        return openButton;
    }

    /** The control on top of the viewer: the composite of the office, the message or the degraded page. UI thread. */
    public Control topControl() {
        return stack == null ? null : stack.topControl;
    }
}
