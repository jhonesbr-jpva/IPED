package iped.rcp.core.filters;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;

import iped.data.IItemId;
import iped.engine.task.index.IndexItem;
import iped.rcp.core.i18n.Messages;

/**
 * The list of the applied filters of the filters panel (task T235, inventory
 * FI-14), without toolkit: the legacy "Filters" panel lists every filterer
 * registered with its {@code FilterManager}, by its localized name, with the
 * filters each one applies as its children ({@code FiltersPanel.java:80-127},
 * {@code FiltersTreeModel.java:19-71},
 * {@code CheckBoxTreeCellRenderer.java:58-100}).
 *
 * <p>
 * The list has a {@link Filterer} for each legacy filterer the RCP has, in the
 * order the legacy registers them ({@link #LEGACY_IDS}: the combo filterer of
 * the {@code FilterManager} constructor, the time chart of the result set
 * viewers, then {@code App.java:840-854}), named by the key
 * {@code <legacy class>.filtererName} of the desktop catalog, read as the
 * legacy {@code IFilterer.getFilterName} reads it (without
 * {@code MessageFormat}): the slots of the {@link FilterStateService}, the
 * search of the search bar ({@link Kind#SEARCH}) and the timeline view of the
 * results table ({@link Kind#TIMELINE_VIEW}). The graph and its filter of
 * edges left the RCP (task T206). Two nodes the legacy list has not: the
 * combined tree of the panel ({@link Kind#COMBINED}), whose state the legacy
 * shows in a check box of its own above the tree ({@code FiltersPanel.java:
 * 215-234}), and a slot of a third party, after them (inventory divergence
 * DV-130).
 *
 * <p>
 * The filters of a filterer are those of its legacy {@code getDefinedFilters},
 * one by one, with the legacy texts where the RCP keeps what they show: the
 * categories of the query of the category filter (the normalized names, as
 * {@code CategoryTreeListener}), the query of the evidence tree filter (none
 * while it lists the evidences of the root, {@code TreeListener.hasFilters}),
 * each selected bookmark and the items without bookmarks
 * ({@code BookmarksTreeListener}), each column filter ({@code TableHeaderFilterManager}),
 * the fixed texts of the duplicates filter and of the timeline view, the query
 * of the search ({@code App.SearchFilterer}, none for the empty query,
 * {@code *} and {@code *:*}), the reference of a similarity search with its
 * thumbnail ({@code IMiniaturizable}), the item of the case it references
 * ({@code IItemRef}) and the threshold of the similar faces and documents
 * searches ({@code IQuantifiableFilter}); otherwise the filters the setter of
 * the slot gave ({@link FilterStateService#getDefinedFilters}).
 */
public final class AppliedFilters {

    /**
     * The slot of the filter of the time chart of the timeline view, which the
     * part of the chart sets ({@code TimelinePart.TIMELINE_FILTER_SLOT} of
     * {@code iped.rcp.specialized}, which this bundle cannot see).
     */
    public static final String TIME_CHART_SLOT = "iped.rcp.specialized.timeline";

    /** What a filterer of the list stands for. */
    public enum Kind {
        /** One or more slots of the {@link FilterStateService}. */
        SLOTS,
        /** The search of the search bar, the query of the listing (legacy {@code App.SearchFilterer}). */
        SEARCH,
        /** The timeline view of the results table (legacy {@code TimelineListener}). */
        TIMELINE_VIEW,
        /** The combined tree of the filters panel (legacy {@code CombinedFilterer}). */
        COMBINED
    }

    /**
     * A filterer of the list.
     *
     * @param id      the name of the legacy filterer class (with {@code $} for
     *                a nested class), or the key of a slot of a third party
     * @param name    the name the list shows
     * @param kind    what it stands for
     * @param slots   the slots it takes out ({@link Kind#SLOTS})
     * @param filters the filters it applies, one by one; empty when it applies
     *                none the list shows
     */
    public record Filterer(String id, String name, Kind kind, List<String> slots, List<Filter> filters) {

        public Filterer {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            slots = List.copyOf(slots);
            filters = List.copyOf(filters);
        }

        /**
         * Whether it has filters to show: the legacy {@code hasFilters}, which
         * shows the check box, on the alert color, and the filters as children.
         */
        public boolean hasFilters() {
            return !filters.isEmpty();
        }
    }

    /**
     * A filter of a filterer, a legacy {@code IFilter} of its
     * {@code getDefinedFilters}.
     *
     * @param slot      the slot of the filter, or {@code null} for the search,
     *                  the timeline view and the combined tree
     * @param label     the text of the filter
     * @param reference the reference of a similar images or faces search,
     *                  whose thumbnail the list shows (legacy
     *                  {@code IMiniaturizable}), or {@code null}
     * @param item      the item of the case the filter references (legacy
     *                  {@code IItemRef} with an id), or {@code null}
     * @param threshold the threshold of the filter, 0 to 100 (legacy
     *                  {@code IQuantifiableFilter}), or {@code null}
     */
    public record Filter(String slot, String label, SimilarityReference reference, IItemId item, Integer threshold) {

