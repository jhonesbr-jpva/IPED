package iped.rcp.viewers.hex;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.ScrollBar;

import iped.rcp.viewers.hex.HexSettings.BackgroundMode;
import iped.rcp.viewers.hex.HexSettings.ColorKey;
import iped.rcp.viewers.hex.HexSettings.CursorShape;
import iped.rcp.viewers.hex.HexSettings.ViewMode;

/**
 * Virtual code area of the SWT hex viewer (task T130, inventory VW-02): the
 * SWT counterpart of the DeltaHex {@code CodeArea} the legacy
 * {@code HexViewerPlus} used, read only. Only the visible lines are read and
 * painted, from a {@link HexDataSource}; positions are {@code long} and the
 * vertical scroll bar is scaled when the lines do not fit in an {@code int},
 * so contents of several gigabytes are browsed with bounded memory.
 *
 * <p>
 * What it keeps from the legacy code area: the code matrix (binary, octal,
 * decimal or hexadecimal) and the text preview in the selected charset
 * (single-byte charsets through a 256-entry table, multi-byte ones decoding
 * from each position, as DeltaHex did), the line numbers and header in the
 * position code type, the background modes, the line break (bytes per line
 * following the width), the selection mirrored between the two sections, the
 * search matches painted with the found/current colors, the 20 cursor shapes
 * with blinking, and the DeltaHex selection semantics
 * ({@code SelectionRange}: {@code getFirst}/{@code getLast} inclusive, a
 * shift-move selects the bytes between the anchor and the caret, a selection
 * set from a block includes its end).
 *
 * <p>
 * Colors (task T267): while the user picked none, the code area mixes its own
 * background and foreground as the legacy viewer mixed those of its theme
 * ({@link HexSettings#palette}); the dark theme of the application gives them
 * by the class name of this canvas ({@code css/dark.css}).
 *
 * <p>
 * UI thread only.
 */
public final class HexCanvas extends Canvas {

    private static final int PAD = 4;

    private HexDataSource data = new HexDataSource();
    private HexSettings settings = HexSettings.defaults();
    private Charset charset = Charset.defaultCharset();
    /** TEXT_PREVIEW after a read error (legacy {@code fireReadError}), else {@code null}. */
    private ViewMode modeOverride;

    private long caret;
    private boolean textSection;
    /** DeltaHex {@code SelectionRange} start and end; no selection when {@code selStart < 0}. */
    private long selStart = -1;
    private long selEnd = -1;
    private List<HexSearchJob.Match> matches = List.of();
    private int currentMatch = -1;
    /** Longest match, to find the matches of a line by binary search. */
    private int longestMatch;

    private long topLine;
    private int leftPx;

    // metrics and resources
    private Font font;
    private int charWidth = 8;
    private int lineHeight = 16;
    private int bytesPerLine = 16;
    private int lineNumberChars;
    private int lineNumberWidth;
    private int headerHeight;
    private int codeX;
    private int previewX;
    private int contentWidth;
    private int visibleLines = 1;
    private ScrollMap scrollMap = new ScrollMap(1, 1);
    private byte[] lineBuffer = new byte[16];
    private final char[] codeChars = new char[8];
    private char[] charTable;
    private Charset charTableCharset;
    private int maxBytesPerChar = 1;
    private final Map<ColorKey, Color> colors = new EnumMap<>(ColorKey.class);
    private RGB paletteBackground;
    private RGB paletteForeground;
    private HexSettings paletteSettings;

    private boolean caretOn = true;
    private boolean dragging;
    private final Runnable blink = this::blink;

    private final List<Runnable> caretListeners = new ArrayList<>();
    private final List<Runnable> selectionListeners = new ArrayList<>();

    public HexCanvas(Composite parent) {
        super(parent, SWT.DOUBLE_BUFFERED | SWT.V_SCROLL | SWT.H_SCROLL | SWT.NO_BACKGROUND);
        applyFont();
        addListener(SWT.Paint, this::paint);
        addListener(SWT.Resize, event -> relayout());
        addListener(SWT.MouseDown, this::mouseDown);
        addListener(SWT.MouseMove, this::mouseMove);
        addListener(SWT.MouseUp, event -> dragging = false);
        addListener(SWT.KeyDown, this::keyDown);
        addListener(SWT.Traverse, this::traverse);
        addListener(SWT.FocusIn, event -> restartBlink());
        addListener(SWT.FocusOut, event -> {
            caretOn = true;
            redraw();
        });
        addListener(SWT.Dispose, event -> disposeResources());
        getVerticalBar().addListener(SWT.Selection, event -> {
            topLine = scrollMap.top(getVerticalBar().getSelection());
            redraw();
        });
        getHorizontalBar().addListener(SWT.Selection, event -> {
            leftPx = getHorizontalBar().getSelection();
            redraw();
        });
    }

    // ------------------------------------------------------------------
    // model

