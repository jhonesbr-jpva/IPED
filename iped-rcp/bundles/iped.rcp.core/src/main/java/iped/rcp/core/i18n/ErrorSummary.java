package iped.rcp.core.i18n;

import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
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
 * inside a catalog text.
 *
 * <p>
 * The JDK builds the usual file system failures ({@link AccessDeniedException},
 * {@link NoSuchFileException}, {@link NotDirectoryException}, ...) with the
 * path alone: their reason is {@code null} and their type says what failed.
 * Since the type stays in the log, such a failure is summarized as its path
 * followed by its reason from the desktop catalog, in the UI language, as
 * {@link FileSystemException#getMessage()} writes a reason it has. Toolkit-free,
 * so the parity harness checks it headlessly.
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
     *         {@value #MAX_LENGTH} characters long, with the localized reason
     *         of a file system failure that has none; empty when no throwable
     *         of the chain has a message
     */
    public static String of(Throwable error) {
        return of(error, null);
    }

    /**
     * {@link #of(Throwable)} for a text that already names a path: a file
     * system failure whose message is only a path that {@code shown} contains
     * is summarized by its localized reason alone.
     *
     * @param error the failure (may be null)
     * @param shown the text the summary goes with (may be null)
     */
    public static String of(Throwable error, String shown) {
        String summary = "";
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = error; t != null && seen.size() < MAX_DEPTH && seen.add(t); t = t.getCause()) {
            String message = clean(t.getMessage());
            String reason = fileSystemReason(t);
            if (reason != null) {
                boolean named = !message.isEmpty() && shown != null && shown.contains(message);
                message = message.isEmpty() || named ? reason : withReason(message, reason);
            }
            if (!message.isEmpty()) {
                summary = message;
            }
        }
        return summary;
    }

    /**
     * The reason of a file system failure that carries none (its message is
     * only its path, or its two paths), from the desktop catalog; {@code null}
     * for any other throwable.
     */
    static String fileSystemReason(Throwable t) {
        if (!(t instanceof FileSystemException failure) || failure.getReason() != null) {
            return null;
        }
        String key;
        if (failure instanceof AccessDeniedException) {
            key = "ErrorSummary.accessDenied";
        } else if (failure instanceof NoSuchFileException) {
            key = "ErrorSummary.noSuchFile";
        } else if (failure instanceof NotDirectoryException) {
            key = "ErrorSummary.notDirectory";
        } else if (failure instanceof FileAlreadyExistsException) {
            key = "ErrorSummary.alreadyExists";
        } else if (failure instanceof DirectoryNotEmptyException) {
            key = "ErrorSummary.directoryNotEmpty";
        } else {
            // NotLinkException, FileSystemLoopException, a plain FileSystemException
            key = "ErrorSummary.fileSystemError";
        }
        return Messages.getString(key);
    }

    /**
     * {@code path: reason} in at most {@value #MAX_LENGTH} characters: a path
     * too long for both is cut, with an ellipsis, before the reason, so the
     * reason, the part the dialog needs, is always whole.
     *
     * @param path   the path (or the two paths) of the failure, already cleaned
     * @param reason the localized reason
     */
    static String withReason(String path, String reason) {
        String tail = ": " + reason;
        int room = MAX_LENGTH - tail.length();
        if (room < 2) {
            return clean(reason);
        }
        String shownPath = path;
        if (shownPath.length() > room) {
            shownPath = shownPath.substring(0, room - 1).strip() + "…";
        }
        return shownPath + tail;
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
