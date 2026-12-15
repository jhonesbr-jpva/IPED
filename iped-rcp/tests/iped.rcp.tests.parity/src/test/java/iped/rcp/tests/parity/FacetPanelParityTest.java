package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.JSlider;
import javax.swing.JTextField;
import javax.swing.ListModel;
import javax.swing.SwingUtilities;

import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.search.Query;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import bibliothek.gui.dock.common.CControl;
import bibliothek.gui.dock.common.action.CCheckBox;
import iped.app.ui.App;
import iped.app.ui.AppListener;
import iped.app.ui.MetadataPanel;
import iped.app.ui.TimelineListener;
import iped.app.ui.columns.ColumnsManager;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.engine.task.index.IndexItem;
import iped.engine.task.regex.RegexTask;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.metadata.FacetRecount;
import iped.rcp.core.metadata.FacetRecount.Trigger;
import iped.rcp.core.metadata.FacetScale;
import iped.rcp.core.metadata.FacetSort;
import iped.rcp.core.metadata.FacetValues;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.metadata.ValueCountFilter;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * T109 (inventory MD-06): the groups, the properties of each group, the scales
 * and the sort of the metadata facet panel against the legacy Swing
 * {@code MetadataPanel}, over the case copy.
 *
 * <p>
 * The oracle is the legacy panel itself, driven through its own listeners:
 * the group combo ({@code updateProps}), the property combo and the scale
 * slider ({@code populateList}, which counts with the legacy
 * {@code MetadataSearch}) and the sort slider ({@code sortAndUpdateList}). The
 * RCP side is what {@code MetadataPanelPart} runs:
 * {@link Group#facetLabels()}, {@link MetadataAggregator} with
 * {@link FacetScale#applyTo} and {@link FacetValues#sortedBy}. Compared:
 * <ol>
 * <li>the same group names in the same order, and the same properties in each
 * group in the same order, none of them chosen before the first count;</li>
 * <li>for {@code size}, over the case listing and over the result of a
 * content query, the three scales (no ranges, linear, logarithmic) give the
 * same values or ranges with the same counts and texts, in the same order by
 * count and alphanumerically, with the sort toggled back and forth;</li>
 * <li>the same for up to {@value #NUMERIC_FIELDS_PER_KIND} other numeric
 * fields of each kind (integer, float, double), and in the default scale for
 * fields of other kinds: the categories and the money amounts (which the
 * legacy code sorts alphanumerically in place, also counted again while
 * sorted so), text, date, time event, regex, YARA match and YARA tag
 * fields;</li>
 * <li>the scale is enabled only for numeric fields;</li>
 * <li>the property counted last stays chosen in the groups that list it, the
 * first property is chosen in the others, and choosing a group counts
 * nothing;</li>
 * <li>"Clear" (the legacy reset) leaves no group, property or value, the sort
 * by count and the linear scale, and the next group chosen has no property
 * chosen.</li>
 * </ol>
 * T175 (inventory MD-07): the recounts with values chosen and filtered
 * ("Update", another property, another scale after each of them) against the
 * same legacy panel, driven with values chosen in its list and a legacy
 * listing that filters by them ({@code Comparison#recount}).
 * T176 (inventory MD-08..MD-10): the property filter, the value filter and
 * the copy of the listed values against the same legacy panel, driven through
 * its two fields and its copy button ({@code Comparison#filters}).
 * T193 (inventory MD-11): the clear of all the filters against the same
 * legacy panel, driven through its {@code clearFilter}, as the legacy "clear
 * all filters" button calls it ({@code Comparison#clearAll}).
 * T224 (inventories TB-08 and MD-03): the panel over the rows of the timeline
 * view of the table, against the same legacy panel with the legacy
 * {@code TimelineListener} on, a filterer before the panel
 * ({@code Comparison#timeline}).
 *
 * <p>
 * The legacy panel reads the case through the {@code App} singleton, a
 * {@code JFrame} created here and never shown, so the comparison needs a
 * display (skipped without one) and runs in a child JVM whose only case is
 * the copy ({@link ChildJvm}, iped-rcp/CLAUDE.md §4.3). Test code is outside
 * FR-031 (research R17). Needs {@code -Dcase.dir} (a disposable copy of the
 * reference case); skipped without it.
 */
class FacetPanelParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FacetPanelParityTest.class);

    /** Numeric fields of each kind (integer, float, double) compared besides {@code size}. */
    static final int NUMERIC_FIELDS_PER_KIND = 2;

    /** How long one count or sort of the legacy panel may take. */
    static final long LEGACY_STEP_MINUTES = 5;

    /** How long the list of the legacy panel stays unchanged before the reset counts as done. */
    static final long QUIET_MILLIS = 1_000;

    private static final long CHILD_TIMEOUT_MINUTES = 30;

    static final String RESULT_LINE = "T109-FACET-PANEL ";
    static final String RECOUNT_LINE = "T175-FACET-RECOUNT ";
    static final String FILTERS_LINE = "T176-FACET-FILTERS ";
    static final String CLEAR_ALL_LINE = "T193-FACET-CLEAR-ALL ";
    static final String TIMELINE_LINE = "T224-FACET-TIMELINE ";
    static final String SKIP_LINE = "T109-FACET-SKIP ";
    static final String FAILED_LINE = "T109-FACET-FAILED ";

    /** Argument of the child JVM that runs the recount comparison (task T175) instead of the panel one. */
    static final String RECOUNT = "recount";

    /** Argument of the child JVM that runs the comparison of the filter fields and the copy (task T176). */
    static final String FILTERS = "filters";

    /** Argument of the child JVM that runs the comparison of the clear of all the filters (task T193). */
    static final String CLEAR_ALL = "clearall";

    /** Argument of the child JVM that runs the comparison over the rows of the timeline view (task T224). */
    static final String TIMELINE = "timeline";

    /** A text no property and no value of the case contains. */
    static final String NO_MATCH = "t176-no-such-text";

    /** How long the copy of the legacy panel, which runs in a thread of its own, may take. */
    static final long COPY_MINUTES = 1;

    @Test
    void groupsScalesAndSortAsTheLegacyPanel() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the facet panel parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RESULT_LINE).map(line -> line.substring(RESULT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T109 facet panel: " + result);
    }

    /**
     * T175 (inventory MD-07): the recounts with a value chosen and filtered,
     * action by action, against the legacy panel ({@link Comparison#recount}).
     */
    @Test
    void recountsWithTheFacetFilterAsTheLegacyPanel() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the facet recount parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, RECOUNT);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RECOUNT_LINE).map(line -> line.substring(RECOUNT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T175 facet recount: " + result);
    }

    /**
     * T176 (inventory MD-08..MD-10): the property filter, the value filter and
     * the copy of the values, step by step, against the legacy panel
     * ({@link Comparison#filters}).
     */
    @Test
    void filtersAndCopiesAsTheLegacyPanel() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the facet filters parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, FILTERS);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, FILTERS_LINE).map(line -> line.substring(FILTERS_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T176 facet filters: " + result);
    }

    /**
     * T193 (inventory MD-11): the clear of all the filters, with and without
     * a value chosen and filtered, then another sort, the value filter and the
     * next count, against the legacy panel ({@link Comparison#clearAll}).
     */
    @Test
    void clearAllEmptiesTheListAsTheLegacyPanel() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the facet clear-all parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, CLEAR_ALL);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, CLEAR_ALL_LINE).map(line -> line.substring(CLEAR_ALL_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T193 facet clear all: " + result);
    }

    /**
     * T224 (inventories TB-08 and MD-03): with the timeline view of the table
     * on, the time events counted over the rows of the view and filtered,
     * against the legacy panel with the legacy timeline view on
     * ({@link Comparison#timeline}).
     */
    @Test
    void filtersTheRowsOfTheTimelineViewAsTheLegacyPanel() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the facet timeline parity test");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, TIMELINE);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, TIMELINE_LINE).map(line -> line.substring(TIMELINE_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T224 facet panel over the timeline view: " + result);
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: {@code <case> [recount|filters|clearall|timeline]}.
     * Prints the result line of the panel comparison, of the recount
     * comparison with {@value #RECOUNT}, of the comparison of the filters and
     * the copy with {@value #FILTERS}, of the comparison of the clear of all
     * the filters with {@value #CLEAR_ALL} or of the comparison over the rows
     * of the timeline view with {@value #TIMELINE}, or the reason to skip; on a
     * failure it prints the failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            if (GraphicsEnvironment.isHeadless()) {
                out.println(SKIP_LINE + "no display: the legacy MetadataPanel reads the case through the App JFrame");
                System.exit(0);
            }
            int status = 0;
            ICaseSessionManager manager = new CaseSessionService();
            try {
                CaseSession session = manager.open(List.of(Path.of(args[0])));
                Comparison comparison = new Comparison(session.getSource());
                String mode = args.length > 1 ? args[1] : "";
                out.println(RECOUNT.equals(mode) ? comparison.recount(manager)
                        : FILTERS.equals(mode) ? comparison.filters(manager)
                                : CLEAR_ALL.equals(mode) ? comparison.clearAll(manager)
                                        : TIMELINE.equals(mode) ? comparison.timeline(manager) : comparison.run());
            } catch (Throwable e) {
                LOGGER.error("Facet panel comparison failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                manager.close();
            }
            // the legacy App started the AWT toolkit, and threads of the engine
            // would keep the JVM alive after the session closed
            System.exit(status);
        }
    }

    /** The legacy panel and the RCP code over the same case and results. */
    private static final class Comparison {

        private final IPEDMultiSource source;
        private final List<String> report = new ArrayList<>();

        private MetadataPanel panel;
        private JComboBox<String> groups;
        private JComboBox<String> props;
        private JSlider sort;
        private JSlider scale;
        private JList<iped.app.metadata.ValueCount> list;

        Comparison(IPEDMultiSource source) {
            this.source = source;
        }

        String run() throws Exception {
            openLegacyPanel();
            List<Group> rcpGroups = FieldGroups.of(source);
            compareGroups(rcpGroups);

            int allIndex = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
            List<String> allLabels = rcpGroups.get(allIndex).facetLabels();
            onEdt(() -> groups.setSelectedIndex(allIndex));
            List<FacetScale> scales = List.of(FacetScale.LINEAR, FacetScale.NO_RANGES, FacetScale.LOG);

            // size in the three scales, over the listing and over a narrower result
            String size = FieldGroups.labelOf(BasicProps.LENGTH);
            check(allLabels.contains(size), "the All group does not list " + size);
            MultiSearchResult listing = new IPEDSearcher(source, "").multiSearch();
            report.add(compareField(size, listing, "listing of " + listing.getLength() + " items", scales, false));
            MultiSearchResult narrow = new IPEDSearcher(source, FacetHighlightParityTest.CONTENT_QUERY).multiSearch();
            if (narrow.getLength() > 0) {
                report.add(compareField(size, narrow,
                        "result of '" + FacetHighlightParityTest.CONTENT_QUERY + "', " + narrow.getLength() + " items",
                        scales, false));
            } else {
                report.add("no item for '" + FacetHighlightParityTest.CONTENT_QUERY + "'");
            }

            // the property counted last (size) across the groups
            compareKeptProperty(rcpGroups, size);
            onEdt(() -> groups.setSelectedIndex(allIndex));

            for (String label : otherNumericFields(allLabels, listing)) {
                report.add(compareField(label, listing, "listing", scales, false));
            }
            String category = FieldGroups.labelOf(BasicProps.CATEGORY);
            String money = FieldGroups.labelOf(MetadataAggregator.MONEY_FIELD);
            for (String label : otherFields(allLabels, listing)) {
                // the two fields the legacy code sorts alphanumerically in place
                boolean sortedInPlace = label.equals(category) || label.equals(money);
                report.add(compareField(label, listing, "listing", List.of(FacetScale.LINEAR), sortedInPlace));
            }

            compareReset(allIndex, size);
            return RESULT_LINE + String.join("; ", report);
        }

        // --------------------------------------------------------------
        // T175: the recounts with values chosen

        /**
         * T175 (inventory MD-07): the recounts of the panel with values chosen
         * and filtered, against the legacy panel. The legacy listing is
         * {@link LegacyListing}, the case through the filter of the panel while
         * {@code isFiltering}; the RCP side is {@link RcpPanel}, what
         * {@code MetadataPanelPart} runs through {@link FacetRecount},
         * {@link SearchService} and {@link FilterStateService}. After each
         * recount ({@link #recountStep}): the same values and counts, the same
         * rows chosen, the case listed again by both panels or by none, the
         * same items listed, the same last action ("Update" or not), and no
         * facet filter in the RCP while the legacy panel filters by the values
         * it chose again, from its next listing on (DV-64). The legs:
         * <ol>
         * <li>nothing chosen: the categories, then "Update", list nothing
         * again and choose nothing;</li>
         * <li>"Update" with two categories filtered;</li>
         * <li>another scale of {@code size} after "Update", with a range
         * filtered;</li>
         * <li>the categories after two extensions filtered, those with the
         * smallest and the largest ord: their ords choose categories again,
         * and a partial match also chooses the first row; then the next
         * listing of each panel (DV-64);</li>
         * <li>another scale of {@code size} after another property, with both
         * linear ranges filtered: the distinct numbers compare with the ranges
         * as the legacy set compares them.</li>
         * </ol>
         */
        String recount(ICaseSessionManager manager) throws Exception {
            openLegacyPanel();
            LegacyListing listing = new LegacyListing();
            onEdt(() -> {
                App.get().appletListener = listing;
                // the colors of the tabs the panel sets when values are chosen: no tab here
                App.get().dockingControl = new CControl();
            });
            int allIndex = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
            onEdt(() -> groups.setSelectedIndex(allIndex));
            onEdt(() -> {
                listing.updateFileListing();
            });
            FilterStateService filters = new FilterStateService(manager);
            SearchService search = new SearchService(manager, filters);
            int all = search.runSearch("").size();
            RcpPanel rcp = new RcpPanel(filters, search);
            compareListing("the listing of the case", rcp);

            String category = FieldGroups.labelOf(BasicProps.CATEGORY);
            String size = FieldGroups.labelOf(BasicProps.LENGTH);
            String ext = FieldGroups.labelOf(BasicProps.EXT);
            AbstractButton update = panelField("update");

            // 1. nothing chosen
            report.add(recountStep("categories, nothing chosen", listing, rcp, Trigger.PROPERTY, category,
                    FacetScale.LINEAR, () -> props.setSelectedItem(category)));
            report.add(recountStep("Update, nothing chosen", listing, rcp, Trigger.UPDATE, category,
                    FacetScale.LINEAR, update::doClick));
            check(rcp.shown.size() >= 3, "fewer than 3 categories in the case");

            // 2. "Update" with two categories filtered
            int filtered = choose("two categories", listing, rcp, 0, 2);
            report.add(recountStep("Update with two categories filtered (" + filtered + " items)", listing, rcp,
                    Trigger.UPDATE, category, FacetScale.LINEAR, update::doClick));

            // 3. another scale after "Update"
            recountStep(size, listing, rcp, Trigger.PROPERTY, size, FacetScale.LINEAR,
                    () -> props.setSelectedItem(size));
            recountStep(size + ", Update", listing, rcp, Trigger.UPDATE, size, FacetScale.LINEAR, update::doClick);
            int range = rcp.shown.size() > 1 ? 1 : 0;
            filtered = choose(size + " range", listing, rcp, range);
            int log = sliderValue(FacetScale.LOG);
            report.add(recountStep("logarithmic scale of " + size + " after Update, a range filtered (" + filtered
                    + " items)", listing, rcp, Trigger.SCALE, size, FacetScale.LOG, () -> scale.setValue(log)));

            // 4. another property
            recountStep(ext, listing, rcp, Trigger.PROPERTY, ext, FacetScale.LOG, () -> props.setSelectedItem(ext));
            int[] extremes = extremeOrds(rcp.shown);
            filtered = choose("two extensions", listing, rcp, extremes);
            report.add(recountStep("categories after the extensions of ords " + rcp.shown.get(extremes[0]).getOrd()
                    + " and " + rcp.shown.get(extremes[extremes.length - 1]).getOrd() + " filtered (" + filtered
                    + " items)", listing, rcp, Trigger.PROPERTY, category, FacetScale.LOG,
                    () -> props.setSelectedItem(category)));
            report.add(nextListing(listing, rcp, all));

            // 5. another scale after another property
            recountStep(size + " again", listing, rcp, Trigger.PROPERTY, size, FacetScale.LOG,
                    () -> props.setSelectedItem(size));
            int linear = sliderValue(FacetScale.LINEAR);
            recountStep(size + ", linear scale", listing, rcp, Trigger.SCALE, size, FacetScale.LINEAR,
                    () -> scale.setValue(linear));
            int[] ranges = rcp.shown.size() > 1 ? new int[] { 0, 1 } : new int[] { 0 };
            filtered = choose(size + " ranges", listing, rcp, ranges);
            int noRanges = sliderValue(FacetScale.NO_RANGES);
            report.add(recountStep("no ranges of " + size + " after another property, the linear ranges filtered ("
                    + filtered + " items)", listing, rcp, Trigger.SCALE, size, FacetScale.NO_RANGES,
                    () -> scale.setValue(noRanges)));
            return RECOUNT_LINE + String.join("; ", report);
        }

        /**
         * One recount in both panels: {@code legacyAction} in the legacy panel,
         * the count of {@code label} in {@code countScale} by {@code trigger} in
         * the RCP. Compares the values, the rows chosen, whether the case was
         * listed again (by both when values were chosen, by none otherwise),
         * the items listed, the last action and the filter of the panel.
         */
        private String recountStep(String what, LegacyListing listing, RcpPanel rcp, Trigger trigger, String label,
                FacetScale countScale, Runnable legacyAction) throws Exception {
            boolean chosen = onEdt(() -> !list.isSelectionEmpty());
            boolean filtered = rcp.filters.getResultSetFilter(FilterStateService.METADATA) != null;
            check(chosen == filtered, what + ": values chosen in the legacy panel: " + chosen
                    + ", facet filter applied in the RCP: " + filtered);
            int listingsBefore = listing.listings;
            ResultSet listedBefore = rcp.search.getCurrent();

            List<iped.app.metadata.ValueCount> legacy = legacyStep(what, legacyAction);
            rcp.count(trigger, label, countScale);

            compare(what, legacy, rcp.shown);
            int[] legacyRows = onEdt(() -> list.getSelectedIndices());
            check(Arrays.equals(legacyRows, rcp.chosen), what + ": rows " + Arrays.toString(legacyRows)
                    + " chosen in the legacy panel, " + Arrays.toString(rcp.chosen) + " in the RCP");
            boolean legacyUpdate = this.<Boolean> panelField("updateAction");
            check(legacyUpdate != rcp.recount.keepsSelection(), what + ": the last action was 'Update' in the "
                    + (legacyUpdate ? "legacy panel" : "RCP") + " only");
            int legacyListings = listing.listings - listingsBefore;
            check(legacyListings == (chosen ? 1 : 0),
                    what + ": the legacy panel listed the case " + legacyListings + " times");
            boolean listedAgain = rcp.search.getCurrent() != listedBefore;
            check(listedAgain == chosen, what + ": the RCP " + (listedAgain ? "listed" : "did not list")
                    + " the case again");
            compareListing(what, rcp);
            check(rcp.filters.getResultSetFilter(FilterStateService.METADATA) == null,
                    what + ": the facet filter of the RCP is applied after the recount");
            boolean legacyFilters = onEdt(() -> panel.isFiltering());
            check(legacyFilters == (legacyRows.length > 0), what + ": the legacy panel "
                    + (legacyFilters ? "filters" : "does not filter") + " with " + legacyRows.length + " values chosen");
            return what + ": " + rcp.shown.size() + " values"
                    + (chosen ? " over the " + rcp.search.getCurrent().size() + " items listed again" : "")
                    + ", rows chosen " + Arrays.toString(legacyRows);
        }

        /**
         * Chooses {@code rows} in both panels and filters by them: the legacy
         * selection filters the listing at once, the RCP one on "Filter".
         * Returns the number of items filtered.
         */
        private int choose(String what, LegacyListing listing, RcpPanel rcp, int... rows) throws Exception {
            int listingsBefore = listing.listings;
            onEdt(() -> {
                list.setValueIsAdjusting(true);
                list.clearSelection();
                list.setSelectedIndices(rows);
                list.setValueIsAdjusting(false);
            });
            check(listing.listings == listingsBefore + 1, what + ": choosing values in the legacy panel listed the case "
                    + (listing.listings - listingsBefore) + " times");
            int[] legacyRows = onEdt(() -> list.getSelectedIndices());
            check(Arrays.equals(legacyRows, rows), what + ": rows " + Arrays.toString(legacyRows)
                    + " chosen in the legacy panel instead of " + Arrays.toString(rows));
            rcp.filter(rows);
            compareListing(what + " filtered", rcp);
            return rcp.search.getCurrent().size();
        }

        /**
         * DV-64: the values the legacy panel chose again filter its next
         * listing; the RCP filters only on "Filter". Then no value is chosen
         * in either panel.
         */
        private String nextListing(LegacyListing listing, RcpPanel rcp, int all) throws Exception {
            int chosenAgain = onEdt(() -> list.getSelectedIndices().length);
            onEdt(() -> {
                listing.updateFileListing();
            });
            int legacyNext = legacyResult().getLength();
            int rcpNext = rcp.search.refresh().size();
            check(rcpNext == all, "DV-64: the next listing of the RCP has " + rcpNext + " items, not the " + all
                    + " of the case");
            check(chosenAgain > 0 ? legacyNext <= all : legacyNext == all, "DV-64: the next listing of the legacy panel"
                    + " has " + legacyNext + " items with " + chosenAgain + " values chosen again");
            onEdt(() -> list.clearSelection());
            rcp.unchoose();
            compareListing("values unchosen", rcp);
            return "DV-64: next listing of " + legacyNext + " items in the legacy panel (" + chosenAgain
                    + " values chosen again filter it), " + rcpNext + " in the RCP";
        }

        // --------------------------------------------------------------
        // T176: the filter fields and the copy

        /**
         * T176 (inventory MD-08..MD-10): the two filter fields and the copy
         * button of the legacy panel, driven through them (a key typed in the
         * property filter runs {@code updateProps}, as its document listener
         * does while the field has the focus; the Enter of the value filter
         * and the copy are action events), against what
         * {@code MetadataPanelPart} runs: {@link Group#facetLabels(String)}
         * with {@link FieldGroups#chosenFacetIndex}, {@link FacetValues#filterOf}
         * over the counted values and {@link FacetValues#clipboardText()}
         * ({@link RcpPanel}). The legs:
         * <ol>
         * <li>the property filter typed key by key, in every group, before the
         * first count and after a count: the same properties listed, the same
         * property chosen, and no count;</li>
         * <li>the value filter over the extensions: the same values with the
         * same counts, by count and alphanumerically, the same rows chosen and
         * the same text copied, one per line in the order of the list; with
         * nothing listed the legacy panel copies an empty text (DV-65);</li>
         * <li>a count with a text in the value filter applies it;</li>
         * <li>the categories, which the legacy panel sorts in place, sorted and
         * filtered in turn: the same order of the ties;</li>
         * <li>two categories chosen and filtered, then the value filter: the
         * Enter chooses again the values equal to the chosen ones, lists
         * nothing again, and the facet filter of the RCP stays (DV-65);</li>
         * <li>the copy after "Update" clears the flag of the last action;</li>
         * <li>"Clear" empties both fields.</li>
         * </ol>
         */
        String filters(ICaseSessionManager manager) throws Exception {
            openLegacyPanel();
            LegacyListing listing = new LegacyListing();
            onEdt(() -> {
                App.get().appletListener = listing;
                // the colors of the tabs the panel sets when values are chosen: no tab here
                App.get().dockingControl = new CControl();
            });
            int allIndex = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
            onEdt(() -> groups.setSelectedIndex(allIndex));
            onEdt(() -> {
                listing.updateFileListing();
            });
            FilterStateService filters = new FilterStateService(manager);
            SearchService search = new SearchService(manager, filters);
            search.runSearch("");
            RcpPanel rcp = new RcpPanel(filters, search);
            compareListing("the listing of the case", rcp);

            List<Group> rcpGroups = FieldGroups.of(source);
            String ext = FieldGroups.labelOf(BasicProps.EXT);
            String category = FieldGroups.labelOf(BasicProps.CATEGORY);
            JTextField propsFilter = panelField("propsFilter");
            JTextField listFilter = panelField("listFilter");
            AbstractButton update = panelField("update");
            AbstractButton copy = panelField("copyResultToClipboard");
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            String saved = readClipboard(clipboard);
            try {
                // 1. the property filter, before the first count and after a count of the extensions
                List<String> texts = propertyTexts(ext);
                report.add(comparePropertyFilter("before the first count", rcpGroups, texts, null, propsFilter));
                typeProperties(propsFilter, "");
                onEdt(() -> groups.setSelectedIndex(allIndex));
                List<iped.app.metadata.ValueCount> legacy = legacyStep(ext, () -> props.setSelectedItem(ext));
                rcp.count(Trigger.PROPERTY, ext, FacetScale.LINEAR);
                compareValues(ext, legacy, rcp);
                report.add(comparePropertyFilter("after a count of " + ext, rcpGroups, texts, ext, propsFilter));
                typeProperties(propsFilter, "");
                onEdt(() -> groups.setSelectedIndex(allIndex));
                Object shownProperty = onEdt(() -> props.getSelectedItem());
                check(ext.equals(shownProperty), "the property filter emptied: the legacy panel shows '" + shownProperty
                        + "' instead of " + ext);

                // 2. the value filter over the extensions, both orders, and the copy
                List<String> copied = new ArrayList<>();
                for (String text : valueTexts(rcp.shown)) {
                    String what = ext + " filtered by '" + text + "'";
                    legacy = enterValueFilter(what, listFilter, text);
                    rcp.filterValues(text);
                    compareValues(what, legacy, rcp);
                    copied.add(rcp.shown.size() + " values, " + compareCopy(what, copy, rcp));
                    legacy = legacyStep(what + ", sorted alphanumerically",
                            () -> sort.setValue(FacetSort.ALPHANUMERIC.ordinal()));
                    rcp.sort(FacetSort.ALPHANUMERIC);
                    compareValues(what + ", sorted alphanumerically", legacy, rcp);
                    compareCopy(what + ", sorted alphanumerically", copy, rcp);
                    legacy = legacyStep(what + ", sorted by count", () -> sort.setValue(FacetSort.COUNT.ordinal()));
                    rcp.sort(FacetSort.COUNT);
                    compareValues(what + ", sorted by count", legacy, rcp);
                }
                report.add("value filter of " + ext + ": " + String.join(", ", copied)
                        + " (nothing listed: the legacy panel copies an empty text, DV-65)");

                // 3. a count applies the text of the value filter
                List<ValueCount> categories = rcpCount(category, FacetScale.LINEAR, search.getCurrent().engineOrder())
                        .sortedBy(FacetSort.COUNT).shown();
                check(categories.size() >= 3, "fewer than 3 categories in the case");
                String categoryText = fragmentOf(categories);
                setValueFilter(listFilter, categoryText);
                rcp.valueFilterText = categoryText;
                legacy = legacyStep(category + " counted with '" + categoryText + "' in the value filter",
                        () -> props.setSelectedItem(category));
                rcp.count(Trigger.PROPERTY, category, FacetScale.LINEAR);
                compareValues(category + " counted with '" + categoryText + "' in the value filter", legacy, rcp);
                check(rcp.shown.size() < categories.size(), "'" + categoryText + "' kept every category");
                report.add(category + " counted with '" + categoryText + "' in the value filter: " + rcp.shown.size()
                        + " of " + categories.size() + " values");

                // 4. the categories sorted in place: filtered, sorted, unfiltered, sorted and filtered again
                String what = category + " filtered by '" + categoryText + "', sorted alphanumerically";
                legacy = legacyStep(what, () -> sort.setValue(FacetSort.ALPHANUMERIC.ordinal()));
                rcp.sort(FacetSort.ALPHANUMERIC);
                compareValues(what, legacy, rcp);
                what = category + " unfiltered, sorted alphanumerically";
                legacy = enterValueFilter(what, listFilter, "");
                rcp.filterValues("");
                compareValues(what, legacy, rcp);
                what = category + " sorted by count after the alphanumeric order";
                legacy = legacyStep(what, () -> sort.setValue(FacetSort.COUNT.ordinal()));
                rcp.sort(FacetSort.COUNT);
                compareValues(what, legacy, rcp);
                what = category + " filtered by 'a' after the alphanumeric order";
                legacy = enterValueFilter(what, listFilter, "a");
                rcp.filterValues("a");
                compareValues(what, legacy, rcp);
                String inPlace = compareCopy(what, copy, rcp);
                what = category + " unfiltered again";
                legacy = enterValueFilter(what, listFilter, "");
                rcp.filterValues("");
                compareValues(what, legacy, rcp);
                report.add(category + " sorted in place, filtered and sorted in turn: the same order, " + inPlace
                        + " copied with 'a'");

                // 5. values chosen and filtered, "Update", then the value filter
                recountStep(category + ", Update", listing, rcp, Trigger.UPDATE, category, FacetScale.LINEAR,
                        update::doClick);
                int filtered = choose("two categories", listing, rcp, 0, 1);
                String chosenText = rcp.shown.get(1).getVal().toLowerCase(Locale.ROOT);
                report.add(enterWithValuesChosen(category + " filtered by '" + chosenText + "' with two categories"
                        + " chosen and filtered (" + filtered + " items) after Update", listing, rcp, listFilter,
                        chosenText));
                onEdt(() -> list.clearSelection());
                rcp.unchoose();
                rcp.filters.clear(FilterStateService.METADATA);
                rcp.search.refresh();
                compareListing("values unchosen", rcp);

                // 6. the copy after "Update" clears the flag
                recountStep(category + ", Update again", listing, rcp, Trigger.UPDATE, category, FacetScale.LINEAR,
                        update::doClick);
                check(this.<Boolean> panelField("updateAction") && !rcp.recount.keepsSelection(),
                        "Update did not set the flag of the last action");
                compareCopy(category + ", copied after Update", copy, rcp);
                report.add("the copy after Update clears the flag of the last action in both");

                // 7. "Clear" empties both fields
                onEdt(() -> {
                    propsFilter.setText("t176");
                    listFilter.setText("t176");
                });
                AbstractButton reset = panelField("reset");
                onEdt(() -> reset.doClick());
                waitQuiet("the reset");
                check(onEdt(() -> propsFilter.getText()).isEmpty() && onEdt(() -> listFilter.getText()).isEmpty(),
                        "the reset left a text in the filter fields");
                report.add("Clear: both fields empty");
            } finally {
                if (saved != null) {
                    setClipboard(clipboard, saved);
                }
            }
            return FILTERS_LINE + String.join("; ", report);
        }

        // --------------------------------------------------------------
        // T193: the clear of all the filters

        /**
         * T193 (inventory MD-11): the clear of all the filters against the
         * legacy panel. The legacy button calls the {@code clearFilter} of
         * every filterer, the panel among them, then lists the case again
         * ({@code ClearFilterButton.java:55-62}); the RCP clears every slot of
         * {@link FilterStateService}, whose clear-all listener empties the list
         * of {@link RcpPanel} as it empties the one of
         * {@code MetadataPanelPart}, and lists the case again
         * ({@link #clearAllStep}). The legs:
         * <ol>
         * <li>the categories counted, nothing chosen: both lists empty, the
         * group, the property, the sort and the last action stay, and the case
         * is listed again;</li>
         * <li>"Update" after the clear lists the values anew, none chosen;</li>
         * <li>two categories chosen and filtered: the lists and the choices
         * empty, the facet filter goes, the case is listed without it;</li>
         * <li>another sort after the clear lists again, in both panels, the
         * values counted before it (the legacy {@code filteredArray}), none
         * chosen, and so does the sort back;</li>
         * <li>after another clear, the value filter starts from the values
         * counted before it (the legacy {@code array});</li>
         * <li>after another clear, "Update" lists the values anew with the
         * text of the value filter.</li>
         * </ol>
         */
        String clearAll(ICaseSessionManager manager) throws Exception {
            openLegacyPanel();
            LegacyListing listing = new LegacyListing();
            onEdt(() -> {
                App.get().appletListener = listing;
                // the colors of the tabs the panel sets when values are chosen: no tab here
                App.get().dockingControl = new CControl();
            });
            int allIndex = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
            onEdt(() -> groups.setSelectedIndex(allIndex));
            onEdt(() -> {
                listing.updateFileListing();
            });
            FilterStateService filters = new FilterStateService(manager);
            SearchService search = new SearchService(manager, filters);
            int all = search.runSearch("").size();
            RcpPanel rcp = new RcpPanel(filters, search);
            // the panel hears the clear of all the filters, as MetadataPanelPart does
            filters.addClearAllListener(rcp::clearedAll);
            compareListing("the listing of the case", rcp);

            String category = FieldGroups.labelOf(BasicProps.CATEGORY);
            AbstractButton update = panelField("update");
            JTextField listFilter = panelField("listFilter");

            // 1. the categories counted, nothing chosen
            List<iped.app.metadata.ValueCount> legacy = legacyStep(category, () -> props.setSelectedItem(category));
            rcp.count(Trigger.PROPERTY, category, FacetScale.LINEAR);
            compareValues(category, legacy, rcp);
            int counted = rcp.shown.size();
            check(counted >= 3, "fewer than 3 categories in the case");
            report.add(clearAllStep(counted + " categories counted, nothing chosen", listing, rcp, all));

            // 2. "Update" after the clear: the values listed anew, none chosen
            report.add(recountStep("Update after the clear", listing, rcp, Trigger.UPDATE, category, FacetScale.LINEAR,
                    update::doClick));

            // 3. two categories chosen and filtered
            int filtered = choose("two categories", listing, rcp, 0, 2);
            report.add(clearAllStep("two categories chosen and filtered (" + filtered + " items)", listing, rcp, all));

            // 4. another sort after the clear: the values counted before it, listed again
            String what = "sorted alphanumerically after the clear";
            legacy = legacyStep(what, () -> sort.setValue(FacetSort.ALPHANUMERIC.ordinal()));
            rcp.sort(FacetSort.ALPHANUMERIC);
            compareValues(what, legacy, rcp);
            check(rcp.shown.size() == counted, what + ": " + rcp.shown.size() + " values listed, not the " + counted
                    + " counted before the clear");
            what = "sorted by count after the clear";
            legacy = legacyStep(what, () -> sort.setValue(FacetSort.COUNT.ordinal()));
            rcp.sort(FacetSort.COUNT);
            compareValues(what, legacy, rcp);
            report.add("another sort after the clear: the " + counted
                    + " values counted before it listed again in both, none chosen, and again with the sort back");

            // 5. the value filter after another clear starts from the values counted before it
            String text = fragmentOf(rcp.shown);
            clearAllStep("the values the sort listed", listing, rcp, all);
            what = "filtered by '" + text + "' after the clear";
            legacy = enterValueFilter(what, listFilter, text);
            rcp.filterValues(text);
            compareValues(what, legacy, rcp);
            check(!rcp.shown.isEmpty(), what + ": no value listed");
            report.add("the value filter '" + text + "' after the clear: " + rcp.shown.size() + " of the " + counted
                    + " values counted before it in both");

            // 6. "Update" after another clear: the values listed anew, with the text of the value filter
            clearAllStep("the values filtered by '" + text + "'", listing, rcp, all);
            report.add(recountStep("Update after the clear, with '" + text + "' in the value filter", listing, rcp,
                    Trigger.UPDATE, category, FacetScale.LINEAR, update::doClick));
            return CLEAR_ALL_LINE + String.join("; ", report);
        }

        /**
         * The clear of all the filters in both panels (task T193): the legacy
         * button calls the {@code clearFilter} of the panel — among those of
         * every filterer — and then lists the case again; the RCP clears
         * every slot of the filters, whose clear-all listener empties the list
         * of the panel, and lists the case again. Both lists are then empty
         * with nothing chosen, no facet filter is left, both list the
         * {@code all} items of the case, and the group, the property, the sort
         * and the last action are those of before.
         */
        private String clearAllStep(String what, LegacyListing listing, RcpPanel rcp, int all) throws Exception {
            int group = onEdt(() -> groups.getSelectedIndex());
            Object property = onEdt(() -> props.getSelectedItem());
            int order = onEdt(() -> sort.getValue());
            boolean updateBefore = this.<Boolean> panelField("updateAction");
            check(updateBefore != rcp.recount.keepsSelection(), what + ": the last action differs before the clear");

            List<iped.app.metadata.ValueCount> legacy = legacyStep(what + ", every filter cleared", () -> {
                panel.clearFilter();
                listing.updateFileListing();
            });
            rcp.filters.clearAll();
            rcp.search.refresh();

            compareValues(what + ", every filter cleared", legacy, rcp);
            check(legacy.isEmpty(), what + ": the legacy panel lists " + legacy.size() + " values after the clear");
            check(onEdt(() -> list.isSelectionEmpty()), what + ": values chosen in the legacy panel after the clear");
            check(!onEdt(() -> panel.isFiltering()), what + ": the legacy panel filters after the clear");
            check(rcp.filters.getResultSetFilter(FilterStateService.METADATA) == null,
                    what + ": the facet filter of the RCP is applied after the clear");
            compareListing(what + ", listed after the clear", rcp);
            check(rcp.search.getCurrent().size() == all, what + ": the RCP lists " + rcp.search.getCurrent().size()
                    + " items after the clear, not the " + all + " of the case");
            check(onEdt(() -> groups.getSelectedIndex()) == group, what + ": the clear changed the group");
            Object propertyAfter = onEdt(() -> props.getSelectedItem());
            check(Objects.equals(property, propertyAfter),
                    what + ": the clear changed the property from '" + property + "' to '" + propertyAfter + "'");
            check(onEdt(() -> sort.getValue()) == order, what + ": the clear changed the sort");
            boolean updateAfter = this.<Boolean> panelField("updateAction");
            check(updateAfter == updateBefore && rcp.recount.keepsSelection() == !updateBefore,
                    what + ": the clear changed the last action");
            return what + ": every filter cleared, no value listed nor chosen in both, the " + all
                    + " items listed again, the property '" + property + "' kept";
        }

        // --------------------------------------------------------------
        // T224: the rows of the timeline view

        /**
         * T224 (inventories TB-08 and MD-03, divergence DV-04): the facet
         * panel with the timeline view of the table on, against the legacy
         * panel with the legacy {@code TimelineListener} on, a result-set
         * filterer registered before the panel ({@code App.java:852-854}). The
         * legacy listing is {@link LegacyListing} through the filter of the
         * legacy view, then the filter of the panel; the RCP lists through
         * {@link SearchService} with its timeline view on, whose rows the
         * engine expands before the facet filter. The legs:
         * <ol>
         * <li>both list the same rows of the view: the item, the time stamp and
         * the event of each;</li>
         * <li>the time events counted over the rows of the view: the same
         * values and counts (each event of each row);</li>
         * <li>the first event chosen and filtered, then the middle one: the
         * same rows, every one with the event, as many as its count;</li>
         * <li>the first and the last events chosen and filtered: the same
         * rows, every one with one of them;</li>
         * <li>the view off in both, with those events still chosen: the same
         * items.</li>
         * </ol>
         */
        String timeline(ICaseSessionManager manager) throws Exception {
            openLegacyPanel();
            LegacyListing listing = new LegacyListing();
            TimelineListener view = legacyTimeline();
            onEdt(() -> {
                App.get().appletListener = listing;
                // the colors of the tabs the panel sets when values are chosen: no tab here
                App.get().dockingControl = new CControl();
            });
            int allIndex = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
            onEdt(() -> groups.setSelectedIndex(allIndex));
            setLegacyTimeline(view, true);
            listing.timeline = view;
            onEdt(() -> {
                listing.updateFileListing();
            });
            FilterStateService filters = new FilterStateService(manager);
            SearchService search = new SearchService(manager, filters);
            search.runSearch("");
            ResultSet rows = search.setTimelineView(true);
            check(rows.size() > 0 && rows.engineOrder().getItem(0) instanceof TimeItemId,
                    "the RCP lists no row of the timeline view");
            RcpPanel rcp = new RcpPanel(filters, search);
            compareListing("the rows of the timeline view", rcp);
            report.add("the rows of the timeline view of the case: " + rows.size() + " in both");

            String event = FieldGroups.labelOf(BasicProps.TIME_EVENT);
            List<iped.app.metadata.ValueCount> legacy = legacyStep(event, () -> props.setSelectedItem(event));
            rcp.count(Trigger.PROPERTY, event, FacetScale.LINEAR);
            compare(event + " counted over the rows of the timeline view", legacy, rcp.shown);
            int values = rcp.shown.size();
            check(values >= 2, "fewer than 2 time events in the case");
            report.add(values + " time events counted over the rows of the view, the same counts in both");

            // the first event, then the middle one
            for (int row : values > 2 ? new int[] { 0, values / 2 } : new int[] { 0 }) {
                ValueCount chosen = rcp.shown.get(row);
                String what = "the event '" + chosen.getVal() + "'";
                int filtered = choose(what, listing, rcp, row);
                checkRowsOfEvents(what, rcp, List.of(chosen));
                report.add(what + " filtered: " + filtered + " rows of the view in both, as many as it counted");
            }

            // the first and the last events
            List<ValueCount> extremes = List.of(rcp.shown.get(0), rcp.shown.get(values - 1));
            String what = "the events '" + extremes.get(0).getVal() + "' and '" + extremes.get(1).getVal() + "'";
            int filtered = choose(what, listing, rcp, 0, values - 1);
            checkRowsOfEvents(what, rcp, extremes);
            report.add(what + " filtered: " + filtered + " rows of the view in both");

            // the view off in both, the events still chosen
            setLegacyTimeline(view, false);
            onEdt(() -> {
                listing.updateFileListing();
            });
            ResultSet items = search.setTimelineView(false);
            check(items.size() > 0 && !(items.engineOrder().getItem(0) instanceof TimeItemId),
                    "the view off: the RCP still lists rows of the view");
            compareListing("the view off, " + what + " chosen", rcp);
            report.add("the view off, " + what + " chosen: " + items.size() + " items in both");
            return TIMELINE_LINE + String.join("; ", report);
        }

        /**
         * The rows the RCP lists with the events {@code chosen} filtered: rows
         * of the view, every one with one of the events, and, for one event, as
         * many as it counted.
         */
        private void checkRowsOfEvents(String what, RcpPanel rcp, List<ValueCount> chosen) throws IOException {
            MultiSearchResult rows = rcp.search.getCurrent().engineOrder();
            Set<String> events = new LinkedHashSet<>();
            for (ValueCount value : chosen) {
                events.add(value.getVal());
            }
            SortedSetDocValues groups = source.getLeafReader().getSortedSetDocValues(ExtraProperties.TIME_EVENT_GROUPS);
            int others = 0;
            for (int i = 0; i < rows.getLength(); i++) {
                if (!(rows.getItem(i) instanceof TimeItemId row) || Collections.disjoint(events,
                        Arrays.asList(row.getTimeEventValue(groups).split(MetadataAggregator.EVENT_SEPARATOR)))) {
                    others++;
                }
            }
            check(others == 0, what + ": " + others + " of the " + rows.getLength()
                    + " rows listed are not rows of the view with one of the events " + events);
            if (chosen.size() == 1) {
                check(rows.getLength() == chosen.get(0).getCount(), what + ": " + rows.getLength()
                        + " rows listed, " + chosen.get(0).getCount() + " counted");
            }
        }

        /** The legacy timeline view of {@code App}, its toggle a check box that does nothing (the harness switches it). */
        private static TimelineListener legacyTimeline() throws Exception {
            return onEdt(() -> new TimelineListener(new CCheckBox("timeline", null) {
                @Override
                protected void changed() {
                    // the harness switches the view itself (setLegacyTimeline)
                }
            }, null));
        }

        /**
         * Switches the legacy timeline view as its toggle switches its state
         * ({@code TimelineListener.setTimelineTableView}), without the work of
         * the toggle on the legacy table (the columns moved, the sort keys,
         * the listing of {@code App}): {@link LegacyListing} lists.
         */
        private static void setLegacyTimeline(TimelineListener view, boolean on) throws ReflectiveOperationException {
            Field enabled = TimelineListener.class.getDeclaredField("timelineViewEnabled");
            enabled.setAccessible(true);
            enabled.setBoolean(view, on);
        }

        /**
         * The property filter typed in both panels: each text of {@code texts}
         * in the group listed, then in every group (a group chosen with the
         * text in the field). The legacy combos list the properties of
         * {@link Group#facetLabels(String)} and choose the one of
         * {@link FieldGroups#chosenFacetIndex} after a count of
         * {@code lastCounted} (null: none yet), and no text counts.
         */
        private String comparePropertyFilter(String what, List<Group> rcpGroups, List<String> texts,
                String lastCounted, JTextField propsFilter) throws Exception {
            ListModel<?> before = onEdt(() -> list.getModel());
            int compared = 0;
            int listed = 0;
            for (String text : texts) {
                typeProperties(propsFilter, text);
                int current = onEdt(() -> groups.getSelectedIndex());
                compareProperties(what + ", '" + text + "' typed", rcpGroups.get(current), text, lastCounted);
                for (int i = 0; i < rcpGroups.size(); i++) {
                    int index = i;
                    onEdt(() -> groups.setSelectedIndex(index));
                    listed += compareProperties(what + ", '" + text + "' in the group '" + rcpGroups.get(i).label()
                            + "'", rcpGroups.get(i), text, lastCounted);
                    compared++;
                }
            }
            Thread.sleep(QUIET_MILLIS);
            check(onEdt(() -> list.getModel()) == before, what + ": the property filter counted the values again");
            return "property filter " + what + ": " + texts.size() + " texts " + texts + " in the " + rcpGroups.size()
                    + " groups (" + compared + " lists, " + listed + " properties), the same properties and the same"
                    + " property chosen" + (lastCounted == null ? " (none)" : " (" + lastCounted + " when listed)")
                    + ", no count";
        }

        /** The properties the legacy combo lists and the one it chose against the RCP; returns how many. */
        private int compareProperties(String what, Group group, String text, String lastCounted) throws Exception {
            List<String> legacyProperties = onEdt(() -> items(props));
            Object legacyChosen = onEdt(() -> props.getSelectedItem());
            List<String> labels = group.facetLabels(text);
            checkSameList(what, legacyProperties, labels);
            int chosen = FieldGroups.chosenFacetIndex(labels, lastCounted);
            Object expected = chosen < 0 ? null : labels.get(chosen);
            check(Objects.equals(expected, legacyChosen),
                    what + ": the legacy panel chose '" + legacyChosen + "', the RCP '" + expected + "'");
            return labels.size();
        }

        /**
         * A text typed in the legacy property filter: its document listener
         * runs {@code updateProps} while the field has the focus, which the
         * panel never shown here does not get.
         */
        private void typeProperties(JTextField propsFilter, String text) throws Exception {
            Method updateProps = MetadataPanel.class.getDeclaredMethod("updateProps");
            updateProps.setAccessible(true);
            onEdt(() -> {
                propsFilter.setText(text);
                try {
                    updateProps.invoke(panel);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("updateProps failed", e);
                }
            });
        }

        /** {@code text} in the legacy value filter, without the Enter. */
        private void setValueFilter(JTextField listFilter, String text) throws Exception {
            onEdt(() -> listFilter.setText(text));
        }

        /** {@code text} and the Enter in the legacy value filter; returns the values it lists. */
        private List<iped.app.metadata.ValueCount> enterValueFilter(String what, JTextField listFilter, String text)
                throws Exception {
            return legacyStep(what, () -> {
                listFilter.setText(text);
                listFilter.postActionEvent();
            });
        }

        /**
         * The Enter of the value filter with values chosen and filtered after
         * "Update": both panels list the filtered values, the Enter clears the
         * flag of the last action, the same rows are chosen again (the legacy
         * {@code updateList}), nothing is listed again, and the facet filter
         * of the RCP stays the one "Filter" applied, while the legacy panel
         * would filter its next listing by the rows chosen again (DV-65).
         */
        private String enterWithValuesChosen(String what, LegacyListing listing, RcpPanel rcp, JTextField listFilter,
                String text) throws Exception {
            check(this.<Boolean> panelField("updateAction"), what + ": the last action of the legacy panel is not Update");
            int listingsBefore = listing.listings;
            ResultSet listedBefore = rcp.search.getCurrent();
            IResultSetFilter facetFilter = rcp.filters.getResultSetFilter(FilterStateService.METADATA);
            check(facetFilter != null, what + ": no facet filter applied in the RCP");
            List<iped.app.metadata.ValueCount> legacy = enterValueFilter(what, listFilter, text);
            rcp.filterValues(text);
            compareValues(what, legacy, rcp);
            int[] legacyRows = onEdt(() -> list.getSelectedIndices());
            check(legacyRows.length > 0, what + ": the legacy panel chose no value again");
            check(listing.listings == listingsBefore, what + ": the legacy panel listed the case again");
            check(rcp.search.getCurrent() == listedBefore, what + ": the RCP listed the case again");
            check(rcp.filters.getResultSetFilter(FilterStateService.METADATA) == facetFilter,
                    what + ": the facet filter of the RCP changed");
            boolean legacyFilters = onEdt(() -> panel.isFiltering());
            check(legacyFilters, what + ": the legacy panel does not filter by the values chosen again");
            return what + ": " + rcp.shown.size() + " values, rows " + Arrays.toString(legacyRows)
                    + " chosen again in both, nothing listed again; the legacy panel would filter its next listing by"
                    + " them, the RCP keeps the facet filter of the 2 categories (DV-65)";
        }

        /**
         * The values both panels list, the rows they choose and the flag of
         * the last action of each.
         */
        private void compareValues(String what, List<iped.app.metadata.ValueCount> legacy, RcpPanel rcp)
                throws Exception {
            compare(what, legacy, rcp.shown);
            int[] legacyRows = onEdt(() -> list.getSelectedIndices());
            check(Arrays.equals(legacyRows, rcp.chosen), what + ": rows " + Arrays.toString(legacyRows)
                    + " chosen in the legacy panel, " + Arrays.toString(rcp.chosen) + " in the RCP");
            boolean legacyUpdate = this.<Boolean> panelField("updateAction");
            check(legacyUpdate != rcp.recount.keepsSelection(), what + ": the last action was 'Update' in the "
                    + (legacyUpdate ? "legacy panel" : "RCP") + " only");
        }

        /**
         * The copy button of both panels: the legacy one puts the text of the
         * listed values on the system clipboard from a thread of its own; the
         * RCP one copies {@link FacetValues#clipboardText()}. Both clear the
         * flag of the last action. Returns how many lines were copied.
         */
        private String compareCopy(String what, AbstractButton copy, RcpPanel rcp) throws Exception {
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            String sentinel = "T176-SENTINEL-" + System.nanoTime();
            setClipboard(clipboard, sentinel);
            onEdt(() -> copy.doClick());
            String legacyText = waitClipboardChange(clipboard, sentinel, what);
            String rcpText = rcp.copy();
            if (!legacyText.equals(rcpText)) {
                throw new AssertionError(what + ": the legacy panel copied " + describe(legacyText) + ", the RCP "
                        + describe(rcpText) + "\nlegacy: " + legacyText + "\nRCP: " + rcpText);
            }
            boolean legacyUpdate = this.<Boolean> panelField("updateAction");
            check(!legacyUpdate && rcp.recount.keepsSelection(), what + ": the copy left the flag of 'Update'");
            return describe(legacyText);
        }

        private static String describe(String copied) {
            if (copied.isEmpty()) {
                return "an empty text";
            }
            String[] lines = copied.split(System.lineSeparator(), -1);
            boolean ends = copied.endsWith(System.lineSeparator());
            return (ends ? lines.length - 1 : lines.length) + " lines" + (ends ? "" : " (no line separator at the end)");
        }

        /**
         * The texts of the property filter: an upper-case fragment of
         * {@code label} typed key by key, a colon, the fragment after a space
         * (not trimmed), a text no property contains and the empty text.
         */
        private static List<String> propertyTexts(String label) {
            String fragment = label.substring(0, Math.min(3, label.length())).toUpperCase(Locale.ROOT);
            List<String> texts = new ArrayList<>();
            for (int length = 1; length <= fragment.length(); length++) {
                texts.add(fragment.substring(0, length));
            }
            texts.add(":");
            texts.add(" " + fragment.toLowerCase(Locale.ROOT));
            texts.add(NO_MATCH);
            texts.add("");
            return texts;
        }

        /**
         * The texts of the value filter over {@code shown}: the text of the
         * first value with two characters or more, upper case; one letter; a
         * text no value contains; the empty text.
         */
        private static List<String> valueTexts(List<ValueCount> shown) {
            List<String> texts = new ArrayList<>();
            for (ValueCount value : shown) {
                String val = value.getVal();
                if (val != null && val.length() >= 2) {
                    texts.add(val.toUpperCase(Locale.ROOT));
                    break;
                }
            }
            texts.add("e");
            texts.add(NO_MATCH);
            texts.add("");
            return texts;
        }

        /** The first three characters of the text of the first value with three or more, upper case. */
        private static String fragmentOf(List<ValueCount> shown) {
            for (ValueCount value : shown) {
                String val = value.getVal();
                if (val != null && val.length() >= 3) {
                    return val.substring(0, 3).toUpperCase(Locale.ROOT);
                }
            }
            throw new AssertionError("no value with three characters or more");
        }

        private static String readClipboard(Clipboard clipboard) {
            try {
                return (String) clipboard.getData(DataFlavor.stringFlavor);
            } catch (IllegalStateException | UnsupportedFlavorException | IOException e) {
                // another process holds the clipboard, or it holds no text
                return null;
            }
        }

        /** Puts {@code text} on the clipboard, retrying while another process holds it. */
        private static void setClipboard(Clipboard clipboard, String text) throws InterruptedException {
            for (int attempt = 0;; attempt++) {
                try {
                    clipboard.setContents(new StringSelection(text), null);
                    return;
                } catch (IllegalStateException e) {
                    if (attempt >= 20) {
                        throw e;
                    }
                    Thread.sleep(250);
                }
            }
        }

        /** The text on the clipboard once it is no longer {@code sentinel}. */
        private static String waitClipboardChange(Clipboard clipboard, String sentinel, String what)
                throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(COPY_MINUTES);
            while (true) {
                String text = readClipboard(clipboard);
                if (text != null && !text.equals(sentinel)) {
                    return text;
                }
                if (System.nanoTime() > deadline) {
                    throw new AssertionError(what + ": the legacy panel copied nothing in " + COPY_MINUTES + " min");
                }
                Thread.sleep(50);
            }
        }

        /** The rows of the values with the smallest and the largest ord, in ascending order. */
        private static int[] extremeOrds(List<ValueCount> shown) {
            int smallest = 0;
            int largest = 0;
            for (int row = 1; row < shown.size(); row++) {
                if (shown.get(row).getOrd() < shown.get(smallest).getOrd()) {
                    smallest = row;
                }
                if (shown.get(row).getOrd() > shown.get(largest).getOrd()) {
                    largest = row;
                }
            }
            return smallest == largest ? new int[] { smallest }
                    : new int[] { Math.min(smallest, largest), Math.max(smallest, largest) };
        }

        /**
         * The items the legacy table lists ({@code App.ipedResult}) and the
         * RCP lists, in the engine order; for the rows of the timeline view,
         * also the time stamp and the event of each (task T224).
         */
        private void compareListing(String what, RcpPanel rcp) throws ReflectiveOperationException {
            IMultiSearchResult legacy = legacyResult();
            MultiSearchResult listed = rcp.search.getCurrent().engineOrder();
            check(legacy.getLength() == listed.getLength(), what + ": " + legacy.getLength()
                    + " items listed by the legacy panel, " + listed.getLength() + " by the RCP");
            for (int i = 0; i < legacy.getLength(); i++) {
                IItemId legacyItem = legacy.getItem(i);
                IItemId item = listed.getItem(i);
                if (!sameRow(legacyItem, item)) {
                    throw new AssertionError(what + ": item " + i + " listed is " + describe(legacyItem)
                            + " in the legacy panel and " + describe(item) + " in the RCP");
                }
            }
        }

        /** The same item, and for a row of the timeline view the same time stamp and event (task T224). */
        private static boolean sameRow(IItemId legacy, IItemId rcp) {
            if (legacy.getSourceId() != rcp.getSourceId() || legacy.getId() != rcp.getId()) {
                return false;
            }
            if (legacy instanceof TimeItemId legacyRow) {
                return rcp instanceof TimeItemId row && row.getTimeStampOrd() == legacyRow.getTimeStampOrd()
                        && row.getTimeEventOrd() == legacyRow.getTimeEventOrd();
            }
            return !(rcp instanceof TimeItemId);
        }

        /** An item, with the time stamp and the event of a row of the timeline view. */
        private static String describe(IItemId item) {
            return item instanceof TimeItemId row
                    ? item + " at time stamp " + row.getTimeStampOrd() + " of event group " + row.getTimeEventOrd()
                    : String.valueOf(item);
        }

        private static IMultiSearchResult legacyResult() throws ReflectiveOperationException {
            Field field = App.class.getDeclaredField("ipedResult");
            field.setAccessible(true);
            return (IMultiSearchResult) field.get(App.get());
        }

        /**
         * The listing of the legacy application as the legacy panel drives it
         * ({@code AppListener.updateFileListing}, run by
         * {@code UICaseSearcherFilter} and installed by
         * {@code UICaseSearchFilterListener}): the case, the empty query,
         * through the legacy timeline view when it is on (task T224) and the
         * filter of the panel while {@code isFiltering}, which becomes
         * {@code App.ipedResult}. Synchronous, on the thread that asks for it:
         * the event thread, from the listeners of the panel.
         */
        private final class LegacyListing extends AppListener {

            volatile int listings;

            /** The legacy timeline view, a filterer before the panel (task T224), or {@code null}. */
            volatile TimelineListener timeline;

            @Override
            public Future<MultiSearchResult> updateFileListing(Query query) {
                try {
                    MultiSearchResult result = new IPEDSearcher(source, "").multiSearch();
                    TimelineListener view = timeline;
                    if (view != null && view.getFilter() instanceof IResultSetFilter rows) {
                        // the rows of the legacy view, before the filter of the panel (App.java:852-854)
                        result = (MultiSearchResult) rows.filterResult(result);
                    }
                    if (panel.getFilter() instanceof IResultSetFilter filter) {
                        result = (MultiSearchResult) filter.filterResult(result);
                    }
                    setLegacyResult(result);
                    listings++;
                    return CompletableFuture.completedFuture(result);
                } catch (Exception e) {
                    throw new IllegalStateException("the legacy listing failed", e);
                }
            }
        }

        /**
         * The RCP panel as {@code MetadataPanelPart} runs it, without widgets:
         * a count through {@link FacetRecount} (the rows of
         * {@link FacetRecount#rows}; the values chosen again by
         * {@link FacetRecount#restoredRows} unless the last action was
         * "Update"), filtered by the text of the value filter and sorted as
         * chosen (by count unless {@link #sort} changed it), and "Filter" (a
         * {@link ValueCountFilter} in the {@code metadata} slot, then a
         * refresh); the Enter of the value filter, another sort and the copy
         * of task T176.
         */
        private final class RcpPanel {

            final FilterStateService filters;
            final SearchService search;
            final FacetRecount recount = new FacetRecount();
            MetadataAggregator aggregator;
            String field;
            FacetValues values = FacetValues.EMPTY;
            List<ValueCount> shown = List.of();
            int[] chosen = new int[0];
            FacetSort sort = FacetSort.COUNT;

            /** The text of the value filter, which a count applies (task T176). */
            String valueFilterText = "";

            RcpPanel(FilterStateService filters, SearchService search) {
                this.filters = filters;
                this.search = search;
            }

            void count(Trigger trigger, String label, FacetScale countScale) throws IOException {
                FacetRecount.Request request = recount.start(trigger, filters);
                MultiSearchResult rows = recount.rows(request, search, source);
                MetadataAggregator newAggregator = new MetadataAggregator(source);
                countScale.applyTo(newAggregator);
                String newField = FieldGroups.fieldOf(label);
                FacetValues counted = FacetValues.counted(newAggregator.countValues(newField, rows), newAggregator)
                        .filteredBy(valueFilterText).sortedBy(sort);
                aggregator = newAggregator;
                field = newField;
                list(counted);
            }

            /**
             * {@code listValues} of the part: the values replace the listed
             * ones, and unless the last action was "Update" the values equal
             * to the chosen ones are chosen again.
             */
            void list(FacetValues newValues) {
                List<ValueCount> before = chosenValues();
                values = newValues;
                shown = values.shown();
                chosen = recount.keepsSelection() ? FacetRecount.restoredRows(before, shown) : new int[0];
            }

            /** The Enter of the value filter ({@code filterValues} and {@code showFiltered} of the part). */
            void filterValues(String text) {
                recount.otherAction();
                valueFilterText = text;
                list(values.filteredBy(values.filterOf(text)).sortedBy(sort));
            }

            /** Another sort ({@code sortValues} of the part): the chosen values stay chosen. */
            void sort(FacetSort order) {
                sort = order;
                FacetValues sorted = values.sortedBy(order);
                if (sorted == values) {
                    return;
                }
                Set<ValueCount> kept = new HashSet<>(chosenValues());
                values = sorted;
                shown = values.shown();
                List<Integer> rows = new ArrayList<>();
                for (int row = 0; row < shown.size() && rows.size() < kept.size(); row++) {
                    if (kept.contains(shown.get(row))) {
                        rows.add(row);
                    }
                }
                chosen = rows.stream().mapToInt(Integer::intValue).toArray();
            }

            /** The copy button of the part: the text it puts on the clipboard. */
            String copy() {
                recount.otherAction();
                return values.clipboardText();
            }

            /**
             * The clear-all listener of the part ({@code emptyValues}, task
             * T193): no value listed nor chosen, the values counted kept.
             */
            void clearedAll() {
                values = values.cleared();
                shown = values.shown();
                chosen = new int[0];
            }

            void filter(int... rows) {
                chosen = rows.clone();
                Set<Integer> ords = new LinkedHashSet<>();
                for (ValueCount value : chosenValues()) {
                    ords.add(value.getOrd());
                }
                filters.setResultSetFilter(FilterStateService.METADATA, new ValueCountFilter(aggregator, field, ords),
                        field);
                search.refresh();
            }

            void unchoose() {
                chosen = new int[0];
            }

            List<ValueCount> chosenValues() {
                List<ValueCount> values = new ArrayList<>(chosen.length);
                for (int row : chosen) {
                    if (row < shown.size()) {
                        values.add(shown.get(row));
                    }
                }
                return values;
            }
        }

        // --------------------------------------------------------------
        // the legacy panel

        private void openLegacyPanel() throws Exception {
            // App.appCase is still null here: the constructor reads no saved column layout
            ColumnsManager columns = ColumnsManager.getInstance();
            App app = App.get();
            app.appCase = source;
            Method update = ColumnsManager.class.getDeclaredMethod("updateDinamicFields");
            update.setAccessible(true);
            update.invoke(columns);
            onEdt(() -> {
                // the progress dialog the legacy panel shows while it counts
                app.dialogBar = new JDialog() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public void setVisible(boolean visible) {
                        // never shown here
                    }
                };
                panel = new MetadataPanel();
            });
            groups = panelField("groups");
            props = panelField("props");
            sort = panelField("sort");
            scale = panelField("scale");
            list = panelField("list");
        }

        /** The group names and the properties of each group, none chosen before the first count. */
        private void compareGroups(List<Group> rcpGroups) throws Exception {
            int count = onEdt(() -> groups.getItemCount());
            check(count == rcpGroups.size(), "groups: " + count + " in the legacy panel, " + rcpGroups.size()
                    + " in the RCP");
            int properties = 0;
            for (int i = 0; i < count; i++) {
                int index = i;
                Group group = rcpGroups.get(i);
                String legacyName = onEdt(() -> groups.getItemAt(index));
                check(legacyName.equals(group.label()),
                        "group " + i + ": '" + legacyName + "' in the legacy panel, '" + group.label() + "' in the RCP");
                List<String> legacyProperties = onEdt(() -> {
                    groups.setSelectedIndex(index);
                    return items(props);
                });
                checkSameList("properties of the group '" + legacyName + "'", legacyProperties, group.facetLabels());
                Object chosen = onEdt(() -> props.getSelectedItem());
                check(chosen == null, "the legacy panel chose '" + chosen + "' in the group '" + legacyName
                        + "' before the first count");
                properties += legacyProperties.size();
            }
            report.add(count + " groups listing " + properties + " properties, as the legacy combos");
        }

        /**
         * Counts {@code label} over {@code result} in each of {@code scales} in
         * both panels and compares the values in each order the sort toggles
         * to; with {@code recountSorted}, also a count made while the values are
         * sorted alphanumerically.
         */
        private String compareField(String label, MultiSearchResult result, String resultName,
                List<FacetScale> scales, boolean recountSorted) throws Exception {
            setLegacyResult(result);
            if (onEdt(() -> sort.getValue()) != FacetSort.COUNT.ordinal()) {
                legacyStep(label + ": sort by count", () -> sort.setValue(FacetSort.COUNT.ordinal()));
            }
            int firstScale = sliderValue(scales.get(0));
            if (onEdt(() -> scale.getValue()) != firstScale) {
                legacyStep(label + ": scale " + scales.get(0), () -> scale.setValue(firstScale));
            }
            List<iped.app.metadata.ValueCount> legacy = legacyStep(label + ": property chosen",
                    () -> props.setSelectedItem(label));
            List<String> sizes = new ArrayList<>();
            for (int i = 0; i < scales.size(); i++) {
                FacetScale countScale = scales.get(i);
                String what = label + " over the " + resultName + ", " + name(countScale) + " scale";
                if (i > 0) {
                    int value = sliderValue(countScale);
                    legacy = legacyStep(what, () -> scale.setValue(value));
                }
                boolean enabled = onEdt(() -> scale.isEnabled());
                check(enabled == FacetScale.appliesTo(label),
                        what + ": the legacy scale is " + (enabled ? "enabled" : "disabled"));
                FacetValues values = rcpCount(label, countScale, result).sortedBy(FacetSort.COUNT);
                compare(what + ", by count", legacy, values.shown());
                for (FacetSort order : List.of(FacetSort.ALPHANUMERIC, FacetSort.COUNT, FacetSort.ALPHANUMERIC,
                        FacetSort.COUNT)) {
                    legacy = legacyStep(what + ", sorted " + name(order), () -> sort.setValue(order.ordinal()));
                    values = values.sortedBy(order);
                    compare(what + ", toggled to " + name(order), legacy, values.shown());
                }
                sizes.add(name(countScale) + " " + values.size());
            }
            if (recountSorted) {
                FacetScale lastScale = scales.get(scales.size() - 1);
                String what = label + " counted again while sorted alphanumerically";
                legacyStep(what, () -> sort.setValue(FacetSort.ALPHANUMERIC.ordinal()));
                List<iped.app.metadata.ValueCount> recounted = legacyStep(what, () -> props.setSelectedItem(label));
                compare(what, recounted, rcpCount(label, lastScale, result).sortedBy(FacetSort.ALPHANUMERIC).shown());
                legacyStep(label + ": sort by count", () -> sort.setValue(FacetSort.COUNT.ordinal()));
                sizes.add("counted again while sorted alphanumerically");
            }
            return label + " over the " + resultName + ": " + String.join(", ", sizes);
        }

        /**
         * After a count of {@code last}, choosing each group chooses
         * {@code last} when the group lists it, else the first property, and
         * counts nothing.
         */
        private void compareKeptProperty(List<Group> rcpGroups, String last) throws Exception {
            ListModel<?> before = onEdt(() -> list.getModel());
            int keeping = 0;
            for (int i = 0; i < rcpGroups.size(); i++) {
                int index = i;
                Object chosen = onEdt(() -> {
                    groups.setSelectedIndex(index);
                    return props.getSelectedItem();
                });
                List<String> labels = rcpGroups.get(i).facetLabels();
                Object expected = labels.isEmpty() ? null : labels.contains(last) ? last : labels.get(0);
                check(Objects.equals(expected, chosen), "after a count of " + last + ", the legacy panel chose '"
                        + chosen + "' in the group '" + rcpGroups.get(i).label() + "' instead of '" + expected + "'");
                if (labels.contains(last)) {
                    keeping++;
                }
            }
            Thread.sleep(QUIET_MILLIS);
            check(onEdt(() -> list.getModel()) == before, "choosing a group counted the values again");
            report.add(last + " stays chosen in the " + keeping + " groups that list it, the first property in the "
                    + (rcpGroups.size() - keeping) + " others, and no group counts");
        }

        /** "Clear" after a count sorted alphanumerically in the logarithmic scale. */
        private void compareReset(int allIndex, String size) throws Exception {
            onEdt(() -> groups.setSelectedIndex(allIndex));
            legacyStep("size before the reset", () -> props.setSelectedItem(size));
            legacyStep("sorted alphanumerically before the reset",
                    () -> sort.setValue(FacetSort.ALPHANUMERIC.ordinal()));
            int log = sliderValue(FacetScale.LOG);
            legacyStep("logarithmic scale before the reset", () -> scale.setValue(log));
            AbstractButton reset = panelField("reset");
            onEdt(() -> reset.doClick());
            // the reset sorts and counts again in the background: wait until the list is quiet
            waitQuiet("the reset");
            check(onEdt(() -> groups.getSelectedIndex()) == -1, "a group is chosen after the reset");
            check(onEdt(() -> props.getItemCount()) == 0, "properties are listed after the reset");
            check(onEdt(() -> list.getModel().getSize()) == 0, "values are listed after the reset");
            check(onEdt(() -> sort.getValue()) == FacetSort.COUNT.ordinal(), "the reset did not sort by count");
            check(onEdt(() -> scale.getValue()) == sliderValue(FacetScale.LINEAR),
                    "the reset did not choose the linear scale");
            check(panelField("lastPropSel") == null, "the reset kept the property counted last");
            Object chosen = onEdt(() -> {
                groups.setSelectedIndex(allIndex);
                return props.getSelectedItem();
            });
            check(chosen == null, "after the reset the legacy panel chose '" + chosen + "' with the group");
            report.add("Clear: no group, property or value, sort by count, linear scale, no property chosen with the"
                    + " next group");
        }

        /**
         * Runs {@code action} on the event thread and waits until the legacy
         * panel lists new values (a count or a sort ends with a new list
         * model); returns them.
         */
        private List<iped.app.metadata.ValueCount> legacyStep(String what, Runnable action) throws Exception {
            AtomicReference<ListModel<?>> before = new AtomicReference<>();
            onEdt(() -> {
                before.set(list.getModel());
                action.run();
            });
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(LEGACY_STEP_MINUTES);
            while (true) {
                List<iped.app.metadata.ValueCount> shown = onEdt(
                        () -> list.getModel() == before.get() ? null : modelOf(list));
                if (shown != null) {
                    return shown;
                }
                if (System.nanoTime() > deadline) {
                    throw new AssertionError(what + ": the legacy panel listed no new values in "
                            + LEGACY_STEP_MINUTES + " min");
                }
                Thread.sleep(20);
            }
        }

        /** Waits until the list of the legacy panel stays unchanged for {@value #QUIET_MILLIS} ms. */
        private void waitQuiet(String what) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(LEGACY_STEP_MINUTES);
            ListModel<?> last = null;
            long quietSince = System.nanoTime();
            while (System.nanoTime() - quietSince < TimeUnit.MILLISECONDS.toNanos(QUIET_MILLIS)) {
                ListModel<?> now = onEdt(() -> list.getModel());
                if (now != last) {
                    last = now;
                    quietSince = System.nanoTime();
                }
                if (System.nanoTime() > deadline) {
                    throw new AssertionError(what + ": the legacy panel kept changing its list");
                }
                Thread.sleep(50);
            }
        }

        /** The result the legacy panel counts over ({@code App.ipedResult}, the listed result). */
        private static void setLegacyResult(MultiSearchResult result) throws ReflectiveOperationException {
            Field field = App.class.getDeclaredField("ipedResult");
            field.setAccessible(true);
            field.set(App.get(), result);
        }

        @SuppressWarnings("unchecked")
        private <T> T panelField(String name) throws ReflectiveOperationException {
            Field field = MetadataPanel.class.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(panel);
        }

        /** Position of the legacy scale slider: from -1 (no ranges) to 1 (logarithmic), the order of {@link FacetScale}. */
        private static int sliderValue(FacetScale countScale) {
            return countScale.ordinal() - 1;
        }

        // --------------------------------------------------------------
        // the RCP side

        /** What {@code MetadataPanelPart} counts for the property {@code label} in {@code countScale}. */
        private FacetValues rcpCount(String label, FacetScale countScale, MultiSearchResult result)
                throws IOException {
            MetadataAggregator aggregator = new MetadataAggregator(source);
            countScale.applyTo(aggregator);
            List<ValueCount> counts = aggregator.countValues(FieldGroups.fieldOf(label), result);
            return FacetValues.counted(counts, aggregator);
        }

        /**
         * Up to {@value #NUMERIC_FIELDS_PER_KIND} numeric properties of each
         * kind besides {@code size}, in the order of the All group, among those
         * with values in {@code listing}.
         */
        private List<String> otherNumericFields(List<String> allLabels, MultiSearchResult listing) throws IOException {
            Map<String, List<String>> byKind = new LinkedHashMap<>();
            for (String kind : List.of("integer", "float", "double")) {
                byKind.put(kind, new ArrayList<>());
            }
            for (String label : allLabels) {
                String field = FieldGroups.fieldOf(label);
                if (!IndexItem.isNumeric(field) || BasicProps.LENGTH.equals(field)) {
                    continue;
                }
                String kind = IndexItem.isFloat(field) ? "float" : IndexItem.isDouble(field) ? "double" : "integer";
                List<String> chosen = byKind.get(kind);
                if (chosen.size() < NUMERIC_FIELDS_PER_KIND && rcpCount(label, FacetScale.LINEAR, listing).size() > 0) {
                    chosen.add(label);
                }
            }
            List<String> fields = new ArrayList<>();
            byKind.values().forEach(fields::addAll);
            report.add("other numeric properties: " + byKind);
            return fields;
        }

        /**
         * Properties of other kinds with values in {@code listing}: categories,
         * money, extension, content type, a date, the time event, the YARA tags
         * and the first regex and YARA match fields with values.
         */
        private List<String> otherFields(List<String> allLabels, MultiSearchResult listing) throws IOException {
            List<String> wanted = new ArrayList<>();
            for (String field : List.of(BasicProps.CATEGORY, MetadataAggregator.MONEY_FIELD, BasicProps.EXT,
                    BasicProps.CONTENTTYPE, BasicProps.MODIFIED, BasicProps.TIME_EVENT, ExtraProperties.YARA_TAGS)) {
                wanted.add(FieldGroups.labelOf(field));
            }
            String regex = firstWithValues(allLabels, RegexTask.REGEX_PREFIX, MetadataAggregator.MONEY_FIELD, listing);
            String yara = firstWithValues(allLabels, ExtraProperties.YARA_MATCH_PREFIX, null, listing);
            List<String> fields = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            for (String label : wanted) {
                if (allLabels.contains(label) && rcpCount(label, FacetScale.LINEAR, listing).size() > 0) {
                    fields.add(label);
                } else {
                    missing.add(label);
                }
            }
            for (String label : new String[] { regex, yara }) {
                if (label != null) {
                    fields.add(label);
                }
            }
            report.add("properties of other kinds: " + fields + (missing.isEmpty() ? "" : ", without values " + missing)
                    + (regex == null ? ", no regex field with values" : "")
                    + (yara == null ? ", no YARA match field with values" : ""));
            return fields;
        }

        private String firstWithValues(List<String> allLabels, String prefix, String except,
                MultiSearchResult listing) throws IOException {
            for (String label : allLabels) {
                if (label.startsWith(prefix) && !label.equals(except)
                        && rcpCount(label, FacetScale.LINEAR, listing).size() > 0) {
                    return label;
                }
            }
            return null;
        }

        // --------------------------------------------------------------
        // comparisons

        /** Same values in the same order: kind, ordinal, count and the text the panels show. */
        private static void compare(String what, List<iped.app.metadata.ValueCount> legacy, List<ValueCount> rcp) {
            for (int i = 0; i < Math.min(legacy.size(), rcp.size()); i++) {
                iped.app.metadata.ValueCount legacyValue = legacy.get(i);
                ValueCount rcpValue = rcp.get(i);
                if (!legacyValue.getClass().getSimpleName().equals(rcpValue.getClass().getSimpleName())
                        || legacyValue.getOrd() != rcpValue.getOrd() || legacyValue.getCount() != rcpValue.getCount()
                        || !legacyValue.toString().equals(rcpValue.toString())) {
                    throw new AssertionError(String.format(Locale.ROOT,
                            "%s: row %d is %s '%s' (ord %d) in the legacy panel and %s '%s' (ord %d) in the RCP", what,
                            i, legacyValue.getClass().getSimpleName(), legacyValue, legacyValue.getOrd(),
                            rcpValue.getClass().getSimpleName(), rcpValue, rcpValue.getOrd()));
                }
            }
            check(legacy.size() == rcp.size(),
                    what + ": " + legacy.size() + " values in the legacy panel, " + rcp.size() + " in the RCP");
        }

        private static void checkSameList(String what, List<String> legacy, List<String> rcp) {
            for (int i = 0; i < Math.min(legacy.size(), rcp.size()); i++) {
                check(legacy.get(i).equals(rcp.get(i)), what + ": item " + i + " is '" + legacy.get(i)
                        + "' in the legacy panel and '" + rcp.get(i) + "' in the RCP");
            }
            check(legacy.size() == rcp.size(),
                    what + ": " + legacy.size() + " in the legacy panel, " + rcp.size() + " in the RCP");
        }

        private static void check(boolean condition, String message) {
            if (!condition) {
                throw new AssertionError(message);
            }
        }

        private static String name(Enum<?> option) {
            return option.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        }

        // --------------------------------------------------------------
        // Swing

        private static List<String> items(JComboBox<String> combo) {
            List<String> items = new ArrayList<>(combo.getItemCount());
            for (int i = 0; i < combo.getItemCount(); i++) {
                items.add(combo.getItemAt(i));
            }
            return items;
        }

        private static List<iped.app.metadata.ValueCount> modelOf(JList<iped.app.metadata.ValueCount> list) {
            ListModel<iped.app.metadata.ValueCount> model = list.getModel();
            List<iped.app.metadata.ValueCount> values = new ArrayList<>(model.getSize());
            for (int i = 0; i < model.getSize(); i++) {
                values.add(model.getElementAt(i));
            }
            return values;
        }

        private static void onEdt(Runnable action) throws Exception {
            onEdt(() -> {
                action.run();
                return null;
            });
        }

        private static <T> T onEdt(Supplier<T> action) throws Exception {
            AtomicReference<T> value = new AtomicReference<>();
            try {
                SwingUtilities.invokeAndWait(() -> value.set(action.get()));
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Error error) {
                    throw error;
                }
                if (cause instanceof Exception exception) {
                    throw exception;
                }
                throw e;
            }
            return value.get();
        }
    }
}
