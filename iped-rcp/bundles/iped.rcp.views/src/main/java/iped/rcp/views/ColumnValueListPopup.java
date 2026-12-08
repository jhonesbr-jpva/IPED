package iped.rcp.views;

import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.filters.ColumnValueList;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.ValueCount;
import iped.rcp.views.common.SelectAllKey;

/**
 * The list of the values of a column, which the header of the column opens
 * (task T187, inventory TB-18): the legacy {@code MetadataValueSearchList} in
 * its popup ({@code MetadataValueSearchList.java:46-166}), in SWT. From the
 * top:
 * <ul>
 * <li>"Empty" and "Non empty" (the keys {@code FieldValuePopupMenu.Empty} and
 * {@code .NonEmpty}), checked when the column has that filter: checking one
 * sets it, unchecking it takes the filter of the column out, and the popup
 * closes ({@code :59-94});</li>
 * <li>the search box, which keeps the rows whose text contains the typed
 * text, case sensitive ({@link ColumnValueList#matching}, the legacy
 * {@code IPEDSearchList} filter);</li>
 * <li>the values counted over the listed rows, each with its count and a check
 * box, the values of the last list of the column checked again (the set of
 * {@link iped.rcp.core.filters.ColumnChoices}, which this list changes as the
 * legacy list changes its {@code selected} set); Space toggles each
 * highlighted row, as the legacy {@code keyReleased} does, and Ctrl+A
 * highlights every row ({@link SelectAllKey}, the legacy {@code JTable});</li>
 * <li>"Filter" and "Clear" ({@code FieldValuePopupMenu.Filter} and
 * {@code .Clear}): the filter of the checked values, or none when nothing is
 * checked, and "Clear" unchecks every value and takes the filter out; both
 * close the popup ({@code :112-142}).</li>
 * </ul>
 * The popup opens at once under the header of the column, as wide as the
 * column within 160 and 1000 points, with the values once they are counted (a
 * Job of the caller, {@link #show}); it closes on Esc (the escape traversal
 * of a child shell), on a press of a mouse button outside it, when another
 * window of the application becomes active, and after each action, as the
 * legacy popup menu.
 */
public final class ColumnValueListPopup {

    /** SWTBot id of the shell of the popup. */
    public static final String SHELL_ID = "iped.rcp.views.results.columnValues";
    /** SWTBot ids of the controls of the popup. */
    public static final String EMPTY_ID = SHELL_ID + ".empty";
    public static final String NON_EMPTY_ID = SHELL_ID + ".nonEmpty";
    public static final String SEARCH_ID = SHELL_ID + ".search";
    public static final String VALUES_ID = SHELL_ID + ".values";
    public static final String FILTER_ID = SHELL_ID + ".filter";
    public static final String CLEAR_ID = SHELL_ID + ".clear";

    /**
     * Data key of the table of the values: the number of values counted
     * ({@code Integer}) once the count is shown, absent before.
     */
    public static final String COUNTED_KEY = SHELL_ID + ".counted";

    /**
     * Data key of the table of the values: the text of the search the rows
     * show ({@code String}), set once the rows of a search are shown.
     */
    public static final String SEARCHED_KEY = SHELL_ID + ".searched";

    /** Family of the Jobs of the lists: the counts, the searches and the filters. */
    public static final Object FAMILY = new Object();

    /** The legacy bounds of the width of the list ({@code :161-162}). */
    private static final int MIN_WIDTH = 160;
    private static final int MAX_WIDTH = 1000;
    /** The height of the rows of values, about the legacy list of 250 points with its search and buttons. */
    private static final int VALUES_HEIGHT = 190;

    /** What the controls of the popup do. */
    interface Actions {

        /** "Empty" checked or unchecked. */
        void empty(boolean checked);

        /** "Non empty" checked or unchecked. */
        void nonEmpty(boolean checked);

        /** "Filter": the values checked in {@code list} (the chosen set), or none. */
        void filter(ColumnValueList list);

        /** "Clear": nothing checked any more, and no filter. */
        void clear();
    }

    private final Shell shell;
    private final Button emptyCheck;
    private final Button nonEmptyCheck;
    private final Text search;
    private final Table values;
    private final Button filterButton;
    private final Set<ValueCount> chosen;
    private final Actions actions;

    /** The counted values, or null until counted. UI thread. */
    private ColumnValueList list;

    /** The indices in {@link #list} of the rows shown. UI thread. */
    private int[] shown = new int[0];

    /** The searches asked for; only the last one is shown. */
    private final AtomicLong searches = new AtomicLong();

