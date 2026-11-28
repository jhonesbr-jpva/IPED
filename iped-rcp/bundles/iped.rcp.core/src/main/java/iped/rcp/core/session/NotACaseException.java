package iped.rcp.core.session;

/**
 * The single path given to {@link ICaseSessionManager#open} exists but is not
 * an IPED case and holds none: a folder with no case folders under it, or a
 * case list file that lists no case. Callers can tell such a stale reference
 * (for example a Recent Cases entry whose folder no longer holds a case) apart
 * from a real case that failed to load (locked index, missing evidence...),
 * which must be kept. The message is the same one the base exception carried
 * before this subtype existed, so error dialogs read the same.
 */
public class NotACaseException extends CaseOpenException {

    private static final long serialVersionUID = 1L;

    public NotACaseException(String message) {
        super(message);
    }
}
