package iped.rcp.views.metadata;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.ui.di.UIEventTopic;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.search.MultiSearchResult;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FacetHighlight;
import iped.rcp.core.metadata.FacetRecount;
import iped.rcp.core.metadata.FacetScale;
import iped.rcp.core.metadata.FacetSort;
import iped.rcp.core.metadata.FacetValues;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionClosedException;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchJobs;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

/**
 * Metadata facets part (task T030, FR-010/MD-01..03): per-field value/range
 * aggregation over the ACTIVE result (legacy {@code MetadataPanel} via the
 * ported {@link MetadataAggregator}) with multi-selection filtering
 * ({@link ValueCountFilter} on the {@code metadata} slot).
 *
 * <p>
 * Laid out as the legacy panel (task T109, MD-06): a combo with the legacy
 * groups of the case fields ({@link FieldGroups}) and a combo with the
 * properties of the chosen group ({@link Group#facetLabels()}), then the
 * sort of the values ({@link FacetSort}: by count or alphanumeric) and the
 * scale of numeric fields ({@link FacetScale}: no ranges, linear or
 * logarithmic), enabled only for numeric fields, above the virtual table of
 * values. As in the legacy panel, choosing a property counts its values,
 * "Update" counts them again, another scale counts them again, and another
 * sort sorts the values again without counting, keeping the chosen values
 * chosen ({@link FacetValues}). Choosing a group counts nothing: it lists the
 * properties of the group, with the property counted last chosen when the
 * group lists it (else the first one, or none before the first count). Counts
 * run in a Job, and only the latest one shows its values.
 *
 * <p>
 * A count reads the result of the search with the other filters, without the
 * facet filter of the panel, as the legacy panel recounts with its own filter
 * suspended (task T175, inventory MD-07, {@link FacetRecount}): a count
 * started with the facet filter applied removes it and lists the case again
 * without it, and the table shows that listing. After the count, "Update"
 * leaves the values unchosen; another property, and another scale unless the
 * last action of the panel was "Update", choose again the values equal to
 * the chosen ones, compared as the legacy panel compares them (by their
 * {@code ord}), without filtering until "Filter" (DV-46, DV-64).
 *
 * <p>
 * "Filter" applies the chosen values. Filtering by values of a field of
 * literal values (regex matches, named entities, YARA matched strings) also
 * highlights them in the content viewers (Text, Hits, Hex), besides the terms
 * of the query (task T096, inventory MD-05, {@link FacetHighlight}). "Clear"
 * removes the filter and its highlight and, as the legacy reset, empties the
 * panel: no group, property or value, sort by count and linear scale.
 */
public class MetadataPanelPart {

    /** SWTBot widget ids. */
    public static final String GROUP_WIDGET_ID = "iped.rcp.views.metadata.group";
    public static final String FIELD_WIDGET_ID = "iped.rcp.views.metadata.field";
    public static final String UPDATE_WIDGET_ID = "iped.rcp.views.metadata.update";
    public static final String SORT_WIDGET_ID = "iped.rcp.views.metadata.sort";
    public static final String SCALE_WIDGET_ID = "iped.rcp.views.metadata.scale";
    public static final String VALUES_WIDGET_ID = "iped.rcp.views.metadata.values";
    public static final String FILTER_WIDGET_ID = "iped.rcp.views.metadata.filter";
    public static final String CLEAR_WIDGET_ID = "iped.rcp.views.metadata.clear";

    /** Visible items of the group combo (legacy maximum row count). */
    private static final int GROUP_ROWS = 15;

