package iped.rcp.casecreation.profiles;

import iped.rcp.core.i18n.Messages;

/**
 * Error texts of the profile manager, the profile editor and the wizard's
 * profile page (feature 005, T032). An {@code UncheckedIOException} of
 * {@code ProfileService} only names the operation ("Failed to create profile
 * x"); its cause tells the investigator why (for instance
 * {@code AccessDeniedException: <path>} on a read-only install), so the cause
 * is appended.
 */
public final class ProfileErrors {

    private ProfileErrors() {
    }

    /**
     * @return the message of {@code ex}, followed by its cause (exception type
     *         and message) when it has one
     */
    public static String describe(RuntimeException ex) {
        String message = ex.getMessage() != null ? ex.getMessage() : ex.toString();
        Throwable cause = ex.getCause();
        if (cause == null || cause == ex) {
            return message;
        }
        String causeMessage = cause.getMessage();
        String causeText = causeMessage == null || causeMessage.isBlank() ? cause.getClass().getSimpleName()
                : cause.getClass().getSimpleName() + ": " + causeMessage;
        return Messages.getString("ProfileManager.error.cause", message, causeText);
    }
}
