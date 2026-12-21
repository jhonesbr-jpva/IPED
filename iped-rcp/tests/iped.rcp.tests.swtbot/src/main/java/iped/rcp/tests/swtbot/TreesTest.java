package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.config.AIFiltersConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.SimpleFilterNode;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.SimpleNodeFilterSearch;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.core.trees.EvidenceTreeModel;
import iped.rcp.views.trees.AiFiltersTreePart;
import iped.rcp.views.trees.BookmarkTreePart;
import iped.rcp.views.trees.EvidenceTreePart;
import iped.utils.LocalizedFormat;

/**
 * The filter trees of the left side (task T151), each checked against the
 * listing the legacy tree listener makes for the same selection:
 * <ul>
 * <li>AR-01, the evidence tree ({@code TreeListener.valueChanged}): a folder
 * lists its whole subtree with "recursive listing" on and its children with
 * it off, two folders list the union, and the root lists the evidence roots
 * with it off and the whole case with it on;</li>
 * <li>AR-04, the AI filters tree ({@code AIFiltersLoader},
 * {@code AIFiltersTreeListener}): the case has no AI field, so a dynamic node
 * over the carvers of the case ({@code CarvedBy}) is added to the configured
 * tree for the test; it shows with the count of its items and one child per
 * value, most items first, and a node or several list the union of their
 * queries;</li>
 * <li>BM-04, the bookmark tree ({@code BookmarksTreeListener}): two bookmarks
 * list the union of their items, and a bookmark with "[No Bookmarks]" the
 * union of its items with the items without a bookmark (DV-05).</li>
 * </ul>
 * The workbench is shared by every UI test class: the trees are left with
 * their roots selected (no filter), the bookmarks the test created are deleted
 * and the bookmark files put back byte for byte ({@link CaseBookmarkFiles}),
 * the node added to the AI filters is taken out and the case opened again so
 * the tree shows the configured nodes, and the parts the stacks showed before
 * are shown again.
 */
