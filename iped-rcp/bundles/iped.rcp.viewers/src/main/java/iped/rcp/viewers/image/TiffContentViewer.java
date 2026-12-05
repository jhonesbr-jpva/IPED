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
 * legacy {@code iped.viewers.TiffViewer}, for {@code image/tiff} and the types
 * under it. The image viewer's tools, a new page fitted to the width of the
 * panel, and the page navigation of the legacy toolbar — first, previous, the
 * page field, "/ N", next and last — shown only for a document of several
 * pages.
 *
 * <ul>
 * <li>each page is read through the ImageIO reader of the boundary
 * ({@link AwtPagedImage}), subsampled to about 1000 pixels, in a Job: the
 * first page in the load Job of the pipeline, the others in a Job of this
 * viewer, which opens the document for the read and closes it after, so no
 * reader outlives its Job;</li>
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

    /**
     * The document the last {@link #prepare} read: its page count and EXIF
     * orientation, for the input of {@code stamp}.
     */
    private record Document(long stamp, int pages, int orientation) {
    }

    /** One page read: the decoded page and the number of pages of the document. */
    record PageRead(ImageDecoder.Decoded page, int pages) {
    }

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

    private volatile Document preparedDocument;

    // UI thread state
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

    /** {@code image/tiff} only ({@code TiffViewer.isSupportedType}); the multi-viewer adds its subtypes. */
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

    /** Reads the first page and the page count of the document (load Job). */
    @Override
    protected ImageDecoder.Decoded decodeContent(ViewerInput input, IProgressMonitor monitor) {
        preparedDocument = null;
        IStreamSource source = input.stream();
        int tiffOrientation = orientationOf(source);
        PageRead first = readPage(source, 0, tiffOrientation);
        preparedDocument = new Document(input.stamp(), first.pages(), tiffOrientation);
        return first.page();
    }

    /** The EXIF orientation of the file ({@code TiffViewer.openContent}), or 0. */
    static int orientationOf(IStreamSource source) {
        try (InputStream in = new BufferedInputStream(source.getSeekableInputStream())) {
            return Math.max(0, AwtImages.orientation(in));
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Could not read the TIFF orientation: {}", e.toString());
            return 0;
        }
    }

    /**
     * Opens the document, reads page {@code index} (from 0) subsampled and
     * oriented, with the faces of the item on the first page, and closes it.
     * Off the UI thread; a failure yields no image (and no pages when the
     * document does not open).
     */
    static PageRead readPage(IStreamSource source, int index, int tiffOrientation) {
        AwtPagedImage document;
        try {
            document = AwtPagedImage.open(source.getSeekableInputStream());
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not open the TIFF document: {}", e.toString());
            return new PageRead(ImageDecoder.Decoded.NOTHING, 0);
        }
        try (document) {
            int pages = document.pageCount();
            if (index >= pages) {
                return new PageRead(ImageDecoder.Decoded.NOTHING, pages);
            }
            try {
                AwtPagedImage.Page page = document.readPage(index);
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
                return new PageRead(new ImageDecoder.Decoded(image, new ImageSize(page.width(), page.height()), faces,
                        ages, null), pages);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not read page {} of the TIFF document: {}", index + 1, e.toString());
                return new PageRead(ImageDecoder.Decoded.NOTHING, pages);
            }
        }
    }

    @Override
    public void show(ViewerInput input) {
        cancelPageJob();
        Document document = preparedDocument;
        preparedDocument = null;
        boolean current = document != null && document.stamp() == input.stamp();
        content = input.stream();
        pageCount = current ? document.pages() : 0;
        orientation = current ? document.orientation() : 0;
        currentPage = 1;
        super.show(input);
        updatePageControls();
    }

    @Override
    public void clear() {
        cancelPageJob();
        preparedDocument = null;
        content = null;
        pageCount = 0;
        currentPage = 0;
        super.clear();
        updatePageControls();
    }

    @Override
    public void dispose() {
        cancelPageJob();
        preparedDocument = null;
        content = null;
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
        if (!allowed || content == null || !hasShownImage()) {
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
                    invalidPageMessage(value, pageCount));
            return;
        }
        if (page > pageCount || page < 1 || content == null) {
            return;
        }
        displayPage(page);
    }

    /** The legacy message of a page field that is not a number ({@code TiffViewer.java:88-89}). */
    static String invalidPageMessage(String value, int pages) {
        return "<" + value + "> " + viewerText("TiffViewer.InvalidPage") + pages; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /** Reads and shows a page in a Job, keeping the rotation ({@code TiffViewer.displayPage}). UI thread. */
    private void displayPage(int page) {
        IStreamSource source = content;
        if (source == null) {
            return;
        }
        currentPage = page;
        updatePageControls();
        cancelPageJob();
        ImageRenderer.State state = pageState();
        int tiffOrientation = orientation;
        Set<String> terms = page == 1 ? highlightTerms() : Set.of();
        long gen = generation();
        long seq = ++pageSequence;
        Job job = Job.create("Read a page of the TIFF document", (IProgressMonitor monitor) -> { //$NON-NLS-1$
            if (monitor.isCanceled()) {
                return Status.CANCEL_STATUS;
            }
            ImageDecoder.Decoded decodedPage = readPage(source, page - 1, tiffOrientation).page();
            ImageRenderer.Rendered result = null;
            if (decodedPage.image() != null && !monitor.isCanceled()) {
                try {
                    result = ImageRenderer.render(decodedPage, state);
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not render page {} of the TIFF document: {}", page, e.toString());
                }
            }
            if (monitor.isCanceled()) {
                return Status.CANCEL_STATUS;
            }
            ImageRenderer.Rendered shown = result;
            runOnUi(() -> {
                if (gen == generation() && seq == pageSequence && source == content) {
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
