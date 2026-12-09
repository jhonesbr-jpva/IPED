package iped.rcp.views.filters;

import java.io.IOException;
import java.util.function.Consumer;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.accessibility.AccessibleAdapter;
import org.eclipse.swt.accessibility.AccessibleEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.filters.SimilarityReference;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.common.SwtImageData;

/**
 * The control of an active similar images or similar faces filter in the
 * filters panel, after "Clear" (task T199, inventory SI-06): the legacy
 * {@code SimilarImagesFilterPanel} and {@code SimilarFacesFilterPanel} of the
 * top bar of the window ({@code App.java:578-582,587-588}), drawn on an SWT
 * {@link Canvas} of {@value SimilarityFilterGeometry#WIDTH} x
 * {@value SimilarityFilterGeometry#HEIGHT} as the legacy paints them
 * ({@link SimilarityFilterGeometry}): the thumbnail of the reference on a light
 * rounded rectangle with a red outline, and an "x" right of it.
 *
 * <ul>
 * <li>It follows the filter of its slot ({@link #follow}, called on every
 * change of the filters, from any thread): shown with the reference of a new
 * search ({@link SimilarityFilters#similarityReference}), hidden as soon as
 * the slot is cleared, whatever clears it ("Clear", the close of the case, a
 * search whose case was switched).</li>
 * <li>The thumbnail of the reference — the stored one of an item of the case,
 * or the JPEG an external search made of its file (task T107) — is decoded in
 * a Job through the headless boundary ({@link AwtImages}, task T122); the SWT
 * image and colors are disposed with the control.</li>
 * <li>The tips are the legacy ones ({@link SimilarityReference#referenceTip}
 * over the thumbnail, {@link SimilarityReference#removeTip} from its right
 * edge on).</li>
 * <li>A click on the control, as on the legacy panel, which clears the filter
 * wherever it is clicked, hands the slot to the clear action: the legacy
 * {@code SimilarImagesFilterActions.clear(true)}.</li>
 * </ul>
 * The canvas keeps the reference it shows and the size of its thumbnail in
 * its data ({@link #REFERENCE_KEY}, {@link #THUMBNAIL_KEY}), for the SWTBot
 * tests.
 */
public final class SimilarityFilterControl {

    /** SWTBot id of the control of the similar images filter. */
    public static final String IMAGES_WIDGET_ID = "iped.rcp.views.filters.similarimages";

    /** SWTBot id of the control of the similar faces filter. */
    public static final String FACES_WIDGET_ID = "iped.rcp.views.filters.similarfaces";

    /** Data key of the canvas: the {@link SimilarityReference} shown; absent while the control is hidden. */
    public static final String REFERENCE_KEY = "iped.rcp.views.filters.similarity.reference";

    /**
     * Data key of the canvas: the width and height ({@code int[]}) of the
     * thumbnail shown, as the control lays it out
     * ({@link SimilarityFilterGeometry#of}); absent without one.
     */
    public static final String THUMBNAIL_KEY = "iped.rcp.views.filters.similarity.thumbnail";

    private static final Logger LOGGER = LoggerFactory.getLogger(SimilarityFilterControl.class);

    /** Name of the system Job that decodes a thumbnail (not shown to the user). */
    private static final String DECODE_JOB = "similarity-filter-thumbnail";

    private final String slot;
    private final FilterStateService filterState;
    private final UISynchronize uiSync;
    private final Canvas canvas;
    // the legacy colors: the background of the rounded rectangle, its outline and the "x"
    private final Color background;
    private final Color outline;
    private final Color cross;

    /** The reference shown, {@code null} while hidden (UI thread). */
    private SimilarityReference shown;
    /** The thumbnail shown, or {@code null} (UI thread). */
    private Image image;
    /** The mouse button pressed on the control, until it goes up; 0 for none (UI thread). */
    private int pressedButton;

    /** The reference the last change of the filters asked for (guarded by {@code this}). */
    private SimilarityReference requested;
    /** The number of the last request; a request that is no longer the last shows nothing (guarded by {@code this}). */
    private long ticket;

