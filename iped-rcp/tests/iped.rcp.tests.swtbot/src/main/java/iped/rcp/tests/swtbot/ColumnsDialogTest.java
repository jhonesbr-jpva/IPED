package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.IndexableField;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTreeItem;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.engine.config.AnalysisConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.LoadIndexFields;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;

/**
 * Columns dialog grouped as the legacy one (task T097, parity inventory TB-07,
 * FR-007): the dialog opened from the results table lists the legacy groups,
 * in the legacy order, each with the fields the RCP {@link FieldGroups} gives
 * the open case in the order the legacy dialog lists them; the YARA group
 * lists the {@code yara:*} fields of the case. The groups themselves are
 * compared with the legacy {@code ColumnsManager} by the parity harness
 * ({@code ColumnGroupsParityTest}).
 *
 * <p>
 * Also checks that a field shown from one group is checked in every group
 * that lists it, and that OK applies the columns (T018 persistence); the
 * column added by the test is removed again through the dialog.
 *
 * <p>
 * Task T162 (TB-12, TB-13): the name filter of the dialog keeps, in every
 * group, the fields whose label contains the typed text (trimmed, ignoring
 * case), and Enter in it does not press OK; the "manage columns automatically"
 * check box starts on (the {@code autoManageCols} of the case configuration,
 * as the box showed the first time the class opened the dialog, in any test
 * order), and with it a search for the folders of the case makes the columns
 * follow the legacy sample of the result, while with it off the search leaves
 * the columns alone. The test puts the columns and the box back through the
 * dialog.
 *
 * <p>
 * Task T164: with a sort chosen on a column header, each search arrives sorted
 * by its keys and the columns still follow it, sampled in the engine order of
 * its rows; a click on a header leaves the columns alone. That test reopens
 * the case at the end: the sort keys belong to the session.
 */
public class ColumnsDialogTest {

    /** SWTBot widget ids (contract of this test with the views bundle). */
    public static final String RESULTS_TABLE_ID = "iped.rcp.views.results.table";
    public static final String GROUPS_TREE_ID = "iped.rcp.views.columns.groups";
    public static final String COLUMNS_TABLE_ID = "iped.rcp.views.columns.order";
    public static final String FILTER_ID = "iped.rcp.views.columns.filter";
    public static final String AUTO_MANAGE_ID = "iped.rcp.views.columns.automanage";

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;

    /** Legacy {@code ColumnsManager.getUsedCols}: one sampled item every size / 50. */
    private static final int LEGACY_SAMPLE_DIVISOR = 50;

    /** First columns the automatic management never hides (legacy firstColsToPin without the fixed columns). */
    private static final int PINNED_COLUMNS = 8;

    /**
     * State of the "manage columns automatically" box the first time a test
     * of this class opened the dialog. No other test class opens it, so this
     * is the default of the window, whatever the order of the tests; the
     * tests that change the box put it back as they found it.
     */
    private static Boolean boxAtFirstOpen;

    private final SWTBot bot = MainWindow.bot();

    private CaseSession session;

