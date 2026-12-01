package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
 * T150 (FR-020, inventory BU-04) — the item count of the status line
 * ({@code RcpStatus.ItemCount}, formatted with one argument: the count with
 * the locale's digit grouping) exists in all six desktop catalogs, is a real
 * translation in each (not the English text, not even with another letter
 * case) and survives {@link MessageFormat}: the placeholder stays (a single
 * apostrophe would quote it away, the French/Italian trap) and no doubled
 * apostrophe reaches the screen.
 */
class StatusLineCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";
    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");
    private static final String KEY = "RcpStatus.ItemCount";

    @Test
    void itemCountIsTranslatedAndFormatSafeInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));

        String english = load(dir.resolve(BUNDLE + ".properties")).getProperty(KEY);
        checkFormat("en", english);
        for (String locale : LOCALES) {
            String value = load(dir.resolve(BUNDLE + "_" + locale + ".properties")).getProperty(KEY);
            checkFormat(locale, value);
            assertFalse(value.trim().equalsIgnoreCase(english.trim()), locale + " keeps the English text: " + value);
        }
    }

    private static void checkFormat(String locale, String value) {
        assertNotNull(value, "missing in " + locale + ": " + KEY);
        String rendered = new MessageFormat(value, Locale.ROOT).format(new Object[] { "1.234.567" });
        assertTrue(rendered.contains("1.234.567"), locale + ": {0} lost (unescaped apostrophe?): " + rendered);
        assertFalse(rendered.contains("''"), locale + ": apostrophe doubled after formatting: " + rendered);
        assertFalse(rendered.contains("{"), locale + ": placeholder left in the text: " + rendered);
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
