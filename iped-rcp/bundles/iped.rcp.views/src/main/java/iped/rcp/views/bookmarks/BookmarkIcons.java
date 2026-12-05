package iped.rcp.views.bookmarks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageDataProvider;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.widgets.Display;

import iped.rcp.views.common.SwtImageData;

/**
 * SWT images of the legacy bookmark icon (task T110, inventory TB-05 and
 * AR-03), painted by {@link BookmarkIconRaster} per monitor zoom and cached by
 * colors and outline color. One instance per control or part: the owner
 * disposes it, and with it every image it handed out. UI thread.
 */
public final class BookmarkIcons {

    private final Display display;
    private final Map<Key, Image> cache = new HashMap<>();

    private record Key(List<Integer> colors, int border) {
    }

    public BookmarkIcons(Display display) {
        this.display = display;
    }

    /**
     * The icon of one or more bookmark colors.
     *
     * @param colors
     *            the colors, {@code 0xRRGGBB}, one per bookmark (vertical
     *            slices when several)
     * @param border
     *            the text color of the control the icon shows in
     */
    public Image get(List<Integer> colors, RGB border) {
        int borderRgb = border == null ? 0x808080 : border.red << 16 | border.green << 8 | border.blue;
        Key key = new Key(List.copyOf(colors), borderRgb);
        Image image = cache.get(key);
        if (image == null || image.isDisposed()) {
            ImageDataProvider provider = zoom -> SwtImageData
                    .toImageData(BookmarkIconRaster.render(key.colors(), key.border(), zoom));
            image = new Image(display, provider);
            cache.put(key, image);
        }
        return image;
    }

    /** Number of cached images. */
    public int size() {
        return cache.size();
    }

    /** Disposes every image handed out. */
    public void dispose() {
        for (Image image : cache.values()) {
            if (!image.isDisposed()) {
                image.dispose();
            }
        }
        cache.clear();
    }
}
