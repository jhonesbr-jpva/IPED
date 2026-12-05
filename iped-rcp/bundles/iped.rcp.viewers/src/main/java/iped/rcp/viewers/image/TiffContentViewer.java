package iped.rcp.viewers.image;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.RowData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.ToolBar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemReader;
import iped.io.IStreamSource;
import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.awt.AwtPagedImage;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.core.image.ImageSize;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * SWT TIFF viewer of the preview (task T132, inventory VW-27): the port of the
 * legacy {@code iped.viewers.TiffViewer}, for {@code image/tiff} only. The
 * image viewer's tools, a new page fitted to the width of the panel, and the
 * page navigation of the legacy toolbar — first, previous, the page field,
 * "/ N", next and last — shown only for a document of several pages.
 *
 * <ul>
 * <li>each page is read through the ImageIO reader of the boundary
 * ({@link AwtPagedImage}), subsampled to about 1000 pixels, in a Job;</li>
 * <li>the EXIF orientation of the file applies to every page, and the rotation
 * of the toolbar stays from page to page;</li>
 * <li>the faces of the item and of a similar-faces search are drawn on the
 * first page only;</li>
 * <li>a page number out of range is ignored; a text that is not a number shows
 * the legacy message ({@code TiffViewer.InvalidPage}).</li>
 * </ul>
 * Unlike the legacy viewer, the blur and gray filters of the preview apply to
 * the pages as they load, the rotation is applied once after a page change,
 * and the faces are scaled from the size of the page in the file.
 */
