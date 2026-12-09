package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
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
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.engine.task.index.IndexItem;
import iped.engine.util.Util;
import iped.properties.BasicProps;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.export.ReportPropertySelection;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.session.ICaseSessionManager;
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
 */
public class ReportPropertiesTest {

    private static final long TIMEOUT_MS = 120_000;

    /** The results part ({@code ResultsTablePart}; contract of the tests with the views bundle). */
    private static final String RESULTS_PART_ID = TextHitsViewerTest.RESULTS_PART_ID;
    private static final String TABLE_ID = "iped.rcp.views.results.table";

    /**
     * The widgets of the main window, looked up under its shell: a bot of the
     * active shell finds nothing while another window of the desktop is in
     * front (FacetPanelTest).
     */
    private SWTBot bot = new SWTBot();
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
        bot = new SWTBot(sync(() -> (Shell) window.getWidget()));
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
        wizard.bot().button(IDialogConstants.CANCEL_LABEL).click();
        waitUntil("the wizard must close", () -> !wizard.isOpen());
        assertArrayEquals("the saved choice stays as it was", saved, Files.readAllBytes(file));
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
}
