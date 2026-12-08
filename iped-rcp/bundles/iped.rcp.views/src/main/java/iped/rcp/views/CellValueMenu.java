package iped.rcp.views;

import java.util.Locale;

import org.apache.lucene.index.FieldInfos;
import org.eclipse.swt.SWT;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Table;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.filters.ColumnFilter;
import iped.rcp.core.filters.ColumnFilters;
import iped.rcp.core.filters.FieldValueMenu;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * The menu of the value of a cell of the results table (task T187, inventory
 * TB-17): Ctrl and the right button on a cell of a field open, in place of the
 * menu of the table ({@link ResultMenu}), the menu of the legacy
 * {@code FieldValuePopupMenu} ({@code ResultTableListener.java:186-201}): the
 * value of the cell, which its item copies, and the filters by that value
 * ({@link FieldValueMenu}), which go to the column filters
 * ({@link ColumnFilters}, slot {@link FilterStateService#COLUMNS}) and list the
 * results again, as the legacy menu calls {@code updateFileListing}. The value
 * is the text of the cell (task T186), so the dates and the numbers of the
 * menu are the ones of the cells.
 *
 * <p>
 * Ctrl stands for the first modifier of SWT, as for the keys of the results
 * views ({@link ResultMenu#keyText}). The gesture: a press of the right button
 * with Ctrl on the table, then the menu that press brings at about the same
 * point. SWT shows the menu of the table after the {@code SWT.MenuDetect}
 * listeners ran, so this listener sets the menu of the gesture as the menu of
 * the table: the value menu after Ctrl and the right button on a cell of a
 * field, none after them anywhere else (the row number and check column, the
 * score and bookmark columns, the empty area: the legacy shows no menu there
 * either, or a menu whose filters match a field the index does not have,
 * inventory divergence DV-80), and the menu of the table after any other
 * gesture or the key of the menu. The value menu gives the place back to the
 * menu of the table when it hides.
 */
public final class CellValueMenu {

    /** SWTBot id of the item of the value, which copies it. */
    public static final String VALUE_WIDGET_ID = "iped.rcp.views.results.cellValue";

    /** Prefix of the SWTBot ids of the entries: the name of the {@link FieldValueMenu.Kind} follows, in lower case. */
    public static final String ENTRY_WIDGET_ID_PREFIX = "iped.rcp.views.results.cellValue.";

    /** How far, in pixels, the menu of a gesture may be from the press of the right button. */
    private static final int PRESS_TOLERANCE = 8;

    private static final Logger LOGGER = LoggerFactory.getLogger(CellValueMenu.class);

    /**
     * The cell of a field of the table.
     *
     * @param field the field of the column
     * @param text  the text the cell shows
     */
    record Cell(String field, String text) {
    }

    /** The cells of the table. */
    interface Cells {

        /**
         * The cell of a field at {@code point} (coordinates of the table), or
         * {@code null} outside a cell of a field of a listed row. UI thread.
         */
        Cell at(Point point);
    }

    /** The services the entries act through. */
    record Services(SearchService searchService, FilterStateService filterState,
            ICaseSessionManager sessionManager) {
    }

    private final Table table;
    private final Menu tableMenu;
    private final Cells cells;
    private final Services services;
    private final Image copyIcon;

    /** Where the right button went down with Ctrl, until the menu it brings; null otherwise. UI thread. */
    private Point ctrlPress;

    /** The last value menu made, disposed when the next one is made or the table goes. UI thread. */
    private Menu valueMenu;

    private CellValueMenu(Table table, Menu tableMenu, Cells cells, Services services) {
        this.table = table;
        this.tableMenu = tableMenu;
        this.cells = cells;
        this.services = services;
        copyIcon = ResultsTablePart.loadIcon(table.getDisplay(), "copy"); //$NON-NLS-1$
    }

    /** The SWTBot id of the entry of {@code kind}. */
    public static String widgetIdOf(FieldValueMenu.Kind kind) {
        return ENTRY_WIDGET_ID_PREFIX + kind.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Has Ctrl and the right button on a cell of {@code table} open the value
     * menu of the cell in place of {@code tableMenu}, the menu of the table.
     */
    static void install(Table table, Menu tableMenu, Cells cells, Services services) {
        CellValueMenu menu = new CellValueMenu(table, tableMenu, cells, services);
        table.addListener(SWT.MouseDown, menu::onMouseDown);
        table.addListener(SWT.MenuDetect, menu::onMenuDetect);
        table.addListener(SWT.Dispose, event -> menu.dispose());
    }

    /** Keeps where the right button went down with Ctrl; any other press forgets it. */
    private void onMouseDown(Event event) {
        ctrlPress = event.button == 3 && (event.stateMask & SWT.MOD1) != 0 ? new Point(event.x, event.y) : null;
    }

    /**
     * Sets the menu of the gesture as the menu of the table, which SWT shows
     * once the listeners ran: the value menu of the cell the right button
     * went down on with Ctrl, no menu after Ctrl and the right button outside
     * a cell of a field, else the menu of the table.
     */
    private void onMenuDetect(Event event) {
        Point press = ctrlPress;
        ctrlPress = null;
        Menu menu = tableMenu;
        if (event.detail == SWT.MENU_MOUSE && press != null && isNear(table.toControl(event.x, event.y), press)) {
            Cell cell = cells.at(press);
            if (cell == null) {
                // as the legacy listener, which shows no menu there
                event.doit = false;
                return;
            }
            menu = valueMenu(cell);
        }
        if (!tableMenu.isDisposed() && table.getMenu() != menu) {
            table.setMenu(menu);
        }
    }

    private static boolean isNear(Point point, Point press) {
        return Math.abs(point.x - press.x) <= PRESS_TOLERANCE && Math.abs(point.y - press.y) <= PRESS_TOLERANCE;
    }

    /** A new value menu of {@code cell}, in place of the last one. */
    private Menu valueMenu(Cell cell) {
        if (valueMenu != null && !valueMenu.isDisposed()) {
            valueMenu.dispose();
        }
        CaseSession session = services.sessionManager().getSession();
        FieldInfos fieldInfos = session == null ? null : session.getSource().getLeafReader().getFieldInfos();
        FieldValueMenu model = FieldValueMenu.of(fieldInfos, cell.field(), cell.text());

        Menu menu = new Menu(table);
        // legacy FieldValuePopupMenu.java:78-95: the value, with a button that copies it
        if (model.showsValue()) {
            MenuItem copy = new MenuItem(menu, SWT.PUSH);
            copy.setText(shown(model.value()));
            if (copyIcon != null) {
                copy.setImage(copyIcon);
            }
            copy.setData(SearchBarPart.SWTBOT_KEY, VALUE_WIDGET_ID);
            copy.addListener(SWT.Selection, event -> copy(model.value()));
        }
        new MenuItem(menu, SWT.SEPARATOR);
        for (FieldValueMenu.Entry entry : model.entries()) {
            if (entry.isSubmenu()) {
                // a field of several values: an item per value (:152-179)
                MenuItem cascade = new MenuItem(menu, SWT.CASCADE);
                cascade.setText(entry.kind().text());
                cascade.setData(SearchBarPart.SWTBOT_KEY, widgetIdOf(entry.kind()));
                Menu values = new Menu(cascade);
                cascade.setMenu(values);
                for (String value : entry.values()) {
                    MenuItem item = new MenuItem(values, SWT.PUSH);
                    item.setText(shown(value));
                    item.addListener(SWT.Selection, event -> apply(model, entry.kind(), value));
                }
            } else {
                MenuItem item = new MenuItem(menu, SWT.PUSH);
                item.setText(entry.kind().text());
                item.setData(SearchBarPart.SWTBOT_KEY, widgetIdOf(entry.kind()));
                String value = entry.values().isEmpty() ? model.value() : entry.values().get(0);
                item.addListener(SWT.Selection, event -> apply(model, entry.kind(), value));
            }
        }
        // the menu of the table again once this one is gone (the menu of the
        // next gesture is set anyway, when it comes)
        menu.addListener(SWT.Hide, event -> table.getDisplay().asyncExec(() -> {
            if (!table.isDisposed() && table.getMenu() == menu && !tableMenu.isDisposed()) {
                table.setMenu(tableMenu);
            }
        }));
        valueMenu = menu;
        return menu;
    }

    /**
     * The filter of the entry chosen, in the column filters, and the results
     * listed again (legacy {@code actionPerformed}, {@code :195-255}). A
     * filter that cannot be made changes nothing: "equals" over a text that is
     * no number in a numeric field, as the legacy action ends with the
     * exception of the number, and an expression that does not parse, which
     * the legacy would keep and fail every later listing with (DV-80).
     */
    private void apply(FieldValueMenu model, FieldValueMenu.Kind kind, String value) {
        CaseSession session = services.sessionManager().getSession();
        if (session == null) {
            return;
        }
        ColumnFilter filter;
        try {
            filter = model.filterOf(kind, value, session.getSource());
        } catch (NumberFormatException | UnsupportedOperationException e) {
            LOGGER.info("No {} filter of {} for '{}': {}", kind, model.field(), value, e.toString());
            return;
        } catch (Exception e) {
            LOGGER.warn("The {} filter of {} for '{}' could not be made; nothing filtered", kind, model.field(),
                    value, e);
            return;
        }
        ColumnFilters.set(services.filterState(), filter);
        SearchJobs.refresh(services.searchService());
    }

    /** Puts {@code value} on the clipboard (the copy button of the legacy menu). */
    private void copy(String value) {
        Clipboard clipboard = new Clipboard(table.getDisplay());
        try {
            clipboard.setContents(new Object[] { value }, new Transfer[] { TextTransfer.getInstance() });
        } finally {
            clipboard.dispose();
        }
    }

    /**
     * A value as the text of a menu item: the ampersands doubled (SWT reads
     * one as the mnemonic) and the control characters as spaces (a tab would
     * start the text of an accelerator).
     */
    static String shown(String value) {
        StringBuilder text = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '&') {
                text.append("&&"); //$NON-NLS-1$
            } else {
                text.append(c < ' ' ? ' ' : c);
            }
        }
        return text.toString();
    }

    /** The table goes: the last value menu, the menu of the table it may hold the place of, and the icon. */
    private void dispose() {
        if (valueMenu != null && !valueMenu.isDisposed()) {
            valueMenu.dispose();
        }
        if (!tableMenu.isDisposed()) {
            tableMenu.dispose();
        }
        if (copyIcon != null && !copyIcon.isDisposed()) {
            copyIcon.dispose();
        }
    }
}
