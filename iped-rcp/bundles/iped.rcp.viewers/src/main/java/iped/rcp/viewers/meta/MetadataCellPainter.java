package iped.rcp.viewers.meta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import org.eclipse.jface.resource.FontDescriptor;
import org.eclipse.jface.viewers.OwnerDrawLabelProvider;
import org.eclipse.jface.viewers.ViewerCell;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontMetrics;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.GlyphMetrics;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.graphics.TextLayout;
import org.eclipse.swt.graphics.TextStyle;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;

import iped.rcp.viewers.meta.MetadataCells.Cell;
import iped.rcp.viewers.meta.MetadataCells.Column;
import iped.rcp.viewers.meta.MetadataCells.Emoji;
import iped.rcp.viewers.meta.MetadataCells.Palette;

/**
 * Owner draw of the cells of the item metadata tables (task T131, inventory
 * VW-32): what the HTML of the legacy {@code MetadataViewer} showed in a cell,
 * on one line of a JFace table (the rows of an SWT table have one height, so a
 * value never wraps there; the whole value is in the detail panel of the
 * viewer, divergence DV-107). From the {@link Cell} the viewer gives it
 * ({@link MetadataCells}), it draws:
 * <ul>
 * <li>a collapsed value (128 characters or more) as the summary of the legacy
 * {@code <details>} element: {@code [N chars]} in bold, the first 32
 * characters and a bold ellipsis ({@code MetadataViewer.java:368-381});</li>
 * <li>the hits of the highlight terms in the name and in the value, in the
 * colors of the legacy HTML viewer, the current hit of the tab in its
 * "selected" colors ({@code HtmlViewer.java:47-48});</li>
 * <li>each emoji sequence as its legacy image, scaled to the height of a text
 * line (the legacy page drew them at 18 pixels for its 10-11 pt text);</li>
 * <li>the background and the borders of the legacy cells, mixed from the colors
 * the table has under the theme ({@link MetadataCells#palette}); a selected row
 * in the selection colors of the system.</li>
 * </ul>
 * One painter per column; the fonts and images it draws with belong to the
 * viewer ({@link Resources}). The text of each table item is the whole text of
 * the cell (the name, or the whole value): the SWTBot tests read it.
 */
public final class MetadataCellPainter extends OwnerDrawLabelProvider {

    /** Padding of a cell, as the {@code td {padding: 2px}} of the legacy page. */
    static final int PADDING = 2;

    /** The object replacement character: one per emoji in the layout, sized by its glyph metrics. */
    private static final String OBJECT = "\uFFFC"; //$NON-NLS-1$

    /**
     * Fonts and images a viewer draws its cells with, disposed with the
     * viewer. UI thread.
     */
    public static final class Resources {

        private final Display display;
        private Font base;
        private Font bold;
        private final Map<String, Image> images = new HashMap<>();
        private int emojiDrawn;

        public Resources(Display display) {
            this.display = display;
        }

        /** The bold variant of {@code font}. */
        Font bold(Font font) {
            if (bold == null || bold.isDisposed() || !font.equals(base)) {
                if (bold != null && !bold.isDisposed()) {
                    bold.dispose();
                }
                base = font;
                bold = FontDescriptor.createFrom(font).setStyle(SWT.BOLD).createFont(display);
            }
            return bold;
        }

        /** The image of the emoji {@code key}, or {@code null} while its image is unknown. */
        Image emoji(String key) {
            Image image = images.get(key);
            if (image == null) {
                ImageData data = Emoji.image(key);
                if (data == null) {
                    return null;
                }
                image = new Image(display, data);
                images.put(key, image);
            }
            return image;
        }

        /** Emoji images drawn since the start (probe). */
        public int emojiDrawn() {
            return emojiDrawn;
        }

        /** Emoji images made (probe). */
        public int emojiImages() {
            return images.size();
        }

        public void dispose() {
            if (bold != null && !bold.isDisposed()) {
                bold.dispose();
            }
            bold = null;
            for (Image image : images.values()) {
                if (!image.isDisposed()) {
                    image.dispose();
                }
            }
            images.clear();
        }
    }

