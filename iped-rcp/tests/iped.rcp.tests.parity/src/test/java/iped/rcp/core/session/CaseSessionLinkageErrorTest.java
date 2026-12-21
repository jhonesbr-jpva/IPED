package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.IPEDSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.session.CaseOpenException.Reason;

/**
 * Task T239 (inventory CI-13): a {@link LinkageError} the engine throws while
 * a single case opens, as the {@link UnsatisfiedLinkError} of the Sleuthkit
 * when the jar of {@code tskJarPath} has no native library of this system, is
 * a failed open ({@link Reason#LOAD_FAILED}), as a multicase already reported
 * it: the session rolls back to {@link SessionState#CLOSED}, and the UI shows
 * the localized open-failure text of task T147 (the boot dialog of
 * {@code LifeCycle}, the Open Case and Recent Cases dialogs). Before, the
 * error escaped the session, and a case given at startup ended the launcher
 * with its own "An error has occurred" dialog and the exit code 13. Other
 * errors still escape (an {@link OutOfMemoryError} is no failure to open),
 * and the session still rolls back.
 *
 * <p>
 * The engine is replaced by the test seam of the service
 * ({@link CaseSessionService.SourcesOpener}) over a folder with the layout of
 * a case, so no engine configuration is loaded and the test runs on any
 * system, before or after the cases of other tests.
 */
class CaseSessionLinkageErrorTest {

    /** The message of the error of the official Sleuthkit jar on Linux (T154 L1, build step). */
    static final String SLEUTHKIT_ERROR = "'java.lang.String org.sleuthkit.datamodel.SleuthkitJNI.getVersionNat()'";

    @TempDir
    Path tmp;

    @BeforeAll
    static void catalogsAvailable() {
        assumeTrue(!Messages.getString("OpenCase.error.failed").startsWith("!"),
                "localization folder not found from " + System.getProperty("user.dir"));
    }

    @Test
    void aLinkageErrorOfASingleCaseIsAFailedOpen() throws IOException {
        Path caseDir = caseLayout(tmp.resolve("case"));
        for (LinkageError error : List.of(new UnsatisfiedLinkError(SLEUTHKIT_ERROR),
                new NoClassDefFoundError("org/sleuthkit/datamodel/SleuthkitJNI"))) {
            AtomicInteger calls = new AtomicInteger();
            CaseSessionService sessions = new CaseSessionService(caseDirs -> {
                calls.incrementAndGet();
                assertEquals(List.of(caseDir.toFile()), caseDirs);
                throw error;
            });

            CaseOpenException failure = assertThrows(CaseOpenException.class, () -> sessions.open(List.of(caseDir)),
                    error.toString());
            assertEquals(1, calls.get());
            assertEquals(Reason.LOAD_FAILED, failure.getReason(), error.toString());
            assertNull(failure.getPath());
            assertSame(error, failure.getCause());
            assertEquals(SessionState.CLOSED, sessions.getState(), "the session rolled back");
            assertNull(sessions.getSession());

            // the localized text of T147: the generic failure and the summary of the error, no class name
            String text = CaseOpenMessages.describe(failure);
            assertEquals(Messages.getString("OpenCase.error.cause", Messages.getString("OpenCase.error.failed"),
                    error.getMessage()), text);
            assertFalse(text.contains(error.getClass().getSimpleName()), text);
            assertFalse(text.contains(failure.getMessage()), "technical message shown: " + text);
        }
    }

    @Test
    void theSessionOpensAfterAFailedOpen() throws IOException {
        Path caseDir = caseLayout(tmp.resolve("case"));
        AtomicInteger calls = new AtomicInteger();
        CaseSessionService sessions = new CaseSessionService(caseDirs -> {
            calls.incrementAndGet();
            throw new UnsatisfiedLinkError(SLEUTHKIT_ERROR);
        });
        assertThrows(CaseOpenException.class, () -> sessions.open(List.of(caseDir)));
        // no session left half open: the next open runs (and fails the same way)
        CaseOpenException again = assertThrows(CaseOpenException.class, () -> sessions.open(List.of(caseDir)));
        assertEquals(Reason.LOAD_FAILED, again.getReason());
        assertEquals(2, calls.get());
    }

    @Test
    void otherErrorsAreNoFailedOpenButTheSessionRollsBack() throws IOException {
        Path caseDir = caseLayout(tmp.resolve("case"));
        OutOfMemoryError error = new OutOfMemoryError("Java heap space");
        CaseSessionService sessions = new CaseSessionService(caseDirs -> {
            throw error;
        });
        assertSame(error, assertThrows(OutOfMemoryError.class, () -> sessions.open(List.of(caseDir))));
        assertEquals(SessionState.CLOSED, sessions.getState());
    }

    @Test
    void aLinkageErrorIsWrappedAsAMulticaseCaseFailureIs() {
        UnsatisfiedLinkError error = new UnsatisfiedLinkError(SLEUTHKIT_ERROR);
        CaseOpenException failure = CaseSessionService.openFailure(error);
        assertEquals(Reason.LOAD_FAILED, failure.getReason());
        assertSame(error, failure.getCause());
        assertNull(CaseSessionService.missingImage(error));
    }

    /**
     * A folder with the layout the engine checks for a case folder
     * ({@link IPEDSource#checkIfIsCaseFolder}); also for
     * {@code CaseSessionReloadErrorTest} (task T254).
     */
    static Path caseLayout(Path folder) throws IOException {
        Path module = folder.resolve(IPEDSource.MODULE_DIR);
        for (String dir : List.of(IPEDSource.INDEX_DIR, IPEDSource.LIB_DIR, IPEDSource.DATA_DIR)) {
            Files.createDirectories(module.resolve(dir));
        }
        return folder;
    }
}
