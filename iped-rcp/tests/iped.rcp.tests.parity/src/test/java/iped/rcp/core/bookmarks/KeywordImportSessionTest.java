package iped.rcp.core.bookmarks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.MultiReader;
import org.junit.jupiter.api.Test;

import iped.data.IIPEDSource;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.ItemId;
import iped.engine.search.MultiSearchResult;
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

    /**
     * Review of the wave 3 integration: a reload between the search of a
     * keyword and the add of its hits. The hits reach the replaced source after
     * the reload saved it for the new one, so the new source never had them;
     * the import adds everything it added again to the source of the session
     * before the save (adding is idempotent), with the comments.
     */
    @Test
    void aReloadBetweenTheSearchOfAKeywordAndItsAddKeepsItsHits() {
        FakeSessionManager sessions = new FakeSessionManager();
        List<String> oldCalls = new ArrayList<>();
        List<String> newCalls = new ArrayList<>();
        sessions.openSession(Path.of("case"), sourceWithBookmarks(oldCalls));
        BookmarkService service = new BookmarkService(sessions);
        IPEDMultiSource reloaded = sourceWithBookmarks(newCalls);
        KeywordImport.Searcher searcher = (source, keyword) -> {
            if (keyword.equals("alpha")) {
                // the reload runs while "alpha" is searched in the source it replaces
                sessions.reload(reloaded);
                return hits(1, 2);
            }
            return hits(3);
        };

        KeywordImport.Outcome outcome = service.importKeywords(KEYWORDS, "prefix", "list.txt", true, true,
                new Steps(null), searcher);

        assertEquals(KEYWORDS, outcome.withHits());
        assertEquals(List.of("saveState(true)", "addBookmark(prefix list.txt [1, 2])",
                "addBookmark(prefix alpha [1, 2])", "setBookmarkComment(prefix alpha, prefix alpha)"), oldCalls,
                "the hits of alpha reached the replaced source after its flush, and nothing saves it again");
        assertEquals(List.of(
                // beta, searched in the new source
                "addBookmark(prefix list.txt [3])", "addBookmark(prefix beta [3])",
                "setBookmarkComment(prefix beta, prefix beta)",
                "setBookmarkComment(prefix list.txt, prefix [alpha, beta])",
                // everything the import added, again, before the save
                "addBookmark(prefix list.txt [1, 2, 3])", "addBookmark(prefix alpha [1, 2])",
                "addBookmark(prefix beta [3])", "setBookmarkComment(prefix alpha, prefix alpha)",
                "setBookmarkComment(prefix beta, prefix beta)",
                "setBookmarkComment(prefix list.txt, prefix [alpha, beta])", "saveState()"), newCalls,
                "the new source gets the hits of alpha before the save");
    }

    /** A result of the search with the items {@code ids} of source 0. */
    private static MultiSearchResult hits(int... ids) {
        IItemId[] items = new IItemId[ids.length];
        for (int i = 0; i < ids.length; i++) {
            items[i] = new ItemId(0, ids[i]);
        }
        return new MultiSearchResult(items, new float[ids.length]);
    }

    /** Imports {@link #KEYWORDS} with both bookmark options, which save the bookmarks at the end. */
    private static KeywordImport.Outcome importAll(BookmarkService service, Steps steps) {
        return service.importKeywords(KEYWORDS, "prefix", "list.txt", true, true, steps);
    }

    /**
     * A source double over an empty reader whose bookmarks record the saves
     * ({@code saveState()} and {@code saveState(true)}), the adds (bookmark and
     * sorted item ids) and the comments in {@code calls}, and do nothing else.
     */
    private static IPEDMultiSource sourceWithBookmarks(List<String> calls) {
        IMultiBookmarks bookmarks = (IMultiBookmarks) Proxy.newProxyInstance(
                KeywordImportSessionTest.class.getClassLoader(), new Class<?>[] { IMultiBookmarks.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("saveState")) {
                        calls.add("saveState(" + (args == null ? "" : String.valueOf(args[0])) + ")");
                        return null;
                    }
                    if (method.getName().equals("addBookmark") && args[0] instanceof Set<?> ids) {
                        Set<Integer> sorted = new TreeSet<>();
                        for (Object id : ids) {
                            sorted.add(((IItemId) id).getId());
                        }
                        calls.add("addBookmark(" + args[1] + " " + sorted + ")");
                        return null;
                    }
                    if (method.getName().equals("setBookmarkComment")) {
                        calls.add("setBookmarkComment(" + args[0] + ", " + args[1] + ")");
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
