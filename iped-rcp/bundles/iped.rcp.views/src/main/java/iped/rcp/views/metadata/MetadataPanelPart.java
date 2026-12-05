package iped.rcp.views.metadata;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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

import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.localization.LocalizedProperties;
import iped.properties.BasicProps;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.CountComparator;
import iped.rcp.core.metadata.FacetHighlight;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultColumns;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.SearchJobs;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

/**
 * Metadata facets part (task T030, FR-010/MD-01..03): per-field value/range
 * aggregation over the ACTIVE result (legacy {@code MetadataPanel} via the
 * ported {@link MetadataAggregator}) with multi-selection filtering
 * ({@link ValueCountFilter} on the {@code metadata} slot). Counting runs in
 * a Job on demand ("Update", legacy discipline), values are listed in a
 * virtual table sorted by count.
 *
 * <p>
 * Filtering by values of a field of literal values (regex matches, named
 * entities, YARA matched strings) also highlights them in the content viewers
 * (Text, Hits, Hex), besides the terms of the query (task T096, inventory
 * MD-05, {@link FacetHighlight}); "Clear" removes that highlight with the
 * filter.
 */
public class MetadataPanelPart {

    /** SWTBot widget ids. */
    public static final String FIELD_WIDGET_ID = "iped.rcp.views.metadata.field";
    public static final String UPDATE_WIDGET_ID = "iped.rcp.views.metadata.update";
    public static final String VALUES_WIDGET_ID = "iped.rcp.views.metadata.values";
    public static final String FILTER_WIDGET_ID = "iped.rcp.views.metadata.filter";
    public static final String CLEAR_WIDGET_ID = "iped.rcp.views.metadata.clear";

    private static final Logger LOGGER = LoggerFactory.getLogger(MetadataPanelPart.class);

    @Inject
    private FilterStateService filterState;

    @Inject
    private SearchService searchService;

    @Inject
    private ICaseSessionManager sessionManager;

    @Inject
    private UISynchronize uiSync;

    private Combo fieldCombo;
    private Table valuesTable;
    private Button updateButton;
    private Button filterButton;
    private Button clearButton;

    private MetadataAggregator aggregator;
    private String aggregatedField;
    private List<ValueCount> values = new ArrayList<>();

    @PostConstruct
    public void createComposite(Composite parent) {
        Composite area = new Composite(parent, SWT.NONE);
        area.setLayout(new GridLayout(3, false));

        Label propertyLabel = new Label(area, SWT.NONE);
        propertyLabel.setText(Messages.getString("MetadataPanel.Property"));

        fieldCombo = new Combo(area, SWT.DROP_DOWN | SWT.READ_ONLY);
        fieldCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        fieldCombo.setData(SearchBarPart.SWTBOT_KEY, FIELD_WIDGET_ID);

        updateButton = new Button(area, SWT.PUSH);
        updateButton.setText(Messages.getString("MetadataPanel.Update"));
        updateButton.setData(SearchBarPart.SWTBOT_KEY, UPDATE_WIDGET_ID);
        updateButton.addListener(SWT.Selection, event -> updateCounts());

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

        loadFields();
    }

    private void loadFields() {
        fieldCombo.removeAll();
        if (sessionManager.getSession() == null) {
            return;
        }
        List<String> fields = new ArrayList<>();
        for (String field : ResultColumns.availableFields()) {
            if (!ResultColumns.SCORE.equals(field) && !ResultColumns.BOOKMARK.equals(field)) {
                fields.add(LocalizedProperties.getLocalizedField(field));
            }
        }
        for (String field : fields) {
            fieldCombo.add(field);
        }
        int defaultIndex = fields.indexOf(LocalizedProperties.getLocalizedField(BasicProps.CATEGORY));
        fieldCombo.select(Math.max(0, defaultIndex));
    }

