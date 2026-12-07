package iped.rcp.views;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import iped.data.IItemId;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.core.search.ResultSet;

/**
 * The highlighted rows of the results views as positions in a result set
 * (task T168, inventory TB-14 and TB-02, FR-007): a view resolves its
 * highlighted rows against the result set it lists, the one its rows show,
 * never against the data its widgets cached (an SWT virtual table has no data
 * on the rows it never painted) nor against the active result set of the
 * service (a newer one the view may not have listed yet). So the actions read
 * every highlighted row, painted or not, as the legacy actions read every
 * selected row of the table model ({@code BookmarksManager.java:550-551}).
 *
 * <p>
 * When a view lists a new result set in place of the one it listed,
 * {@link #carry} tells which items stay highlighted, as in the legacy table:
 * the rows of another query highlight nothing (a new search or filter clears
 * the selection, {@code UICaseSearchFilterListener.java:47-60}, and the
 * viewers empty, {@code ResultTableListener.java:82-89}); a sort highlights
 * the lead item again at its new row ({@code ResultTableRowSorter.java:126-149});
 * and the refresh of a near-live reload (FR-029) keeps every highlighted item.
 * Items are matched by their engine ids: in the timeline view, the row of the
 * same timestamp of the item.
 */
public final class SelectionCarry {

    private static final int[] NO_ROWS = new int[0];

    /**
     * What a new result set keeps highlighted: {@code rows} ascending and the
     * {@code lead} row among them ({@code -1} when none), by
     * {@code relation} to the result set listed before.
     */
    public record Carried(ResultSet.Relation relation, int[] rows, int lead) {

        /** Whether nothing stays highlighted. */
        public boolean isEmpty() {
            return rows.length == 0;
        }
    }

    private SelectionCarry() {
    }

    /**
     * The items {@code next} keeps highlighted when it is listed in place of
     * {@code previous}, where {@code highlighted} rows (ascending) were
     * highlighted, {@code lead} (one of them, or {@code -1}: the first) being
     * the lead row: none for the rows of another query, the lead item for a
     * sort of the same rows, every highlighted item for a near-live refresh.
     */
    public static Carried carry(ResultSet previous, int[] highlighted, int lead, ResultSet next) {
        ResultSet.Relation relation = next.relationTo(previous);
        int[] rows = previous == null ? NO_ROWS : inRange(highlighted, previous);
        if (relation == ResultSet.Relation.UNRELATED || rows.length == 0) {
            return new Carried(relation, NO_ROWS, -1);
        }
        int leadRow = Arrays.binarySearch(rows, lead) >= 0 ? lead : rows[0];
        IItemId leadItem = previous.result().getItem(leadRow);
        if (relation == ResultSet.Relation.REORDERED) {
            int row = firstRowOf(next, leadItem);
            return row < 0 ? new Carried(relation, NO_ROWS, -1) : new Carried(relation, new int[] { row }, row);
        }
        Set<IItemId> kept = new HashSet<>(rows.length * 2);
        for (int row : rows) {
            kept.add(previous.result().getItem(row));
        }
        int[] found = new int[Math.min(rows.length, next.size())];
        int count = 0;
        int newLead = -1;
        for (int row = 0; row < next.size(); row++) {
            IItemId item = next.result().getItem(row);
            if (kept.contains(item)) {
                if (count == found.length) {
                    found = Arrays.copyOf(found, Math.min(next.size(), count * 2 + 1));
                }
                found[count++] = row;
                if (newLead < 0 && leadItem.equals(item)) {
                    newLead = row;
                }
            }
        }
        if (count == 0) {
            return new Carried(relation, NO_ROWS, -1);
        }
        return new Carried(relation, count == found.length ? found : Arrays.copyOf(found, count),
                newLead >= 0 ? newLead : found[0]);
    }

    /** {@code rows} that are positions in {@code result}, ascending (a sorted copy). */
    public static int[] inRange(int[] rows, ResultSet result) {
        if (result == null || rows.length == 0) {
            return NO_ROWS;
        }
        int[] sorted = rows.clone();
        Arrays.sort(sorted);
        int from = 0;
        while (from < sorted.length && sorted[from] < 0) {
            from++;
        }
        int to = sorted.length;
        while (to > from && sorted[to - 1] >= result.size()) {
            to--;
        }
        return from == 0 && to == sorted.length ? sorted : Arrays.copyOfRange(sorted, from, to);
    }

