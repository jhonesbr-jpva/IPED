package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.content.TikaManager;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.HashTaskConfig;
import iped.parsers.standard.StandardParser;
import iped.parsers.whatsapp.WhatsAppParser;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseOpenException.Reason;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.NotACaseException;
import iped.rcp.core.session.SessionState;

/**
 * Headless smoke of the case session service (T013 harness infrastructure):
 * proves the RCP core services run on a plain JVM over the engine API, which
 * is the foundation every parity test (T015, T025, T064...) builds on.
 *
 * <p>
 * The real-case test requires {@code -Dcase.dir=<reference-case>} and is
 * skipped otherwise (keeps CI green without case data).
 */
class CaseSessionHeadlessTest {

    @Test
    void openInvalidPathFailsCleanly() {
        ICaseSessionManager manager = new CaseSessionService();
        CaseOpenException error = assertThrows(CaseOpenException.class,
                () -> manager.open(List.of(Path.of("definitely-missing-case-dir"))));
        assertNotNull(error.getMessage());
        assertEquals(SessionState.CLOSED, manager.getState(), "failed open must roll back to CLOSED");
        assertFalse(manager.isOpen());
        assertTrue(manager.getCasePaths().isEmpty());
        assertFalse(error instanceof NotACaseException, "a missing path is not a stale reference");
    }

    /**
     * Feature 005 (US2, T023): an existing folder or case list that holds no
     * case is reported as {@link NotACaseException}, which is how a stale
     * Recent Cases entry is told apart from a real case that failed to load.
     */
    @Test
    void existingPathWithoutCasesIsNotACase(@TempDir Path tmp) throws Exception {
        Path emptyFolder = Files.createDirectories(tmp.resolve("no-case-here").resolve("nested"));
        Path emptyList = Files.writeString(tmp.resolve("cases.txt"), "# no cases listed\n\n",
                StandardCharsets.UTF_8);

        for (Path path : List.of(emptyFolder.getParent(), emptyList)) {
            ICaseSessionManager manager = new CaseSessionService();
            CaseOpenException error = assertThrows(CaseOpenException.class, () -> manager.open(List.of(path)));
            assertTrue(error instanceof NotACaseException, path + " -> " + error);
            assertEquals(Reason.NOT_A_CASE, error.getReason());
            assertEquals(path, error.getPath());
            assertEquals(SessionState.CLOSED, manager.getState());
        }
    }

    /**
     * Feature 005 (US2): the probe the UI runs before closing the open case
     * ({@link ICaseSessionManager#resolveCaseFolders}) resolves paths as
     * {@code open()} does and fails the same way, without opening or closing
     * anything.
     */
    @Test
    void resolveCaseFoldersFailsLikeOpenWithoutTouchingTheSession(@TempDir Path tmp) throws Exception {
        Path missing = tmp.resolve("unplugged-drive").resolve("case");
        Path emptyFolder = Files.createDirectories(tmp.resolve("empty-mount-point"));
        Path emptyList = Files.writeString(tmp.resolve("none.txt"), "# no cases listed\n", StandardCharsets.UTF_8);
        Path badList = Files.writeString(tmp.resolve("bad.txt"), emptyFolder + "\n", StandardCharsets.UTF_8);
        // T197: a listed case that does not exist is not available, not an invalid case folder
        Path missingList = Files.writeString(tmp.resolve("gone.txt"), missing + "\n", StandardCharsets.UTF_8);
        Map<Path, Reason> expected = new LinkedHashMap<>();
        expected.put(missing, Reason.PATH_NOT_FOUND);
        expected.put(emptyFolder, Reason.NOT_A_CASE);
        expected.put(emptyList, Reason.NOT_A_CASE);
        expected.put(badList, Reason.INVALID_CASE_FOLDER);
        expected.put(missingList, Reason.PATH_NOT_FOUND);

        ICaseSessionManager manager = new CaseSessionService();
        List<Boolean> events = new CopyOnWriteArrayList<>();
        manager.addSessionListener(events::add);
        for (Map.Entry<Path, Reason> entry : expected.entrySet()) {
            List<Path> paths = List.of(entry.getKey());
            CaseOpenException probed = assertThrows(CaseOpenException.class, () -> manager.resolveCaseFolders(paths));
            CaseOpenException opened = assertThrows(CaseOpenException.class, () -> manager.open(paths));
            assertEquals(entry.getValue(), probed.getReason(), entry.getKey() + " -> " + probed);
            assertEquals(opened.getReason(), probed.getReason(), "open() must fail like the probe: " + opened);
            assertEquals(opened.getClass(), probed.getClass());
            assertEquals(opened.getPath(), probed.getPath());
            assertEquals(entry.getValue() == Reason.NOT_A_CASE, probed instanceof NotACaseException);
        }
        assertEquals(emptyFolder, assertThrows(CaseOpenException.class,
                () -> manager.resolveCaseFolders(List.of(badList))).getPath(), "names the listed folder");
        assertEquals(missing, assertThrows(CaseOpenException.class,
                () -> manager.resolveCaseFolders(List.of(missingList))).getPath(), "names the listed path");
        assertEquals(SessionState.CLOSED, manager.getState());
        assertTrue(events.isEmpty(), "probing must never open nor close a session: " + events);
    }

