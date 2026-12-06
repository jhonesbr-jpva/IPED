package iped.rcp.casecreation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import iped.rcp.core.i18n.Messages;
import iped.rcp.tests.parity.UiLocale;

/**
 * T147 (PG-15, Principle III): when the wait for the case being processed
 * fails unexpectedly, the near-live offer explains it in the UI language —
 * the summarized cause, where to open the case later and the processing log —
 * instead of the exception's {@code toString()}, in pt-BR and in English.
 */
class NearLiveMessagesTest {

    @BeforeAll
    static void catalogsAvailable() {
        assumeTrue(!Messages.getString("NewCaseWizard.nearLive.error").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    @Test
    void anUnexpectedFailureOfTheWaitIsExplainedInTheUiLanguage() throws Throwable {
        Path log = Path.of("iped-install", "log", "IPED-2026-12-06-10-00-00.log").toAbsolutePath();
        Path index = Path.of("new-case", "iped", "index").toAbsolutePath();
        // what a failed readiness probe could throw: an unchecked I/O failure
        UncheckedIOException probeFailure = new UncheckedIOException(
                new AccessDeniedException(index.toString(), null, "Access is denied"));
        String summary = index + ": Access is denied";

        for (Locale locale : List.of(Locale.forLanguageTag("pt-BR"), Locale.ENGLISH)) {
            UiLocale.run(locale, () -> {
                Properties catalog = UiLocale.catalog(Messages.DESKTOP_BUNDLE, locale);
                String menuPath = NearLiveMessages.openCaseMenuPath();
                assertTrue(menuPath.startsWith(catalog.getProperty("RcpMenu.File") + " > "), menuPath);

                String text = NearLiveMessages.waitError(probeFailure, log);
                assertEquals(UiLocale.format(catalog, "NewCaseWizard.nearLive.error", summary, menuPath, log.toString()),
                        text);
                assertNoTechnicalText(text, probeFailure);

                // nothing to summarize, log not found: the catalog says so
                IllegalStateException bare = new IllegalStateException();
                String unknown = NearLiveMessages.waitError(bare, null);
                assertEquals(UiLocale.format(catalog, "NewCaseWizard.nearLive.error",
                        catalog.getProperty("NewCaseWizard.nearLive.errorUnknown"), menuPath,
                        catalog.getProperty("NewCaseWizard.nearLive.logUnknown")), unknown);
                assertNoTechnicalText(unknown, bare);

                assertEquals(catalog.getProperty("NewCaseWizard.nearLive.unavailable.title"),
                        Messages.getString("NewCaseWizard.nearLive.unavailable.title"), "dialog title");
            });
        }
    }

    private static void assertNoTechnicalText(String text, Throwable error) {
        assertFalse(text.contains("!NewCaseWizard."), "raw catalog key: " + text);
        assertFalse(text.contains(error.toString()), "exception text shown: " + text);
        for (Throwable t = error; t != null; t = t.getCause()) {
            assertFalse(text.contains(t.getClass().getSimpleName()), "exception class name shown: " + text);
        }
    }
}