    /**
     * Creates the control, hidden, in {@code parent}, whose layout is a
     * {@code GridLayout}.
     *
     * @param slot    {@link FilterStateService#SIMILAR_IMAGES} or
     *                {@link FilterStateService#SIMILAR_FACES}
     * @param onClear what a click on the control does with its slot
     */
    public SimilarityFilterControl(Composite parent, String slot, FilterStateService filterState,
            UISynchronize uiSync, Consumer<String> onClear) {
        this.slot = slot;
        this.filterState = filterState;
        this.uiSync = uiSync;
        canvas = new Canvas(parent, SWT.DOUBLE_BUFFERED | SWT.NO_FOCUS);
        canvas.setData(SearchBarPart.SWTBOT_KEY,
                FilterStateService.SIMILAR_FACES.equals(slot) ? FACES_WIDGET_ID : IMAGES_WIDGET_ID);
        GridData layout = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        layout.widthHint = SimilarityFilterGeometry.WIDTH;
        layout.heightHint = SimilarityFilterGeometry.HEIGHT;
        layout.exclude = true;
        canvas.setLayoutData(layout);
        canvas.setVisible(false);

        background = new Color(canvas.getDisplay(), 245, 245, 245);
        outline = new Color(canvas.getDisplay(), 255, 0, 0);
        cross = new Color(canvas.getDisplay(), 64, 64, 64);

        canvas.addListener(SWT.Paint, this::paint);
        canvas.addListener(SWT.MouseMove, event -> showTip(event.x));
        canvas.addListener(SWT.MouseDown, event -> pressedButton = event.button);
        canvas.addListener(SWT.MouseUp, event -> {
            int pressed = pressedButton;
            pressedButton = 0;
            // legacy mouseClicked: a click anywhere on the panel clears its filter
            if (pressed != 0 && pressed == event.button && shown != null
                    && canvas.getClientArea().contains(event.x, event.y)) {
                onClear.accept(slot);
            }
        });
        canvas.getAccessible().addAccessibleListener(new AccessibleAdapter() {
            @Override
            public void getName(AccessibleEvent event) {
                SimilarityReference reference = shown;
                if (reference != null) {
                    event.result = reference.referenceTip();
                }
            }

            @Override
            public void getHelp(AccessibleEvent event) {
                SimilarityReference reference = shown;
                if (reference != null) {
                    event.result = reference.removeTip();
                }
            }
        });
        canvas.addListener(SWT.Dispose, event -> {
            disposeImage();
            background.dispose();
            outline.dispose();
            cross.dispose();
        });
    }

    /**
     * Follows the filter of the slot after a change of the filters: a new
     * reference is shown once its thumbnail is decoded, no reference hides
     * the control, the same reference — also an item of the case found again
     * by a near-live reload (task T196) — changes nothing. Any thread; of two
     * changes, the later one decides what is shown.
     */
    public void follow() {
        SimilarityReference now;
        long mine;
        synchronized (this) {
            now = SimilarityFilters.similarityReference(filterState, slot);
            boolean same = now == null ? requested == null : now.sameAs(requested);
            requested = now;
            if (same) {
                return;
            }
            mine = ++ticket;
        }
        if (now == null) {
            uiSync.asyncExec(() -> show(mine, null, null));
            return;
        }
        Job decode = Job.create(DECODE_JOB, (IProgressMonitor monitor) -> {
            ImageData thumbnail = isCurrent(mine) ? decode(now) : null;
            uiSync.asyncExec(() -> show(mine, now, thumbnail));
            return Status.OK_STATUS;
        });
        decode.setSystem(true);
        decode.schedule();
    }

    /** The canvas of the control. */
    public Canvas getCanvas() {
        return canvas;
    }

    private synchronized boolean isCurrent(long request) {
        return request == ticket;
    }

