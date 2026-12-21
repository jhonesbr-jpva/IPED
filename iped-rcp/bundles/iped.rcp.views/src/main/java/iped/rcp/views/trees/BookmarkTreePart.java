package iped.rcp.views.trees;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.ColumnViewerToolTipSupport;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;

import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemIcons;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.trees.BookmarkTreeSelectionState;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchJobs;
import iped.rcp.views.bookmarks.BookmarkIcons;
import iped.rcp.views.common.FilterClearWatch;
import iped.rcp.views.common.ItemIconImages;
import iped.utils.LocalizedFormat;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Bookmarks tree part (task T029, FR-009/AR-03): root + "[No Bookmarks]" +
 * the bookmark names sorted with a collator (legacy
 * {@code BookmarksTreeModel}). Multi-selection filters the result through the
 * engine bookmark unions (legacy {@code BookmarksTreeListener} bitmap-path
 * semantics); root selection clears. The tree follows {@code bookmarks/CHANGED}
 * events.
 *
 * <p>
 * The nodes render as the legacy {@code BookmarkTreeCellRenderer} (task T110):
 * the root with its tree icon, "[No Bookmarks]" with a gray bookmark icon and
 * each bookmark with the icon of its color, the item count after the name when
 * the bookmark has items, and the bookmark comment as the tooltip.
 *
 * <p>
 * Each change of the selection publishes the names of the bookmarks selected,
 * without the root and "[No Bookmarks]" and in the order of the tree, to the
 * {@link BookmarkTreeSelectionState} of the core (task T100), which the time
 * chart splits by — the legacy {@code getSelectedBookmarkNames}
 * ({@code BookmarksTreeListener.java:39-41}) —, with whether the filter changed
 * and the results are listed again; none when the case closes or the part
 * goes.
 *
 * <p>
 * A clear of the bookmark filter that the tree did not make — "Clear" of the
 * filters panel, the box and "Clear filters" of the tree in the list of the
 * applied filters — takes the selection out without listing again, as the
 * legacy {@code BookmarksTreeListener.clearFilter}
 * ({@code BookmarksTreeListener.java:150-155}; task T260, inventory FI-15;
 * {@link FilterClearWatch}): a later click on the node that was selected
 * applies the filter again. No bookmark is selected for the chart then, which
 * is told that the results are listed again — the listing of the clear — so it
 * counts once, at that listing.
 */
public class BookmarkTreePart {

    /** SWTBot widget id. */
    public static final String TREE_WIDGET_ID = "iped.rcp.views.bookmarks.tree";

    @Inject
    private FilterStateService filterState;

    @Inject
    private SearchService searchService;

    @Inject
    private BookmarkService bookmarkService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private IEventBroker eventBroker;

    /** Where the names of the selected bookmarks go (task T100), or {@code null} without the service. */
    @Inject
    @Optional
    private BookmarkTreeSelectionState treeSelection;

    /** The topics of the tree (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    /** Takes the selection out when the bookmark filter is cleared (task T260); closed when the part goes. */
    private FilterClearWatch clears;

    /** Root node icon (legacy {@code IconManager.getTreeIcon("bookmarks-root")}). */
    private static final String ROOT_ICON = "bookmarks-root";

    private TreeViewer viewer;
    private boolean filterApplied;

    private ItemIconImages treeIcons;
    /** Color icons of the nodes, renewed with each refresh so colors no longer shown are disposed. */
    private BookmarkIcons bookmarkIcons;

    private final Object root = new Object() {
        @Override
        public String toString() {
            return Messages.getString("BookmarksTreeModel.RootName");
        }
    };
    private final Object noBookmarks = new Object() {
        @Override
        public String toString() {
            return Messages.getString("BookmarksTreeModel.NoBookmarks");
        }
    };