        public Filter {
            Objects.requireNonNull(label, "label");
        }

        /** A filter that is only its text. */
        static Filter text(String slot, String label) {
            return new Filter(slot, label, null, null, null);
        }
    }

    /** A legacy filterer: its class, what it stands for and its slots. */
    private record Legacy(String id, Kind kind, List<String> slots) {
    }

    /**
     * The legacy filterers the RCP has, in the order the legacy registers them
     * (the {@code FilterManager} constructor registers the combo filterer, the
     * result set viewers the time chart, {@code App.createAllDockables}, and
     * then {@code App.java:840-854}), then the combined tree of the panel.
     */
    private static final List<Legacy> LEGACY = List.of(
            new Legacy("iped.app.ui.ComboFilterer", Kind.SLOTS,
                    List.of(FilterStateService.SAVED_FILTER, FilterStateService.COMBO)),
            new Legacy("iped.app.timelinegraph.IpedChartsPanel", Kind.SLOTS, List.of(TIME_CHART_SLOT)),
            new Legacy("iped.app.ui.App$SearchFilterer", Kind.SEARCH, List.of()),
            new Legacy("iped.app.ui.CategoryTreeListener", Kind.SLOTS, List.of(FilterStateService.CATEGORIES)),
            new Legacy("iped.app.ui.ai.AIFiltersTreeListener", Kind.SLOTS, List.of(FilterStateService.AI_FILTERS)),
            new Legacy("iped.app.ui.TreeListener", Kind.SLOTS, List.of(FilterStateService.EVIDENCE_TREE)),
            new Legacy("iped.app.ui.App$SimilarImagesQueryFilterer", Kind.SLOTS,
                    List.of(FilterStateService.SIMILAR_IMAGES)),
            new Legacy("iped.app.ui.App$SimilarDocumentFilterer", Kind.SLOTS,
                    List.of(FilterStateService.SIMILAR_DOCUMENT)),
            new Legacy("iped.app.ui.TableHeaderFilterManager", Kind.SLOTS, List.of(FilterStateService.COLUMNS)),
            new Legacy("iped.app.ui.BookmarksTreeListener", Kind.SLOTS, List.of(FilterStateService.BOOKMARKS)),
            new Legacy("iped.app.ui.App$DuplicatesFilterer", Kind.SLOTS, List.of(FilterStateService.DUPLICATES)),
            new Legacy("iped.app.ui.App$SimilarFacesSearchFilterer", Kind.SLOTS,
                    List.of(FilterStateService.SIMILAR_FACES)),
            new Legacy("iped.app.ui.TimelineListener", Kind.TIMELINE_VIEW, List.of()),
            new Legacy("iped.app.ui.MetadataPanel", Kind.SLOTS, List.of(FilterStateService.METADATA)),
            new Legacy("iped.app.ui.filterdecisiontree.CombinedFilterer", Kind.COMBINED, List.of()));

    /** The ids of the legacy filterers of the list, in its order. */
    public static final List<String> LEGACY_IDS = LEGACY.stream().map(Legacy::id).toList();

    /** The query of the evidence tree filter while it lists the evidences of the root. */
    private static final Query ROOT_ITEMS = new TermQuery(new Term(IndexItem.ISROOT, "true")); //$NON-NLS-1$

    private AppliedFilters() {
    }

    /**
     * The list of the applied filters of the moment.
     *
     * @param state        the filters
     * @param query        the query of the listing (the search of the search
     *                     bar), or {@code null} without a listing
     * @param timelineView whether the timeline view of the results table is
     *                     on
     */
    public static List<Filterer> of(FilterStateService state, String query, boolean timelineView) {
        List<Filterer> list = new ArrayList<>();
        Set<String> known = new HashSet<>();
        for (Legacy legacy : LEGACY) {
            known.addAll(legacy.slots());
            list.add(new Filterer(legacy.id(), name(legacy.id()), legacy.kind(), legacy.slots(),
                    filtersOf(state, legacy, query, timelineView)));
        }
        // the slots of a third party, after the legacy filterers
        for (String slot : state.getActiveFilters().keySet()) {
            if (!known.contains(slot) && !FilterStateService.COMBINED.equals(slot)) {
                list.add(new Filterer(slot, slot, Kind.SLOTS, List.of(slot), slotFilters(state, slot)));
            }
        }
        return list;
    }

