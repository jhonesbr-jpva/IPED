package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.model.application.ui.menu.MMenuItem;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.app.theme.ThemeManager;
import iped.rcp.app.theme.ThemePreferences;
import iped.rcp.app.theme.ThemePreferences.Mode;
import iped.rcp.core.i18n.Messages;

/**
 * Task T255 (inventory WS-03) — View ▸ Theme in the workbench: the item of the
 * theme the user chose is checked, and only it.
 * <ul>
 * <li>From the start of the UI, as the legacy menu marks the theme in use when
 * it is made ({@code MenuClass.java:242-254}): the harness starts the workbench
 * with the choice of the light theme in its {@code UiTheme.txt};</li>
 * <li>over the marks that the {@code workbench.xmi} of an earlier session
 * brings back, for each choice and without one (the theme of the system, the
 * default);</li>
 * <li>after a change through the menu, which writes the choice, switches the
 * theme and shows the restart notice once, also when the item that the change
 * unchecks is not the one of the file any more (another UI of the user changed
 * it meanwhile).</li>
 * </ul>
 * The harness moves the file to {@code target/}
 * ({@code -Diped.rcp.theme.file}), so no test reads or writes the
 * {@code ~/.iped/UiTheme.txt} of the user. The file, the theme and the marks are
 * given back after each test.
 */
