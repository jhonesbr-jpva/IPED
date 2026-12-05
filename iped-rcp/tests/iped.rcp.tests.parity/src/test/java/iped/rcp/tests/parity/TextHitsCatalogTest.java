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
 * T129 (FR-020, inventory VW-01) — the SWT Text and Hits parts add no text of
 * their own: they reuse the legacy keys of the text viewer, the hits dock and
 * the parse progress. The desktop keys ({@code App.Hits} is the model label of
 * the part; {@code AppListener.NoHits} and {@code TextParserListener.hits} its
 * label, {@code TextParserListener.Found} the progress, and
 * {@code ContentViewer.TextTruncated} the notice of a cut text) go through
 * {@code AbstractViewerPart.label}, which formats them with
 * {@link MessageFormat} as the legacy {@code Messages.getString(key, args...)}
 * did; the viewer keys (the column of the hits table and the progress window,
 * {@code iped-viewer-messages}) are read as they are. Every key exists in the
 * six catalogs, is translated and, for the desktop keys, renders without a
 * doubled apostrophe or a placeholder.
 */
class TextHitsCatalogTest {

    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");

    private static final String DESKTOP_BUNDLE = "iped-desktop-messages";
    private static final List<String> DESKTOP_KEYS = List.of("App.Hits", "AppListener.NoHits",
            "TextParserListener.hits", "TextParserListener.Found", "ContentViewer.TextTruncated");

    private static final String VIEWER_BUNDLE = "iped-viewer-messages";
    private static final List<String> VIEWER_KEYS = List.of("HitsTableModel.ContentHits", "ProgressDialog.Progress",
            "ProgressDialog.Cancel", "ProgressDialog.Searching");

    @Test
    void textAndHitsKeysAreTranslatedInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        check(dir, DESKTOP_BUNDLE, DESKTOP_KEYS, true);
        check(dir, VIEWER_BUNDLE, VIEWER_KEYS, false);
    }

    private static void check(Path dir, String bundle, List<String> keys, boolean formatted) throws IOException {
        Properties english = load(dir.resolve(bundle + ".properties"));
        for (String key : keys) {
            checkValue(bundle, "en", key, english.getProperty(key), formatted);
        }
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(bundle + "_" + locale + ".properties"));
            for (String key : keys) {
                String value = catalog.getProperty(key);
                checkValue(bundle, locale, key, value, formatted);
                assertFalse(value.trim().equalsIgnoreCase(english.getProperty(key).trim()),
                        bundle + "_" + locale + " keeps the English text of " + key + ": " + value);
            }
        }
    }

    private static void checkValue(String bundle, String locale, String key, String value, boolean formatted) {
        assertNotNull(value, "missing in " + bundle + " " + locale + ": " + key);
        String rendered = formatted ? new MessageFormat(value, Locale.ROOT).format(new Object[0]) : value;
        assertFalse(rendered.isBlank(), bundle + " " + locale + ": " + key + " renders empty");
        if (formatted) {
            assertFalse(rendered.contains("''"), locale + ": " + key + " shows a doubled apostrophe: " + rendered);
            assertFalse(rendered.contains("{"), locale + ": " + key + " leaves a placeholder: " + rendered);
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
