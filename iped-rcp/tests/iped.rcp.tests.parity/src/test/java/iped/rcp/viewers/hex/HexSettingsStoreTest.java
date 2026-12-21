package iped.rcp.viewers.hex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.viewers.hex.HexSettings.BackgroundMode;
import iped.rcp.viewers.hex.HexSettings.CodeType;
import iped.rcp.viewers.hex.HexSettings.ColorKey;
import iped.rcp.viewers.hex.HexSettings.CursorShape;
import iped.rcp.viewers.hex.HexSettings.NumberFormat;
import iped.rcp.viewers.hex.HexSettings.PositionCodeType;
import iped.rcp.viewers.hex.HexSettings.ViewMode;
import iped.rcp.viewers.hex.HexSettingsStore.Loaded;
import iped.rcp.viewers.hex.HexSettingsStore.Status;

/**
 * T130 (user decision DS-09 (a) of 2026-12-08; inventory VW-02, DV-105,
 * DV-106) — the settings file of the hex viewer, headless: every option of
 * the settings dialog goes to {@code ~/.iped/hexviewer.properties} (or the
 * file of {@code -Diped.rcp.hexviewer.file}, which the harness points into
 * {@code target/}) and back in UTF-8 with {@code version=1}; the values out
 * of the ranges of the dialog and the invalid ones take the legacy defaults;
 * a missing file gives the defaults, as does one that cannot be read or is
 * not a settings file (no legacy {@code .hvp}, which is Java serialized, is
 * read); the 15 colors are written only when the user picked them, so the
 * colors of a file without them follow the theme; the write goes through a
 * temporary file moved over the target, leaving no other file. The system
 * property of this JVM is put back after each test.
 */
class HexSettingsStoreTest {

    @TempDir
    Path folder;

    private String saved;

    @BeforeEach
    void saveTheProperty() {
        saved = System.getProperty(HexSettingsStore.FILE_PROP);
    }

    @AfterEach
    void restoreTheProperty() {
        if (saved == null) {
            System.clearProperty(HexSettingsStore.FILE_PROP);
        } else {
            System.setProperty(HexSettingsStore.FILE_PROP, saved);
        }
    }

    // ------------------------------------------------------------------
    // the file

    @Test
    void theDefaultFileIsInTheIpedFolderOfTheUserUnlessThePropertyMovesIt() {
        assertNotNull(saved, "the harness must point -D" + HexSettingsStore.FILE_PROP
                + " into target/, so no test touches ~/.iped/hexviewer.properties");
        assertTrue(Path.of(saved).getFileName().toString().equals(HexSettingsStore.FILE_NAME), saved);
        assertFalse(Path.of(saved).toAbsolutePath().normalize()
                .startsWith(Path.of(System.getProperty("user.home"), ".iped")), saved);

        System.clearProperty(HexSettingsStore.FILE_PROP);
        assertEquals(Path.of(System.getProperty("user.home"), ".iped", "hexviewer.properties"),
                HexSettingsStore.defaultFile());
        Path moved = folder.resolve("moved").resolve(HexSettingsStore.FILE_NAME);
        System.setProperty(HexSettingsStore.FILE_PROP, " " + moved + " ");
        assertEquals(moved.toAbsolutePath().normalize(), HexSettingsStore.defaultFile(), "the harness moves the file");
    }

