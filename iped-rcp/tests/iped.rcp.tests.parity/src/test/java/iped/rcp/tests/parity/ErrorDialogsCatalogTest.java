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
 * T147 (PG-15, Principle III) — the texts of the three error dialogs of the
 * task exist in all six catalogs and are real translations (not English
 * copies): the error dialog of a case given at startup (its title; the body
 * is the Open Case text, checked by {@link OpenCaseCatalogTest}), the
 * unexpected failure of the near-live wait (desktop catalogs) and the failure
 * of the processing initializer (engine catalogs, read by the processing JVM).
 * Desktop values with arguments survive {@link MessageFormat} (a single
 * apostrophe would quote a placeholder away, the French/Italian trap) and
 * plain values carry no doubled apostrophes; the engine values are plain text
 * (the processing appends the log path), so they have no placeholder and no
 * doubled apostrophe either.
 */
class ErrorDialogsCatalogTest {

    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");

    /**
     * The texts of the dialogs, and the reasons {@code ErrorSummary} gives the
     * file system failures that have none (their summary in the dialogs).
     */
    private static final List<String> DESKTOP_KEYS = List.of("AppLifeCycle.openError.title",
            "NewCaseWizard.nearLive.unavailable.title", "NewCaseWizard.nearLive.error",
            "NewCaseWizard.nearLive.errorUnknown", "NewCaseWizard.nearLive.logUnknown", "ErrorSummary.accessDenied",
            "ErrorSummary.noSuchFile", "ErrorSummary.notDirectory", "ErrorSummary.alreadyExists",
            "ErrorSummary.directoryNotEmpty", "ErrorSummary.fileSystemError");

    private static final List<String> ENGINE_KEYS = List.of("Main.StartupError", "Main.StartupError.Log",
            "Main.StartupError.NoLog");

    @Test
    void desktopKeysAreTranslatedAndFormatSafeInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        check(dir, "iped-desktop-messages", DESKTOP_KEYS, true);
    }

    @Test
    void processingKeysAreTranslatedPlainTextInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        check(dir, "iped-engine-messages", ENGINE_KEYS, false);
    }

    private static void check(Path dir, String bundle, List<String> keys, boolean messageFormat) throws IOException {
        Properties english = load(dir.resolve(bundle + ".properties"));
        for (String key : keys) {
            String value = english.getProperty(key);
            assertNotNull(value, "missing in the English catalog: " + key);
            checkValue("en", key, value, value, messageFormat);
        }
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(bundle + "_" + locale + ".properties"));
            for (String key : keys) {
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in " + locale + ": " + key);
                assertNotEquals(english.getProperty(key), value, locale + " keeps the English text of " + key);
                checkValue(locale, key, value, english.getProperty(key), messageFormat);
            }
        }
    }

    /** English decides which desktop keys are formatted: those with a {0} placeholder. */
    private static void checkValue(String locale, String key, String value, String englishValue,
            boolean messageFormat) {
        assertFalse(value.isBlank(), locale + " " + key + ": blank");
        boolean formatted = messageFormat && englishValue.contains("{0}");
        if (!formatted) {
            assertFalse(value.contains("''"), locale + " " + key + ": doubled apostrophe in a plain value");
            if (!messageFormat) {
                assertFalse(value.contains("{"), locale + " " + key + ": placeholder in a plain engine value");
            }
            return;
        }
        Object[] args = { "ARG0", "ARG1", "ARG2" };
        String rendered = new MessageFormat(value, Locale.ROOT).format(args);
        for (int i = 0; i < args.length; i++) {
            if (englishValue.contains("{" + i + "}")) {
                assertTrue(rendered.contains("ARG" + i),
                        locale + " " + key + ": {" + i + "} lost (unescaped apostrophe?): " + rendered);
            }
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
