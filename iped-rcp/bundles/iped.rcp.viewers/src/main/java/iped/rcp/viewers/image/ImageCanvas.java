package iped.rcp.viewers.image;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.ScrollBar;

/**
 * Zoomable image panel of the SWT image viewers (task T132, inventory VW-03): a
 * double-buffered {@link Canvas} with scroll bars, the port of the legacy
 * {@code ImageViewPanel} ({@code ImageViewPanel.java:112-298}).
 *
 * <ul>
 * <li>a new image is fitted to the panel (whole image, or its width for the
 * TIFF viewer), at most at twice its size;</li>
 * <li>zoom from 0.1 to 10: left click zooms in by 1.25 at the pointer, right
 * click zooms out, the wheel zooms by {@code 1 - rotation / 5}, and the zoom
 * buttons of the toolbar by 1.2 around the center of the visible area; a press
 * of either button that moves more than 2 points before its release is no
 * click, as AWT reports no {@code mouseClicked} after a drag;</li>
 * <li>dragging with the left button moves the image;</li>
 * <li>"fit to window" and "fit to width" without the limit (fit to width also
 * scrolls back to the top-left corner).</li>
 * </ul>
 * The image is drawn centered when it is smaller than the panel, with
 * {@code GC.setInterpolation(SWT.HIGH)} (the legacy panel drew with bilinear
 * interpolation), and an {@link Overlay} draws over it.
 *
 * <p>
 * The canvas owns the image it shows and disposes it when it is replaced or
 * the canvas is disposed. UI thread only.
 */
public final class ImageCanvas extends Canvas {

    /** Draws over the shown image. */
    public interface Overlay {
        /**
         * Paints over the image, whose pixel (0, 0) is at ({@code dx}, {@code dy})
         * and which is scaled by {@code zoom}.
         */
        void paint(GC gc, double zoom, double dx, double dy);
    }

    /** Fit of a new image: the whole image ({@code ImageViewer}). */
    public static final int FIT_WINDOW = 0;
    /** Fit of a new image: its width ({@code TiffViewer}). */
    public static final int FIT_WIDTH = 1;

    static final double MIN_ZOOM = 0.1;
    static final double MAX_ZOOM = 10;
    /** Limit of the fit of a new image. */
    static final double NEW_IMAGE_FIT_LIMIT = 2;
    static final double CLICK_ZOOM = 1.25;
    /** Margin the legacy fit kept around the image, in points. */
    private static final int FIT_MARGIN = 10;
    /** A press and release farther apart than this is a drag, not a click. */
    private static final int CLICK_SLOP = 2;

    private final int initialFitMode;
    private Image image;
    private int imageWidth;
    private int imageHeight;
    private double zoom = 1;
    private Overlay overlay;

    /** Where the tracked press (left or right button) started; null when none. */
    private Point dragStart;
    private Point dragLast;
    private boolean dragged;
    /** Button of the tracked press: 1 or 3, 0 when none. */
    private int pressedButton;
    private boolean updatingBars;
    /** A new image arrived before the panel had a size: fit it on the first real size. */
    private boolean pendingFit;

    /**
     * @param initialFitMode {@link #FIT_WINDOW} or {@link #FIT_WIDTH}
     */
    public ImageCanvas(Composite parent, int initialFitMode) {
        super(parent, SWT.DOUBLE_BUFFERED | SWT.NO_BACKGROUND | SWT.H_SCROLL | SWT.V_SCROLL);
        this.initialFitMode = initialFitMode;
        getHorizontalBar().setVisible(false);
        getVerticalBar().setVisible(false);
        addListener(SWT.Paint, this::paint);
        addListener(SWT.Resize, event -> resized());
        getHorizontalBar().addListener(SWT.Selection, event -> redraw());
        getVerticalBar().addListener(SWT.Selection, event -> redraw());
        addListener(SWT.MouseDown, this::mouseDown);
        addListener(SWT.MouseMove, this::mouseMove);
        addListener(SWT.MouseUp, this::mouseUp);
        addListener(SWT.MouseVerticalWheel, this::mouseWheel);
        addListener(SWT.Dispose, event -> disposeImage());
    }

