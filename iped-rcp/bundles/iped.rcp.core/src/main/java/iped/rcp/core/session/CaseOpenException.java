package iped.rcp.core.session;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Failure to open a case session (invalid case folder, missing index,
 * missing evidence images, corrupted data...). The session rolls back to
 * {@link SessionState#CLOSED} before this is thrown, so callers only need to
 * report the error to the user (FR-001 acceptance: clean shutdown, no
 * half-open session).
 *
 * <p>
 * The message is technical English, meant for the log. {@link #getReason()}
 * and {@link #getPath()} tell the kinds of failure apart, so the UI can explain
 * them in the user's language ({@link CaseOpenMessages}, feature 005 SC-007).
 */
public class CaseOpenException extends Exception {

    /** What prevented the open. */
    public enum Reason {
        /** The engine could not load the case (index, configuration, interruption...); the default. */
        LOAD_FAILED,
        /**
         * The path does not exist: moved, deleted, or on a drive or share that
         * is offline. A single case path, one of several or a line of a case
         * list (task T197). Also a line of a case list that is not even a valid
         * path on this system, which cannot exist: it has no {@link #getPath()}
         * and {@link #getShownPath()} gives it as written (task T230).
         */
        PATH_NOT_FOUND,
        /** The path exists but neither is a case nor holds one ({@link NotACaseException}). */
        NOT_A_CASE,
        /**
         * A folder that exists, given among several or listed in a case list,
         * is not a case folder; a path that does not exist is
         * {@link #PATH_NOT_FOUND}, and a file is {@link #INVALID_CASE_FILE}.
         */
        INVALID_CASE_FOLDER,
        /**
         * A file that exists (anything but a folder), given among several case
         * paths or listed in a case list, where only case folders go: a case
         * list next to another case, for one (task T230). A case list goes alone.
         */
        INVALID_CASE_FILE,
        /** The case list file could not be read. */
        UNREADABLE_CASE_LIST,
        /** Evidence images the case refers to were not found. */
        EVIDENCE_NOT_FOUND
    }

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    private final transient Path path;

    /** The path as the user gave it when it is not even a valid path on this system (task T230), or null. */
    private final String givenPath;

    public CaseOpenException(String message) {
        this(Reason.LOAD_FAILED, null, message, null);
    }

    public CaseOpenException(String message, Throwable cause) {
        this(Reason.LOAD_FAILED, null, message, cause);
    }

    /**
     * @param reason  what prevented the open
     * @param path    the path the failure is about, or null
     * @param message technical message, for the log
     */
    public CaseOpenException(Reason reason, Path path, String message) {
        this(reason, path, message, null);
    }

    /**
     * @param reason  what prevented the open
     * @param path    the path the failure is about, or null
     * @param message technical message, for the log
     * @param cause   the underlying failure, or null
     */
    public CaseOpenException(Reason reason, Path path, String message, Throwable cause) {
        this(reason, path, null, message, cause);
    }

    private CaseOpenException(Reason reason, Path path, String givenPath, String message, Throwable cause) {
        super(message);
        if (cause != null) {
            initCause(cause);
        }
        this.reason = Objects.requireNonNull(reason, "reason");
        this.path = path;
        this.givenPath = givenPath;
    }

    /**
     * A case path that is not even a valid path on this system (a reserved
     * character on Windows, a NUL character), as a line of a case list may be
     * (task T230): it cannot exist, so it fails as {@link Reason#PATH_NOT_FOUND},
     * without a {@link #getPath()}, and {@link #getShownPath()} gives it as
     * the user wrote it, so the UI can say that this case is not available.
     *
     * @param given   the path as written
     * @param message technical message, for the log
     * @param cause   the parser's failure, or null
     * @return the failure
     */
    public static CaseOpenException invalidPath(String given, String message, Throwable cause) {
        return new CaseOpenException(Reason.PATH_NOT_FOUND, null, Objects.requireNonNull(given, "given"), message,
                cause);
    }

    /** @return what prevented the open */
    public Reason getReason() {
        return reason;
    }

    /** @return the path the failure is about, or null when there is none */
    public Path getPath() {
        return path;
    }

    /**
     * @return the path the failure is about as the UI names it: {@link #getPath()}
     *         as text, or a path that is not valid on this system as written
     *         ({@link #invalidPath}); null when there is none
     */
    public String getShownPath() {
        return path != null ? path.toString() : givenPath;
    }
}
