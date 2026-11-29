package iped.rcp.core.session;

import java.nio.file.Path;

import iped.rcp.core.i18n.Messages;

/**
 * Explains a failed case open to the user (feature 005, US2, SC-007). The Open
 * Case and Recent Cases dialogs show this text, never the exception message,
 * which stays technical English for the log. A {@link CaseOpenException} is
 * described by its {@link CaseOpenException.Reason reason} and path in the UI
 * language; any other failure gets a localized generic text with the technical
 * cause appended. Toolkit-free, so the parity harness checks it headlessly.
 */
public final class CaseOpenMessages {

    private CaseOpenMessages() {
    }

    /** @return the localized text explaining why the open failed */
    public static String describe(Throwable error) {
        String text = error instanceof CaseOpenException failure ? specificText(failure) : null;
        return text != null ? text : withCause(Messages.getString("OpenCase.error.failed"), error);
    }

    /** The dedicated text of a known failure, or null when it has none. */
    private static String specificText(CaseOpenException failure) {
        Path path = failure.getPath();
        String shown = path != null ? path.toString() : null;
        Throwable cause = failure.getCause();
        return switch (failure.getReason()) {
            case PATH_NOT_FOUND -> shown == null ? null
                    : Messages.getString("OpenCase.recent.unavailable", (Object) shown);
            case NOT_A_CASE -> shown == null ? null : Messages.getString("OpenCase.error.notACase", (Object) shown);
            case INVALID_CASE_FOLDER -> shown == null ? null
                    : Messages.getString("OpenCase.error.invalidCaseFolder", (Object) shown);
            case UNREADABLE_CASE_LIST -> shown == null ? null
                    : withCause(Messages.getString("OpenCase.error.unreadableList", (Object) shown),
                            cause != null ? cause : failure);
            // the engine's own message is localized and names the missing image
            case EVIDENCE_NOT_FOUND -> cause == null || isBlank(cause.getMessage()) ? null
                    : Messages.getString("OpenCase.error.evidenceNotFound", (Object) cause.getMessage());
            case LOAD_FAILED -> null;
        };
    }

    /** {@code text}, then the technical cause of {@code error}. */
    private static String withCause(String text, Throwable error) {
        return Messages.getString("OpenCase.error.cause", text, technical(error));
    }

    /**
     * The technical description of {@code error}: the session service's own
     * message (it already says what failed), or the exception type and message.
     */
    private static String technical(Throwable error) {
        String message = error.getMessage();
        String type = error.getClass().getSimpleName();
        if (isBlank(message)) {
            return type;
        }
        return error instanceof CaseOpenException ? message : type + ": " + message;
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
