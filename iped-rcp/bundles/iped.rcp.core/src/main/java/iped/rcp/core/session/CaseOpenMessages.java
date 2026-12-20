package iped.rcp.core.session;

import java.nio.file.Path;

import iped.rcp.core.i18n.ErrorSummary;
import iped.rcp.core.i18n.Messages;

/**
 * Explains a failed case open to the user (feature 005, US2, SC-007). The Open
 * Case and Recent Cases dialogs and the error dialog of a case given at startup
 * (T147) show this text, never the exception message, which stays technical
 * English for the log. A {@link CaseOpenException} is described by its
 * {@link CaseOpenException.Reason reason} and path in the UI language; any
 * other failure gets a localized generic text followed by the summary of the
 * underlying failure ({@link ErrorSummary}: its most specific message, without
 * exception class names), unless the text already says it. Toolkit-free, so
 * the parity harness checks it headlessly. A data source container or a
 * Sleuthkit image that is missing and was not relocated (tasks T125 and T209)
 * is named with the text of the question the user answered, and a missing
 * segment of the image chosen (task T209) with the engine's own label.
 */
public final class CaseOpenMessages {

    /** Engine catalog, which names a missing evidence image in the UI language ({@value #IMAGE_NOT_FOUND_KEY}). */
    private static final String ENGINE_BUNDLE = "iped-engine-messages";

    /** The engine's localized label of a missing image, followed by its path in the engine's own messages. */
    private static final String IMAGE_NOT_FOUND_KEY = "IPEDSource.ImageNotFound";

    private CaseOpenMessages() {
    }

    /** @return the localized text explaining why the open failed */
    public static String describe(Throwable error) {
        String text = error instanceof CaseOpenException failure ? specificText(failure) : null;
        return text != null ? text : withCause(Messages.getString("OpenCase.error.failed"), underlying(error));
    }

    /**
     * The text of a case that is not there ({@link CaseOpenException.Reason#PATH_NOT_FOUND}),
     * naming it as given. Also for a case path given at startup that is not
     * even a valid path on this system, which no session can try (T177), and
     * for a line of a case list that is not one, named as written (T230).
     *
     * @param shownPath the case path, as the user gave or chose it
     * @return the localized text
     */
    public static String unavailable(String shownPath) {
        return Messages.getString("OpenCase.recent.unavailable", (Object) shownPath);
    }

    /**
     * The failure behind {@code error}: the cause of a
     * {@link CaseOpenException}, whose own message is the session service's
     * technical English for the log, or {@code error} itself.
     */
    private static Throwable underlying(Throwable error) {
        return error instanceof CaseOpenException ? error.getCause() : error;
    }

    /**
     * The dedicated text of a known failure, or null when it has none. The
     * path is the one the failure names as the user gave it
     * ({@link CaseOpenException#getShownPath()}): also a case list line that
     * is not a valid path on this system (T230).
     */
    private static String specificText(CaseOpenException failure) {
        Path path = failure.getPath();
        String shown = failure.getShownPath();
        Throwable cause = failure.getCause();
        return switch (failure.getReason()) {
            case PATH_NOT_FOUND -> shown == null ? null : unavailable(shown);
            case NOT_A_CASE -> shown == null ? null : Messages.getString("OpenCase.error.notACase", (Object) shown);
            case INVALID_CASE_FOLDER -> shown == null ? null
                    : Messages.getString("OpenCase.error.invalidCaseFolder", (Object) shown);
            // a file, not called a folder (T230)
            case INVALID_CASE_FILE -> shown == null ? null
                    : Messages.getString("OpenCase.error.invalidCaseFile", (Object) shown);
            case UNREADABLE_CASE_LIST -> shown == null ? null
                    : withCause(Messages.getString("OpenCase.error.unreadableList", (Object) shown), cause);
            // a moved data source container or Sleuthkit image without a new
            // location (T125, DV-109; T209, DV-141)
            case EVIDENCE_NOT_FOUND -> cause instanceof MovedDataSources.NotRelocated moved
                    ? notRelocated(path, moved)
                    : evidenceNotFound(path, cause);
            case LOAD_FAILED -> null;
        };
    }

    /**
     * The text of a case refused because a data source container or a
     * Sleuthkit image is missing and was not relocated (tasks T125 and T209,
     * divergences DV-109 and DV-141): the missing-evidence text, whose line
     * naming the container or the image is the one of the question the user
     * just answered ({@code SelectImage.ImageNotFound} and the path); on
     * read-only media, its own text, which says why the new location cannot
     * be recorded and what to do; for a segment of the image chosen that is
     * not there, the line of the engine's label of a missing segment
     * ({@code IPEDSource.ImgFragNotFound}) and the segment.
     */
    private static String notRelocated(Path path, MovedDataSources.NotRelocated moved) {
        if (path == null) {
            return null;
        }
        return switch (moved.why()) {
            case NOT_RECORDABLE -> Messages.getString("OpenCase.error.movedSourceReadOnly",
                    (Object) MovedDataSources.warningText(path));
            case SEGMENT_MISSING -> Messages.getString("OpenCase.error.evidenceNotFound",
                    (Object) MovedDataSources.segmentText(path));
            case CANCELLED, NO_RESOLVER -> Messages.getString("OpenCase.error.evidenceNotFound",
                    (Object) MovedDataSources.warningText(path));
        };
    }

    /**
     * The missing-evidence text. The line naming the image is the engine's
     * own, in the UI language: with the image as the failure's path (the
     * engine failed in English while loading the case), its localized label
     * followed by that path; otherwise the message of the engine's image
     * check, which is already localized and names the image.
     */
    private static String evidenceNotFound(Path image, Throwable cause) {
        String detail;
        if (image != null) {
            String label = Messages.getString(ENGINE_BUNDLE, IMAGE_NOT_FOUND_KEY);
            detail = (label.startsWith("!") ? "" : label) + image;
        } else {
            detail = cause != null ? cause.getMessage() : null;
        }
        return isBlank(detail) ? null : Messages.getString("OpenCase.error.evidenceNotFound", (Object) detail);
    }

    /**
     * {@code text}, then the summary of {@code cause} (T147: no exception
     * class names, which only the log keeps). The text alone when there is no
     * cause, when the cause has no message, or when the text already says it.
     * A file system failure whose message is only the path the text names
     * adds its reason alone, in the UI language ({@link ErrorSummary#of(Throwable, String)}).
     */
    private static String withCause(String text, Throwable cause) {
        String summary = ErrorSummary.of(cause, text);
        if (summary.isEmpty() || text.contains(summary)) {
            return text;
        }
        return Messages.getString("OpenCase.error.cause", text, summary);
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
