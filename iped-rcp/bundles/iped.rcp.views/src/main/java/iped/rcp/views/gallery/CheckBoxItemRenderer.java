package iped.rcp.views.gallery;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import org.eclipse.nebula.widgets.gallery.DefaultGalleryItemRenderer;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.nebula.widgets.gallery.RendererHelper;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.graphics.Region;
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
 *
 * <p>
 * Task T189 (inventory GA-08; legacy {@code GalleryThumbLabel},
 * {@code GalleryCellRenderer.java:128-211}): a cell without its thumbnail
 * shows in the thumbnail area what the part answers for it ({@link Face}): the
 * folder or type icon, or the legacy error icon ({@code ErrorIcon}, drawn
 * here), beside a text — "..." while the thumbnail loads, the legacy notice in
 * the warning color — wrapped to the room left and centered line by line, the
 * icon and the text centered as one in the area, as the legacy label with an
 * icon and an HTML text centered ({@code <center>}) lays them out. What was
 * drawn is kept on the cell ({@link GalleryPart#FACE_KEY}).
 *
 * <p>
 * Task T267 (inventory AN-06; legacy {@code GalleryCellRenderer.java:69-90,113-122}
 * with the {@code Gallery.*} colors of {@code DarkTheme.java:24-28}): when the
 * gallery is dark — the dark theme of the application gives it the
 * {@code Gallery.background} and text colors of the legacy theme by its class
 * name, {@code css/dark.css} — each cell of an item is the legacy cell panel:
 * filled with {@code Gallery.cellBackground} and outlined with
 * {@code Gallery.cellBorder}, or {@code Gallery.cellSelected} and
 * {@code Gallery.cellSelectBorder} when highlighted, the names in the text
 * color of the gallery, highlighted or not, as the legacy names kept their
 * color, and the check box dark, with its outline and mark in that color.
 * Under a light theme the cells are drawn as before, on the background of the
 * gallery with the system colors of a list.
 */
final class CheckBoxItemRenderer extends DefaultGalleryItemRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger(CheckBoxItemRenderer.class);

    /** Side of the legacy error icon ({@code ErrorIcon}), in points. */
    static final int ERROR_ICON_SIZE = 32;

    /** Width of the cross of the legacy error icon ({@code ErrorIcon}: {@code BasicStroke(4)}). */
    private static final int ERROR_CROSS_WIDTH = 4;

    /** Distance of the cross of the legacy error icon from its sides. */
    private static final int ERROR_CROSS_INSET = 10;

    /** Gap between the icon and the text of a cell without a thumbnail (legacy {@code JLabel} icon-text gap). */
    static final int FACE_GAP = 4;

    /** Room kept on each side of the text of a cell without a thumbnail. */
    private static final int FACE_MARGIN = 3;

    /**
     * What the thumbnail area of a cell without its thumbnail shows (task
     * T189), as the part answers it.
     *
     * @param text
     *            the text, or {@code null}
     * @param textColor
     *            the color of the text, or {@code null} for the color of the
     *            labels
     * @param icon
     *            the resource of the folder or type icon,
     *            {@link GalleryPart#ERROR_ICON}, or {@code null}
     * @param iconImage
     *            the image of the folder or type icon, or {@code null} (the
     *            error icon is drawn; a type icon that cannot be read is left
     *            out)
     */
    record Face(String text, Color textColor, String icon, Image iconImage) {
    }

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

    /** {@code Gallery.cellBackground} of the legacy {@code DarkTheme} (task T267). */
    static final RGB DARK_CELL = new RGB(29, 38, 47);
    /** {@code Gallery.cellBorder} of the legacy {@code DarkTheme} (task T267). */
    static final RGB DARK_CELL_BORDER = new RGB(53, 60, 67);
    /** {@code Gallery.cellSelected} of the legacy {@code DarkTheme} (task T267). */
    static final RGB DARK_SELECTED = new RGB(100, 130, 160);
    /** {@code Gallery.cellSelectBorder} of the legacy {@code DarkTheme} (task T267). */
    static final RGB DARK_SELECTED_BORDER = new RGB(130, 160, 220);

    private final Predicate<GalleryItem> checked;
    private final Consumer<GalleryItem> drawn;
    private final Function<GalleryItem, Image> bookmarkIcon;
    private final Function<GalleryItem, Face> face;

    /** Height of the label row of the last cell drawn, 0 before the first one. UI thread. */
    private int labelRow;

    /** Whether the gallery was dark at the start of the last paint (task T267). UI thread. */
    private boolean dark;

    /** The colors of the legacy dark cells, made on the first dark paint (task T267). UI thread. */
    private Color darkCell;
    private Color darkCellBorder;
    private Color darkSelected;
    private Color darkSelectedBorder;

    /**
     * @param checked      answers the checked state of a cell that shows an item
     * @param drawn        told about every cell of an item being drawn (UI thread)
     * @param bookmarkIcon the bookmark icon of a cell that shows an item, or
     *                     {@code null} when its item has no bookmark (task T171)
     * @param face         what a cell that shows an item draws without its
     *                     thumbnail, or {@code null} when it shows its
     *                     thumbnail (task T189)
     */
    CheckBoxItemRenderer(Predicate<GalleryItem> checked, Consumer<GalleryItem> drawn,
            Function<GalleryItem, Image> bookmarkIcon, Function<GalleryItem, Face> face) {
        this.checked = checked;
        this.drawn = drawn;
        this.bookmarkIcon = bookmarkIcon;
        this.face = face;
        // the label row of the cells of items is drawn here (T171)
        setShowLabels(false);
    }

    /**
     * Before each paint of the gallery (task T267): the colors of the theme,
     * told by the background of the gallery, which the dark theme sets
     * ({@code css/dark.css}); the light theme keeps the system colors of a
     * list, the defaults of the Nebula renderer.
     */
    @Override
    public void preDraw(GC gc) {
        super.preDraw(gc);
        Gallery owner = getGallery();
        Display display = gc.getDevice() instanceof Display d ? d : Display.getCurrent();
        dark = owner != null && GalleryPart.isDark(owner.getBackground().getRGB());
        if (dark) {
            if (darkCell == null) {
                darkCell = new Color(display, DARK_CELL);
                darkCellBorder = new Color(display, DARK_CELL_BORDER);
                darkSelected = new Color(display, DARK_SELECTED);
                darkSelectedBorder = new Color(display, DARK_SELECTED_BORDER);
            }
            // the legacy names keep the color of the text on a highlighted cell
            Color text = owner.getForeground();
            setForegroundColor(text);
            setSelectionForegroundColor(text);
            setSelectionBackgroundColor(darkSelected);
        } else {
            setForegroundColor(display.getSystemColor(SWT.COLOR_LIST_FOREGROUND));
            setSelectionForegroundColor(display.getSystemColor(SWT.COLOR_LIST_SELECTION_TEXT));
            setSelectionBackgroundColor(display.getSystemColor(SWT.COLOR_LIST_SELECTION));
        }
    }

    @Override
    public void dispose() {
        super.dispose();
        for (Color color : new Color[] { darkCell, darkCellBorder, darkSelected, darkSelectedBorder }) {
            if (color != null) {
                color.dispose();
            }
        }
        darkCell = null;
        darkCellBorder = null;
        darkSelected = null;
        darkSelectedBorder = null;
    }

    /** The colors of the cells of the last paint (task T267; {@link GalleryPart#cellColors}). UI thread. */
    GalleryPart.CellColors cellColors() {
        Gallery owner = getGallery();
        RGB background = owner == null ? null : owner.getBackground().getRGB();
        return new GalleryPart.CellColors(background, dark ? DARK_CELL : null, dark ? DARK_CELL_BORDER : null,
                getSelectionBackgroundColor().getRGB(), dark ? DARK_SELECTED_BORDER : null,
                getForegroundColor().getRGB(), getSelectionForegroundColor().getRGB());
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
        if (dark) {
            // T267: the legacy cell panel of the dark theme, under what the cell draws
            Color oldBackground = gc.getBackground();
            int oldAntialias = gc.getAntialias();
            if (gc.getAdvanced()) {
                gc.setAntialias(SWT.OFF);
            }
            gc.setBackground(isSelected() ? darkSelected : darkCell);
            gc.fillRectangle(x, y, width, height);
            if (gc.getAdvanced()) {
                gc.setAntialias(oldAntialias);
            }
            gc.setBackground(oldBackground);
        }
        gc.setFont(getFont(item));
        labelRow = Math.max(gc.getFontMetrics().getHeight(), BookmarkIconRaster.CANVAS);
        super.draw(gc, item, index, x, y, width, height - labelRow - LABEL_GAP);
        Face shown;
        try {
            shown = face.apply(item);
        } catch (RuntimeException e) {
            // a cell that cannot answer draws nothing in place of the thumbnail
            LOGGER.debug("Gallery cell drawn without its face: {}", e.toString());
            shown = null;
        }
        if (shown != null) {
            drawFace(gc, item, shown, x, y, width, height - labelRow - LABEL_GAP);
        } else {
            item.setData(GalleryPart.FACE_KEY, null);
        }
        Image icon;
        try {
            icon = bookmarkIcon.apply(item);
        } catch (RuntimeException e) {
            // the session is closing: the name alone
            icon = null;
        }
        drawLabel(gc, item, icon, x, y + height - labelRow, width, labelRow);
        Boolean isChecked;
        try {
            isChecked = checked.test(item);
        } catch (RuntimeException e) {
            // the session is closing: draw no box
            isChecked = null;
        }
        if (isChecked != null) {
            drawBox(gc, x + BOX_INSET, y + BOX_INSET, isChecked);
        }
        if (dark) {
            // T267: the outline of the legacy cell panel, over the selection of
            // the default renderer, one point wide and crisp as the legacy border
            Color oldForeground = gc.getForeground();
            int oldLineWidth = gc.getLineWidth();
            int oldAntialias = gc.getAntialias();
            if (gc.getAdvanced()) {
                gc.setAntialias(SWT.OFF);
            }
            gc.setLineWidth(1);
            gc.setForeground(isSelected() ? darkSelectedBorder : darkCellBorder);
            gc.drawRectangle(x, y, width - 1, height - 1);
            gc.setLineWidth(oldLineWidth);
            if (gc.getAdvanced()) {
                gc.setAntialias(oldAntialias);
            }
            gc.setForeground(oldForeground);
        }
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

    /**
     * Draws what a cell shows without its thumbnail in its thumbnail area
     * {@code (x, y, width, height)} (task T189) and keeps it on the cell
     * ({@link GalleryPart.CellFace}): the icon, then the text wrapped to the
     * room left beside it, each line centered in the text, the text centered
     * on the icon and both centered in the area (legacy {@code JLabel} with
     * the default text position, centered). Clipped to the area.
     */
    private void drawFace(GC gc, GalleryItem item, Face shown, int x, int y, int width, int height) {
        boolean errorIcon = GalleryPart.ERROR_ICON.equals(shown.icon());
        Image iconImage = errorIcon || shown.iconImage() == null || shown.iconImage().isDisposed() ? null
                : shown.iconImage();
        int iconWidth = errorIcon ? ERROR_ICON_SIZE : iconImage == null ? 0 : iconImage.getBounds().width;
        int iconHeight = errorIcon ? ERROR_ICON_SIZE : iconImage == null ? 0 : iconImage.getBounds().height;
        boolean hasText = shown.text() != null && !shown.text().isEmpty();
        int gap = iconWidth > 0 && hasText ? FACE_GAP : 0;
        List<String> lines = hasText ? wrap(gc, shown.text(), width - 2 * FACE_MARGIN - iconWidth - gap)
                : List.of();
        int lineHeight = gc.getFontMetrics().getHeight();
        int textWidth = 0;
        for (String line : lines) {
            textWidth = Math.max(textWidth, gc.textExtent(line).x);
        }
        int textHeight = lines.size() * lineHeight;
        int left = x + Math.max(0, (width - iconWidth - gap - textWidth) / 2);
        int middle = y + height / 2;

        Region oldClipping = new Region(gc.getDevice());
        Color oldForeground = gc.getForeground();
        Rectangle iconBounds = null;
        Rectangle textBounds = null;
        Color textColor = null;
        try {
            gc.getClipping(oldClipping);
            Region clipping = new Region(gc.getDevice());
            try {
                clipping.add(oldClipping);
                clipping.intersect(x, y, width, height);
                gc.setClipping(clipping);
            } finally {
                clipping.dispose();
            }
            if (iconWidth > 0) {
                int top = middle - iconHeight / 2;
                if (errorIcon) {
                    drawErrorIcon(gc, left, top);
                } else {
                    gc.drawImage(iconImage, left, top);
                }
                iconBounds = new Rectangle(left - x, top - y, iconWidth, iconHeight);
            }
            if (!lines.isEmpty()) {
                textColor = shown.textColor() != null ? shown.textColor()
                        : isSelected() ? getSelectionForegroundColor() : labelColor(item);
                gc.setForeground(textColor);
                int textLeft = left + iconWidth + gap;
                int top = middle - textHeight / 2;
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    int lineLeft = textLeft + (textWidth - gc.textExtent(line).x) / 2;
                    gc.drawText(line, lineLeft, top + i * lineHeight, true);
                }
                textBounds = new Rectangle(textLeft - x, top - y, textWidth, textHeight);
            }
        } finally {
            gc.setForeground(oldForeground);
            gc.setClipping(oldClipping);
            oldClipping.dispose();
        }
        item.setData(GalleryPart.FACE_KEY, new GalleryPart.CellFace(hasText ? shown.text() : null,
                textColor == null ? null : textColor.getRGB(), textBounds, shown.icon(), iconImage, iconBounds));
    }

    /** The color of the labels of a cell that is not selected (the default renderer's). */
    private Color labelColor(GalleryItem item) {
        Color itemForeground = getForeground(item);
        return itemForeground != null ? itemForeground : getForegroundColor();
    }

    /**
     * {@code text} in lines no wider than {@code room}, broken at spaces; a
     * word wider than the room has a line of its own (clipped by the cell).
     */
    static List<String> wrap(GC gc, String text, int room) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.trim().split("\\s+")) { //$NON-NLS-1$
            if (line.length() == 0) {
                line.append(word);
            } else if (gc.textExtent(line + " " + word).x <= room) { //$NON-NLS-1$
                line.append(' ').append(word);
            } else {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
        return lines;
    }

    /**
     * The legacy error icon ({@code ErrorIcon}) with its top-left corner at
     * {@code (x, y)}: a white square with a black outline and a red cross,
     * {@value #ERROR_ICON_SIZE} points wide, drawn without antialiasing as
     * the legacy {@code Graphics2D} draws it (a plain GC draws so; an advanced
     * one is told to, without turning a plain one advanced).
     */
    static void drawErrorIcon(GC gc, int x, int y) {
        Display display = gc.getDevice() instanceof Display d ? d : Display.getCurrent();
        Color oldForeground = gc.getForeground();
        Color oldBackground = gc.getBackground();
        int oldLineWidth = gc.getLineWidth();
        int oldLineCap = gc.getLineCap();
        int oldAntialias = gc.getAntialias();
        try {
            if (gc.getAdvanced()) {
                gc.setAntialias(SWT.OFF);
            }
            int side = ERROR_ICON_SIZE - 2;
            gc.setBackground(display.getSystemColor(SWT.COLOR_WHITE));
            gc.fillRectangle(x + 1, y + 1, side, side);
            gc.setLineWidth(1);
            gc.setForeground(display.getSystemColor(SWT.COLOR_BLACK));
            gc.drawRectangle(x + 1, y + 1, side, side);
            gc.setForeground(display.getSystemColor(SWT.COLOR_RED));
            gc.setLineWidth(ERROR_CROSS_WIDTH);
            gc.setLineCap(SWT.CAP_SQUARE);
            int near = ERROR_CROSS_INSET;
            int far = ERROR_ICON_SIZE - ERROR_CROSS_INSET;
            gc.drawLine(x + near, y + near, x + far, y + far);
            gc.drawLine(x + near, y + far, x + far, y + near);
        } finally {
            gc.setLineCap(oldLineCap);
            gc.setLineWidth(oldLineWidth);
            if (gc.getAdvanced()) {
                gc.setAntialias(oldAntialias);
            }
            gc.setForeground(oldForeground);
            gc.setBackground(oldBackground);
        }
    }

    /**
     * The check box: white with a dark outline and mark under a light theme
     * (the system colors of a list), dark ({@code Gallery.cellBackground}) with
     * the outline and the mark in the text color of the gallery under a dark
     * one (task T267).
     */
    private void drawBox(GC gc, int x, int y, boolean isChecked) {
        Display display = gc.getDevice() instanceof Display d ? d : Display.getCurrent();
        Color oldForeground = gc.getForeground();
        Color oldBackground = gc.getBackground();
        int oldLineWidth = gc.getLineWidth();
        int oldAntialias = gc.getAntialias();
        try {
            gc.setBackground(dark ? darkCell : display.getSystemColor(SWT.COLOR_LIST_BACKGROUND));
            gc.fillRectangle(x, y, BOX_SIZE, BOX_SIZE);
            gc.setForeground(dark ? getForegroundColor() : display.getSystemColor(SWT.COLOR_WIDGET_DARK_SHADOW));
            gc.drawRectangle(x, y, BOX_SIZE - 1, BOX_SIZE - 1);
            if (isChecked) {
                gc.setAntialias(SWT.ON);
                gc.setForeground(dark ? getForegroundColor() : display.getSystemColor(SWT.COLOR_LIST_FOREGROUND));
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
