package iped.rcp.core.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.localization.LocaleResolver;
import iped.rcp.tests.parity.UiLocale;

/**
 * The UI language follows {@code iped-locale} whatever the JVM default locale
 * is (T147, inventory PG-15 and WS-05). English is the root catalog, with no
 * {@code _en} file, so the standard {@link java.util.ResourceBundle} fallback
 * to the default locale's catalog turned {@code -Diped-locale=en} on a
 * Brazilian machine into a Portuguese UI; {@code -nl en} hid it because the
 * Equinox launcher also sets the default locale. These checks set
 * {@code iped-locale} alone, as {@code -Diped-locale} does.
 */
class MessagesLocaleFallbackTest {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final Locale DE_DE = Locale.forLanguageTag("de-DE");
    /** A key of the boot error dialog, in all six catalogs (ErrorDialogsCatalogTest). */
    private static final String KEY = "AppLifeCycle.openError.title";

    private String previousTag;
    private Locale previous;
    private Locale previousDisplay;
    private Locale previousFormat;

    @BeforeEach
    void saveTheLocale() {
        previousTag = System.getProperty(LocaleResolver.LOCALE_SYS_PROP);
        previous = Locale.getDefault();
        previousDisplay = Locale.getDefault(Locale.Category.DISPLAY);
        previousFormat = Locale.getDefault(Locale.Category.FORMAT);
    }

    @AfterEach
    void restoreTheLocale() {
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

    @Test
    void englishOnABrazilianJvmIsEnglish() throws Exception {
        String english = text(Locale.ENGLISH);
        assertNotEquals(text(PT_BR), english, "the check needs different English and Portuguese texts");
        assertEquals(english, uiText("en", PT_BR));
    }

    @Test
    void aLocaleWithoutCatalogFallsBackToEnglishNotToTheDefault() throws Exception {
        assertEquals(text(Locale.ENGLISH), uiText("ja-JP", PT_BR));
        assertEquals(text(Locale.ENGLISH), uiText("pt-PT", DE_DE));
    }

    @Test
    void aLocaleWithCatalogStillGetsItsOwn() throws Exception {
        assertEquals(text(PT_BR), uiText("pt-BR", Locale.ENGLISH));
        assertEquals(text(DE_DE), uiText("de-DE", PT_BR));
        // no iped-locale: the JVM default (the product's -nl) decides, as before
        System.clearProperty(LocaleResolver.LOCALE_SYS_PROP);
        Locale.setDefault(PT_BR);
        Messages.reset();
        assertEquals(text(PT_BR), Messages.getString(KEY));
    }

    /** The text of {@link #KEY} with {@code iped-locale=tag} on a JVM whose default locale is {@code jvmDefault}. */
    private static String uiText(String tag, Locale jvmDefault) {
        Locale.setDefault(jvmDefault);
        System.setProperty(LocaleResolver.LOCALE_SYS_PROP, tag);
        Messages.reset();
        assertEquals(Locale.forLanguageTag(tag), Messages.getLocale(), "UI locale");
        return Messages.getString(KEY);
    }

    /**
     * The text of {@link #KEY} in the catalog of {@code locale}, read from the
     * source tree as is (the title is read without arguments).
     */
    private static String text(Locale locale) throws Exception {
        Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
        String text = catalog.getProperty(KEY);
        assertNotNull(text, "missing key " + KEY);
        return text;
    }
}
