package iped.rcp.core.i18n;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Short description of a failure for the error dialogs of the UI (T147,
 * Principle III): the most specific message of the cause chain, without
 * exception class names and on one line. The exception types, the full
 * messages and the stack trace belong to the log; callers place the summary
 * inside a catalog text. Toolkit-free and catalog-free, so the parity harness
 * checks it headlessly.
 */
public final class ErrorSummary {

    /** Longest summary returned; longer messages are cut with an ellipsis. */
    static final int MAX_LENGTH = 300;

    /** Upper bound of the cause chain walk (guards against pathological chains). */
    private static final int MAX_DEPTH = 32;

    /**
     * An exception class name, qualified or not ({@code java.io.IOException},
     * {@code IPEDException}, {@code Foo$BarError}), followed by the colon that
     * {@link Throwable#toString()} writes after it, or ending the message. A
     * wrapper built from its cause carries the cause's {@code toString()} as its
     * own message, so this is how class names reach messages. Only names ending
     * in {@code Exception}, {@code Error} or {@code Throwable} match: file names
     * such as {@code disk.E01} must survive.
     */
    private static final Pattern CLASS_NAME = Pattern.compile(
            "(?<![\\w$.])(?:[a-z_$][\\w$]*\\.)*[A-Z][\\w$]*(?:Exception|Error|Throwable)(?:\\$[\\w$]+)?(?::\\s*|\\s*$)");

    private static final Pattern LINE_BREAKS = Pattern.compile("\\s*\\R\\s*");

    private ErrorSummary() {
    }

    /**
     * @param error the failure (may be null)
     * @return the deepest non-blank message of the cause chain of
     *         {@code error}, without class names, on one line and at most
     *         {@value #MAX_LENGTH} characters long; empty when no throwable of
     *         the chain has a message
     */
    public static String of(Throwable error) {
        String summary = "";
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = error; t != null && seen.size() < MAX_DEPTH && seen.add(t); t = t.getCause()) {
            String message = clean(t.getMessage());
            if (!message.isEmpty()) {
                summary = message;
            }
        }
        return summary;
    }

    /** {@code message} without class names, on one line and capped at {@value #MAX_LENGTH} characters. */
    static String clean(String message) {
        if (message == null) {
            return "";
        }
        Matcher matcher = CLASS_NAME.matcher(message);
        String text = matcher.replaceAll("").strip();
        if (!text.equals(message.strip()) && text.endsWith(":")) {
            // "Error opening case: java.lang.NullPointerException" lost its tail
            text = text.substring(0, text.length() - 1).strip();
        }
        text = LINE_BREAKS.matcher(text).replaceAll(" ");
        if (text.length() > MAX_LENGTH) {
            text = text.substring(0, MAX_LENGTH - 1).strip() + "…";
        }
        return text;
    }
}