    private final Column column;
    private final IntFunction<Cell> cells;
    private final Resources resources;

    /**
     * @param column    the column painted
     * @param cells     the cell of a row of that column (the row index is the
     *                  element of the table), or {@code null}; UI thread
     * @param resources the fonts and images of the viewer
     */
    public MetadataCellPainter(Column column, IntFunction<Cell> cells, Resources resources) {
        this.column = column;
        this.cells = cells;
        this.resources = resources;
    }

    @Override
    public void update(ViewerCell cell) {
        Cell content = cell.getElement() instanceof Integer row ? cells.apply(row) : null;
        cell.setText(content == null ? "" : content.itemText()); //$NON-NLS-1$
        super.update(cell);
    }

    @Override
    protected void measure(Event event, Object element) {
        Table table = (Table) event.widget;
        event.height = Math.max(event.height, fontMetrics(event.gc, table.getFont()).getHeight() + 2 * PADDING + 1);
    }

    /** The background of the cell: the legacy cell color, or the selection. */
    @Override
    protected void erase(Event event, Object element) {
        if (!(element instanceof Integer row)) {
            return; // an item of the virtual table without its row yet: drawn natively
        }
        Table table = (Table) event.widget;
        Rectangle bounds = cellBounds(event);
        GC gc = event.gc;
        Color oldBackground = gc.getBackground();
        boolean selected = (event.detail & SWT.SELECTED) != 0 || table.isSelected(row);
        if (selected) {
            gc.setBackground(table.getDisplay().getSystemColor(SWT.COLOR_LIST_SELECTION));
        } else {
            Palette palette = MetadataCells.palette(table.getBackground().getRGB(), table.getForeground().getRGB());
            gc.setBackground(new Color(column == Column.NAME ? palette.name() : palette.value()));
        }
        gc.fillRectangle(bounds);
        gc.setBackground(oldBackground);
        // the text, the selection and the hot state are drawn here, not natively
        event.detail &= ~(SWT.FOREGROUND | SWT.BACKGROUND | SWT.SELECTED | SWT.HOT);
    }

    @Override
    protected void paint(Event event, Object element) {
        if (!(element instanceof Integer row)) {
            return;
        }
        Cell content = cells.apply(row);
        Table table = (Table) event.widget;
        Rectangle bounds = cellBounds(event);
        GC gc = event.gc;
        Palette palette = MetadataCells.palette(table.getBackground().getRGB(), table.getForeground().getRGB());
        // erase took the selection state out of the event: the table tells it
        boolean selected = table.isSelected(row);
        Rectangle oldClip = gc.getClipping();
        gc.setClipping(bounds);
        try {
            if (content != null) {
                Color foreground = selected ? table.getDisplay().getSystemColor(SWT.COLOR_LIST_SELECTION_TEXT)
                        : table.getForeground();
                drawText(gc, table, content, bounds, foreground);
            }
        } finally {
            gc.setClipping(oldClip);
        }
        drawBorders(gc, row, bounds, palette.border());
    }

    /** The bounds of the cell of the event (the paint event bounds may exclude its margins). */
    private static Rectangle cellBounds(Event event) {
        return ((TableItem) event.item).getBounds(event.index);
    }

    private static FontMetrics fontMetrics(GC gc, Font font) {
        Font old = gc.getFont();
        gc.setFont(font);
        FontMetrics metrics = gc.getFontMetrics();
        gc.setFont(old);
        return metrics;
    }

