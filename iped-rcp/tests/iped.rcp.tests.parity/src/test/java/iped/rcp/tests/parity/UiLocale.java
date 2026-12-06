package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.function.Executable;

import iped.localization.LocaleResolver;
import iped.rcp.core.i18n.Messages;

/**
 * Runs a check with the UI in a given language (T147) and reads the catalog
 * of that language straight from the source tree, so a test can prove which
 * language a text is in. The parity tests share one JVM: the previous locale
 * is restored afterwards.
 */
public final class UiLocale {

    private UiLocale() {
    }

    /**
     * Runs {@code check} with {@code iped-locale} set to {@code locale}. The
     * JVM default locale follows, as the product's {@code -nl} sets it:
     * otherwise {@link java.util.ResourceBundle} falls back from {@code en} to
     * the catalog of the default locale (the Portuguese one on a Brazilian
     * machine), since English is the root catalog.
     */
    public static void run(Locale locale, Executable check) throws Throwable {
        String previousTag = System.getProperty(LocaleResolver.LOCALE_SYS_PROP);
        Locale previousDisplay = Locale.getDefault(Locale.Category.DISPLAY);
        Locale previousFormat = Locale.getDefault(Locale.Category.FORMAT);
        Locale previous = Locale.getDefault();
        try {
            System.setProperty(LocaleResolver.LOCALE_SYS_PROP, locale.toLanguageTag());
            Locale.setDefault(locale);
            Messages.reset();
            assertEquals(locale, Messages.getLocale(), "UI locale");
            check.execute();
        } finally {
            if (previousTag == null) {
                System.clearProperty(LocaleResolver.LOCALE_SYS_PROP);
            } else {
                System.setProperty(LocaleResolver.LOCALE_SYS_PROP, previousTag);
            }
            Locale.setDefault(previous);
            Locale.setDefault(Locale.Category.DISPLAY, previousDisplay);
            Locale.setDefault(Locale.Category.FORMAT, previousFormat);
            Messages.reset();
        }
    }

    /**
     * @return the catalog {@code bundle} of {@code locale} as the UI resolves
     *         it: the English root catalog overlaid with the one of the locale
     *         ({@code pt_BR}, ...), when there is one
     */
    public static Properties catalog(String bundle, Locale locale) throws IOException {
        Path dir = localizationDir();
        Properties catalog = load(dir.resolve(bundle + ".properties"));
        if (!locale.getLanguage().equals("en")) {
            catalog.putAll(load(dir.resolve(bundle + "_" + locale.getLanguage() + "_" + locale.getCountry() + ".properties")));
        }
        return catalog;
    }

    /** {@code key} of {@code catalog} formatted like {@link Messages#getString(String, Object...)}. */
    public static String format(Properties catalog, String key, Object... args) {
        String pattern = catalog.getProperty(key);
        if (pattern == null) {
            throw new AssertionError("missing key " + key);
        }
        return MessageFormat.format(pattern, args);
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    /** Walks up from the working directory to the source tree (same as the dev-mode resolver). */
    private static Path localizationDir() throws IOException {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            Path dir = base.resolve("iped-app/resources/localization");
            if (Files.isDirectory(dir)) {
                return dir;
            }
            base = base.getParent();
        }
        throw new IOException("localization folder not found from " + System.getProperty("user.dir"));
    }
}
