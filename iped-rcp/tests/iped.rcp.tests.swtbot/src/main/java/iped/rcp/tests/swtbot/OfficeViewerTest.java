package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.util.BytesRef;
import org.apache.tika.mime.MediaType;
import org.eclipse.e4.core.contexts.ContextInjectionFactory;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MBasicFactory;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MPartStack;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EModelService;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.e4.ui.workbench.modeling.IPartListener;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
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
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.config.AnalysisConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.Item;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ExternalOpenPolicy;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.EngineTempFolder;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.cad.CadContentViewer;
import iped.rcp.viewers.cad.CadLauncher;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.image.ImageContentViewer;
import iped.rcp.viewers.office.OfficeContentViewer;
import iped.rcp.viewers.office.OfficeDocumentState;
import iped.rcp.viewers.office.OfficeDocumentState.Kind;
import iped.rcp.viewers.office.OfficeEmbedding;
import iped.rcp.viewers.office.OfficeFrame;
import iped.rcp.viewers.office.OfficeHit;
import iped.rcp.viewers.office.OfficeHost;
import iped.rcp.viewers.office.OfficeInstallation;
import iped.rcp.viewers.office.OfficeLoad;
import iped.rcp.viewers.office.OfficeLookupViewer;
import iped.rcp.viewers.office.OfficeMissingViewer;
import iped.rcp.viewers.office.OfficePlace;
import iped.rcp.viewers.office.OfficeRuntime;
import iped.rcp.viewers.office.OfficeView;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.reference.ReferenceResolver;
import iped.rcp.viewers.reference.ReferencedContentViewer;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.common.ExternalOpenUi;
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
 * T154. Test code is outside FR-031 (research R17).
 *
 * <p>
 * Step 3/4 — the hits, with the query of both terms of the synthetic case:
 * <ul>
 * <li>for a text (DOCX), spreadsheets (XLSX and ODS, writable copies; CSV,
 * read-only) and presentations (PPTX, PPS), the hits the viewer found, read
 * over UNO — their number, order, places and highlight — are the ones the
 * legacy rules of {@code LibreOfficeViewer.highlightText} give for the known
 * content of the same documents and the same terms ({@link LegacyHits}, over
 * the flat ODF sources of {@link OfficeFixtures}), and the first hit is in the
 * view;</li>
 * <li>the previous/next buttons of the Preview move one hit at a time, across
 * the paragraphs, the sheets and the slides, without wrapping, with the
 * position "N/M";</li>
 * <li>the copy of a spreadsheet of less than 20 MB is loaded writable, stays
 * unmodified after the highlight, is deleted once the next document replaced
 * it (with no question of the office) and the evidence is never written;</li>
 * <li>in a native Wayland session (the backend of GDK simulated) the viewer
 * starts no office and shows the localized notice with the remedy and "Open
 * externally", which opens the item by the policy of the case.</li>
 * </ul>
 *
 * <p>
 * Step 4/4 — the CAD and referenced file viewers and the notice of the
 * extraction of the office (the synthetic case adds a synthetic AutoCAD
 * drawing and an eMule list):
 * <ul>
 * <li>the drawing is shown by the CAD viewer with the button of the legacy
 * viewer, copied into the session folder; with the release as the root of the
 * installation the button runs the jar of CaffViewer of the release with its
 * Java runtime on the copy (recorded by a test hook: CaffViewer never starts);
 * with an empty root, the button is disabled with the localized notice;</li>
 * <li>an entry of the eMule list, whose reference the case does not have,
 * shows the label of the legacy viewer with the query, and the Metadata part
 * comes to the front;</li>
 * <li>in a probe, a reference the searcher of the test finds is shown by the
 * image viewer (the redirection of the multi-viewer), and the other rules of
 * the legacy viewer hold (not found, not supported, no query, UFED id, not an
 * item), with the referenced items released;</li>
 * <li>the notice of the extraction shows the legacy label;</li>
 * <li>in a viewer part of the test, a reference to a document selected before
 * the Office slot arrived is loaded again when it arrives (audit of the wave 6
 * integration), and no other reference is.</li>
 * </ul>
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
    private static final String METADATA_PART_ID = "iped.rcp.viewers.part.metadata"; //$NON-NLS-1$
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

    /**
     * A document of each type of the Office legs and what the office makes of
     * it; the spreadsheets of less than 20 MB (not the CSV nor the dBase file)
     * are loaded writable since step 3/4.
     */
    private record Expected(String name, Kind kind, String copyExtension, boolean slideShow, boolean writable) {
    }

    private static final List<Expected> TYPES = List.of(
            new Expected(OfficeFixtures.TEXT_DOCX, Kind.TEXT, "docx", false, false), //$NON-NLS-1$
            new Expected(OfficeFixtures.SHEETS_XLSX, Kind.SPREADSHEET, "xlsx", false, true), //$NON-NLS-1$
            new Expected(OfficeFixtures.SLIDES_PPTX, Kind.PRESENTATION, "pptx", false, false), //$NON-NLS-1$
            new Expected(OfficeFixtures.SLIDES_PPS, Kind.PRESENTATION, "ppt", true, false), //$NON-NLS-1$
            new Expected(OfficeFixtures.SLIDES_PPSX, Kind.PRESENTATION, "pptx", true, false), //$NON-NLS-1$
            new Expected(OfficeFixtures.SHEETS_ODS, Kind.SPREADSHEET, "ods", false, true), //$NON-NLS-1$
            new Expected(OfficeFixtures.TABLE_CSV, Kind.SPREADSHEET, "csv", false, false), //$NON-NLS-1$
            new Expected(OfficeFixtures.TABLE_DBF, Kind.SPREADSHEET, "dbf", false, false), //$NON-NLS-1$
            new Expected(OfficeFixtures.DRAWING_DXF, Kind.DRAWING, "dxf", false, false)); //$NON-NLS-1$

    /** The query of the hit legs: both terms of the known-content documents. */
    private static final String HITS_QUERY = OfficeFixtures.TERM_ALPHA + " " + OfficeFixtures.TERM_BETA; //$NON-NLS-1$

    /** The documents of the hit leg: a text, two writable spreadsheets, a read-only CSV and two presentations. */
    private static final List<String> HIT_DOCUMENTS = List.of(OfficeFixtures.TEXT_DOCX, OfficeFixtures.SHEETS_XLSX,
            OfficeFixtures.SHEETS_ODS, OfficeFixtures.TABLE_CSV, OfficeFixtures.SLIDES_PPTX, OfficeFixtures.SLIDES_PPS);

    /** {@code FontWeight.ULTRABOLD} (175; {@code BLACK} is 200) and {@code FontUnderline.BOLD} of UNO, the legacy highlight of a term. */
    private static final float ULTRABOLD = 175f;
    private static final int BOLD_UNDERLINE = 12;

    /** The yellow background and the colors of the legacy highlight. */
    private static final int YELLOW = 0xFFFF00;
    private static final int RED = 0xFF0000;
    private static final int BLACK = 0x000000;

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
        AssertionError error = null;
        if (!failures.isEmpty()) {
            error = new AssertionError("the workbench was not put back");
            failures.forEach(error::addSuppressed);
        }
        // task T145: the toolkit probe, after the clean-up (its failure added to the one of the clean-up)
        ToolkitProbe.assertToolkitFree(error);
        if (error != null) {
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
                assertEquals(expected.name() + " loaded writable only as the copy of a spreadsheet: " + state,
                        expected.writable(), load.document().writable());
                assertEquals(expected.name() + " loaded read-only unless writable: " + state, !expected.writable(),
                        state.readOnly());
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

    // ------------------------------------------------------------------
    // step 3/4: the hits

    /**
     * With the query of both terms, the hits of a text, of writable and
     * read-only spreadsheets and of presentations, read over UNO, are those the
     * legacy rules give for the known content of the same documents: their
     * number, order, places and highlight; the first hit is in the view, at
     * "1/M"; the document stays unmodified; the UI thread is never held.
     */
    @Test
    public void l_theHitsOfEachKindFollowTheLegacyRules() throws Exception {
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        Set<String> tempBefore = tempListing();
        List<String> report = new ArrayList<>();
        long held;
        runHitsQuery();
        try (UiThreadHold hold = new UiThreadHold(Display.getDefault())) {
            for (String name : HIT_DOCUMENTS) {
                OfficeLoad load = selectFreshAndWaitLoaded(preview, office, items.get(name));
                Set<String> terms = load.document().terms();
                assertEquals(name + ": the query gives both terms", Set.of(OfficeFixtures.TERM_ALPHA,
                        OfficeFixtures.TERM_BETA), terms);
                List<OfficePlace> expected = LegacyHits.of(name, HtmlContentViewer.legacyTermOrder(terms));
                List<OfficeHit> hits = office.describeHits();
                LOGGER.info("T095 (3/4): {}: {} hits in {} ms after the load: {}", name, load.hits(), //$NON-NLS-1$
                        load.highlightMillis(), hits);
                assertEquals(name + ": the hits of the legacy rules " + expected + ", found " + hits, expected.size(),
                        load.hits());
                assertEquals(name + ": hits read back", expected.size(), hits.size());
                List<String> order = HtmlContentViewer.legacyTermOrder(terms);
                for (int i = 0; i < hits.size(); i++) {
                    OfficeHit hit = hits.get(i);
                    assertPlace(name + " hit " + (i + 1), expected.get(i), hit.place());
                    assertEquals(name + " hit " + (i + 1) + ": the term of the legacy order",
                            LegacyHits.termOf(name, order, i), hit.term());
                    assertHighlight(name + " hit " + (i + 1), load, hit);
                }
                assertTrue(name + ": the known content has hits", !expected.isEmpty());
                assertEquals(name + ": the position of the first hit", 1, office.currentHit());
                assertEquals(name + ": M of N/M", expected.size(), office.hitCount());
                OfficeView view = office.view();
                assertNotNull(name + ": the view is read", view);
                assertPlace(name + ": the first hit is in the view", expected.get(0), view.place());
                if (load.state().kind() == Kind.TEXT) {
                    assertTrue(name + ": the view cursor selects the first hit: " + view,
                            view.selection().equalsIgnoreCase(hits.get(0).term()));
                }
                OfficeDocumentState now = office.documentState();
                assertFalse(name + ": the highlight leaves the document unmodified: " + now, now.modified());
                report.add(name + "=" + hits.size() + " (" + load.highlightMillis() + " ms)"); //$NON-NLS-1$ //$NON-NLS-2$
            }
            held = hold.longestMs();
        } finally {
            clearHitsQuery();
        }
        legsRun++;
        LOGGER.info("T095 (3/4): hits as the legacy rules: {}; longest UI thread hold {} ms", report, held); //$NON-NLS-1$
        System.out.println("T095 (3/4) hits as the legacy rules: " + report + "; longest UI thread hold " + held //$NON-NLS-1$ //$NON-NLS-2$
                + " ms"); //$NON-NLS-1$
        assertTrue("the UI thread was held " + held + " ms", held <= MAX_UI_HOLD_MS);
        assertNoNewTempNames(tempBefore);
    }

    /**
     * Previous/next of the Preview move one hit at a time — across the
     * paragraphs of a text, the sheets of a spreadsheet and the slides of a
     * presentation — in the order of the legacy rules, with the position
     * "N/M", and do not wrap at either end.
     */
    @Test
    public void m_previousAndNextMoveOneHitAtATimeWithoutWrapping() throws Exception {
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        SWTBot bot = MainWindow.bot();
        String next = ui(() -> preview.widgetId(AbstractViewerPart.NEXT_HIT));
        String previous = ui(() -> preview.widgetId(AbstractViewerPart.PREV_HIT));
        List<String> report = new ArrayList<>();
        runHitsQuery();
        try {
            for (String name : List.of(OfficeFixtures.TEXT_DOCX, OfficeFixtures.SHEETS_ODS, OfficeFixtures.SLIDES_PPTX)) {
                OfficeLoad load = selectFreshAndWaitLoaded(preview, office, items.get(name));
                List<OfficePlace> expected = LegacyHits.of(name, HtmlContentViewer.legacyTermOrder(load.document().terms()));
                int total = expected.size();
                assertTrue(name + ": the leg needs three hits or more: " + expected, total >= 3);
                assertEquals(total, load.hits());
                waitFor(name + ": previous/next enabled by the hits of the input",
                        () -> bot.toolbarButtonWithId(next).isEnabled() && bot.toolbarButtonWithId(previous).isEnabled(),
                        10_000);
                assertAt(name, office, expected, 1);
                for (int position = 2; position <= total; position++) {
                    bot.toolbarButtonWithId(next).click();
                    int target = position;
                    waitFor(name + ": next to " + target + "/" + total, () -> office.currentHit() == target, 30_000);
                    assertAt(name, office, expected, target);
                }
                bot.toolbarButtonWithId(next).click();
                // the view is read on the worker after the move: a move done meanwhile would show
                assertAt(name + " (no wrapping after the last hit)", office, expected, total);
                for (int position = total - 1; position >= 1; position--) {
                    bot.toolbarButtonWithId(previous).click();
                    int target = position;
                    waitFor(name + ": previous to " + target + "/" + total, () -> office.currentHit() == target, 30_000);
                    assertAt(name, office, expected, target);
                }
                bot.toolbarButtonWithId(previous).click();
                assertAt(name + " (no wrapping before the first hit)", office, expected, 1);
                report.add(name + " " + total + " hits"); //$NON-NLS-1$
            }
        } finally {
            clearHitsQuery();
        }
        legsRun++;
        LOGGER.info("T095 (3/4): previous/next through {}", report); //$NON-NLS-1$
    }

    /**
     * The copy of a spreadsheet of less than 20 MB is loaded writable (Calc
     * takes the highlight only then), stays unmodified after the highlight and
     * goes once the next document replaced it — which loads with no restart,
     * so the frame did not ask to save the highlighted copy —; the evidence is
     * never written.
     */
    @Test
    public void n_theSpreadsheetCopyIsWritableAndGoesWhenReplaced() throws Exception {
        openTheSyntheticCase();
        PreviewViewerPart preview = showThePreview();
        OfficeContentViewer office = officeViewer(preview);
        Map<String, ItemId> items = syntheticItems();
        Path evidence = OfficeFixtures.folder().resolve("evidence").resolve(OfficeFixtures.SHEETS_XLSX); //$NON-NLS-1$
        String digest = sha256(evidence);
        FileTime modified = Files.getLastModifiedTime(evidence);
        Path session = SessionTempFiles.folder();
        Set<String> tempBefore = tempListing();
        runHitsQuery();
        try {
            OfficeLoad sheets = selectFreshAndWaitLoaded(preview, office, items.get(OfficeFixtures.SHEETS_XLSX));
            int restarts = office.restarts();
            int deaths = office.deaths();
            Path copy = sheets.document().file();
            assertTrue("the copy of a spreadsheet of less than 20 MB is writable", sheets.document().writable());
            assertFalse("and loaded writable: " + sheets.state(), sheets.state().readOnly());
            assertEquals("the copy is in the session folder: " + copy, session.toRealPath(), copy.toRealPath().getParent());
            assertTrue("the spreadsheet has hits", sheets.hits() > 0);
            OfficeDocumentState highlighted = office.documentState();
            assertFalse("still writable: " + highlighted, highlighted.readOnly());
            assertFalse("the highlight leaves the copy unmodified: " + highlighted, highlighted.modified());
            assertNoLockFileBeside(copy);
            OfficeLoad text = selectFreshAndWaitLoaded(preview, office, items.get(OfficeFixtures.TEXT_DOCX));
            assertTrue("the text is read-only: " + text.state(), text.state().readOnly());
            waitFor("the copy of the spreadsheet is deleted once the text replaced it: " + copy,
                    () -> !Files.exists(copy), 20_000);
            assertEquals("no restart: the frame did not ask to save the highlighted copy", restarts, office.restarts());
            assertEquals("no office ended by itself", deaths, office.deaths());
            LOGGER.info("T095 (3/4): writable copy {} ({} hits) replaced by {} in {} ms", copy.getFileName(), //$NON-NLS-1$
                    sheets.hits(), OfficeFixtures.TEXT_DOCX, text.millis());
        } finally {
            clearHitsQuery();
        }
        legsRun++;
        assertEquals("the evidence of the spreadsheet is never written", digest, sha256(evidence));
        assertEquals(modified, Files.getLastModifiedTime(evidence));
        assertNoNewTempNames(tempBefore);
    }

    /**
     * In a native Wayland session (the backend of GDK simulated: the platform
     * {@code gtk} without {@code x11}) the viewer is degraded from its
     * creation: no office starts, the localized notice with the remedy shows,
     * there is no hit navigation nor image, the image types go to the image
     * viewer, and "Open externally" opens the item shown by the policy of the
     * case (the launcher of the tests records the file).
     */
    @Test
    public void o_inANativeWaylandSessionTheViewerDegradesWithTheNotice() throws Exception {
        openTheSyntheticCase();
        Map<String, ItemId> items = syntheticItems();
        ItemId docx = items.get(OfficeFixtures.TEXT_DOCX);
        Path fixture = OfficeFixtures.folder().resolve("evidence").resolve(OfficeFixtures.TEXT_DOCX); //$NON-NLS-1$
        assertTrue(Files.isRegularFile(fixture));
        Set<Long> officesBefore = officeProcessesOfThisJvm();
        Path session = SessionTempFiles.folder();
        Set<String> sessionBefore = listing(session);
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        OfficeContentViewer viewer = new OfficeContentViewer(installation, new OfficeEmbedding("gtk", "wayland")); //$NON-NLS-1$ //$NON-NLS-2$
        try (Probe probe = new Probe("T095 native Wayland", viewer, Map.of(ICaseSessionManager.class, sessionManager()))) { //$NON-NLS-1$
            analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "always"); //$NON-NLS-1$
            assertTrue("degraded from its creation", viewer.isDegraded());
            assertFalse("the images go to the image viewer", viewer.supports("image/x-pcx")); //$NON-NLS-1$
            assertTrue(viewer.supports(OfficeFixtures.DOCX));
            assertNull("no hit navigation", viewer.hits());
            ViewerInput input = new ViewerInput(PROBE_STAMPS.incrementAndGet(), docx, null, null,
                    new FileContentSource(fixture.toFile()), OfficeFixtures.DOCX, OfficeFixtures.DOCX,
                    Set.of(OfficeFixtures.TERM_ALPHA), null, null, null, OfficeFixtures.TEXT_DOCX);
            probe.show(input);
            waitFor("the degraded viewer shows the document", () -> probe.shown.get() == input.stamp(), LOAD_TIMEOUT_MS);
            String notice = ui(() -> labelText(viewer.topControl(), OfficeContentViewer.DEGRADED_NOTICE_ID));
            assertEquals("the localized notice", Messages.getString(OfficeContentViewer.WAYLAND_KEY), notice);
            assertFalse("a catalog text, not the raw key", notice.startsWith("!")); //$NON-NLS-1$
            assertTrue("the notice gives the remedy: " + notice, notice.contains("GDK_BACKEND=x11")); //$NON-NLS-1$
            assertNull("no image of a document not shown", ui(viewer::snapshot));
            Button open = ui(viewer::degradedOpenButton);
            assertNotNull(open);
            assertTrue("Open externally is enabled for the item shown", ui(open::isEnabled));
            new SWTBotButton(open).click();
            waitFor("the item opens outside by the policy of the case", () -> !launched.isEmpty(), 30_000);
            assertTrue("the file of the item: " + launched, launched.get(0).toLowerCase(Locale.ROOT).endsWith(".docx")); //$NON-NLS-1$
            ui(() -> {
                viewer.clear();
                return null;
            });
            assertFalse("nothing to open without a document", ui(open::isEnabled));
            assertEquals("no office started in a native Wayland session", officesBefore, officeProcessesOfThisJvm());
            assertNull("no office runs", viewer.runtimeFolder());
            assertEquals(Set.of(), viewer.copies());
        } finally {
            ExternalOpenUi.setLauncher(savedLauncher);
            if (savedPolicy == null) {
                analysis.remove(ExternalOpenPolicy.CONFIG_KEY);
            } else {
                analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, savedPolicy);
            }
            // the legacy external opening hands the file over read-only (ExternalOpenPolicy.prepareFile):
            // the fixture is made writable again, so the build can clean target/
            if (!fixture.toFile().canWrite() && !fixture.toFile().setWritable(true)) {
                LOGGER.warn("T095: the fixture {} stays read-only", fixture); //$NON-NLS-1$
            }
        }
        assertTrue("the degraded viewer was shut down with its control", viewer.isShutDown());
        Set<String> added = new TreeSet<>(listing(session));
        added.removeAll(sessionBefore);
        assertTrue("no copy of the Office viewer in the session folder: " + added,
                added.stream().noneMatch(name -> name.startsWith("office-"))); //$NON-NLS-1$
        legsRun++;
    }

    // ------------------------------------------------------------------
    // step 4/4: the CAD and referenced file viewers, the notice of the extraction

    /**
     * The CAD viewer (inventory VW-08, VW-10 and VW-35): the synthetic AutoCAD
     * drawing of the synthetic case is shown by the CAD viewer of the Preview,
     * with the button of the legacy viewer; the load copies it into the session
     * folder ({@code cad-<n>.dwg}, the bytes of the drawing). With the release
     * as the root of the installation (the test property), the button is
     * enabled and runs the jar of CaffViewer of the release with the Java
     * runtime of the release (DV-20) on the copy — the command is recorded by
     * the test hook: CaffViewer never starts. With an empty root, the button is
     * disabled with the localized notice and nothing is copied, and the copy
     * before is gone.
     */
    @Test
    public void p_theCadButtonOpensTheCopyInTheExternalViewerOfTheInstallation() throws Exception {
        openTheSyntheticCase();
        Map<String, ItemId> items = syntheticItems();
        ItemId dwg = items.get(OfficeFixtures.CAD_DWG);
        assertNotNull("the synthetic case has " + OfficeFixtures.CAD_DWG + ": " + items.keySet(), dwg);
        String type = mediaTypeOf(dwg);
        assumeTrue("the processing did not type the synthetic drawing as a DWG: " + type,
                type != null && CadContentViewer.TYPES.contains(type));
        Path release = Path.of(System.getProperty("iped.install.dir").trim()).toAbsolutePath().normalize(); //$NON-NLS-1$
        assumeTrue("no CaffViewer in the release " + release,
                Files.isRegularFile(release.resolve(CadLauncher.CAFFVIEWER_PATH)));
        Path drawing = OfficeFixtures.folder().resolve("evidence").resolve(OfficeFixtures.CAD_DWG); //$NON-NLS-1$
        Path emptyRoot = Files.createDirectories(OfficeFixtures.folder().resolve("no-cad-viewer")); //$NON-NLS-1$
        PreviewViewerPart preview = showThePreview();
        CadContentViewer cad = viewerOf(preview, CadContentViewer.class);
        Path session = SessionTempFiles.folder();
        List<List<String>> started = new CopyOnWriteArrayList<>();
        Predicate<List<String>> savedStarter = CadContentViewer.setStarter(command -> {
            started.add(command);
            return true;
        });
        String savedRoot = System.getProperty(CadLauncher.ROOT_PROP);
        try {
            System.setProperty(CadLauncher.ROOT_PROP, release.toString());
            select(null);
            selectAndWaitShownBy(preview, cad, dwg);
            Path copy = ui(cad::shownCopy);
            assertNotNull("the drawing is copied for the external viewer", copy);
            assertEquals("the copy is in the session folder: " + copy, session.toRealPath(), copy.toRealPath().getParent());
            String name = copy.getFileName().toString();
            assertTrue("the copy is a cad-<n>.dwg: " + name, name.startsWith("cad-") && name.endsWith(".dwg")); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("the copy has the bytes of the drawing", sha256(drawing), sha256(copy));
            Button open = ui(cad::openButton);
            assertEquals("the legacy label of the button",
                    Messages.getString("iped-viewer-messages", CadContentViewer.OPEN_KEY), ui(open::getText)); //$NON-NLS-1$
            assertTrue("the button is enabled with CaffViewer in the installation", ui(open::isEnabled));
            assertNull("no notice with CaffViewer in the installation", ui(cad::missingText));
            new SWTBotButton(open).click();
            waitFor("the button starts the external viewer", () -> !started.isEmpty(), 30_000);
            String exe = "win32".equals(SWT.getPlatform()) ? "java.exe" : "java"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            Path bundled = release.resolve("jre").resolve("bin").resolve(exe); //$NON-NLS-1$ //$NON-NLS-2$
            Path java = Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("the jar of CaffViewer of the installation, with its Java, on the copy",
                    List.of(java.toAbsolutePath().normalize().toString(), "-jar", //$NON-NLS-1$
                            release.resolve(CadLauncher.CAFFVIEWER_PATH).toAbsolutePath().normalize().toString(),
                            copy.toString()),
                    started.get(0));
            LOGGER.info("T095 (4/4): the CAD button would run {}", started.get(0)); //$NON-NLS-1$

            // no external viewer in the installation: the button disabled with the notice, no copy
            System.setProperty(CadLauncher.ROOT_PROP, emptyRoot.toString());
            select(null);
            selectAndWaitShownBy(preview, cad, dwg);
            assertFalse("the button is disabled without CaffViewer", ui(open::isEnabled));
            assertEquals("the localized notice", Messages.getString(CadContentViewer.MISSING_KEY), ui(cad::missingText));
            assertNull("nothing is copied without an external viewer", ui(cad::shownCopy));
            waitFor("the copy of the drawing before is gone: " + copy, () -> !Files.exists(copy), 10_000);
            assertEquals("the button started one external viewer", 1, started.size());
            assertTrue("no CaffViewer process runs", ProcessHandle.current().descendants()
                    .noneMatch(p -> p.info().commandLine().orElse("").contains("caffviewer"))); //$NON-NLS-1$ //$NON-NLS-2$
        } finally {
            CadContentViewer.setStarter(savedStarter);
            if (savedRoot == null) {
                System.clearProperty(CadLauncher.ROOT_PROP);
            } else {
                System.setProperty(CadLauncher.ROOT_PROP, savedRoot);
            }
            select(null);
        }
        legsRun++;
    }

    /**
     * A reference the case does not have (inventory VW-08): an entry of the
     * eMule list of the synthetic case, whose {@code edonkey} hash the
     * processing does not compute, is shown by the referenced file viewer of
     * the Preview with the label of the legacy viewer (the legacy text with the
     * query), and the Metadata part comes to the front, as the legacy
     * {@code changeToViewer(metadataViewer)}.
     */
    @Test
    public void q_aReferenceTheCaseDoesNotHaveShowsTheLabelAndTheMetadataPart() throws Exception {
        openTheSyntheticCase();
        List<ItemId> entries = itemsOfExactType(OfficeFixtures.KNOWN_MET_ENTRY, 5);
        assumeTrue("the processing made no entry of the known.met list", !entries.isEmpty());
        ItemId entry = entries.get(0);
        IItem item = service(ItemAccessService.class).resolve(entry);
        String linked = item.getMetadata().get(ExtraProperties.LINKED_ITEMS);
        assertNotNull("the entry references a file: " + item.getName(), linked);
        PreviewViewerPart preview = showThePreview();
        ReferencedContentViewer reference = viewerOf(preview, ReferencedContentViewer.class);
        EPartService parts = ui(() -> mainWindow().getContext().get(EPartService.class));
        MPart metadata = ui(() -> parts.findPart(METADATA_PART_ID));
        assertNotNull(metadata);
        try {
            select(null);
            selectAndWaitShownBy(preview, reference, entry);
            assertEquals("the legacy label with the query",
                    Messages.getString("iped-viewer-messages", ReferencedContentViewer.NOT_FOUND_KEY) + linked, //$NON-NLS-1$
                    ui(reference::labelText));
            waitFor("the Metadata part comes to the front", () -> ui(() -> parts.isPartVisible(metadata)), 10_000);
            LOGGER.info("T095 (4/4): the reference {} of {} is not in the case: label shown, Metadata part in front", //$NON-NLS-1$
                    linked, item.getName());
        } finally {
            select(null);
            showThePreview();
        }
        legsRun++;
    }

    /**
     * The referenced content through the viewer of its type (inventory VW-08):
     * in a probe multi-viewer with the image viewer and the referenced file
     * viewer, with a searcher of the test, an attachment whose reference the
     * searcher finds — an item with a PNG view file — is shown by the image
     * viewer, the original input staying the shown input; a reference not
     * found, a type no viewer of the probe renders (its item released at once),
     * an attachment without a query, one with a UFED file id (the escaped UFED
     * id query) and content that is not an item follow the legacy rules (the
     * label, the action of the Preview), and the referenced item shown before
     * is released once the next input is shown, after the delay of the
     * coordinator.
     */
    @Test
    public void r_aReferenceIsShownByTheViewerOfTheReferencedContent() throws Exception {
        Path target = OfficeFixtures.folder();
        assumeTrue("the harness points no file into target/", target != null);
        Path png = Files.createDirectories(target.resolve("reference-probe")).resolve("referenced.png"); //$NON-NLS-1$ //$NON-NLS-2$
        writePng(png, 64, 48);
        TrackedItem shownItem = new TrackedItem("referenced.png", "image/png"); //$NON-NLS-1$ //$NON-NLS-2$
        shownItem.setViewFile(png.toFile());
        TrackedItem unknown = new TrackedItem("unknown.bin", "application/x-iped-t095-unknown"); //$NON-NLS-1$ //$NON-NLS-2$
        Map<String, IItem> byQuery = Map.of("hash:T095PNG", shownItem, "hash:T095UNKNOWN", unknown); //$NON-NLS-1$ //$NON-NLS-2$
        List<String> queries = new CopyOnWriteArrayList<>();
        ReferenceResolver.Searcher searcher = new ReferenceResolver.Searcher() {
            @Override
            public IItem getItem(String luceneQuery) {
                queries.add(luceneQuery);
                return byQuery.get(luceneQuery);
            }

            @Override
            public String escapeQuery(String text) {
                return QueryBuilder.escape(text);
            }
        };
        AtomicInteger notShown = new AtomicInteger();
        ImageContentViewer image = new ImageContentViewer();
        ReferencedContentViewer reference = new ReferencedContentViewer(searcher, notShown::incrementAndGet);
        String notFound = Messages.getString("iped-viewer-messages", ReferencedContentViewer.NOT_FOUND_KEY); //$NON-NLS-1$
        String notSupported = Messages.getString("iped-viewer-messages", ReferencedContentViewer.NOT_SUPPORTED_KEY); //$NON-NLS-1$
        try (Probe probe = new Probe("T095 referenced file", List.of(image, reference), Map.of())) { //$NON-NLS-1$
            ViewerInput found = probe.show(attachmentInput("hash:T095PNG", null)); //$NON-NLS-1$
            waitShownBy(probe, found, image);
            ViewerInput content = ui(() -> probe.multiViewer().shownContent());
            assertEquals("the type of the referenced content", "image/png", content.viewType()); //$NON-NLS-1$
            assertEquals(found.stamp(), content.stamp());
            assertTrue("the view file of the referenced item", content.stream() instanceof FileContentSource);
            assertEquals(png.toFile(), ((FileContentSource) content.stream()).getTempFile());
            assertSame("the shown input stays the original one", found, ui(() -> probe.multiViewer().shownInput()));
            waitFor("the image viewer shows the referenced image", () -> ui(image::hasShownImage), LOAD_TIMEOUT_MS);
            assertEquals("64x48", ui(() -> image.shownImageSize()[0] + "x" + image.shownImageSize()[1])); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals(List.of("hash:T095PNG"), queries); //$NON-NLS-1$
            assertEquals(Set.of(shownItem), reference.heldItems());
            assertEquals("no action for a reference shown", 0, notShown.get());

            ViewerInput missing = probe.show(attachmentInput("hash:T095NONE", null)); //$NON-NLS-1$
            waitShownBy(probe, missing, reference);
            assertEquals(notFound + "hash:T095NONE", ui(reference::labelText)); //$NON-NLS-1$
            waitFor("the action of a reference not found", () -> notShown.get() == 1, 10_000);
            waitFor("the referenced item shown before is released", () -> shownItem.disposed, 10_000);
            assertEquals(Set.of(), reference.heldItems());

            ViewerInput unsupported = probe.show(attachmentInput("hash:T095UNKNOWN", null)); //$NON-NLS-1$
            waitShownBy(probe, unsupported, reference);
            assertEquals(notSupported + "application/x-iped-t095-unknown", ui(reference::labelText)); //$NON-NLS-1$
            waitFor("the action of a type no viewer renders", () -> notShown.get() == 2, 10_000);
            assertTrue("the item nothing shows is released at once", unknown.disposed);

            ViewerInput noQuery = probe.show(attachmentInput(null, null));
            waitShownBy(probe, noQuery, reference);
            assertNull("no label without a query", ui(reference::labelText));
            waitFor("the action without a query", () -> notShown.get() == 3, 10_000);

            ViewerInput ufed = probe.show(attachmentInput(null, "t095-7")); //$NON-NLS-1$
            waitShownBy(probe, ufed, reference);
            String ufedQuery = QueryBuilder.escape(ExtraProperties.UFED_ID) + ":\"t095-7\""; //$NON-NLS-1$
            assertEquals(ufedQuery, queries.get(queries.size() - 1));
            assertEquals(notFound + ufedQuery, ui(reference::labelText));
            waitFor("the action of a UFED reference not found", () -> notShown.get() == 4, 10_000);

            long stamp = PROBE_STAMPS.incrementAndGet();
            ViewerInput file = probe.show(new ViewerInput(stamp, null, null, null, new FileContentSource(png.toFile()),
                    ATTACHMENT, ATTACHMENT, Set.of(), null, null, null, "not an item")); //$NON-NLS-1$
            waitShownBy(probe, file, reference);
            assertNull("no label for content that is not an item", ui(reference::labelText));
            Thread.sleep(500);
            assertEquals("no action for content that is not an item", 4, notShown.get());
        }
        assertEquals("nothing held once the viewer is disposed", Set.of(), reference.heldItems());
        legsRun++;
    }

    /**
     * The notice of the extraction of the office (step 4/4; the legacy label
     * {@code LOExtractor.DecompressingLO}): while the first lookup on Windows
     * extracts the office, an Office document shows the legacy label in the
     * Office slot of the Preview; the images stay with the image viewer, and
     * once the lookup ended the notice takes no type (the viewer registered
     * after it takes them). The extraction itself runs in the smoke of the
     * release, with a home of its own (the harness gives the office of
     * {@code -DlibreOfficePath}).
     */
    @Test
    public void s_theNoticeOfTheExtractionShowsTheLegacyLabel() throws Exception {
        OfficeLookupViewer notice = new OfficeLookupViewer();
        assertTrue(notice.supports(OfficeFixtures.DOCX));
        assertFalse("the images stay with the image viewer", notice.supports("image/x-pcx")); //$NON-NLS-1$
        try (Probe probe = new Probe("T095 extraction notice", notice)) { //$NON-NLS-1$
            ViewerInput input = probe.show(Path.of("t095-notice.docx"), OfficeFixtures.DOCX); //$NON-NLS-1$
            waitFor("the notice shows", () -> probe.shown.get() == input.stamp(), LOAD_TIMEOUT_MS);
            assertEquals("the legacy label of the extraction",
                    Messages.getString("iped-viewer-messages", OfficeLookupViewer.EXTRACTING_KEY), //$NON-NLS-1$
                    ui(() -> labelText(notice.control(), OfficeLookupViewer.NOTICE_ID)));
            notice.lookupEnded();
            assertFalse("no type once the lookup ended", notice.supports(OfficeFixtures.DOCX));
        }
    }

    /**
     * A reference to a document selected before the Office slot arrived (cross
     * audit of the wave 6 integration): in a viewer part of the test,
     * registered as the Preview before the lookup of the office ends (the image
     * and the referenced file viewers), over a coordinator of its own, an
     * attachment that references a DOCX shows "not supported"; the notice of
     * the extraction, registered later as the Preview registers it, takes it;
     * the Office viewer, registered while the part is hidden, loads the
     * document once the part is shown again. In another part, a reference the
     * case does not have and one to an image stay as they are when a viewer
     * arrives (no blank, no other search, no action of the Preview again), and
     * a reference still being searched when the viewer arrives shows in it.
     */
    @Test
    public void t_aReferenceToADocumentIsLoadedAgainWhenTheOfficeSlotArrives() throws Exception {
        Path fixture = OfficeFixtures.folder() == null ? null
                : OfficeFixtures.folder().resolve("evidence").resolve(OfficeFixtures.TEXT_DOCX); //$NON-NLS-1$
        assumeTrue("the synthetic case was not made (-Diped.install.dir)", fixture != null && Files.isRegularFile(fixture));
        Path folder = Files.createDirectories(OfficeFixtures.folder().resolve("reference-late")); //$NON-NLS-1$
        Path docx = folder.resolve("referenced.docx"); //$NON-NLS-1$
        Files.write(docx, Files.readAllBytes(fixture));
        Path png = folder.resolve("referenced.png"); //$NON-NLS-1$
        writePng(png, 64, 48);
        // an item of its own for each search: the viewer releases the items it no longer shows
        Map<String, Supplier<IItem>> byQuery = Map.of("hash:T095DOCX", () -> { //$NON-NLS-1$
            TrackedItem item = new TrackedItem("referenced.docx", OfficeFixtures.DOCX); //$NON-NLS-1$
            item.setTempFile(docx.toFile());
            item.setLength(docx.toFile().length());
            return item;
        }, "hash:T095PNG", () -> { //$NON-NLS-1$
            TrackedItem item = new TrackedItem("referenced.png", "image/png"); //$NON-NLS-1$ //$NON-NLS-2$
            item.setViewFile(png.toFile());
            return item;
        });
        List<String> queries = new CopyOnWriteArrayList<>();
        AtomicReference<CountDownLatch> held = new AtomicReference<>();
        ReferenceResolver.Searcher searcher = new ReferenceResolver.Searcher() {
            @Override
            public IItem getItem(String luceneQuery) {
                queries.add(luceneQuery);
                CountDownLatch latch = held.get();
                if (latch != null) {
                    try {
                        latch.await(LOAD_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                Supplier<IItem> item = byQuery.get(luceneQuery);
                return item == null ? null : item.get();
            }

            @Override
            public String escapeQuery(String text) {
                return QueryBuilder.escape(text);
            }
        };
        String notFound = Messages.getString("iped-viewer-messages", ReferencedContentViewer.NOT_FOUND_KEY); //$NON-NLS-1$
        String notSupported = Messages.getString("iped-viewer-messages", ReferencedContentViewer.NOT_SUPPORTED_KEY); //$NON-NLS-1$

        OfficeContentViewer office = new OfficeContentViewer(installation);
        Set<ProcessHandle> processes;
        try (LatePart late = new LatePart("T095 late office", searcher)) { //$NON-NLS-1$
            long stamp = late.show("hash:T095DOCX"); //$NON-NLS-1$
            waitFor("the reference shows its label", () -> late.shownBy(stamp) == late.reference, LOAD_TIMEOUT_MS);
            assertEquals(notSupported + OfficeFixtures.DOCX, ui(late.reference::labelText));
            waitFor("the action of a type no viewer renders", () -> late.notShown.get() == 1, 10_000);
            assertEquals(1, queries.size());

            OfficeLookupViewer notice = new OfficeLookupViewer();
            late.arrive(notice);
            waitFor("the notice of the extraction takes the reference", () -> late.shownBy(stamp) == notice,
                    LOAD_TIMEOUT_MS);
            assertEquals("searched again, once", 2, queries.size());

            // the lookup ends while the part is hidden (the Metadata part came to the front)
            late.visible(false);
            notice.lookupEnded();
            late.arrive(office);
            assertSame("a hidden part loads nothing", notice, late.shownBy(stamp));
            assertEquals(2, queries.size());
            late.visible(true);
            waitFor("the Office viewer loads the referenced document", () -> office.lastLoad() != null
                    && office.lastLoad().document().stamp() == stamp, LOAD_TIMEOUT_MS);
            assertSame(office, late.shownBy(stamp));
            assertEquals("the type of the referenced content", OfficeFixtures.DOCX, //$NON-NLS-1$
                    ui(() -> late.part.multiViewer().shownContent().viewType()));
            assertEquals(3, queries.size());
            assertEquals("no other action of the Preview", 1, late.notShown.get());
            processes = office.processes();
            assertFalse("the document shows in an office", processes.isEmpty());
        }
        waitFor("no process of the disposed viewer runs", () -> processes.stream().noneMatch(ProcessHandle::isAlive),
                30_000);

        queries.clear();
        try (LatePart late = new LatePart("T095 late slot", searcher)) { //$NON-NLS-1$
            long missing = late.show("hash:T095NONE"); //$NON-NLS-1$
            waitFor("the label of a reference not found", () -> late.shownBy(missing) == late.reference, LOAD_TIMEOUT_MS);
            assertEquals(notFound + "hash:T095NONE", ui(late.reference::labelText)); //$NON-NLS-1$
            waitFor("the action of a reference not found", () -> late.notShown.get() == 1, 10_000);
            OfficeLookupViewer first = new OfficeLookupViewer();
            // a load begins with the blank page, in the same task of the UI thread
            assertSame("a reference not found is not loaded again", late.reference, late.arrive(first));

            long image = late.show("hash:T095PNG"); //$NON-NLS-1$
            waitFor("the image viewer shows the reference", () -> late.shownBy(image) == late.image, LOAD_TIMEOUT_MS);
            OfficeLookupViewer second = new OfficeLookupViewer();
            assertSame("a referenced image is not loaded again", late.image, late.arrive(second));
            assertEquals("no other search", List.of("hash:T095NONE", "hash:T095PNG"), queries); //$NON-NLS-1$ //$NON-NLS-2$
            assertEquals("no other action of the Preview", 1, late.notShown.get());
            first.lookupEnded();
            second.lookupEnded();

            CountDownLatch search = new CountDownLatch(1);
            held.set(search);
            try {
                long slow = late.show("hash:T095DOCX"); //$NON-NLS-1$
                waitFor("the reference is being searched", () -> queries.size() == 3, LOAD_TIMEOUT_MS);
                OfficeMissingViewer missingOffice = new OfficeMissingViewer();
                late.arrive(missingOffice);
                search.countDown();
                waitFor("the viewer that arrived during the search takes the reference",
                        () -> late.shownBy(slow) == missingOffice, LOAD_TIMEOUT_MS);
                assertEquals("the label of a type no viewer renders never showed", 1, late.notShown.get());
            } finally {
                search.countDown();
                held.set(null);
            }
        }
        legsRun++;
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
                // for a UI that is killed, whose exit and shutdown hook do not stop the office: the helper
                // process of the engine temporary folder reads them there (EngineTempFolder.recordProcesses)
                List<String> recorded = Files.readAllLines(folder.resolve("processes.txt"), StandardCharsets.UTF_8); //$NON-NLS-1$
                assertEquals("processes of the office not recorded in its folder: " + recorded, List.of(),
                        processes.stream().filter(p -> recorded.stream().noneMatch(line -> line.startsWith(p.pid() + " "))) //$NON-NLS-1$
                                .map(ProcessHandle::pid).toList());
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
    // the hits (step 3/4)

    /** Runs the query of both terms (the results part shows meanwhile), then shows the Preview again. */
    private static void runHitsQuery() {
        showPart(HtmlViewerTest.RESULTS_PART_ID);
        SearchBarDriver.runSearch(MainWindow.bot(), HITS_QUERY, LOAD_TIMEOUT_MS);
        showThePreview();
    }

    /** Lists the case again without a query; a failure is only logged (the class opens the reference case at the end). */
    private static void clearHitsQuery() {
        try {
            select(null);
            showPart(HtmlViewerTest.RESULTS_PART_ID);
            SearchBarDriver.runSearch(MainWindow.bot(), "", LOAD_TIMEOUT_MS); //$NON-NLS-1$
        } catch (Throwable t) {
            LOGGER.warn("T095 (3/4): the query of the hit legs could not be cleared", t); //$NON-NLS-1$
        }
    }

    /**
     * {@link #selectAndWaitLoaded} after an empty selection, so the item is
     * resolved again with the highlight of the query even when it was the one
     * selected last.
     */
    private static OfficeLoad selectFreshAndWaitLoaded(PreviewViewerPart preview, OfficeContentViewer office,
            ItemId id) {
        select(null);
        return selectAndWaitLoaded(preview, office, id);
    }

    /** The viewer is at hit {@code position} of the hits of the legacy rules, and its view shows it. */
    private static void assertAt(String name, OfficeContentViewer office, List<OfficePlace> expected, int position)
            throws Exception {
        OfficeView view = office.view();
        String at = name + " at " + position + "/" + expected.size(); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(at + ": N of N/M", position, office.currentHit());
        assertEquals(at + ": M of N/M", expected.size(), office.hitCount());
        assertNotNull(at + ": the view is read", view);
        assertPlace(at + ": the view shows the hit", expected.get(position - 1), view.place());
    }

    /** The place read over UNO is the expected one (the fields of its kind). */
    private static void assertPlace(String what, OfficePlace expected, OfficePlace actual) {
        assertNotNull(what + ": no place read, expected " + expected, actual);
        assertEquals(what + ": " + actual, expected.kind(), actual.kind());
        switch (expected.kind()) {
            case TEXT:
                assertEquals(what + ": the paragraph", expected.paragraph(), actual.paragraph());
                assertEquals(what + ": the offset in " + expected.paragraph(), expected.offset(), actual.offset());
                break;
            case SPREADSHEET:
                assertEquals(what + ": the sheet of " + actual, expected.part(), actual.part());
                if (expected.partName() != null) {
                    assertEquals(what + ": the name of the sheet", expected.partName(), actual.partName());
                }
                assertEquals(what + ": the row of " + actual, expected.row(), actual.row());
                assertEquals(what + ": the column of " + actual, expected.column(), actual.column());
                break;
            default:
                assertEquals(what + ": the slide of " + actual, expected.part(), actual.part());
                break;
        }
    }

    /**
     * The highlight of the legacy viewer, read back over UNO: in a text, a
     * yellow background on black text; in a writable spreadsheet, a yellow cell
     * with the term in red, bold and underlined; in a read-only one (the CSV),
     * nothing changed, since Calc refuses changes through the API to a read-only
     * document (why the legacy viewer copied the spreadsheets); in a
     * presentation, the term in red, bold and underlined.
     */
    private static void assertHighlight(String what, OfficeLoad load, OfficeHit hit) {
        String text = hit.text() == null ? "" : hit.text().toLowerCase(Locale.ROOT); //$NON-NLS-1$
        assertTrue(what + ": the text of the hit has the term: " + hit, text.contains(hit.term()));
        switch (hit.place().kind()) {
            case TEXT:
                assertEquals(what + ": yellow background " + hit, YELLOW, hit.backColor());
                assertEquals(what + ": black text " + hit, BLACK, hit.charColor());
                break;
            case SPREADSHEET:
                if (load.document().writable()) {
                    assertEquals(what + ": yellow cell " + hit, YELLOW, hit.backColor());
                    assertEquals(what + ": red term " + hit, RED, hit.charColor());
                    assertEquals(what + ": bold term " + hit, ULTRABOLD, hit.charWeight(), 0.01f);
                    assertEquals(what + ": underlined term " + hit, BOLD_UNDERLINE, hit.charUnderline());
                } else {
                    assertTrue(what + ": a read-only spreadsheet keeps its cells " + hit, hit.backColor() != YELLOW);
                    assertTrue(what + ": and its characters " + hit, hit.charColor() != RED);
                }
                break;
            default:
                assertEquals(what + ": red term " + hit, RED, hit.charColor());
                assertEquals(what + ": bold term " + hit, ULTRABOLD, hit.charWeight(), 0.01f);
                assertEquals(what + ": underlined term " + hit, BOLD_UNDERLINE, hit.charUnderline());
                break;
        }
    }

    /** The text of the label of SWTBot id {@code id} under {@code root}, or {@code null}. UI thread. */
    private static String labelText(Control root, String id) {
        if (root == null) {
            return null;
        }
        if (root instanceof Label label && id.equals(label.getData(AbstractViewerPart.SWTBOT_KEY))) {
            return label.getText();
        }
        if (root instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                String text = labelText(child, id);
                if (text != null) {
                    return text;
                }
            }
        }
        return null;
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))); //$NON-NLS-1$
    }

    /**
     * The hits the legacy {@code LibreOfficeViewer.highlightText}
     * ({@code LibreOfficeViewer.java:636-849}) finds in the known content of a
     * document of the synthetic case, in its order — the oracle of the hit
     * legs, computed from the flat ODF sources of {@link OfficeFixtures} (and
     * its CSV), never from the office:
     * <ul>
     * <li>a text: for each term, in the legacy order of the terms, every
     * occurrence in each paragraph (the search of Writer: case-insensitive, not
     * as a whole word, without overlap);</li>
     * <li>a spreadsheet: for each term, for each sheet, every cell whose text has
     * the term, column by column (the legacy loops walked the ranges the search
     * of each sheet found, which searches by columns);</li>
     * <li>a presentation: for each term, each slide whose text has the term,
     * once.</li>
     * </ul>
     */
    static final class LegacyHits {

        private static final String TEXT_NS = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"; //$NON-NLS-1$
        private static final String TABLE_NS = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"; //$NON-NLS-1$
        private static final String DRAW_NS = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"; //$NON-NLS-1$

        /** A hit of the oracle. */
        record Hit(String term, OfficePlace place) {
        }

        /** A sheet: its name ({@code null} when the office names it, as a CSV) and its rows of cell texts. */
        record Sheet(String name, List<List<String>> rows) {
        }

        private LegacyHits() {
        }

        /** The places of the hits of document {@code name} for {@code terms} (in the legacy order). */
        static List<OfficePlace> of(String name, List<String> terms) throws Exception {
            return hits(name, terms).stream().map(Hit::place).toList();
        }

        /** The term of hit {@code index}. */
        static String termOf(String name, List<String> terms, int index) throws Exception {
            return hits(name, terms).get(index).term();
        }

        static List<Hit> hits(String name, List<String> terms) throws Exception {
            switch (name) {
                case OfficeFixtures.TEXT_DOCX:
                    return text(paragraphs(OfficeFixtures.fodt()), terms);
                case OfficeFixtures.SHEETS_XLSX:
                case OfficeFixtures.SHEETS_ODS:
                    return sheets(sheets(OfficeFixtures.fods()), terms);
                case OfficeFixtures.TABLE_CSV:
                    return sheets(List.of(csv(OfficeFixtures.CSV)), terms);
                case OfficeFixtures.SLIDES_PPTX:
                case OfficeFixtures.SLIDES_PPS:
                case OfficeFixtures.SLIDES_PPSX:
                    return slides(slides(OfficeFixtures.fodp()), terms);
                default:
                    return List.of();
            }
        }

        static List<Hit> text(List<String> paragraphs, List<String> terms) {
            List<Hit> hits = new ArrayList<>();
            for (String term : terms) {
                for (String paragraph : paragraphs) {
                    String folded = paragraph.toLowerCase(Locale.ROOT);
                    for (int at = folded.indexOf(term); at >= 0; at = folded.indexOf(term, at + term.length())) {
                        hits.add(new Hit(term, OfficePlace.text(paragraph, at)));
                    }
                }
            }
            return hits;
        }

        static List<Hit> sheets(List<Sheet> sheets, List<String> terms) {
            List<Hit> hits = new ArrayList<>();
            for (String term : terms) {
                for (int index = 0; index < sheets.size(); index++) {
                    Sheet sheet = sheets.get(index);
                    int columns = sheet.rows().stream().mapToInt(List::size).max().orElse(0);
                    for (int column = 0; column < columns; column++) {
                        for (int row = 0; row < sheet.rows().size(); row++) {
                            List<String> cells = sheet.rows().get(row);
                            String cell = column < cells.size() ? cells.get(column) : ""; //$NON-NLS-1$
                            if (cell.toLowerCase(Locale.ROOT).contains(term)) {
                                hits.add(new Hit(term, OfficePlace.cell(index, sheet.name(), row, column)));
                            }
                        }
                    }
                }
            }
            return hits;
        }

        static List<Hit> slides(List<String> slides, List<String> terms) {
            List<Hit> hits = new ArrayList<>();
            for (String term : terms) {
                for (int slide = 0; slide < slides.size(); slide++) {
                    if (slides.get(slide).toLowerCase(Locale.ROOT).contains(term)) {
                        hits.add(new Hit(term, OfficePlace.slide(slide)));
                    }
                }
            }
            return hits;
        }

        static List<String> paragraphs(String fodt) throws Exception {
            NodeList nodes = parse(fodt).getElementsByTagNameNS(TEXT_NS, "p"); //$NON-NLS-1$
            List<String> paragraphs = new ArrayList<>();
            for (int i = 0; i < nodes.getLength(); i++) {
                paragraphs.add(nodes.item(i).getTextContent());
            }
            return paragraphs;
        }

        static List<Sheet> sheets(String fods) throws Exception {
            NodeList tables = parse(fods).getElementsByTagNameNS(TABLE_NS, "table"); //$NON-NLS-1$
            List<Sheet> sheets = new ArrayList<>();
            for (int t = 0; t < tables.getLength(); t++) {
                Element table = (Element) tables.item(t);
                NodeList rowNodes = table.getElementsByTagNameNS(TABLE_NS, "table-row"); //$NON-NLS-1$
                List<List<String>> rows = new ArrayList<>();
                for (int r = 0; r < rowNodes.getLength(); r++) {
                    NodeList cellNodes = ((Element) rowNodes.item(r)).getElementsByTagNameNS(TABLE_NS, "table-cell"); //$NON-NLS-1$
                    List<String> cells = new ArrayList<>();
                    for (int c = 0; c < cellNodes.getLength(); c++) {
                        cells.add(cellNodes.item(c).getTextContent());
                    }
                    rows.add(cells);
                }
                sheets.add(new Sheet(table.getAttributeNS(TABLE_NS, "name"), rows)); //$NON-NLS-1$
            }
            return sheets;
        }

        static Sheet csv(String csv) {
            List<List<String>> rows = new ArrayList<>();
            for (String line : csv.split("\r?\n")) { //$NON-NLS-1$
                if (!line.isEmpty()) {
                    rows.add(List.of(line.split(",", -1))); //$NON-NLS-1$
                }
            }
            return new Sheet(null, rows);
        }

        static List<String> slides(String fodp) throws Exception {
            NodeList pages = parse(fodp).getElementsByTagNameNS(DRAW_NS, "page"); //$NON-NLS-1$
            List<String> slides = new ArrayList<>();
            for (int i = 0; i < pages.getLength(); i++) {
                slides.add(pages.item(i).getTextContent());
            }
            return slides;
        }

        private static Element parse(String xml) throws Exception {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); //$NON-NLS-1$
            return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
        }
    }

    // ------------------------------------------------------------------
    // helpers of step 4/4

    /** The type of the attachments of the probe of the referenced file viewer. */
    private static final String ATTACHMENT = "message/x-whatsapp-attachment"; //$NON-NLS-1$

    /** The viewer of class {@code type} the Preview registered. */
    private static <T extends ContentViewer> T viewerOf(PreviewViewerPart preview, Class<T> type) {
        AtomicReference<T> found = new AtomicReference<>();
        waitFor("the Preview registers its " + type.getSimpleName(), () -> {
            found.set(ui(() -> preview.multiViewer().viewers().stream().filter(type::isInstance).map(type::cast)
                    .findFirst().orElse(null)));
            return found.get() != null;
        }, START_TIMEOUT_MS);
        return found.get();
    }

    /** Selects {@code id} as the results table does and waits until {@code viewer} of the Preview shows it. */
    private static void selectAndWaitShownBy(PreviewViewerPart preview, ContentViewer viewer, ItemId id) {
        select(id);
        waitFor(viewer.id() + " shows " + id, () -> ui(() -> {
            ViewerInput input = preview.multiViewer().shownInput();
            return input != null && id.equals(input.itemId()) && preview.multiViewer().currentViewer() == viewer;
        }), LOAD_TIMEOUT_MS);
    }

    /** Waits until {@code viewer} of the probe showed {@code input}. */
    private static void waitShownBy(Probe probe, ViewerInput input, ContentViewer viewer) {
        waitFor(viewer.id() + " shows " + input.name(),
                () -> probe.shown.get() == input.stamp() && probe.shownBy.get() == viewer, LOAD_TIMEOUT_MS);
    }

    /** The media type of an item of the open case, or {@code null}. */
    private static String mediaTypeOf(ItemId id) {
        IItem item = service(ItemAccessService.class).resolve(id);
        return item == null || item.getMediaType() == null ? null : item.getMediaType().toString();
    }

    /** The items of the open case of the exact type {@code type} (subitems and empty items included), at most {@code max}. */
    private static List<ItemId> itemsOfExactType(String type, int max) throws IOException {
        IPEDMultiSource source = sessionManager().getSession().getSource();
        IPEDSearcher searcher = new IPEDSearcher(source,
                SortedDocValuesField.newSlowExactQuery(BasicProps.CONTENTTYPE, new BytesRef(type)));
        searcher.setRewritequery(false);
        MultiSearchResult result = searcher.multiSearch();
        List<ItemId> found = new ArrayList<>();
        for (int i = 0; i < result.getLength() && found.size() < max; i++) {
            IItemId engineId = result.getItem(i);
            found.add(new ItemId(engineId.getSourceId(), engineId.getId()));
        }
        return found;
    }

    /** An attachment of the probe: an item of {@link #ATTACHMENT} with a {@code LINKED_ITEMS} and a {@code UFED_FILE_ID}, either may be null. */
    private static ViewerInput attachmentInput(String linkedItems, String ufedFileId) {
        TrackedItem attachment = new TrackedItem("attachment " + linkedItems + " " + ufedFileId, ATTACHMENT); //$NON-NLS-1$ //$NON-NLS-2$
        if (linkedItems != null) {
            attachment.getMetadata().set(ExtraProperties.LINKED_ITEMS, linkedItems);
        }
        if (ufedFileId != null) {
            attachment.getMetadata().set(ExtraProperties.UFED_FILE_ID, ufedFileId);
        }
        return new ViewerInput(PROBE_STAMPS.incrementAndGet(), null, attachment, attachment, attachment, ATTACHMENT,
                ATTACHMENT, Set.of(), null, null, null, attachment.getName());
    }

    /** Writes a PNG of {@code width} x {@code height} pixels with SWT (no AWT). */
    private static void writePng(Path file, int width, int height) {
        ImageData data = new ImageData(width, height, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                data.setPixel(x, y, ((x * 4) << 16) | ((y * 5) << 8) | 0x80);
            }
        }
        ImageLoader loader = new ImageLoader();
        loader.data = new ImageData[] { data };
        loader.save(file.toString(), SWT.IMAGE_PNG);
    }

    /** An item of the engine that records its release. */
    private static final class TrackedItem extends Item {
        volatile boolean disposed;

        TrackedItem(String name, String type) {
            setName(name);
            setMediaType(MediaType.parse(type));
        }

        @Override
        public void dispose() {
            disposed = true;
            super.dispose();
        }
    }

    // ------------------------------------------------------------------
    // the probe multi-viewer of the legs j_, k_ and o_

    /** A multi-viewer with one viewer (or, since step 4/4, several) in a shell of the test. */
    private static final class Probe implements AutoCloseable {

        final Shell shell;
        /** The stamp of the last input shown by the watched viewer (any viewer of a probe of several). */
        final AtomicLong shown = new AtomicLong(-1);
        /** The viewer that showed the last input of a probe of several. */
        final AtomicReference<ContentViewer> shownBy = new AtomicReference<>();
        private final SwtMultiViewer viewers;
        private final AtomicLong current = new AtomicLong(-1);

        Probe(String title, ContentViewer viewer) {
            this(title, viewer, Map.of());
        }

        /** A probe whose host gives {@code services} to the viewer (the case session of the degraded viewer). */
        Probe(String title, ContentViewer viewer, Map<? extends Class<?>, ?> services) {
            this(title, List.of(viewer), viewer, services);
        }

        /**
         * A probe of several viewers, registered in that order (step 4/4: the
         * referenced file viewer and the viewers it redirects to); it records
         * every input shown by a viewer and the viewer.
         */
        Probe(String title, List<ContentViewer> list, Map<? extends Class<?>, ?> services) {
            this(title, list, null, services);
        }

        private Probe(String title, List<ContentViewer> list, ContentViewer viewer, Map<? extends Class<?>, ?> services) {
            Shell[] made = new Shell[1];
            SwtMultiViewer[] multi = new SwtMultiViewer[1];
            ui(() -> {
                Display display = Display.getDefault();
                made[0] = new Shell(display, SWT.SHELL_TRIM);
                made[0].setText(title);
                made[0].setLayout(new FillLayout());
                made[0].setSize(900, 700);
                made[0].setLocation(60, 60);
                multi[0] = new SwtMultiViewer(made[0], new ProbeHost(display, services), new SwtMultiViewer.Owner() {
                    @Override
                    public boolean isCurrent(ViewerInput input) {
                        return input.stamp() == current.get();
                    }

                    @Override
                    public void shown(ViewerInput input, ContentViewer contentViewer) {
                        if (viewer == null ? contentViewer != null : contentViewer == viewer) {
                            shownBy.set(contentViewer);
                            shown.set(input.stamp());
                        }
                    }
                }, SwtMultiViewer.ContentRole.PREVIEW);
                for (ContentViewer each : list) {
                    multi[0].addViewer(each);
                }
                made[0].open();
                return null;
            });
            shell = made[0];
            viewers = multi[0];
        }

        /** Loads {@code file} as content of {@code type} (no case item). */
        ViewerInput show(Path file, String type) {
            long stamp = PROBE_STAMPS.incrementAndGet();
            return show(new ViewerInput(stamp, null, null, null, new FileContentSource(file.toFile()), type, type,
                    Set.of(), null, null, null, file.getFileName().toString()));
        }

        /** The multi-viewer of the probe. */
        SwtMultiViewer multiViewer() {
            return viewers;
        }

        /** Loads {@code input}. */
        ViewerInput show(ViewerInput input) {
            ui(() -> {
                current.set(input.stamp());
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

    /**
     * The viewer part of the leg {@code t_}: the image and the referenced file
     * viewers, as the Preview registers them before the lookup of the office
     * ends, and the viewers that arrive later, as the Preview registers its
     * Office slot.
     */
    private static final class LateSlotPart extends AbstractViewerPart {

        private final List<ContentViewer> first;

        LateSlotPart(List<ContentViewer> first) {
            this.first = first;
        }

        @Override
        protected void registerViewers(SwtMultiViewer multiViewer) {
            first.forEach(multiViewer::addViewer);
        }

        @Override
        protected SwtMultiViewer.ContentRole contentRole() {
            return SwtMultiViewer.ContentRole.PREVIEW;
        }

        /** {@code PreviewViewerPart.registerOfficeSlot}. */
        void arrive(ContentViewer viewer) {
            multiViewer().addViewer(viewer);
            viewerAdded(viewer);
        }
    }

    /**
     * A {@link LateSlotPart} in a shell of the test, over a context, a window
     * element and a load coordinator of its own (the parts of the workbench get
     * none of its inputs); whether it is the visible tab is the test's.
     */
    private static final class LatePart implements AutoCloseable {

        final ImageContentViewer image = new ImageContentViewer();
        final ReferencedContentViewer reference;
        /** The action of the Preview for a reference that cannot be shown: how many times it ran. */
        final AtomicInteger notShown = new AtomicInteger();
        final LateSlotPart part;
        private final Shell shell;
        private final IEclipseContext context;
        private final MPart element;
        private final List<IPartListener> listeners = new CopyOnWriteArrayList<>();

        LatePart(String title, ReferenceResolver.Searcher searcher) {
            reference = new ReferencedContentViewer(searcher, notShown::incrementAndGet);
            part = new LateSlotPart(List.of(image, reference));
            EPartService parts = (EPartService) Proxy.newProxyInstance(OfficeViewerTest.class.getClassLoader(),
                    new Class<?>[] { EPartService.class }, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "isPartVisible": //$NON-NLS-1$
                                return true;
                            case "addPartListener": //$NON-NLS-1$
                                listeners.add((IPartListener) args[0]);
                                return null;
                            case "removePartListener": //$NON-NLS-1$
                                listeners.remove(args[0]);
                                return null;
                            default:
                                throw new UnsupportedOperationException(method.toString());
                        }
                    });
            IEclipseContext parent = mainWindow().getContext();
            Shell[] made = new Shell[1];
            MPart[] model = new MPart[1];
            context = ui(() -> {
                IEclipseContext child = parent.createChild(title);
                child.set(UiEventTopics.SELECTION_KEY, null);
                made[0] = new Shell(Display.getDefault(), SWT.SHELL_TRIM);
                made[0].setText(title);
                made[0].setLayout(new FillLayout());
                made[0].setSize(900, 700);
                made[0].setLocation(60, 60);
                MWindow window = MBasicFactory.INSTANCE.createWindow();
                window.setContext(child);
                model[0] = MBasicFactory.INSTANCE.createPart();
                model[0].setElementId("iped.rcp.tests.lateslot"); //$NON-NLS-1$
                child.set(MWindow.class, window);
                child.set(MPart.class, model[0]);
                child.set(EPartService.class, parts);
                child.set(Composite.class, new Composite(made[0], SWT.NONE));
                made[0].open();
                ContextInjectionFactory.inject(part, child);
                return child;
            });
            shell = made[0];
            element = model[0];
        }

        /** Gives the part an attachment that references {@code query}; the stamp of the input. */
        long show(String query) {
            return ui(() -> part.coordinator().showContent("attachment of " + query, //$NON-NLS-1$
                    attachmentInput(query, null).stream(), ATTACHMENT));
        }

        /** A viewer registered now; what the part shows right after it, {@code null} while it loads. */
        ContentViewer arrive(ContentViewer viewer) {
            return ui(() -> {
                part.arrive(viewer);
                return part.multiViewer().currentViewer();
            });
        }

        /** The part is, or is no longer, the visible tab of its stack. */
        void visible(boolean visible) {
            ui(() -> {
                for (IPartListener listener : listeners) {
                    if (visible) {
                        listener.partVisible(element);
                    } else {
                        listener.partHidden(element);
                    }
                }
                return null;
            });
        }

        /** The viewer that shows the input of {@code stamp}, or {@code null}. */
        ContentViewer shownBy(long stamp) {
            return ui(() -> {
                ViewerInput input = part.multiViewer().shownInput();
                return input == null || input.stamp() != stamp ? null : part.multiViewer().currentViewer();
            });
        }

        @Override
        public void close() {
            ui(() -> {
                ViewerLoadCoordinator coordinator = part.coordinator();
                ContextInjectionFactory.uninject(part, context);
                if (coordinator != null) {
                    ContextInjectionFactory.uninject(coordinator, context);
                }
                context.dispose();
                shell.dispose();
                return null;
            });
        }
    }

    /** Host of the probe multi-viewer: the display, the services given, no chrome. */
    private record ProbeHost(Display display, Map<? extends Class<?>, ?> services) implements ViewerHost {
        @Override
        public Display getDisplay() {
            return display;
        }

        @Override
        public <T> T getService(Class<T> type) {
            Object service = services.get(type);
            return type.isInstance(service) ? type.cast(service) : null;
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
