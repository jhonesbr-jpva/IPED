package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
 * Task T137 (2/2), rule (7) of the subsection "UI somente SWT/JFace": the texts
 * of the SWT map. The new text ({@code RcpMap.KmlSaveError}, the error of the
 * KML export, which the legacy map did not show) exists in the six desktop
 * catalogs, translated, and keeps its two placeholders through
 * {@link MessageFormat} (the French/Italian apostrophe trap); the legacy texts
 * the map reuses — the band ({@code KMLResult.LoadingGPSData},
 * {@code KMLResult.NoGPSItem}), the save dialog of the KML
 * ({@code KMLResult.Save}), the dialog of the tile sources
 * ({@code JMapOptionsPane.*}) and the toolbar of the page ({@code toolbar.*}) —
 * exist in the six catalogs of the legacy map ({@code iped-geo-messages}).
 */
class MapCatalogTest {

    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");

    private static final List<String> DESKTOP_KEYS = List.of("RcpMap.KmlSaveError");

    private static final List<String> GEO_KEYS = List.of("KMLResult.LoadingGPSData", "KMLResult.NoGPSItem",
            "KMLResult.Save", "KMLResult.SearchResults", "KMLResult.SearchResultsDescription", "KMLResult.ShowInTree",
            "KMLResult.Results", "JMapOptionsPane.title", "JMapOptionsPane.GoogleApiKeyLabel",
            "JMapOptionsPane.UseLeaflet", "JMapOptionsPane.UrlPatternLabel", "JMapOptionsPane.AnotherURL",
            "JMapOptionsPane.UseGoogleMaps", "toolbar.Radius", "toolbar.ExportKML", "toolbar.Next", "toolbar.Previous",
            "toolbar.First", "toolbar.Last", "toolbar.Area", "toolbar.Selection", "toolbar.Navigation",
            "toolbar.Sorting", "toolbar.DisplayAll", "toolbar.MappedItensCount", "toolbar.ChangeTileServer");

    @Test
    void theNewTextOfTheMapIsTranslatedAndFormatSafe() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        Properties english = load(dir.resolve("iped-desktop-messages.properties"));
        for (String key : DESKTOP_KEYS) {
            String value = english.getProperty(key);
            assertNotNull(value, "missing in the English catalog: " + key);
            checkFormat("en", key, value);
        }
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-desktop-messages_" + locale + ".properties"));
            for (String key : DESKTOP_KEYS) {
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in " + locale + ": " + key);
                assertNotEquals(english.getProperty(key), value, locale + " keeps the English text of " + key);
                checkFormat(locale, key, value);
            }
        }
    }

    @Test
    void theLegacyTextsTheMapReusesExistInTheSixGeoCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        for (String suffix : List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT")) {
            Properties catalog = load(dir.resolve("iped-geo-messages" + suffix + ".properties"));
            for (String key : GEO_KEYS) {
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in iped-geo-messages" + suffix + ": " + key);
                assertFalse(value.isBlank(), key + suffix);
            }
        }
    }

    private static void checkFormat(String locale, String key, String value) {
        String rendered = new MessageFormat(value, Locale.ROOT).format(new Object[] { "ARG0", "ARG1" });
        assertTrue(rendered.contains("ARG0"), locale + " " + key + ": {0} lost (unescaped apostrophe?): " + rendered);
        assertTrue(rendered.contains("ARG1"), locale + " " + key + ": {1} lost: " + rendered);
        assertFalse(rendered.contains("''"), locale + " " + key + ": apostrophe doubled after formatting");
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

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
