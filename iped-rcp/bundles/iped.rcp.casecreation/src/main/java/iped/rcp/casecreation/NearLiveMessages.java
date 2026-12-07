package iped.rcp.casecreation;

import java.nio.file.Path;
import java.util.OptionalInt;

import iped.rcp.core.i18n.ErrorSummary;
import iped.rcp.core.i18n.Messages;

/**
 * Texts of the near-live open offer ({@link NearLiveOpenOffer}) that need no
 * widget. Toolkit-free, so the parity harness checks them headlessly (T147).
 */
final class NearLiveMessages {

    private NearLiveMessages() {
    }

    /**
     * Text of the dialog shown when the wait for the case failed unexpectedly
     * (T147, Principle III): the summarized cause ({@link ErrorSummary}, no
     * exception class names), where to open the case later and where the
     * processing log is. The exception itself only goes to the log.
     *
     * @param error what stopped the wait (may be null)
     * @param log   the processing log, or null when it is unknown
     */
    static String waitError(Throwable error, Path log) {
        String cause = ErrorSummary.of(error);
        if (cause.isEmpty()) {
            cause = Messages.getString("NewCaseWizard.nearLive.errorUnknown");
        }
        return Messages.getString("NewCaseWizard.nearLive.error", cause, openCaseMenuPath(), logText(log));
    }

    /**
     * Text of the dialog shown when the processing ended before the case
     * could be opened: its exit code and where its log is. The log was looked
     * up by the wait, off the UI thread (T147); this only formats it.
     *
     * @param exitCode the exit code of the processing, when known
     * @param log      the processing log, or null when it was not found
     */
    static String processingEnded(OptionalInt exitCode, Path log) {
        String code = exitCode.isPresent() ? Integer.toString(exitCode.getAsInt()) : "?";
        return Messages.getString("NewCaseWizard.nearLive.ended", code, logText(log));
    }

    /** The processing log, or the catalog's description of where to look for it. */
    private static String logText(Path log) {
        return log != null ? log.toString() : Messages.getString("NewCaseWizard.nearLive.logUnknown");
    }

    /** "File > Open Case", from the actual (localized) main-menu labels. */
    static String openCaseMenuPath() {
        return stripEllipsis(Messages.getString("RcpMenu.File")) + " > "
                + stripEllipsis(Messages.getString("RcpMenu.OpenCase"));
    }

    private static String stripEllipsis(String label) {
        String result = label.trim();
        if (result.endsWith("...")) {
            result = result.substring(0, result.length() - 3);
        } else if (result.endsWith("…")) {
            result = result.substring(0, result.length() - 1);
        }
        return result.trim();
    }
}
