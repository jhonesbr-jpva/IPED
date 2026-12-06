package iped.rcp.core.export;

/**
 * Progress and cancellation of an export of the results context menu (tasks
 * T115 and T152). Called on the exporting thread.
 */
public interface ExportProgress {

    /** Total of an export whose size is not known in advance. */
    long UNKNOWN_TOTAL = -1;

    /** No cancellation, no progress report. */
    ExportProgress NONE = new ExportProgress() {
        @Override
        public boolean isCanceled() {
            return false;
        }

        @Override
        public void progress(long done, long total) {
            // nothing to report
        }
    };

    /** @return true to stop the export at the next point the legacy export checks */
    boolean isCanceled();

    /**
     * Items done so far, out of {@code total} ({@link #UNKNOWN_TOTAL} when not
     * known): the numbers of the note of the legacy progress window.
     */
    void progress(long done, long total);
}
