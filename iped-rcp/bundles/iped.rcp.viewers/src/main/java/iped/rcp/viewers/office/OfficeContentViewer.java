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
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Listener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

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
 * <li><b>Hits</b>: the query hits, as the legacy viewer
 * ({@code getHitsSupported() == 0}); the highlight and the navigation come in
 * step 3/4 of the task.</li>
 * </ul>
 * Without an office the Preview registers {@link OfficeMissingViewer} instead
 * (inventory VW-10). In a native Wayland session, where the composite has no
 * native window, the degraded branch of the viewer comes in step 3/4
 * (divergence DV-83); until then the load fails with a log line.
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

    /** How long "copy viewer image" waits for the image of the office. */
    static final long SNAPSHOT_TIMEOUT_MILLIS = 10_000;

    private final OfficeInstallation installation;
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
    private ViewerInput shown;
    /** The copy of the last {@link #prepare}, until {@link #show} hands it to the controller. */
    private OfficeDocument prepared;

    /**
     * @param installation the office the viewer runs
     */
    public OfficeContentViewer(OfficeInstallation installation) {
        this.installation = installation;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean supports(String mediaType) {
        return OfficeTypes.isSupported(mediaType);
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
        showDocumentPage();
        controller.load(document, officeHost.nativeHandle());
    }

    @Override
    public void clear() {
        shown = null;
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
        return hits;
    }

    @Override
    public ImageData snapshot() {
        if (shown == null || controller == null || shutDown) {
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

    /** UI thread. */
    private void showDocumentPage() {
        if (root == null || root.isDisposed()) {
            return;
        }
        if (stack.topControl != officeHost.control()) {
            stack.topControl = officeHost.control();
            root.layout(true, true);
        }
    }

    /** UI thread. */
    private void showMessage(String text) {
        if (root == null || root.isDisposed()) {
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
     * the highlight and the navigation come in step 3/4 of task T095.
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
}