public class TiffContentViewer extends ImageContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(TiffContentViewer.class);

    /** Prefix of the SWTBot ids of the TIFF viewer widgets; the action name follows. */
    public static final String WIDGET_ID_PREFIX = "iped.rcp.viewers.tiff."; //$NON-NLS-1$

    public static final String FIRST_PAGE = "first-page"; //$NON-NLS-1$
    public static final String PREVIOUS_PAGE = "previous-page"; //$NON-NLS-1$
    public static final String NEXT_PAGE = "next-page"; //$NON-NLS-1$
    public static final String LAST_PAGE = "last-page"; //$NON-NLS-1$
    public static final String PAGE = "page"; //$NON-NLS-1$
    public static final String PAGES = "pages"; //$NON-NLS-1$

    private static final String TIFF = "image/tiff"; //$NON-NLS-1$

    /** Serializes the page reads of one viewer. */
    private final ISchedulingRule pageRule = new ISchedulingRule() {
        @Override
        public boolean contains(ISchedulingRule rule) {
            return rule == this;
        }

        @Override
        public boolean isConflicting(ISchedulingRule rule) {
            return rule == this;
        }
    };

    private final Object handoff = new Object();
    /** Document the last {@link #prepare} opened and no {@link #show} took yet. */
    private AwtPagedImage preparedDocument;
    private long preparedStamp = -1;
    private int preparedPages;
    private int preparedOrientation;

    // UI thread state
    private AwtPagedImage document;
    private IStreamSource content;
    private int pageCount;
    private int currentPage;
    private int orientation;
    private long pageSequence;
    private Job pageJob;

    private ToolBar navBefore;
    private Text pageText;
    private Label pagesLabel;
    private ToolBar navAfter;

    /** A TIFF viewer: new pages fitted to the width of the panel. */
    public TiffContentViewer() {
        super(ImageCanvas.FIT_WIDTH);
    }

    @Override
    public String id() {
        return "tiff"; //$NON-NLS-1$
    }

    /** {@code image/tiff} only ({@code TiffViewer.isSupportedType}). */
    @Override
    public boolean supports(String mediaType) {
        return TIFF.equals(mediaType);
    }

    @Override
    protected String widgetIdPrefix() {
        return WIDGET_ID_PREFIX;
    }

    // ------------------------------------------------------------------
    // page navigation widgets (TiffViewer constructor)

    @Override
    protected void createExtraToolbar(Composite row) {
        navBefore = new ToolBar(row, SWT.FLAT | SWT.HORIZONTAL);
        button(navBefore, FIRST_PAGE, SWT.PUSH, () -> goTo(1, currentPage != 1));
        button(navBefore, PREVIOUS_PAGE, SWT.PUSH, () -> goTo(currentPage - 1, currentPage > 1));

        pageText = new Text(row, SWT.SINGLE | SWT.BORDER | SWT.RIGHT);
        pageText.setToolTipText(viewerText("TiffViewer.Page")); //$NON-NLS-1$
        pageText.setLayoutData(new RowData(28, SWT.DEFAULT));
        pageText.setData(AbstractViewerPart.SWTBOT_KEY, widgetId(PAGE));
        pageText.addListener(SWT.DefaultSelection, event -> pageEntered());

        pagesLabel = new Label(row, SWT.NONE);
        pagesLabel.setText(" / "); //$NON-NLS-1$
        pagesLabel.setLayoutData(new RowData(36, SWT.DEFAULT));
        pagesLabel.setData(AbstractViewerPart.SWTBOT_KEY, widgetId(PAGES));

        navAfter = new ToolBar(row, SWT.FLAT | SWT.HORIZONTAL);
        button(navAfter, NEXT_PAGE, SWT.PUSH, () -> goTo(currentPage + 1, currentPage < pageCount));
        button(navAfter, LAST_PAGE, SWT.PUSH, () -> goTo(pageCount, currentPage != pageCount));
        separator(navAfter);
        updatePageControls();
    }

    private void updatePageControls() {
        boolean several = pageCount > 1;
        for (Control widget : new Control[] { navBefore, pageText, pagesLabel, navAfter }) {
            if (widget != null && !widget.isDisposed()) {
                setVisible(widget, several);
            }
        }
        if (pageText != null && !pageText.isDisposed()) {
            pageText.setText(content == null ? "" : String.valueOf(currentPage)); //$NON-NLS-1$
            pagesLabel.setText(" / " + (content == null ? "" : String.valueOf(pageCount))); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    // ------------------------------------------------------------------
    // loading

    /** Opens the document and decodes its first page (load Job). */
    @Override
    protected ImageDecoder.Decoded decodeContent(ViewerInput input, IProgressMonitor monitor) {
        closePrepared();
        IStreamSource source = input.stream();
        AwtPagedImage opened = null;
        int pages = 0;
        int tiffOrientation = 0;
        ImageDecoder.Decoded first = ImageDecoder.Decoded.NOTHING;
        try {
            opened = AwtPagedImage.open(source.getSeekableInputStream());
            pages = opened.pageCount();
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not open the TIFF document: {}", e.toString());
        }
        try (InputStream in = new BufferedInputStream(source.getSeekableInputStream())) {
            tiffOrientation = AwtImages.orientation(in);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read the TIFF orientation: {}", e.toString());
        }
        if (opened != null && pages > 0) {
            first = readPage(opened, 0, tiffOrientation, source);
        }
        synchronized (handoff) {
            preparedDocument = opened;
            preparedStamp = input.stamp();
            preparedPages = pages;
            preparedOrientation = tiffOrientation;
        }
        return first;
    }

    /**
     * Reads one page: subsampled, oriented, with the faces of the item on the
     * first page. Off the UI thread; a failure yields no image.
     */
    private static ImageDecoder.Decoded readPage(AwtPagedImage doc, int index, int tiffOrientation,
            IStreamSource source) {
        try {
            AwtPagedImage.Page page = doc.readPage(index);
            ArgbImage image = page.image();
            if (tiffOrientation > 0) {
                image = AwtImages.applyOrientation(image, tiffOrientation);
            }
            List<String> faces = List.of();
            List<String> ages = List.of();
            if (index == 0 && source instanceof IItemReader item) {
                faces = ImageDecoder.faceLocations(item);
                ages = ImageDecoder.faceAgeLabels(item);
            }
            return new ImageDecoder.Decoded(image, new ImageSize(page.width(), page.height()), faces, ages, null);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read page {} of the TIFF document: {}", index + 1, e.toString());
            return ImageDecoder.Decoded.NOTHING;
        }
    }

    @Override
    public void show(ViewerInput input) {
        cancelPageJob();
        AwtPagedImage taken = null;
        int pages = 0;
        int tiffOrientation = 0;
        synchronized (handoff) {
            if (preparedStamp == input.stamp()) {
                taken = preparedDocument;
                pages = preparedPages;
                tiffOrientation = preparedOrientation;
                preparedDocument = null;
                preparedStamp = -1;
            }
        }
        closeDocument();
        document = taken;
        content = input.stream();
        pageCount = pages;
        currentPage = 1;
        orientation = tiffOrientation;
        super.show(input);
        updatePageControls();
    }

    @Override
    public void clear() {
        cancelPageJob();
        closeDocument();
        closePrepared();
        content = null;
        pageCount = 0;
        currentPage = 0;
        super.clear();
        updatePageControls();
    }

    @Override
    public void dispose() {
        cancelPageJob();
        closeDocument();
        closePrepared();
        super.dispose();
    }

    /** The row shows as soon as there is a document, even when a page fails ({@code TiffViewer.loadFile}). */
    @Override
    protected boolean hasToolbarContent() {
        return content != null;
    }

    // ------------------------------------------------------------------
    // navigation

    private void goTo(int page, boolean allowed) {
        // legacy: no tool acts without an image
        if (!allowed || document == null || !hasShownImage()) {
            return;
        }
        displayPage(page);
    }

    /** The page field: a number in range shows that page; text that is not a number shows the legacy message. */
    private void pageEntered() {
        String value = pageText.getText().trim();
        int page;
        try {
            page = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            MessageDialog.openInformation(pageText.getShell(), viewerText("TiffViewer.Page").trim(), //$NON-NLS-1$
                    "<" + value + "> " + viewerText("TiffViewer.InvalidPage") + pageCount); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            return;
        }
        if (page > pageCount || page < 1 || document == null) {
            return;
        }
        displayPage(page);
    }

    /** Reads and shows a page in a Job, keeping the rotation ({@code TiffViewer.displayPage}). UI thread. */
    private void displayPage(int page) {
        AwtPagedImage doc = document;
        if (doc == null) {
            return;
        }
        currentPage = page;
        updatePageControls();
        cancelPageJob();
        RenderState state = pageState();
        IStreamSource source = content;
        int tiffOrientation = orientation;
        Set<String> terms = page == 1 ? highlightTerms() : Set.of();
        long gen = generation();
        long seq = ++pageSequence;
        Job job = Job.create("Read a page of the TIFF document", (IProgressMonitor monitor) -> { //$NON-NLS-1$
            ImageDecoder.Decoded decodedPage = readPage(doc, page - 1, tiffOrientation, source);
            Rendered result = null;
            if (decodedPage.image() != null && !monitor.isCanceled()) {
                try {
                    result = render(decodedPage, state);
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not render page {} of the TIFF document: {}", page, e.toString());
                }
            }
            if (monitor.isCanceled()) {
                return Status.CANCEL_STATUS;
            }
            Rendered shown = result;
            runOnUi(() -> {
                if (gen == generation() && seq == pageSequence && doc == document) {
                    showPage(decodedPage, shown, terms);
                    updatePageControls();
                }
            });
            return Status.OK_STATUS;
        });
        job.setSystem(true);
        job.setPriority(Job.INTERACTIVE);
        job.setRule(pageRule);
        pageJob = job;
        job.schedule();
    }

    private void cancelPageJob() {
        Job job = pageJob;
        pageJob = null;
        if (job != null) {
            job.cancel();
        }
    }

    private void closeDocument() {
        AwtPagedImage doc = document;
        document = null;
        if (doc != null) {
            doc.close();
        }
    }

    private void closePrepared() {
        AwtPagedImage doc;
        synchronized (handoff) {
            doc = preparedDocument;
            preparedDocument = null;
            preparedStamp = -1;
        }
        if (doc != null) {
            doc.close();
        }
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** Number of pages of the shown document. */
    public final int pageCount() {
        return pageCount;
    }

    /** The shown page, from 1. */
    public final int currentPage() {
        return currentPage;
    }

    /** Whether a page read is pending. */
    public final boolean isReadingPage() {
        Job job = pageJob;
        return job != null && job.getState() != Job.NONE;
    }
}
