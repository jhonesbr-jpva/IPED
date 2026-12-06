package iped.rcp.core.items;

import java.io.File;
import java.io.IOException;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;

/**
 * Status-line text of a selected item (task T127, inventory VW-22): its path,
 * cut to the last {@value #MAX_PATH_LENGTH} characters, and in a multicase
 * prefixed with the folder of the case it comes from, as the legacy
 * {@code FileProcessor} wrote it into the status bar
 * ({@code FileProcessor.java:78-93}). Toolkit-free; the canonical path of the
 * case folder touches the file system, so callers run off the UI thread.
 */
public final class ItemStatusText {

    /** Longest path tail shown (legacy {@code FileProcessor.STATUS_LENGTH}). */
    public static final int MAX_PATH_LENGTH = 200;

    private ItemStatusText() {
    }

    /**
     * Status text of {@code item}, whose id is {@code itemId}, read from
     * {@code source}; an empty text when the item has no path.
     */
    public static String of(IItem item, IItemId itemId, IPEDMultiSource source) {
        String casePath = null;
        if (source != null && source.getAtomicSources().size() > 1) {
            File caseDir = source.getAtomicSourceBySourceId(itemId.getSourceId()).getCaseDir();
            try {
                casePath = caseDir.getCanonicalPath();
            } catch (IOException e) {
                casePath = caseDir.getAbsolutePath();
            }
        }
        return format(item.getPath(), casePath);
    }

    /**
     * The legacy formatting: the path tail, then, for a multicase
     * ({@code casePath} not {@code null}), the case folder, a slash when the
     * path does not start with one, and every backslash turned into a slash.
     */
    public static String format(String path, String casePath) {
        String status = path == null ? "" : path; //$NON-NLS-1$
        if (status.length() > MAX_PATH_LENGTH) {
            status = "..." + status.substring(status.length() - MAX_PATH_LENGTH); //$NON-NLS-1$
        }
        if (casePath != null) {
            String separator = !status.startsWith("/") && !status.startsWith("\\") ? "/" : ""; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            status = (casePath + separator + status).replace("\\", "/"); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return status;
    }
}
