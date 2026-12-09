package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.IntResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.data.IItemId;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.bookmarks.BookmarkDataset;
import iped.rcp.views.bookmarks.BookmarkEditDialog;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;
import iped.rcp.views.handlers.ManageBookmarksHandler;
import iped.utils.LocalizedFormat;

/**
 * SWTBot test of the bookmark manager of task T151 (inventory BM-01 and
 * BM-02), against the legacy {@code BookmarksManager.actionPerformed} and
 * {@code valueChanged} ({@code BookmarksManager.java:426-525,586-597}):
 * <ul>
 * <li>"New" reads the name box and the comment box: a name no bookmark has,
 * trimmed, creates the bookmark with the trimmed comment and the initial color
 * of the name, selects it and adds the highlighted items to it; the name of a
 * bookmark in another case creates nothing, selects that bookmark, shows it in
 * the boxes and adds the highlighted items to it; a blank name only clears the
 * selection;</li>
 * <li>"Edit" renames through the edit dialog: the name of another bookmark,
 * in another case, only gives the legacy warning; a new name, or a change of
 * case alone, renames, the bookmark keeping its items, comment and color; the
 * list, listed again, has no selection and the boxes are empty, as the legacy
 * list after {@code updateList(old, new)};</li>
 * <li>"Delete" asks the legacy question: "No" keeps the bookmarks, "Yes"
 * deletes every selected bookmark;</li>
 * <li>the boxes show the name and the comment of the first selected bookmark
 * of the list, and "Update" saves the comment box, as typed, as the comment
 * of the selected bookmark;</li>
 * <li>"Edit", "Update" and "Delete" without a selected bookmark, and "Edit"
 * and "Update" with more than one, give the legacy warnings;</li>
 * <li>a double click on a bookmark, the only one selected, opens "Edit" on it,
 * and with two selected does nothing (task T188, inventory BM-09;
 * {@code BookmarksManager.java:231-240}).</li>
 * </ul>
 * The color of a bookmark ("Edit", BM-02) has its evidence in
 * {@code TableIconsTest.theGalleryAndTheBookmarkManagerShowTheBookmarkIcons}
 * (task T171) and
 * {@code BookmarkActionsTest.newGivesTheInitialColorAndEditRemembersTheColorOfTheName}
 * (task T153). The case is left as found: the test bookmarks are deleted and
 * the bookmark files put back byte for byte ({@link CaseBookmarkFiles}); the
 * color memory that "New" reads is the file of the {@code argLine} of this
 * module ({@link BookmarkService#COLOR_MEMO_FILE_PROP}), never
 * {@code ~/.iped}.
 */
public class BookmarkManagerTest {

    private static final String PREFIX = "T151 ";
    private static final String FIRST = PREFIX + "gerenciador àç";
    private static final String OTHER = PREFIX + "outro";
    private static final String RENAMED = PREFIX + "renomeado";
    private static final String COMMENT = "comentário do teste";
    private static final String OTHER_COMMENT = "outro comentário";
    /** A comment typed with spaces around it: "Update" keeps them, as the legacy does. */
    private static final String TYPED_COMMENT = "  comentário novo àç  ";
    /** A color out of the palette: "Edit" keeps it unless another cell is clicked. */
    private static final int COLOR = 0x3C9D4E;

    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    private static final long TIMEOUT_MS = 120_000;

    private final SWTBot bot = new SWTBot();
    private ICaseSessionManager sessions;
    private BookmarkService bookmarks;
    private CaseBookmarkFiles files;

