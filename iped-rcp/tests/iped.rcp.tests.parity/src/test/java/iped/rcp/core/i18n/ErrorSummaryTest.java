package iped.rcp.core.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.Test;

import iped.exception.IPEDException;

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
