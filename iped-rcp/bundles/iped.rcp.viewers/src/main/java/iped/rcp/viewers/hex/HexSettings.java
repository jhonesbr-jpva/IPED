package iped.rcp.viewers.hex;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

import org.eclipse.swt.graphics.RGB;

/**
 * Settings of the SWT hex viewer (task T130, inventory VW-02): every option of
 * the legacy settings dialog ({@code HexViewerPlus.java:782-1837}) with the
 * defaults of the legacy {@code HVPSettings} ({@code HexViewerPlus.java:3204-3291})
 * and the same ranges (font size 1-50, cursor blink 50-950 ms in steps of 50,
 * bytes per line 1-999).
 *
 * <p>
 * {@link HexSettingsStore} reads and writes them as a UTF-8 properties file
 * (user decision DS-09 (a) of 2026-12-08): the default in
 * {@code ~/.iped/hexviewer.properties} and the files of "load file" and "save
 * file"; the legacy {@code ~/.iped/iped.hvp} and {@code .hvp} files (Java
 * serialized, with {@code java.awt.Color} fields) are not read (DV-105).
 *
 * <p>
 * Pure value class (colors as {@link RGB}, no widget, no native resource), so
 * the formatting helpers can be tested headless.
 */
public final class HexSettings {

    /** Smallest and largest font size of the legacy spinner. */
    public static final int MIN_FONT_SIZE = 1;
    public static final int MAX_FONT_SIZE = 50;
    /** Range and step of the legacy cursor blink spinner (milliseconds). */
    public static final int MIN_BLINK = 50;
    public static final int MAX_BLINK = 950;
    public static final int BLINK_STEP = 50;
    /** Range of the legacy "bytes per line" spinner. */
    public static final int MIN_BYTES_PER_LINE = 1;
    public static final int MAX_BYTES_PER_LINE = 999;

    /** What the code area shows (legacy {@code ViewMode}). */
    public enum ViewMode {
        DUAL, CODE_MATRIX, TEXT_PREVIEW
    }

    /** How each byte is written in the code area (legacy {@code CodeType}). */
    public enum CodeType {
        BINARY(8, 2), OCTAL(3, 8), DECIMAL(3, 10), HEXADECIMAL(2, 16);

        private final int digits;
        private final int radix;

        CodeType(int digits, int radix) {
            this.digits = digits;
            this.radix = radix;
        }

        /** Characters of one byte (legacy {@code CodeType.getMaxDigits()}). */
        public int digits() {
            return digits;
        }

        public int radix() {
            return radix;
        }
    }

    /** Base of the line numbers and of the header (legacy {@code PositionCodeType}). */
    public enum PositionCodeType {
        OCTAL(8), DECIMAL(10), HEXADECIMAL(16);

        private final int radix;

        PositionCodeType(int radix) {
            this.radix = radix;
        }

        public int radix() {
            return radix;
        }
    }

    /** Background of the lines (legacy {@code BackgroundMode}). */
    public enum BackgroundMode {
        NONE, PLAIN, STRIPPED, GRIDDED
    }

    /** Base of the position and selection fields of the bars (legacy {@code formatoNumero}). */
    public enum NumberFormat {
        BINARY(2), OCTAL(8), DECIMAL(10), HEXADECIMAL(16);

        private final int radix;

        NumberFormat(int radix) {
            this.radix = radix;
        }

        public int radix() {
            return radix;
        }

        /**
         * The value as the legacy bars wrote it:
         * {@code String.format("%x"|"%d"|"%o", value).toUpperCase()}, or
         * {@code Long.toBinaryString} for binary.
         */
        public String format(long value) {
            return switch (this) {
                case BINARY -> Long.toBinaryString(value);
                case OCTAL -> Long.toOctalString(value);
                case DECIMAL -> Long.toString(value);
                case HEXADECIMAL -> Long.toHexString(value).toUpperCase(Locale.ROOT);
            };
        }
    }

