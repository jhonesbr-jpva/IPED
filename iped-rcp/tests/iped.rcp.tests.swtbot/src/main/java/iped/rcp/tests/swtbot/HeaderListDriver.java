package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;

import iped.rcp.views.ColumnValueListPopup;
import iped.utils.LocalizedFormat;

/**
 * Opens and drives the list of the values of a column of the results table,
 * which the right button on the header of the column opens (task T187,
 * inventory TB-18; {@code ColumnValueListPopup}), as
 * {@code ResultsTableTest} drives it: the menu event at a point of the header,
 * as the platform sends it, then the list once it shows the values counted
 * over the rows the table lists. Used by {@code TimelineTableViewTest} (task
 * T224: the list of the time events over the rows of the timeline view).
 */
final class HeaderListDriver {

    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";

    private HeaderListDriver() {
    }

    /**
     * Opens the list of the header of {@code field} and waits until it shows
     * the values counted; returns a bot over its shell.
     */
    static SWTBot open(SWTBot bot, SWTBotTable table, String field, long timeoutMs) {
        assertFalse("the right button on the header of " + field + " opens no menu", headerClick(table, field));
        Shell shell = openShell();
        assertNotNull("the right button on the header of " + field + " opens its list", shell);
        SWTBot list = new SWTBotShell(shell).bot();
        Table values = list.tableWithId(ColumnValueListPopup.VALUES_ID).widget;
        waitUntil(bot, "the list of " + field + " must show its values",
                () -> UIThreadRunnable.syncExec((BoolResult) () -> !values.isDisposed()
                        && values.getData(ColumnValueListPopup.COUNTED_KEY) != null
                        && "".equals(values.getData(ColumnValueListPopup.SEARCHED_KEY))),
                timeoutMs);
        return list;
    }

    /** The texts of the rows of a list, the rows filled when read (virtual table). */
    static List<String> rows(SWTBot list) {
        Table values = list.tableWithId(ColumnValueListPopup.VALUES_ID).widget;
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < values.getItemCount(); i++) {
                rows.add(values.getItem(i).getText());
            }
            return rows;
        });
    }

    /** Checks the row of {@code text} of a list, as a click on its check box. */
    static void check(SWTBot list, String text) {
        SWTBotTable values = list.tableWithId(ColumnValueListPopup.VALUES_ID);
        int row = rows(list).indexOf(text);
        assertTrue("the list has the row " + text, row >= 0);
        values.getTableItem(row).check();
    }

    /** The value of a row of a list: its text without the count between the last parentheses. */
    static String valueOf(String row) {
        return row.substring(0, row.lastIndexOf(" ("));
    }

    /** The count of a row of a list: the number between the last parentheses. */
    static int countOf(String row) throws java.text.ParseException {
        int open = row.lastIndexOf(" (");
        return LocalizedFormat.getNumberInstance().parse(row.substring(open + 2, row.length() - 1)).intValue();
    }

    /** Closes the lists of the headers left open. */
    static void closeAll() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && ColumnValueListPopup.SHELL_ID.equals(shell.getData(SWTBOT_KEY))) {
                    shell.close();
                }
            }
        });
    }

    /** The open list of a header, or {@code null}. */
    private static Shell openShell() {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && ColumnValueListPopup.SHELL_ID.equals(shell.getData(SWTBOT_KEY))) {
                    return shell;
                }
            }
            return null;
        });
    }

    /**
     * The right button on the header of the column of {@code field}: the menu
     * event at a point of the header, as the platform sends it, the column
     * scrolled into view first.
     *
     * @return whether a menu shows ({@code doit} of the menu event)
     */
    private static boolean headerClick(SWTBotTable table, String field) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            Table widget = table.widget;
            int index = widget.indexOf(column(widget, field));
            widget.showColumn(widget.getColumn(index));
            int x;
            if (widget.getItemCount() == 0) {
                x = 4;
            } else {
                Rectangle cell = widget.getItem(widget.getTopIndex()).getBounds(index);
                x = cell.x + Math.min(cell.width / 2, 20);
            }
            Rectangle area = widget.getClientArea();
            Point onScreen = widget.toDisplay(x, area.y + widget.getHeaderHeight() / 2);
            Event detect = new Event();
            detect.x = onScreen.x;
            detect.y = onScreen.y;
            detect.detail = SWT.MENU_MOUSE;
            detect.doit = true;
            widget.notifyListeners(SWT.MenuDetect, detect);
            return detect.doit;
        });
    }

    private static TableColumn column(Table table, String field) {
        for (TableColumn column : table.getColumns()) {
            if (field.equals(column.getData())) {
                return column;
            }
        }
        throw new AssertionError("the table has no column of " + field);
    }

    private static void waitUntil(SWTBot bot, String failureMessage, BooleanSupplier check, long timeoutMs) {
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
}
