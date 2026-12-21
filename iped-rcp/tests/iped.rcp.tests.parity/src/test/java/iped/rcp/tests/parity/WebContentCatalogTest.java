package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.api.Test;

import iped.rcp.core.i18n.Messages;

/**
 * T128 (1/2; FR-020, rule (7) of the "UI somente SWT/JFace" subsection;
 * inventory VW-10; divergence DV-85) — the degraded viewer of the web parts
 * without a web engine: its notice ({@code RcpWeb.RuntimeMissing}, new) is in
 * the six desktop catalogs, not blank, translated (no catalog repeats the
 * English text) and names both engines, as the legacy keys are read (plain
 * lookups, no {@code MessageFormat}); the "Open externally" button reuses the
 * legacy key {@code HtmlViewer.OpenExternally} of the viewer catalog, present
 * in the six viewer catalogs.
 *
 * <p>
 * T262 (inventory VW-10): the notice of the degraded viewer when the WebView2
 * refuses the data folder another UI uses with other options
 * ({@code RcpWeb.DataFolderInUse}, new) is in the six desktop catalogs, not
 * blank, translated, read without {@code MessageFormat}, different from the
 * notice of the missing engine and without the names of the engines (the
 * engine is there: another window of IPED holds the folder).
 */
class WebContentCatalogTest {

    private static final List<String> LOCALES = List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT");
    private static final String NOTICE = "RcpWeb.RuntimeMissing";
    private static final String DATA_FOLDER_NOTICE = "RcpWeb.DataFolderInUse";

    @Test
    void theNoticeIsTranslatedInTheSixDesktopCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        Set<String> texts = new HashSet<>();
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-desktop-messages" + locale + ".properties"));
            String value = catalog.getProperty(NOTICE);
            assertNotNull(value, "missing in iped-desktop-messages" + locale + ": " + NOTICE);
            assertFalse(value.isBlank(), locale + ": blank");
            assertTrue(value.contains("WebView2") && value.contains("WebKitGTK 4.1"),
                    locale + ": the notice names both engines: " + value);
            assertFalse(value.contains("{0}"), locale + ": read without MessageFormat");
            texts.add(value);
        }
        assertEquals(LOCALES.size(), texts.size(), "every catalog has its own translation");
        String resolved = Messages.getString(NOTICE);
        assertFalse(resolved.startsWith("!"), "resolved by the RCP catalogs: " + resolved);
    }

    @Test
    void theNoticeOfTheDataFolderInUseIsTranslatedInTheSixDesktopCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        Set<String> texts = new HashSet<>();
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-desktop-messages" + locale + ".properties"));
            String value = catalog.getProperty(DATA_FOLDER_NOTICE);
            assertNotNull(value, "missing in iped-desktop-messages" + locale + ": " + DATA_FOLDER_NOTICE);
            assertFalse(value.isBlank(), locale + ": blank");
            assertTrue(value.contains("IPED"), locale + ": the notice names IPED: " + value);
            assertFalse(value.contains("WebView2") || value.contains("WebKitGTK"),
                    locale + ": the engine is not missing, no engine named: " + value);
            assertFalse(value.contains("{0}") || value.contains("''"), locale + ": read without MessageFormat");
            assertFalse(value.equals(catalog.getProperty(NOTICE)), locale + ": not the notice of the missing engine");
            texts.add(value);
        }
        assertEquals(LOCALES.size(), texts.size(), "every catalog has its own translation");
        String resolved = Messages.getString(DATA_FOLDER_NOTICE);
        assertFalse(resolved.startsWith("!"), "resolved by the RCP catalogs: " + resolved);
    }

    @Test
    void theButtonReusesTheLegacyKeyOfTheViewerCatalog() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found");
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-viewer-messages" + locale + ".properties"));
            String value = catalog.getProperty("HtmlViewer.OpenExternally");
            assertNotNull(value, "missing in iped-viewer-messages" + locale);
            assertFalse(value.isBlank(), locale);
        }
        assertFalse(Messages.getString("iped-viewer-messages", "HtmlViewer.OpenExternally").startsWith("!"));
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
