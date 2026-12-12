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
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Feature 005 (US2, FR-023, SC-007) — the texts of the Open Case and Recent
 * Cases error dialogs (failure kinds, the remove question for an entry that
 * holds no case and its buttons) and of the Recent Cases placeholder for a
 * list whose entries are all missing exist in all six desktop catalogs, are
 * real translations (not English copies) and survive {@link MessageFormat}:
 * values with arguments keep their placeholders (a single apostrophe would
 * quote them away, the French/Italian trap) and plain values carry no doubled
 * apostrophes.
 */
class OpenCaseCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";
    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");

    // OpenCase.error.invalidCaseFile: a file listed as a case (task T230); the
    // question about a moved data source container and its read-only refusal
    // (task T125)
    private static final List<String> KEYS = List.of("OpenCase.error.notACase", "OpenCase.error.invalidCaseFolder",
            "OpenCase.error.invalidCaseFile", "OpenCase.error.unreadableList", "OpenCase.error.evidenceNotFound", "OpenCase.error.failed",
            "OpenCase.error.cause", "OpenCase.recent.unavailable", "OpenCase.recent.notACase",
            "OpenCase.recent.remove", "OpenCase.recent.keep", "RcpMenu.RecentCases.NoneAvailable",
            "OpenCase.error.movedSourceReadOnly", "OpenCase.movedSource.title", "OpenCase.movedSource.file",
            "OpenCase.movedSource.folder");

    /**
     * Translations that are the English word itself: Italian calls a file a
     * "file" (the File... button of the moved container question, T125).
     */
    private static final Map<String, Set<String>> SAME_AS_ENGLISH = Map.of("it_IT",
            Set.of("OpenCase.movedSource.file"));

    @Test
    void openCaseKeysAreTranslatedAndFormatSafeInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));

        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (String key : KEYS) {
            String value = english.getProperty(key);
            assertNotNull(value, "missing in the English catalog: " + key);
            checkFormat("en", key, value, value);
        }
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(BUNDLE + "_" + locale + ".properties"));
            for (String key : KEYS) {
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in " + locale + ": " + key);
                if (!SAME_AS_ENGLISH.getOrDefault(locale, Set.of()).contains(key)) {
                    assertNotEquals(english.getProperty(key), value, locale + " keeps the English text of " + key);
                }
                checkFormat(locale, key, value, english.getProperty(key));
            }
        }
    }

    /** English decides which keys are formatted: those with a {0} placeholder. */
    private static void checkFormat(String locale, String key, String value, String englishValue) {
        boolean formatted = englishValue.contains("{0}");
        if (!formatted) {
            assertFalse(value.contains("''"), locale + " " + key + ": doubled apostrophe in a plain value");
            return;
        }
        String rendered = new MessageFormat(value, Locale.ROOT).format(new Object[] { "ARG0", "ARG1" });
        assertTrue(rendered.contains("ARG0"), locale + " " + key + ": {0} lost (unescaped apostrophe?): " + rendered);
        if (englishValue.contains("{1}")) {
            assertTrue(rendered.contains("ARG1"), locale + " " + key + ": {1} lost: " + rendered);
        }
        assertFalse(rendered.contains("''"), locale + " " + key + ": apostrophe doubled after formatting");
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
