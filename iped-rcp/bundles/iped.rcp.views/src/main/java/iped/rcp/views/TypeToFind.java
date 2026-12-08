package iped.rcp.views;

import java.io.IOException;
import java.text.Collator;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;

import org.apache.lucene.document.Document;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.swt.SWT;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.TimelineResults.TimeItemId;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.items.CellText;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Type-to-find of the results table (task T169, inventory KB-08): the legacy
 * {@code ResultTableListener.keyTyped}, {@code findRow} and {@code compare}
 * ({@code ResultTableListener.java:386-458}) without the widget.
 *
 * <p>
 * A character typed within {@value #KEY_INTERVAL_MILLIS} ms of the previous
 * one adds to the text, except the same single character typed again, which
 * keeps the text, so the search moves on to the next row that starts with it.
 * The search is a binary search, by a collator at primary strength, for the
 * first row after the highlighted one whose cell text starts with the text;
 * without one, it goes round to the top. As in the legacy code, the binary
 * search takes the rows as ascending by their text, never finds the
 * highlighted row itself and, with no row highlighted, starts after the last
 * row.
 *
 * <p>
 * The text of a cell is the text the table shows ({@link Cells}, task T186:
 * the text of the legacy {@code ResultTableModel.getValueAt}, which the legacy
 * search compares without the highlight tags of a name with hits; inventory
 * divergences DV-49, the date columns, and DV-76, the escaped name).
 *
 * <p>
 * The typed text is kept on the UI thread; the search runs on any thread,
 * with its own collator ({@link #newCollator()}).
 */
final class TypeToFind {

    /** Interval within which a typed character adds to the text (legacy 500 ms). */
    static final long KEY_INTERVAL_MILLIS = 500;

    /**
     * The fields whose columns show dates and times: the four dates of a file
     * (legacy {@code ResultTableModel.basicDateFields}) and the time stamps
     * of the timeline view; the metadata of type {@code Date} too
     * ({@link #isDateField}).
     */
    private static final List<String> DATE_FIELDS = List.of(BasicProps.CREATED, BasicProps.MODIFIED,
            BasicProps.ACCESSED, BasicProps.CHANGED, BasicProps.TIMESTAMP);

    private String text = "";

    /** Time of the previous typed character, as the legacy {@code lastKeyTime}. */
    private long lastKeyTime = -1;

    /**
     * Whether a key event types a character of the text (legacy filter,
     * {@code ResultTableListener.java:393-395}): a character typed without
     * Ctrl, Alt or Shift (nor Command, the Ctrl of the shortcuts on macOS),
     * other than Space, Tab, Esc, Backspace and Delete. Keys that type no
     * character (arrows, function keys) never do, as in AWT, which sends no
     * key typed event for them.
     *
     * @param character the character of the SWT key event
     * @param stateMask the modifiers of the SWT key event
     */
    static boolean typesText(char character, int stateMask) {
        if (character == 0 || (stateMask & (SWT.CTRL | SWT.ALT | SWT.SHIFT | SWT.COMMAND)) != 0) {
            return false;
        }
        return character != ' ' && character != SWT.TAB && character != SWT.ESC && character != SWT.BS
                && character != SWT.DEL;
    }

    /**
     * Whether the column of {@code field} shows dates or times. The task line
     * of T169 says date columns do not react, as the Javadoc of the legacy
     * {@code keyTyped} says; the legacy code itself reacts on them, since the
     * dates are indexed as text (inventory divergence DV-49).
     */
    static boolean isDateField(String field) {
        return DATE_FIELDS.contains(field) || Date.class.equals(IndexItem.getMetadataTypes().get(field));
    }

    /**
     * Adds a typed character to the text (legacy {@code :413-419}): after more
     * than {@value #KEY_INTERVAL_MILLIS} ms the text starts again; the same
     * single character typed again keeps the text.
     *
     * @param time the time of the key, in milliseconds
     * @return the text to search
     */
    String type(char character, long time) {
        if (time - lastKeyTime > KEY_INTERVAL_MILLIS) {
            text = "";
        }
        lastKeyTime = time;
        if (text.length() != 1 || text.charAt(0) != character) {
            text += character;
        }
        return text;
    }

    /**
     * The row to highlight (legacy {@code :421-428}): the first row after
     * {@code highlightedRow} whose cell starts with {@code search}, going
     * round to the top; the highlighted row itself is never found. With no
     * row highlighted ({@code -1}) the search starts after the last row, so
     * it never finds the last row, as in the legacy code.
     *
     * @param cells          the cell text of a row of the sorted column
     * @param rowCount       the number of rows
     * @param highlightedRow the first highlighted row, or -1
     * @return the row, or -1 when none starts with {@code search}
     */
    static int find(IntFunction<String> cells, int rowCount, int highlightedRow, String search, Collator collator) {
        int initialRow = highlightedRow < 0 ? rowCount - 1 : highlightedRow;
        int found = findRow(cells, initialRow + 1, rowCount - 1, search, collator);
        if (found < 0) {
            found = findRow(cells, 0, initialRow - 1, search, collator);
        }
        return found;
    }

    /**
     * Binary search for the first row of {@code from..to} whose cell starts
     * with {@code search} (legacy {@code findRow}, {@code :432-446}).
     *
     * @return the row, or -1
     */
    static int findRow(IntFunction<String> cells, int from, int to, String search, Collator collator) {
        while (from < to) {
            int mid = (from + to) >> 1;
            int cmp = compare(cells.apply(mid), search, collator);
            if (cmp > 0) {
                to = mid - 1;
            } else if (cmp < 0) {
                from = mid + 1;
            } else {
                to = mid;
            }
        }
        if (from == to && compare(cells.apply(from), search, collator) == 0) {
            return from;
        }
        return -1;
    }

    /**
     * Compares the start of a cell with the text (legacy {@code compare},
     * {@code :448-454}): an empty cell comes first; a longer cell is cut to
     * the length of the text.
     */
    static int compare(String cell, String search, Collator collator) {
        if (cell.isEmpty() && !search.isEmpty()) {
            return -1;
        }
        if (cell.length() > search.length()) {
            cell = cell.substring(0, search.length());
        }
        return collator.compare(cell, search);
    }

    /** The collator of the search: the default locale at primary strength, as the legacy listener's. */
    static Collator newCollator() {
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        return collator;
    }

    /**
     * The texts of the cells of the sorted column of a result set as the table
     * shows them (task T186, {@link CellText}; the legacy search compares the
     * text of {@code ResultTableModel.getValueAt}), read from the index for
     * each row a search probes, off the UI thread. The formats are the
     * search's own: one instance per search, on the thread of its Job. The
     * group of events of a row of the timeline view is read from doc values
     * of its own, since those the row keeps are read on the UI thread as the
     * table paints; the time stamps are dates, which the search skips
     * ({@link #isDateField}).
     */
    static final class Cells implements IntFunction<String> {

        private final CaseSession session;
        private final ICaseSessionManager sessions;
        private final BookmarkService bookmarks;
        private final ResultSet rows;
        private final String field;
        private final IProgressMonitor monitor;
        private final CellText text = CellText.create();
        private final Set<String> storedFields;

        /**
         * @param session   the case session the search started in
         * @param sessions  the session manager, to stop when the session changed
         * @param bookmarks the bookmarks, for the bookmark column
         * @param rows      the result set the table listed when the search started
         * @param field     the sorted field
         * @param monitor   the monitor of the Job of the search
         */
        Cells(CaseSession session, ICaseSessionManager sessions, BookmarkService bookmarks, ResultSet rows,
                String field, IProgressMonitor monitor) {
            this.session = session;
            this.sessions = sessions;
            this.bookmarks = bookmarks;
            this.rows = rows;
            this.field = field;
            this.monitor = monitor;
            this.storedFields = CellText.storedFields(List.of(field));
        }

        /**
         * The text of the cell of {@code row}; {@link CellText#error()} when the
         * index cannot be read, as the legacy cell shows.
         *
         * @throws OperationCanceledException when the session changed or the
         *                                    Job was canceled
         */
        @Override
        public String apply(int row) {
            if (monitor.isCanceled() || sessions.getSession() != session) {
                throw new OperationCanceledException();
            }
            IItemId itemId = rows.result().getItem(row);
            if (ResultColumns.BOOKMARK.equals(field)) {
                return CellText.bookmarks(bookmarks.getBookmarksOf(new ItemId(itemId.getSourceId(), itemId.getId())));
            }
            IPEDMultiSource source = session.getSource();
            try {
                if (itemId instanceof TimeItemId timeItem && BasicProps.TIME_EVENT.equals(field)) {
                    return timeItem.getTimeEventValue(
                            source.getLeafReader().getSortedSetDocValues(ExtraProperties.TIME_EVENT_GROUPS));
                }
                Document doc = source.getReader().document(source.getLuceneId(itemId), storedFields);
                return text.of(itemId, doc, field);
            } catch (IOException e) {
                return CellText.error();
            }
        }
    }
}
