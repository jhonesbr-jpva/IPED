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
import iped.rcp.viewers.cad.CadContentViewer;
import iped.rcp.viewers.office.OfficeLookupViewer;
import iped.rcp.viewers.reference.ReferencedContentViewer;

/**
 * T095, step 4/4 (FR-020, rule (7) of the "UI somente SWT/JFace" subsection;
 * inventory VW-08, VW-10 and VW-35) — the texts of the CAD viewer, of the
 * referenced file viewer and of the notice of the extraction of the office:
 * the new key {@code RcpCad.Missing} (the notice of a missing external CAD
 * viewer) is in the six desktop catalogs, not blank, translated (no catalog
 * repeats another one's text), read without {@code MessageFormat} and names
 * the jar of CaffViewer; the legacy keys the viewers reuse
 * ({@code ExternalViewer.Open}, {@code ReferenceViewer.FileNotFound},
 * {@code ReferenceViewer.NotSupported} and {@code LOExtractor.DecompressingLO})
 * are in the six viewer catalogs.
 */
class CadAndReferenceCatalogTest {

    private static final List<String> LOCALES = List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$

    @Test
    void theNoticeOfAMissingCadViewerIsTranslatedInTheSixDesktopCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir")); //$NON-NLS-1$
        String key = CadContentViewer.MISSING_KEY;
        Set<String> texts = new HashSet<>();
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve("iped-desktop-messages" + locale + ".properties")); //$NON-NLS-1$ //$NON-NLS-2$
            String value = catalog.getProperty(key);
            assertNotNull(value, "missing in iped-desktop-messages" + locale + ": " + key); //$NON-NLS-1$
            assertFalse(value.isBlank(), locale + ": blank " + key);
            assertFalse(value.contains("{0}"), locale + ": read without MessageFormat: " + key); //$NON-NLS-1$
            assertTrue(value.contains("tools/caffviewer/caffviewer.jar"), locale + ": names the jar: " + value); //$NON-NLS-1$
            texts.add(value);
        }
        assertEquals(LOCALES.size(), texts.size(), "every catalog has its own translation of " + key);
        assertFalse(Messages.getString(key).startsWith("!"), "resolved by the RCP catalogs: " + key); //$NON-NLS-1$
    }

    @Test
    void theLegacyKeysOfTheViewersAreInTheSixViewerCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found"); //$NON-NLS-1$
        for (String key : List.of(CadContentViewer.OPEN_KEY, ReferencedContentViewer.NOT_FOUND_KEY,
                ReferencedContentViewer.NOT_SUPPORTED_KEY, OfficeLookupViewer.EXTRACTING_KEY)) {
            for (String locale : LOCALES) {
                Properties catalog = load(dir.resolve("iped-viewer-messages" + locale + ".properties")); //$NON-NLS-1$ //$NON-NLS-2$
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in iped-viewer-messages" + locale + ": " + key); //$NON-NLS-1$
                assertFalse(value.isBlank(), locale + ": " + key);
            }
            assertFalse(Messages.getString("iped-viewer-messages", key).startsWith("!"), key); //$NON-NLS-1$ //$NON-NLS-2$
        }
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