    /**
     * Draws the cell text on one line: the line breaks and tabs as spaces, each
     * emoji run as one object replaced by its image, the hits over their colors
     * and the bold prefix and suffix of a collapsed value.
     */
    private void drawText(GC gc, Table table, Cell content, Rectangle bounds, Color foreground) {
        Font font = table.getFont();
        StringBuilder shown = new StringBuilder();
        String prefix = content.prefix() == null ? "" : content.prefix() + " "; //$NON-NLS-1$ //$NON-NLS-2$
        shown.append(prefix);
        String text = content.text();
        // positions of the text in the layout: an emoji run takes one character
        int[] at = new int[text.length() + 1];
        List<int[]> objects = new ArrayList<>();
        List<Emoji.Run> runs = content.emoji();
        int runIndex = 0;
        for (int i = 0; i < text.length();) {
            at[i] = shown.length();
            Emoji.Run run = runIndex < runs.size() ? runs.get(runIndex) : null;
            if (run != null && run.start() == i) {
                for (int j = run.start(); j < run.end(); j++) {
                    at[j] = shown.length();
                }
                objects.add(new int[] { shown.length(), runIndex });
                shown.append(OBJECT);
                i = run.end();
                runIndex++;
                continue;
            }
            char c = text.charAt(i);
            shown.append(c == '\r' || c == '\n' || c == '\t' ? ' ' : c);
            i++;
        }
        at[text.length()] = shown.length();
        int suffixStart = shown.length();
        if (content.suffix() != null) {
            shown.append(content.suffix());
        }
        if (shown.length() == 0) {
            return;
        }
        TextLayout layout = new TextLayout(table.getDisplay());
        try {
            layout.setText(shown.toString());
            layout.setFont(font);
            layout.setStyle(new TextStyle(font, foreground, null), 0, shown.length() - 1);
            Font bold = content.prefix() != null || content.suffix() != null ? resources.bold(font) : null;
            if (content.prefix() != null && !content.prefix().isEmpty()) {
                layout.setStyle(new TextStyle(bold, foreground, null), 0, content.prefix().length() - 1);
            }
            if (content.suffix() != null && suffixStart < shown.length()) {
                layout.setStyle(new TextStyle(bold, foreground, null), suffixStart, shown.length() - 1);
            }
            for (int[] mark : content.marks()) {
                int start = Math.max(0, Math.min(mark[0], text.length()));
                int end = Math.max(start, Math.min(mark[1], text.length()));
                if (end <= start || at[end] <= at[start]) {
                    continue;
                }
                boolean current = mark[2] != 0;
                TextStyle style = new TextStyle(font,
                        new Color(current ? MetadataCells.CURRENT_HIT_FOREGROUND : MetadataCells.HIT_FOREGROUND),
                        new Color(current ? MetadataCells.CURRENT_HIT_BACKGROUND : MetadataCells.HIT_BACKGROUND));
                layout.setStyle(style, at[start], at[end] - 1);
            }
            FontMetrics metrics = fontMetrics(gc, font);
            int size = metrics.getHeight();
            for (int[] object : objects) {
                TextStyle style = new TextStyle(layout.getStyle(object[0]));
                style.metrics = new GlyphMetrics(metrics.getAscent(), Math.max(0, size - metrics.getAscent()),
                        size + 2);
                layout.setStyle(style, object[0], object[0]);
            }

            int x = bounds.x + PADDING + 1;
            int y = bounds.y + Math.max(0, (bounds.height - layout.getBounds().height) / 2);
            layout.draw(gc, x, y);
            for (int[] object : objects) {
                Image image = resources.emoji(runs.get(object[1]).key());
                if (image == null) {
                    continue;
                }
                Rectangle slot = layout.getBounds(object[0], object[0]);
                Rectangle source = image.getBounds();
                int top = y + slot.y + Math.max(0, (slot.height - size) / 2);
                gc.setInterpolation(SWT.HIGH);
                gc.drawImage(image, 0, 0, source.width, source.height, x + slot.x + 1, top, size, size);
                resources.emojiDrawn++;
            }
        } finally {
            layout.dispose();
        }
    }

    /**
     * The cell borders of the legacy collapsed table: right and bottom, plus top
     * on the first row and left on the name column.
     */
    private void drawBorders(GC gc, int row, Rectangle bounds, RGB border) {
        Color old = gc.getForeground();
        gc.setForeground(new Color(border));
        int right = bounds.x + bounds.width - 1;
        int bottom = bounds.y + bounds.height - 1;
        gc.drawLine(bounds.x, bottom, right, bottom);
        gc.drawLine(right, bounds.y, right, bottom);
        if (row == 0) {
            gc.drawLine(bounds.x, bounds.y, right, bounds.y);
        }
        if (column == Column.NAME) {
            gc.drawLine(bounds.x, bounds.y, bounds.x, bottom);
        }
        gc.setForeground(old);
    }
}
