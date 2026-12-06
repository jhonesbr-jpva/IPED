package iped.app.processing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.MissingResourceException;
import java.util.Properties;
import java.util.function.Function;

import org.junit.Test;

import iped.exception.IPEDException;

/**
 * T147 (PG-15, Principle III): the error dialog of the processing initializer
 * shows catalog text in the UI language that points to the log, never the
 * exception's {@code toString()}. Reads the English and Portuguese engine
 * catalogs straight from the source tree, so it proves the language without
 * depending on the JVM locale.
 */
public class MainStartupErrorMessageTest {

    private static final File LOG = new File("log", "IPED-2026-12-06-10-00-00.log").getAbsoluteFile();

    private static final Exception ERROR = new IPEDException(
            "Invalid value for numThreads in LocalConfig.txt: java.lang.NumberFormatException: abc");

    @Test
    public void pointsToTheLogInTheLanguageOfTheCatalog() throws IOException {
        Properties english = catalog("");
        Properties portuguese = catalog("_pt_BR");
        for (Properties catalog : new Properties[] { english, portuguese }) {
            String text = Main.startupErrorMessage(lookup(catalog), LOG, ERROR);
            assertEquals(catalog.getProperty("Main.StartupError") + "\n\n" + catalog.getProperty("Main.StartupError.Log")
                    + "\n" + LOG.getAbsolutePath(), text);
            assertNoTechnicalText(text);
        }
        assertNotEquals(english.getProperty("Main.StartupError"), portuguese.getProperty("Main.StartupError"));
    }

    @Test
    public void saysWhenNoLogFileWasWritten() throws IOException {
        for (String suffix : new String[] { "", "_pt_BR" }) {
            Properties catalog = catalog(suffix);
            String text = Main.startupErrorMessage(lookup(catalog), null, ERROR);
            assertEquals(catalog.getProperty("Main.StartupError") + "\n\n" + catalog.getProperty("Main.StartupError.NoLog"),
                    text);
            assertNoTechnicalText(text);
        }
    }

    @Test
    public void fallsBackToTheExceptionTextWithoutACatalog() {
        Function<String, String> missing = key -> {
            throw new MissingResourceException("catalog not found", "iped-engine-messages", key);
        };
        assertEquals(ERROR.toString(), Main.startupErrorMessage(missing, LOG, ERROR));
    }

    private static void assertNoTechnicalText(String text) {
        assertFalse(text, text.contains("IPEDException"));
        assertFalse(text, text.contains("NumberFormatException"));
        assertFalse(text, text.contains(ERROR.getMessage()));
        assertFalse(text, text.startsWith("!"));
    }

    private static Function<String, String> lookup(Properties catalog) {
        return key -> {
            String value = catalog.getProperty(key);
            if (value == null) {
                throw new MissingResourceException("missing key", "iped-engine-messages", key);
            }
            return value;
        };
    }

    /** The engine catalog of the given suffix, read as UTF-8 from the source tree. */
    private static Properties catalog(String suffix) throws IOException {
        Path file = Path.of("resources", "localization", "iped-engine-messages" + suffix + ".properties");
        assertTrue("catalog not found from " + System.getProperty("user.dir") + ": " + file, Files.isRegularFile(file));
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }
}