    /** Aggregation over the active result, engine-side (Job). */
    private void updateCounts() {
        CaseSession session = sessionManager.getSession();
        String field = fieldCombo.getText();
        if (session == null || field.isBlank()) {
            return;
        }
        updateButton.setEnabled(false);
        Job job = Job.create(Messages.getString("MetadataPanel.Update"), (IProgressMonitor monitor) -> {
            try {
                MetadataAggregator newAggregator = new MetadataAggregator(session.getSource());
                ResultSet active = searchService.getCurrent();
                MultiSearchResult result = active != null ? active.result()
                        : new IPEDSearcher(session.getSource(), "").multiSearch();
                List<ValueCount> counts = newAggregator.countValues(field, result);
                counts.sort(new CountComparator());
                uiSync.asyncExec(() -> {
                    if (valuesTable.isDisposed()) {
                        return;
                    }
                    aggregator = newAggregator;
                    aggregatedField = field;
                    values = counts;
                    valuesTable.setItemCount(counts.size());
                    valuesTable.clearAll();
                    updateButton.setEnabled(true);
                });
                return Status.OK_STATUS;
            } catch (Exception e) {
                LOGGER.error("Metadata aggregation failed for field {}", field, e);
                uiSync.asyncExec(() -> {
                    if (!updateButton.isDisposed()) {
                        updateButton.setEnabled(true);
                    }
                });
                return Status.error(e.getMessage(), e);
            }
        });
        job.setUser(true);
        job.schedule();
    }

    private void fillRow(Event event) {
        TableItem item = (TableItem) event.item;
        int row = event.index;
        if (row < values.size()) {
            item.setText(values.get(row).toString());
            item.setData(values.get(row));
        }
    }

    /**
     * "Filter": keeps the items with the selected values. The values come
     * from the model by row index, in the order the table lists them: the
     * rows of the virtual table that were never painted hold no data, so a
     * selection made with Shift+click or Ctrl+A reaches them too. The values
     * of a facet of literal values also join the highlight of the content
     * viewers (task T096, {@link FacetHighlight}).
     */
    private void applyFilter() {
        if (aggregator == null || aggregatedField == null) {
            return;
        }
        int[] rows = valuesTable.getSelectionIndices();
        Arrays.sort(rows);
        List<ValueCount> selected = new ArrayList<>(rows.length);
        for (int row : rows) {
            if (row < values.size()) {
                selected.add(values.get(row));
            }
        }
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

    private void clearFilter() {
        valuesTable.deselectAll();
        filterState.clear(FilterStateService.METADATA);
        SearchJobs.refresh(searchService);
    }

    @Inject
    @Optional
    public void onCaseOpened(@UIEventTopic(UiEventTopics.CASE_OPENED) Object payload) {
        uiSync.asyncExec(() -> {
            if (fieldCombo != null && !fieldCombo.isDisposed()) {
                loadFields();
            }
        });
    }

    /**
     * Near-live reload (FR-029): fields first indexed by the commits since the
     * last load join the field list; the chosen field stays selected.
     */
    @Inject
    @Optional
    public void onCaseReloaded(@UIEventTopic(UiEventTopics.CASE_RELOADED) Object payload) {
        if (fieldCombo == null || fieldCombo.isDisposed() || sessionManager.getSession() == null) {
            return;
        }
        String selected = fieldCombo.getText();
        loadFields();
        int index = fieldCombo.indexOf(selected);
        if (index >= 0) {
            fieldCombo.select(index);
        }
    }

    @Inject
    @Optional
    public void onCaseClosed(@UIEventTopic(UiEventTopics.CASE_CLOSED) Object payload) {
        uiSync.asyncExec(() -> {
            if (valuesTable != null && !valuesTable.isDisposed()) {
                aggregator = null;
                aggregatedField = null;
                values = new ArrayList<>();
                valuesTable.setItemCount(0);
                valuesTable.clearAll();
                fieldCombo.removeAll();
            }
        });
    }
}
