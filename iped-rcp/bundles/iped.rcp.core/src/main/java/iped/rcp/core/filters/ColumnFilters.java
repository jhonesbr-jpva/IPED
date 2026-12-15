package iped.rcp.core.filters;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.data.IPEDMultiSource;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.task.index.IndexItem;
import iped.exception.ParseException;
import iped.exception.QueryNodeException;
import iped.search.IMultiSearchResult;
import iped.viewers.api.IResultSetFilter;

/**
 * The column filters of the results table (task T187, inventories TB-17 and
 * TB-18): the port without a toolkit of the legacy
 * {@code TableHeaderFilterManager} ({@code TableHeaderFilterManager.java:32-284}),
 * which the value menu of a cell (Ctrl and the right button,
 * {@code FieldValuePopupMenu}) and the header of a column fill. One filter per
 * field: a new filter of a field takes the place of the one it had
 * ({@link #with}).
 *
 * <p>
 * An immutable set, held by the {@link FilterStateService#COLUMNS} slot of the
 * filters: its query leg is the AND of the queries of the filters
 * ({@link #query}, the legacy {@code getQuery}, {@code :168-182}), and its
 * result-set leg is the set itself, which applies the value filters
 * ({@link #filterResult}, the legacy {@code getFilter}, {@code :236-268}) and
 * holds the filters for the next change ({@link #of}). The slot comes last in
 * the result-set pipeline, as the legacy filterer of the header comes after
 * those of the similar images and faces ({@code App.java:850-853}). "Clear" of
 * the filters panel and the close of the case clear the slot, as the legacy
 * {@code clearFilter} ({@code :275-283}).
 *
 * <p>
 * The factories make each filter as the legacy {@code add*Filter} methods do
 * ({@code :87-107,131-147,201-223}): the field and the value escaped by
 * {@link QueryBuilder#escape}, the value trimmed, and the expression parsed
 * by the {@code QueryBuilder} of the case; "empty" and "not empty" read the
 * type of the field itself, not the one of its escaped name
 * ({@link #emptyExpression}, DV-80). The values chosen in the list of the
 * header of a column ({@link ColumnFilter.Values}, made by
 * {@link ColumnValueList#filterOf}) read the source of the count of the list:
 * the set is a {@link SourceBoundFilter}, which a near-live reload rebuilds
 * over the new source ({@link #on}, task T156).
 */
