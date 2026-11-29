package iped.rcp.core.session;

/**
 * Thrown by a session-bound operation (search, sort) when no case session is
 * open, or when the session it started on was closed or replaced by another
 * case before it finished. Since feature 005 this is a routine user action:
 * File ▸ Open Case, File ▸ Recent Cases and the near-live open offered after
 * New Case all close the open case first.
 *
 * <p>
 * Callers treat it as a cancellation, not as a failure: there is nothing to
 * show for a case that is gone, so it is neither logged as an error nor
 * reported to the user.
 *
 * <p>
 * It extends {@link IllegalStateException}, the type these operations already
 * threw for "no case session is open", so existing handlers keep working.
 */
public class SessionClosedException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    public SessionClosedException(String message) {
        super(message);
    }

    public SessionClosedException(String message, Throwable cause) {
        super(message, cause);
    }
}