    @Before
    public void recordTheCase() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the bookmark manager tests",
                caseDir != null && !caseDir.isBlank());
        String memoProperty = System.getProperty(BookmarkService.COLOR_MEMO_FILE_PROP);
        assumeTrue("the color memory of the tests must be set (argLine of the module)",
                memoProperty != null && !memoProperty.isBlank());
        Path memo = BookmarkService.colorMemoFile().toAbsolutePath().normalize();
        assertFalse("never the color memory of the user: " + memo,
                memo.startsWith(Path.of(System.getProperty("user.home"), ".iped").toAbsolutePath().normalize()));
        sessions = service(ICaseSessionManager.class);
        bookmarks = service(BookmarkService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        for (String name : bookmarks.getBookmarkNames()) {
            assumeTrue("the case already has a bookmark of the test: " + name,
                    !name.regionMatches(true, 0, PREFIX, 0, PREFIX.length()));
        }
        BookmarkDataset.reset();
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        try {
            closeOpenDialogs();
            BookmarkDataset.reset();
            if (bookmarks != null) {
                // the jobs of the actions end before the case is put back
                try {
                    waitUntil("the bookmark actions must end", () -> !actionsRunning());
                } catch (RuntimeException e) {
                    // a job that does not end: put back what can be put back
                }
                for (String name : testBookmarks()) {
                    bookmarks.deleteBookmark(name);
                }
            }
        } finally {
            if (files != null) {
                files.restore();
            }
        }
    }

    /**
     * BM-01 (gap (ii) found by lane B of wave 3, note of T153): "New" saves
     * the trimmed comment with the new bookmark, which gets the initial color
     * of its name and the highlighted items; the name of that bookmark in
     * another case adds the highlighted items to it and creates nothing; a
     * blank name only clears the selection.
     */
    @Test
    public void newSavesTheCommentAndAddsTheHighlightedItemsToTheBookmarkOfTheNameWhateverItsCase()
            throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs four items", table.rowCount() >= 4);
        table.select(0, 1);
        Set<ItemId> firstItems = Set.of(itemOfRow(0), itemOfRow(1));
        int initial = bookmarks.initialColor(FIRST);

        SWTBotShell manager = openManager(table);
        SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        SWTBotText name = manager.bot().textWithId(BookmarkManagerDialog.NAME_WIDGET_ID);
        SWTBotText comment = manager.bot().textWithId(BookmarkManagerDialog.COMMENT_WIDGET_ID);
        name.setText("  " + FIRST + " ");
        comment.setText(" " + COMMENT + "  ");
        manager.bot().button(Messages.getString("BookmarksManager.New")).click();
        waitUntil("'New' must create the bookmark", () -> bookmarks.getBookmarkNames().contains(FIRST));
        assertEquals("the trimmed comment of the comment box", Optional.of(COMMENT), bookmarks.getComment(FIRST));
        assertEquals("the initial color of the name", Optional.of(initial), bookmarks.getColor(FIRST));
        waitUntil("'New' must add the two highlighted items", () -> bookmarks.getBookmarkCount(FIRST) == 2);
        assertEquals("the highlighted items are the members", firstItems, members(FIRST));
        waitForTheRow(list, FIRST, 2, COMMENT);
        assertEquals("the new bookmark is selected", List.of(FIRST), selectedNames(list));
        assertBoxes(name, comment, FIRST, COMMENT);
        close(manager);

        // the name in another case: the bookmark of the name gets the highlighted items
        table.select(2, 3);
        Set<ItemId> allItems = new HashSet<>(firstItems);
        allItems.add(itemOfRow(2));
        allItems.add(itemOfRow(3));
        List<String> namesBefore = bookmarks.getBookmarkNames();
        SWTBotShell again = openManager(table);
        SWTBotTable againList = again.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        SWTBotText againName = again.bot().textWithId(BookmarkManagerDialog.NAME_WIDGET_ID);
        SWTBotText againComment = again.bot().textWithId(BookmarkManagerDialog.COMMENT_WIDGET_ID);
        againName.setText(FIRST.toUpperCase(Locale.ROOT));
        againComment.setText(OTHER_COMMENT);
        again.bot().button(Messages.getString("BookmarksManager.New")).click();
        waitUntil("'New' must add the highlighted items to the bookmark of the name",
                () -> bookmarks.getBookmarkCount(FIRST) == 4);
        assertEquals("the members of the bookmark of the name", allItems, members(FIRST));
        assertEquals("a name in another case creates no bookmark", namesBefore, bookmarks.getBookmarkNames());
        assertEquals("the comment of the bookmark of the name stays", Optional.of(COMMENT),
                bookmarks.getComment(FIRST));
        assertEquals("the bookmark of the name is selected", List.of(FIRST), selectedNames(againList));
        assertBoxes(againName, againComment, FIRST, COMMENT);
        waitForTheRow(againList, FIRST, 4, COMMENT);

        // a blank name creates nothing and only clears the selection
        againName.setText("   ");
        again.bot().button(Messages.getString("BookmarksManager.New")).click();
        waitUntil("a blank name must clear the selection", () -> selectedNames(againList).isEmpty());
        assertBoxes(againName, againComment, "", "");
        waitUntil("the bookmark actions must end", () -> !actionsRunning());
        assertEquals("a blank name creates no bookmark", namesBefore, bookmarks.getBookmarkNames());
        assertEquals("a blank name adds nothing", 4, bookmarks.getBookmarkCount(FIRST));
        close(again);
    }

    /**
     * BM-01: "Edit" renames, unless another bookmark has the name, case
     * ignored; a change of case alone renames; "Delete" asks first and
     * deletes every selected bookmark; the legacy warnings without a selected
     * bookmark and with more than one.
     */
    @Test
    public void editRenamesUnlessTheNameIsTakenAndDeleteAsksFirst() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs an item", table.rowCount() >= 1);
        ItemId item = itemOfRow(0);
        bookmarks.createBookmark(FIRST);
        bookmarks.setComment(FIRST, COMMENT);
        bookmarks.setColor(FIRST, COLOR);
        bookmarks.addToBookmark(FIRST, List.of(item));
        bookmarks.createBookmark(OTHER);

        SWTBotShell manager = openManager(table);
        SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        SWTBotText name = manager.bot().textWithId(BookmarkManagerDialog.NAME_WIDGET_ID);
        SWTBotText comment = manager.bot().textWithId(BookmarkManagerDialog.COMMENT_WIDGET_ID);
        String managerTitle = Messages.getString("BookmarksManager.Title");

        // the legacy warnings: no bookmark selected, more than one for "Edit"
        list.unselect();
        manager.bot().button(Messages.getString("BookmarksManager.Edit")).click();
        answer(manager, managerTitle, "BookmarksManager.AlertNoSelectedBookmarks", IDialogConstants.OK_LABEL);
        manager.bot().button(Messages.getString("BookmarksManager.Delete")).click();
        answer(manager, managerTitle, "BookmarksManager.AlertNoSelectedBookmarks", IDialogConstants.OK_LABEL);
        list.select(rowOf(list, FIRST), rowOf(list, OTHER));
        manager.bot().button(Messages.getString("BookmarksManager.Edit")).click();
        answer(manager, managerTitle, "BookmarksManager.AlertMultipleSelectedBookmarks", IDialogConstants.OK_LABEL);

        // the name of another bookmark, in another case, only warns
        list.select(rowOf(list, FIRST));
        SWTBotShell taken = openEdit(manager);
        taken.bot().textWithId(BookmarkEditDialog.NAME_WIDGET_ID).setText(OTHER.toUpperCase(Locale.ROOT));
        taken.bot().button(Messages.getString("Ok")).click();
        bot.waitUntil(Conditions.shellCloses(taken), TIMEOUT_MS);
        answer(manager, managerTitle, "BookmarksManager.AlreadyExists", IDialogConstants.OK_LABEL);
        assertEquals("a taken name renames nothing", Set.of(FIRST, OTHER), testBookmarks());
        assertEquals("the list keeps the bookmark selected", List.of(FIRST), selectedNames(list));

        // a new name renames: the items, the comment and the color stay
        SWTBotShell rename = openEdit(manager);
        rename.bot().textWithId(BookmarkEditDialog.NAME_WIDGET_ID).setText(RENAMED);
        rename.bot().button(Messages.getString("Ok")).click();
        bot.waitUntil(Conditions.shellCloses(rename), TIMEOUT_MS);
        waitUntil("'Edit' must rename the bookmark", () -> testBookmarks().equals(Set.of(RENAMED, OTHER)));
        assertEquals("the renamed bookmark keeps its comment", Optional.of(COMMENT), bookmarks.getComment(RENAMED));
        assertEquals("the renamed bookmark keeps its color", Optional.of(COLOR), bookmarks.getColor(RENAMED));
        assertEquals("the renamed bookmark keeps its items", Set.of(item), members(RENAMED));
        waitUntil("the list must show the new name", () -> rowIndex(list, RENAMED) >= 0 && rowIndex(list, FIRST) < 0);
        assertEquals("after a rename the list has no selection, as the legacy list listed again", List.of(),
                selectedNames(list));
        assertBoxes(name, comment, "", "");

        // a change of case alone renames
        String upper = RENAMED.toUpperCase(Locale.ROOT);
        list.select(rowOf(list, RENAMED));
        SWTBotShell caseOnly = openEdit(manager);
        caseOnly.bot().textWithId(BookmarkEditDialog.NAME_WIDGET_ID).setText(upper);
        caseOnly.bot().button(Messages.getString("Ok")).click();
        bot.waitUntil(Conditions.shellCloses(caseOnly), TIMEOUT_MS);
        waitUntil("a change of case alone must rename", () -> testBookmarks().equals(Set.of(upper, OTHER)));

        // "Delete": "No" keeps the bookmarks, "Yes" deletes every selected one
        String confirmTitle = Messages.getString("BookmarksManager.ConfirmDelTitle");
        list.select(rowOf(list, upper), rowOf(list, OTHER));
        manager.bot().button(Messages.getString("BookmarksManager.Delete")).click();
        answer(manager, confirmTitle, "BookmarksManager.ConfirmDelete", IDialogConstants.NO_LABEL);
        assertEquals("'No' deletes nothing", Set.of(upper, OTHER), testBookmarks());
        manager.bot().button(Messages.getString("BookmarksManager.Delete")).click();
        answer(manager, confirmTitle, "BookmarksManager.ConfirmDelete", IDialogConstants.YES_LABEL);
        waitUntil("'Yes' must delete the selected bookmarks", () -> testBookmarks().isEmpty());
        waitUntil("the list must not show them", () -> rowIndex(list, upper) < 0 && rowIndex(list, OTHER) < 0);
        assertEquals("after a delete the list has no selection", List.of(), selectedNames(list));
        assertBoxes(name, comment, "", "");
        close(manager);
    }

    /**
     * BM-02: the boxes show the name and the comment of the first selected
     * bookmark; "Update" saves the comment box, as typed, as the comment of
     * the selected bookmark, and warns without one or with more than one.
     */
    @Test
    public void theBoxesShowTheFirstSelectedBookmarkAndUpdateSavesTheComment() throws Exception {
        bookmarks.createBookmark(FIRST);
        bookmarks.setComment(FIRST, COMMENT);
        bookmarks.createBookmark(OTHER);
        bookmarks.setComment(OTHER, OTHER_COMMENT);
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);

        SWTBotShell manager = openManager(table);
        SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        SWTBotText name = manager.bot().textWithId(BookmarkManagerDialog.NAME_WIDGET_ID);
        SWTBotText comment = manager.bot().textWithId(BookmarkManagerDialog.COMMENT_WIDGET_ID);
        String managerTitle = Messages.getString("BookmarksManager.Title");
        waitForTheRow(list, FIRST, 0, COMMENT);
        waitForTheRow(list, OTHER, 0, OTHER_COMMENT);

        list.select(rowOf(list, FIRST));
        assertBoxes(name, comment, FIRST, COMMENT);
        list.select(rowOf(list, OTHER));
        assertBoxes(name, comment, OTHER, OTHER_COMMENT);
        int firstRow = rowOf(list, FIRST);
        int otherRow = rowOf(list, OTHER);
        list.select(firstRow, otherRow);
        boolean firstOnTop = firstRow < otherRow;
        assertBoxes(name, comment, firstOnTop ? FIRST : OTHER, firstOnTop ? COMMENT : OTHER_COMMENT);

        // "Update" with more than one bookmark selected, or none: the legacy warnings
        manager.bot().button(Messages.getString("BookmarksManager.Update")).click();
        answer(manager, managerTitle, "BookmarksManager.AlertMultipleSelectedBookmarks", IDialogConstants.OK_LABEL);
        list.unselect();
        assertBoxes(name, comment, "", "");
        manager.bot().button(Messages.getString("BookmarksManager.Update")).click();
        answer(manager, managerTitle, "BookmarksManager.AlertNoSelectedBookmarks", IDialogConstants.OK_LABEL);
        assertEquals("the warnings change no comment", Optional.of(COMMENT), bookmarks.getComment(FIRST));
        assertEquals("the warnings change no comment", Optional.of(OTHER_COMMENT), bookmarks.getComment(OTHER));

        // "Update" saves the comment box as typed
        list.select(rowOf(list, FIRST));
        comment.setText(TYPED_COMMENT);
        manager.bot().button(Messages.getString("BookmarksManager.Update")).click();
        waitUntil("'Update' must save the comment as typed",
                () -> Optional.of(TYPED_COMMENT).equals(bookmarks.getComment(FIRST)));
        waitForTheRow(list, FIRST, 0, TYPED_COMMENT);
        assertEquals("the other bookmark keeps its comment", Optional.of(OTHER_COMMENT), bookmarks.getComment(OTHER));
        assertEquals("the list keeps the bookmark selected", List.of(FIRST), selectedNames(list));
        list.select(rowOf(list, OTHER));
        list.select(rowOf(list, FIRST));
        assertBoxes(name, comment, FIRST, TYPED_COMMENT);
        close(manager);
    }

    /**
     * Review of the wave 3 integration: Ctrl+B and the menu act on the same
     * highlighted items, the highlighted rows of the results table, as the
     * legacy manager reads them ({@code BookmarksManager.java:136-141}), also
     * when another view published the shared selection last ("Go to chat"
     * publishes the chat); and Ctrl+A in the list selects every bookmark, which
     * the native list of Windows does not do, with the boxes showing the first
     * one, as the legacy list does.
     */
    @Test
    public void ctrlBActsOnTheHighlightedRowsOfTheTableAndCtrlASelectsEveryBookmark() throws Exception {
        bookmarks.createBookmark(FIRST);
        bookmarks.createBookmark(OTHER);
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs four items", table.rowCount() >= 4);
        table.select(1, 2);
        String highlighted = Messages.getString("BookmarksManager.Highlighted") + " (" + LocalizedFormat.format(2)
                + ")";
        ItemId chat = itemOfRow(3);
        try {
            // the shared selection another view publishes, as "Go to chat" does
            UIThreadRunnable.syncExec((VoidResult) () -> mainContext().get(MApplication.class).getContext()
                    .set(UiEventTopics.SELECTION_KEY,
                            new SelectionContext(chat, List.of(chat), "iped.rcp.views.results.goToChat")));
            // Ctrl+B: the handler of the key binding, on the window (the dialog is modal)
            UIThreadRunnable.asyncExec(() -> {
                IEclipseContext context = mainContext();
                new ManageBookmarksHandler().execute(context, bookmarks, context.get(MApplication.class), sessions);
            });
            SWTBotShell manager = waitForShell(Messages.getString("BookmarksManager.Title"));
            assertEquals("Ctrl+B acts on the highlighted rows of the table", highlighted,
                    manager.bot().radioWithId(BookmarkManagerDialog.HIGHLIGHTED_WIDGET_ID).getText());

            SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
            waitForTheRow(list, FIRST, 0, "");
            boolean reachedTheList = UIThreadRunnable.syncExec((BoolResult) () -> {
                Event event = new Event();
                event.keyCode = 'a';
                event.character = (char) 1;
                event.stateMask = SWT.MOD1;
                event.doit = true;
                list.widget.notifyListeners(SWT.KeyDown, event);
                return event.doit;
            });
            assertFalse("Ctrl+A must be taken by the list", reachedTheList);
            assertEquals("Ctrl+A must select every bookmark", list.rowCount(), selectedNames(list).size());
            String firstName = UIThreadRunnable
                    .syncExec((Result<String>) () -> (String) list.widget.getItem(0).getData());
            assertEquals("the name box shows the first bookmark", firstName,
                    manager.bot().textWithId(BookmarkManagerDialog.NAME_WIDGET_ID).getText());
            close(manager);

            SWTBotShell fromMenu = openManager(table);
            assertEquals("the menu acts on the same highlighted items", highlighted,
                    fromMenu.bot().radioWithId(BookmarkManagerDialog.HIGHLIGHTED_WIDGET_ID).getText());
            close(fromMenu);
        } finally {
            // the shared selection goes back to the one of the table
            table.select(1);
        }
    }

    /**
     * BM-09 (task T188, legacy {@code BookmarksManager.java:231-240}): a
     * double click on a bookmark of the list, the only one selected, opens
     * "Edit" on it, as the button does, and its OK renames that bookmark;
     * with two bookmarks selected the double click does nothing: no edit
     * dialog, no warning, the selection as it was.
     */
    @Test
    public void aDoubleClickOnTheOnlySelectedBookmarkOpensEditAndWithTwoDoesNothing() throws Exception {
        bookmarks.createBookmark(FIRST);
        bookmarks.createBookmark(OTHER);
        SWTBotTable table = SearchBarDriver.runSearch(mainBot(), "", TIMEOUT_MS);
        SWTBotShell manager = openManager(table);
        SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        waitForTheRow(list, FIRST, 0, "");
        waitForTheRow(list, OTHER, 0, "");

        // the double click selects the row, then opens "Edit" on it
        list.doubleClick(rowOf(list, OTHER), 0);
        SWTBotShell edit = waitForShell(Messages.getString("BookmarksManager.Edit.Title"));
        SWTBotText editName = edit.bot().textWithId(BookmarkEditDialog.NAME_WIDGET_ID);
        assertEquals("the double click edits the bookmark clicked", OTHER, editName.getText());
        editName.setText(RENAMED);
        edit.bot().button(Messages.getString("Ok")).click();
        bot.waitUntil(Conditions.shellCloses(edit), TIMEOUT_MS);
        waitUntil("the edit of the double click must rename the bookmark clicked",
                () -> testBookmarks().equals(Set.of(FIRST, RENAMED)));
        waitUntil("the list must show the new name", () -> rowIndex(list, RENAMED) >= 0 && rowIndex(list, OTHER) < 0);

        // with two bookmarks selected the double click does nothing
        int firstRow = rowOf(list, FIRST);
        int renamedRow = rowOf(list, RENAMED);
        list.select(firstRow, renamedRow);
        Set<Shell> shellsBefore = visibleShells();
        doubleClickKeepingTheSelection(list, renamedRow);
        Thread.sleep(1_500);
        Set<Shell> opened = new HashSet<>(visibleShells());
        opened.removeAll(shellsBefore);
        assertEquals("with two bookmarks selected the double click opens nothing", Set.of(), opened);
        assertEquals("the two bookmarks stay selected", Set.of(FIRST, RENAMED), new HashSet<>(selectedNames(list)));
        assertEquals("the bookmarks stay as they were", Set.of(FIRST, RENAMED), testBookmarks());
        close(manager);
    }

    /**
     * The events of a double click on the row {@code row} of the list, as the
     * platform sends them after the click that started it, without the click
     * selecting the row alone (as SWTBot's {@code doubleClick} does): a
     * Shift+double click keeps a range of rows selected. Asynchronous, as a
     * dialog could open; then waits until the events were handled.
     */
    private static void doubleClickKeepingTheSelection(SWTBotTable list, int row) {
        UIThreadRunnable.asyncExec(() -> {
            if (list.widget.isDisposed()) {
                return;
            }
            TableItem item = list.widget.getItem(row);
            org.eclipse.swt.graphics.Rectangle bounds = item.getBounds(0);
            Event doubleClick = new Event();
            doubleClick.button = 1;
            doubleClick.count = 2;
            doubleClick.x = bounds.x + bounds.width / 2;
            doubleClick.y = bounds.y + bounds.height / 2;
            list.widget.notifyListeners(SWT.MouseDoubleClick, doubleClick);
            Event defaultSelection = new Event();
            defaultSelection.item = item;
            list.widget.notifyListeners(SWT.DefaultSelection, defaultSelection);
        });
        // the events above ran (a modal dialog they opened would run this in its loop)
        UIThreadRunnable.syncExec((VoidResult) () -> {
        });
    }

    /** The visible shells, the workbench window included. */
    private static Set<Shell> visibleShells() {
        return UIThreadRunnable.syncExec((Result<Set<Shell>>) () -> {
            Set<Shell> shells = new HashSet<>();
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible()) {
                    shells.add(shell);
                }
            }
            return shells;
        });
    }

    /**
     * The widgets of the main window, looked up under its shell: a bot of the
     * active shell finds nothing while another window of the desktop is in
     * front (wave 4, lane C).
     */
    private static SWTBot mainBot() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell candidate : Display.getDefault().getShells()) {
                if (!candidate.isDisposed() && candidate.getData("modelElement") instanceof MWindow) {
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("main workbench window not found", shell);
        return new SWTBot(shell);
    }

    /** The context of the workbench window. */
    private static IEclipseContext mainContext() {
        for (Shell shell : Display.getDefault().getShells()) {
            if (!shell.isDisposed() && shell.getData("modelElement") instanceof MWindow window) {
                return window.getContext();
            }
        }
        throw new AssertionError("no workbench window");
    }

    // ------------------------------------------------------------------

    private SWTBotShell openManager(SWTBotTable results) {
        results.contextMenu().menu(Messages.getString("MenuClass.ManageBookmarks")).click();
        return waitForShell(Messages.getString("BookmarksManager.Title"));
    }

    private SWTBotShell openEdit(SWTBotShell manager) {
        manager.bot().button(Messages.getString("BookmarksManager.Edit")).click();
        return waitForShell(Messages.getString("BookmarksManager.Edit.Title"));
    }

    private void close(SWTBotShell manager) {
        manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(manager), TIMEOUT_MS);
    }

    private SWTBotShell waitForShell(String title) {
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /**
     * Waits for the message {@code messageKey}, titled {@code title}, over the
     * manager, presses {@code button} and waits for the message to close.
     */
    private void answer(SWTBotShell manager, String title, String messageKey, String button) {
        String message = Messages.getString(messageKey);
        waitUntil("the message must open: " + message, () -> messageShell(manager, title, message) != null);
        SWTBotShell shell = new SWTBotShell(messageShell(manager, title, message));
        shell.bot().button(button).click();
        bot.waitUntil(Conditions.shellCloses(shell), TIMEOUT_MS);
    }

    /** The visible shell other than the manager with the title and the message, or {@code null}. */
    private static Shell messageShell(SWTBotShell manager, String title, String message) {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell != manager.widget && shell.isVisible()
                        && title.equals(shell.getText()) && hasLabel(shell, message)) {
                    return shell;
                }
            }
            return null;
        });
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

    private void assertBoxes(SWTBotText name, SWTBotText comment, String expectedName, String expectedComment) {
        waitUntil("the boxes must show '" + expectedName + "' and '" + expectedComment + "' but show '"
                + name.getText() + "' and '" + comment.getText() + "'",
                () -> expectedName.equals(name.getText()) && expectedComment.equals(comment.getText()));
    }

    /**
     * Waits for the row of a bookmark to show the count ({@code count} > 0)
     * and the comment.
     */
    private void waitForTheRow(SWTBotTable list, String bookmark, int count, String comment) {
        waitUntil("the list must show " + bookmark + (count > 0 ? " with " + count + " items" : "")
                + " and the comment '" + comment + "'", () -> UIThreadRunnable.syncExec((Result<Boolean>) () -> {
                    for (TableItem item : list.widget.getItems()) {
                        if (bookmark.equals(item.getData())) {
                            return (count <= 0 || LocalizedFormat.format(count).equals(item.getText(1)))
                                    && comment.equals(item.getText(2));
                        }
                    }
                    return false;
                }));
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

    /** Row of a bookmark in the list of the manager (the row keeps the name as data), or -1. */
    private static int rowIndex(SWTBotTable list, String name) {
        return UIThreadRunnable.syncExec((IntResult) () -> {
            TableItem[] items = list.widget.getItems();
            for (int i = 0; i < items.length; i++) {
                if (name.equals(items[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
    }

    private static int rowOf(SWTBotTable list, String name) {
        int row = rowIndex(list, name);
        assertTrue("the manager must list " + name, row >= 0);
        return row;
    }

    /** The bookmarks of the case made by this test. */
    private Set<String> testBookmarks() {
        return bookmarks.getBookmarkNames().stream()
                .filter(name -> name.regionMatches(true, 0, PREFIX, 0, PREFIX.length())).collect(Collectors.toSet());
    }

    /** The members of a bookmark. */
    private Set<ItemId> members(String name) {
        return new HashSet<>(bookmarks.getBookmarkItems(name));
    }

    private static ItemId itemOfRow(int row) {
        IItemId itemId = service(SearchService.class).getCurrent().result().getItem(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    /**
     * Closes the dialogs a failed step left open (messages, edit dialogs,
     * managers), the innermost first, then activates the workbench window
     * again: a window closed under a modal dialog cannot give the activation
     * back, and the later tests find no widget of a workbench window that is
     * not active.
     */
    private void closeOpenDialogs() {
        long deadline = System.currentTimeMillis() + 30_000;
        try {
            while (System.currentTimeMillis() < deadline) {
                Shell dialog = UIThreadRunnable.syncExec((Result<Shell>) BookmarkManagerTest::innermostDialog);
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
        return Stream.of(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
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

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(BookmarkManagerTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }
}
