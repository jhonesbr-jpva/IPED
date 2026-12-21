package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTableItem;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IBookmarks;
import iped.engine.data.BitmapBookmarks;
import iped.engine.data.IPEDSource;
import iped.engine.task.index.IndexItem;
import iped.engine.util.Util;
import iped.properties.BasicProps;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.export.ReportPropertySelection;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.views.ResultMenu;
import iped.rcp.views.export.ExportPropertiesDialog;
import iped.rcp.views.report.ReportWizard;

/**
 * SWTBot test of task T190 (parity inventory EX-03): the options page of the
 * report wizard has the legacy label and "Properties" button of
 * {@code ReportDialog}, which opens "Choose Properties" of the report (the
 * legacy {@code ColumnsSelectReportUI}) over the file the report generation
 * reads:
 * <ul>
 * <li>without a file, the dialog checks the basic properties of the report and
 * nothing else, has no "Select visible columns" button, and shows the path and
 * the item identifier checked and disabled: checking them off does
 * nothing;</li>
 * <li>OK saves the choice, in the legacy format: what was checked and the two
 * required properties;</li>
 * <li>the dialog opens again with the saved choice, and closing it keeps the
 * file;</li>
 * <li>a choice the legacy dialog saved ({@code Util.writeObject} of a
 * {@link TreeSet}) is the one the dialog opens with, with the required
 * properties checked even when the file lacks them;</li>
 * <li>without a case the button is disabled, and the saved choice stays as
 * it was (review of wave 4 lane C).</li>
 * </ul>
 * The harness replaces the file ({@code -Diped.rcp.reportprops.file}, the
 * {@code target/} of this module): the test fails rather than touch the
 * {@code ~/.iped/reportProps.dat} of the user, and puts the file back as it
 * found it. The report itself, with the chosen properties, is the parity
 * harness ({@code ExportParityTest}).
 *
 * <p>
 * Task T226 (inventory EX-03): the bookmark table of the wizard opens with the
 * report mark of each bookmark of the case and writes each click to the case,
 * which the wizard opened again shows; without a case the menu item that opens
 * the wizard is disabled, and "Finish" of a wizard without a case runs nothing.
 * The bookmarks of the test are deleted and the bookmark files of the case
 * copy put back ({@link CaseBookmarkFiles}). The engine of the Swing UI
 * reading the marks the RCP wrote is the parity harness
 * {@code BookmarkReportMarkRoundTripTest}.
 *
 * <p>
 * Task T259 (inventory EX-03): the bookmark table is the legacy one, in the
 * order of the collator, with the icon of each bookmark, without the column of
 * counts, with the "ThumbsOnly" box toggled by a click and by the space bar,
 * and with the header box that marks or unmarks every bookmark, each mark
 * written to the case.
 */
