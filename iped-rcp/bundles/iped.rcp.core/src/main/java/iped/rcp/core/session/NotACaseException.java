package iped.rcp.core.session;

import java.nio.file.Path;

/**
 * The single path given to {@link ICaseSessionManager#open} exists but is not
 * an IPED case and holds none: a folder with no case folders under it, or a
 * case list file that lists no case. Callers can tell such a reference (for
 * example a Recent Cases entry whose folder no longer holds a case, or whose
 * drive is not mounted on an empty mount folder) apart from a real case that
 * failed to load (locked index, missing evidence...). Its reason is
 * {@link CaseOpenException.Reason#NOT_A_CASE}.
 */
public class NotACaseException extends CaseOpenException {

    private static final long serialVersionUID = 1L;

    public NotACaseException(String message) {
        this(null, message);
    }

    /**
     * @param path    the existing path that holds no case
     * @param message technical message, for the log
     */
    public NotACaseException(Path path, String message) {
        super(Reason.NOT_A_CASE, path, message);
    }
}