    /**
     * The name of the legacy filterer {@code id}: the key
     * {@code <class>.filtererName} of the desktop catalog, the nested classes
     * with a dot, read without {@code MessageFormat}, as the legacy
     * {@code IFilterer.getFilterName} reads it.
     */
    public static String name(String id) {
        return Messages.getString(id.replace('$', '.') + ".filtererName"); //$NON-NLS-1$
    }

    /**
     * Takes the filters of {@code filterer} out of {@code state}, as the
     * legacy {@code clearFilter} of a filterer: its slots, or the combined
     * tree, which the panel keeps to apply again (the legacy check box of the
     * combined filter turns it off and keeps the tree). The search of the bar
     * and the timeline view are not in {@code state}: their owners take them
     * out. The caller lists the results again.
     *
     * @return whether a filter was taken out of {@code state}
     */
    public static boolean clear(Filterer filterer, FilterStateService state) {
        switch (filterer.kind()) {
            case SLOTS:
                boolean cleared = false;
                for (String slot : filterer.slots()) {
                    if (state.getActiveFilters().containsKey(slot)) {
                        state.clear(slot);
                        cleared = true;
                    }
                }
                return cleared;
            case COMBINED:
                if (state.getCombinedTree() == null) {
                    return false;
                }
                state.setCombinedTree(null);
                return true;
            default:
                return false;
        }
    }

    private static List<Filter> filtersOf(FilterStateService state, Legacy legacy, String query,
            boolean timelineView) {
        switch (legacy.kind()) {
            case SEARCH:
                return searchFilters(query);
            case TIMELINE_VIEW:
                // the legacy TimelineListener.getFilter
                return timelineView ? List.of(Filter.text(null, Messages.getString("FilterValue.TimelineView")))
                        : List.of();
            case COMBINED:
                FilterTreeNode tree = state.getCombinedTree();
                return tree == null ? List.of() : List.of(Filter.text(null, describe(tree)));
            default:
                List<Filter> filters = new ArrayList<>();
                for (String slot : legacy.slots()) {
                    filters.addAll(slotFilters(state, slot));
                }
                return filters;
        }
    }

    /**
     * The filter of the search of the bar: the query of the listing, unless
     * it is empty, {@code *} or {@code *:*} ({@code App.SearchFilterer.hasFilters},
     * {@code App.java:2075-2088}).
     */
    private static List<Filter> searchFilters(String query) {
        if (query == null || query.isBlank() || "*".equals(query) || "*:*".equals(query)) { //$NON-NLS-1$ //$NON-NLS-2$
            return List.of();
        }
        return List.of(Filter.text(null, query));
    }

    /** The filters of {@code slot}, one by one. */
    private static List<Filter> slotFilters(FilterStateService state, String slot) {
        if (!state.getActiveFilters().containsKey(slot)) {
            return List.of();
        }
        switch (slot) {
            case FilterStateService.CATEGORIES:
                return categoryFilters(state);
            case FilterStateService.EVIDENCE_TREE:
                return evidenceFilters(state);
            case FilterStateService.BOOKMARKS:
                return bookmarkFilters(state);
            case FilterStateService.COLUMNS:
                return columnFilters(state);
            case FilterStateService.DUPLICATES:
                // the legacy App.DuplicateFilter.toString
                return List.of(Filter.text(slot, Messages.getString("FilterValue.Duplicates"))); //$NON-NLS-1$
            case FilterStateService.SIMILAR_IMAGES:
            case FilterStateService.SIMILAR_FACES:
                return similarityFilters(state, slot);
            default:
                return definedFilters(state, slot);
        }
    }

    /** The filters the setter of {@code slot} gave, or its label. */
    private static List<Filter> definedFilters(FilterStateService state, String slot) {
        List<Filter> filters = new ArrayList<>();
        for (DefinedFilter defined : state.getDefinedFilters(slot)) {
            filters.add(new Filter(slot, defined.label(), null, defined.reference(), defined.threshold()));
        }
        return filters;
    }

    /**
     * One filter for each category of the query of the category filter, with
     * the normalized name of the category the query searches, as the legacy
     * {@code CategoryTreeListener.getDefinedFilters} shows it
     * ({@code CategoryTreeListener.java:114-142}).
     */
    private static List<Filter> categoryFilters(FilterStateService state) {
        List<String> categories = termsOf(state.getQueryFilter(FilterStateService.CATEGORIES), IndexItem.CATEGORY);
        if (categories == null) {
            return definedFilters(state, FilterStateService.CATEGORIES);
        }
        return categories.stream().map(name -> Filter.text(FilterStateService.CATEGORIES, name)).toList();
    }

