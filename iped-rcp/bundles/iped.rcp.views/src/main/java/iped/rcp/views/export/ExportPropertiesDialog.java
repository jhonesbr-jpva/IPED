package iped.rcp.views.export;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;
import iped.rcp.views.SearchBarPart;

/**
 * "Choose Properties", the properties the CSV exports write (task T152,
 * parity inventory EX-01 and EX-08): a port of the legacy
 * {@code iped.app.ui.columns.ColumnsSelectUI}. The fields of one group of the
 * columns dialog at a time ({@link FieldGroups}, the group in the combo), in
 * the order the legacy lists them and with its name filter; a check box
 * checks or unchecks every field listed; "Select visible columns" checks
 * just the visible columns of the results table; OK, enabled while a field is
 * checked, takes the choice; closing the window gives up the export. A field
 * keeps its check state across groups (the "All" group lists every field).
 *
 * <p>
 * The choice is kept by legacy name ({@link FieldGroups#legacyName}: the
 * bookmark and score columns by their localized headers), the names the
 * legacy file of the choice holds and the CSV header shows
 * ({@code iped.rcp.core.export.PropertySelection}).
 *
 * <p>
 * The same dialog chooses the properties of the HTML report
 * ({@link #forReport}, task T190, parity inventory EX-03), as the legacy
 * {@code ColumnsSelectReportUI} subclass of {@code ColumnsSelectUI} does:
 * without "Select visible columns", and with properties the report needs
 * always checked and shown disabled (checking them off does nothing).
 */
public final class ExportPropertiesDialog extends Dialog {

    /** SWTBot ids. */
    public static final String GROUPS_WIDGET_ID = "iped.rcp.views.export.props.groups";
    public static final String FILTER_WIDGET_ID = "iped.rcp.views.export.props.filter";
    public static final String TOGGLE_WIDGET_ID = "iped.rcp.views.export.props.toggle";
    public static final String LIST_WIDGET_ID = "iped.rcp.views.export.props.list";
    public static final String SELECT_VISIBLE_WIDGET_ID = "iped.rcp.views.export.props.selectVisible";

    private static final int SELECT_VISIBLE_ID = IDialogConstants.CLIENT_ID + 1;

    private final List<Group> groups;

    /** Asked by "Select visible columns"; null without that button (the report dialog). */
    private final Supplier<Set<String>> visibleColumns;

    /** Legacy names always checked, which cannot be unchecked (the report dialog). */
    private final Set<String> required;

    /** Check state of every field of every group, by legacy name (legacy {@code allCheckBoxesState}). */
    private final Map<String, Boolean> checked = new LinkedHashMap<>();

    private Combo groupCombo;
    private Text filterText;
    private Button toggle;
    private Table list;

    /**
     * @param groups         the field groups of the open case ({@link FieldGroups#of})
     * @param initial        the legacy names checked when the dialog opens
     * @param visibleColumns the legacy names of the visible columns of the
     *                       results table, asked by "Select visible columns"
     */
    public ExportPropertiesDialog(Shell parent, List<Group> groups, Set<String> initial,
            Supplier<Set<String>> visibleColumns) {
        this(parent, groups, initial, visibleColumns, Set.of());
    }

    private ExportPropertiesDialog(Shell parent, List<Group> groups, Set<String> initial,
            Supplier<Set<String>> visibleColumns, Set<String> required) {
        super(parent);
        this.groups = groups;
        this.visibleColumns = visibleColumns;
        this.required = Set.copyOf(required);
        for (Group group : groups) {
            for (String field : group.fields()) {
                checked.putIfAbsent(FieldGroups.legacyName(field), Boolean.FALSE);
            }
        }
        checkOnly(initial);
    }

    /**
     * "Choose Properties" of the HTML report (task T190, parity inventory
     * EX-03): the legacy {@code ColumnsSelectReportUI}, without the "Select
     * visible columns" button ({@code showCheckVisibleColsButton}) and with
     * {@code required} always checked and disabled
     * ({@code disableRequiredPropertiesCheckBoxes}): they are part of the
     * choice even when no group lists them, as the legacy puts them in its
     * check states.
     *
     * @param groups   the field groups of the open case ({@link FieldGroups#of})
     * @param initial  the legacy names checked when the dialog opens
     * @param required the legacy names always checked
     */
    public static ExportPropertiesDialog forReport(Shell parent, List<Group> groups, Set<String> initial,
            Set<String> required) {
        return new ExportPropertiesDialog(parent, groups, initial, null, required);
    }

    /** The title of the dialog, the legacy {@code ReportDialog.PropertiesDialogTitle}. */
    public static String title() {
        return legacy("ReportDialog.PropertiesDialogTitle"); //$NON-NLS-1$
    }

    /** The checked fields, by legacy name, in the order of the legacy file of the choice. */
    public TreeSet<String> selection() {
        TreeSet<String> names = new TreeSet<>();
        checked.forEach((name, isChecked) -> {
            if (isChecked) {
                names.add(name);
            }
        });
        return names;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(title());
    }

