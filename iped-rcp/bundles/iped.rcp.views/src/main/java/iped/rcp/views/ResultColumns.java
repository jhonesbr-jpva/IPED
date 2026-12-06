package iped.rcp.views;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.core.runtime.preferences.InstanceScope;
import org.osgi.service.prefs.BackingStoreException;
import org.osgi.service.prefs.Preferences;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.metadata.AutoManagedColumns;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.search.ResultSorter;

/**
 * Column model of the results table (task T018, parity
 * {@code ColumnsManager}): visible fields and their order, persisted in the
 * user's workspace preferences (e4 instance scope under
 * {@code ~/.iped/ui-workspaces/...} - R5; divergence from the legacy
 * {@code visibleCols.dat} location is recorded in the parity inventory). The
 * columns dialog offers the fields grouped as the legacy dialog does
 * ({@link FieldGroups}, task T097), and the columns can follow each search
 * ({@link AutoManagedColumns}, task T162). Used on the UI thread only.
 *
 * <p>
 * Task T153 (inventory TB-10 and TB-11) adds the items of the legacy
 * "Manage columns" submenu ({@code MenuClass.java:147-168}): the number of
 * first columns the automatic management keeps in place
 * ({@link #getPinnedColumns()}) and the saved layout of "Save layout", which
 * "Load last layout" shows again ({@link #savedLayout()}) and whose widths
 * the table starts with, as the legacy table starts with the widths of the
 * saved state ({@code ResultTableModel.java:93-95}).
 */
public final class ResultColumns {

    /** Pseudo-fields of the legacy table (score and bookmark columns). */
    public static final String SCORE = ResultSorter.FIELD_SCORE;
    public static final String BOOKMARK = ResultSorter.FIELD_BOOKMARK;

    /** Same default fields and order as {@code ColumnsManager.defaultFields}. */
    public static final List<String> DEFAULT_FIELDS = FieldGroups.DEFAULT_FIELDS;

    /** Same default widths as {@code ColumnsManager.defaultWidths}. */
    public static final List<Integer> DEFAULT_WIDTHS = List.of(50, 100, 200, 50, 50, 100, 60, 150, 155, 155, 155, 155,
            155, 155, 250, 2000);

    private static final Logger LOGGER = LoggerFactory.getLogger(ResultColumns.class);

    private static final String PREFS_NODE = "iped.rcp.views";
    private static final String PREF_VISIBLE = "results.visibleColumns";
    private static final String PREF_LAYOUT = "results.columnLayout";

    /** Separates a field from its width in a line of the saved layout. */
    private static final char WIDTH_SEPARATOR = '\t';

    /**
     * The columns of the legacy table before the field columns (row number and
     * check box, {@code ResultTableModel.fixedCols}), which the legacy pinned
     * count includes ({@code ColumnsManagerUI.java:210}).
     */
    public static final int FIXED_COLUMNS = 2;

    /** The range of the legacy dialog of "Pin first columns" ({@code MenuListener.java:378-384}). */
    public static final int MIN_PINNED_SETTING = 2;
    public static final int MAX_PINNED_SETTING = 12;

    /**
     * Field columns the automatic management keeps in place (task T153,
     * TB-10): the legacy {@code firstColsToPin} (10 by default) minus the
     * {@link #FIXED_COLUMNS}. Kept for the process, not persisted, as in the
     * legacy UI. UI thread.
     */
    private static int pinnedColumns = AutoManagedColumns.DEFAULT_PINNED_COLUMNS;

    // newline-separated: metadata field names may contain spaces
    private static final String SEPARATOR = "\n";

    private final List<String> visibleFields = new ArrayList<>();

    /** Widths of the saved layout by field ({@link #savedLayout()}). */
    private final Map<String, Integer> savedWidths = new HashMap<>();

    /**
     * A column layout: the fields in order and the width of each.
     *
     * @param fields
     *            the fields, in display order
     * @param widths
     *            the width of each field, in the same order
     */
    public record Layout(List<String> fields, List<Integer> widths) {

        public Layout {
            fields = List.copyOf(fields);
            widths = List.copyOf(widths);
        }
    }

    /**
     * Whether the columns follow each search (task T162); {@code null} until
     * the columns dialog sets it, meaning the {@code autoManageCols} option of
     * the open case's configuration. Not persisted, as in the legacy UI.
     */
    private Boolean autoManage;

    public ResultColumns() {
        load();
    }

    /** Visible fields, in display order (mutable copy). */
    public List<String> getVisibleFields() {
        return new ArrayList<>(visibleFields);
    }

    /** Shows {@code fields} in this order and persists them (columns dialog). */
    public void setVisibleFields(List<String> fields) {
        showWithoutSaving(fields);
        save();
    }

    /**
     * Shows {@code fields} in this order without persisting them: the columns
     * the automatic management chose after a search (task T162). The legacy
     * automatic management never saves either (the legacy UI saves the
     * columns only from its "save layout" menu), so the saved layout stays the
     * one of the columns dialog (T018).
     */
    public void showWithoutSaving(List<String> fields) {
        visibleFields.clear();
        visibleFields.addAll(new LinkedHashSet<>(fields));
    }

    /**
     * Shows the saved columns again, dropping what the automatic management
     * chose (task T162). The results table calls it when the case closes, so
     * the next case opened in this window starts with the layout of the
     * columns dialog (the legacy UI never switches cases in one process).
     *
     * @return whether the visible columns changed
     */
    public boolean restoreSaved() {
        List<String> shown = new ArrayList<>(visibleFields);
        load();
        return !shown.equals(visibleFields);
    }

