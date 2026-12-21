package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sqlite.SQLiteConfig;

import iped.data.IItem;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.FileSystemConfig;
import iped.engine.data.IPEDSource;
import iped.engine.sleuthkit.SleuthkitInputStreamFactory;
import iped.rcp.api.ItemId;
import iped.rcp.app.LifeCycle;
import iped.rcp.app.MovedDataSourceDialog;
import iped.rcp.app.MovedDataSourceDialog.ChooserRequest;
import iped.rcp.casecreation.CaseOpener;
import iped.rcp.casecreation.RecentCasesMenu;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.processing.RecentCasesStore;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseOpenMessages;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.IMovedDataSourceResolver;
import iped.rcp.core.session.MovedDataSources;
import iped.rcp.core.session.SessionState;

/**
 * Task T125 (inventory CI-01; DV-109, DV-110): the SWT question about a moved
 * data source container, in the workbench, from Recent Cases (the same
 * {@code CaseOpener} as Open Case and the open offered after New Case; Open
 * Case itself starts with a native folder dialog SWTBot cannot drive).
 *
 * <p>
 * The release ({@code -Diped.install.dir}) processes a small folder into a
 * case in a new folder of the temporary folder of the system (profile
 * fastmode, with a home and a temporary folder of its own), and the folder is
 * renamed. The question is the product's {@link MovedDataSourceDialog}, the
 * warning included; only its native step is replaced, because SWTBot cannot
 * drive native dialogs: the class registers one more
 * {@link IMovedDataSourceResolver} service with the highest ranking, a
 * {@code MovedDataSourceDialog} over a scripted chooser, which the greedy
 * reference of the case session takes in place of the product's (checked
 * before and after the registration).
 * <ul>
 * <li>the product registers its SWT question and the session binds it;</li>
 * <li>Cancel on the warning refuses the case with the localized
 * missing-evidence text naming the container, and a case whose {@code data}
 * folder refuses new files (read-only media) is refused with its own text
 * without asking; no mapping is written;</li>
 * <li>the warning shows the legacy text and the File..., Folder... and Cancel
 * buttons; a file chooser cancelled goes back to the warning; the folder
 * chosen opens the case, records the mapping, and every file of the source
 * reads with its bytes within a bound (a Swing dialog of the engine would block
 * the read), with no thread inside the Swing dialog of the engine and no AWT
 * dialog showing (the probe; the headless probe of task T145 runs in the child
 * JVMs of {@code MovedDataSourceCaseTest}, since this JVM is not headless until
 * task T145); opened again, the case is not asked.</li>
 * </ul>
 * Task T209 (inventory CI-09; DV-141): the same question about a moved
 * Sleuthkit image, a file only. The release also processes two ISO-9660 images
 * written by {@link Iso9660Image}, each in a case of its own: image A split
 * into {@code t209-a.001} and {@code t209-a.002}, image M in one file,
 * {@code t209-m.iso}; then A moves, renamed, to another folder, and M too. One
 * test walks the legs in order (an image read in this process stays open in
 * it, so it is moved before any of its items is read):
 * <ul>
 * <li>Recent Cases: the warning shows the legacy text and only File... and
 * Cancel (Enter on File...); Cancel refuses the case with the localized
 * missing-evidence text, and the case folder refusing new files (read-only
 * media) refuses it with its own text without the question; the
 * {@code sleuth.db} keeps its paths (read by SQLite) and the access control
 * list of the folder comes back as it was;</li>
 * <li>the open of File ▸ Open Case once its native folder dialog answered
 * ({@code CaseOpener.open} on the UI thread, as the handler calls it): the
 * file chooser filters on the extension of the recorded segment, a cancelled
 * chooser goes back to the warning, and the first moved segment chosen opens
 * the case; the {@code sleuth.db} names the moved segments, in order, and
 * every file of the image reads with its bytes; opened again from Recent
 * Cases, the case is not asked;</li>
 * <li>the open of a case given at startup, on the UI thread
 * ({@code LifeCycle}, here with the workbench window as the parent of the
 * question), of the multicase A+M: M is asked for once, its new path written,
 * and both cases read.</li>
 * </ul>
 * Task T264 (inventory CI-01): the log of the refusals, read through
 * {@link UiLogCapture} ({@link OpenLog}). The user's Cancel of the warning,
 * about the container and about the image, leaves one INFO line of the entry
 * that opened the case, without the stack, and no WARN or ERROR of the open
 * (the session, the checks of the moved data sources, the question): through
 * Recent Cases ({@code CaseOpener}) and in the open of a case given at startup
 * ({@code LifeCycle.openCasesGivenAtStartup}, the method the boot runs, on the
 * UI thread as the boot runs it: {@link BootOpen}; its failure is the text of
 * the error dialog of the boot). Read-only media and a missing segment of the
 * image chosen keep the log of a failure: WARN (Recent Cases) or ERROR (the
 * boot), with the stack of the refusal.
 * Opening these cases turns the robust image reading of the engine off until
 * the process ends (task T220: they have a {@code sleuth.db} of their own), so
 * their items are read in this process; the class puts the flag back at the
 * end, and closes the {@code SleuthkitCase} the engine keeps for each of them,
 * so the classes that come after read the reference case as before.
 * Each leg closes the reference case (Recent Cases closes the open case before
 * it opens another), and {@link #leaveReferenceCaseOpen()} opens it again,
 * because the other UI tests of the same workbench need it. Recent Cases goes
 * to a temporary file while the class runs. Test code is outside FR-031
 * (research R17).
 */