    /** Closes the popup on a press of a mouse button outside it. */
    private final Listener outsidePress = this::onPress;

    /**
     * A popup over {@code parent}, not open yet.
     *
     * @param title    the label of the column (the text of the shell)
     * @param chosen   the values checked, changed in place as the rows are
     *                 checked
     * @param empty    whether the column has the "empty" filter
     * @param nonEmpty whether the column has the "not empty" filter
     */
    ColumnValueListPopup(Shell parent, String title, Set<ValueCount> chosen, boolean empty, boolean nonEmpty,
            Actions actions) {
        this.chosen = chosen;
        this.actions = actions;
        shell = new Shell(parent, SWT.TOOL | SWT.RESIZE);
        shell.setText(title);
        shell.setData(SearchBarPart.SWTBOT_KEY, SHELL_ID);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 2;
        layout.marginHeight = 2;
        layout.verticalSpacing = 2;
        shell.setLayout(layout);

        emptyCheck = new Button(shell, SWT.CHECK);
        emptyCheck.setText(Messages.getString("FieldValuePopupMenu.Empty")); //$NON-NLS-1$
        emptyCheck.setSelection(empty);
        emptyCheck.setData(SearchBarPart.SWTBOT_KEY, EMPTY_ID);
        emptyCheck.addListener(SWT.Selection, event -> actions.empty(emptyCheck.getSelection()));

        nonEmptyCheck = new Button(shell, SWT.CHECK);
        nonEmptyCheck.setText(Messages.getString("FieldValuePopupMenu.NonEmpty")); //$NON-NLS-1$
        nonEmptyCheck.setSelection(nonEmpty);
        nonEmptyCheck.setData(SearchBarPart.SWTBOT_KEY, NON_EMPTY_ID);
        nonEmptyCheck.addListener(SWT.Selection, event -> actions.nonEmpty(nonEmptyCheck.getSelection()));

        Label separator = new Label(shell, SWT.SEPARATOR | SWT.HORIZONTAL);
        separator.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        search = new Text(shell, SWT.SINGLE | SWT.BORDER);
        search.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        search.setData(SearchBarPart.SWTBOT_KEY, SEARCH_ID);
        search.addListener(SWT.Modify, event -> searchRows());

        values = new Table(shell, SWT.CHECK | SWT.VIRTUAL | SWT.MULTI | SWT.FULL_SELECTION | SWT.BORDER | SWT.V_SCROLL);
        GridData valuesData = new GridData(SWT.FILL, SWT.FILL, true, true);
        valuesData.heightHint = VALUES_HEIGHT;
        values.setLayoutData(valuesData);
        values.setData(SearchBarPart.SWTBOT_KEY, VALUES_ID);
        values.addListener(SWT.SetData, this::fillRow);
        values.addListener(SWT.Selection, this::onCheck);
        values.addListener(SWT.KeyDown, this::onKey);

        Composite buttons = new Composite(shell, SWT.NONE);
        buttons.setLayoutData(new GridData(SWT.CENTER, SWT.CENTER, true, false));
        RowLayout row = new RowLayout(SWT.HORIZONTAL);
        row.marginTop = 1;
        row.marginBottom = 1;
        row.spacing = 1;
        buttons.setLayout(row);
        filterButton = new Button(buttons, SWT.PUSH);
        filterButton.setText(Messages.getString("FieldValuePopupMenu.Filter")); //$NON-NLS-1$
        filterButton.setData(SearchBarPart.SWTBOT_KEY, FILTER_ID);
        // the values are needed to filter by them
        filterButton.setEnabled(false);
        filterButton.addListener(SWT.Selection, event -> {
            if (list != null) {
                actions.filter(list);
            }
        });
        Button clearButton = new Button(buttons, SWT.PUSH);
        clearButton.setText(Messages.getString("FieldValuePopupMenu.Clear")); //$NON-NLS-1$
        clearButton.setData(SearchBarPart.SWTBOT_KEY, CLEAR_ID);
        clearButton.addListener(SWT.Selection, event -> actions.clear());

        Display display = shell.getDisplay();
        display.addFilter(SWT.MouseDown, outsidePress);
        // another window of the application active: the popup goes, as a popup menu
        shell.addListener(SWT.Deactivate, event -> display.asyncExec(() -> {
            Shell active = display.getActiveShell();
            if (!shell.isDisposed() && active != null && active != shell) {
                close();
            }
        }));
        shell.addListener(SWT.Dispose, event -> {
            display.removeFilter(SWT.MouseDown, outsidePress);
            searches.incrementAndGet();
        });
    }

