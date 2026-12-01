package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTreeItem;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.engine.search.LoadIndexFields;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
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
 */
public class ColumnsDialogTest {

    /** SWTBot widget ids (contract of this test with the views bundle). */
    public static final String RESULTS_TABLE_ID = "iped.rcp.views.results.table";
    public static final String GROUPS_TREE_ID = "iped.rcp.views.columns.groups";
    public static final String COLUMNS_TABLE_ID = "iped.rcp.views.columns.order";

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;

    private final SWTBot bot = new SWTBot();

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
        table.contextMenu().menu(Messages.getString("MenuClass.ManageColumns")).click();
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withText(Messages.getString("MenuClass.ManageColumns")));
        bot.waitUntil(opened, UI_TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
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
}
