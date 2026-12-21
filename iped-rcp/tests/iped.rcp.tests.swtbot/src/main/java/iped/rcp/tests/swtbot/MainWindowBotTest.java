package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assume.assumeTrue;

import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.ControlFinder;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotLabel;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.TimeoutException;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.properties.BasicProps;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * T232: the widgets of the main window are looked up under its shell
 * ({@link MainWindow}), whichever shell is active.
 *
 * <p>
 * A bot of the active shell ({@code new SWTBot()}) looks the widgets up under
 * the shell SWTBot takes as active ({@code ControlFinder.activeShell}): while
 * another shell of the application is active it searches that shell, and while
 * the desktop gives the activation to no shell of the application (another
 * window in front, a locked session) it searches none; either way it finds no
 * widget of the main window, and its lookups fail after 5 s. The leg opens a
 * shell of the application over the main window and, while that shell is open
 * and the shell SWTBot takes as active is not the main window, finds the
 * controls of the search bar, the results table and the status line through
 * the bot of the main window and runs a search with {@link SearchBarDriver},
 * which clicks the run button through {@link QuietButton}. It closes its shell
 * and lists the case again at the end, as the classes after it find the
 * workbench.
 */
public class MainWindowBotTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MainWindowBotTest.class);

    /** The title of the shell the test opens. */
    private static final String TITLE = "T232 - another shell of the application"; //$NON-NLS-1$

    private static final String FOLDERS = BasicProps.ISDIR + ":true"; //$NON-NLS-1$

    private static final long SEARCH_TIMEOUT_MS = 120_000;

    /** How long the main window may keep the activation once the shell of the test opened. */
    private static final long ACTIVATION_MS = 10_000;

    private final SWTBot bot = MainWindow.bot();
    private Shell other;

    @After
    public void closeTheShellAndListTheCase() {
        if (other == null) {
            return;
        }
        UIThreadRunnable.syncExec((VoidResult) () -> {
            if (!other.isDisposed()) {
                other.dispose();
            }
            Shell main = MainWindow.find();
            if (main != null) {
                main.setActive();
            }
        });
        SearchBarDriver.runSearch(bot, "", SEARCH_TIMEOUT_MS);
    }

    @Test
    public void theMainWindowIsSearchedWhileAnotherShellOfTheApplicationIsActive() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        Shell main = MainWindow.shell();
        other = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            Shell shell = new Shell(main, SWT.DIALOG_TRIM);
            shell.setText(TITLE);
            shell.setLayout(new FillLayout());
            Text field = new Text(shell, SWT.BORDER | SWT.SINGLE);
            field.setText(TITLE);
            shell.setSize(420, 120);
            shell.open();
            shell.forceActive();
            field.setFocus();
            return shell;
        });

        // the shell a bot of the active shell would look the widgets up under
        ControlFinder finder = new ControlFinder();
        Shell[] active = new Shell[1];
        try {
            bot.waitUntil(new DefaultCondition() {
                @Override
                public boolean test() {
                    active[0] = finder.activeShell();
                    return active[0] != main;
                }

                @Override
                public String getFailureMessage() {
                    return "the main window kept the activation";
                }
            }, ACTIVATION_MS);
        } catch (TimeoutException e) {
            assumeTrue("the desktop kept the main window active over the shell of the test", false);
        }
        String activeShell = active[0] == other ? "the shell of the test" : "no shell"; //$NON-NLS-1$ //$NON-NLS-2$

        // the controls of the main window, under its shell
        SWTBotCombo query = bot.comboBoxWithId(TriageFlowTest.SEARCH_COMBO_ID);
        SWTBotButton run = bot.buttonWithId(TriageFlowTest.SEARCH_BUTTON_ID);
        SWTBotTable table = bot.tableWithId(TriageFlowTest.RESULTS_TABLE_ID);
        SWTBotLabel status = bot.labelWithId(TriageFlowTest.STATUS_COUNT_ID);
        assertSame("the query field is a control of the main window", main, shellOf(query.widget));
        assertSame("the run button is a control of the main window", main, shellOf(run.widget));
        assertSame("the results table is a control of the main window", main, shellOf(table.widget));
        assertSame("the item count is a control of the main window", main, shellOf(status.widget));
        assertNotSame("the main window took the activation during the lookups", main, finder.activeShell());

        // a search through the bar while the shell of the test is open
        SearchService searchService = service(SearchService.class);
        SWTBotTable listed = SearchBarDriver.runSearch(bot, FOLDERS, SEARCH_TIMEOUT_MS);
        ResultSet result = searchService.getCurrent();
        assertNotNull("the search listed nothing", result);
        assertEquals("the query of the listed result", FOLDERS, result.queryText());
        assertEquals("the rows of the listed result", result.size(), listed.rowCount());
        assertFalse("the shell of the test closed during the search",
                UIThreadRunnable.syncExec((BoolResult) () -> other.isDisposed()));
        LOGGER.info("T232: the main window was searched with {} active: {} folders listed", activeShell,
                result.size());
    }

    private static Shell shellOf(Control control) {
        return UIThreadRunnable.syncExec((Result<Shell>) control::getShell);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(MainWindowBotTest.class).getBundleContext();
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
