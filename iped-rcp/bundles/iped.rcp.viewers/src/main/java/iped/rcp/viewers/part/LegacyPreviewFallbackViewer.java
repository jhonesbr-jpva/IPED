package iped.rcp.viewers.part;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.image.BufferedImage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.bridge.SwtAwtBridgeHost;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.viewers.EmailViewer;
import iped.viewers.IcePDFViewer;
import iped.viewers.MultiViewer;
import iped.viewers.api.AbstractViewer;
import iped.viewers.search.HitsUpdater;

/**
 * Transitional viewer of the preview (task T126; removed with the bridge in
 * task T143): the legacy {@link MultiViewer} with the e-mail and PDF viewers
 * (the image and TIFF viewers left it for their SWT ports in task T132, the
 * HTML viewer for its SWT port in task T133), hosted in an
 * {@link SwtAwtBridgeHost}, registered first
 * in the {@code SwtMultiViewer} so that every SWT viewer registered after it
 * (tasks T095 and T132-T136) wins over it for the types it renders. This is
 * the only place left where the preview touches AWT/Swing, and the toolkit
 * guard of task T121 keeps it in the allowlist as {@code migration:T143}.
 *
 * <p>
 * Threads, as in the legacy {@code FileProcessor} ({@code FileProcessor.java:117-143}):
 * the legacy viewers are built on the EDT and initialized in a thread of their
 * own; {@link #prepare} calls {@code MultiViewer.loadFile} in the Job thread of
 * the pipeline, never on the EDT nor on the SWT UI thread (the legacy viewers
 * decode there and update their Swing content themselves); loads are
 * serialized, and a load requested after another one supersedes it before it
 * starts. While it loads, the multi-viewer shows its blank page, so a
 * superseded item that the legacy viewers still draw never becomes visible.
 */
public final class LegacyPreviewFallbackViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyPreviewFallbackViewer.class);

    private static final long CONSTRUCTION_TIMEOUT_MS = 60_000;
    private static final long SNAPSHOT_TIMEOUT_MS = 10_000;

    private Display display;
    private SwtAwtBridgeHost bridge;
    private volatile MultiViewer multiViewer;
    private volatile boolean disposed;
    private final CountDownLatch constructed = new CountDownLatch(1);
    private final CountDownLatch initialized = new CountDownLatch(1);
    /** Serializes the legacy loads (legacy {@code FileProcessor} lock). */
    private final Object loadLock = new Object();
    /** Counts load and clear requests; a request supersedes the older ones. */
    private final AtomicLong requests = new AtomicLong();
    private volatile long loadedStamp = -1;

    private final HitNavigator navigator = new LegacyHitNavigator();

    @Override
    public String id() {
        return "legacy-preview"; //$NON-NLS-1$
    }

    /**
     * The legacy multi-viewer's support ({@code MultiViewer.isSupportedType}:
     * one of its viewers supports the type or a parent type). Waits for the
     * legacy viewers to be built, which the pipeline does in its Job.
     */
    @Override
    public boolean supports(String mediaType) {
        MultiViewer viewer = awaitConstructed();
        return viewer != null && mediaType != null && viewer.isSupportedType(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost host) {
        display = host.getDisplay();
        Composite area = new Composite(parent, SWT.NONE);
        area.setLayout(new FillLayout());
        bridge = new SwtAwtBridgeHost(area);
        ICaseSessionManager sessions = host.getService(ICaseSessionManager.class);
        SwingUtilities.invokeLater(() -> build(sessions));
        return area;
    }

    /** Builds the legacy viewers on the EDT, then initializes them off both UI threads. */
    private void build(ICaseSessionManager sessions) {
        MultiViewer viewer;
        try {
            viewer = new MultiViewer();
            RcpAttachmentSearcher attachments = new RcpAttachmentSearcher(sessions);
            // legacy relative order of these viewers (ViewerController.java:105-114);
            // the image and TIFF viewers are the SWT ones of task T132, and the
            // HTML viewer the SWT one of task T133: its legacy constructor made a
            // JFXPanel, which started JavaFX as soon as the preview was created,
            // whatever the type of the item (on GTK a second GTK loop that hangs
            // the UI thread, R7, step L2a of task T154)
            viewer.addViewer(new EmailViewer(attachments));
            viewer.addViewer(new IcePDFViewer());
        } catch (RuntimeException | LinkageError e) {
            LOGGER.error("Could not build the legacy preview viewers", e);
            constructed.countDown();
            initialized.countDown();
            return;
        }
        multiViewer = viewer;
        bridge.setContent(viewer.getPanel());
        constructed.countDown();
        Thread init = new Thread(() -> {
            try {
                // heavy legacy initialization, never on a UI thread (AbstractViewer.init)
                viewer.init();
            } catch (RuntimeException | LinkageError e) {
                LOGGER.error("Could not initialize the legacy preview viewers", e);
            } finally {
                initialized.countDown();
            }
        }, "legacy-preview-init"); //$NON-NLS-1$
        init.setDaemon(true);
        init.start();
    }

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        long request = requests.incrementAndGet();
        MultiViewer viewer = awaitInitialized(monitor);
        if (viewer == null) {
            throw new IllegalStateException("The legacy preview viewers are not available"); //$NON-NLS-1$
        }
        synchronized (loadLock) {
            if (monitor.isCanceled() || request != requests.get() || disposed) {
                throw new OperationCanceledException(); // superseded before it started
            }
            // legacy FileProcessor thread: the legacy viewers decode here
            viewer.loadFile(input.stream(), input.viewType(), input.highlightTerms());
            loadedStamp = input.stamp();
        }
    }

    @Override
    public void show(ViewerInput input) {
        Composite embedded = bridge == null ? null : bridge.getComposite();
        if (embedded == null || embedded.isDisposed()) {
            return;
        }
        // the embedded AWT frame repaints only on SWT resize events, and its
        // content changed while the page was hidden: a 1 px size bounce
        // delivers the resize (same technique as SwtAwtBridgeHost.setContent)
        embedded.getDisplay().asyncExec(() -> {
            if (embedded.isDisposed()) {
                return;
            }
            Point size = embedded.getSize();
            if (size.x > 1 && size.y > 1) {
                embedded.setSize(size.x, size.y - 1);
                embedded.setSize(size.x, size.y);
            }
        });
    }

    @Override
    public void clear() {
        long request = requests.incrementAndGet();
        MultiViewer viewer = multiViewer;
        if (viewer == null) {
            return;
        }
        Job job = Job.create("Clear the legacy preview", monitor -> { //$NON-NLS-1$
            synchronized (loadLock) {
                if (request == requests.get() && !disposed) {
                    try {
                        viewer.loadFile(null, null, null);
                        loadedStamp = -1;
                    } catch (RuntimeException e) {
                        LOGGER.warn("Could not clear the legacy preview", e);
                    }
                }
            }
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.schedule();
    }

    @Override
    public void dispose() {
        disposed = true;
        requests.incrementAndGet();
        MultiViewer viewer = multiViewer;
        multiViewer = null;
        if (viewer != null) {
            SwingUtilities.invokeLater(() -> {
                try {
                    viewer.dispose();
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not dispose the legacy preview viewers", e);
                }
            });
        }
    }

    @Override
    public HitNavigator hits() {
        return navigator;
    }

    @Override
    public boolean supportsSearchInViewer() {
        MultiViewer viewer = multiViewer;
        return viewer != null && viewer.isSearchSupported();
    }

    @Override
    public boolean hasToolbar() {
        MultiViewer viewer = multiViewer;
        return viewer != null && viewer.getToolbarSupported() == 1;
    }

    @Override
    public boolean isToolbarVisible() {
        MultiViewer viewer = multiViewer;
        return viewer != null && viewer.isToolbarVisible();
    }

    @Override
    public void setToolbarVisible(boolean visible) {
        MultiViewer viewer = multiViewer;
        if (viewer != null) {
            SwingUtilities.invokeLater(() -> viewer.setToolbarVisible(visible));
        }
    }

    /**
     * The image the legacy viewer copies ({@code copyScreen()}: the current
     * page of the PDF viewer, the visible panel otherwise), read back from the
     * AWT clipboard it writes to. Runs
     * the legacy copy on the EDT and waits for it at most
     * {@value #SNAPSHOT_TIMEOUT_MS} ms.
     */
    @Override
    public ImageData snapshot() {
        MultiViewer viewer = multiViewer;
        if (viewer == null || viewer.getCurrentViewer() == null) {
            return null;
        }
        CompletableFuture<BufferedImage> copy = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            try {
                copy.complete(legacyCopy(viewer));
            } catch (Exception | LinkageError e) {
                copy.completeExceptionally(e);
            }
        });
        try {
            BufferedImage image = copy.get(SNAPSHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return image == null ? null : toImageData(image);
        } catch (TimeoutException e) {
            LOGGER.warn("The legacy preview did not copy its image in {} ms", SNAPSHOT_TIMEOUT_MS);
        } catch (ExecutionException e) {
            LOGGER.warn("The legacy preview could not copy its image", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    /** EDT. */
    private static BufferedImage legacyCopy(MultiViewer viewer) throws Exception {
        AbstractViewer current = viewer.getCurrentViewer();
        if (current == null) {
            return null;
        }
        try {
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            current.copyScreen();
            Transferable contents = clipboard.getContents(null);
            if (contents != null && contents.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                BufferedImage image = toBuffered((Image) contents.getTransferData(DataFlavor.imageFlavor));
                if (image != null) {
                    return image;
                }
            }
        } catch (IllegalStateException e) {
            // another process holds the system clipboard: paint the panel instead
            LOGGER.debug("The legacy copy could not use the system clipboard", e);
        }
        // the clipboard could not be read back: paint the visible panel (legacy default copyScreen)
        JPanel panel = current.getPanel();
        if (panel.getWidth() <= 0 || panel.getHeight() <= 0) {
            return null;
        }
        BufferedImage image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            panel.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static BufferedImage toBuffered(Image image) {
        int width = image.getWidth(null);
        int height = image.getHeight(null);
        if (width <= 0 || height <= 0) {
            return null;
        }
        BufferedImage rgb = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = rgb.createGraphics();
        try {
            graphics.setColor(java.awt.Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.drawImage(image, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return rgb;
    }

    /** Opaque 24-bit image data, like the opaque image the legacy viewers copy. */
    private static ImageData toImageData(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        ImageData data = new ImageData(width, height, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                row[x] &= 0xFFFFFF;
            }
            data.setPixels(0, y, width, row, 0);
        }
        return data;
    }

    private MultiViewer awaitConstructed() {
        MultiViewer viewer = multiViewer;
        if (viewer != null || Display.getCurrent() != null) {
            return viewer; // never wait on the UI thread
        }
        try {
            constructed.await(CONSTRUCTION_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return multiViewer;
    }

    private MultiViewer awaitInitialized(IProgressMonitor monitor) throws InterruptedException {
        while (!initialized.await(100, TimeUnit.MILLISECONDS)) {
            if (monitor.isCanceled() || disposed) {
                throw new OperationCanceledException();
            }
        }
        return multiViewer;
    }

    // ------------------------------------------------------------------
    // probes (SWTBot)

    /** Stamp of the input the legacy viewers hold, or -1. Any thread. */
    public long loadedStamp() {
        return loadedStamp;
    }

    /** Whether the legacy viewers are built and initialized. Any thread. */
    public boolean isReady() {
        return multiViewer != null && initialized.getCount() == 0;
    }

    // ------------------------------------------------------------------

    /** Hit navigation and in-viewer search delegated to the legacy viewers, on the EDT. */
    private final class LegacyHitNavigator implements HitNavigator {

        @Override
        public int support() {
            MultiViewer viewer = multiViewer;
            return viewer == null ? SUPPORT_NONE : viewer.getHitsSupported();
        }

        @Override
        public void next(boolean forward) {
            MultiViewer viewer = multiViewer;
            if (viewer != null) {
                SwingUtilities.invokeLater(() -> viewer.scrollToNextHit(forward));
            }
        }

        @Override
        public void search(String term, SearchHits listener) {
            onCurrentViewer(current -> current.searchInViewer(term, updater(listener)));
        }

        @Override
        public void nextSearchHit(boolean forward, SearchHits listener) {
            onCurrentViewer(current -> current.scrollToNextHit(forward, true, updater(listener)));
        }

        private void onCurrentViewer(java.util.function.Consumer<AbstractViewer> action) {
            MultiViewer viewer = multiViewer;
            if (viewer == null) {
                return;
            }
            SwingUtilities.invokeLater(() -> {
                AbstractViewer current = viewer.getCurrentViewer();
                if (current != null) {
                    action.accept(current);
                }
            });
        }

        /** Legacy updater reporting on the SWT UI thread. */
        private HitsUpdater updater(SearchHits listener) {
            return (current, total) -> {
                if (display != null && !display.isDisposed()) {
                    display.asyncExec(() -> listener.update(current, total));
                }
            };
        }
    }
}