    /**
     * Cursor shapes, in the order of the legacy combo (the values of DeltaHex
     * {@code CodeAreaCaret.CursorShape}).
     */
    public enum CursorShape {
        LINE_BOTTOM, LINE_TOP, LINE_LEFT, LINE_RIGHT, DOUBLE_BOTTOM, DOUBLE_TOP, DOUBLE_LEFT, DOUBLE_RIGHT,
        QUARTER_BOTTOM, QUARTER_TOP, QUARTER_LEFT, QUARTER_RIGHT, HALF_BOTTOM, HALF_TOP, HALF_LEFT, HALF_RIGHT, BOX,
        FRAME, CORNERS, BOTTOM_CORNERS
    }

    /** The 15 colors of the legacy settings dialog. */
    public enum ColorKey {
        FONT_MAIN, FONT_ALT, BACKGROUND_MAIN, BACKGROUND_ALT, SELECTION_MAIN_TEXT, SELECTION_MAIN_BACKGROUND,
        SELECTION_MIRROR_TEXT, SELECTION_MIRROR_BACKGROUND, FOUND_MATCH_TEXT, FOUND_MATCH_BACKGROUND,
        CURRENT_MATCH_TEXT, CURRENT_MATCH_BACKGROUND, CURSOR, HEADER_TEXT, HEADER_BACKGROUND
    }

    private static final RGB BLACK = new RGB(0, 0, 0);
    private static final RGB WHITE = new RGB(255, 255, 255);
    private static final RGB GRAY = new RGB(128, 128, 128);

    public ViewMode mode = ViewMode.DUAL;
    public CodeType codeType = CodeType.HEXADECIMAL;
    public PositionCodeType positionCodeType = PositionCodeType.HEXADECIMAL;
    public BackgroundMode background = BackgroundMode.STRIPPED;
    /** Font family, or {@code null} for the platform text font (the legacy logical {@code Font.MONOSPACED}). */
    public String fontName;
    /** Legacy font size: pixels at 72 dpi, as the Swing {@code Font} took it. */
    public int fontSize = 13;
    public NumberFormat positionFormat = NumberFormat.HEXADECIMAL;
    public CursorShape cursorShape = CursorShape.DOUBLE_LEFT;
    public boolean hexLowerCase;
    public boolean showHeader = true;
    public boolean showLineNumbers = true;
    /** Line break: the bytes per line follow the width of the viewer (legacy wrap mode). */
    public boolean lineBreak = true;
    public boolean showUnprintables;
    /** Merge the header and line number column with the layout (legacy {@code lineNumberBackground}). */
    public boolean lineNumberBackground = true;
    public boolean showPositionBar = true;
    public boolean showSelectionBar = true;
    public int cursorBlink = 450;
    public int bytesPerLine = 16;

    private final Map<ColorKey, RGB> colors = new EnumMap<>(ColorKey.class);
    /**
     * Whether the colors were chosen by the user: otherwise they follow the
     * theme, as the legacy viewer did while there was no settings file
     * ({@code HexViewerPlus.java:418-446}), and also after a save, since the
     * settings file then holds no color (DV-106).
     */
    private boolean customColors;

    private HexSettings() {
        colors.put(ColorKey.FONT_MAIN, BLACK);
        colors.put(ColorKey.FONT_ALT, BLACK);
        colors.put(ColorKey.BACKGROUND_MAIN, new RGB(246, 248, 253));
        colors.put(ColorKey.BACKGROUND_ALT, new RGB(230, 232, 237));
        colors.put(ColorKey.SELECTION_MAIN_TEXT, WHITE);
        colors.put(ColorKey.SELECTION_MAIN_BACKGROUND, new RGB(0, 0, 255));
        colors.put(ColorKey.SELECTION_MIRROR_TEXT, WHITE);
        colors.put(ColorKey.SELECTION_MIRROR_BACKGROUND, new RGB(149, 149, 149));
        colors.put(ColorKey.FOUND_MATCH_TEXT, BLACK);
        colors.put(ColorKey.FOUND_MATCH_BACKGROUND, new RGB(255, 255, 0));
        colors.put(ColorKey.CURRENT_MATCH_TEXT, BLACK);
        colors.put(ColorKey.CURRENT_MATCH_BACKGROUND, new RGB(0, 255, 0));
        colors.put(ColorKey.CURSOR, BLACK);
        colors.put(ColorKey.HEADER_TEXT, new RGB(28, 31, 37));
        colors.put(ColorKey.HEADER_BACKGROUND, new RGB(188, 191, 197));
    }

