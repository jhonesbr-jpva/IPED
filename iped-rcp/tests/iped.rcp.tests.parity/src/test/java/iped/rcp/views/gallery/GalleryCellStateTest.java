package iped.rcp.views.gallery;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import iped.rcp.core.items.ItemIcons;
import iped.rcp.views.gallery.GalleryCellState.Look;

/**
 * Task T189 (inventory GA-08): what the thumbnail area of a gallery cell shows,
 * by the rules of the legacy {@code GalleryThumbLabel.setValue}
 * ({@code GalleryCellRenderer.java:158-178}) over the {@code GalleryValue} that
 * {@code GalleryModel.getValueAt} fills ({@code GalleryModel.java:250-259,287-289,304-306}):
 * <ul>
 * <li>no icon and no image (the value of a cell being loaded): "...";</li>
 * <li>an icon and {@code unsupportedType}: the icon with the notice, also when
 * an image came out (a folder with a view image), the error icon taking the
 * place of the folder or type icon when the decode failed;</li>
 * <li>otherwise the image, and without one the icon, which can then only be
 * the error icon.</li>
 * </ul>
 * The decode that fills the state, on the items of the case copy, and the
 * drawing are covered by {@code TableIconsTest} (SWTBot).
 */
class GalleryCellStateTest {

    private static final ItemIcons.Icon FOLDER = new ItemIcons.Icon(ItemIcons.TREE_FOLDER, "folder-closed",
            "/iped/app/ui/tree/folder-closed.png");
    private static final ItemIcons.Icon PDF = new ItemIcons.Icon(ItemIcons.FILE_FOLDER, "pdf",
            "/iped/app/ui/file/pdf.png");

    @Test
    void untilTheDecodeEndsTheCellShowsDots() {
        assertEquals(Look.LOADING, GalleryCellState.lookOf(null, false));
        // a thumbnail from the cache before the decode of the listing ended
        assertEquals(Look.LOADING, GalleryCellState.lookOf(null, true));
    }

    @Test
    void aCellWithItsThumbnailShowsIt() {
        assertEquals(Look.THUMBNAIL, GalleryCellState.lookOf(GalleryCellState.THUMBNAIL, true));
    }

    @Test
    void aThumbnailTheCacheLetGoIsLoadedAgain() {
        assertEquals(Look.LOADING, GalleryCellState.lookOf(GalleryCellState.THUMBNAIL, false));
    }

    @Test
    void anItemWithoutThumbnailByItsKindShowsItsIconAndTheNotice() {
        assertEquals(Look.ICON_NOTICE, GalleryCellState.lookOf(new GalleryCellState(true, FOLDER, false), false));
        assertEquals(Look.ICON_NOTICE, GalleryCellState.lookOf(new GalleryCellState(true, PDF, false), false));
        // the notice wins over an image (legacy: the icon branch comes first)
        assertEquals(Look.ICON_NOTICE, GalleryCellState.lookOf(new GalleryCellState(true, FOLDER, false), true));
    }

    @Test
    void theErrorIconTakesThePlaceOfTheFolderOrTypeIcon() {
        // the decode failed after the item was found unsupported, or its icon is missing
        assertEquals(Look.ERROR_NOTICE, GalleryCellState.lookOf(new GalleryCellState(true, PDF, true), false));
        assertEquals(Look.ERROR_NOTICE, GalleryCellState.lookOf(new GalleryCellState(true, null, true), false));
    }

    @Test
    void anItemFromWhichNothingCameOutShowsTheErrorIconAlone() {
        assertEquals(Look.ERROR, GalleryCellState.lookOf(new GalleryCellState(false, null, true), false));
        // the legacy paints an image before the error icon
        assertEquals(Look.THUMBNAIL, GalleryCellState.lookOf(new GalleryCellState(false, null, true), true));
    }

    @Test
    void anUnsupportedItemWithoutIconOrErrorFallsBackToTheImageRules() {
        // not filled by the decode (an unsupported item has its icon or the error), but
        // the legacy rule asks for an icon: without one the image, else "..."
        assertEquals(Look.THUMBNAIL, GalleryCellState.lookOf(new GalleryCellState(true, null, false), true));
        assertEquals(Look.LOADING, GalleryCellState.lookOf(new GalleryCellState(true, null, false), false));
    }
}
