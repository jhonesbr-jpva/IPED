package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * T126 (FR-020, inventory VW-25) — the viewer chrome of the SWT viewer parts
 * reuses the legacy keys of the dock actions ({@code ViewerController.*},
 * {@code MenuClass.SearchInViewer}, {@code MenuClass.CopyViewerImage}): they
 * exist in all six desktop catalogs, are translated (not the English text) and
 * render through {@link MessageFormat} without a doubled apostrophe. The legacy
 * {@code Messages.getString(key, args...)} formats every lookup, so the French
 * catalog keeps them escaped ({@code d''écran}); {@code AbstractViewerPart}
 * formats them the same way.
 */
class ViewerChromeCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";
    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");
    private static final List<String> KEYS = List.of("ViewerController.FixViewer", "ViewerController.PrevHit",
            "ViewerController.NextHit", "ViewerController.ShowToolBar", "MenuClass.SearchInViewer",
            "MenuClass.CopyViewerImage");

    @Test
    void chromeKeysAreTranslatedAndFormatSafeInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));

        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (String key : KEYS) {
            checkFormat("en", key, english.getProperty(key));
        }
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(BUNDLE + "_" + locale + ".properties"));
            for (String key : KEYS) {
                String value = catalog.getProperty(key);
                checkFormat(locale, key, value);
                assertFalse(value.trim().equalsIgnoreCase(english.getProperty(key).trim()),
                        locale + " keeps the English text of " + key + ": " + value);
            }
        }
    }

    private static void checkFormat(String locale, String key, String value) {
        assertNotNull(value, "missing in " + locale + ": " + key);
        String rendered = new MessageFormat(value, Locale.ROOT).format(new Object[0]);
        assertFalse(rendered.isBlank(), locale + ": " + key + " renders empty");
        assertFalse(rendered.contains("''"), locale + ": " + key + " shows a doubled apostrophe: " + rendered);
        assertFalse(rendered.contains("{"), locale + ": " + key + " leaves a placeholder: " + rendered);
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    /** Walks up from the working directory to the source tree (same as the dev-mode resolver). */
    private static Path findLocalizationDir() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            Path dir = base.resolve("iped-app/resources/localization");
            if (Files.isDirectory(dir)) {
                return dir;
            }
            base = base.getParent();
        }
        return null;
    }
}
