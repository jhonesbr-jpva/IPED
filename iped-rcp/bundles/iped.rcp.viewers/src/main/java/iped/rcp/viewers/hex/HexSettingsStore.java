package iped.rcp.viewers.hex;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import org.eclipse.swt.graphics.RGB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.viewers.hex.HexSettings.BackgroundMode;
import iped.rcp.viewers.hex.HexSettings.CodeType;
import iped.rcp.viewers.hex.HexSettings.ColorKey;
import iped.rcp.viewers.hex.HexSettings.CursorShape;
import iped.rcp.viewers.hex.HexSettings.NumberFormat;
import iped.rcp.viewers.hex.HexSettings.PositionCodeType;
import iped.rcp.viewers.hex.HexSettings.ViewMode;

/**
 * The settings files of the hex viewer (task T130; user decision DS-09 (a) of
 * 2026-12-08; inventory VW-02, DV-105, DV-106): a UTF-8 properties file of the
 * RCP. The default settings live in {@code ~/.iped/hexviewer.properties}, read
 * on the first use of the viewer in the process and written by "save default"
 * (the legacy {@code ~/.iped/iped.hvp}, {@code HexViewerPlus.java:406-413,1242-1249});
 * "load file" and "save file" of the settings dialog read and write any file in
 * the same format ({@code :1251-1312}). The legacy {@code iped.hvp} and
 * {@code .hvp} files are never read: they hold Java-serialized
 * {@code iped.viewers.HVPSettings} objects with {@code java.awt.Color} fields
 * ({@code :3204-3291}), which the toolkit boundary of T122 does not admit
 * outside {@code iped.rcp.core.awt} (DV-105).
 *
 * <p>
 * Format: {@value #VERSION_KEY}{@code =}{@value #VERSION} and one key per
 * option of the settings dialog, in the order of the dialog, the enumerations
 * by name, the numbers in decimal, the flags as {@code true} or {@code false}
 * and the font family (none for the platform text font). The 15 colors are
 * written as {@code #rrggbb} only when the user picked them, with
 * {@value #CUSTOM_COLORS_KEY}{@code =true}; without them the colors follow the
 * theme, also after a save (DV-106). The values are escaped only where the
 * properties format needs it (a backslash, a leading blank, line breaks and
 * other control characters), so the file reads as written and
 * {@link Properties#load(Reader)} reads it back. On read, a value that is
 * invalid or out of the range of the dialog takes the legacy default of its
 * option (one WARN names the keys), as does a missing key. A file that cannot be read (an I/O
 * error, bytes that are not UTF-8, a malformed escape, more than
 * {@value #MAX_FILE_SIZE} bytes) or that has no valid {@value #VERSION_KEY}
 * reads as {@link Status#UNREADABLE} with the defaults and a WARN, as the
 * legacy {@code HVPSettings.loadObject} returned {@code null} for a corrupted
 * file. A newer {@value #VERSION_KEY} is read for the keys this version knows.
 *
 * <p>
 * A file is written to a temporary file of its folder and moved over the
 * target atomically, so another UI of the user never reads it half written.
 * The system property {@value #FILE_PROP} replaces the default file (the test
 * modules point it into their {@code target/} folder, so no test touches the
 * {@code ~/.iped} of the user). No widget and no native resource: any thread.
 */
