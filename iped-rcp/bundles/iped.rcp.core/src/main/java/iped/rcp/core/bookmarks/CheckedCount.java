package iped.rcp.core.bookmarks;

import iped.utils.LocalizedFormat;

/**
 * The checked items and the items of the open case, as the "check/uncheck
 * all" box at the end of the search bar counts them (task T185, inventory
 * TB-15; legacy {@code BookmarksController.updateUI},
 * {@code BookmarksController.java:97-99}): the checked items of the session
 * ({@code IMultiBookmarks.getTotalChecked}) and its items
 * ({@code IPEDMultiSource.getTotalItems}), in a multicase the totals of every
 * case. Toolkit free, so the parity harness checks the text the box shows.
 *
 * @param checked the checked items of the session
 * @param total   the items of the session
 */
public record CheckedCount(int checked, int total) {

    /**
     * The text of the box, {@code "checked / total"}, each number in the
     * localized format of the engine ({@link LocalizedFormat}), as the legacy
     * box writes it: {@code "0 / 502.283"} in Portuguese. Thread confinement
     * as {@link LocalizedFormat}: the number format of the calling thread.
     */
    public String text() {
        return LocalizedFormat.format(checked) + " / " + LocalizedFormat.format(total); //$NON-NLS-1$
    }

    /** Whether the box shows a tick: some item is checked (legacy {@code :99}). */
    public boolean anyChecked() {
        return checked > 0;
    }
}
