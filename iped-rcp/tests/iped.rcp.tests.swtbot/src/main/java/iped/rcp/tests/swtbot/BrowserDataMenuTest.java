package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.model.application.ui.menu.MMenuItem;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;

import iped.rcp.app.settings.BrowserDataCleanupHandler;
import iped.rcp.app.settings.BrowserDataSettings;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.web.BrowserDataFolder;
import iped.rcp.viewers.web.BrowserFactory;

/**
 * T208 (user decision DS-06(d) of 2026-12-08; inventory MP-12, DV-91) — View ▸
 * "Clear browser data on exit" in the workbench: a check item right after "UI
 * Scale...", with the label of the catalogs, off by default; a click records
 * the user's choice in {@code UiBrowserData.txt} (the harness moves it to
 * {@code target/} with {@code -Diped.rcp.browserdata.file}) and the check
 * follows it; the start shows the choice of the file, which the UIs of the user
 * share ({@link BrowserDataCleanupHandler#syncMenuSelection}); and a UI that
 * makes a {@code Browser} holds the shared lock of the data folder of the web
 * engine ({@code target/webview/.lock} in the harness), which keeps the cleanup
 * of another UI away from its data. The exit itself, which hands the data to
 * the helper process, is the harness of the parity module
 * ({@code BrowserDataCleanupTest}) and the manual leg of the task: the
 * workbench under test never exits during the suite. The choice of the file is
 * given back after each test.
 */
public class BrowserDataMenuTest {

    private static final long WAIT_MS = 10_000;

    private Path file;

    /** The file as it was before the test, {@code null} when there was none. */
    private byte[] saved;

    @Before
    public void rememberTheChoice() throws IOException {
        assertNotNull("the argLine of the harness moves the file (-D" + BrowserDataSettings.FILE_PROP + ")",
                System.getProperty(BrowserDataSettings.FILE_PROP));
        file = BrowserDataSettings.file();
        assertTrue("never the file of the user: " + file, file.toString().replace('\\', '/').contains("/target/")); //$NON-NLS-1$
        saved = Files.exists(file) ? Files.readAllBytes(file) : null;
        MainWindow.shell();
    }

    @After
    public void giveTheChoiceBack() throws IOException {
        if (saved == null) {
            Files.deleteIfExists(file);
        } else {
            Files.write(file, saved);
        }
        sync();
    }

    @Test
    public void theItemIsAnUncheckedCheckItemRightAfterUiScaleInTheViewMenu() throws IOException {
        Files.deleteIfExists(file);
        sync();
        SWTBotMenu item = item();
        String[] around = ui(() -> {
            MenuItem[] items = item.widget.getParent().getItems();
            for (int i = 0; i < items.length; i++) {
                if (items[i] == item.widget) {
                    return new String[] { i > 0 ? items[i - 1].getText() : null, String.valueOf(
                            (item.widget.getStyle() & SWT.CHECK) != 0) };
                }
            }
            return new String[] { null, "false" }; //$NON-NLS-1$
        });
        assertEquals("right after UI Scale... in the View menu", Messages.getString("RcpMenu.UiScale"), around[0]); //$NON-NLS-1$
        assertEquals("a check item", "true", around[1]); //$NON-NLS-1$
        assertFalse("the label comes from the catalogs", label().startsWith("!")); //$NON-NLS-1$
        assertFalse("off by default", item.isChecked());
        assertFalse(ui(() -> modelItem().isSelected()));
    }

    @Test
    public void aClickRecordsTheChoiceOfTheUserAndTheCheckFollowsIt() throws IOException {
        Files.deleteIfExists(file);
        sync();
        assertFalse(item().isChecked());

        item().click();
        waitFor("the click turns the choice on", BrowserDataSettings::isClearOnExit, WAIT_MS);
        assertTrue("the file says on", Files.readString(file, StandardCharsets.ISO_8859_1).contains("clearOnExit=true")); //$NON-NLS-1$
        assertTrue("the item is checked", item().isChecked());
        assertTrue(ui(() -> modelItem().isSelected()));

        item().click();
        waitFor("a second click turns it off", () -> !BrowserDataSettings.isClearOnExit(), WAIT_MS);
        assertTrue(Files.readString(file, StandardCharsets.ISO_8859_1).contains("clearOnExit=false")); //$NON-NLS-1$
        assertFalse("the item is not checked", item().isChecked());
        assertFalse(ui(() -> modelItem().isSelected()));
    }