    // ------------------------------------------------------------------
    // image

    /**
     * Shows {@code newImage} (null: nothing) fitted to the panel as a new image
     * ({@code ImageViewPanel.setImage}): the canvas takes ownership of it and
     * disposes the previous one.
     */
    public void setImage(Image newImage) {
        checkWidget();
        installImage(newImage);
        zoom = 1;
        pendingFit = false;
        if (image != null) {
            if (hasSize()) {
                updateZoomFactor(NEW_IMAGE_FIT_LIMIT, initialFitMode == FIT_WINDOW, true);
            } else {
                pendingFit = true;
            }
        }
        updateScrollBars();
        redraw();
    }

    private boolean hasSize() {
        Point size = getSize();
        return size.x > FIT_MARGIN && size.y > FIT_MARGIN;
    }

    private void resized() {
        if (pendingFit && image != null && hasSize()) {
            pendingFit = false;
            updateZoomFactor(NEW_IMAGE_FIT_LIMIT, initialFitMode == FIT_WINDOW, true);
        }
        updateScrollBars();
    }

    /**
     * Replaces the shown image by one of the same size, keeping zoom and
     * scroll position (the brightness slider, legacy
     * {@code ImageViewPanel.adjustBrightness}).
     */
    public void replaceImage(Image newImage) {
        checkWidget();
        if (image == null || newImage == null || newImage.getBounds().width != imageWidth
                || newImage.getBounds().height != imageHeight) {
            setImage(newImage);
            return;
        }
        installImage(newImage);
        redraw();
    }

    private void installImage(Image newImage) {
        if (image != null && image != newImage && !image.isDisposed()) {
            image.dispose();
        }
        image = newImage;
        if (image != null) {
            Rectangle bounds = image.getBounds();
            imageWidth = bounds.width;
            imageHeight = bounds.height;
        } else {
            imageWidth = 0;
            imageHeight = 0;
        }
    }

    /** The shown image, or null. */
    public Image getImage() {
        return image;
    }

    /** Sets what is drawn over the image (null: nothing) and repaints. */
    public void setOverlay(Overlay overlay) {
        this.overlay = overlay;
        redraw();
    }

    /** What is drawn over the image, or null. */
    public Overlay getOverlay() {
        return overlay;
    }

    /** Current zoom factor. */
    public double getZoom() {
        return zoom;
    }

    private void disposeImage() {
        if (image != null && !image.isDisposed()) {
            image.dispose();
        }
        image = null;
    }

    // ------------------------------------------------------------------
    // zoom

