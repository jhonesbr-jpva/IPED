package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.exception.IPEDException;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException.Reason;

/**
 * Feature 005 (US2, SC-007): the Open Case and Recent Cases dialogs explain a
 * failed open in the UI language ({@link CaseOpenMessages}). Each known failure
 * of the session service maps to its own catalog text naming the path; any
 * other failure gets the generic text with the technical cause appended; the
 * technical English message is never the whole text. Expectations are built
 * with {@link Messages} itself, so the test holds in any JVM locale.
 */
class CaseOpenMessagesTest {

    @BeforeAll
    static void catalogsAvailable() {
        assumeTrue(!Messages.getString("OpenCase.error.failed").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    @Test
    void serviceFailuresGetTheirOwnLocalizedText(@TempDir Path tmp) throws Exception {
        ICaseSessionManager sessions = new CaseSessionService();
        Path missing = tmp.resolve("unplugged-drive").resolve("case");
        Path emptyFolder = Files.createDirectories(tmp.resolve("empty-mount-point"));
        Path badList = Files.writeString(tmp.resolve("cases.txt"), emptyFolder + "\n", StandardCharsets.UTF_8);

        CaseOpenException notFound = assertThrows(CaseOpenException.class,
                () -> sessions.resolveCaseFolders(List.of(missing)));
        assertDescribed(Messages.getString("OpenCase.recent.unavailable", (Object) missing.toString()), notFound);

        CaseOpenException notACase = assertThrows(NotACaseException.class,
                () -> sessions.resolveCaseFolders(List.of(emptyFolder)));
        assertDescribed(Messages.getString("OpenCase.error.notACase", (Object) emptyFolder.toString()), notACase);

        CaseOpenException invalid = assertThrows(CaseOpenException.class,
                () -> sessions.resolveCaseFolders(List.of(badList)));
        assertDescribed(Messages.getString("OpenCase.error.invalidCaseFolder", (Object) emptyFolder.toString()),
                invalid);
    }

    @Test
    void failuresWithADedicatedTextAndACause() {
        Path list = Path.of("cases.txt").toAbsolutePath();
        CaseOpenException unreadable = new CaseOpenException(Reason.UNREADABLE_CASE_LIST, list,
                "Error reading multicase list: " + list, new AccessDeniedException(list.toString()));
        assertDescribed(Messages.getString("OpenCase.error.cause",
                Messages.getString("OpenCase.error.unreadableList", (Object) list.toString()),
                "AccessDeniedException: " + list), unreadable);

        // the engine's message is already localized and names the image
        String engineMessage = "Image Not Found: " + Path.of("evidence.E01").toAbsolutePath();
        CaseOpenException evidence = new CaseOpenException(Reason.EVIDENCE_NOT_FOUND, null,
                "Evidence image check failed: " + engineMessage, new IPEDException(engineMessage));
        assertDescribed(Messages.getString("OpenCase.error.evidenceNotFound", (Object) engineMessage), evidence);
    }

    /**
     * The usual missing-evidence failure: the IPEDSource constructor can
     * neither find nor relocate an image of the case (unplugged evidence
     * drive) and, never asking the user here, throws a plain
     * RuntimeException with an English message naming the image. The
     * session service passes the image as the path, and the text names it
     * after the engine's own localized label. The same wrapping covers each
     * case of a multicase (the failure of its loading task).
     * NearLiveProcessingTest checks it against a real case.
     */
    @Test
    void anImageTheEngineCannotFindWhileLoadingIsMissingEvidence() {
        Path image = Path.of("unplugged-drive", "ev", "disk.E01").toAbsolutePath();
        RuntimeException engine = new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND + image);

        CaseOpenException failure = CaseSessionService.openFailure(engine);
        assertEquals(Reason.EVIDENCE_NOT_FOUND, failure.getReason());
        assertEquals(image, failure.getPath());
        assertSame(engine, failure.getCause());
        String label = Messages.getString("iped-engine-messages", "IPEDSource.ImageNotFound");
        assertFalse(label.startsWith("!"), "engine catalog not found: " + label);
        assertDescribed(Messages.getString("OpenCase.error.evidenceNotFound", (Object) (label + image)), failure);

        // only that engine failure: other load failures keep the generic text
        Reason other = CaseSessionService.openFailure(new RuntimeException("Index not found: " + image)).getReason();
        assertEquals(Reason.LOAD_FAILED, other);
        assertNull(CaseSessionService.missingImage(new IllegalStateException(engine.getMessage())));
        assertNull(CaseSessionService.missingImage(new RuntimeException((String) null)));
        assertNull(CaseSessionService.missingImage(new RuntimeException(CaseSessionService.ENGINE_IMAGE_NOT_FOUND)));
    }

    @Test
    void otherFailuresGetTheGenericTextWithTheTechnicalCause() {
        String generic = Messages.getString("OpenCase.error.failed");

        CaseOpenException loadFailed = new CaseOpenException("Error opening case: Index not found",
                new IllegalStateException("Index not found"));
        assertDescribed(Messages.getString("OpenCase.error.cause", generic, "Error opening case: Index not found"),
                loadFailed);

        IllegalStateException unexpected = new IllegalStateException("A case session is already OPENING");
        assertDescribed(Messages.getString("OpenCase.error.cause", generic,
                "IllegalStateException: A case session is already OPENING"), unexpected);

        // a known kind without the path its text needs falls back to the generic text
        NotACaseException pathless = new NotACaseException("No case folders found under: somewhere");
        assertDescribed(Messages.getString("OpenCase.error.cause", generic, pathless.getMessage()), pathless);
    }

    private static void assertDescribed(String expected, Throwable error) {
        String text = CaseOpenMessages.describe(error);
        assertEquals(expected, text, "text shown for " + error);
        assertFalse(text.startsWith("!"), "raw catalog key: " + text);
        if (error instanceof CaseOpenException failure && failure.getReason() != Reason.LOAD_FAILED
                && failure.getPath() != null) {
            assertFalse(text.contains(error.getMessage()), "technical message shown instead of the text: " + text);
        }
    }
}
