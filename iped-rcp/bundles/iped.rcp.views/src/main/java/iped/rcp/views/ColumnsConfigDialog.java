package iped.rcp.views;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;

/**
 * Visible columns configuration (task T018, parity {@code ColumnsManager}
 * dialog; groups since T097, parity inventory TB-07).
 *
 * <p>
 * Left, the fields grouped as the legacy dialog groups them
 * ({@link FieldGroups}): one tree node per group, in the legacy order, with the
 * group's fields in the order the legacy dialog lists them. Checking a field
 * shows its column. A field can be in more than one group ("All" holds every
 * index field), so all its nodes follow the same check state. A group node
 * only mirrors its fields (checked when all are shown, grayed when some are):
 * the legacy dialog has no per-group action, so checking a group node changes
 * nothing.
 *
 * <p>
 * Right, the columns in display order, reordered with up/down. Unchecking a
 * row hides the column and keeps the row, so it can be checked back; a field
 * checked in the tree is appended. The checked rows, in order, are persisted
 * per user by {@link ResultColumns} (R5 workspace preferences) on OK.
 */
public class ColumnsConfigDialog extends Dialog {

    /** SWTBot widget id of the group tree. */
    public static final String GROUPS_WIDGET_ID = "iped.rcp.views.columns.groups";

    /** SWTBot widget id of the ordered column list. */
    public static final String COLUMNS_WIDGET_ID = "iped.rcp.views.columns.order";

    private final ResultColumns columns;
    private final List<Group> groups;

    /** Tree nodes of each field, one per group that lists it. */
    private final Map<String, List<TreeItem>> fieldNodes = new HashMap<>();

    private Tree groupsTree;
    private Table columnsTable;

    /**
     * @param groups the field groups of the open case, {@link FieldGroups#of}
     */
    public ColumnsConfigDialog(Shell parentShell, ResultColumns columns, List<Group> groups) {
        super(parentShell);
        this.columns = columns;
        this.groups = groups;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(Messages.getString("MenuClass.ManageColumns"));
    }

