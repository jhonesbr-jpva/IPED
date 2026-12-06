package iped.rcp.core.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.exception.IPEDException;
import iped.rcp.tests.parity.UiLocale;

/**
 * T147 (PG-15, Principle III): the error dialogs show the summary of a failure
 * — its most specific message, on one line — and never exception class names,
 * which only the log keeps.
 */
class ErrorSummaryTest {

    @Test
    void theDeepestMessageOfTheChainWins() {
        // what IPEDSource and the session service build around an I/O failure
        IOException io = new IOException("read past EOF: segments_3");
        Exception wrapped = new Exception("Error opening case: " + new RuntimeException(io).getMessage(),
                new RuntimeException(io));
        assertEquals("read past EOF: segments_3", ErrorSummary.of(wrapped));

        ExecutionException task = new ExecutionException(new IllegalStateException("Index not found"));
        assertEquals("Index not found", ErrorSummary.of(task));
    }

    @Test
    void classNamesAreRemovedFromMessages() {
        // a wrapper built from its cause carries the cause's toString()
        assertEquals("disk error", ErrorSummary.clean("java.lang.RuntimeException: java.io.IOException: disk error"));
        assertEquals("Error opening case", ErrorSummary.clean("Error opening case: java.lang.NullPointerException"));
        assertEquals("", ErrorSummary.clean("java.lang.NullPointerException"));
        assertEquals("busy", ErrorSummary.clean("IllegalStateException: busy"));
        assertEquals("inner", ErrorSummary.clean("iped.engine.Foo$BarException: inner"));
        assertEquals("", ErrorSummary.of(new RuntimeException(new NullPointerException())));

        // file names, the engine's localized labels and ordinary words survive
        String image = "Image Not Found: C:\\ev\\disk.E01";
        assertEquals(image, ErrorSummary.clean(image));
        assertEquals("Error: disk.E01 is gone", ErrorSummary.clean("Error: disk.E01 is gone"));
        assertEquals("[SQLITE_ERROR] SQL error or missing database",
                ErrorSummary.clean("[SQLITE_ERROR] SQL error or missing database"));
    }

    @Test
    void anIoFailureKeepsItsPathAndReason() {
        AccessDeniedException denied = new AccessDeniedException("C:\\case\\iped\\index", null, "Access is denied");
        assertEquals("C:\\case\\iped\\index: Access is denied", ErrorSummary.of(new UncheckedIOException(denied)));
    }

    /**
     * The JDK builds the usual file system failures with the path alone: no
     * reason, the type says what failed, and the type stays in the log. The
     * summary was the bare path; the reason now comes from the catalog.
     */
    @Test
    void aFileSystemFailureWithoutAReasonGetsOneFromTheCatalog(@TempDir Path tmp) {
        assumeCatalogs();
        Path missing = tmp.resolve("cases.txt");
        NoSuchFileException real = assertThrows(NoSuchFileException.class, () -> Files.readAllLines(missing));
        assertNull(real.getReason(), "the JDK gives no reason");
        assertEquals(missing + ": " + Messages.getString("ErrorSummary.noSuchFile"),
                ErrorSummary.of(new UncheckedIOException(real)));

        String path = "C:\\case\\iped\\index";
        assertEquals(path + ": " + Messages.getString("ErrorSummary.accessDenied"),
                ErrorSummary.of(new RuntimeException(new AccessDeniedException(path))));
        assertEquals(path + ": " + Messages.getString("ErrorSummary.notDirectory"),
                ErrorSummary.of(new NotDirectoryException(path)));
        assertEquals(path + ": " + Messages.getString("ErrorSummary.directoryNotEmpty"),
                ErrorSummary.of(new DirectoryNotEmptyException(path)));
        assertEquals(path + ": " + Messages.getString("ErrorSummary.fileSystemError"),
                ErrorSummary.of(new FileSystemLoopException(path)));
        // a move keeps both paths
        assertEquals("a.txt -> b.txt: " + Messages.getString("ErrorSummary.alreadyExists"),
                ErrorSummary.of(new FileAlreadyExistsException("a.txt", "b.txt", null)));
        // no path at all: the reason alone
        assertEquals(Messages.getString("ErrorSummary.fileSystemError"), ErrorSummary.of(new FileSystemException(null)));
    }

    /** A text that already names the path gets the reason alone, other texts the path too. */
    @Test
    void aTextThatNamesThePathGetsTheReasonAlone() {
        assumeCatalogs();
        String path = "C:\\case\\cases.txt";
        AccessDeniedException denied = new AccessDeniedException(path);
        assertEquals(Messages.getString("ErrorSummary.accessDenied"),
                ErrorSummary.of(denied, "The case list could not be read:\n" + path));
        assertEquals(path + ": " + Messages.getString("ErrorSummary.accessDenied"),
                ErrorSummary.of(denied, "The case could not be opened."));
        assertEquals(path + ": " + Messages.getString("ErrorSummary.accessDenied"), ErrorSummary.of(denied, null));
    }

    /** The reason is in the UI language, not the English of the root catalog. */
    @Test
    void theReasonIsInTheUiLanguage() throws Throwable {
        assumeCatalogs();
        String path = "C:\\case\\iped\\index";
        Locale ptBr = Locale.forLanguageTag("pt-BR");
        Properties english = UiLocale.catalog(Messages.DESKTOP_BUNDLE, Locale.ENGLISH);
        UiLocale.run(ptBr, () -> {
            String reason = UiLocale.catalog(Messages.DESKTOP_BUNDLE, ptBr).getProperty("ErrorSummary.accessDenied");
            assertNotEquals(english.getProperty("ErrorSummary.accessDenied"), reason, "pt-BR keeps the English text");
            assertEquals(path + ": " + reason, ErrorSummary.of(new AccessDeniedException(path)));
        });
    }

    private static void assumeCatalogs() {
        assumeTrue(!Messages.getString("ErrorSummary.accessDenied").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    @Test
    void failuresWithoutAMessageHaveNoSummary() {
        assertEquals("", ErrorSummary.of(null));
        assertEquals("", ErrorSummary.of(new IllegalStateException()));
        assertEquals("", ErrorSummary.of(new IPEDException("   ")));
    }

    @Test
    void longOrMultiLineMessagesBecomeOneShortLine() {
        assertEquals("first line second line", ErrorSummary.clean("first line\r\n   second line\n"));
        String summary = ErrorSummary.clean("x".repeat(ErrorSummary.MAX_LENGTH * 2));
        assertEquals(ErrorSummary.MAX_LENGTH, summary.length());
        assertTrue(summary.endsWith("…"), summary);
    }

    @Test
    void aCyclicChainEnds() {
        Exception first = new Exception("first");
        Exception second = new Exception("second", first);
        first.initCause(second);
        assertEquals("first", ErrorSummary.of(second));
    }
}
