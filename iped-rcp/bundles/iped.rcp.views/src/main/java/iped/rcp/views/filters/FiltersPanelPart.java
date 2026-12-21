package iped.rcp.views.filters;

import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.lucene.search.Query;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.Focus;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.List;
import org.eclipse.swt.widgets.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.UiEventSubscriptions;
import iped.rcp.core.filters.AppliedFilters;
import iped.rcp.core.filters.AppliedFilters.Filter;
import iped.rcp.core.filters.AppliedFilters.Filterer;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.FilterTreeNode;
import iped.rcp.core.filters.SavedFiltersStore;
import iped.rcp.core.filters.SimilarityFilters;
import iped.rcp.core.filters.SkippedSavedFilters;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.ResultSelectionLink;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchJobs;
import iped.rcp.views.common.FilterClearWatch;
import iped.rcp.views.similarity.SimilarityActions;
import iped.viewers.api.IQueryFilter;
import iped.viewers.api.IResultSetFilter;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;

/**
 * Filters panel part (task T031, FR-016/FR-005/FI-01..04): saved filters in
 * the current on-disk format (legacy {@code FilterManager} via
 * {@link SavedFiltersStore}), the on-demand duplicates filter (legacy
 * {@code DuplicatesFilterer} checkbox) and the combined AND/OR/NOT tree
 * (legacy {@code FiltersPanel}/{@code CombinedFilterer}) built from saved
 * filter expressions.
 *
 * <p>
 * The list of saved filters stands for the legacy filter combo: it starts
 * with the special entries of the combo, {@code [Checked]} and
 * {@code [Chats with Selected Messages]} (task T112, inventory FI-08 and
 * FI-05; {@link ComboFilters}), which have no expression: choosing one
 * empties the expression, and typing an expression unselects it. "Update"
 * applies the selected entry or the expression, and an entry and a saved
 * filter replace each other, as the one selection of the combo; the legacy
 * {@code [No filter]} is "Clear".
 *
 * <p>
 * The buttons of the saved filters are those of the legacy
 * {@code FilterManager} dialog (task T151, inventory FI-02): "Save" keeps the
 * expression as the one of the selected saved filter, "New" asks a name, with
 * the selected one to start from, and saves the expression under it unless
 * the list has a filter of that name, and "Delete" removes the selected one;
 * each change goes to the file of the saved filters at once.
 *
 * <p>
 * As the legacy combo, the list leaves out the default filters of the face
 * features when the case can hold no item they list (task T192, inventory
 * FI-10; {@link SkippedSavedFilters}): "Files with Faces" with the face
 * recognition disabled and no {@code face_count} field in the index, "Files
 * with Child Faces" with the age estimation disabled and no
 * {@code faceAge:labels} field; the condition is computed when a case opens.
 * The legacy filter dialog lists them, so the two cannot be seen nor edited
 * here meanwhile (inventory divergence DV-111); "New" still refuses their
 * names, as the dialog, which lists them, does.
 *
 * <p>
 * After "Clear", each active similar images or similar faces filter has a
 * control with the thumbnail of its reference, the legacy tips and an "x"
 * (task T199, inventory SI-06; {@link SimilarityFilterControl}), as the
 * legacy top bar has the panels of those filters after its clear-all button:
 * a click takes out only that filter and lists again, and the control goes as
 * soon as the filter is cleared, whatever clears it.
 *
 * <p>
 * The list of the applied filters shows the filters of the moment from the
 * creation of the part on (task T233, inventory FI-13), not only after the
 * next change: e4 creates the part the first time its tab shows, behind the
 * metadata tab, while the legacy "Filters" panel, built with the window,
 * showed the filters of the last listing whenever it came to the front.
 *
 * <p>
 * The list of the applied filters is the legacy one (task T235, inventory
 * FI-14; {@link AppliedFiltersTree} over {@link AppliedFilters}), in place of
 * the label of the active filters of task T031: a node for each legacy
 * filterer the RCP has, by its legacy name — the slots of the
 * {@link FilterStateService}, the search of the search bar and the timeline
 * view of the results table —, and, on a filterer with filters, the checked
 * box on the alert color, which takes out only its filters and lists again,
 * and its filters as children, with the thumbnail of the reference of a
 * similarity search. The menu of a node ({@link FiltererMenu}) clears the
 * filters of a filterer, goes to the item a similarity search references in
 * the results table (or says it is not listed, {@code FiltererMenu.ItemNotInRS})
 * and sets the threshold of the similar faces and documents searches, which
 * applies when the menu closes. The search goes out as the legacy one does:
 * the field of the bar empties ({@link SearchBarPart#CLEAR_QUERY_TOPIC}) and
 * the case is listed without a query. The list follows every change of the
 * filters, of the timeline view and of the listing (the query of the search).
 *
 * <p>
 * "Clear" of every filter has the text of the legacy button by the number of
 * filters the listings apply (task T227, inventory FI-12;
 * {@link FilterStateService#getNumFilters}, the timeline view of the results
 * table included): "Clear Filter" with one, "Clear Filters" with more, and
 * out of the layout without a filter, from the creation of the part on.
 *
 * <p>
 * A clear of the filter of the combo that the panel did not make itself —
 * "Clear" of every filter, the box and "Clear filters" of the combo filterer
 * in the list of the applied filters, which take out the saved filter and the
 * special entry — takes the choice of the list of the saved filters out, with
 * the expression emptied, without listing again, as the legacy combo goes back
 * to its first entry, {@code [No filter]} ({@code FilterManager.java:554-559};
 * task T260, inventory FI-15; {@link FilterClearWatch}): here no row is
 * selected and the expression is empty, the state "Update" applies as
 * {@code [No filter]}. A saved filter and a special entry that replace each
 * other through "Update" keep the row chosen.
 */