    @PostConstruct
    public void createComposite(Composite parent) {
        parent.setLayout(new FillLayout());
        viewer = new TreeViewer(parent, SWT.MULTI | SWT.H_SCROLL | SWT.V_SCROLL | SWT.BORDER);
        viewer.getTree().setData(SearchBarPart.SWTBOT_KEY, TREE_WIDGET_ID);
        clears = new FilterClearWatch(filterState, parent.getDisplay(), this::emptySelection,
                FilterStateService.BOOKMARKS);
        treeIcons = new ItemIconImages(parent.getDisplay());
        bookmarkIcons = new BookmarkIcons(parent.getDisplay());
        viewer.getTree().addListener(SWT.Dispose, event -> {
            treeIcons.dispose();
            bookmarkIcons.dispose();
        });
        viewer.setContentProvider(new BookmarkContentProvider());
        viewer.setLabelProvider(new BookmarkLabelProvider());
        ColumnViewerToolTipSupport.enableFor(viewer);
        viewer.addSelectionChangedListener(event -> onSelectionChanged());

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the case of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.BOOKMARKS_CHANGED, Object.class, this::onBookmarksChanged)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::onCaseOpened)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed);
        if (sessionManager.getSession() != null) {
            // input wraps the root element (it must not BE the input,
            // see CategoryTreePart.setInput)
            viewer.setInput(new Object[] { root });
            viewer.expandToLevel(2);
        }
    }

    /**
     * The part goes: no event nor clear of the filters reaches it any more
     * (tasks T195 and T260), and no bookmark is selected (task T100).
     */
    @PreDestroy
    void unsubscribe() {
        if (subscriptions != null) {
            subscriptions.close();
        }
        if (clears != null) {
            clears.close();
        }
        publishSelection(List.of(), false);
    }

    /** Publishes the names of the selected bookmarks (task T100), if the service is there. */
    private void publishSelection(Collection<String> names, boolean listing) {
        if (treeSelection != null) {
            treeSelection.setSelectedNames(names, listing);
        }
    }

    private void onSelectionChanged() {
        CaseSession session = sessionManager.getSession();
        Set<String> names = new LinkedHashSet<>();
        boolean rootSelected = false;
        boolean noBookmarksSelected = false;
        for (Object element : viewer.getStructuredSelection().toList()) {
            if (element == root) {
                rootSelected = true;
            } else if (element == noBookmarks) {
                noBookmarksSelected = true;
            } else if (element instanceof String name) {
                names.add(name);
            }
        }

        boolean active = session != null && !rootSelected && (!names.isEmpty() || noBookmarksSelected);
        // T100: the names in the order of the tree, published before the listing the filter asks
        List<String> ordered = new ArrayList<>(names);
        ordered.sort(Collator.getInstance());
        publishSelection(ordered, session != null && (active || filterApplied));
        if (session == null) {
            return;
        }
        if (!active) {
            if (filterApplied) {
                filterApplied = false;
                // the tree takes its own filter out: its selection stays (task T260)
                clears.own(() -> filterState.clear(FilterStateService.BOOKMARKS));
                SearchJobs.refresh(searchService);
            }
            return;
        }
        filterApplied = true;
        String label = noBookmarksSelected && names.isEmpty() ? noBookmarks.toString() : names.toString();
        // by name, over the bookmarks of the source each run reads (task T156)
        filterState.setResultSetFilter(FilterStateService.BOOKMARKS,
                BookmarkFilters.selection(names, noBookmarksSelected), label);
        SearchJobs.refresh(searchService);
    }

    /**
     * The bookmark filter was cleared by "Clear" of the filters panel or by
     * the list of the applied filters (task T260; legacy
     * {@code BookmarksTreeListener.clearFilter}): the selection goes, without
     * a selection event, so nothing lists again (the clear lists), and a click
     * on the node selected before is a new choice, which filters again. The
     * chart splits by no bookmark then (task T100), told that the results are
     * listed again: every clear of the filter lists (the panel and the list of
     * the applied filters list after it) or closes the case, so the chart
     * counts once, at that listing, and not first with the listing of before.
     * UI thread.
     */
    private void emptySelection() {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        filterApplied = false;
        viewer.getTree().deselectAll();
        publishSelection(List.of(), true);
    }

    private void onBookmarksChanged(Object payload) {
        refreshTree();
    }

    private void onCaseOpened(Object payload) {
        uiSync.asyncExec(() -> {
            if (viewer != null && !viewer.getTree().isDisposed() && sessionManager.getSession() != null) {
                viewer.setInput(new Object[] { root });
                viewer.expandToLevel(2);
            }
        });
    }

    private void onCaseClosed(Object payload) {
        uiSync.asyncExec(() -> {
            if (viewer != null && !viewer.getTree().isDisposed()) {
                filterApplied = false;
                viewer.setInput(null);
                // T100: the tree of the closed case selects nothing
                publishSelection(List.of(), false);
            }
        });
    }

    private void refreshTree() {
        uiSync.asyncExec(() -> {
            if (viewer != null && !viewer.getTree().isDisposed() && viewer.getInput() != null) {
                // new color icons for the refreshed labels; the previous ones
                // (a changed or deleted color) are no longer shown
                BookmarkIcons previous = bookmarkIcons;
                bookmarkIcons = new BookmarkIcons(viewer.getTree().getDisplay());
                viewer.refresh();
                previous.dispose();
            }
        });
    }

    /**
     * Labels of the legacy {@code BookmarkTreeCellRenderer}
     * ({@code BookmarkTreeCellRenderer.java:24-48}).
     */
    private final class BookmarkLabelProvider extends ColumnLabelProvider {

        @Override
        public String getText(Object element) {
            if (element instanceof String name) {
                try {
                    int count = bookmarkService.getBookmarkCount(name);
                    return count > 0 ? name + " (" + LocalizedFormat.format(count) + ")" : name;
                } catch (RuntimeException e) {
                    return name;
                }
            }
            return String.valueOf(element);
        }

        @Override
        public Image getImage(Object element) {
            if (element == root) {
                return treeIcons.get(ItemIcons.icon(ItemIcons.TREE_FOLDER, ROOT_ICON));
            }
            int color;
            if (element == noBookmarks) {
                color = BookmarkColors.NO_BOOKMARKS;
            } else if (element instanceof String name) {
                try {
                    color = BookmarkColors.orDefault(bookmarkService.getColor(name));
                } catch (RuntimeException e) {
                    color = BookmarkColors.DEFAULT; // no case open
                }
            } else {
                return null;
            }
            return bookmarkIcons.get(List.of(color), viewer.getTree().getForeground().getRGB());
        }

        @Override
        public String getToolTipText(Object element) {
            if (element instanceof String name) {
                try {
                    return bookmarkService.getComment(name).map(String::trim).filter(text -> !text.isEmpty())
                            .orElse(null);
                } catch (RuntimeException e) {
                    return null;
                }
            }
            return null;
        }
    }

    private class BookmarkContentProvider implements ITreeContentProvider {

        @Override
        public Object[] getElements(Object input) {
            return input instanceof Object[] elements ? elements : new Object[0];
        }

        @Override
        public Object[] getChildren(Object parent) {
            if (parent != root) {
                return new Object[0];
            }
            List<Object> children = new ArrayList<>();
            children.add(noBookmarks);
            try {
                List<String> names = new ArrayList<>(bookmarkService.getBookmarkNames());
                names.sort(Collator.getInstance());
                children.addAll(names);
            } catch (RuntimeException e) {
                // no case open
            }
            return children.toArray();
        }

        @Override
        public Object getParent(Object element) {
            return element == root ? null : root;
        }

        @Override
        public boolean hasChildren(Object element) {
            return element == root;
        }
    }
}
