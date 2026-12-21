package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PrimitiveIterator;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.BytesRef;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCanvas;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRadio;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.data.IItemId;
import iped.engine.data.Bookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.lucene.DocValuesUtil;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkDuplicates;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.RelatedItemsQueries;
import iped.rcp.views.bookmarks.BookmarkColorGrid;
import iped.rcp.views.bookmarks.BookmarkDataset;
import iped.rcp.views.bookmarks.BookmarkEditDialog;
import iped.rcp.views.bookmarks.BookmarkFileActions;
import iped.rcp.views.bookmarks.BookmarkIconRaster;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;
import iped.utils.LocalizedFormat;

/**
 * SWTBot test of the bookmark actions of task T153 (1/2) in the results
 * views:
 * <ul>
 * <li>the "advanced check" submenu of the context menu (inventory TB-09;
 * legacy {@code MenuClass.java:79-126}): its eight items, with the keys of the
 * legacy accelerators, check or uncheck the highlighted item and its related
 * items exactly as Ctrl/Alt+R/P/F/D do;</li>
 * <li>"Save bookmarks" and "Load bookmarks" (BM-06; {@code :130-136}): the
 * bookmarks saved to a file come back from it, with the legacy messages, and a
 * file of another kind fails with the legacy error;</li>
 * <li>the dataset of the bookmark manager (BM-03): "Add" and "Remove" over the
 * checked items, with their duplicates (hash) or not, the warning without
 * checked items, the options kept for the process and used by the bookmark
 * keys;</li>
 * <li>"New" of the manager (BM-07): the initial color of the name, the
 * highlighted items added to the new bookmark, and the color set by "Edit"
 * remembered for the name.</li>
 * </ul>
 * The counts against the Swing manager are the parity harness
 * {@code BookmarkDatasetParityTest}. The file dialogs of the system are
 * replaced by {@link BookmarkFileActions#FILE_PROP}; the color memory is the
 * file of the {@code argLine} of this module
 * ({@link BookmarkService#COLOR_MEMO_FILE_PROP}), never {@code ~/.iped}. The
 * case is left as found: the test bookmarks are deleted, the checked items put
 * back and the bookmark files put back byte for byte
 * ({@link CaseBookmarkFiles}); the options of the manager go back to the
 * highlighted items without duplicates.
 */
public class BookmarkActionsTest {

    private static final String PREFIX = "T153 ";
    private static final String DATASET_BOOKMARK = PREFIX + "conjunto àç";
    private static final String FILE_BOOKMARK = PREFIX + "arquivo";
    private static final String NEW_BOOKMARK = PREFIX + "nova cor";

    /** The bookmark key of the test, Ctrl+Shift+F9 (as {@code QuickBookmarkKeysTest}). */
    private static final int KEY_MODIFIERS = SWT.CTRL | SWT.SHIFT;
    private static final int KEY_CODE = SWT.F9;
    private static final int KEY = KEY_MODIFIERS | KEY_CODE;

    private static final int FILE_COLOR = 0x3C9D4E;

    /** The pairs of "advanced check" (check, uncheck) and the letters of their keys. */
    private static final String[][] ADVANCED = {
            { "MenuClass.CheckHighlightedAndSubItems", "MenuClass.UncheckHighlightedAndSubItems" },
            { "MenuClass.CheckHighlightedAndParent", "MenuClass.UncheckHighlightedAndParent" },
            { "MenuClass.CheckHighlightedAndReferences", "MenuClass.UncheckHighlightedAndReferences" },
            { "MenuClass.CheckHighlightedAndReferencedBy", "MenuClass.UncheckHighlightedAndReferencedBy" } };
    private static final char[] LETTERS = { 'R', 'P', 'F', 'D' };

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    private static final long TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;

    private final SWTBot bot = MainWindow.bot();
    private ICaseSessionManager sessions;
    private BookmarkService bookmarks;
    private CaseBookmarkFiles files;
    private List<IItemId> checkedBefore;
    private Path folder;

    /**
     * Whether "Load bookmarks" ran: until the decision on proposal T179 the
     * engine leaves the session with loaded bookmarks bound to no case, so
     * the case is reopened at the end (review of the wave 3 integration).
     */
    private boolean loadedFromFile;