    /**
     * Opens the popup under {@code header}, the cell of the header of the
     * column in display coordinates, as wide as the column within the legacy
     * bounds, inside the monitor of the header.
     */
    void open(Rectangle header) {
        int width = Math.min(Math.max(header.width, MIN_WIDTH), MAX_WIDTH);
        Point size = shell.computeSize(width, SWT.DEFAULT);
        Rectangle area = shell.getParent().getMonitor().getClientArea();
        int x = Math.max(area.x, Math.min(header.x, area.x + area.width - size.x));
        int y = header.y + header.height;
        if (y + size.y > area.y + area.height) {
            y = Math.max(area.y, header.y - size.y);
        }
        shell.setBounds(x, y, size.x, size.y);
        shell.setMinimumSize(MIN_WIDTH, size.y - VALUES_HEIGHT + 40);
        shell.open();
        search.setFocus();
    }

    /** Shows the values counted; the search typed meanwhile applies to them. UI thread. */
    void show(ColumnValueList counted) {
        if (shell.isDisposed()) {
            return;
        }
        list = counted;
        values.setData(COUNTED_KEY, counted.size());
        filterButton.setEnabled(true);
        searchRows();
    }

    /** Closes the popup, if still open. UI thread. */
    void close() {
        if (!shell.isDisposed()) {
            shell.dispose();
        }
    }

    /** Whether the popup is gone. UI thread. */
    boolean isDisposed() {
        return shell.isDisposed();
    }

    /** The shell of the popup. */
    Shell shell() {
        return shell;
    }

    /**
     * The rows of the search typed, computed in a Job (a list may hold the
     * values of every listed item); only the last search asked for is shown.
     * UI thread.
     */
    private void searchRows() {
        ColumnValueList counted = list;
        if (counted == null || shell.isDisposed()) {
            return;
        }
        String text = search.getText();
        long request = searches.incrementAndGet();
        Display display = shell.getDisplay();
        Job job = new Job(shell.getText()) {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                if (searches.get() != request) {
                    return Status.CANCEL_STATUS;
                }
                int[] rows = counted.matching(text);
                display.asyncExec(() -> {
                    if (!shell.isDisposed() && searches.get() == request && list == counted) {
                        showRows(rows, text);
                    }
                });
                return Status.OK_STATUS;
            }

            @Override
            public boolean belongsTo(Object family) {
                return family == FAMILY;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    private void showRows(int[] rows, String text) {
        shown = rows;
        values.deselectAll();
        values.setItemCount(rows.length);
        values.clearAll();
        values.setData(SEARCHED_KEY, text);
    }

    /** The text of a row and its check, from the counted values (virtual table). */
    private void fillRow(Event event) {
        TableItem item = (TableItem) event.item;
        int row = values.indexOf(item);
        if (list == null || row < 0 || row >= shown.length) {
            return;
        }
        int index = shown[row];
        item.setText(list.rowText(index));
        item.setChecked(chosen.contains(list.values().get(index)));
    }

    /** The check box of a row: its value checked or unchecked. */
    private void onCheck(Event event) {
        if (event.detail != SWT.CHECK || !(event.item instanceof TableItem item)) {
            return;
        }
        ValueCount value = valueOf(values.indexOf(item));
        if (value == null) {
            return;
        }
        if (item.getChecked()) {
            chosen.add(value);
        } else {
            chosen.remove(value);
        }
    }

    /**
     * Space toggles the check of each highlighted row, each one to the
     * opposite of its own state (legacy {@code IPEDSearchList.java:180-191});
     * Ctrl+A highlights every row.
     */
    private void onKey(Event event) {
        if (SelectAllKey.selectAll(event, values)) {
            return;
        }
        if (event.character != ' ') {
            return;
        }
        // the native toggle of the focused row is replaced by the legacy one
        event.doit = false;
        int[] rows = values.getSelectionIndices();
        for (int row : rows) {
            ValueCount value = valueOf(row);
            if (value != null && !chosen.remove(value)) {
                chosen.add(value);
            }
        }
        values.clear(rows);
    }

    /** The value of {@code row} of the table, or null. */
    private ValueCount valueOf(int row) {
        return list == null || row < 0 || row >= shown.length ? null : list.values().get(shown[row]);
    }

    /** A press of a mouse button outside the popup closes it. */
    private void onPress(Event event) {
        if (shell.isDisposed()) {
            return;
        }
        if (!(event.widget instanceof Control control) || control.isDisposed() || control.getShell() != shell) {
            close();
        }
    }
}
