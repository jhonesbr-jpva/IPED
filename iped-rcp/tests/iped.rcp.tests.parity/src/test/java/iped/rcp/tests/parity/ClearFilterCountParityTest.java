package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.GraphicsEnvironment;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import bibliothek.gui.dock.common.CControl;
import bibliothek.gui.dock.common.action.CCheckBox;
import iped.app.ui.App;
import iped.app.ui.AppListener;
import iped.app.ui.CaseSearcherFilter;
import iped.app.ui.FilterManager;
import iped.app.ui.TableHeaderFilterManager;
import iped.app.ui.TimelineListener;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.core.filters.BookmarkFilters;
import iped.rcp.core.filters.ColumnFilters;
import iped.rcp.core.filters.ComboFilters;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.filters.FilterTreeNode;
import iped.rcp.core.filters.SimilarityFilters;
import iped.viewers.api.IFilter;
import iped.viewers.api.IQueryFilter;
import iped.viewers.api.IQueryFilterer;
import iped.viewers.api.IResultSetFilter;
import iped.viewers.api.IResultSetFilterer;

/**
 * T227 (inventory FI-12): the number of filters by which "Clear" of the
 * filters panel says "Clear Filter" or "Clear Filters" and goes without a
 * filter ({@link FilterStateService#getNumFilters}) against the legacy
 * {@code CaseSearcherFilter.getNumFilters}, the oracle
 * ({@code CaseSearcherFilter.java:101-133,186-293}; the legacy button takes
 * it at the end of each listing, {@code UICaseSearchFilterListener.java:44}),
 * over the case copy. The legacy listing runs with a {@code FilterManager}
 * whose filterers are registered in the order {@code App} registers them
 * ({@code App.java:840-854}; the combined filterer last, as
 * {@code FiltersPanel.install} adds it, {@code FiltersPanel.java:131}): the
 * filterer of the combo of the filter manager itself, the legacy header
 * filterer ({@code TableHeaderFilterManager}, a query and a result-set
 * filterer) and the legacy timeline view ({@code TimelineListener}) as they
 * are, the duplicates with the legacy duplicates filter of {@code App}, and
 * the other filterers as switchable stand-ins (the category, evidence and AI
 * trees, the similar images, of both kinds, the similar document and faces,
 * the bookmarks, with the bookmark filter of the RCP, the facet panel and the
 * combined tree), whose count is the one of a filterer with a query or a
 * filter. The legacy {@code SearchFilterer}, whose query is always
 * {@code null}, counts nothing and is left out. For each set of filters the
 * same filters are put in the slots of a {@link FilterStateService}:
 * <ol>
 * <li>none; a category; the bookmark filter with it; the duplicates too;</li>
 * <li>the evidence tree, the AI filters and the similar document, query
 * filters; the similar images, which count a query and a result-set leg, as
 * the legacy filterer of both kinds; the similar faces, the facet filter and
 * the combined tree, result-set filters; the {@code [Checked]} entry of the
 * combo;</li>
 * <li>a column filter of an expression of the menu of a cell (the query leg
 * alone: the legacy header gives back the result it gets), the "Equals" of a
 * cell (the result-set leg alone) and both;</li>
 * <li>a category with the timeline view of the table on.</li>
 * </ol>
 * The counts are equal. Two sets show the differences of the inventory
 * divergence DV-129, which the test checks as they are: a search of the bar,
 * which the legacy counts as a filter and the RCP does not; and a listing
 * that a query filter emptied, after which the legacy counts no result-set
 * filter (its loop stops at an empty result) and the RCP counts the
 * duplicates filter all the same.
 *
 * <p>
 * The legacy filter manager and header read the case through the {@code App}
 * singleton, a {@code JFrame} created here and never shown, so the comparison
 * needs a display (skipped without one) and runs in a child JVM whose only
 * case is the copy, opened on the plain engine ({@link PlainEngineCase}, task
 * T201). Test code is outside FR-031 (research R17). Needs {@code -Dcase.dir}
 * (a disposable copy of the reference case); skipped without it.
 */
class ClearFilterCountParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClearFilterCountParityTest.class);

    static final String RESULT_LINE = "T227-CLEAR-COUNT ";
    static final String SKIP_LINE = "T227-CLEAR-SKIP ";
    static final String FAILED_LINE = "T227-CLEAR-FAILED ";

    private static final long CHILD_TIMEOUT_MINUTES = 15;

    @Test
    void theCountOfClearIsTheCountOfTheLegacyListing() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the count of 'Clear'");
        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir);
        Optional<String> skip = lineStartingWith(lines, SKIP_LINE);
        assumeTrue(skip.isEmpty(), () -> skip.orElseThrow().substring(SKIP_LINE.length()));
        String result = lineStartingWith(lines, RESULT_LINE).map(line -> line.substring(RESULT_LINE.length()))
                .orElseThrow(() -> new AssertionError("the child JVM printed no result:\n" + String.join("\n", lines)));
        // evidence in the surefire report (the test output is kept there)
        System.out.println("T227 count of 'Clear': " + result);
    }

    private static Optional<String> lineStartingWith(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix)).findFirst();
    }

    /**
     * Entry point of the child JVM: {@code <case>}. Prints the result line of
     * the comparison, or the reason to skip; on a failure it prints the
     * failure and exits with status 1.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            if (GraphicsEnvironment.isHeadless()) {
                out.println(SKIP_LINE + "no display: the legacy filter manager reads the case through the App frame");
                System.exit(0);
            }
            int status = 0;
            IPEDMultiSource source = null;
            try {
                // the engine temporary folder of this JVM is deleted once it ended (task T201)
                source = PlainEngineCase.open(List.of(args[0]));
                out.println(RESULT_LINE + new Comparison(source).run());
            } catch (Throwable e) {
                LOGGER.error("Count comparison of 'Clear' failed", e);
                out.println(FAILED_LINE + e);
                status = 1;
            } finally {
                if (source != null) {
                    source.close();
                }
            }
            // the legacy App created the AWT toolkit
            System.exit(status);
        }
    }

    /** What the RCP count must be against the legacy one. */
    private enum Expected {
        /** The same count. */
        EQUAL,
        /** The legacy counts the search of the bar, the RCP does not (DV-129). */
        LEGACY_COUNTS_THE_SEARCH,
        /** The legacy stops counting at an empty listing, the RCP does not (DV-129). */
        LEGACY_STOPS_AT_AN_EMPTY_LISTING
    }

    /** The legacy filter manager and the RCP filters over the same case. */
    private static final class Comparison {

        private final IPEDMultiSource source;

        private App app;
        private JComboBox<String> combo;
        private TimelineListener timeline;

        // the stand-ins of the legacy filterers, registered in the order of App
        private final Switchable categories = new Switchable("categories");
        private final Switchable aiFilters = new Switchable("AI filters");
        private final Switchable evidenceTree = new Switchable("evidence tree");
        private final Switchable similarImages = new Switchable("similar images");
        private final Switchable similarDocument = new Switchable("similar document");
        private final Switchable bookmarks = new Switchable("bookmarks");
        private final Switchable duplicates = new Switchable("duplicates");
        private final Switchable similarFaces = new Switchable("similar faces");
        private final Switchable metadata = new Switchable("metadata");
        private final Switchable combined = new Switchable("combined");

        private final FilterStateService state = new FilterStateService();
        private boolean timelineView;

        private final List<String> mismatches = new ArrayList<>();
        private final List<String> counts = new ArrayList<>();

        Comparison(IPEDMultiSource source) {
            this.source = source;
        }

        String run() throws Exception {
            openLegacy();
            String category = aCategory();
            Query categoryQuery = categoryQuery(category);
            Query noCategory = categoryQuery("t227 no such category");
            String[] typed = aTypedItem();
            String name = typed[0];
            String type = typed[1];
            IResultSetFilter noBookmarks = BookmarkFilters.selection(Set.of(), true);
            IResultSetFilter rcpDuplicates = SimilarityFilters.duplicates(source);
            IResultSetFilter legacyDuplicates = legacyDuplicates();

            compare("no filter", "", Expected.EQUAL, () -> {
            });
            compare("a category", "", Expected.EQUAL, () -> {
                categories.query = categoryQuery;
                state.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery, category);
            });
            compare("a category and the bookmark filter [No Bookmarks]", "", Expected.EQUAL, () -> {
                categories.query = categoryQuery;
                bookmarks.filter = noBookmarks;
                state.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery, category);
                state.setResultSetFilter(FilterStateService.BOOKMARKS, noBookmarks, "[No Bookmarks]");
            });
            compare("a category, the bookmark filter and the duplicates", "", Expected.EQUAL, () -> {
                categories.query = categoryQuery;
                bookmarks.filter = noBookmarks;
                duplicates.filter = legacyDuplicates;
                state.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery, category);
                state.setResultSetFilter(FilterStateService.BOOKMARKS, noBookmarks, "[No Bookmarks]");
                state.setResultSetFilter(FilterStateService.DUPLICATES, rcpDuplicates, "duplicates");
            });
            compare("the evidence tree, the AI filters and the similar document", "", Expected.EQUAL, () -> {
                Query all = new MatchAllDocsQuery();
                evidenceTree.query = all;
                aiFilters.query = all;
                similarDocument.query = all;
                state.setQueryFilter(FilterStateService.EVIDENCE_TREE, all, "evidence");
                state.setQueryFilter(FilterStateService.AI_FILTERS, all, "AI");
                state.setQueryFilter(FilterStateService.SIMILAR_DOCUMENT, all, "similar document");
            });
            compare("the similar images, a query and a result-set filter", "", Expected.EQUAL, () -> {
                Query all = new MatchAllDocsQuery();
                similarImages.query = all;
                similarImages.filter = Switchable.COPY;
                state.setQueryFilter(FilterStateService.SIMILAR_IMAGES, all, "similar images");
                state.setResultSetFilter(FilterStateService.SIMILAR_IMAGES, Switchable.COPY, "similar images");
            });
            compare("the similar faces, the facet filter and the combined tree", "", Expected.EQUAL, () -> {
                similarFaces.filter = Switchable.COPY;
                metadata.filter = Switchable.COPY;
                combined.filter = Switchable.COPY;
                state.setResultSetFilter(FilterStateService.SIMILAR_FACES, Switchable.COPY, "similar faces");
                state.setResultSetFilter(FilterStateService.METADATA, Switchable.COPY, "facet");
                FilterTreeNode tree = FilterTreeNode.group(FilterTreeNode.Operand.OR);
                tree.add(FilterTreeNode.leaf(queryFilter(categoryQuery, category), category));
                state.setCombinedTree(tree);
            });
            compare("the [Checked] entry of the combo", "", Expected.EQUAL, () -> {
                selectCombo(legacyChecked());
                ComboFilters.apply(state, ComboFilters.Entry.CHECKED);
            });
            compare("a column filter of an expression of the menu of a cell", "", Expected.EQUAL, () -> {
                onEdt(() -> TableHeaderFilterManager.get().addFilter(BasicProps.TYPE, type));
                ColumnFilters.set(state, ColumnFilters.contains(source, BasicProps.TYPE, type));
            });
            compare("the Equals of a cell", "", Expected.EQUAL, () -> {
                onEdt(() -> TableHeaderFilterManager.get().addEqualsFilter(BasicProps.TYPE, type));
                ColumnFilters.set(state, ColumnFilters.equalTo(BasicProps.TYPE, type));
            });
            // the name and the type of one item: the listing keeps it, so the legacy applies the Equals
            compare("an expression and the Equals of two columns", "", Expected.EQUAL, () -> {
                onEdt(() -> {
                    TableHeaderFilterManager.get().addFilter(BasicProps.NAME, name);
                    TableHeaderFilterManager.get().addEqualsFilter(BasicProps.TYPE, type);
                });
                ColumnFilters.set(state, ColumnFilters.contains(source, BasicProps.NAME, name));
                ColumnFilters.set(state, ColumnFilters.equalTo(BasicProps.TYPE, type));
            });
            compare("a category and the timeline view", "", Expected.EQUAL, () -> {
                categories.query = categoryQuery;
                setLegacyTimeline(true);
                state.setQueryFilter(FilterStateService.CATEGORIES, categoryQuery, category);
                timelineView = true;
            });
            // the differences of the inventory divergence DV-129
            compare("a search of the bar", BasicProps.ISDIR + ":true", Expected.LEGACY_COUNTS_THE_SEARCH, () -> {
            });
            compare("a category without items and the duplicates", "", Expected.LEGACY_STOPS_AT_AN_EMPTY_LISTING,
                    () -> {
                        categories.query = noCategory;
                        duplicates.filter = legacyDuplicates;
                        state.setQueryFilter(FilterStateService.CATEGORIES, noCategory, "none");
                        state.setResultSetFilter(FilterStateService.DUPLICATES, rcpDuplicates, "duplicates");
                    });

            if (!mismatches.isEmpty()) {
                throw new AssertionError("the count of 'Clear' differs from the legacy getNumFilters in "
                        + mismatches.size() + " sets of filters:\n" + String.join("\n", mismatches));
            }
            return counts.size() + " sets of filters (category '" + category + "', item '" + name + "' of type '"
                    + type + "'): " + String.join("; ", counts);
        }

        /**
         * The legacy {@code App}, never shown, with the case and a filter
         * manager whose filterers are registered in the order {@code App}
         * registers them, a docking control without dockables (the colors of
         * the tabs) and a listener whose listing does nothing.
         */
        private void openLegacy() throws Exception {
            app = App.get();
            app.appCase = source;
            app.setQuery(new MatchAllDocsQuery());
            SwingUtilities.invokeAndWait(() -> {
                app.dockingControl = new CControl();
                app.appletListener = new AppListener() {
                    @Override
                    public void updateFileListing() {
                        // the harness lists the case itself
                    }
                };
            });
            combo = new JComboBox<>();
            FilterManager filterManager = new FilterManager(combo);
            Field managerField = App.class.getDeclaredField("filterManager");
            managerField.setAccessible(true);
            managerField.set(app, filterManager);
            AtomicReference<TimelineListener> view = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> view.set(new TimelineListener(new CCheckBox("timeline", null) {
                @Override
                protected void changed() {
                    // the harness switches the view itself (setLegacyTimeline)
                }
            }, null)));
            timeline = view.get();

            // App.java:840-854 (the search filterer, whose query is always null, left out), then the combined
            // filterer of the filters panel (FiltersPanel.java:131)
            filterManager.addQueryFilterer(categories);
            filterManager.addQueryFilterer(aiFilters);
            filterManager.addQueryFilterer(evidenceTree);
            filterManager.addQueryFilterer(similarImages);
            filterManager.addQueryFilterer(similarDocument);
            filterManager.addQueryFilterer(TableHeaderFilterManager.get());
            filterManager.addResultSetFilterer(bookmarks);
            filterManager.addResultSetFilterer(duplicates);
            filterManager.addResultSetFilterer(similarImages);
            filterManager.addResultSetFilterer(similarFaces);
            filterManager.addResultSetFilterer(timeline);
            filterManager.addResultSetFilterer(TableHeaderFilterManager.get());
            filterManager.addResultSetFilterer(metadata);
            filterManager.addResultSetFilterer(combined);
        }

        /**
         * Sets the filters of {@code what} in both, after clearing them, then
         * compares the count of the legacy listing of {@code queryText} with
         * the count of the RCP.
         */
        private void compare(String what, String queryText, Expected expected, Setup setup) throws Exception {
            clearBoth();
            setup.apply();
            CaseSearcherFilter searcher = new CaseSearcherFilter(queryText);
            searcher.applyUIQueryFilters();
            MultiSearchResult listed = searcher.doInBackground();
            int legacy = searcher.getNumFilters();
            int rcp = state.getNumFilters(timelineView);
            boolean ok = switch (expected) {
                case EQUAL -> legacy == rcp;
                case LEGACY_COUNTS_THE_SEARCH -> legacy == rcp + 1;
                case LEGACY_STOPS_AT_AN_EMPTY_LISTING -> listed.getLength() == 0 && legacy < rcp;
            };
            String line = what + ": legacy " + legacy + ", RCP " + rcp + " (" + listed.getLength() + " items listed)";
            counts.add(line);
            LOGGER.info("T227 {}", line);
            if (!ok) {
                mismatches.add(line + ", expected " + expected);
            }
        }

        /** No filter in either; the legacy timeline view off and the combo on its first entry. */
        private void clearBoth() throws Exception {
            for (Switchable filterer : List.of(categories, aiFilters, evidenceTree, similarImages, similarDocument,
                    bookmarks, duplicates, similarFaces, metadata, combined)) {
                filterer.clearFilter();
            }
            onEdt(() -> TableHeaderFilterManager.get().clearFilter());
            setLegacyTimeline(false);
            selectCombo(null);
            state.clearAll();
            timelineView = false;
        }

        // --------------------------------------------------------------
        // the case

        /** A category of the case with items and fewer than the case, by its indexed term. */
        private String aCategory() throws Exception {
            int total = source.getTotalItems();
            TermsEnum terms = source.getLeafReader().terms(IndexItem.CATEGORY).iterator();
            BytesRef term;
            while ((term = terms.next()) != null) {
                int count = terms.docFreq();
                if (count > 0 && count < total) {
                    return term.utf8ToString();
                }
            }
            throw new IllegalStateException("the case has no category with items and fewer than the case");
        }

        /** The query of the category tree for {@code name} ({@code CategoryTreePart}, the legacy listener). */
        private static Query categoryQuery(String name) {
            BooleanQuery.Builder builder = new BooleanQuery.Builder();
            builder.add(new TermQuery(new Term(IndexItem.CATEGORY, IndexItem.normalize(name, true))), Occur.SHOULD);
            return builder.build();
        }

        /** The name and the type of the first item of the case that has both. */
        private String[] aTypedItem() throws Exception {
            MultiSearchResult all = new IPEDSearcher(source, "").multiSearch();
            for (int row = 0; row < Math.min(all.getLength(), 10_000); row++) {
                IItemId item = all.getItem(row);
                Document doc = source.getReader().document(source.getLuceneId(item),
                        Set.of(BasicProps.NAME, BasicProps.TYPE));
                String name = doc.get(BasicProps.NAME);
                String type = doc.get(BasicProps.TYPE);
                if (name != null && !name.isBlank() && type != null && !type.isBlank()) {
                    return new String[] { name, type };
                }
            }
            throw new IllegalStateException("no item of the case has a name and a type among the first 10,000");
        }

        // --------------------------------------------------------------
        // the legacy filterers

        /** The duplicates filter of {@code App}, which its {@code DuplicatesFilterer} applies. */
        private IResultSetFilter legacyDuplicates() throws ReflectiveOperationException {
            Field field = App.class.getDeclaredField("duplicateFilter");
            field.setAccessible(true);
            return (IResultSetFilter) field.get(app);
        }

        /** The {@code [Checked]} entry of the legacy combo. */
        private static String legacyChecked() throws ReflectiveOperationException {
            Field field = App.class.getDeclaredField("FILTER_CHECKED");
            field.setAccessible(true);
            return (String) field.get(null);
        }

        /** Chooses {@code entry} in the legacy combo of filters, or no entry for {@code null}. */
        private void selectCombo(String entry) throws Exception {
            onEdt(() -> {
                combo.removeAllItems();
                if (entry != null) {
                    combo.addItem(entry);
                    combo.setSelectedItem(entry);
                }
            });
        }

        private void setLegacyTimeline(boolean on) throws ReflectiveOperationException {
            Field enabled = TimelineListener.class.getDeclaredField("timelineViewEnabled");
            enabled.setAccessible(true);
            enabled.setBoolean(timeline, on);
        }

        private static IQueryFilter queryFilter(Query query, String label) {
            return new IQueryFilter() {
                @Override
                public Query getQuery() {
                    return query;
                }

                @Override
                public String toString() {
                    return label;
                }
            };
        }

        private static void onEdt(Runnable action) throws Exception {
            AtomicReference<RuntimeException> failure = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                try {
                    action.run();
                } catch (RuntimeException e) {
                    failure.set(e);
                }
            });
            if (failure.get() != null) {
                throw failure.get();
            }
        }
    }

    /** The filters of a set, put in both. */
    @FunctionalInterface
    private interface Setup {
        void apply() throws Exception;
    }

    /**
     * A stand-in of a legacy filterer of either kind: a query filterer while
     * it has a query, a result-set filterer while it has a filter, as the
     * legacy filterers whose {@code getQuery} or {@code getFilter} is not
     * {@code null} when they filter (the similar images both).
     */
    private static final class Switchable implements IQueryFilterer, IResultSetFilterer {

        /** A result-set filter that keeps every item in a new result, as a legacy filter makes one. */
        static final IResultSetFilter COPY = result -> {
            MultiSearchResult source = (MultiSearchResult) result;
            List<IItemId> ids = new ArrayList<>(source.getLength());
            float[] scores = new float[source.getLength()];
            for (int i = 0; i < source.getLength(); i++) {
                ids.add(source.getItem(i));
                scores[i] = source.getScore(i);
            }
            return new MultiSearchResult(ids.toArray(new IItemId[0]), scores);
        };

        private final String name;
        volatile Query query;
        volatile IResultSetFilter filter;

        Switchable(String name) {
            this.name = name;
        }

        @Override
        public Query getQuery() {
            return query;
        }

        @Override
        public IFilter getFilter() {
            return filter;
        }

        @Override
        public List<IFilter> getDefinedFilters() {
            return List.of();
        }

        @Override
        public boolean hasFilters() {
            return query != null || filter != null;
        }

        @Override
        public boolean hasFiltersApplied() {
            return hasFilters();
        }

        @Override
        public void clearFilter() {
            query = null;
            filter = null;
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
