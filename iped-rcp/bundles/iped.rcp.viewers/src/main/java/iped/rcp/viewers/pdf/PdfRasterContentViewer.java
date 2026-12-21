package iped.rcp.viewers.pdf;

import java.io.IOException;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.awt.AwtPdfPages;
import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.common.ExternalOpenUi;
import iped.rcp.views.common.SwtImageData;

/**
 * The degraded mode of the PDF viewer of the preview (task T136, inventory
 * VW-07 and VW-10; user decisions DS-01 (a) and DS-03 (a) of 2026-12-08;
 * divergences DV-82 and DV-85): the first page of the document rendered by
 * PDFBox ({@link AwtPdfPages}, the headless boundary of the RCP) on a
 * {@link Canvas}, under a localized notice, with "Open externally" (the legacy
 * key {@code HtmlViewer.OpenExternally}). {@link PdfJsContentViewer} shows it
 * when the system has no web engine (the notice {@code RcpWeb.RuntimeMissing}
 * of every web part, or, since task T262, {@code RcpWeb.DataFolderInUse} when
 * another UI uses the data folder of the engine with other options: the
 * notice of the degraded surface) or when pdf.js does not run in the engine
 * (the notice {@value #ENGINE_FAILED_KEY}). A document PDFBox cannot read
 * shows the legacy message {@code PDFViewer.OpenError} instead of the page.
 *
 * <p>
 * Threads, as the SPI asks: {@link #prepare} renders in the load Job;
 * {@link #show} installs the image on the UI thread.
 */
