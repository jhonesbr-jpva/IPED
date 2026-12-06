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
import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * T170 (inventory GA-06 and TB-09, Principle III) — the "check highlighted
 * items" and "uncheck highlighted items" items of the context menu of the
 * results views reuse the legacy keys of {@code MenuClass}, and show the key
 * that acts the same, Space, as the legacy items show their accelerator
 * ({@code KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0)}). Swing writes the key
 * with the localized AWT key name ({@code KeyEvent.getKeyText}); the new key
 * {@code RcpKey.Space} holds the same names, so each catalog must have them,
 * translated, and they must render without a doubled apostrophe or a
 * placeholder.
 */
class ContextMenuCatalogTest {

    private static final String BUNDLE = "iped-desktop-messages";
    private static final List<String> LOCALES = List.of("pt_BR", "de_DE", "es_AR", "fr_FR", "it_IT");
    private static final List<String> KEYS = List.of("MenuClass.CheckHighlighted", "MenuClass.UnCheckHighlighted",
            "RcpKey.Space");

    /**
     * The name of the Space key that Swing shows in each locale (the AWT key
     * names of the JDK, {@code sun.awt.resources.awt*}).
     */
    private static final Map<String, String> SPACE = Map.of("en", "Space", "pt_BR", "Espaço", "de_DE", "Leertaste",
            "es_AR", "Espacio", "fr_FR", "Espace", "it_IT", "Barra spaziatrice");

    @Test
    void menuKeysAreTranslatedAndFormatSafeInAllCatalogs() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));

        Properties english = load(dir.resolve(BUNDLE + ".properties"));
        for (String key : KEYS) {
            checkFormat("en", key, english.getProperty(key));
        }
        assertEquals(SPACE.get("en"), english.getProperty("RcpKey.Space"));
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(BUNDLE + "_" + locale + ".properties"));
            for (String key : KEYS) {
                String value = catalog.getProperty(key);
                checkFormat(locale, key, value);
                assertFalse(value.trim().equalsIgnoreCase(english.getProperty(key).trim()),
                        locale + " keeps the English text of " + key + ": " + value);
            }
            assertEquals(SPACE.get(locale), catalog.getProperty("RcpKey.Space"),
                    "the Swing name of Space in " + locale);
        }
    }

    private static void checkFormat(String locale, String key, String value) {
        assertNotNull(value, "missing in " + locale + ": " + key);
        String rendered = new MessageFormat(value, Locale.ROOT).format(new Object[0]);
        assertFalse(rendered.isBlank(), locale + ": " + key + " renders empty");
        assertFalse(rendered.contains("''"), locale + ": " + key + " shows a doubled apostrophe: " + rendered);
        assertFalse(rendered.contains("{"), locale + ": " + key + " leaves a placeholder: " + rendered);
        assertFalse(value.contains("\t"), locale + ": " + key + " has a tab, which a menu item reads as its key");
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
