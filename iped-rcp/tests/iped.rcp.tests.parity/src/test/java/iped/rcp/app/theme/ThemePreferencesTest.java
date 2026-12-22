package iped.rcp.app.theme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.app.theme.ThemePreferences.Mode;

/**
 * The theme the user chose (task T044; inventory WS-03): per user in
 * {@code ~/.iped/UiTheme.txt}, the theme of the system without it. Task T255:
 * {@code -Diped.rcp.theme.file} (the SWTBot harness) replaces the file at each
 * read and at each write, and {@code -Diped.rcp.theme} only the mode that is
 * read. The system properties of this JVM are put back after each test.
 */
class ThemePreferencesTest {

    private static final List<String> PROPERTIES = List.of(ThemePreferences.FILE_PROP, ThemePreferences.THEME_PROP);

    @TempDir
    Path folder;

    private final Map<String, String> saved = new HashMap<>();

    @BeforeEach
    void saveTheProperties() {
        for (String property : PROPERTIES) {
            saved.put(property, System.getProperty(property));
            System.clearProperty(property);
        }
    }

    @AfterEach
    void restoreTheProperties() {
        saved.forEach((property, value) -> {
            if (value == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, value);
            }
        });
    }

    @Test
    void theFileIsInTheIpedFolderOfTheUserUnlessTheHarnessMovesIt() {
        Path ofTheUser = Path.of(System.getProperty("user.home"), ".iped", "UiTheme.txt");
        assertEquals(ofTheUser, ThemePreferences.file().toPath());
        System.setProperty(ThemePreferences.FILE_PROP, " ");
        assertEquals(ofTheUser, ThemePreferences.file().toPath(), "a blank property moves nothing");
        Path moved = folder.resolve("UiTheme.txt");
        System.setProperty(ThemePreferences.FILE_PROP, " " + moved + " ");
        assertEquals(moved.toAbsolutePath(), ThemePreferences.file().toPath());
    }

    @Test
    void eachChoiceIsWrittenAndReadBackAndNoneIsTheThemeOfTheSystem() throws IOException {
        Path file = folder.resolve(".iped").resolve("UiTheme.txt");
        System.setProperty(ThemePreferences.FILE_PROP, file.toString());
        assertEquals(Mode.SYSTEM, ThemePreferences.load(), "no file");
        assertFalse(Files.exists(file.getParent()), "reading makes nothing");
        for (Mode mode : List.of(Mode.DARK, Mode.LIGHT, Mode.SYSTEM)) {
            ThemePreferences.save(mode);
            assertEquals(mode, ThemePreferences.load());
            List<String> lines = Files.readAllLines(file, StandardCharsets.ISO_8859_1);
            assertTrue(lines.contains("theme=" + mode.name().toLowerCase(java.util.Locale.ROOT)), lines.toString());
        }
        Files.writeString(file, "theme = Dark \n", StandardCharsets.ISO_8859_1);
        assertEquals(Mode.DARK, ThemePreferences.load(), "any case, trimmed");
        for (String content : List.of("theme=blue", "theme=", "other=dark", "")) {
            Files.writeString(file, content, StandardCharsets.ISO_8859_1);
            assertEquals(Mode.SYSTEM, ThemePreferences.load(), "no known choice: '" + content + "'");
        }
    }

    @Test
    void theOverrideOfTheModeNeverReachesTheFile() throws IOException {
        Path file = folder.resolve("UiTheme.txt");
        System.setProperty(ThemePreferences.FILE_PROP, file.toString());
        ThemePreferences.save(Mode.LIGHT);
        System.setProperty(ThemePreferences.THEME_PROP, "dark");
        assertEquals(Mode.DARK, ThemePreferences.load(), "the override replaces what is read");
        ThemePreferences.save(Mode.SYSTEM);
        assertEquals(Mode.DARK, ThemePreferences.load());
        System.clearProperty(ThemePreferences.THEME_PROP);
        assertEquals(Mode.SYSTEM, ThemePreferences.load(), "the file has what was saved");
    }
}
