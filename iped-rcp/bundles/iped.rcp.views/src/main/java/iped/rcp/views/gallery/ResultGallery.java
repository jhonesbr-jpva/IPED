package iped.rcp.views.gallery;

import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.widgets.Composite;

/**
 * The gallery widget of {@link GalleryPart} (task T106): Nebula's
 * {@link Gallery} with a selection the part sets in one step and with the
 * position of a cell found from its row.
 *
 * <p>
 * The widget's own {@link #setSelection(GalleryItem[])} scrolls to every cell
 * in turn and makes the last one the cell it extends a Shift+click from;
 * {@link #select} selects without scrolling and takes any cell, selected or
 * not, as that anchor (legacy {@code GalleryTable}: a Ctrl+click that
 * unselects a row still anchors there). The widget finds the position of a
 * cell by scanning its group from either end unless the cell is next to the
 * one found last, one scan per cell for a selection of scattered rows;
 * {@link #_indexOf(GalleryItem, GalleryItem)} answers from the row the part
 * stored in the cell. UI thread only.
 */
final class ResultGallery extends Gallery {

    /** Data key of a cell with its row in the active result set, set by the part when it fills the cell. */
    static final String ROW_KEY = "iped.rcp.views.gallery.row"; //$NON-NLS-1$

    ResultGallery(Composite parent, int style) {
        super(parent, style);
    }

    /**
     * Selects {@code cells}, without a selection event and without
     * scrolling, and makes {@code anchor} ({@code null}: none) the cell the
     * widget would extend a selection from.
     */
    void select(GalleryItem[] cells, GalleryItem anchor) {
        checkWidget();
        _deselectAll(false);
        for (GalleryItem cell : cells) {
            setSelected(cell, true, false);
        }
        lastSingleClick = anchor;
        redraw();
    }

    /** Whether {@code cell} is selected. */
    boolean isCellSelected(GalleryItem cell) {
        checkWidget();
        return isSelected(cell);
    }

    @Override
    protected int _indexOf(GalleryItem parentItem, GalleryItem item) {
        if (parentItem != null && item != null && !parentItem.isDisposed() && !item.isDisposed()
                && item.getData(ROW_KEY) instanceof Integer row && row >= 0 && row < parentItem.getItemCount()
                && parentItem.getItem(row) == item) {
            return row;
        }
        return super._indexOf(parentItem, item);
    }
}