public final class ColumnFilters implements SourceBoundFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(ColumnFilters.class);

    /** No column filter. */
    public static final ColumnFilters NONE = new ColumnFilters(new LinkedHashMap<>());

    /** The filters by field, in the order their fields were first filtered. */
    private final Map<String, ColumnFilter> filters;

    private ColumnFilters(LinkedHashMap<String, ColumnFilter> filters) {
        this.filters = Collections.unmodifiableMap(filters);
    }

    /** The column filters {@code state} holds in its {@link FilterStateService#COLUMNS} slot, or {@link #NONE}. */
    public static ColumnFilters of(FilterStateService state) {
        return of(state.getResultSetFilter(FilterStateService.COLUMNS));
    }

    private static ColumnFilters of(IResultSetFilter slotFilter) {
        return slotFilter instanceof ColumnFilters set ? set : NONE;
    }

    /**
     * Puts {@code filter} in the {@link FilterStateService#COLUMNS} slot of
     * {@code state}, in the place of the filter of its field, if any: one
     * change of both legs of the slot. The caller lists the results again, as
     * the legacy menu calls {@code updateFileListing}.
     */
    public static void set(FilterStateService state, ColumnFilter filter) {
        state.updateSlot(FilterStateService.COLUMNS, slot -> of(slot.filter()).with(filter).toSlot());
    }

    /**
     * Takes the filter of {@code field} out of the
     * {@link FilterStateService#COLUMNS} slot of {@code state} (legacy
     * {@code removeFilter}, {@code :52-59}); the slot is cleared with its last
     * filter.
     */
    public static void remove(FilterStateService state, String field) {
        state.updateSlot(FilterStateService.COLUMNS, slot -> of(slot.filter()).without(field).toSlot());
    }

    /** These filters with {@code filter} in the place of the filter of its field, if any. */
    public ColumnFilters with(ColumnFilter filter) {
        LinkedHashMap<String, ColumnFilter> next = new LinkedHashMap<>(filters);
        next.put(filter.field(), filter);
        return new ColumnFilters(next);
    }

    /** These filters without the filter of {@code field}. */
    public ColumnFilters without(String field) {
        if (!filters.containsKey(field)) {
            return this;
        }
        LinkedHashMap<String, ColumnFilter> next = new LinkedHashMap<>(filters);
        next.remove(field);
        return new ColumnFilters(next);
    }

    public boolean isEmpty() {
        return filters.isEmpty();
    }

    /** Whether {@code field} has a filter (legacy {@code isFieldFiltered}, {@code :154-157}). */
    public boolean isFiltered(String field) {
        return filters.containsKey(field);
    }

    /** The filter of {@code field}, or {@code null}. */
    public ColumnFilter filterOf(String field) {
        return filters.get(field);
    }

    /** The filters, in the order their fields were first filtered. */
    public List<ColumnFilter> filters() {
        return List.copyOf(filters.values());
    }

    /**
     * The query the filters add to the search: the AND of the queries of the
     * query filters, or {@code null} without one (legacy {@code getQuery}).
     */
    public Query query() {
        BooleanQuery.Builder and = new BooleanQuery.Builder();
        int count = 0;
        for (ColumnFilter filter : filters.values()) {
            Query query = filter.query();
            if (query != null) {
                and.add(query, Occur.MUST);
                count++;
            }
        }
        return count > 0 ? and.build() : null;
    }

    /**
     * Whether {@link #filterResult} drops rows (task T227): with a value
     * filter of a cell or values chosen in the list of a header. The other
     * filters filter through the query leg alone, and {@link #filterResult}
     * gives back the result it gets, as the legacy {@code getFilter}
     * ({@code :236-268}), which the legacy {@code CaseSearcherFilter} then
     * does not count among the filters of the listing
     * ({@link FilterStateService#getNumFilters}).
     */
    boolean dropsRows() {
        for (ColumnFilter filter : filters.values()) {
            if (filter instanceof ColumnFilter.Values || filter instanceof ColumnFilter.ValueFilter) {
                return true;
            }
        }
        return false;
    }

    /**
     * Applies the filters of the listed items, one after the other, stopping
     * at an empty result (legacy {@code getFilter}, {@code :238-266}): first
     * the values chosen in the lists of the headers, then the value filters of
     * the menu of a cell, as the legacy manager applies the ords of its lists
     * before its other filters. Each one keeps or drops each item by its own
     * values, so the order changes neither the items nor their order. As the
     * legacy {@code FilterManager.applyFilter} ({@code FilterManager.java:361-374}),
     * a filter whose doc values cannot be read lets the whole result through:
     * {@code src} is returned, with a warning.
     */
    @Override
    public IMultiSearchResult filterResult(IMultiSearchResult src) {
        IMultiSearchResult result = src;
        try {
            for (ColumnFilter filter : filters.values()) {
                if (filter instanceof ColumnFilter.Values values) {
                    result = withSourceOf(src, values.filterResult(result));
                    if (result.getLength() <= 0) {
                        return result;
                    }
                }
            }
            for (ColumnFilter filter : filters.values()) {
                if (filter instanceof ColumnFilter.ValueFilter value) {
                    result = withSourceOf(src, value.filterResult(result));
                    if (result.getLength() <= 0) {
                        return result;
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("The column filters {} could not be applied; they let the result through", label(), e);
            return src;
        }
        return result;
    }

    /**
     * {@code filtered} with the case source of {@code src}: each filter makes
     * its result without one, and the next value filter of the set reads the
     * source of the result it filters (without it, the second value filter of
     * a set failed, and the set let the whole result through).
     */
    private static IMultiSearchResult withSourceOf(IMultiSearchResult src, IMultiSearchResult filtered) {
        if (filtered instanceof MultiSearchResult multi && multi.getIPEDSource() == null) {
            multi.setIPEDSource(src.getIPEDSource());
        }
        return filtered;
    }

    /**
     * The source of the first list of values among these filters (task T156),
     * or {@code null} without one: the other filters read the source of the
     * result they filter or none.
     */
    @Override
    public IPEDMultiSource source() {
        for (ColumnFilter filter : filters.values()) {
            if (filter instanceof ColumnFilter.Values values) {
                return values.source();
            }
        }
        return null;
    }

    /**
     * Whether every list of values among these filters was counted on
     * {@code target}: lists counted before and after a near-live reload may
     * sit side by side, so the set is rebuilt unless all of them read
     * {@code target}.
     */
    @Override
    public boolean readsOnly(IPEDMultiSource target) {
        for (ColumnFilter filter : filters.values()) {
            if (filter instanceof ColumnFilter.Values values && values.source() != target) {
                return false;
            }
        }
        return true;
    }

    /**
     * These filters over {@code target} (task T156): each list of values
     * rebuilt there with the same ranges or terms ({@link ColumnFilter.Values#on}),
     * the other filters as they are; this set when nothing changed.
     *
     * @throws IOException when a list of values cannot be resolved on
     *                     {@code target}
     */
    @Override
    public ColumnFilters on(IPEDMultiSource target) throws IOException {
        if (target == null) {
            return this;
        }
        LinkedHashMap<String, ColumnFilter> next = new LinkedHashMap<>(filters);
        boolean changed = false;
        for (Map.Entry<String, ColumnFilter> entry : filters.entrySet()) {
            if (entry.getValue() instanceof ColumnFilter.Values values) {
                ColumnFilter.Values rebuilt = values.on(target);
                if (rebuilt != values) {
                    next.put(entry.getKey(), rebuilt);
                    changed = true;
                }
            }
        }
        return changed ? new ColumnFilters(next) : this;
    }

    /**
     * Whether the filter of {@code field} is "empty", the one the check box of
     * the list of its header shows checked (legacy
     * {@code getContainsEmptyFilter}, {@code :189-193}).
     */
    public boolean isEmptyFilter(String field) {
        return filters.get(field) instanceof ColumnFilter.Expression expression
                && expression.expression().equals(emptyExpression(field));
    }

    /**
     * Whether the filter of {@code field} is "not empty" (legacy
     * {@code getContainsNonEmptyFilter}, {@code :195-199}).
     */
    public boolean isNonEmptyFilter(String field) {
        return filters.get(field) instanceof ColumnFilter.Expression expression
                && expression.expression().equals(nonEmptyExpression(field));
    }

    /**
     * The text of the filters in the active filters: the text of each
     * filter, as the legacy filters panel lists them ({@link ColumnFilter#label}).
     */
    public String label() {
        return filters.values().stream().map(ColumnFilter::label).collect(Collectors.joining(", "));
    }

    @Override
    public String toString() {
        return label();
    }

    /** Both legs of the slot of these filters, or the empty slot. */
    FilterStateService.SlotFilters toSlot() {
        return filters.isEmpty() ? FilterStateService.SlotFilters.EMPTY
                : new FilterStateService.SlotFilters(query(), this, label());
    }

    // ------------------------------------------------------------------
    // the filters, as the legacy add*Filter methods make them

    /** The items whose field has the value (legacy {@code addEqualsFilter}). */
    public static ColumnFilter equalTo(String field, String value) {
        return new ColumnFilter.Equals(field, value);
    }

    /** The items whose field starts with the value (legacy {@code addStartsWithFilter}). */
    public static ColumnFilter startsWith(String field, String value) {
        return new ColumnFilter.StartsWith(field, value);
    }

    /** {@code field:"value"} (legacy {@code addFilter(String, String)}, {@code :201-205}). */
    public static ColumnFilter contains(IPEDMultiSource source, String field, String value)
            throws ParseException, QueryNodeException {
        return expression(source, field, containsExpression(field, value));
    }

    /** {@code -field:"value"} (legacy {@code addNegativeFilter}, {@code :207-211}). */
    public static ColumnFilter notContains(IPEDMultiSource source, String field, String value)
            throws ParseException, QueryNodeException {
        return expression(source, field, notContainsExpression(field, value));
    }

    /** {@code field:[* TO value]} (legacy {@code addLessThanFilter}, {@code :213-217}). */
    public static ColumnFilter lessThan(IPEDMultiSource source, String field, String value)
            throws ParseException, QueryNodeException {
        return expression(source, field, lessThanExpression(field, value));
    }

    /** {@code field:[value TO *]} (legacy {@code addGreaterThanFilter}, {@code :219-223}). */
    public static ColumnFilter greaterThan(IPEDMultiSource source, String field, String value)
            throws ParseException, QueryNodeException {
        return expression(source, field, greaterThanExpression(field, value));
    }

    /** The items without the field (legacy {@code addEmptyFilter}, {@code :87-96}; {@link #emptyExpression}). */
    public static ColumnFilter empty(IPEDMultiSource source, String field) throws ParseException, QueryNodeException {
        return expression(source, field, emptyExpression(field));
    }

    /** The items with the field (legacy {@code addNonEmptyFilter}, {@code :98-107}; {@link #nonEmptyExpression}). */
    public static ColumnFilter nonEmpty(IPEDMultiSource source, String field)
            throws ParseException, QueryNodeException {
        return expression(source, field, nonEmptyExpression(field));
    }

    /** The filter of {@code expression}, parsed by the {@code QueryBuilder} of the case of {@code source}. */
    static ColumnFilter expression(IPEDMultiSource source, String field, String expression)
            throws ParseException, QueryNodeException {
        return new ColumnFilter.Expression(field, expression, new QueryBuilder(source).getQuery(expression));
    }

    // the expressions of the legacy methods: the field and the value escaped, the value trimmed

    static String containsExpression(String field, String value) {
        return escape(field) + ":\"" + escape(value.trim()) + "\"";
    }

    static String notContainsExpression(String field, String value) {
        return "-" + containsExpression(field, value);
    }

    static String lessThanExpression(String field, String value) {
        return escape(field) + ":[* TO " + escape(value.trim()) + "]";
    }

    static String greaterThanExpression(String field, String value) {
        return escape(field) + ":[" + escape(value.trim()) + " TO *]";
    }

    /**
     * {@code -field:[* TO *]} for a number, {@code -field:?*} for a text.
     * The type is the one of the field. The legacy method reads the type of
     * the escaped name ({@code TableHeaderFilterManager.java:87-107}), so a
     * numeric field with a character the query escapes (the colon of most
     * extracted metadata, as {@code tiff:ImageWidth}) got the expression of a
     * text, which the parser of the numbers refuses: the legacy filter has no
     * query, and every listing fails until the filters are cleared
     * ({@code :177}; inventory divergence DV-80).
     */
    static String emptyExpression(String field) {
        return "-" + nonEmptyExpression(field);
    }

    /** {@code field:[* TO *]} for a number, {@code field:?*} for a text, as {@link #emptyExpression}. */
    static String nonEmptyExpression(String field) {
        return escape(field) + (IndexItem.isNumeric(field) ? ":[* TO *]" : ":?*");
    }

    private static String escape(String text) {
        return QueryBuilder.escape(text);
    }
}