public class FiltersPanelPart {

    /** SWTBot widget ids (contract of FiltersGalleryTest - T024). */
    public static final String SAVED_LIST_WIDGET_ID = "iped.rcp.views.filters.saved";
    public static final String EXPRESSION_WIDGET_ID = "iped.rcp.views.filters.expression";
    public static final String APPLY_WIDGET_ID = "iped.rcp.views.filters.apply";
    /** SWTBot ids of "Save", "New" and "Delete" of the saved filters (task T151). */
    public static final String SAVE_WIDGET_ID = "iped.rcp.views.filters.save";
    public static final String NEW_WIDGET_ID = "iped.rcp.views.filters.new";
    public static final String DELETE_WIDGET_ID = "iped.rcp.views.filters.delete";
    public static final String DUPLICATES_WIDGET_ID = "iped.rcp.views.filters.duplicates";
    public static final String CLEAR_ALL_WIDGET_ID = "iped.rcp.views.filters.clearall";
    public static final String COMBINED_TREE_WIDGET_ID = "iped.rcp.views.filters.combined";
    /**
     * SWTBot id of what shows the active filters: since task T235 the tree of
     * the list of the applied filters ({@link AppliedFiltersTree}), in place of
     * the label of task T233.
     */
    public static final String ACTIVE_FILTERS_WIDGET_ID = "iped.rcp.views.filters.active";

    private static final Logger LOGGER = LoggerFactory.getLogger(FiltersPanelPart.class);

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

    @Inject
    private MApplication application;

    @Inject
    private MPart part;

    /** The topics of the panel (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    /**
     * Takes the choice of the saved filters out when the filter of the combo
     * is cleared (task T260); closed when the part goes.
     */
    private FilterClearWatch comboClears;

    private SavedFiltersStore store;
    private List savedList;
    /**
     * What each row of {@link #savedList} lists: a {@link ComboFilters.Entry}
     * or the raw name of a saved filter.
     */
    private final java.util.List<Object> listEntries = new ArrayList<>();

    /**
     * Raw names of the saved filters the list leaves out for the open case
     * (task T192, {@link SkippedSavedFilters}), computed when the case opens,
     * as the legacy combo computes them when the case loads.
     */
    private Set<String> skippedFilters = Set.of();

    private Text expressionText;
    private Button duplicatesToggle;
    /** The list of the applied filters (task T235), in place of the label of the active filters. */
    private AppliedFiltersTree appliedFilters;
    /** A showing of the applied filters is scheduled on the UI thread (task T235). */
    private final AtomicBoolean showScheduled = new AtomicBoolean();
    /**
     * The source of the selections the list makes in the results views when
     * it goes to the item a similarity search references (task T235): no view
     * of the link, so the table and the gallery both follow it.
     */
    private final ResultSelectionLink.Listener goToSource = (generation, rows, lead, selection) -> {
    };
    /**
     * "Clear" of every filter: the legacy text by the number of filters, out of
     * the layout without a filter (task T227).
     */
    private Button clearAllButton;

    private TreeViewer combinedViewer;
    private FilterTreeNode combinedRoot = FilterTreeNode.group(FilterTreeNode.Operand.OR);

    /** The controls of the similar images and similar faces filters, after "Clear" (task T199). */
    private SimilarityFilterControl similarImagesControl;
    private SimilarityFilterControl similarFacesControl;

    private Runnable unsubscribe;
    private Runnable unsubscribeSimilarity;
    /** Takes out the listener of the timeline view of the results table (task T227). */
    private Runnable unsubscribeTimelineView;

