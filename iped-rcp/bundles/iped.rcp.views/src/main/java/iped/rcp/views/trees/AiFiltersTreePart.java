package iped.rcp.views.trees;

import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;

import iped.engine.data.SimpleFilterNode;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.DefinedFilter;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.core.trees.AiFiltersModel;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchJobs;
import iped.rcp.views.common.FilterClearWatch;
import iped.utils.LocalizedFormat;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * AI filters tree part (task T029, FR-009/AR-04): the configured
 * {@code AIFiltersConfig.json} tree counted/expanded against the open case
 * (legacy {@code AIFiltersLoader} via {@link AiFiltersModel}); selection is
 * combined as SHOULD node queries (legacy {@code AIFiltersTreeListener}).
 * Cases without the AI filters config simply render an empty tree.
 *
 * <p>
 * A clear of the filter of the tree that the tree did not make — "Clear" of
 * the filters panel, the box and "Clear filters" of the tree in the list of
 * the applied filters — takes the selection out without listing again, as the
 * legacy {@code AIFiltersTreeListener.clearFilter}
 * ({@code AIFiltersTreeListener.java:97-103}; task T260, inventory FI-15;
 * {@link FilterClearWatch}): a later click on the node that was selected
 * applies the filter again.
 */
public class AiFiltersTreePart {

    /** SWTBot widget id. */
    public static final String TREE_WIDGET_ID = "iped.rcp.views.aifilters.tree";

    /** Localization catalog of the AI filter names (legacy AIFiltersLocalization). */
    private static final String AI_FILTERS_BUNDLE = "iped-ai-filters";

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
    private AiFiltersModel model;
    private boolean filterApplied;

    /**
     * Bumped by every load and by a case close (UI thread only): a background
     * load installs its model only while this still holds the value it got.
     */
    private long loadGeneration;

    /** True while the part re-applies a tree state: those selection events are not user choices. */
    private boolean restoringState;

