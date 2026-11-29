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
 * T015/T017 (FR-023, SC-007) — the UI strings added for the typed source path
 * of the New Case wizard (including its check on a file system that answers
 * slowly or not at all) and for the near-live open offer exist in all six
 * desktop catalogs, are real translations (not English copies) and survive
 * {@link MessageFormat}: values with arguments keep their placeholders (a
 * single apostrophe would quote them away, the French/Italian trap) and plain
 * values carry no doubled apostrophes.
 */
class NewCaseNearLiveCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";
    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");

    private static final List<String> KEYS = List.of("NewCaseWizard.sources.path", "NewCaseWizard.sources.add",
            "NewCaseWizard.sources.pathHint", "NewCaseWizard.sources.pendingPath",
            "NewCaseWizard.sources.notAbsolute", "NewCaseWizard.sources.notFound",
            "NewCaseWizard.sources.notReadable", "NewCaseWizard.sources.duplicate", "NewCaseWizard.sources.invalid",
            "NewCaseWizard.sources.checking", "NewCaseWizard.sources.noAnswer",
            "NewCaseWizard.output.notAbsolute", "NewCaseWizard.nearLive.title", "NewCaseWizard.nearLive.message",
            "NewCaseWizard.nearLive.closeCurrent", "NewCaseWizard.nearLive.open", "NewCaseWizard.nearLive.later",
            "NewCaseWizard.nearLive.waitTitle", "NewCaseWizard.nearLive.waiting",
            "NewCaseWizard.nearLive.stage.preparing", "NewCaseWizard.nearLive.stage.index",
            "NewCaseWizard.nearLive.stage.status", "NewCaseWizard.nearLive.unavailable.title",
            "NewCaseWizard.nearLive.ended", "NewCaseWizard.nearLive.logUnknown", "NewCaseWizard.nearLive.timeout",
            "NewCaseWizard.nearLive.tempIndex");

    @Test
    void newKeysAreTranslatedAndFormatSafeInAllCatalogs() throws IOException {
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
                assertNotEquals(english.getProperty(key), value, locale + " keeps the English text of " + key);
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
