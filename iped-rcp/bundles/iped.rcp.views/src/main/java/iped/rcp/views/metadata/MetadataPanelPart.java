package iped.rcp.views.metadata;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.services.events.IEventBroker;
import org.eclipse.e4.ui.di.UISynchronize;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.search.MultiSearchResult;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.UiEventSubscriptions;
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
import iped.rcp.views.common.FilterClearWatch;
import iped.rcp.views.common.SelectAllKey;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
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
 * {@code ord}), without filtering until "Filter" (DV-46, DV-64). A "Filter"
 * requested while the count lists the case again stays in the table, and the
 * count is abandoned: the panel keeps the values the filter was chosen from
 * (task T194).
 *
 * <p>
 * The two filter fields and the copy button of the legacy panel (task T176,
 * inventory MD-08..MD-10): the property filter lists, on every change of its
 * text, the properties of the group that contain it, ignoring case
 * ({@link Group#facetLabels(String)}), without counting; the value filter
 * keeps, on Enter, the counted values whose text contains it, ignoring case,
 * without counting them again ({@link FacetValues#filterOf}), and every count
 * applies its text as it is when the count ends; the copy button puts the
 * text of the listed values on the clipboard, one per line, in the order of
 * the list ({@link FacetValues#clipboardText()}). The value filter and the
 * copy, action events of the legacy panel, clear its flag
 * ({@link FacetRecount#otherAction()}); the property filter leaves it.
 *
 * <p>
 * "Filter" applies the chosen values. Filtering by values of a field of
 * literal values (regex matches, named entities, YARA matched strings) also
 * highlights them in the content viewers (Text, Hits, Hex), besides the terms
 * of the query (task T096, inventory MD-05, {@link FacetHighlight}). "Clear"
 * removes the filter and its highlight and, as the legacy reset, empties the
 * panel: no group, property or value, sort by count, linear scale and empty
 * filter fields.
 *
 * <p>
 * "Clear" of the filters panel, which clears every filter, empties the list of
 * values and its selection, with or without a facet filter, as the legacy
 * "clear all filters" button has the panel clear itself (task T193,
 * inventory MD-11; {@code MetadataPanel.clearFilter}): the group, the
 * property, the sort, the scale and the filter fields stay, and so do the
 * values counted ({@link FacetValues#cleared()}), which another sort or the
 * value filter list again, as in the legacy panel; the next count lists the
 * values anew. The box and "Clear filters" of the panel in the list of the
 * applied filters, which clear only the facet filter, empty the list the same
 * way, as the legacy {@code clearFilter} they call (task T260, inventory
 * FI-15; {@link FilterClearWatch}); the facet filter the panel takes out
 * itself — "Clear" of the panel, the suspension of a recount — leaves the list
 * to the panel.
 */
public class MetadataPanelPart {

    /** SWTBot widget ids. */
    public static final String GROUP_WIDGET_ID = "iped.rcp.views.metadata.group";
    public static final String FIELD_WIDGET_ID = "iped.rcp.views.metadata.field";
    public static final String UPDATE_WIDGET_ID = "iped.rcp.views.metadata.update";
    public static final String PROPERTY_FILTER_WIDGET_ID = "iped.rcp.views.metadata.propertyFilter";
    public static final String VALUE_FILTER_WIDGET_ID = "iped.rcp.views.metadata.valueFilter";
    public static final String SORT_WIDGET_ID = "iped.rcp.views.metadata.sort";
    public static final String SCALE_WIDGET_ID = "iped.rcp.views.metadata.scale";
    public static final String COPY_WIDGET_ID = "iped.rcp.views.metadata.copy";
    public static final String VALUES_WIDGET_ID = "iped.rcp.views.metadata.values";
    public static final String FILTER_WIDGET_ID = "iped.rcp.views.metadata.filter";
    public static final String CLEAR_WIDGET_ID = "iped.rcp.views.metadata.clear";

    /** Visible items of the group combo (legacy maximum row count). */
    private static final int GROUP_ROWS = 15;

    /** Visible items of the property combo (legacy maximum row count). */
    private static final int PROPERTY_ROWS = 30;

    /** Arrow of the hint of the property filter, pointing to the property combo (legacy {@code 0x2191}). */
    private static final char UP_ARROW = '\u2191';

    /** Arrow of the hint of the value filter, pointing to the values (legacy {@code 0x2193}). */
    private static final char DOWN_ARROW = '\u2193';

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataPanelPart.class);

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

    /** The topics of the panel (task T195); closed when the part goes. */
    private UiEventSubscriptions subscriptions;

    /**
     * Empties the list of values when the facet filter, or every filter, is
     * cleared (tasks T193 and T260); closed when the part goes.
     */
    private FilterClearWatch clears;

    private Combo groupCombo;
    private Combo fieldCombo;
    private Button updateButton;
    private Text propertyFilter;
    private Text valueFilter;
    private Combo sortCombo;
    private Label scaleLabel;
    private Combo scaleCombo;
    private Button copyButton;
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

    /** Number of the latest value filter (Enter): a filter shows its values only while it is the latest. */
    private final AtomicLong filterRequests = new AtomicLong();

    /**
     * Text of the value filter, kept up to date on every change: a count
     * applies the text it has when the count ends, as the legacy count reads
     * the field then ({@code MetadataPanel.countValues}).
     */
    private volatile String valueFilterText = ""; //$NON-NLS-1$

    /** Set while the panel empties the filter fields itself: the property filter lists nothing then. */
    private boolean resettingFilters;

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

        // the two filter fields side by side, under the combos as in the legacy panel
        Label filterLabel = new Label(area, SWT.NONE);
        filterLabel.setText(Messages.getString("MetadataPanel.Filter"));
        Composite filters = new Composite(area, SWT.NONE);
        filters.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
        GridLayout filtersLayout = new GridLayout(2, true);
        filtersLayout.marginWidth = 0;
        filtersLayout.marginHeight = 0;
        filters.setLayout(filtersLayout);

        propertyFilter = new Text(filters, SWT.SINGLE | SWT.BORDER);
        propertyFilter.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        propertyFilter.setMessage("[" + Messages.getString("MetadataPanel.FilterProps") + "] " + UP_ARROW); //$NON-NLS-1$ //$NON-NLS-3$
        propertyFilter.setData(SearchBarPart.SWTBOT_KEY, PROPERTY_FILTER_WIDGET_ID);
        propertyFilter.addListener(SWT.Modify, event -> filterProperties());

        valueFilter = new Text(filters, SWT.SINGLE | SWT.BORDER);
        valueFilter.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        valueFilter.setMessage("[" + Messages.getString("MetadataPanel.FilterValues") + "] " + DOWN_ARROW); //$NON-NLS-1$ //$NON-NLS-3$
        valueFilter.setData(SearchBarPart.SWTBOT_KEY, VALUE_FILTER_WIDGET_ID);
        valueFilter.addListener(SWT.Modify, event -> valueFilterText = valueFilter.getText());
        valueFilter.addListener(SWT.DefaultSelection, event -> filterValues());

        // sort, scale and copy, right-aligned under the filters as in the legacy panel
        Composite options = new Composite(area, SWT.NONE);
        options.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, false, 3, 1));
        GridLayout optionsLayout = new GridLayout(5, false);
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

        copyButton = new Button(options, SWT.PUSH);
        copyButton.setText(Messages.getString("MetadataPanel.CopyClipboard"));
        copyButton.setData(SearchBarPart.SWTBOT_KEY, COPY_WIDGET_ID);
        copyButton.addListener(SWT.Selection, event -> copyValues());

        valuesTable = new Table(area, SWT.VIRTUAL | SWT.MULTI | SWT.BORDER | SWT.FULL_SELECTION);
        GridData tableData = new GridData(SWT.FILL, SWT.FILL, true, true, 3, 1);
        valuesTable.setLayoutData(tableData);
        valuesTable.setData(SearchBarPart.SWTBOT_KEY, VALUES_WIDGET_ID);
        valuesTable.addListener(SWT.SetData, this::fillRow);
        // Ctrl+A chooses every value, as in the legacy JList (review of the
        // wave 3 integration); the values are read when "Filter" is pressed
        valuesTable.addListener(SWT.KeyDown, event -> SelectAllKey.selectAll(event, valuesTable));

        Composite buttons = new Composite(area, SWT.NONE);
        buttons.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 3, 1));
        buttons.setLayout(new GridLayout(2, true));

        filterButton = new Button(buttons, SWT.PUSH);
        filterButton.setText(Messages.getString("RcpMetadata.Filter"));
        filterButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filterButton.setData(SearchBarPart.SWTBOT_KEY, FILTER_WIDGET_ID);
        filterButton.addListener(SWT.Selection, event -> applyFilter());

        clearButton = new Button(buttons, SWT.PUSH);
        clearButton.setText(Messages.getString("MetadataPanel.Clear"));
        clearButton.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        clearButton.setData(SearchBarPart.SWTBOT_KEY, CLEAR_WIDGET_ID);
        clearButton.addListener(SWT.Selection, event -> clearFilter());

        // T195: the topics through the broker (never @UIEventTopic, whose e4
        // supplier could fail the creation of the part while one of them was
        // being delivered), then the groups of the case of the moment
        subscriptions = new UiEventSubscriptions(eventBroker)
                .on(UiEventTopics.CASE_OPENED, Object.class, this::onCaseOpened)
                .on(UiEventTopics.CASE_RELOADED, Object.class, this::onCaseReloaded)
                .on(UiEventTopics.CASE_CLOSED, Object.class, this::onCaseClosed);
        // T193 and T260: the clear of all the filters and of the facet filter empty the list of values
        clears = new FilterClearWatch(filterState, parent.getDisplay(), this::emptyValues,
                FilterStateService.METADATA);
        loadGroups();
    }

    /** The part goes: no event nor clear of the filters reaches it any more (tasks T195, T193 and T260). */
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
     * Another text of the property filter (task T176, MD-08): lists the
     * properties of the chosen group again, as the legacy document listener
     * of the field does on every change the user makes; changes the panel
     * makes itself ("Clear") list nothing. Counts nothing and leaves the last
     * action of the panel as it is.
     */
    private void filterProperties() {
        if (!resettingFilters) {
            listProperties();
        }
    }

    /**
     * Lists the properties of the chosen group (legacy
     * {@code MetadataPanel.updateProps}) that pass the property filter
     * ({@link Group#facetLabels(String)}), without counting: the property
     * counted last stays chosen when the group lists it, else the first
     * property is shown; before the first count none is
     * ({@link FieldGroups#chosenFacetIndex}).
     */
    private void listProperties() {
        fieldCombo.removeAll();
        int index = groupCombo.getSelectionIndex();
        if (index < 0 || index >= groups.size()) {
            return;
        }
        List<String> labels = groups.get(index).facetLabels(propertyFilter.getText());
        fieldCombo.setItems(labels.toArray(String[]::new));
        int chosen = FieldGroups.chosenFacetIndex(labels, lastProperty);
        if (chosen >= 0) {
            fieldCombo.select(chosen);
        }
    }

    /**
     * Counts the values of the chosen property in a Job, with the chosen scale
     * and sort (legacy {@code MetadataPanel.populateList}/{@code countValues});
     * the scale is enabled only for numeric fields. The count reads the result
     * of the search without the facet filter of the panel: a facet filter
     * applied is removed and the case listed again without it, as the legacy
     * panel lists it with its own filter suspended (task T175,
     * {@link FacetRecount}). The values counted pass the value filter as its
     * text is when the count ends (task T176). Without a property the panel
     * shows no value.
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
        // the suspension of the facet filter is the panel's own clear: the values stay (task T260)
        FacetRecount.Request rows = clears.ownGet(() -> recount.start(trigger, filterState));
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
                // in a near-live session a reload replaces the source of the
                // count: the count keeps the terms of its values, so a "Filter"
                // made after two reloads still builds its filter (task T196)
                newAggregator.setKeepTerms(session.isInteractive());
                List<ValueCount> counts = newAggregator.countValues(countedField, result);
                // the category names are read here, by the thread that counted, and
                // the value filter applies the text it has now, as the legacy count
                FacetValues counted = FacetValues.counted(counts, newAggregator).filteredBy(valueFilterText)
                        .sortedBy(sort);
                uiSync.asyncExec(() -> showValues(request, newAggregator, countedField, counted));
                return Status.OK_STATUS;
            } catch (Exception e) {
                uiSync.asyncExec(() -> countEnded(request));
                if (e instanceof SessionClosedException || e instanceof CancellationException
                        || request != countRequests.get() || sessionManager.getSession() != session) {
                    // superseded by another count or, while it listed the case, by a
                    // newer listing such as a "Filter" (task T194), or the case closed
                    // or changed: the panel keeps its values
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
     * superseded it ({@link #listValues}).
     */
    private void showValues(long request, MetadataAggregator newAggregator, String field, FacetValues counted) {
        if (request != countRequests.get() || valuesTable == null || valuesTable.isDisposed()) {
            return;
        }
        aggregator = newAggregator;
        aggregatedField = field;
        // the sort may have changed while the values were counted
        listValues(counted.sortedBy(currentSort()));
        updateButton.setEnabled(true);
    }

    /**
     * Lists {@code newValues} as the legacy {@code updateList} does (task
     * T175): the values replace the listed ones, which leaves none chosen,
     * and unless the last action of the panel was "Update" the values equal
     * to the ones chosen before are chosen again
     * ({@link FacetRecount#restoredRows}), without filtering.
     */
    private void listValues(FacetValues newValues) {
        List<ValueCount> chosen = chosenValues();
        values = newValues;
        valuesTable.deselectAll();
        valuesTable.setItemCount(values.size());
        valuesTable.clearAll();
        if (recount.keepsSelection()) {
            valuesTable.select(FacetRecount.restoredRows(chosen, values.shown()));
        }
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
     * Enter in the value filter (task T176, MD-09; legacy
     * {@code MetadataPanel.filterResults}): keeps the counted values whose
     * text contains the text of the field, ignoring case, sorted as chosen,
     * without counting them again, so the counts stay the counted ones; an
     * empty text lists every counted value again. The text of every value is
     * read in a Job, as the legacy panel reads it in a thread of its own; the
     * values are then listed as after a count ({@link #listValues}), unless a
     * count or another filter replaced them meanwhile. As an action event of
     * the legacy panel, it clears the flag of the last action (task T175).
     */
    private void filterValues() {
        recount.otherAction();
        String text = valueFilter.getText();
        FacetValues base = values;
        long request = filterRequests.incrementAndGet();
        Job job = Job.create(Messages.getString("MetadataPanel.FilterValues"), (IProgressMonitor monitor) -> {
            FacetValues.ValueFilter filter = base.filterOf(text);
            uiSync.asyncExec(() -> showFiltered(request, filter));
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    /**
     * Lists the values {@code filter} keeps, from the counted values as they
     * are now (a sort may have reordered them meanwhile, as the legacy array
     * sorted in place), unless a later filter superseded it or a count or a
     * reset replaced the values.
     */
    private void showFiltered(long request, FacetValues.ValueFilter filter) {
        if (request != filterRequests.get() || valuesTable == null || valuesTable.isDisposed()
                || !values.accepts(filter)) {
            return;
        }
        listValues(values.filteredBy(filter).sortedBy(currentSort()));
    }

    /**
     * The copy button (task T176, MD-10; legacy
     * {@code MetadataPanel.copyResultsToClipboard}): puts the text of the
     * listed values on the clipboard, one per line, in the order of the list
     * ({@link FacetValues#clipboardText()}, read in a Job). As an action event
     * of the legacy panel, it clears the flag of the last action (task T175).
     */
    private void copyValues() {
        recount.otherAction();
        FacetValues listed = values;
        Job job = Job.create(Messages.getString("MetadataPanel.CopyClipboard"), (IProgressMonitor monitor) -> {
            String text = listed.clipboardText();
            uiSync.asyncExec(() -> toClipboard(text));
            return Status.OK_STATUS;
        });
        job.setUser(true);
        job.schedule();
    }

    /**
     * Puts {@code text} on the system clipboard. SWT puts no empty text there:
     * with no value listed the clipboard keeps what it had (the legacy panel
     * put an empty text; DV-65).
     */
    private void toClipboard(String text) {
        if (valuesTable == null || valuesTable.isDisposed()) {
            return;
        }
        if (text.isEmpty()) {
            LOGGER.debug("No facet value listed: nothing put on the clipboard");
            return;
        }
        Clipboard clipboard = new Clipboard(valuesTable.getDisplay());
        try {
            clipboard.setContents(new Object[] { text }, new Transfer[] { TextTransfer.getInstance() });
        } catch (SWTError | IllegalArgumentException e) {
            // another process holds the system clipboard (SWT already retried)
            LOGGER.warn("Could not put the listed facet values on the clipboard", e);
        } finally {
            clipboard.dispose();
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
     * viewers (task T096, {@link FacetHighlight}). The filter reads what the
     * values select now ({@link ValueCountFilter#of}), so it outlives the
     * near-live reloads of the case (task T156). In a near-live session the
     * count kept the terms of its values (task T196), so the values of a count
     * made before two reloads, whose source is closed by then, keep their
     * texts and still build their filter, which a run on the new source
     * rebuilds over it. Elsewhere the source of the count never changes; values
     * that could not be read (a session closed under the panel) leave the
     * filter as it is.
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
        // read lazily: only a literal-value field looks the values up
        FacetHighlight highlight = FacetHighlight.of(aggregatedField,
                () -> selected.stream().map(ValueCount::getVal).iterator());
        ValueCountFilter filter;
        try {
            filter = ValueCountFilter.of(aggregator, aggregatedField, selected, highlight);
        } catch (IOException | RuntimeException e) {
            LOGGER.info("The chosen values of {} could not be read, the facet filter is left as it is: {}",
                    aggregatedField, e.toString());
            return;
        }
        filterState.setResultSetFilter(FilterStateService.METADATA, filter, filterLabel(selected));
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

    /**
     * "Clear" of the filters panel (task T193, inventory MD-11; legacy
     * {@code MetadataPanel.clearFilter}, which the "clear all filters" button
     * calls with or without a facet filter), and the box and "Clear filters"
     * of the panel in the list of the applied filters, which clear only the
     * facet filter (task T260, inventory FI-15; the same legacy
     * {@code clearFilter}), told by the {@link FilterClearWatch}: the list of
     * values and its selection are emptied, without listing again (the clear
     * lists). The group, the property, the sort, the scale and the filter
     * fields stay, and so do the values counted, as the legacy arrays
     * ({@link FacetValues#cleared()}); the last action of the panel (task
     * T175) is left as it is, as the legacy {@code clearFilter} leaves it, and
     * a count in progress shows its values when it ends, as the legacy count
     * does. UI thread.
     */
    private void emptyValues() {
        if (valuesTable == null || valuesTable.isDisposed()) {
            return;
        }
        values = values.cleared();
        valuesTable.deselectAll();
        valuesTable.setItemCount(0);
        valuesTable.clearAll();
    }

    /** "Clear": removes the facet filter and resets the panel, as the legacy reset does. */
    private void clearFilter() {
        resetPanel();
        // the panel's own clear: the reset above already emptied it (task T260)
        clears.own(() -> filterState.clear(FilterStateService.METADATA));
        SearchJobs.refresh(searchService);
    }

    /**
     * The panel as the legacy {@code MetadataPanel.resetPanel} leaves it: no
     * group, property or value, sort by count, linear scale and empty filter
     * fields (task T176); a count or a value filter in progress no longer
     * shows its values. The scale stays disabled until a numeric field is
     * counted. As the action event of the legacy reset button, it makes the
     * next count choose the chosen values again (task T175).
     */
    private void resetPanel() {
        countRequests.incrementAndGet();
        filterRequests.incrementAndGet();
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
        // the legacy reset empties both fields; the property list is already empty
        resettingFilters = true;
        try {
            propertyFilter.setText(""); //$NON-NLS-1$
            valueFilter.setText(""); //$NON-NLS-1$
        } finally {
            resettingFilters = false;
        }
        valueFilterText = ""; //$NON-NLS-1$
    }

    private void onCaseOpened(Object payload) {
        uiSync.asyncExec(() -> {
            if (groupCombo != null && !groupCombo.isDisposed()) {
                loadGroups();
            }
        });
    }

    /**
     * Near-live reload (FR-029): fields first indexed by the commits since the
     * last load join their groups; the chosen group and property stay chosen,
     * and the property filter still applies.
     */
    private void onCaseReloaded(Object payload) {
        CaseSession session = sessionManager.getSession();
        if (groupCombo == null || groupCombo.isDisposed() || session == null) {
            return;
        }
        int group = groupCombo.getSelectionIndex();
        String property = fieldCombo.getText();
        groups = FieldGroups.of(session.getSource());
        if (group >= 0 && group < groups.size()) {
            List<String> labels = groups.get(group).facetLabels(propertyFilter.getText());
            fieldCombo.setItems(labels.toArray(String[]::new));
            int index = labels.indexOf(property);
            if (index >= 0) {
                fieldCombo.select(index);
            }
        }
    }

    private void onCaseClosed(Object payload) {
        uiSync.asyncExec(() -> {
            if (valuesTable != null && !valuesTable.isDisposed()) {
                resetPanel();
                groups = List.of();
                groupCombo.removeAll();
            }
        });
    }
}