    /**
     * Shows {@code source} from its start (legacy {@code loadFile}: position
     * reset, matches cleared). The canvas does not close the previous source:
     * its owner does.
     */
    public void setDataSource(HexDataSource source) {
        HexDataSource shown = source == null ? new HexDataSource() : source;
        data = shown;
        Display display = getDisplay();
        data.setReadErrorListener(() -> {
            if (!display.isDisposed()) {
                // the switch runs later: by then another content may be shown,
                // which must not inherit the text preview of this one
                display.asyncExec(() -> {
                    if (data == shown) {
                        readError();
                    }
                });
            }
        });
        // a read that failed while the content was prepared: legacy fireReadError
        modeOverride = data.hasReadError() ? ViewMode.TEXT_PREVIEW : null;
        caret = 0;
        selStart = selEnd = -1;
        matches = List.of();
        longestMatch = 0;
        currentMatch = -1;
        topLine = 0;
        leftPx = 0;
        relayout();
        fireCaret();
        fireSelection();
    }

    /** The shown content. */
    public HexDataSource getDataSource() {
        return data;
    }

    /** Applies {@code newSettings} (a copy is kept). */
    public void setSettings(HexSettings newSettings) {
        settings = newSettings.copy();
        applyFont();
        relayout();
        restartBlink();
    }

    /** Charset of the text preview. */
    public Charset getCharset() {
        return charset;
    }

    public void setCharset(Charset newCharset) {
        charset = newCharset;
        charTable = null;
        redraw();
    }

    /** The view mode in effect: the settings', or the text preview after a read error. */
    public ViewMode effectiveMode() {
        return modeOverride != null ? modeOverride : settings.mode;
    }

    private void readError() {
        if (isDisposed()) {
            return;
        }
        // legacy fireReadError: text preview, position reset
        modeOverride = ViewMode.TEXT_PREVIEW;
        caret = 0;
        selStart = selEnd = -1;
        topLine = 0;
        leftPx = 0;
        relayout();
        fireCaret();
        fireSelection();
    }

    /**
     * The caret position, from 0 to the size of the content (DeltaHex
     * {@code getCaretPosition().getDataPosition()}); not {@code getCaret()},
     * which {@link Canvas} already declares for the SWT caret.
     */
    public long caretPosition() {
        return caret;
    }

    /** Moves the caret (clamped to the content) without touching the selection. */
    public void setCaretPosition(long position) {
        caret = Math.max(0, Math.min(position, data.size()));
        caretOn = true;
        redraw();
        fireCaret();
    }

    /** Whether the text preview is the active section (DeltaHex {@code Section.TEXT_PREVIEW}). */
    public boolean isTextSectionActive() {
        ViewMode mode = effectiveMode();
        return mode == ViewMode.TEXT_PREVIEW || (mode == ViewMode.DUAL && textSection);
    }

    public void setTextSectionActive(boolean text) {
        textSection = text;
        redraw();
    }

    /** Whether there is a selection. */
    public boolean hasSelection() {
        return selStart >= 0;
    }

    /** DeltaHex {@code SelectionRange.getFirst()}, or -1 without a selection. */
    public long selectionFirst() {
        if (selStart < 0) {
            return -1;
        }
        return selEnd >= selStart ? selStart : selEnd;
    }

    /** DeltaHex {@code SelectionRange.getLast()} (inclusive), or -1 without a selection. */
    public long selectionLast() {
        if (selStart < 0) {
            return -1;
        }
        return selEnd >= selStart ? selEnd : selStart - 1;
    }

    /** Sets the selection as DeltaHex {@code new SelectionRange(start, end)} did. */
    public void setSelection(long start, long end) {
        selStart = start;
        selEnd = end;
        redraw();
        fireSelection();
    }

    public void clearSelection() {
        if (selStart >= 0) {
            selStart = selEnd = -1;
            redraw();
            fireSelection();
        }
    }

    /** Legacy {@code selectAll}: {@code SelectionRange(0, size - 1)} when there is content. */
    public void selectAll() {
        long size = data.size();
        if (size > 0) {
            setSelection(0, size - 1);
        }
    }

    /** The search matches, sorted by position, and none current. */
    public void setMatches(List<HexSearchJob.Match> newMatches) {
        matches = newMatches == null ? List.of() : List.copyOf(newMatches);
        longestMatch = 0;
        for (HexSearchJob.Match match : matches) {
            longestMatch = Math.max(longestMatch, match.length());
        }
        currentMatch = -1;
        redraw();
    }

    public List<HexSearchJob.Match> getMatches() {
        return matches;
    }

    public int getCurrentMatch() {
        return currentMatch;
    }

    public void setCurrentMatch(int index) {
        currentMatch = index;
        redraw();
    }

    public void addCaretListener(Runnable listener) {
        caretListeners.add(listener);
    }

