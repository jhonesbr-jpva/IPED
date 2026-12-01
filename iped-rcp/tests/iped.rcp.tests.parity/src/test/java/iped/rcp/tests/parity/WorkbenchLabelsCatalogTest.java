package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * T157 (FR-020, inventory WS-05, finding G10) — the 19 keys of feature 004
 * that existed only in the English and Brazilian Portuguese desktop catalogs
 * (the About dialog and its Installation Details, File ▸ Exit, the Help menu
 * and the zoom tooltips of the gallery) exist in all six catalogs, and the
 * German, Spanish, French and Italian values are real translations: none
 * repeats the English text, not even with another letter case (none of these
 * keys is a proper name). All of them are shown as read, without
 * {@link java.text.MessageFormat} arguments, so no value may carry a doubled
 * apostrophe (the French and Italian elisions stay single).
 *
 * <p>
 * The Brazilian Portuguese catalog is checked for presence and apostrophes
 * only: its values came with the keys and keep two terms equal to English
 * ({@code Plug-ins}, {@code Id}); the no-English-copy rule of T157 covers the
 * four catalogs that task filled.
 */
class WorkbenchLabelsCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";

    /** Catalogs filled by T157: no value may repeat the English one. */
    private static final List<String> TRANSLATED_LOCALES = List.of("de_DE", "es_AR", "fr_FR", "it_IT");

    private static final List<String> KEYS = List.of("RcpAbout.dialogTitle", "RcpAbout.versionLabel",
            "RcpAbout.vendor", "RcpAbout.installationDetails", "RcpAbout.detailsTitle", "RcpAbout.tab.features",
            "RcpAbout.tab.plugins", "RcpAbout.tab.configuration", "RcpAbout.col.name", "RcpAbout.col.version",
            "RcpAbout.col.provider", "RcpAbout.col.id", "RcpAbout.col.state", "RcpAbout.copy", "RcpMenu.Exit",
            "RcpMenu.Help", "RcpMenu.About", "RcpGallery.ZoomIn", "RcpGallery.ZoomOut");

    @Test
    void workbenchLabelsAreTranslatedAndShownAsReadInAllCatalogs() throws IOException {
        assertEquals(19, KEYS.stream().distinct().count(), "T157 covers 19 distinct keys");
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));

        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (String key : KEYS) {
            checkPlain("en", key, english.getProperty(key));
        }
        checkPresent("pt_BR", load(dir.resolve(BUNDLE + "_pt_BR.properties")));

        for (String locale : TRANSLATED_LOCALES) {
            Properties catalog = load(dir.resolve(BUNDLE + "_" + locale + ".properties"));
            checkPresent(locale, catalog);
            for (String key : KEYS) {
                String value = catalog.getProperty(key).trim();
                assertFalse(value.equalsIgnoreCase(english.getProperty(key).trim()),
                        locale + " keeps the English text of " + key + ": " + value);
            }
        }
    }

    private static void checkPresent(String locale, Properties catalog) {
        for (String key : KEYS) {
            checkPlain(locale, key, catalog.getProperty(key));
        }
    }

    /** The value exists, is not blank and, shown unformatted, has no doubled apostrophe. */
    private static void checkPlain(String locale, String key, String value) {
        assertNotNull(value, "missing in " + locale + ": " + key);
        assertFalse(value.isBlank(), locale + " " + key + ": blank value");
        assertFalse(value.contains("{0}"), locale + " " + key + ": the key is read without arguments");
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