    /** Every row of a result set of {@code size} rows, ascending: what Ctrl+A highlights. */
    public static int[] allRows(int size) {
        int[] rows = new int[Math.max(0, size)];
        Arrays.setAll(rows, row -> row);
        return rows;
    }

    /**
     * The rows of a result set of {@code size} rows that are not among
     * {@code rows}, ascending. {@code rows} must be ascending; repeated rows
     * and rows out of range are ignored. A view whose widget highlights rows
     * one at a time highlights most of the rows faster as every row less the
     * others.
     */
    public static int[] complement(int[] rows, int size) {
        int inside = 0;
        int last = -1;
        for (int row : rows) {
            if (row > last && row < size) {
                inside++;
                last = row;
            }
        }
        int[] others = new int[Math.max(0, size - inside)];
        int count = 0;
        int next = 0;
        for (int row : rows) {
            if (row < next || row >= size) {
                continue;
            }
            while (next < row) {
                others[count++] = next++;
            }
            next = row + 1;
        }
        while (next < size) {
            others[count++] = next++;
        }
        return others;
    }

    /** The items of {@code rows} of {@code result}, in the order of the rows; rows out of range are left out. */
    public static List<ItemId> itemsOf(ResultSet result, int[] rows) {
        if (result == null) {
            return List.of();
        }
        List<ItemId> items = new ArrayList<>(rows.length);
        for (int row : rows) {
            if (row >= 0 && row < result.size()) {
                items.add(toApiId(result.result().getItem(row)));
            }
        }
        return items;
    }

    /**
     * The row among {@code rows} (ascending) of {@code result} that shows
     * {@code item}, the first one; otherwise the first of {@code rows}, or
     * {@code -1} without rows.
     */
    public static int leadRow(ResultSet result, int[] rows, ItemId item) {
        if (rows.length == 0) {
            return -1;
        }
        if (item != null && result != null) {
            for (int row : rows) {
                if (row >= 0 && row < result.size() && matches(result.result().getItem(row), item)) {
                    return row;
                }
            }
        }
        return rows[0];
    }

    /**
     * The item selection of {@code rows} of {@code result}, with the item of
     * the {@code lead} row as the active item (the first item when
     * {@code lead} is {@code -1}), published by {@code origin}. Without rows,
     * the empty selection whatever the lead row, so the viewers empty, as the
     * legacy table clears them when no row is selected
     * ({@code ResultTableListener.java:82-89}); a lead row out of the rows (a
     * row just deselected) is still the active item while other rows remain,
     * as the legacy table shows the item of its lead row. The same object as
     * {@code previous} when that already selects the same items with the same
     * active item, so publishing it again changes nothing (the viewers do not
     * reload).
     */
    public static SelectionContext contextOf(ResultSet result, int[] rows, int lead, String origin,
            SelectionContext previous) {
        List<ItemId> items = itemsOf(result, rows);
        ItemId active;
        if (items.isEmpty()) {
            active = null;
        } else if (lead >= 0 && lead < result.size()) {
            active = toApiId(result.result().getItem(lead));
        } else {
            active = items.get(0);
        }
        if (previous != null && Objects.equals(previous.activeItem(), active)
                && previous.selectedItems().equals(items)) {
            return previous;
        }
        return new SelectionContext(active, items, origin);
    }

    /** First row of {@code result} that shows {@code item}, or {@code -1}. */
    private static int firstRowOf(ResultSet result, IItemId item) {
        for (int row = 0; row < result.size(); row++) {
            if (item.equals(result.result().getItem(row))) {
                return row;
            }
        }
        return -1;
    }

    private static boolean matches(IItemId engineId, ItemId item) {
        return engineId.getSourceId() == item.sourceId() && engineId.getId() == item.id();
    }

    private static ItemId toApiId(IItemId itemId) {
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }
}