    @PostConstruct
    public void createComposite(Composite parent) {
        Composite area = new Composite(parent, SWT.NONE);
        area.setLayout(new GridLayout(1, false));

        // --- saved filters (legacy FilterManager dialog surface) ---
        Group savedGroup = new Group(area, SWT.NONE);
        savedGroup.setText(Messages.getString("FilterManager.Filters"));
        savedGroup.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        savedGroup.setLayout(new GridLayout(4, false));

        savedList = new List(savedGroup, SWT.SINGLE | SWT.V_SCROLL | SWT.BORDER);
        savedList.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 4, 1));
        savedList.setData(SearchBarPart.SWTBOT_KEY, SAVED_LIST_WIDGET_ID);
        savedList.addListener(SWT.Selection, event -> showSelectedExpression());

        expressionText = new Text(savedGroup, SWT.MULTI | SWT.WRAP | SWT.V_SCROLL | SWT.BORDER);
        GridData expressionData = new GridData(SWT.FILL, SWT.FILL, true, false, 4, 1);
        expressionData.heightHint = 48;
        expressionText.setLayoutData(expressionData);
        expressionText.setToolTipText(Messages.getString("FilterManager.Expression.Tip"));
        expressionText.setData(SearchBarPart.SWTBOT_KEY, EXPRESSION_WIDGET_ID);
        // T260: the saved filter and the special entry are the slots of the legacy combo filterer
        comboClears = new FilterClearWatch(filterState, parent.getDisplay(), this::emptySavedChoice,
                FilterStateService.SAVED_FILTER, FilterStateService.COMBO);
        // an expression typed with a special entry chosen is an expression of its own
        expressionText.addListener(SWT.Modify, event -> {
            if (!expressionText.getText().isEmpty() && selectedEntry() instanceof ComboFilters.Entry) {
                savedList.deselectAll();
            }
        });

        Button applyButton = new Button(savedGroup, SWT.PUSH);
        applyButton.setText(Messages.getString("App.Update"));
        applyButton.setToolTipText(Messages.getString("FilterManager.Expression.Tip"));
        applyButton.setData(SearchBarPart.SWTBOT_KEY, APPLY_WIDGET_ID);
        applyButton.addListener(SWT.Selection, event -> applySavedFilter());

        // the legacy FilterManager "Save" (task T151)
        Button saveButton = new Button(savedGroup, SWT.PUSH);
        saveButton.setText(Messages.getString("FilterManager.Save"));
        saveButton.setToolTipText(Messages.getString("FilterManager.Save.Tip"));
        saveButton.setData(SearchBarPart.SWTBOT_KEY, SAVE_WIDGET_ID);
        saveButton.addListener(SWT.Selection, event -> saveFilter());

        Button newButton = new Button(savedGroup, SWT.PUSH);
        newButton.setText(Messages.getString("FilterManager.New"));
        newButton.setToolTipText(Messages.getString("FilterManager.New.Tip"));
        newButton.setData(SearchBarPart.SWTBOT_KEY, NEW_WIDGET_ID);
        newButton.addListener(SWT.Selection, event -> newFilter());

        Button deleteButton = new Button(savedGroup, SWT.PUSH);
        deleteButton.setText(Messages.getString("FilterManager.Delete"));
        deleteButton.setToolTipText(Messages.getString("FilterManager.Del.Tip"));
        deleteButton.setData(SearchBarPart.SWTBOT_KEY, DELETE_WIDGET_ID);
        deleteButton.addListener(SWT.Selection, event -> deleteFilter());

        // --- combined AND/OR/NOT tree (legacy FiltersPanel) ---
        Group combinedGroup = new Group(area, SWT.NONE);
        combinedGroup.setText(Messages.getString("FilterManager.Title"));
        combinedGroup.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        combinedGroup.setLayout(new GridLayout(6, false));

        combinedViewer = new TreeViewer(combinedGroup, SWT.SINGLE | SWT.H_SCROLL | SWT.V_SCROLL | SWT.BORDER);
        GridData treeData = new GridData(SWT.FILL, SWT.FILL, true, true, 6, 1);
        treeData.heightHint = 90;
        combinedViewer.getTree().setLayoutData(treeData);
        combinedViewer.getTree().setData(SearchBarPart.SWTBOT_KEY, COMBINED_TREE_WIDGET_ID);
        combinedViewer.setContentProvider(new CombinedContentProvider());
        combinedViewer.setLabelProvider(new LabelProvider());
        // input wraps the root element (it must not BE the input, see
        // CategoryTreePart.setInput)
        combinedViewer.setInput(new Object[] { combinedRoot });
        combinedViewer.expandAll();

        Button andButton = new Button(combinedGroup, SWT.PUSH);
        andButton.setText("AND");
        andButton.addListener(SWT.Selection, event -> addGroup(FilterTreeNode.Operand.AND));

        Button orButton = new Button(combinedGroup, SWT.PUSH);
        orButton.setText("OR");
        orButton.addListener(SWT.Selection, event -> addGroup(FilterTreeNode.Operand.OR));

        Button addLeafButton = new Button(combinedGroup, SWT.PUSH);
        addLeafButton.setText("+");
        addLeafButton.setToolTipText(Messages.getString("FilterManager.New.Tip"));
        addLeafButton.addListener(SWT.Selection, event -> addSavedFilterLeaf());

        Button notButton = new Button(combinedGroup, SWT.PUSH);
        notButton.setText("NOT");
        notButton.addListener(SWT.Selection, event -> toggleNegated());

        Button removeButton = new Button(combinedGroup, SWT.PUSH);
        removeButton.setText("X");
        removeButton.setToolTipText(Messages.getString("FilterManager.Del.Tip"));
        removeButton.addListener(SWT.Selection, event -> removeNode());

        Button applyTreeButton = new Button(combinedGroup, SWT.PUSH);
        applyTreeButton.setText(Messages.getString("App.Update"));
        applyTreeButton.addListener(SWT.Selection, event -> applyCombinedTree());

        // --- standalone toggles + global clear ---
        duplicatesToggle = new Button(area, SWT.CHECK);
        duplicatesToggle.setText(Messages.getString("App.FilterDuplicates"));
        duplicatesToggle.setToolTipText(Messages.getString("App.FilterDuplicatesTip"));
        duplicatesToggle.setData(SearchBarPart.SWTBOT_KEY, DUPLICATES_WIDGET_ID);
        duplicatesToggle.addListener(SWT.Selection, event -> toggleDuplicates());

        // "Clear" and, after it, the control of each active similarity filter, as the
        // legacy top bar has the clear-all button and then the panels of the similar
        // images and similar faces filters (App.java:578-588; task T199)
        Composite clearRow = new Composite(area, SWT.NONE);
        GridLayout clearLayout = new GridLayout(3, false);
        clearLayout.marginWidth = 0;
        clearLayout.marginHeight = 0;
        clearRow.setLayout(clearLayout);
        clearRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        // T227: the text and the visibility follow the number of filters (showActiveFilters)
        clearAllButton = new Button(clearRow, SWT.PUSH);
        clearAllButton.setData(SearchBarPart.SWTBOT_KEY, CLEAR_ALL_WIDGET_ID);
        GridData clearAllData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        clearAllData.exclude = true;
        clearAllButton.setLayoutData(clearAllData);
        clearAllButton.setVisible(false);
        clearAllButton.addListener(SWT.Selection, event -> clearAll());

        similarImagesControl = new SimilarityFilterControl(clearRow, FilterStateService.SIMILAR_IMAGES, filterState,
                uiSync, this::clearSimilarity);
        similarFacesControl = new SimilarityFilterControl(clearRow, FilterStateService.SIMILAR_FACES, filterState,
                uiSync, this::clearSimilarity);

        // T235: the list of the applied filters of the legacy, in place of the label of the active filters
        AppliedFiltersTree.Actions listActions = new AppliedFiltersTree.Actions() {
            @Override
            public void clear(Filterer filterer) {
                clearFilterer(filterer);
            }

            @Override
            public void openMenu(Object node, Point location) {
                FiltererMenu.open(appliedFilters.getTree().getShell(), location, node, menuActions());
            }
        };
        appliedFilters = new AppliedFiltersTree(area, ACTIVE_FILTERS_WIDGET_ID, uiSync, listActions);
        GridData appliedData = new GridData(SWT.FILL, SWT.FILL, true, true);
        appliedData.heightHint = 120;
        appliedFilters.getTree().setLayoutData(appliedData);

        unsubscribe = filterState.addChangeListener(this::activeFiltersChanged);
        // T227: the timeline view of the results table counts among the filters of "Clear"; T235: it is in the list
        unsubscribeTimelineView = searchService.addTimelineViewListener(this::activeFiltersChanged);
        // the controls of the similarity filters follow their slots, from the filters of the moment on
        unsubscribeSimilarity = filterState.addChangeListener(this::followSimilarityFilters);
        followSimilarityFilters();

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the case of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::onCaseOpened)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed)
                // T235: the search of the listing is a filterer of the list
                .on(UiEventTopics.RESULTS_CHANGED, Object.class, payload -> showActiveFilters());
        // T233, T227 and T235: the filters of the moment, read here on the UI
        // thread once every notice the list follows is subscribed (the changes
        // of the filters and of the timeline view, and the listings, whose
        // query is the search filterer). e4 creates the part the first time its
        // tab shows (behind the metadata tab), so a filter applied before would
        // leave the list empty, and "Clear" hidden, until the next change; a
        // change made after the subscriptions reaches them through the
        // listeners, which read the filters again when they run
        showActiveFilters();
        if (sessionManager.getSession() != null) {
            loadStore();
        }
    }

    private void loadStore() {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        store = new SavedFiltersStore(session.getSource());
        skippedFilters = skippedFilters(session.getSource());
        reloadSavedList();
    }

    /**
     * The saved filters the list leaves out for the case of {@code source}
     * (task T192): the face filters of features the case lacks. When the case
     * cannot tell, every saved filter is listed.
     */
    private static Set<String> skippedFilters(IPEDMultiSource source) {
        try {
            return SkippedSavedFilters.of(source);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not read the face features of the case: every saved filter is listed", e);
            return Set.of();
        }
    }

    private void reloadSavedList() {
        savedList.removeAll();
        listEntries.clear();
        if (store == null) {
            return;
        }
        // the special entries first, as in the legacy combo (FilterManager.updateFilter)
        for (ComboFilters.Entry entry : ComboFilters.Entry.values()) {
            savedList.add(entry.label());
            listEntries.add(entry);
        }
        for (String name : store.getAll().keySet()) {
            // the filters of the face features the case lacks, left out as the legacy combo does (task T192)
            if (skippedFilters.contains(name)) {
                continue;
            }
            savedList.add(SavedFiltersStore.localizedName(name));
            listEntries.add(name);
        }
    }

    /** The selected row: a {@link ComboFilters.Entry}, the raw name of a saved filter, or {@code null}. */
    private Object selectedEntry() {
        int index = savedList.getSelectionIndex();
        return index >= 0 && index < listEntries.size() ? listEntries.get(index) : null;
    }

    private String selectedRawName() {
        return selectedEntry() instanceof String raw ? raw : null;
    }

    /**
     * The saved filters take the focus when the part is activated, as by
     * "Manage filters" of the results context menu (task T153, inventory
     * FI-02), which opens the legacy dialog of the saved filters
     * ({@code FilterManager}), the list of this panel.
     */
    @Focus
    public void setFocus() {
        if (savedList != null && !savedList.isDisposed()) {
            savedList.setFocus();
        }
    }

    private void showSelectedExpression() {
        Object selected = selectedEntry();
        if (selected instanceof ComboFilters.Entry) {
            // a special entry of the combo has no expression
            expressionText.setText("");
            return;
        }
        if (selected instanceof String raw && store != null) {
            String expression = store.getExpression(raw);
            expressionText.setText(expression != null ? expression : "");
        }
    }

    private void applySavedFilter() {
        CaseSession session = sessionManager.getSession();
        String expression = expressionText.getText();
        if (session == null) {
            return;
        }
        // the panel's own changes of the slots of the combo: the list keeps its choice (task T260)
        if (selectedEntry() instanceof ComboFilters.Entry entry) {
            // a special entry of the combo replaces the saved filter (task T112)
            comboClears.own(() -> ComboFilters.apply(filterState, entry));
            SearchJobs.refresh(searchService);
            return;
        }
        if (expression.isBlank()) {
            // no special entry and no expression: the legacy [No filter] of the combo
            comboClears.own(() -> {
                filterState.clear(FilterStateService.SAVED_FILTER);
                ComboFilters.apply(filterState, null);
            });
            SearchJobs.refresh(searchService);
            return;
        }
        try {
            Query query = new QueryBuilder(session.getSource()).getQuery(expression);
            String raw = selectedRawName();
            // the saved filter replaces the special entry of the combo (task T112)
            comboClears.own(() -> {
                ComboFilters.apply(filterState, null);
                filterState.setQueryFilter(FilterStateService.SAVED_FILTER, query,
                        raw != null ? SavedFiltersStore.localizedName(raw) : expression);
            });
            SearchJobs.refresh(searchService);
        } catch (Exception e) {
            MessageDialog.openError(savedList.getShell(), Messages.getString("UISearcher.Error.Title"),
                    Messages.getString("UISearcher.Error.Msg") + " " + e.getMessage());
        }
    }

    /**
     * The filter of the combo was cleared by "Clear" of every filter or by the
     * list of the applied filters (task T260; legacy
     * {@code FilterManager.clearFilter}, which puts the combo back on its
     * first entry, {@code [No filter]}, without listing again): no row of the
     * list is chosen and the expression is empty, the {@code [No filter]} of
     * "Update"; nothing lists again (the clear lists). UI thread.
     */
    private void emptySavedChoice() {
        if (savedList == null || savedList.isDisposed()) {
            return;
        }
        savedList.deselectAll();
        expressionText.setText(""); //$NON-NLS-1$
    }

    /**
     * "New" (legacy {@code FilterManager.actionPerformed}, {@code :295-303}):
     * asks the name, with the name of the selected saved filter to start
     * from, and saves the expression under it; a blank name, or the name of a
     * saved filter the list shows, saves nothing.
     */
    private void newFilter() {
        String raw = selectedRawName();
        InputDialog dialog = new InputDialog(savedList.getShell(), Messages.getString("FilterManager.Title"),
                Messages.getString("FilterManager.NewName"), raw != null ? SavedFiltersStore.localizedName(raw) : "",
                null);
        if (dialog.open() == Window.OK && store != null) {
            String name = dialog.getValue();
            if (name != null && !(name = name.trim()).isEmpty() && !listsSavedFilter(name)) {
                store.put(name, expressionText.getText());
                reloadSavedList();
            }
        }
    }

    /**
     * Whether a saved filter shows as {@code label} (legacy
     * {@code listModel.contains}): the list of the legacy dialog has every
     * saved filter, those this list leaves out too (task T192).
     */
    private boolean listsSavedFilter(String label) {
        for (String name : store.getAll().keySet()) {
            if (SavedFiltersStore.localizedName(name).equals(label)) {
                return true;
            }
        }
        return false;
    }

    /**
     * "Save" (legacy {@code FilterManager.java:306-308}): the expression of the
     * field becomes the expression of the selected saved filter, kept in the
     * file of the saved filters; the filter stays selected.
     */
    private void saveFilter() {
        String raw = selectedRawName();
        if (raw == null || store == null) {
            return;
        }
        store.put(raw, expressionText.getText());
        reloadSavedList();
        int row = listEntries.indexOf(raw);
        if (row >= 0) {
            savedList.select(row);
            savedList.showSelection();
        }
    }

    private void deleteFilter() {
        String raw = selectedRawName();
        if (raw != null && store != null) {
            store.remove(raw);
            reloadSavedList();
            expressionText.setText("");
        }
    }

    // --- combined tree actions ---

    private FilterTreeNode selectedGroupOrRoot() {
        Object selected = combinedViewer.getStructuredSelection().getFirstElement();
        if (selected instanceof FilterTreeNode node && node.isGroup()) {
            return node;
        }
        return combinedRoot;
    }

    private void addGroup(FilterTreeNode.Operand operand) {
        selectedGroupOrRoot().add(FilterTreeNode.group(operand));
        combinedViewer.refresh();
        combinedViewer.expandAll();
    }

    /**
     * Adds the entry selected on the list as a leaf: a saved filter as a query
     * filter, a special entry of the combo as its result-set filter (the
     * legacy combo lists its selected entry among the filters that go into
     * the combined tree, {@code ComboFilterer.getDefinedFilters}).
     */
    private void addSavedFilterLeaf() {
        CaseSession session = sessionManager.getSession();
        if (session != null && selectedEntry() instanceof ComboFilters.Entry entry) {
            IResultSetFilter filter = entry.filter();
            selectedGroupOrRoot().add(FilterTreeNode.leaf(filter, entry.label()));
            combinedViewer.refresh();
            combinedViewer.expandAll();
            return;
        }
        String raw = selectedRawName();
        if (session == null || raw == null || store == null) {
            return;
        }
        try {
            Query query = new QueryBuilder(session.getSource()).getQuery(store.getExpression(raw));
            IQueryFilter filter = new IQueryFilter() {
                @Override
                public Query getQuery() {
                    return query;
                }

                @Override
                public String toString() {
                    return SavedFiltersStore.localizedName(raw);
                }
            };
            selectedGroupOrRoot().add(FilterTreeNode.leaf(filter, SavedFiltersStore.localizedName(raw)));
            combinedViewer.refresh();
            combinedViewer.expandAll();
        } catch (Exception e) {
            LOGGER.warn("Could not parse saved filter {}", raw, e);
            MessageDialog.openError(savedList.getShell(), Messages.getString("UISearcher.Error.Title"),
                    Messages.getString("FiltersPanel.addQueryFilterError"));
        }
    }

    private void toggleNegated() {
        Object selected = combinedViewer.getStructuredSelection().getFirstElement();
        if (selected instanceof FilterTreeNode node && node != combinedRoot) {
            node.setNegated(!node.isNegated());
            combinedViewer.refresh();
        }
    }

    private void removeNode() {
        Object selected = combinedViewer.getStructuredSelection().getFirstElement();
        if (selected instanceof FilterTreeNode node && node != combinedRoot && node.getParent() != null) {
            node.getParent().remove(node);
            combinedViewer.refresh();
        }
    }

    private void applyCombinedTree() {
        filterState.setCombinedTree(combinedRoot.isEmpty() ? null : combinedRoot);
        SearchJobs.refresh(searchService);
    }

    // --- toggles / global clear ---

    private void toggleDuplicates() {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            duplicatesToggle.setSelection(false);
            return;
        }
        if (duplicatesToggle.getSelection()) {
            filterState.setResultSetFilter(FilterStateService.DUPLICATES,
                    SimilarityFilters.duplicates(session.getSource()),
                    Messages.getString("App.FilterDuplicates"));
        } else {
            filterState.clear(FilterStateService.DUPLICATES);
        }
        SearchJobs.refresh(searchService);
    }

    /**
     * "Clear all filters": every filter goes, and so does the timeline view of
     * the results table (task T153, inventory TB-08; legacy
     * {@code TimelineListener.clearFilter}, {@code TimelineListener.java:41-44},
     * a filterer of the clear-all after the similarity filterers,
     * {@code App.java:852-859}), whose sort keys come back as when it is
     * toggled off; then one listing, as before, the toggle of the table
     * following the mode of the service.
     */
    private void clearAll() {
        combinedRoot = FilterTreeNode.group(FilterTreeNode.Operand.OR);
        combinedViewer.setInput(new Object[] { combinedRoot });
        duplicatesToggle.setSelection(false);
        filterState.clearAll();
        // no listing of its own: the refresh below lists without the view (T153)
        searchService.clearTimelineView();
        SearchJobs.refresh(searchService);
    }

    /**
     * A change of the filters or of the timeline view of the results table,
     * on the thread that made it: the list of the applied filters and "Clear"
     * follow on the UI thread, once for the changes made until then.
     */
    private void activeFiltersChanged() {
        if (showScheduled.compareAndSet(false, true)) {
            uiSync.asyncExec(() -> {
                showScheduled.set(false);
                showActiveFilters();
            });
        }
    }

    /**
     * The list of the applied filters shows the filters of the moment (task
     * T235; the label of the active filters of task T031 before), the
     * duplicates box follows its slot and "Clear" says their number (task
     * T227), read when this runs: at the creation of the part (task T233) and
     * after each change of the filters, of the timeline view and of the
     * listing. UI thread.
     */
    private void showActiveFilters() {
        if (appliedFilters == null || appliedFilters.getTree().isDisposed()) {
            return;
        }
        boolean timelineView = searchService.isTimelineView();
        ResultSet listed = searchService.getCurrent();
        appliedFilters.show(AppliedFilters.of(filterState, listed == null ? null : listed.queryText(), timelineView));
        // the list may take the duplicates filter out (T235)
        duplicatesToggle.setSelection(filterState.getActiveFilters().containsKey(FilterStateService.DUPLICATES));
        showClearAll(filterState.getNumFilters(timelineView));
    }

    // --- the list of the applied filters (task T235) ---

    /**
     * Takes the filters of {@code filterer} out and lists again, as the legacy
     * check box of the list and "Clear filters" of its menu do
     * ({@code CheckBoxTreeCellRenderer.java:84-90}, {@code FiltererMenu.java:43-57}):
     * its slots; the search of the bar, whose field empties, by listing the
     * case without a query; the timeline view of the results table, turned
     * off. UI thread.
     */
    private void clearFilterer(Filterer filterer) {
        switch (filterer.kind()) {
            case SEARCH:
                // legacy SearchFilterer.clearFilter: the field empties, then the listing without a query
                eventBroker.send(SearchBarPart.CLEAR_QUERY_TOPIC, Boolean.TRUE);
                SearchJobs.search(searchService, ""); //$NON-NLS-1$
                break;
            case TIMELINE_VIEW:
                // legacy TimelineListener.clearFilter: the view off, which lists again
                SearchJobs.setTimelineView(searchService, false);
                break;
            default:
                if (AppliedFilters.clear(filterer, filterState)) {
                    SearchJobs.refresh(searchService);
                }
                break;
        }
    }

    /** What the menu of a node of the list does (task T235). */
    private FiltererMenu.Actions menuActions() {
        return new FiltererMenu.Actions() {
            @Override
            public void clear(Filterer filterer) {
                clearFilterer(filterer);
            }

            @Override
            public void goTo(Filter filter) {
                goToItem(filter);
            }

            @Override
            public void threshold(Filter filter, int threshold) {
                applyThreshold(filter, threshold);
            }
        };
    }

    /**
     * Highlights in the results views the item {@code filter} references, at
     * its row of the listing, as the legacy {@code FiltererMenu.gotoItem}
     * selects its row of the table ({@code FiltererMenu.java:59-77}): the
     * viewers show it, and the table and the gallery select its row and
     * scroll to it. An item that is not listed shows the legacy message
     * ({@code FiltererMenu.ItemNotInRS}). UI thread.
     */
    private void goToItem(Filter filter) {
        IItemId target = filter.item();
        ResultSet listed = searchService.getCurrent();
        if (target == null || appliedFilters.getTree().isDisposed()) {
            return;
        }
        int row = listed == null ? -1 : rowOf(listed.result(), target);
        if (row < 0) {
            MessageDialog.openInformation(appliedFilters.getTree().getShell(),
                    Messages.getString("FiltererMenu.goToItem"), Messages.getString("FiltererMenu.ItemNotInRS"));
            return;
        }
        ItemId item = new ItemId(target.getSourceId(), target.getId());
        SelectionContext selection = new SelectionContext(item, java.util.List.of(item), part.getElementId());
        // the viewers show the item, and the results views select its row
        application.getContext().set(UiEventTopics.SELECTION_KEY, selection);
        ResultSelectionLink.selected(goToSource, listed.generation(), new int[] { row }, row, selection);
    }

    /** The row of {@code target} in {@code result}, or -1 (legacy {@code FiltererMenu.gotoItem}). */
    private static int rowOf(MultiSearchResult result, IItemId target) {
        for (int i = 0; i < result.getLength(); i++) {
            IItemId item = result.getItem(i);
            if (item.getSourceId() == target.getSourceId() && item.getId() == target.getId()) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Applies the threshold the menu of {@code filter} closed with and lists
     * again, as the legacy menu lists again when it hides after its slider
     * moved ({@code FiltererMenu.setVisible}, {@code SliderMenuItem}): the
     * minimum score of the similar faces searches, which their filter reads
     * whenever it filters; the percentage of the similar documents search,
     * whose query is made again in a Job. UI thread.
     */
    private void applyThreshold(Filter filter, int threshold) {
        if (appliedFilters.getTree().isDisposed()) {
            return;
        }
        if (FilterStateService.SIMILAR_FACES.equals(filter.slot())) {
            SimilarityFilters.setFacesMinScore(threshold);
            SearchJobs.refresh(searchService);
        } else if (FilterStateService.SIMILAR_DOCUMENT.equals(filter.slot())) {
            Job job = Job.create(Messages.getString("SearchBar.Searching"), (IProgressMonitor monitor) -> {
                CaseSession session = sessionManager.getSession();
                if (session == null) {
                    return Status.CANCEL_STATUS;
                }
                try {
                    if (!SimilarityFilters.setSimilarDocumentPercent(filterState, session.getSource(), threshold)) {
                        LOGGER.info("Similar documents search not made again with {}%: no search or no query",
                                threshold);
                        return Status.OK_STATUS;
                    }
                    searchService.refresh();
                    return Status.OK_STATUS;
                } catch (SessionClosedException e) {
                    LOGGER.debug("Similar documents threshold not applied: {}", e.getMessage());
                    return Status.CANCEL_STATUS;
                } catch (RuntimeException e) {
                    LOGGER.error("Applying the threshold of the similar documents search failed", e);
                    return Status.error(e.getMessage(), e);
                }
            });
            job.setUser(false);
            job.schedule();
        }
    }

    /**
     * "Clear" as the legacy {@code ClearFilterButton.setNumberOfFilters}
     * ({@code ClearFilterButton.java:20-21,39-53}; task T227, inventory FI-12):
     * "Clear Filter" with one filter, "Clear Filters" with more, and out of
     * the layout without a filter, as the controls of the similarity filters
     * beside it. The legacy button turns red with more than one filter; the
     * native push button of SWT paints no background on Windows (inventory
     * divergence DV-119). UI thread.
     */
    private void showClearAll(int filters) {
        boolean shown = filters > 0;
        if (shown) {
            clearAllButton.setText(Messages.getString(filters == 1 ? "App.ClearFilter" : "App.ClearFilters"));
        }
        ((GridData) clearAllButton.getLayoutData()).exclude = !shown;
        clearAllButton.setVisible(shown);
        clearAllButton.requestLayout();
    }

    /**
     * The controls of the similarity filters follow their slots (task T199):
     * on every change of the filters, from the thread that changed them.
     */
    private void followSimilarityFilters() {
        similarImagesControl.follow();
        similarFacesControl.follow();
    }

    /**
     * A click on the control of a similarity filter takes out only that
     * filter and lists again (task T199; legacy
     * {@code SimilarImagesFilterActions.clear(true)}).
     */
    private void clearSimilarity(String slot) {
        SimilarityActions.clearSimilarity(slot, filterState, searchService);
    }

    @PreDestroy
    public void dispose() {
        // T195: no event reaches the part any more
        if (subscriptions != null) {
            subscriptions.close();
        }
        // T260: nor a clear of the filter of the combo
        if (comboClears != null) {
            comboClears.close();
        }
        if (unsubscribe != null) {
            unsubscribe.run();
        }
        if (unsubscribeSimilarity != null) {
            unsubscribeSimilarity.run();
        }
        if (unsubscribeTimelineView != null) {
            unsubscribeTimelineView.run();
        }
    }

    private void onCaseOpened(Object payload) {
        uiSync.asyncExec(() -> {
            if (savedList != null && !savedList.isDisposed()) {
                loadStore();
                showActiveFilters();
            }
        });
    }

    private void onCaseClosed(Object payload) {
        uiSync.asyncExec(() -> {
            if (savedList != null && !savedList.isDisposed()) {
                store = null;
                skippedFilters = Set.of();
                savedList.removeAll();
                listEntries.clear();
                expressionText.setText("");
                duplicatesToggle.setSelection(false);
                combinedRoot = FilterTreeNode.group(FilterTreeNode.Operand.OR);
                combinedViewer.setInput(new Object[] { combinedRoot });
                showActiveFilters();
            }
        });
    }

    private static class CombinedContentProvider implements ITreeContentProvider {

        @Override
        public Object[] getElements(Object input) {
            return input instanceof Object[] elements ? elements : new Object[0];
        }

        @Override
        public Object[] getChildren(Object parent) {
            return ((FilterTreeNode) parent).getChildren().toArray();
        }

        @Override
        public Object getParent(Object element) {
            return ((FilterTreeNode) element).getParent();
        }

        @Override
        public boolean hasChildren(Object element) {
            return !((FilterTreeNode) element).getChildren().isEmpty();
        }
    }
}
