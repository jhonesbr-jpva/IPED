package iped.rcp.views.trees;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.ESelectionService;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TreePath;
import org.eclipse.jface.viewers.TreeSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.task.index.IndexItem;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SourceSnapshot;
import iped.rcp.core.trees.EvidenceTreeModel;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchJobs;
import iped.rcp.views.common.FilterClearWatch;
import iped.rcp.views.export.ExportActions;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Evidence/filesystem tree part (task T027, FR-009/AR-01): lazy children
 * over the legacy {@code TreeViewModel} queries (via
 * {@link EvidenceTreeModel}) and subtree filtering with the legacy
 * {@code TreeListener} semantics — "recursive listing" toggle switches
 * between the whole-subtree query and the direct-children listing; root
 * selection lists the evidence roots (non-recursive) or clears the filter.
 * Selecting a single node also drives the viewers (legacy
 * {@code FileProcessor} behavior) through the selection service.
 *
 * <p>
 * The context menu has the three file tree exports of the legacy tree menu
 * (task T152, inventory EX-02; {@code MenuClass(true)}, shown by
 * {@code TreeListener.showTreeMenu}): with exactly one node selected they
 * export the items under it (the whole case for the root), otherwise they
 * warn with {@code MenuListener.ExportTree.Warn}
 * ({@code MenuListener.exportFileTree}).
 *
 * <p>
 * A clear of the filter of the tree that the tree did not make — "Clear" of
 * the filters panel, the box and "Clear filters" of the tree in the list of
 * the applied filters — takes the selection out without listing again, as the
 * legacy {@code TreeListener.clearFilter} ({@code TreeListener.java:211-216};
 * task T260, inventory FI-15; {@link FilterClearWatch}): a later click on the
 * node that was selected applies the filter again. The viewers keep the item
 * they show, as in the legacy tree, whose emptied selection opens no item.
 */
public class EvidenceTreePart {

    /** SWTBot widget id. */
    public static final String TREE_WIDGET_ID = "iped.rcp.views.evidence.tree";

    /** SWTBot ids of the file tree exports of the context menu (task T152). */
    public static final String EXPORT_TREE_WIDGET_ID = "iped.rcp.views.evidence.exportTree";
    public static final String EXPORT_TREE_CHECKED_WIDGET_ID = "iped.rcp.views.evidence.exportTreeChecked";
    public static final String EXPORT_TREE_CHECKED_ZIP_WIDGET_ID = "iped.rcp.views.evidence.exportTreeCheckedToZip";

    private static final Logger LOGGER = LoggerFactory.getLogger(EvidenceTreePart.class);

    /** Key of {@link #treeRoot} in a {@link TreeViewState}. */
    private static final String ROOT_KEY = "\u0000root";

    @Inject
    private FilterStateService filterState;

    @Inject
    private SearchService searchService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private ESelectionService selectionService;

    @Inject
    private UISynchronize uiSync;

    @Inject
    private MPart part;

    @Inject
    private org.eclipse.e4.ui.model.application.MApplication application;

    @Inject
    private IEventBroker eventBroker;

    /** The topics of the tree (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    /** Takes the selection out when the filter of the tree is cleared (task T260); closed when the part goes. */
    private FilterClearWatch clears;

    private TreeViewer viewer;
    private Button recursiveToggle;
    private EvidenceTreeModel model;
    private List<EvidenceTreeModel.Node> roots = List.of();
    private final Object treeRoot = new Object() {
        @Override
        public String toString() {
            return Messages.getString("TreeViewModel.RootName");
        }
    };
    private boolean filterApplied;

    /**
     * Bumped by every load and by a case close (UI thread only): a background
     * load installs its model only while this still holds the value it got,
     * so an older load never overwrites the tree of a later case event.
     */
    private long loadGeneration;

    /** True while the part re-applies a tree state: those selection events are not user choices. */
    private boolean restoringState;

    /** The item of a "Go to parent" asked while the tree was loading (task T153). UI thread. */
    private ItemId pendingParent;

