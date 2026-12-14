package iped.rcp.app.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T208 (user decision DS-06(d) of 2026-12-08) — the choice of View ▸ "Clear
 * browser data on exit": per user in {@code ~/.iped/UiBrowserData.txt}, in the
 * style of the {@code UiTheme.txt} of the theme (a properties file, key
 * {@code clearOnExit}), off by default, replaced by
 * {@code -Diped.rcp.browserdata.file} (the SWTBot harness), written atomically.
 * The system property of this JVM is put back after each test.
 */
class BrowserDataSettingsTest {

    @TempDir
    Path folder;

    private String saved;

    @BeforeEach
    void saveTheProperty() {
        saved = System.getProperty(BrowserDataSettings.FILE_PROP);
        System.clearProperty(BrowserDataSettings.FILE_PROP);
    }

    @AfterEach
    void restoreTheProperty() {
        if (saved == null) {
            System.clearProperty(BrowserDataSettings.FILE_PROP);
        } else {
            System.setProperty(BrowserDataSettings.FILE_PROP, saved);
        }
    }

    @Test
    void theChoiceIsOffByDefaultInTheIpedFolderOfTheUser() {
        assertEquals(Path.of(System.getProperty("user.home"), ".iped", "UiBrowserData.txt"),
                BrowserDataSettings.file());
        Path missing = folder.resolve("missing").resolve(BrowserDataSettings.FILE_NAME);
        assertFalse(BrowserDataSettings.read(missing), "a missing file is off");
        assertFalse(Files.exists(missing.getParent()), "reading makes nothing");
    }

    @Test
    void theChoiceIsWrittenAsAPropertiesFileAndReadBack() throws IOException {
        Path file = folder.resolve(".iped").resolve(BrowserDataSettings.FILE_NAME);
        System.setProperty(BrowserDataSettings.FILE_PROP, file.toString());
        assertEquals(file.toAbsolutePath().normalize(), BrowserDataSettings.file(), "the harness moves the file");
        assertFalse(BrowserDataSettings.isClearOnExit());

        BrowserDataSettings.setClearOnExit(true);
        assertTrue(BrowserDataSettings.isClearOnExit());
        List<String> lines = Files.readAllLines(file, StandardCharsets.ISO_8859_1);
        assertTrue(lines.get(0).startsWith("#IPED analysis UI"), "a comment says what the file is: " + lines);
        assertTrue(lines.contains("clearOnExit=true"), lines.toString());

        BrowserDataSettings.setClearOnExit(false);
        assertFalse(BrowserDataSettings.isClearOnExit());
        assertTrue(Files.readAllLines(file, StandardCharsets.ISO_8859_1).contains("clearOnExit=false"));
        try (Stream<Path> left = Files.list(file.getParent())) {
            assertEquals(List.of(file), left.toList(), "no temporary file is left");
        }
    }

    @Test
    void onlyTrueIsOn() throws IOException {
        Path file = folder.resolve(BrowserDataSettings.FILE_NAME);
        for (String content : List.of("clearOnExit=yes", "clearOnExit=", "clearOnExit=1", "other=true", "",
                "# clearOnExit=true")) {
            Files.writeString(file, content, StandardCharsets.ISO_8859_1);
            assertFalse(BrowserDataSettings.read(file), "off: " + content);
        }
        Files.writeString(file, "clearOnExit = TRUE \n", StandardCharsets.ISO_8859_1);
        assertTrue(BrowserDataSettings.read(file), "any case, trimmed");
        Path unreadable = Files.createDirectories(folder.resolve("a-folder"));
        assertFalse(BrowserDataSettings.read(unreadable), "an unreadable file is off");
    }
}