    @Before
    public void recordTheCase() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the bookmark action tests",
                caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        bookmarks = service(BookmarkService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        for (String name : bookmarks.getBookmarkNames()) {
            assumeTrue("the case already has a bookmark of the test: " + name, !name.startsWith(PREFIX));
        }
        assumeTrue("the case already has the key of the test", bookmarks.getBookmarkOfKey(KEY).isEmpty());
        checkedBefore = bookmarks.getCheckedItems();
        BookmarkDataset.reset();
        folder = Files.createTempDirectory("iped-rcp-t153-");
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        try {
            closeOpenDialogs();
            BookmarkDataset.reset();
            System.clearProperty(BookmarkFileActions.FILE_PROP);
            if (bookmarks != null && checkedBefore != null) {
                // the jobs of the actions end before the case is put back
                try {
                    waitUntil("the bookmark actions must end", () -> !actionsRunning());
                } catch (RuntimeException e) {
                    // a job that does not end: put back what can be put back
                }
                for (String name : bookmarks.getBookmarkNames()) {
                    if (name.startsWith(PREFIX)) {
                        bookmarks.deleteBookmark(name);
                    }
                }
                bookmarks.setCheckedEngine(bookmarks.getCheckedItems(), false);
                bookmarks.setCheckedEngine(checkedBefore, true);
            }
        } finally {
            try {
                if (files != null && loadedFromFile) {
                    // the close saves the loaded bookmarks, the files go back,
                    // and the reopened session loads them bound to the case
                    loadedFromFile = false;
                    boolean[] restored = { false };
                    try {
                        SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS, () -> {
                            files.restore();
                            restored[0] = true;
                        });
                    } finally {
                        if (!restored[0]) {
                            files.restore();
                        }
                    }
                } else if (files != null) {
                    files.restore();
                }
            } finally {
                deleteTree(folder);
                try {
                    bot.cTabItem(RESULTS_TAB).activate();
                } catch (RuntimeException e) {
                    // workbench in a bad state: the test already failed elsewhere
                }
            }
        }
    }

    /**
     * TB-09: the submenu lists the legacy items with the keys that do the
     * same, and each item checks or unchecks the highlighted item and its
     * related items as its key does.
     */
    @Test
    public void theAdvancedCheckItemsShowTheirKeysAndDoWhatTheKeysDo() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        int row = rowWithSubitems(5_000);
        assumeTrue("the case needs an item with subitems among the first rows", row >= 0);
        table.select(row);
        IItemId highlighted = engineItemOfRow(row);

        String advanced = legacy("MenuClass.CheckAdvanced");
        List<String> menu = describe(table.contextMenu());
        int at = menu.indexOf(advanced);
        assertTrue("the menu must have the advanced check submenu: " + menu, at >= 0);
        boolean mac = SWT.MOD1 == SWT.COMMAND;
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < ADVANCED.length; i++) {
            if (i > 0) {
                expected.add("  ----");
            }
            expected.add("  " + legacy(ADVANCED[i][0]) + "\t"
                    + (mac ? "⌘" : Messages.getString("RcpKey.Ctrl") + "+") + LETTERS[i]);
            expected.add("  " + legacy(ADVANCED[i][1]) + "\t"
                    + (mac ? "⌥" : Messages.getString("RcpKey.Alt") + "+") + LETTERS[i]);
        }
        assertEquals("the legacy items of the submenu, with their keys", expected,
                menu.subList(at + 1, at + 1 + expected.size()));
        assertTrue("the menu must have 'Load bookmarks': " + menu, menu.contains(legacy("MenuClass.LoadBookmarks")));
        assertTrue("the menu must have 'Save bookmarks': " + menu, menu.contains(legacy("MenuClass.SaveBookmarks")));

        bookmarks.setCheckedEngine(bookmarks.getCheckedItems(), false);
        for (int i = 0; i < ADVANCED.length; i++) {
            Set<IItemId> related = withRelated(highlighted, i);
            if (i == 0) {
                assertTrue("the item must have subitems", related.size() > 1);
            }
            String what = legacy(ADVANCED[i][0]);
            table.contextMenu().menu(advanced).menu(legacy(ADVANCED[i][0])).click();
            waitUntil("'" + what + "' must check the item and its related items: " + related,
                    () -> related.equals(new HashSet<>(bookmarks.getCheckedItems())));
            table.contextMenu().menu(advanced).menu(legacy(ADVANCED[i][1])).click();
            waitUntil("'" + legacy(ADVANCED[i][1]) + "' must uncheck them", () -> bookmarks.getTotalChecked() == 0);

            char key = Character.toLowerCase(LETTERS[i]);
            press(table.widget, SWT.MOD1, key);
            waitUntil("the key of '" + what + "' must check the same items",
                    () -> related.equals(new HashSet<>(bookmarks.getCheckedItems())));
            press(table.widget, SWT.ALT, key);
            waitUntil("Alt+" + LETTERS[i] + " must uncheck them", () -> bookmarks.getTotalChecked() == 0);
        }
    }

    /**
     * BM-06: "Save bookmarks" writes the bookmarks of the case to a file
     * (with the extension of the bookmark files), "Load bookmarks" brings them
     * back, and a file of another kind fails with the legacy error.
     */
    @Test
    public void theBookmarksSavedToAFileLoadBackAndAFileOfAnotherKindFails() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs three items", table.rowCount() >= 3);
        List<ItemId> members = List.of(itemOfRow(0), itemOfRow(1), itemOfRow(2));
        bookmarks.createBookmark(FILE_BOOKMARK);
        bookmarks.addToBookmark(FILE_BOOKMARK, members);
        bookmarks.setColor(FILE_BOOKMARK, FILE_COLOR);

        // a name without the extension gets it
        System.setProperty(BookmarkFileActions.FILE_PROP, folder.resolve("t153").toString());
        table.contextMenu().menu(legacy("MenuClass.SaveBookmarks")).click();
        expectMessage("BookmarksController.SaveSuccess");
        Path saved = folder.resolve("t153" + Bookmarks.EXT);
        assertTrue("the bookmarks must be saved to " + saved, Files.isRegularFile(saved) && Files.size(saved) > 0);

        bookmarks.deleteBookmark(FILE_BOOKMARK);
        System.setProperty(BookmarkFileActions.FILE_PROP, saved.toString());
        loadedFromFile = true;
        table.contextMenu().menu(legacy("MenuClass.LoadBookmarks")).click();
        expectMessage("BookmarksController.LoadSuccess");
        assertTrue("the loaded bookmarks must have the saved bookmark",
                bookmarks.getBookmarkNames().contains(FILE_BOOKMARK));
        assertEquals(members.size(), bookmarks.getBookmarkCount(FILE_BOOKMARK));
        assertEquals(Optional.of(FILE_COLOR), bookmarks.getColor(FILE_BOOKMARK));
        for (ItemId member : members) {
            assertTrue("the saved members come back", bookmarks.getBookmarksOf(member).contains(FILE_BOOKMARK));
        }

        Path garbage = folder.resolve("garbage" + Bookmarks.EXT);
        Files.write(garbage, "not a bookmark file".getBytes(StandardCharsets.UTF_8));
        System.setProperty(BookmarkFileActions.FILE_PROP, garbage.toString());
        table.contextMenu().menu(legacy("MenuClass.LoadBookmarks")).click();
        expectMessage("BookmarksController.LoadError");
        assertTrue("a failed load keeps the bookmarks", bookmarks.getBookmarkNames().contains(FILE_BOOKMARK));
        Files.delete(garbage); // a failed load leaves no handle open
    }

    /**
     * BM-03: with "checked items", "Add" and "Remove" act on the checked
     * items, and with "add duplicates" on their duplicates (hash) too; without
     * checked items the legacy warning; the options last for the process and
     * the bookmark keys use them.
     */
    @Test
    public void theManagerActsOnTheCheckedItemsAndTheirDuplicates() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs two items", table.rowCount() >= 2);
        List<IItemId> duplicated = itemsWithDuplicates(3);
        assumeTrue("the case needs items with duplicates", duplicated.size() == 3);
        bookmarks.setCheckedEngine(bookmarks.getCheckedItems(), false);
        bookmarks.setCheckedEngine(duplicated, true);
        bookmarks.createBookmark(DATASET_BOOKMARK);
        table.select(0);
        IItemId highlighted = engineItemOfRow(0);

        SWTBotShell manager = openManager(table);
        SWTBotRadio highlightedChoice = manager.bot().radioWithId(BookmarkManagerDialog.HIGHLIGHTED_WIDGET_ID);
        SWTBotRadio checkedChoice = manager.bot().radioWithId(BookmarkManagerDialog.CHECKED_WIDGET_ID);
        SWTBotCheckBox duplicates = manager.bot().checkBoxWithId(BookmarkManagerDialog.DUPLICATES_WIDGET_ID);
        assertTrue("a new manager acts on the highlighted items", highlightedChoice.isSelected());
        assertFalse(checkedChoice.isSelected());
        assertFalse("a new manager adds no duplicates", duplicates.isChecked());
        assertEquals(Messages.getString("BookmarksManager.Highlighted") + " (1)", highlightedChoice.getText());
        assertEquals(Messages.getString("BookmarksManager.Checked") + " (3)", checkedChoice.getText());

        SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        list.select(rowOf(list, DATASET_BOOKMARK));
        checkedChoice.click();
        assertTrue("the choice sets the dataset", BookmarkDataset.isChecked());
        manager.bot().button(Messages.getString("BookmarksManager.Add")).click();
        waitUntil("'Add' must add the three checked items", () -> members(DATASET_BOOKMARK).equals(
                new HashSet<>(duplicated)));
        if (!duplicated.contains(highlighted)) {
            assertFalse("not the highlighted item", members(DATASET_BOOKMARK).contains(highlighted));
        }
        // as in the legacy list, the bookmark stays selected for the next action
        waitUntil("the list must show the new count", () -> LocalizedFormat.format(duplicated.size())
                .equals(list.cell(rowOf(list, DATASET_BOOKMARK), 1)));
        assertEquals("the list keeps the selected bookmark", List.of(DATASET_BOOKMARK), selectedNames(list));

        duplicates.click();
        assertTrue("the option sets the duplicates", BookmarkDataset.isDuplicates());
        List<IItemId> withDuplicates = new ArrayList<>(duplicated);
        bookmarks.addDuplicates(withDuplicates, BookmarkDuplicates.NO_PROGRESS);
        assertTrue("the checked items have duplicates", withDuplicates.size() > duplicated.size());
        manager.bot().button(Messages.getString("BookmarksManager.Add")).click();
        waitUntil("'Add' must add the checked items and their duplicates",
                () -> members(DATASET_BOOKMARK).equals(new HashSet<>(withDuplicates)));
        manager.bot().button(Messages.getString("BookmarksManager.Remove")).click();
        waitUntil("'Remove' must remove the checked items and their duplicates",
                () -> bookmarks.getBookmarkCount(DATASET_BOOKMARK) == 0);

        // no checked items: the legacy warning, nothing changes
        bookmarks.setCheckedEngine(duplicated, false);
        manager.bot().button(Messages.getString("BookmarksManager.Add")).click();
        expectWarning("BookmarksManager.AlertNoCheckedtems");
        assertEquals(0, bookmarks.getBookmarkCount(DATASET_BOOKMARK));
        manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(manager), TIMEOUT_MS);

        // the options last for the process
        SWTBotShell again = openManager(table);
        assertTrue("the manager keeps the checked items",
                again.bot().radioWithId(BookmarkManagerDialog.CHECKED_WIDGET_ID).isSelected());
        assertTrue("the manager keeps the duplicates",
                again.bot().checkBoxWithId(BookmarkManagerDialog.DUPLICATES_WIDGET_ID).isChecked());
        again.bot().button(IDialogConstants.CLOSE_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(again), TIMEOUT_MS);

        // the bookmark keys act on the dataset of the manager
        IItemId first = duplicated.get(0);
        List<IItemId> firstWithDuplicates = new ArrayList<>(List.of(first));
        bookmarks.addDuplicates(firstWithDuplicates, BookmarkDuplicates.NO_PROGRESS);
        bookmarks.setCheckedEngine(List.of(first), true);
        bookmarks.setKey(DATASET_BOOKMARK, KEY);
        press(table.widget, KEY_MODIFIERS, KEY_CODE);
        waitUntil("the key must add the checked item and its duplicates",
                () -> members(DATASET_BOOKMARK).equals(new HashSet<>(firstWithDuplicates)));
        press(table.widget, KEY_MODIFIERS | SWT.ALT, KEY_CODE);
        waitUntil("Alt+key must remove them", () -> bookmarks.getBookmarkCount(DATASET_BOOKMARK) == 0);
        bookmarks.setCheckedEngine(List.of(first), false);
        pressAsync(table.widget, KEY_MODIFIERS, KEY_CODE);
        expectWarning("BookmarksManager.AlertNoCheckedtems");
        assertEquals(0, bookmarks.getBookmarkCount(DATASET_BOOKMARK));
        bookmarks.removeKey(DATASET_BOOKMARK);
    }

    /**
     * BM-07: "New" gives the bookmark the initial color of its name and adds
     * the highlighted items to it; "Edit" remembers the color it sets for the
     * name, which a new bookmark of that name gets.
     */
    @Test
    public void newGivesTheInitialColorAndEditRemembersTheColorOfTheName() throws Exception {
        String memoProperty = System.getProperty(BookmarkService.COLOR_MEMO_FILE_PROP);
        assumeTrue("the color memory of the tests must be set (argLine of the module)",
                memoProperty != null && !memoProperty.isBlank());
        Path memo = BookmarkService.colorMemoFile().toAbsolutePath().normalize();
        assertFalse("never the color memory of the user: " + memo,
                memo.startsWith(Path.of(System.getProperty("user.home"), ".iped").toAbsolutePath().normalize()));
        Files.deleteIfExists(memo);
        try {
            SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
            assumeTrue("the case needs two items", table.rowCount() >= 2);
            table.select(0, 1);
            Set<ItemId> highlighted = Set.of(itemOfRow(0), itemOfRow(1));
            int initial = bookmarks.initialColor(NEW_BOOKMARK);

            SWTBotShell manager = openManager(table);
            newBookmark(manager, NEW_BOOKMARK);
            waitUntil("'New' must create the bookmark", () -> bookmarks.getBookmarkNames().contains(NEW_BOOKMARK));
            assertEquals("the initial color of the name", Optional.of(initial), bookmarks.getColor(NEW_BOOKMARK));
            waitUntil("'New' must add the highlighted items", () -> bookmarks.getBookmarkCount(NEW_BOOKMARK) == 2);
            for (ItemId item : highlighted) {
                assertTrue("a highlighted item is in the new bookmark",
                        bookmarks.getBookmarksOf(item).contains(NEW_BOOKMARK));
            }
            assertFalse("the memory is written by 'Edit', not by 'New'", Files.exists(memo));

            // "Edit" sets another color and remembers it for the name
            SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
            list.select(rowOf(list, NEW_BOOKMARK));
            manager.bot().button(Messages.getString("BookmarksManager.Edit")).click();
            SWTBotShell edit = waitForShell(Messages.getString("BookmarksManager.Edit.Title"));
            SWTBotCanvas grid = edit.bot().canvasWithId(BookmarkEditDialog.GRID_WIDGET_ID);
            BookmarkColorGrid.Cell other = BookmarkColorGrid.of(initial).cells().stream()
                    .filter(cell -> cell.color() != initial).findFirst().orElseThrow();
            clickCell(grid, other);
            edit.bot().button(Messages.getString("Ok")).click();
            bot.waitUntil(Conditions.shellCloses(edit), TIMEOUT_MS);
            waitUntil("'Edit' must set the color", () -> Optional.of(other.color())
                    .equals(bookmarks.getColor(NEW_BOOKMARK)));
            assertTrue("'Edit' must write the color memory " + memo, Files.isRegularFile(memo));
            assertEquals("the remembered color is the initial color of the name, whatever its case", other.color(),
                    bookmarks.initialColor(NEW_BOOKMARK.toUpperCase()));
            manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(manager), TIMEOUT_MS);

            // a new bookmark of the name gets the remembered color
            bookmarks.deleteBookmark(NEW_BOOKMARK);
            String again = NEW_BOOKMARK.toUpperCase();
            SWTBotShell second = openManager(table);
            newBookmark(second, again);
            waitUntil("'New' must create the bookmark again", () -> bookmarks.getBookmarkNames().contains(again));
            assertEquals("the remembered color", Optional.of(other.color()), bookmarks.getColor(again));
            second.bot().button(IDialogConstants.CLOSE_LABEL).click();
            bot.waitUntil(Conditions.shellCloses(second), TIMEOUT_MS);
        } finally {
            Files.deleteIfExists(memo);
        }
    }

    // ------------------------------------------------------------------

    /** A legacy text of the desktop catalog, formatted as the legacy formats it. */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private SWTBotShell openManager(SWTBotTable results) {
        results.contextMenu().menu(Messages.getString("MenuClass.ManageBookmarks")).click();
        return waitForShell(Messages.getString("BookmarksManager.Title"));
    }

    /**
     * "New" of the manager: types the name in the name box above the list, as
     * in the legacy manager (task T151), and presses "New".
     */
    private void newBookmark(SWTBotShell manager, String name) {
        manager.bot().textWithId(BookmarkManagerDialog.NAME_WIDGET_ID).setText(name);
        manager.bot().button(Messages.getString("BookmarksManager.New")).click();
    }

    private SWTBotShell waitForShell(String title) {
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /**
     * Waits for the legacy message {@code key} (titled {@code key.Title}) of
     * the bookmark file actions and closes it.
     */
    private void expectMessage(String key) {
        String message = Messages.getString(key);
        SWTBotShell shell = waitForShell(Messages.getString(key + ".Title"));
        assertTrue("the message must say: " + message, hasLabel(shell, message));
        shell.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(shell), TIMEOUT_MS);
    }

    /** Waits for the warning {@code key} of the bookmark manager and closes it. */
    private void expectWarning(String key) {
        String message = Messages.getString(key);
        waitUntil("the warning must open: " + message, () -> warning() != null);
        SWTBotShell warning = warning();
        assertTrue("the warning must say: " + message, hasLabel(warning, message));
        warning.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(warning), TIMEOUT_MS);
    }

    /** The open warning of the bookmark manager, or {@code null}. */
    private SWTBotShell warning() {
        for (SWTBotShell shell : bot.shells()) {
            boolean match = UIThreadRunnable.syncExec((Result<Boolean>) () -> !shell.widget.isDisposed()
                    && shell.widget.isVisible()
                    && BookmarkDataset.ALERT_SHELL_ID.equals(shell.widget.getData(SWTBOT_KEY)));
            if (match) {
                return shell;
            }
        }
        return null;
    }

    /**
     * Closes the dialogs a failed step left open (messages, warnings, edit
     * dialogs, prompts, managers, the progress of the duplicates), the
     * innermost first, then activates the workbench window again: a window
     * closed under a modal dialog cannot give the activation back, and the
     * later tests find no widget of a workbench window that is not active.
     */
    private void closeOpenDialogs() {
        long deadline = System.currentTimeMillis() + 30_000;
        try {
            while (System.currentTimeMillis() < deadline) {
                Shell dialog = UIThreadRunnable.syncExec((Result<Shell>) BookmarkActionsTest::innermostDialog);
                if (dialog == null) {
                    break;
                }
                try {
                    new SWTBotShell(dialog).close();
                } catch (RuntimeException e) {
                    // already gone, or not closed yet: tried again
                }
            }
            UIThreadRunnable.syncExec((VoidResult) () -> {
                for (Shell shell : Display.getDefault().getShells()) {
                    if (!shell.isDisposed() && shell.getData("modelElement") instanceof MWindow) {
                        shell.forceActive();
                        return;
                    }
                }
            });
        } catch (RuntimeException e) {
            // the workbench is gone
        }
    }

    /** UI thread: the visible shell, not a workbench window, with the most parent shells, or {@code null}. */
    private static Shell innermostDialog() {
        Shell innermost = null;
        int innermostDepth = -1;
        for (Shell shell : Display.getDefault().getShells()) {
            if (shell.isDisposed() || !shell.isVisible() || shell.getData("modelElement") instanceof MWindow) {
                continue;
            }
            int depth = 0;
            for (Composite parent = shell.getParent(); parent != null; parent = parent.getParent()) {
                depth++;
            }
            if (depth > innermostDepth) {
                innermost = shell;
                innermostDepth = depth;
            }
        }
        return innermost;
    }

    /** Whether a bookmark action job ("App.Wait") is waiting or running. */
    private static boolean actionsRunning() {
        String name = Messages.getString("App.Wait");
        return Stream.of(org.eclipse.core.runtime.jobs.Job.getJobManager().find(null))
                .anyMatch(job -> name.equals(job.getName()));
    }

    /** The items of a menu as shown: the text (with the key), submenus indented, separators as "----". */
    private static List<String> describe(SWTBotRootMenu menu) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> lines = new ArrayList<>();
            describe(menu.widget, "", lines);
            return lines;
        });
    }

    private static void describe(Menu menu, String indent, List<String> lines) {
        for (MenuItem item : menu.getItems()) {
            lines.add(indent + ((item.getStyle() & SWT.SEPARATOR) != 0 ? "----" : item.getText()));
            if (item.getMenu() != null) {
                describe(item.getMenu(), indent + "  ", lines);
            }
        }
    }

    /** Sends a key to a widget of the workbench window (no modal dialog follows). */
    private static void press(Control control, int stateMask, int keyCode) {
        UIThreadRunnable.syncExec((VoidResult) () -> control.notifyListeners(SWT.KeyDown, keyEvent(stateMask, keyCode)));
    }

    /** Sends a key asynchronously: it may open a modal warning. */
    private static void pressAsync(Control control, int stateMask, int keyCode) {
        UIThreadRunnable.asyncExec(control.getDisplay(),
                (VoidResult) () -> control.notifyListeners(SWT.KeyDown, keyEvent(stateMask, keyCode)));
    }

    private static Event keyEvent(int stateMask, int keyCode) {
        Event event = new Event();
        event.keyCode = keyCode;
        event.stateMask = stateMask;
        event.character = (char) 0;
        event.doit = true;
        return event;
    }

    /** A click in the middle of a cell of the grid of the edit dialog. */
    private static void clickCell(SWTBotCanvas grid, BookmarkColorGrid.Cell cell) {
        Rectangle bounds = new Rectangle(BookmarkEditDialog.INSET + cell.column() * BookmarkEditDialog.PITCH,
                BookmarkEditDialog.INSET + cell.row() * BookmarkEditDialog.PITCH, BookmarkIconRaster.CHOICE,
                BookmarkIconRaster.CHOICE);
        grid.click(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2);
    }

    private static boolean hasLabel(SWTBotShell shell, String text) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> hasLabel(shell.widget, text));
    }

    private static boolean hasLabel(Composite parent, String text) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Label label && text.equals(label.getText())) {
                return true;
            }
            if (child instanceof Composite composite && hasLabel(composite, text)) {
                return true;
            }
        }
        return false;
    }

    /** The bookmarks selected in the list of the manager, in list order. */
    private static List<String> selectedNames(SWTBotTable list) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> names = new ArrayList<>();
            for (TableItem item : list.widget.getSelection()) {
                names.add((String) item.getData());
            }
            return names;
        });
    }

    /** Row of a bookmark in the list of the manager (the row keeps the name as data). */
    private static int rowOf(SWTBotTable list, String name) {
        int row = UIThreadRunnable.syncExec((IntResult) () -> {
            TableItem[] items = list.widget.getItems();
            for (int i = 0; i < items.length; i++) {
                if (name.equals(items[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
        assertTrue("the manager must list " + name, row >= 0);
        return row;
    }

    private IPEDMultiSource source() {
        return sessions.getSession().getSource();
    }

    private static IItemId engineItemOfRow(int row) {
        return service(SearchService.class).getCurrent().result().getItem(row);
    }

    private static ItemId itemOfRow(int row) {
        IItemId itemId = engineItemOfRow(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    /** The first of {@code limit} rows of the result whose item has subitems, or -1. */
    private int rowWithSubitems(int limit) throws IOException {
        IPEDMultiSource source = source();
        var result = service(SearchService.class).getCurrent().result();
        for (int row = 0; row < Math.min(limit, result.getLength()); row++) {
            IItemId itemId = result.getItem(row);
            Document doc = source.getReader().document(source.getLuceneId(itemId), Set.of(BasicProps.HASCHILD));
            if (Boolean.parseBoolean(doc.get(BasicProps.HASCHILD)) && withRelated(itemId, 0).size() > 1) {
                return row;
            }
        }
        return -1;
    }

    /**
     * The item and its related items of the kind of the pair {@code pair} of
     * "advanced check": the queries of {@code CheckActions.checkWithRelated}
     * (subitems, parent, referencing, referenced by).
     */
    private Set<IItemId> withRelated(IItemId itemId, int pair) throws IOException {
        IPEDMultiSource source = source();
        Document doc = source.getReader().document(source.getLuceneId(itemId));
        Query query = switch (pair) {
            case 0 -> RelatedItemsQueries.subitems(source, doc);
            case 1 -> RelatedItemsQueries.parent(source, doc);
            case 2 -> RelatedItemsQueries.referencing(source, doc);
            default -> RelatedItemsQueries.referencedBy(source, doc);
        };
        Set<IItemId> items = new HashSet<>(List.of(itemId));
        if (query != null) {
            IPEDSearcher searcher = new IPEDSearcher(source, query);
            searcher.setRewritequery(false);
            MultiSearchResult result = searcher.multiSearch();
            for (int i = 0; i < result.getLength(); i++) {
                items.add(result.getItem(i));
            }
        }
        return items;
    }

    /**
     * {@code count} items, in index order, each with a hash that other items
     * have (not empty, not of empty data).
     */
    private List<IItemId> itemsWithDuplicates(int count) throws Exception {
        IPEDMultiSource source = source();
        SortedDocValues values = source.getLeafReader().getSortedDocValues(BasicProps.HASH);
        if (values == null) {
            return List.of();
        }
        Set<Integer> excluded = new HashSet<>();
        excluded.add(values.lookupTerm(new BytesRef("")));
        HexFormat hex = HexFormat.of().withUpperCase();
        for (String algorithm : List.of("MD5", "SHA-1", "SHA-256")) {
            excluded.add(values.lookupTerm(
                    new BytesRef(hex.formatHex(MessageDigest.getInstance(algorithm).digest(new byte[0])))));
        }
        Map<Integer, Integer> firstDoc = new HashMap<>();
        Set<Integer> taken = new HashSet<>();
        List<IItemId> items = new ArrayList<>();
        for (PrimitiveIterator.OfInt docs = source.getLuceneIdStream().iterator(); docs.hasNext()
                && items.size() < count;) {
            int doc = docs.nextInt();
            int ord = DocValuesUtil.getOrd(values, doc);
            if (ord < 0 || excluded.contains(ord)) {
                continue;
            }
            Integer first = firstDoc.putIfAbsent(ord, doc);
            if (first != null && taken.add(ord)) {
                items.add(source.getItemId(first));
            }
        }
        items.sort(Comparator.comparingInt(source::getLuceneId));
        return items;
    }

    /** The members of a bookmark. */
    private Set<IItemId> members(String name) {
        Set<IItemId> members = new HashSet<>();
        for (ItemId item : bookmarks.getBookmarkItems(name)) {
            members.add(new iped.engine.data.ItemId(item.sourceId(), item.id()));
        }
        return members;
    }

    private void waitUntil(String message, BooleanSupplier condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return message;
            }
        }, TIMEOUT_MS);
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(BookmarkActionsTest.class).getBundleContext();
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