    @PostConstruct
    public void createComposite(Composite parent) {
        Composite area = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 2;
        layout.marginHeight = 2;
        area.setLayout(layout);

        recursiveToggle = new Button(area, SWT.CHECK);
        recursiveToggle.setText(Messages.getString("App.RecursiveListing"));
        recursiveToggle.setSelection(true); // legacy default (App.java)
        recursiveToggle.setData(SearchBarPart.SWTBOT_KEY, "iped.rcp.views.evidence.recursive");
        recursiveToggle.addListener(SWT.Selection, event -> onSelectionChanged());

        viewer = new TreeViewer(area, SWT.MULTI | SWT.H_SCROLL | SWT.V_SCROLL | SWT.BORDER);
        viewer.getTree().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        viewer.getTree().setData(SearchBarPart.SWTBOT_KEY, TREE_WIDGET_ID);
        clears = new FilterClearWatch(filterState, parent.getDisplay(), this::emptySelection,
                FilterStateService.EVIDENCE_TREE);
        viewer.setContentProvider(new NodeContentProvider());
        viewer.setLabelProvider(new LabelProvider() {
            @Override
            public String getText(Object element) {
                return element instanceof EvidenceTreeModel.Node node ? node.getName() : String.valueOf(element);
            }
        });
        viewer.addSelectionChangedListener(event -> onSelectionChanged());
        createContextMenu();

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the case of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::onCaseOpened)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed)
                .on(UiEventTopics.CASE_RELOADED, Object.class, this::onCaseReloaded);
        if (sessionManager.getSession() != null) {
            loadRoots(null);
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
     * The legacy tree menu: the three file tree exports (task T152), enabled
     * while the tree shows a case.
     */
    private void createContextMenu() {
        Menu menu = new Menu(viewer.getTree());
        MenuItem[] exports = ResultMenu.addExportTreeItems(menu,
                new String[] { EXPORT_TREE_WIDGET_ID, EXPORT_TREE_CHECKED_WIDGET_ID,
                        EXPORT_TREE_CHECKED_ZIP_WIDGET_ID },
                this::exportTree);
        menu.addListener(SWT.Show, event -> {
            for (MenuItem item : exports) {
                item.setEnabled(model != null);
            }
        });
        viewer.getTree().setMenu(menu);
    }

    /**
     * A file tree export of the context menu (legacy
     * {@code MenuListener.exportFileTree}): the selected node is the base, the
     * root of the tree the whole case; without exactly one selected node, the
     * legacy warning. UI thread.
     */
    private void exportTree(boolean onlyChecked, boolean toZip) {
        List<?> selected = viewer.getStructuredSelection().toList();
        if (selected.size() != 1) {
            MessageDialog.openInformation(viewer.getTree().getShell(), exportTitle(onlyChecked, toZip),
                    Messages.getString("MenuListener.ExportTree.Warn", new Object[0])); //$NON-NLS-1$
            return;
        }
        IItemId base = null;
        if (selected.get(0) instanceof EvidenceTreeModel.Node node) {
            base = node.getItemId();
            if (base == null) {
                LOGGER.warn("Tree node {} has no item to export", node.docId); //$NON-NLS-1$
                return;
            }
        }
        ExportActions.exportTree(viewer.getTree().getShell(), sessionManager, base, onlyChecked, toZip);
    }

    /** The text of the export item, the title of its warning. */
    private static String exportTitle(boolean onlyChecked, boolean toZip) {
        String key = !onlyChecked ? "MenuClass.ExportTree" //$NON-NLS-1$
                : toZip ? "MenuClass.ExportTreeToZip.Checked" : "MenuClass.ExportTree.Checked"; //$NON-NLS-1$ //$NON-NLS-2$
        return Messages.getString(key, new Object[0]);
    }

    /**
     * Builds the tree model off the UI thread (engine search) and installs it
     * on the UI thread. The model reads its source lazily, so it is installed
     * only if no case event came in meanwhile and the session still reads
     * from the source it was built on: otherwise it would show, and later
     * read through, a closed or replaced source. The event that invalidated
     * it schedules the next load or clears the tree.
     *
     * @param state the tree state when the load began (near-live reload),
     *              which tells what to list ahead: the new model gets the
     *              state of the tree when it is installed; {@code null} for a
     *              fresh tree
     */
    private void loadRoots(TreeViewState state) {
        long generation = ++loadGeneration;
        Job job = Job.create("Loading evidence tree", (IProgressMonitor monitor) -> {
            SourceSnapshot snapshot = SourceSnapshot.current(sessionManager);
            if (snapshot == null) {
                return Status.OK_STATUS;
            }
            EvidenceTreeModel newModel = new EvidenceTreeModel(snapshot.source());
            List<EvidenceTreeModel.Node> newRoots = newModel.getRoots();
            if (state != null) {
                // list the children the user had open now, not on the UI thread
                prefetchExpanded(state, newRoots);
            }
            uiSync.asyncExec(() -> install(generation, snapshot, newModel, newRoots, state));
            return Status.OK_STATUS;
        });
        job.schedule();
    }

    private void install(long generation, SourceSnapshot snapshot, EvidenceTreeModel newModel,
            List<EvidenceTreeModel.Node> newRoots, TreeViewState state) {
        if (viewer.getTree().isDisposed() || generation != loadGeneration || !snapshot.isCurrent(sessionManager)) {
            return;
        }
        // what the user has open and selected now, not when the load began:
        // meanwhile the filter may have been cleared, which takes the
        // selection out, or another folder chosen
        TreeViewState now = state == null ? null : TreeViewState.capture(viewer, this::keyOf);
        model = newModel;
        roots = newRoots;
        restoringState = true;
        try {
            // input wraps the root element (it must not BE the input, see
            // CategoryTreePart.setInput)
            viewer.setInput(new Object[] { treeRoot });
            if (now != null) {
                // the evidence tree filter is built from stored item fields,
                // so it stays valid on the reloaded source: keep it
                now.restore(viewer);
            } else {
                filterApplied = false;
                viewer.expandToLevel(2);
            }
        } finally {
            restoringState = false;
        }
        if (pendingParent != null) {
            ItemId pending = pendingParent;
            pendingParent = null;
            navigateToParent(pending);
        }
    }

    /**
     * "Go to parent" of the results context menu (task T153, inventory TA-06;
     * legacy {@code TreeListener.navigateToParent}): selects the folder that
     * is the parent of {@code item}, expanding the folders above it and
     * scrolling it into view; the selection then filters the results and
     * shows the folder in the viewers, as a click on it does. For an evidence
     * root, the root of the tree is selected. Asked while the tree is loading,
     * it is done when the tree is shown. A parent the index lacks is logged,
     * as in the legacy, and nothing is selected. UI thread.
     */
    public void navigateToParent(ItemId item) {
        if (viewer == null || viewer.getTree().isDisposed() || item == null) {
            return;
        }
        if (model == null) {
            pendingParent = item;
            return;
        }
        List<Integer> path;
        try {
            path = model.parentPath(new iped.engine.data.ItemId(item.sourceId(), item.id()));
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Navigate to parent failed!", e);
            return;
        }
        List<Object> segments = new ArrayList<>();
        segments.add(treeRoot);
        List<EvidenceTreeModel.Node> level = roots;
        for (int docId : path) {
            EvidenceTreeModel.Node found = null;
            for (EvidenceTreeModel.Node node : level) {
                if (node.docId == docId) {
                    found = node;
                    break;
                }
            }
            if (found == null) {
                LOGGER.error("Navigate to parent failed: folder {} is not in the evidence tree", docId);
                return;
            }
            segments.add(found);
            level = found.getChildren();
        }
        // expands the folders above it and fires the selection listener
        viewer.setSelection(new TreeSelection(new TreePath(segments.toArray())), true);
    }

    private static void prefetchExpanded(TreeViewState state, List<EvidenceTreeModel.Node> nodes) {
        for (EvidenceTreeModel.Node node : nodes) {
            if (state.wasExpanded(node)) {
                prefetchExpanded(state, node.getChildren());
            }
        }
    }

    /** Key of a tree element in a {@link TreeViewState}: stable across reloads of the source. */
    private String keyOf(Object element) {
        if (element == treeRoot) {
            return ROOT_KEY;
        }
        return element instanceof EvidenceTreeModel.Node node ? node.key() : null;
    }

    private void onSelectionChanged() {
        if (model == null || restoringState) {
            return;
        }
        List<EvidenceTreeModel.Node> selected = new ArrayList<>();
        boolean rootSelected = false;
        for (Object element : viewer.getStructuredSelection().toList()) {
            if (element == treeRoot) {
                rootSelected = true;
            } else if (element instanceof EvidenceTreeModel.Node node) {
                selected.add(node);
            }
        }
        boolean recursive = recursiveToggle.getSelection();

        Query query = null;
        if (rootSelected || selected.isEmpty()) {
            if (!recursive && rootSelected) {
                // legacy: root in navigation mode lists the evidence roots
                query = new TermQuery(new Term(IndexItem.ISROOT, "true"));
            }
        } else {
            query = recursive ? model.recursiveQuery(selected) : model.directChildrenQuery(selected);
        }

        if (query == null) {
            if (filterApplied) {
                filterApplied = false;
                // the tree takes its own filter out: its selection stays (task T260)
                clears.own(() -> filterState.clear(FilterStateService.EVIDENCE_TREE));
                SearchJobs.refresh(searchService);
            }
        } else {
            filterApplied = true;
            filterState.setQueryFilter(FilterStateService.EVIDENCE_TREE, query, selectionLabel(selected));
            SearchJobs.refresh(searchService);
        }

        // single node selection drives the viewers (legacy FileProcessor)
        if (selected.size() == 1) {
            publishNodeSelection(selected.get(0));
        }
    }

    /**
     * The filter of the tree was cleared by "Clear" of the filters panel or by
     * the list of the applied filters (task T260; legacy
     * {@code TreeListener.clearFilter}): the selection goes, without a
     * selection event, so nothing lists again (the clear lists) and the
     * viewers keep their item; a click on the node selected before is a new
     * choice, which filters again. UI thread.
     */
    private void emptySelection() {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        filterApplied = false;
        viewer.getTree().deselectAll();
    }

    private void publishNodeSelection(EvidenceTreeModel.Node node) {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        try {
            // through the node's own source: its doc id may belong to another
            // document in a source reopened by a near-live reload
            IItemId itemId = node.getItemId();
            if (itemId != null) {
                ItemId apiId = new ItemId(itemId.getSourceId(), itemId.getId());
                SelectionContext context = new SelectionContext(apiId, List.of(apiId), part.getElementId());
                selectionService.setSelection(context);
                // the shared key too, like ResultsTablePart: the UiEventsAddon
                // takes the selections of the active part of the window only
                // (T253), and the content viewers must not miss a selection the
                // tree publishes while another part is the active one
                application.getContext().set(UiEventTopics.SELECTION_KEY, context);
            }
        } catch (RuntimeException e) {
            // tree node without a resolvable item: viewers just keep state
        }
    }

    private static String selectionLabel(List<EvidenceTreeModel.Node> selected) {
        StringBuilder label = new StringBuilder();
        for (EvidenceTreeModel.Node node : selected) {
            if (label.length() > 0) {
                label.append(", ");
            }
            label.append(node.getName());
        }
        return label.toString();
    }

    private void onCaseOpened(Object payload) {
        if (viewer != null && !viewer.getTree().isDisposed()) {
            loadRoots(null);
        }
    }

    /**
     * Case closed: clears the tree right away (UI-event handlers run on the
     * UI thread) and invalidates the loads still running, which would
     * otherwise install a model over the closed source.
     */
    private void onCaseClosed(Object payload) {
        if (viewer == null || viewer.getTree().isDisposed()) {
            return;
        }
        loadGeneration++;
        model = null;
        roots = List.of();
        filterApplied = false;
        pendingParent = null;
        viewer.setInput(null);
        // drop the part's own selection too: e4 replays a part's last
        // selection when the part is tracked again
        selectionService.setSelection(null);
    }

    /**
     * Near-live reload (FR-029): the session swapped its engine source, so the
     * tree is rebuilt on the new source, which also shows the folders
     * committed since (the replaced source is closed at the next reload). The
     * expansion and the selection carry over; the evidence tree filter, built
     * from stored item fields, stays as it was.
     */
    private void onCaseReloaded(Object payload) {
        if (viewer == null || viewer.getTree().isDisposed() || sessionManager.getSession() == null) {
            return;
        }
        loadRoots(model != null ? TreeViewState.capture(viewer, this::keyOf) : null);
    }

    private class NodeContentProvider implements ITreeContentProvider {

        @Override
        public Object[] getElements(Object input) {
            return input instanceof Object[] elements ? elements : new Object[0];
        }

        @Override
        public Object[] getChildren(Object parent) {
            if (parent == treeRoot) {
                return roots.toArray();
            }
            // lazy per-node children, same engine query the legacy tree runs
            return ((EvidenceTreeModel.Node) parent).getChildren().toArray();
        }

        @Override
        public Object getParent(Object element) {
            return null;
        }

        @Override
        public boolean hasChildren(Object element) {
            // legacy TreeViewModel.isLeaf is always false: expandable until
            // the children query proves otherwise
            return true;
        }
    }
}
