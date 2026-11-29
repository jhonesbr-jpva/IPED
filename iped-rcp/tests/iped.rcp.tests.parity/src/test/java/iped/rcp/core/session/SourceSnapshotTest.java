package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import iped.engine.data.IPEDMultiSource;

/**
 * {@link SourceSnapshot}: the guard the tree parts apply before installing a
 * model built in a background Job. A model may only reach the UI while the
 * session it was built on is still the open one and still reads from the
 * same source; a close, a case switch (Open Case, Recent Cases, the near-live
 * open after New Case) and a near-live reload all invalidate it. No case on
 * disk is needed.
 */
class SourceSnapshotTest {

    private static final Path CASE_A = Path.of("case-a");
    private static final Path CASE_B = Path.of("case-b");

    @Test
    void noSnapshotWithoutAnOpenSession() {
        FakeSessionManager sessions = new FakeSessionManager();
        assertNull(SourceSnapshot.current(sessions));
        assertNull(SourceSnapshot.current(null));
    }

    @Test
    void snapshotIsCurrentUntilTheSessionCloses() {
        FakeSessionManager sessions = new FakeSessionManager();
        IPEDMultiSource source = FakeSessionManager.emptySource();
        CaseSession session = sessions.openSession(CASE_A, source);

        SourceSnapshot snapshot = SourceSnapshot.current(sessions);
        assertNotNull(snapshot);
        assertSame(session, snapshot.session());
        assertSame(source, snapshot.source());
        assertTrue(snapshot.isCurrent(sessions));

        sessions.close();
        assertFalse(snapshot.isCurrent(sessions), "a model built before the close must not be installed");
    }

    @Test
    void snapshotOfAClosedCaseIsNotCurrentInTheNextCase() {
        FakeSessionManager sessions = new FakeSessionManager();
        IPEDMultiSource source = FakeSessionManager.emptySource();
        sessions.openSession(CASE_A, source);
        SourceSnapshot snapshotA = SourceSnapshot.current(sessions);

        // runtime case switch: close A, open B (even over the same source object)
        sessions.close();
        sessions.openSession(CASE_B, source);
        assertFalse(snapshotA.isCurrent(sessions), "a model of case A must never be installed in case B");
        assertTrue(SourceSnapshot.current(sessions).isCurrent(sessions));
    }

    @Test
    void nearLiveReloadInvalidatesTheSnapshotOfTheReplacedSource() {
        FakeSessionManager sessions = new FakeSessionManager();
        IPEDMultiSource first = FakeSessionManager.emptySource();
        CaseSession session = sessions.openSession(CASE_A, first);
        SourceSnapshot beforeReload = SourceSnapshot.current(sessions);

        IPEDMultiSource reloaded = FakeSessionManager.emptySource();
        sessions.reload(reloaded);

        assertSame(session, sessions.getSession(), "a reload keeps the session");
        assertFalse(beforeReload.isCurrent(sessions),
                "a model built on the replaced source must not be installed (it is closed one reload later)");
        SourceSnapshot afterReload = SourceSnapshot.current(sessions);
        assertSame(reloaded, afterReload.source());
        assertTrue(afterReload.isCurrent(sessions));
    }
}
