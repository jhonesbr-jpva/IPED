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

import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.image.TiffPages;

/**
 * T132 (FR-020, inventory VW-03, VW-12 and VW-27) — the SWT image and TIFF
 * viewers reuse the legacy keys of the image and TIFF viewers from the viewer
 * catalog ({@code iped-viewer-messages}), as the legacy viewers read them
 * (plain lookups, no {@code MessageFormat}): they exist and are not blank in
 * the six catalogs, and the invalid page message of the TIFF viewer is the
 * legacy concatenation.
 */
class ImageViewerCatalogTest {

    private static final String BUNDLE = "iped-viewer-messages";
    private static final List<String> LOCALES = List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT");
    private static final List<String> KEYS = List.of("ImageViewer.Blur", "ImageViewer.GrayScale",
            "ImageViewer.HighlightFaces", "ImageViewer.AgeSelectionOptionTitle", "ImageViewer.AgeSelectionOption.Child",
            "ImageViewer.AgeSelectionOption.Teenager", "ImageViewer.AgeSelectionOption.Adult",
            "ImageViewer.AgeSelectionOption.MiddleAge", "ImageViewer.AgeSelectionOption.Aged",
            "TiffViewer.InvalidPage", "TiffViewer.Page");

    @Test
    void viewerKeysExistInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(BUNDLE + locale + ".properties"));
            for (String key : KEYS) {
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in " + BUNDLE + locale + ": " + key);
                assertFalse(value.isBlank(), BUNDLE + locale + ": " + key + " is blank");
            }
        }
    }

    @Test
    void invalidPageMessageIsTheLegacyOne() {
        assumeTrue(findLocalizationDir() != null, "localization folder not found");
        // TiffViewer.java:88-89: "<" + value + "> " + InvalidPage + numPages
        assertEquals("<abc> " + Messages.getString(BUNDLE, "TiffViewer.InvalidPage") + 12,
                TiffPages.invalidPageMessage("abc", 12));
        assertFalse(TiffPages.invalidPageMessage("abc", 12).contains("!TiffViewer"), "raw key");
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