    /**
     * Feature 005 (US2): with a case open, probing another path, valid or not,
     * leaves the session READY on the same case; the reference case resolves to
     * itself. Requires {@code -Dcase.dir}.
     */
    @Test
    void probingOtherPathsLeavesTheOpenSessionAlone(@TempDir Path tmp) throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping reference case test");

        ICaseSessionManager manager = new CaseSessionService();
        CaseSession session = manager.open(List.of(Path.of(caseDir)));
        try {
            List<Boolean> events = new CopyOnWriteArrayList<>();
            manager.addSessionListener(events::add);
            Path stale = Files.createDirectories(tmp.resolve("stale-entry"));

            assertThrows(NotACaseException.class, () -> manager.resolveCaseFolders(List.of(stale)));
            assertThrows(CaseOpenException.class, () -> manager.resolveCaseFolders(List.of(tmp.resolve("gone"))));
            assertEquals(session.getCasePaths(), manager.resolveCaseFolders(List.of(Path.of(caseDir))));

            assertEquals(SessionState.READY, manager.getState());
            assertTrue(manager.getSession() == session, "the open session must be the same object");
            assertEquals(session.getCasePaths(), manager.getCasePaths());
            assertTrue(events.isEmpty(), "probing must never close the open session: " + events);
        } finally {
            manager.close();
        }
    }

    @Test
    void openReferenceCaseHeadless() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping reference case test");

        ICaseSessionManager manager = new CaseSessionService();
        List<Boolean> listenerEvents = new CopyOnWriteArrayList<>();
        manager.addSessionListener(listenerEvents::add);

        CaseSession session = manager.open(List.of(Path.of(caseDir)));
        try {
            assertEquals(SessionState.READY, manager.getState());
            assertTrue(manager.isOpen());
            assertEquals(List.of(Boolean.TRUE), listenerEvents, "open must notify listeners once");
            assertFalse(session.getCasePaths().isEmpty());
            assertEquals(manager.getCasePaths(), session.getCasePaths());
            assertTrue(session.getSource().getTotalItems() > 0, "reference case must have items");
            assertFalse(session.isReadOnlyMedia(), "reference case on writable media");
        } finally {
            manager.close();
        }
        assertEquals(SessionState.CLOSED, manager.getState());
        assertEquals(List.of(Boolean.TRUE, Boolean.FALSE), listenerEvents, "close must notify listeners");
        assertTrue(manager.getCasePaths().isEmpty());
    }

    /**
     * Since the upstream merge (sepinf-inc/IPED#2550) the parsers, the viewers
     * and the media type lookups need the process-global Tika configuration,
     * which the session creates once the case configurables are loaded; before
     * it, the session records the hash flags that the WhatsApp parser checks
     * when Tika creates it (#2941). A reference case processed before #3002 has
     * a {@code scripts/parsers/PythonParserJabber.py} importing a Java class
     * this engine no longer has: that script must be disabled, not the whole
     * configuration (the parser side is covered by {@code PythonParserTest}).
     * The Tika state is per process, so this checks the invariant after an
     * open, whichever test opened a case first. Requires {@code -Dcase.dir}.
     */
    @Test
    void openingACaseInitializesTikaAndTheHashFlags() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping reference case test");

        ICaseSessionManager manager = new CaseSessionService();
        manager.open(List.of(Path.of(caseDir)));
        try {
            assertNotNull(TikaManager.getTikaConfig(), "Tika must be initialized after a case open");
            assertNotNull(new StandardParser(), "the parser used by text extraction must be creatable");
            HashTaskConfig hashConfig = ConfigurationManager.get().findObject(HashTaskConfig.class);
            if (hashConfig.isEnabled()) {
                assertEquals(Boolean.TRUE.toString(), System.getProperty(WhatsAppParser.HASH_TASK_ENABLED_SYSPROP));
            }
        } finally {
            manager.close();
        }
    }
}
