package iped.rcp.views;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;

import iped.data.IItemId;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.bookmarks.BookmarkDataset;
import iped.rcp.views.bookmarks.BookmarkKeys;

/**
 * Keys shared by the results table and the gallery (task T106, inventory
 * KB-06 and GA-04): the legacy gallery handed its key presses to the
 * listeners of the results table ({@code GalleryListener.java:95-99}), so the
 * same shortcuts acted on either view's highlighted items — Space toggles the
 * checked state (first-row semantics), Ctrl/Alt+R/P/F/D check/uncheck with
 * the subitems, parent, referenced or referencing items
 * ({@link CheckActions}; see {@code keybindings-map.md}), and the quick
 * bookmark keys (task T108, inventory KB-04): the key of a bookmark adds the
 * highlighted items to it, Alt+key removes them
 * ({@code BookmarksManager.java:679-686}) — since task T153, the items of the
 * dataset of the bookmark manager, the highlighted or the checked ones, with
 * their duplicates when it asks for them ({@link BookmarkDataset}). Keys a
 * view handles on its own (Ctrl+C in the table, the arrows of the gallery)
 * stay with it: none of them can be a bookmark key ({@link BookmarkKeys}).
 */
public final class ResultKeyActions {

    /**
     * What the keys act on: the highlighted rows of a view, positions in
     * {@code result}, the result set the view lists (task T168: never the
     * active result set of the service, which may be a newer one the view has
     * not listed yet), and how the view repaints.
     */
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
            // the progress opens over the window of the view that took the key
            Shell shell = event.widget instanceof Control control && !control.isDisposed() ? control.getShell()
                    : null;
            CheckActions.checkWithRelated(target.rows(), target.result(), related, ctrl, sessionManager, bookmarks,
                    target.repaint(), uiSync, shell == null ? null : () -> shell);
            return true;
        }
        return handleBookmarkKey(event, target, bookmarks, sessionManager);
    }

    /**
     * The quick bookmark keys: when the key, with or without Alt, is the key of
     * a bookmark, adds the items of the dataset of the bookmark manager to it
     * (removes them with Alt) in a job, as the legacy did in a thread; the
     * views repaint on {@code bookmarks/CHANGED}. Without highlighted items
     * nothing happens, as in the legacy table
     * ({@code ResultTableListener.java:237-238}), also when the dataset is the
     * checked items.
     */
    private static boolean handleBookmarkKey(Event event, Target target, BookmarkService bookmarks,
            ICaseSessionManager sessionManager) {
        int accelerator = BookmarkKeys.accelerator(event);
        ResultSet result = target.result();
        CaseSession session = sessionManager.getSession();
        if (target.rows().length == 0 || result == null || session == null
                || !BookmarkKeys.isQuickKeyCandidate(accelerator)) {
            return false;
        }
        Optional<String> bookmark = bookmarks.getBookmarkOfKey(accelerator);
        if (bookmark.isEmpty()) {
            return false;
        }
        event.doit = false;
        List<ItemId> items = new ArrayList<>(target.rows().length);
        for (int row : target.rows()) {
            if (row >= 0 && row < result.size()) {
                IItemId itemId = result.result().getItem(row);
                items.add(new ItemId(itemId.getSourceId(), itemId.getId()));
            }
        }
        if (items.isEmpty() && !BookmarkDataset.isChecked()) {
            // only rows of a result set the view no longer lists (task T168)
            return true;
        }
        Shell shell = event.widget instanceof Control control ? control.getShell() : null;
        applyBookmarkKey(shell, bookmark.get(), !BookmarkKeys.hasAlt(accelerator), items, bookmarks,
                sessionManager);
        return true;
    }

    /**
     * The action of a bookmark key over the dataset of the bookmark manager
     * (task T153, legacy {@code BookmarksManager.java:679-686}): the highlighted
     * items or the checked items, with their duplicates (hash) when the
     * manager asks for them ({@link BookmarkDataset}); without checked items it
     * warns as the legacy does.
     */
    private static void applyBookmarkKey(Shell shell, String bookmark, boolean add, List<ItemId> highlighted,
            BookmarkService bookmarks, ICaseSessionManager sessionManager) {
        BookmarkDataset.apply(() -> shell, highlighted, List.of(bookmark), add, false, bookmarks, sessionManager,
                null);
    }
}