    @Test
    public void theStartShowsTheChoiceOfTheFile() throws IOException {
        // the choice made by another UI of the user, or in an earlier session
        BrowserDataSettings.setClearOnExit(true);
        sync();
        assertTrue("the start checks the item as the file says", ui(() -> modelItem().isSelected()));
        assertTrue(item().isChecked());

        BrowserDataSettings.setClearOnExit(false);
        sync();
        assertFalse(ui(() -> modelItem().isSelected()));
        assertFalse(item().isChecked());
    }

    @Test
    public void aUiThatMakesABrowserHoldsTheSharedLockOfTheDataFolder() {
        String harness = System.getProperty(BrowserDataFolder.FOLDER_PROP);
        assertNotNull("the argLine of the harness moves the data folder (-D" + BrowserDataFolder.FOLDER_PROP + ")",
                harness);
        Shell shell = ui(() -> newShell("T208 lock")); //$NON-NLS-1$
        try {
            ui(() -> BrowserFactory.create(shell));
            assertTrue("a UI that made a Browser holds the shared lock", BrowserDataFolder.holdsSharedLock());
            Path lock = BrowserDataFolder.lockFile().toAbsolutePath().normalize();
            assertEquals("the lock file is in the data folder of the harness",
                    Path.of(harness).toAbsolutePath().normalize().resolve(BrowserDataFolder.LOCK_FILE), lock);
            assertTrue(Files.isRegularFile(lock));
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                if (!shell.isDisposed()) {
                    shell.dispose();
                }
            });
        }
    }

    // ------------------------------------------------------------------

    private static String label() {
        return Messages.getString("RcpMenu.ClearBrowserDataOnExit"); //$NON-NLS-1$
    }

    /** The item, through the menu bar of the main window (the labels have no mnemonic for SWTBot to strip). */
    private static SWTBotMenu item() {
        SWTBotMenu view = new SWTBotShell(MainWindow.shell()).menu().menu(Messages.getString("RcpMenu.View")); //$NON-NLS-1$
        return view.menu(label());
    }

    /** UI thread: the item in the model of the application. */
    private static MMenuItem modelItem() {
        IEclipseContext context = window().getContext();
        List<MMenuItem> items = context.get(EModelService.class).findElements(context.get(MApplication.class),
                BrowserDataCleanupHandler.MENU_ITEM_ID, MMenuItem.class, null,
                EModelService.ANYWHERE | EModelService.IN_MAIN_MENU);
        assertEquals("one item in the main menu", 1, items.size());
        return items.get(0);
    }

    /** The synchronization of the start, as the life cycle runs it. */
    private static void sync() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            IEclipseContext context = window().getContext();
            BrowserDataCleanupHandler.syncMenuSelection(context.get(MApplication.class),
                    context.get(EModelService.class));
        });
    }

    /** UI thread: the window of the model of the main shell. */
    private static MWindow window() {
        Shell main = MainWindow.find();
        assertNotNull("the main window", main);
        return (MWindow) main.getData("modelElement"); //$NON-NLS-1$
    }

    private static Shell newShell(String title) {
        Shell shell = new Shell(Display.getDefault(), SWT.SHELL_TRIM);
        shell.setText(title);
        shell.setLayout(new FillLayout());
        shell.setSize(320, 240);
        shell.setLocation(40, 40);
        return shell;
    }

    private static <T> T ui(Result<T> action) {
        return UIThreadRunnable.syncExec(action);
    }

    private static void waitFor(String what, BooleanSupplier condition, long timeoutMs) {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("timed out (" + timeoutMs + " ms): " + what);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting: " + what, e);
            }
        }
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
