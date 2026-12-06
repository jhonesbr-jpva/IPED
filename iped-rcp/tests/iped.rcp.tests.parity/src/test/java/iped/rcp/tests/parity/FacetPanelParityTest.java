package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.JSlider;
import javax.swing.ListModel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.app.ui.App;
import iped.app.ui.MetadataPanel;
import iped.app.ui.columns.ColumnsManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.engine.task.regex.RegexTask;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.metadata.FacetScale;
import iped.rcp.core.metadata.FacetSort;
import iped.rcp.core.metadata.FacetValues;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.rcp.core.metadata.MetadataAggregator;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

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
    static final String SKIP_LINE = "T109-FACET-SKIP ";
    static final String FAILED_LINE = "T109-FACET-FAILED ";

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

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: {@code <case>}. Prints the result line, or
     * the reason to skip; on a failure it prints the failure and exits with
     * status 1.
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
                out.println(new Comparison(session.getSource()).run());
            } catch (Throwable e) {
                LOGGER.error("T109 facet panel comparison failed", e);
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
