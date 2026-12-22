package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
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
import org.osgi.service.event.EventAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.config.AIFiltersConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.Category;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.SimpleFilterNode;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.search.SimpleNodeFilterSearch;
import iped.engine.task.index.IndexItem;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.filters.FilterStateService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.core.trees.BookmarkTreeSelectionState;
import iped.rcp.core.trees.EvidenceTreeModel;
import iped.rcp.views.trees.AiFiltersTreePart;
import iped.rcp.views.trees.BookmarkTreePart;
import iped.rcp.views.trees.CategoryTreePart;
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
 * Task T260 (inventory FI-15): in each of the four trees a node that filters
 * loses its selection when its filter is cleared by "Clear" of the filters
 * panel, by the box of the tree in the list of the applied filters and by
 * "Clear filters" of its menu, each with one listing, the one of the clear
 * ({@link FiltererClears}), and a click on the node afterwards filters again
 * with one listing; the bookmark tree also tells the chart, before the
 * listing of the clear, that no bookmark is selected (task T100). The two
 * trees a near-live reload rebuilds in the background keep the selection of
 * the moment the new tree shows, also after a clear or a choice made meanwhile
 * (audit of the wave 6 integration).
 * <p>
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
    private static final String CATEGORY_PART_ID = "iped.rcp.views.part.categorytree";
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

    /** The bookmark of the clear test of the bookmark tree (task T260). */
    private static final String CLEAR_BOOKMARK = "T260 cleared";

    /** The filterers of the trees in the list of the applied filters (the ids of {@code AppliedFilters}; task T260). */
    private static final String EVIDENCE_FILTERER = "iped.app.ui.TreeListener";
    private static final String CATEGORY_FILTERER = "iped.app.ui.CategoryTreeListener";
    private static final String BOOKMARK_FILTERER = "iped.app.ui.BookmarksTreeListener";
    private static final String AI_FILTERER = "iped.app.ui.ai.AIFiltersTreeListener";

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
            for (String partId : List.of(EVIDENCE_PART_ID, CATEGORY_PART_ID, BOOKMARK_PART_ID, AI_PART_ID)) {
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
                // the tree first: it shows the part, and the check box is only found in a visible one
                SWTBotTree evidence = tree(EVIDENCE_PART_ID, EvidenceTreePart.TREE_WIDGET_ID);
                setRecursive(recursiveBefore);
                selectRoot(evidence);
            });
        }
        if (treesTouched.contains(CATEGORY_PART_ID)) {
            attempt(failures, () -> selectRoot(tree(CATEGORY_PART_ID, CategoryTreePart.TREE_WIDGET_ID)));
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

        addTheCarversNode(config);
        source = sessions.getSession().getSource();
        int total = searchService.getCurrent().size();

        SWTBotTree tree = tree(AI_PART_ID, AiFiltersTreePart.TREE_WIDGET_ID);
        treesTouched.add(AI_PART_ID);
        TreeItem shownNode = waitForCarversNode(tree);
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
     * Adds the dynamic node over the carvers of the case to the configured AI
     * filters ({@link #AI_NODE_NAME}) and opens the case again, so the tree
     * loads it; the node is taken out after the test ({@link #addedAiNode}).
     */
    private void addTheCarversNode(AIFiltersConfig config) {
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
    }

    /** Waits until the AI filters tree shows the node over the carvers, and returns it. */
    private TreeItem waitForCarversNode(SWTBotTree tree) {
        return waitForNode(tree, data -> data instanceof SimpleFilterNode filter
                && AI_NODE_NAME.equals(filter.getName()) && !filter.isDynamicChild());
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
    // FI-15 (task T260)

    /**
     * T260 (inventory FI-15, AR-01; legacy {@code TreeListener.clearFilter}):
     * a folder of the evidence tree, with "recursive listing" on, lists its
     * subtree; "Clear" of the filters panel, the box of the evidence filterer
     * in the list of the applied filters and "Clear filters" of its menu each
     * take the folder out of the selection with one listing, the whole case,
     * and a click on the folder afterwards lists its subtree again.
     */
    @Test
    public void eachClearOfTheEvidenceTreeFilterTakesItsSelectionOut() throws Exception {
        int total = listTheWholeCase();
        SWTBotTree tree = tree(EVIDENCE_PART_ID, EvidenceTreePart.TREE_WIDGET_ID);
        recursiveBefore = recursive();
        treesTouched.add(EVIDENCE_PART_ID);
        setRecursive(true);
        waitUntil("the listings of the toggle must end", () -> !searchJobRunning(), SEARCH_TIMEOUT_MS);
        List<TreeItem> folders = twoSiblingFolders(tree);
        assumeTrue("the evidence tree needs two folders side by side", folders != null);
        TreeItem folder = folders.get(0);
        IPEDMultiSource source = sessions.getSession().getSource();
        Set<IItemId> subtree = legacyListing(source, legacyRecursiveQuery(docsOf(List.of(folder))));
        assertEachClearTakesTheSelectionOut("the folder " + text(folder), total, tree, folder,
                FilterStateService.EVIDENCE_TREE, EVIDENCE_FILTERER, subtree, cleared -> {
                });
    }

    /**
     * T260 (inventory FI-15, AR-02; legacy {@code CategoryTreeListener.clearFilter}):
     * a category without subcategories lists its items; each of the three
     * clears takes it out of the selection with one listing, the whole case,
     * and a click on it afterwards lists its items again.
     */
    @Test
    public void eachClearOfTheCategoryTreeFilterTakesItsSelectionOut() throws Exception {
        int total = listTheWholeCase();
        SWTBotTree tree = tree(CATEGORY_PART_ID, CategoryTreePart.TREE_WIDGET_ID);
        treesTouched.add(CATEGORY_PART_ID);
        TreeItem node = smallestLeafCategory(tree, total);
        assumeTrue("the case needs a category without subcategories, with items and fewer than the case",
                node != null);
        Category category = UIThreadRunnable.syncExec((Result<Category>) () -> (Category) node.getData());
        IPEDMultiSource source = sessions.getSession().getSource();
        // the query of the legacy CategoryTreeListener for one category
        Set<IItemId> items = legacyListing(source,
                new TermQuery(new Term(BasicProps.CATEGORY, IndexItem.normalize(category.getName(), true))));
        assertEachClearTakesTheSelectionOut("the category " + category.getName(), total, tree, node,
                FilterStateService.CATEGORIES, CATEGORY_FILTERER, items, cleared -> {
                });
    }

    /**
     * T260 (inventory FI-15, AR-03; legacy {@code BookmarksTreeListener.clearFilter}):
     * a bookmark of the tree lists its items; each of the three clears takes
     * it out of the selection with one listing, the whole case, and a click on
     * it afterwards lists its items again. The names of the bookmarks the
     * chart splits by (task T100, {@link BookmarkTreeSelectionState}) go empty
     * with the selection, told that the results are listed again, before the
     * listing of the clear is listed: the chart counts once, at that listing.
     */
    @Test
    public void eachClearOfTheBookmarkTreeFilterTakesItsSelectionOut() throws Exception {
        int total = listTheWholeCase();
        ResultSet all = searchService.getCurrent();
        assumeTrue("the case needs at least 3 items", all.size() >= 3);
        assumeTrue("the case must not have the bookmark " + CLEAR_BOOKMARK,
                !bookmarks.getBookmarkNames().contains(CLEAR_BOOKMARK));
        List<ItemId> items = List.of(itemOf(all, 0), itemOf(all, 1), itemOf(all, 2));
        createdBookmarks.add(CLEAR_BOOKMARK);
        bookmarks.createBookmark(CLEAR_BOOKMARK);
        bookmarks.addToBookmark(CLEAR_BOOKMARK, items);
        Set<IItemId> expected = new HashSet<>();
        for (int row = 0; row < 3; row++) {
            expected.add(all.result().getItem(row));
        }

        SWTBotTree tree = tree(BOOKMARK_PART_ID, BookmarkTreePart.TREE_WIDGET_ID);
        treesTouched.add(BOOKMARK_PART_ID);
        TreeItem node = waitForNode(tree, CLEAR_BOOKMARK::equals);
        BookmarkTreeSelectionState chartNames = service(BookmarkTreeSelectionState.class);
        List<Published> published = new CopyOnWriteArrayList<>();
        Runnable stop = chartNames.addListener((names, listing) -> published.add(new Published(names, listing,
                generation())));
        try {
            assertEachClearTakesTheSelectionOut("the bookmark " + CLEAR_BOOKMARK, total, tree, node,
                    FilterStateService.BOOKMARKS, BOOKMARK_FILTERER, expected, cleared -> {
                        assertEquals("no bookmark named for the chart after the clear", List.of(),
                                chartNames.getSelectedNames());
                        assertFalse("the names were published", published.isEmpty());
                        Published last = published.get(published.size() - 1);
                        assertEquals("the last names published", List.of(), last.names());
                        assertTrue("the chart is told that the results are listed again", last.listing());
                        assertTrue("the names go before the listing of the clear is listed: " + last
                                + " before generation " + cleared.generation(),
                                last.generation() < cleared.generation());
                    });
        } finally {
            stop.run();
        }
    }

    /** Names of the bookmark tree published for the chart, with the generation listed then (task T260). */
    private record Published(List<String> names, boolean listing, long generation) {
    }

    /**
     * T260 (inventory FI-15, AR-04; legacy {@code AIFiltersTreeListener.clearFilter}):
     * with the dynamic node over the carvers of the case in the configured AI
     * filters (as the AR-04 test), the carver of the fewest items lists them;
     * each of the three clears takes it out of the selection with one listing,
     * the whole case, and a click on it afterwards lists its items again.
     */
    @Test
    public void eachClearOfTheAiFiltersTreeFilterTakesItsSelectionOut() throws Exception {
        AIFiltersConfig config = aiFiltersConfig();
        assumeTrue("the AI filters must be configured", config != null && config.getRootAIFilter() != null);
        assumeTrue("the case needs carved items", !legacyDynamicChildren(sessions.getSession().getSource()).isEmpty());
        addTheCarversNode(config);
        int total = listTheWholeCase();
        IPEDMultiSource source = sessions.getSession().getSource();
        SWTBotTree tree = tree(AI_PART_ID, AiFiltersTreePart.TREE_WIDGET_ID);
        treesTouched.add(AI_PART_ID);
        List<TreeItem> carvers = expand(tree, waitForCarversNode(tree));
        assertFalse("the node shows its carvers", carvers.isEmpty());
        // most items first: the last carver has the fewest
        TreeItem carver = carvers.get(carvers.size() - 1);
        Set<IItemId> items = legacyListing(source, legacyAiQuery(source, List.of(carver)));
        assertEachClearTakesTheSelectionOut("the carver " + text(carver), total, tree, carver,
                FilterStateService.AI_FILTERS, AI_FILTERER, items, cleared -> {
                });
    }

    /**
     * Selects {@code node} of {@code tree}, which lists {@code filtered} with
     * one listing (from the second round, a click on the node a clear took the
     * selection from, which smoke D of the release {@code rel-5} found did not
     * filter again while the node stayed selected), then clears the filter of
     * the tree in one of the three ways ({@link FiltererClears.Way}), one way
     * per round: each lists the whole case ({@code total} items) with one
     * listing, the one of the clear, takes the filter out of {@code slot} and
     * leaves the tree without a selection; {@code check} then checks what more
     * the clear changes.
     */
    private void assertEachClearTakesTheSelectionOut(String what, int total, SWTBotTree tree, TreeItem node,
            String slot, String filterer, Set<IItemId> filtered, Consumer<ResultSet> check) {
        assertTrue(what + " must list fewer items than the case: " + filtered.size(),
                !filtered.isEmpty() && filtered.size() < total);
        for (FiltererClears.Way way : FiltererClears.Way.values()) {
            String round = what + ", " + way;
            ResultSet listed = FiltererClears.listOnce(round + ": the node", () -> select(tree, List.of(node)),
                    searchService);
            assertEquals(round + ": the node lists its items", filtered, itemsOf(listed.result()));
            assertTrue(round + ": the node filters", filters.getActiveFilters().containsKey(slot));
            assertEquals(round + ": the node is selected", 1, selectionCount(tree));

            ResultSet cleared = FiltererClears.clear(way, filterer, searchService);
            assertEquals(round + ": the clear lists the whole case", total, cleared.size());
            assertFalse(round + ": the filter of the tree goes", filters.getActiveFilters().containsKey(slot));
            assertEquals(round + ": the tree keeps no selection", 0, selectionCount(tree));
            check.accept(cleared);
        }
        LOGGER.info("T260 FI-15: {} ({} items) lost its selection with each clear, one listing each", what,
                filtered.size());
    }

    /**
     * A near-live reload rebuilds the trees of the evidences and of the AI
     * filters in the background (FR-029), and the new tree keeps what is
     * selected when it shows, not what was selected when the reload began
     * (audit of the wave 6 integration): after a filter cleared meanwhile no
     * node is selected (until the audit the node came back selected over the
     * whole case, and a click on it did not filter), and a node chosen
     * meanwhile stays the selected one, with its filter. The event of the
     * reload and what is done meanwhile run in one task of the UI thread: the
     * new tree is installed by a later one, so it always comes after both.
     */
    @Test
    public void aReloadKeepsTheSelectionOfTheMomentTheNewTreeShows() throws Exception {
        listTheWholeCase();
        SWTBotTree evidence = tree(EVIDENCE_PART_ID, EvidenceTreePart.TREE_WIDGET_ID);
        recursiveBefore = recursive();
        treesTouched.add(EVIDENCE_PART_ID);
        assumeTrue("the evidence tree needs two folders side by side", twoSiblingFolders(evidence) != null);
        assertAReloadKeepsTheSelectionOfTheMoment("the evidence tree", evidence, () -> twoSiblingFolders(evidence),
                FilterStateService.EVIDENCE_TREE, data -> ((EvidenceTreeModel.Node) data).key());

        AIFiltersConfig config = aiFiltersConfig();
        assumeTrue("the AI filters must be configured", config != null && config.getRootAIFilter() != null);
        assumeTrue("the case needs items of two carvers",
                legacyDynamicChildren(sessions.getSession().getSource()).size() >= 2);
        addTheCarversNode(config);
        listTheWholeCase();
        SWTBotTree ai = tree(AI_PART_ID, AiFiltersTreePart.TREE_WIDGET_ID);
        treesTouched.add(AI_PART_ID);
        assertAReloadKeepsTheSelectionOfTheMoment("the AI filters tree", ai, () -> expand(ai, waitForCarversNode(ai)),
                FilterStateService.AI_FILTERS, data -> ((SimpleFilterNode) data).getValue());
    }

    /**
     * The two cases of the test above on {@code tree}: with the first of
     * {@code nodes} selected and filtering in {@code slot}, a reload with every
     * filter cleared meanwhile, and a reload with the second node chosen
     * meanwhile; {@code keyOf} tells a node of the new tree from its data.
     */
    private void assertAReloadKeepsTheSelectionOfTheMoment(String what, SWTBotTree tree,
            Supplier<List<TreeItem>> nodes, String slot, Function<Object, String> keyOf) {
        List<TreeItem> old = nodes.get();
        long before = generation();
        select(tree, old.subList(0, 1));
        waitForANewListing(what + ": the first node", before);
        assertTrue(what + ": the node filters", filters.getActiveFilters().containsKey(slot));
        UIThreadRunnable.syncExec((VoidResult) () -> {
            reload();
            filters.clearAll();
        });
        waitUntil(what + ": the reload must rebuild the tree", () -> old.get(0).isDisposed(), WAIT_MS);
        assertEquals(what + ": no node selected after the filters cleared during the reload", List.of(),
                selectedKeys(tree, keyOf));
        assertFalse(what + ": no filter", filters.getActiveFilters().containsKey(slot));
        listTheWholeCase();

        List<TreeItem> rebuilt = nodes.get();
        String chosen = UIThreadRunnable.syncExec((Result<String>) () -> keyOf.apply(rebuilt.get(1).getData()));
        assertNotNull(what + ": the key of the node", chosen);
        long beforeFirst = generation();
        // the node of the clear filters again
        select(tree, rebuilt.subList(0, 1));
        waitForANewListing(what + ": the first node again", beforeFirst);
        long beforeSecond = generation();
        UIThreadRunnable.syncExec((VoidResult) () -> {
            reload();
            select(tree, rebuilt.subList(1, 2));
        });
        waitUntil(what + ": the reload must rebuild the tree again", () -> rebuilt.get(0).isDisposed(), WAIT_MS);
        assertEquals(what + ": the node chosen during the reload stays selected", List.of(chosen),
                selectedKeys(tree, keyOf));
        waitForANewListing(what + ": the node chosen during the reload", beforeSecond);
        assertTrue(what + ": its filter stays", filters.getActiveFilters().containsKey(slot));
        listTheWholeCase();
        LOGGER.info("FR-029/T260: {} kept the selection of the moment its new tree showed", what);
    }

    /** UI thread: the event of a near-live reload, delivered to every subscriber before this returns. */
    private void reload() {
        List<String> paths = sessions.getSession().getCasePaths().stream().map(String::valueOf).toList();
        service(EventAdmin.class).sendEvent(new org.osgi.service.event.Event(UiEventTopics.CASE_RELOADED,
                Map.of("org.eclipse.e4.data", paths)));
    }

    /** The keys of the selected nodes of a tree. */
    private static List<String> selectedKeys(SWTBotTree tree, Function<Object, String> keyOf) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> keys = new ArrayList<>();
            for (TreeItem item : tree.widget.getSelection()) {
                keys.add(keyOf.apply(item.getData()));
            }
            return keys;
        });
    }

    /**
     * Every filter out, the timeline view of the table off and the whole case
     * listed, whatever an earlier test left; returns its number of items.
     */
    private int listTheWholeCase() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            filters.clearAll();
            searchService.clearTimelineView();
        });
        SearchBarDriver.runSearch(MainWindow.bot(), "", SEARCH_TIMEOUT_MS);
        waitUntil("the listings must end", () -> !searchJobRunning(), SEARCH_TIMEOUT_MS);
        return searchService.getCurrent().size();
    }

    /**
     * The category without subcategories, at most two levels down, with the
     * fewest items, at least one and fewer than {@code total}, or
     * {@code null}.
     */
    private TreeItem smallestLeafCategory(SWTBotTree tree, int total) {
        waitUntil("the category tree must list the categories", () -> UIThreadRunnable.syncExec(
                (BoolResult) () -> tree.widget.getItemCount() > 0 && tree.widget.getItem(0).getItemCount() > 0),
                WAIT_MS);
        TreeItem root = UIThreadRunnable.syncExec((Result<TreeItem>) () -> tree.widget.getItem(0));
        TreeItem best = null;
        int fewest = Integer.MAX_VALUE;
        for (TreeItem child : expand(tree, root)) {
            List<TreeItem> candidates = isLeaf(child) ? List.of(child) : expand(tree, child);
            for (TreeItem candidate : candidates) {
                int count = UIThreadRunnable.syncExec((Result<Integer>) () -> ((Category) candidate.getData())
                        .getNumItems());
                if (isLeaf(candidate) && count > 0 && count < total && count < fewest) {
                    best = candidate;
                    fewest = count;
                }
            }
        }
        return best;
    }

    private static boolean isLeaf(TreeItem item) {
        return UIThreadRunnable.syncExec(
                (BoolResult) () -> item.getData() instanceof Category category && category.getChildren().isEmpty());
    }

    private static int selectionCount(SWTBotTree tree) {
        return UIThreadRunnable.syncExec((Result<Integer>) () -> tree.widget.getSelectionCount());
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
