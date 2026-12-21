package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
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
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.export.ExportProgress;
import iped.rcp.core.export.FileTreeExporter;
import iped.rcp.core.export.TriageMode;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.views.SearchBarPart;
import iped.rcp.views.export.ExportActions;
import iped.rcp.views.export.ExportHashDialog;

/**
 * The triage mode of the legacy UI in the product (task T191, parity
 * inventory WS-10; legacy {@code App.triageGui}, {@code App.java:199,553,596-597,797-800},
 * {@code AppListener.java:189-191}, {@code ExportFileTree.appendHashSuffixIfTriageMode}):
 * <ul>
 * <li>without the property {@code enableTriageGui} the search bar is the one
 * of the boot of the tests: the field, the run button and the
 * "check/uncheck all" box, no export button;</li>
 * <li>with the property, a search bar created anew (as at the boot of a
 * product with {@code -DenableTriageGui}) has the button
 * {@code App.ExportZip} before the box, as the legacy {@code topPanel}; the
 * button writes the checked items of the whole case into a ZIP with their
 * folders, the ZIP that "Export checked file tree to ZIP" of the core writes,
 * and the ZIP gets the suffix {@code _MD5_<hash>} with the MD5 the window
 * shows, which is the MD5 of the file, while the window shows the path of
 * before the rename, as the legacy one; the ZIP of "Export items ▸ Checked
 * items to ZIP" gets the suffix too; with the property removed, a search bar
 * created anew has no button again.</li>
 * </ul>
 * The ZIPs keep the chosen name without the property: {@code ExportMenusTest}
 * checks the file of each ZIP export under that name. The search bar is
 * created anew by taking its part out of the rendering and putting it back;
 * the test leaves the property removed and the bar created without it.
 * Native dialogs cannot be driven by SWTBot: the exports write into the folder
 * of the test hook {@code -Diped.rcp.export.dir}. Each test puts back the
 * checked items, the bookmark files of the case (byte for byte,
 * {@link CaseBookmarkFiles}), and deletes what it exported. Widgets are
 * looked up under the main window shell.
 */
