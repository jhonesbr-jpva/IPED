package iped.rcp.core.session;

import java.nio.file.Path;
import java.util.List;

import iped.rcp.api.ICaseSessionService;

/**
 * Internal management surface of the case session, used by the application
 * lifecycle (case opening on startup) and by other core services. NOT part
 * of the provisional extension API: third-party bundles only see the
 * read-oriented {@link ICaseSessionService}.
 */
public interface ICaseSessionManager extends ICaseSessionService {

    /**
     * Opens a session synchronously. Long-running (index loading on large
     * cases) — never call on the UI thread; run it from a job and report
     * progress around it.
     *
     * <p>
     * Accepted inputs (FR-001/FR-002, mirroring the current UI launch modes):
     * <ul>
     * <li>one path to a case folder — single case;</li>
     * <li>one path to a folder that is not a case — recursively scanned for
     * case folders (multicase, parity with {@code -multicases <dir>});</li>
     * <li>one path to a UTF-8 text file — one case folder per line, {@code #}
     * comments allowed (multicase, parity with {@code -multicases <txt>});</li>
     * <li>several paths — each must be a case folder (multicase).</li>
     * </ul>
     * A path that does not exist, alone, among several or listed in a case
     * list, fails as {@link CaseOpenException.Reason#PATH_NOT_FOUND}, naming
     * it, and so does a case list line that is not even a valid path here,
     * named as written; an existing folder among several or listed that is
     * not a case folder, as {@link CaseOpenException.Reason#INVALID_CASE_FOLDER}
     * (task T197), and an existing file there, as
     * {@link CaseOpenException.Reason#INVALID_CASE_FILE} (task T230). The
     * container of a data source that is not a Sleuthkit image and is not at
     * its recorded location is asked for before the session is READY, and a
     * container without a new location fails as
     * {@link CaseOpenException.Reason#EVIDENCE_NOT_FOUND}, naming it (task
     * T125, {@link MovedDataSources}). So does a Sleuthkit image the engine
     * can neither find nor relocate, which is asked for first, a file only,
     * and whose new paths are written to the {@code sleuth.db} of its case
     * before the cases open again (task T209).
     *
     * @return the session, already in {@link SessionState#READY}
     * @throws CaseOpenException if validation or loading fails; the service
     *             is back to {@link SessionState#CLOSED} when it is thrown. It
     *             is a {@link NotACaseException} when a single existing path
     *             neither is a case folder nor holds one (empty case list
     *             included); {@link CaseOpenException#getReason()} tells the
     *             other failures apart
     * @throws IllegalStateException if a session is already open or opening
     */
    CaseSession open(List<Path> casePaths) throws CaseOpenException;

    /**
     * Resolves {@code casePaths} into the case folders {@link #open} would
     * load, with the same rules and the same validation failures, without
     * opening anything: the current session, if any, is left as it is. The UI
     * calls it before closing the open case for another one, so a path that is
     * missing or holds no case never costs the user the case they had open
     * (feature 005, US2). Blocking file system access (a folder that is not a
     * case is scanned for cases): never call on the UI thread.
     *
     * @return the case folders, in open order
     * @throws CaseOpenException as {@link #open} throws it while validating
     *             these paths: {@link CaseOpenException.Reason#PATH_NOT_FOUND}
     *             (also for one of several paths or a case list line), a
     *             {@link NotACaseException}, an invalid case folder or a file
     *             among several paths or named in a case list, or an
     *             unreadable case list
     */
    List<Path> resolveCaseFolders(List<Path> casePaths) throws CaseOpenException;

    /**
     * Closes the current session and disposes the engine source. No-op when
     * already closed. Never call on the UI thread (storage/index disposal
     * may block on I/O).
     */
    void close();

    /** @return the current session, or null unless {@link SessionState#READY} */
    CaseSession getSession();

    /** @return the current lifecycle state */
    SessionState getState();

    /**
     * Registers a near-live reload callback (task T063, FR-029). No-op for
     * sessions that are not interactive — the listener simply never fires.
     *
     * @return an unsubscriber
     */
    Runnable addReloadListener(SessionReloadListener listener);

    /**
     * Runs {@code action} while no near-live reload of the session source
     * runs (review of the wave 3 integration), waiting for a reload that is
     * running. A reload saves the bookmarks of the source it replaces before
     * it opens the new one from disk ({@link SessionReloadListener#beforeReload}),
     * so a change made to the replaced source between that save and the swap
     * never reaches the new source; a change made by {@code action} to the
     * source of the session reaches it. Never call it on the UI thread nor
     * from a reload listener. The default runs {@code action} at once, for
     * sessions that are never reloaded.
     */
    default void runBetweenReloads(Runnable action) {
        action.run();
    }

    /**
     * Lends the source {@code session} reads now to a long read, as an export
     * of the context menus (task T196, inventory EX-11): the near-live reloads
     * go on, and a source they replace closes only once its loans are
     * returned ({@link SourceLoan#close}). Closing the session closes its
     * sources, also the ones on loan. The default lends the source without
     * holding anything back, for sessions whose source is never replaced.
     *
     * @return the loan, or {@code null} when {@code session} is no longer the
     *         open session (closed or replaced by another case)
     */
    default SourceLoan borrowSource(CaseSession session) {
        if (session == null || getSession() != session) {
            return null;
        }
        return SourceLoan.unmanaged(session.getSource());
    }
}
