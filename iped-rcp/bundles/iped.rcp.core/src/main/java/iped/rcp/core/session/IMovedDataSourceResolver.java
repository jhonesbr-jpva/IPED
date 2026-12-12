package iped.rcp.core.session;

import java.nio.file.Path;

/**
 * Asks the user where a data source container of a case went (task T125,
 * inventory CI-01, decision DS-11 (b) of the user, 2026-12-08): the UFDR, AD1,
 * folder... a case refers to and that is not at its recorded path anymore.
 * The case session asks it while it opens a case, before the session is
 * READY, and records the answer in the case as the legacy UI does
 * ({@link MovedDataSources}), so the engine reads the new location and never
 * reaches its Swing dialog ({@code SelectImagePathWithDialog}).
 *
 * <p>
 * The SWT implementation is an OSGi service of the application bundle
 * ({@code iped.rcp.app.MovedDataSourceDialog}): the warning and then the
 * native file or folder chooser (divergence DV-110, approved by the user on
 * 2026-12-08). The session service calls it from the thread that opens the
 * case, without holding its lock: the implementation runs its dialogs on the
 * UI thread and blocks the caller until the user answers. Without a resolver
 * (the headless parity harness) a moved container refuses the case, as a
 * cancelled question does (divergence DV-109). The moved image of a Sleuthkit
 * data source (task T209) asks through the same service, for a file only.
 *
 * <p>
 * Toolkit free, as the whole core bundle (FR-031).
 */
public interface IMovedDataSourceResolver {

    /** What the new location may be. */
    enum Selection {
        /**
         * A file or a folder: the container of a data source that is not a
         * Sleuthkit image, as the legacy {@code SelectImagePathWithDialog}
         * built with {@code selectFolder = true} by {@code IndexItem}.
         */
        FILE_OR_FOLDER,
        /**
         * A file only: the image of a Sleuthkit data source (task T209), as
         * the legacy {@code SelectImagePathWithDialog} built without a folder
         * selection by {@code IPEDSource}.
         */
        FILE
    }

    /**
     * Asks the user for the new location of {@code missing}. Blocks until the
     * user answers; never called on the UI thread after the workbench window
     * exists (the case open runs in a worker thread then), but called on it
     * when a case given at startup opens, before the workbench exists.
     *
     * @param missing   the location the case recorded, absolute and normalized,
     *                  which does not exist
     * @param selection what the new location may be
     * @return the location the user chose, or {@code null} when the user
     *         cancelled (or when the question could not be shown)
     */
    Path askNewLocation(Path missing, Selection selection);
}