    /**
     * The thumbnail of {@code reference} as SWT image data, decoded through
     * the headless boundary as the legacy panel decodes it
     * ({@code ImageIO.read} of {@code getThumb()}); {@code null} without a
     * thumbnail or when it does not decode. Worker thread.
     */
    private static ImageData decode(SimilarityReference reference) {
        byte[] thumbnail = reference.thumbnail();
        if (thumbnail == null || thumbnail.length == 0) {
            return null;
        }
        try {
            ArgbImage decoded = AwtImages.decode(thumbnail);
            return decoded == null ? null : SwtImageData.toImageData(decoded);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not decode the thumbnail of the similarity reference {}: {}", reference.name(),
                    e.toString());
            return null;
        }
    }

    /**
     * Shows {@code reference} with {@code thumbnail}, or hides the control
     * when {@code reference} is {@code null}, unless a later change of the
     * filters asked for something else meanwhile. UI thread.
     */
    private void show(long request, SimilarityReference reference, ImageData thumbnail) {
        if (canvas.isDisposed() || !isCurrent(request)) {
            return;
        }
        disposeImage();
        if (reference != null && thumbnail != null) {
            image = new Image(canvas.getDisplay(), thumbnail);
        }
        shown = reference;
        boolean visible = reference != null;
        Rectangle bounds = image == null ? null : image.getBounds();
        canvas.setData(REFERENCE_KEY, reference);
        canvas.setData(THUMBNAIL_KEY, bounds == null ? null : new int[] { bounds.width, bounds.height });
        canvas.setToolTipText(reference == null ? null : reference.referenceTip());
        ((GridData) canvas.getLayoutData()).exclude = !visible;
        canvas.setVisible(visible);
        canvas.redraw();
        canvas.requestLayout();
        LOGGER.debug("Similarity filter control of slot {}: {}", slot,
                reference == null ? "hidden" : "shows " + reference.name());
    }

    private void disposeImage() {
        if (image != null) {
            image.dispose();
            image = null;
        }
    }

    /** Where the parts of the control go now. UI thread. */
    private SimilarityFilterGeometry.Placement placement() {
        Rectangle area = canvas.getClientArea();
        Rectangle bounds = image == null ? null : image.getBounds();
        return SimilarityFilterGeometry.of(area.width, area.height, bounds == null ? 0 : bounds.width,
                bounds == null ? 0 : bounds.height);
    }

    /**
     * The tip at {@code x}, as the legacy {@code mouseMoved}: the one of the
     * reference over the thumbnail, the one of the "x" from its right edge on.
     */
    private void showTip(int x) {
        SimilarityReference reference = shown;
        if (reference == null) {
            return;
        }
        String tip = placement().onReference(x) ? reference.referenceTip() : reference.removeTip();
        if (!tip.equals(canvas.getToolTipText())) {
            canvas.setToolTipText(tip);
        }
    }

    /**
     * Paints the control as the legacy {@code paintComponent}: the rounded
     * rectangle filled light, the thumbnail clipped to it, the red outline and
     * the dark gray "x". Without a thumbnail the legacy paints nothing; here
     * the rectangle, the outline and the "x" are painted (inventory divergence
     * DV-113).
     */
    private void paint(Event event) {
        if (shown == null) {
            return;
        }
        GC gc = event.gc;
        Rectangle area = canvas.getClientArea();
        SimilarityFilterGeometry.Placement placement = placement();
        int inset = SimilarityFilterGeometry.INSET;
        int width = area.width - 2 * inset - 1;
        int height = area.height - 2 * inset;
        int arc = SimilarityFilterGeometry.ARC;
        gc.setAntialias(SWT.ON);
        gc.setInterpolation(SWT.HIGH);
        gc.setBackground(background);
        gc.fillRoundRectangle(inset, inset, width, height, arc, arc);
        if (image != null && placement.imageWidth() > 0 && placement.imageHeight() > 0) {
            Rectangle bounds = image.getBounds();
            gc.setClipping(inset, inset, width, height);
            gc.drawImage(image, 0, 0, bounds.width, bounds.height, placement.imageX(), placement.imageY(),
                    placement.imageWidth(), placement.imageHeight());
            gc.setClipping((Rectangle) null);
        }
        gc.setLineWidth(SimilarityFilterGeometry.OUTLINE_WIDTH);
        gc.setLineCap(SWT.CAP_ROUND);
        gc.setLineJoin(SWT.JOIN_ROUND);
        gc.setForeground(outline);
        gc.drawRoundRectangle(inset, inset, width, height, arc, arc);
        gc.setLineWidth(1);
        gc.setLineCap(SWT.CAP_SQUARE);
        gc.setLineJoin(SWT.JOIN_BEVEL);
        gc.setForeground(cross);
        int x = placement.closeX();
        int y = placement.closeY();
        int size = SimilarityFilterGeometry.CLOSE_SIZE;
        gc.drawLine(x - size, y - size, x + size, y + size);
        gc.drawLine(x + size, y - size, x - size, y + size);
    }
}
