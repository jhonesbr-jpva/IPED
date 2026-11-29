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

import org.junit.jupiter.api.Test;

/**
 * T032 (FR-023, SC-007) — the UI strings of the installation lookup of New
 * Case and Manage Profiles (the progress task, and the details of the "no IPED
 * installation" message naming a recorded installation of another engine
 * version or Java runtime) exist in all six desktop catalogs, are real
 * translations, and survive {@link MessageFormat}: the formatted values keep
 * their three placeholders (a single apostrophe would quote them away, the
 * French/Italian trap), and the plain values, shown unformatted, carry no
 * doubled apostrophe.
 */
class InstallLookupCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";
    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");

    /** Key → number of {@link MessageFormat} arguments it is formatted with (0: shown as is). */
    private static final Map<String, Integer> KEYS = Map.of("CaseCreation.noInstall.incompatibleEngine", 3,
            "CaseCreation.noInstall.incompatibleJava", 3, "CaseCreation.noInstall.versionUnknown", 0,
            "CaseCreation.lookup.task", 0);

    @Test
    void lookupKeysAreTranslatedAndFormatSafeInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));

        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (Map.Entry<String, Integer> key : KEYS.entrySet()) {
            String value = english.getProperty(key.getKey());
            assertNotNull(value, "missing in the English catalog: " + key.getKey());
            checkFormat("en", key.getKey(), value, key.getValue());
        }
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(BUNDLE + "_" + locale + ".properties"));
            for (Map.Entry<String, Integer> key : KEYS.entrySet()) {
                String value = catalog.getProperty(key.getKey());
                assertNotNull(value, "missing in " + locale + ": " + key.getKey());
                assertNotEquals(english.getProperty(key.getKey()), value,
                        locale + " keeps the English text of " + key.getKey());
                checkFormat(locale, key.getKey(), value, key.getValue());
            }
        }
    }

    private static void checkFormat(String locale, String key, String value, int arguments) {
        if (arguments == 0) {
            assertFalse(value.contains("''"), locale + " " + key + ": doubled apostrophe in a plain value");
            return;
        }
        Object[] args = new Object[arguments];
        for (int i = 0; i < arguments; i++) {
            args[i] = "ARG" + i;
        }
        String rendered = new MessageFormat(value, Locale.ROOT).format(args);
        for (Object arg : args) {
            assertTrue(rendered.contains(arg.toString()),
                    locale + " " + key + ": " + arg + " lost (unescaped apostrophe?): " + rendered);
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