    /**
     * Whether the columns are managed automatically after each search (legacy
     * {@code ColumnsManager.isAutoManageCols()}, task T162): the value set in
     * the columns dialog, otherwise the {@code autoManageCols} option of the
     * open case ({@link AutoManagedColumns#enabledByConfiguration()}).
     */
    public boolean isAutoManage() {
        Boolean value = autoManage;
        return value != null ? value : AutoManagedColumns.enabledByConfiguration();
    }

    /**
     * Sets {@link #isAutoManage()} until the window closes, also across case
     * switches, without persisting it (columns dialog).
     */
    public void setAutoManage(boolean enabled) {
        autoManage = enabled;
    }

    /**
     * The width a field's column starts with: the one of the saved layout
     * ({@link #saveLayout}), else the legacy default (legacy widths for
     * defaults, 155 otherwise).
     */
    public int widthOf(String field) {
        Integer saved = savedWidths.get(field);
        return saved != null ? saved : defaultWidthOf(field);
    }

    /** The legacy default width of a field's column. */
    public static int defaultWidthOf(String field) {
        int index = DEFAULT_FIELDS.indexOf(field);
        return index >= 0 ? DEFAULT_WIDTHS.get(index) : 155;
    }

    /** The default layout (legacy "Reset layout", {@code ColumnsManagerUI.resetToDefaultLayout}). */
    public static Layout defaultLayout() {
        return new Layout(DEFAULT_FIELDS, DEFAULT_WIDTHS);
    }

    /**
     * The layout "Save layout" kept (legacy {@code visiblecols.dat}, read by
     * "Load last layout", {@code ColumnsManagerUI.resetToLastLayout}), or
     * empty when none was saved in this workspace area.
     */
    public static Optional<Layout> savedLayout() {
        String stored = prefs().get(PREF_LAYOUT, null);
        if (stored == null || stored.isEmpty()) {
            return Optional.empty();
        }
        List<String> fields = new ArrayList<>();
        List<Integer> widths = new ArrayList<>();
        for (String line : stored.split(SEPARATOR)) {
            int tab = line.lastIndexOf(WIDTH_SEPARATOR);
            if (tab <= 0) {
                continue;
            }
            try {
                int width = Integer.parseInt(line.substring(tab + 1).trim());
                fields.add(line.substring(0, tab));
                widths.add(width);
            } catch (NumberFormatException e) {
                LOGGER.debug("Skipping a malformed line of the saved column layout: {}", line);
            }
        }
        return fields.isEmpty() ? Optional.empty() : Optional.of(new Layout(fields, widths));
    }

    /**
     * "Save layout" (legacy {@code ColumnsManager.saveColumnsState}): keeps the
     * fields of the visible columns, in order, with their widths.
     */
    public static void saveLayout(Layout layout) {
        StringBuilder stored = new StringBuilder();
        for (int i = 0; i < layout.fields().size() && i < layout.widths().size(); i++) {
            if (stored.length() > 0) {
                stored.append(SEPARATOR);
            }
            stored.append(layout.fields().get(i)).append(WIDTH_SEPARATOR).append(layout.widths().get(i));
        }
        Preferences prefs = prefs();
        prefs.put(PREF_LAYOUT, stored.toString());
        try {
            prefs.flush();
        } catch (BackingStoreException e) {
            LOGGER.warn("Could not persist the column layout", e);
        }
    }

    /**
     * The field columns the automatic management keeps in place (task T153,
     * TB-10): the value of "Pin first columns" minus the
     * {@link #FIXED_COLUMNS}. UI thread.
     */
    public static int getPinnedColumns() {
        return pinnedColumns;
    }

    /**
     * The value "Pin first columns" shows: the pinned field columns plus the
     * {@link #FIXED_COLUMNS}, as the legacy counts them (10 by default).
     */
    public static int getPinnedSetting() {
        return pinnedColumns + FIXED_COLUMNS;
    }

    /**
     * Sets the value of "Pin first columns" (legacy
     * {@code ColumnsManagerUI.setPinnedColumns}), clamped to the range of its
     * dialog. UI thread.
     */
    public static void setPinnedSetting(int setting) {
        int clamped = Math.max(MIN_PINNED_SETTING, Math.min(MAX_PINNED_SETTING, setting));
        pinnedColumns = clamped - FIXED_COLUMNS;
    }

    /** Localized column header of a field (legacy header parity). */
    public static String labelOf(String field) {
        return FieldGroups.labelOf(field);
    }

    private void load() {
        visibleFields.clear();
        String stored = prefs().get(PREF_VISIBLE, null);
        if (stored != null && !stored.isEmpty()) {
            for (String field : stored.split(SEPARATOR)) {
                if (!field.isEmpty()) {
                    visibleFields.add(field);
                }
            }
        }
        if (visibleFields.isEmpty()) {
            visibleFields.addAll(DEFAULT_FIELDS);
        }
        savedWidths.clear();
        savedLayout().ifPresent(layout -> {
            for (int i = 0; i < layout.fields().size(); i++) {
                savedWidths.put(layout.fields().get(i), layout.widths().get(i));
            }
        });
    }

    private void save() {
        Preferences prefs = prefs();
        prefs.put(PREF_VISIBLE, String.join(SEPARATOR, visibleFields));
        try {
            prefs.flush();
        } catch (BackingStoreException e) {
            LOGGER.warn("Could not persist visible columns", e);
        }
    }

    private static Preferences prefs() {
        return InstanceScope.INSTANCE.getNode(PREFS_NODE);
    }
}
