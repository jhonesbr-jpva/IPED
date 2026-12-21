package iped.rcp.views.trees;

import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.Category;
import iped.engine.task.index.IndexItem;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchJobs;
import iped.rcp.views.common.FilterClearWatch;
import iped.rcp.views.common.IconSizes;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Category tree part (task T028, FR-009/AR-02): the engine category tree
 * with item counts ({@code Category.toString} keeps the legacy
 * {@code name (count)} labels), multi-selection combined as SHOULD term
 * queries — the exact filter of the legacy {@code CategoryTreeListener}.
 * Selecting the root (or nothing) clears the filter.
 *
 * <p>
 * A clear of the filter of the tree that the tree did not make — "Clear" of
 * the filters panel, the box and "Clear filters" of the tree in the list of
 * the applied filters — takes the selection out without listing again, as the
 * legacy {@code CategoryTreeListener.clearFilter}
 * ({@code CategoryTreeListener.java:101-107}; task T260, inventory FI-15;
 * {@link FilterClearWatch}): a later click on the category that was selected
 * applies the filter again.
 */
public class CategoryTreePart {

    /** SWTBot widget id (contract of FiltersGalleryTest - T024). */
    public static final String TREE_WIDGET_ID = "iped.rcp.views.categories.tree";

    private static final Logger LOGGER = LoggerFactory.getLogger(CategoryTreePart.class);

    /** Key of the root category in a {@link TreeViewState}. */
    private static final String ROOT_KEY = "\u0000root";

    @Inject
    private FilterStateService filterState;

    @Inject
    private SearchService searchService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private IEventBroker eventBroker;

    /** The topics of the tree (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    /** Takes the selection out when the filter of the tree is cleared (task T260); closed when the part goes. */
    private FilterClearWatch clears;

    private TreeViewer viewer;
    private Query lastApplied;

    /** Icons of the categories, at the size of "Icon size" (task T153). UI thread. */
    private CategoryIcons icons;

    /** True while the part re-applies a tree state: those selection events are not user choices. */
    private boolean restoringState;

