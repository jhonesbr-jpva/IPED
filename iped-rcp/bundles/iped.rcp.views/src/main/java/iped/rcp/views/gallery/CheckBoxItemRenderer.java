package iped.rcp.views.gallery;

import java.util.function.Consumer;
import java.util.function.Predicate;

import org.eclipse.nebula.widgets.gallery.DefaultGalleryItemRenderer;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gallery cell renderer with the check box of the legacy gallery cells
 * (task T106, inventory GA-04; {@code GalleryCellRenderer.java:49}, whose
 * check box edits the same checked state as the check column of the results
 * table): the default thumbnail and label, plus a check box drawn in the
 * top-left corner of every cell that shows an item. The box is drawn with
 * the system colors (SWT has no native check box painter); a click inside
 * {@link #checkBoxBounds} toggles the state ({@link GalleryPart}). The part is
 * also told when a cell of an item is drawn, which is when it asks for the
 * thumbnail of the cell.
 */
final class CheckBoxItemRenderer extends DefaultGalleryItemRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger(CheckBoxItemRenderer.class);

    /** Side of the box, in points (SWT scales the drawing with the monitor zoom). */
    static final int BOX_SIZE = 13;
    /** Distance of the box from the top-left corner of the cell. */
    static final int BOX_INSET = 3;

    private final Predicate<GalleryItem> checked;
    private final Consumer<GalleryItem> drawn;

    /**
     * @param checked answers the checked state of a cell that shows an item
     * @param drawn   told about every cell of an item being drawn (UI thread)
     */
    CheckBoxItemRenderer(Predicate<GalleryItem> checked, Consumer<GalleryItem> drawn) {
        this.checked = checked;
        this.drawn = drawn;
    }

    /** Box of the cell whose bounds are {@code cell} (gallery coordinates). */
    static Rectangle checkBoxBounds(Rectangle cell) {
        return new Rectangle(cell.x + BOX_INSET, cell.y + BOX_INSET, BOX_SIZE, BOX_SIZE);
    }

    @Override
    public void draw(GC gc, GalleryItem item, int index, int x, int y, int width, int height) {
        boolean cell = item.getParentItem() != null && item.getData() != null;
        if (cell) {
            try {
                drawn.accept(item);
            } catch (RuntimeException e) {
                // the session is closing: the cell is drawn without a thumbnail
                LOGGER.debug("Thumbnail of a gallery cell not requested: {}", e.toString());
            }
        }
        super.draw(gc, item, index, x, y, width, height);
        if (!cell) {
            return;
        }
        boolean isChecked;
        try {
            isChecked = checked.test(item);
        } catch (RuntimeException e) {
            // the session is closing: draw no box
            return;
        }
        drawBox(gc, x + BOX_INSET, y + BOX_INSET, isChecked);
    }

    private static void drawBox(GC gc, int x, int y, boolean isChecked) {
        Display display = gc.getDevice() instanceof Display d ? d : Display.getCurrent();
        Color oldForeground = gc.getForeground();
        Color oldBackground = gc.getBackground();
        int oldLineWidth = gc.getLineWidth();
        int oldAntialias = gc.getAntialias();
        try {
            gc.setBackground(display.getSystemColor(SWT.COLOR_LIST_BACKGROUND));
            gc.fillRectangle(x, y, BOX_SIZE, BOX_SIZE);
            gc.setForeground(display.getSystemColor(SWT.COLOR_WIDGET_DARK_SHADOW));
            gc.drawRectangle(x, y, BOX_SIZE - 1, BOX_SIZE - 1);
            if (isChecked) {
                gc.setAntialias(SWT.ON);
                gc.setForeground(display.getSystemColor(SWT.COLOR_LIST_FOREGROUND));
                gc.setLineWidth(2);
                gc.drawPolyline(new int[] { x + 3, y + 6, x + 5, y + 9, x + 10, y + 3 });
            }
        } finally {
            gc.setLineWidth(oldLineWidth);
            gc.setAntialias(oldAntialias);
            gc.setForeground(oldForeground);
            gc.setBackground(oldBackground);
        }
    }
}
