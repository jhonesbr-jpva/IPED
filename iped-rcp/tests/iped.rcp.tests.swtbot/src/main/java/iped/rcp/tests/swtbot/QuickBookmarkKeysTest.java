package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.nebula.widgets.gallery.Gallery;
import org.eclipse.nebula.widgets.gallery.GalleryItem;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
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
import iped.rcp.api.ItemId;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.bookmarks.BookmarkManagerDialog;

/**
 * SWTBot test of the quick bookmark keys (task T108, inventory KB-04; legacy
 * {@code BookmarksManager.java:608-713}): in the bookmark manager the typed key
 * goes to the selected bookmark, shown after its name, typing it again removes
 * it, and the list warns as the legacy one when more than one bookmark is
 * selected, when the key has Alt, when another bookmark has the key and when
 * another action uses it; in the results table and in the gallery the key adds
 * the highlighted items to its bookmark and Alt+key removes them. The round
 * trip of the keys between the Swing UI and the RCP through the bookmark file
 * is the parity harness {@code BookmarkKeyRoundTripTest}.
 *
 * <p>
 * Keys are sent as {@code SWT.KeyDown} events to the widget, as the other
 * SWTBot tests of the results views do: the window bindings of the model
 * (Ctrl+B, Ctrl+Q) are not active in dialogs, so the list of the manager gets
 * those keys from the keyboard too. A key that can open a warning is sent
 * asynchronously: the warning is modal. The case is left as found (test
 * bookmarks deleted, bookmark files put back byte for byte,
 * {@link CaseBookmarkFiles}); the test is skipped when the case already has
 * the bookmarks or the key of the test.
 */
public class QuickBookmarkKeysTest {

    private static final String BOOKMARK_A = "T108 tecla A àç";
    private static final String BOOKMARK_B = "T108 tecla B";

    /** The key of the test, Ctrl+Shift+F9, and its text in the legacy list. */
    private static final int KEY_MODIFIERS = SWT.CTRL | SWT.SHIFT;
    private static final int KEY_CODE = SWT.F9;
    private static final int KEY = KEY_MODIFIERS | KEY_CODE;
    private static final String KEY_TEXT = "shift ctrl F9";

    private static final String RESULTS_TAB = Messages.getString("App.Table");
    private static final String GALLERY_TAB = Messages.getString("App.Gallery");
    private static final String GALLERY_ID = FiltersGalleryTest.GALLERY_ID;
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    /** Data key of a gallery cell with its row ({@code ResultGallery.ROW_KEY}). */
    private static final String ROW_KEY = "iped.rcp.views.gallery.row";

    private static final long TIMEOUT_MS = 120_000;

    private final SWTBot bot = MainWindow.bot();
    private final List<String> created = new ArrayList<>();
    private CaseBookmarkFiles files;
    private BookmarkService bookmarks;