    @Test
    void theDefaultsGoAndComeBackWithoutColors() throws IOException {
        Path file = folder.resolve(".iped").resolve(HexSettingsStore.FILE_NAME);
        HexSettingsStore.write(file, HexSettings.defaults());

        Properties written = load(file);
        assertEquals("1", written.getProperty("version"));
        assertEquals("false", written.getProperty("colors.custom"));
        assertNull(written.getProperty("fontName"), "the platform text font has no key");
        assertTrue(written.stringPropertyNames().stream().noneMatch(k -> k.startsWith("color.")),
                "no color unless picked: " + written);
        assertEquals(new TreeSet<>(List.of("version", "mode", "codeType", "positionCodeType", "background",
                "positionFormat", "cursorShape", "fontSize", "cursorBlink", "bytesPerLine", "hexLowerCase",
                "showHeader", "showLineNumbers", "lineBreak", "showUnprintables", "lineNumberBackground",
                "showPositionBar", "showSelectionBar", "colors.custom")), written.stringPropertyNames());
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("# IPED analysis UI: settings of the hex viewer." + System.lineSeparator()), text);
        List<String> keys = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.startsWith("#")) {
                keys.add(line.substring(0, line.indexOf('=')));
            }
        }
        assertEquals(List.of("version", "showPositionBar", "showSelectionBar", "lineNumberBackground", "lineBreak",
                "showUnprintables", "hexLowerCase", "mode", "showHeader", "showLineNumbers", "positionFormat", "codeType",
                "positionCodeType", "fontSize", "background", "bytesPerLine", "cursorShape", "cursorBlink",
                "colors.custom"), keys, "the version first, then the order of the settings dialog");
        assertTrue(text.contains("bytesPerLine=16") && text.contains("codeType=HEXADECIMAL")
                && text.contains("cursorShape=DOUBLE_LEFT") && text.contains("lineBreak=true"), text);

        Loaded loaded = HexSettingsStore.read(file);
        assertEquals(Status.READ, loaded.status());
        assertEquals(List.of(), loaded.invalidKeys());
        assertEquals(snapshot(HexSettings.defaults()), snapshot(loaded.settings()));
        assertNoTemporaryFile(file);
    }

    @Test
    void everyOptionGoesAndComesBackInUtf8() throws IOException {
        HexSettings settings = HexSettings.defaults();
        settings.mode = ViewMode.TEXT_PREVIEW;
        settings.codeType = CodeType.BINARY;
        settings.positionCodeType = PositionCodeType.OCTAL;
        settings.background = BackgroundMode.GRIDDED;
        // a family name outside Latin-1, with a separator of the format in it
        settings.fontName = "ＭＳ ゴシック=#1";
        settings.fontSize = HexSettings.MAX_FONT_SIZE;
        settings.positionFormat = NumberFormat.DECIMAL;
        settings.cursorShape = CursorShape.BOTTOM_CORNERS;
        settings.cursorBlink = HexSettings.MAX_BLINK;
        settings.bytesPerLine = HexSettings.MAX_BYTES_PER_LINE;
        settings.hexLowerCase = true;
        settings.showHeader = false;
        settings.showLineNumbers = false;
        settings.lineBreak = false;
        settings.showUnprintables = true;
        settings.lineNumberBackground = false;
        settings.showPositionBar = false;
        settings.showSelectionBar = false;
        int i = 0;
        for (ColorKey key : ColorKey.values()) {
            settings.setColor(key, new RGB(10 + i, 255 - i, i * 16));
            i++;
        }

        Path file = folder.resolve("every option.properties");
        HexSettingsStore.write(file, settings);
        byte[] bytes = Files.readAllBytes(file);
        String text = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(text.contains("fontName=ＭＳ ゴシック=#1"), "the family is written in UTF-8 as it is: " + text);
        assertFalse(text.contains("\\"), "nothing to escape: " + text);
        assertTrue(text.contains("color.fontMain=#0aff00") && text.contains("color.headerBackground=#18f1e0")
                && text.contains("colors.custom=true"), text);
        assertEquals(35, load(file).size(), "20 options and 15 colors");

        Loaded loaded = HexSettingsStore.read(file);
        assertEquals(Status.READ, loaded.status());
        assertEquals(List.of(), loaded.invalidKeys());
        assertEquals(snapshot(settings), snapshot(loaded.settings()));
        assertTrue(loaded.settings().hasCustomColors());
        assertNoTemporaryFile(file);
    }

    @Test
    void valuesAreEscapedOnlyWhereThePropertiesFormatNeedsIt() throws IOException {
        assertEquals("#0aff00", HexSettingsStore.escape("#0aff00"));
        assertEquals("a=b:c!d #e", HexSettingsStore.escape("a=b:c!d #e"));
        assertEquals("\\ lead", HexSettingsStore.escape(" lead"), "the format drops a leading blank");
        assertEquals("a\\\\b\\tc\\nd\\re\\ff\\u0001g\\u007F", HexSettingsStore.escape("a\\b\tc\nd\re\ff\u0001g\u007F"));
        assertEquals("ＭＳ ゴシック", HexSettingsStore.escape("ＭＳ ゴシック"));

        HexSettings settings = HexSettings.defaults();
        // the reader trims the family: the control character goes inside it
        settings.fontName = "Back\\slash\tTab\u0001Mid";
        Path file = folder.resolve("escaped.properties");
        HexSettingsStore.write(file, settings);
        assertEquals("Back\\slash\tTab\u0001Mid", HexSettingsStore.read(file).settings().fontName,
                "the reader of the properties format reads back what was escaped");
    }

    @Test
    void theKeysOfTheColorsNameThe15LegacyColors() {
        List<String> keys = new ArrayList<>();
        for (ColorKey key : ColorKey.values()) {
            keys.add(HexSettingsStore.colorKey(key));
        }
        assertEquals(List.of("color.fontMain", "color.fontAlt", "color.backgroundMain", "color.backgroundAlt",
                "color.selectionMainText", "color.selectionMainBackground", "color.selectionMirrorText",
                "color.selectionMirrorBackground", "color.foundMatchText", "color.foundMatchBackground",
                "color.currentMatchText", "color.currentMatchBackground", "color.cursor", "color.headerText",
                "color.headerBackground"), keys);
    }

    // ------------------------------------------------------------------
    // ranges and invalid values

    @Test
    void theRangesAreTheOnesOfTheDialog() throws IOException {
        record Range(String key, int min, int max, int fallback) {
        }
        HexSettings defaults = HexSettings.defaults();
        for (Range range : List.of(
                new Range("fontSize", HexSettings.MIN_FONT_SIZE, HexSettings.MAX_FONT_SIZE, defaults.fontSize),
                new Range("bytesPerLine", HexSettings.MIN_BYTES_PER_LINE, HexSettings.MAX_BYTES_PER_LINE,
                        defaults.bytesPerLine),
                new Range("cursorBlink", HexSettings.MIN_BLINK, HexSettings.MAX_BLINK, defaults.cursorBlink))) {
            for (int inside : new int[] { range.min(), range.max() }) {
                Loaded loaded = readLines("version=1", range.key() + "=" + inside);
                assertEquals(Status.READ, loaded.status());
                assertEquals(List.of(), loaded.invalidKeys(), range.key() + "=" + inside);
                assertEquals(inside, number(loaded.settings(), range.key()), range.key());
            }
            for (String outside : new String[] { Integer.toString(range.min() - 1), Integer.toString(range.max() + 1),
                    "-5", "99999999999", "12.5", "", "ten" }) {
                Loaded loaded = readLines("version=1", range.key() + "=" + outside);
                assertEquals(Status.READ, loaded.status());
                assertEquals(List.of(range.key()), loaded.invalidKeys(), range.key() + "=" + outside);
                assertEquals(range.fallback(), number(loaded.settings(), range.key()), range.key() + "=" + outside);
            }
        }
        assertEquals(Set.of(1, 50), Set.of(HexSettings.MIN_FONT_SIZE, HexSettings.MAX_FONT_SIZE));
        assertEquals(Set.of(1, 999), Set.of(HexSettings.MIN_BYTES_PER_LINE, HexSettings.MAX_BYTES_PER_LINE));
        assertEquals(Set.of(50, 950), Set.of(HexSettings.MIN_BLINK, HexSettings.MAX_BLINK));
    }

    @Test
    void invalidValuesTakeTheLegacyDefaultsAndTheValidOnesStay() throws IOException {
        Loaded loaded = readLines("version=1",
                "mode=SIDEWAYS",
                "codeType= hex",
                "positionCodeType=decimal",
                "background= plain ",
                "positionFormat=",
                "cursorShape=BOX",
                "showHeader=yes",
                "lineBreak=1",
                "showUnprintables= TRUE ",
                "hexLowerCase=False",
                "fontSize=20",
                "fontName=   ",
                "colors.custom=true",
                "color.fontMain=red",
                "color.cursor=#12345",
                "color.headerText=#GGGGGG",
                "color.foundMatchBackground=#ABCDEF",
                "unknown.key=whatever");
        assertEquals(Status.READ, loaded.status());
        assertEquals(List.of("mode", "codeType", "positionFormat", "showHeader", "lineBreak", "color.fontMain",
                "color.cursor", "color.headerText"), loaded.invalidKeys());
        HexSettings settings = loaded.settings();
        HexSettings defaults = HexSettings.defaults();
        assertEquals(defaults.mode, settings.mode);
        assertEquals(defaults.codeType, settings.codeType);
        assertEquals(PositionCodeType.DECIMAL, settings.positionCodeType, "names in any case");
        assertEquals(BackgroundMode.PLAIN, settings.background, "values trimmed");
        assertEquals(defaults.positionFormat, settings.positionFormat);
        assertEquals(CursorShape.BOX, settings.cursorShape);
        assertEquals(defaults.showHeader, settings.showHeader);
        assertEquals(defaults.lineBreak, settings.lineBreak);
        assertTrue(settings.showUnprintables);
        assertFalse(settings.hexLowerCase);
        assertEquals(20, settings.fontSize);
        assertNull(settings.fontName, "a blank family is the platform text font");
        assertTrue(settings.hasCustomColors());
        assertEquals(defaults.color(ColorKey.FONT_MAIN), settings.color(ColorKey.FONT_MAIN));
        assertEquals(defaults.color(ColorKey.CURSOR), settings.color(ColorKey.CURSOR));
        assertEquals(defaults.color(ColorKey.HEADER_TEXT), settings.color(ColorKey.HEADER_TEXT));
        assertEquals(new RGB(0xAB, 0xCD, 0xEF), settings.color(ColorKey.FOUND_MATCH_BACKGROUND));
        assertEquals(defaults.color(ColorKey.SELECTION_MAIN_BACKGROUND), settings.color(ColorKey.SELECTION_MAIN_BACKGROUND),
                "a missing color is its default");
    }

    // ------------------------------------------------------------------
    // missing and unreadable files

    @Test
    void aMissingFileGivesTheDefaultsAndMakesNothing() {
        Path file = folder.resolve("none").resolve(HexSettingsStore.FILE_NAME);
        Loaded loaded = HexSettingsStore.read(file);
        assertEquals(Status.MISSING, loaded.status());
        assertEquals(snapshot(HexSettings.defaults()), snapshot(loaded.settings()));
        assertFalse(Files.exists(file.getParent()), "reading makes nothing");
    }

    @Test
    void aFileThatCannotBeReadGivesTheDefaults() throws IOException {
        // a legacy .hvp: a Java serialization stream (STREAM_MAGIC, STREAM_VERSION, TC_OBJECT, TC_CLASSDESC)
        Path hvp = folder.resolve("iped.hvp");
        Files.write(hvp, new byte[] { (byte) 0xAC, (byte) 0xED, 0x00, 0x05, 0x73, 0x72, 0x00, 0x16, 'i', 'p', 'e', 'd',
                '.', 'v', 'i', 'e', 'w', 'e', 'r', 's', '.', 'H', 'V', 'P', 'S', 'e', 't', 't', 'i', 'n', 'g', 's' });
        assertUnreadable(hvp, "a legacy .hvp");

        Path latin1 = folder.resolve("latin1.properties");
        Files.write(latin1, "version=1\nfontName=Fonte Gráfica\n".getBytes(StandardCharsets.ISO_8859_1));
        assertUnreadable(latin1, "bytes that are not UTF-8");

        assertUnreadable(write("noversion.properties", "fontSize=20", "codeType=DECIMAL"), "no version");
        assertUnreadable(write("textversion.properties", "version=one", "fontSize=20"), "a version that is not a number");
        assertUnreadable(write("zeroversion.properties", "version=0", "fontSize=20"), "version 0");
        assertUnreadable(write("escape.properties", "version=1", "fontName=\\u12"), "a malformed escape");
        assertUnreadable(Files.createDirectory(folder.resolve("folder.properties")), "a folder");
        assertUnreadable(write("empty.properties"), "an empty file");

        Path big = folder.resolve("big.properties");
        byte[] filler = new byte[(int) HexSettingsStore.MAX_FILE_SIZE + 1];
        Arrays.fill(filler, (byte) '#');
        System.arraycopy("version=1\n".getBytes(StandardCharsets.US_ASCII), 0, filler, 0, 10);
        Files.write(big, filler);
        assertUnreadable(big, "a file of more than 1 MiB");
    }

    @Test
    void aNewerVersionIsReadForTheKnownKeysAndAByteOrderMarkIsSkipped() throws IOException {
        Loaded newer = readLines("version=2", "fontSize=21", "some.future.key=1");
        assertEquals(Status.READ, newer.status());
        assertEquals(21, newer.settings().fontSize);

        Path bom = folder.resolve("bom.properties");
        Files.write(bom, ("\uFEFFversion=1\nbytesPerLine=32\n").getBytes(StandardCharsets.UTF_8));
        Loaded loaded = HexSettingsStore.read(bom);
        assertEquals(Status.READ, loaded.status(), "a text editor may write a byte order mark");
        assertEquals(32, loaded.settings().bytesPerLine);
    }

    // ------------------------------------------------------------------
    // colors (DV-106)

    @Test
    void theColorsAreWrittenOnlyWhenPickedAndOtherwiseFollowTheTheme() throws IOException {
        HexSettings unpicked = HexSettings.defaults();
        unpicked.bytesPerLine = 8;
        Path file = folder.resolve("theme.properties");
        HexSettingsStore.write(file, unpicked);
        Loaded loaded = HexSettingsStore.read(file);
        assertFalse(loaded.settings().hasCustomColors(), "no color picked: they follow the theme after a save");
        RGB dark = new RGB(30, 30, 30);
        RGB light = new RGB(220, 220, 220);
        Map<ColorKey, RGB> palette = loaded.settings().palette(dark, light);
        assertEquals(light, palette.get(ColorKey.FONT_MAIN), "a dark theme paints with its foreground");
        assertEquals(HexSettings.mix(dark, new RGB(128, 128, 128), 0.9), palette.get(ColorKey.BACKGROUND_MAIN));

        // colors without the flag are not the user's: ignored
        Loaded withoutFlag = readLines("version=1", "color.fontMain=#ff0000", "color.cursor=#00ff00");
        assertFalse(withoutFlag.settings().hasCustomColors());
        assertEquals(HexSettings.defaults().color(ColorKey.FONT_MAIN), withoutFlag.settings().color(ColorKey.FONT_MAIN));
        Loaded flagOff = readLines("version=1", "colors.custom=false", "color.fontMain=#ff0000");
        assertFalse(flagOff.settings().hasCustomColors());
        assertEquals(List.of(), flagOff.invalidKeys());

        // picked colors ignore the theme
        HexSettings picked = HexSettings.defaults();
        picked.setColor(ColorKey.FONT_MAIN, new RGB(1, 2, 3));
        HexSettingsStore.write(file, picked);
        Loaded pickedLoaded = HexSettingsStore.read(file);
        assertTrue(pickedLoaded.settings().hasCustomColors());
        assertEquals(new RGB(1, 2, 3), pickedLoaded.settings().palette(dark, light).get(ColorKey.FONT_MAIN));
        assertEquals(snapshot(picked), snapshot(pickedLoaded.settings()));
    }

    /**
     * Task T267: the first color the user picks while the colors follow the
     * theme keeps the other colors as the viewer showed them — the legacy mix
     * of a dark theme too, as the legacy settings already held the colors of
     * the theme ({@code HexViewerPlus.java:432-442}) —, and the settings file
     * then holds them all; under a light theme the others stay the legacy
     * defaults; a later pick changes its color only.
     */
    @Test
    void theFirstColorPickedOverTheThemeKeepsTheOthersAsShown() throws IOException {
        RGB background = new RGB(0x2F, 0x2F, 0x2F);
        RGB foreground = new RGB(0xDD, 0xDD, 0xDD);
        HexSettings settings = HexSettings.defaults();
        Map<ColorKey, RGB> shown = settings.palette(background, foreground);
        assertEquals(foreground, shown.get(ColorKey.FONT_MAIN), "the dark theme paints with its foreground");
        RGB red = new RGB(255, 0, 0);
        settings.setColor(ColorKey.CURSOR, red, shown);
        assertTrue(settings.hasCustomColors());
        Map<ColorKey, RGB> after = settings.palette(background, foreground);
        for (ColorKey key : ColorKey.values()) {
            assertEquals(key == ColorKey.CURSOR ? red : shown.get(key), after.get(key), key.name());
            assertEquals(after.get(key), settings.color(key), key.name() + " is the color of the settings");
        }
        Path file = folder.resolve("picked-dark.properties");
        HexSettingsStore.write(file, settings);
        Loaded loaded = HexSettingsStore.read(file);
        assertTrue(loaded.settings().hasCustomColors());
        for (ColorKey key : ColorKey.values()) {
            assertEquals(after.get(key), loaded.settings().color(key), key.name() + " in the file");
        }

        // a later pick changes only its color, whatever the theme then
        RGB blue = new RGB(0, 0, 200);
        settings.setColor(ColorKey.FONT_MAIN, blue, settings.palette(new RGB(250, 250, 250), new RGB(0, 0, 0)));
        assertEquals(blue, settings.color(ColorKey.FONT_MAIN));
        assertEquals(shown.get(ColorKey.BACKGROUND_MAIN), settings.color(ColorKey.BACKGROUND_MAIN));

        // under a light theme the others stay the legacy defaults
        HexSettings light = HexSettings.defaults();
        light.setColor(ColorKey.CURSOR, red, light.palette(new RGB(255, 255, 255), new RGB(0, 0, 0)));
        for (ColorKey key : ColorKey.values()) {
            assertEquals(key == ColorKey.CURSOR ? red : HexSettings.defaults().color(key), light.color(key),
                    key.name());
        }
    }

    // ------------------------------------------------------------------
    // writing

    @Test
    void aWriteReplacesTheFileAndAFailedOneLeavesNoTemporaryFile() throws IOException {
        Path file = folder.resolve("replaced.properties");
        Files.writeString(file, "version=1\nfontSize=7\n", StandardCharsets.UTF_8);
        HexSettings settings = HexSettings.defaults();
        settings.fontSize = 33;
        HexSettingsStore.write(file, settings);
        assertEquals(33, HexSettingsStore.read(file).settings().fontSize);
        assertNoTemporaryFile(file);

        Path notAFolder = folder.resolve("plain-file");
        Files.writeString(notAFolder, "x", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> HexSettingsStore.write(notAFolder.resolve("x.properties"), settings),
                "the folder of the file is a file");
        Path busy = Files.createDirectory(folder.resolve("busy.properties"));
        Files.writeString(busy.resolve("inside"), "x", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> HexSettingsStore.write(busy, settings), "the file is a folder");
        try (Stream<Path> left = Files.list(folder)) {
            assertEquals(Set.of("replaced.properties", "plain-file", "busy.properties"),
                    left.map(p -> p.getFileName().toString()).collect(Collectors.toSet()),
                    "no temporary file is left");
        }
    }

    // ------------------------------------------------------------------
    // helpers

    private Loaded readLines(String... lines) throws IOException {
        return HexSettingsStore.read(write("lines-" + System.nanoTime() + ".properties", lines));
    }

    private Path write(String name, String... lines) throws IOException {
        Path file = folder.resolve(name);
        Files.writeString(file, lines.length == 0 ? "" : String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        return file;
    }

    private static void assertUnreadable(Path file, String what) {
        Loaded loaded = HexSettingsStore.read(file);
        assertEquals(Status.UNREADABLE, loaded.status(), what);
        assertEquals(snapshot(HexSettings.defaults()), snapshot(loaded.settings()), what);
    }

    private void assertNoTemporaryFile(Path file) throws IOException {
        try (Stream<Path> left = Files.list(file.getParent())) {
            List<Path> others = left.filter(p -> !p.equals(file)).filter(p -> p.getFileName().toString().endsWith(".tmp"))
                    .toList();
            assertEquals(List.of(), others, "no temporary file is left");
        }
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    private static int number(HexSettings settings, String key) {
        return switch (key) {
            case "fontSize" -> settings.fontSize;
            case "bytesPerLine" -> settings.bytesPerLine;
            case "cursorBlink" -> settings.cursorBlink;
            default -> throw new IllegalArgumentException(key);
        };
    }

    /** Every value of the settings, the 15 colors and whether they were picked included. */
    static Map<String, Object> snapshot(HexSettings settings) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("mode", settings.mode);
        values.put("codeType", settings.codeType);
        values.put("positionCodeType", settings.positionCodeType);
        values.put("background", settings.background);
        values.put("fontName", settings.fontName);
        values.put("fontSize", settings.fontSize);
        values.put("positionFormat", settings.positionFormat);
        values.put("cursorShape", settings.cursorShape);
        values.put("hexLowerCase", settings.hexLowerCase);
        values.put("showHeader", settings.showHeader);
        values.put("showLineNumbers", settings.showLineNumbers);
        values.put("lineBreak", settings.lineBreak);
        values.put("showUnprintables", settings.showUnprintables);
        values.put("lineNumberBackground", settings.lineNumberBackground);
        values.put("showPositionBar", settings.showPositionBar);
        values.put("showSelectionBar", settings.showSelectionBar);
        values.put("cursorBlink", settings.cursorBlink);
        values.put("bytesPerLine", settings.bytesPerLine);
        values.put("customColors", settings.hasCustomColors());
        for (ColorKey key : ColorKey.values()) {
            values.put(key.name(), settings.color(key));
        }
        return values;
    }
}
