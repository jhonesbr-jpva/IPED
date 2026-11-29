package iped.rcp.core.session;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.MultiReader;

import iped.data.IIPEDSource;
import iped.engine.data.IPEDMultiSource;

/**
 * In-memory {@link ICaseSessionManager} for headless tests that need no case
 * on disk: sessions are opened, reloaded and closed by the test, and the
 * session listeners are notified like {@link CaseSessionService} does.
 */
public final class FakeSessionManager implements ICaseSessionManager {

    private final List<Consumer<Boolean>> listeners = new CopyOnWriteArrayList<>();
    private final List<SessionReloadListener> reloadListeners = new CopyOnWriteArrayList<>();
    private volatile CaseSession session;

    /**
     * Opens a READY session over {@code source} and notifies the session
     * listeners, like a successful {@link CaseSessionService#open}.
     */
    public CaseSession openSession(Path casePath, IPEDMultiSource source) {
        if (session != null) {
            throw new IllegalStateException("A case session is already open");
        }
        CaseSession opened = new CaseSession(List.of(casePath), List.of(), source, false);
        session = opened;
        listeners.forEach(listener -> listener.accept(true));
        return opened;
    }

    /** Near-live reload: swaps the source of the open session, like {@link CaseSessionService#reloadSources}. */
    public void reload(IPEDMultiSource newSource) {
        CaseSession current = session;
        reloadListeners.forEach(SessionReloadListener::beforeReload);
        current.swapSource(newSource);
        reloadListeners.forEach(SessionReloadListener::afterReload);
    }

    /** Replaces the open session WITHOUT notifying the listeners (a listener that missed the close). */
    public CaseSession replaceSilently(Path casePath, IPEDMultiSource source) {
        CaseSession replacement = new CaseSession(List.of(casePath), List.of(), source, false);
        session = replacement;
        return replacement;
    }

    /**
     * A source double that reads through {@code reader} and has no index,
     * categories nor configuration behind it.
     */
    public static IPEDMultiSource source(IndexReader reader) {
        return new IPEDMultiSource(new ArrayList<IIPEDSource>()) {
            @Override
            public void init() {
                // nothing to open: no atomic sources, no configuration loaded
            }

            @Override
            public IndexReader getReader() {
                return reader;
            }
        };
    }

    /** A source double over an empty, open reader. */
    public static IPEDMultiSource emptySource() {
        try {
            return source(new MultiReader());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public CaseSession open(List<Path> casePaths) {
        throw new UnsupportedOperationException("use openSession(Path, IPEDMultiSource)");
    }

    @Override
    public List<Path> resolveCaseFolders(List<Path> casePaths) {
        throw new UnsupportedOperationException("no case on disk to resolve: use openSession(Path, IPEDMultiSource)");
    }

    @Override
    public void close() {
        if (session == null) {
            return;
        }
        session = null;
        listeners.forEach(listener -> listener.accept(false));
    }

    @Override
    public CaseSession getSession() {
        return session;
    }

    @Override
    public SessionState getState() {
        return session != null ? SessionState.READY : SessionState.CLOSED;
    }

    @Override
    public boolean isOpen() {
        return session != null;
    }

    @Override
    public List<Path> getCasePaths() {
        CaseSession current = session;
        return current != null ? current.getCasePaths() : List.of();
    }

    @Override
    public boolean isInteractive() {
        return false;
    }

    @Override
    public Runnable addSessionListener(Consumer<Boolean> openStateListener) {
        listeners.add(openStateListener);
        return () -> listeners.remove(openStateListener);
    }

    @Override
    public Runnable addReloadListener(SessionReloadListener listener) {
        reloadListeners.add(listener);
        return () -> reloadListeners.remove(listener);
    }
}