    @PostConstruct
    public void createComposite(Composite parent) {
        parent.setLayout(new FillLayout());
        viewer = new TreeViewer(parent, SWT.MULTI | SWT.H_SCROLL | SWT.V_SCROLL | SWT.BORDER);
        viewer.getTree().setData(SearchBarPart.SWTBOT_KEY, TREE_WIDGET_ID);
        clears = new FilterClearWatch(filterState, parent.getDisplay(), this::emptySelection,
                FilterStateService.CATEGORIES);
        viewer.setContentProvider(new CategoryContentProvider());
        icons = new CategoryIcons(parent.getDisplay());
        viewer.setLabelProvider(new CategoryLabelProvider());
        viewer.getTree().addDisposeListener(e -> icons.dispose());
        viewer.addSelectionChangedListener(event -> onSelectionChanged());
        // "Icon size" (task T153): the categories take a new size at once
        Runnable stopIconSize = IconSizes.addListener(IconSizes.CATEGORIES, this::applyIconSize);
        viewer.getTree().addDisposeListener(e -> stopIconSize.run());

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the case of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::onCaseOpened)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed)
                .on(UiEventTopics.CASE_RELOADED, Object.class, this::onCaseReloaded);
        CaseSession session = sessionManager.getSession();
        if (session != null) {
            setInput(session);
        }
    }

    /** The part goes: no event nor clear of the filters reaches it any more (tasks T195 and T260). */
    @PreDestroy
    void unsubscribe() {
        if (subscriptions != null) {
            subscriptions.close();
        }
        if (clears != null) {
            clears.close();
        }
    }

    private void setInput(CaseSession session) {
        Category root = session.getSource().getCategoryTree();
        if (root != null) {
            // legacy CategoryTreeModel renames the root to the localized label
            root.setName(Messages.getString("CategoryTreeModel.RootName"));
            StringBuilder dump = new StringBuilder();
            int i = 0;
            for (Category child : root.getChildren()) {
                if (i++ >= 8) {
                    dump.append("...");
                    break;
                }
                dump.append('[').append(child.getName()).append("] ");
            }
            LOGGER.info("Category tree root '{}' with {} children: {}", root.getName(), root.getChildren().size(),
                    dump);
        }
        // input must NOT be the root element itself: JFace resolves children
        // of an element equal to the input through getElements(), which would
        // make the root its own child (infinite chain)
        viewer.setInput(root != null ? new Object[] { root } : null);
        if (root != null) {
            viewer.expandToLevel(2);
        }
    }

    private void onSelectionChanged() {
        if (restoringState) {
            return;
        }
        List<Category> selected = new ArrayList<>();
        boolean rootSelected = false;
        for (Object element : viewer.getStructuredSelection().toList()) {
            Category category = (Category) element;
            if (category.getParent() == null) {
                rootSelected = true;
            } else {
                selected.add(category);
            }
        }

        Query query = null;
        if (!rootSelected && !selected.isEmpty()) {
            // exact legacy CategoryTreeListener query: SHOULD term per category
            BooleanQuery.Builder builder = new BooleanQuery.Builder();
            for (Category category : selected) {
                String name = IndexItem.normalize(category.getName(), true);
                builder.add(new TermQuery(new Term(IndexItem.CATEGORY, name)), Occur.SHOULD);
            }
            query = builder.build();
        }
        if (query == null && lastApplied == null) {
            return; // nothing was applied, nothing to clear
        }
        lastApplied = query;
        if (query == null) {
            // the tree takes its own filter out: its selection stays (task T260)
            clears.own(() -> filterState.clear(FilterStateService.CATEGORIES));
        } else {
            filterState.setQueryFilter(FilterStateService.CATEGORIES, query, selectionLabel(selected));
        }
        SearchJobs.refresh(searchService);
    }

    /**
     * The filter of the tree was cleared by "Clear" of the filters panel or by
     * the list of the applied filters (task T260; legacy
     * {@code CategoryTreeListener.clearFilter}): the selection goes, without a
     * selection event, so nothing lists again (the clear lists); a click on
     * the category selected before is a new choice, which filters again. UI
     * thread.
     */
    private void emptySelection() {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        lastApplied = null;
        viewer.getTree().deselectAll();
    }

    private static String selectionLabel(List<Category> selected) {
        StringBuilder label = new StringBuilder();
        for (Category category : selected) {
            if (label.length() > 0) {
                label.append(", ");
            }
            label.append(category.getName());
        }
        return label.toString();
    }

    /** Case lifecycle: (re)load or clear the tree. */
    private void onCaseOpened(Object payload) {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        uiSync.asyncExec(() -> {
            CaseSession session = sessionManager.getSession();
            if (session != null && !viewer.getTree().isDisposed()) {
                setInput(session);
            }
        });
    }

    private void onCaseClosed(Object payload) {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        uiSync.asyncExec(() -> {
            if (!viewer.getTree().isDisposed()) {
                lastApplied = null;
                viewer.setInput(null);
            }
        });
    }

    /**
     * Near-live reload (FR-029): the reopened source has a new category tree
     * with the counts of the items committed since. The expansion and the
     * selection carry over; the category filter, built from category names,
     * stays as it was.
     */
    private void onCaseReloaded(Object payload) {
        CaseSession session = sessionManager.getSession();
        if (viewer == null || viewer.getTree().isDisposed() || session == null) {
            return;
        }
        TreeViewState state = TreeViewState.capture(viewer, CategoryTreePart::keyOf);
        restoringState = true;
        try {
            setInput(session);
            state.restore(viewer);
        } finally {
            restoringState = false;
        }
    }

    /**
     * Shows the categories with icons of the size "Icon size" set (task T153,
     * legacy {@code IconManager.setCategoryIconSize} and
     * {@code categoryTree.updateUI()}): new icons, and the tree items made
     * again, because the native tree keeps the size of its first image (on
     * Windows, emptying the tree releases its image list). The expansion and
     * the selection carry over, as on a near-live reload, and the category
     * filter stays as it was. UI thread.
     */
    private void applyIconSize() {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        CategoryIcons previous = icons;
        icons = new CategoryIcons(viewer.getTree().getDisplay());
        Object input = viewer.getInput();
        if (input != null) {
            TreeViewState state = TreeViewState.capture(viewer, CategoryTreePart::keyOf);
            restoringState = true;
            try {
                // a new input empties the tree and lists it again
                viewer.setInput(input);
                state.restore(viewer);
            } finally {
                restoringState = false;
            }
        }
        previous.dispose();
    }

    /** Key of a category in a {@link TreeViewState}: its name, unique in the tree. */
    private static String keyOf(Object element) {
        if (!(element instanceof Category category)) {
            return null;
        }
        return category.getParent() == null ? ROOT_KEY : category.getName();
    }

    /**
     * Keeps the legacy {@code name (count)} text ({@link Category#toString()})
     * and adds the category decorator icon (parity with the Swing
     * {@code CategoryTreeCellRenderer}).
     */
    private class CategoryLabelProvider extends LabelProvider {

        @Override
        public String getText(Object element) {
            return element == null ? "" : element.toString();
        }

        @Override
        public Image getImage(Object element) {
            return element instanceof Category category ? icons.forCategory(category) : null;
        }
    }

    private static class CategoryContentProvider implements ITreeContentProvider {

        @Override
        public Object[] getElements(Object input) {
            return input instanceof Object[] roots ? roots : new Object[0];
        }

        @Override
        public Object[] getChildren(Object parent) {
            return ((Category) parent).getChildren().toArray();
        }

        @Override
        public Object getParent(Object element) {
            return ((Category) element).getParent();
        }

        @Override
        public boolean hasChildren(Object element) {
            return !((Category) element).getChildren().isEmpty();
        }
    }
}