    @Before
    public void caseOpen() {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the columns dialog test",
                caseDir != null && !caseDir.isBlank());
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        session = sessions.getSession();
        assertNotNull("no open case session", session);
    }

    @Test
    public void theDialogListsTheLegacyGroupsWithTheCaseFields() {
        List<Group> expected = FieldGroups.of(session.getSource());
        List<String> caseYara = yaraFieldsOfTheCase();

        SWTBotShell dialog = openDialog();
        try {
            SWTBotTree tree = dialog.bot().treeWithId(GROUPS_TREE_ID);
            SWTBotTreeItem[] groupNodes = tree.getAllItems();
            List<String> expectedNames = new ArrayList<>();
            for (Group group : expected) {
                expectedNames.add(group.label());
            }
            assertEquals("one node per legacy group", FieldGroups.GROUP_KEYS.size(), groupNodes.length);
            assertEquals("the legacy groups, in the legacy order", expectedNames, texts(groupNodes));

            for (int i = 0; i < groupNodes.length; i++) {
                groupNodes[i].expand();
                assertEquals("fields of the group '" + expectedNames.get(i) + "', in the legacy dialog order",
                        labels(expected.get(i).displayOrder()), groupNodes[i].getNodes());
            }

            int yara = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.YARA_GROUP);
            assertEquals("the YARA group must list the yara:* fields of the case", new TreeSet<>(labels(caseYara)),
                    new TreeSet<>(groupNodes[yara].getNodes()));

            // a field shown from one group is checked in every group that
            // lists it ("All" lists every index field), and back
            String field = hiddenField(expected, caseYara);
            String label = FieldGroups.labelOf(field);
            int all = FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP);
            SWTBotTreeItem groupNode = groupNodes[groupOf(expected, field)];
            SWTBotTable columns = dialog.bot().tableWithId(COLUMNS_TABLE_ID);
            assertFalse(label + " must start hidden", columns.containsItem(label));
            groupNode.getNode(label).check();
            assertTrue(label + " must be appended to the columns", columns.containsItem(label));
            assertTrue(label + " must be shown", columns.getTableItem(label).isChecked());
            assertTrue(label + " must be checked in the All group", groupNodes[all].getNode(label).isChecked());
            columns.getTableItem(label).uncheck();
            assertFalse(label + " must be unchecked in its group", groupNode.getNode(label).isChecked());
            assertFalse(label + " must be unchecked in the All group", groupNodes[all].getNode(label).isChecked());
        } finally {
            dialog.bot().button(IDialogConstants.CANCEL_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
        }
    }

    @Test
    public void okShowsTheCheckedFieldAndUncheckingHidesItAgain() {
        List<Group> groups = FieldGroups.of(session.getSource());
        String field = hiddenField(groups, yaraFieldsOfTheCase());
        String label = FieldGroups.labelOf(field);
        assertFalse(field + " must start hidden", resultColumns().contains(field));

        setShown(groups, field, true);
        try {
            waitUntil("OK must add the column of " + field, () -> resultColumns().contains(field), UI_TIMEOUT_MS);
        } finally {
            setShown(groups, field, false);
        }
        waitUntil("OK must remove the column of " + label, () -> !resultColumns().contains(field), UI_TIMEOUT_MS);
    }

    /**
     * T162 (TB-12): the name filter keeps, in every group, the fields whose
     * label contains the text, trimmed and ignoring case; the groups without
     * a match leave the tree while it filters, and Enter in the filter does
     * not press OK. Also the legacy texts of the filter hint and of the TB-13
     * check box, on by default.
     */
    @Test
    public void theNameFilterKeepsTheFieldsWhoseLabelContainsTheText() {
        List<Group> groups = FieldGroups.of(session.getSource());
        String needle = filterNeedle(groups);
        AnalysisConfig analysis = ConfigurationManager.get().findObject(AnalysisConfig.class);
        assertNotNull("the configuration of the case must be loaded", analysis);
        SWTBotShell dialog = openDialog();
        try {
            SWTBotCheckBox autoManage = dialog.bot().checkBoxWithId(AUTO_MANAGE_ID);
            assertEquals("legacy label of the check box", Messages.getString("ColumnsManager.AutoManageCols"),
                    autoManage.getText());
            // whatever test opened the dialog first saw the default: no other test class opens it
            assertEquals("the first time the dialog opened, the box showed autoManageCols of the case",
                    Boolean.valueOf(analysis.isAutoManageCols()), boxAtFirstOpen);
            assertTrue("on by default (autoManageCols of the reference case, the legacy default)", boxAtFirstOpen);
            assertEquals("the tests put the box back as they found it", boxAtFirstOpen.booleanValue(),
                    autoManage.isChecked());

            SWTBotText filter = dialog.bot().textWithId(FILTER_ID);
            assertEquals("legacy hint of the filter", Messages.getString("ColumnsManager.Filter"),
                    UIThreadRunnable.syncExec((StringResult) () -> filter.widget.getMessage()));

            // the legacy filter trims the typed text and ignores case
            filter.setText("  " + needle.toUpperCase(Locale.ROOT) + " ");
            List<String> expectedGroups = new ArrayList<>();
            List<List<String>> expectedLabels = new ArrayList<>();
            for (Group group : groups) {
                List<String> labels = new ArrayList<>();
                for (String field : group.displayOrder()) {
                    String label = FieldGroups.labelOf(field);
                    if (label.toLowerCase().contains(needle.toLowerCase())) {
                        labels.add(label);
                    }
                }
                if (!labels.isEmpty()) {
                    expectedGroups.add(group.label());
                    expectedLabels.add(labels);
                }
            }
            assertFalse("the filter text must match some field: " + needle, expectedGroups.isEmpty());
            SWTBotTree tree = dialog.bot().treeWithId(GROUPS_TREE_ID);
            waitUntil("only the groups with a field matching '" + needle + "' must be listed",
                    () -> texts(tree.getAllItems()).equals(expectedGroups), UI_TIMEOUT_MS);
            SWTBotTreeItem[] nodes = tree.getAllItems();
            for (int i = 0; i < nodes.length; i++) {
                assertTrue("a group with matches is expanded while filtering: " + expectedGroups.get(i),
                        nodes[i].isExpanded());
                assertEquals("fields of '" + expectedGroups.get(i) + "' matching '" + needle + "'",
                        expectedLabels.get(i), nodes[i].getNodes());
            }

            // Enter in the filter must not press OK, the default button of the dialog: the filter
            // vetoes the RETURN traversal, which ends the walk SWT makes up to the shell (a native
            // key press would depend on the focus of the desktop)
            assertFalse("Enter in the filter must not reach the default button",
                    traversalGoesOn(filter, SWT.TRAVERSE_RETURN));
            assertTrue("Tab must still leave the filter", traversalGoesOn(filter, SWT.TRAVERSE_TAB_NEXT));

            filter.setText("");
            waitUntil("clearing the filter must list every group again",
                    () -> tree.getAllItems().length == FieldGroups.GROUP_KEYS.size(), UI_TIMEOUT_MS);
        } finally {
            dialog.bot().button(IDialogConstants.CANCEL_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
        }
    }

    /**
     * T162 (TB-13): with the check box off a search keeps the columns; with it
     * on, a search for the folders of the case (neither the whole case nor
     * empty) shows every field the legacy sample of the result uses (one item
     * every size / 50, stored fields read here directly from the index) and
     * keeps no other column but the first ones and the size; the listing of
     * the whole case keeps the columns. The columns and the box are put back
     * through the dialog.
     */
    @Test
    public void theColumnsFollowEachSearchWhileTheBoxIsOn() throws IOException {
        List<Group> groups = FieldGroups.of(session.getSource());
        List<String> original = resultColumns();
        String folders = BasicProps.ISDIR + ":true";
        SWTBot main = mainWindow().bot();
        boolean initial = setAutoManage(false);
        try {
            checkTheColumnsFollowTheSearches(groups, original, folders, main, null);
        } finally {
            // the box as this test found it, so that the default can be checked in any test order
            setAutoManage(initial);
        }
    }

    /**
     * T164 with T162 (TB-13): with a sort chosen before the searches (a click
     * on the name header), each search arrives sorted by its keys and the
     * columns still follow it while the box is on, as in the legacy UI, which
     * puts the sort keys back on each new result and then arranges the
     * columns ({@code UICaseSearchFilterListener.java:52-61}) by a sample of
     * its rows in the engine order; a click on a header sorts the listed rows
     * without touching the columns, and the next search arranges them again.
     * The case is reopened at the end, which drops the sort.
     */
    @Test
    public void theColumnsFollowEachSortedSearchAndAHeaderClickLeavesThem() throws IOException {
        List<Group> groups = FieldGroups.of(session.getSource());
        List<String> original = resultColumns();
        String folders = BasicProps.ISDIR + ":true";
        SWTBot main = mainWindow().bot();
        boolean initial = setAutoManage(false);
        try {
            SWTBotTable table = SearchBarDriver.runSearch(main, folders, SEARCH_TIMEOUT_MS);
            assertEquals("with the box off a search keeps the columns", original, resultColumns());
            SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
            assertEquals("a click on a header keeps the columns", original, resultColumns());
            checkTheColumnsFollowTheSearches(groups, original, folders, main, BasicProps.NAME);
            checkAHeaderClickLeavesTheColumns(groups, original, folders, main, table);
        } finally {
            try {
                setAutoManage(initial);
            } finally {
                // the sort keys belong to the session: the next tests list in the engine order
                SearchBarDriver.reopenCase(main, OPEN_TIMEOUT_MS);
            }
        }
    }

    /**
     * @param sortedBy the field of the sort the searches carry (T164), or null
     *                 when no sort was chosen
     */
    private void checkTheColumnsFollowTheSearches(List<Group> groups, List<String> original, String folders,
            SWTBot main, String sortedBy) throws IOException {
        try {
            SearchBarDriver.runSearch(main, folders, SEARCH_TIMEOUT_MS);
            assertSortedBy(service(SearchService.class).getCurrent(), sortedBy);
            assertEquals("with the box off a search keeps the columns", original, resultColumns());

            setAutoManage(true);
            SearchBarDriver.runSearch(main, folders, SEARCH_TIMEOUT_MS);
            ResultSet result = service(SearchService.class).getCurrent();
            assumeTrue("the case must have folders, and not only folders",
                    result.size() > 0 && result.size() < session.getSource().getTotalItems());
            assertSortedBy(result, sortedBy);
            NavigableSet<String> used = legacySample(result);
            List<String> shown = resultColumns();
            for (String field : used) {
                assertTrue(field + " is used by the sampled folders and must be shown: " + shown,
                        shown.contains(field));
            }
            List<String> first = original.subList(0, Math.min(PINNED_COLUMNS, original.size()));
            for (String field : shown) {
                assertTrue(field + " is shown although the sample does not use it, and it is neither one of the "
                        + "first columns nor the size", used.contains(field) || first.contains(field)
                                || BasicProps.LENGTH.equals(field));
            }
            for (String field : original) {
                assertFalse(field + " is used by the sample but was hidden",
                        !shown.contains(field) && used.contains(field));
            }
            // without message, communication or UFED columns to move: the kept
            // columns as they were, then the new ones in the order of the sample
            List<String> added = new ArrayList<>();
            for (String field : used) {
                if (!original.contains(field)) {
                    added.add(field);
                }
            }
            if (Stream.concat(added.stream(), shown.stream()).noneMatch(ColumnsDialogTest::movesForward)) {
                List<String> expected = new ArrayList<>();
                for (String field : original) {
                    if (shown.contains(field)) {
                        expected.add(field);
                    }
                }
                expected.addAll(added);
                assertEquals("the kept columns first, then the used fields", expected, shown);
            }
        } finally {
            setAutoManage(true);
            restoreColumns(groups, original);
        }
        assertEquals("the columns are put back", original, resultColumns());

        SearchBarDriver.runSearch(main, "", SEARCH_TIMEOUT_MS);
        assertEquals("the listing of the whole case keeps the columns", original, resultColumns());
    }

    /**
     * T164 with T162: with the box on, a field the sample of the search does
     * not use, shown through the dialog, stays after a click on a header (a
     * sort leaves the columns alone, as the legacy header click), and the next
     * search, sorted by the keys of that click, hides it again (the columns
     * still follow the searches). The columns are put back through the dialog.
     */
    private void checkAHeaderClickLeavesTheColumns(List<Group> groups, List<String> original, String folders,
            SWTBot main, SWTBotTable table) throws IOException {
        try {
            setAutoManage(true);
            SearchBarDriver.runSearch(main, folders, SEARCH_TIMEOUT_MS);
            String unused = fieldOutside(groups, legacySample(service(SearchService.class).getCurrent()));
            setShown(groups, unused, true);
            List<String> shown = resultColumns();
            assertTrue(unused + " must be shown: " + shown, shown.contains(unused));

            SearchBarDriver.sortByHeader(main, table, BasicProps.NAME, SEARCH_TIMEOUT_MS);
            assertEquals("a click on a header must not touch the columns", shown, resultColumns());

            SearchBarDriver.runSearch(main, folders, SEARCH_TIMEOUT_MS);
            assertSortedBy(service(SearchService.class).getCurrent(), BasicProps.NAME);
            assertFalse(unused + " is not used by the sample of the search: the search must hide it",
                    resultColumns().contains(unused));
        } finally {
            restoreColumns(groups, original);
        }
        assertEquals("the columns are put back", original, resultColumns());
    }

    /**
     * The sort a search carries (task T164): the keys of the sort chosen before
     * it, or none; never marked as a sort. Sorted, its rows keep the engine
     * order, which the sample of the automatic columns walks, as the legacy
     * table model under its sorted view.
     *
     * @param sortedBy the field of the sort chosen before the search, or null
     */
    private void assertSortedBy(ResultSet result, String sortedBy) throws IOException {
        assertFalse("a search is not a sort, even sorted", result.fromSort());
        assertEquals("the sort keys of the search", sortedBy, result.sortField());
        if (sortedBy == null) {
            return;
        }
        FilterStateService filters = service(FilterStateService.class);
        assertFalse("no filter may be active for the engine order check: " + filters.getActiveFilters(),
                filters.hasFilters());
        MultiSearchResult engine = new IPEDSearcher(session.getSource(), result.queryText()).multiSearch();
        MultiSearchResult engineOrder = result.engineOrder();
        assertEquals("rows of the engine order", engine.getLength(), engineOrder.getLength());
        for (int i = 0; i < engine.getLength(); i++) {
            assertEquals("row " + i + " of the engine order of '" + result.queryText() + "'", engine.getItem(i),
                    engineOrder.getItem(i));
        }
    }

    /**
     * A field the results table does not show and {@code used} does not hold:
     * a {@code yara:*} field when the case has one, otherwise the first such
     * field of the "All" group.
     */
    private String fieldOutside(List<Group> groups, Set<String> used) {
        List<String> shown = resultColumns();
        List<String> candidates = new ArrayList<>(yaraFieldsOfTheCase());
        candidates.addAll(groups.get(FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP)).fields());
        for (String candidate : candidates) {
            if (!shown.contains(candidate) && !used.contains(candidate)) {
                return candidate;
            }
        }
        throw new AssertionError("every field of the case is shown or used by the sample");
    }

    /**
     * Turns the automatic columns on or off in the dialog and presses OK.
     *
     * @return the state the check box had when the dialog opened
     */
    private boolean setAutoManage(boolean on) {
        SWTBotShell dialog = openDialog();
        SWTBotCheckBox box = dialog.bot().checkBoxWithId(AUTO_MANAGE_ID);
        boolean found = box.isChecked();
        if (found != on) {
            if (on) {
                box.select();
            } else {
                box.deselect();
            }
        }
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
        return found;
    }

    /** Whether the listeners of {@code text} let a traversal of kind {@code detail} go on. */
    private static boolean traversalGoesOn(SWTBotText text, int detail) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            Event event = new Event();
            event.detail = detail;
            event.doit = true;
            text.widget.notifyListeners(SWT.Traverse, event);
            return event.doit;
        });
    }

    /**
     * Puts the columns back to {@code original} through the dialog: checks the
     * hidden ones again, unchecks the added ones, moves each one up to its
     * place and presses OK.
     */
    private void restoreColumns(List<Group> groups, List<String> original) {
        if (original.equals(resultColumns())) {
            return;
        }
        SWTBotShell dialog = openDialog();
        boolean ok = false;
        try {
            SWTBotTable rows = dialog.bot().tableWithId(COLUMNS_TABLE_ID);
            SWTBotTreeItem[] groupNodes = dialog.bot().treeWithId(GROUPS_TREE_ID).getAllItems();
            for (String field : original) {
                int row = rowIndex(rows, field);
                if (row < 0 || !rows.getTableItem(row).isChecked()) {
                    SWTBotTreeItem groupNode = groupNodes[groupOf(groups, field)];
                    groupNode.expand();
                    groupNode.getNode(FieldGroups.labelOf(field)).check();
                }
            }
            for (int row = 0; row < rows.rowCount(); row++) {
                if (!original.contains(rowField(rows, row)) && rows.getTableItem(row).isChecked()) {
                    rows.getTableItem(row).uncheck();
                }
            }
            SWTBotButton up = dialog.bot().button(Messages.getString("ColumnsDialog.MoveUp"));
            for (int target = 0; target < original.size(); target++) {
                for (int row = rowIndex(rows, original.get(target)); row > target; row--) {
                    rows.select(row);
                    up.click();
                }
            }
            dialog.bot().button(IDialogConstants.OK_LABEL).click();
            ok = true;
        } finally {
            if (!ok) {
                dialog.bot().button(IDialogConstants.CANCEL_LABEL).click();
            }
            bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
        }
    }

    /** Index of the row of {@code field} in the column list of the dialog, -1 when absent. */
    private static int rowIndex(SWTBotTable rows, String field) {
        return UIThreadRunnable.syncExec((Result<Integer>) () -> {
            TableItem[] items = rows.widget.getItems();
            for (int i = 0; i < items.length; i++) {
                if (field.equals(items[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
    }

    private static String rowField(SWTBotTable rows, int row) {
        return UIThreadRunnable.syncExec((StringResult) () -> (String) rows.widget.getItem(row).getData());
    }

    /**
     * The fields the legacy {@code ColumnsManager.getUsedCols} finds in a
     * result: the index fields stored in every size / 50-th item, in a set
     * that ignores case and accents. The legacy code walks its table model,
     * which keeps the engine order under a sorted view: the sample walks the
     * engine order of the result set (task T164).
     */
    private NavigableSet<String> legacySample(ResultSet resultSet) throws IOException {
        IPEDMultiSource source = session.getSource();
        MultiSearchResult result = resultSet.engineOrder();
        Set<String> indexFields = new HashSet<>(Arrays.asList(LoadIndexFields.getFields(source.getAtomicSources())));
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        NavigableSet<String> used = new TreeSet<>(collator);
        int interval = Math.max(1, result.getLength() / LEGACY_SAMPLE_DIVISOR);
        for (int i = 0; i < result.getLength(); i += interval) {
            Document doc = source.getReader().document(source.getLuceneId(result.getItem(i)));
            for (IndexableField field : doc.getFields()) {
                if (indexFields.contains(field.name())) {
                    used.add(field.name());
                }
            }
        }
        return used;
    }

    /** Columns the legacy rule moves next to the first ones: message, communication and UFED. */
    private static boolean movesForward(String field) {
        return field.startsWith(ExtraProperties.MESSAGE_PREFIX) || field.startsWith(ExtraProperties.COMMUNICATION_PREFIX)
                || field.toLowerCase(Locale.ROOT).startsWith(ExtraProperties.UFED_META_PREFIX);
    }

    /** Text to filter by: "yara" when the case has YARA fields, otherwise the label of a field of the case. */
    private String filterNeedle(List<Group> groups) {
        if (!yaraFieldsOfTheCase().isEmpty()) {
            return "yara";
        }
        List<String> all = groups.get(FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP)).fields();
        return FieldGroups.labelOf(all.get(all.size() / 2));
    }

    /** Checks or unchecks {@code field} in its group and presses OK. */
    private void setShown(List<Group> groups, String field, boolean shown) {
        SWTBotShell dialog = openDialog();
        SWTBotTreeItem groupNode = dialog.bot().treeWithId(GROUPS_TREE_ID).getAllItems()[groupOf(groups, field)];
        groupNode.expand();
        SWTBotTreeItem node = groupNode.getNode(FieldGroups.labelOf(field));
        if (shown) {
            node.check();
        } else {
            node.uncheck();
        }
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
    }

    private SWTBotShell openDialog() {
        SWTBotTable table = mainWindow().bot().tableWithId(RESULTS_TABLE_ID);
        // "Manage columns" is the legacy submenu since T153 (TB-10/TB-11):
        // the dialog is its "Manage visible columns"
        table.contextMenu().menu(Messages.getString("MenuClass.ManageColumns", new Object[0]))
                .menu(Messages.getString("MenuClass.ManageVisibleCols", new Object[0])).click();
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withText(Messages.getString("MenuClass.ManageColumns")));
        bot.waitUntil(opened, UI_TIMEOUT_MS);
        SWTBotShell dialog = new SWTBotShell(opened.get(0));
        if (boxAtFirstOpen == null) {
            boxAtFirstOpen = dialog.bot().checkBoxWithId(AUTO_MANAGE_ID).isChecked();
        }
        return dialog;
    }

    /**
     * A field the results table does not show: a {@code yara:*} field when the
     * case has one, otherwise the first hidden field of the "All" group.
     */
    private String hiddenField(List<Group> groups, List<String> caseYara) {
        List<String> shown = resultColumns();
        List<String> candidates = new ArrayList<>(caseYara);
        candidates.addAll(groups.get(FieldGroups.GROUP_KEYS.indexOf(FieldGroups.ALL_GROUP)).fields());
        for (String candidate : candidates) {
            if (!shown.contains(candidate)) {
                return candidate;
            }
        }
        throw new AssertionError("every field of the case is shown");
    }

    /** Index of the first group listing {@code field}. */
    private static int groupOf(List<Group> groups, String field) {
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i).fields().contains(field)) {
                return i;
            }
        }
        throw new AssertionError("no group lists " + field);
    }

    private List<String> yaraFieldsOfTheCase() {
        TreeSet<String> fields = new TreeSet<>();
        for (String field : LoadIndexFields.getFields(session.getSource().getAtomicSources())) {
            if (field.startsWith(ExtraProperties.YARA_PREFIX)) {
                fields.add(field);
            }
        }
        return new ArrayList<>(fields);
    }

    /** Fields of the results table columns (the part keeps the field as column data). */
    private List<String> resultColumns() {
        SWTBotTable table = mainWindow().bot().tableWithId(RESULTS_TABLE_ID);
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> fields = new ArrayList<>();
            for (TableColumn column : table.widget.getColumns()) {
                if (column.getData() instanceof String field) {
                    fields.add(field);
                }
            }
            return fields;
        });
    }

    private static List<String> labels(List<String> fields) {
        List<String> labels = new ArrayList<>(fields.size());
        for (String field : fields) {
            labels.add(FieldGroups.labelOf(field));
        }
        return labels;
    }

    private static List<String> texts(SWTBotTreeItem[] nodes) {
        return Arrays.stream(nodes).map(SWTBotTreeItem::getText).toList();
    }

    private static SWTBotShell mainWindow() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell candidate : Display.getDefault().getShells()) {
                if (candidate.getData("modelElement") instanceof MWindow) {
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell);
    }

    private void waitUntil(String failureMessage, BooleanSupplier check, long timeoutMs) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage;
            }
        }, timeoutMs);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ColumnsDialogTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered by iped.rcp.core", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