public final class HexSettingsStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(HexSettingsStore.class);

    /** System property naming the default settings file instead of {@code ~/.iped/hexviewer.properties}. */
    public static final String FILE_PROP = "iped.rcp.hexviewer.file"; //$NON-NLS-1$

    /** Name of the default settings file, in the {@code .iped} folder of the user's home. */
    public static final String FILE_NAME = "hexviewer.properties"; //$NON-NLS-1$

    /** Extension of the settings files ("load file", "save file"). */
    public static final String EXTENSION = ".properties"; //$NON-NLS-1$

    /** Version of the format this class writes. */
    public static final int VERSION = 1;

    /** Largest file read: a settings file has about one kilobyte. */
    public static final long MAX_FILE_SIZE = 1L << 20;

    public static final String VERSION_KEY = "version"; //$NON-NLS-1$
    public static final String MODE_KEY = "mode"; //$NON-NLS-1$
    public static final String CODE_TYPE_KEY = "codeType"; //$NON-NLS-1$
    public static final String POSITION_CODE_TYPE_KEY = "positionCodeType"; //$NON-NLS-1$
    public static final String BACKGROUND_KEY = "background"; //$NON-NLS-1$
    public static final String FONT_NAME_KEY = "fontName"; //$NON-NLS-1$
    public static final String FONT_SIZE_KEY = "fontSize"; //$NON-NLS-1$
    public static final String POSITION_FORMAT_KEY = "positionFormat"; //$NON-NLS-1$
    public static final String CURSOR_SHAPE_KEY = "cursorShape"; //$NON-NLS-1$
    public static final String CURSOR_BLINK_KEY = "cursorBlink"; //$NON-NLS-1$
    public static final String BYTES_PER_LINE_KEY = "bytesPerLine"; //$NON-NLS-1$
    public static final String HEX_LOWER_CASE_KEY = "hexLowerCase"; //$NON-NLS-1$
    public static final String SHOW_HEADER_KEY = "showHeader"; //$NON-NLS-1$
    public static final String SHOW_LINE_NUMBERS_KEY = "showLineNumbers"; //$NON-NLS-1$
    public static final String LINE_BREAK_KEY = "lineBreak"; //$NON-NLS-1$
    public static final String SHOW_UNPRINTABLES_KEY = "showUnprintables"; //$NON-NLS-1$
    public static final String LINE_NUMBER_BACKGROUND_KEY = "lineNumberBackground"; //$NON-NLS-1$
    public static final String SHOW_POSITION_BAR_KEY = "showPositionBar"; //$NON-NLS-1$
    public static final String SHOW_SELECTION_BAR_KEY = "showSelectionBar"; //$NON-NLS-1$
    /** {@code true} when the file holds the colors picked by the user. */
    public static final String CUSTOM_COLORS_KEY = "colors.custom"; //$NON-NLS-1$
    /** Prefix of the color keys: {@code color.<name>}, see {@link #colorKey}. */
    public static final String COLOR_KEY_PREFIX = "color."; //$NON-NLS-1$

    /** The comment lines at the top of a written file. */
    private static final List<String> COMMENTS = List.of("# IPED analysis UI: settings of the hex viewer.", //$NON-NLS-1$
            "# The colors are written only when picked by the user (colors.custom=true); without them they follow", //$NON-NLS-1$
            "# the theme. An invalid value or one out of the range of the settings dialog reads as its default."); //$NON-NLS-1$

    private static final Pattern COLOR = Pattern.compile("#[0-9A-Fa-f]{6}"); //$NON-NLS-1$

    private static final char BYTE_ORDER_MARK = '\uFEFF';

    /** How a read went. */
    public enum Status {
        /** The file was read; invalid values took their defaults. */
        READ,
        /** There is no file: the defaults, without a log. */
        MISSING,
        /** The file could not be read or is not a settings file: the defaults, with a WARN. */
        UNREADABLE
    }

    /**
     * The outcome of a read.
     *
     * @param settings    the settings read, the defaults unless {@link Status#READ}
     * @param status      how the read went
     * @param invalidKeys the keys whose value was invalid or out of range and
     *                    took the default, in the order read
     */
    public record Loaded(HexSettings settings, Status status, List<String> invalidKeys) {
    }

    private HexSettingsStore() {
    }

    /** {@value #FILE_PROP}, else {@code <user.home>/.iped/hexviewer.properties}. */
    public static Path defaultFile() {
        String override = System.getProperty(FILE_PROP);
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".iped", FILE_NAME); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** The key of a color: {@code color.} and the lower camel case of its name ({@code color.fontMain}). */
    public static String colorKey(ColorKey key) {
        StringBuilder name = new StringBuilder(COLOR_KEY_PREFIX);
        boolean upper = false;
        for (char c : key.name().toLowerCase(Locale.ROOT).toCharArray()) {
            if (c == '_') {
                upper = true;
            } else {
                name.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return name.toString();
    }

    // ------------------------------------------------------------------
    // read

    /**
     * Reads the settings of {@code file}. Never throws: what cannot be read
     * keeps its default (see the class comment).
     */
    public static Loaded read(Path file) {
        Properties properties = new Properties();
        try {
            long size = Files.size(file);
            if (size > MAX_FILE_SIZE) {
                LOGGER.warn("{} has {} bytes, too many for a settings file of the hex viewer: the defaults apply", //$NON-NLS-1$
                        file, size);
                return unreadable();
            }
            // the strict decoder of readString fails on bytes that are not UTF-8
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (!text.isEmpty() && text.charAt(0) == BYTE_ORDER_MARK) {
                // a text editor may write one
                text = text.substring(1);
            }
            try (Reader reader = new StringReader(text)) {
                properties.load(reader);
            }
        } catch (NoSuchFileException e) {
            return new Loaded(HexSettings.defaults(), Status.MISSING, List.of());
        } catch (IOException | RuntimeException e) {
            // also the IllegalArgumentException of a malformed unicode escape
            LOGGER.warn("Could not read the hex viewer settings of {}: the defaults apply ({})", file, e.toString()); //$NON-NLS-1$
            return unreadable();
        }
        int version = version(properties.getProperty(VERSION_KEY));
        if (version < 1) {
            LOGGER.warn("{} is not a settings file of the hex viewer (no valid {}): the defaults apply", file, //$NON-NLS-1$
                    VERSION_KEY);
            return unreadable();
        }
        if (version > VERSION) {
            LOGGER.info("{} has version {} of the hex viewer settings: the keys of version {} apply", file, version, //$NON-NLS-1$
                    VERSION);
        }
        Values values = new Values(properties);
        HexSettings settings = values.settings();
        if (!values.invalid.isEmpty()) {
            LOGGER.warn("Invalid or out of range values in {} took their defaults: {}", file, values.invalid); //$NON-NLS-1$
        }
        return new Loaded(settings, Status.READ, Collections.unmodifiableList(values.invalid));
    }

    private static Loaded unreadable() {
        return new Loaded(HexSettings.defaults(), Status.UNREADABLE, List.of());
    }

    /** The version of the file, or {@code -1} when missing or not a positive integer. */
    private static int version(String value) {
        if (value == null) {
            return -1;
        }
        try {
            int version = Integer.parseInt(value.trim());
            return version >= 1 ? version : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The values of a file read: each one valid, else its default, recording the key. */
    private static final class Values {

        private final Properties properties;
        private final List<String> invalid = new ArrayList<>();

        Values(Properties properties) {
            this.properties = properties;
        }

        HexSettings settings() {
            HexSettings settings = HexSettings.defaults();
            settings.mode = choice(MODE_KEY, ViewMode.class, settings.mode);
            settings.codeType = choice(CODE_TYPE_KEY, CodeType.class, settings.codeType);
            settings.positionCodeType = choice(POSITION_CODE_TYPE_KEY, PositionCodeType.class,
                    settings.positionCodeType);
            settings.background = choice(BACKGROUND_KEY, BackgroundMode.class, settings.background);
            settings.positionFormat = choice(POSITION_FORMAT_KEY, NumberFormat.class, settings.positionFormat);
            settings.cursorShape = choice(CURSOR_SHAPE_KEY, CursorShape.class, settings.cursorShape);
            String font = properties.getProperty(FONT_NAME_KEY);
            settings.fontName = font == null || font.isBlank() ? null : font.trim();
            settings.fontSize = number(FONT_SIZE_KEY, HexSettings.MIN_FONT_SIZE, HexSettings.MAX_FONT_SIZE,
                    settings.fontSize);
            settings.cursorBlink = number(CURSOR_BLINK_KEY, HexSettings.MIN_BLINK, HexSettings.MAX_BLINK,
                    settings.cursorBlink);
            settings.bytesPerLine = number(BYTES_PER_LINE_KEY, HexSettings.MIN_BYTES_PER_LINE,
                    HexSettings.MAX_BYTES_PER_LINE, settings.bytesPerLine);
            settings.hexLowerCase = flag(HEX_LOWER_CASE_KEY, settings.hexLowerCase);
            settings.showHeader = flag(SHOW_HEADER_KEY, settings.showHeader);
            settings.showLineNumbers = flag(SHOW_LINE_NUMBERS_KEY, settings.showLineNumbers);
            settings.lineBreak = flag(LINE_BREAK_KEY, settings.lineBreak);
            settings.showUnprintables = flag(SHOW_UNPRINTABLES_KEY, settings.showUnprintables);
            settings.lineNumberBackground = flag(LINE_NUMBER_BACKGROUND_KEY, settings.lineNumberBackground);
            settings.showPositionBar = flag(SHOW_POSITION_BAR_KEY, settings.showPositionBar);
            settings.showSelectionBar = flag(SHOW_SELECTION_BAR_KEY, settings.showSelectionBar);
            if (flag(CUSTOM_COLORS_KEY, false)) {
                for (ColorKey key : ColorKey.values()) {
                    settings.setColor(key, color(colorKey(key), settings.color(key)));
                }
            }
            return settings;
        }

        /** An enumeration constant by name (any case), else {@code fallback}. */
        private <E extends Enum<E>> E choice(String key, Class<E> type, E fallback) {
            String value = properties.getProperty(key);
            if (value == null) {
                return fallback;
            }
            try {
                return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                invalid.add(key);
                return fallback;
            }
        }

        /** A decimal number from {@code min} to {@code max}, else {@code fallback}. */
        private int number(String key, int min, int max, int fallback) {
            String value = properties.getProperty(key);
            if (value == null) {
                return fallback;
            }
            try {
                int number = Integer.parseInt(value.trim());
                if (number >= min && number <= max) {
                    return number;
                }
            } catch (NumberFormatException e) {
                // invalid, below
            }
            invalid.add(key);
            return fallback;
        }

        /** {@code true} or {@code false} (any case), else {@code fallback}. */
        private boolean flag(String key, boolean fallback) {
            String value = properties.getProperty(key);
            if (value == null) {
                return fallback;
            }
            String trimmed = value.trim();
            if ("true".equalsIgnoreCase(trimmed)) { //$NON-NLS-1$
                return true;
            }
            if ("false".equalsIgnoreCase(trimmed)) { //$NON-NLS-1$
                return false;
            }
            invalid.add(key);
            return fallback;
        }

        /** A color as {@code #rrggbb} (any case), else {@code fallback}. */
        private RGB color(String key, RGB fallback) {
            String value = properties.getProperty(key);
            if (value == null) {
                return fallback;
            }
            String trimmed = value.trim();
            if (!COLOR.matcher(trimmed).matches()) {
                invalid.add(key);
                return fallback;
            }
            int rgb = Integer.parseInt(trimmed.substring(1), 16);
            return new RGB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
        }
    }

    // ------------------------------------------------------------------
    // write

    /**
     * Writes {@code settings} to {@code file} in UTF-8, through a temporary
     * file of its folder moved over it atomically; creates the folder.
     *
     * @throws IOException if the folder or the file cannot be written
     */
    public static void write(Path file, HexSettings settings) throws IOException {
        Path target = file.toAbsolutePath().normalize();
        Path folder = target.getParent();
        if (folder != null) {
            Files.createDirectories(folder);
        }
        Map<String, String> entries = entries(settings);
        Path temp = target.resolveSibling(target.getFileName() + "." + ProcessHandle.current().pid() + "." //$NON-NLS-1$ //$NON-NLS-2$
                + System.nanoTime() + ".tmp"); //$NON-NLS-1$
        try {
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE)) {
                String newLine = System.lineSeparator();
                for (String comment : COMMENTS) {
                    writer.write(comment);
                    writer.write(newLine);
                }
                for (Map.Entry<String, String> entry : entries.entrySet()) {
                    writer.write(entry.getKey());
                    writer.write('=');
                    writer.write(escape(entry.getValue()));
                    writer.write(newLine);
                }
            }
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * The keys and values of {@code settings} as {@link #write} writes them,
     * in the order of the settings dialog (the legacy {@code saveSettings},
     * {@code HexViewerPlus.java:1782-1817}): the version, the flags, the
     * choices, the font and the numbers, then the colors when picked.
     */
    static Map<String, String> entries(HexSettings settings) {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(VERSION_KEY, Integer.toString(VERSION));
        entries.put(SHOW_POSITION_BAR_KEY, Boolean.toString(settings.showPositionBar));
        entries.put(SHOW_SELECTION_BAR_KEY, Boolean.toString(settings.showSelectionBar));
        entries.put(LINE_NUMBER_BACKGROUND_KEY, Boolean.toString(settings.lineNumberBackground));
        entries.put(LINE_BREAK_KEY, Boolean.toString(settings.lineBreak));
        entries.put(SHOW_UNPRINTABLES_KEY, Boolean.toString(settings.showUnprintables));
        entries.put(HEX_LOWER_CASE_KEY, Boolean.toString(settings.hexLowerCase));
        entries.put(MODE_KEY, settings.mode.name());
        entries.put(SHOW_HEADER_KEY, Boolean.toString(settings.showHeader));
        entries.put(SHOW_LINE_NUMBERS_KEY, Boolean.toString(settings.showLineNumbers));
        entries.put(POSITION_FORMAT_KEY, settings.positionFormat.name());
        entries.put(CODE_TYPE_KEY, settings.codeType.name());
        entries.put(POSITION_CODE_TYPE_KEY, settings.positionCodeType.name());
        if (settings.fontName != null && !settings.fontName.isBlank()) {
            entries.put(FONT_NAME_KEY, settings.fontName);
        }
        entries.put(FONT_SIZE_KEY, Integer.toString(settings.fontSize));
        entries.put(BACKGROUND_KEY, settings.background.name());
        entries.put(BYTES_PER_LINE_KEY, Integer.toString(settings.bytesPerLine));
        entries.put(CURSOR_SHAPE_KEY, settings.cursorShape.name());
        entries.put(CURSOR_BLINK_KEY, Integer.toString(settings.cursorBlink));
        entries.put(CUSTOM_COLORS_KEY, Boolean.toString(settings.hasCustomColors()));
        if (settings.hasCustomColors()) {
            for (ColorKey key : ColorKey.values()) {
                RGB rgb = settings.color(key);
                entries.put(colorKey(key), String.format(Locale.ROOT, "#%02x%02x%02x", rgb.red, rgb.green, rgb.blue)); //$NON-NLS-1$
            }
        }
        return entries;
    }

    /**
     * {@code value} as a value of a properties line: a backslash doubled, a
     * leading blank escaped (the format drops it), the line breaks, tab and
     * form feed as their escapes and the other control characters as unicode
     * escapes; the rest as it is, {@code #} and {@code =} included (they only
     * mean something at the start of a line or in a key).
     */
    static String escape(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> escaped.append("\\\\"); //$NON-NLS-1$
                case '\t' -> escaped.append("\\t"); //$NON-NLS-1$
                case '\n' -> escaped.append("\\n"); //$NON-NLS-1$
                case '\r' -> escaped.append("\\r"); //$NON-NLS-1$
                case '\f' -> escaped.append("\\f"); //$NON-NLS-1$
                case ' ' -> escaped.append(i == 0 ? "\\ " : " "); //$NON-NLS-1$ //$NON-NLS-2$
                default -> {
                    if (c < 0x20 || c == 0x7F) {
                        escaped.append(String.format(Locale.ROOT, "\\u%04X", (int) c)); //$NON-NLS-1$
                    } else {
                        escaped.append(c);
                    }
                }
            }
        }
        return escaped.toString();
    }
}
