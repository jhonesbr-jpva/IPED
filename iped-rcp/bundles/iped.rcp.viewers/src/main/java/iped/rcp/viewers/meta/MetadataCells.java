package iped.rcp.viewers.meta;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.swt.SWTException;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.viewers.meta.MetadataRows.Row;
import iped.rcp.viewers.meta.MetadataRows.Tab;
import iped.utils.EmojiUtil;

/**
 * What the cells of the item metadata tables show (task T131, inventory
 * VW-32), without any widget: the {@link MetadataCellPainter} draws it, and the
 * parity harness checks it in a plain JVM.
 * <ul>
 * <li>the hits of the highlight terms in the names and the values, found as
 * the legacy {@code HtmlViewer.highlightNode} found them in a text node
 * ({@link #findHits}), rows in order and the name before the value, each one
 * once (divergence DV-107: the legacy page counted a hit of the first 32
 * characters of a collapsed value twice, in the summary and in the hidden
 * text);</li>
 * <li>the emoji of the texts drawn, where the legacy page put images
 * ({@link Emoji}, the legacy {@code EmojiUtil} called);</li>
 * <li>the colors of the legacy page under the theme ({@link #palette},
 * {@code MetadataViewer.java:194-206}) and of the legacy hits
 * ({@code HtmlViewer.java:47-48}).</li>
 * </ul>
 */
