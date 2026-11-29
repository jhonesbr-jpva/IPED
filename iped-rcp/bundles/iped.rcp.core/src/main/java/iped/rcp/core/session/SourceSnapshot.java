package iped.rcp.core.session;

import iped.engine.data.IPEDMultiSource;

/**
 * The case session and the engine source that a background load reads from.
 *
 * <p>
 * Parts build their models (evidence tree, AI filters, ...) in a Job and
 * install them later on the UI thread. In between, the session may have been
 * closed, replaced by another case (File ▸ Open Case, Recent Cases, the
 * near-live open after New Case), or, in near-live mode, may have swapped its
 * source on a new index commit; the replaced source is closed one reload
 * later. A part captures a snapshot with {@link #current} before reading and
 * installs the model only while {@link #isCurrent} holds, so a model built on
 * a closed or replaced source never reaches the UI.
 *
 * @param session the session the load started on
 * @param source  that session's source when the load started
 */
public record SourceSnapshot(CaseSession session, IPEDMultiSource source) {

    /**
     * @return the session and source of {@code manager} right now, or
     *         {@code null} when no session is READY
     */
    public static SourceSnapshot current(ICaseSessionManager manager) {
        CaseSession session = manager == null ? null : manager.getSession();
        if (session == null) {
            return null;
        }
        IPEDMultiSource source = session.getSource();
        return source == null ? null : new SourceSnapshot(session, source);
    }

    /**
     * @return true while {@code manager} still holds this session and the
     *         session still reads from this source: false once the session
     *         was closed or replaced, or once a near-live reload swapped the
     *         source
     */
    public boolean isCurrent(ICaseSessionManager manager) {
        return manager != null && manager.getSession() == session && session.getSource() == source;
    }
}