    public void addSelectionListener(Runnable listener) {
        selectionListeners.add(listener);
    }

    private void fireCaret() {
        for (Runnable listener : caretListeners) {
            listener.run();
        }
    }

    private void fireSelection() {
        for (Runnable listener : selectionListeners) {
            listener.run();
        }
    }

    /** Scrolls so that {@code position} is visible (legacy {@code revealPosition}). */
    public void revealPosition(long position) {
        long line = Math.max(0, position) / bytesPerLine;
        if (line < topLine) {
            topLine = line;
        } else if (line >= topLine + visibleLines) {
            topLine = line - visibleLines + 1;
        }
        topLine = Math.max(0, Math.min(topLine, ScrollMap.maxTop(totalLines(), visibleLines)));
        int column = (int) (Math.max(0, position) % bytesPerLine);
        int width = Math.max(0, getClientArea().width - lineNumberWidth);
        int x = (isTextSectionActive() ? previewX + column * charWidth : codeX + column * cellWidth())
                - lineNumberWidth;
        if (x < leftPx) {
            leftPx = Math.max(0, x);
        } else if (x + cellWidth() > leftPx + width) {
            leftPx = Math.max(0, x + cellWidth() - width);
        }
        updateScrollBars();
        redraw();
    }

    // ------------------------------------------------------------------
    // probes (tests)

    /** First line shown. */
    public long topLine() {
        return topLine;
    }

    /** Bytes per line in effect. */
    public int bytesPerLine() {
        return bytesPerLine;
    }

    /** Lines that fit in the view. */
    public int visibleLines() {
        return visibleLines;
    }

    /** Height of a line, in points. */
    public int lineHeight() {
        return lineHeight;
    }

    /** Height of the header above the lines, in points (0 without the header). */
    public int headerHeight() {
        return headerHeight;
    }

    // ------------------------------------------------------------------
    // layout

    private void applyFont() {
        Font old = font;
        String name = settings.fontName;
        if (name == null || name.isBlank()) {
            name = defaultFontName();
        }
        // legacy sizes are pixels at 72 dpi (Swing): 13 → 10 points
        int points = Math.max(1, Math.round(settings.fontSize * 0.75f));
        font = new Font(getDisplay(), new FontData(name, points, SWT.NORMAL));
        GC gc = new GC(this);
        try {
            gc.setFont(font);
            int width = 0;
            for (char c : "0123456789ABCDEFW".toCharArray()) { //$NON-NLS-1$
                width = Math.max(width, gc.textExtent(String.valueOf(c)).x);
            }
            charWidth = Math.max(1, width);
            lineHeight = Math.max(1, gc.getFontMetrics().getHeight());
        } finally {
            gc.dispose();
        }
        if (old != null && !old.isDisposed()) {
            old.dispose();
        }
    }

    /** Family of the platform text font (the legacy logical {@code Font.MONOSPACED}). */
    static String defaultFontName() {
        FontData[] text = JFaceResources.getTextFont().getFontData();
        return text.length > 0 ? text[0].getName() : "Monospaced"; //$NON-NLS-1$
    }

    /**
     * The font family of a settings file as this system names it, or
     * {@code null} (the platform text font) when it is blank or the system has
     * no scalable font of that family, the fonts the settings dialog offers:
     * the legacy {@code getAndVerifyFontName} fell back to
     * {@code Font.MONOSPACED} for a font missing from the system
     * ({@code HexViewerPlus.java:1680-1691}). UI thread.
     */
    static String installedFont(Display display, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String family = name.trim();
        if (family.equalsIgnoreCase(defaultFontName())) {
            return defaultFontName();
        }
        for (FontData data : display.getFontList(family, true)) {
            if (family.equalsIgnoreCase(data.getName())) {
                return data.getName();
            }
        }
        return null;
    }

    private int cellWidth() {
        return (settings.codeType.digits() + 1) * charWidth;
    }

    private long totalLines() {
        return data.size() / bytesPerLine + 1;
    }

