package iped.engine.graph;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Locale.Category;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.google.i18n.phonenumbers.PhoneNumberMatch;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.PhoneNumberUtil.Leniency;
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat;

import iped.engine.config.LocaleConfig;
import iped.localization.LocaleResolver;

/**
 * T242: {@code phone-region "auto"}, the value of the release's
 * {@code conf/GraphConfig.json}, on a JVM whose default locale has no country,
 * such as one started under the C.UTF-8 locale of Linux (the default of WSL and
 * of many containers, servers and CI runners). {@link LocaleConfig} keeps the
 * country of the JVM default locale in the {@code hostCountryCode} system
 * property, and "auto" threw without a 2-letter one, which failed the whole
 * engine configuration load: no processing ran and no case opened. Now a
 * 2-letter JVM country is used as before; without one, the country of the IPED
 * locale, which {@link LocaleConfig} loads from {@code LocalConfig.txt} before
 * the graph configuration; without that either, libphonenumber's unknown region
 * {@code ZZ}, with one warning.
 * <p>
 * The tests set {@code hostCountryCode} as the static initializer of
 * {@link LocaleConfig} sets it from the JVM default locale (it runs once per
 * JVM), load the IPED locale from a {@code LocalConfig.txt} through
 * {@link LocaleConfig}, and restore the properties and the default locale
 * afterwards.
 */
public class GraphConfigurationPhoneRegionTest {

    /** The system property where {@link LocaleConfig} keeps the country of the JVM default locale. */
    private static final String HOST_COUNTRY = "hostCountryCode";

    private static Locale savedDefault;
    private static Locale savedDisplay;
    private static Locale savedFormat;
    private static String savedIpedLocale;
    private static String savedHostCountry;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @BeforeClass
    public static void saveLocales() {
        savedDefault = Locale.getDefault();
        savedDisplay = Locale.getDefault(Category.DISPLAY);
        savedFormat = Locale.getDefault(Category.FORMAT);
        savedIpedLocale = System.getProperty(LocaleResolver.LOCALE_SYS_PROP);
        // runs the static initializer of LocaleConfig now, so that it does not overwrite what the tests set: it
        // fills hostCountryCode from the JVM default locale when the property is unset and sets the default locale
        savedHostCountry = LocaleConfig.getHostCountry();
    }

