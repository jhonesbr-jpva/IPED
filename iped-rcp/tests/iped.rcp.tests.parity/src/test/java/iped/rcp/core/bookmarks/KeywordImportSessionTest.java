package iped.rcp.core.bookmarks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import iped.rcp.core.search.KeywordImport;
import iped.rcp.core.session.FakeSessionManager;
import iped.rcp.core.session.SessionClosedException;

/**
 * "Import keywords" of the results context menu when the case goes away
 * (task T153, inventory BU-06): {@link BookmarkService#importKeywords} ends as
 * a cancellation ({@link SessionClosedException}) without a case, and a case
 * closed or replaced by another one during the import stops it before the
 * next keyword and saves the bookmarks of no case. Headless: the sessions are
 * doubles over an empty source, which has no bookmarks to save, so a save
 * would fail the test.
 */
class KeywordImportSessionTest {

    private static final List<String> KEYWORDS = List.of("alpha", "beta");

    @Test
    void withoutACaseTheImportIsACancellation() {
        BookmarkService service = new BookmarkService(new FakeSessionManager());
        Steps steps = new Steps(null);
        assertThrows(SessionClosedException.class, () -> importAll(service, steps));
        assertEquals(List.of(), steps.done);
    }

    @Test
    void aCaseClosedDuringTheImportStopsIt() {
        FakeSessionManager sessions = new FakeSessionManager();
        sessions.openSession(Path.of("case"), FakeSessionManager.emptySource());
        BookmarkService service = new BookmarkService(sessions);
        Steps steps = new Steps(sessions::close);
        assertThrows(SessionClosedException.class, () -> importAll(service, steps));
        assertEquals(List.of(), steps.done, "no keyword is searched once the case is closed");
    }

    @Test
    void aCaseReplacedDuringTheImportStopsIt() {
        FakeSessionManager sessions = new FakeSessionManager();
        sessions.openSession(Path.of("case"), FakeSessionManager.emptySource());
        BookmarkService service = new BookmarkService(sessions);
        Steps steps = new Steps(() -> sessions.replaceSilently(Path.of("other"), FakeSessionManager.emptySource()));
        assertThrows(SessionClosedException.class, () -> importAll(service, steps));
        assertEquals(List.of(), steps.done, "no keyword is searched in a case that replaced the one of the import");
    }

    /** Imports {@link #KEYWORDS} with both bookmark options, which save the bookmarks at the end. */
    private static KeywordImport.Outcome importAll(BookmarkService service, Steps steps) {
        return service.importKeywords(KEYWORDS, "prefix", "list.txt", true, true, steps);
    }

    /** A progress that runs {@code onStart} when the import starts, and keeps the steps done. */
    private static final class Steps implements KeywordImport.Progress {

        private final Runnable onStart;
        final List<Long> done = new ArrayList<>();

        Steps(Runnable onStart) {
            this.onStart = onStart;
        }

        @Override
        public boolean isCanceled() {
            return false;
        }

        @Override
        public void setMaximum(long max) {
            if (onStart != null) {
                onStart.run();
            }
        }

        @Override
        public void setProgress(long step) {
            done.add(step);
        }
    }
}
