package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.util.BytesRef;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotLabel;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotToolbarButton;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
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
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.specialized.parts.MapPart;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.cad.CadContentViewer;
import iped.rcp.viewers.html.AudioContentViewer;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.html.LinkContentViewer;
import iped.rcp.viewers.mail.AbstractMailViewer;
import iped.rcp.viewers.mail.EmailContentViewer;
import iped.rcp.viewers.office.OfficeContentViewer;
import iped.rcp.viewers.office.OfficeInstallation;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pdf.PdfJsContentViewer;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.reference.ReferencedContentViewer;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerInput;
import iped.utils.LocalizedFormat;

/**
 * Task T142 (inventory VW-09, VW-14 and VW-38; FR-011/FR-012/FR-031): the
 * stack of the viewers of the Preview, without the legacy bridge, on the items
 * of processed cases, through the whole pipeline (the selection of the results
 * table, the coordinator, the view type, the election of the multi-viewer, the
 * redirection of a reference and the show), in the workbench under test.
 *
 * <ul>
 * <li>{@code a_}: one item of every MIME family the copy of the case has
 * ({@code -Dcase.dir}; a family the copy does not have is logged): the viewer
 * on top of the multi-viewer of the Preview is the one the legacy elects for
 * its view type;</li>
 * <li>{@code b_}: the same on the shared synthetic case ({@link OfficeFixtures},
 * processed by the release of {@code -Diped.install.dir}), which has one item
 * of every family: images, TIFF, CAD (a DWG), HTML, e-mail, Outlook message,
 * the chats of WhatsApp, Telegram and Skype, PDF, audio, a referenced file the
 * case does not have (an entry of an eMule list) and a plain text no viewer
 * takes, each also with the legacy viewer of its family written out;</li>
 * <li>{@code c_}: with LibreOffice ({@code -DlibreOfficePath}; without it the
 * leg is skipped by assumption), the Office documents of the synthetic case —
 * text, spreadsheets, presentations, CSV, dBase and the DXF, which the Office
 * viewer takes over the image viewer — are shown and loaded by the Office
 * viewer;</li>
 * <li>{@code d_}: with search terms, the viewers of the HTML family — an HTML
 * page, the chats, an e-mail, an Outlook message and the audio card — highlight
 * the hits of the legacy highlight ({@code ipedHit-*}: count and texts of the
 * legacy {@code HtmlViewer.highlightNode} over the document the engine built),
 * the previous/next buttons of the Preview move through them without wrapping,
 * and the in-viewer search of the Preview finds the legacy count with its
 * "N/M" and wraps (the audio card has no in-viewer search, as the legacy) —
 * VW-38;</li>
 * <li>{@code e_}: the parts with a {@code Browser} — the Preview, with its HTML
 * and PDF viewers, and the map — render again after they are closed and
 * reopened, in either order, and a part hidden behind another tab keeps its
 * page (VW-14; the render is read in a {@code PrintWindow} capture of the
 * window, Windows only).</li>
 * </ul>
 *
 * <p>
 * The oracle of the election: the legacy order of the content viewers of the
 * Preview ({@code ViewerController.java:105-137}: image, CAD, HTML, e-mail,
 * MSG, chats and previews with links, PDF, TIFF, audio and the referenced file
 * viewer; the Office viewer last, only when the office was found), the last of
 * which that takes the view type or one of its parent types wins
 * ({@code MultiViewer.java:88-96}, {@code AbstractViewer.isSupportedType(type, true)}),
 * with the type rules of the legacy viewers: those of the SWT viewers, which
 * the parity module compares with the legacy {@code isSupportedType}
 * ({@code CadViewerRulesTest}, {@code HtmlContentViewerRulesTest},
 * {@code MailHtmlGoldenTest}, {@code LinkAndAudioViewerRulesTest},
 * {@code ReferenceResolverParityTest}, {@code OfficeTypesParityTest}), and, for
 * the image, PDF and TIFF viewers, the legacy rules themselves, checked here
 * on every view type of the legs. A referenced item the case has is shown by
 * the viewer elected for its content (the redirection of the multi-viewer, as
 * the legacy {@code ReferencedFileViewer} loaded it in its {@code MultiViewer});
 * one the case does not have stays on the referenced file viewer, with its
 * label. The registration order of the Preview is checked apart
 * ({@code ViewerPipelineTest.thePreviewRegistersTheViewersInTheLegacyOrder}).
 *
 * <p>
 * Every leg checks that no thread of the AWT or JavaFX toolkits starts while it
 * runs. The class opens the synthetic case through the session service and
 * opens the copy of the case again at the end, with its bookmark files put
 * back ({@link CaseBookmarkFiles}). Linux leg (WebKitGTK, no JavaFX
 * Application Thread): task T154. Test code is outside FR-031 (research R17).
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class ViewerStackTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ViewerStackTest.class);

    private static final long LOAD_TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final long STEP_TIMEOUT_MS = 10_000;

    /** The largest item of a family leg (bytes). */
    private static final long MAX_BYTES = 20_000_000L;

    /** The largest DOCX of the copy (bytes), as {@code OfficeViewerTest} takes it. */
    private static final long MAX_COPY_DOCX_BYTES = 5_000_000L;

    /** The most steps a walk through the hits takes; a longer one stops there. */
    private static final int MAX_STEPS = 15;

    private static final String PREVIEW_PART_ID = HtmlViewerTest.PREVIEW_PART_ID;
    private static final String RESULTS_PART_ID = HtmlViewerTest.RESULTS_PART_ID;
    private static final String RELATED_PART_ID = HtmlViewerTest.RELATED_PART_ID;

    /** The viewer ids of the legacy order of the Preview ({@code ViewerController.java:105-137}), the office last. */
    static final List<String> LEGACY_ORDER = List.of("image", CadContentViewer.ID, "html", "email", "msg", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            "htmllink", "pdf", "tiff", "audio", ReferencedContentViewer.ID, OfficeContentViewer.ID); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

    /** The types of the chats of the synthetic case (the parsers of its databases). */
    private static final List<String> CHAT_TYPES = List.of("application/x-whatsapp-chat", //$NON-NLS-1$
            "application/x-telegram-chat", "application/x-skype-conversation"); //$NON-NLS-1$ //$NON-NLS-2$

    /** The audio types the copy is searched for. */
    private static final List<String> AUDIO_TYPES = List.of("audio/mpeg", "audio/vnd.wave", "audio/x-wav", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "audio/ogg", "audio/mp4", "audio/x-m4a", "audio/aac", "audio/amr", "audio/opus", "audio/x-ms-wma", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$
            "audio/3gpp"); //$NON-NLS-1$

    /** The toolkit threads of the T145 probe ({@code OfficeViewerTest.TOOLKIT_THREADS}). */
    private static final List<String> TOOLKIT_THREADS = List.of("AWT-EventQueue", "AWT-Shutdown", "AWT-Windows", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            "AWT-XAWT", "AWT-AppKit", "TimerQueue", "JavaFX Application Thread", "QuantumRenderer", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            "InvokeLaterDispatcher"); //$NON-NLS-1$

    /** Words a term of the hit legs is never taken from (frequent words of the generated pages). */
    private static final Set<String> NOT_TERMS = Set.of("about", "blank", "class", "title", "javascript"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$

    private static final boolean WINDOWS = "win32".equals(SWT.getPlatform()); //$NON-NLS-1$

    /** {@code PrintWindow} flag that renders the DirectComposition content of the window (Windows 8.1+). */
    private static final int PW_RENDERFULLCONTENT = 2;

    private static OfficeInstallation office;
    private static List<Path> referenceCase;
    private static CaseBookmarkFiles referenceFiles;
    private static boolean referenceClosed;
    private static boolean syntheticOpen;

    private final SWTBot bot = MainWindow.bot();
    private PreviewViewerPart preview;
    private ViewerLoadCoordinator coordinator;
    private Set<String> toolkitBefore;

    @BeforeClass
    public static void findTheCase() throws Exception {
        MainWindow.bot();
        ICaseSessionManager sessions = sessionManager();
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        referenceCase = sessions.getCasePaths();
        // only the office of the legs: OfficeInstallation.find() without the property would read
        // (or extract into) the folder of the home
        String explicit = System.getProperty(OfficeInstallation.PATH_PROP);
        office = explicit == null || explicit.isBlank() ? null : OfficeInstallation.find().orElse(null);
        LOGGER.info("T142: the office of the legs is {}", office == null ? "none" : office.launcher()); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** The other UI tests of this workbench expect the copy of the case open. */
    @AfterClass
    public static void openTheReferenceCaseAgain() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        try {
            restoreTheParts();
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

    @Before
    public void showThePreview() {
        toolkitBefore = toolkitThreads();
        usePreview();
    }

    @After
    public void restoreTheWorkbench() {
        restoreTheParts();
    }

    // ------------------------------------------------------------------
    // a_: the families of the copy

    @Test
    public void a_eachFamilyOfTheCaseCopyIsShownByTheViewerTheLegacyElects() throws Exception {
        assumeTrue("the copy of the case is not the open case", !syntheticOpen);
        Map<String, List<String>> families = families();
        if (office != null && officeSlotIsTheViewer()) {
            // the DOCX of the copy the Office legs load (OfficeViewerTest a_), not any Office document of it
            families.put("Office (DOCX)", List.of(OfficeFixtures.DOCX)); //$NON-NLS-1$
        }
        List<String> report = new ArrayList<>();
        List<String> absent = new ArrayList<>();
        for (Map.Entry<String, List<String>> family : families.entrySet()) {
            boolean docx = family.getValue().equals(List.of(OfficeFixtures.DOCX));
            List<ItemId> items = itemsOfTypes(family.getValue(), docx ? MAX_COPY_DOCX_BYTES : MAX_BYTES,
                    requiresContent(family.getKey()), 1);
            if (items.isEmpty()) {
                absent.add(family.getKey());
                continue;
            }
            report.add(family.getKey() + ": " + showAndCheck(family.getKey(), items.get(0)));
        }
        LOGGER.info("T142 families of the case copy: {}; absent from the copy: {}", report, absent); //$NON-NLS-1$
        assertTrue("the copy of the case has items of several families: " + report + ", absent " + absent,
                report.size() >= 3);
        assertNoToolkitThreadStarted();
    }

    // ------------------------------------------------------------------
    // b_: every family, on the synthetic case

    @Test
    public void b_everyFamilyOfTheSyntheticCaseIsShownByTheViewerTheLegacyElects() throws Exception {
        openTheSyntheticCase();
        Map<String, ItemId> items = syntheticItems();
        // the family, the item and the legacy viewer of the family written out (null: no viewer)
        List<Object[]> legs = new ArrayList<>();
        legs.add(new Object[] { "image (PNG)", named(items, OfficeFixtures.IMAGE_PNG), "image" }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "image (JPEG)", named(items, OfficeFixtures.IMAGE_JPEG), "image" }); //$NON-NLS-1$ //$NON-NLS-2$
        // an animated GIF: its view is the JPEG mosaic of its frames the processing makes (VideoThumbTask), which
        // types the view, as the legacy updateViewType
        legs.add(new Object[] { "image (GIF)", named(items, OfficeFixtures.IMAGE_GIF), "image" }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "TIFF", named(items, OfficeFixtures.IMAGE_TIFF), "tiff" }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "CAD (DWG)", named(items, OfficeFixtures.CAD_DWG), CadContentViewer.ID }); //$NON-NLS-1$
        legs.add(new Object[] { "HTML", named(items, OfficeFixtures.HTML_PAGE), "html" }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "e-mail", named(items, OfficeFixtures.MAIL_EML), "email" }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "Outlook message", named(items, OfficeFixtures.OUTLOOK_MSG), "msg" }); //$NON-NLS-1$ //$NON-NLS-2$
        for (String chat : CHAT_TYPES) {
            legs.add(new Object[] { "chat " + chat, firstOfType(chat, true), "htmllink" }); //$NON-NLS-1$ //$NON-NLS-2$
        }
        legs.add(new Object[] { "PDF", named(items, OfficeFixtures.DOCUMENT_PDF), "pdf" }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "audio", named(items, OfficeFixtures.AUDIO_WAV), "audio" }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "referenced file not in the case", firstOfType(OfficeFixtures.KNOWN_MET_ENTRY, false), //$NON-NLS-1$
                ReferencedContentViewer.ID });
        legs.add(new Object[] { "plain text", named(items, OfficeFixtures.PLAIN_TEXT), null }); //$NON-NLS-1$
        List<String> report = new ArrayList<>();
        for (Object[] leg : legs) {
            String family = (String) leg[0];
            Shown shown = showAndCheck(family, (ItemId) leg[1]);
            assertEquals(family + ": the viewer of the legacy for the family (" + shown + ")", leg[2], shown.viewer());
            assertEquals(family + ": not redirected", null, shown.redirectedTo());
            report.add(family + ": " + shown);
        }
        LOGGER.info("T142 families of the synthetic case: {}", report); //$NON-NLS-1$
        assertNoToolkitThreadStarted();
    }

    // ------------------------------------------------------------------
    // c_: the Office families

    @Test
    public void c_theOfficeDocumentsAreShownAndLoadedByTheOfficeViewer() throws Exception {
        assumeTrue("set -D" + OfficeInstallation.PATH_PROP + "=<extracted office> for the Office families (the"
                + " harness extracts the tools/libreoffice.zip of -Diped.install.dir)", office != null);
        openTheSyntheticCase();
        OfficeContentViewer viewer = officeViewer();
        Map<String, ItemId> items = syntheticItems();
        List<String> report = new ArrayList<>();
        for (String name : List.of(OfficeFixtures.TEXT_DOCX, OfficeFixtures.MOCK_DOCX, OfficeFixtures.SHEETS_XLSX,
                OfficeFixtures.SHEETS_ODS, OfficeFixtures.SLIDES_PPTX, OfficeFixtures.SLIDES_PPS,
                OfficeFixtures.SLIDES_PPSX, OfficeFixtures.TABLE_CSV, OfficeFixtures.TABLE_DBF,
                OfficeFixtures.DRAWING_DXF)) {
            int loads = viewer.loads();
            Shown shown = showAndCheck("Office " + name, named(items, name)); //$NON-NLS-1$
            assertEquals(name + ": the Office viewer of the legacy (" + shown + ")", OfficeContentViewer.ID,
                    shown.viewer());
            long stamp = ui(() -> preview.multiViewer().shownInput().stamp());
            waitFor(name + ": the office loads the document", () -> viewer.loads() > loads
                    && viewer.lastLoad() != null && viewer.lastLoad().document().stamp() == stamp, LOAD_TIMEOUT_MS);
            report.add(shown.toString());
        }
        LOGGER.info("T142 Office families of the synthetic case: {}", report); //$NON-NLS-1$
        assertNoToolkitThreadStarted();
    }

    // ------------------------------------------------------------------
    // d_: the hits of the HTML family (VW-38)

    @Test
    public void d_theHtmlFamilyHighlightsTheLegacyHitsAndNavigatesThem() throws Exception {
        openTheSyntheticCase();
        Map<String, ItemId> items = syntheticItems();
        // the item, its viewer and the term of the query (null: a word of its page)
        List<Object[]> legs = new ArrayList<>();
        legs.add(new Object[] { "HTML", named(items, OfficeFixtures.HTML_PAGE), "html", OfficeFixtures.TERM_HTML }); //$NON-NLS-1$ //$NON-NLS-2$
        for (String chat : CHAT_TYPES) {
            legs.add(new Object[] { "chat " + chat, firstOfType(chat, true), "htmllink", null }); //$NON-NLS-1$ //$NON-NLS-2$
        }
        legs.add(new Object[] { "e-mail", named(items, OfficeFixtures.MAIL_EML), "email", null }); //$NON-NLS-1$ //$NON-NLS-2$
        legs.add(new Object[] { "Outlook message", named(items, OfficeFixtures.OUTLOOK_MSG), "msg", null }); //$NON-NLS-1$ //$NON-NLS-2$
        // the card of an audio without transcription: its type, "(wav)", is the text the term finds
        legs.add(new Object[] { "audio card", named(items, OfficeFixtures.AUDIO_WAV), "audio", "wav" }); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        List<String> report = new ArrayList<>();
        try {
            for (Object[] leg : legs) {
                String label = (String) leg[0];
                ItemId item = (ItemId) leg[1];
                String term = (String) leg[3];
                if (term == null) {
                    term = termOfThePage(label, item);
                }
                report.add(label + " '" + term + "': " + checkHits(label, item, (String) leg[2], term)); //$NON-NLS-1$ //$NON-NLS-2$
            }
        } finally {
            select(null);
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", LOAD_TIMEOUT_MS); //$NON-NLS-1$
        }
        LOGGER.info("T142 hits of the HTML family, as the legacy highlight: {}", report); //$NON-NLS-1$
        assertNoToolkitThreadStarted();
    }

    // ------------------------------------------------------------------
    // e_: the parts with a Browser (VW-14)

    @Test
    public void e_thePartsWithABrowserRenderAfterTheyAreClosedAndReopenedInAnyOrder() throws Exception {
        assumeTrue("the render is read in a PrintWindow capture, a Windows API (Linux: task T154)", WINDOWS);
        openTheSyntheticCase();
        Map<String, ItemId> items = syntheticItems();
        ItemId page = named(items, OfficeFixtures.HTML_PAGE);
        ItemId pdf = named(items, OfficeFixtures.DOCUMENT_PDF);
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, "", LOAD_TIMEOUT_MS); //$NON-NLS-1$

        Browser previewBrowser = assertPreviewRenders(page, pdf, "first shown"); //$NON-NLS-1$
        MapPart map = assertMapRenders("first shown"); //$NON-NLS-1$

        // the Preview closed first, the map then; the map reopened first, the Preview then
        Object previewBefore = preview;
        render(PREVIEW_PART_ID, false);
        render(MapPart.PART_ID, false);
        assertTrue("the Browser of the closed Preview is disposed", ui(previewBrowser::isDisposed));
        render(MapPart.PART_ID, true);
        MapPart reopenedMap = assertMapRenders("reopened before the Preview"); //$NON-NLS-1$
        assertNotSame("the map is made again", map, reopenedMap);
        render(PREVIEW_PART_ID, true);
        Browser reopened = assertPreviewRenders(page, pdf, "reopened after the map"); //$NON-NLS-1$
        assertNotSame("the Preview is made again", previewBefore, preview);

        // the map closed first, the Preview then; the Preview reopened first, the map then
        previewBefore = preview;
        render(MapPart.PART_ID, false);
        render(PREVIEW_PART_ID, false);
        assertTrue("the Browser of the closed Preview is disposed", ui(reopened::isDisposed));
        render(PREVIEW_PART_ID, true);
        Browser again = assertPreviewRenders(page, pdf, "reopened before the map"); //$NON-NLS-1$
        assertNotSame("the Preview is made again", previewBefore, preview);
        render(MapPart.PART_ID, true);
        MapPart last = assertMapRenders("reopened after the Preview"); //$NON-NLS-1$
        assertNotSame("the map is made again", reopenedMap, last);

        // hidden behind another tab and shown again: the same parts keep their pages
        previewBefore = preview;
        showPart(RESULTS_PART_ID);
        assertSame("the map shown again is the same part", last, assertMapRenders("shown again")); //$NON-NLS-1$
        Browser shownAgain = assertPreviewRenders(page, pdf, "shown again"); //$NON-NLS-1$
        assertSame("the Preview shown again is the same part", previewBefore, preview);
        assertSame("the Preview shown again keeps its Browser", again, shownAgain);
        LOGGER.info("T142 VW-14: the Preview (HTML and PDF) and the map render after closed and reopened in either" //$NON-NLS-1$
                + " order, and after hidden behind another tab"); //$NON-NLS-1$
        assertNoToolkitThreadStarted();
    }

    // ------------------------------------------------------------------
    // the election

    /** What the Preview shows for an item: its type, the type of its view content and the viewer on top. */
    private record Shown(String name, String mediaType, String viewType, String viewer, String redirectedTo) {
        @Override
        public String toString() {
            String types = java.util.Objects.equals(mediaType, viewType) ? viewType
                    : mediaType + ", view " + viewType; //$NON-NLS-1$
            return name + " [" + types + "] -> " + viewer //$NON-NLS-1$ //$NON-NLS-2$
                    + (redirectedTo == null ? "" : " (the content of " + redirectedTo + ")"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
    }

    /**
     * Selects {@code item} as the results table does, with the Preview shown,
     * waits until the Preview shows it, and checks that the viewer on top of
     * its multi-viewer is the one the legacy elects for its view type (for a
     * redirected reference, for the view type of the content it shows).
     */
    private Shown showAndCheck(String family, ItemId item) {
        assertNotNull(family + ": the case has an item of the family", item);
        usePreview();
        select(null);
        select(item);
        AtomicReference<ViewerInput> found = new AtomicReference<>();
        waitFor(family + ": the Preview shows " + item, () -> ui(() -> { //$NON-NLS-1$
            ViewerInput shown = preview.multiViewer().shownInput();
            if (shown != null && item.equals(shown.itemId()) && coordinator.isCurrent(shown)
                    && !coordinator.isPending()) {
                found.set(shown);
                return true;
            }
            return false;
        }), LOAD_TIMEOUT_MS);
        return ui(() -> {
            ViewerInput input = found.get();
            ContentViewer current = preview.multiViewer().currentViewer();
            ViewerInput content = preview.multiViewer().shownContent();
            Map<String, ContentViewer> legacy = legacyStack();
            assertLegacyRules(legacy, input.viewType());
            String expected = legacyElection(legacy, input.viewType());
            String redirectedTo = null;
            if (ReferencedContentViewer.ID.equals(expected) && content != null && content != input) {
                // the reference was found: the legacy viewer loaded its content in the multi-viewer
                redirectedTo = content.name();
                assertLegacyRules(legacy, content.viewType());
                expected = legacyElection(legacy, content.viewType());
            }
            String viewer = current == null ? null : current.id();
            Shown shown = new Shown(input.name(), input.mediaType(), input.viewType(), viewer, redirectedTo);
            assertEquals(family + ": the viewer the legacy elects for " + shown, expected, viewer);
            return shown;
        });
    }

    /**
     * The registered viewers of the Preview that are in the legacy order, by
     * id: the Office slot only when it is the Office viewer (the notice of a
     * missing office, VW-10, and the notice of the extraction are not legacy
     * viewers). UI thread.
     */
    private Map<String, ContentViewer> legacyStack() {
        Map<String, ContentViewer> stack = new LinkedHashMap<>();
        for (ContentViewer viewer : preview.multiViewer().viewers()) {
            if (LEGACY_ORDER.contains(viewer.id())) {
                stack.put(viewer.id(), viewer);
            }
        }
        for (String id : LEGACY_ORDER.subList(0, LEGACY_ORDER.size() - 1)) {
            assertTrue("the Preview registers the legacy viewer " + id + ": " + stack.keySet(), stack.containsKey(id));
        }
        return stack;
    }

    /**
     * The viewer the legacy {@code MultiViewer} elects for {@code type}: the
     * last of the legacy order that takes the type or one of its parent types
     * ({@code MultiViewer.java:88-96}); {@code null} for none.
     */
    static String legacyElection(Map<String, ContentViewer> stack, String type) {
        if (type == null) {
            return null;
        }
        String elected = null;
        for (String id : LEGACY_ORDER) {
            ContentViewer viewer = stack.get(id);
            if (viewer != null && SwtMultiViewer.supports(viewer, type)) {
                elected = id;
            }
        }
        return elected;
    }

    /**
     * The rules of the legacy image, PDF and TIFF viewers, held by the SWT
     * ones for {@code type}: {@code ImageViewer.java:155-157},
     * {@code IcePDFViewer.java:50-52}, {@code TiffViewer.java:64-66}.
     */
    private static void assertLegacyRules(Map<String, ContentViewer> stack, String type) {
        if (type == null) {
            return;
        }
        assertEquals("the rule of the legacy ImageViewer for " + type, type.startsWith("image"), //$NON-NLS-1$
                stack.get("image").supports(type)); //$NON-NLS-1$
        assertEquals("the rule of the legacy IcePDFViewer for " + type, "application/pdf".equals(type), //$NON-NLS-1$
                stack.get("pdf").supports(type)); //$NON-NLS-1$
        assertEquals("the rule of the legacy TiffViewer for " + type, "image/tiff".equals(type), //$NON-NLS-1$
                stack.get("tiff").supports(type)); //$NON-NLS-1$
    }

    /** The families of the copy: their names and the types they are searched by. */
    private static Map<String, List<String>> families() {
        Map<String, List<String>> families = new LinkedHashMap<>();
        families.put("image", List.of("image/jpeg", "image/png", "image/gif", "image/bmp")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        families.put("TIFF", List.of("image/tiff")); //$NON-NLS-1$ //$NON-NLS-2$
        families.put("CAD", sorted(CadContentViewer.TYPES)); //$NON-NLS-1$
        families.put("HTML", sorted(HtmlContentViewer.TYPES)); //$NON-NLS-1$
        families.put("e-mail", sorted(EmailContentViewer.TYPES)); //$NON-NLS-1$
        families.put("Outlook message", List.of("application/vnd.ms-outlook")); //$NON-NLS-1$ //$NON-NLS-2$
        families.put("chats and previews with links", sorted(LinkContentViewer.TYPES)); //$NON-NLS-1$
        families.put("PDF", List.of("application/pdf")); //$NON-NLS-1$ //$NON-NLS-2$
        families.put("audio", AUDIO_TYPES); //$NON-NLS-1$
        families.put("referenced files", sorted(ReferencedContentViewer.TYPES)); //$NON-NLS-1$
        families.put("plain text (no viewer)", List.of("text/plain")); //$NON-NLS-1$ //$NON-NLS-2$
        return families;
    }

    /** Whether the items of a family must have content (the entries of a reference may have none). */
    private static boolean requiresContent(String family) {
        return !"referenced files".equals(family); //$NON-NLS-1$
    }

    private static List<String> sorted(Collection<String> types) {
        return List.copyOf(new TreeSet<>(types));
    }

    // ------------------------------------------------------------------
    // the hits

    /**
     * A term of the page of {@code item} for the query of its hit leg: the
     * most frequent word of 5 to 20 ASCII letters of the text the page shows,
     * among those that occur at most {@value #MAX_STEPS} times (the first in
     * alphabetical order on a tie).
     */
    private String termOfThePage(String label, ItemId item) {
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, "", LOAD_TIMEOUT_MS); //$NON-NLS-1$
        showAndCheck(label, item);
        ViewerInput input = ui(() -> preview.multiViewer().shownInput());
        Browser browser = ui(() -> browserOf(preview.multiViewer().currentViewer()));
        assertNotNull(label + ": the viewer has a web page", browser);
        HtmlViewerTest.waitPage(browser, input.stamp());
        String text = String.valueOf(HtmlViewerTest.eval(browser, "return document.body.innerText;")); //$NON-NLS-1$
        Map<String, Integer> counts = new TreeMap<>();
        for (String token : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) { //$NON-NLS-1$
            if (token.length() >= 5 && token.length() <= 20 && token.chars().allMatch(c -> c >= 'a' && c <= 'z')
                    && !NOT_TERMS.contains(token)) {
                counts.merge(token, 1, Integer::sum);
            }
        }
        String term = null;
        int best = 0;
        for (Map.Entry<String, Integer> count : counts.entrySet()) {
            if (count.getValue() <= MAX_STEPS && count.getValue() > best) {
                term = count.getKey();
                best = count.getValue();
            }
        }
        assertNotNull(label + ": the page shows a word to search: " + text, term);
        return term;
    }

    /**
     * The hit leg of one item of the HTML family: the query of {@code term},
     * the item shown by {@code viewerId}, its hits as the legacy highlight,
     * previous/next of the Preview without wrapping and, where the viewer has
     * it, the in-viewer search with its "N/M", wrapping.
     */
    private String checkHits(String label, ItemId item, String viewerId, String term) throws Exception {
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, term, LOAD_TIMEOUT_MS);
        Shown shown = showAndCheck(label, item);
        assertEquals(label + ": the viewer of the family", viewerId, shown.viewer());
        ViewerInput input = ui(() -> preview.multiViewer().shownInput());
        assertTrue(label + ": the query of '" + term + "' gives highlight terms", input.hasHits());
        ContentViewer viewer = ui(() -> preview.multiViewer().currentViewer());
        Browser browser = ui(() -> browserOf(viewer));
        assertNotNull(label + ": the viewer has a web page", browser);
        HtmlViewerTest.waitPage(browser, input.stamp());
        String document = (String) HtmlViewerTest.eval(browser, HtmlViewerTest.SERIALIZE);
        HtmlViewerTest.Highlight rcp = HtmlViewerTest.rcpHits(browser);
        HtmlViewerTest.Highlight legacy = HtmlViewerTest.LegacyHighlight.of(document, input.highlightTerms());
        assertEquals(label + ": hits of the legacy viewer " + legacy.texts() + ", of the RCP " + rcp.texts(),
                legacy.count(), rcp.count());
        assertEquals(label + ": the texts of the hits", legacy.texts(), rcp.texts());
        int count = rcp.count();
        assertTrue(label + ": the term '" + term + "' is highlighted", count > 0);

        // previous/next of the Preview: one hit at a time, without wrapping (legacy scrollToNextHit)
        SWTBotToolbarButton next = bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.NEXT_HIT));
        SWTBotToolbarButton previous = bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.PREV_HIT));
        waitFor(label + ": previous/next are enabled for the hits of the query", () -> next.isEnabled() //$NON-NLS-1$
                && previous.isEnabled(), STEP_TIMEOUT_MS);
        assertEquals(label + ": the first hit is the current one", 0, current(browser));
        int steps = Math.min(count - 1, MAX_STEPS);
        for (int i = 1; i <= steps; i++) {
            next.click();
            int expected = i;
            waitFor(label + ": next moves to hit " + i, () -> current(browser) == expected, STEP_TIMEOUT_MS); //$NON-NLS-1$
        }
        if (steps == count - 1) {
            next.click();
            Thread.sleep(500);
            assertEquals(label + ": next does not wrap", count - 1, current(browser));
        }
        if (steps > 0) {
            previous.click();
            waitFor(label + ": previous moves back one hit", () -> current(browser) == steps - 1, STEP_TIMEOUT_MS); //$NON-NLS-1$
        } else {
            previous.click();
            Thread.sleep(500);
            assertEquals(label + ": previous does not wrap", 0, current(browser));
        }

        // the in-viewer search of the Preview (the legacy HTML family; not the audio card)
        SWTBotToolbarButton search = bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.SEARCH));
        if (!ui(viewer::supportsSearchInViewer)) {
            assertFalse(label + ": no in-viewer search, as the legacy viewer", search.isEnabled());
            return count + " hits"; //$NON-NLS-1$
        }
        int total = HtmlViewerTest.LegacyHighlight.of(document, Set.of(term.toLowerCase(Locale.ROOT))).count();
        assertTrue(label + ": the legacy in-viewer search finds '" + term + "'", total > 0);
        search.click();
        try {
            bot.textWithId(preview.widgetId(AbstractViewerPart.SEARCH_TEXT)).setText(term.toUpperCase(Locale.ROOT));
            SWTBotLabel position = bot.labelWithId(preview.widgetId(AbstractViewerPart.SEARCH_HITS));
            waitFor(label + ": the in-viewer search reports N/M", () -> position(1, total).equals(position.getText()), //$NON-NLS-1$
                    STEP_TIMEOUT_MS);
            SWTBotToolbarButton searchNext = bot.toolbarButtonWithId(preview.widgetId(AbstractViewerPart.SEARCH_NEXT));
            int searchSteps = Math.min(total - 1, MAX_STEPS);
            for (int i = 2; i <= searchSteps + 1; i++) {
                searchNext.click();
                String expected = position(i, total);
                waitFor(label + ": the next match of the search is " + expected, () -> expected.equals(position.getText()), //$NON-NLS-1$
                        STEP_TIMEOUT_MS);
            }
            if (searchSteps == total - 1) {
                searchNext.click();
                waitFor(label + ": the search wraps around", () -> position(1, total).equals(position.getText()), //$NON-NLS-1$
                        STEP_TIMEOUT_MS);
            }
        } finally {
            // the search button again closes the row and clears the search
            search.click();
        }
        return count + " hits, in-viewer search " + total; //$NON-NLS-1$
    }

    /** The "N/M" of the in-viewer search of the Preview. */
    private static String position(int current, int total) {
        return LocalizedFormat.format(current) + "/" + LocalizedFormat.format(total); //$NON-NLS-1$
    }

    /** The current hit of the page ({@code window.__ipedHL}). */
    private static int current(Browser browser) {
        return HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return window.__ipedHL.current();")); //$NON-NLS-1$
    }

    /** The {@code Browser} of a web viewer of the Preview, or {@code null}. UI thread. */
    private static Browser browserOf(ContentViewer viewer) {
        if (viewer instanceof HtmlContentViewer html) {
            return html.surface() == null ? null : html.surface().browser();
        }
        if (viewer instanceof LinkContentViewer link) {
            return link.surface() == null ? null : link.surface().browser();
        }
        if (viewer instanceof AbstractMailViewer mail) {
            return mail.surface() == null ? null : mail.surface().browser();
        }
        if (viewer instanceof AudioContentViewer audio) {
            return audio.surface() == null ? null : audio.surface().browser();
        }
        if (viewer instanceof PdfJsContentViewer pdf) {
            return pdf.surface() == null ? null : pdf.surface().browser();
        }
        return null;
    }

    // ------------------------------------------------------------------
    // the parts with a Browser

    /**
     * The Preview, shown, renders the HTML page (its green block at the center
     * of the {@code Browser} in a capture of the window) and the PDF (pdf.js
     * loaded its pages and rendered the first one); gives the {@code Browser}
     * of the HTML viewer.
     */
    private Browser assertPreviewRenders(ItemId page, ItemId pdf, String when) {
        Shown html = showAndCheck("VW-14 " + when + ": HTML", page); //$NON-NLS-1$
        assertEquals("html", html.viewer()); //$NON-NLS-1$
        ViewerInput input = ui(() -> preview.multiViewer().shownInput());
        Browser browser = ui(() -> browserOf(preview.multiViewer().currentViewer()));
        assertNotNull(when + ": the HTML viewer has its Browser", browser);
        HtmlViewerTest.waitPage(browser, input.stamp());
        RGB green = new RGB(OfficeFixtures.HTML_GREEN[0], OfficeFixtures.HTML_GREEN[1], OfficeFixtures.HTML_GREEN[2]);
        RGB[] seen = new RGB[1];
        try {
            waitFor(when + ": the Preview renders the HTML page", () -> {
                seen[0] = ui(() -> colorAtCenterOf(browser));
                return near(seen[0], green);
            }, 20_000);
        } catch (AssertionError e) {
            throw new AssertionError(e.getMessage() + " (last color " + seen[0] + ")", e); //$NON-NLS-1$ //$NON-NLS-2$
        }

        Shown document = showAndCheck("VW-14 " + when + ": PDF", pdf); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("pdf", document.viewer()); //$NON-NLS-1$
        PdfJsContentViewer viewer = (PdfJsContentViewer) ui(() -> preview.multiViewer().currentViewer());
        waitFor(when + ": pdf.js loads the PDF", () -> ui(viewer::loadedPages) > 0, LOAD_TIMEOUT_MS);
        Browser pdfBrowser = ui(() -> viewer.surface().browser());
        waitFor(when + ": pdf.js renders the first page", () -> Boolean.TRUE.equals(HtmlViewerTest.eval(pdfBrowser,
                "var v = PDFViewerApplication.pdfViewer.getPageView(0); return !!v && v.renderingState === 3;")), //$NON-NLS-1$
                LOAD_TIMEOUT_MS);
        return browser;
    }

    /** The map, shown, has its page loaded with the embedded Leaflet; gives the part. */
    private MapPart assertMapRenders(String when) {
        showPart(MapPart.PART_ID);
        MapPart map = part(MapPart.PART_ID, MapPart.class);
        waitFor(when + ": the page of the map loads", () -> ui(() -> map.bridge() != null && map.bridge().isReady()
                && !map.isBusy()), LOAD_TIMEOUT_MS);
        Browser browser = ui(() -> map.surface().browser());
        assertNotNull(when + ": the map has its Browser", browser);
        assertEquals(when + ": the page of the map runs the embedded Leaflet", "1.9.4", //$NON-NLS-1$
                HtmlViewerTest.eval(browser, "return L.version;")); //$NON-NLS-1$
        assertTrue(when + ": the map fills its part", HtmlViewerTest.number(HtmlViewerTest.eval(browser,
                "return document.getElementById('map_canvas').clientWidth;")) > 0); //$NON-NLS-1$
        return map;
    }

    /**
     * Takes the part {@code partId} out of the rendering (e4 disposes it, with
     * its {@code Browser}), or puts it back and shows it (e4 makes it again).
     */
    private void render(String partId, boolean rendered) {
        ui(() -> {
            EPartService parts = partService();
            MPart part = parts.findPart(partId);
            part.setToBeRendered(rendered);
            if (rendered) {
                parts.showPart(part, PartState.ACTIVATE);
            }
            return null;
        });
        if (!rendered) {
            waitFor(partId + " is disposed", () -> ui(() -> partService().findPart(partId).getObject() == null), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
        }
    }

    /**
     * UI thread: the color at the center of {@code control} in a
     * {@code PrintWindow} capture (with {@code PW_RENDERFULLCONTENT}) of its
     * shell, located by the fractions of the shell bounds, which hold at any
     * scale (as {@code WebContentSafetyTest}).
     */
    private static RGB colorAtCenterOf(Control control) {
        Shell shell = control.getShell();
        Rectangle bounds = shell.getBounds();
        Point size = control.getSize();
        Point center = control.toDisplay(size.x / 2, size.y / 2);
        double fx = (center.x - bounds.x) / (double) bounds.width;
        double fy = (center.y - bounds.y) / (double) bounds.height;
        Image image = new Image(shell.getDisplay(), bounds.width, bounds.height);
        try {
            GC gc = new GC(image);
            try {
                long hdc = GC.class.getField("handle").getLong(gc); //$NON-NLS-1$
                long hwnd = Control.class.getField("handle").getLong(shell); //$NON-NLS-1$
                Class<?> os = Class.forName("org.eclipse.swt.internal.win32.OS"); //$NON-NLS-1$
                os.getMethod("PrintWindow", long.class, long.class, int.class).invoke(null, hwnd, hdc, //$NON-NLS-1$
                        PW_RENDERFULLCONTENT);
            } finally {
                gc.dispose();
            }
            ImageData data = image.getImageData();
            int x = Math.min(data.width - 1, Math.max(0, (int) (fx * data.width)));
            int y = Math.min(data.height - 1, Math.max(0, (int) (fy * data.height)));
            return data.palette.getRGB(data.getPixel(x, y));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("PrintWindow of SWT not reachable: " + e, e);
        } finally {
            image.dispose();
        }
    }

    private static boolean near(RGB actual, RGB expected) {
        return actual != null && Math.abs(actual.red - expected.red) <= 24
                && Math.abs(actual.green - expected.green) <= 24 && Math.abs(actual.blue - expected.blue) <= 24;
    }

    // ------------------------------------------------------------------
    // the cases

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
        Path synthetic = OfficeFixtures.syntheticCase(office, installRoot);
        ICaseSessionManager sessions = sessionManager();
        referenceFiles = CaseBookmarkFiles.snapshot(referenceCase);
        sessions.close();
        referenceClosed = true;
        // the driver waits on the results table, which the Preview hides in the same stack
        restoreTheParts();
        SearchBarDriver.openCase(MainWindow.bot(), List.of(synthetic), OPEN_TIMEOUT_MS);
        syntheticOpen = true;
    }

    /** The items of the open case by name (no subitems). */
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

    private static ItemId named(Map<String, ItemId> items, String name) {
        ItemId id = items.get(name);
        assertNotNull("the synthetic case has " + name + ": " + items.keySet(), id);
        return id;
    }

    /** The first item of the open case of {@code type}, or a failure when it has none. */
    private static ItemId firstOfType(String type, boolean requiresContent) throws IOException {
        List<ItemId> found = itemsOfTypes(List.of(type), MAX_BYTES, requiresContent, 1);
        assertFalse("the synthetic case has an item of " + type, found.isEmpty());
        return found.get(0);
    }

    /**
     * Items of the open case of one of {@code types} (exact, by the doc values
     * of the content type), in the order of the engine: files of at most
     * {@code maxBytes} with content, or any item when {@code requiresContent}
     * is false; at most {@code max}.
     */
    private static List<ItemId> itemsOfTypes(Collection<String> types, long maxBytes, boolean requiresContent, int max)
            throws IOException {
        IPEDMultiSource source = sessionManager().getSession().getSource();
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        for (String type : types) {
            query.add(SortedDocValuesField.newSlowExactQuery(BasicProps.CONTENTTYPE, new BytesRef(type)), Occur.SHOULD);
        }
        IPEDSearcher searcher = new IPEDSearcher(source, query.build());
        searcher.setRewritequery(false);
        MultiSearchResult result = searcher.multiSearch();
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        for (int i = 0; i < result.getLength() && found.size() < max; i++) {
            IItemId engineId = result.getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item == null || item.isDir()) {
                continue;
            }
            if (requiresContent && (item.getLength() == null || item.getLength() <= 0 || item.getLength() > maxBytes)) {
                continue;
            }
            found.add(id);
        }
        return found;
    }

    // ------------------------------------------------------------------
    // the workbench

    /** Shows the Preview and takes its part and coordinator (made again after a close). */
    private void usePreview() {
        showPart(PREVIEW_PART_ID);
        preview = part(PREVIEW_PART_ID, PreviewViewerPart.class);
        coordinator = ui(preview::coordinator);
        assertNotNull("the preview part must have a coordinator", coordinator);
        ui(() -> {
            coordinator.setViewerFixed(false);
            return null;
        });
    }

    /** Whether the Office slot of the Preview is the Office viewer (registered once the lookup ended). */
    private boolean officeSlotIsTheViewer() {
        try {
            officeViewer();
            return true;
        } catch (AssertionError e) {
            return false;
        }
    }

    /** The Office viewer of the Preview, registered once the lookup of the office ended. */
    private OfficeContentViewer officeViewer() {
        AtomicReference<OfficeContentViewer> found = new AtomicReference<>();
        waitFor("the Preview registers the Office viewer", () -> { //$NON-NLS-1$
            found.set(ui(() -> preview.multiViewer().viewers().stream().filter(OfficeContentViewer.class::isInstance)
                    .map(OfficeContentViewer.class::cast).findFirst().orElse(null)));
            return found.get() != null;
        }, LOAD_TIMEOUT_MS);
        return found.get();
    }

    /** Clears the selection and puts the parts and the tabs of the stacks back. */
    private static void restoreTheParts() {
        MWindow main = mainWindow();
        if (main == null) {
            return;
        }
        ui(() -> {
            EPartService parts = main.getContext().get(EPartService.class);
            for (String id : List.of(PREVIEW_PART_ID, MapPart.PART_ID)) {
                MPart part = parts.findPart(id);
                if (part != null && !part.isToBeRendered()) {
                    part.setToBeRendered(true);
                }
            }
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

    private static void showPart(String partId) {
        ui(() -> mainWindow().getContext().get(EPartService.class).showPart(partId, PartState.ACTIVATE));
    }

    private static <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("part " + partId + " is created as " + type.getSimpleName(), () -> { //$NON-NLS-1$ //$NON-NLS-2$
            object.set(ui(() -> {
                MPart part = partService().findPart(partId);
                return part == null ? null : part.getObject();
            }));
            return type.isInstance(object.get());
        }, LOAD_TIMEOUT_MS);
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

    private void assertNoToolkitThreadStarted() {
        Set<String> started = toolkitThreads();
        started.removeAll(toolkitBefore);
        assertTrue("the leg started toolkit threads: " + started, started.isEmpty());
    }

    /** The live threads of the AWT and JavaFX toolkits, by name. */
    private static Set<String> toolkitThreads() {
        Set<String> names = new TreeSet<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.isAlive() && TOOLKIT_THREADS.stream().anyMatch(thread.getName()::startsWith)) {
                names.add(thread.getName());
            }
        }
        return names;
    }

    private static ICaseSessionManager sessionManager() {
        return service(ICaseSessionManager.class);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(ViewerStackTest.class).getBundleContext();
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
