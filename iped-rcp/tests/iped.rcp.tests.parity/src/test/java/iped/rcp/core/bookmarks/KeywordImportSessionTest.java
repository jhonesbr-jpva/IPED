package iped.rcp.core.bookmarks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.MultiReader;
import org.junit.jupiter.api.Test;

import iped.data.IIPEDSource;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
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
 * would fail the test. A near-live reload during the import (review of
 * T153) keeps the session: the import saves the bookmarks of the new source,
 * never those of the replaced one (doubles that record the saves).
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

    /**
     * Review fix (T153): a near-live reload during the import keeps the
     * session, so the import goes on, and the save at its end is the one of
     * the source of the session then. The bookmarks of the replaced source are
     * saved by the reload itself (the flush before the new source loads them);
     * a later save of them would overwrite the bookmarks changed since the
     * reload. The import is canceled at its start, so the doubles are never
     * searched: the legacy still saves the bookmarks after a cancel.
     */
    @Test
    void aNearLiveReloadDuringTheImportSavesTheBookmarksOfTheNewSource() {
        FakeSessionManager sessions = new FakeSessionManager();
        List<String> oldCalls = new ArrayList<>();
        List<String> newCalls = new ArrayList<>();
        sessions.openSession(Path.of("case"), sourceWithBookmarks(oldCalls));
        BookmarkService service = new BookmarkService(sessions);
        IPEDMultiSource reloaded = sourceWithBookmarks(newCalls);
        Steps steps = new Steps(() -> sessions.reload(reloaded), true);

        service.importKeywords(KEYWORDS, "prefix", "list.txt", true, true, steps);

        assertEquals(List.of("saveState(true)"), oldCalls, "the replaced source is only flushed by the reload");
        assertEquals(List.of("saveState()"), newCalls, "the import saves the bookmarks of the source of the session");
        assertEquals(List.of(), steps.done);
    }

    /** Imports {@link #KEYWORDS} with both bookmark options, which save the bookmarks at the end. */
    private static KeywordImport.Outcome importAll(BookmarkService service, Steps steps) {
        return service.importKeywords(KEYWORDS, "prefix", "list.txt", true, true, steps);
    }

    /**
     * A source double over an empty reader whose bookmarks record the saves
     * ({@code saveState()} and {@code saveState(true)}) in {@code calls} and
     * do nothing else.
     */
    private static IPEDMultiSource sourceWithBookmarks(List<String> calls) {
        IMultiBookmarks bookmarks = (IMultiBookmarks) Proxy.newProxyInstance(
                KeywordImportSessionTest.class.getClassLoader(), new Class<?>[] { IMultiBookmarks.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("saveState")) {
                        calls.add("saveState(" + (args == null ? "" : String.valueOf(args[0])) + ")");
                        return null;
                    }
                    switch (method.getName()) {
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        case "toString":
                            return "bookmarks double";
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
        return new IPEDMultiSource(new ArrayList<IIPEDSource>()) {
            @Override
            public void init() {
                // nothing to open: no atomic sources, no configuration loaded
            }

            @Override
            public IndexReader getReader() {
                return EMPTY_READER;
            }

            @Override
            public IMultiBookmarks getMultiBookmarks() {
                return bookmarks;
            }
        };
    }

    private static final IndexReader EMPTY_READER = emptyReader();

    private static IndexReader emptyReader() {
        try {
            return new MultiReader();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A progress that runs {@code onStart} when the import starts, and keeps the steps done. */
    private static final class Steps implements KeywordImport.Progress {

        private final Runnable onStart;
        private final boolean cancelAfterStart;
        private boolean started;
        final List<Long> done = new ArrayList<>();

        Steps(Runnable onStart) {
            this(onStart, false);
        }

        Steps(Runnable onStart, boolean cancelAfterStart) {
            this.onStart = onStart;
            this.cancelAfterStart = cancelAfterStart;
        }

        @Override
        public boolean isCanceled() {
            return cancelAfterStart && started;
        }

        @Override
        public void setMaximum(long max) {
            started = true;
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