public class ThemeMenuTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ThemeMenuTest.class);

    private static final long WAIT_MS = 30_000;

    private static final Map<Mode, String> ITEM_IDS = Map.of(Mode.SYSTEM, ThemeManager.MENU_SYSTEM_ID, Mode.LIGHT,
            ThemeManager.MENU_LIGHT_ID, Mode.DARK, ThemeManager.MENU_DARK_ID);

    private static final Map<Mode, String> LABEL_KEYS = Map.of(Mode.SYSTEM, "RcpMenu.Theme.System", Mode.LIGHT, //$NON-NLS-1$
            "RcpMenu.Theme.Light", Mode.DARK, "RcpMenu.Theme.Dark"); //$NON-NLS-1$ //$NON-NLS-2$

    /** The marks the start left in the model and in the menu, read before a test of this class changes them. */
    private static Set<Mode> modelAtStartup;
    private static Set<Mode> menuAtStartup;

    private Path file;

    /** The file as it was before the test, {@code null} when there was none. */
    private byte[] saved;

    private IThemeEngine engine;
    private ITheme themeBefore;

    @BeforeClass
    public static void readTheMarksOfTheStart() {
        MainWindow.shell();
        modelAtStartup = ui(ThemeMenuTest::checkedInTheModel);
        menuAtStartup = checkedInTheMenu();
    }

    @Before
    public void rememberTheTheme() throws IOException {
        assertNotNull("the argLine of the harness moves the file (-D" + ThemePreferences.FILE_PROP + ")", //$NON-NLS-1$ //$NON-NLS-2$
                System.getProperty(ThemePreferences.FILE_PROP));
        file = ThemePreferences.file().toPath();
        assertTrue("never the file of the user: " + file, file.toString().replace('\\', '/').contains("/target/")); //$NON-NLS-1$ //$NON-NLS-2$
        saved = Files.exists(file) ? Files.readAllBytes(file) : null;
        engine = ui(() -> window().getContext().get(IThemeEngine.class));
        assertNotNull("the theme engine of the workbench", engine); //$NON-NLS-1$
        themeBefore = ui(engine::getActiveTheme);
    }

    @After
    public void giveTheThemeBack() throws IOException {
        if (file == null) {
            return;
        }
        for (SWTBotShell notice : notices()) {
            // a failed test left it open, and it is modal
            notice.close();
        }
        if (saved == null) {
            Files.deleteIfExists(file);
        } else {
            Files.write(file, saved);
        }
        ui(() -> {
            if (themeBefore != null) {
                engine.setTheme(themeBefore, true);
            }
            return null;
        });
        sync();
    }

    @Test
    public void theStartChecksOnlyTheItemOfTheThemeTheUserChose() {
        assertEquals("the choice the harness starts the workbench with", Mode.LIGHT, ThemePreferences.load()); //$NON-NLS-1$
        assertEquals("the marks of the model after the start", EnumSet.of(Mode.LIGHT), modelAtStartup); //$NON-NLS-1$
        assertEquals("the marks of the menu after the start", EnumSet.of(Mode.LIGHT), menuAtStartup); //$NON-NLS-1$
    }

    @Test
    public void theStartChecksTheChoiceOverTheMarksOfAnEarlierSession() throws IOException {
        for (Mode choice : new Mode[] { Mode.DARK, Mode.SYSTEM, Mode.LIGHT, null }) {
            if (choice == null) {
                Files.deleteIfExists(file);
            } else {
                ThemePreferences.save(choice);
            }
            // without a choice, the theme of the system
            Set<Mode> expected = EnumSet.of(choice == null ? Mode.SYSTEM : choice);
            for (Mode earlier : Mode.values()) {
                ui(() -> {
                    for (Mode mode : Mode.values()) {
                        modelItem(mode).setSelected(mode == earlier);
                    }
                    return null;
                });
                sync();
                String step = "choice " + choice + ", the workbench.xmi with " + earlier; //$NON-NLS-1$ //$NON-NLS-2$
                assertEquals("the marks of the model: " + step, expected, ui(ThemeMenuTest::checkedInTheModel)); //$NON-NLS-1$
                assertEquals("the marks of the menu: " + step, expected, checkedInTheMenu()); //$NON-NLS-1$
            }
        }
    }

    @Test
    public void aChangeThroughTheMenuChecksTheItemOfTheNewTheme() throws IOException {
        ThemePreferences.save(Mode.LIGHT);
        sync();
        for (Mode chosen : List.of(Mode.DARK, Mode.LIGHT)) {
            item(chosen).click();
            closeTheNotice();
            assertChosen(chosen);
            assertEquals("the theme of the workbench", //$NON-NLS-1$
                    chosen == Mode.DARK ? ThemeManager.DARK_THEME_ID : ThemeManager.NATIVE_THEME_ID,
                    ui(engine::getActiveTheme).getId());
        }
        LOGGER.info("T255: the theme menu checked the dark item, then the light one, each alone"); //$NON-NLS-1$
    }

    /**
     * SWT sends the selection event to the item a click unchecks too, before
     * the one of the item clicked: the handler of the unchecked item does
     * nothing, also when the file has another theme by then.
     */
    @Test
    public void theItemThatAChangeUnchecksDoesNothing() throws IOException {
        ThemePreferences.save(Mode.LIGHT);
        sync();
        // another UI of the user chooses the dark theme: this one still marks the light one
        ThemePreferences.save(Mode.DARK);
        MenuItem light = item(Mode.LIGHT).widget;
        MenuItem system = item(Mode.SYSTEM).widget;
        // the events of a click on Windows (MenuItem.selectRadio); the notice of the change is modal
        UIThreadRunnable.asyncExec(() -> {
            light.setSelection(false);
            light.notifyListeners(SWT.Selection, new Event());
            system.setSelection(true);
            system.notifyListeners(SWT.Selection, new Event());
        });
        closeTheNotice();
        assertChosen(Mode.SYSTEM);
    }

    // ------------------------------------------------------------------

    /** The file and the marks say {@code mode}, and no notice is left. */
    private void assertChosen(Mode mode) throws IOException {
        assertEquals("the choice of the user", mode, ThemePreferences.load()); //$NON-NLS-1$
        assertTrue("the file: " + Files.readString(file, StandardCharsets.ISO_8859_1), //$NON-NLS-1$
                Files.readAllLines(file, StandardCharsets.ISO_8859_1).contains("theme=" + mode.name().toLowerCase(java.util.Locale.ROOT))); //$NON-NLS-1$
        assertEquals("the marks of the model", EnumSet.of(mode), ui(ThemeMenuTest::checkedInTheModel)); //$NON-NLS-1$
        assertEquals("the marks of the menu", EnumSet.of(mode), checkedInTheMenu()); //$NON-NLS-1$
        assertEquals("one notice for the change", List.of(), notices()); //$NON-NLS-1$
    }

    /** Waits for the notice of a change ("the theme applies fully on the next start") and closes it. */
    private static void closeTheNotice() {
        waitFor("the notice of the theme change opens", () -> notices().size() == 1); //$NON-NLS-1$
        SWTBotShell notice = notices().get(0);
        notice.bot().button(IDialogConstants.OK_LABEL).click();
        waitFor("the notice of the theme change closes", () -> ui(notice.widget::isDisposed)); //$NON-NLS-1$
        // what the click still has to do on the UI thread ends before the test goes on
        ui(() -> null);
    }

    private static List<SWTBotShell> notices() {
        String title = Messages.getString("RcpTheme.RestartInfo.title"); //$NON-NLS-1$
        return ui(() -> java.util.Arrays.stream(Display.getDefault().getShells())
                .filter(shell -> !shell.isDisposed() && title.equals(shell.getText())).toList()).stream()
                .map(SWTBotShell::new).toList();
    }

    /** The item of {@code mode}, through the menu bar of the main window (the labels have no mnemonic). */
    private static SWTBotMenu item(Mode mode) {
        return new SWTBotShell(MainWindow.shell()).menu().menu(Messages.getString("RcpMenu.View")) //$NON-NLS-1$
                .menu(Messages.getString("RcpMenu.Theme")).menu(Messages.getString(LABEL_KEYS.get(mode))); //$NON-NLS-1$
    }

    /** The modes whose items the menu shows checked. */
    private static Set<Mode> checkedInTheMenu() {
        Set<Mode> checked = EnumSet.noneOf(Mode.class);
        for (Mode mode : Mode.values()) {
            SWTBotMenu item = item(mode);
            assertTrue("a radio item: " + mode, ui(() -> (item.widget.getStyle() & SWT.RADIO) != 0)); //$NON-NLS-1$
            if (item.isChecked()) {
                checked.add(mode);
            }
        }
        return checked;
    }

    /** UI thread: the modes whose items the model has selected. */
    private static Set<Mode> checkedInTheModel() {
        Set<Mode> checked = EnumSet.noneOf(Mode.class);
        for (Mode mode : Mode.values()) {
            if (modelItem(mode).isSelected()) {
                checked.add(mode);
            }
        }
        return checked;
    }

    /** UI thread: the item of {@code mode} in the model of the application. */
    private static MMenuItem modelItem(Mode mode) {
        IEclipseContext context = window().getContext();
        List<MMenuItem> items = context.get(EModelService.class).findElements(context.get(MApplication.class),
                ITEM_IDS.get(mode), MMenuItem.class, null, EModelService.ANYWHERE | EModelService.IN_MAIN_MENU);
        assertEquals("one item in the main menu for " + mode, 1, items.size()); //$NON-NLS-1$
        return items.get(0);
    }

    /** The synchronization of the start, as the life cycle runs it. */
    private static void sync() {
        ui(() -> {
            IEclipseContext context = window().getContext();
            ThemeManager.syncMenuSelection(context.get(MApplication.class), context.get(EModelService.class));
            return null;
        });
    }

    /** UI thread: the window of the model of the main shell. */
    private static MWindow window() {
        Shell main = MainWindow.find();
        assertNotNull("the main window", main); //$NON-NLS-1$
        return (MWindow) main.getData("modelElement"); //$NON-NLS-1$
    }

    private static <T> T ui(Result<T> action) {
        return UIThreadRunnable.syncExec(action);
    }

    private static void waitFor(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + WAIT_MS * 1_000_000;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("timed out (" + WAIT_MS + " ms): " + what); //$NON-NLS-1$ //$NON-NLS-2$
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting: " + what, e); //$NON-NLS-1$
            }
        }
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
