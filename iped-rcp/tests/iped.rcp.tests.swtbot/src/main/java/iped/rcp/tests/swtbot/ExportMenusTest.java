package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.lucene.document.Document;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotRootMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTree;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.export.ExportItemSets;
import iped.rcp.core.export.ExportProgress;
import iped.rcp.core.export.FileTreeExporter;
import iped.rcp.core.export.ItemFileExporter;
import iped.rcp.core.export.PropertySelection;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.core.trees.EvidenceTreeModel;
import iped.rcp.views.export.ExportActions;
import iped.rcp.views.export.ExportHashDialog;
import iped.rcp.views.export.ExportPropertiesDialog;
import iped.rcp.views.trees.EvidenceTreePart;

/**
 * SWTBot test of the exports of task T152 (parity inventory EX-01, EX-02,
 * EX-07, EX-08 and EX-10) in the product:
 * <ul>
 * <li>the context menu of the evidence tree has the three file tree exports
 * of the legacy tree menu; "Export file tree" writes the tree of the selected
 * node, the tree the exporter of the core writes for that node; "Export file
 * tree to ZIP (checked items)" writes the checked items under it with their
 * folder and shows the MD5 of the file; without exactly one node selected
 * (none, or two), the legacy warning, and nothing is exported;</li>
 * <li>the "Export items" submenu of the results table: "Highlighted items"
 * writes the files of the highlighted rows as the core exporter writes them
 * (names, bytes, dates); "Checked items to ZIP" writes a folder entry and the
 * checked items by item id, under their names, and shows the MD5 of the
 * file;</li>
 * <li>"Export checked items properties" opens "Choose Properties" with the
 * legacy default choice, saves the choice in the legacy file of the case
 * ({@code data/selectedProps.dat}) and writes the CSV of the checked items
 * with those columns.</li>
 * </ul>
 * The menu of the results views, with the exports in their legacy places, is
 * {@code ContextMenuViewsTest}; the outputs against the Swing ones, the parity
 * harness {@code ExportParityTest} (golden of the roteiro). Native dialogs
 * cannot be driven by SWTBot: the exports write into the folder of the test
 * hook {@code -Diped.rcp.export.dir}. Each test puts back what it changed: the
 * checked items (in memory), the bookmark files of the case (byte for byte,
 * {@link CaseBookmarkFiles}), the file of the chosen properties of the case,
 * the selection of the evidence tree; and deletes what it exported.
 */
public class ExportMenusTest {

    private static final long TIMEOUT_MS = 120_000;

    /** The certificates of the reference case: small files with distinct names, under few folders. */
    private static final String QUERY = "ext:crt";

    /** Largest tree the evidence tree export of the test writes. */
    private static final int MAX_TREE_ITEMS = 2_000;

    /** Rows searched for an item whose folder is small enough. */
    private static final int CANDIDATE_ROWS = 200;

    private final SWTBot bot = MainWindow.bot();
    private ICaseSessionManager sessions;
    private CaseBookmarkFiles files;
    private List<ItemId> checkedBefore;
    private Path propsFile;
    private byte[] propsBefore;
    private boolean propsRecorded;
    private Path folder;
    private boolean treeSelected;
    private long started;

    @Before
    public void recordTheState() throws Exception {
        String caseDir = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case> to run the export tests", caseDir != null && !caseDir.isBlank());
        sessions = service(ICaseSessionManager.class);
        waitUntil("the case session must be ready", () -> sessions.getState() == SessionState.READY);
        files = CaseBookmarkFiles.snapshot(sessions.getCasePaths());
        checkedBefore = ExportItemSets.checkedByIdOrder(source());
        propsFile = PropertySelection.file(source()).toPath();
        propsBefore = Files.exists(propsFile) ? Files.readAllBytes(propsFile) : null;
        propsRecorded = true;
        folder = Files.createTempDirectory("iped-rcp-t152-export-");
        started = System.currentTimeMillis();
    }