    /** Recomputes the geometry and the scroll bars after a change of size, content or settings. */
    private void relayout() {
        if (isDisposed()) {
            return;
        }
        Rectangle client = getClientArea();
        ViewMode mode = effectiveMode();
        boolean code = mode != ViewMode.TEXT_PREVIEW;
        boolean preview = mode != ViewMode.CODE_MATRIX;
        int radix = settings.positionCodeType.radix();
        lineNumberChars = settings.showLineNumbers ? Math.max(1, HexSettings.positionDigits(data.size(), radix)) : 0;
        lineNumberWidth = settings.showLineNumbers ? (lineNumberChars + 1) * charWidth + PAD : 0;
        headerHeight = settings.showHeader ? lineHeight + 2 : 0;
        int cell = cellWidth();
        if (settings.lineBreak) {
            int available = client.width - lineNumberWidth - 2 * PAD;
            int perByte = (code ? cell : 0) + (preview ? charWidth : 0);
            int fixed = code && preview ? charWidth : 0;
            bytesPerLine = Math.max(1, (available - fixed) / Math.max(1, perByte));
        } else {
            bytesPerLine = Math.max(HexSettings.MIN_BYTES_PER_LINE,
                    Math.min(HexSettings.MAX_BYTES_PER_LINE, settings.bytesPerLine));
        }
        codeX = lineNumberWidth + PAD;
        previewX = code ? codeX + bytesPerLine * cell + charWidth : codeX;
        contentWidth = (preview ? previewX + bytesPerLine * charWidth : codeX + bytesPerLine * cell) + PAD;
        visibleLines = Math.max(1, (client.height - headerHeight) / lineHeight);
        if (lineBuffer.length < bytesPerLine) {
            lineBuffer = new byte[bytesPerLine];
        }
        topLine = Math.max(0, Math.min(topLine, ScrollMap.maxTop(totalLines(), visibleLines)));
        updateScrollBars();
        redraw();
    }

    private void updateScrollBars() {
        Rectangle client = getClientArea();
        long lines = totalLines();
        scrollMap = new ScrollMap(lines, visibleLines);
        ScrollBar vertical = getVerticalBar();
        if (lines > visibleLines) {
            vertical.setValues(scrollMap.selection(topLine), 0, scrollMap.maximum(), scrollMap.thumb(), 1,
                    Math.max(1, scrollMap.thumb() - 1));
            vertical.setEnabled(true);
        } else {
            topLine = 0;
            vertical.setValues(0, 0, 1, 1, 1, 1);
            vertical.setEnabled(false);
        }
        ScrollBar horizontal = getHorizontalBar();
        if (contentWidth > client.width && client.width > 0) {
            leftPx = Math.min(leftPx, contentWidth - client.width);
            horizontal.setValues(leftPx, 0, contentWidth, client.width, charWidth, Math.max(1, client.width / 2));
            horizontal.setEnabled(true);
        } else {
            leftPx = 0;
            horizontal.setValues(0, 0, 1, 1, 1, 1);
            horizontal.setEnabled(false);
        }
    }

    private void setTopLine(long line) {
        topLine = Math.max(0, Math.min(line, ScrollMap.maxTop(totalLines(), visibleLines)));
        getVerticalBar().setSelection(scrollMap.selection(topLine));
        redraw();
    }

    // ------------------------------------------------------------------
    // painting

    private void paint(Event event) {
        GC gc = event.gc;
        Rectangle client = getClientArea();
        updatePalette();
        gc.setFont(font);
        Color base = settings.background == BackgroundMode.NONE ? getBackground() : colors.get(ColorKey.BACKGROUND_MAIN);
        gc.setBackground(base);
        gc.fillRectangle(client);

        ViewMode mode = effectiveMode();
        boolean code = mode != ViewMode.TEXT_PREVIEW;
        boolean preview = mode != ViewMode.CODE_MATRIX;
        boolean textActive = isTextSectionActive();
        long size = data.size();
        int digits = settings.codeType.digits();
        int cell = cellWidth();
        int[] matchAt = new int[bytesPerLine];

        for (int row = 0; row <= visibleLines; row++) {
            long line = topLine + row;
            long lineStart = line * bytesPerLine;
            if (lineStart > size || lineStart < 0) {
                break;
            }
            int y = headerHeight + row * lineHeight;
            int count = (int) Math.min(bytesPerLine, size - lineStart);
            count = count <= 0 ? 0 : data.read(lineStart, lineBuffer, 0, count);
            boolean alternate = (line & 1) == 1;
            Color lineBackground = lineBackground(alternate);
            if (lineBackground != null) {
                gc.setBackground(lineBackground);
                gc.fillRectangle(lineNumberWidth, y, client.width - lineNumberWidth, lineHeight);
            }
            Color text = colors.get(alternate && stripes() ? ColorKey.FONT_ALT : ColorKey.FONT_MAIN);
            markMatches(lineStart, count, matchAt);
            for (int j = 0; j < count; j++) {
                long position = lineStart + j;
                byte value = lineBuffer[j];
                boolean selected = isSelected(position);
                if (code) {
                    int x = codeX + j * cell - leftPx;
                    if (x + cell >= lineNumberWidth && x < client.width) {
                        Color gridBackground = settings.background == BackgroundMode.GRIDDED && (j & 1) == 1
                                ? colors.get(alternate ? ColorKey.BACKGROUND_MAIN : ColorKey.BACKGROUND_ALT)
                                : null;
                        drawCell(gc, x, y, digits * charWidth, selected, !textActive, matchAt[j], text, gridBackground);
                        HexSettings.appendCode(value, settings.codeType, settings.hexLowerCase, codeChars, 0);
                        gc.drawString(new String(codeChars, 0, digits), x, y, true);
                    }
                }
                if (preview) {
                    int x = previewX + j * charWidth - leftPx;
                    if (x + charWidth >= lineNumberWidth && x < client.width) {
                        drawCell(gc, x, y, charWidth, selected, textActive, matchAt[j], text, null);
                        char c = previewChar(lineBuffer, j, count);
                        if (c != ' ') {
                            gc.drawString(String.valueOf(c), x, y, true);
                        }
                    }
                }
            }
            if (line == caret / bytesPerLine) {
                paintCaret(gc, y, (int) (caret % bytesPerLine), code, preview, textActive);
            }
            if (settings.showLineNumbers) {
                Color numbersBackground = settings.lineNumberBackground
                        ? (lineBackground != null ? lineBackground : base)
                        : colors.get(ColorKey.HEADER_BACKGROUND);
                gc.setBackground(numbersBackground);
                gc.fillRectangle(0, y, lineNumberWidth, lineHeight);
                gc.setForeground(colors.get(ColorKey.HEADER_TEXT));
                gc.drawString(HexSettings.position(lineStart, settings.positionCodeType.radix(), lineNumberChars,
                        settings.hexLowerCase), PAD, y, true);
            }
        }
        int linesBottom = headerHeight + (int) Math.min(visibleLines + 1L, totalLines() - topLine) * lineHeight;
        if (settings.showLineNumbers && linesBottom < client.height) {
            gc.setBackground(settings.lineNumberBackground ? base : colors.get(ColorKey.HEADER_BACKGROUND));
            gc.fillRectangle(0, linesBottom, lineNumberWidth, client.height - linesBottom);
        }
        if (settings.showHeader) {
            paintHeader(gc, client, code, digits, cell);
        }
    }