    @PostConstruct
    public void createComposite(Composite parent) {
        parent.setLayout(new FillLayout());
        viewer = new TreeViewer(parent, SWT.MULTI | SWT.H_SCROLL | SWT.V_SCROLL | SWT.BORDER);
        viewer.getTree().setData(SearchBarPart.SWTBOT_KEY, TREE_WIDGET_ID);
        clears = new FilterClearWatch(filterState, parent.getDisplay(), this::emptySelection,
                FilterStateService.AI_FILTERS);
        viewer.setContentProvider(new NodeContentProvider());
        viewer.setLabelProvider(new LabelProvider() {
            @Override
            public String getText(Object element) {
                SimpleFilterNode node = (SimpleFilterNode) element;
                String name = localizedName(node);
                return node.getNumItems() >= 0 ? name + " (" + LocalizedFormat.format(node.getNumItems()) + ")"
                        : name;
            }
        });
        viewer.addSelectionChangedListener(event -> onSelectionChanged());

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the case of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::onCaseOpened)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed)
                .on(UiEventTopics.CASE_RELOADED, Object.class, this::onCaseReloaded);
        if (sessionManager.getSession() != null) {
            loadModel(false);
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

    /**
     * Counting/expanding the configured tree runs engine queries: Job. The
     * model is installed only if no case event came in meanwhile and the
     * session still reads from the source it was counted on; the event that
     * invalidated it schedules the next load or clears the tree.
     *
     * @param keepState whether the new model gets the expansion and the
     *                  selection of the tree when it is installed (near-live
     *                  reload) instead of those of a fresh tree
     */
    private void loadModel(boolean keepState) {
        long generation = ++loadGeneration;
        Job job = Job.create("Loading AI filters", (IProgressMonitor monitor) -> {
            SourceSnapshot snapshot = SourceSnapshot.current(sessionManager);
            if (snapshot == null) {
                return Status.OK_STATUS;
            }
            AiFiltersModel newModel = new AiFiltersModel(snapshot.source());
            uiSync.asyncExec(() -> install(generation, snapshot, newModel, keepState));
            return Status.OK_STATUS;
        });
        job.schedule();
    }

    private void install(long generation, SourceSnapshot snapshot, AiFiltersModel newModel, boolean keepState) {
        if (viewer.getTree().isDisposed() || generation != loadGeneration || !snapshot.isCurrent(sessionManager)) {
            return;
        }
        // what the user has open and selected now, not when the load began:
        // meanwhile the filter may have been cleared, which takes the
        // selection out, or another node chosen
        TreeViewState state = keepState ? TreeViewState.capture(viewer, AiFiltersTreePart::keyOf) : null;
        model = newModel;
        restoringState = true;
        try {
            // input wraps the root element (it must not BE the input, see
            // CategoryTreePart.setInput)
            viewer.setInput(newModel.getRoot() != null ? new Object[] { newModel.getRoot() } : null);
            if (state != null) {
                // the AI filter is built from the node definitions, not from
                // the source, so it stays valid on the reloaded source: keep it
                state.restore(viewer);
            } else {
                filterApplied = false;
                viewer.expandToLevel(2);
            }
        } finally {
            restoringState = false;
        }
    }

    /**
     * Key of a filter node in a {@link TreeViewState}: the path of full node
     * names from the root, so dynamic children (one per indexed value) keep
     * their identity across models.
     */
    private static String keyOf(Object element) {
        if (!(element instanceof SimpleFilterNode node)) {
            return null;
        }
        StringBuilder key = new StringBuilder();
        for (SimpleFilterNode n = node; n != null; n = n.getParent()) {
            key.insert(0, n.getFullName()).insert(0, '/');
        }
        return key.toString();
    }

    private void onSelectionChanged() {
        if (model == null || model.getRoot() == null || restoringState) {
            return;
        }
        List<SimpleFilterNode> selected = new ArrayList<>();
        boolean rootSelected = false;
        for (Object element : viewer.getStructuredSelection().toList()) {
            SimpleFilterNode node = (SimpleFilterNode) element;
            if (node == model.getRoot()) {
                rootSelected = true;
            } else {
                selected.add(node);
            }
        }

        Query query = rootSelected || selected.isEmpty() ? null : model.selectionQuery(selected);
        if (query == null) {
            if (filterApplied) {
                filterApplied = false;
                // the tree takes its own filter out: its selection stays (task T260)
                clears.own(() -> filterState.clear(FilterStateService.AI_FILTERS));
                SearchJobs.refresh(searchService);
            }
            return;
        }
        filterApplied = true;
        // one filter for each selected node in the list of the applied filters, as the legacy
        // AIFiltersTreeListener.getDefinedFilters (task T235)
        filterState.setQueryFilter(FilterStateService.AI_FILTERS, query, selectionLabel(selected),
                DefinedFilter.of(selected.stream().map(AiFiltersTreePart::localizedName).toList()));
        SearchJobs.refresh(searchService);
    }

    /**
     * The filter of the tree was cleared by "Clear" of the filters panel or by
     * the list of the applied filters (task T260; legacy
     * {@code AIFiltersTreeListener.clearFilter}): the selection goes, without
     * a selection event, so nothing lists again (the clear lists); a click on
     * the node selected before is a new choice, which filters again. UI
     * thread.
     */
    private void emptySelection() {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        filterApplied = false;
        viewer.getTree().deselectAll();
    }

    private static String localizedName(SimpleFilterNode node) {
        String localized = Messages.getString(AI_FILTERS_BUNDLE, node.getFullName());
        return localized.startsWith("!") && localized.endsWith("!") ? node.getName() : localized;
    }

    private static String selectionLabel(List<SimpleFilterNode> selected) {
        StringBuilder label = new StringBuilder();
        for (SimpleFilterNode node : selected) {
            if (label.length() > 0) {
                label.append(", ");
            }
            label.append(localizedName(node));
        }
        return label.toString();
    }

    private void onCaseOpened(Object payload) {
        if (viewer != null && !viewer.getTree().isDisposed()) {
            loadModel(false);
        }
    }

    /** Case closed: clears the tree and invalidates the loads still running. */
    private void onCaseClosed(Object payload) {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        loadGeneration++;
        model = null;
        filterApplied = false;
        viewer.setInput(null);
    }

    /**
     * Near-live reload (FR-029): recounts the configured tree on the reopened
     * source, keeping the expansion and the selection.
     */
    private void onCaseReloaded(Object payload) {
        if (viewer == null || viewer.getTree().isDisposed() || sessionManager.getSession() == null) {
            return;
        }
        loadModel(model != null);
    }

    private static class NodeContentProvider implements ITreeContentProvider {

        @Override
        public Object[] getElements(Object input) {
            return input instanceof Object[] elements ? elements : new Object[0];
        }

        @Override
        public Object[] getChildren(Object parent) {
            return ((SimpleFilterNode) parent).getChildren().toArray();
        }

        @Override
        public Object getParent(Object element) {
            return ((SimpleFilterNode) element).getParent();
        }

        @Override
        public boolean hasChildren(Object element) {
            return !((SimpleFilterNode) element).getChildren().isEmpty();
        }
    }
}