public final class PdfRasterContentViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(PdfRasterContentViewer.class);

    /** SWTBot widget id key. */
    static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    /** SWTBot id of the notice. */
    public static final String NOTICE_ID = "iped.rcp.viewers.pdf.raster.notice"; //$NON-NLS-1$
    /** SWTBot id of the canvas of the page. */
    public static final String PAGE_ID = "iped.rcp.viewers.pdf.raster.page"; //$NON-NLS-1$
    /** SWTBot id of the "Open externally" button. */
    public static final String OPEN_ID = "iped.rcp.viewers.pdf.raster.open"; //$NON-NLS-1$

    /** Notice when the system has no web engine (the one of every web part, task T128). */
    public static final String RUNTIME_MISSING_KEY = "RcpWeb.RuntimeMissing"; //$NON-NLS-1$
    /** Notice when pdf.js does not run in the engine of the system. */
    public static final String ENGINE_FAILED_KEY = "RcpPdf.EngineFailed"; //$NON-NLS-1$

    /** Longest side of the rendered page, in pixels. */
    static final int MAX_PIXELS = 2000;
    /** Largest scale of the rendered page (2: the scale of the legacy "copy viewer image"). */
    static final float MAX_SCALE = 2f;

    private Display display;
    private Composite area;
    private Label notice;
    private Canvas page;
    private Button open;
    private String noticeKey = RUNTIME_MISSING_KEY;
    /** What the last {@link #prepare} made, for the {@link #show} of the same stamp. */
    private volatile Prepared prepared;
    private ViewerInput shown;
    private ImageData shownData;
    private Image image;
    private String message;

    /** What {@link #prepare} made: the page, or the message of a document that cannot be read. */
    record Prepared(long stamp, ImageData page, int pageCount, String error) {
    }

    @Override
    public String id() {
        return "pdf-raster"; //$NON-NLS-1$
    }

    @Override
    public boolean supports(String mediaType) {
        return PdfJsContentViewer.TYPE.equals(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost host) {
        display = host.getDisplay();
        area = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(2, false);
        layout.marginWidth = 6;
        layout.marginHeight = 6;
        area.setLayout(layout);

        Label icon = new Label(area, SWT.NONE);
        // a system image of the display: never disposed here
        icon.setImage(display.getSystemImage(SWT.ICON_WARNING));
        icon.setLayoutData(new GridData(SWT.BEGINNING, SWT.BEGINNING, false, false));

        notice = new Label(area, SWT.WRAP);
        notice.setText(Messages.getString(noticeKey));
        notice.setData(SWTBOT_KEY, NOTICE_ID);
        GridData noticeData = new GridData(SWT.FILL, SWT.BEGINNING, true, false);
        noticeData.widthHint = 200;
        notice.setLayoutData(noticeData);

        page = new Canvas(area, SWT.DOUBLE_BUFFERED | SWT.BORDER);
        page.setData(SWTBOT_KEY, PAGE_ID);
        page.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 2, 1));
        page.addListener(SWT.Paint, this::paint);
        page.addListener(SWT.Resize, event -> page.redraw());

        open = new Button(area, SWT.PUSH);
        open.setText(Messages.getString(PdfJsContentViewer.VIEWER_BUNDLE, PdfJsContentViewer.OPEN_EXTERNALLY_KEY));
        open.setData(SWTBOT_KEY, OPEN_ID);
        open.setEnabled(false);
        open.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false, 2, 1));
        open.addListener(SWT.Selection, event -> openExternally());
        area.addListener(SWT.Dispose, event -> disposeImage());
        return area;
    }

    /**
     * The notice of the mode ({@link #RUNTIME_MISSING_KEY}, the
     * {@code RcpWeb.DataFolderInUse} of a data folder another UI uses with
     * other options, task T262, or {@link #ENGINE_FAILED_KEY}). UI thread.
     */
    void setNotice(String key) {
        noticeKey = key;
        if (notice != null && !notice.isDisposed()) {
            notice.setText(Messages.getString(key));
            area.layout(true, true);
        }
    }

    /**
     * Renders the first page. Besides the load Job of the multi-viewer, the
     * PDF viewer calls it from a Job of its own when the page reports that
     * pdf.js does not run: a render of an older stamp finishing late never
     * replaces the one of a newer stamp ({@link #offer}).
     */
    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        checkCanceled(monitor);
        if (input.stream() == null) {
            offer(new Prepared(input.stamp(), null, 0, null));
            return;
        }
        Prepared result;
        try {
            AwtPdfPages.RenderedPage first = AwtPdfPages.firstPage(input.stream(), MAX_PIXELS, MAX_SCALE);
            if (first == null) {
                result = new Prepared(input.stamp(), null, 0, openError());
            } else {
                result = new Prepared(input.stamp(), SwtImageData.toImageData(first.image()), first.pageCount(),
                        null);
            }
        } catch (IOException | RuntimeException e) {
            // legacy IcePDFViewer: an invalid document shows PDFViewer.OpenError
            LOGGER.info("The first page of {} could not be rendered: {}", input.name(), e.toString()); //$NON-NLS-1$
            result = new Prepared(input.stamp(), null, 0, openError());
        }
        checkCanceled(monitor);
        offer(result);
    }

    /** Keeps {@code result} unless a render of a newer stamp is already waiting for its {@link #show}. */
    private synchronized void offer(Prepared result) {
        Prepared waiting = prepared;
        if (waiting == null || waiting.stamp() <= result.stamp()) {
            prepared = result;
        }
    }

    @Override
    public void show(ViewerInput input) {
        Prepared ready = take(input.stamp());
        if (ready == null || area == null || area.isDisposed()) {
            // nothing rendered for this input (a render of a newer stamp may still wait for its show)
            showNothing();
            return;
        }
        shown = input;
        disposeImage();
        shownData = ready.page();
        message = ready.error();
        if (shownData != null) {
            image = new Image(display, shownData);
        }
        open.setEnabled(input.stream() != null);
        page.redraw();
    }

    /** The render waiting for {@code stamp}, taken; {@code null} when there is none for it. */
    private synchronized Prepared take(long stamp) {
        Prepared waiting = prepared;
        if (waiting == null || waiting.stamp() != stamp) {
            return null;
        }
        prepared = null;
        return waiting;
    }

    @Override
    public void clear() {
        synchronized (this) {
            prepared = null;
        }
        showNothing();
    }

    /** Drops the page shown, keeping what waits for a {@link #show}. UI thread. */
    private void showNothing() {
        shown = null;
        shownData = null;
        message = null;
        disposeImage();
        if (open != null && !open.isDisposed()) {
            open.setEnabled(false);
        }
        if (page != null && !page.isDisposed()) {
            page.redraw();
        }
    }

    @Override
    public void dispose() {
        synchronized (this) {
            prepared = null;
        }
        shown = null;
        disposeImage();
    }

    /** The rendered first page ("copy viewer image"), or {@code null}. */
    @Override
    public ImageData snapshot() {
        return shownData;
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** The input shown, or {@code null}. */
    public ViewerInput shownInput() {
        return shown;
    }

    /** The page shown, or {@code null}. */
    public ImageData shownPage() {
        return shownData;
    }

    /** The message shown instead of a page, or {@code null}. */
    public String shownMessage() {
        return message;
    }

    /** The notice shown above the page. */
    public String noticeText() {
        return notice == null || notice.isDisposed() ? null : notice.getText();
    }

    // ------------------------------------------------------------------

    private void paint(Event event) {
        GC gc = event.gc;
        Rectangle client = page.getClientArea();
        gc.setBackground(display.getSystemColor(SWT.COLOR_WIDGET_BACKGROUND));
        gc.fillRectangle(client);
        if (image != null && !image.isDisposed()) {
            Rectangle bounds = image.getBounds();
            double scale = Math.min(1d, Math.min((double) client.width / bounds.width,
                    (double) client.height / bounds.height));
            int width = Math.max(1, (int) Math.round(bounds.width * scale));
            int height = Math.max(1, (int) Math.round(bounds.height * scale));
            int x = client.x + Math.max(0, (client.width - width) / 2);
            gc.setInterpolation(SWT.HIGH);
            gc.drawImage(image, 0, 0, bounds.width, bounds.height, x, client.y, width, height);
        } else if (message != null) {
            gc.setForeground(display.getSystemColor(SWT.COLOR_WIDGET_FOREGROUND));
            Point extent = gc.textExtent(message);
            gc.drawText(message, client.x + Math.max(0, (client.width - extent.x) / 2), client.y + 12, true);
        }
    }

    private void openExternally() {
        ViewerInput input = shown;
        if (input == null || input.stream() == null || area == null || area.isDisposed()) {
            return;
        }
        String name = input.name() == null || input.name().isBlank() ? "document.pdf" : input.name(); //$NON-NLS-1$
        ExternalOpenUi.openAttachment(area.getShell(), name, input.stream());
    }

    private void disposeImage() {
        if (image != null) {
            image.dispose();
            image = null;
        }
    }

    /** The legacy message of a PDF that cannot be opened. */
    static String openError() {
        return Messages.getString(PdfJsContentViewer.VIEWER_BUNDLE, PdfJsContentViewer.OPEN_ERROR_KEY);
    }

    private static void checkCanceled(IProgressMonitor monitor) {
        if (monitor != null && monitor.isCanceled()) {
            throw new OperationCanceledException();
        }
    }
}
