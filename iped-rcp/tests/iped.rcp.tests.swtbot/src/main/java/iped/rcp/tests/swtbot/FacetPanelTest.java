package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.properties.BasicProps;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FacetScale;
import iped.rcp.core.metadata.FacetSort;
import iped.rcp.core.metadata.FacetValues;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * T109 (inventory MD-06): the group, property, sort and scale controls of the
 * metadata facet panel, in the running workbench over the case copy.
 *
 * <ul>
 * <li>the group combo lists the legacy groups of the case fields and each
 * group lists its properties ({@link Group#facetLabels()}), with no property
 * chosen before the first count, and choosing a group counts nothing;</li>
 * <li>choosing {@code size} counts its values over the active result with the
 * scale enabled, and each scale (no ranges, linear, logarithmic) shows the
 * values the aggregator counts in that scale; choosing another group then
 * keeps {@code size} when the group lists it, else shows the first property,
 * without counting;</li>
 * <li>the categories disable the scale; the sort toggles between the counts
 * and the alphanumeric order (the localized category names) as the legacy
 * panel does, and the chosen values stay chosen;</li>
 * <li>"Clear" empties the panel: no group, property or value, the sort by
 * count and the linear scale, disabled.</li>
 * </ul>
 * The parity of the groups, the scales and the orders with the legacy panel
 * is {@code FacetPanelParityTest} of the parity harness.
 */
public class FacetPanelTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FacetPanelTest.class);

    static final String RESULTS_PART_ID = TextHitsViewerTest.RESULTS_PART_ID;
    static final String RELATED_PART_ID = TextHitsViewerTest.RELATED_PART_ID;

    /** The metadata panel and its widgets ({@code MetadataPanelPart}; contract of the tests with the views bundle). */
    static final String FACETS_PART_ID = FacetHighlightViewerTest.FACETS_PART_ID;
    static final String GROUP_ID = FacetHighlightViewerTest.GROUP_ID;
    static final String FIELD_ID = FacetHighlightViewerTest.FIELD_ID;
    static final String UPDATE_ID = FacetHighlightViewerTest.UPDATE_ID;
    static final String SORT_ID = "iped.rcp.views.metadata.sort";
    static final String SCALE_ID = "iped.rcp.views.metadata.scale";
    static final String VALUES_ID = FacetHighlightViewerTest.VALUES_ID;
    static final String CLEAR_ID = FacetHighlightViewerTest.CLEAR_ID;

    private static final long TIMEOUT_MS = 120_000;

    /** Rows compared one by one from the top of the list; the last row is compared too. */
    private static final int ROWS_COMPARED = 60;

    private final SWTBot bot = new SWTBot();
    private MWindow window;

    @Before
    public void openTheEmptyPanel() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        // the panel as the legacy panel starts
        clear();
    }

    @After
    public void restoreTheWorkbench() {
        if (window != null) {
            // a facet filter left behind would filter the searches of the next tests
            service(FilterStateService.class).clear(FilterStateService.METADATA);
            clear();
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
            showPart(FACETS_PART_ID);
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    @Test
    public void groupsListTheirPropertiesWithoutCounting() {
        List<Group> groups = FieldGroups.of(service(ICaseSessionManager.class).getSession().getSource());
        SWTBotCombo group = bot.comboBoxWithId(GROUP_ID);
        SWTBotCombo property = bot.comboBoxWithId(FIELD_ID);
        List<String> names = new ArrayList<>();
        for (Group g : groups) {
            names.add(g.label());
        }
        assertEquals("groups of the panel", names, Arrays.asList(group.items()));
        assertEquals("a group is chosen before any", -1, group.selectionIndex());

        int properties = 0;
        for (int i = 0; i < groups.size(); i++) {
            group.setSelection(i);
            assertEquals("properties of the group '" + names.get(i) + "'", groups.get(i).facetLabels(),
                    Arrays.asList(property.items()));
            assertEquals("a property is chosen in '" + names.get(i) + "' before the first count", -1,
                    property.selectionIndex());
            properties += property.itemCount();
        }
        assertEquals("choosing a group counted values", 0, bot.tableWithId(VALUES_ID).rowCount());
        LOGGER.info("T109: {} groups listing {} properties", groups.size(), properties);
    }

    @Test
    public void sizeCountsInEachScaleAndStaysChosenAcrossGroups() throws Exception {
        String size = FieldGroups.labelOf(BasicProps.LENGTH);
        chooseProperty(FieldGroups.ALL_GROUP, size);
        waitValues(size + ", linear scale", () -> expected(size, FacetScale.LINEAR, FacetSort.COUNT));
        assertTrue("the scale is disabled for " + size, bot.comboBoxWithId(SCALE_ID).isEnabled());

        List<String> counted = new ArrayList<>();
        for (FacetScale scale : List.of(FacetScale.NO_RANGES, FacetScale.LOG, FacetScale.LINEAR)) {
            bot.comboBoxWithId(SCALE_ID).setSelection(scale.label());
            int rows = waitValues(size + ", " + scale + " scale", () -> expected(size, scale, FacetSort.COUNT));
            counted.add(scale + " " + rows);
        }
        // the ranges in their own order, without counting
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.ALPHANUMERIC.label());
        assertShows(size + ", linear scale, alphanumeric order",
                expected(size, FacetScale.LINEAR, FacetSort.COUNT, FacetSort.ALPHANUMERIC));
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.COUNT.label());

        // another group keeps size when it lists it, else shows its first property, and counts nothing
        List<String> before = rowTexts();
        List<Group> groups = FieldGroups.of(service(ICaseSessionManager.class).getSession().getSource());
        SWTBotCombo group = bot.comboBoxWithId(GROUP_ID);
        SWTBotCombo property = bot.comboBoxWithId(FIELD_ID);
        int keeping = 0;
        for (int i = 0; i < groups.size(); i++) {
            group.setSelection(i);
            List<String> labels = groups.get(i).facetLabels();
            String expected = labels.isEmpty() ? "" : labels.contains(size) ? size : labels.get(0);
            assertEquals("property shown with the group '" + groups.get(i).label() + "'", expected, property.getText());
            keeping += labels.contains(size) ? 1 : 0;
        }
        assertTrue("choosing a group started a count", bot.buttonWithId(UPDATE_ID).isEnabled());
        assertEquals("choosing a group changed the values", before, rowTexts());
        LOGGER.info("T109: {} counted as the aggregator ({}); kept in {} of {} groups", size, counted, keeping,
                groups.size());
    }

    @Test
    public void sortTogglesAndKeepsTheChosenValues() throws Exception {
        String category = FieldGroups.labelOf(BasicProps.CATEGORY);
        chooseProperty(FieldGroups.ALL_GROUP, category);
        FacetValues values = expected(category, FacetScale.LINEAR, FacetSort.COUNT);
        waitValues(category, () -> values);
        assertFalse("the scale is enabled for " + category, bot.comboBoxWithId(SCALE_ID).isEnabled());
        assumeTrue("the case has fewer than 3 categories", values.size() >= 3);

        SWTBotTable table = bot.tableWithId(VALUES_ID);
        table.select(0, 2);
        Set<String> chosen = Set.of(values.shown().get(0).toString(), values.shown().get(2).toString());
        assertEquals("chosen values", chosen, selectedTexts());
        FacetValues sorted = values;
        for (FacetSort order : List.of(FacetSort.ALPHANUMERIC, FacetSort.COUNT, FacetSort.ALPHANUMERIC,
                FacetSort.COUNT)) {
            bot.comboBoxWithId(SORT_ID).setSelection(order.label());
            sorted = sorted.sortedBy(order);
            assertShows(category + " sorted " + order, sorted);
            assertEquals("chosen values after the sort " + order, chosen, selectedTexts());
        }
        LOGGER.info("T109: {} values of {} toggled between both orders, {} kept chosen", values.size(), category,
                chosen);
    }

    /**
     * With the rows sorted by a column, which the session keeps for every new
     * result set (task T164), the panel counts the same values as over the
     * engine order: the legacy panel counted {@code App.ipedResult}, which a
     * sort of the table never reorders, and the aggregator reads the doc
     * values forward, so counting the sorted rows failed.
     */
    @Test
    public void aSortedResultCountsLikeItsEngineOrder() throws Exception {
        showPart(RESULTS_PART_ID);
        SWTBotTable results = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        try {
            ResultSet byName = SearchBarDriver.sortByHeader(bot, results, BasicProps.NAME, TIMEOUT_MS);
            assumeTrue("the case must have rows to sort", byName.size() > 1);
            assertNotSame("the sort must reorder the rows", byName.engineOrder(), byName.result());
            String category = FieldGroups.labelOf(BasicProps.CATEGORY);
            chooseProperty(FieldGroups.ALL_GROUP, category);
            int rows = waitValues(category + " over the rows sorted by name",
                    () -> expected(category, FacetScale.LINEAR, FacetSort.COUNT));
            LOGGER.info("{} values of {} counted over {} rows sorted by name", rows, category, byName.size());
        } finally {
            // closing the case drops the sort of its session: the next tests
            // list in the engine order
            showPart(RESULTS_PART_ID);
            SearchBarDriver.reopenCase(bot, TIMEOUT_MS);
        }
    }

    @Test
    public void clearEmptiesThePanel() throws Exception {
        String size = FieldGroups.labelOf(BasicProps.LENGTH);
        chooseProperty(FieldGroups.ALL_GROUP, size);
        waitValues(size, () -> expected(size, FacetScale.LINEAR, FacetSort.COUNT));
        bot.comboBoxWithId(SCALE_ID).setSelection(FacetScale.LOG.label());
        waitValues(size + ", log scale", () -> expected(size, FacetScale.LOG, FacetSort.COUNT));
        bot.comboBoxWithId(SORT_ID).setSelection(FacetSort.ALPHANUMERIC.label());

        clear();
        SWTBotCombo group = bot.comboBoxWithId(GROUP_ID);
        SWTBotCombo property = bot.comboBoxWithId(FIELD_ID);
        SWTBotCombo scale = bot.comboBoxWithId(SCALE_ID);
        assertEquals("group chosen after Clear", -1, group.selectionIndex());
        assertEquals("properties listed after Clear", 0, property.itemCount());
        assertEquals("values listed after Clear", 0, bot.tableWithId(VALUES_ID).rowCount());
        assertEquals("sort after Clear", FacetSort.COUNT.label(), bot.comboBoxWithId(SORT_ID).getText());
        assertEquals("scale after Clear", FacetScale.LINEAR.label(), scale.getText());
        assertFalse("the scale is enabled after Clear", scale.isEnabled());

        // the next group chosen shows no property and counts nothing
        group.setSelection(Messages.getString(FieldGroups.ALL_GROUP));
        assertEquals("property chosen with the group after Clear", -1, property.selectionIndex());
        assertEquals("values listed with the group after Clear", 0, bot.tableWithId(VALUES_ID).rowCount());
    }

    // ------------------------------------------------------------------
    // helpers: the panel

    /** Chooses the group of catalog key {@code groupKey}, then the property {@code label}, which counts it. */
    private void chooseProperty(String groupKey, String label) {
        showPart(FACETS_PART_ID);
        bot.comboBoxWithId(GROUP_ID).setSelection(Messages.getString(groupKey));
        bot.comboBoxWithId(FIELD_ID).setSelection(label);
    }

    /**
     * Waits until the count ends and the panel shows the values
     * {@code expected} computes; returns the number of rows.
     */
    private int waitValues(String what, ExpectedValues expected) {
        FacetValues values;
        try {
            values = expected.call();
        } catch (IOException e) {
            throw new AssertionError(what + ": the aggregator failed", e);
        }
        Button update = (Button) bot.buttonWithId(UPDATE_ID).widget;
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return sync(() -> update.isEnabled() && mismatch(table, values) == null);
            }

            @Override
            public String getFailureMessage() {
                return what + ": " + sync(() -> update.isEnabled() ? mismatch(table, values) : "the count did not end");
            }
        }, TIMEOUT_MS);
        return values.size();
    }

    /** The panel shows {@code expected} now (a sort counts nothing). */
    private void assertShows(String what, FacetValues expected) {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        assertNull(what, sync(() -> mismatch(table, expected)));
    }

    /**
     * How the rows of {@code table} differ from {@code expected} (count, the
     * first {@value #ROWS_COMPARED} rows and the last one), or {@code null}.
     * UI thread.
     */
    private static String mismatch(Table table, FacetValues expected) {
        List<ValueCount> shown = expected.shown();
        if (table.getItemCount() != shown.size()) {
            return table.getItemCount() + " rows instead of " + shown.size();
        }
        Set<Integer> rows = new HashSet<>();
        for (int row = 0; row < Math.min(ROWS_COMPARED, shown.size()); row++) {
            rows.add(row);
        }
        if (!shown.isEmpty()) {
            rows.add(shown.size() - 1);
        }
        for (int row : rows) {
            String text = table.getItem(row).getText();
            if (!text.equals(shown.get(row).toString())) {
                return "row " + row + " is '" + text + "' instead of '" + shown.get(row) + "'";
            }
        }
        return null;
    }

    /**
     * What the panel shows for {@code label} in {@code scale}: the aggregator
     * over the rows of the active result in the engine order.
     */
    private static FacetValues expected(String label, FacetScale scale, FacetSort... sorts) throws IOException {
        ResultSet active = service(SearchService.class).getCurrent();
        assertNotNull("no active result", active);
        MetadataAggregator aggregator = new MetadataAggregator(
                service(ICaseSessionManager.class).getSession().getSource());
        scale.applyTo(aggregator);
        FacetValues values = FacetValues.counted(
                aggregator.countValues(FieldGroups.fieldOf(label), active.engineOrder()), aggregator);
        for (FacetSort sort : sorts) {
            values = values.sortedBy(sort);
        }
        return values;
    }

    /** Texts of the first {@value #ROWS_COMPARED} rows of the values. */
    private List<String> rowTexts() {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        return sync(() -> {
            List<String> texts = new ArrayList<>();
            for (int row = 0; row < Math.min(ROWS_COMPARED, table.getItemCount()); row++) {
                texts.add(table.getItem(row).getText());
            }
            return texts;
        });
    }

    private Set<String> selectedTexts() {
        Table table = (Table) bot.tableWithId(VALUES_ID).widget;
        return sync(() -> {
            Set<String> texts = new HashSet<>();
            for (TableItem item : table.getSelection()) {
                texts.add(item.getText());
            }
            return texts;
        });
    }

    /** "Clear", and the refreshed result. */
    private void clear() {
        SearchService search = service(SearchService.class);
        showPart(FACETS_PART_ID);
        long before = generation(search);
        bot.buttonWithId(CLEAR_ID).click();
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return generation(search) > before;
            }

            @Override
            public String getFailureMessage() {
                return "Clear did not refresh the result";
            }
        }, TIMEOUT_MS);
    }

    private static long generation(SearchService search) {
        ResultSet current = search.getCurrent();
        return current == null ? Long.MIN_VALUE : current.generation();
    }

    /** The values a test expects, computed by the aggregator. */
    @FunctionalInterface
    private interface ExpectedValues {
        FacetValues call() throws IOException;
    }

    // ------------------------------------------------------------------
    // helpers: the workbench

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return sync(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) { //$NON-NLS-1$
                    return w;
                }
            }
            return null;
        });
    }

    private static <T> T sync(Result<T> result) {
        return UIThreadRunnable.syncExec(result);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(FacetPanelTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
