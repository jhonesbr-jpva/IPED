package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.util.BytesRef;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.keyboard.Keyboard;
import org.eclipse.swtbot.swt.finder.keyboard.KeyboardFactory;
import org.eclipse.swtbot.swt.finder.keyboard.MockKeyboardStrategy;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.utils.SWTBotPreferences;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

import iped.bfac.config.BfacConfig;
import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.BFACClientConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bfac.BfacHome;
import iped.rcp.core.geo.GeoMarkerBatches;
import iped.rcp.core.geo.MapTileSettings.TileSource;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.specialized.parts.MapPart;
import iped.rcp.specialized.parts.TimelinePart;
import iped.rcp.specialized.timeline.TimelineCanvas;
import iped.rcp.specialized.timeline.TimelineMenus;
import iped.rcp.viewers.office.OfficeInstallation;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.bfac.BfacDialog;
import iped.rcp.views.export.ExportActions;
import iped.rcp.views.export.ExportPropertiesDialog;
import iped.utils.UTF8Properties;

/**
 * Task T145 (inventory AN-08; FR-031): the final ratchet of the toolkits at
 * runtime. With the JVM of the workbench headless (the flag of the product)
 * and the keyboard of SWTBot pinned to SWT events, every part and dialog of
 * the UI runs, and the toolkit probe ({@link ToolkitProbe}) finds no thread
 * of AWT or JavaFX, no class of JavaFX or of {@code SWT_AWT} loaded and no AWT
 * or Swing component class initialized, after each leg and at the end of the
 * class.
 *
 * <ul>
 * <li>{@code a_}: every part of the model of the application
 * ({@code Application.e4xmi}) is shown (rendered and created), the empty
 * workbench included;</li>
 * <li>{@code b_}: the keyboard of SWTBot is the one of SWT events sent to the
 * widget ({@code MockKeyboardStrategy}, layout {@code EN_US}, pinned by the
 * harness): {@code typeText} and {@code pressShortcut} reach the key listeners
 * of a text of the test, with no global input and no AWT. The events of that
 * strategy carry the character and the modifiers only: their
 * {@code keyCode} is always 0 (SWTBot 4.2), so a leg whose listener reads the
 * key code sends its own event with {@code notifyListeners};</li>
 * <li>{@code c_}: the dialogs of the menus File and Help that need no case: New
 * Case (or the notice of a missing installation), Manage Profiles (or the same
 * notice), About and its Installation Details;</li>
 * <li>{@code d_}, with a case: the dialogs of the case: the bookmark manager,
 * the report wizard, the columns, the properties export (the folder given by
 * {@code ExportActions.EXPORT_DIR_PROP}, no native chooser, cancelled), the
 * BFAC client (task T114; its folder under the test home, its backend a fake
 * server of the loopback), the sources of the map tiles (cancelled, the source
 * kept) and the intervals of the timeline (its menu through the opener of
 * the tests); no dialog of the graph, which left the RCP (DS-08);</li>
 * <li>{@code e_}, with a case and {@code -Diped.install.dir}: one item of each
 * MIME family of the shared synthetic case ({@link OfficeFixtures}, processed
 * once per run by the release and reused by {@code OfficeViewerTest} and
 * {@code ViewerStackTest}) is shown by the Preview — images, TIFF, CAD, HTML,
 * e-mail, Outlook message, the chats, PDF, audio, a referenced file the case
 * does not have, a plain text and, with LibreOffice ({@code -DlibreOfficePath}),
 * the Office documents — and the Text, Metadata and Hex parts show one;</li>
 * <li>{@code f_}: the probe sees what it denies: a thread named as a toolkit
 * thread, a denied class loaded ({@code SWT_AWT}, never initialized) and a
 * denied class initialized (the sentinel of the probe,
 * {@code ToolkitProbe.InitSentinel}: a real AWT component class, initialized
 * once per JVM, would blind the probe to it in every class that runs after
 * this one), each reported once, by the first call after it.</li>
 * </ul>
 *
 * <p>
 * Without {@code -Dcase.dir} the harness runs only this class (the property
 * {@code swtbot.includes} of the module, profile {@code swtbot-no-case}): the
 * variant without a case ({@code a_}, {@code b_}, {@code c_}) of the
 * {@code rcp.yml} CI. The class runs first on NTFS: it opens the BFAC window
 * after the first configuration of the client in the test home, as
 * {@code BfacClientTest} expects, and it opens the copy of the case again at
 * the end of {@code e_} (in {@code @AfterClass}), with its bookmark files put
 * back ({@link CaseBookmarkFiles}). Test code is outside FR-031 (research
 * R17). Linux legs (GTK, WebKitGTK): task T154.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class AllPartsToolkitTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(AllPartsToolkitTest.class);

    private static final long TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;

    private static final String RESULTS_PART_ID = "iped.rcp.views.part.results"; //$NON-NLS-1$
    private static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables"; //$NON-NLS-1$
    private static final String PREVIEW_PART_ID = "iped.rcp.viewers.part.preview"; //$NON-NLS-1$
    private static final String TIMELINE_PART_ID = "iped.rcp.specialized.part.timeline"; //$NON-NLS-1$
    private static final String TABLE_ID = "iped.rcp.views.results.table"; //$NON-NLS-1$

    /** The parts of {@code Application.e4xmi} (the model may hold more). */
    private static final List<String> MODEL_PARTS = List.of("iped.rcp.views.part.evidencetree", //$NON-NLS-1$
            "iped.rcp.views.part.categorytree", "iped.rcp.views.part.bookmarktree", "iped.rcp.views.part.aifilters", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "iped.rcp.views.part.searchbar", RESULTS_PART_ID, "iped.rcp.views.part.gallery", PREVIEW_PART_ID, //$NON-NLS-1$ //$NON-NLS-2$
            "iped.rcp.viewers.part.text", "iped.rcp.viewers.part.metadata", "iped.rcp.viewers.part.hex", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            MapPart.PART_ID, TIMELINE_PART_ID, RELATED_PART_ID, "iped.rcp.viewers.part.hits", //$NON-NLS-1$
            "iped.rcp.views.part.metadata", "iped.rcp.views.part.filterspanel"); //$NON-NLS-1$ //$NON-NLS-2$

    /** The content parts that show the selected item besides the Preview. */
    private static final List<String> CONTENT_PARTS = List.of("iped.rcp.viewers.part.text", //$NON-NLS-1$
            "iped.rcp.viewers.part.metadata", "iped.rcp.viewers.part.hex"); //$NON-NLS-1$ //$NON-NLS-2$

    /** The types of the chats of the synthetic case (the parsers of its databases). */
    private static final List<String> CHAT_TYPES = List.of("application/x-whatsapp-chat", //$NON-NLS-1$
            "application/x-telegram-chat", "application/x-skype-conversation"); //$NON-NLS-1$ //$NON-NLS-2$

    /** The largest item of a family (bytes). */
    private static final long MAX_BYTES = 20_000_000L;

    private static boolean caseOpen;
    private static List<Path> referenceCase;
    private static CaseBookmarkFiles referenceFiles;
    private static boolean referenceClosed;
    private static FakeBfacServer bfacServer;
    private static String[] bfacBefore;

    private final SWTBot bot = MainWindow.bot();

    @BeforeClass
    public static void theWorkbench() {
        MainWindow.bot();
        caseOpen = sessions().getSession() != null;
        LOGGER.info("T145: AllPartsToolkitTest runs the variant {}", caseOpen ? "with a case" : "without a case"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    /** Puts the client of BFAC, the copy of the case and the parts back, then the probe. */
    @AfterClass
    public static void putTheWorkbenchBack() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        attempt(failures, AllPartsToolkitTest::restoreBfac);
        attempt(failures, AllPartsToolkitTest::openTheReferenceCaseAgain);
        attempt(failures, AllPartsToolkitTest::restoreTheParts);
        AssertionError error = null;
        if (!failures.isEmpty()) {
            error = new AssertionError("the workbench was not put back: " + failures.get(0));
            failures.forEach(error::addSuppressed);
        }
        // the toolkit probe, after the clean-up (its failure added to the one of the clean-up)
        ToolkitProbe.assertToolkitFree(error);
        if (error != null) {
            throw error;
        }
    }

    // ------------------------------------------------------------------
    // a_: every part

    @Test
    public void a_everyPartOfTheModelIsShown() {
        MWindow window = mainWindow();
        assertNotNull("the workbench has its main window", window);
        List<MPart> parts = ui(() -> window.getContext().get(EModelService.class).findElements(window, null, MPart.class,
                null));
        Set<String> ids = new TreeSet<>();
        for (MPart part : parts) {
            ids.add(part.getElementId());
        }
        assertTrue("the model has every part of Application.e4xmi: " + ids, ids.containsAll(MODEL_PARTS));
        for (MPart part : parts) {
            String id = part.getElementId();
            ui(() -> {
                if (!part.isToBeRendered()) {
                    part.setToBeRendered(true);
                }
                partService().showPart(part, PartState.ACTIVATE);
                return null;
            });
            waitFor("the part " + id + " is created", () -> ui(() -> part.getObject() != null //$NON-NLS-1$
                    && part.getWidget() != null), TIMEOUT_MS);
        }
        LOGGER.info("T145: {} parts shown ({})", parts.size(), caseOpen ? "with a case" : "empty workbench"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        restoreTheParts();
        ToolkitProbe.assertToolkitFree();
    }

    // ------------------------------------------------------------------
    // b_: the keyboard of SWTBot

    @Test
    public void b_theKeysOfSwtBotAreSwtEventsSentToTheWidget() {
        assertEquals("the harness pins the keyboard of SWT events (pom argLine)", MockKeyboardStrategy.class.getName(),
                SWTBotPreferences.KEYBOARD_STRATEGY);
        assertEquals("the harness pins a layout SWTBot has (pom argLine)", "EN_US", SWTBotPreferences.KEYBOARD_LAYOUT); //$NON-NLS-1$
        List<String> keys = new CopyOnWriteArrayList<>();
        Shell shell = ui(() -> {
            Shell made = new Shell(Display.getDefault(), SWT.SHELL_TRIM);
            made.setText("T145 keys"); //$NON-NLS-1$
            made.setLayout(new FillLayout());
            Text text = new Text(made, SWT.SINGLE | SWT.BORDER);
            // the strategy sends the character and the modifiers; its key code is always 0
            text.addListener(SWT.KeyDown, event -> keys.add(((event.stateMask & SWT.CTRL) != 0 ? "ctrl+" : "") //$NON-NLS-1$ //$NON-NLS-2$
                    + (event.character == 0 ? "" : String.valueOf(event.character)) //$NON-NLS-1$
                    + (event.keyCode == 0 ? "" : "#" + event.keyCode))); //$NON-NLS-1$ //$NON-NLS-2$
            made.setSize(240, 80);
            made.setLocation(40, 40);
            made.open();
            return made;
        });
        try {
            Text text = ui(() -> (Text) shell.getChildren()[0]);
            Keyboard keyboard = KeyboardFactory.getDefaultKeyboard(text, null);
            keyboard.typeText("iped", 0); //$NON-NLS-1$
            keyboard.pressShortcut(SWT.CTRL, 'a');
            waitFor("the text gets the keys", () -> keys.size() >= 5, TIMEOUT_MS); //$NON-NLS-1$
            assertEquals("the typed characters reach the listeners of the widget", List.of("i", "p", "e", "d"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    keys.subList(0, 4));
            assertEquals("one key event for the shortcut: " + keys, 5, keys.size());
            assertTrue("the shortcut reaches the listeners with the modifier: " + keys, keys.get(4).startsWith("ctrl+")); //$NON-NLS-1$
            LOGGER.info("T145: the keys of the Mock strategy as the widget got them: {}", keys); //$NON-NLS-1$
        } finally {
            ui(() -> {
                shell.dispose();
                return null;
            });
        }
        ToolkitProbe.assertToolkitFree();
    }

    // ------------------------------------------------------------------
    // c_: the dialogs without a case

    @Test
    public void c_theDialogsOfTheFileAndHelpMenusOpenAndClose() {
        String noInstall = Messages.getString("CaseCreation.noInstall.title"); //$NON-NLS-1$
        Shell wizard = openFromMenu("RcpMenu.File", "RcpMenu.NewCase", Messages.getString("NewCaseWizard.title"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                noInstall);
        LOGGER.info("T145: File > New Case opened \"{}\"", ui(wizard::getText)); //$NON-NLS-1$
        closeShell(wizard);
        Shell profiles = openFromMenu("RcpMenu.File", "RcpMenu.ManageProfiles", //$NON-NLS-1$ //$NON-NLS-2$
                Messages.getString("ProfileManager.shell.title"), noInstall); //$NON-NLS-1$
        LOGGER.info("T145: File > Manage Profiles opened \"{}\"", ui(profiles::getText)); //$NON-NLS-1$
        closeShell(profiles);
        Shell about = openFromMenu("RcpMenu.Help", "RcpMenu.About", Messages.getString("RcpAbout.dialogTitle")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        new SWTBotShell(about).bot().button(Messages.getString("RcpAbout.installationDetails")).click(); //$NON-NLS-1$
        closeShell(waitForShell(Messages.getString("RcpAbout.detailsTitle"))); //$NON-NLS-1$
        closeShell(about);
        ToolkitProbe.assertToolkitFree();
    }

    // ------------------------------------------------------------------
    // d_: the dialogs of the case

    @Test
    public void d_theDialogsOfTheCaseOpenAndClose() throws Exception {
        assumeTrue("the variant without a case has no dialog of the case", caseOpen);
        SWTBotTable table = SearchBarDriver.runSearch(bot, "", TIMEOUT_MS); //$NON-NLS-1$
        assertTrue("the case has items", table.rowCount() > 0);
        table.select(0);

        table.contextMenu().menu(legacy("MenuClass.ManageBookmarks")).click(); //$NON-NLS-1$
        closeShell(waitForShell(legacy("BookmarksManager.Title"))); //$NON-NLS-1$

        table.contextMenu(legacy("MenuClass.GenerateReport")).click(); //$NON-NLS-1$
        closeShell(waitForShell(legacy("ReportDialog.Title"))); //$NON-NLS-1$

        table.contextMenu().menu(legacy("MenuClass.ManageColumns")) //$NON-NLS-1$
                .menu(legacy("MenuClass.ManageVisibleCols")).click(); //$NON-NLS-1$
        closeShell(waitForShell(legacy("MenuClass.ManageColumns"))); //$NON-NLS-1$

        // the export of the properties of the highlighted items, cancelled: the folder is given, so no
        // native chooser opens (ExportMenusTest), and nothing is written in it
        Path exportFolder = Files.createTempDirectory("iped-rcp-t145-export-"); //$NON-NLS-1$
        String exportBefore = System.getProperty(ExportActions.EXPORT_DIR_PROP);
        System.setProperty(ExportActions.EXPORT_DIR_PROP, exportFolder.toString());
        try {
            table.contextMenu(legacy("MenuClass.ExportProps.Highlighed")).click(); //$NON-NLS-1$
            closeShell(waitForShell(ExportPropertiesDialog.title()));
            assertTrue("a cancelled export writes nothing", isEmpty(exportFolder));
        } finally {
            if (exportBefore == null) {
                System.clearProperty(ExportActions.EXPORT_DIR_PROP);
            } else {
                System.setProperty(ExportActions.EXPORT_DIR_PROP, exportBefore);
            }
            deleteTree(exportFolder);
        }

        openAndCloseTheBfacWindow(table);
        openAndCancelTheTileSources();
        openAndCancelTheIntervals();
        restoreTheParts();
        ToolkitProbe.assertToolkitFree();
    }

    /**
     * The BFAC window (task T114) from the menu of the table: the client
     * configured first under the test home, on the UI thread with no Job
     * running (as {@code BfacClientTest}), its backend a fake server of the
     * loopback, never the internal default.
     */
    private void openAndCloseTheBfacWindow(SWTBotTable table) throws Exception {
        String testHome = System.getProperty(BfacHome.HOME_PROP);
        assertNotNull("the harness gives the BFAC client a test home (-D" + BfacHome.HOME_PROP + ")", testHome);
        Path realBfac = Path.of(System.getProperty("user.home"), ".bfac"); //$NON-NLS-1$ //$NON-NLS-2$
        boolean realBefore = Files.exists(realBfac);
        long idleDeadline = System.currentTimeMillis() + 60_000;
        while (!Job.getJobManager().isIdle() && System.currentTimeMillis() < idleDeadline) {
            Thread.sleep(50);
        }
        BfacConfig config = ui(BfacHome::config);
        assertTrue("the folder of the client is under the test home: " + config.getBfacFolder(),
                config.getBfacFolder().startsWith(Path.of(testHome).toAbsolutePath()));
        config.clearCredentials();
        config.saveConfig(new JsonObject());
        bfacServer = FakeBfacServer.start();
        BFACClientConfig bfac = bfacConfig();
        bfacBefore = new String[] { String.valueOf(bfac.isEnabled()), bfac.getBaseUrl(),
                String.valueOf(bfac.getMaxConcurrentUploads()) };
        configureBfac(true, bfacServer.baseUrl(), 3);
        String baseUrl = bfacConfig().getBaseUrl();
        assertTrue("the client goes to the loopback only: " + baseUrl,
                InetAddress.getByName(URI.create(baseUrl).getHost()).isLoopbackAddress());
        table.contextMenu(legacy("MenuClass.OpenBfacClient")).click(); //$NON-NLS-1$
        Shell window = waitForShell(iped.bfac.localization.Messages.getString("BfacDialog.Title")); //$NON-NLS-1$
        waitFor("the BFAC window settles on a page", () -> ui(() -> BfacDialog.current() != null //$NON-NLS-1$
                && BfacDialog.current().getShell() == window && BfacDialog.current().currentPage() != null), TIMEOUT_MS);
        LOGGER.info("T145: the BFAC window shows the page {}", ui(() -> BfacDialog.current().currentPage())); //$NON-NLS-1$
        closeShell(window);
        restoreBfac();
        assertEquals("the real ~/.bfac of the user is untouched", realBefore, Files.exists(realBfac));
    }

    /** "Change tile server" of the map page (the toolbar of the legacy map), cancelled. */
    private void openAndCancelTheTileSources() {
        ui(() -> partService().showPart(MapPart.PART_ID, PartState.ACTIVATE));
        MapPart map = part(MapPart.PART_ID, MapPart.class);
        waitFor("the map page loads", () -> ui(() -> map.bridge() != null && map.bridge().isReady()), TIMEOUT_MS); //$NON-NLS-1$
        TileSource before = ui(map::source);
        ui(() -> map.surface().browser().execute("window.app.getMap().fireChangeTileServer();")); //$NON-NLS-1$
        closeShell(waitForShell(Messages.getString(GeoMarkerBatches.GEO_BUNDLE, "JMapOptionsPane.title"))); //$NON-NLS-1$
        assertEquals("cancelling the dialog keeps the source", before, ui(map::source));
    }

    /** "Open intervals dialog" of the menu of the chart, its native popup replaced by the opener of the tests. */
    private void openAndCancelTheIntervals() {
        ui(() -> partService().showPart(TIMELINE_PART_ID, PartState.ACTIVATE));
        TimelinePart timeline = part(TIMELINE_PART_ID, TimelinePart.class);
        waitFor("the chart of the timeline is made", () -> ui(() -> timeline.canvas() != null), TIMEOUT_MS); //$NON-NLS-1$
        List<Menu> opened = new CopyOnWriteArrayList<>();
        Consumer<Menu> previous = ui(() -> TimelineMenus.setOpener(opened::add));
        try {
            bot.buttonWithId(TimelineCanvas.MENU_BUTTON_ID).click();
            waitFor("the menu of the chart opens", () -> !opened.isEmpty(), TIMEOUT_MS); //$NON-NLS-1$
            Menu menu = opened.get(opened.size() - 1);
            MenuItem open = ui(() -> {
                for (MenuItem item : menu.getItems()) {
                    if ("TimeLineGraph.openIntervalsDialogMenu".equals(item.getData(TimelineMenus.KEY))) { //$NON-NLS-1$
                        return item;
                    }
                }
                return null;
            });
            assertNotNull("the menu of the chart opens the dialog of the intervals", open);
            Display.getDefault().asyncExec(() -> {
                if (!open.isDisposed()) {
                    open.notifyListeners(SWT.Selection, new Event());
                }
            });
            closeShell(waitForShell(Messages.getString("IntervalDefinitionDialog.Title"))); //$NON-NLS-1$
        } finally {
            ui(() -> TimelineMenus.setOpener(previous));
        }
    }

    // ------------------------------------------------------------------
    // e_: one item of every MIME family

    @Test
    public void e_oneItemOfEveryMimeFamilyIsShown() throws Exception {
        assumeTrue("the variant without a case has no item", caseOpen);
        String install = System.getProperty("iped.install.dir"); //$NON-NLS-1$
        assumeTrue("set -Diped.install.dir=<release> to process the synthetic case",
                install != null && !install.isBlank());
        Path installRoot = Path.of(install.trim()).toAbsolutePath().normalize();
        assumeTrue("no iped.jar in " + installRoot, Files.isRegularFile(installRoot.resolve("iped.jar"))); //$NON-NLS-1$
        // only the office of the legs: OfficeInstallation.find() without the property would read
        // (or extract into) the folder of the home
        String explicit = System.getProperty(OfficeInstallation.PATH_PROP);
        OfficeInstallation office = explicit == null || explicit.isBlank() ? null
                : OfficeInstallation.find().orElse(null);
        Path synthetic = OfficeFixtures.syntheticCase(office, installRoot);
        ICaseSessionManager sessions = sessions();
        referenceCase = sessions.getCasePaths();
        referenceFiles = CaseBookmarkFiles.snapshot(referenceCase);
        sessions.close();
        referenceClosed = true;
        // the driver waits on the results table, which the Preview hides in the same stack
        restoreTheParts();
        SearchBarDriver.openCase(MainWindow.bot(), List.of(synthetic), OPEN_TIMEOUT_MS);

        Map<String, ItemId> byName = syntheticItems();
        Map<String, ItemId> families = new LinkedHashMap<>();
        for (String name : List.of(OfficeFixtures.IMAGE_PNG, OfficeFixtures.IMAGE_JPEG, OfficeFixtures.IMAGE_GIF,
                OfficeFixtures.IMAGE_TIFF, OfficeFixtures.CAD_DWG, OfficeFixtures.HTML_PAGE, OfficeFixtures.MAIL_EML,
                OfficeFixtures.OUTLOOK_MSG, OfficeFixtures.DOCUMENT_PDF, OfficeFixtures.AUDIO_WAV,
                OfficeFixtures.PLAIN_TEXT)) {
            families.put(name, named(byName, name));
        }
        for (String chat : CHAT_TYPES) {
            families.put(chat, firstOfType(chat, true));
        }
        families.put("a referenced file the case does not have", firstOfType(OfficeFixtures.KNOWN_MET_ENTRY, false)); //$NON-NLS-1$
        if (office != null) {
            for (String name : List.of(OfficeFixtures.TEXT_DOCX, OfficeFixtures.SHEETS_XLSX,
                    OfficeFixtures.SLIDES_PPTX, OfficeFixtures.DRAWING_DXF)) {
                families.put(name, named(byName, name));
            }
        }
        PreviewViewerPart preview = usePreview();
        ViewerLoadCoordinator coordinator = ui(preview::coordinator);
        List<String> shown = new ArrayList<>();
        for (Map.Entry<String, ItemId> family : families.entrySet()) {
            ui(() -> partService().showPart(PREVIEW_PART_ID, PartState.ACTIVATE));
            select(null);
            select(family.getValue());
            ItemId item = family.getValue();
            waitFor("the Preview shows " + family.getKey(), () -> ui(() -> { //$NON-NLS-1$
                ViewerInput input = preview.multiViewer().shownInput();
                return input != null && item.equals(input.itemId()) && coordinator.isCurrent(input)
                        && !coordinator.isPending();
            }), TIMEOUT_MS);
            shown.add(family.getKey());
        }
        select(families.get(OfficeFixtures.IMAGE_PNG));
        for (String partId : CONTENT_PARTS) {
            ui(() -> partService().showPart(partId, PartState.ACTIVATE));
            waitFor("the part " + partId + " is created", () -> ui(() -> { //$NON-NLS-1$
                MPart part = partService().findPart(partId);
                return part != null && part.getObject() != null && part.getWidget() != null;
            }), TIMEOUT_MS);
        }
        LOGGER.info("T145: the Preview showed {} families of the synthetic case (office {}): {}", shown.size(), //$NON-NLS-1$
                office == null ? "absent" : "present", shown); //$NON-NLS-1$ //$NON-NLS-2$
        restoreTheParts();
        ToolkitProbe.assertToolkitFree();
    }

    // ------------------------------------------------------------------
    // f_: the probe sees what it denies

    @Test
    public void f_theProbeSeesWhatItDeniesOnce() throws Exception {
        ToolkitProbe.assertToolkitFree();
        java.util.concurrent.CountDownLatch stop = new java.util.concurrent.CountDownLatch(1);
        Thread toolkitNamed = new Thread(() -> {
            try {
                stop.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "AWT-EventQueue-T145"); //$NON-NLS-1$
        toolkitNamed.setDaemon(true);
        toolkitNamed.start();
        try {
            // loaded, not initialized: the bridge class of the SWT fragment
            Class.forName(ToolkitProbe.SWT_AWT, false, AllPartsToolkitTest.class.getClassLoader());
            // initialized: the sentinel of the probe, denied like the AWT and Swing component classes,
            // which stay uninitialized for the classes that run after this one
            Class.forName(ToolkitProbe.InitSentinel.class.getName(), true, AllPartsToolkitTest.class.getClassLoader());
            List<String> wanted = List.of("\"AWT-EventQueue-T145\"", ToolkitProbe.SWT_AWT, //$NON-NLS-1$
                    "'" + ToolkitProbe.INIT_SENTINEL + "'"); //$NON-NLS-1$ //$NON-NLS-2$
            AtomicReference<String> report = new AtomicReference<>("");
            waitFor("the probe reports the thread, the load and the initialization", () -> { //$NON-NLS-1$
                try {
                    ToolkitProbe.assertToolkitFree();
                } catch (AssertionError e) {
                    report.set(report.get() + e.getMessage());
                }
                return wanted.stream().allMatch(report.get()::contains);
            }, TIMEOUT_MS);
            LOGGER.info("T145: the probe reported what the leg made: {}", report.get().replace('\n', ' ')); //$NON-NLS-1$
        } finally {
            stop.countDown();
            toolkitNamed.join(10_000);
        }
        // each reported once: the next call sees nothing new
        ToolkitProbe.assertToolkitFree();
    }

    // ------------------------------------------------------------------
    // the synthetic case

    /** The items of the open case by name (no subitems). */
    private static Map<String, ItemId> syntheticItems() throws IOException {
        IPEDMultiSource source = sessions().getSession().getSource();
        IPEDSearcher searcher = new IPEDSearcher(source, new MatchAllDocsQuery());
        searcher.setRewritequery(false);
        MultiSearchResult result = searcher.multiSearch();
        ItemAccessService access = service(ItemAccessService.class);
        Map<String, ItemId> items = new LinkedHashMap<>();
        for (int i = 0; i < result.getLength(); i++) {
            IItemId engineId = result.getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item != null && !item.isSubItem()) {
                items.putIfAbsent(item.getName(), id);
            }
        }
        return items;
    }

    private static ItemId named(Map<String, ItemId> items, String name) {
        ItemId id = items.get(name);
        assertNotNull("the synthetic case has " + name + ": " + items.keySet(), id);
        return id;
    }

    /** The first item of the open case of {@code type}, or a failure when it has none. */
    private static ItemId firstOfType(String type, boolean requiresContent) throws IOException {
        List<ItemId> found = itemsOfTypes(List.of(type), requiresContent);
        assertFalse("the synthetic case has an item of " + type, found.isEmpty());
        return found.get(0);
    }

    /** Items of the open case of one of {@code types} (exact content type), at most one. */
    private static List<ItemId> itemsOfTypes(Collection<String> types, boolean requiresContent) throws IOException {
        IPEDMultiSource source = sessions().getSession().getSource();
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        for (String type : types) {
            query.add(SortedDocValuesField.newSlowExactQuery(BasicProps.CONTENTTYPE, new BytesRef(type)), Occur.SHOULD);
        }
        IPEDSearcher searcher = new IPEDSearcher(source, query.build());
        searcher.setRewritequery(false);
        MultiSearchResult result = searcher.multiSearch();
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        for (int i = 0; i < result.getLength() && found.isEmpty(); i++) {
            IItemId engineId = result.getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item == null || item.isDir()) {
                continue;
            }
            if (requiresContent && (item.getLength() == null || item.getLength() <= 0 || item.getLength() > MAX_BYTES)) {
                continue;
            }
            found.add(id);
        }
        return found;
    }

    /** The other UI tests of this workbench expect the copy of the case open. */
    private static void openTheReferenceCaseAgain() throws Exception {
        if (!referenceClosed) {
            return;
        }
        referenceClosed = false;
        List<Throwable> failures = new ArrayList<>();
        ICaseSessionManager sessions = sessions();
        attempt(failures, () -> {
            if (sessions.getState() == SessionState.READY) {
                sessions.close();
            }
        });
        // the copy reads its bookmark files as they were before its close
        attempt(failures, () -> referenceFiles.restore());
        attempt(failures, () -> SearchBarDriver.openCase(MainWindow.bot(), referenceCase, OPEN_TIMEOUT_MS));
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the copy of the case was not opened again: " + failures.get(0));
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    // ------------------------------------------------------------------
    // BFAC

    private static BFACClientConfig bfacConfig() {
        BFACClientConfig config = ConfigurationManager.get().findObject(BFACClientConfig.class);
        assertNotNull("the case configuration has the BFAC client", config);
        return config;
    }

    /** The BFAC configuration of the case, changed in memory only (as {@code BfacClientTest}). */
    private static void configureBfac(boolean enabled, String baseUrl, int maxConcurrentUploads) {
        UTF8Properties properties = new UTF8Properties();
        properties.setProperty("enableBFACClient", String.valueOf(enabled)); //$NON-NLS-1$
        properties.setProperty("baseUrl", baseUrl); //$NON-NLS-1$
        properties.setProperty("maxConcurrentUploads", String.valueOf(maxConcurrentUploads)); //$NON-NLS-1$
        bfacConfig().processProperties(properties);
    }

    /** Closes a BFAC window left open, puts the configuration back and stops the fake server. */
    private static void restoreBfac() throws Exception {
        Shell window = ui(() -> BfacDialog.current() == null ? null : BfacDialog.current().getShell());
        if (window != null) {
            closeShell(window);
        }
        if (bfacBefore != null) {
            String[] before = bfacBefore;
            bfacBefore = null;
            configureBfac(Boolean.parseBoolean(before[0]), before[1], Integer.parseInt(before[2]));
        }
        if (bfacServer != null) {
            FakeBfacServer server = bfacServer;
            bfacServer = null;
            server.close();
        }
    }

    // ------------------------------------------------------------------
    // the workbench

    /** Shows the Preview and takes its part, the viewer fixed off. */
    private static PreviewViewerPart usePreview() {
        ui(() -> partService().showPart(PREVIEW_PART_ID, PartState.ACTIVATE));
        PreviewViewerPart preview = part(PREVIEW_PART_ID, PreviewViewerPart.class);
        ViewerLoadCoordinator coordinator = ui(preview::coordinator);
        assertNotNull("the preview part has a coordinator", coordinator);
        ui(() -> {
            coordinator.setViewerFixed(false);
            return null;
        });
        return preview;
    }

    /** Clears the selection and puts the parts and the tabs of the stacks back. */
    private static void restoreTheParts() {
        MWindow main = mainWindow();
        if (main == null) {
            return;
        }
        ui(() -> {
            EPartService parts = main.getContext().get(EPartService.class);
            main.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY,
                    new SelectionContext(null, List.of(), RESULTS_PART_ID));
            parts.showPart(RELATED_PART_ID, PartState.VISIBLE);
            parts.showPart(RESULTS_PART_ID, PartState.ACTIVATE);
            return null;
        });
    }

    /** Publishes a selection like the results table (null: empty selection). Not on the UI thread. */
    private static void select(ItemId item) {
        ui(() -> {
            SelectionContext selection = item == null ? new SelectionContext(null, List.of(), RESULTS_PART_ID)
                    : new SelectionContext(item, List.of(item), RESULTS_PART_ID);
            mainWindow().getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
            return null;
        });
    }

    private static <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("part " + partId + " is created as " + type.getSimpleName(), () -> { //$NON-NLS-1$ //$NON-NLS-2$
            object.set(ui(() -> {
                MPart part = partService().findPart(partId);
                return part == null ? null : part.getObject();
            }));
            return type.isInstance(object.get());
        }, TIMEOUT_MS);
        return type.cast(object.get());
    }

    private static EPartService partService() {
        return mainWindow().getContext().get(EPartService.class);
    }

    private static MWindow mainWindow() {
        return ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
    }

    /** Clicks <b>menu ▸ item</b> of the main window and waits for a shell with one of {@code titles}. */
    private static Shell openFromMenu(String menuKey, String itemKey, String... titles) {
        new SWTBotShell(MainWindow.shell()).menu().menu(Messages.getString(menuKey), Messages.getString(itemKey))
                .click();
        return waitForShell(titles);
    }

    /** The visible shell with one of {@code titles}, once it shows. */
    private static Shell waitForShell(String... titles) {
        List<String> wanted = List.of(titles);
        AtomicReference<Shell> found = new AtomicReference<>();
        waitFor("a shell titled " + wanted, () -> { //$NON-NLS-1$
            found.set(ui(() -> {
                for (Shell shell : Display.getDefault().getShells()) {
                    if (!shell.isDisposed() && shell.isVisible() && wanted.contains(shell.getText())) {
                        return shell;
                    }
                }
                return null;
            }));
            return found.get() != null;
        }, TIMEOUT_MS);
        return found.get();
    }

    /** Closes {@code shell} as its close box does (a dialog cancels) and waits until it is gone. */
    private static void closeShell(Shell shell) {
        Display.getDefault().asyncExec(() -> {
            if (!shell.isDisposed()) {
                shell.close();
            }
        });
        waitFor("the shell closes", () -> ui(shell::isDisposed), TIMEOUT_MS); //$NON-NLS-1$
    }

    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private static boolean isEmpty(Path folder) throws IOException {
        try (var entries = Files.list(folder)) {
            return entries.findAny().isEmpty();
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    LOGGER.warn("Could not delete {}: {}", path, e.toString()); //$NON-NLS-1$
                }
            });
        } catch (IOException e) {
            LOGGER.warn("Could not walk {}: {}", root, e.toString()); //$NON-NLS-1$
        }
    }

    private interface Step {
        void run() throws Exception;
    }

    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Throwable t) {
            failures.add(t);
        }
    }

    private static ICaseSessionManager sessions() {
        return service(ICaseSessionManager.class);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(AllPartsToolkitTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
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
}