public class ReportPropertiesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReportPropertiesTest.class);

    private static final long TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key";
    private static final String EVENT_DATA = "org.eclipse.e4.data";

    /** The bookmarks of the T226 test: one marked for the report, one not. */
    private static final String IN_REPORT = "T226 no relatório";
    private static final String OUT_OF_REPORT = "T226 fora do relatório";

    /**
     * The bookmarks of the T259 test in the order of the collator, which the
     * natural order of the names does not follow: there the capitals come
     * before the small letters and the accented letters after "z".
     */
    private static final List<String> COLLATED = List.of("T259 abc", "T259 Acao", "T259 ação", "T259 beta",
            "T259 Zeta");

    /** The colors of two of the T259 bookmarks (legacy standard colors); the others have none. */
    private static final int ACAO_COLOR = 0x26A65B;
    private static final int BETA_COLOR = 0xCF000F;

    /** The opaque pixels of its color an icon must have (as {@code TableIconsTest}). */
    private static final int MIN_PIXELS = 10;

    /** Folder of the evidence screenshots of task T259, under {@code target/}. */
    private static final String SCREENSHOT_DIR = "t259-screenshots";

    /** The results part ({@code ResultsTablePart}; contract of the tests with the views bundle). */
    private static final String RESULTS_PART_ID = TextHitsViewerTest.RESULTS_PART_ID;
    private static final String TABLE_ID = "iped.rcp.views.results.table";

    /**
     * The widgets of the main window, looked up under its shell
     * ({@link MainWindow}, task T232): a bot of the active shell finds nothing
     * while another window of the desktop is in front (FacetPanelTest).
     */
    private final SWTBot bot = MainWindow.bot();
    private MWindow window;
    private Path file;
    private byte[] before;
    private boolean recorded;

    @Before
    public void recordTheFile() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        file = ReportPropertySelection.file().toPath().toAbsolutePath();
        Path userFile = Path.of(System.getProperty("user.home")).resolve(ReportPropertySelection.HOME_FILE)
                .toAbsolutePath();
        assertNotEquals("the harness must replace the file of the user (-D" + ReportPropertySelection.FILE_PROP
                + ")", userFile, file);
        before = Files.exists(file) ? Files.readAllBytes(file) : null;
        recorded = true;
        window = findMainWindow();
        assertNotNull("main window model not found", window);
        UIThreadRunnable.syncExec((VoidResult) () -> window.getContext().get(EPartService.class)
                .showPart(RESULTS_PART_ID, PartState.ACTIVATE));
    }

    @After
    public void putTheFileBack() throws Exception {
        closeOpenDialogs();
        if (recorded) {
            if (before == null) {
                Files.deleteIfExists(file);
            } else {
                Files.write(file, before);
            }
        }
    }

    @Test
    public void thePropertiesButtonChoosesThePropertiesOfTheReport() throws Exception {
        Files.deleteIfExists(file);
        SWTBotShell wizard = openTheWizard();
        assertNotNull("the legacy label of the button", wizard.bot().label(legacy("ReportDialog.PropertiesLabel")));
        SWTBotButton properties = wizard.bot().buttonWithId(ReportWizard.PROPERTIES_BUTTON_WIDGET_ID);
        assertEquals("the legacy text of the button", legacy("ReportDialog.PropertiesButton"), properties.getText());

        // without a file: the basic properties of the report, the required ones locked
        properties.click();
        SWTBotShell dialog = waitForShell(ExportPropertiesDialog.title());
        assertFalse("the report dialog has no \"Select visible columns\"",
                hasButton(dialog, legacy("ColumnsManager.SelectVisible")));
        SWTBotTable list = showAllFields(dialog);
        Map<String, Boolean> shown = checks(list);
        assertTrue("the fields of the case are listed", shown.size() > ReportPropertySelection.BASIC.size());
        for (Map.Entry<String, Boolean> field : shown.entrySet()) {
            assertEquals("checked without a file: " + field.getKey(),
                    ReportPropertySelection.BASIC.contains(field.getKey()), field.getValue());
        }
        for (String required : ReportPropertySelection.REQUIRED) {
            assertTrue("the case lists " + required, shown.containsKey(required));
            assertTrue(required + " is shown disabled", shownDisabled(list, required));
            list.getTableItem(FieldGroups.labelOf(required)).uncheck();
            assertTrue(required + " cannot be unchecked", list.getTableItem(FieldGroups.labelOf(required)).isChecked());
        }
        assertFalse("another field is shown enabled", shownDisabled(list, BasicProps.NAME));

        // a choice: two basic properties less, two others more
        list.getTableItem(FieldGroups.labelOf(BasicProps.HASH)).uncheck();
        list.getTableItem(FieldGroups.labelOf(BasicProps.ACCESSED)).uncheck();
        list.getTableItem(FieldGroups.labelOf(BasicProps.CONTENTTYPE)).check();
        list.getTableItem(FieldGroups.labelOf(IndexItem.EXT)).check();
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        waitUntil("the dialog must close", () -> !dialog.isOpen());
        TreeSet<String> choice = new TreeSet<>(ReportPropertySelection.BASIC);
        choice.removeAll(Set.of(BasicProps.HASH, BasicProps.ACCESSED));
        choice.addAll(Set.of(BasicProps.CONTENTTYPE, IndexItem.EXT));
        assertEquals("the saved choice", choice, ReportPropertySelection.load(file.toFile()));
        assertEquals("the legacy format", choice, Util.readObject(file.toString()));
        byte[] saved = Files.readAllBytes(file);

        // the dialog opens with the saved choice; closing it keeps the file
        properties.click();
        SWTBotShell again = waitForShell(ExportPropertiesDialog.title());
        assertEquals("the saved choice when the dialog opens again", choice,
                checked(checks(showAllFields(again))));
        again.close();
        waitUntil("the dialog must close", () -> !again.isOpen());
        assertArrayEquals("closing the dialog keeps the file", saved, Files.readAllBytes(file));

        // a choice the legacy dialog saved, without the required properties
        TreeSet<String> legacyChoice = new TreeSet<>(List.of(BasicProps.NAME, BasicProps.CATEGORY));
        Util.writeObject(legacyChoice, file.toString());
        properties.click();
        SWTBotShell legacyDialog = waitForShell(ExportPropertiesDialog.title());
        TreeSet<String> expected = new TreeSet<>(legacyChoice);
        expected.addAll(ReportPropertySelection.REQUIRED);
        assertEquals("the choice of the legacy file, with the required properties", expected,
                checked(checks(showAllFields(legacyDialog))));
        legacyDialog.close();
        waitUntil("the dialog must close", () -> !legacyDialog.isOpen());

        wizard.bot().button(IDialogConstants.CANCEL_LABEL).click();
        waitUntil("the wizard must close", () -> !wizard.isOpen());
    }

    /**
     * Without a case the "Properties" button is disabled (review of wave 4
     * lane C): the legacy dialog exists only with a case, and the dialog of
     * the RCP lists the fields of the case, so without one its OK would replace
     * the saved choice by the few fields known without a case. The wizard is
     * opened over a session manager with no case, as the menu of an empty
     * table opens it; the saved choice stays as it was.
     */
    @Test
    public void withoutACaseThePropertiesButtonIsDisabled() throws Exception {
        TreeSet<String> choice = new TreeSet<>(List.of(BasicProps.NAME, BasicProps.PATH, IndexItem.ID_IN_SOURCE,
                "image:Make")); //$NON-NLS-1$
        Util.writeObject(choice, file.toString());
        byte[] saved = Files.readAllBytes(file);
        ICaseSessionManager noCase = (ICaseSessionManager) Proxy.newProxyInstance(
                ICaseSessionManager.class.getClassLoader(), new Class<?>[] { ICaseSessionManager.class },
                (proxy, method, args) -> noCaseAnswer(proxy, method, args));
        BookmarkService bookmarks = service(BookmarkService.class);
        Shell parent = sync(() -> (Shell) window.getWidget());
        UIThreadRunnable
                .asyncExec((VoidResult) () -> new WizardDialog(parent, new ReportWizard(noCase, bookmarks)).open());
        SWTBotShell wizard = waitForShell(legacy("ReportDialog.Title"));
        SWTBotButton properties = wizard.bot().buttonWithId(ReportWizard.PROPERTIES_BUTTON_WIDGET_ID);
        assertFalse("without a case the button is disabled", properties.isEnabled());
        // T226: without a case no bookmark is listed and "Finish" runs nothing
        assertEquals("without a case no bookmark is listed", 0,
                wizard.bot().tableWithId(ReportWizard.BOOKMARKS_TABLE_WIDGET_ID).rowCount());
        assertFalse("without a case \"Finish\" is disabled",
                wizard.bot().button(IDialogConstants.FINISH_LABEL).isEnabled());
        wizard.bot().button(IDialogConstants.CANCEL_LABEL).click();
        waitUntil("the wizard must close", () -> !wizard.isOpen());
        assertArrayEquals("the saved choice stays as it was", saved, Files.readAllBytes(file));
    }

    /**
     * Task T226 (inventory EX-03): the bookmark table opens with the report
     * mark of each bookmark of the case ({@code isInReport}, legacy
     * {@code ReportDialog.java:147-158}), and a click on a check box writes the
     * mark to the case at once, with one {@code bookmarks/CHANGED} (legacy
     * {@code setInReport} + {@code saveState()}, {@code :384-393}): the
     * bookmark file of the case has it, and the wizard cancelled and opened
     * again shows it. The bookmarks of the test are deleted and the bookmark
     * files put back.
     */
    @Test
    public void theBookmarkTableShowsAndWritesTheReportMarkOfTheCase() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        BookmarkService bookmarks = service(BookmarkService.class);
        CaseSession session = sessions.getSession();
        for (String name : List.of(IN_REPORT, OUT_OF_REPORT)) {
            assumeTrue("the case already has the bookmark " + name, !bookmarks.getBookmarkNames().contains(name));
        }
        Path caseDir = session.getCasePaths().get(0);
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(session.getCasePaths());
        List<String> changes = Collections.synchronizedList(new ArrayList<>());
        ServiceRegistration<EventHandler> counter = null;
        try {
            bookmarks.createBookmark(IN_REPORT);
            bookmarks.createBookmark(OUT_OF_REPORT);
            bookmarks.setInReport(session, IN_REPORT, true);
            assertTrue(bookmarks.isInReport(IN_REPORT));
            assertFalse("a new bookmark is out of the report", bookmarks.isInReport(OUT_OF_REPORT));

            // the table lists every bookmark of the case with its mark
            SWTBotShell wizard = openTheWizard();
            SWTBotTable table = wizard.bot().tableWithId(ReportWizard.BOOKMARKS_TABLE_WIDGET_ID);
            Map<String, Boolean> shown = rowChecks(table);
            assertEquals("every bookmark of the case is listed", new TreeSet<>(bookmarks.getBookmarkNames()),
                    new TreeSet<>(shown.keySet()));
            for (Map.Entry<String, Boolean> row : shown.entrySet()) {
                assertEquals("the report mark of " + row.getKey(), bookmarks.isInReport(row.getKey()), row.getValue());
            }
            assertEquals(Boolean.TRUE, shown.get(IN_REPORT));
            assertEquals(Boolean.FALSE, shown.get(OUT_OF_REPORT));

            // each click goes to the case: the mark, the change, the bookmark file
            counter = countBookmarkChanges(changes);
            itemOf(table, OUT_OF_REPORT).check();
            waitUntil("the click marks the bookmark for the report", () -> bookmarks.isInReport(OUT_OF_REPORT));
            waitUntil("the change of the bookmark is posted", () -> changes.contains(OUT_OF_REPORT));
            waitUntil("the bookmark file of the case has the mark",
                    () -> Boolean.TRUE.equals(savedInReport(caseDir, OUT_OF_REPORT)));
            itemOf(table, IN_REPORT).uncheck();
            waitUntil("the click takes the bookmark out of the report", () -> !bookmarks.isInReport(IN_REPORT));
            waitUntil("the change of the bookmark is posted", () -> changes.contains(IN_REPORT));
            waitUntil("the bookmark file of the case has the mark taken off",
                    () -> Boolean.FALSE.equals(savedInReport(caseDir, IN_REPORT)));
            assertEquals("one change per click: " + changes, 2, changes.size());

            // cancelled and opened again, the wizard shows the marks of the case
            wizard.bot().button(IDialogConstants.CANCEL_LABEL).click();
            waitUntil("the wizard must close", () -> !wizard.isOpen());
            assertTrue("cancelling keeps the mark", bookmarks.isInReport(OUT_OF_REPORT));
            SWTBotShell again = openTheWizard();
            Map<String, Boolean> reopened = rowChecks(again.bot().tableWithId(ReportWizard.BOOKMARKS_TABLE_WIDGET_ID));
            assertEquals("the mark written before", Boolean.TRUE, reopened.get(OUT_OF_REPORT));
            assertEquals("the mark taken off before", Boolean.FALSE, reopened.get(IN_REPORT));
            again.bot().button(IDialogConstants.CANCEL_LABEL).click();
            waitUntil("the wizard must close", () -> !again.isOpen());
        } finally {
            if (counter != null) {
                counter.unregister();
            }
            closeOpenDialogs();
            try {
                for (String name : List.of(IN_REPORT, OUT_OF_REPORT)) {
                    if (bookmarks.getBookmarkNames().contains(name)) {
                        bookmarks.deleteBookmark(name);
                    }
                }
                bookmarks.flush();
            } finally {
                files.restore();
            }
        }
    }

    /**
     * Task T259 (inventory EX-03): the bookmark table is the one of the legacy
     * {@code ReportDialog}.
     * <ul>
     * <li>The bookmarks of the case in the order of the collator
     * ({@code ReportDialog.java:150-151}), in the three legacy columns, without
     * the column of counts; each with the icon of its color, the default color
     * without one ({@code :193-203}).</li>
     * <li>The "ThumbsOnly" box, unchecked when the wizard opens, toggled by a
     * click on it and by the space bar on the selected row, which leaves the
     * check box of the row as it is; it stays in the wizard: no change goes to
     * the case. Ctrl+Space toggles the report mark of the selected row, written
     * to the case as a click on its check box.</li>
     * <li>The box in the header of the first column, unchecked when the wizard
     * opens, marks every bookmark and then unmarks them all
     * ({@code :170-191,264-268}): each mark is written to the case, with one
     * {@code bookmarks/CHANGED} per bookmark, and the engine reads it back from
     * the bookmark file of the copy; the wizard opened again shows the marks
     * and its boxes unchecked.</li>
     * </ul>
     * The keys and the clicks are events sent to the table, never global input
     * (task T145). The report marks of the bookmarks of the case are put back,
     * the bookmarks of the test deleted and the bookmark files put back
     * ({@link CaseBookmarkFiles}).
     */
    @Test
    public void theBookmarkTableIsTheLegacyOneWithItsHeaderBoxAndItsThumbsOnlyBox() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        BookmarkService bookmarks = service(BookmarkService.class);
        CaseSession session = sessions.getSession();
        for (String name : COLLATED) {
            assumeTrue("the case already has the bookmark " + name, !bookmarks.getBookmarkNames().contains(name));
        }
        Map<String, Boolean> marksBefore = new LinkedHashMap<>();
        for (String name : bookmarks.getBookmarkNames()) {
            marksBefore.put(name, bookmarks.isInReport(name));
        }
        Path caseDir = session.getCasePaths().get(0);
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(session.getCasePaths());
        List<String> changes = Collections.synchronizedList(new ArrayList<>());
        ServiceRegistration<EventHandler> counter = null;
        try {
            // created out of order, so the order of the table comes from its sort
            for (int index : new int[] { 4, 2, 0, 3, 1 }) {
                bookmarks.createBookmark(COLLATED.get(index));
            }
            String abc = COLLATED.get(0);
            String acao = COLLATED.get(1);
            String beta = COLLATED.get(3);
            bookmarks.setColor(acao, ACAO_COLOR);
            bookmarks.setColor(beta, BETA_COLOR);
            List<String> names = new ArrayList<>(bookmarks.getBookmarkNames());

            SWTBotShell wizard = openTheWizard();
            SWTBotTable table = wizard.bot().tableWithId(ReportWizard.BOOKMARKS_TABLE_WIDGET_ID);

            // the order of the collator; the three legacy columns, without the counts
            List<String> collated = new ArrayList<>(names);
            collated.sort(Collator.getInstance());
            List<String> rows = rowNames(table);
            assertEquals("the bookmarks of the case in the order of the collator", collated, rows);
            assertEquals("the bookmarks of the test in the order of the collator", COLLATED,
                    rows.stream().filter(COLLATED::contains).toList());
            assertNotEquals("the natural order of the names is another one", COLLATED,
                    new ArrayList<>(new TreeSet<>(COLLATED)));
            assertEquals("the three columns of the legacy table",
                    List.of("", legacy("ReportDialog.TableHeader1"), legacy("ReportDialog.TableHeader2")),
                    columnTexts(table));

            // the icon of the color of each bookmark, the default color without one
            for (String name : rows) {
                assertNotNull("the icon of " + name, cellImage(table, name, ReportWizard.NAME_COLUMN));
            }
            assertTrue("the icon of " + acao + " in its color",
                    countColor(cellImage(table, acao, ReportWizard.NAME_COLUMN), ACAO_COLOR) >= MIN_PIXELS);
            assertTrue("the icon of " + beta + " in its color",
                    countColor(cellImage(table, beta, ReportWizard.NAME_COLUMN), BETA_COLOR) >= MIN_PIXELS);
            assertTrue("the icon of " + abc + ", without a color, in the default one", countColor(
                    cellImage(table, abc, ReportWizard.NAME_COLUMN), BookmarkColors.DEFAULT) >= MIN_PIXELS);
            waitUntil("the screen shows the icon of " + acao + " in its color", () -> countColor(
                    onScreen(table, widget -> cellImageArea(widget, acao, ReportWizard.NAME_COLUMN)),
                    ACAO_COLOR) >= MIN_PIXELS);

            // "ThumbsOnly": unchecked boxes, toggled by a click and by the space bar
            counter = countBookmarkChanges(changes);
            for (String name : rows) {
                assertEquals("ThumbsOnly unchecked when the wizard opens: " + name, Boolean.FALSE,
                        thumbsOnly(table, name));
                ImageData box = cellImage(table, name, ReportWizard.THUMBS_ONLY_COLUMN);
                assertNotNull("the box of " + name, box);
                assertEquals("the unchecked box of " + name, 0, checkMarkPixels(box));
            }
            clickThumbsOnly(table, beta);
            assertEquals("a click checks the box", Boolean.TRUE, thumbsOnly(table, beta));
            assertTrue("the checked box",
                    checkMarkPixels(cellImage(table, beta, ReportWizard.THUMBS_ONLY_COLUMN)) > 0);
            waitUntil("the screen shows the checked box", () -> showsBox(onScreen(table,
                    widget -> cellImageArea(widget, beta, ReportWizard.THUMBS_ONLY_COLUMN)), true));
            clickThumbsOnly(table, beta);
            assertEquals("a click unchecks the box", Boolean.FALSE, thumbsOnly(table, beta));
            assertEquals("the unchecked box", 0,
                    checkMarkPixels(cellImage(table, beta, ReportWizard.THUMBS_ONLY_COLUMN)));
            waitUntil("the screen shows the unchecked box", () -> showsBox(onScreen(table,
                    widget -> cellImageArea(widget, beta, ReportWizard.THUMBS_ONLY_COLUMN)), false));
            selectRow(table, abc);
            boolean abcChecked = rowChecked(table, abc);
            assertFalse("the space bar does not run the native toggle of the check box", pressSpace(table, SWT.NONE));
            assertEquals("the space bar checks the box of the selected row", Boolean.TRUE, thumbsOnly(table, abc));
            assertTrue("the checked box", checkMarkPixels(cellImage(table, abc, ReportWizard.THUMBS_ONLY_COLUMN)) > 0);
            assertEquals("the space bar leaves the check box of the row", abcChecked, rowChecked(table, abc));
            assertEquals("the box of another row stays", Boolean.FALSE, thumbsOnly(table, beta));
            pressSpace(table, SWT.NONE);
            assertEquals("the space bar unchecks the box", Boolean.FALSE, thumbsOnly(table, abc));
            assertFalse("ThumbsOnly does not mark the bookmark for the report", bookmarks.isInReport(abc));
            // a change posted late would also show in the exact list of the Ctrl+Space below
            assertEquals("ThumbsOnly stays in the wizard: no change of the bookmarks", List.of(),
                    List.copyOf(changes));

            // Ctrl+Space: the report mark of the selected row, written to the case
            assertFalse("Ctrl+Space does not run the native toggle of the check box", pressSpace(table, SWT.MOD1));
            assertTrue("Ctrl+Space checks the check box of the row", rowChecked(table, abc));
            assertEquals("Ctrl+Space leaves the ThumbsOnly box", Boolean.FALSE, thumbsOnly(table, abc));
            waitUntil("Ctrl+Space marks the bookmark for the report", () -> bookmarks.isInReport(abc));
            waitUntil("the bookmark file of the case has the mark",
                    () -> Boolean.TRUE.equals(savedInReport(caseDir, abc)));
            pressSpace(table, SWT.MOD1);
            assertFalse("Ctrl+Space unchecks the check box of the row", rowChecked(table, abc));
            waitUntil("Ctrl+Space takes the bookmark out of the report", () -> !bookmarks.isInReport(abc));
            waitUntil("the bookmark file of the case has the mark taken off",
                    () -> Boolean.FALSE.equals(savedInReport(caseDir, abc)));
            waitUntil("one change per Ctrl+Space", () -> changes.size() >= 2);
            assertEquals("one change per Ctrl+Space", List.of(abc, abc), List.copyOf(changes));
            changes.clear();

            // the header box: unchecked when the wizard opens; it marks every bookmark, then unmarks them
            assertEquals("the header box unchecked when the wizard opens", 0, checkMarkPixels(headerImage(table)));
            waitUntil("the screen shows the header box unchecked",
                    () -> showsBox(onScreen(table, ReportPropertiesTest::headerBoxArea), false));
            clickThumbsOnly(table, beta);
            assertEquals("a click checks the box again", Boolean.TRUE, thumbsOnly(table, beta));
            List<String> sortedNames = new ArrayList<>(names);
            Collections.sort(sortedNames);
            for (boolean inReport : new boolean[] { true, false }) {
                clickHeaderBox(table);
                String state = inReport ? "marked" : "unmarked";
                assertEquals("the header box " + (inReport ? "checked" : "unchecked"), inReport,
                        checkMarkPixels(headerImage(table)) > 0);
                // what the native header paints, not only the image of the column
                waitUntil("the screen shows the header box " + (inReport ? "checked" : "unchecked"),
                        () -> showsBox(onScreen(table, ReportPropertiesTest::headerBoxArea), inReport));
                assertTrue("every row " + state, everyRowChecked(table, inReport));
                assertEquals("the header box leaves the ThumbsOnly box", Boolean.TRUE, thumbsOnly(table, beta));
                if (inReport) {
                    saveScreenshot(wizard.widget, "t259-report-bookmarks.png");
                }
                waitUntil("every bookmark " + state + " for the report",
                        () -> names.stream().allMatch(name -> bookmarks.isInReport(name) == inReport));
                waitUntil("the bookmark file of the case has every bookmark " + state,
                        () -> savedMarksAre(caseDir, names, inReport));
                waitUntil("one change per bookmark", () -> changes.size() >= names.size());
                waitForTheMarkWrites();
                List<String> posted = new ArrayList<>(changes);
                Collections.sort(posted);
                assertEquals("one change per bookmark", sortedNames, posted);
                changes.clear();
            }

            // cancelled and opened again: the marks of the case, the boxes unchecked
            wizard.bot().button(IDialogConstants.CANCEL_LABEL).click();
            waitUntil("the wizard must close", () -> !wizard.isOpen());
            SWTBotShell again = openTheWizard();
            SWTBotTable reopened = again.bot().tableWithId(ReportWizard.BOOKMARKS_TABLE_WIDGET_ID);
            assertTrue("no bookmark marked when the wizard opens again", everyRowChecked(reopened, false));
            assertEquals("the header box unchecked again", 0, checkMarkPixels(headerImage(reopened)));
            assertEquals("ThumbsOnly unchecked again, as a new legacy dialog", Boolean.FALSE,
                    thumbsOnly(reopened, beta));
            again.bot().button(IDialogConstants.CANCEL_LABEL).click();
            waitUntil("the wizard must close", () -> !again.isOpen());
            assertEquals("no change when the wizard opens or closes", List.of(), List.copyOf(changes));
        } finally {
            if (counter != null) {
                counter.unregister();
            }
            closeOpenDialogs();
            try {
                waitForTheMarkWrites();
                // the report marks of the bookmarks of the case as they were
                for (Map.Entry<String, Boolean> mark : marksBefore.entrySet()) {
                    if (bookmarks.getBookmarkNames().contains(mark.getKey())
                            && bookmarks.isInReport(mark.getKey()) != mark.getValue()) {
                        bookmarks.setInReport(session, mark.getKey(), mark.getValue());
                    }
                }
                for (String name : COLLATED) {
                    if (bookmarks.getBookmarkNames().contains(name)) {
                        bookmarks.deleteBookmark(name);
                    }
                }
                bookmarks.flush();
            } finally {
                files.restore();
            }
        }
    }

    /**
     * Task T226: without a case "Generate indexed report" of the menu of the
     * results is disabled (the legacy menu exists only with a case), and it is
     * enabled with one. The case is closed and opened again; the bookmark files
     * the close saves are put back before it opens.
     */
    @Test
    public void withoutACaseTheMenuItemIsDisabled() throws Exception {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        SWTBotTable table = bot.tableWithId(TABLE_ID);
        assertEquals("with a case the item is enabled", Boolean.TRUE,
                menuItemEnabled(table, ResultMenu.GENERATE_REPORT_WIDGET_ID));
        CaseBookmarkFiles files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        Boolean[] withoutCase = new Boolean[1];
        boolean[] restored = { false };
        try {
            SearchBarDriver.reopenCase(bot, OPEN_TIMEOUT_MS, () -> {
                try {
                    withoutCase[0] = menuItemEnabled(table, ResultMenu.GENERATE_REPORT_WIDGET_ID);
                } finally {
                    files.restore();
                    restored[0] = true;
                }
            });
        } finally {
            if (!restored[0]) {
                files.restore();
            }
        }
        assertEquals("without a case the item is disabled", Boolean.FALSE, withoutCase[0]);
        assertEquals("with the case opened again the item is enabled", Boolean.TRUE,
                menuItemEnabled(table, ResultMenu.GENERATE_REPORT_WIDGET_ID));
    }

    /** What the session manager without a case answers: no session, and the defaults of the other calls. */
    private static Object noCaseAnswer(Object proxy, Method method, Object[] args) {
        switch (method.getName()) {
            case "equals":
                return proxy == args[0];
            case "hashCode":
                return System.identityHashCode(proxy);
            case "toString":
                return "no case"; //$NON-NLS-1$
            default:
                break;
        }
        Class<?> type = method.getReturnType();
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        return null;
    }

    // ------------------------------------------------------------------

    /** Opens the report wizard from the context menu of the results table. */
    private SWTBotShell openTheWizard() {
        SWTBotTable table = bot.tableWithId(TABLE_ID);
        table.contextMenu(legacy("MenuClass.GenerateReport")).click();
        return waitForShell(legacy("ReportDialog.Title"));
    }

    /**
     * The check state of the rows of the bookmark table of the wizard, by
     * bookmark name (each row keeps the name of its bookmark as its data, task
     * T259).
     */
    private static Map<String, Boolean> rowChecks(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<Map<String, Boolean>>) () -> {
            Map<String, Boolean> rows = new LinkedHashMap<>();
            for (TableItem item : table.widget.getItems()) {
                rows.put((String) item.getData(), item.getChecked());
            }
            return rows;
        });
    }

    /** The bookmarks of the rows of the bookmark table of the wizard, in their order (task T259). */
    private static List<String> rowNames(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> names = new ArrayList<>();
            for (TableItem item : table.widget.getItems()) {
                names.add((String) item.getData());
            }
            return names;
        });
    }

    /** The texts of the headers of the columns of a table, in their order. */
    private static List<String> columnTexts(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> texts = new ArrayList<>();
            for (TableColumn column : table.widget.getColumns()) {
                texts.add(column.getText());
            }
            return texts;
        });
    }

    /** The row of a bookmark in the bookmark table of the wizard; {@code null} without one. UI thread. */
    private static TableItem rowOf(Table table, String name) {
        for (TableItem item : table.getItems()) {
            if (name.equals(item.getData())) {
                return item;
            }
        }
        return null;
    }

    /** The row of a bookmark in the bookmark table of the wizard, for the clicks on its check box. */
    private static SWTBotTableItem itemOf(SWTBotTable table, String name) {
        int row = UIThreadRunnable.syncExec((Result<Integer>) () -> {
            TableItem[] items = table.widget.getItems();
            for (int i = 0; i < items.length; i++) {
                if (name.equals(items[i].getData())) {
                    return i;
                }
            }
            return -1;
        });
        assertTrue("the bookmark table lists " + name, row >= 0);
        return table.getTableItem(row);
    }

    /** Whether the check box of the row of a bookmark (its report mark in the wizard) is checked. */
    private static boolean rowChecked(SWTBotTable table, String name) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> rowOf(table.widget, name).getChecked());
    }

    /** Whether every row of the bookmark table of the wizard has the check box state {@code checked}. */
    private static boolean everyRowChecked(SWTBotTable table, boolean checked) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            for (TableItem item : table.widget.getItems()) {
                if (item.getChecked() != checked) {
                    return false;
                }
            }
            return true;
        });
    }

    /** The "ThumbsOnly" state of the row of a bookmark ({@link ReportWizard#THUMBS_ONLY_KEY}). */
    private static Boolean thumbsOnly(SWTBotTable table, String name) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> (Boolean) rowOf(table.widget, name)
                .getData(ReportWizard.THUMBS_ONLY_KEY));
    }

    /** The pixels of the image of a cell of the row of a bookmark, at 100%; {@code null} without an image. */
    private static ImageData cellImage(SWTBotTable table, String name, int column) {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            TableItem item = rowOf(table.widget, name);
            Image image = item == null ? null : item.getImage(column);
            return image == null || image.isDisposed() ? null : image.getImageData(100);
        });
    }

    /** The pixels of the image of the header of the first column (the box that marks every row), at 100%. */
    private static ImageData headerImage(SWTBotTable table) {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            Image image = table.widget.getColumn(ReportWizard.REPORT_COLUMN).getImage();
            return image == null || image.isDisposed() ? null : image.getImageData(100);
        });
    }

    /** Selects the row of a bookmark, as a click on it does, for the keys of the table. */
    private static void selectRow(SWTBotTable table, String name) {
        UIThreadRunnable.syncExec((VoidResult) () -> table.widget.setSelection(rowOf(table.widget, name)));
    }

    /**
     * A click of the first button on the "ThumbsOnly" box of the row of a
     * bookmark: the mouse events of a click, sent to the table at the center of
     * the box, the row scrolled into view first.
     */
    private static void clickThumbsOnly(SWTBotTable table, String name) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            TableItem item = rowOf(table.widget, name);
            table.widget.showItem(item);
            Rectangle box = item.getImageBounds(ReportWizard.THUMBS_ONLY_COLUMN);
            int x = box.x + box.width / 2;
            int y = box.y + box.height / 2;
            table.widget.notifyListeners(SWT.MouseDown, mouseEvent(x, y, 0));
            table.widget.notifyListeners(SWT.MouseUp, mouseEvent(x, y, SWT.BUTTON1));
        });
    }

    private static Event mouseEvent(int x, int y, int stateMask) {
        Event event = new Event();
        event.button = 1;
        event.count = 1;
        event.x = x;
        event.y = y;
        event.stateMask = stateMask;
        return event;
    }

    /**
     * The space bar on the bookmark table of the wizard, with the modifiers
     * {@code stateMask}: the key event sent to the table, never global input
     * (task T145).
     *
     * @return whether the native handling of the key may still run
     *         ({@code doit})
     */
    private static boolean pressSpace(SWTBotTable table, int stateMask) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            Event event = new Event();
            event.character = ' ';
            event.keyCode = ' ';
            event.stateMask = stateMask;
            table.widget.notifyListeners(SWT.KeyDown, event);
            return event.doit;
        });
    }

    /** A click on the header of the first column of the bookmark table (the box that marks every row). */
    private static void clickHeaderBox(SWTBotTable table) {
        UIThreadRunnable.syncExec((VoidResult) () -> table.widget.getColumn(ReportWizard.REPORT_COLUMN)
                .notifyListeners(SWT.Selection, new Event()));
    }

    /** The black pixels of the check mark in the image of a box; 0 for the unchecked box or no image. */
    private static int checkMarkPixels(ImageData data) {
        return countColor(data, 0x000000);
    }

    /**
     * The area of the header box in the coordinates of the table: the header of
     * the first column, above the top row (inside the client area on Windows,
     * above it on GTK). UI thread.
     */
    private static Rectangle headerBoxArea(Table table) {
        int headerHeight = table.getHeaderHeight();
        int top = table.getItemCount() == 0 ? 0
                : table.getItem(table.getTopIndex()).getBounds().y - headerHeight;
        return new Rectangle(0, top, table.getColumn(ReportWizard.REPORT_COLUMN).getWidth(), headerHeight);
    }

    /** The area of the image of a cell of the row of a bookmark, scrolled into view. UI thread. */
    private static Rectangle cellImageArea(Table table, String name, int column) {
        TableItem item = rowOf(table, name);
        table.showItem(item);
        return item.getImageBounds(column);
    }

    /**
     * The pixels of an area of the bookmark table as the screen shows it,
     * repainted first (as {@code TableIconsTest} captures them): the native
     * header of a Windows table can show another image than the one of its
     * column, which the image of the column does not tell. {@code null} for
     * an empty area.
     */
    private static ImageData onScreen(SWTBotTable table, Function<Table, Rectangle> area) {
        return UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            Table widget = table.widget;
            Rectangle bounds = area.apply(widget);
            if (bounds.width <= 0 || bounds.height <= 0) {
                return null;
            }
            widget.redraw();
            widget.update();
            Shell shell = widget.getShell();
            Point origin = shell.toControl(widget.toDisplay(bounds.x, bounds.y));
            GC gc = new GC(shell);
            Image shot = new Image(widget.getDisplay(), bounds.width, bounds.height);
            try {
                gc.copyArea(shot, origin.x, origin.y);
                return shot.getImageData();
            } finally {
                shot.dispose();
                gc.dispose();
            }
        });
    }

    /**
     * Whether the screen shows the box of {@code CheckBoxImages} in an area,
     * checked or not: the gray of its border (most of its 48 pixels, which a
     * scaled monitor blends) and, only when checked, the dark pixels of its
     * check mark. Another image, such as the one a Windows header paints from
     * another image list, does not pass.
     */
    private static boolean showsBox(ImageData data, boolean checked) {
        if (data == null) {
            return false;
        }
        int border = 0;
        int dark = 0;
        for (int y = 0; y < data.height; y++) {
            for (int x = 0; x < data.width; x++) {
                RGB rgb = data.palette.getRGB(data.getPixel(x, y));
                if (Math.abs(rgb.red - 96) <= 24 && Math.abs(rgb.green - 96) <= 24 && Math.abs(rgb.blue - 96) <= 24) {
                    border++;
                } else if (rgb.red < 64 && rgb.green < 64 && rgb.blue < 64) {
                    dark++;
                }
            }
        }
        return border >= 24 && (dark > 0) == checked;
    }

    /** The opaque pixels of a color in an image; 0 without an image (as {@code TableIconsTest}). */
    private static int countColor(ImageData data, int color) {
        if (data == null) {
            return 0;
        }
        int count = 0;
        for (int y = 0; y < data.height; y++) {
            for (int x = 0; x < data.width; x++) {
                RGB rgb = data.palette.getRGB(data.getPixel(x, y));
                if ((rgb.red << 16 | rgb.green << 8 | rgb.blue) == color && alpha(data, x, y) == 255) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int alpha(ImageData data, int x, int y) {
        int transparency = data.getTransparencyType();
        if (transparency == SWT.TRANSPARENCY_PIXEL) {
            return data.getPixel(x, y) == data.transparentPixel ? 0 : 255;
        }
        if (transparency == SWT.TRANSPARENCY_MASK) {
            return data.getTransparencyMask().getPixel(x, y) == 0 ? 0 : 255;
        }
        return data.getAlpha(x, y);
    }

    /**
     * Saves what a shell shows under {@code target/t259-screenshots}, for the
     * evidence of task T259 (as {@code TableIconsTest} saves its own); nothing
     * without the harness folder.
     */
    private static void saveScreenshot(Shell shell, String name) {
        String recentCases = System.getProperty("iped.rcp.recentcases.file");
        if (recentCases == null || recentCases.isBlank()) {
            return;
        }
        // the harness puts the Recent Cases file in target/ (pom.xml of this module)
        Path file = Path.of(recentCases).toAbsolutePath().getParent().resolve(SCREENSHOT_DIR).resolve(name);
        ImageData data = UIThreadRunnable.syncExec((Result<ImageData>) () -> {
            if (shell.isDisposed()) {
                return null;
            }
            Rectangle area = shell.getClientArea();
            if (area.width <= 0 || area.height <= 0) {
                return null;
            }
            shell.redraw(area.x, area.y, area.width, area.height, true);
            shell.update();
            GC gc = new GC(shell);
            Image shot = new Image(shell.getDisplay(), area.width, area.height);
            try {
                gc.copyArea(shot, area.x, area.y);
                return shot.getImageData();
            } finally {
                shot.dispose();
                gc.dispose();
            }
        });
        if (data == null) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            ImageLoader loader = new ImageLoader();
            loader.data = new ImageData[] { data };
            loader.save(file.toString(), SWT.IMAGE_PNG);
            LOGGER.info("Screenshot {}", file);
        } catch (IOException | RuntimeException e) {
            // evidence only: the test does not depend on it
            LOGGER.warn("Could not save the screenshot {}", file, e);
        }
    }

    /** Waits until the jobs of the wizard that write report marks are done (tasks T226 and T259). */
    private void waitForTheMarkWrites() {
        waitUntil("the report marks of the wizard must be written",
                () -> Job.getJobManager().find(ReportWizard.IN_REPORT_WRITES_FAMILY).length == 0);
    }

    /**
     * Whether the item {@code widgetId} of the context menu of the results
     * table is enabled, as the menu shows it (its {@code SWT.Show} ran), or
     * {@code null} when the menu has no such item.
     */
    private static Boolean menuItemEnabled(SWTBotTable table, String widgetId) {
        SWTBotRootMenu menu = table.contextMenu();
        try {
            return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
                for (MenuItem item : menu.widget.getItems()) {
                    if (widgetId.equals(item.getData(SWTBOT_KEY))) {
                        return item.getEnabled();
                    }
                }
                return null;
            });
        } finally {
            menu.hide();
        }
    }

    /**
     * The report mark of bookmark {@code name} in the bookmark file of the
     * case, read by the engine ({@code Util.readObject} of the state the
     * {@code SaveStateThread} writes; the engine's cookie in the temporary
     * folder when it is the newer file, as the engine loads it), or
     * {@code null} while the file cannot be read (the saver replaces it) or
     * has no such bookmark.
     */
    private static Boolean savedInReport(Path caseDir, String name) {
        IBookmarks saved = readSaved(caseDir);
        if (saved == null) {
            return null;
        }
        int id = saved.getBookmarkId(name);
        return id == -1 ? null : saved.isInReport(id);
    }

    /**
     * Whether the bookmark file of the case, read by the engine as
     * {@link #savedInReport} reads it, has the report mark {@code inReport}
     * for every bookmark of {@code names} (task T259).
     */
    private static boolean savedMarksAre(Path caseDir, List<String> names, boolean inReport) {
        IBookmarks saved = readSaved(caseDir);
        if (saved == null) {
            return false;
        }
        for (String name : names) {
            int id = saved.getBookmarkId(name);
            if (id == -1 || saved.isInReport(id) != inReport) {
                return false;
            }
        }
        return true;
    }

    /**
     * The bookmark state the engine would load from the case (its cookie when
     * newer), or {@code null} while the file cannot be read.
     */
    private static IBookmarks readSaved(Path caseDir) {
        Path state = caseDir.resolve(IPEDSource.MODULE_DIR).resolve(BitmapBookmarks.STATEFILENAME);
        Path cookie = CaseBookmarkFiles.cookieOf(caseDir);
        try {
            Path file = state;
            if (Files.isRegularFile(cookie) && (!Files.isRegularFile(state)
                    || Files.getLastModifiedTime(cookie).compareTo(Files.getLastModifiedTime(state)) > 0)) {
                file = cookie;
            }
            return (IBookmarks) Util.readObject(file.toString());
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            return null; // replaced while read: read again
        }
    }

    /** Records the payload of every {@code bookmarks/CHANGED} published while registered (as {@code SearchBarTest}). */
    private static ServiceRegistration<EventHandler> countBookmarkChanges(List<String> changes) {
        BundleContext context = FrameworkUtil.getBundle(ReportPropertiesTest.class).getBundleContext();
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(EventConstants.EVENT_TOPIC, UiEventTopics.BOOKMARKS_CHANGED);
        return context.registerService(EventHandler.class,
                event -> changes.add(String.valueOf(event.getProperty(EVENT_DATA))), properties);
    }

    /** Shows the fields of the "All" group in the dialog and returns its list. */
    private static SWTBotTable showAllFields(SWTBotShell dialog) {
        dialog.bot().comboBoxWithId(ExportPropertiesDialog.GROUPS_WIDGET_ID)
                .setSelection(Messages.getString(FieldGroups.ALL_GROUP));
        return dialog.bot().tableWithId(ExportPropertiesDialog.LIST_WIDGET_ID);
    }

    /** The check state of the fields listed, by legacy name. */
    private static Map<String, Boolean> checks(SWTBotTable list) {
        return UIThreadRunnable.syncExec((Result<Map<String, Boolean>>) () -> {
            Map<String, Boolean> states = new LinkedHashMap<>();
            for (TableItem item : list.widget.getItems()) {
                states.put(FieldGroups.legacyName((String) item.getData()), item.getChecked());
            }
            return states;
        });
    }

    private static TreeSet<String> checked(Map<String, Boolean> states) {
        TreeSet<String> names = new TreeSet<>();
        states.forEach((name, isChecked) -> {
            if (isChecked) {
                names.add(name);
            }
        });
        return names;
    }

    /** Whether the field {@code name} is listed in the colors of a disabled control. */
    private static boolean shownDisabled(SWTBotTable list, String name) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            for (TableItem item : list.widget.getItems()) {
                if (name.equals(FieldGroups.legacyName((String) item.getData()))) {
                    return item.getForeground()
                            .equals(item.getDisplay().getSystemColor(SWT.COLOR_WIDGET_DISABLED_FOREGROUND));
                }
            }
            return false;
        });
    }

    private static boolean hasButton(SWTBotShell shell, String text) {
        return UIThreadRunnable.syncExec((Result<Boolean>) () -> hasButton(shell.widget, text));
    }

    private static boolean hasButton(Composite composite, String text) {
        for (Control child : composite.getChildren()) {
            if (child instanceof Button button && text.equals(button.getText())) {
                return true;
            }
            if (child instanceof Composite inner && hasButton(inner, text)) {
                return true;
            }
        }
        return false;
    }

    private SWTBotShell waitForShell(String title) {
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    /** Closes the dialogs a failed step left open, the innermost first. */
    private void closeOpenDialogs() {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            Shell dialog = UIThreadRunnable.syncExec((Result<Shell>) ReportPropertiesTest::innermostDialog);
            if (dialog == null) {
                break;
            }
            try {
                new SWTBotShell(dialog).close();
            } catch (RuntimeException e) {
                // already gone, or not closed yet: tried again
            }
        }
    }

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

    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private static MWindow findMainWindow() {
        return sync(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) { //$NON-NLS-1$
                    return w;
                }
            }
            return null;
        });
    }

    private static <T> T sync(Result<T> result) {
        return UIThreadRunnable.syncExec(result);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ReportPropertiesTest.class).getBundleContext();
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
