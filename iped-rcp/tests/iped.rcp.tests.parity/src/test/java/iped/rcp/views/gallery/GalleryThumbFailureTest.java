package iped.rcp.views.gallery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.swt.graphics.ImageData;
import org.junit.jupiter.api.Test;

import iped.rcp.core.image.ArgbImage;
import iped.rcp.core.items.ItemIcons;
import iped.rcp.views.gallery.GalleryCellState.Look;

/**
 * Task T189 (inventory GA-08): what a gallery cell shows when its decode fails,
 * as the legacy {@code GalleryModel.getValueAt}, whose {@code catch} sets the
 * error icon in the place of the folder or type icon
 * ({@code GalleryModel.java:304-306}) and which sets the image of the value
 * after it ({@code :318-320}), so that an image that came out before the
 * failure — an image decoded from the content whose stream then cannot be
 * reset, for instance — is still painted ({@code GalleryCellRenderer.java:179-211}).
 * The failure with nothing come out, on the items of the case copy, is
 * covered by {@code TableIconsTest} (SWTBot, the test hook
 * {@link GalleryPart#setFailReadForTests}).
 */
class GalleryThumbFailureTest {

    private static final ItemIcons.Icon PDF = new ItemIcons.Icon(ItemIcons.FILE_FOLDER, "pdf",
            "/iped/app/ui/file/pdf.png");

    @Test
    void anImageThatCameOutBeforeTheFailureIsStillTheThumbnail() {
        int[] pixels = { 0xFF112233, 0x80445566, 0x00000000, 0xFFFFFFFF };
        GalleryThumbProvider.Thumb thumb = GalleryThumbProvider.failed("photo.jpg", new ArgbImage(2, 2, pixels),
                false, null);
        assertEquals("photo.jpg", thumb.name());
        ImageData image = thumb.image();
        assertNotNull(image, "the image that came out is kept");
        assertEquals(2, image.width);
        assertEquals(2, image.height);
        assertEquals(0x112233, image.getPixel(0, 0) & 0xFFFFFF);
        assertEquals(0x80, image.getAlpha(1, 0));
        assertEquals(0xFF, image.getAlpha(1, 1));
        assertTrue(thumb.state().error(), "the legacy value has the error icon");
        assertEquals(Look.THUMBNAIL, GalleryCellState.lookOf(thumb.state(), true), "the legacy paints the image");
    }

    @Test
    void withNothingComeOutTheErrorIconIsShownAlone() {
        GalleryThumbProvider.Thumb thumb = GalleryThumbProvider.failed("", null, false, null);
        assertNull(thumb.image());
        assertEquals(Look.ERROR, GalleryCellState.lookOf(thumb.state(), false));
    }

    @Test
    void theLegacyErrorImageIsNoImage() {
        GalleryThumbProvider.Thumb thumb = GalleryThumbProvider.failed("broken.png", GalleryThumbProvider.FAILED,
                false, null);
        assertNull(thumb.image(), "the legacy errorImg is never shown");
        assertEquals(Look.ERROR, GalleryCellState.lookOf(thumb.state(), false));
    }

    @Test
    void anUnsupportedItemShowsTheErrorIconWithTheNotice() {
        GalleryThumbProvider.Thumb thumb = GalleryThumbProvider.failed("doc.pdf", null, true, PDF);
        assertNull(thumb.image());
        assertTrue(thumb.state().unsupported());
        assertEquals(Look.ERROR_NOTICE, GalleryCellState.lookOf(thumb.state(), false));
    }
}