    @Override
    protected boolean isResizable() {
        return true;
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        Composite content = new Composite(area, SWT.NONE);
        content.setLayout(new GridLayout(3, false));
        content.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        Label groupsLabel = new Label(content, SWT.NONE);
        groupsLabel.setText(Messages.getString("ColumnsManager.ShowCols"));
        Label columnsLabel = new Label(content, SWT.NONE);
        columnsLabel.setText(Messages.getString("ColumnsManager.Title"));
        new Label(content, SWT.NONE);

        groupsTree = new Tree(content, SWT.CHECK | SWT.BORDER | SWT.SINGLE | SWT.V_SCROLL | SWT.H_SCROLL);
        GridData treeData = new GridData(SWT.FILL, SWT.FILL, true, true);
        treeData.heightHint = 400;
        treeData.widthHint = 320;
        groupsTree.setLayoutData(treeData);
        groupsTree.setData(SearchBarPart.SWTBOT_KEY, GROUPS_WIDGET_ID);

        columnsTable = new Table(content, SWT.CHECK | SWT.BORDER | SWT.SINGLE | SWT.V_SCROLL | SWT.FULL_SELECTION);
        GridData tableData = new GridData(SWT.FILL, SWT.FILL, true, true);
        tableData.heightHint = 400;
        tableData.widthHint = 260;
        columnsTable.setLayoutData(tableData);
        columnsTable.setData(SearchBarPart.SWTBOT_KEY, COLUMNS_WIDGET_ID);

        // the visible columns first, in their current order
        for (String field : columns.getVisibleFields()) {
            addColumnRow(field, true, -1);
        }
        for (Group group : groups) {
            addGroupNode(group);
        }
        groupsTree.addListener(SWT.Selection, this::onGroupsTreeCheck);
        columnsTable.addListener(SWT.Selection, this::onColumnsTableCheck);

        Composite buttons = new Composite(content, SWT.NONE);
        buttons.setLayout(new GridLayout(1, true));
        buttons.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));

        Button up = new Button(buttons, SWT.PUSH);
        up.setText(Messages.getString("ColumnsDialog.MoveUp"));
        up.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        up.addListener(SWT.Selection, event -> move(-1));

        Button down = new Button(buttons, SWT.PUSH);
        down.setText(Messages.getString("ColumnsDialog.MoveDown"));
        down.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        down.addListener(SWT.Selection, event -> move(1));

        return area;
    }

    private void addGroupNode(Group group) {
        TreeItem groupNode = new TreeItem(groupsTree, SWT.NONE);
        groupNode.setText(group.label());
        groupNode.setData(group.key());
        for (String field : group.displayOrder()) {
            TreeItem fieldNode = new TreeItem(groupNode, SWT.NONE);
            fieldNode.setText(FieldGroups.labelOf(field));
            fieldNode.setData(field);
            fieldNode.setChecked(isShown(field));
            fieldNodes.computeIfAbsent(field, key -> new ArrayList<>()).add(fieldNode);
        }
        updateGroupNode(groupNode);
    }

    private void onGroupsTreeCheck(Event event) {
        if (event.detail != SWT.CHECK) {
            return;
        }
        TreeItem node = (TreeItem) event.item;
        TreeItem groupNode = node.getParentItem();
        if (groupNode == null) {
            // a group node only mirrors its fields
            updateGroupNode(node);
            return;
        }
        String field = (String) node.getData();
        boolean shown = node.getChecked();
        TableItem row = rowOf(field);
        if (row != null) {
            row.setChecked(shown);
        } else if (shown) {
            addColumnRow(field, true, -1);
        }
        syncFieldNodes(field, shown);
    }

    private void onColumnsTableCheck(Event event) {
        if (event.detail != SWT.CHECK) {
            return;
        }
        TableItem row = (TableItem) event.item;
        syncFieldNodes((String) row.getData(), row.getChecked());
    }

    /** Applies a field's check state to all its tree nodes and their groups. */
    private void syncFieldNodes(String field, boolean shown) {
        for (TreeItem fieldNode : fieldNodes.getOrDefault(field, List.of())) {
            fieldNode.setChecked(shown);
            updateGroupNode(fieldNode.getParentItem());
        }
    }

    /** Checked when all the group's fields are shown, grayed when only some are. */
    private static void updateGroupNode(TreeItem groupNode) {
        TreeItem[] children = groupNode.getItems();
        int shown = 0;
        for (TreeItem child : children) {
            if (child.getChecked()) {
                shown++;
            }
        }
        groupNode.setChecked(shown > 0);
        groupNode.setGrayed(shown > 0 && shown < children.length);
    }

    private boolean isShown(String field) {
        TableItem row = rowOf(field);
        return row != null && row.getChecked();
    }

    private TableItem rowOf(String field) {
        for (TableItem row : columnsTable.getItems()) {
            if (field.equals(row.getData())) {
                return row;
            }
        }
        return null;
    }

    private void addColumnRow(String field, boolean checked, int index) {
        TableItem row = index < 0 ? new TableItem(columnsTable, SWT.NONE)
                : new TableItem(columnsTable, SWT.NONE, index);
        row.setText(FieldGroups.labelOf(field));
        row.setData(field);
        row.setChecked(checked);
    }

    private void move(int delta) {
        int index = columnsTable.getSelectionIndex();
        int target = index + delta;
        if (index < 0 || target < 0 || target >= columnsTable.getItemCount()) {
            return;
        }
        TableItem row = columnsTable.getItem(index);
        String field = (String) row.getData();
        boolean checked = row.getChecked();
        row.dispose();
        addColumnRow(field, checked, target);
        columnsTable.setSelection(target);
    }

    @Override
    protected void okPressed() {
        List<String> visible = new ArrayList<>();
        for (TableItem row : columnsTable.getItems()) {
            if (row.getChecked()) {
                visible.add((String) row.getData());
            }
        }
        columns.setVisibleFields(visible);
        super.okPressed();
    }
}