    /** The legacy defaults ({@code HVPSettings}). */
    public static HexSettings defaults() {
        return new HexSettings();
    }

    /** A copy of these settings. */
    public HexSettings copy() {
        HexSettings copy = new HexSettings();
        copy.copyFrom(this);
        return copy;
    }

    /** Takes every value of {@code other}. */
    public void copyFrom(HexSettings other) {
        mode = other.mode;
        codeType = other.codeType;
        positionCodeType = other.positionCodeType;
        background = other.background;
        fontName = other.fontName;
        fontSize = other.fontSize;
        positionFormat = other.positionFormat;
        cursorShape = other.cursorShape;
        hexLowerCase = other.hexLowerCase;
        showHeader = other.showHeader;
        showLineNumbers = other.showLineNumbers;
        lineBreak = other.lineBreak;
        showUnprintables = other.showUnprintables;
        lineNumberBackground = other.lineNumberBackground;
        showPositionBar = other.showPositionBar;
        showSelectionBar = other.showSelectionBar;
        cursorBlink = other.cursorBlink;
        bytesPerLine = other.bytesPerLine;
        colors.clear();
        colors.putAll(other.colors);
        customColors = other.customColors;
    }

    /** The color chosen for {@code key} (the legacy default until the user picks one). */
    public RGB color(ColorKey key) {
        return colors.get(key);
    }

    /** Sets a color picked by the user: from then on the colors no longer follow the theme. */
    public void setColor(ColorKey key, RGB rgb) {
        colors.put(key, rgb);
        customColors = true;
    }

    /**
     * Sets a color the user picked while the viewer showed {@code shown} (task
     * T267): the first color picked over colors that follow the theme keeps
     * the other ones as they were shown, the mix of a dark theme too, as the
     * legacy viewer, whose settings already held the colors of its theme
     * ({@code HexViewerPlus.java:432-442}); from then on the colors no longer
     * follow the theme.
     *
     * @param shown the colors the viewer paints with ({@link #palette}), or
     *              {@code null} for the colors of these settings
     */
    public void setColor(ColorKey key, RGB rgb, Map<ColorKey, RGB> shown) {
        if (!customColors && shown != null) {
            colors.putAll(shown);
        }
        setColor(key, rgb);
    }

    /** Whether the user picked the colors (they then ignore the theme). */
    public boolean hasCustomColors() {
        return customColors;
    }

    /**
     * The colors to paint with on a viewer of the given theme colors. While the
     * user picked none, a dark theme mixes them as the legacy viewer did with
     * the {@code Viewer.background}/{@code Viewer.foreground} of its dark
     * themes ({@code HexViewerPlus.java:432-442}); a light theme keeps the
     * legacy defaults, as the legacy light theme (without those keys) did.
     *
     * @param background background of the viewer under the current theme
     * @param foreground foreground of the viewer under the current theme
     */
    public Map<ColorKey, RGB> palette(RGB background, RGB foreground) {
        Map<ColorKey, RGB> palette = new EnumMap<>(colors);
        if (!customColors && isDark(background)) {
            palette.put(ColorKey.FONT_MAIN, foreground);
            palette.put(ColorKey.FONT_ALT, foreground);
            palette.put(ColorKey.BACKGROUND_MAIN, mix(background, GRAY, 0.9));
            palette.put(ColorKey.BACKGROUND_ALT, mix(background, GRAY, 0.8));
            palette.put(ColorKey.CURSOR, foreground);
            palette.put(ColorKey.HEADER_TEXT, mix(foreground, GRAY, 0.4));
            palette.put(ColorKey.HEADER_BACKGROUND, mix(background, GRAY, 0.4));
        }
        return palette;
    }