    @AfterClass
    public static void restoreLocales() {
        restore(HOST_COUNTRY, savedHostCountry);
        restore(LocaleResolver.LOCALE_SYS_PROP, savedIpedLocale);
        Locale.setDefault(savedDefault);
        Locale.setDefault(Category.DISPLAY, savedDisplay);
        Locale.setDefault(Category.FORMAT, savedFormat);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private File write(String name, String body) throws IOException {
        File file = new File(tmp.getRoot(), name);
        Files.write(file.toPath(), body.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /** A minimal GraphConfig.json that {@link GraphConfiguration#loadFrom} accepts. */
    private File graphConfig(String phoneRegion) throws IOException {
        return write(GraphTaskConfig.CONFIG_FILE, "{\n  \"phone-region\": \"" + phoneRegion + "\",\n"
                + "  \"include-categories\": \".*\",\n  \"exclude-categories\": \"^$\",\n  \"entities\": []\n}\n");
    }

    /**
     * Loads {@code graphConfig} as the engine does, after {@link LocaleConfig}, on
     * a JVM whose default locale had the country {@code jvmCountry} ({@code null}:
     * {@code hostCountryCode} unset) and with {@code locale = ipedLocale} in
     * {@code LocalConfig.txt}.
     *
     * @return the resolved phone region
     */
    private String phoneRegion(File graphConfig, String jvmCountry, String ipedLocale) throws IOException {
        restore(HOST_COUNTRY, jvmCountry);
        new LocaleConfig().processConfig(write(LocaleConfig.CONFIG_FILE, "locale = " + ipedLocale + "\n").toPath());
        return GraphConfiguration.loadFrom(graphConfig).getPhoneRegion();
    }

    @Test
    public void aTwoLetterJvmCountryIsUsedAsBefore() throws IOException {
        File config = graphConfig("auto");
        try (WarnCapture warnings = new WarnCapture()) {
            assertEquals("BR", phoneRegion(config, "BR", "en"));
            // the JVM country wins over the country of the IPED locale, as before
            assertEquals("US", phoneRegion(config, "US", "pt-BR"));
            assertEquals(List.of(), warnings.messages());
        }
    }

    @Test
    public void withoutAJvmCountryTheCountryOfTheIpedLocaleIsUsed() throws IOException {
        File config = graphConfig("auto");
        try (WarnCapture warnings = new WarnCapture()) {
            // LANG=C.UTF-8: the JVM default locale has an empty country
            assertEquals("BR", phoneRegion(config, "", "pt-BR"));
            assertEquals("AR", phoneRegion(config, "", "es-AR"));
            // a UN M.49 region such as the 419 of es-419 is not a 2-letter country either
            assertEquals("IT", phoneRegion(config, "419", "it-IT"));
            // and with hostCountryCode removed
            assertEquals("DE", phoneRegion(config, null, "de-DE"));
            assertEquals(List.of(), warnings.messages());
        }
    }

    @Test
    public void withoutAnyCountryTheUnknownRegionIsUsedWithOneWarning() throws IOException {
        File config = graphConfig("auto");
        try (WarnCapture warnings = new WarnCapture()) {
            // the release's LocalConfig.txt has locale = en
            assertEquals("ZZ", phoneRegion(config, "", "en"));
            assertEquals(List.of("WARN phone-region=\"auto\" in " + config + ": neither the JVM locale nor the IPED"
                    + " locale (en) has a 2-letter country code, so the unknown region ZZ is used and phone numbers"
                    + " written without a country calling code are not recognized. Please specify an explicit"
                    + " 2-letter region code to recognize them."), warnings.messages());
        }
    }

    @Test
    public void anExplicitRegionIsKept() throws IOException {
        try (WarnCapture warnings = new WarnCapture()) {
            assertEquals("PT", phoneRegion(graphConfig("PT"), "", "en"));
            assertEquals("PT", phoneRegion(graphConfig("PT"), "BR", "pt-BR"));
            assertEquals(List.of(), warnings.messages());
        }
    }

    /**
     * What {@code GraphTask.getPhones} does with the resolved region: with
     * {@code ZZ}, {@code findNumbers} does not throw, skips the number written
     * without a country calling code and still finds the one written with '+'.
     */
    @Test
    public void theUnknownRegionStillFindsInternationalNumbers() {
        String text = "Call +55 61 98765-4321 or (61) 3333-4444 today";
        assertEquals(List.of("+5561987654321"), phones(text, "ZZ"));
        assertEquals(List.of("+5561987654321", "+556133334444"), phones(text, "BR"));
    }

    private static List<String> phones(String text, String region) {
        PhoneNumberUtil util = PhoneNumberUtil.getInstance();
        List<String> phones = new ArrayList<>();
        for (PhoneNumberMatch match : util.findNumbers(text, region, Leniency.POSSIBLE, Integer.MAX_VALUE)) {
            phones.add(util.format(match.number(), PhoneNumberFormat.E164));
        }
        return phones;
    }

    /**
     * The INFO and higher events of the {@link GraphConfiguration} logger while it
     * is open, as {@code <level> <message>}.
     */
    private static final class WarnCapture implements AutoCloseable {

        private final List<String> messages = Collections.synchronizedList(new ArrayList<>());
        private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        private final String name = GraphConfiguration.class.getName();
        private final AbstractAppender appender;

        WarnCapture() {
            appender = new AbstractAppender("T242-" + System.nanoTime(), null, null, true, Property.EMPTY_ARRAY) {
                @Override
                public void append(LogEvent event) {
                    messages.add(event.getLevel() + " " + event.getMessage().getFormattedMessage());
                }
            };
            appender.start();
            LoggerConfig logger = new LoggerConfig(name, Level.INFO, false);
            logger.addAppender(appender, Level.INFO, null);
            context.getConfiguration().addLogger(name, logger);
            context.updateLoggers();
        }

        List<String> messages() {
            synchronized (messages) {
                return List.copyOf(messages);
            }
        }

        @Override
        public void close() {
            context.getConfiguration().removeLogger(name);
            context.updateLoggers();
            appender.stop();
        }
    }
}