    @Override
    protected boolean isResizable() {
        return true;
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label showCols = new Label(area, SWT.NONE);
        showCols.setText(legacy("ColumnsManager.ShowCols")); //$NON-NLS-1$

        groupCombo = new Combo(area, SWT.READ_ONLY | SWT.DROP_DOWN);
        for (Group group : groups) {
            groupCombo.add(group.label());
        }
        groupCombo.select(0);
        groupCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        groupCombo.setData(SearchBarPart.SWTBOT_KEY, GROUPS_WIDGET_ID);
        groupCombo.addListener(SWT.Selection, event -> refreshList());

        filterText = new Text(area, SWT.SEARCH | SWT.ICON_SEARCH | SWT.ICON_CANCEL | SWT.BORDER);
        filterText.setMessage(legacy("ColumnsManager.Filter")); //$NON-NLS-1$
        filterText.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filterText.setData(SearchBarPart.SWTBOT_KEY, FILTER_WIDGET_ID);
        filterText.addListener(SWT.Modify, event -> refreshList());
        // Enter in the filter must not press OK, the default button: the legacy filter has no action on Enter
        filterText.addListener(SWT.Traverse, event -> {
            if (event.detail == SWT.TRAVERSE_RETURN) {
                event.doit = false;
            }
        });

        toggle = new Button(area, SWT.CHECK);
        toggle.setText(legacy("ColumnsManager.ToggleSelectAll")); //$NON-NLS-1$
        toggle.setData(SearchBarPart.SWTBOT_KEY, TOGGLE_WIDGET_ID);
        toggle.addListener(SWT.Selection, event -> {
            boolean value = toggle.getSelection();
            for (TableItem item : list.getItems()) {
                String name = legacyNameOf(item);
                // a required field stays checked (the legacy report dialog checks it again)
                checked.put(name, value || required.contains(name));
            }
            refreshList();
        });

        list = new Table(area, SWT.CHECK | SWT.BORDER | SWT.SINGLE | SWT.V_SCROLL);
        GridData listData = new GridData(SWT.FILL, SWT.FILL, true, true);
        listData.heightHint = 400;
        listData.widthHint = 320;
        list.setLayoutData(listData);
        list.setData(SearchBarPart.SWTBOT_KEY, LIST_WIDGET_ID);
        list.addListener(SWT.Selection, event -> {
            if (event.detail == SWT.CHECK && event.item instanceof TableItem item) {
                if (required.contains(legacyNameOf(item))) {
                    // a disabled check box of the legacy dialog: the check cannot be taken off
                    item.setChecked(true);
                    return;
                }
                checked.put(legacyNameOf(item), item.getChecked());
                updateToggle();
                updateOk();
            }
        });

        refreshList();
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        if (visibleColumns != null) {
            Button selectVisible = createButton(parent, SELECT_VISIBLE_ID, legacy("ColumnsManager.SelectVisible"), //$NON-NLS-1$
                    false);
            selectVisible.setData(SearchBarPart.SWTBOT_KEY, SELECT_VISIBLE_WIDGET_ID);
        }
        createButton(parent, IDialogConstants.OK_ID, IDialogConstants.OK_LABEL, true);
        updateOk();
    }

    @Override
    protected void buttonPressed(int buttonId) {
        if (buttonId == SELECT_VISIBLE_ID && visibleColumns != null) {
            checkOnly(visibleColumns.get());
            refreshList();
            return;
        }
        super.buttonPressed(buttonId);
    }

    /**
     * Checks the fields of {@code names} and the required ones and unchecks the
     * others (legacy {@code checkOnlySelectedProperties}, then
     * {@code disableRequiredPropertiesCheckBoxes} in the report dialog).
     */
    private void checkOnly(Set<String> names) {
        for (Map.Entry<String, Boolean> entry : checked.entrySet()) {
            entry.setValue(names.contains(entry.getKey()) || required.contains(entry.getKey()));
        }
        for (String name : required) {
            checked.put(name, Boolean.TRUE);
        }
    }

    /** Lists the fields of the chosen group that pass the filter (legacy {@code updatePanelList}). */
    private void refreshList() {
        if (list == null || list.isDisposed()) {
            return;
        }
        int index = Math.max(0, groupCombo.getSelectionIndex());
        List<String> fields = groups.isEmpty() ? List.of() : groups.get(index).displayOrder(filterText.getText());
        list.setRedraw(false);
        try {
            list.removeAll();
            for (String field : fields) {
                TableItem item = new TableItem(list, SWT.NONE);
                item.setText(FieldGroups.labelOf(field));
                item.setData(field);
                item.setChecked(Boolean.TRUE.equals(checked.get(FieldGroups.legacyName(field))));
                if (required.contains(FieldGroups.legacyName(field))) {
                    // shown as the disabled check box of the legacy dialog (a system color: not disposed)
                    item.setForeground(list.getDisplay().getSystemColor(SWT.COLOR_WIDGET_DISABLED_FOREGROUND));
                }
            }
        } finally {
            list.setRedraw(true);
        }
        updateToggle();
        updateOk();
    }

    /** The toggle shows whether every listed field is checked. */
    private void updateToggle() {
        boolean all = true;
        for (TableItem item : list.getItems()) {
            if (!item.getChecked()) {
                all = false;
                break;
            }
        }
        toggle.setSelection(all);
    }

    /** OK needs a checked field (legacy {@code actionPerformed}). */
    private void updateOk() {
        Button ok = getButton(IDialogConstants.OK_ID);
        if (ok != null) {
            ok.setEnabled(checked.containsValue(Boolean.TRUE));
        }
    }

    private static String legacyNameOf(TableItem item) {
        return FieldGroups.legacyName((String) item.getData());
    }

    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }
}
