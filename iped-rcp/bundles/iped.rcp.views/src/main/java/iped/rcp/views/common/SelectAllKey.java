package iped.rcp.views.common;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Table;

/**
 * Ctrl+A of the multiple-selection tables of the views: the legacy
 * {@code JTable} and {@code JList} select every row with it, but the list view
 * behind the SWT table on Windows has no such key. The results table takes it
 * since task T168; the facet values and the list of the bookmark manager since
 * the review of the wave 3 integration (their legacy counterparts are
 * {@code JList}s, {@code MetadataPanel.java:87} and
 * {@code BookmarksManager.java:116}, and the legacy manager leaves Ctrl+A to
 * its list, {@code BookmarksManager.java:622-626}). The tables take it on
 * every platform.
 */
public final class SelectAllKey {

    private SelectAllKey() {
    }

    /**
     * Whether {@code event} is the key of the legacy "select all": Ctrl+A
     * (Command+A on macOS) with no Shift nor Alt.
     */
    public static boolean matches(Event event) {
        return (event.stateMask & SWT.MOD1) != 0 && (event.stateMask & (SWT.SHIFT | SWT.ALT)) == 0
                && event.keyCode == 'a';
    }

    /**
     * Selects every row of {@code table} when {@code event} is the key of
     * "select all", taking the key; the programmatic select sends no
     * selection event, so the caller does what a selection by the user does.
     *
     * @return whether the key was "select all"
     */
    public static boolean selectAll(Event event, Table table) {
        if (!matches(event)) {
            return false;
        }
        event.doit = false;
        table.selectAll();
        return true;
    }
}
