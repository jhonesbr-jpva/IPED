package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.util.BytesRef;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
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

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.EngineTempFolder;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.viewers.office.OfficeDocumentState;
import iped.rcp.viewers.office.OfficeDocumentState.Kind;
import iped.rcp.viewers.office.OfficeFrame;
import iped.rcp.viewers.office.OfficeHost;
import iped.rcp.viewers.office.OfficeInstallation;
import iped.rcp.viewers.office.OfficeRuntime;

/**
 * Task T095, step 1/4 (spike S3, research R15.11; decision DS-02 (a) of the
 * user, 2026-12-08): the toolkit-free runtime of the Office viewer embeds the
 * window of the release office in an SWT composite through UNO, with no NOA,
 * no officebean and no AWT, and loads DOCX documents read-only in it. Not
 * registered in the Preview yet (step 2/4): the legs drive the runtime from
 * a shell of their own.
 *
 * <ul>
 * <li>the office of the legs is the one of {@code -DlibreOfficePath} (the
 * harness extracts the {@code tools/libreoffice.zip} of the release into
 * {@code target/}); without it every leg is skipped by assumption, and no run
 * reads or writes {@code ~/.iped/libreoffice6};</li>
 * <li>a DOCX of the case copy (by its type, skipped by assumption when the copy
 * has none) and the DOCX documents of the shared synthetic case
 * ({@link OfficeFixtures}) load read-only, with macros never run and links
 * never updated (read back over UNO), in the window of {@code soffice}, whose
 * HWND is the child of the composite; no {@code .~lock.*#} file appears beside
 * the item copy; the UI thread is never held more than 1 s while the window is
 * created and the documents load;</li>
 * <li>after the close, no process of the launched tree runs, the profile and
 * the temporary folder of the office (in the session folder) are gone, and the
 * temporary folder of the system has no name it did not have before (a name
 * that goes is only logged: other parts of the workbench may release their
 * copies meanwhile);</li>
 * <li>no NOA {@code LocalOfficeApplication} nor {@code NativeView} nor
 * officebean class ({@code com.sun.star.comp.beans}) is loaded
 * ({@code target/swtbot-class-load.log}, from {@code -Xlog:class+load}), the
 * pipe of UNO comes from the child-first loader over the UNO jar of the
 * wrapper, and the legs start no thread of the AWT or JavaFX toolkits.</li>
 * </ul>
 * The class opens the synthetic case through the session service and opens the
 * reference case ({@code -Dcase.dir}) again at the end, with its bookmark files
 * put back ({@link CaseBookmarkFiles}). Linux legs (X11, XWayland): task T154.
 * Test code is outside FR-031 (research R17).
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class OfficeViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeViewerTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long START_TIMEOUT_MS = 120_000;

    /** The longest the UI thread may be held while the window is created and documents load. */
    private static final long MAX_UI_HOLD_MS = 1_000;

    /** {@code MacroExecMode.NEVER_EXECUTE} and {@code UpdateDocMode.NO_UPDATE}. */
    private static final int NEVER_EXECUTE = 0;
    private static final int NO_UPDATE = 0;

    /** The toolkit threads of the T145 probe (MovedDataSourceCaseTest.TOOLKIT_THREADS). */
    private static final List<String> TOOLKIT_THREADS = List.of("AWT-EventQueue", "AWT-Shutdown", "AWT-Windows", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "AWT-XAWT", "AWT-AppKit", "TimerQueue", "JavaFX Application Thread", "QuantumRenderer", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            "InvokeLaterDispatcher"); //$NON-NLS-1$

    /** The classes no leg may load (NOA and the officebean, FR-031). */
    private static final List<String> FORBIDDEN_CLASSES = List.of("LocalOfficeApplication", //$NON-NLS-1$
            "ag.ion.bion.officelayer.NativeView", "com.sun.star.comp.beans."); //$NON-NLS-1$ //$NON-NLS-2$

    private static OfficeInstallation installation;
    private static List<Path> referenceCase;
    private static CaseBookmarkFiles referenceFiles;
    private static boolean referenceClosed;
    private static int legsRun;

    @BeforeClass
    public static void findTheOffice() throws Exception {
        MainWindow.bot();
        String explicit = System.getProperty(OfficeInstallation.PATH_PROP);
        assumeTrue("set -D" + OfficeInstallation.PATH_PROP + "=<extracted office> (the harness extracts the"
                + " tools/libreoffice.zip of -Diped.install.dir)", explicit != null && !explicit.isBlank());
        installation = OfficeInstallation.find().orElse(null);
        assumeTrue("no LibreOffice in -D" + OfficeInstallation.PATH_PROP + "=" + explicit, installation != null);
        ICaseSessionManager sessions = sessionManager();
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        referenceCase = sessions.getCasePaths();
    }

    /** The other UI tests of this workbench expect the reference case open. */
    @AfterClass
    public static void openTheReferenceCaseAgain() throws Exception {
        if (!referenceClosed) {
            return;
        }
        referenceClosed = false;
        List<Throwable> failures = new ArrayList<>();
        ICaseSessionManager sessions = sessionManager();
        try {
            if (sessions.getState() == SessionState.READY) {
                sessions.close();
            }
        } catch (Throwable t) {
            failures.add(t);
        }
        try {
            referenceFiles.restore();
        } catch (Throwable t) {
            failures.add(t);
        }
        try {
            SearchBarDriver.openCase(MainWindow.bot(), referenceCase, OPEN_TIMEOUT_MS);
        } catch (Throwable t) {
            failures.add(t);
        }
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the reference case was not opened again");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    /** A DOCX of the case copy loads read-only in the embedded window. */
    @Test
    public void a_aDocxOfTheCaseCopyLoadsReadOnlyInTheEmbeddedWindow() throws Exception {
        List<ItemId> docx = itemsOfType(OfficeFixtures.DOCX, 5_000_000, 1);
        assumeTrue("the case copy has no DOCX item of up to 5 MB", !docx.isEmpty());
        ItemAccessService access = service(ItemAccessService.class);
        IItem item = access.resolve(docx.get(0));
        try {
            File copy = item.getTempFile();
            LOGGER.info("T095: DOCX of the case copy {} ({} bytes) as {}", item.getName(), item.getLength(), copy); //$NON-NLS-1$
            embedAndLoad(List.of(copy.toPath()));
        } finally {
            item.dispose();
        }
    }

    /**
     * The DOCX documents of the synthetic case (the known-content text
     * converted by the office and the parser fixture) load one after the other
     * in the same frame.
     */
    @Test
    public void b_theDocxDocumentsOfTheSyntheticCaseLoadReadOnly() throws Exception {
        String install = System.getProperty("iped.install.dir"); //$NON-NLS-1$
        assumeTrue("set -Diped.install.dir=<release> to process the synthetic case",
                install != null && !install.isBlank());
        Path installRoot = Path.of(install.trim()).toAbsolutePath().normalize();
        assumeTrue("no iped.jar in " + installRoot, Files.isRegularFile(installRoot.resolve("iped.jar"))); //$NON-NLS-1$
        Path synthetic = OfficeFixtures.syntheticCase(installation, installRoot);

        ICaseSessionManager sessions = sessionManager();
        referenceFiles = CaseBookmarkFiles.snapshot(referenceCase);
        sessions.close();
        referenceClosed = true;
        SearchBarDriver.openCase(MainWindow.bot(), List.of(synthetic), OPEN_TIMEOUT_MS);

        List<ItemId> docx = itemsOfType(OfficeFixtures.DOCX, 5_000_000, 10);
        ItemAccessService access = service(ItemAccessService.class);
        List<IItem> items = new ArrayList<>();
        try {
            List<Path> files = new ArrayList<>();
            Set<String> names = new TreeSet<>();
            for (ItemId id : docx) {
                IItem item = access.resolve(id);
                items.add(item);
                names.add(item.getName());
                files.add(item.getTempFile().toPath());
            }
            assertTrue("the synthetic case must have both DOCX documents: " + names,
                    names.contains(OfficeFixtures.TEXT_DOCX) && names.contains(OfficeFixtures.MOCK_DOCX));
            embedAndLoad(files);
        } finally {
            items.forEach(IItem::dispose);
        }
    }

    /**
     * No class of NOA nor of the officebean was loaded, and the UNO pipe came
     * from the child-first loader over the UNO jar of the wrapper.
     */
    @Test
    public void c_noNoaNorOfficebeanClassLoaded() throws Exception {
        assumeTrue("no Office leg ran", legsRun > 0);
        List<String> loaded = loadedClassLines();
        List<String> forbidden = loaded.stream().filter(line -> FORBIDDEN_CLASSES.stream().anyMatch(line::contains))
                .toList();
        assertTrue("classes of NOA or of the officebean were loaded: " + forbidden, forbidden.isEmpty());
        List<String> pipe = loaded.stream()
                .filter(line -> line.contains("com.sun.star.lib.connections.pipe.PipeConnection ")).toList(); //$NON-NLS-1$
        assertFalse("the UNO pipe connection must be loaded by the legs", pipe.isEmpty());
        if (pipe.get(0).contains(" source: ")) { //$NON-NLS-1$
            assertTrue("the UNO pipe must come from the UNO runtime jar of the wrapper: " + pipe,
                    pipe.get(0).contains("libreoffice-7.2.2.jar")); //$NON-NLS-1$
        }
        LOGGER.info("T095: toolkit threads at the end of the Office legs: {}", toolkitThreads()); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // the leg

    /**
     * Starts the office, embeds a frame in a composite of a new shell, loads
     * {@code files} read-only one after the other and checks the window, the
     * documents and the UI thread; then closes and checks that nothing is left.
     */
    private void embedAndLoad(List<Path> files) throws Exception {
        Path session = EngineTempFolder.ofThisJvm().orElse(null);
        assumeTrue("no engine temporary folder (session folder) in this JVM", session != null);
        Set<String> tempBefore = tempListing();
        Set<String> toolkitBefore = toolkitThreads();
        Display display = Display.getDefault();
        AtomicReference<Shell> shell = new AtomicReference<>();
        long handle = ui(() -> {
            Shell created = new Shell(display, SWT.SHELL_TRIM);
            created.setText("T095 Office runtime"); //$NON-NLS-1$
            created.setLayout(new FillLayout());
            OfficeHost host = new OfficeHost(created);
            created.setSize(900, 700);
            created.open();
            shell.set(created);
            return host.nativeHandle();
        });
        assertTrue("the composite has a native handle", handle != 0);
        OfficeRuntime runtime = null;
        Set<ProcessHandle> processes = Set.of();
        Path folder = null;
        try {
            long started = System.nanoTime();
            runtime = OfficeRuntime.start(installation, session, START_TIMEOUT_MS);
            processes = runtime.processes();
            folder = runtime.folder();
            LOGGER.info("T095: office started in {} ms, processes {}, folder {}", //$NON-NLS-1$
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), describe(processes), folder);
            assertEquals("the folder of the office is in the session folder", session, folder.getParent());
            assertTrue(Files.isDirectory(runtime.profileFolder()));
            assertTrue(Files.isDirectory(runtime.tempFolder()));
            assertTrue(runtime.isAlive());

            OfficeRuntime current = runtime;
            String refused = ui(() -> {
                try {
                    current.embed(handle, OfficeHost.isXEmbed());
                    return "no exception"; //$NON-NLS-1$
                } catch (IllegalStateException e) {
                    return null;
                } catch (IOException e) {
                    return e.toString();
                }
            });
            assertEquals("a UNO call on the UI thread must be refused", null, refused);

            OfficeFrame frame;
            long held;
            try (UiThreadHold hold = new UiThreadHold(display)) {
                frame = runtime.embed(handle, OfficeHost.isXEmbed());
                OfficeFrame embedded = frame;
                String uiCall = ui(() -> {
                    try {
                        embedded.state();
                        return "no exception"; //$NON-NLS-1$
                    } catch (IllegalStateException e) {
                        return null;
                    }
                });
                assertEquals("a UNO call of a frame on the UI thread must be refused", null, uiCall);
                for (Path file : files) {
                    long load = System.nanoTime();
                    OfficeDocumentState state = frame.loadReadOnly(file.toUri());
                    LOGGER.info("T095: {} loaded in {} ms: {}", file.getFileName(), //$NON-NLS-1$
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - load), state);
                    assertNotNull(state);
                    assertEquals(Kind.TEXT, state.kind());
                    assertTrue("loaded read-only: " + state, state.readOnly());
                    assertEquals("macros never run: " + state, NEVER_EXECUTE, state.macroExecutionMode());
                    assertEquals("links never updated: " + state, NO_UPDATE, state.updateDocMode());
                    assertFalse(state.modified());
                    assertEquals(file.toUri().toASCIIString(), state.url());
                    assertEquals(state, frame.state());
                    assertNoLockFileBeside(file);
                }
                held = hold.longestMs();
            }
            LOGGER.info("T095: longest UI thread hold while embedding and loading: {} ms", held); //$NON-NLS-1$
            assertTrue("the UI thread was held " + held + " ms", held <= MAX_UI_HOLD_MS);
            if ("win32".equals(SWT.getPlatform())) { //$NON-NLS-1$
                assertWindowUnderTheComposite(handle, frame, processes);
            }
            frame.dispose();
        } finally {
            ui(() -> {
                if (shell.get() != null && !shell.get().isDisposed()) {
                    shell.get().dispose();
                }
                return null;
            });
            if (runtime != null) {
                runtime.close();
            }
        }
        legsRun++;
        List<ProcessHandle> alive = processes.stream().filter(ProcessHandle::isAlive).toList();
        assertTrue("processes of the office still run after the close: " + describe(Set.copyOf(alive)),
                alive.isEmpty());
        assertFalse("the profile and the temporary folder of the office must be gone: " + folder,
                folder != null && Files.exists(folder));
        Set<String> tempAfter = tempListing();
        Set<String> added = new TreeSet<>(tempAfter);
        added.removeAll(tempBefore);
        Set<String> removed = new TreeSet<>(tempBefore);
        removed.removeAll(tempAfter);
        if (!removed.isEmpty()) {
            // a removal is never a leftover: other parts of the workbench may release their copies meanwhile
            LOGGER.info("T095: names gone from the temporary folder of the system during the leg: {}", removed); //$NON-NLS-1$
        }
        assertTrue("the Office leg left names in the temporary folder of the system: " + added, added.isEmpty());
        Set<String> toolkitAfter = toolkitThreads();
        toolkitAfter.removeAll(toolkitBefore);
        assertTrue("the Office leg started toolkit threads: " + toolkitAfter, toolkitAfter.isEmpty());
    }

    /** No {@code .~lock.<name>#} file of the office beside {@code file}. */
    private static void assertNoLockFileBeside(Path file) throws IOException {
        try (Stream<Path> siblings = Files.list(file.getParent())) {
            List<String> locks = siblings.map(p -> p.getFileName().toString())
                    .filter(name -> name.startsWith(".~lock.") && name.endsWith("#")).toList(); //$NON-NLS-1$ //$NON-NLS-2$
            assertTrue("lock files beside " + file + ": " + locks, locks.isEmpty());
        }
    }

    /**
     * The container window of the frame is the first child window of the
     * composite, owned by a process of the office, and visible (Win32 through
     * the internal {@code OS} class of SWT, by reflection).
     */
    private static void assertWindowUnderTheComposite(long composite, OfficeFrame frame, Set<ProcessHandle> processes)
            throws Exception {
        long window = frame.windowHandle();
        assertTrue("the office frame has a window handle", window != 0);
        long child = ui(() -> win32Long("GetWindow", composite, "GW_CHILD")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("the office window is the child of the composite", window, child);
        long parent = ui(() -> win32Long("GetParent", window, null)); //$NON-NLS-1$
        assertEquals(composite, parent);
        long owner = ui(() -> windowProcess(window));
        Set<Long> pids = processes.stream().map(ProcessHandle::pid).collect(Collectors.toSet());
        assertTrue("the window belongs to the office (" + owner + " in " + pids + ")", pids.contains(owner));
        assertTrue("the office window is visible", ui(() -> win32Boolean("IsWindowVisible", window))); //$NON-NLS-1$
    }

    private static long win32Long(String name, long hwnd, String constant) {
        try {
            Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS", true, Display.class.getClassLoader()); //$NON-NLS-1$
            if (constant == null) {
                return (Long) os.getMethod(name, long.class).invoke(null, hwnd);
            }
            int value = os.getField(constant).getInt(null);
            return (Long) os.getMethod(name, long.class, int.class).invoke(null, hwnd, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean win32Boolean(String name, long hwnd) {
        try {
            Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS", true, Display.class.getClassLoader()); //$NON-NLS-1$
            return (Boolean) os.getMethod(name, long.class).invoke(null, hwnd);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static long windowProcess(long hwnd) {
        try {
            Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS", true, Display.class.getClassLoader()); //$NON-NLS-1$
            Method method = os.getMethod("GetWindowThreadProcessId", long.class, int[].class); //$NON-NLS-1$
            int[] pid = new int[1];
            method.invoke(null, hwnd, pid);
            return pid[0];
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // ------------------------------------------------------------------
    // the class load record

    /**
     * The lines of the classes loaded by this JVM: the
     * {@code -Xlog:class+load} file of the harness (and its rotated files),
     * else the class hierarchy printed by {@code jcmd} of the runtime.
     */
    private static List<String> loadedClassLines() throws Exception {
        Optional<Path> log = classLoadLog();
        if (log.isPresent() && Files.isRegularFile(log.get())) {
            List<String> lines = new ArrayList<>();
            try (Stream<Path> files = Files.list(log.get().getParent())) {
                for (Path file : files.filter(p -> p.getFileName().toString().startsWith(log.get().getFileName().toString()))
                        .sorted().toList()) {
                    lines.addAll(Files.readAllLines(file, StandardCharsets.ISO_8859_1));
                }
            }
            LOGGER.info("T095: {} class load lines in {}", lines.size(), log.get()); //$NON-NLS-1$
            return lines;
        }
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "jcmd.exe" : "jcmd"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        Path jcmd = Path.of(System.getProperty("java.home"), "bin", exe); //$NON-NLS-1$ //$NON-NLS-2$
        assumeTrue("no class load record (-Xlog:class+load) and no jcmd in " + jcmd, Files.isRegularFile(jcmd));
        Process process = new ProcessBuilder(jcmd.toString(), Long.toString(ProcessHandle.current().pid()),
                "VM.class_hierarchy").redirectErrorStream(true).start(); //$NON-NLS-1$
        String out;
        try (InputStream in = process.getInputStream()) {
            out = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
        process.waitFor(2, TimeUnit.MINUTES);
        return List.of(out.split("\r?\n")); //$NON-NLS-1$
    }

    /** The file of the {@code -Xlog:class+load} option of this JVM, if it has one. */
    private static Optional<Path> classLoadLog() {
        for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (argument.startsWith("-Xlog:class+load") && argument.contains("file=")) { //$NON-NLS-1$ //$NON-NLS-2$
                String file = argument.substring(argument.indexOf("file=") + "file=".length()); //$NON-NLS-1$ //$NON-NLS-2$
                int end = file.indexOf(':', file.length() > 2 && file.charAt(1) == ':' ? 2 : 0);
                return Optional.of(Path.of(end < 0 ? file : file.substring(0, end)));
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------
    // helpers

    /** The items of the open case of the exact type {@code type}, of up to {@code maxBytes}, at most {@code max}. */
    private static List<ItemId> itemsOfType(String type, long maxBytes, int max) throws IOException {
        IPEDMultiSource source = sessionManager().getSession().getSource();
        IPEDSearcher searcher = new IPEDSearcher(source,
                SortedDocValuesField.newSlowExactQuery(BasicProps.CONTENTTYPE, new BytesRef(type)));
        searcher.setRewritequery(false);
        MultiSearchResult result = searcher.multiSearch();
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        for (int i = 0; i < result.getLength() && found.size() < max; i++) {
            IItemId engineId = result.getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item == null || item.isDir() || item.getLength() == null || item.getLength() <= 0
                    || item.getLength() > maxBytes) {
                continue;
            }
            found.add(id);
        }
        return found;
    }

    private static Set<String> tempListing() throws IOException {
        Path temp = Path.of(System.getProperty("java.io.tmpdir")); //$NON-NLS-1$
        String system = System.getenv("TEMP"); //$NON-NLS-1$
        if (system != null && !system.isBlank()) {
            temp = Path.of(system);
        }
        try (Stream<Path> names = Files.list(temp)) {
            return names.map(p -> p.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
        }
    }

    private static Set<String> toolkitThreads() {
        return Thread.getAllStackTraces().keySet().stream().map(Thread::getName)
                .filter(name -> TOOLKIT_THREADS.stream().anyMatch(name::startsWith))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static String describe(Set<ProcessHandle> handles) {
        return handles.stream().map(h -> h.pid() + ":" //$NON-NLS-1$
                + h.info().command().map(c -> Path.of(c).getFileName().toString()).orElse("?")) //$NON-NLS-1$
                .collect(Collectors.joining(", ", "[", "]")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }

    private static ICaseSessionManager sessionManager() {
        return service(ICaseSessionManager.class);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(OfficeViewerTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    private static <T> T ui(Result<T> action) {
        return UIThreadRunnable.syncExec(action);
    }
}