public final class MetadataCells {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataCells.class);

    /** Legacy hit colors ({@code HtmlViewer.java:47}: {@code color:#2F3603; background-color:#FDFE2D}). */
    public static final RGB HIT_FOREGROUND = new RGB(0x2F, 0x36, 0x03);
    public static final RGB HIT_BACKGROUND = new RGB(0xFD, 0xFE, 0x2D);
    /** Legacy current hit colors ({@code HtmlViewer.java:48}: {@code color:#2F0201; background-color:#F79131}). */
    public static final RGB CURRENT_HIT_FOREGROUND = new RGB(0x2F, 0x02, 0x01);
    public static final RGB CURRENT_HIT_BACKGROUND = new RGB(0xF7, 0x91, 0x31);

    /** {@code java.awt.Color.gray}, the color the legacy dark page mixed with. */
    public static final RGB GRAY = new RGB(128, 128, 128);

    /** The fixed grays of the legacy light page ({@code MetadataViewer.java:194-196}) and its black borders. */
    public static final RGB LIGHT_HEADER = new RGB(0xD7, 0xD7, 0xD7);
    public static final RGB LIGHT_CELL = new RGB(0xF2, 0xF2, 0xF2);
    public static final RGB LIGHT_BORDER = new RGB(0, 0, 0);

    /** The bold ellipsis after the summary of a collapsed value. */
    public static final String ELLIPSIS = "..."; //$NON-NLS-1$

    private MetadataCells() {
    }

    /** The two columns of the tables. */
    public enum Column {
        /** The localized field name ({@code td.s1}). */
        NAME,
        /** The value ({@code td.s2}). */
        VALUE
    }

    // ------------------------------------------------------------------
    // colors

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
     * term is ignored (the legacy loop would never end on it).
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
            if (term == null || idx >= rest.length()) {
                return; // no hit, or the lower case grew past the text
            }
            int cut = Math.min(rest.length(), idx + term.length());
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
     * line per text, and its HTML is read back — the {@code <img class="e...">}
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
        public static int consumed(String text, int start, String key) {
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
    // the cells of a tab

    /**
     * One hit of a tab.
     *
     * @param row    the row
     * @param column the cell of the row
     * @param start  first character of the hit in the name or in the whole value
     * @param end    character after it
     */
    public record Hit(int row, Column column, int start, int end) {
    }

    /**
     * What a cell shows.
     *
     * @param itemText the text of the table item: the name, or the whole value
     * @param text     the text drawn: the name, the value or, for a collapsed
     *                 value, its summary
     * @param prefix   the bold text before it ({@code [N chars]}), or
     *                 {@code null}
     * @param suffix   the bold text after it ({@value MetadataCells#ELLIPSIS}),
     *                 or {@code null}
     * @param emoji    the emoji runs of {@code text}
     * @param marks    the hits in {@code text}: {@code [start, end, current]}
     *                 with {@code current} 1 for the current hit of the tab
     */
    public record Cell(String itemText, String text, String prefix, String suffix, List<Emoji.Run> emoji,
            List<int[]> marks) {
    }

    /**
     * The cells of one tab: the emoji of the texts drawn, the hits and the
     * current hit (the first one after a load, as the legacy page made its
     * first hit the current one). The hits and runs are made off the UI thread;
     * the current hit then belongs to the UI thread.
     */
    public static final class TabCells {

        private final Tab tab;
        private final List<List<Emoji.Run>> nameRuns;
        private final List<List<Emoji.Run>> shownRuns;
        private final List<Hit> hits;
        /** Index of the first hit of each row, and the number of hits at the end. */
        private final int[] firstHit;
        private int current;

        private TabCells(Tab tab, List<List<Emoji.Run>> nameRuns, List<List<Emoji.Run>> shownRuns, List<Hit> hits) {
            this.tab = tab;
            this.nameRuns = nameRuns;
            this.shownRuns = shownRuns;
            this.hits = List.copyOf(hits);
            int rows = tab.rows().size();
            firstHit = new int[rows + 1];
            int hit = 0;
            for (int row = 0; row <= rows; row++) {
                while (hit < this.hits.size() && this.hits.get(hit).row() < row) {
                    hit++;
                }
                firstHit[row] = hit;
            }
            current = this.hits.isEmpty() ? -1 : 0;
        }

        /**
         * The cells of {@code tab} with the hits of {@code terms} (in the
         * legacy order of the terms): rows in order, the name before the value.
         */
        public static TabCells of(Tab tab, List<String> terms) {
            List<Row> rows = tab.rows();
            List<String> texts = new ArrayList<>(rows.size() * 2);
            for (Row row : rows) {
                texts.add(row.name());
                texts.add(row.collapsed() ? row.summary() : row.value());
            }
            List<List<Emoji.Run>> runs = Emoji.runs(texts);
            List<List<Emoji.Run>> nameRuns = new ArrayList<>(rows.size());
            List<List<Emoji.Run>> shownRuns = new ArrayList<>(rows.size());
            List<Hit> hits = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                nameRuns.add(runs.get(2 * i));
                shownRuns.add(runs.get(2 * i + 1));
                Row row = rows.get(i);
                for (int[] hit : findHits(row.name(), terms)) {
                    hits.add(new Hit(i, Column.NAME, hit[0], hit[1]));
                }
                for (int[] hit : findHits(row.value(), terms)) {
                    hits.add(new Hit(i, Column.VALUE, hit[0], hit[1]));
                }
            }
            return new TabCells(tab, nameRuns, shownRuns, hits);
        }

        /** The tab. */
        public Tab tab() {
            return tab;
        }

        /** The hits, in order. */
        public List<Hit> hits() {
            return hits;
        }

        /** The current hit, -1 when there is none. */
        public int current() {
            return current;
        }

        /** Makes hit {@code index} the current one. */
        public void setCurrent(int index) {
            if (index < -1 || index >= hits.size()) {
                throw new IndexOutOfBoundsException(index);
            }
            current = index;
        }

        /** The hits of {@code row}, as {@code [first, end)} indices of {@link #hits()}. */
        public int[] hitsOfRow(int row) {
            return new int[] { firstHit[row], firstHit[row + 1] };
        }

        /** The cell of {@code row} in {@code column}, or {@code null} past the rows. */
        public Cell cell(int row, Column column) {
            List<Row> rows = tab.rows();
            if (row < 0 || row >= rows.size()) {
                return null;
            }
            Row r = rows.get(row);
            List<int[]> marks = new ArrayList<>();
            for (int i = firstHit[row]; i < firstHit[row + 1]; i++) {
                Hit hit = hits.get(i);
                if (hit.column() == column) {
                    marks.add(new int[] { hit.start(), hit.end(), i == current ? 1 : 0 });
                }
            }
            if (column == Column.NAME) {
                return new Cell(r.name(), r.name(), null, null, nameRuns.get(row), marks);
            }
            if (r.collapsed()) {
                return new Cell(r.value(), r.summary(), r.lengthLabel(), ELLIPSIS, shownRuns.get(row), marks);
            }
            return new Cell(r.value(), r.value(), null, null, shownRuns.get(row), marks);
        }
    }
}
