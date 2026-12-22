package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.ref.Reference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.index.MultiTerms;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.util.BytesRef;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MPartStack;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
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
import iped.engine.data.IPEDMultiSource;
import iped.engine.task.HashTask;
import iped.engine.task.jumplist.JumpListTask;
import iped.parsers.ares.AresParser;
import iped.parsers.emule.KnownMetParser;
import iped.parsers.shareaza.ShareazaLibraryDatParser;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.bookmarks.CheckedCount;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.AuxTablesPart;
import iped.rcp.views.RelatedItemsQueries;
import iped.rcp.views.SearchBarPart;
import iped.utils.LocalizedFormat;

/**
 * The check column of the related items (task T172, inventory TA-07; legacy
 * {@code BaseTableModel} column 1, {@code BaseTableModel.java:62-76,85-87}):
 * every row of the auxiliary tables has the check box of its item, the same
 * checked state as the check column of the results table and the check boxes
 * of the gallery cells ({@code BookmarkService}).
 * <ul>
 * <li>a click on the check box of a row of the subitems tab checks the item:
 * the results table and the gallery show it checked, the count of checked
 * items goes up by one, and a second click puts everything back;</li>
 * <li>the other way round, the check column of the results table and the
 * check keys of the gallery (Ctrl+P and Alt+P: the highlighted cells and their
 * parent) show in the rows of the related items.</li>
 * </ul>
 * A click on a check box is sent as the platform sends it: the box flips, then
 * a selection event with the detail {@code SWT.CHECK}. The check boxes of the
 * gallery cells are read back from the screen ({@link GC#copyArea}), as
 * {@code TableIconsTest} reads the cells it paints. The workbench is shared by
 * every UI test class: each test starts from its own search, the checked
 * states the test changed are put back, then the bookmark files byte for byte
 * ({@link CaseBookmarkFiles}), and the related items show again the tab and
 * the part they showed before.
 * <p>
 * Task T151 (inventory TA-01..TA-04): each tab lists the rows of its legacy
 * table, in the legacy order, with the legacy row counter and tab title
 * ({@link LegacyRelatedQueries}); the queries of the references, which the
 * case does not have, are the legacy ones for a document with every kind of
 * reference.
 * <p>
 * Task T234 (inventory TA-01..TA-04): the part made after an item was
 * highlighted — put back in the rendering, made by its tab after it waited to
 * be shown, or made by "Restore layout" — lists that item in its tabs, as the
 * legacy tables, which list each item selected from the start of the UI. The
 * part made anew is made again where the test found it made, and its stack
 * shows the part it showed before.
 * <p>
 * Task T256 (inventory TA-01..TA-04 and TA-06): the part made while the shared
 * selection is one it does not take — the chat of "Go to chat", an item of its
 * own tabs or none — lists the item the results table highlighted last, and
 * nothing of a case closed since.
 * <p>
 * Task T258: a refresh still under way when the case closes ends as a
 * cancellation, without a warning in the log; a refresh that fails with the
 * case open still leaves one. Both read the log of the part
 * ({@link UiLogCapture}).
 */
