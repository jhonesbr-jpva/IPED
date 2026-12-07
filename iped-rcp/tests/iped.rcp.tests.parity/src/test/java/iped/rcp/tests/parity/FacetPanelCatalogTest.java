package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * T176 (inventory MD-08..MD-10, DV-46; Principle III) — the texts of the
 * filter fields, the copy button and the "Filter" button of the metadata
 * facet panel exist in all six catalogs. The fields and the copy button take
 * the legacy keys ({@code MetadataPanel.Filter}, {@code FilterProps},
 * {@code FilterValues}, {@code CopyClipboard}); the "Filter" button, which
 * the legacy panel does not have, has its own key, a real translation (not
 * the English text), and no longer reads as the hint of the value filter.
 * The values are plain text: no placeholder, no doubled apostrophe.
 */
class FacetPanelCatalogTest {

    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");

    private static final List<String> LEGACY_KEYS = List.of("MetadataPanel.Filter", "MetadataPanel.FilterProps",
            "MetadataPanel.FilterValues", "MetadataPanel.CopyClipboard");

    private static final String FILTER_BUTTON_KEY = "RcpMetadata.Filter";

    @Test
    void theKeysOfThePanelAreInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        Properties english = load(dir.resolve("iped-desktop-messages.properties"));
        check("en", english, english);
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-desktop-messages_" + locale + ".properties"));
            check(locale, catalog, english);
            assertNotEquals(english.getProperty(FILTER_BUTTON_KEY), catalog.getProperty(FILTER_BUTTON_KEY),
                    locale + " keeps the English text of " + FILTER_BUTTON_KEY);
        }
    }

    private static void check(String locale, Properties catalog, Properties english) {
        for (String key : LEGACY_KEYS) {
            checkPlain(locale, key, catalog.getProperty(key));
        }
        String button = catalog.getProperty(FILTER_BUTTON_KEY);
        checkPlain(locale, FILTER_BUTTON_KEY, button);
        assertNotEquals(catalog.getProperty("MetadataPanel.FilterValues"), button,
                locale + ": the Filter button reads as the hint of the value filter");
        assertNotNull(english.getProperty(FILTER_BUTTON_KEY), "missing in the English catalog: " + FILTER_BUTTON_KEY);
    }

    private static void checkPlain(String locale, String key, String value) {
        assertNotNull(value, "missing in " + locale + ": " + key);
        assertFalse(value.isBlank(), locale + " " + key + ": blank");
        assertFalse(value.contains("{"), locale + " " + key + ": placeholder in a plain value");
        assertFalse(value.contains("''"), locale + " " + key + ": doubled apostrophe in a plain value");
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
