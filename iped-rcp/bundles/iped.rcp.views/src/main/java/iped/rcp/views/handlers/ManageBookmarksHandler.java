package iped.rcp.views.handlers;

import java.util.List;
import java.util.function.Supplier;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.di.annotations.Execute;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.swt.widgets.Display;

import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;
import iped.rcp.views.bookmarks.BoundKeys;

/**
 * Window-level handler of the Manage Bookmarks command — bound to Ctrl+B
 * (task T046, FR-021; legacy global shortcut of {@code App}). Opens the same
 * dialog as the table context menu, over the same highlighted items: those
 * of the highlighted rows of the results table, as the legacy manager reads
 * them, wherever the focus is, like the legacy {@code KeyEventDispatcher}
 * (review of the wave 3 integration: before, the shared selection, which a
 * specialized view or "Go to chat" may have published last). While there is
 * no results table, the shared selection. The keys of the key bindings of the
 * model are reserved in the dialog (task T108).
 */
public class ManageBookmarksHandler {

    @Execute
    public void execute(IEclipseContext context, BookmarkService bookmarks, MApplication application,
            ICaseSessionManager sessionManager) {
        Supplier<List<ItemId>> selectionSupplier = () -> ResultMenu.managerHighlighted(() -> {
            Object selection = context.get(UiEventTopics.SELECTION_KEY);
            return selection instanceof SelectionContext sc ? sc.selectedItems() : List.of();
        });
        new BookmarkManagerDialog(Display.getDefault().getActiveShell(), bookmarks, selectionSupplier,
                BoundKeys.of(application), sessionManager).open();
    }
}