    /** Visible items of the property combo (legacy maximum row count). */
    private static final int PROPERTY_ROWS = 30;

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataPanelPart.class);

    @Inject
    private FilterStateService filterState;

    @Inject
    private SearchService searchService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private UISynchronize uiSync;

    private Combo groupCombo;
    private Combo fieldCombo;
    private Button updateButton;
    private Combo sortCombo;
    private Label scaleLabel;
    private Combo scaleCombo;
    private Table valuesTable;
    private Button filterButton;
    private Button clearButton;

    /** Field groups of the open case, one per item of the group combo. */
    private List<Group> groups = List.of();

    /** Property counted last (legacy {@code lastPropSel}), chosen again in the groups that list it. */
    private String lastProperty;

    /** Scale of the last count request: choosing it again counts nothing. */
    private FacetScale scale = FacetScale.LINEAR;

    private MetadataAggregator aggregator;
    private String aggregatedField;
    private FacetValues values = FacetValues.EMPTY;

    /** Number of the latest count request: a count shows its values only while it is the latest. */
    private final AtomicLong countRequests = new AtomicLong();
    private Job countJob;

    /** The last action of the panel and the suspension of its facet filter (task T175). */
    private final FacetRecount recount = new FacetRecount();

    @PostConstruct
    public void createComposite(Composite parent) {
        Composite area = new Composite(parent, SWT.NONE);
        area.setLayout(new GridLayout(3, false));

        Label groupLabel = new Label(area, SWT.NONE);
        groupLabel.setText(Messages.getString("MetadataPanel.Group"));

        groupCombo = new Combo(area, SWT.DROP_DOWN | SWT.READ_ONLY);
        groupCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        groupCombo.setVisibleItemCount(GROUP_ROWS);
        groupCombo.setData(SearchBarPart.SWTBOT_KEY, GROUP_WIDGET_ID);
        groupCombo.addListener(SWT.Selection, event -> chooseGroup());

        Label propertyLabel = new Label(area, SWT.NONE);
        propertyLabel.setText(Messages.getString("MetadataPanel.Property"));

        fieldCombo = new Combo(area, SWT.DROP_DOWN | SWT.READ_ONLY);
        fieldCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        fieldCombo.setVisibleItemCount(PROPERTY_ROWS);
        fieldCombo.setData(SearchBarPart.SWTBOT_KEY, FIELD_WIDGET_ID);
        fieldCombo.addListener(SWT.Selection, event -> countValues(FacetRecount.Trigger.PROPERTY));

        updateButton = new Button(area, SWT.PUSH);
        updateButton.setText(Messages.getString("MetadataPanel.Update"));
        updateButton.setData(SearchBarPart.SWTBOT_KEY, UPDATE_WIDGET_ID);
        updateButton.addListener(SWT.Selection, event -> countValues(FacetRecount.Trigger.UPDATE));

        // sort and scale, right-aligned under the combos as in the legacy panel
        Composite options = new Composite(area, SWT.NONE);
        options.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, false, 3, 1));
        GridLayout optionsLayout = new GridLayout(4, false);
        optionsLayout.marginWidth = 0;
        optionsLayout.marginHeight = 0;
        options.setLayout(optionsLayout);

        Label sortLabel = new Label(options, SWT.NONE);
        sortLabel.setText(Messages.getString("MetadataPanel.Sort"));
        sortCombo = new Combo(options, SWT.DROP_DOWN | SWT.READ_ONLY);
        for (FacetSort sort : FacetSort.values()) {
            sortCombo.add(sort.label());
        }
        sortCombo.setData(SearchBarPart.SWTBOT_KEY, SORT_WIDGET_ID);
        sortCombo.addListener(SWT.Selection, event -> sortValues());

        scaleLabel = new Label(options, SWT.NONE);
        scaleLabel.setText(Messages.getString("MetadataPanel.Scale"));
        scaleCombo = new Combo(options, SWT.DROP_DOWN | SWT.READ_ONLY);
        for (FacetScale option : FacetScale.values()) {
            scaleCombo.add(option.label());
        }
        scaleCombo.setData(SearchBarPart.SWTBOT_KEY, SCALE_WIDGET_ID);
        scaleCombo.addListener(SWT.Selection, event -> changeScale());

        valuesTable = new Table(area, SWT.VIRTUAL | SWT.MULTI | SWT.BORDER | SWT.FULL_SELECTION);
        GridData tableData = new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1);
        valuesTable.setLayoutData(tableData);
        valuesTable.setData(SearchBarPart.SWTBOT_KEY, VALUES_WIDGET_ID);
        valuesTable.addListener(SWT.SetData, this::fillRow);

        Composite buttons = new Composite(area, SWT.NONE);
        buttons.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
        buttons.setLayout(new GridLayout(2, true));

        filterButton = new Button(buttons, SWT.PUSH);
        filterButton.setText(Messages.getString("MetadataPanel.FilterValues"));
        filterButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filterButton.setData(SearchBarPart.SWTBOT_KEY, FILTER_WIDGET_ID);
        filterButton.addListener(SWT.Selection, event -> applyFilter());

        clearButton = new Button(buttons, SWT.PUSH);
        clearButton.setText(Messages.getString("MetadataPanel.Clear"));
        clearButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        clearButton.setData(SearchBarPart.SWTBOT_KEY, CLEAR_WIDGET_ID);
        clearButton.addListener(SWT.Selection, event -> clearFilter());

        loadGroups();
    }

    /**
     * The groups of the open case in the group combo, with the panel as the
     * legacy panel starts: no group chosen.
     */
    private void loadGroups() {
        resetPanel();
        groupCombo.removeAll();
        CaseSession session = sessionManager.getSession();
        // index metadata already in memory, as the columns dialog reads it
        groups = session == null ? List.of() : FieldGroups.of(session.getSource());
        for (Group group : groups) {
            groupCombo.add(group.label());
        }
    }

    /**
     * Another group: lists its properties without counting. As every action
     * of the legacy panel other than "Update", it makes the next count choose
     * again the values equal to the chosen ones (task T175).
     */
    private void chooseGroup() {
        recount.otherAction();
        listProperties();
    }

    /**
     * Lists the properties of the chosen group (legacy
     * {@code MetadataPanel.updateProps}) without counting: the property
     * counted last stays chosen when the group lists it, else the first
     * property is shown; before the first count none is.
     */
    private void listProperties() {
        fieldCombo.removeAll();
        int index = groupCombo.getSelectionIndex();
        if (index < 0 || index >= groups.size()) {
            return;
        }
        List<String> labels = groups.get(index).facetLabels();
        fieldCombo.setItems(labels.toArray(String[]::new));
        if (lastProperty != null && !labels.isEmpty()) {
            fieldCombo.select(Math.max(0, labels.indexOf(lastProperty)));
        }
    }

    /**
     * Counts the values of the chosen property in a Job, with the chosen scale
     * and sort (legacy {@code MetadataPanel.populateList}/{@code countValues});
     * the scale is enabled only for numeric fields. The count reads the result
     * of the search without the facet filter of the panel: a facet filter
     * applied is removed and the case listed again without it, as the legacy
     * panel lists it with its own filter suspended (task T175,
     * {@link FacetRecount}). Without a property the panel shows no value.
     */
    private void countValues(FacetRecount.Trigger trigger) {
        CaseSession session = sessionManager.getSession();
        if (session == null) {
            return;
        }
        long request = countRequests.incrementAndGet();
        if (countJob != null) {
            countJob.cancel();
        }
        FacetScale countScale = currentScale();
        scale = countScale;
        FacetRecount.Request rows = recount.start(trigger, filterState);
        String label = fieldCombo.getText();
        String field = null;
        if (!label.isBlank()) {
            lastProperty = label;
            setScaleEnabled(FacetScale.appliesTo(label));
            // the filter and its label take the index field, as the legacy filter
            // does; the fields of literal values that highlight have no localized
            // name, so the highlight sees the label the legacy panel checks
            field = FieldGroups.fieldOf(label);
        } else if (!rows.relist()) {
            showValues(request, null, null, FacetValues.EMPTY);
            return;
        }
        String countedField = field;
        FacetSort sort = currentSort();
        updateButton.setEnabled(false);
        Job job = Job.create(Messages.getString("MetadataPanel.Update"), (IProgressMonitor monitor) -> {
            try {
                MultiSearchResult result = recount.rows(rows, searchService, session.getSource());
                if (countedField == null) {
                    // no property: the case listed without the facet filter, and no value
                    uiSync.asyncExec(() -> showValues(request, null, null, FacetValues.EMPTY));
                    return Status.OK_STATUS;
                }
                MetadataAggregator newAggregator = new MetadataAggregator(session.getSource());
                countScale.applyTo(newAggregator);
                List<ValueCount> counts = newAggregator.countValues(countedField, result);
                // the category names are read here, by the thread that counted
                FacetValues counted = FacetValues.counted(counts, newAggregator).sortedBy(sort);
                uiSync.asyncExec(() -> showValues(request, newAggregator, countedField, counted));
                return Status.OK_STATUS;
            } catch (Exception e) {
                uiSync.asyncExec(() -> countEnded(request));
                if (e instanceof SessionClosedException || request != countRequests.get()
                        || sessionManager.getSession() != session) {
                    // superseded by another count, or the case closed or changed
                    LOGGER.debug("Metadata aggregation of field {} canceled", countedField, e);
                    return Status.CANCEL_STATUS;
                }
                LOGGER.error("Metadata aggregation failed for field {}", countedField, e);
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(true);
        countJob = job;
        job.schedule();
    }

    /**
     * Shows the values of count {@code request}, unless a later request
     * superseded it. As the legacy {@code updateList} (task T175): the values
     * replace the listed ones, which leaves none chosen, and unless the last
     * action of the panel was "Update" the values equal to the ones chosen
     * before are chosen again ({@link FacetRecount#restoredRows}), without
     * filtering.
     */
    private void showValues(long request, MetadataAggregator newAggregator, String field, FacetValues counted) {
        if (request != countRequests.get() || valuesTable == null || valuesTable.isDisposed()) {
            return;
        }
        List<ValueCount> chosen = chosenValues();
        aggregator = newAggregator;
        aggregatedField = field;
        // the sort may have changed while the values were counted
        values = counted.sortedBy(currentSort());
        valuesTable.deselectAll();
        valuesTable.setItemCount(values.size());
        valuesTable.clearAll();
        if (recount.keepsSelection()) {
            valuesTable.select(FacetRecount.restoredRows(chosen, values.shown()));
        }
        updateButton.setEnabled(true);
    }

    /**
     * The values of the selected rows, in the order the table lists them
     * (legacy {@code getSelectedValuesList}). They come from the model by row
     * index: the rows of the virtual table that were never painted hold no
     * data, so a selection made with Shift+click or Ctrl+A reaches them too.
     */
    private List<ValueCount> chosenValues() {
        int[] rows = valuesTable.getSelectionIndices();
        Arrays.sort(rows);
        List<ValueCount> shown = values.shown();
        List<ValueCount> chosen = new ArrayList<>(rows.length);
        for (int row : rows) {
            if (row < shown.size()) {
                chosen.add(shown.get(row));
            }
        }
        return chosen;
    }

    /** Count {@code request} ended without values: "Update" is available again if it was the latest. */
    private void countEnded(long request) {
        if (request == countRequests.get() && updateButton != null && !updateButton.isDisposed()) {
            updateButton.setEnabled(true);
        }
    }

    /**
     * Another sort sorts the values again without counting (legacy
     * {@code MetadataPanel.stateChanged} of the sort slider); the chosen values
     * stay chosen, as the legacy {@code updateList} keeps the selection.
     */
    private void sortValues() {
        FacetValues sorted = values.sortedBy(currentSort());
        if (sorted == values) {
            return;
        }
        Set<ValueCount> chosen = new HashSet<>(chosenValues());
        values = sorted;
        List<ValueCount> shown = values.shown();
        valuesTable.setItemCount(shown.size());
        valuesTable.clearAll();
        int[] rows = new int[chosen.size()];
        int count = 0;
        for (int row = 0; row < shown.size() && count < rows.length; row++) {
            if (chosen.contains(shown.get(row))) {
                rows[count++] = row;
            }
        }
        valuesTable.setSelection(Arrays.copyOf(rows, count));
    }

    /**
     * Another scale counts the values again (legacy
     * {@code MetadataPanel.stateChanged} of the scale slider), choosing them
     * again as the last action of the panel says (task T175).
     */
    private void changeScale() {
        if (currentScale() != scale) {
            countValues(FacetRecount.Trigger.SCALE);
        }
    }

    private FacetSort currentSort() {
        int index = sortCombo.getSelectionIndex();
        return index < 0 ? FacetSort.COUNT : FacetSort.values()[index];
    }

    private FacetScale currentScale() {
        int index = scaleCombo.getSelectionIndex();
        return index < 0 ? FacetScale.LINEAR : FacetScale.values()[index];
    }

    /** The scale and its label, enabled only for numeric fields (legacy {@code MetadataPanel.countValues}). */
    private void setScaleEnabled(boolean enabled) {
        scaleCombo.setEnabled(enabled);
        scaleLabel.setEnabled(enabled);
    }

    private void fillRow(Event event) {
        TableItem item = (TableItem) event.item;
        int row = event.index;
        List<ValueCount> shown = values.shown();
        if (row < shown.size()) {
            item.setText(shown.get(row).toString());
            item.setData(shown.get(row));
        }
    }

    /**
     * "Filter": keeps the items with the selected values
     * ({@link #chosenValues()}, in the order the table lists them). The values
     * of a facet of literal values also join the highlight of the content
     * viewers (task T096, {@link FacetHighlight}).
     */
    private void applyFilter() {
        if (aggregator == null || aggregatedField == null) {
            return;
        }
        List<ValueCount> selected = chosenValues();
        if (selected.isEmpty()) {
            clearFilter();
            return;
        }
        Set<Integer> ords = new LinkedHashSet<>();
        for (ValueCount value : selected) {
            ords.add(value.getOrd());
        }
        // read lazily: only a literal-value field looks the values up
        FacetHighlight highlight = FacetHighlight.of(aggregatedField,
                () -> selected.stream().map(ValueCount::getVal).iterator());
        filterState.setResultSetFilter(FilterStateService.METADATA,
                new ValueCountFilter(aggregator, aggregatedField, ords, highlight), filterLabel(selected));
        SearchJobs.refresh(searchService);
    }

    /**
     * Label of the filter in the filters panel: the field and the first
     * selected values, cut after about 50 characters as the legacy
     * {@code ValueCountQueryFilter.toString} cuts it (a selection can hold
     * thousands of values).
     */
    private String filterLabel(List<ValueCount> selected) {
        StringBuilder label = new StringBuilder(aggregatedField).append(':');
        for (ValueCount value : selected) {
            label.append(' ').append(value.getVal());
            if (label.length() > 50) {
                label.append(" (...)"); //$NON-NLS-1$
                break;
            }
        }
        return label.toString();
    }

    /** "Clear": removes the facet filter and resets the panel, as the legacy reset does. */
    private void clearFilter() {
        resetPanel();
        filterState.clear(FilterStateService.METADATA);
        SearchJobs.refresh(searchService);
    }

    /**
     * The panel as the legacy {@code MetadataPanel.resetPanel} leaves it: no
     * group, property or value, sort by count and linear scale; a count in
     * progress no longer shows its values. The scale stays disabled until a
     * numeric field is counted. As the action event of the legacy reset
     * button, it makes the next count choose the chosen values again (task
     * T175).
     */
    private void resetPanel() {
        countRequests.incrementAndGet();
        if (countJob != null) {
            countJob.cancel();
            countJob = null;
        }
        recount.reset();
        aggregator = null;
        aggregatedField = null;
        values = FacetValues.EMPTY;
        lastProperty = null;
        valuesTable.deselectAll();
        valuesTable.setItemCount(0);
        valuesTable.clearAll();
        fieldCombo.removeAll();
        groupCombo.deselectAll();
        sortCombo.select(FacetSort.COUNT.ordinal());
        scaleCombo.select(FacetScale.LINEAR.ordinal());
        scale = FacetScale.LINEAR;
        setScaleEnabled(false);
        updateButton.setEnabled(true);
    }

    @Inject
    @Optional
    public void onCaseOpened(@UIEventTopic(UiEventTopics.CASE_OPENED) Object payload) {
        uiSync.asyncExec(() -> {
            if (groupCombo != null && !groupCombo.isDisposed()) {
                loadGroups();
            }
        });
    }

    /**
     * Near-live reload (FR-029): fields first indexed by the commits since the
     * last load join their groups; the chosen group and property stay chosen.
     */
    @Inject
    @Optional
    public void onCaseReloaded(@UIEventTopic(UiEventTopics.CASE_RELOADED) Object payload) {
        CaseSession session = sessionManager.getSession();
        if (groupCombo == null || groupCombo.isDisposed() || session == null) {
            return;
        }
        int group = groupCombo.getSelectionIndex();
        String property = fieldCombo.getText();
        groups = FieldGroups.of(session.getSource());
        if (group >= 0 && group < groups.size()) {
            List<String> labels = groups.get(group).facetLabels();
            fieldCombo.setItems(labels.toArray(String[]::new));
            int index = labels.indexOf(property);
            if (index >= 0) {
                fieldCombo.select(index);
            }
        }
    }

    @Inject
    @Optional
    public void onCaseClosed(@UIEventTopic(UiEventTopics.CASE_CLOSED) Object payload) {
        uiSync.asyncExec(() -> {
            if (valuesTable != null && !valuesTable.isDisposed()) {
                resetPanel();
                groups = List.of();
                groupCombo.removeAll();
            }
        });
    }
}