public class AuxTablesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuxTablesTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long SEARCH_TIMEOUT_MS = 120_000;
    private static final long WAIT_MS = 60_000;
    /** How long the subitems tab of a parent may take to list a child before another parent is tried. */
    private static final long LIST_TIMEOUT_MS = 20_000;

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String GALLERY_TAB = Messages.getString("App.Gallery");
    private static final String AUX_PART_ID = ViewerPipelineTest.RELATED_PART_ID;
    /** The origin of the selection of "Go to chat" ({@code NavigationActions}). */
    private static final String GO_TO_CHAT_ORIGIN = "iped.rcp.views.results.goToChat";
    /** The name of the Job that lists an item in the tabs ({@code AuxTablesPart}). */
    private static final String REFRESH_JOB = "aux-tables-refresh";
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    /** Data key of a gallery cell with its row ({@code ResultGallery.ROW_KEY}). */
    private static final String ROW_KEY = "iped.rcp.views.gallery.row";

    /** Tabs of the related items ({@code AuxTablesPart}): the subitems, then the parent. */
    private static final int SUBITEMS_TAB = 0;
    static final int PARENT_TAB = 1;
    private static final int DUPLICATES_TAB = 2;

    /** Each tab of the related items: the catalog key of its title and the field its legacy table sorts by. */
    private static final String[] TAB_TITLES = { "SubitemTableModel.Subitens", "ParentTableModel.ParentCount",
            "DuplicatesTableModel.Duplicates", "ReferencesTab.Title", "ReferencedByTab.Title" };
    private static final String[] TAB_SORTS = { BasicProps.NAME, BasicProps.NAME, BasicProps.PATH, BasicProps.NAME,
            BasicProps.NAME };
    /** Rows a tab of the related items lists at most (DV-03). */
    private static final int MAX_AUX_ROWS = 1000;
    /** Hashes shared by several documents tried at most for an item with duplicates. */
    private static final int HASHES_TRIED = 50;

    /** Rows of the results table searched for an item with a parent, and the parents tried at most. */
    private static final int ROWS_SEARCHED = 5_000;
    private static final int PARENTS_TRIED = 3;

    /** The check box of a gallery cell ({@code CheckBoxItemRenderer.BOX_INSET} and {@code BOX_SIZE}). */
    private static final int BOX_INSET = 3;
    private static final int BOX_SIZE = 13;
    /** Fewest pixels of the check mark inside the box that show it was painted (the mark has about 20). */
    private static final int MIN_MARK_PIXELS = 6;
    /** Least difference of a channel from the background of the box for a pixel of the check mark. */
    private static final int MARK_CONTRAST = 96;

    /** An item of the results table and its parent, both rows of it. */
    private record Relation(ItemId child, int childRow, ItemId parent, int parentRow) {
    }

    private final SWTBot bot = MainWindow.bot();

    private ICaseSessionManager sessions;
    private SearchService searchService;
    private BookmarkService bookmarks;

    private CaseBookmarkFiles files;
    /** The checked state, before the test, of every item the test may change. */
    private final Map<ItemId, Boolean> checkedBefore = new LinkedHashMap<>();

    /** The part the stack of the related items showed before the test, and the tab of the related items. */
    private MPart shownBefore;
    private CTabFolder auxFolder;
    private int auxTabBefore = -1;
    /** Whether e4 had made the part of the related items before the test (T234). */
    private boolean auxMadeBefore;

    @Before
    public void caseOpenWithoutASort() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the related items test",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY,
                OPEN_TIMEOUT_MS);
        searchService = service(SearchService.class);
        bookmarks = service(BookmarkService.class);
        ResultSet current = searchService.getCurrent();
        if (current != null && current.sortField() != null) {
            // a sort left by an earlier test: the tests below look for the rows in the engine order
            SearchBarDriver.reopenCase(mainBot(), OPEN_TIMEOUT_MS);
        }
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        UIThreadRunnable.syncExec((VoidResult) () -> {
            MPart part = partService().findPart(AUX_PART_ID);
            if (part != null && part.getParent() != null
                    && part.getParent().getSelectedElement() instanceof MPart shown) {
                shownBefore = shown;
            }
            auxMadeBefore = part != null && part.getObject() != null;
        });
        bot.cTabItem(RESULTS_TAB).activate();
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        try {
            for (Map.Entry<ItemId, Boolean> entry : checkedBefore.entrySet()) {
                if (bookmarks.isChecked(entry.getKey()) != entry.getValue()) {
                    bookmarks.setChecked(entry.getKey(), entry.getValue());
                }
            }
        } finally {
            try {
                if (files != null) {
                    files.restore();
                }
            } finally {
                try {
                    UIThreadRunnable.syncExec((VoidResult) () -> {
                        MPart part = partService().findPart(AUX_PART_ID);
                        if (part != null && !part.isToBeRendered()) {
                            // a test of T234 that failed with the part out of the rendering
                            part.setToBeRendered(true);
                        }
                        if (part != null && auxMadeBefore && part.getObject() == null) {
                            // a test of T234 left the part waiting to be shown: made, as before
                            partService().showPart(part, PartState.CREATE);
                        }
                        CTabFolder folder = part != null && part.getWidget() instanceof Control control
                                ? descendant(control, CTabFolder.class)
                                : null;
                        if (folder != null && auxTabBefore >= 0 && auxTabBefore < folder.getItemCount()) {
                            folder.setSelection(auxTabBefore);
                        }
                        if (shownBefore != null) {
                            partService().showPart(shownBefore, PartState.VISIBLE);
                        }
                    });
                    bot.cTabItem(RESULTS_TAB).activate();
                } catch (RuntimeException e) {
                    // workbench in a bad state: the test already failed elsewhere
                    LOGGER.warn("Could not restore the workbench after the test", e);
                }
            }
        }
    }

    /**
     * The Aceite of T172: a click on the check box of an item in the subitems
     * tab checks it in the results table and in the gallery, and the count of
     * checked items follows; a second click, with the gallery shown, puts the
     * state and the count back. The counter of the "check/uncheck all" box of
     * the search bar follows both clicks (task T185, inventory TB-15).
     */
    @Test
    public void aCheckInTheSubitemsTabChecksTheItemInTheTableAndTheGallery() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Gallery gallery = showGallery(table.rowCount());
        bot.cTabItem(RESULTS_TAB).activate();
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        ItemId child = relation.child();
        boolean before = remember(child);
        int totalBefore = bookmarks.getTotalChecked();
        int totalAfter = totalBefore + (before ? -1 : 1);
        waitUntil("the subitems tab must show the checked state of " + child,
                () -> Boolean.valueOf(before).equals(auxChecked(subitems, child)), WAIT_MS);

        clickCheckBox(subitems, child);
        waitUntil("the check box of the subitems tab must set " + child, () -> bookmarks.isChecked(child) == !before,
                WAIT_MS);
        assertEquals("the count of checked items must follow", totalAfter, bookmarks.getTotalChecked());
        String counterAfter = counterOf(totalAfter);
        waitUntil("the box of the search bar must count '" + counterAfter + "' (T185)",
                () -> counterAfter.equals(checkAllBoxText()), WAIT_MS);
        waitUntil("the results table must show the state set in the subitems tab",
                () -> tableChecked(table, relation.childRow()) == !before, WAIT_MS);
        waitUntil("the subitems tab must keep showing the state it set",
                () -> Boolean.valueOf(!before).equals(auxChecked(subitems, child)), WAIT_MS);
        bot.cTabItem(GALLERY_TAB).activate();
        waitUntil("the gallery must show the state set in the subitems tab",
                () -> Boolean.valueOf(!before).equals(galleryChecked(gallery, relation.childRow())), WAIT_MS);
        LOGGER.info("T172 related items: the check box of {} in the subitems tab of {} set it {} in the results"
                + " table (row {}) and in the gallery; checked items {} -> {}", child, relation.parent(),
                !before ? "checked" : "unchecked", relation.childRow(), totalBefore, totalAfter);

        // the second click, with the gallery shown, puts the state back
        clickCheckBox(subitems, child);
        waitUntil("a second click must put the state back", () -> bookmarks.isChecked(child) == before, WAIT_MS);
        assertEquals("the count of checked items must go back", totalBefore, bookmarks.getTotalChecked());
        String counterBefore = counterOf(totalBefore);
        waitUntil("the box of the search bar must count '" + counterBefore + "' again (T185)",
                () -> counterBefore.equals(checkAllBoxText()), WAIT_MS);
        LOGGER.info("T185 TB-15: the box of the search bar followed the check box of the subitems tab: '{}' -> '{}'"
                + " -> '{}'", counterBefore, counterAfter, counterBefore);
        waitUntil("the gallery must show the state put back",
                () -> Boolean.valueOf(before).equals(galleryChecked(gallery, relation.childRow())), WAIT_MS);
        bot.cTabItem(RESULTS_TAB).activate();
        waitUntil("the results table must show the state put back",
                () -> tableChecked(table, relation.childRow()) == before, WAIT_MS);
    }

    /**
     * The other way round: the check column of the results table, with the
     * parent highlighted, shows in the subitems tab; the check keys of the
     * gallery, with the child highlighted, show in the parent tab.
     */
    @Test
    public void aCheckInTheTableOrTheGalleryShowsInTheRelatedItems() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Gallery gallery = showGallery(table.rowCount());
        bot.cTabItem(RESULTS_TAB).activate();
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        ItemId child = relation.child();
        ItemId parent = relation.parent();
        boolean before = remember(child);
        remember(parent);

        // the check column of the results table
        clickCheckBox(table, relation.childRow());
        waitUntil("the check column must set " + child, () -> bookmarks.isChecked(child) == !before, WAIT_MS);
        waitUntil("the subitems tab must show the state set in the results table",
                () -> Boolean.valueOf(!before).equals(auxChecked(subitems, child)), WAIT_MS);
        clickCheckBox(table, relation.childRow());
        waitUntil("the check column must put the state back", () -> bookmarks.isChecked(child) == before, WAIT_MS);
        waitUntil("the subitems tab must show the state put back",
                () -> Boolean.valueOf(before).equals(auxChecked(subitems, child)), WAIT_MS);

        // the check keys of the gallery, the child highlighted: its parent is the row of the parent tab
        Table parents = auxTable(PARENT_TAB);
        assertNotNull("the related items part must show its parent tab", parents);
        highlight(table, relation.childRow());
        waitUntil("the parent tab must list the parent of " + child, () -> auxRow(parents, parent) >= 0, WAIT_MS);
        bot.cTabItem(GALLERY_TAB).activate();
        waitUntil("the gallery must follow the highlighted row",
                () -> Arrays.equals(new int[] { relation.childRow() }, selectedCells(gallery)), WAIT_MS);
        pressKey(gallery, (char) 0x10, 'p', SWT.MOD1);
        waitUntil("Ctrl+P in the gallery must check the cell and its parent",
                () -> bookmarks.isChecked(child) && bookmarks.isChecked(parent), WAIT_MS);
        waitUntil("the parent tab must show the parent checked",
                () -> Boolean.TRUE.equals(auxChecked(parents, parent)), WAIT_MS);
        pressKey(gallery, (char) 0, 'p', SWT.ALT);
        waitUntil("Alt+P in the gallery must uncheck the cell and its parent",
                () -> !bookmarks.isChecked(child) && !bookmarks.isChecked(parent), WAIT_MS);
        waitUntil("the parent tab must show the parent unchecked",
                () -> Boolean.FALSE.equals(auxChecked(parents, parent)), WAIT_MS);
        LOGGER.info("T172 related items: the check column of the results table set {} in the subitems tab of {},"
                + " and Ctrl+P/Alt+P in the gallery set {} in the parent tab of {}", child, parent, parent, child);
        bot.cTabItem(RESULTS_TAB).activate();
    }

    /**
     * TA-01, TA-02 and TA-04 (task T151): with a parent highlighted, then one
     * of its subitems, each tab of the related items lists the rows of its
     * legacy table ({@link #assertTheTabsListTheLegacyRows}). The case has no
     * references: the two reference tabs stay empty, as the legacy queries
     * find them.
     */
    @Test
    public void eachTabListsTheRowsOfItsLegacyTableForAParentAndItsSubitem() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        IPEDMultiSource source = sessions.getSession().getSource();

        // the parent is highlighted
        assertTheTabsListTheLegacyRows(source, relation.parent());
        highlight(table, relation.childRow());
        assertTheTabsListTheLegacyRows(source, relation.child());
    }

    /**
     * Task T234 (inventory TA-01..TA-04): the related items part made after an
     * item was highlighted lists that item in its five tabs, with the rows and
     * titles of the legacy tables, without another selection, as the legacy
     * tables, which exist from the start of the UI and list each item selected,
     * shown or not ({@code FileProcessor.java:187-198}). e4 gives a part the
     * selection of the moment before it makes its controls, and then only each
     * change of it. The part goes out of the rendering
     * ({@code MPart.setToBeRendered(false)}, which disposes it, as
     * {@code TriageExportTest.createTheSearchBarAnew} does with the search
     * bar), with the Hits part shown in its stack; a parent with subitems is
     * highlighted; the part comes back ({@code setToBeRendered(true)}: e4 makes
     * it at once) and is shown. Without the fix its tabs stay empty.
     */
    @Test
    public void aPartMadeAfterAnItemWasHighlightedListsItsRelatedItems() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        IPEDMultiSource source = sessions.getSession().getSource();
        // the subitem highlighted: the parent is a selection that comes while the part is gone
        highlight(table, relation.childRow());
        Object partBefore = auxPartObject();
        assertNotNull("the related items part is made", partBefore);

        showPart(ViewerPipelineTest.HITS_PART_ID);
        renderAuxPart(false);
        try {
            assertNull("the related items part out of the rendering is disposed", auxPartObject());
            highlight(table, relation.parentRow());
        } finally {
            renderAuxPart(true);
        }
        Object partAfter = auxPartObject();
        assertNotNull("e4 makes the related items part put back", partAfter);
        assertNotSame("the related items part is made anew", partBefore, partAfter);

        int[] counts = assertTheTabsListTheLegacyRows(source, relation.parent());
        assertTrue("the parent has subitems", counts[SUBITEMS_TAB] > 0);
        LOGGER.info("T234 TA-01..TA-04: the related items part made after {} was highlighted listed its five tabs"
                + " ({}) without another selection", relation.parent(), Arrays.toString(counts));
    }

    /**
     * Task T234: the same for a part e4 has not made yet, as at a start with
     * the Hits tab in front of the bottom stack (left so at the previous exit):
     * e4 makes the parts of a stack when they are first shown
     * ({@code LazyStackRenderer}). The part is left waiting to be shown
     * ({@link #leaveTheAuxPartWaitingToBeShown}) and a parent with subitems is
     * highlighted; bringing its tab to the front makes it, and it lists the
     * parent. Without the fix its tabs stay empty.
     */
    @Test
    public void aPartMadeByItsTabListsTheItemHighlightedBefore() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        IPEDMultiSource source = sessions.getSession().getSource();
        highlight(table, relation.childRow());

        leaveTheAuxPartWaitingToBeShown();
        highlight(table, relation.parentRow());
        assertNull("a highlight does not make the related items part", auxPartObject());
        // auxTable brings its tab to the front
        int[] counts = assertTheTabsListTheLegacyRows(source, relation.parent());
        assertTrue("the parent has subitems", counts[SUBITEMS_TAB] > 0);
        LOGGER.info("T234 TA-01..TA-04: the related items part made by its tab after {} was highlighted listed {}"
                + " without another selection", relation.parent(), Arrays.toString(counts));
    }

    /**
     * Task T234: the same in "Restore layout" (the menu of the results table)
     * done with an item highlighted before the part was made: the part is left
     * waiting to be shown ({@link #leaveTheAuxPartWaitingToBeShown}) and a
     * subitem is highlighted; "Restore layout" shows the default part of each
     * stack, the related items in the bottom one ({@code LayoutReset}), which
     * makes it, and it lists the subitem. Without the fix its tabs stay empty.
     */
    @Test
    public void aPartMadeByRestoreLayoutListsTheItemHighlightedBefore() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        IPEDMultiSource source = sessions.getSession().getSource();

        leaveTheAuxPartWaitingToBeShown();
        highlight(table, relation.childRow());
        assertNull("a highlight does not make the related items part", auxPartObject());
        bot.cTabItem(RESULTS_TAB).activate();
        table.contextMenu().menu(legacy("MenuClass.LayoutAppearance")).menu(legacy("MenuClass.ResetLayout")).click();
        waitUntil("'Restore layout' must make the related items part", () -> auxPartObject() != null, WAIT_MS);
        int[] counts = assertTheTabsListTheLegacyRows(source, relation.child());
        LOGGER.info("T234 TA-01..TA-04: the related items part made by 'Restore layout' after {} was highlighted"
                + " listed {} without another selection", relation.child(), Arrays.toString(counts));
    }

    /**
     * Task T256 (inventory TA-01..TA-04 and TA-06): the related items part made
     * while the shared selection is one it does not take lists the item the
     * results table highlighted last, as the legacy tables, which list only the
     * items of the results table ({@code ResultTableListener.java:146}) and keep
     * them while the viewers show another item ({@code MenuListener.java:488},
     * the chat of "Go to chat"). With the part out of the rendering, as in
     * {@link #aPartMadeAfterAnItemWasHighlightedListsItsRelatedItems}, a parent
     * with subitems is highlighted and one of these selections takes the place
     * of its item as the shared one; the part comes back and lists the parent in
     * its five tabs:
     * <ul>
     * <li>no selection;</li>
     * <li>an item chosen in the tabs of the part itself;</li>
     * <li>the chat of "Go to chat": an item with the origin the action gives it
     * (the action itself, over a case with chats, in {@code GoToChatTest}).</li>
     * </ul>
     * Without the fix its tabs stay empty. The other item is a subitem of the
     * parent, whose own related items are others.
     */
    @Test
    public void aPartMadeAfterGoToChatListsTheItemHighlightedBefore() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        IPEDMultiSource source = sessions.getSession().getSource();
        ItemId other = relation.child();

        Map<String, SelectionContext> notTaken = new LinkedHashMap<>();
        notTaken.put("no selection", null);
        notTaken.put("an item of the related items", new SelectionContext(other, List.of(other), AUX_PART_ID));
        notTaken.put("the chat of 'Go to chat'",
                new SelectionContext(other, List.of(other), GO_TO_CHAT_ORIGIN));
        for (Map.Entry<String, SelectionContext> shared : notTaken.entrySet()) {
            // the subitem highlighted: the parent is a selection that comes while the part is gone
            highlight(table, relation.childRow());
            showPart(ViewerPipelineTest.HITS_PART_ID);
            renderAuxPart(false);
            try {
                assertNull("the related items part out of the rendering is disposed", auxPartObject());
                highlight(table, relation.parentRow());
                share(shared.getValue());
            } finally {
                renderAuxPart(true);
            }
            assertNotNull("e4 makes the related items part put back", auxPartObject());
            assertSame("the shared selection is the one the part does not take", shared.getValue(),
                    sharedSelection());
            int[] counts = assertTheTabsListTheLegacyRows(source, relation.parent());
            assertTrue("the parent has subitems", counts[SUBITEMS_TAB] > 0);
            LOGGER.info("T256 TA-01..TA-04: the related items part made with {} as the shared selection, after {}"
                    + " was highlighted, listed it in its five tabs ({})", shared.getKey(), relation.parent(),
                    Arrays.toString(counts));
        }
    }

    /**
     * Task T256, after a case switch: the related items part made in the next
     * case lists nothing before an item is highlighted there. The last selection
     * of the results views is one of the closed case, and its item ids name
     * other items in the next one; the link of the views holds it weakly, so the
     * test keeps it reachable, as anything that still held it would. The part
     * goes out of the rendering with a parent highlighted, the case is closed
     * and opened again, and the part comes back with its five tabs empty.
     */
    @Test
    public void aPartMadeInTheNextCaseListsNothingOfTheClosedCase() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        SelectionContext ofTheClosedCase = sharedSelection();
        assertEquals("the parent is the highlighted item", relation.parent(), ofTheClosedCase.activeItem());

        showPart(ViewerPipelineTest.HITS_PART_ID);
        renderAuxPart(false);
        try {
            SearchBarDriver.reopenCase(mainBot(), OPEN_TIMEOUT_MS, files::restore);
        } finally {
            renderAuxPart(true);
        }
        assertNull("no item is highlighted in the case opened again", sharedSelection());
        assertNotNull("e4 makes the related items part put back", auxPartObject());
        assertNotNull("the related items part must show its tables", auxTable(SUBITEMS_TAB));
        waitUntil("a refresh of the part made must end", () -> !refreshRunning(), WAIT_MS);
        assertEquals("the part made in the case opened again lists nothing of the closed one", List.of(),
                tabsWithRows());
        Reference.reachabilityFence(ofTheClosedCase);
        LOGGER.info("T256: the related items part made after the case was closed with {} highlighted and opened"
                + " again has its five tabs empty", relation.parent());
    }

    /**
     * Task T258 (inventory TA-01..TA-04; the rule of the closed session, section
     * 15 of {@code iped-rcp/CLAUDE.md}): the case closed under a refresh of the
     * related items ends it as a cancellation. Two items are highlighted right
     * before the close, and the refresh of each waits, at its first read of the
     * session, until the case is closed ({@link SessionAtTheClose}): the first
     * one already has the session and reads its closed index (the
     * {@code AlreadyClosedException} of Lucene), the second one finds no session.
     * The close empties the tabs, and both refreshes end after it with the
     * status of a cancellation, a line at the debug level each, no warning in the
     * log of the part, and the tabs as the close left them. The bookmark files
     * the close saves are put back, and the case is opened again.
     */
    @Test
    public void aRefreshUnderWayWhenTheCaseClosesEndsAsACancellation() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        Table subitems = auxTable(SUBITEMS_TAB);
        assertNotNull("the related items part must show its tables", subitems);
        Relation relation = aChildListedUnderItsParent(table, subitems);
        waitUntil("the refresh of the parent must end", () -> !refreshRunning(), WAIT_MS);
        List<Path> casePaths = sessions.getCasePaths();
        SessionAtTheClose session = new SessionAtTheClose(sessions);
        try (UiLogCapture log = UiLogCapture.start(AuxTablesPart.class, "DEBUG");
                RefreshResults ended = new RefreshResults()) {
            readSessionThrough(session.manager());
            try {
                highlight(table, relation.childRow());
                waitUntil("the refresh of the subitem must read the session", () -> session.waiting() == 1,
                        WAIT_MS);
                highlight(table, relation.parentRow());
                waitUntil("the refresh of the parent must read the session", () -> session.waiting() == 2,
                        WAIT_MS);
                assertTrue("the tabs still list the parent before the close: " + tabsWithRows(),
                        auxRow(subitems, relation.child()) >= 0);

                sessions.close();
                waitUntil("the close must empty the tabs", () -> tabsWithRows().isEmpty(), WAIT_MS);
                assertEquals("both refreshes are still under way", List.of(), ended.severities());
                session.closed();
                waitUntil("both refreshes must end", () -> ended.severities().size() == 2, WAIT_MS);
            } finally {
                session.closed();
                readSessionThrough(null);
            }

            String logged = log.text();
            assertEquals("no line of the related items at the warning level:\n" + logged, List.of(),
                    log.recordsAt("WARN"));
            assertEquals("no line of the related items at the error level:\n" + logged, List.of(),
                    log.recordsAt("ERROR"));
            assertEquals("both refreshes end as a cancellation", List.of(IStatus.CANCEL, IStatus.CANCEL),
                    ended.severities());
            List<String> canceled = log.recordsAt("DEBUG").stream()
                    .filter(line -> line.contains("Aux tables refresh canceled")).toList();
            assertEquals("a line at the debug level for each refresh:\n" + logged, 2, canceled.size());
            assertTrue("one refresh reads the closed index:\n" + logged,
                    canceled.stream().anyMatch(line -> line.contains("AlreadyClosedException")));
            assertTrue("the other one finds no session:\n" + logged,
                    canceled.stream().anyMatch(line -> line.contains("SessionClosedException")));
            assertEquals("the refreshes leave the tabs as the close left them", List.of(), tabsWithRows());
            // the line names no log level: the digests of the UI log count the levels
            LOGGER.info("T258: the case closed under the refreshes of {} and {}: both ended as a cancellation, one"
                    + " on the closed index and one without a session, and the tabs stayed as the close left them",
                    relation.child(), relation.parent());
        } finally {
            if (!sessions.isOpen()) {
                // the tests after this one need the case, with its bookmark files as they were
                files.restore();
                SearchBarDriver.openCase(mainBot(), casePaths, OPEN_TIMEOUT_MS);
            }
        }
    }

    /**
     * Task T258: the rule of the closed session hides no other failure. With the
     * case open, the refresh of an item the case does not have still leaves a
     * warning in the log, with its cause, and the tabs as they were. Only the
     * part gets that item, so the viewers keep theirs.
     */
    @Test
    public void aRefreshThatFailsWithTheCaseOpenStillLeavesAWarning() throws Exception {
        assertNotNull("the related items part must show its tables", auxTable(SUBITEMS_TAB));
        AuxTablesPart part = (AuxTablesPart) auxPartObject();
        waitUntil("the refresh of an earlier selection must end", () -> !refreshRunning(), WAIT_MS);
        List<String> before = tabsWithRows();
        ItemId unknown = new ItemId(sessions.getSession().getSource().getAtomicSources().get(0).getSourceId(),
                Integer.MAX_VALUE);
        try (UiLogCapture log = UiLogCapture.start(AuxTablesPart.class, "DEBUG");
                RefreshResults ended = new RefreshResults()) {
            UIThreadRunnable.syncExec((VoidResult) () -> part.onSelectionChanged(
                    new SelectionContext(unknown, List.of(unknown), HtmlViewerTest.RESULTS_PART_ID)));
            waitUntil("the refresh must end", () -> ended.severities().size() == 1, WAIT_MS);
            String logged = log.text();
            List<String> warnings = log.recordsAt("WARN");
            assertEquals("one line at the warning level:\n" + logged, 1, warnings.size());
            assertTrue("it names the failure and its cause:\n" + logged,
                    warnings.get(0).contains("Aux tables refresh failed")
                            && warnings.get(0).contains(ArrayIndexOutOfBoundsException.class.getName()));
            assertFalse("it is no cancellation:\n" + logged, logged.contains("canceled"));
        }
        assertEquals("the tabs stay as they were", before, tabsWithRows());
    }

    /**
     * TA-03 (task T151): with an item that has duplicates highlighted, the
     * duplicates tab lists them sorted by path, as the legacy table, and the
     * other tabs list the rows of their legacy tables.
     */
    @Test
    public void theDuplicatesTabListsTheRowsOfTheLegacyTableByPath() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", SEARCH_TIMEOUT_MS);
        assumeTrue("the case needs items", table.rowCount() > 0);
        IPEDMultiSource source = sessions.getSession().getSource();
        ResultSet current = searchService.getCurrent();
        int row = aRowWithDuplicates(current, source);
        assumeTrue("the case needs a listed item with duplicates", row >= 0);
        IItemId itemId = current.result().getItem(row);
        ItemId item = new ItemId(itemId.getSourceId(), itemId.getId());
        assertNotNull("the related items part must show its tables", auxTable(DUPLICATES_TAB));

        highlight(table, row);
        int[] counts = assertTheTabsListTheLegacyRows(source, item);
        assertTrue("the item must have duplicates", counts[DUPLICATES_TAB] > 0);
    }

    /**
     * TA-04 and KB-05 (task T151): the case has no references, so there the
     * tabs of the references and the check keys Ctrl/Alt+F and Ctrl/Alt+D list
     * and check nothing, as the legacy ones. The queries they share
     * ({@code RelatedItemsQueries.referencing} and {@code referencedBy}) are
     * the legacy ones ({@code ReferencingTableModel.createQuery} and
     * {@code ReferencedByTableModel.createQuery}, copied in
     * {@link LegacyRelatedQueries}) for a document with every kind of
     * reference, under each media type that picks the field of its shared
     * hashes. For a document without references the RCP has no query, and the
     * legacy one (its clause "not the item itself" alone) lists nothing.
     */
    @Test
    public void theReferenceQueriesAreTheLegacyOnesForEveryKindOfReference() throws Exception {
        IPEDMultiSource source = sessions.getSession().getSource();
        String[] mediaTypes = { KnownMetParser.EMULE_KNOWN_MET_MIME_TYPE,
                KnownMetParser.EMULE_KNOWN_MET_LEGACY_MIME_TYPE, AresParser.ARES_MIME_TYPE,
                ShareazaLibraryDatParser.LIBRARY_DAT_MIME_TYPE, "text/plain" };
        for (String mediaType : mediaTypes) {
            Document doc = aDocumentWithEveryReference(mediaType);
            Query legacyReferencing = LegacyRelatedQueries.referencing(source, doc);
            assertEquals("the references of a document of " + mediaType, legacyReferencing,
                    RelatedItemsQueries.referencing(source, doc));
            Query legacyReferencedBy = LegacyRelatedQueries.referencedBy(source, doc);
            assertEquals("the items that reference a document of " + mediaType, legacyReferencedBy,
                    RelatedItemsQueries.referencedBy(source, doc));
            LOGGER.info("T151 reference queries of a document of {}: {} and {}, as the legacy models", mediaType,
                    legacyReferencing, legacyReferencedBy);
        }

        Document plain = new Document();
        plain.add(new StoredField(BasicProps.ID, "1"));
        assertNull("no references: no query", RelatedItemsQueries.referencing(source, plain));
        assertNull("no items that reference it: no query", RelatedItemsQueries.referencedBy(source, plain));
        assertTrue("no references: the legacy table lists nothing", LegacyRelatedQueries
                .list(source, LegacyRelatedQueries.referencing(source, plain), BasicProps.NAME).isEmpty());
        assertTrue("no items that reference it: the legacy table lists nothing", LegacyRelatedQueries
                .list(source, LegacyRelatedQueries.referencedBy(source, plain), BasicProps.NAME).isEmpty());
    }

    /**
     * A document of {@code mediaType} with every field the queries of the
     * references read: linked items, shared hashes (one of them blank), jump
     * targets and the file id of an UFED item, its hashes, its track id, the
     * application ids of a jump list and its UFED id.
     */
    private static Document aDocumentWithEveryReference(String mediaType) {
        Document doc = new Document();
        doc.add(new StoredField(BasicProps.ID, "1"));
        doc.add(new StoredField(BasicProps.CONTENTTYPE, mediaType));
        doc.add(new StoredField(ExtraProperties.LINKED_ITEMS, BasicProps.HASH + ":0123456789abcdef0123456789abcdef"));
        doc.add(new StoredField(ExtraProperties.LINKED_ITEMS, BasicProps.NAME + ":\"t151 linked\""));
        doc.add(new StoredField(ExtraProperties.SHARED_HASHES, "fedcba9876543210fedcba9876543210"));
        doc.add(new StoredField(ExtraProperties.SHARED_HASHES, " "));
        doc.add(new StoredField(ExtraProperties.SHARED_HASHES, "00112233445566778899aabbccddeeff"));
        doc.add(new StoredField(ExtraProperties.UFED_JUMP_TARGETS, "t151-target-1"));
        doc.add(new StoredField(ExtraProperties.UFED_JUMP_TARGETS, "t151-target-2"));
        doc.add(new StoredField(ExtraProperties.UFED_FILE_ID, "t151-file"));
        doc.add(new StoredField(HashTask.HASH.MD5.toString(), "0123456789abcdef0123456789abcdef"));
        doc.add(new StoredField(HashTask.HASH.SHA1.toString(), "0123456789abcdef0123456789abcdef01234567"));
        doc.add(new StoredField(HashTask.HASH.SHA256.toString(),
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"));
        doc.add(new StoredField(HashTask.HASH.EDONKEY.toString(), "fedcba9876543210fedcba9876543210"));
        doc.add(new StoredField(BasicProps.TRACK_ID, "t151track"));
        doc.add(new StoredField(JumpListTask.JUMPLIST_PROGRAM_APP_IDS, "t151app1"));
        doc.add(new StoredField(JumpListTask.JUMPLIST_PROGRAM_APP_IDS, "t151app2"));
        doc.add(new StoredField(ExtraProperties.UFED_ID, "t151-ufed"));
        return doc;
    }

    /**
     * Waits until each tab of the related items lists, for the highlighted
     * {@code item}, the rows of its legacy table model
     * ({@link LegacyRelatedQueries}) in the order of the legacy table
     * ({@code BaseTableModel.listItems}: sorted by name, the duplicates by
     * path, the query not rewritten), the first {@value #MAX_AUX_ROWS} of
     * them (DV-03), counted by the legacy row counter, under the title the
     * legacy model writes ({@code onListItemsResultsComplete}, only when
     * there are rows).
     *
     * @return the rows of the legacy table of each tab
     */
    private int[] assertTheTabsListTheLegacyRows(IPEDMultiSource source, ItemId item) throws IOException {
        List<List<ItemId>> rows = legacyRows(source, item);
        int[] counts = new int[TAB_TITLES.length];
        for (int tab = 0; tab < TAB_TITLES.length; tab++) {
            List<ItemId> legacy = rows.get(tab);
            List<ItemId> expected = legacy.stream().limit(MAX_AUX_ROWS).toList();
            String title = legacyTitle(tab, legacy.size());
            Table aux = auxTable(tab);
            assertNotNull("the related items part must show the tab " + title, aux);
            int shown = tab;
            waitUntil("the tab " + title + " of " + item + " must list the " + expected.size()
                    + " rows of the legacy table, in its order",
                    () -> expected.equals(auxItems(aux)) && title.equals(auxTitle(shown)), WAIT_MS);
            assertEquals("the legacy row counter of the tab " + title, counter(expected.size()), auxCounter(aux));
            counts[tab] = legacy.size();
        }
        LOGGER.info("T151 related items of {}: subitems, parent, duplicates, referencing and referenced-by list {}"
                + " rows, as the legacy tables, in their order and under their titles", item, Arrays.toString(counts));
        return counts;
    }

    /**
     * The rows the legacy tables list for {@code item}, one list for each tab
     * of the related items, in the order of the tabs
     * ({@link LegacyRelatedQueries}); also for the case with chats of
     * {@code GoToChatTest}.
     */
    static List<List<ItemId>> legacyRows(IPEDMultiSource source, ItemId item) throws IOException {
        Document doc = source.getReader()
                .document(source.getLuceneId(new iped.engine.data.ItemId(item.sourceId(), item.id())));
        Query[] queries = { LegacyRelatedQueries.subitems(doc), LegacyRelatedQueries.parent(doc),
                LegacyRelatedQueries.duplicates(doc), LegacyRelatedQueries.referencing(source, doc),
                LegacyRelatedQueries.referencedBy(source, doc) };
        List<List<ItemId>> rows = new ArrayList<>(queries.length);
        for (int tab = 0; tab < queries.length; tab++) {
            rows.add(LegacyRelatedQueries.list(source, queries[tab], TAB_SORTS[tab]).stream()
                    .map(id -> new ItemId(id.getSourceId(), id.getId())).toList());
        }
        return rows;
    }

    /**
     * The title the legacy model of {@code tab} writes for {@code total} rows;
     * without rows the title the legacy table listener writes when an item is
     * highlighted, shown without the leading space of the catalog.
     */
    private static String legacyTitle(int tab, int total) {
        String base = Messages.getString(TAB_TITLES[tab]);
        if (total == 0 || tab == PARENT_TAB) {
            return base.trim();
        }
        return switch (tab) {
            case SUBITEMS_TAB -> LocalizedFormat.format(total) + base;
            case DUPLICATES_TAB -> total + base;
            default -> base + " " + total;
        };
    }

    /**
     * A row of {@code current} whose item has duplicates, or -1: the items of
     * the hashes several documents share, in the order of the terms, the
     * first {@value #HASHES_TRIED} hashes tried.
     */
    private static int aRowWithDuplicates(ResultSet current, IPEDMultiSource source) throws IOException {
        Terms terms = MultiTerms.getTerms(source.getReader(), BasicProps.HASH);
        if (terms == null) {
            return -1;
        }
        TermsEnum hashes = terms.iterator();
        int tried = 0;
        for (BytesRef hash = hashes.next(); hash != null && tried < HASHES_TRIED; hash = hashes.next()) {
            if (hashes.docFreq() < 2) {
                continue;
            }
            tried++;
            TopDocs docs = source.getSearcher()
                    .search(new TermQuery(new Term(BasicProps.HASH, BytesRef.deepCopyOf(hash))), 2);
            for (ScoreDoc doc : docs.scoreDocs) {
                IItemId itemId = source.getItemId(doc.doc);
                int row = rowOf(current, new ItemId(itemId.getSourceId(), itemId.getId()));
                Query duplicates = row < 0 ? null
                        : LegacyRelatedQueries.duplicates(source.getReader().document(doc.doc));
                if (!LegacyRelatedQueries.checkedWith(source, duplicates).isEmpty()) {
                    return row;
                }
            }
        }
        return -1;
    }

    /**
     * An item of the results table whose parent is a row of it too, with the
     * parent highlighted and the item listed in the subitems tab. The rows are
     * in the engine order, so the item is the first child of its parent there.
     */
    private Relation aChildListedUnderItsParent(SWTBotTable table, Table subitems)
            throws IOException, InterruptedException {
        ResultSet current = searchService.getCurrent();
        IPEDMultiSource source = sessions.getSession().getSource();
        Set<ItemId> tried = new HashSet<>();
        int rows = Math.min(current.size(), ROWS_SEARCHED);
        for (int row = 0; row < rows && tried.size() < PARENTS_TRIED; row++) {
            IItemId itemId = current.result().getItem(row);
            String parentId = source.getReader()
                    .document(source.getLuceneId(itemId), Set.of(BasicProps.PARENTID)).get(BasicProps.PARENTID);
            if (parentId == null) {
                continue;
            }
            ItemId child = new ItemId(itemId.getSourceId(), itemId.getId());
            ItemId parent = new ItemId(itemId.getSourceId(), Integer.parseInt(parentId));
            int parentRow = rowOf(current, parent);
            if (parentRow < 0 || !tried.add(parent)) {
                continue;
            }
            highlight(table, parentRow);
            if (waitFor(() -> auxRow(subitems, child) >= 0, LIST_TIMEOUT_MS)) {
                return new Relation(child, row, parent, parentRow);
            }
            LOGGER.info("The subitems tab of {} did not list {}; trying another parent", parent, child);
        }
        assumeTrue("the case needs an item listed in the subitems tab of its parent", false);
        return null;
    }

    /** Records the checked state of an item the test may change, to put it back after the test. */
    private boolean remember(ItemId item) {
        boolean checked = bookmarks.isChecked(item);
        checkedBefore.putIfAbsent(item, checked);
        return checked;
    }

    private static int rowOf(ResultSet resultSet, ItemId item) {
        for (int row = 0; row < resultSet.size(); row++) {
            IItemId itemId = resultSet.result().getItem(row);
            if (itemId.getSourceId() == item.sourceId() && itemId.getId() == item.id()) {
                return row;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // the related items

    /** The table of a tab of the related items, the part shown and the tab brought to the front. */
    private Table auxTable(int tab) {
        return UIThreadRunnable.syncExec((Result<Table>) () -> {
            EPartService parts = partService();
            parts.showPart(AUX_PART_ID, PartState.VISIBLE);
            MPart part = parts.findPart(AUX_PART_ID);
            CTabFolder folder = part != null && part.getWidget() instanceof Control control
                    ? descendant(control, CTabFolder.class)
                    : null;
            if (folder == null || folder.getItemCount() <= tab) {
                return null;
            }
            if (auxFolder != folder) {
                // the first folder seen gives the tab to put back; a part made
                // anew by the test (T234) has a folder of its own
                if (auxTabBefore < 0) {
                    auxTabBefore = folder.getSelectionIndex();
                }
                auxFolder = folder;
            }
            folder.setSelection(tab);
            return folder.getItem(tab).getControl() instanceof Table table ? table : null;
        });
    }

    /** The object e4 made for the part of the related items, or {@code null} while it has none. */
    private static Object auxPartObject() {
        return UIThreadRunnable.syncExec((Result<Object>) () -> {
            MPart part = partService().findPart(AUX_PART_ID);
            assertNotNull("the part of the related items", part);
            return part.getObject();
        });
    }

    /** Shows the part {@code id} in its stack, without activating it. */
    private static void showPart(String id) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(id, PartState.VISIBLE));
    }

    /** Takes the part of the related items out of the rendering (e4 disposes it), or puts it back (e4 makes it). */
    private static void renderAuxPart(boolean rendered) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().findPart(AUX_PART_ID).setToBeRendered(rendered));
    }

    /**
     * Leaves the part of the related items as e4 leaves a part of a stack it
     * has not shown yet (task T234): in its stack, at its place behind the
     * Hits part shown there, with its tab and without its object. The part
     * goes out of the rendering (e4 disposes it), comes back to be rendered in
     * a stack outside the window, where nothing is rendered, and goes back to
     * its place, where e4 makes only its tab: a part added to a rendered stack
     * is made only when it is the part shown or already has its widgets.
     */
    private static void leaveTheAuxPartWaitingToBeShown() {
        showPart(ViewerPipelineTest.HITS_PART_ID);
        UIThreadRunnable.syncExec((VoidResult) () -> {
            MPart part = partService().findPart(AUX_PART_ID);
            MElementContainer<MUIElement> stack = part.getParent();
            int index = stack.getChildren().indexOf(part);
            MPartStack aside = window().getContext().get(EModelService.class).createModelElement(MPartStack.class);
            try {
                part.setToBeRendered(false);
                aside.getChildren().add(part);
                part.setToBeRendered(true);
            } finally {
                if (part.getParent() != stack) {
                    stack.getChildren().add(Math.min(index, stack.getChildren().size()), part);
                }
                part.setToBeRendered(true);
            }
        });
        assertNull("the part of the related items waits to be shown, without its object", auxPartObject());
        boolean tab = UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            MPart part = partService().findPart(AUX_PART_ID);
            return part.getWidget() == null && part.getParent() != null
                    && part.getParent().getSelectedElement() != part && part.isToBeRendered();
        });
        assertTrue("the part of the related items is back in its stack, behind the Hits part", tab);
    }

    /** The row of {@code item} in a table of the related items, or -1. */
    private static int auxRow(Table table, ItemId item) {
        return UIThreadRunnable.syncExec((IntResult) () -> {
            TableItem row = auxItem(table, item);
            return row == null ? -1 : table.indexOf(row);
        });
    }

    /** The check box of the row of {@code item} in a table of the related items; {@code null} without the row. */
    private static Boolean auxChecked(Table table, ItemId item) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            TableItem row = auxItem(table, item);
            return row == null ? null : row.getChecked();
        });
    }

    /** UI thread: the row of {@code item} in a table of the related items, or {@code null}. */
    private static TableItem auxItem(Table table, ItemId item) {
        if (table.isDisposed()) {
            return null;
        }
        for (TableItem row : table.getItems()) {
            if (item.equals(row.getData())) {
                return row;
            }
        }
        return null;
    }

    /** A click on the check box of the row of {@code item} in a table of the related items. */
    private static void clickCheckBox(Table table, ItemId item) {
        boolean clicked = UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            TableItem row = auxItem(table, item);
            if (row == null) {
                return false;
            }
            flip(table, row);
            return true;
        });
        assertTrue("the related items must list " + item, clicked);
    }

    /** The items a table of the related items lists, in order. */
    static List<ItemId> auxItems(Table table) {
        return UIThreadRunnable.syncExec((Result<List<ItemId>>) () -> {
            List<ItemId> items = new ArrayList<>();
            if (!table.isDisposed()) {
                for (TableItem row : table.getItems()) {
                    items.add(row.getData() instanceof ItemId item ? item : null);
                }
            }
            return items;
        });
    }

    /** The texts of the row counter of a table of the related items. */
    private static List<String> auxCounter(Table table) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> texts = new ArrayList<>();
            for (TableItem row : table.getItems()) {
                texts.add(row.getText(0));
            }
            return texts;
        });
    }

    /** The legacy row counter of {@code rows} rows: "1", "2", ... without separators. */
    private static List<String> counter(int rows) {
        List<String> texts = new ArrayList<>(rows);
        for (int i = 1; i <= rows; i++) {
            texts.add(String.valueOf(i));
        }
        return texts;
    }

    /**
     * The tabs of the related items (the ones of the folder {@link #auxTable}
     * found last) that list rows or whose title has a count, as "title: rows".
     */
    private List<String> tabsWithRows() {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> listed = new ArrayList<>();
            for (int tab = 0; tab < TAB_TITLES.length; tab++) {
                CTabItem item = auxFolder.getItem(tab);
                int rows = ((Table) item.getControl()).getItemCount();
                if (rows > 0 || !legacyTitle(tab, 0).equals(item.getText())) {
                    listed.add(item.getText() + ": " + rows);
                }
            }
            return listed;
        });
    }

    /**
     * The related items part reads the session through {@code manager}, set in
     * the context of the part (e4 injects it again), or, for {@code null},
     * through the session service again.
     */
    private static void readSessionThrough(ICaseSessionManager manager) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            IEclipseContext context = partService().findPart(AUX_PART_ID).getContext();
            if (manager == null) {
                context.remove(ICaseSessionManager.class);
            } else {
                context.set(ICaseSessionManager.class, manager);
            }
        });
    }

    /**
     * The session manager of the related items part while the case closes under
     * two of its refreshes (task T258). The first read of the session of each
     * refresh, off the UI thread, waits for {@link #closed}. The first refresh
     * then gets the session there was before the close, as one that had read it
     * already; the second one gets what the session service gives after the
     * close, as one that starts only then. Every other read and every other
     * method go to the session service.
     */
    private static final class SessionAtTheClose {

        private final ICaseSessionManager service;
        private final CountDownLatch closed = new CountDownLatch(1);
        private final AtomicInteger waiting = new AtomicInteger();

        SessionAtTheClose(ICaseSessionManager service) {
            this.service = service;
        }

        /** The refreshes that read the session so far and wait. */
        int waiting() {
            return waiting.get();
        }

        /** The case is closed: the refreshes go on. */
        void closed() {
            closed.countDown();
        }

        ICaseSessionManager manager() {
            return (ICaseSessionManager) Proxy.newProxyInstance(ICaseSessionManager.class.getClassLoader(),
                    new Class<?>[] { ICaseSessionManager.class }, (proxy, method, args) -> {
                        if ("getSession".equals(method.getName()) && method.getParameterCount() == 0) {
                            return session();
                        }
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "equals" -> proxy == args[0];
                                case "hashCode" -> System.identityHashCode(proxy);
                                default -> "the session manager of T258";
                            };
                        }
                        try {
                            return method.invoke(service, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }

        private CaseSession session() throws InterruptedException {
            CaseSession now = service.getSession();
            if (Display.getCurrent() != null || closed.getCount() == 0) {
                return now;
            }
            int refresh = waiting.incrementAndGet();
            if (!closed.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("the test did not close the case");
            }
            return refresh == 1 ? now : service.getSession();
        }
    }

    /** The status each refresh of the related items ends with, from its creation to its close. */
    private static final class RefreshResults extends JobChangeAdapter implements AutoCloseable {

        private final List<Integer> severities = new CopyOnWriteArrayList<>();

        RefreshResults() {
            Job.getJobManager().addJobChangeListener(this);
        }

        @Override
        public void done(IJobChangeEvent event) {
            if (REFRESH_JOB.equals(event.getJob().getName())) {
                severities.add(event.getResult().getSeverity());
            }
        }

        /** The severities of the refreshes ended so far, in the order they ended. */
        List<Integer> severities() {
            return List.copyOf(severities);
        }

        @Override
        public void close() {
            Job.getJobManager().removeJobChangeListener(this);
        }
    }

    /** Whether a refresh of the related items waits to run or runs. */
    private static boolean refreshRunning() {
        for (Job job : Job.getJobManager().find(null)) {
            if (REFRESH_JOB.equals(job.getName())) {
                return true;
            }
        }
        return false;
    }

    /** The title of a tab of the related items. */
    private String auxTitle(int tab) {
        return UIThreadRunnable.syncExec((Result<String>) () -> auxFolder == null || auxFolder.isDisposed() ? null
                : auxFolder.getItem(tab).getText());
    }

    // ------------------------------------------------------------------
    // the results table

    /** A click on the check box of a row of the results table. */
    private static void clickCheckBox(SWTBotTable table, int row) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            TableItem item = table.widget.getItem(row);
            item.getText(0); // fills a row the table cleared (virtual table)
            flip(table.widget, item);
        });
    }

    /** UI thread: the box of {@code item} flipped, then the selection event of a click on it. */
    private static void flip(Table table, TableItem item) {
        item.setChecked(!item.getChecked());
        Event event = new Event();
        event.item = item;
        event.detail = SWT.CHECK;
        table.notifyListeners(SWT.Selection, event);
    }

    /** The check box of a row of the results table, the row filled when read (virtual table). */
    private static boolean tableChecked(SWTBotTable table, int row) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            TableItem item = table.widget.getItem(row);
            item.getText(0); // fills a row the table cleared
            return item.getChecked();
        });
    }

    /** Highlights one row as a click does: the row selected, then one selection event. */
    private static void highlight(SWTBotTable table, int row) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            table.widget.setSelection(row);
            Event event = new Event();
            event.item = table.widget.getItem(row);
            table.widget.notifyListeners(SWT.Selection, event);
        });
    }

    // ------------------------------------------------------------------
    // the gallery

    /** Shows the gallery tab and waits until it lists {@code rows} cells. */
    private Gallery showGallery(int rows) {
        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(mainShell()));
        assertNotNull("the gallery part must publish its widget id", gallery);
        waitUntil("the gallery must list the " + rows + " rows of the table", () -> galleryRows(gallery) == rows,
                SEARCH_TIMEOUT_MS);
        return gallery;
    }

    private static int galleryRows(Gallery gallery) {
        return UIThreadRunnable.syncExec((IntResult) () -> gallery.isDisposed() || gallery.getItemCount() == 0 ? -1
                : gallery.getItem(0).getItemCount());
    }

    private static int[] selectedCells(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            GalleryItem[] selection = gallery.getSelection();
            return Arrays.stream(selection).map(item -> item.getData(ROW_KEY)).filter(Integer.class::isInstance)
                    .mapToInt(Integer.class::cast).sorted().toArray();
        });
    }

    /**
     * Whether the check box of the gallery cell of {@code row} shows the check
     * mark, read from the screen with the cell scrolled into view and painted
     * anew: the inside of the box, off its frame, has the pixels of the mark
     * or only the background of the box. {@code null} while the gallery is
     * hidden or the box is not wholly shown.
     */
    private static Boolean galleryChecked(Gallery gallery, int row) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            if (gallery.isDisposed() || !gallery.isVisible() || gallery.getItemCount() == 0
                    || gallery.getItem(0).getItemCount() <= row) {
                return null;
            }
            GalleryItem cell = gallery.getItem(0).getItem(row);
            gallery.showItem(cell);
            gallery.redraw();
            gallery.update();
            Rectangle bounds = cell.getBounds();
            Rectangle inside = new Rectangle(bounds.x + BOX_INSET + 2, bounds.y + BOX_INSET + 2, BOX_SIZE - 4,
                    BOX_SIZE - 4);
            if (!gallery.getClientArea().intersection(inside).equals(inside)) {
                return null;
            }
            RGB background = gallery.getDisplay().getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB();
            GC gc = new GC(gallery);
            Image shot = new Image(gallery.getDisplay(), inside.width, inside.height);
            try {
                gc.copyArea(shot, inside.x, inside.y);
                ImageData data = shot.getImageData();
                int marks = 0;
                for (int y = 0; y < data.height; y++) {
                    for (int x = 0; x < data.width; x++) {
                        RGB color = data.palette.getRGB(data.getPixel(x, y));
                        if (Math.abs(color.red - background.red) >= MARK_CONTRAST
                                || Math.abs(color.green - background.green) >= MARK_CONTRAST
                                || Math.abs(color.blue - background.blue) >= MARK_CONTRAST) {
                            marks++;
                        }
                    }
                }
                return marks >= MIN_MARK_PIXELS;
            } finally {
                shot.dispose();
                gc.dispose();
            }
        });
    }

    private static void pressKey(Gallery gallery, char character, int keyCode, int stateMask) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Event event = new Event();
            event.character = character;
            event.keyCode = keyCode;
            event.stateMask = stateMask;
            event.doit = true;
            gallery.notifyListeners(SWT.KeyDown, event);
        });
    }

    /**
     * The text the "check/uncheck all" box of the search bar shows for
     * {@code checked} items of the open case (task T185), in the localized
     * format of the UI thread.
     */
    private String counterOf(int checked) {
        int total = sessions.getSession().getSource().getTotalItems();
        return UIThreadRunnable.syncExec((Result<String>) () -> new CheckedCount(checked, total).text());
    }

    /** The text of the "check/uncheck all" box of the search bar (task T185), or {@code null}. */
    private static String checkAllBoxText() {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            Control box = findById(mainShell(), SearchBarPart.CHECK_ALL_WIDGET_ID);
            return box instanceof org.eclipse.swt.widgets.Button button ? button.getText() : null;
        });
    }

    /** UI thread: the control under {@code parent} with the SWTBot id {@code id}, or {@code null}. */
    private static Control findById(Composite parent, String id) {
        if (parent == null) {
            return null;
        }
        for (Control child : parent.getChildren()) {
            if (id.equals(child.getData(SWTBOT_KEY))) {
                return child;
            }
            if (child instanceof Composite composite) {
                Control nested = findById(composite, id);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static Gallery findGallery(Composite parent) {
        if (parent == null) {
            return null;
        }
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery gallery && FiltersGalleryTest.GALLERY_ID.equals(child.getData(SWTBOT_KEY))) {
                return gallery;
            }
            if (child instanceof Composite composite) {
                Gallery nested = findGallery(composite);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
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

    private static SWTBot mainBot() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) AuxTablesTest::mainShell);
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell).bot();
    }

    /** The shared selection, which drives the viewers and the related items, or {@code null}. */
    private static SelectionContext sharedSelection() {
        return UIThreadRunnable.syncExec((Result<SelectionContext>) () -> (SelectionContext) application()
                .getContext().get(UiEventTopics.SELECTION_KEY));
    }

    /** Makes {@code selection} ({@code null}: none) the shared selection, as a part or an action does. */
    private static void share(SelectionContext selection) {
        UIThreadRunnable.syncExec((VoidResult) () -> application().getContext().set(UiEventTopics.SELECTION_KEY,
                selection));
    }

    /** UI thread: the application of the workbench. */
    private static MApplication application() {
        return window().getContext().get(MApplication.class);
    }

    /** UI thread: the part service of the main window. */
    private static EPartService partService() {
        return window().getContext().get(EPartService.class);
    }

    /** UI thread: the model of the main window. */
    private static MWindow window() {
        Shell shell = mainShell();
        if (shell == null) {
            throw new IllegalStateException("the main window must be open");
        }
        return (MWindow) shell.getData("modelElement");
    }

    /** A legacy text of the desktop catalog, formatted as the legacy formats it. */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    /** UI thread: {@code control} or the first control under it of {@code type}, or {@code null}. */
    static <T extends Control> T descendant(Control control, Class<T> type) {
        if (type.isInstance(control)) {
            return type.cast(control);
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                T found = descendant(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean waitFor(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                return false;
            }
            Thread.sleep(100);
        }
        return true;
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
        BundleContext context = FrameworkUtil.getBundle(AuxTablesTest.class).getBundleContext();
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