public class TriageExportTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TriageExportTest.class);

    private static final long TIMEOUT_MS = 120_000;

    /** The certificates of the case: small files with distinct names, under few folders. */
    private static final String QUERY = "ext:crt";

    /** The items the test checks. */
    private static final int CHECKED = 3;

    /** The search bar part ({@code Application.e4xmi}). */
    private static final String SEARCH_BAR_PART_ID = "iped.rcp.views.part.searchbar";

    private static final String SWTBOT_KEY = SearchBarPart.SWTBOT_KEY;

    private ICaseSessionManager sessions;
    private BookmarkService bookmarks;
    private CaseBookmarkFiles files;
    private List<IItemId> checkedBefore;
    /** Whether the test set the property and created the bar anew: the bar is created anew without it after the test. */
    private boolean barInTriageMode;
    private Path folder;

    @Before
    public void recordTheState() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the triage mode tests", caseDir != null && !caseDir.isBlank());
        assumeTrue("the harness must not set -D" + TriageMode.PROPERTY, System.getProperty(TriageMode.PROPERTY) == null);
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY);
        bookmarks = service(BookmarkService.class);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        checkedBefore = bookmarks.getCheckedItems();
        folder = Files.createTempDirectory("iped-rcp-t191-triage-");
    }

    @After
    public void putTheStateBack() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        System.clearProperty(ExportActions.EXPORT_DIR_PROP);
        attempt(failures, () -> waitUntil("the export must end", () -> !exportRunning()));
        attempt(failures, this::closeOpenDialogs);
        System.clearProperty(TriageMode.PROPERTY);
        if (barInTriageMode) {
            attempt(failures, () -> {
                createTheSearchBarAnew();
                waitUntil("the search bar created anew must have no export button",
                        () -> barControl(SearchBarPart.RUN_WIDGET_ID) != null
                                && barControl(SearchBarPart.EXPORT_ZIP_WIDGET_ID) == null);
                barInTriageMode = false;
            });
        }
        if (checkedBefore != null) {
            attempt(failures, () -> {
                uncheckEveryItem();
                if (!checkedBefore.isEmpty()) {
                    bookmarks.setCheckedEngine(checkedBefore, true);
                }
            });
        }
        if (files != null) {
            attempt(failures, () -> files.restore());
        }
        attempt(failures, () -> deleteTree(folder));
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the state of the workbench was not put back");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    /** Without the property, the bar of the boot: the field, the run button and the box. */
    @Test
    public void withoutThePropertyTheBarHasNoExportButton() {
        assertEquals("the controls of the bar, in order",
                List.of(SearchBarPart.QUERY_WIDGET_ID, SearchBarPart.RUN_WIDGET_ID, SearchBarPart.CHECK_ALL_WIDGET_ID),
                barIds());
        assertNull("no export button without the triage mode", barControl(SearchBarPart.EXPORT_ZIP_WIDGET_ID));
    }

    /**
     * With the property, the button before the box exports the checked items
     * of the whole case to a ZIP named with its MD5; the ZIP of the checked
     * items is named with its MD5 too; without the property again, the bar
     * has no button.
     */
    @Test
    public void withThePropertyTheButtonExportsTheCheckedItemsOfTheCaseToAZipNamedWithItsMd5() throws Exception {
        // -DenableTriageGui, without a value
        System.setProperty(TriageMode.PROPERTY, "");
        barInTriageMode = true;
        createTheSearchBarAnew();
        waitUntil("the search bar created anew must have the export button",
                () -> barControl(SearchBarPart.EXPORT_ZIP_WIDGET_ID) != null);
        assertEquals("the export button before the box, as in the legacy bar",
                List.of(SearchBarPart.QUERY_WIDGET_ID, SearchBarPart.RUN_WIDGET_ID, SearchBarPart.EXPORT_ZIP_WIDGET_ID,
                        SearchBarPart.CHECK_ALL_WIDGET_ID),
                barIds());
        SWTBot main = MainWindow.bot();
        SWTBotButton exportZip = main.buttonWithId(SearchBarPart.EXPORT_ZIP_WIDGET_ID);
        assertEquals("the legacy text", legacy("App.ExportZip"), exportZip.getText());
        assertTrue("the button is enabled, as the legacy one", exportZip.isEnabled());

        // the checked items of the case: three certificates
        SWTBotTable table = SearchBarDriver.runSearch(main, QUERY, TIMEOUT_MS);
        assumeTrue("the case needs " + CHECKED + " " + QUERY + " items", table.rowCount() >= CHECKED);
        List<IItemId> checked = new ArrayList<>();
        SearchService search = service(SearchService.class);
        for (int row = 0; row < CHECKED; row++) {
            checked.add(search.getCurrent().result().getItem(row));
        }
        uncheckEveryItem();
        bookmarks.setCheckedEngine(checked, true);

        // the button: the checked file tree of the whole case, named with its MD5
        Path tree = Files.createDirectories(folder.resolve("tree"));
        System.setProperty(ExportActions.EXPORT_DIR_PROP, tree.toString());
        exportZip.click();
        Path chosen = tree.resolve(legacy("ExportToZIP.DefaultName"));
        String treeHash = closeTheMd5Window(chosen.toAbsolutePath().toString());
        Path treeZip = tree.resolve(suffixed(legacy("ExportToZIP.DefaultName"), treeHash));
        assertEquals("the ZIP under its name with the MD5, alone in the folder", List.of(treeZip), filesIn(tree));
        assertEquals("the suffix is the MD5 of the file", md5(treeZip), treeHash);
        Path expected = folder.resolve("expected-tree.zip");
        FileTreeExporter.Result direct = FileTreeExporter.export(source(), FileTreeExporter.ROOT, true, true,
                expected.toFile(), ExportProgress.NONE);
        assertNull("the export of the core", direct.failure());
        List<String> entries = zipEntries(treeZip);
        assertEquals("the checked file tree of the case", zipEntries(expected), entries);
        assertTrue("the checked items and their folders: " + entries, entries.size() > CHECKED);

        // Export items ▸ Checked items to ZIP: named with its MD5 too
        Path items = Files.createDirectories(folder.resolve("items"));
        System.setProperty(ExportActions.EXPORT_DIR_PROP, items.toString());
        table.contextMenu().menu(legacy("MenuClass.ExportItens")).menu(legacy("MenuClass.ExportCheckedToZip")).click();
        // the legacy ExportFilesToZip shows the MD5 without a path
        String itemsHash = closeTheMd5Window("");
        Path itemsZip = items.resolve(suffixed(legacy("ExportToZIP.DefaultName"), itemsHash));
        assertEquals("the ZIP of the checked items under its name with the MD5", List.of(itemsZip), filesIn(items));
        assertEquals("the suffix is the MD5 of the file", md5(itemsZip), itemsHash);
        assertEquals("a folder entry and the checked items", CHECKED + 1, zipEntries(itemsZip).size());

        // the property removed: a bar created anew has no button
        System.clearProperty(TriageMode.PROPERTY);
        createTheSearchBarAnew();
        waitUntil("the search bar created anew must have no export button",
                () -> barControl(SearchBarPart.RUN_WIDGET_ID) != null
                        && barControl(SearchBarPart.EXPORT_ZIP_WIDGET_ID) == null);
        barInTriageMode = false;
        assertEquals("the bar of the boot again",
                List.of(SearchBarPart.QUERY_WIDGET_ID, SearchBarPart.RUN_WIDGET_ID, SearchBarPart.CHECK_ALL_WIDGET_ID),
                barIds());
        LOGGER.info("T191: the triage button exported {} to {} ({} entries) and the checked items to {}", QUERY,
                treeZip.getFileName(), entries.size(), itemsZip.getFileName());
    }

    // ------------------------------------------------------------------

    /** The name the triage mode gives to the ZIP {@code chosen}: the legacy suffix before the extension. */
    private static String suffixed(String chosen, String hash) {
        return chosen.substring(0, chosen.length() - ".zip".length()) + "_MD5_" + hash + ".zip";
    }

    /**
     * Waits for the MD5 window of an export, checks the path it shows under
     * its title and closes it.
     *
     * @return the MD5 it showed
     */
    private String closeTheMd5Window(String path) {
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withText(ExportHashDialog.title()));
        MainWindow.bot().waitUntil(opened, TIMEOUT_MS);
        SWTBotShell window = new SWTBotShell(opened.get(0));
        String hash = window.bot().textWithId(ExportHashDialog.HASH_WIDGET_ID).getText();
        assertNotNull("the path of before the rename, as the legacy window shows it: " + path,
                window.bot().label(ExportHashDialog.title() + ":\n" + path));
        window.bot().button(IDialogConstants.OK_LABEL).click();
        waitUntil("the MD5 window must close", () -> !window.isOpen());
        waitUntil("the export must end", () -> !exportRunning());
        return hash;
    }

    /**
     * Takes the search bar part out of the rendering, which disposes it, and
     * puts it back, which creates it anew, as a boot does.
     */
    private static void createTheSearchBarAnew() {
        // no search of the bar running: the new bar lists nothing new (the
        // initial listing of a listed session is dropped)
        SWTBotButton run = MainWindow.bot().buttonWithId(SearchBarPart.RUN_WIDGET_ID);
        MainWindow.bot().waitUntil(Conditions.widgetIsEnabled(run), TIMEOUT_MS);
        boolean found = UIThreadRunnable.syncExec((Result<Boolean>) () -> {
            MWindow window = window();
            MPart part = (MPart) window.getContext().get(EModelService.class).find(SEARCH_BAR_PART_ID, window);
            if (part == null) {
                return false;
            }
            part.setToBeRendered(false);
            part.setToBeRendered(true);
            return true;
        });
        assertTrue("the search bar part " + SEARCH_BAR_PART_ID, found);
    }

    /** The SWTBot ids of the controls of the search bar, in order. */
    private static List<String> barIds() {
        List<String> ids = UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            Control run = barControlOnUi(SearchBarPart.RUN_WIDGET_ID);
            if (run == null) {
                return null;
            }
            List<String> found = new ArrayList<>();
            for (Control child : run.getParent().getChildren()) {
                found.add(String.valueOf(child.getData(SWTBOT_KEY)));
            }
            return found;
        });
        assertNotNull("the run button of the search bar", ids);
        return ids;
    }

    /** The control of the search bar with the SWTBot id {@code id} under the main window shell, or {@code null}. */
    private static Control barControl(String id) {
        return UIThreadRunnable.syncExec((Result<Control>) () -> barControlOnUi(id));
    }

    private static Control barControlOnUi(String id) {
        Shell shell = mainShell();
        if (shell == null) {
            return null;
        }
        Control control = find(shell, id);
        return control == null || control.isDisposed() ? null : control;
    }

    private static Control find(Composite parent, String id) {
        for (Control child : parent.getChildren()) {
            if (id.equals(child.getData(SWTBOT_KEY))) {
                return child;
            }
            if (child instanceof Composite composite) {
                Control nested = find(composite, id);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private void uncheckEveryItem() {
        List<IItemId> checked = bookmarks.getCheckedItems();
        if (!checked.isEmpty()) {
            bookmarks.setCheckedEngine(checked, false);
        }
    }

    private IPEDMultiSource source() {
        return sessions.getSession().getSource();
    }

    /** The regular files of {@code dir}. */
    private static List<Path> filesIn(Path dir) throws IOException {
        try (Stream<Path> list = Files.list(dir)) {
            return list.filter(Files::isRegularFile).sorted().toList();
        }
    }

    /** The entries of a ZIP in the order of the file: name, size and CRC. */
    @SuppressWarnings("deprecation") // the constructor every commons-compress version of the class path has
    private static List<String> zipEntries(Path zip) throws IOException {
        List<String> entries = new ArrayList<>();
        try (ZipFile file = new ZipFile(zip.toFile())) {
            for (ZipArchiveEntry entry : Collections.list(file.getEntriesInPhysicalOrder())) {
                entries.add(entry.getName() + "|" + entry.getSize() + "|" + entry.getCrc());
            }
        }
        return entries;
    }

    private static String md5(Path file) throws IOException {
        MessageDigest md5;
        try {
            md5 = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            for (int read; (read = in.read(buffer)) >= 0;) {
                md5.update(buffer, 0, read);
            }
        }
        return HexFormat.of().withUpperCase().formatHex(md5.digest());
    }

    private static boolean exportRunning() {
        String name = Messages.getString("ExportItems.Exporting");
        return Arrays.stream(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    /** Closes the dialogs a failed step left open, the innermost first. */
    private void closeOpenDialogs() {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            Shell dialog = UIThreadRunnable.syncExec((Result<Shell>) TriageExportTest::innermostDialog);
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

    private static Shell mainShell() {
        for (Shell candidate : Display.getDefault().getShells()) {
            if (candidate.getData("modelElement") instanceof MWindow) {
                return candidate;
            }
        }
        return null;
    }

    private static MWindow window() {
        Shell shell = mainShell();
        if (shell == null) {
            throw new IllegalStateException("the main window must be open");
        }
        return (MWindow) shell.getData("modelElement");
    }

    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }

    /** A cleanup step that cannot stop the other ones. */
    private interface Step {
        void run() throws Exception;
    }

    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Exception | AssertionError e) {
            failures.add(e);
        }
    }

    private static void waitUntil(String message, BooleanSupplier condition) {
        MainWindow.bot().waitUntil(new DefaultCondition() {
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
        BundleContext context = FrameworkUtil.getBundle(TriageExportTest.class).getBundleContext();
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
