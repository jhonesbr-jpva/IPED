package iped.rcp.views;

import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Event;

import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Keys shared by the results table and the gallery (task T106, inventory
 * KB-06 and GA-04): the legacy gallery handed its key presses to the
 * listeners of the results table ({@code GalleryListener.java:95-99}), so the
 * same shortcuts acted on either view's highlighted items — Space toggles the
 * checked state (first-row semantics), Ctrl/Alt+R/P/F/D check/uncheck with
 * the subitems, parent, referenced or referencing items
 * ({@link CheckActions}; see {@code keybindings-map.md}). Keys a view handles
 * on its own (Ctrl+C in the table, the arrows of the gallery) stay with it.
 */
public final class ResultKeyActions {

    /** What the keys act on: the highlighted rows of a view and how it repaints. */
    public record Target(int[] rows, ResultSet result, Runnable repaint) {
    }

    private ResultKeyActions() {
    }

    /**
     * Handles {@code event} (a {@code SWT.KeyDown}) when it is one of the
     * shared keys, cancelling it ({@code doit = false}).
     *
     * @return whether the key was one of the shared keys
     */
    public static boolean handle(Event event, Target target, BookmarkService bookmarks,
            ICaseSessionManager sessionManager, UISynchronize uiSync) {
        boolean ctrl = (event.stateMask & SWT.MOD1) != 0;
        boolean alt = (event.stateMask & SWT.ALT) != 0;
        if (event.character == ' ' && !ctrl && !alt) {
            event.doit = false;
            CheckActions.toggleChecked(target.rows(), target.result(), bookmarks, target.repaint(), uiSync);
            return true;
        }
        CheckActions.Related related = switch (event.keyCode) {
            case 'r' -> CheckActions.Related.SUBITEMS;
            case 'p' -> CheckActions.Related.PARENT;
            case 'f' -> CheckActions.Related.REFERENCING;
            case 'd' -> CheckActions.Related.REFERENCED_BY;
            default -> null;
        };
        // legacy: Ctrl+key checks, Alt+key unchecks (exactly one of them)
        if (related != null && (ctrl ^ alt)) {
            event.doit = false;
            CheckActions.checkWithRelated(target.rows(), target.result(), related, ctrl, sessionManager, bookmarks,
                    target.repaint(), uiSync);
            return true;
        }
        return false;
    }
}
