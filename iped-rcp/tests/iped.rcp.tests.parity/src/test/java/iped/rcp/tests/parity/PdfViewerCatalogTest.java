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
 * T136 (FR-020, rule (7) of the "UI somente SWT/JFace" subsection; inventory
 * VW-07) — the texts of the PDF viewer of the preview: the new keys
 * ({@code RcpPdf.EngineFailed}, the notice of the first page when pdf.js does
 * not run in the engine; {@code RcpPdf.SaveFailed} and its title, a copy that
 * could not be saved) are in the six desktop catalogs, not blank, translated
 * (no catalog repeats another one's text) and read without
 * {@code MessageFormat}; the notice names both engines. The legacy keys the
 * viewer reuses ({@code PDFViewer.OpenError}, {@code HtmlViewer.OpenExternally})
 * are in the six viewer catalogs.
 */
class PdfViewerCatalogTest {

    private static final List<String> LOCALES = List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
    private static final List<String> KEYS = List.of("RcpPdf.EngineFailed", "RcpPdf.SaveFailed", //$NON-NLS-1$ //$NON-NLS-2$
            "RcpPdf.SaveFailed.Title"); //$NON-NLS-1$

    @Test
    void theNewKeysAreTranslatedInTheSixDesktopCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir")); //$NON-NLS-1$
        for (String key : KEYS) {
            Set<String> texts = new HashSet<>();
            for (String locale : LOCALES) {
                Properties catalog = load(dir.resolve("iped-desktop-messages" + locale + ".properties")); //$NON-NLS-1$ //$NON-NLS-2$
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in iped-desktop-messages" + locale + ": " + key); //$NON-NLS-1$
                assertFalse(value.isBlank(), locale + ": blank " + key);
                assertFalse(value.contains("{0}"), locale + ": read without MessageFormat: " + key); //$NON-NLS-1$
                if (key.equals("RcpPdf.EngineFailed")) { //$NON-NLS-1$
                    assertTrue(value.contains("WebView2") && value.contains("WebKitGTK"), //$NON-NLS-1$ //$NON-NLS-2$
                            locale + ": the notice names both engines: " + value);
                }
                texts.add(value);
            }
            assertEquals(LOCALES.size(), texts.size(), "every catalog has its own translation of " + key);
            assertFalse(Messages.getString(key).startsWith("!"), "resolved by the RCP catalogs: " + key); //$NON-NLS-1$
        }
    }

    @Test
    void theLegacyKeysOfTheViewerAreInTheSixViewerCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found"); //$NON-NLS-1$
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-viewer-messages" + locale + ".properties")); //$NON-NLS-1$ //$NON-NLS-2$
            for (String key : List.of("PDFViewer.OpenError", "HtmlViewer.OpenExternally")) { //$NON-NLS-1$ //$NON-NLS-2$
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in iped-viewer-messages" + locale + ": " + key); //$NON-NLS-1$
                assertFalse(value.isBlank(), locale + ": " + key);
            }
        }
        assertFalse(Messages.getString("iped-viewer-messages", "PDFViewer.OpenError").startsWith("!")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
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
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath(); //$NON-NLS-1$
        while (base != null) {
            Path dir = base.resolve("iped-app/resources/localization"); //$NON-NLS-1$
            if (Files.isDirectory(dir)) {
                return dir;
            }
            base = base.getParent();
        }
        return null;
    }
}