    /** Whether {@code rgb} is a dark background (perceived luminance below the middle). */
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
    // formatting (legacy DeltaHex CodeAreaUtils and DefaultCodeAreaCommandHandler)

    /**
     * Writes the code of {@code value} into {@code target} at {@code offset}:
     * {@link CodeType#digits()} characters, zero-padded (legacy
     * {@code CodeAreaUtils.byteToCharsCode}).
     */
    public static void appendCode(byte value, CodeType type, boolean lowerCase, char[] target, int offset) {
        int unsigned = value & 0xFF;
        int radix = type.radix();
        for (int i = type.digits() - 1; i >= 0; i--) {
            int digit = unsigned % radix;
            unsigned /= radix;
            char c = Character.forDigit(digit, radix);
            target[offset + i] = lowerCase ? c : Character.toUpperCase(c);
        }
    }

    /**
     * The character the text preview paints for {@code c}: the DeltaHex
     * unprintable characters mapping ({@code buildUnprintableCharactersMapping})
     * with "show all characters", otherwise a blank for control characters.
     */
    public static char printable(char c, boolean showUnprintables) {
        if (c == ' ') {
            return showUnprintables ? '·' : ' ';
        }
        if (c < 32 || c == 127) {
            if (!showUnprintables) {
                return ' ';
            }
            return switch (c) {
                case '\t' -> '»';
                case '\r' -> '¤';
                case '\n' -> '¶';
                case 127 -> '°';
                default -> (char) (0x2400 + c);
            };
        }
        if (Character.isISOControl(c)) {
            return ' ';
        }
        return c;
    }

    /** The code of one byte. */
    public static String code(byte value, CodeType type, boolean lowerCase) {
        char[] chars = new char[type.digits()];
        appendCode(value, type, lowerCase, chars, 0);
        return new String(chars);
    }

    /**
     * Text of "copy hexadecimal" (legacy {@code copyAsCode}): the codes of the
     * bytes in the code type of the viewer, separated by one space, without a
     * trailing one ({@code DefaultCodeAreaCommandHandler.CodeDataClipboardData}).
     */
    public static String codeText(byte[] data, int length, CodeType type, boolean lowerCase) {
        if (length <= 0) {
            return ""; //$NON-NLS-1$
        }
        int cell = type.digits() + 1;
        char[] chars = new char[length * cell - 1];
        Arrays.fill(chars, ' ');
        for (int i = 0; i < length; i++) {
            appendCode(data[i], type, lowerCase, chars, i * cell);
        }
        return new String(chars);
    }

    /**
     * The {@code width} lowest digits of a non-negative position in
     * {@code radix}, zero-filled, upper case unless {@code lowerCase}: the
     * DeltaHex {@code CodeAreaUtils.longToBaseCode(..., fillZeros = true, ...)}
     * of the line numbers and of the header (whose columns have as many digits
     * as a code, so column 256 of a hexadecimal header reads {@code 00}, as in
     * the legacy viewer).
     */
    public static String position(long value, int radix, int width, boolean lowerCase) {
        char[] digits = new char[Math.max(0, width)];
        long rest = value;
        for (int i = digits.length - 1; i >= 0; i--) {
            char c = Character.forDigit((int) (rest % radix), radix);
            digits[i] = lowerCase ? c : Character.toUpperCase(c);
            rest /= radix;
        }
        return new String(digits);
    }

    /**
     * Digits of the line numbers of {@code size} bytes in {@code radix}: the
     * digits of {@code size}, the largest position the caret reaches. The
     * legacy automatic length ({@code ceil(log(size) / log(radix))}) is one
     * digit short when the size is a power of the base, cutting the number of
     * the last, empty line; here it is complete.
     */
    public static int positionDigits(long size, int radix) {
        return Long.toString(Math.max(0, size), radix).length();
    }
}