    /**
     * The texts of the term queries on {@code field} of {@code query}, a term
     * query or a disjunction of them; {@code null} for a query of another
     * shape.
     */
    private static List<String> termsOf(Query query, String field) {
        if (query instanceof TermQuery term && field.equals(term.getTerm().field())) {
            return List.of(term.getTerm().text());
        }
        if (!(query instanceof BooleanQuery bool) || bool.clauses().isEmpty()) {
            return null;
        }
        List<String> terms = new ArrayList<>();
        for (BooleanClause clause : bool.clauses()) {
            if (clause.getOccur() != BooleanClause.Occur.SHOULD || !(clause.getQuery() instanceof TermQuery term)
                    || !field.equals(term.getTerm().field())) {
                return null;
            }
            terms.add(term.getTerm().text());
        }
        return terms;
    }

    /**
     * The filter of the evidence tree: its query, as the legacy
     * {@code TreeListener.getDefinedFilters} shows it ({@code QueryFilter.toString});
     * none while the tree lists the evidences of the root, which the legacy
     * applies without filters to show ({@code TreeListener.hasFilters},
     * {@code TreeListener.java:252-255}).
     */
    private static List<Filter> evidenceFilters(FilterStateService state) {
        Query query = state.getQueryFilter(FilterStateService.EVIDENCE_TREE);
        if (query == null) {
            return definedFilters(state, FilterStateService.EVIDENCE_TREE);
        }
        if (ROOT_ITEMS.equals(query)) {
            return List.of();
        }
        return List.of(Filter.text(FilterStateService.EVIDENCE_TREE, query.toString()));
    }

    /**
     * One filter for each selected bookmark, {@code [name]}, then one for the
     * items without bookmarks, as the legacy
     * {@code BookmarksTreeListener.getDefinedFilters} shows them
     * ({@code BookMarkFilter.toString} of one bookmark and
     * {@code NoBookMarkFilter.toString}, {@code BookmarksTreeListener.java:
     * 160-174,224-226,254-256}).
     */
    private static List<Filter> bookmarkFilters(FilterStateService state) {
        if (!(state.getResultSetFilter(FilterStateService.BOOKMARKS) instanceof BookmarkFilters.Selection selection)) {
            return definedFilters(state, FilterStateService.BOOKMARKS);
        }
        List<Filter> filters = new ArrayList<>();
        for (String name : selection.names()) {
            filters.add(Filter.text(FilterStateService.BOOKMARKS, "[" + name + "]")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        if (selection.includesNoBookmarks()) {
            // the legacy BookmarksTreeModel.NO_BOOKMARKS_NAME, formatted as the legacy formats it
            filters.add(Filter.text(FilterStateService.BOOKMARKS,
                    Messages.getString("BookmarksTreeModel.NoBookmarks", new Object[0]))); //$NON-NLS-1$
        }
        return filters;
    }

    /**
     * One filter for each column filter of the results table, with its text,
     * as the legacy {@code TableHeaderFilterManager.getDefinedFilters} lists
     * them ({@link ColumnFilter#label}).
     */
    private static List<Filter> columnFilters(FilterStateService state) {
        if (!(state.getResultSetFilter(FilterStateService.COLUMNS) instanceof ColumnFilters columns)) {
            return definedFilters(state, FilterStateService.COLUMNS);
        }
        return columns.filters().stream().map(filter -> Filter.text(FilterStateService.COLUMNS, filter.label()))
                .toList();
    }

    /**
     * The filter of a similar images or faces search: its label, the legacy
     * {@code toString} ({@code App.java:1814-1816,1975-1977}), the reference,
     * whose thumbnail the list shows, the item of the case it references, and
     * for the faces the minimum score of the searches, the legacy threshold.
     */
    private static List<Filter> similarityFilters(FilterStateService state, String slot) {
        List<DefinedFilter> defined = state.getDefinedFilters(slot);
        String label = defined.isEmpty() ? "" : defined.get(0).label();
        SimilarityReference reference = SimilarityFilters.similarityReference(state, slot);
        Integer threshold = FilterStateService.SIMILAR_FACES.equals(slot) ? SimilarityFilters.facesMinScore() : null;
        return List.of(new Filter(slot, label, reference, reference == null ? null : reference.id(), threshold));
    }

    /**
     * The text of the combined tree: each group with its operand between its
     * children, in parentheses below the root, and NOT before a negated node.
     */
    private static String describe(FilterTreeNode node) {
        if (!node.isGroup()) {
            // the label, after NOT when negated
            return node.toString();
        }
        StringJoiner children = new StringJoiner(" " + node.getOperand().name() + " "); //$NON-NLS-1$ //$NON-NLS-2$
        for (FilterTreeNode child : node.getChildren()) {
            String described = describe(child);
            boolean nested = child.isGroup() && !child.isNegated() && child.getChildren().size() > 1;
            children.add(nested ? "(" + described + ")" : described); //$NON-NLS-1$ //$NON-NLS-2$
        }
        String text = children.length() == 0 ? node.getOperand().name() : children.toString();
        return node.isNegated() ? "NOT (" + text + ")" : text; //$NON-NLS-1$ //$NON-NLS-2$
    }
}
