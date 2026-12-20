package iped.rcp.core.session;

import java.io.File;
import java.util.Objects;

/**
 * The failure of the engine's {@code IPEDSource} constructor when it can
 * neither find nor relocate an image of the {@code sleuth.db} of a case (task
 * T209): the {@link CaseOpenException.Reason#EVIDENCE_NOT_FOUND} naming the
 * image that the session service has reported since feature 005 (the same
 * reason, path, message and cause as {@link CaseSessionService#openFailure}),
 * plus the case folder it is about and the image path exactly as the engine
 * named it, the first path of the image in that {@code sleuth.db}.
 *
 * <p>
 * The opener of the session ({@code openMultiSource}) throws it for a single
 * case and for the case of a multicase whose loading failed, so the open can
 * ask for the image ({@link MovedDataSources.ImageQuestions}) and open the
 * cases again; the near-live reloads never ask and keep the previous source.
 * It leaves the session service only as the refusal of today, when the image
 * is not asked for (no resolver: the headless parity harness).
 */
final class MissingImageException extends CaseOpenException {

    private static final long serialVersionUID = 1L;

    /** The case folder whose {@code sleuth.db} names the image. */
    private final transient File caseDir;

    /** The first path of the image in the {@code sleuth.db}, as the engine named it. */
    private final String recorded;

    /**
     * @param caseDir the case folder that failed to open
     * @param failure what the constructor threw: a plain {@link RuntimeException}
     *                whose message is {@value CaseSessionService#ENGINE_IMAGE_NOT_FOUND}
     *                followed by the image path ({@link CaseSessionService#missingImage}
     *                is not null for it)
     */
    MissingImageException(File caseDir, RuntimeException failure) {
        super(Reason.EVIDENCE_NOT_FOUND, Objects.requireNonNull(CaseSessionService.missingImage(failure), "image"),
                "Error opening case: " + failure.getMessage(), failure);
        this.caseDir = Objects.requireNonNull(caseDir, "caseDir");
        this.recorded = failure.getMessage().substring(CaseSessionService.ENGINE_IMAGE_NOT_FOUND.length());
    }

    /** @return the case folder whose {@code sleuth.db} names the image */
    File caseDir() {
        return caseDir;
    }

    /** @return the first path of the image in the {@code sleuth.db}, as the engine named it */
    String recorded() {
        return recorded;
    }
}
