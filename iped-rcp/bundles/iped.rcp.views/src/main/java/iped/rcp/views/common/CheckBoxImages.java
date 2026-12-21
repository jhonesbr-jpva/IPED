package iped.rcp.views.common;

import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.graphics.RGB;

/**
 * The image data of a check box where the legacy UI draws one and an SWT
 * control has none: a white square with a dark border, with or without a black
 * check mark, on a transparent background, {@value #SIZE} x {@value #SIZE}.
 *
 * <ul>
 * <li>The list of the applied filters of the filters panel shows the checked
 * box as the image of a filterer with filters (task T235).</li>
 * <li>The bookmark table of the report wizard shows both boxes in its
 * "ThumbsOnly" column and in the header of its first column, where the legacy
 * {@code JTable} draws check boxes (task T259).</li>
 * </ul>
 * The owner makes the {@code Image} and disposes it.
 */
public final class CheckBoxImages {

    /** The width and the height of the images. */
    public static final int SIZE = 16;

    private CheckBoxImages() {
    }

    /** The checked box. */
    public static ImageData checked() {
        return box(true);
    }

    /** The unchecked box: the same square without the check mark. */
    public static ImageData unchecked() {
        return box(false);
    }

    private static ImageData box(boolean checked) {
        RGB transparent = new RGB(255, 0, 255);
        PaletteData palette = new PaletteData(new RGB[] { transparent, new RGB(255, 255, 255), new RGB(96, 96, 96),
                new RGB(0, 0, 0) });
        ImageData data = new ImageData(SIZE, SIZE, 8, palette);
        data.transparentPixel = 0;
        for (int y = 2; y <= 14; y++) {
            for (int x = 2; x <= 14; x++) {
                data.setPixel(x, y, x == 2 || x == 14 || y == 2 || y == 14 ? 2 : 1);
            }
        }
        if (checked) {
            // the check mark, two pixels thick: down to (7, 11), then up to (12, 6)
            for (int x = 4; x <= 12; x++) {
                int y = x <= 7 ? x + 4 : 18 - x;
                data.setPixel(x, y, 3);
                data.setPixel(x, y - 1, 3);
            }
        }
        return data;
    }
}
