package iped.rcp.views.gallery;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import org.eclipse.nebula.widgets.gallery.DefaultGalleryItemRenderer;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.nebula.widgets.gallery.RendererHelper;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.views.bookmarks.BookmarkIconRaster;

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
 *
 * <p>
 * Task T171 (inventory GA-07; legacy {@code GalleryCellRenderer.java:104-109},
 * where the name label of the cell has the bookmark icon): the renderer draws
 * the label row of the cells of items itself, under the thumbnail, with the
 * bookmark icon of the item ({@code BookmarkIcons}, the colors of its
 * bookmarks) before the name, both centered, the name ending in "..." when it
 * does not fit. The row is as high as the font or the icon, whichever is
 * higher, and has the selection background when the cell is selected, as the
 * default label row has.
 */
final class CheckBoxItemRenderer extends DefaultGalleryItemRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger(CheckBoxItemRenderer.class);

    /** Side of the box, in points (SWT scales the drawing with the monitor zoom). */
    static final int BOX_SIZE = 13;
    /** Distance of the box from the top-left corner of the cell. */
    static final int BOX_INSET = 3;

    /** Gap between the thumbnail area and the label row (the default renderer's). */
    static final int LABEL_GAP = 2;

    /** Gap between the bookmark icon and the name (legacy {@code JLabel} icon-text gap). */
    static final int ICON_GAP = 4;

    /** Room the default renderer leaves beside the label text. */
    private static final int LABEL_MARGIN = 10;

    /** Corner radius of the selection background (the default renderer's). */
    private static final int SELECTION_RADIUS = 15;

    private final Predicate<GalleryItem> checked;
    private final Consumer<GalleryItem> drawn;
    private final Function<GalleryItem, Image> bookmarkIcon;

    /** Height of the label row of the last cell drawn, 0 before the first one. UI thread. */
    private int labelRow;

    /**
     * @param checked      answers the checked state of a cell that shows an item
     * @param drawn        told about every cell of an item being drawn (UI thread)
     * @param bookmarkIcon the bookmark icon of a cell that shows an item, or
     *                     {@code null} when its item has no bookmark (task T171)
     */
    CheckBoxItemRenderer(Predicate<GalleryItem> checked, Consumer<GalleryItem> drawn,
            Function<GalleryItem, Image> bookmarkIcon) {
        this.checked = checked;
        this.drawn = drawn;
        this.bookmarkIcon = bookmarkIcon;
        // the label row of the cells of items is drawn here (T171)
        setShowLabels(false);
    }

    /** Box of the cell whose bounds are {@code cell} (gallery coordinates). */
    static Rectangle checkBoxBounds(Rectangle cell) {
        return new Rectangle(cell.x + BOX_INSET, cell.y + BOX_INSET, BOX_SIZE, BOX_SIZE);
    }

    /**
     * Label row of the cell whose bounds are {@code cell} (gallery
     * coordinates): the name with the bookmark icon before it (task T171).
     */
    Rectangle labelBounds(Rectangle cell) {
        int row = labelRow > 0 ? labelRow : BookmarkIconRaster.CANVAS;
        return new Rectangle(cell.x, cell.y + cell.height - row, cell.width, row);
    }

    @Override
    public void draw(GC gc, GalleryItem item, int index, int x, int y, int width, int height) {
        boolean cell = item.getParentItem() != null && item.getData() != null;
        if (!cell) {
            super.draw(gc, item, index, x, y, width, height);
            return;
        }
        try {
            drawn.accept(item);
        } catch (RuntimeException e) {
            // the session is closing: the cell is drawn without a thumbnail
            LOGGER.debug("Thumbnail of a gallery cell not requested: {}", e.toString());
        }
        gc.setFont(getFont(item));
        labelRow = Math.max(gc.getFontMetrics().getHeight(), BookmarkIconRaster.CANVAS);
        super.draw(gc, item, index, x, y, width, height - labelRow - LABEL_GAP);
        Image icon;
        try {
            icon = bookmarkIcon.apply(item);
        } catch (RuntimeException e) {
            // the session is closing: the name alone
            icon = null;
        }
        drawLabel(gc, item, icon, x, y + height - labelRow, width, labelRow);
        boolean isChecked;
        try {
            isChecked = checked.test(item);
        } catch (RuntimeException e) {
            // the session is closing: draw no box
            return;
        }
        drawBox(gc, x + BOX_INSET, y + BOX_INSET, isChecked);
    }

    /**
     * The label row: the bookmark icon and the name, centered as one, on the
     * selection background when the cell is selected (the default renderer's
     * label colors and ellipsis).
     */
    private void drawLabel(GC gc, GalleryItem item, Image icon, int x, int y, int width, int height) {
        String text = item.getText();
        boolean hasText = text != null && !text.isEmpty();
        if (!hasText && icon == null) {
            return;
        }
        Color oldForeground = gc.getForeground();
        Color oldBackground = gc.getBackground();
        try {
            if (isSelected()) {
                gc.setBackground(getSelectionBackgroundColor());
                if (isShowRoundedSelectionCorners()) {
                    gc.fillRoundRectangle(x, y, width, height, SELECTION_RADIUS, SELECTION_RADIUS);
                } else {
                    gc.fillRectangle(x, y, width, height);
                }
                gc.setForeground(getSelectionForegroundColor());
            } else {
                Color itemForeground = getForeground(item);
                gc.setForeground(itemForeground != null ? itemForeground : getForegroundColor());
            }
            int iconWidth = icon == null ? 0 : icon.getBounds().width + ICON_GAP;
            String shown = hasText ? RendererHelper.createLabel(text, gc, width - LABEL_MARGIN - iconWidth) : "";
            int textWidth = shown.isEmpty() ? 0 : gc.textExtent(shown).x;
            int left = x + Math.max(0, (width - iconWidth - textWidth) / 2);
            if (icon != null) {
                gc.drawImage(icon, left, y + (height - icon.getBounds().height) / 2);
                left += iconWidth;
            }
            if (!shown.isEmpty()) {
                gc.drawText(shown, left, y + (height - gc.getFontMetrics().getHeight()) / 2, true);
            }
        } finally {
            gc.setForeground(oldForeground);
            gc.setBackground(oldBackground);
        }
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
