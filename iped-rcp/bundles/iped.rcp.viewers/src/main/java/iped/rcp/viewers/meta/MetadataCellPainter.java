package iped.rcp.viewers.meta;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;

import org.eclipse.jface.resource.FontDescriptor;
import org.eclipse.jface.viewers.OwnerDrawLabelProvider;
import org.eclipse.jface.viewers.ViewerCell;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.utils.EmojiUtil;

/**
 * Owner draw of the cells of the item metadata tables (task T131, inventory
 * VW-32): what the HTML of the legacy {@code MetadataViewer} showed in a cell,
 * on one line of a JFace table (the rows of an SWT table have one height, so a
 * value never wraps there; the whole value is in the detail panel of the
 * viewer, divergence DV-107):
 * <ul>
 * <li>a collapsed value (128 characters or more) as the summary of the legacy
 * {@code <details>} element: {@code [N chars]} in bold, the first 32
 * characters and a bold ellipsis ({@code MetadataViewer.java:368-381});</li>
 * <li>the hits of the highlight terms in the name and in the value, with the
 * legacy colors of the HTML viewer, the current hit of the tab in the
 * "selected" colors ({@code HtmlViewer.java:47-48}); the hits are found as the
 * legacy {@code HtmlViewer.highlightNode} found them in a text node
 * ({@link #findHits});</li>
 * <li>the emoji as images, where the legacy page put them: the legacy
 * {@code EmojiUtil.replaceByImages} itself is called and its HTML read
 * ({@link Emoji}), so the sequences and the images are the legacy ones;</li>
 * <li>the colors of the legacy page, mixed from the colors the table has under
 * the theme ({@link #palette}, {@code MetadataViewer.java:194-206}).</li>
 * </ul>
 * One painter per column; the fonts and images it draws with belong to the
 * viewer ({@link Resources}). The text of each table item is the whole text of
 * the cell (the name, or the whole value): the copy of the rows and the SWTBot
 * tests read it.
 */