    private void paintHeader(GC gc, Rectangle client, boolean code, int digits, int cell) {
        gc.setBackground(colors.get(ColorKey.HEADER_BACKGROUND));
        gc.fillRectangle(0, 0, client.width, headerHeight);
        gc.setForeground(colors.get(ColorKey.HEADER_TEXT));
        int radix = settings.positionCodeType.radix();
        // DeltaHex paintHeader: the column numbers over the code area only
        for (int j = 0; code && j < bytesPerLine; j++) {
            int x = codeX + j * cell - leftPx;
            if (x + cell >= lineNumberWidth && x < client.width) {
                gc.drawString(HexSettings.position(j, radix, digits, settings.hexLowerCase), x, 1, true);
            }
        }
        if (settings.showLineNumbers) {
            gc.setBackground(colors.get(ColorKey.HEADER_BACKGROUND));
            gc.fillRectangle(0, 0, lineNumberWidth, headerHeight);
        }
    }

    private boolean stripes() {
        return settings.background == BackgroundMode.STRIPPED || settings.background == BackgroundMode.GRIDDED;
    }

    private Color lineBackground(boolean alternate) {
        return switch (settings.background) {
            case NONE -> null;
            case PLAIN -> colors.get(ColorKey.BACKGROUND_MAIN);
            case STRIPPED, GRIDDED -> colors.get(alternate ? ColorKey.BACKGROUND_ALT : ColorKey.BACKGROUND_MAIN);
        };
    }

    /**
     * Background and text color of one cell: the selection wins over the
     * matches (DeltaHex {@code HighlightCodeAreaPainter}); the active section
     * shows the main selection colors, the other one the mirror colors.
     */
    private void drawCell(GC gc, int x, int y, int width, boolean selected, boolean activeSection, int match,
            Color text, Color gridBackground) {
        Color background = gridBackground;
        Color foreground = text;
        if (selected) {
            background = colors.get(activeSection ? ColorKey.SELECTION_MAIN_BACKGROUND
                    : ColorKey.SELECTION_MIRROR_BACKGROUND);
            foreground = colors.get(activeSection ? ColorKey.SELECTION_MAIN_TEXT : ColorKey.SELECTION_MIRROR_TEXT);
        } else if (match >= 0) {
            boolean current = match == currentMatch;
            background = colors.get(current ? ColorKey.CURRENT_MATCH_BACKGROUND : ColorKey.FOUND_MATCH_BACKGROUND);
            foreground = colors.get(current ? ColorKey.CURRENT_MATCH_TEXT : ColorKey.FOUND_MATCH_TEXT);
        }
        if (background != null) {
            gc.setBackground(background);
            gc.fillRectangle(x, y, width, lineHeight);
        }
        gc.setForeground(foreground);
    }

    private boolean isSelected(long position) {
        return selStart >= 0 && position >= selectionFirst() && position <= selectionLast();
    }

