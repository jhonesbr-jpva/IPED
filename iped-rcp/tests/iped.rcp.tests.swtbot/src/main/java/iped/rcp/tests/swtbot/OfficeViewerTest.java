package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.util.BytesRef;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MPartStack;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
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
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.EngineTempFolder;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.office.OfficeContentViewer;
import iped.rcp.viewers.office.OfficeDocumentState;
import iped.rcp.viewers.office.OfficeDocumentState.Kind;
import iped.rcp.viewers.office.OfficeFrame;
import iped.rcp.viewers.office.OfficeHost;
import iped.rcp.viewers.office.OfficeInstallation;
import iped.rcp.viewers.office.OfficeLoad;
import iped.rcp.viewers.office.OfficeMissingViewer;
import iped.rcp.viewers.office.OfficeRuntime;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.utils.FileContentSource;
import iped.viewers.util.LibreOfficeFinder;

/**
 * Task T095 (spike S3, research R15.11; decision DS-02 (a) of the user,
 * 2026-12-08): the window of the release office embedded in an SWT composite
 * through UNO, with no NOA, no officebean and no AWT.
 *
 * <p>
 * Step 1/4 — the toolkit-free runtime, driven from a shell of the test:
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
 * temporary folder of the system has no name it did not have before.</li>
 * </ul>
 *
 * <p>
 * Step 2/4 — the Office viewer of the Preview ({@link OfficeContentViewer}),
 * with the synthetic case open:
 * <ul>
 * <li>registered last in the Preview, it wins over the image viewer for
 * {@code image/x-pcx}, {@code image/vnd.dxf} and {@code image/cdr} and takes
 * {@code text/csv}; without an office the slot is the notice
 * ({@link OfficeMissingViewer});</li>
 * <li>a document of each type — DOCX, XLSX, PPTX, PPS and PPSX (copied as
 * presentations: no slide show runs), ODS, CSV and DBF (with import options:
 * no options dialog of the office), and a hand-written DXF (Draw) — selected
 * as the results table selects it loads read-only from a copy in the session
 * folder, with the bars hidden and a text zoomed to the page width, no lock
 * file beside the copy, the copy of the document before deleted, the UI
 * thread never held more than 1 s;</li>
 * <li>the window of the office hides on an item switch and on a tab switch and
 * shows again; "copy viewer image" gives a non-empty image; the Preview moved
 * to another stack keeps the window under its composite and loads the next
 * document there;</li>
 * <li>a hung office (suspended, holding the UI thread in a synchronous message
 * to its window) is killed by the watchdog within its period and restarted
 * with the legacy message, and the document loads again once; a killed office
 * restarts and reloads once, and a second death of the same document restarts
 * without a reload;</li>
 * <li>a viewer disposed (in a shell of the test) leaves no process of its
 * office, no copy and no profile, and nothing new in the temporary folder of
 * the system; its window follows the size of the composite.</li>
 * </ul>
 * No NOA {@code LocalOfficeApplication} nor {@code NativeView} nor officebean
 * class ({@code com.sun.star.comp.beans}) is loaded
 * ({@code target/swtbot-class-load.log}, from {@code -Xlog:class+load}), the
 * pipe of UNO comes from the child-first loader over the UNO jar of the
 * wrapper, and the legs start no thread of the AWT or JavaFX toolkits. The
 * class opens the synthetic case through the session service and opens the
 * reference case ({@code -Dcase.dir}) again at the end, with its bookmark
 * files put back ({@link CaseBookmarkFiles}). Linux legs (X11, XWayland): task
 * T154. The highlight and the hit navigation come in step 3/4. Test code is
 * outside FR-031 (research R17).
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class OfficeViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeViewerTest.class);

    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long START_TIMEOUT_MS = 120_000;
    private static final long LOAD_TIMEOUT_MS = 120_000;

    /** The longest the UI thread may be held while the window is created and documents load. */
    private static final long MAX_UI_HOLD_MS = 1_000;

    /** The longest a hung office may hold the UI thread: two periods of the watchdog and a margin. */
    private static final long MAX_HUNG_HOLD_MS = 12_000;

    /** {@code MacroExecMode.NEVER_EXECUTE} and {@code UpdateDocMode.NO_UPDATE}. */
    private static final int NEVER_EXECUTE = 0;
    private static final int NO_UPDATE = 0;

    /** {@code DocumentZoomType.PAGE_WIDTH}. */
    private static final int PAGE_WIDTH = 1;

    /** {@code PROCESS_SUSPEND_RESUME} of {@code OpenProcess}. */
    private static final int PROCESS_SUSPEND_RESUME = 0x0800;

    private static final String PREVIEW_PART_ID = HtmlViewerTest.PREVIEW_PART_ID;
    private static final String TEXT_PART_ID = "iped.rcp.viewers.part.text"; //$NON-NLS-1$
    private static final String BOTTOM_STACK_ID = "iped.rcp.app.partstack.bottom"; //$NON-NLS-1$

    /** Stamps of the probe viewers, far above the stamps of the coordinators and of the other probes. */
    private static final AtomicLong PROBE_STAMPS = new AtomicLong(950_000_000_000_000_000L);

    /** The toolkit threads of the T145 probe (MovedDataSourceCaseTest.TOOLKIT_THREADS). */
    private static final List<String> TOOLKIT_THREADS = List.of("AWT-EventQueue", "AWT-Shutdown", "AWT-Windows", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "AWT-XAWT", "AWT-AppKit", "TimerQueue", "JavaFX Application Thread", "QuantumRenderer", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            "InvokeLaterDispatcher"); //$NON-NLS-1$

    /** The classes no leg may load (NOA and the officebean, FR-031). */
    private static final List<String> FORBIDDEN_CLASSES = List.of("LocalOfficeApplication", //$NON-NLS-1$
            "ag.ion.bion.officelayer.NativeView", "com.sun.star.comp.beans."); //$NON-NLS-1$ //$NON-NLS-2$

    /** A document of each type of the Office legs and what the office makes of it. */
    private record Expected(String name, Kind kind, String copyExtension, boolean slideShow) {
    }

    private static final List<Expected> TYPES = List.of(new Expected(OfficeFixtures.TEXT_DOCX, Kind.TEXT, "docx", false), //$NON-NLS-1$
            new Expected(OfficeFixtures.SHEETS_XLSX, Kind.SPREADSHEET, "xlsx", false), //$NON-NLS-1$
            new Expected(OfficeFixtures.SLIDES_PPTX, Kind.PRESENTATION, "pptx", false), //$NON-NLS-1$
            new Expected(OfficeFixtures.SLIDES_PPS, Kind.PRESENTATION, "ppt", true), //$NON-NLS-1$
            new Expected(OfficeFixtures.SLIDES_PPSX, Kind.PRESENTATION, "pptx", true), //$NON-NLS-1$
            new Expected(OfficeFixtures.SHEETS_ODS, Kind.SPREADSHEET, "ods", false), //$NON-NLS-1$
            new Expected(OfficeFixtures.TABLE_CSV, Kind.SPREADSHEET, "csv", false), //$NON-NLS-1$
            new Expected(OfficeFixtures.TABLE_DBF, Kind.SPREADSHEET, "dbf", false), //$NON-NLS-1$
            new Expected(OfficeFixtures.DRAWING_DXF, Kind.DRAWING, "dxf", false)); //$NON-NLS-1$

    private static OfficeInstallation installation;
    private static List<Path> referenceCase;
    private static CaseBookmarkFiles referenceFiles;
    private static boolean referenceClosed;
    private static boolean syntheticOpen;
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
        List<Throwable> failures = new ArrayList<>();
        try {
            restoreThePreview();
        } catch (Throwable t) {
            failures.add(t);
        }
        if (referenceClosed) {
            referenceClosed = false;
            syntheticOpen = false;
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
        }
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("the workbench was not put back");
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    // ------------------------------------------------------------------
    // step 1/4: the runtime in a shell of the test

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
        openTheSyntheticCase();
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

    // ------------------------------------------------------------------
    // step 2/4: the Office viewer of the Preview

    /**
     * The Preview registers the Office viewer last: it wins over the image
     * viewer for the legacy image types and takes CSV; without an office the
     * slot is the notice. The office of the Preview started when the Preview
     * was created.
     */
    @Test
    public void c_thePreviewRegistersTheOfficeViewerLast() throws Exception {
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        List<ContentViewer> viewers = ui(() -> preview.multiViewer().viewers());
        assertSame("the Office viewer is the last viewer of the Preview: " + viewers, office,
                viewers.get(viewers.size() - 1));
        for (String type : List.of("image/x-pcx", "image/vnd.dxf", "image/vnd.dxf; format=ascii", "image/cdr", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                "text/csv", OfficeFixtures.DOCX, "application/vnd.ms-powerpoint", "application/x-dbf", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "application/vnd.oasis.opendocument.spreadsheet")) { //$NON-NLS-1$
            assertSame(type + " goes to the Office viewer", office, elect(viewers, type));
        }
        assertFalse("image/png stays with the image viewer", elect(viewers, "image/png") instanceof OfficeContentViewer); //$NON-NLS-1$
        assertTrue(PreviewViewerPart.officeSlot(Optional.empty()) instanceof OfficeMissingViewer);
        assertTrue(PreviewViewerPart.officeSlot(Optional.of(installation)) instanceof OfficeContentViewer);
        HitNavigator hits = office.hits();
        assertNotNull("the query hits of the legacy viewer (getHitsSupported() == 0)", hits);
        assertEquals(HitNavigator.SUPPORT_QUERY_HITS, hits.support());
        assertFalse(office.supportsSearchInViewer());
        waitFor("the office of the Preview started", () -> !office.startMillis().isEmpty(), START_TIMEOUT_MS);
        assertFalse("the office of the Preview runs", office.processes().isEmpty());
        LOGGER.info("T095 (2/4): office of the Preview started in {} ms (cold), processes {}", //$NON-NLS-1$
                office.startMillis().get(0), describe(office.processes()));
        System.out.println("T095 (2/4) cold start of the office of the Preview: " + office.startMillis().get(0) + " ms"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A document of each type loads read-only in the Preview, from a copy in
     * the session folder, with the bars hidden; slide shows do not run; the
     * copy before is deleted; the UI thread is never held.
     */
    @Test
    public void d_aDocumentOfEachTypeLoadsReadOnlyInThePreview() throws Exception {
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        Set<String> tempBefore = tempListing();
        Set<String> toolkitBefore = toolkitThreads();
        Path session = SessionTempFiles.folder();
        int deaths = office.deaths();
        long held;
        List<String> latencies = new ArrayList<>();
        Path previousCopy = null;
        try (UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
            for (Expected expected : TYPES) {
                ItemId id = items.get(expected.name());
                assertNotNull("the synthetic case has " + expected.name() + ": " + items.keySet(), id);
                long requested = System.nanoTime();
                OfficeLoad load = selectAndWaitLoaded(preview, office, id);
                long untilShown = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requested);
                latencies.add(expected.name() + " " + load.millis() + " ms (" + untilShown + " ms from the selection)"); //$NON-NLS-1$ //$NON-NLS-2$
                OfficeDocumentState state = load.state();
                LOGGER.info("T095 (2/4): {} loaded in {} ms: {} {}", expected.name(), load.millis(), state, load.layout()); //$NON-NLS-1$
                Path copy = load.document().file();
                assertEquals("the copy is in the session folder: " + copy, session.toRealPath(), copy.toRealPath().getParent());
                assertTrue("the copy of " + expected.name() + " has the extension " + expected.copyExtension() + ": " + copy,
                        copy.getFileName().toString().endsWith("." + expected.copyExtension())); //$NON-NLS-1$
                assertEquals(expected.name() + " is a slide show copied as a presentation", expected.slideShow(),
                        load.document().slideShow());
                assertEquals(expected.name() + ": " + state, expected.kind(), state.kind());
                assertTrue(expected.name() + " loaded read-only: " + state, state.readOnly());
                assertEquals(expected.name() + ": macros never run", NEVER_EXECUTE, state.macroExecutionMode());
                assertEquals(expected.name() + ": links never updated", NO_UPDATE, state.updateDocMode());
                assertFalse(state.modified());
                assertEquals(copy.toUri().toASCIIString(), state.url());
                assertFalse(expected.name() + ": no slide show runs", load.slideShowRunning());
                assertEquals(expected.name() + ": every bar of the legacy list hidden", List.of(), load.layout().visibleBars());
                if (expected.kind() == Kind.TEXT) {
                    assertEquals("a text is zoomed to the page width", PAGE_WIDTH, load.layout().zoomType());
                }
                assertNoLockFileBeside(copy);
                if (previousCopy != null) {
                    Path gone = previousCopy;
                    waitFor("the copy of the document before is deleted: " + gone, () -> !Files.exists(gone), 10_000);
                }
                previousCopy = copy;
                if ("win32".equals(SWT.getPlatform())) { //$NON-NLS-1$
                    assertWindowUnderTheComposite(ui(office::hostWindow), office.frameWindow(), office.processes(), true);
                }
            }
            held = hold.longestMs();
        }
        legsRun++;
        LOGGER.info("T095 (2/4): warm loads {}; longest UI thread hold {} ms", latencies, held); //$NON-NLS-1$
        System.out.println("T095 (2/4) loads in the Preview: " + latencies + "; longest UI thread hold " + held + " ms"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        assertTrue("the UI thread was held " + held + " ms", held <= MAX_UI_HOLD_MS);
        assertTrue("at most the copy shown is left: " + office.copies(), office.copies().size() <= 1);
        assertEquals("no office ended by itself during the loads", deaths, office.deaths());
        assertNoNewTempNames(tempBefore);
        Set<String> toolkitAfter = toolkitThreads();
        toolkitAfter.removeAll(toolkitBefore);
        assertTrue("the Office legs started toolkit threads: " + toolkitAfter, toolkitAfter.isEmpty());
    }

    /**
     * The window of the office hides when another tab of the stack comes to
     * the front and shows again with it; it hides when an item no Office
     * viewer takes is selected, and the blank document replaces the document.
     */
    @Test
    public void e_theOfficeWindowHidesOnATabSwitchAndAnItemSwitch() throws Exception {
        assumeTrue("windows of Win32 only (Linux: task T154)", "win32".equals(SWT.getPlatform())); //$NON-NLS-1$
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        OfficeLoad load = selectAndWaitLoaded(preview, office, items.get(OfficeFixtures.MOCK_DOCX));
        long window = office.frameWindow();
        assertTrue("the office window shows with the Preview", ui(() -> win32Boolean("IsWindowVisible", window))); //$NON-NLS-1$

        showPart(TEXT_PART_ID);
        assertFalse("the office window hides behind the Text tab", ui(() -> win32Boolean("IsWindowVisible", window))); //$NON-NLS-1$
        showPart(PREVIEW_PART_ID);
        waitFor("the office window shows again with the Preview", () -> ui(() -> win32Boolean("IsWindowVisible", window)), //$NON-NLS-1$
                10_000);
        assertEquals("the Preview tab shown again does not load the document again", load.sequence(),
                office.lastLoad().sequence());

        ItemId other = items.entrySet().stream().filter(e -> !isOfficeName(e.getKey())).map(Map.Entry::getValue)
                .findFirst().orElse(null);
        assertNotNull("the synthetic case has an item no Office viewer takes: " + items.keySet(), other);
        Path copy = load.document().file();
        select(other);
        waitFor("the Preview shows " + other, () -> ui(() -> {
            ViewerInput shown = preview.multiViewer().shownInput();
            return shown != null && other.equals(shown.itemId());
        }), LOAD_TIMEOUT_MS);
        assertFalse("the office window hides on an item switch", ui(() -> win32Boolean("IsWindowVisible", window))); //$NON-NLS-1$
        waitFor("the blank document replaces the document and its copy goes", () -> !Files.exists(copy), 20_000);
        assertEquals("only the copy asked last may stay", Set.of(), office.copies());
    }

    /**
     * "Copy viewer image" gives the image of the window of the office; the
     * office an image was taken from is restarted before the next document
     * (LibreOffice 6.1.5 ends by itself at the next load after such an image),
     * so the next load does not fail.
     */
    @Test
    public void f_aSnapshotOfTheShownDocumentIsNotEmpty() throws Exception {
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        selectAndWaitLoaded(preview, office, items.get(OfficeFixtures.TEXT_DOCX));
        int deaths = office.deaths();
        int restarts = office.restarts();
        int messages = office.restartMessages();
        ImageData image = ui(office::snapshot);
        assertNotNull("an image of the office window", image);
        assertTrue("a non-empty image: " + image.width + "x" + image.height, image.width > 0 && image.height > 0);
        Set<Integer> colors = new HashSet<>();
        for (int y = 0; y < image.height; y += 5) {
            for (int x = 0; x < image.width; x += 5) {
                colors.add(image.getPixel(x, y));
            }
        }
        int[] host = ui(() -> clientRect(office.hostWindow()));
        LOGGER.info("T095 (2/4): snapshot {}x{} depth {} with {} sampled colors; composite {}x{}", image.width, //$NON-NLS-1$
                image.height, image.depth, colors.size(), host[2], host[3]);
        System.out.println("T095 (2/4) snapshot " + image.width + "x" + image.height + ", " + colors.size() //$NON-NLS-1$ //$NON-NLS-2$
                + " sampled colors; composite " + host[2] + "x" + host[3]); //$NON-NLS-1$ //$NON-NLS-2$
        if ("win32".equals(SWT.getPlatform())) { //$NON-NLS-1$
            assertEquals("the image has the size of the window of the office", host[2], image.width);
            assertEquals(host[3], image.height);
        }
        // the next document: a planned restart, with the legacy message, and no office that ends by itself
        OfficeLoad next = selectAndWaitLoaded(preview, office, items.get(OfficeFixtures.SHEETS_ODS));
        assertEquals(Kind.SPREADSHEET, next.state().kind());
        assertFalse("the next document is not a reload", next.reload());
        assertEquals("the office of the image was restarted once before the next document", restarts + 1,
                office.restarts());
        assertTrue("with the legacy restart message", office.restartMessages() > messages);
        Thread.sleep(2_000);
        assertEquals("no office ended by itself", deaths, office.deaths());
    }

    /**
     * The Preview moved to another stack keeps the window of the office under
     * its composite (on Windows the native window of the composite stays), with
     * the size of the composite, and loads the next document there.
     */
    @Test
    public void g_thePreviewMovedToAnotherStackKeepsItsOffice() throws Exception {
        assumeTrue("windows of Win32 only (Linux: task T154)", "win32".equals(SWT.getPlatform())); //$NON-NLS-1$
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        selectAndWaitLoaded(preview, office, items.get(OfficeFixtures.TEXT_DOCX));
        long host = ui(office::hostWindow);
        long window = office.frameWindow();
        MWindow main = mainWindow();
        AtomicReference<MElementContainer<MUIElement>> parent = new AtomicReference<>();
        AtomicReference<Integer> index = new AtomicReference<>();
        try {
            ui(() -> {
                EModelService models = main.getContext().get(EModelService.class);
                MPart part = main.getContext().get(EPartService.class).findPart(PREVIEW_PART_ID);
                parent.set(part.getParent());
                index.set(part.getParent().getChildren().indexOf(part));
                MPartStack bottom = (MPartStack) models.find(BOTTOM_STACK_ID, main);
                models.move(part, bottom);
                main.getContext().get(EPartService.class).showPart(part, PartState.ACTIVATE);
                return null;
            });
            waitFor("the office window shows in the other stack", () -> ui(() -> win32Boolean("IsWindowVisible", window)), //$NON-NLS-1$
                    10_000);
            assertEquals("the composite keeps its native window", host, (long) ui(office::hostWindow));
            assertWindowUnderTheComposite(host, window, office.processes(), true);
            assertSizeOfTheComposite(host, window);
            OfficeLoad next = selectAndWaitLoaded(preview, office, items.get(OfficeFixtures.SHEETS_ODS));
            assertEquals(Kind.SPREADSHEET, next.state().kind());
            assertEquals("the frame stays: the same window of the office", window, office.frameWindow());
            assertWindowUnderTheComposite(host, office.frameWindow(), office.processes(), true);
            LOGGER.info("T095 (2/4): the Preview in the bottom stack loaded {} in {} ms with the same windows", //$NON-NLS-1$
                    OfficeFixtures.SHEETS_ODS, next.millis());
        } finally {
            if (parent.get() != null) {
                ui(() -> {
                    EModelService models = main.getContext().get(EModelService.class);
                    MPart part = main.getContext().get(EPartService.class).findPart(PREVIEW_PART_ID);
                    models.move(part, parent.get(), Math.min(index.get(), parent.get().getChildren().size()));
                    main.getContext().get(EPartService.class).showPart(part, PartState.ACTIVATE);
                    return null;
                });
            }
        }
        waitFor("the office window shows back in its stack", () -> ui(() -> win32Boolean("IsWindowVisible", //$NON-NLS-1$
                office.frameWindow())), 10_000);
        assertWindowUnderTheComposite(host, office.frameWindow(), office.processes(), true);
    }

    /**
     * A hung office — suspended, while the UI thread waits for a synchronous
     * message to its window, as it can on a focus change — is killed by the
     * watchdog within its period, with the legacy restart message, and the
     * document loads once more in a new office.
     */
    @Test
    public void h_theWatchdogRestartsAHungOfficeAndReloadsOnce() throws Exception {
        assumeTrue("suspension and messages of Win32 only (Linux: task T154)", "win32".equals(SWT.getPlatform())); //$NON-NLS-1$
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        OfficeLoad load = selectAndWaitLoaded(preview, office, syntheticItems().get(OfficeFixtures.TEXT_DOCX));
        Set<ProcessHandle> before = office.processes();
        ProcessHandle bin = officeBinary(before);
        long window = office.frameWindow();
        int restarts = office.restarts();
        int reloads = office.reloads();
        int freezes = office.freezes();
        int messages = office.restartMessages();
        Set<String> tempBefore = tempListing();
        long[] blocked = new long[1];
        long held;
        try (UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
            assertTrue("soffice.bin suspended", suspend(bin.pid(), true));
            Display.getDefault().asyncExec(() -> {
                long start = System.nanoTime();
                sendNull(window);
                blocked[0] = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            });
            waitFor("the watchdog restarts the office and loads the document again", () -> office.reloads() > reloads
                    && office.lastLoad() != null && office.lastLoad().reload()
                    && office.lastLoad().document() == load.document(), 2 * LOAD_TIMEOUT_MS);
            held = hold.longestMs();
        } finally {
            if (before.stream().anyMatch(ProcessHandle::isAlive)) {
                suspend(bin.pid(), false);
                before.forEach(ProcessHandle::destroyForcibly);
            }
        }
        legsRun++;
        LOGGER.info("T095 (2/4): hung office: UI thread held {} ms (in the message {} ms), restarts {}, reloads {}", held, //$NON-NLS-1$
                blocked[0], office.restarts() - restarts, office.reloads() - reloads);
        System.out.println("T095 (2/4) hung office: UI thread held " + held + " ms until the watchdog killed it"); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("one freeze handled", freezes + 1, office.freezes());
        assertEquals("one restart", restarts + 1, office.restarts());
        assertEquals("one reload", reloads + 1, office.reloads());
        assertTrue("the legacy restart message", office.restartMessages() > messages);
        assertTrue("the hung office held the UI thread (" + held + " ms)", held >= 1_000);
        assertTrue("a hung office holds the UI thread no longer than the watchdog (" + held + " ms)",
                held <= MAX_HUNG_HOLD_MS);
        assertTrue("no process of the hung office runs: " + describe(before),
                before.stream().noneMatch(ProcessHandle::isAlive));
        Set<ProcessHandle> after = office.processes();
        assertFalse(after.isEmpty());
        assertTrue("a new office", after.stream().noneMatch(before::contains));
        waitFor("the document page again", () -> ui(office::shownMessage) == null, 10_000);
        assertNoNewTempNames(tempBefore);
    }

    /**
     * A killed office restarts and loads the document again once; a second
     * death with the same document restarts without a reload, and the next
     * document the user asks loads.
     */
    @Test
    public void i_aKilledOfficeRestartsOnceAndReloads() throws Exception {
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        OfficeLoad load = selectAndWaitLoaded(preview, office, items.get(OfficeFixtures.MOCK_DOCX));
        Set<ProcessHandle> first = office.processes();
        int restarts = office.restarts();
        int reloads = office.reloads();
        long killed = System.nanoTime();
        officeBinary(first).destroyForcibly();
        waitFor("the killed office restarts and loads the document again", () -> office.reloads() > reloads
                && office.lastLoad() != null && office.lastLoad().reload()
                && office.lastLoad().document() == load.document(), LOAD_TIMEOUT_MS);
        long reloaded = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - killed);
        assertEquals(restarts + 1, office.restarts());
        assertTrue("no process of the killed office runs", first.stream().noneMatch(ProcessHandle::isAlive));
        Set<ProcessHandle> second = office.processes();
        assertTrue("a new office", !second.isEmpty() && second.stream().noneMatch(first::contains));
        int sequence = office.lastLoad().sequence();

        // the same document kills it again: a restart, no second reload (the legacy numTries)
        officeBinary(second).destroyForcibly();
        waitFor("the office restarts again", () -> office.restarts() > restarts + 1 && !office.processes().isEmpty()
                && office.processes().stream().noneMatch(second::contains), LOAD_TIMEOUT_MS);
        Thread.sleep(3_000);
        assertEquals("no second reload of the same document", reloads + 1, office.reloads());
        assertEquals(sequence, office.lastLoad().sequence());

        // a document the user asks loads in the new office
        OfficeLoad next = selectAndWaitLoaded(preview, office, items.get(OfficeFixtures.SHEETS_XLSX));
        assertFalse(next.reload());
        legsRun++;
        LOGGER.info("T095 (2/4): killed office reloaded in {} ms", reloaded); //$NON-NLS-1$
        System.out.println("T095 (2/4) killed office: restarted and reloaded in " + reloaded + " ms"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * A viewer disposed with its shell leaves no process of its office, no
     * copy, no profile and nothing new in the temporary folder of the system;
     * meanwhile its window follows the size of the composite.
     */
    @Test
    public void j_aViewerDisposedLeavesNoOfficeNorCopy() throws Exception {
        Path fixture = OfficeFixtures.folder() == null ? null
                : OfficeFixtures.folder().resolve("evidence").resolve(OfficeFixtures.TEXT_DOCX); //$NON-NLS-1$
        assumeTrue("the synthetic case was not made (-Diped.install.dir)", fixture != null && Files.isRegularFile(fixture));
        Path session = SessionTempFiles.folder();
        Set<String> tempBefore = tempListing();
        Set<String> sessionBefore = listing(session);
        Set<String> toolkitBefore = toolkitThreads();
        OfficeContentViewer viewer = new OfficeContentViewer(installation);
        Set<ProcessHandle> processes;
        Path runtimeFolder;
        Path copy;
        try (Probe probe = new Probe("T095 Office viewer", viewer)) { //$NON-NLS-1$
            ViewerInput input = probe.show(fixture, OfficeFixtures.DOCX);
            waitFor("the probe viewer loads the document", () -> viewer.lastLoad() != null
                    && viewer.lastLoad().document().stamp() == input.stamp(), LOAD_TIMEOUT_MS);
            processes = viewer.processes();
            runtimeFolder = viewer.runtimeFolder();
            copy = viewer.lastLoad().document().file();
            assertFalse(processes.isEmpty());
            assertTrue(Files.isDirectory(runtimeFolder));
            assertTrue(Files.isRegularFile(copy));
            if ("win32".equals(SWT.getPlatform())) { //$NON-NLS-1$
                long host = ui(viewer::hostWindow);
                long window = viewer.frameWindow();
                for (int[] size : new int[][] { { 1100, 820 }, { 700, 500 }, { 900, 700 } }) {
                    ui(() -> {
                        probe.shell.setSize(size[0], size[1]);
                        return null;
                    });
                    waitFor("the office window follows the composite at " + size[0] + "x" + size[1], //$NON-NLS-1$ //$NON-NLS-2$
                            () -> sameSize(host, window), 10_000);
                    int[] client = ui(() -> clientRect(host));
                    LOGGER.info("T095 (2/4): shell {}x{}, composite and office window {}x{}", size[0], size[1], //$NON-NLS-1$
                            client[2], client[3]);
                }
            }
        }
        waitFor("no process of the disposed viewer runs", () -> processes.stream().noneMatch(ProcessHandle::isAlive),
                30_000);
        assertTrue("the viewer was shut down with its control", viewer.isShutDown());
        assertFalse("the profile and the temporary folder of its office are gone: " + runtimeFolder,
                Files.exists(runtimeFolder));
        assertFalse("its copy is gone: " + copy, Files.exists(copy));
        assertEquals("nothing of the viewer is left in the session folder", sessionBefore, listing(session));
        assertNoNewTempNames(tempBefore);
        Set<String> toolkitAfter = toolkitThreads();
        toolkitAfter.removeAll(toolkitBefore);
        assertTrue("the leg started toolkit threads: " + toolkitAfter, toolkitAfter.isEmpty());
        legsRun++;
    }

    /** Without an office, the Office slot shows the localized notice and starts no process. */
    @Test
    public void k_withoutAnOfficeTheSlotShowsTheNotice() throws Exception {
        Path fixture = OfficeFixtures.folder() == null ? null
                : OfficeFixtures.folder().resolve("evidence").resolve(OfficeFixtures.TEXT_DOCX); //$NON-NLS-1$
        assumeTrue("the synthetic case was not made (-Diped.install.dir)", fixture != null && Files.isRegularFile(fixture));
        Set<Long> officesBefore = officeProcessesOfThisJvm();
        OfficeMissingViewer missing = new OfficeMissingViewer();
        assertFalse("the images stay with the image viewer", missing.supports("image/x-pcx")); //$NON-NLS-1$
        assertTrue(missing.supports("text/csv")); //$NON-NLS-1$
        try (Probe probe = new Probe("T095 no office", missing)) { //$NON-NLS-1$
            ViewerInput input = probe.show(fixture, OfficeFixtures.DOCX);
            waitFor("the notice shows the document", () -> probe.shown.get() == input.stamp(), LOAD_TIMEOUT_MS);
            String notice = ui(() -> {
                for (Control child : missing.control().getChildren()) {
                    if (child instanceof Label label) {
                        return label.getText();
                    }
                }
                return null;
            });
            assertEquals("the localized notice", Messages.getString(OfficeMissingViewer.MISSING_KEY), notice);
            assertFalse("a catalog text, not the raw key", notice.startsWith("!")); //$NON-NLS-1$
        }
        assertEquals("no office started without one", officesBefore, officeProcessesOfThisJvm());
    }

    /**
     * No class of NOA nor of the officebean was loaded, and the UNO pipe came
     * from the child-first loader over the UNO jar of the wrapper.
     */
    @Test
    public void z_noNoaNorOfficebeanClassLoaded() throws Exception {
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
    // the leg of step 1/4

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
                assertWindowUnderTheComposite(handle, frame.windowHandle(), processes, true);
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
        assertNoNewTempNames(tempBefore);
        Set<String> toolkitAfter = toolkitThreads();
        toolkitAfter.removeAll(toolkitBefore);
        assertTrue("the Office leg started toolkit threads: " + toolkitAfter, toolkitAfter.isEmpty());
    }

    // ------------------------------------------------------------------
    // the synthetic case and the Preview

    /** Opens the synthetic case through the session service, once for the class. */
    private static void openTheSyntheticCase() throws Exception {
        if (syntheticOpen) {
            return;
        }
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
        syntheticOpen = true;
    }

    /** Clears the selection and puts the tabs of the stacks back. */
    private static void restoreThePreview() {
        MWindow main = mainWindow();
        if (main == null) {
            return;
        }
        ui(() -> {
            main.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY,
                    new SelectionContext(null, List.of(), HtmlViewerTest.RESULTS_PART_ID));
            EPartService parts = main.getContext().get(EPartService.class);
            parts.showPart(HtmlViewerTest.RELATED_PART_ID, PartState.VISIBLE);
            parts.showPart(HtmlViewerTest.RESULTS_PART_ID, PartState.ACTIVATE);
            return null;
        });
    }

    private static PreviewViewerPart showThePreview() {
        showPart(PREVIEW_PART_ID);
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("the Preview is created", () -> {
            object.set(ui(() -> {
                MPart part = mainWindow().getContext().get(EPartService.class).findPart(PREVIEW_PART_ID);
                return part == null ? null : part.getObject();
            }));
            return object.get() instanceof PreviewViewerPart;
        }, LOAD_TIMEOUT_MS);
        return (PreviewViewerPart) object.get();
    }

    /** The Office viewer of the Preview, registered once the lookup of the office ended. */
    private static OfficeContentViewer officeViewer(PreviewViewerPart preview) {
        AtomicReference<OfficeContentViewer> found = new AtomicReference<>();
        waitFor("the Preview registers the Office viewer", () -> {
            found.set(ui(() -> preview.multiViewer().viewers().stream().filter(OfficeContentViewer.class::isInstance)
                    .map(OfficeContentViewer.class::cast).findFirst().orElse(null)));
            return found.get() != null;
        }, START_TIMEOUT_MS);
        return found.get();
    }

    /** The last viewer that takes {@code type} or one of its parent types, as the multi-viewer elects it. */
    private static ContentViewer elect(List<ContentViewer> viewers, String type) {
        ContentViewer elected = null;
        for (ContentViewer viewer : viewers) {
            if (SwtMultiViewer.supports(viewer, type)) {
                elected = viewer;
            }
        }
        return elected;
    }

    /**
     * Selects {@code id} as the results table does and waits until the Office
     * viewer of the Preview loaded the input the Preview shows for it.
     */
    private static OfficeLoad selectAndWaitLoaded(PreviewViewerPart preview, OfficeContentViewer office, ItemId id) {
        assertNotNull(id);
        int loads = office.loads();
        select(id);
        AtomicReference<ViewerInput> shown = new AtomicReference<>();
        waitFor("the Office viewer shows " + id, () -> {
            shown.set(ui(() -> {
                ViewerInput input = preview.multiViewer().shownInput();
                return input != null && id.equals(input.itemId()) && preview.multiViewer().currentViewer() == office
                        ? input
                        : null;
            }));
            return shown.get() != null;
        }, LOAD_TIMEOUT_MS);
        long stamp = shown.get().stamp();
        waitFor("the office loads " + id, () -> office.loads() > loads && office.lastLoad() != null
                && office.lastLoad().document().stamp() == stamp, LOAD_TIMEOUT_MS);
        return office.lastLoad();
    }

    /** Publishes a selection like the results table (null: empty selection). Not on the UI thread. */
    private static void select(ItemId item) {
        ui(() -> {
            SelectionContext selection = item == null
                    ? new SelectionContext(null, List.of(), HtmlViewerTest.RESULTS_PART_ID)
                    : new SelectionContext(item, List.of(item), HtmlViewerTest.RESULTS_PART_ID);
            mainWindow().getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
            return null;
        });
    }

    /** The items of the synthetic case by name (no subitems). */
    private static Map<String, ItemId> syntheticItems() throws IOException {
        IPEDMultiSource source = sessionManager().getSession().getSource();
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

    private static boolean isOfficeName(String name) {
        return TYPES.stream().anyMatch(type -> type.name().equals(name)) || OfficeFixtures.MOCK_DOCX.equals(name);
    }

    private static void showPart(String partId) {
        ui(() -> mainWindow().getContext().get(EPartService.class).showPart(partId, PartState.ACTIVATE));
    }

    private static MWindow mainWindow() {
        return ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
    }

    // ------------------------------------------------------------------
    // the probe multi-viewer of the legs j_ and k_

    /** A multi-viewer with one viewer in a shell of the test. */
    private static final class Probe implements AutoCloseable {

        final Shell shell;
        final AtomicLong shown = new AtomicLong(-1);
        private final SwtMultiViewer viewers;
        private final AtomicLong current = new AtomicLong(-1);

        Probe(String title, ContentViewer viewer) {
            Shell[] made = new Shell[1];
            SwtMultiViewer[] multi = new SwtMultiViewer[1];
            ui(() -> {
                Display display = Display.getDefault();
                made[0] = new Shell(display, SWT.SHELL_TRIM);
                made[0].setText(title);
                made[0].setLayout(new FillLayout());
                made[0].setSize(900, 700);
                made[0].setLocation(60, 60);
                multi[0] = new SwtMultiViewer(made[0], new ProbeHost(display), new SwtMultiViewer.Owner() {
                    @Override
                    public boolean isCurrent(ViewerInput input) {
                        return input.stamp() == current.get();
                    }

                    @Override
                    public void shown(ViewerInput input, ContentViewer contentViewer) {
                        if (contentViewer == viewer) {
                            shown.set(input.stamp());
                        }
                    }
                }, SwtMultiViewer.ContentRole.PREVIEW);
                multi[0].addViewer(viewer);
                made[0].open();
                return null;
            });
            shell = made[0];
            viewers = multi[0];
        }

        /** Loads {@code file} as content of {@code type} (no case item). */
        ViewerInput show(Path file, String type) {
            long stamp = PROBE_STAMPS.incrementAndGet();
            ViewerInput input = new ViewerInput(stamp, null, null, null, new FileContentSource(file.toFile()), type, type,
                    Set.of(), null, null, null, file.getFileName().toString());
            ui(() -> {
                current.set(stamp);
                viewers.load(input);
                return null;
            });
            return input;
        }

        @Override
        public void close() {
            ui(() -> {
                if (!shell.isDisposed()) {
                    shell.dispose();
                }
                viewers.dispose();
                return null;
            });
        }
    }

    /** Host of the probe multi-viewer: the display, no service, no chrome. */
    private record ProbeHost(Display display) implements ViewerHost {
        @Override
        public Display getDisplay() {
            return display;
        }

        @Override
        public <T> T getService(Class<T> type) {
            return null;
        }

        @Override
        public void chromeChanged(ContentViewer contentViewer) {
            // no chrome
        }
    }

    // ------------------------------------------------------------------
    // windows, processes and files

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
     * composite, owned by a process of the office, and visible when asked
     * (Win32 through the internal {@code OS} class of SWT, by reflection).
     */
    private static void assertWindowUnderTheComposite(long composite, long window, Set<ProcessHandle> processes,
            boolean visible) {
        assertTrue("the office frame has a window handle", window != 0);
        long child = ui(() -> win32Long("GetWindow", composite, "GW_CHILD")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("the office window is the child of the composite", window, child);
        long parent = ui(() -> win32Long("GetParent", window, null)); //$NON-NLS-1$
        assertEquals(composite, parent);
        long owner = ui(() -> windowProcess(window));
        Set<Long> pids = processes.stream().map(ProcessHandle::pid).collect(Collectors.toSet());
        assertTrue("the window belongs to the office (" + owner + " in " + pids + ")", pids.contains(owner));
        if (visible) {
            assertTrue("the office window is visible", ui(() -> win32Boolean("IsWindowVisible", window))); //$NON-NLS-1$
        }
    }

    /** The window of the office has the size of the client area of the composite, in pixels. */
    private static void assertSizeOfTheComposite(long composite, long window) {
        waitFor("the office window has the size of the composite", () -> sameSize(composite, window), 10_000);
    }

    private static boolean sameSize(long composite, long window) {
        int[] client = ui(() -> clientRect(composite));
        int[] frame = ui(() -> windowRect(window));
        return client[2] - client[0] == frame[2] - frame[0] && client[3] - client[1] == frame[3] - frame[1];
    }

    private static Class<?> os() throws ClassNotFoundException {
        return Class.forName("org.eclipse.swt.internal.win32.OS", true, Display.class.getClassLoader()); //$NON-NLS-1$
    }

    private static Class<?> rect() throws ClassNotFoundException {
        return Class.forName("org.eclipse.swt.internal.win32.RECT", true, Display.class.getClassLoader()); //$NON-NLS-1$
    }

    private static int[] clientRect(long hwnd) {
        return rectOf("GetClientRect", hwnd); //$NON-NLS-1$
    }

    private static int[] windowRect(long hwnd) {
        return rectOf("GetWindowRect", hwnd); //$NON-NLS-1$
    }

    private static int[] rectOf(String function, long hwnd) {
        try {
            Object r = rect().getConstructor().newInstance();
            os().getMethod(function, long.class, rect()).invoke(null, hwnd, r);
            return new int[] { rect().getField("left").getInt(r), rect().getField("top").getInt(r), //$NON-NLS-1$ //$NON-NLS-2$
                    rect().getField("right").getInt(r), rect().getField("bottom").getInt(r) }; //$NON-NLS-1$ //$NON-NLS-2$
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static long win32Long(String name, long hwnd, String constant) {
        try {
            if (constant == null) {
                return (Long) os().getMethod(name, long.class).invoke(null, hwnd);
            }
            int value = os().getField(constant).getInt(null);
            return (Long) os().getMethod(name, long.class, int.class).invoke(null, hwnd, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean win32Boolean(String name, long hwnd) {
        try {
            return (Boolean) os().getMethod(name, long.class).invoke(null, hwnd);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static long windowProcess(long hwnd) {
        try {
            Method method = os().getMethod("GetWindowThreadProcessId", long.class, int[].class); //$NON-NLS-1$
            int[] pid = new int[1];
            method.invoke(null, hwnd, pid);
            return pid[0];
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * A synchronous message to the window of the office, from the UI thread, as
     * a focus change or a window operation sends: it waits as long as the
     * thread of the window does not answer.
     */
    private static void sendNull(long hwnd) {
        try {
            int wmNull = os().getField("WM_NULL").getInt(null); //$NON-NLS-1$
            os().getMethod("SendMessage", long.class, int.class, long.class, long.class).invoke(null, hwnd, wmNull, 0L, 0L); //$NON-NLS-1$
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * Suspends or resumes a process: {@code NtSuspendProcess} or
     * {@code NtResumeProcess} of {@code ntdll}, through the JNA of the wrapper
     * (loaded by its class loader; the JVM of the harness has it loaded since
     * its start), on a handle of {@code OpenProcess} of the internal {@code OS}
     * class of SWT. A test hook of the hung office: nothing of the product
     * suspends a process.
     */
    private static boolean suspend(long pid, boolean suspend) throws ReflectiveOperationException {
        long handle = (Long) os().getMethod("OpenProcess", int.class, boolean.class, int.class).invoke(null, //$NON-NLS-1$
                PROCESS_SUSPEND_RESUME, false, (int) pid);
        if (handle == 0) {
            return false;
        }
        try {
            ClassLoader wrapper = LibreOfficeFinder.class.getClassLoader();
            Class<?> library = Class.forName("com.sun.jna.NativeLibrary", true, wrapper); //$NON-NLS-1$
            Object ntdll = library.getMethod("getInstance", String.class).invoke(null, "ntdll"); //$NON-NLS-1$ //$NON-NLS-2$
            Object function = library.getMethod("getFunction", String.class).invoke(ntdll, //$NON-NLS-1$
                    suspend ? "NtSuspendProcess" : "NtResumeProcess"); //$NON-NLS-1$ //$NON-NLS-2$
            Object pointer = Class.forName("com.sun.jna.Pointer", true, wrapper).getConstructor(long.class) //$NON-NLS-1$
                    .newInstance(handle);
            int status = (Integer) Class.forName("com.sun.jna.Function", true, wrapper) //$NON-NLS-1$
                    .getMethod("invokeInt", Object[].class).invoke(function, (Object) new Object[] { pointer }); //$NON-NLS-1$
            return status == 0;
        } finally {
            os().getMethod("CloseHandle", long.class).invoke(null, handle); //$NON-NLS-1$
        }
    }

    /** The {@code soffice.bin} of an office (the program; the launcher is its parent). */
    private static ProcessHandle officeBinary(Set<ProcessHandle> processes) {
        return processes.stream().filter(p -> p.isAlive() && p.info().command().orElse("") //$NON-NLS-1$
                .toLowerCase(Locale.ROOT).endsWith("soffice.bin")).findFirst() //$NON-NLS-1$
                .orElseThrow(() -> new AssertionError("no soffice.bin in " + describe(processes)));
    }

    /** The offices this JVM launched and that run now. */
    private static Set<Long> officeProcessesOfThisJvm() {
        return ProcessHandle.current().descendants().filter(p -> p.info().command().orElse("") //$NON-NLS-1$
                .toLowerCase(Locale.ROOT).contains("soffice")).map(ProcessHandle::pid) //$NON-NLS-1$
                .collect(Collectors.toCollection(TreeSet::new));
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
        return listing(temp);
    }

    private static Set<String> listing(Path folder) throws IOException {
        try (Stream<Path> names = Files.list(folder)) {
            return names.map(p -> p.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
        }
    }

    /**
     * The names LibreOffice and the Office viewer could leave in the temporary
     * folder of the system (the Aceite of task T095, rel-4 smoke note): the
     * {@code lu*.tmp} folders and files of the office, its {@code .~lock.*#}
     * lock files, the copies and folders of the viewer ({@code office-*}) and
     * the blank document of the legacy viewer ({@code iped<n>.doc}).
     */
    private static final java.util.regex.Pattern OFFICE_LEFTOVER = java.util.regex.Pattern
            .compile("(?i)lu.*\\.tmp|\\.~lock\\..*#|office-.*|iped\\d+\\.doc"); //$NON-NLS-1$

    /**
     * Nothing of LibreOffice nor of the viewer ({@link #OFFICE_LEFTOVER}) in the
     * temporary folder of the system that was not there before the leg. Other
     * new names are only logged: other programs write there meanwhile (the
     * WebView2 of the help page of the case leaves {@code <uuid>.tmp} files
     * for a while).
     */
    private static void assertNoNewTempNames(Set<String> before) throws IOException {
        Set<String> added = new TreeSet<>(tempListing());
        added.removeAll(before);
        Set<String> office = added.stream().filter(name -> OFFICE_LEFTOVER.matcher(name).matches())
                .collect(Collectors.toCollection(TreeSet::new));
        if (!added.isEmpty()) {
            LOGGER.info("T095: new names in the temporary folder of the system during the leg: {}", added); //$NON-NLS-1$
        }
        assertEquals("the Office leg left names of LibreOffice or of the viewer in the temporary folder of the system",
                Set.of(), office);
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

    private static void waitFor(String what, BooleanSupplier condition, long timeoutMs) {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("timed out (" + timeoutMs + " ms): " + what);
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting: " + what, e);
            }
        }
    }
}