    @Before
    public void createTheTestBookmarks() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the bookmark key tests",
                caseDir != null && !caseDir.isBlank());
        files = CaseBookmarkFiles.snapshot(service(ICaseSessionManager.class).getCasePaths());
        bookmarks = service(BookmarkService.class);
        for (String name : List.of(BOOKMARK_A, BOOKMARK_B)) {
            assumeTrue("the case already has the bookmark " + name, !bookmarks.getBookmarkNames().contains(name));
        }
        assumeTrue("the case already has the key " + KEY_TEXT, bookmarks.getBookmarkOfKey(KEY).isEmpty());
        for (String name : List.of(BOOKMARK_A, BOOKMARK_B)) {
            bookmarks.createBookmark(name);
            created.add(name);
        }
    }

    @After
    public void leaveTheCaseAsFound() throws Exception {
        try {
            closeOpenDialogs();
            for (String name : created) {
                if (bookmarks.getBookmarkNames().contains(name)) {
                    bookmarks.deleteBookmark(name);
                }
            }
        } finally {
            try {
                if (files != null) {
                    files.restore();
                }
            } finally {
                try {
                    bot.cTabItem(RESULTS_TAB).activate();
                } catch (RuntimeException e) {
                    // workbench in a bad state: the test already failed elsewhere
                }
            }
        }
    }

    @Test
    public void theManagerGivesTheTypedKeyToTheSelectedBookmarkAndWarnsLikeTheLegacy() throws Exception {
        SWTBotTable results = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        SWTBotShell manager = openManager(results);
        SWTBotTable list = manager.bot().tableWithId(BookmarkManagerDialog.TABLE_WIDGET_ID);
        assertTrue("the hint of the legacy manager, without its HTML", hasLabel(manager,
                Messages.getString("BookmarksManager.KeyStrokeBookmark").replaceAll("(?i)<br\\s*/?>", "\n")
                        .replaceAll("<[^>]*>", "").trim()));
        int rowA = rowOf(list, BOOKMARK_A);
        int rowB = rowOf(list, BOOKMARK_B);
        assertTrue("the manager must list the test bookmarks", rowA >= 0 && rowB >= 0);

        // the typed key goes to the selected bookmark, shown after its name
        list.select(rowA);
        type(list, KEY_MODIFIERS, KEY_CODE);
        waitUntil("the key must go to " + BOOKMARK_A, () -> bookmarks.hasKey(BOOKMARK_A, KEY));
        assertEquals(Optional.of(KEY_TEXT), bookmarks.getKeyText(BOOKMARK_A));
        waitUntil("the list must show the key after the name: " + list.cell(rowA, 0),
                () -> (BOOKMARK_A + " (" + KEY_TEXT + ")").equals(list.cell(rowA, 0)));

        // the key of another bookmark (Alert3), Alt (Alert2), keys of other
        // actions (Alert4): nothing changes
        list.select(rowB);
        expectWarning(list, KEY_MODIFIERS, KEY_CODE, "BookmarksManager.KeyStrokeAlert3");
        expectWarning(list, SWT.ALT, 'k', "BookmarksManager.KeyStrokeAlert2");
        expectWarning(list, SWT.CTRL, 'b', "BookmarksManager.KeyStrokeAlert4");
        expectWarning(list, SWT.CTRL, 'c', "BookmarksManager.KeyStrokeAlert4");
        expectWarning(list, 0, 'r', "BookmarksManager.KeyStrokeAlert4");
        expectWarning(list, 0, ' ', "BookmarksManager.KeyStrokeAlert4");
        // Ctrl+Q: taken by the legacy UI, the Exit key binding of the RCP
        expectWarning(list, SWT.MOD1, 'q', "BookmarksManager.KeyStrokeAlert4");
        assertTrue("no key may reach " + BOOKMARK_B, bookmarks.getKeyText(BOOKMARK_B).isEmpty());
        assertTrue(bookmarks.hasKey(BOOKMARK_A, KEY));

        // more than one bookmark selected (Alert1)
        list.select(rowA, rowB);
        expectWarning(list, 0, 'k', "BookmarksManager.KeyStrokeAlert1");
        assertTrue(bookmarks.getKeyText(BOOKMARK_B).isEmpty());

        // typing the key of the selected bookmark again removes it
        list.select(rowA);
        type(list, KEY_MODIFIERS, KEY_CODE);
        waitUntil("typing its key again must remove it", () -> bookmarks.getKeyText(BOOKMARK_A).isEmpty());
        waitUntil("the list must show the name alone", () -> BOOKMARK_A.equals(list.cell(rowA, 0)));

        manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(manager), TIMEOUT_MS);
    }

    @Test
    public void theKeyAddsTheHighlightedItemsAndAltKeyRemovesThemInTheTableAndTheGallery() throws Exception {
        bookmarks.setKey(BOOKMARK_A, KEY);
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        assumeTrue("the case needs two items", table.rowCount() >= 2);
        table.select(0, 1);
        ItemId first = itemOfRow(0);
        ItemId second = itemOfRow(1);
        assertFalse(inBookmark(first) || inBookmark(second));

        // the results table
        press(table.widget, KEY_MODIFIERS, KEY_CODE);
        waitUntil("the key must add the highlighted rows to " + BOOKMARK_A,
                () -> inBookmark(first) && inBookmark(second));
        press(table.widget, KEY_MODIFIERS | SWT.ALT, KEY_CODE);
        waitUntil("Alt+key must remove the highlighted rows from " + BOOKMARK_A,
                () -> !inBookmark(first) && !inBookmark(second));

        // the gallery, which follows the table selection (T106)
        bot.cTabItem(GALLERY_TAB).activate();
        Gallery gallery = findGallery();
        assertNotNull("the gallery part must publish its widget id", gallery);
        waitUntil("the gallery must follow the two selected rows",
                () -> Arrays.equals(new int[] { 0, 1 }, selectedRows(gallery)));
        press(gallery, KEY_MODIFIERS, KEY_CODE);
        waitUntil("the key must add the selected cells to " + BOOKMARK_A,
                () -> inBookmark(first) && inBookmark(second));
        press(gallery, KEY_MODIFIERS | SWT.ALT, KEY_CODE);
        waitUntil("Alt+key must remove the selected cells from " + BOOKMARK_A,
                () -> !inBookmark(first) && !inBookmark(second));
        assertEquals(0, bookmarks.getBookmarkCount(BOOKMARK_A));
    }

    // ------------------------------------------------------------------

    private SWTBotShell openManager(SWTBotTable results) {
        results.contextMenu().menu(Messages.getString("MenuClass.ManageBookmarks")).click();
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withText(Messages.getString("BookmarksManager.Title")));
        bot.waitUntil(opened, TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** Types a key in the list asynchronously: it may open a modal warning. */
    private static void type(SWTBotTable list, int stateMask, int keyCode) {
        UIThreadRunnable.asyncExec(list.display, (VoidResult) () -> list.widget.notifyListeners(SWT.KeyDown,
                keyEvent(stateMask, keyCode)));
    }

    /** Sends a key to a widget of the workbench window (no modal dialog follows). */
    private static void press(Control control, int stateMask, int keyCode) {
        UIThreadRunnable.syncExec((VoidResult) () -> control.notifyListeners(SWT.KeyDown, keyEvent(stateMask, keyCode)));
    }

    private static Event keyEvent(int stateMask, int keyCode) {
        Event event = new Event();
        event.keyCode = keyCode;
        event.stateMask = stateMask;
        event.character = keyCode == ' ' ? ' ' : (char) 0;
        event.doit = true;
        return event;
    }

    /** Types a key that must open the warning {@code messageKey}, then closes the warning. */
    private void expectWarning(SWTBotTable list, int stateMask, int keyCode, String messageKey) {
        type(list, stateMask, keyCode);
        String message = Messages.getString(messageKey);
        String key = "0x" + Integer.toHexString(stateMask | keyCode);
        waitUntil("the key " + key + " must warn: " + message, () -> warning() != null);
        SWTBotShell warning = warning();
        assertTrue("the key " + key + " must warn: " + message, hasLabel(warning, message));
        warning.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(warning), TIMEOUT_MS);
    }

    /** The open warning of the manager, or {@code null}. */
    private SWTBotShell warning() {
        for (SWTBotShell shell : bot.shells()) {
            boolean match = UIThreadRunnable.syncExec((Result<Boolean>) () -> !shell.widget.isDisposed()
                    && shell.widget.isVisible()
                    && BookmarkManagerDialog.ALERT_SHELL_ID.equals(shell.widget.getData(SWTBOT_KEY)));
            if (match) {
                return shell;
            }
        }
        return null;
    }

    /** Closes a warning and the manager left open by a failed step. */
    private void closeOpenDialogs() {
        try {
            SWTBotShell warning = warning();
            if (warning != null) {
                warning.close();
            }
            for (SWTBotShell shell : bot.shells()) {
                if (Messages.getString("BookmarksManager.Title").equals(shell.getText()) && shell.isOpen()) {
                    shell.close();
                }
            }
        } catch (RuntimeException e) {
            // nothing open, or the workbench is gone
        }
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

    /** Row of a bookmark in the list of the manager (the row keeps the name as data). */
    private static int rowOf(SWTBotTable list, String name) {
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

    private boolean inBookmark(ItemId item) {
        return bookmarks.getBookmarksOf(item).contains(BOOKMARK_A);
    }

    private static ItemId itemOfRow(int row) {
        ResultSet current = service(SearchService.class).getCurrent();
        IItemId itemId = current.result().getItem(row);
        return new ItemId(itemId.getSourceId(), itemId.getId());
    }

    private Gallery findGallery() {
        Shell main = MainWindow.shell();
        return UIThreadRunnable.syncExec((Result<Gallery>) () -> findGallery(main));
    }

    private static Gallery findGallery(Composite parent) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Gallery gallery && GALLERY_ID.equals(child.getData(SWTBOT_KEY))) {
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

    private static int[] selectedRows(Gallery gallery) {
        return UIThreadRunnable.syncExec((Result<int[]>) () -> {
            GalleryItem[] selection = gallery.getSelection();
            return Arrays.stream(selection).map(item -> item.getData(ROW_KEY)).filter(Integer.class::isInstance)
                    .mapToInt(Integer.class::cast).sorted().toArray();
        });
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
        }, 30_000);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(QuickBookmarkKeysTest.class).getBundleContext();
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