    /** For each byte of the line, the index of the match covering it, or -1. */
    private void markMatches(long lineStart, int count, int[] matchAt) {
        Arrays.fill(matchAt, -1);
        if (matches.isEmpty() || count == 0) {
            return;
        }
        long lineEnd = lineStart + count;
        int index = firstMatchEndingAfter(lineStart);
        for (int i = index; i < matches.size(); i++) {
            HexSearchJob.Match match = matches.get(i);
            if (match.position() >= lineEnd) {
                break;
            }
            long from = Math.max(match.position(), lineStart);
            long to = Math.min(match.position() + match.length(), lineEnd);
            for (long p = from; p < to; p++) {
                int j = (int) (p - lineStart);
                if (matchAt[j] < 0 || i == currentMatch) {
                    matchAt[j] = i;
                }
            }
        }
    }

    /**
     * Index of the first match (sorted by position) that may cover
     * {@code position}: the first one starting after {@code position} minus
     * the longest match.
     */
    private int firstMatchEndingAfter(long position) {
        long from = position - longestMatch;
        int low = 0;
        int high = matches.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (matches.get(mid).position() <= from) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /**
     * The preview character of the byte at {@code index} of the line: a
     * 256-entry table for single-byte charsets, a decode from that byte for
     * multi-byte ones (DeltaHex {@code DefaultCodeAreaPainter}); control
     * characters are blank, or their DeltaHex symbol with "show all
     * characters".
     */
    private char previewChar(byte[] line, int index, int count) {
        prepareCharTable();
        char c;
        if (maxBytesPerChar > 1) {
            int length = Math.min(maxBytesPerChar, count - index);
            String decoded = new String(line, index, length, charset);
            c = decoded.isEmpty() ? ' ' : decoded.charAt(0);
        } else {
            c = charTable[line[index] & 0xFF];
        }
        return HexSettings.printable(c, settings.showUnprintables);
    }

    private void prepareCharTable() {
        if (charTable != null && charTableCharset == charset) {
            return;
        }
        charTable = new char[256];
        byte[] one = new byte[1];
        for (int b = 0; b < 256; b++) {
            one[0] = (byte) b;
            String decoded = new String(one, charset);
            charTable[b] = decoded.isEmpty() ? ' ' : decoded.charAt(0);
        }
        float max;
        try {
            max = charset.newEncoder().maxBytesPerChar();
        } catch (UnsupportedOperationException e) {
            max = 1;
        }
        maxBytesPerChar = Math.max(1, (int) Math.ceil(max));
        charTableCharset = charset;
    }

    private void paintCaret(GC gc, int y, int column, boolean code, boolean preview, boolean textActive) {
        Color cursor = colors.get(ColorKey.CURSOR);
        gc.setForeground(cursor);
        gc.setBackground(cursor);
        int digits = settings.codeType.digits();
        int codeLeft = codeX + column * cellWidth() - leftPx;
        int previewLeft = previewX + column * charWidth - leftPx;
        if (code && preview) {
            // the other section shows a mirror frame
            gc.setLineStyle(SWT.LINE_DOT);
            if (textActive) {
                gc.drawRectangle(codeLeft, y, digits * charWidth - 1, lineHeight - 1);
            } else {
                gc.drawRectangle(previewLeft, y, charWidth - 1, lineHeight - 1);
            }
            gc.setLineStyle(SWT.LINE_SOLID);
        }
        if (!caretOn) {
            return;
        }
        int x = textActive ? previewLeft : codeLeft;
        int width = textActive ? charWidth : digits * charWidth;
        if (!textActive && !code) {
            return;
        }
        drawCursorShape(gc, settings.cursorShape, x, y, width, lineHeight);
    }

    /** Draws a cursor shape in the colors of {@code gc}; also used by the example of the settings dialog. */
    static void drawCursorShape(GC gc, CursorShape shape, int x, int y, int w, int h) {
        switch (shape) {
            case BOX -> gc.fillRectangle(x, y, w, h);
            case FRAME -> gc.drawRectangle(x, y, w - 1, h - 1);
            case CORNERS -> {
                int q = Math.max(2, Math.min(w, h) / 4);
                corner(gc, x, y, q, 1, 1);
                corner(gc, x + w - 1, y, q, -1, 1);
                corner(gc, x, y + h - 1, q, 1, -1);
                corner(gc, x + w - 1, y + h - 1, q, -1, -1);
            }
            case BOTTOM_CORNERS -> {
                int q = Math.max(2, Math.min(w, h) / 4);
                corner(gc, x, y + h - 1, q, 1, -1);
                corner(gc, x + w - 1, y + h - 1, q, -1, -1);
            }
            default -> {
                String name = shape.name();
                int thickness;
                boolean horizontal = name.endsWith("_BOTTOM") || name.endsWith("_TOP"); //$NON-NLS-1$ //$NON-NLS-2$
                int extent = horizontal ? h : w;
                if (name.startsWith("LINE")) { //$NON-NLS-1$
                    thickness = 1;
                } else if (name.startsWith("DOUBLE")) { //$NON-NLS-1$
                    thickness = 2;
                } else if (name.startsWith("QUARTER")) { //$NON-NLS-1$
                    thickness = Math.max(1, extent / 4);
                } else {
                    thickness = Math.max(1, extent / 2);
                }
                if (name.endsWith("_BOTTOM")) { //$NON-NLS-1$
                    gc.fillRectangle(x, y + h - thickness, w, thickness);
                } else if (name.endsWith("_TOP")) { //$NON-NLS-1$
                    gc.fillRectangle(x, y, w, thickness);
                } else if (name.endsWith("_LEFT")) { //$NON-NLS-1$
                    gc.fillRectangle(x, y, thickness, h);
                } else {
                    gc.fillRectangle(x + w - thickness, y, thickness, h);
                }
            }
        }
    }

    private static void corner(GC gc, int x, int y, int length, int dx, int dy) {
        gc.drawLine(x, y, x + dx * length, y);
        gc.drawLine(x, y, x, y + dy * length);
    }

    /**
     * The colors the code area paints with now (task T267): those the user
     * picked, or, while there are none, the legacy mix of the colors the theme
     * gives the code area ({@link #paletteOf}). UI thread.
     */
    public Map<ColorKey, RGB> palette() {
        return paletteOf(settings);
    }

    /**
     * The colors a code area with {@code values} paints with under the theme
     * of now (task T267, {@link HexSettings#palette}): the dark theme of the
     * application styles this canvas by its class name ({@code css/dark.css},
     * whose {@code Canvas} rule does not reach a subclass), so its own
     * background and foreground follow the theme, at the start and on a live
     * switch; the native theme leaves the widget defaults. UI thread.
     */
    public Map<ColorKey, RGB> paletteOf(HexSettings values) {
        return values.palette(getBackground().getRGB(), getForeground().getRGB());
    }

    private void updatePalette() {
        RGB background = getBackground().getRGB();
        RGB foreground = getForeground().getRGB();
        if (!colors.isEmpty() && settings == paletteSettings && background.equals(paletteBackground)
                && foreground.equals(paletteForeground)) {
            return;
        }
        colors.clear();
        for (Map.Entry<ColorKey, RGB> entry : settings.palette(background, foreground).entrySet()) {
            colors.put(entry.getKey(), new Color(entry.getValue()));
        }
        paletteBackground = background;
        paletteForeground = foreground;
        paletteSettings = settings;
    }

    // ------------------------------------------------------------------
    // caret blinking

    private void restartBlink() {
        caretOn = true;
        if (!isDisposed()) {
            getDisplay().timerExec(-1, blink);
            if (isFocusControl()) {
                getDisplay().timerExec(settings.cursorBlink, blink);
            }
            redraw();
        }
    }

    private void blink() {
        if (isDisposed() || !isFocusControl()) {
            caretOn = true;
            return;
        }
        caretOn = !caretOn;
        redraw();
        getDisplay().timerExec(settings.cursorBlink, blink);
    }

    // ------------------------------------------------------------------
    // input

    private void mouseDown(Event event) {
        if (event.button != 1) {
            return;
        }
        forceFocus();
        long position = positionAt(event.x, event.y, true);
        if (position < 0) {
            return;
        }
        if ((event.stateMask & SWT.SHIFT) != 0) {
            moveCaret(position, true);
        } else {
            moveCaret(position, false);
        }
        dragging = true;
    }

    private void mouseMove(Event event) {
        if (!dragging || (event.stateMask & SWT.BUTTON1) == 0) {
            return;
        }
        Rectangle client = getClientArea();
        if (event.y < headerHeight && topLine > 0) {
            setTopLine(topLine - 1);
        } else if (event.y > client.height && topLine < ScrollMap.maxTop(totalLines(), visibleLines)) {
            setTopLine(topLine + 1);
        }
        long position = positionAt(event.x, Math.max(headerHeight, Math.min(event.y, client.height - 1)), false);
        if (position >= 0 && position != caret) {
            moveCaret(position, true);
        }
    }

    /**
     * Data position under a point; with {@code chooseSection} the section
     * under the point becomes the active one.
     */
    private long positionAt(int x, int y, boolean chooseSection) {
        ViewMode mode = effectiveMode();
        boolean code = mode != ViewMode.TEXT_PREVIEW;
        boolean preview = mode != ViewMode.CODE_MATRIX;
        int row = Math.max(0, (y - headerHeight) / lineHeight);
        long line = topLine + row;
        int px = x + leftPx;
        boolean inPreview;
        if (code && preview) {
            inPreview = px >= previewX - charWidth / 2;
        } else {
            inPreview = preview;
        }
        int column;
        if (inPreview) {
            column = (px - previewX) / charWidth;
        } else {
            column = (px - codeX) / cellWidth();
        }
        column = Math.max(0, Math.min(column, bytesPerLine - 1));
        if (chooseSection && code && preview) {
            textSection = inPreview;
        }
        long position = line * bytesPerLine + column;
        return Math.max(0, Math.min(position, data.size()));
    }

    private void keyDown(Event event) {
        boolean shift = (event.stateMask & SWT.SHIFT) != 0;
        boolean mod1 = (event.stateMask & SWT.MOD1) != 0;
        long size = data.size();
        long target;
        switch (event.keyCode) {
            case SWT.ARROW_LEFT -> target = caret - 1;
            case SWT.ARROW_RIGHT -> target = caret + 1;
            case SWT.ARROW_UP -> target = caret - bytesPerLine;
            case SWT.ARROW_DOWN -> target = caret + bytesPerLine <= size ? caret + bytesPerLine : caret;
            case SWT.PAGE_UP -> {
                target = caret - (long) bytesPerLine * visibleLines;
                setTopLine(topLine - visibleLines);
            }
            case SWT.PAGE_DOWN -> {
                target = caret + (long) bytesPerLine * visibleLines;
                setTopLine(topLine + visibleLines);
            }
            case SWT.HOME -> target = mod1 ? 0 : caret - caret % bytesPerLine;
            case SWT.END -> target = mod1 ? size : Math.min(caret - caret % bytesPerLine + bytesPerLine - 1, size);
            default -> {
                return;
            }
        }
        if (target < 0) {
            target = event.keyCode == SWT.ARROW_UP ? caret : 0;
        }
        moveCaret(Math.min(target, size), shift);
        event.doit = false;
    }

    private void traverse(Event event) {
        switch (event.detail) {
            case SWT.TRAVERSE_TAB_NEXT, SWT.TRAVERSE_TAB_PREVIOUS -> {
                if (effectiveMode() == ViewMode.DUAL) {
                    // DeltaHex: Tab switches between the code and the text sections
                    textSection = !textSection;
                    event.doit = false;
                    event.detail = SWT.TRAVERSE_NONE;
                    redraw();
                }
            }
            case SWT.TRAVERSE_ARROW_NEXT, SWT.TRAVERSE_ARROW_PREVIOUS, SWT.TRAVERSE_PAGE_NEXT,
                    SWT.TRAVERSE_PAGE_PREVIOUS -> event.doit = false;
            default -> {
                // Escape and Return keep their meaning
            }
        }
    }

    /**
     * Moves the caret; with {@code extend} the selection follows DeltaHex
     * {@code updateSelection}: the bytes between the anchor (the start of the
     * selection, or the old caret) and the new caret.
     */
    private void moveCaret(long position, boolean extend) {
        long old = caret;
        long target = Math.max(0, Math.min(position, data.size()));
        if (extend) {
            if (selStart >= 0) {
                if (selStart == target) {
                    selStart = selEnd = -1;
                } else {
                    selEnd = selStart < target ? target - 1 : target;
                }
            } else if (old != target) {
                selStart = old;
                selEnd = old < target ? target - 1 : target;
            }
            fireSelection();
        } else if (selStart >= 0) {
            selStart = selEnd = -1;
            fireSelection();
        }
        caret = target;
        caretOn = true;
        revealPosition(target);
        fireCaret();
    }

    private void disposeResources() {
        getDisplay().timerExec(-1, blink);
        if (font != null && !font.isDisposed()) {
            font.dispose();
        }
        colors.clear();
        data.close();
    }

    /**
     * Mapping between the line index and the scroll bar, scaled when the
     * lines do not fit in an {@code int} (contents of several gigabytes with
     * few bytes per line). Pure arithmetic, tested headless.
     */
    public static final class ScrollMap {

        /** Largest scroll bar maximum used. */
        public static final int MAX = 1 << 30;

        private final long lines;
        private final long visible;
        private final long scale;

        public ScrollMap(long lines, long visible) {
            this.lines = Math.max(1, lines);
            this.visible = Math.max(1, visible);
            this.scale = Math.max(1, (this.lines + MAX - 1) / MAX);
        }

        /** Lines per scroll bar unit. */
        public long scale() {
            return scale;
        }

        /** Scroll bar maximum. */
        public int maximum() {
            return (int) ((lines + scale - 1) / scale);
        }

        /** Scroll bar thumb: the visible lines, in scroll bar units. */
        public int thumb() {
            return (int) Math.max(1, Math.min(maximum(), visible / scale));
        }

        /** Scroll bar selection showing {@code topLine} first. */
        public int selection(long topLine) {
            return (int) Math.min(maximum(), Math.max(0, topLine) / scale);
        }

        /** The first line shown for a scroll bar selection. */
        public long top(int selection) {
            return Math.max(0, Math.min((long) selection * scale, maxTop(lines, visible)));
        }

        /** Largest first line: the last page of lines. */
        public static long maxTop(long lines, long visible) {
            return Math.max(0, lines - visible);
        }
    }
}