public final class MetadataCellPainter extends OwnerDrawLabelProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataCellPainter.class);

    /** Legacy hit colors ({@code HtmlViewer.java:47}: {@code color:#2F3603; background-color:#FDFE2D}). */
    public static final RGB HIT_FOREGROUND = new RGB(0x2F, 0x36, 0x03);
    public static final RGB HIT_BACKGROUND = new RGB(0xFD, 0xFE, 0x2D);
    /** Legacy current hit colors ({@code HtmlViewer.java:48}: {@code color:#2F0201; background-color:#F79131}). */
    public static final RGB CURRENT_HIT_FOREGROUND = new RGB(0x2F, 0x02, 0x01);
    public static final RGB CURRENT_HIT_BACKGROUND = new RGB(0xF7, 0x91, 0x31);

    /** {@code java.awt.Color.gray}, the color the legacy dark page mixed with. */
    static final RGB GRAY = new RGB(128, 128, 128);

    /** The fixed grays of the legacy light page ({@code MetadataViewer.java:194-196}) and its black borders. */
    public static final RGB LIGHT_HEADER = new RGB(0xD7, 0xD7, 0xD7);
    public static final RGB LIGHT_CELL = new RGB(0xF2, 0xF2, 0xF2);
    public static final RGB LIGHT_BORDER = new RGB(0, 0, 0);

    /** Padding of a cell, as the {@code td {padding: 2px}} of the legacy page. */
    static final int PADDING = 2;

    /** The object replacement character: one per emoji in the layout, sized by its glyph metrics. */
    private static final String OBJECT = "￼"; //$NON-NLS-1$

    /** The two columns of the tables. */
    public enum Column {
        /** The localized field name ({@code td.s1}). */
        NAME,
        /** The value ({@code td.s2}). */
        VALUE
    }

    /**
     * The colors of a table: the title row ({@code th}), the name and value
     * cells ({@code td.s1}, {@code td.s2}) and the borders.
     */
    public record Palette(RGB header, RGB name, RGB value, RGB border) {
    }

    /**
     * The legacy colors for a table of the given colors: the light page had
     * fixed grays and black borders; a dark page (the legacy dark themes set
     * {@code Viewer.background}) mixed the background with gray at 0.5 (title),
     * 0.7 (name) and 0.9 (value), and the borders half way between the
     * background and the foreground. A dark background is the one the hex
     * viewer calls dark ({@code HexSettings.isDark}, task T130).
     */
    public static Palette palette(RGB background, RGB foreground) {
        if (background == null || !isDark(background)) {
            return new Palette(LIGHT_HEADER, LIGHT_CELL, LIGHT_CELL, LIGHT_BORDER);
        }
        RGB border = foreground == null ? LIGHT_BORDER : mix(background, foreground, 0.5);
        return new Palette(mix(background, GRAY, 0.5), mix(background, GRAY, 0.7), mix(background, GRAY, 0.9),
                border);
    }

    /** Whether {@code rgb} is a dark background (perceived luminance below the middle, as {@code HexSettings.isDark}). */
    public static boolean isDark(RGB rgb) {
        return rgb != null && (0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue) < 128;
    }

    /** Legacy {@code UiUtil.mix}: {@code c1 * weight + c2 * (1 - weight)}, rounded. */
    public static RGB mix(RGB c1, RGB c2, double weight) {
        if (weight < 0) {
            return c2;
        }
        if (weight > 1) {
            return c1;
        }
        return new RGB((int) Math.round(c1.red * weight + c2.red * (1 - weight)),
                (int) Math.round(c1.green * weight + c2.green * (1 - weight)),
                (int) Math.round(c1.blue * weight + c2.blue * (1 - weight)));
    }

    // ------------------------------------------------------------------
    // hits

    /**
     * The hits of {@code terms} in {@code text}, as the legacy
     * {@code HtmlViewer.highlightNode} found them in one text node
     * ({@code HtmlViewer.java:428-477}): the text in lower case, the leftmost
     * occurrence of any term, the first term of {@code terms} when two start at
     * the same position, then the search goes on after that hit. The terms are
     * used as they come (the legacy terms are already in lower case); an empty
     * term is ignored.
     *
     * @return the hits as {@code [start, end)} pairs of {@code text}, in order
     */
    public static List<int[]> findHits(String text, List<String> terms) {
        List<int[]> hits = new ArrayList<>();
        if (text == null || text.isEmpty() || terms == null || terms.isEmpty()) {
            return hits;
        }
        List<String> used = new ArrayList<>(terms.size());
        for (String term : terms) {
            if (term != null && !term.isEmpty()) {
                used.add(term);
            }
        }
        if (used.isEmpty()) {
            return hits;
        }
        String lower = text.toLowerCase();
        if (lower.length() != text.length()) {
            legacyLoop(text, used, hits);
            return hits;
        }
        // the legacy loop lower-cased what was left after each hit; with a
        // lower case of the same length, the positions of the whole text are
        // the same, and each term's next position is searched again only once
        // a hit passed it (the legacy loop searched every term after each hit)
        int[] next = new int[used.size()];
        for (int t = 0; t < used.size(); t++) {
            next[t] = lower.indexOf(used.get(t));
        }
        int pos = 0;
        while (true) {
            int idx = Integer.MAX_VALUE;
            int found = -1;
            for (int t = 0; t < used.size(); t++) {
                if (next[t] != -1 && next[t] < pos) {
                    next[t] = lower.indexOf(used.get(t), pos);
                }
                if (next[t] != -1 && next[t] < idx) {
                    idx = next[t];
                    found = t;
                }
            }
            if (found < 0) {
                return hits;
            }
            int end = idx + used.get(found).length();
            hits.add(new int[] { idx, end });
            pos = end;
        }
    }

    /** The legacy loop itself, for a text whose lower case has another length. */
    private static void legacyLoop(String text, List<String> terms, List<int[]> hits) {
        String rest = text;
        int offset = 0;
        while (true) {
            String lower = rest.toLowerCase();
            int idx = Integer.MAX_VALUE;
            String term = null;
            for (String t : terms) {
                int i = lower.indexOf(t);
                if (i != -1 && i < idx) {
                    idx = i;
                    term = t;
                }
            }
            if (term == null) {
                return;
            }
            int cut = Math.min(rest.length(), idx + term.length());
            if (idx >= rest.length()) {
                return; // the lower case grew past the text: nothing left to cut
            }
            hits.add(new int[] { offset + idx, offset + cut });
            rest = rest.substring(cut);
            offset += cut;
        }
    }

    // ------------------------------------------------------------------
    // emoji

    /**
     * The emoji of a text, where the legacy page replaced them by images: the
     * legacy {@code EmojiUtil.replaceByImages} is called on a page with one
     * line per text, and its HTML is read back — the {@code <img class="e…">}
     * of each emoji sequence it matched and the PNG of each image in its style
     * sheet. Choice of the port ledger (research R4): the sequences, the
     * variation selectors and the images stay the ones of the legacy code, which
     * is called, not ported.
     */
    public static final class Emoji {

        /** The emoji images, by the key of the legacy file names ({@code 1f600}, {@code 1f468_200d_1f469}...). */
        private static final Map<String, ImageData> IMAGES = new ConcurrentHashMap<>();

        private static final String STYLE_LINE = "<style>"; //$NON-NLS-1$
        private static final String BODY_LINE = "<body"; //$NON-NLS-1$
        private static final String IMG = "<img class=\"e"; //$NON-NLS-1$
        private static final String CSS_PREFIX = "img.e"; //$NON-NLS-1$
        private static final String BASE64 = "base64,"; //$NON-NLS-1$

        private Emoji() {
        }

        /**
         * One emoji sequence of a text.
         *
         * @param start first character of the sequence
         * @param end   character after it (with the variation selectors the
         *              legacy code skipped)
         * @param key   the key of its image
         */
        public record Run(int start, int end, String key) {
        }

        /**
         * The emoji runs of each text, in order. Off the UI thread (the first call
         * loads the images of the legacy code).
         */
        public static List<List<Run>> runs(List<String> texts) {
            List<List<Run>> runs = new ArrayList<>(texts.size());
            boolean any = false;
            for (String text : texts) {
                runs.add(new ArrayList<>());
                any |= text != null && hasCandidate(text);
            }
            if (!any) {
                return runs;
            }
            StringBuilder page = new StringBuilder(STYLE_LINE).append('\n').append(BODY_LINE).append(">\n"); //$NON-NLS-1$
            for (String text : texts) {
                page.append(encode(text == null ? "" : text)).append('\n'); //$NON-NLS-1$
            }
            String html;
            try {
                html = EmojiUtil.replaceByImages(page.toString());
            } catch (RuntimeException | LinkageError e) {
                LOGGER.warn("The emoji of the metadata could not be matched", e);
                return runs;
            }
            List<String> lines = html.lines().toList();
            int body = -1;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.startsWith(BODY_LINE)) {
                    body = i;
                    break;
                }
                if (line.startsWith(CSS_PREFIX)) {
                    readImage(line);
                }
            }
            if (body < 0 || lines.size() - body - 1 < texts.size()) {
                return runs; // no replacement (the page came back as it was)
            }
            for (int i = 0; i < texts.size(); i++) {
                String text = texts.get(i);
                if (text != null && !readRuns(text, lines.get(body + 1 + i), runs.get(i))) {
                    runs.get(i).clear();
                    LOGGER.debug("The emoji of a metadata text could not be placed: {}", text);
                }
            }
            return runs;
        }

        /** The image of {@code key}, once a call of {@link #runs} met it; {@code null} before. */
        public static ImageData image(String key) {
            return IMAGES.get(key);
        }

        /** Whether {@code text} has a code point the legacy code may replace (above U+2000). */
        private static boolean hasCandidate(String text) {
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) > 0x2000) {
                    return true;
                }
            }
            return false;
        }

        /** One line of the page per text: the markup and the line breaks as entities. */
        private static String encode(String text) {
            StringBuilder sb = new StringBuilder(text.length() + 16);
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                switch (c) {
                    case '&' -> sb.append("&amp;"); //$NON-NLS-1$
                    case '<' -> sb.append("&lt;"); //$NON-NLS-1$
                    case '>' -> sb.append("&gt;"); //$NON-NLS-1$
                    case '\r' -> sb.append("&#13;"); //$NON-NLS-1$
                    case '\n' -> sb.append("&#10;"); //$NON-NLS-1$
                    default -> sb.append(c);
                }
            }
            return sb.toString();
        }

        private static String decode(String html) {
            if (html.indexOf('&') < 0) {
                return html;
            }
            return html.replace("&lt;", "<").replace("&gt;", ">").replace("&#13;", "\r") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                    .replace("&#10;", "\n").replace("&amp;", "&"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        }

        /** {@code img.e<key>{...content:url('data:image/png;base64,<png>');}} of the legacy style sheet. */
        private static void readImage(String line) {
            int brace = line.indexOf('{');
            int data = line.indexOf(BASE64);
            int quote = data < 0 ? -1 : line.indexOf('\'', data);
            if (brace < 0 || data < 0 || quote < 0) {
                return;
            }
            String key = line.substring(CSS_PREFIX.length(), brace);
            IMAGES.computeIfAbsent(key, k -> {
                try {
                    byte[] png = Base64.getDecoder().decode(line.substring(data + BASE64.length(), quote));
                    return new ImageData(new ByteArrayInputStream(png));
                } catch (IllegalArgumentException | SWTException e) {
                    LOGGER.debug("Emoji image {} could not be decoded", k, e);
                    return null;
                }
            });
        }

        /** The runs of {@code text} from its line of the replaced page; {@code false} when they do not fit the text. */
        private static boolean readRuns(String text, String line, List<Run> runs) {
            int pos = 0;
            int at = 0;
            while (at < line.length()) {
                if (line.startsWith(IMG, at)) {
                    int close = line.indexOf("\">", at); //$NON-NLS-1$
                    if (close < 0) {
                        return false;
                    }
                    String key = line.substring(at + IMG.length(), close);
                    int length = consumed(text, pos, key);
                    if (length <= 0) {
                        return false;
                    }
                    runs.add(new Run(pos, pos + length, key));
                    pos += length;
                    at = close + 2;
                } else {
                    int nextImg = line.indexOf(IMG, at);
                    int end = nextImg < 0 ? line.length() : nextImg;
                    String piece = decode(line.substring(at, end));
                    if (!text.startsWith(piece, pos)) {
                        return false;
                    }
                    pos += piece.length();
                    at = end;
                }
            }
            return pos == text.length();
        }

        /**
         * The characters the legacy code took for the sequence {@code key} at
         * {@code start}: its code points, the variation selectors between them and
         * one variation selector after them ({@code EmojiUtil.java:145-177}); -1
         * when the text does not hold that sequence there.
         */
        static int consumed(String text, int start, String key) {
            String[] parts = key.split("_"); //$NON-NLS-1$
            int i = start;
            for (int p = 0; p < parts.length; p++) {
                if (p > 0) {
                    while (i < text.length() && isVariationSelector(text.codePointAt(i))) {
                        i += Character.charCount(text.codePointAt(i));
                    }
                }
                if (i >= text.length()) {
                    return -1;
                }
                int cp = text.codePointAt(i);
                if (!String.format("%04x", cp).equals(parts[p])) { //$NON-NLS-1$
                    return -1;
                }
                i += Character.charCount(cp);
            }
            if (i < text.length() && isVariationSelector(text.codePointAt(i))) {
                i += Character.charCount(text.codePointAt(i));
            }
            return i - start;
        }

        private static boolean isVariationSelector(int c) {
            return c == 0xFE0E || c == 0xFE0F;
        }
    }

    // ------------------------------------------------------------------
    // cells

    /**
     * What a cell shows.
     *
     * @param itemText the text of the table item: the name, or the whole value
     * @param text     the text drawn: the name, the value or, for a collapsed
     *                 value, its summary
     * @param prefix   the bold text before it ({@code [N chars]}), or
     *                 {@code null}
     * @param suffix   the bold text after it ({@code ...}), or {@code null}
     * @param emoji    the emoji runs of {@code text}
     * @param marks    the hits in {@code text}: {@code [start, end, current]}
     *                 with {@code current} 1 for the current hit of the tab
     */
    public record Cell(String itemText, String text, String prefix, String suffix, List<Emoji.Run> emoji,
            List<int[]> marks) {
    }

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
        Cell content = cells.apply((Integer) cell.getElement());
        cell.setText(content == null ? "" : content.itemText()); //$NON-NLS-1$
        super.update(cell);
    }

    @Override
    protected void measure(Event event, Object element) {
        Table table = (Table) event.widget;
        event.height = Math.max(event.height, lineHeight(event.gc, table.getFont()) + 2 * PADDING + 1);
    }

    /** The background of the cell: the legacy cell color, or the selection. */
    @Override
    protected void erase(Event event, Object element) {
        Table table = (Table) event.widget;
        Rectangle bounds = cellBounds(event);
        GC gc = event.gc;
        Color oldBackground = gc.getBackground();
        boolean selected = (event.detail & SWT.SELECTED) != 0;
        if (selected) {
            gc.setBackground(table.getDisplay().getSystemColor(SWT.COLOR_LIST_SELECTION));
        } else {
            Palette palette = palette(table.getBackground().getRGB(), table.getForeground().getRGB());
            gc.setBackground(new Color(column == Column.NAME ? palette.name() : palette.value()));
        }
        gc.fillRectangle(bounds);
        gc.setBackground(oldBackground);
        // the text, the selection and the hot state are drawn here, not natively
        event.detail &= ~(SWT.FOREGROUND | SWT.BACKGROUND | SWT.SELECTED | SWT.HOT);
    }

    @Override
    protected void paint(Event event, Object element) {
        int row = (Integer) element;
        Cell content = cells.apply(row);
        Table table = (Table) event.widget;
        Rectangle bounds = cellBounds(event);
        GC gc = event.gc;
        Palette palette = palette(table.getBackground().getRGB(), table.getForeground().getRGB());
        // erase took the selection state out of the event: the table tells it
        boolean selected = (event.detail & SWT.SELECTED) != 0 || table.isSelected(row);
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

    private static int lineHeight(GC gc, Font font) {
        Font old = gc.getFont();
        gc.setFont(font);
        FontMetrics metrics = gc.getFontMetrics();
        gc.setFont(old);
        return metrics.getHeight();
    }

    /**
     * Draws the cell text on one line: the line breaks and tabs as spaces, each
     * emoji run as one object replaced by its image, the hits over their colors
     * and the bold prefix and suffix of a collapsed value.
     */
    private void drawText(GC gc, Table table, Cell content, Rectangle bounds, Color foreground) {
        Font font = table.getFont();
        TextLayout layout = new TextLayout(table.getDisplay());
        try {
            layout.setFont(font);
            StringBuilder shown = new StringBuilder();
            String prefix = content.prefix() == null ? "" : content.prefix() + " "; //$NON-NLS-1$ //$NON-NLS-2$
            shown.append(prefix);
            String text = content.text();
            // positions of the text in the layout: an emoji run takes one character
            int[] at = new int[text.length() + 1];
            List<int[]> objects = new ArrayList<>();
            int runIndex = 0;
            List<Emoji.Run> runs = content.emoji();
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
            String suffix = content.suffix() == null ? "" : content.suffix(); //$NON-NLS-1$
            int suffixStart = shown.length();
            shown.append(suffix);
            if (shown.length() == 0) {
                return;
            }
            layout.setText(shown.toString());

            TextStyle normal = new TextStyle(font, foreground, null);
            layout.setStyle(normal, 0, shown.length() - 1);
            if (content.prefix() != null) {
                layout.setStyle(new TextStyle(resources.bold(font), foreground, null), 0,
                        content.prefix().length() - 1);
            }
            if (!suffix.isEmpty()) {
                layout.setStyle(new TextStyle(resources.bold(font), foreground, null), suffixStart,
                        shown.length() - 1);
            }
            for (int[] mark : content.marks()) {
                int start = Math.max(0, Math.min(mark[0], text.length()));
                int end = Math.max(start, Math.min(mark[1], text.length()));
                if (end <= start) {
                    continue;
                }
                boolean current = mark[2] != 0;
                TextStyle style = new TextStyle(font, new Color(current ? CURRENT_HIT_FOREGROUND : HIT_FOREGROUND),
                        new Color(current ? CURRENT_HIT_BACKGROUND : HIT_BACKGROUND));
                layout.setStyle(style, at[start], at[end] - 1);
            }
            int size = lineHeight(gc, font);
            FontMetrics metrics = fontMetrics(gc, font);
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

    private static FontMetrics fontMetrics(GC gc, Font font) {
        Font old = gc.getFont();
        gc.setFont(font);
        FontMetrics metrics = gc.getFontMetrics();
        gc.setFont(old);
        return metrics;
    }

    /** The cell borders of the legacy collapsed table: right and bottom, plus top on the first row and left on the first column. */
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