public class TreesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TreesTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 180_000;
    private static final long WAIT_MS = 60_000;

    private static final String EVIDENCE_PART_ID = "iped.rcp.views.part.evidencetree";
    private static final String BOOKMARK_PART_ID = "iped.rcp.views.part.bookmarktree";
    private static final String AI_PART_ID = "iped.rcp.views.part.aifilters";
    /** The "recursive listing" toggle of the evidence tree ({@code EvidenceTreePart}). */
    private static final String RECURSIVE_ID = "iped.rcp.views.evidence.recursive";

    /**
     * The node the AI filters test adds: the carved items of the case, one
     * child per carver (the YARA fields of the case are one field per rule,
     * and its {@code yara:tag} has one value).
     */
    private static final String AI_NODE_NAME = "T151 carvers";
    private static final String AI_NODE_PREFIX = "T151";
    private static final String AI_NODE_PROPERTY = "CarvedBy";

    /** The bookmarks of the union test. */
    private static final String FIRST_BOOKMARK = "T151 union A";
    private static final String SECOND_BOOKMARK = "T151 union B";

    private final SWTBot bot = MainWindow.bot();

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private BookmarkService bookmarks;
    private FilterStateService filters;
    private CaseBookmarkFiles files;

    /** The parts the stacks of the three trees showed before the test. */
    private final List<MPart> shownBefore = new ArrayList<>();
    /** Trees whose selection the test changed (their part ids), to select their roots after it. */
    private final Set<String> treesTouched = new LinkedHashSet<>();
    private boolean recursiveBefore = true;
    private final List<String> createdBookmarks = new ArrayList<>();
    /** The node added to the configured AI filters, taken out after the test. */
    private SimpleFilterNode addedAiNode;

    @Before
    public void caseOpenWithoutASort() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the trees test", caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        bookmarks = service(BookmarkService.class);
        filters = service(FilterStateService.class);
        ResultSet current = searchService.getCurrent();
        if (current != null && current.sortField() != null) {
            SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS);
        }
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        UIThreadRunnable.syncExec((VoidResult) () -> {
            for (String partId : List.of(EVIDENCE_PART_ID, BOOKMARK_PART_ID, AI_PART_ID)) {
                MPart part = partService().findPart(partId);
                if (part != null && part.getParent() != null
                        && part.getParent().getSelectedElement() instanceof MPart shown
                        && !shownBefore.contains(shown)) {
                    shownBefore.add(shown);
                }
            }
        });
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        if (treesTouched.contains(EVIDENCE_PART_ID)) {
            attempt(failures, () -> {
                setRecursive(recursiveBefore);
                selectRoot(tree(EVIDENCE_PART_ID, EvidenceTreePart.TREE_WIDGET_ID));
            });
        }
        if (treesTouched.contains(BOOKMARK_PART_ID)) {
            attempt(failures, () -> selectRoot(tree(BOOKMARK_PART_ID, BookmarkTreePart.TREE_WIDGET_ID)));
        }
        if (treesTouched.contains(AI_PART_ID) && addedAiNode == null) {
            attempt(failures, () -> selectRoot(tree(AI_PART_ID, AiFiltersTreePart.TREE_WIDGET_ID)));
        }
        attempt(failures, () -> waitUntil("the listings of the test must end", () -> !searchJobRunning(),
                SEARCH_TIMEOUT_MS));
        attempt(failures, () -> {
            for (String name : createdBookmarks) {
                if (bookmarks.getBookmarkNames().contains(name)) {
                    bookmarks.deleteBookmark(name);
                }
            }
        });
        attempt(failures, () -> {
            if (files != null) {
                files.restore();
            }
        });
        if (addedAiNode != null) {
            attempt(failures, () -> {
                SimpleFilterNode root = aiFiltersConfig().getRootAIFilter();
                root.getChildren().remove(addedAiNode);
                addedAiNode = null;
                // the tree loads the configured nodes when the case opens
                SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS);
            });
        }
        attempt(failures, () -> UIThreadRunnable.syncExec((VoidResult) () -> {
            for (MPart part : shownBefore) {
                partService().showPart(part, PartState.VISIBLE);
            }
        }));
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the test could not put the workbench back");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    // ------------------------------------------------------------------
    // AR-01

    /**
     * AR-01: two folders of the evidence tree, one and then both, with
     * "recursive listing" on and off, and the root with it off and on: each
     * time the results list the items of the query of the legacy tree
     * listener.
     */
    @Test
    public void theEvidenceTreeListsTheSubtreeOrTheChildrenOfTheSelectedFolders() throws Exception {
        SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        IPEDMultiSource source = sessions.getSession().getSource();
        int total = searchService.getCurrent().size();
        SWTBotTree tree = tree(EVIDENCE_PART_ID, EvidenceTreePart.TREE_WIDGET_ID);
        recursiveBefore = recursive();
        treesTouched.add(EVIDENCE_PART_ID);
        List<TreeItem> folders = twoSiblingFolders(tree);
        assumeTrue("the evidence tree needs two folders side by side", folders != null);
        List<Document> first = docsOf(folders.subList(0, 1));
        List<Document> both = docsOf(folders);

        setRecursive(true);
        assertTheListingAfter("the subtree of a folder", () -> select(tree, folders.subList(0, 1)),
                legacyListing(source, legacyRecursiveQuery(first)));
        assertTheListingAfter("the subtrees of two folders", () -> select(tree, folders),
                legacyListing(source, legacyRecursiveQuery(both)));
        assertTheListingAfter("the children of two folders", () -> setRecursive(false),
                legacyListing(source, legacyTreeQuery(source, both)));
        assertTheListingAfter("the children of a folder", () -> select(tree, folders.subList(0, 1)),
                legacyListing(source, legacyTreeQuery(source, first)));
        assertTheListingAfter("the evidence roots", () -> selectRoot(tree),
                legacyListing(source, new TermQuery(new Term(BasicProps.ISROOT, "true"))));
        long beforeWholeCase = generation();
        setRecursive(true);
        assertEquals("the root with recursive listing lists the whole case", total,
                waitForANewListing("the whole case", beforeWholeCase).size());
        assertFalse("the root with recursive listing applies no filter",
                filters.getActiveFilters().containsKey(FilterStateService.EVIDENCE_TREE));
        LOGGER.info("T151 AR-01: the folders {} listed their subtrees and children as the legacy tree listener",
                names(folders));
    }

    /**
     * Copy of the recursive query of the legacy tree listener
     * ({@code TreeListener.java:96-112}): the items under any of the folders.
     */
    private static Query legacyRecursiveQuery(List<Document> docs) {
        BooleanQuery.Builder recursiveQueryBuilder = new BooleanQuery.Builder();
        for (Document doc : docs) {
            String parentId = doc.get(BasicProps.ID);
            String sourceUUID = doc.get(BasicProps.EVIDENCE_UUID);
            BooleanQuery.Builder subQuery = new BooleanQuery.Builder();
            subQuery.add(new TermQuery(new Term(BasicProps.PARENTIDs, parentId)), Occur.MUST);
            subQuery.add(new TermQuery(new Term(BasicProps.EVIDENCE_UUID, sourceUUID)), Occur.MUST);
            recursiveQueryBuilder.add(subQuery.build(), Occur.SHOULD);
        }
        return recursiveQueryBuilder.build();
    }

    /**
     * Copy of the query of the legacy tree listener without recursive listing
     * ({@code TreeListener.java:95-117}): the children of any of the folders.
     */
    private static Query legacyTreeQuery(IPEDMultiSource source, List<Document> docs) throws Exception {
        String treeQueryStr = "";
        for (Document doc : docs) {
            treeQueryStr += "(" + BasicProps.PARENTID + ":" + doc.get(BasicProps.ID) + " && "
                    + BasicProps.EVIDENCE_UUID + ":" + doc.get(BasicProps.EVIDENCE_UUID) + ") ";
        }
        return new QueryBuilder(source).getQuery(treeQueryStr);
    }

    /**
     * Two folders side by side, each with folders under it: the first two
     * children of the first evidence, else of its first child, and so on down.
     */
    private List<TreeItem> twoSiblingFolders(SWTBotTree tree) {
        TreeItem parent = UIThreadRunnable.syncExec((Result<TreeItem>) () -> tree.widget.getItem(0));
        for (int depth = 0; depth < 6 && parent != null; depth++) {
            List<TreeItem> children = expand(tree, parent);
            if (children.size() >= 2 && depth > 0) {
                return children.subList(0, 2);
            }
            parent = children.isEmpty() ? null : children.get(0);
        }
        return null;
    }

    /** Expands a node of a tree, as a click on its arrow does, and returns its children. */
    private List<TreeItem> expand(SWTBotTree tree, TreeItem item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            if (!item.getExpanded()) {
                Event event = new Event();
                event.item = item;
                tree.widget.notifyListeners(SWT.Expand, event);
                item.setExpanded(true);
            }
        });
        waitUntil("the node must show its children", () -> UIThreadRunnable.syncExec((BoolResult) () -> {
            TreeItem[] children = item.getItems();
            // a node not yet expanded holds one empty item
            return children.length == 0 || children[0].getData() != null;
        }), WAIT_MS);
        return UIThreadRunnable.syncExec((Result<List<TreeItem>>) () -> List.of(item.getItems()));
    }

    private static List<Document> docsOf(List<TreeItem> items) {
        return UIThreadRunnable.syncExec((Result<List<Document>>) () -> {
            List<Document> docs = new ArrayList<>();
            for (TreeItem item : items) {
                docs.add(((EvidenceTreeModel.Node) item.getData()).getDoc());
            }
            return docs;
        });
    }

    private static List<String> names(List<TreeItem> items) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> names = new ArrayList<>();
            for (TreeItem item : items) {
                names.add(item.getText());
            }
            return names;
        });
    }

    private boolean recursive() {
        return recursiveToggle().isChecked();
    }

    /** Sets "recursive listing" as a click on it does, when it is not already so. */
    private void setRecursive(boolean on) {
        org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox toggle = recursiveToggle();
        if (toggle.isChecked() != on) {
            toggle.click();
        }
    }

    private org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox recursiveToggle() {
        return MainWindow.bot().checkBoxWithId(RECURSIVE_ID);
    }

    // ------------------------------------------------------------------
    // AR-04

    /**
     * AR-04: a dynamic node over the carvers of the case, added to the
     * configured AI filters, shows after the case opens with the count of its
     * items and one child per carver, most items first, as the legacy loader
     * makes them; the node lists its items, two children list the union of
     * theirs, and the root lists the whole case.
     */
    @Test
    public void theAiFiltersTreeShowsAndAppliesTheConfiguredNodes() throws Exception {
        AIFiltersConfig config = aiFiltersConfig();
        assumeTrue("the AI filters must be configured", config != null && config.getRootAIFilter() != null);
        IPEDMultiSource source = sessions.getSession().getSource();
        Map<String, Integer> carvers = legacyDynamicChildren(source);
        assumeTrue("the case needs items of two carvers", carvers.size() >= 2);

        SimpleFilterNode node = new SimpleFilterNode();
        node.setName(AI_NODE_NAME);
        node.setPrefix(AI_NODE_PREFIX);
        node.setProperty(AI_NODE_PROPERTY);
        node.setValue("*");
        node.setDynamic(true);
        node.setParent(config.getRootAIFilter());
        config.getRootAIFilter().getChildren().add(node);
        addedAiNode = node;
        SearchBarDriver.reopenCase(MainWindow.bot(), OPEN_TIMEOUT_MS);
        source = sessions.getSession().getSource();
        int total = searchService.getCurrent().size();

        SWTBotTree tree = tree(AI_PART_ID, AiFiltersTreePart.TREE_WIDGET_ID);
        treesTouched.add(AI_PART_ID);
        TreeItem shownNode = waitForNode(tree, data -> data instanceof SimpleFilterNode filter
                && AI_NODE_NAME.equals(filter.getName()) && !filter.isDynamicChild());
        int count = legacyCount(source, nodeOf(shownNode));
        assertEquals("the node shows the count of its items", AI_NODE_NAME + " (" + LocalizedFormat.format(count) + ")",
                text(shownNode));

        List<TreeItem> children = expand(tree, shownNode);
        List<String> expectedChildren = new ArrayList<>();
        carvers.entrySet().stream().sorted(Map.Entry.<String, Integer> comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey(collator())))
                .forEach(carver -> expectedChildren.add(carver.getKey().replace('_', ' ') + " ("
                        + LocalizedFormat.format(carver.getValue()) + ")"));
        assertEquals("one child per carver, most items first", expectedChildren, texts(children));

        assertTheListingAfter("the items of the node", () -> select(tree, List.of(shownNode)),
                legacyListing(source, legacyAiQuery(source, List.of(shownNode))));
        List<TreeItem> two = children.subList(0, 2);
        assertTheListingAfter("the union of two carvers", () -> select(tree, two),
                legacyListing(source, legacyAiQuery(source, two)));
        long beforeWholeCase = generation();
        selectRoot(tree);
        assertEquals("the root lists the whole case", total,
                waitForANewListing("the whole case", beforeWholeCase).size());
        assertFalse("the root applies no filter", filters.getActiveFilters().containsKey(FilterStateService.AI_FILTERS));
        LOGGER.info("T151 AR-04: the node over {} items showed the {} carvers and listed them as the legacy tree listener",
                count, carvers.size());
    }

    /**
     * The children the legacy loader makes for the dynamic node
     * ({@code AIFiltersLoader}): each value of the property among the items of
     * the node, with the number of items that have it.
     */
    private static Map<String, Integer> legacyDynamicChildren(IPEDMultiSource source) throws Exception {
        Query query = new QueryBuilder(source).getQuery(AI_NODE_PROPERTY + ":*");
        int[] docs = new IPEDSearcher(source, query).luceneSearch().getLuceneIds();
        String property = AI_NODE_PROPERTY.replaceAll("\\\\", "");
        Map<String, Integer> values = new HashMap<>();
        for (int doc : docs) {
            for (String value : source.getSearcher().doc(doc).getValues(property)) {
                values.merge(value, 1, Integer::sum);
            }
        }
        return values;
    }

    /** The count of a node as the legacy loader counts it ({@code AIFiltersLoader}: the node query, no scoring). */
    private static int legacyCount(IPEDMultiSource source, SimpleFilterNode node) throws Exception {
        IPEDSearcher searcher = new IPEDSearcher(source, SimpleNodeFilterSearch.getNodeQuery(source, node));
        searcher.setNoScoring(true);
        return searcher.multiSearch().getLength();
    }

    /** The query of the legacy listener for the selected nodes ({@code AIFiltersTreeListener.valueChanged}). */
    private static Query legacyAiQuery(IPEDMultiSource source, List<TreeItem> items) {
        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (TreeItem item : items) {
            Query query = SimpleNodeFilterSearch.getNodeQuery(source, nodeOf(item));
            if (query != null) {
                builder.add(query, Occur.SHOULD);
            }
        }
        return builder.build();
    }

    private static SimpleFilterNode nodeOf(TreeItem item) {
        return UIThreadRunnable.syncExec((Result<SimpleFilterNode>) () -> (SimpleFilterNode) item.getData());
    }

    private static AIFiltersConfig aiFiltersConfig() {
        return ConfigurationManager.get() == null ? null
                : ConfigurationManager.get().findObject(AIFiltersConfig.class);
    }

    private static Comparator<String> collator() {
        java.text.Collator collator = java.text.Collator.getInstance();
        collator.setStrength(java.text.Collator.PRIMARY);
        return (a, b) -> collator.compare(a.replace('_', ' '), b.replace('_', ' '));
    }

    // ------------------------------------------------------------------
    // BM-04

    /**
     * BM-04: two bookmarks selected in the bookmark tree list the union of
     * their items; a bookmark with "[No Bookmarks]" lists the union of its
     * items with the items without a bookmark (DV-05); the root lists the
     * whole case.
     */
    @Test
    public void severalBookmarksOfTheTreeListTheUnionOfTheirItems() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs at least 5 items", table.rowCount() >= 5);
        ResultSet all = searchService.getCurrent();
        IPEDMultiSource source = sessions.getSession().getSource();
        List<ItemId> firstItems = List.of(itemOf(all, 0), itemOf(all, 1), itemOf(all, 2));
        List<ItemId> secondItems = List.of(itemOf(all, 2), itemOf(all, 3), itemOf(all, 4));
        for (String name : List.of(FIRST_BOOKMARK, SECOND_BOOKMARK)) {
            assumeTrue("the case must not have the bookmark " + name, !bookmarks.getBookmarkNames().contains(name));
        }
        createdBookmarks.add(FIRST_BOOKMARK);
        bookmarks.createBookmark(FIRST_BOOKMARK);
        bookmarks.addToBookmark(FIRST_BOOKMARK, firstItems);
        createdBookmarks.add(SECOND_BOOKMARK);
        bookmarks.createBookmark(SECOND_BOOKMARK);
        bookmarks.addToBookmark(SECOND_BOOKMARK, secondItems);

        SWTBotTree tree = tree(BOOKMARK_PART_ID, BookmarkTreePart.TREE_WIDGET_ID);
        treesTouched.add(BOOKMARK_PART_ID);
        TreeItem first = waitForNode(tree, FIRST_BOOKMARK::equals);
        TreeItem second = waitForNode(tree, SECOND_BOOKMARK::equals);
        TreeItem noBookmarks = waitForNode(tree,
                data -> data != null && Messages.getString("BookmarksTreeModel.NoBookmarks").equals(data.toString()));

        Set<IItemId> union = new HashSet<>();
        for (int row = 0; row < 5; row++) {
            union.add(all.result().getItem(row));
        }
        assertTheListingAfter("the union of two bookmarks", () -> select(tree, List.of(first, second)), union);

        MultiSearchResult everything = new IPEDSearcher(source, "").multiSearch();
        everything.setIPEDSource(source);
        Set<IItemId> expected = itemsOf(source.getMultiBookmarks().filterNoBookmarks(everything));
        expected.addAll(itemsOf(source.getMultiBookmarks().filterBookmarks(everything, Set.of(FIRST_BOOKMARK))));
        assertTheListingAfter("a bookmark with [No Bookmarks]", () -> select(tree, List.of(noBookmarks, first)),
                expected);

        long beforeWholeCase = generation();
        selectRoot(tree);
        assertEquals("the root lists the whole case", all.size(),
                waitForANewListing("the whole case", beforeWholeCase).size());
        assertFalse("the root applies no filter", filters.getActiveFilters().containsKey(FilterStateService.BOOKMARKS));
        LOGGER.info("T151 BM-04: two bookmarks listed the union of their items, and a bookmark with [No Bookmarks]"
                + " the union with the {} items without a bookmark", expected.size() - 3);
    }

    // ------------------------------------------------------------------
    // the listing

    /** The items of {@code query} over the whole case: what the legacy listing shows with an empty search. */
    private static Set<IItemId> legacyListing(IPEDMultiSource source, Query query) throws IOException {
        IPEDSearcher searcher = new IPEDSearcher(source, query);
        searcher.setNoScoring(true);
        return itemsOf(searcher.multiSearch());
    }

    private static Set<IItemId> itemsOf(iped.search.IMultiSearchResult result) {
        Set<IItemId> items = new HashSet<>();
        for (int i = 0; i < result.getLength(); i++) {
            items.add(result.getItem(i));
        }
        return items;
    }

    /**
     * Runs {@code action}, waits for the listing it makes and checks that the
     * results list exactly the items of the legacy listing.
     */
    private void assertTheListingAfter(String what, Runnable action, Set<IItemId> expected) {
        long before = generation();
        action.run();
        Set<IItemId> items = itemsOf(waitForANewListing(what, before).result());
        if (!expected.equals(items)) {
            Set<IItemId> missing = new HashSet<>(expected);
            missing.removeAll(items);
            Set<IItemId> extra = new HashSet<>(items);
            extra.removeAll(expected);
            throw new AssertionError(what + ": the results list " + items.size() + " items, the legacy listing "
                    + expected.size() + "; missing " + sample(missing) + ", extra " + sample(extra));
        }
        LOGGER.info("T151 trees: {} listed {} items, as the legacy listing", what, items.size());
    }

    private static String sample(Set<IItemId> items) {
        return items.size() + " " + items.stream().limit(5).map(String::valueOf).toList();
    }

    /** The generation of the listed result set, or -1. */
    private long generation() {
        ResultSet current = searchService.getCurrent();
        return current == null ? -1 : current.generation();
    }

    /** Waits until a listing newer than {@code before} is listed, no other one running, the table showing it. */
    private ResultSet waitForANewListing(String what, long before) {
        SWTBotTable table = MainWindow.bot().tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        waitUntil(what + ": the results must list anew", () -> {
            ResultSet current = searchService.getCurrent();
            return !searchJobRunning() && current != null && current.generation() > before
                    && table.rowCount() == current.size();
        }, SEARCH_TIMEOUT_MS);
        return searchService.getCurrent();
    }

    /** Whether a search or a refresh of the filters runs. */
    private static boolean searchJobRunning() {
        String name = Messages.getString("SearchBar.Searching");
        return Stream.of(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    private static ItemId itemOf(ResultSet resultSet, int row) {
        IItemId itemId = resultSet.result().getItem(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    // ------------------------------------------------------------------
    // the trees

    /** Shows a tree part and returns its tree. */
    private SWTBotTree tree(String partId, String treeId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.VISIBLE));
        return MainWindow.bot().treeWithId(treeId);
    }

    /** Selects tree items as a click with Ctrl does: the items selected, then one selection event. */
    private static void select(SWTBotTree tree, List<TreeItem> items) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            tree.widget.setSelection(items.toArray(TreeItem[]::new));
            Event event = new Event();
            event.item = items.get(items.size() - 1);
            tree.widget.notifyListeners(SWT.Selection, event);
        });
    }

    /** Selects the root of a tree: no filter. */
    private static void selectRoot(SWTBotTree tree) {
        TreeItem root = UIThreadRunnable.syncExec((Result<TreeItem>) () -> tree.widget.getItemCount() == 0 ? null
                : tree.widget.getItem(0));
        if (root != null) {
            select(tree, List.of(root));
        }
    }

    /** Waits until a node under the root of a tree has data that {@code matcher} takes, and returns it. */
    private TreeItem waitForNode(SWTBotTree tree, Predicate<Object> matcher) {
        TreeItem[] found = new TreeItem[1];
        waitUntil("the tree must show the node", () -> {
            found[0] = UIThreadRunnable.syncExec((Result<TreeItem>) () -> {
                if (tree.widget.getItemCount() == 0) {
                    return null;
                }
                TreeItem root = tree.widget.getItem(0);
                if (!root.getExpanded()) {
                    Event event = new Event();
                    event.item = root;
                    tree.widget.notifyListeners(SWT.Expand, event);
                    root.setExpanded(true);
                }
                for (TreeItem child : root.getItems()) {
                    if (matcher.test(child.getData())) {
                        return child;
                    }
                }
                return null;
            });
            return found[0] != null;
        }, WAIT_MS);
        return found[0];
    }

    private static String text(TreeItem item) {
        return UIThreadRunnable.syncExec((Result<String>) item::getText);
    }

    private static List<String> texts(List<TreeItem> items) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> items.stream().map(TreeItem::getText).toList());
    }

    // ------------------------------------------------------------------
    // workbench

    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

    /** UI thread: the part service of the main window. */
    private static EPartService partService() {
        Shell shell = mainShell();
        if (shell == null) {
            throw new IllegalStateException("the main window must be open");
        }
        return ((MWindow) shell.getData("modelElement")).getContext().get(EPartService.class);
    }

    private interface Step {
        void run() throws Exception;
    }

    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Throwable e) {
            LOGGER.warn("Could not put the workbench back after the test", e);
            failures.add(e);
        }
    }

    private void waitUntil(String failureMessage, BooleanSupplier check, long timeoutMs) {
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

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(TreesTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