    /**
     * Multiplies the zoom by {@code factor} within 0.1 and 10, keeping the
     * image point under {@code reference} (canvas coordinates; null: the center
     * of the visible area) where it was ({@code ImageViewPanel.changeZoom}).
     */
    public void changeZoom(double factor, Point reference) {
        checkWidget();
        if (image == null) {
            return;
        }
        Rectangle area = getClientArea();
        int sbx = origin(getHorizontalBar());
        int sby = origin(getVerticalBar());
        // the reference point in the coordinates of the scrolled content
        int px = (reference == null ? area.width / 2 : reference.x) + sbx;
        int py = (reference == null ? area.height / 2 : reference.y) + sby;
        int iw = (int) (imageWidth * zoom);
        int ih = (int) (imageHeight * zoom);
        px -= (Math.max(area.width, iw) - iw) / 2;
        py -= (Math.max(area.height, ih) - ih) / 2;
        px = Math.max(0, Math.min(px, iw));
        py = Math.max(0, Math.min(py, ih));

        double current = zoom;
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * factor));
        double f = zoom / current;
        sbx += (int) (px * (f - 1));
        sby += (int) (py * (f - 1));
        updateScrollBars();
        setOrigin(sbx, sby);
        redraw();
    }

    /** Fits the whole image to the panel, without limit ({@code ImageViewPanel.fitToWindow}). */
    public void fitToWindow() {
        checkWidget();
        if (image == null) {
            return;
        }
        updateZoomFactor(0, true, true);
        updateScrollBars();
        redraw();
    }

    /**
     * Fits the width of the image to the panel, without limit, and scrolls to
     * the top-left corner ({@code ImageViewPanel.fitToWidth}).
     */
    public void fitToWidth() {
        checkWidget();
        if (image == null) {
            return;
        }
        updateZoomFactor(0, false, true);
        updateScrollBars();
        setOrigin(0, 0);
        redraw();
    }

    /** {@code ImageViewPanel.updateZoomFactor}: the size of the panel less a margin of 10 points. */
    private void updateZoomFactor(double limit, boolean vertical, boolean horizontal) {
        Point size = getSize();
        double sw = size.x - FIT_MARGIN;
        double sh = size.y - FIT_MARGIN;
        double zw = sw / imageWidth;
        double zh = sh / imageHeight;
        if (vertical && horizontal) {
            zoom = Math.min(zw, zh);
        } else if (horizontal) {
            if (zw > zh) {
                // a vertical scroll bar will take part of the width
                zw = (sw - getVerticalBar().getSize().x) / imageWidth;
            }
            zoom = zw;
        } else if (vertical) {
            if (zh > zw) {
                zh = (sh - getHorizontalBar().getSize().y) / imageHeight;
            }
            zoom = zh;
        } else {
            zoom = 1;
        }
        if (limit > 0 && zoom > limit) {
            zoom = limit;
        }
        if (!(zoom > 0)) {
            // a panel smaller than the margin
            zoom = MIN_ZOOM;
        }
    }

    // ------------------------------------------------------------------
    // scrolling

    private int contentWidth() {
        return (int) (imageWidth * zoom);
    }

    private int contentHeight() {
        return (int) (imageHeight * zoom);
    }

    private void updateScrollBars() {
        if (updatingBars || isDisposed()) {
            return;
        }
        updatingBars = true;
        try {
            // twice: showing one bar narrows the area left for the other
            for (int pass = 0; pass < 2; pass++) {
                Rectangle area = getClientArea();
                updateBar(getHorizontalBar(), image == null ? 0 : contentWidth(), area.width);
                updateBar(getVerticalBar(), image == null ? 0 : contentHeight(), area.height);
            }
        } finally {
            updatingBars = false;
        }
        redraw();
    }

    private static void updateBar(ScrollBar bar, int content, int view) {
        boolean needed = content > view && view > 0;
        if (needed) {
            int selection = Math.min(bar.getSelection(), content - view);
            bar.setValues(Math.max(0, selection), 0, content, view, Math.max(1, content / 50 + 1), view);
        } else {
            bar.setSelection(0);
        }
        if (bar.getVisible() != needed) {
            bar.setVisible(needed);
        }
    }

    private static int origin(ScrollBar bar) {
        return bar.getVisible() ? bar.getSelection() : 0;
    }

    private void setOrigin(int x, int y) {
        ScrollBar horizontal = getHorizontalBar();
        ScrollBar vertical = getVerticalBar();
        if (horizontal.getVisible()) {
            horizontal.setSelection(Math.max(0, Math.min(x, horizontal.getMaximum() - horizontal.getThumb())));
        }
        if (vertical.getVisible()) {
            vertical.setSelection(Math.max(0, Math.min(y, vertical.getMaximum() - vertical.getThumb())));
        }
    }

    /** Top-left corner of the image in canvas coordinates: {dx, dy}. */
    double[] imageOrigin() {
        Rectangle area = getClientArea();
        int dw = (int) Math.ceil(imageWidth * zoom);
        int dh = (int) Math.ceil(imageHeight * zoom);
        double dx = (Math.max(area.width, contentWidth()) - dw) / 2 - origin(getHorizontalBar());
        double dy = (Math.max(area.height, contentHeight()) - dh) / 2 - origin(getVerticalBar());
        return new double[] { dx, dy };
    }

    // ------------------------------------------------------------------
    // painting

    private void paint(Event event) {
        GC gc = event.gc;
        Rectangle area = getClientArea();
        gc.setBackground(getBackground());
        gc.fillRectangle(area);
        if (image == null || image.isDisposed()) {
            return;
        }
        double[] origin = imageOrigin();
        int dx = (int) origin[0];
        int dy = (int) origin[1];
        int dw = (int) Math.ceil(imageWidth * zoom);
        int dh = (int) Math.ceil(imageHeight * zoom);
        // only the visible part of the image, so that a large zoom never asks
        // the platform for a huge destination
        int x0 = Math.max(0, dx);
        int y0 = Math.max(0, dy);
        int x1 = Math.min(area.width, dx + dw);
        int y1 = Math.min(area.height, dy + dh);
        if (x1 > x0 && y1 > y0) {
            double sx = imageWidth / (double) dw;
            double sy = imageHeight / (double) dh;
            int srcX = Math.max(0, (int) Math.floor((x0 - dx) * sx));
            int srcY = Math.max(0, (int) Math.floor((y0 - dy) * sy));
            int srcX2 = Math.min(imageWidth, (int) Math.ceil((x1 - dx) * sx));
            int srcY2 = Math.min(imageHeight, (int) Math.ceil((y1 - dy) * sy));
            int dstX = dx + (int) Math.round(srcX / sx);
            int dstY = dy + (int) Math.round(srcY / sy);
            int dstX2 = dx + (int) Math.round(srcX2 / sx);
            int dstY2 = dy + (int) Math.round(srcY2 / sy);
            if (srcX2 > srcX && srcY2 > srcY && dstX2 > dstX && dstY2 > dstY) {
                gc.setInterpolation(SWT.HIGH);
                gc.drawImage(image, srcX, srcY, srcX2 - srcX, srcY2 - srcY, dstX, dstY, dstX2 - dstX, dstY2 - dstY);
            }
        }
        if (overlay != null) {
            overlay.paint(gc, dw / (double) imageWidth, dx, dy);
        }
    }

    // ------------------------------------------------------------------
    // mouse (ImageViewPanel.java:112-170)

    private void mouseDown(Event event) {
        if (image == null) {
            return;
        }
        // both buttons are tracked: AWT reports the legacy mouseClicked only for a
        // press and release without a drag in between, whatever the button
        if (event.button == 1 || event.button == 3) {
            dragStart = new Point(event.x, event.y);
            dragLast = dragStart;
            dragged = false;
            pressedButton = event.button;
        } else {
            dragStart = null;
            pressedButton = 0;
        }
    }

    private void mouseMove(Event event) {
        int held = pressedButton == 1 ? SWT.BUTTON1 : SWT.BUTTON3;
        if (dragStart == null || (event.stateMask & held) == 0) {
            return;
        }
        if (!dragged && (Math.abs(event.x - dragStart.x) > CLICK_SLOP || Math.abs(event.y - dragStart.y) > CLICK_SLOP)) {
            dragged = true;
        }
        // only the left button moves the image (legacy mousePressed keeps no reference for the others)
        if (dragged && pressedButton == 1) {
            int x = origin(getHorizontalBar()) + dragLast.x - event.x;
            int y = origin(getVerticalBar()) + dragLast.y - event.y;
            dragLast = new Point(event.x, event.y);
            setOrigin(x, y);
            redraw();
        }
    }

    private void mouseUp(Event event) {
        boolean click = image != null && dragStart != null && !dragged && event.button == pressedButton;
        dragStart = null;
        pressedButton = 0;
        if (!click) {
            return;
        }
        if (event.button == 1) {
            changeZoom(CLICK_ZOOM, new Point(event.x, event.y));
        } else if (event.button == 3) {
            changeZoom(1 / CLICK_ZOOM, new Point(event.x, event.y));
        }
    }

    private void mouseWheel(Event event) {
        // the wheel zooms instead of scrolling (legacy mouseWheelMoved)
        event.doit = false;
        if (image == null || event.count == 0) {
            return;
        }
        // one notch is 3 lines up (positive) in SWT and a rotation of -1 in AWT
        double rotation = Math.max(-4, Math.min(4, -event.count / 3.0));
        changeZoom(1 - rotation / 5, new Point(event.x, event.y));
    }
}
