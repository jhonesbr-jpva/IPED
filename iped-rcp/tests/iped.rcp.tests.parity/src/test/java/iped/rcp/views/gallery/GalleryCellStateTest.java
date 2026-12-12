package iped.rcp.views.gallery;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import iped.rcp.core.items.ItemIcons;
import iped.rcp.views.gallery.GalleryCellState.Look;

/**
 * Task T189 (inventory GA-08): what the thumbnail area of a gallery cell shows,
 * by the rules of the legacy {@code GalleryThumbLabel}
 * ({@code GalleryCellRenderer.java:158-211}: {@code setValue} and
 * {@code paintComponent}) over the {@code GalleryValue} that
 * {@code GalleryModel.getValueAt} fills ({@code GalleryModel.java:250-259,287-289,304-306}):
 * <ul>
 * <li>no icon and no image (the value of a cell being loaded): "...";</li>
 * <li>an image: the image alone, also beside an icon and
 * {@code unsupportedType} (a folder with a view image), because
 * {@code paintComponent} paints only the image when there is one;</li>
 * <li>an icon and {@code unsupportedType} without an image: the icon with the
 * notice, the error icon taking the place of the folder or type icon when the
 * decode failed;</li>
 * <li>otherwise the icon, which can then only be the error icon.</li>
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
    }

    @Test
    void aFolderWithAnImageShowsTheImage() {
        // legacy: setValue sets the icon and the notice, but paintComponent
        // paints the image alone whenever the value has one
        assertEquals(Look.THUMBNAIL, GalleryCellState.lookOf(new GalleryCellState(true, FOLDER, false), true));
        // the same for an unsupported item whose error icon took the place of its icon
        assertEquals(Look.THUMBNAIL, GalleryCellState.lookOf(new GalleryCellState(true, PDF, true), true));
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
        // the decode leaves no such state without an image (an unsupported item
        // without one has its icon or the error), but the legacy rule asks for an
        // icon: without one the image, else "..."
        assertEquals(Look.THUMBNAIL, GalleryCellState.lookOf(new GalleryCellState(true, null, false), true));
        assertEquals(Look.LOADING, GalleryCellState.lookOf(new GalleryCellState(true, null, false), false));
    }
}