public class MovedDataSourceDialogTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MovedDataSourceDialogTest.class);

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final Duration PROCESSING_TIMEOUT = Duration.ofMinutes(20);
    private static final long READ_TIMEOUT_S = 120;

    /** The Swing dialog of the engine that asks for a moved container ({@code IndexItem.checkIfExistsAndAsk}). */
    private static final String SWING_DIALOG = "iped.utils.SelectImagePathWithDialog";

    private static final Map<String, byte[]> FILES = new LinkedHashMap<>();

    /** The files of image A (T209), split into two segments inside {@code docs/alpha.txt}. */
    private static final Map<String, byte[]> IMAGE_A_FILES = new LinkedHashMap<>();

    /** The files of image M (T209), in one file. */
    private static final Map<String, byte[]> IMAGE_M_FILES = new LinkedHashMap<>();

    private static Path work;
    private static Path caseDir;
    private static Path evidence;
    private static Path moved;
    /** T209: the folder of the images, the two cases, the recorded and the moved image files. */
    private static Path images;
    private static Path caseA;
    private static Path caseM;
    private static Path a001;
    private static Path a002;
    private static Path isoM;
    private static Path moved001;
    private static Path moved002;
    private static Path movedM;
    private static String savedStoreFile;
    /**
     * The robust image reading of the engine when the class starts (T209):
     * the image legs open cases with a sleuth.db of their own, which turns it
     * off until the process ends (task T220); put back at the end, so the
     * classes that come after read the reference case as before. Safe: the
     * Sleuthkit servers of this process, if any, started on the reference
     * case, which {@link #leaveReferenceCaseOpen()} opens again.
     */
    private static Boolean robustReadingBefore;
    private static ServiceRegistration<IMovedDataSourceResolver> registration;
    private static MovedDataSourceDialog scripted;

    /** What the scripted native chooser answers, in order (empty: cancel). */
    private static final ConcurrentLinkedQueue<String> ANSWERS = new ConcurrentLinkedQueue<>();
    /** What the scripted native chooser was asked. */
    private static final List<ChooserRequest> REQUESTS = Collections.synchronizedList(new ArrayList<>());

    @BeforeClass
    public static void processAFolderAndMoveIt() throws Exception {
        String install = System.getProperty("iped.install.dir");
        assumeTrue("set -Diped.install.dir=<release> to process the case of the moved container",
                install != null && !install.isBlank());
        Path installRoot = Path.of(install.trim()).toAbsolutePath().normalize();
        assumeTrue("no iped.jar in " + installRoot, Files.isRegularFile(installRoot.resolve("iped.jar")));

        work = Files.createTempDirectory("iped-t125-swtbot-").toRealPath();
        robustReadingBefore = robustReading();
        savedStoreFile = System.getProperty(RecentCasesStore.FILE_PROP);
        System.setProperty(RecentCasesStore.FILE_PROP, work.resolve(RecentCasesStore.FILE_NAME).toString());
        FILES.put("docs/alpha.txt", lines("ALPHA", 50));
        FILES.put("docs/beta.txt", lines("BETA", 20));
        evidence = work.resolve("evidence");
        for (Map.Entry<String, byte[]> file : FILES.entrySet()) {
            Path path = evidence.resolve(file.getKey());
            Files.createDirectories(path.getParent());
            Files.write(path, file.getValue());
        }
        caseDir = work.resolve("case");

        // T209: image A in two segments, image M in one file
        IMAGE_A_FILES.put("docs/alpha.txt", lines("IMAGE-ALPHA", 150));
        IMAGE_A_FILES.put("docs/beta.txt", lines("IMAGE-BETA", 30));
        IMAGE_M_FILES.put("docs/mike.txt", lines("IMAGE-MIKE", 40));
        images = Files.createDirectories(work.resolve("images"));
        a001 = images.resolve("t209-a.001");
        a002 = images.resolve("t209-a.002");
        writeSplitImage(work.resolve("t209-a.iso"), IMAGE_A_FILES, a001, a002);
        isoM = Iso9660Image.write(images.resolve("t209-m.iso"), "T209_MIKE", IMAGE_M_FILES);
        caseA = work.resolve("case-a");
        caseM = work.resolve("case-m");

        ExecutorService processings = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> runs = List.of(processings.submit(() -> {
                process(installRoot, evidence, caseDir, work, "folder");
                return null;
            }), processings.submit(() -> {
                process(installRoot, a001, caseA, work, "a");
                return null;
            }), processings.submit(() -> {
                process(installRoot, isoM, caseM, work, "m");
                return null;
            }));
            for (Future<?> run : runs) {
                try {
                    run.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    if (e.getCause() instanceof Error error) {
                        throw error;
                    }
                    throw new AssertionError("a processing of the class failed", e.getCause());
                }
            }
        } finally {
            processings.shutdownNow();
        }
        moved = Files.move(evidence, work.resolve("evidence-moved"));
        // where the engine does not look for them: other folders, other names
        Path deeper = Files.createDirectories(work.resolve("relocated").resolve("deeper"));
        moved001 = Files.move(a001, deeper.resolve("t209-moved.001"));
        moved002 = Files.move(a002, deeper.resolve("t209-moved.002"));
        movedM = Files.move(isoM, Files.createDirectories(work.resolve("relocated").resolve("elsewhere"))
                .resolve("t209-m-moved.iso"));

        // the product registers its question, and the session binds it
        BundleContext context = FrameworkUtil.getBundle(MovedDataSourceDialogTest.class).getBundleContext();
        boolean product = context.getServiceReferences(IMovedDataSourceResolver.class, null).stream()
                .anyMatch(ref -> "iped.rcp.app".equals(ref.getBundle().getSymbolicName()));
        assertTrue("iped.rcp.app must register its IMovedDataSourceResolver service", product);
        Object bound = boundResolver();
        assertTrue("the session must bind the SWT question of the application: " + bound,
                bound instanceof MovedDataSourceDialog);

        scripted = new MovedDataSourceDialog((parent, request) -> {
            REQUESTS.add(request);
            return ANSWERS.poll();
        });
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(Constants.SERVICE_RANKING, Integer.MAX_VALUE);
        registration = context.registerService(IMovedDataSourceResolver.class, scripted, properties);
        waitUntil("the session must take the scripted question in place of the product's",
                () -> boundResolver() == scripted, UI_TIMEOUT_MS);
    }

    @AfterClass
    public static void restore() throws Exception {
        Throwable failure = null;
        try {
            if (registration != null) {
                registration.unregister();
                registration = null;
                waitUntil("the session must bind the product's question again",
                        () -> boundResolver() instanceof MovedDataSourceDialog && boundResolver() != scripted,
                        UI_TIMEOUT_MS);
            }
            if (work != null) {
                if (savedStoreFile == null) {
                    System.clearProperty(RecentCasesStore.FILE_PROP);
                } else {
                    System.setProperty(RecentCasesStore.FILE_PROP, savedStoreFile);
                }
                // the engine keeps the SleuthkitCase of each case it opened for the
                // process, with its database and the images it read open: closed
                // here, so the folder of the class can be deleted (no other test
                // opens these temporary cases)
                for (Path imageCase : java.util.Arrays.asList(caseA, caseM)) {
                    closeSleuthkitCase(imageCase);
                }
                FileSystemConfig config = fileSystemConfig();
                if (robustReadingBefore != null && config != null
                        && config.isRobustImageReading() != robustReadingBefore) {
                    config.setRobustImageReading(robustReadingBefore);
                    LOGGER.info("Robust image reading put back to {} for the classes that come after", robustReadingBefore);
                }
                deleteTree(work);
                if (Files.exists(work)) {
                    LOGGER.warn("Could not delete all of the folder of the class: {}", work);
                }
            }
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            // task T145: the toolkit probe, after the clean-up
            ToolkitProbe.assertToolkitFree(failure);
        }
    }

    @Before
    public void noMappingAndNoScript() throws IOException {
        Files.deleteIfExists(mapping());
        ANSWERS.clear();
        REQUESTS.clear();
    }

    /** The other UI tests of this workbench expect the reference case open. */
    @After
    public void leaveReferenceCaseOpen() throws Exception {
        ICaseSessionManager sessions = sessionManager();
        // a failed leg may leave the question or the refusal open: Cancel and close them
        waitUntil("the open that the leg started must end", () -> {
            closeShells(Messages.getString("OpenCase.movedSource.title"), Messages.getString("OpenCase.error.title"));
            return sessions.getState() == SessionState.READY || sessions.getState() == SessionState.CLOSED;
        }, OPEN_TIMEOUT_MS);
        String reference = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        if (reference == null || reference.isBlank()) {
            return;
        }
        Path referenceCase = RecentCasesStore.normalize(Path.of(reference.trim()));
        if (sessions.isOpen() && sessions.getCasePaths().stream().anyMatch(path -> sameCase(path, referenceCase))) {
            return;
        }
        if (sessions.getState() == SessionState.READY) {
            sessions.close();
        }
        // test thread, never the UI thread: open() blocks on the index load
        sessions.open(List.of(referenceCase));
    }

    /**
     * Cancel on the warning, and read-only media: the case is refused with the
     * localized text naming the container, no case stays open, and no mapping
     * is written; read-only media are refused without the question. Task T264:
     * the Cancel, through Recent Cases and in the open of a case given at
     * startup, leaves one INFO line and no WARN or ERROR; read-only media keep
     * the WARN (Recent Cases) and the ERROR (the boot) with the stack.
     */
    @Test
    public void cancelAndReadOnlyMediaRefuseTheCase() throws Exception {
        ICaseSessionManager sessions = sessionManager();
        String line = MovedDataSources.warningText(evidence);
        String title = Messages.getString("OpenCase.movedSource.title");
        String cancelled = Messages.getString("OpenCase.error.evidenceNotFound", (Object) line);
        String readOnly = Messages.getString("OpenCase.error.movedSourceReadOnly", (Object) line);

        try (OpenLog log = new OpenLog(CaseOpener.class)) {
            openFromRecentCases();
            SWTBotShell warning = waitForShell(title);
            assertTrue(dialogText(warning).contains(line));
            QuietButton.click(warning.bot().button(Messages.getString("Cancel")));
            SWTBotShell refusal = waitForShell(Messages.getString("OpenCase.error.title"));
            assertTrue(dialogText(refusal), dialogText(refusal).contains(cancelled));
            refusal.close();
            waitUntil("the refused open must leave no case open", () -> sessions.getState() == SessionState.CLOSED,
                    OPEN_TIMEOUT_MS);
            log.assertCancelledAtInfo();
        }
        assertEquals("the native chooser must not be asked", List.of(), REQUESTS);
        assertFalse("a refused open writes no mapping", Files.exists(mapping()));

        // T264: the open of a case given at startup, cancelled
        try (OpenLog log = new OpenLog(LifeCycle.class)) {
            BootOpen boot = BootOpen.start(sessions, caseDir);
            SWTBotShell warning = waitForShell(title);
            assertTrue(dialogText(warning), dialogText(warning).contains(line));
            QuietButton.click(warning.bot().button(Messages.getString("Cancel")));
            CaseOpenException failure = boot.failure();
            assertEquals("the text of the error dialog of the boot", cancelled, CaseOpenMessages.describe(failure));
            assertEquals(SessionState.CLOSED, sessions.getState());
            log.assertCancelledAtInfo();
        }
        assertEquals("the native chooser must not be asked", List.of(), REQUESTS);
        assertFalse("a refused open writes no mapping", Files.exists(mapping()));

        Path data = caseDir.resolve(IPEDSource.MODULE_DIR).resolve("data");
        try (Denied denied = Denied.newFiles(data)) {
            assumeTrue("this file system lets the test write into a denied folder", denied.refusesNewFiles());
            try (OpenLog log = new OpenLog(CaseOpener.class)) {
                openFromRecentCases();
                SWTBotShell refusal = waitForShell(Messages.getString("OpenCase.error.title"));
                assertTrue(dialogText(refusal), dialogText(refusal).contains(readOnly));
                assertTrue("read-only media are refused without the question", shellsTitled(title).isEmpty());
                refusal.close();
                waitUntil("the refused open must leave no case open",
                        () -> sessions.getState() == SessionState.CLOSED, OPEN_TIMEOUT_MS);
                log.assertFailureWithStack("WARN", "Could not open case ");
            }
            // T264: in the open of a case given at startup too, the log of a failure
            try (OpenLog log = new OpenLog(LifeCycle.class)) {
                CaseOpenException failure = BootOpen.start(sessions, caseDir).failure();
                assertEquals("the text of the error dialog of the boot", readOnly, CaseOpenMessages.describe(failure));
                assertTrue("read-only media are refused without the question", shellsTitled(title).isEmpty());
                assertEquals(SessionState.CLOSED, sessions.getState());
                log.assertFailureWithStack("ERROR", "Could not open case session");
            }
        }
        assertFalse("a refused open writes no mapping", Files.exists(mapping()));
    }

    /**
     * The two steps of DV-110: the warning with the legacy text and its three
     * buttons, Enter on Folder... for a name without an extension; a file
     * chooser cancelled goes back to the warning; the folder chosen opens the
     * case, the mapping is recorded, every file reads with its bytes, and the
     * engine never reaches its Swing dialog. Opened again, the case is not
     * asked.
     */
    @Test
    public void theFolderChosenOpensTheCaseAndTheFilesReadWithTheirBytes() throws Exception {
        ICaseSessionManager sessions = sessionManager();
        ANSWERS.add(""); // the file chooser: cancelled
        ANSWERS.add(moved.toString()); // the folder chooser: the moved folder

        openFromRecentCases();
        SWTBotShell warning = waitForShell(Messages.getString("OpenCase.movedSource.title"));
        assertTrue(dialogText(warning), dialogText(warning).contains(MovedDataSources.warningText(evidence)));
        assertEquals(List.of(Messages.getString("OpenCase.movedSource.file"),
                Messages.getString("OpenCase.movedSource.folder"), Messages.getString("Cancel")), buttons(warning));
        assertEquals("Enter picks Folder... for a name without an extension",
                Messages.getString("OpenCase.movedSource.folder"), defaultButton(warning));

        QuietButton.click(warning.bot().button(Messages.getString("OpenCase.movedSource.file")));
        waitUntil("the file chooser must be asked", () -> REQUESTS.size() == 1, UI_TIMEOUT_MS);
        SWTBotShell again = waitForNewShell(Messages.getString("OpenCase.movedSource.title"), warning);
        QuietButton.click(again.bot().button(Messages.getString("OpenCase.movedSource.folder")));
        waitUntil("the case of the moved container must open", () -> sessions.isOpen()
                && sessions.getCasePaths().stream().anyMatch(path -> sameCase(path, caseDir)), OPEN_TIMEOUT_MS);

        String title = MovedDataSources.chooserTitle(evidence);
        assertEquals(List.of(new ChooserRequest(evidence, false, title, null, work.toString()),
                new ChooserRequest(evidence, true, title, null, work.toString())), REQUESTS);
        assertTrue("the mapping must be recorded", Files.isRegularFile(mapping()));
        String recorded = Files.readString(mapping(), StandardCharsets.UTF_8).trim();
        String key = recorded.substring(0, recorded.indexOf(" = "));
        assertEquals(recorded, evidence, Path.of(key).normalize());
        assertTrue(recorded, recorded.endsWith(" = " + Path.of("..", "evidence-moved")));
        assertEquals(moved, MovedDataSources.mappedLocation(caseDir.resolve(IPEDSource.MODULE_DIR).toFile(), key)
                .normalize());

        assertEquals(digests(FILES), readFiles(sessions));
        assertNoSwingDialog();

        // opened again: the mapping relocates the container, nothing is asked
        int asked = REQUESTS.size();
        openFromRecentCases();
        waitUntil("the reopened case must be READY", () -> sessions.getState() == SessionState.READY
                && sessions.getCasePaths().stream().anyMatch(path -> sameCase(path, caseDir)), OPEN_TIMEOUT_MS);
        assertTrue("reopened, the case must not be asked",
                shellsTitled(Messages.getString("OpenCase.movedSource.title")).isEmpty());
        assertEquals(asked, REQUESTS.size());
        assertEquals(digests(FILES), readFiles(sessions));
        assertNoSwingDialog();
    }

    /**
     * Task T209: the moved Sleuthkit image, asked for a file only, in the
     * order of the class Javadoc: Recent Cases with Cancel and with read-only
     * media; the open of Open Case, with the chooser cancelled once and the
     * moved first segment chosen, the segments written to the
     * {@code sleuth.db} and the files read; Recent Cases again, not asked; the
     * startup open, on the UI thread, of the multicase A+M, asked once for M.
     * Task T264, before the open of Open Case: the log of the Cancel and of
     * the read-only media of Recent Cases, the Cancel in the open of a case
     * given at startup, and a missing segment of the file chosen (Recent
     * Cases), which keeps the WARN with the stack.
     */
    @Test
    public void aMovedImageIsAskedForAFileAndItsNewPathsWrittenToTheSleuthDb() throws Exception {
        ICaseSessionManager sessions = sessionManager();
        String title = Messages.getString("OpenCase.movedSource.title");
        String file = Messages.getString("OpenCase.movedSource.file");
        String lineA = MovedDataSources.warningText(a001);
        String cancelledA = Messages.getString("OpenCase.error.evidenceNotFound", (Object) lineA);
        List<String> recordedA = List.of(a001.toString(), a002.toString());
        List<String> relocatedA = List.of(moved001.toFile().getAbsolutePath(), moved002.toFile().getAbsolutePath());
        ChooserRequest requestA = new ChooserRequest(a001, false, MovedDataSources.chooserTitle(a001), ".001",
                images.toString());
        assertEquals("the processing must record both segments", recordedA, imageRows(caseA));

        // Recent Cases: a file only, and Cancel refuses (T264: at INFO)
        SWTBotShell warning;
        SWTBotShell refusal;
        try (OpenLog log = new OpenLog(CaseOpener.class)) {
            openFromRecentCases(caseA);
            warning = waitForShell(title);
            assertTrue(dialogText(warning), dialogText(warning).contains(lineA));
            assertEquals(List.of(file, Messages.getString("Cancel")), buttons(warning));
            assertEquals("Enter picks File... for an image", file, defaultButton(warning));
            QuietButton.click(warning.bot().button(Messages.getString("Cancel")));
            refusal = waitForShell(Messages.getString("OpenCase.error.title"));
            assertTrue(dialogText(refusal), dialogText(refusal).contains(cancelledA));
            refusal.close();
            waitUntil("the refused open must leave no case open", () -> sessions.getState() == SessionState.CLOSED,
                    OPEN_TIMEOUT_MS);
            log.assertCancelledAtInfo();
        }
        assertEquals("the native chooser must not be asked", List.of(), REQUESTS);
        assertEquals("a refused open writes nothing", recordedA, imageRows(caseA));

        // read-only media: refused without the question (T264: the WARN of a failure)
        List<AclEntry> aclBefore = acl(caseA);
        try (Denied denied = Denied.newFiles(caseA)) {
            if (denied.refusesNewFiles()) {
                try (OpenLog log = new OpenLog(CaseOpener.class)) {
                    openFromRecentCases(caseA);
                    refusal = waitForShell(Messages.getString("OpenCase.error.title"));
                    assertTrue(dialogText(refusal), dialogText(refusal)
                            .contains(Messages.getString("OpenCase.error.movedSourceReadOnly", (Object) lineA)));
                    assertTrue("read-only media are refused without the question", shellsTitled(title).isEmpty());
                    refusal.close();
                    waitUntil("the refused open must leave no case open",
                            () -> sessions.getState() == SessionState.CLOSED, OPEN_TIMEOUT_MS);
                    log.assertFailureWithStack("WARN", "Could not open case ");
                }
            } else {
                LOGGER.warn("This file system lets the test write into a denied folder: read-only leg skipped");
            }
        }
        assertEquals("the access control list of the case folder comes back", aclBefore, acl(caseA));
        assertEquals("a refused open writes nothing", recordedA, imageRows(caseA));

        // T264: the open of the case given at startup, cancelled: INFO
        try (OpenLog log = new OpenLog(LifeCycle.class)) {
            BootOpen boot = BootOpen.start(sessions, caseA);
            warning = waitForShell(title);
            assertTrue(dialogText(warning), dialogText(warning).contains(lineA));
            assertEquals(List.of(file, Messages.getString("Cancel")), buttons(warning));
            QuietButton.click(warning.bot().button(Messages.getString("Cancel")));
            CaseOpenException failure = boot.failure();
            assertEquals("the text of the error dialog of the boot", cancelledA, CaseOpenMessages.describe(failure));
            assertEquals(SessionState.CLOSED, sessions.getState());
            log.assertCancelledAtInfo();
        }
        assertEquals("the native chooser must not be asked", List.of(), REQUESTS);
        assertEquals("a refused open writes nothing", recordedA, imageRows(caseA));

        // T264: a file chosen whose next segment is not there (a copy of the
        // first moved segment alone) keeps the WARN of a failure
        Path lonely = Files.copy(moved001,
                Files.createDirectories(work.resolve("lonely")).resolve("t209-lonely.001"));
        ANSWERS.add(lonely.toString());
        try (OpenLog log = new OpenLog(CaseOpener.class)) {
            openFromRecentCases(caseA);
            warning = waitForShell(title);
            QuietButton.click(warning.bot().button(file));
            refusal = waitForShell(Messages.getString("OpenCase.error.title"));
            String segment = MovedDataSources.segmentText(lonely.resolveSibling("t209-lonely.002"));
            assertTrue(dialogText(refusal), dialogText(refusal)
                    .contains(Messages.getString("OpenCase.error.evidenceNotFound", (Object) segment)));
            refusal.close();
            waitUntil("the refused open must leave no case open", () -> sessions.getState() == SessionState.CLOSED,
                    OPEN_TIMEOUT_MS);
            log.assertFailureWithStack("WARN", "Could not open case ");
        } finally {
            Files.deleteIfExists(lonely);
        }
        assertEquals("the file chooser was asked once", List.of(requestA), REQUESTS);
        assertEquals("a refused open writes nothing", recordedA, imageRows(caseA));
        REQUESTS.clear();

        // the open of Open Case once its folder dialog answered: the chooser
        // cancelled once goes back to the warning, the moved segment opens it
        ANSWERS.add(""); // the file chooser: cancelled
        ANSWERS.add(moved001.toString()); // then the first moved segment
        Shell main = MainWindow.shell();
        UIThreadRunnable.asyncExec(() -> CaseOpener.open(main, sessions, List.of(caseA)));
        warning = waitForShell(title);
        QuietButton.click(warning.bot().button(file));
        waitUntil("the file chooser must be asked", () -> REQUESTS.size() == 1, UI_TIMEOUT_MS);
        SWTBotShell again = waitForNewShell(title, warning);
        QuietButton.click(again.bot().button(file));
        waitUntil("the case of the moved image must open", () -> sessions.isOpen()
                && sessions.getCasePaths().stream().anyMatch(path -> sameCase(path, caseA)), OPEN_TIMEOUT_MS);
        assertEquals(List.of(requestA, requestA), REQUESTS);
        assertEquals("the sleuth.db names the moved segments, in order", relocatedA, imageRows(caseA));
        assertEquals(digests(IMAGE_A_FILES), readFiles(sessions));
        assertNoSwingDialog();

        // opened again: the new paths are found, nothing is asked
        openFromRecentCases(caseA);
        waitUntil("the reopened case must be READY", () -> sessions.getState() == SessionState.READY
                && sessions.getCasePaths().stream().anyMatch(path -> sameCase(path, caseA)), OPEN_TIMEOUT_MS);
        assertTrue("reopened, the case must not be asked", shellsTitled(title).isEmpty());
        assertEquals(2, REQUESTS.size());
        assertEquals(digests(IMAGE_A_FILES), readFiles(sessions));

        // the startup open, on the UI thread: the multicase A+M asks once, for M
        sessions.close();
        ANSWERS.add(movedM.toString());
        AtomicReference<Throwable> startupFailure = new AtomicReference<>();
        UIThreadRunnable.asyncExec(() -> {
            try {
                sessions.open(List.of(caseA, caseM));
            } catch (Throwable e) {
                startupFailure.set(e);
            }
        });
        warning = waitForShell(title);
        assertTrue(dialogText(warning), dialogText(warning).contains(MovedDataSources.warningText(isoM)));
        assertEquals(List.of(file, Messages.getString("Cancel")), buttons(warning));
        QuietButton.click(warning.bot().button(file));
        waitUntil("the multicase must open", () -> startupFailure.get() != null
                || (sessions.isOpen() && sessions.getCasePaths().size() == 2), OPEN_TIMEOUT_MS);
        assertNull("the multicase must open: " + startupFailure.get(), startupFailure.get());
        assertEquals(3, REQUESTS.size());
        assertEquals(new ChooserRequest(isoM, false, MovedDataSources.chooserTitle(isoM), ".iso", images.toString()),
                REQUESTS.get(2));
        assertEquals(List.of(movedM.toFile().getAbsolutePath()), imageRows(caseM));
        assertEquals(relocatedA, imageRows(caseA));
        Map<String, String> both = new java.util.TreeMap<>(digests(IMAGE_A_FILES));
        both.putAll(digests(IMAGE_M_FILES));
        assertEquals(both, readFiles(sessions));
        assertNoSwingDialog();
    }

    // ------------------------------------------------------------------

    private static byte[] lines(String word, int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            text.append(String.format(Locale.ROOT, "%s line %03d of a moved container (task T125, SWTBot)\r\n", word, i));
        }
        return text.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static Path mapping() {
        return caseDir.resolve(IPEDSource.MODULE_DIR).resolve(MovedDataSources.MAPPING_FILE);
    }

    /** File ▸ Recent Cases ▸ the case of the moved container (recorded first). */
    private void openFromRecentCases() {
        openFromRecentCases(caseDir);
    }

    /** File ▸ Recent Cases ▸ {@code target} (recorded first). */
    private void openFromRecentCases(Path target) {
        RecentCasesStore.createDefault().record(target, false);
        String wanted = RecentCasesMenu.displayText(target, false).replace("&", "");
        String[] label = new String[1];
        waitUntil("Recent Cases must list " + target, () -> {
            label[0] = recentCasesMenu().menuItems().stream().filter(item -> item.endsWith(wanted)).findFirst()
                    .orElse(null);
            return label[0] != null;
        }, UI_TIMEOUT_MS);
        recentCasesMenu().menu(label[0]).click();
    }

    private static SWTBotMenu recentCasesMenu() {
        return new SWTBotShell(MainWindow.shell()).menu().menu(Messages.getString("RcpMenu.File"),
                Messages.getString("RcpMenu.RecentCases"));
    }

    /** Reads every text file of the open case through the reading of the viewers, within a bound. */
    private static Map<String, String> readFiles(ICaseSessionManager sessions) throws Exception {
        BundleContext context = FrameworkUtil.getBundle(MovedDataSourceDialogTest.class).getBundleContext();
        ServiceReference<ItemAccessService> ref = context.getServiceReference(ItemAccessService.class);
        assertNotNull("ItemAccessService must be registered by iped.rcp.core", ref);
        ItemAccessService access = context.getService(ref);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Map<String, String>> reads = executor.submit(() -> {
                Map<String, String> digests = new java.util.TreeMap<>();
                for (IPEDSource atomic : sessions.getSession().getSource().getAtomicSources()) {
                    for (int id = 0; id <= atomic.getLastId(); id++) {
                        IItem item;
                        try {
                            item = atomic.getItemByID(id);
                        } catch (RuntimeException e) {
                            continue;
                        }
                        String path = item == null || item.getPath() == null ? "" : item.getPath().replace('\\', '/');
                        String lower = path.toLowerCase(Locale.ROOT);
                        if (!lower.endsWith(".txt") || !lower.contains("/docs/") || item.isDir()) {
                            continue;
                        }
                        try (InputStream in = access.openContent(new ItemId(atomic.getSourceId(), id))) {
                            // the path from docs/: after the root item of the folder, or the
                            // image and its file system (T209)
                            digests.put(path.substring(lower.indexOf("/docs/") + 1), digest(in.readAllBytes()));
                        }
                    }
                }
                return digests;
            });
            // a Swing dialog of the engine would block the read: fail instead of hanging
            try {
                return reads.get(READ_TIMEOUT_S, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                assertNoSwingDialog();
                throw new AssertionError("the files of the case did not read in " + READ_TIMEOUT_S + " s", e);
            }
        } finally {
            executor.shutdownNow();
            context.ungetService(ref);
        }
    }

    private static Map<String, String> digests(Map<String, byte[]> files) throws Exception {
        Map<String, String> digests = new java.util.TreeMap<>();
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            digests.put(file.getKey(), digest(file.getValue()));
        }
        return digests;
    }

    private static String digest(byte[] bytes) throws Exception {
        return bytes.length + " " + java.util.HexFormat.of()
                .formatHex(java.security.MessageDigest.getInstance("MD5").digest(bytes));
    }

    /**
     * The probe of the Swing dialog of the engine in this JVM: no thread
     * inside {@code SelectImagePathWithDialog}, and the toolkit probe of task
     * T145 ({@link ToolkitProbe}): the JVM is headless, so no AWT window or
     * dialog can exist (the look-up of the AWT windows it replaces would load
     * and initialize the AWT window classes), and no AWT thread runs.
     */
    private static void assertNoSwingDialog() {
        List<String> inDialog = Thread.getAllStackTraces().entrySet().stream()
                .filter(entry -> Arrays.stream(entry.getValue())
                        .anyMatch(frame -> frame.getClassName().startsWith(SWING_DIALOG)))
                .map(entry -> entry.getKey().getName()).toList();
        assertEquals("no thread may be in the Swing dialog of the engine", List.of(), inDialog);
        ToolkitProbe.assertToolkitFree();
    }

    /** The question the case session holds now (its greedy reference), read by reflection. */
    private static Object boundResolver() {
        try {
            Object service = sessionManager();
            Field field = CaseSessionService.class.getDeclaredField("movedDataSourceResolver");
            field.setAccessible(true);
            return ((AtomicReference<?>) field.get(service)).get();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("cannot read the question of the case session", e);
        }
    }

    private static ICaseSessionManager sessionManager() {
        BundleContext context = FrameworkUtil.getBundle(MovedDataSourceDialogTest.class).getBundleContext();
        ServiceReference<ICaseSessionManager> ref = context.getServiceReference(ICaseSessionManager.class);
        assertNotNull("ICaseSessionManager must be registered by iped.rcp.core", ref);
        return context.getService(ref);
    }

    private static boolean sameCase(Path a, Path b) {
        return RecentCasesStore.key(a).equals(RecentCasesStore.key(b));
    }

    private SWTBotShell waitForShell(String title) {
        SWTBotShell[] found = new SWTBotShell[1];
        waitUntil("dialog '" + title + "' must open", () -> {
            List<SWTBotShell> shells = shellsTitled(title);
            found[0] = shells.isEmpty() ? null : shells.get(0);
            return found[0] != null;
        }, OPEN_TIMEOUT_MS);
        return found[0];
    }

    /** A shell titled {@code title} other than {@code previous} (the warning shown again). */
    private SWTBotShell waitForNewShell(String title, SWTBotShell previous) {
        SWTBotShell[] found = new SWTBotShell[1];
        waitUntil("dialog '" + title + "' must open again", () -> {
            for (SWTBotShell shell : shellsTitled(title)) {
                if (shell.widget != previous.widget) {
                    found[0] = shell;
                    return true;
                }
            }
            return false;
        }, UI_TIMEOUT_MS);
        return found[0];
    }

    private static List<SWTBotShell> shellsTitled(String title) {
        return UIThreadRunnable.syncExec((Result<List<SWTBotShell>>) () -> {
            List<SWTBotShell> shells = new ArrayList<>();
            for (Shell shell : org.eclipse.swt.widgets.Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())) {
                    shells.add(new SWTBotShell(shell));
                }
            }
            return shells;
        });
    }

    private static void closeShells(String... titles) {
        for (String title : titles) {
            for (SWTBotShell shell : shellsTitled(title)) {
                try {
                    shell.close();
                } catch (RuntimeException e) {
                    // closed meanwhile
                }
            }
        }
    }

    /** The labels of the push buttons of a dialog, in order. */
    private static List<String> buttons(SWTBotShell shell) {
        return UIThreadRunnable.syncExec((Result<List<String>>) () -> {
            List<String> labels = new ArrayList<>();
            collectButtons(shell.widget, labels);
            return labels;
        });
    }

    private static void collectButtons(Control control, List<String> labels) {
        if (control instanceof Button button) {
            labels.add(button.getText());
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collectButtons(child, labels);
            }
        }
    }

    private static String defaultButton(SWTBotShell shell) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            Button button = shell.widget.getDefaultButton();
            return button == null ? null : button.getText();
        });
    }

    /** The title and every label of a dialog (a MessageDialog shows its message in a Label). */
    private static String dialogText(SWTBotShell shell) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            StringBuilder texts = new StringBuilder(shell.widget.getText());
            collectLabels(shell.widget, texts);
            return texts.toString();
        });
    }

    private static void collectLabels(Control control, StringBuilder texts) {
        if (control instanceof Label label) {
            texts.append('\n').append(label.getText());
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collectLabels(child, texts);
            }
        }
    }

    /** Waits on the bot of the main window (T232: never {@code new SWTBot()}, a bot of the active shell). */
    private static void waitUntil(String failure, BooleanSupplier condition, long timeoutMs) {
        MainWindow.bot().waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failure;
            }
        }, timeoutMs);
    }

    /**
     * Processes {@code evidence} into {@code caseDir} with the release, as a
     * user of the CLI does, with a home, a temporary folder and a log of its
     * own ({@code label} names them, so processings run at once), so the
     * {@code ~/.iped} of the user is not written.
     */
    private static void process(Path installRoot, Path evidence, Path caseDir, Path work, String label)
            throws Exception {
        Path temp = Files.createDirectories(work.resolve("tmp-" + label));
        Path home = Files.createDirectories(work.resolve("home-" + label));
        Path log = work.resolve("processing-" + label + ".log");
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        Path java = Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
        List<String> command = List.of(java.toString(), "-splash:" + work.resolve("no-splash.png"),
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + temp, "-Djava.security.manager=allow", "-jar",
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o", caseDir.toString(),
                "-profile", "fastmode", "-log", log.toString(), "--nogui");
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true)
                .redirectOutput(work.resolve("processing-console-" + label + ".log").toFile());
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) {
            builder.environment().put(variable, temp.toString());
        }
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        Process process = builder.start();
        List<ProcessHandle> tree = new ArrayList<>();
        boolean exited;
        long deadline = System.nanoTime() + PROCESSING_TIMEOUT.toNanos();
        while (!(exited = process.waitFor(2, TimeUnit.SECONDS)) && System.nanoTime() - deadline < 0) {
            process.descendants().forEach(tree::add);
        }
        if (!exited) {
            process.descendants().forEach(tree::add);
            process.destroyForcibly();
            tree.forEach(ProcessHandle::destroyForcibly);
            throw new AssertionError("the processing did not end in " + PROCESSING_TIMEOUT);
        }
        for (ProcessHandle handle : tree) {
            handle.onExit().get(30, TimeUnit.SECONDS);
        }
        process.getOutputStream().close();
        assertEquals("the processing must succeed (see " + log + ")", 0, process.exitValue());
        assertTrue("the processing must create the case", Files.isDirectory(caseDir.resolve(IPEDSource.MODULE_DIR)));
    }

    /**
     * Writes the image of {@code files} and splits it into two segments, the
     * split inside the extent of the largest file on a sector boundary (T209:
     * a raw split image, which the Sleuthkit finds from its first segment).
     */
    private static void writeSplitImage(Path whole, Map<String, byte[]> files, Path first, Path second)
            throws IOException {
        byte[] image = Files.readAllBytes(Iso9660Image.write(whole, "T209_ALPHA", files));
        Files.delete(whole);
        byte[] largest = files.values().stream().max((a, b) -> Integer.compare(a.length, b.length)).orElseThrow();
        int offset = -1;
        search: for (int i = 0; i <= image.length - largest.length; i++) {
            for (int j = 0; j < largest.length; j++) {
                if (image[i + j] != largest[j]) {
                    continue search;
                }
            }
            offset = i;
            break;
        }
        assertTrue("the largest file must span two sectors of the image",
                offset >= 0 && largest.length >= 2 * Iso9660Image.SECTOR);
        int split = ((offset + largest.length / 2) / Iso9660Image.SECTOR) * Iso9660Image.SECTOR;
        Files.write(first, Arrays.copyOfRange(image, 0, split));
        Files.write(second, Arrays.copyOfRange(image, split, image.length));
    }

    /**
     * The paths of the image of a case as its {@code sleuth.db} keeps them on
     * disk: the rows of {@code tsk_image_names} by their sequence, read by
     * SQLite (T209; the case has one image).
     */
    private static List<String> imageRows(Path imageCase) throws SQLException {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        List<String> names = new ArrayList<>();
        try (Connection connection = config
                .createConnection("jdbc:sqlite:" + imageCase.resolve(IPEDSource.SLEUTH_DB).toAbsolutePath());
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT name FROM tsk_image_names ORDER BY obj_id, sequence")) {
            while (rows.next()) {
                names.add(rows.getString(1));
            }
        }
        return names;
    }

    /** The file system configuration of the engine of this process, or {@code null} before any case loaded it. */
    private static FileSystemConfig fileSystemConfig() {
        ConfigurationManager manager = ConfigurationManager.get();
        return manager == null ? null : manager.findObject(FileSystemConfig.class);
    }

    /** The robust image reading flag of the engine, or {@code null} before any case loaded the configuration. */
    private static Boolean robustReading() {
        FileSystemConfig config = fileSystemConfig();
        return config == null ? null : config.isRobustImageReading();
    }

    /** The access control list of {@code folder}, or {@code null} without the view (POSIX). */
    private static List<AclEntry> acl(Path folder) throws IOException {
        AclFileAttributeView view = Files.getFileAttributeView(folder, AclFileAttributeView.class);
        return view == null ? null : view.getAcl();
    }

    /**
     * Closes the {@code SleuthkitCase} of the engine cache of a temporary
     * case of this class (T209), with its database and the images it read, so
     * the folder can be deleted; best effort.
     */
    private static void closeSleuthkitCase(Path imageCase) {
        if (imageCase == null || !Files.isRegularFile(imageCase.resolve(IPEDSource.SLEUTH_DB))) {
            return;
        }
        try {
            SleuthkitInputStreamFactory.openSleuthkitCase(imageCase.resolve(IPEDSource.SLEUTH_DB)).close();
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Could not close the Sleuthkit case of {}: {}", imageCase, e.toString());
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // best effort: a leftover temp folder is harmless
                }
            });
        } catch (IOException e) {
            // best effort
        }
    }

    /**
     * The open of a case given at startup (task T264):
     * {@code LifeCycle.openCasesGivenAtStartup}, the method the boot runs, on
     * the UI thread as the boot runs it (here with the workbench window up,
     * which parents the question). Its failure, already logged, is what the
     * boot explains in its error dialog before it exits.
     */
    private static final class BootOpen {

        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final CountDownLatch ended = new CountDownLatch(1);

        private BootOpen() {
        }

        static BootOpen start(ICaseSessionManager sessions, Path target) {
            BootOpen boot = new BootOpen();
            UIThreadRunnable.asyncExec(() -> {
                try {
                    LifeCycle.openCasesGivenAtStartup(sessions, List.of(target));
                } catch (Throwable e) {
                    boot.failure.set(e);
                } finally {
                    boot.ended.countDown();
                }
            });
            return boot;
        }

        /** Waits for the open to end; it must have been refused. */
        CaseOpenException failure() {
            waitUntil("the open of the case given at startup must end", () -> ended.getCount() == 0,
                    OPEN_TIMEOUT_MS);
            Throwable thrown = failure.get();
            assertTrue("the open of the case given at startup must be refused: " + thrown,
                    thrown instanceof CaseOpenException);
            return (CaseOpenException) thrown;
        }
    }

    /**
     * Task T264: the log of an open, through {@link UiLogCapture}: the entry
     * that logs the refusal ({@code CaseOpener} for Open Case and Recent
     * Cases, {@code LifeCycle} for the boot) from INFO up, and the session,
     * the checks of the moved data sources and the question from WARN up. The
     * lines are read by record (a line {@code LEVEL logger - message} and the
     * lines of its stack, the pattern of the capture) and by level, so the
     * more verbose levels a {@code -Dui.log4j} may give these loggers are left
     * out.
     */
    private static final class OpenLog implements AutoCloseable {

        private static final Pattern RECORD = Pattern.compile("(TRACE|DEBUG|INFO|WARN|ERROR|FATAL) (\\S+) - (.*)");

        private static final List<String> LEVELS = List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL");

        private final Class<?> entry;
        private final List<UiLogCapture> captures = new ArrayList<>();

        OpenLog(Class<?> entry) {
            this.entry = entry;
            try {
                captures.add(UiLogCapture.start(entry, "INFO"));
                for (Class<?> logger : List.of(CaseSessionService.class, MovedDataSources.class,
                        MovedDataSourceDialog.class)) {
                    captures.add(UiLogCapture.start(logger, "WARN"));
                }
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }

        /**
         * The user's Cancel: one line of the entry, at INFO, without the
         * stack, naming the Cancel of the question, and no WARN or ERROR of
         * the open.
         */
        void assertCancelledAtInfo() {
            List<String> record = onlyRecordOfTheEntry();
            Matcher line = RECORD.matcher(record.get(0));
            assertTrue(record.get(0), line.matches());
            assertEquals("the refusal of the user's Cancel is logged at INFO: " + record, "INFO", line.group(1));
            assertEquals("without the stack: " + record, 1, record.size());
            assertTrue(record.get(0), line.group(3).contains("the user cancelled the question")
                    && line.group(3).contains("(CANCELLED)"));
            assertNoWarningOfTheSession();
        }

        /** Another refusal: the log of before, one line of the entry at {@code level}, with the stack. */
        void assertFailureWithStack(String level, String message) {
            List<String> record = onlyRecordOfTheEntry();
            Matcher line = RECORD.matcher(record.get(0));
            assertTrue(record.get(0), line.matches());
            assertEquals("the log of a failure: " + record, level, line.group(1));
            assertTrue(record.get(0), line.group(3).startsWith(message));
            assertTrue("with the stack of the refusal: " + record,
                    record.size() > 1 && String.join("\n", record).contains(CaseOpenException.class.getName()));
            assertNoWarningOfTheSession();
        }

        private List<String> onlyRecordOfTheEntry() {
            List<List<String>> records = records(captures.get(0), "INFO");
            assertEquals("one line of " + entry.getName() + " at INFO or above: " + records, 1, records.size());
            Matcher line = RECORD.matcher(records.get(0).get(0));
            assertTrue(records.toString(), line.matches() && entry.getName().equals(line.group(2)));
            return records.get(0);
        }

        private void assertNoWarningOfTheSession() {
            for (UiLogCapture capture : captures.subList(1, captures.size())) {
                assertEquals("no WARN or ERROR of the open", List.of(), records(capture, "WARN"));
            }
        }

        /** The records of {@code capture} at {@code least} or above, each its line and the lines of its stack. */
        private static List<List<String>> records(UiLogCapture capture, String least) {
            int from = LEVELS.indexOf(least);
            List<List<String>> records = new ArrayList<>();
            List<String> current = null;
            for (String line : capture.text().split("\\R")) {
                Matcher record = RECORD.matcher(line);
                if (record.matches()) {
                    current = LEVELS.indexOf(record.group(1)) >= from ? new ArrayList<>() : null;
                    if (current != null) {
                        records.add(current);
                    }
                }
                if (current != null && !line.isEmpty()) {
                    current.add(line);
                }
            }
            return records;
        }

        @Override
        public void close() {
            RuntimeException failure = null;
            for (int i = captures.size() - 1; i >= 0; i--) {
                try {
                    captures.get(i).close();
                } catch (RuntimeException e) {
                    if (failure == null) {
                        failure = e;
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
            captures.clear();
            if (failure != null) {
                throw failure;
            }
        }
    }

    /**
     * A folder that refuses new files while held (read-only media): a deny
     * entry for its owner at the head of its access control list on Windows,
     * the POSIX permissions without the write bits elsewhere; closing gives the
     * access back.
     */
    private static final class Denied implements AutoCloseable {

        private final Path folder;
        private final List<AclEntry> previousAcl;
        private final Set<PosixFilePermission> previousPermissions;

        private Denied(Path folder, List<AclEntry> previousAcl, Set<PosixFilePermission> previousPermissions) {
            this.folder = folder;
            this.previousAcl = previousAcl;
            this.previousPermissions = previousPermissions;
        }

        static Denied newFiles(Path folder) throws IOException {
            AclFileAttributeView acl = Files.getFileAttributeView(folder, AclFileAttributeView.class);
            if (acl != null) {
                List<AclEntry> previous = acl.getAcl();
                List<AclEntry> denied = new ArrayList<>();
                denied.add(AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(Files.getOwner(folder))
                        .setPermissions(EnumSet.of(AclEntryPermission.ADD_FILE, AclEntryPermission.WRITE_DATA,
                                AclEntryPermission.ADD_SUBDIRECTORY, AclEntryPermission.APPEND_DATA))
                        .build());
                denied.addAll(previous);
                acl.setAcl(denied);
                return new Denied(folder, previous, null);
            }
            Set<PosixFilePermission> previous = Files.getPosixFilePermissions(folder);
            Set<PosixFilePermission> readOnly = EnumSet.noneOf(PosixFilePermission.class);
            readOnly.addAll(previous);
            readOnly.removeAll(EnumSet.of(PosixFilePermission.OWNER_WRITE, PosixFilePermission.GROUP_WRITE,
                    PosixFilePermission.OTHERS_WRITE));
            Files.setPosixFilePermissions(folder, readOnly);
            return new Denied(folder, null, previous);
        }

        boolean refusesNewFiles() {
            try {
                Files.delete(Files.createTempFile(folder, "probe", ".tmp"));
                return false;
            } catch (IOException e) {
                return true;
            }
        }

        @Override
        public void close() throws IOException {
            if (previousAcl != null) {
                Files.getFileAttributeView(folder, AclFileAttributeView.class).setAcl(previousAcl);
            } else {
                Files.setPosixFilePermissions(folder, previousPermissions);
            }
        }
    }
}