    @After
    public void putTheStateBack() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        System.clearProperty(ExportActions.EXPORT_DIR_PROP);
        attempt(failures, () -> waitUntil("the export must end", () -> !exportRunning()));
        attempt(failures, this::closeOpenDialogs);
        if (sessions == null) {
            return;
        }
        if (checkedBefore != null) {
            attempt(failures, () -> {
                IMultiBookmarks marks = source().getMultiBookmarks();
                marks.clearChecked();
                for (ItemId id : checkedBefore) {
                    marks.setChecked(true, new iped.engine.data.ItemId(id.sourceId(), id.id()));
                }
            });
        }
        if (propsRecorded) {
            attempt(failures, () -> {
                if (propsBefore == null) {
                    Files.deleteIfExists(propsFile);
                } else {
                    Files.write(propsFile, propsBefore);
                }
            });
        }
        if (files != null) {
            attempt(failures, () -> files.restore());
        }
        if (treeSelected) {
            // the root of the tree: no folder filters the results
            attempt(failures, () -> bot.treeWithId(EvidenceTreePart.TREE_WIDGET_ID).getAllItems()[0].select());
        }
        attempt(failures, () -> deleteTree(folder));
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the state of the workbench was not put back");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    /**
     * EX-02: the evidence tree menu exports the tree of the selected node
     * (all of it, or its checked items into a ZIP with the MD5 at the end),
     * and warns without exactly one node selected.
     */
    @Test
    public void theEvidenceTreeExportsTheTreeOfTheSelectedNode() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, QUERY, TIMEOUT_MS);
        IPEDMultiSource source = source();
        // the rows of each folder, in the order of the rows
        Map<Integer, List<Integer>> rowsByFolder = new LinkedHashMap<>();
        for (int r = 0; r < Math.min(CANDIDATE_ROWS, table.rowCount()); r++) {
            int parent = parentDocOf(itemOfRow(r));
            if (parent >= 0) {
                rowsByFolder.computeIfAbsent(parent, key -> new ArrayList<>()).add(r);
            }
        }
        int nodeDoc = -1;
        for (Map.Entry<Integer, List<Integer>> folderRows : rowsByFolder.entrySet()) {
            if (folderRows.getValue().size() >= 2
                    && FileTreeExporter.itemsToExport(source, folderRows.getKey(), false).size() <= MAX_TREE_ITEMS) {
                nodeDoc = folderRows.getKey();
                break;
            }
        }
        assumeTrue("the case needs a folder with two " + QUERY + " items and at most " + MAX_TREE_ITEMS
                + " items in its tree", nodeDoc >= 0);
        int row = rowsByFolder.get(nodeDoc).get(0);
        List<IItemId> underNode = List.of(itemOfRow(row), itemOfRow(rowsByFolder.get(nodeDoc).get(1)));

        // the folder selected in the tree, as a click on it does ("Go to parent")
        table.select(row);
        treeSelected = true;
        table.contextMenu(legacy("MenuClass.GoToParent")).click();
        SWTBotTree tree = bot.treeWithId(EvidenceTreePart.TREE_WIDGET_ID);
        int node = nodeDoc;
        waitUntil("the evidence tree must select the folder", () -> List.of(node).equals(selectedDocIds(tree)));
        assertEquals("the legacy items of the tree menu",
                List.of(legacy("MenuClass.ExportTree"), legacy("MenuClass.ExportTree.Checked"),
                        legacy("MenuClass.ExportTreeToZip.Checked")),
                describe(tree.contextMenu()));

        // "Export file tree": the tree the core exporter writes for the node
        Path exported = Files.createDirectories(folder.resolve("tree"));
        System.setProperty(ExportActions.EXPORT_DIR_PROP, exported.toString());
        tree.contextMenu(legacy("MenuClass.ExportTree")).click();
        waitUntil("the file tree of the folder must be exported", () -> !exportRunning() && hasEntries(exported));
        Path expected = Files.createDirectories(folder.resolve("expected-tree"));
        FileTreeExporter.Result direct = FileTreeExporter.export(source, nodeDoc, false, false, expected.toFile(),
                ExportProgress.NONE);
        assertNull("the export of the core", direct.failure());
        assertEquals("the tree of the selected folder", listing(expected), listing(exported));

        // "... to ZIP (checked items)": the checked items under the node, then the MD5
        IMultiBookmarks marks = source.getMultiBookmarks();
        marks.clearChecked();
        for (IItemId id : underNode) {
            marks.setChecked(true, id);
        }
        Path zipFolder = Files.createDirectories(folder.resolve("tree-zip"));
        System.setProperty(ExportActions.EXPORT_DIR_PROP, zipFolder.toString());
        tree.contextMenu(legacy("MenuClass.ExportTreeToZip.Checked")).click();
        Path zip = zipFolder.resolve(legacy("ExportToZIP.DefaultName"));
        assertMd5Dialog(zip, zip.toAbsolutePath().toString());
        Path expectedZip = folder.resolve("expected-tree.zip");
        FileTreeExporter.Result directZip = FileTreeExporter.export(source, nodeDoc, true, true, expectedZip.toFile(),
                ExportProgress.NONE);
        assertNull("the ZIP export of the core", directZip.failure());
        List<String> entries = zipEntries(zip);
        assertEquals("the folder and the checked items under it", 3, entries.size());
        assertEquals("the ZIP of the checked items of the folder", zipEntries(expectedZip), entries);

        // without exactly one node selected: the legacy warning, nothing exported
        System.setProperty(ExportActions.EXPORT_DIR_PROP, Files.createDirectories(folder.resolve("none")).toString());
        TreeItem nodeItem = UIThreadRunnable.syncExec((Result<TreeItem>) () -> tree.widget.getSelection()[0]);
        UIThreadRunnable.syncExec((VoidResult) () -> tree.widget.deselectAll());
        tree.contextMenu(legacy("MenuClass.ExportTree")).click();
        assertWarning(legacy("MenuClass.ExportTree"));
        UIThreadRunnable.syncExec(
                (VoidResult) () -> tree.widget.setSelection(new TreeItem[] { tree.widget.getItem(0), nodeItem }));
        tree.contextMenu(legacy("MenuClass.ExportTree.Checked")).click();
        assertWarning(legacy("MenuClass.ExportTree.Checked"));
        assertTrue("nothing exported after a warning", !hasEntries(folder.resolve("none")));
    }

    /**
     * EX-01, EX-07, EX-08 and EX-10: the "Export items" submenu writes the
     * files of the highlighted rows and the ZIP of the checked items, and
     * "Export checked items properties" writes the chosen columns of the
     * checked items.
     */
    @Test
    public void theResultsMenuExportsTheHighlightedAndTheCheckedItems() throws Exception {
        SWTBotTable table = SearchBarDriver.runSearch(bot, QUERY, TIMEOUT_MS);
        assumeTrue("the case needs three " + QUERY + " items", table.rowCount() >= 3);
        table.select(0, 1, 2);
        List<ItemId> rows = new ArrayList<>();
        for (int r = 0; r < 3; r++) {
            IItemId id = itemOfRow(r);
            rows.add(new ItemId(id.getSourceId(), id.getId()));
        }

        // Highlighted items: the files of the rows, as the core exporter writes them
        Path highlighted = Files.createDirectories(folder.resolve("highlighted"));
        System.setProperty(ExportActions.EXPORT_DIR_PROP, highlighted.toString());
        table.contextMenu().menu(legacy("MenuClass.ExportItens")).menu(legacy("MenuClass.ExportHighlighted")).click();
        waitUntil("the files of the highlighted rows must be exported",
                () -> !exportRunning() && fileCount(highlighted) == 3);
        Path expected = folder.resolve("expected-highlighted");
        ItemFileExporter.Result direct = ItemFileExporter.export(source(), rows, expected.toFile(),
                ExportProgress.NONE);
        assertEquals("the export of the core", new ItemFileExporter.Result(3, null, false), direct);
        assertEquals("the names, bytes and dates of the files", listing(expected), listing(highlighted));

        // Checked items to ZIP: a folder entry, the checked items by id, the MD5
        IMultiBookmarks marks = source().getMultiBookmarks();
        marks.clearChecked();
        for (ItemId id : rows) {
            marks.setChecked(true, new iped.engine.data.ItemId(id.sourceId(), id.id()));
        }
        Path zipFolder = Files.createDirectories(folder.resolve("zip"));
        System.setProperty(ExportActions.EXPORT_DIR_PROP, zipFolder.toString());
        table.contextMenu().menu(legacy("MenuClass.ExportItens")).menu(legacy("MenuClass.ExportCheckedToZip")).click();
        Path zip = zipFolder.resolve(legacy("ExportToZIP.DefaultName"));
        assertMd5Dialog(zip, "");
        List<String> names = new ArrayList<>(List.of("1/"));
        for (ItemId id : ExportItemSets.checkedByIdOrder(source())) {
            names.add("1/" + source().getItemByItemId(new iped.engine.data.ItemId(id.sourceId(), id.id())).getName());
        }
        List<String> entryNames = new ArrayList<>();
        for (String entry : zipEntries(zip)) {
            entryNames.add(entry.substring(0, entry.indexOf('|')));
        }
        assertEquals("the entries of the ZIP", names, entryNames);

        // Export checked items properties: the legacy default choice, saved, then the CSV
        Files.deleteIfExists(propsFile);
        Path csvFolder = Files.createDirectories(folder.resolve("csv"));
        System.setProperty(ExportActions.EXPORT_DIR_PROP, csvFolder.toString());
        table.contextMenu(legacy("MenuClass.ExportProps.Checked")).click();
        SWTBotShell dialog = waitForShell(ExportPropertiesDialog.title());
        dialog.bot().button(IDialogConstants.OK_LABEL).click();
        Path csv = csvFolder.resolve(ExportActions.CSV_HOOK_NAME);
        waitUntil("the CSV of the checked items must be written", () -> !exportRunning() && Files.isRegularFile(csv));
        // the legacy default choice, among the fields the dialog lists (legacy checkOnlySelectedProperties)
        Set<String> listed = new HashSet<>();
        for (FieldGroups.Group group : FieldGroups.of(source())) {
            for (String field : group.fields()) {
                listed.add(FieldGroups.legacyName(field));
            }
        }
        TreeSet<String> chosen = new TreeSet<>(PropertySelection.defaults());
        chosen.retainAll(listed);
        List<String> defaults = new ArrayList<>(chosen);
        assertEquals("the saved choice", chosen, PropertySelection.load(propsFile.toFile()));
        StringBuilder header = new StringBuilder("\uFEFF");
        String delimiter = legacy("CopyProperties.CSVDelimiter");
        for (String field : defaults) {
            header.append('"').append(field.toUpperCase()).append('"').append(delimiter);
        }
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        assertEquals("the header of the legacy CSV", header.toString(), lines.get(0));
        assertEquals("a row per checked item", 4, lines.size());
    }

    // ------------------------------------------------------------------

    private void assertMd5Dialog(Path zip, String path) throws IOException {
        SWTBotShell hash = waitForShell(ExportHashDialog.title());
        String shown = hash.bot().textWithId(ExportHashDialog.HASH_WIDGET_ID).getText();
        assertTrue("the path the legacy dialog shows: " + path,
                hash.bot().label(ExportHashDialog.title() + ":\n" + path) != null);
        hash.bot().button(IDialogConstants.OK_LABEL).click();
        waitUntil("the MD5 window must close", () -> !hash.isOpen());
        assertTrue("the ZIP " + zip + " must exist", Files.isRegularFile(zip));
        assertEquals("the MD5 of the ZIP", md5(zip), shown);
    }

    private void assertWarning(String title) {
        SWTBotShell warning = waitForShell(title);
        assertNotNull("the legacy warning",
                warning.bot().label(Messages.getString("MenuListener.ExportTree.Warn", new Object[0])));
        warning.bot().button(IDialogConstants.OK_LABEL).click();
        waitUntil("the warning must close", () -> !warning.isOpen());
    }

    /** The files and folders under {@code root}: path, size, MD5 and the date of a dated file. */
    private List<String> listing(Path root) throws IOException {
        List<String> lines = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted().toList()) {
                if (path.equals(root)) {
                    continue;
                }
                String relative = root.relativize(path).toString().replace('\\', '/');
                if (Files.isDirectory(path)) {
                    lines.add(relative + "/");
                    continue;
                }
                long modified = Files.getLastModifiedTime(path).toMillis();
                // a file whose item has no date keeps the time it was written
                String date = modified < started ? String.valueOf(modified) : "undated";
                lines.add(relative + "|" + Files.size(path) + "|" + md5(path) + "|" + date);
            }
        }
        return lines;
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

    private static boolean hasEntries(Path dir) {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.findAny().isPresent();
        } catch (IOException e) {
            return false;
        }
    }

    private static long fileCount(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).count();
        } catch (IOException e) {
            return -1;
        }
    }

    private static boolean exportRunning() {
        String name = Messages.getString("ExportItems.Exporting");
        return Arrays.stream(Job.getJobManager().find(null)).anyMatch(job -> name.equals(job.getName()));
    }

    /** The items of a menu as shown: the text, submenus indented, separators as "----". */
    private static List<String> describe(SWTBotRootMenu menu) {
        List<String> lines = UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> items = new ArrayList<>();
            describe(menu.widget, "", items);
            return items;
        });
        menu.hide();
        return lines;
    }

    private static void describe(Menu menu, String indent, List<String> lines) {
        for (MenuItem item : menu.getItems()) {
            lines.add(indent + ((item.getStyle() & SWT.SEPARATOR) != 0 ? "----" : item.getText()));
            if (item.getMenu() != null) {
                describe(item.getMenu(), indent + "  ", lines);
            }
        }
    }

    private static List<Integer> selectedDocIds(SWTBotTree tree) {
        return UIThreadRunnable.syncExec((Result<List<Integer>>) () -> {
            List<Integer> ids = new ArrayList<>();
            for (TreeItem item : tree.widget.getSelection()) {
                if (item.getData() instanceof EvidenceTreeModel.Node node) {
                    ids.add(node.docId);
                }
            }
            return ids;
        });
    }

    private IPEDMultiSource source() {
        return sessions.getSession().getSource();
    }

    private static IItemId itemOfRow(int row) {
        return service(SearchService.class).getCurrent().result().getItem(row);
    }

    /** The doc of the parent of {@code item}, or -1. */
    private int parentDocOf(IItemId item) throws IOException {
        IPEDMultiSource source = source();
        Document doc = source.getReader().document(source.getLuceneId(item), Set.of(BasicProps.PARENTID));
        String parentId = doc.get(BasicProps.PARENTID);
        if (parentId == null) {
            return -1;
        }
        return source.getLuceneId(new iped.engine.data.ItemId(item.getSourceId(), Integer.parseInt(parentId)));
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
            Shell dialog = UIThreadRunnable.syncExec((Result<Shell>) ExportMenusTest::innermostDialog);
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
        BundleContext context = FrameworkUtil.getBundle(ExportMenusTest.class).getBundleContext();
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
