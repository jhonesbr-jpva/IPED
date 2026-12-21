package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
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
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.io.IStreamSource;
import iped.rcp.api.ItemId;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.office.OfficeContentViewer;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pdf.PdfJsContentViewer;
import iped.rcp.viewers.pdf.PdfJsPage;
import iped.rcp.viewers.pdf.PdfRasterContentViewer;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.ContentServer;
import iped.utils.FileContentSource;

/**
 * Task T136 (inventory VW-07; FR-011/FR-018/FR-031; user decisions DS-01 (a),
 * INT-8 (a) and DS-05 (b); divergence DV-82; spike S2, Windows half): the PDF
 * viewer of the preview, pdf.js 6.5.438 in the {@code Browser} of the web
 * infrastructure of task T128, in the workbench under test.
 * <ul>
 * <li>the preview renders {@code application/pdf} with it and registers no
 * legacy viewer: only SWT viewers, and no SWT_AWT bridge under the part (the
 * bridge and the legacy fallback of the preview were deleted in task
 * T143);</li>
 * <li>the PDFs (generated with known words, and PDFs of the case copy) open
 * with the page count of the legacy viewer (the page tree of IcePDF core) and
 * highlight, per page and per term, the whole-word matches in any case that
 * the oracle of option (b) of the pending decision T205 counts in the text of
 * PDFBox; the find of the viewer with every term gives the sum, and the page
 * raises no violation of its policy (wasm, worker, styles);</li>
 * <li>previous/next go by match, without wrapping; the toolbar of pdf.js
 * follows the "show/hide toolbar" of the part;</li>
 * <li>the JavaScript of a PDF never runs, and the page requests nothing but
 * the delivery of the item and of pdf.js (a loopback trap gets nothing; the
 * probe of task T128);</li>
 * <li>an invalid PDF shows the legacy message {@code PDFViewer.OpenError};</li>
 * <li>a PDF of 500 MB opens and goes to its last page reading only byte
 * ranges (bytes counted by the local delivery);</li>
 * <li>an {@code https} or {@code mailto} link of the PDF goes to the browser
 * of the system (a recorder in place of {@code Program.launch}) and never
 * navigates the {@code Browser}; an {@code ftp} link is not opened; a link to
 * another page of the document stays in pdf.js;</li>
 * <li>the download button saves, through the save dialog of the application
 * (a recorder in place of the {@code FileDialog}), a copy with the hash of the
 * item, and the engine downloads nothing;</li>
 * <li>"copy viewer image" is the current page at scale 2;</li>
 * <li>in a dark theme only the frame of the viewer is dark: the page is drawn
 * as it is (FR-018);</li>
 * <li>the six locales of the desktop catalogs load;</li>
 * <li>without a web engine, and when pdf.js does not run in the engine, the
 * first page rendered by PDFBox with the localized notice.</li>
 * </ul>
 * Generated PDFs go through a probe multi-viewer in a shell of the test
 * (stamps opened and retired in the local delivery by the test); the hooks
 * the test replaces (link launcher, save target, locale) are put back after
 * each test.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class PdfViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PdfViewerTest.class);

    private static final String PREVIEW_PART_ID = HtmlViewerTest.PREVIEW_PART_ID;
    private static final long LOAD_TIMEOUT_MS = 120_000;
    /** Stamps of the probe pages, far above the stamps of the coordinators and of the other probes. */
    private static final AtomicLong PROBE_STAMPS = new AtomicLong(940_000_000_000_000_000L);
    /** PDFs of the case copy compared with the oracle, at most. */
    private static final int CASE_PDFS = 5;
    /** Largest PDF of the case copy compared (bytes). */
    private static final long MAX_CASE_BYTES = 8_000_000;
    /** The big PDF: about 500 MB of filler. */
    private static final long BIG_FILLER = 500L * 1024 * 1024;

    /** The pages of the generated text PDF. */
    private static final List<List<String>> TEXT_PAGES = List.of(
            List.of("Alpha beta gamma. alpha ALPHA alphabet betamax (beta) beta;", "delta epsilon"), //$NON-NLS-1$ //$NON-NLS-2$
            List.of("nothing relevant here", "gamma ray"), //$NON-NLS-1$ //$NON-NLS-2$
            List.of("Beta BETA beta. Alpha!", "zeta")); //$NON-NLS-1$ //$NON-NLS-2$
    private static final List<String> TEXT_TERMS = List.of("alpha", "beta", "gamma ray"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    /** Whether the find of the page is done for {@code QUERY} (a JSON array): the matches per page, else null. */
    private static final String FIND_DONE = "return (function () { var a = window.PDFViewerApplication;" //$NON-NLS-1$
            + " if (!a || !a.findController) { return null; } var f = a.findController, s = f.state;" //$NON-NLS-1$
            + " if (!s || JSON.stringify(s.query) !== JSON.stringify(QUERY) || f._dirtyMatch" //$NON-NLS-1$
            + " || (f._pendingFindMatches && f._pendingFindMatches.size > 0)) { return null; }" //$NON-NLS-1$
            + " var m = f.pageMatches, out = []; for (var i = 0; i < a.pagesCount; i++) {" //$NON-NLS-1$
            + " if (!Array.isArray(m[i])) { return null; } out.push(m[i].length); } return JSON.stringify(out); })();"; //$NON-NLS-1$

    private MWindow window;
    private PreviewViewerPart preview;

    @Before
    public void openThePreview() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
        assertNotNull("main window model not found", window);
        showPart(PREVIEW_PART_ID);
        preview = part(PREVIEW_PART_ID, PreviewViewerPart.class);
    }

    @After
    public void restoreTheWorkbench() {
        PdfJsContentViewer.setLinkLauncher(null);
        PdfJsContentViewer.setSaveTarget(null);
        PdfJsContentViewer.setLocaleOverride(null);
        PdfJsContentViewer.resetEngineFailure();
        System.clearProperty(PdfJsContentViewer.FORCE_PDFJS_FAILURE_PROP);
        if (window != null) {
            showPart(HtmlViewerTest.RELATED_PART_ID);
            showPart(HtmlViewerTest.RESULTS_PART_ID);
        }
    }

    // ------------------------------------------------------------------
    // the preview

    @Test
    public void a_thePreviewRendersPdfWithPdfJsAndBuildsNoBridge() {
        List<ContentViewer> viewers = ui(() -> preview.multiViewer().viewers());
        // no legacy fallback in the preview since T136, and none in the bundle since T143
        HtmlViewerTest.assertOnlySwtViewersAndNoFallback(
                viewers.stream().map(viewer -> (Class<?>) viewer.getClass()).collect(Collectors.toList()));
        ContentViewer elected = viewers.stream().filter(viewer -> viewer.supports(PdfJsContentViewer.TYPE))
                .reduce((first, second) -> second).orElse(null);
        assertTrue("application/pdf is rendered by pdf.js: " + elected, elected instanceof PdfJsContentViewer);
        Control root = ui(() -> preview.multiViewer().getControl());
        assertFalse("no SWT_AWT bridge (an embedded composite) under the preview", ui(() -> embeddedUnder(root)));
    }

    // ------------------------------------------------------------------
    // pages and highlight against the legacy viewer and the oracle (Aceite; T205 option (b))

    @Test
    public void b_aGeneratedPdfMatchesTheLegacyPagesAndTheOracleHighlight() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-text-"); //$NON-NLS-1$
        try (Probe probe = new Probe("T136 text"); //$NON-NLS-1$
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-text.pdf"), TEXT_PAGES); //$NON-NLS-1$
            List<String> texts = PdfFixtures.pageTexts(pdf.toFile());
            ViewerInput input = probe.show("t136-text.pdf", new FileContentSource(pdf.toFile()), Set.copyOf(TEXT_TERMS)); //$NON-NLS-1$
            Browser browser = probe.waitLoaded(input);
            assertEquals("the page count of the legacy viewer", PdfFixtures.legacyPageCount(pdf.toFile()),
                    ui(probe.viewer::loadedPages).intValue());
            assertEquals(3, HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return PDFViewerApplication.pagesCount;"))); //$NON-NLS-1$

            // the find of the viewer with every term: the sum of the oracle counts per page
            List<Integer> all = waitFind(browser, PdfJsPage.terms(input.highlightTerms()));
            List<Integer> sum = new ArrayList<>(List.of(0, 0, 0));
            for (String term : TEXT_TERMS) {
                List<Integer> oracle = PdfFixtures.termCounts(texts, term);
                for (int page = 0; page < 3; page++) {
                    sum.set(page, sum.get(page) + oracle.get(page));
                }
            }
            assertEquals("the matches of every term per page", sum, all);
            assertEquals("the oracle of the fixture", List.of(6, 1, 4), sum);
            // per term, as the legacy viewer highlighted each term (whole word, any case)
            for (String term : TEXT_TERMS) {
                assertEquals("the matches of '" + term + "' per page", PdfFixtures.termCounts(texts, term),
                        dispatchFind(browser, term));
            }
            // the CMYK square of the first page: pdf.js loads its ICC profile and the qcms WebAssembly under the policy
            waitFor("the first page is drawn", () -> Boolean.TRUE.equals(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "var v = PDFViewerApplication.pdfViewer.getPageView(0); return !!v && v.renderingState === 3;")), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            List<String> served = HtmlViewerTest.deliveryRequests(delivery.text());
            LOGGER.info("T136 text PDF: requests of the delivery {}", served); //$NON-NLS-1$
            assertTrue("the qcms decoder is served: " + served, served.contains("pdfjs/web/wasm/qcms_bg.wasm 200")); //$NON-NLS-1$
            assertTrue("the CMYK profile is served: " + served,
                    served.contains("pdfjs/web/iccs/CGATS001Compat-v2-micro.icc 200")); //$NON-NLS-1$
            assertEquals("the page raises no violation of its policy", "[]", //$NON-NLS-1$
                    String.valueOf(HtmlViewerTest.eval(browser, "return JSON.stringify(window.__ipedPdf.violations);"))); //$NON-NLS-1$
            assertEquals("no eval option left in pdf.js 6.5", "undefined", //$NON-NLS-1$
                    HtmlViewerTest.eval(browser, "return typeof PDFViewerApplicationOptions.get('isEvalSupported');")); //$NON-NLS-1$
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void c_pdfsOfTheCaseCopyMatchTheLegacyPagesAndTheOracleHighlight() throws Exception {
        // the fonts of some PDFs of the case have no Unicode mapping: PDFBox would log a WARN line per glyph
        try (AutoCloseable quiet = UiLogCapture.quiet("org.apache.pdfbox", "ERROR")) { //$NON-NLS-1$ //$NON-NLS-2$
            comparePdfsOfTheCaseCopy();
        }
    }

    private void comparePdfsOfTheCaseCopy() throws Exception {
        List<IItem> pdfs = casePdfs(CASE_PDFS);
        try {
            comparePdfsOfTheCaseCopy(pdfs);
        } finally {
            // the probe is closed: the temporary copies of the PDFs (item.getTempFile) go with their items
            pdfs.forEach(PdfViewerTest::release);
        }
    }

    private void comparePdfsOfTheCaseCopy(List<IItem> pdfs) throws Exception {
        assumeTrue("the case copy has no PDF with text", !pdfs.isEmpty());
        List<String> report = new ArrayList<>();
        List<String> mismatches = new ArrayList<>();
        List<String> hyphenated = new ArrayList<>();
        try (Probe probe = new Probe("T136 case PDFs")) { //$NON-NLS-1$
            for (IItem item : pdfs) {
                File file = item.getTempFile();
                List<String> texts = PdfFixtures.pageTexts(file);
                List<String> terms = PdfFixtures.frequentWords(texts, 2);
                ViewerInput input = probe.show(item.getName(), item, Set.copyOf(terms));
                Browser browser = probe.waitLoaded(input);
                int pages = ui(probe.viewer::loadedPages);
                int legacy = PdfFixtures.legacyPageCount(file);
                if (pages != legacy || pages != texts.size()) {
                    mismatches.add(item.getName() + ": pages " + pages + ", legacy " + legacy + ", PDFBox " + texts.size());
                }
                for (String term : terms) {
                    List<Integer> oracle = PdfFixtures.termCounts(texts, term);
                    List<Integer> joined = PdfFixtures.termCounts(PdfFixtures.joinHyphenatedLines(texts), term);
                    List<Integer> viewer = dispatchFind(browser, term);
                    report.add(item.getName() + " '" + term + "': viewer " + viewer + ", oracle " + oracle
                            + (joined.equals(oracle) ? "" : ", oracle with the hyphenated words joined " + joined));
                    if (!oracle.equals(viewer)) {
                        if (joined.equals(viewer)) {
                            // pdf.js joins a word hyphenated at the end of a line (DV-82)
                            hyphenated.add(item.getName() + " '" + term + "': viewer " + viewer + ", oracle " + oracle);
                        } else {
                            mismatches.add(item.getName() + " '" + term + "': viewer " + viewer + ", oracle " + oracle
                                    + ", joined " + joined);
                        }
                    }
                }
            }
        }
        LOGGER.info("T136 PDFs of the case copy against the oracle: {}; counts explained by words hyphenated at the end"
                + " of a line, which pdf.js joins: {}", report, hyphenated); //$NON-NLS-1$
        assertTrue("the PDFs of the case copy against the legacy pages and the oracle: " + mismatches,
                mismatches.isEmpty());
    }

    @Test
    public void d_previousAndNextGoByMatchWithoutWrappingAndTheToolbarFollowsThePart() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-nav-"); //$NON-NLS-1$
        try (Probe probe = new Probe("T136 navigation")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-nav.pdf"), TEXT_PAGES); //$NON-NLS-1$
            ViewerInput input = probe.show("t136-nav.pdf", new FileContentSource(pdf.toFile()), Set.of("alpha")); //$NON-NLS-1$ //$NON-NLS-2$
            Browser browser = probe.waitLoaded(input);
            assertEquals(List.of(3, 0, 1), waitFind(browser, List.of("alpha"))); //$NON-NLS-1$
            HitNavigator hits = ui(probe.viewer::hits);
            assertNotNull("hit navigation of the query (legacy getHitsSupported 0)", hits);
            assertEquals(HitNavigator.SUPPORT_QUERY_HITS, hits.support());
            assertFalse("no in-viewer search (legacy isSearchSupported false)", ui(probe.viewer::supportsSearchInViewer));
            waitSelected(browser, "0:0"); //$NON-NLS-1$
            String[] forward = { "0:1", "0:2", "2:0" }; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            for (String expected : forward) {
                ui(() -> {
                    hits.next(true);
                    return null;
                });
                waitSelected(browser, expected);
            }
            ui(() -> {
                hits.next(true);
                return null;
            });
            Thread.sleep(1_000);
            assertEquals("no wrap after the last match", "2:0", selected(browser)); //$NON-NLS-1$
            ui(() -> {
                hits.next(false);
                return null;
            });
            waitSelected(browser, "0:2"); //$NON-NLS-1$

            assertTrue("the toolbar of pdf.js (legacy getToolbarSupported 1)", ui(probe.viewer::hasToolbar));
            ui(() -> {
                probe.viewer.setToolbarVisible(false);
                return null;
            });
            waitFor("the toolbar of pdf.js hides", () -> "none".equals(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "return getComputedStyle(document.getElementById('toolbarContainer')).display;")), LOAD_TIMEOUT_MS); //$NON-NLS-1$
            ui(() -> {
                probe.viewer.setToolbarVisible(true);
                return null;
            });
            waitFor("the toolbar of pdf.js shows again", () -> !"none".equals(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "return getComputedStyle(document.getElementById('toolbarContainer')).display;")), LOAD_TIMEOUT_MS); //$NON-NLS-1$
        } finally {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------
    // no script, no request (probe of task T128)

    @Test
    public void e_scriptsOfThePdfNeverRunAndThePageRequestsNothing() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-script-"); //$NON-NLS-1$
        try (HtmlViewerTest.Trap trap = new HtmlViewerTest.Trap(); Probe probe = new Probe("T136 script");
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.scriptPdf(dir.resolve("t136-script.pdf"), trap.base()); //$NON-NLS-1$
            ViewerInput input = probe.show("t136-script.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            Browser browser = probe.waitLoaded(input);
            waitFor("the annotations of the page are drawn", () -> HtmlViewerTest.number(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "return document.querySelectorAll('.annotationLayer section').length;")) >= 3, LOAD_TIMEOUT_MS); //$NON-NLS-1$
            Thread.sleep(4_000); // an open action would have run by now
            assertEquals("scripting is off", Boolean.FALSE, //$NON-NLS-1$
                    HtmlViewerTest.eval(browser, "return PDFViewerApplicationOptions.get('enableScripting');")); //$NON-NLS-1$
            assertEquals("no scripting sandbox", Boolean.FALSE, //$NON-NLS-1$
                    HtmlViewerTest.eval(browser, "var m = PDFViewerApplication.pdfScriptingManager; return !!(m && m.ready);")); //$NON-NLS-1$
            List<String> requests = trap.requests();
            List<String> served = HtmlViewerTest.deliveryRequests(delivery.text());
            LOGGER.info("T136 zero requests: trap {}; connections without a request {}; delivery {}", requests, //$NON-NLS-1$
                    trap.connectionsWithoutRequest(), served);
            assertTrue("nothing of the PDF reached the network: " + requests, requests.isEmpty());
            for (String request : served) {
                assertTrue("the delivery served only the page, the item, pdf.js and the application: " + request,
                        request.startsWith("doc/" + input.stamp() + "/ ") || request.startsWith("item/" + input.stamp() + " ") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                                || request.startsWith("pdfjs/") || request.startsWith("res/ipedpdf.") //$NON-NLS-1$ //$NON-NLS-2$
                                || (request.startsWith("<no token> ") && request.endsWith(" 403"))); //$NON-NLS-1$ //$NON-NLS-2$
                assertFalse("no scripting sandbox requested: " + request, request.contains("sandbox")); //$NON-NLS-1$
            }
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void f_anInvalidPdfShowsTheLegacyMessage() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-invalid-"); //$NON-NLS-1$
        try (Probe probe = new Probe("T136 invalid")) { //$NON-NLS-1$
            Path pdf = dir.resolve("t136-invalid.pdf"); //$NON-NLS-1$
            byte[] junk = new byte[64 * 1024];
            new java.util.Random(136).nextBytes(junk);
            Files.write(pdf, junk);
            ViewerInput input = probe.show("t136-invalid.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            waitFor("the legacy message of a PDF that cannot be opened", () -> ui(probe.viewer::isOpenErrorShown),
                    LOAD_TIMEOUT_MS);
            assertEquals(Messages.getString("iped-viewer-messages", "PDFViewer.OpenError"), //$NON-NLS-1$ //$NON-NLS-2$
                    ui(probe.viewer::openErrorText));
            assertEquals(input.stamp(), ui(() -> probe.viewer.shownInput().stamp()).longValue());
            assertFalse("the raster is not the answer to an invalid document", ui(probe.viewer::isRasterShown));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void g_aBigPdfIsReadByRangesOnly() throws Exception {
        Path dir = Path.of(System.getProperty("user.dir"), "target", "t136-big"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Files.createDirectories(dir);
        try (Probe probe = new Probe("T136 big"); //$NON-NLS-1$
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.bigPdf(dir.resolve("t136-big.pdf"), BIG_FILLER); //$NON-NLS-1$
            long size = Files.size(pdf);
            assertTrue(size > BIG_FILLER);
            long start = System.nanoTime();
            ViewerInput input = probe.show("t136-big.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            Browser browser;
            try {
                browser = probe.waitLoaded(input);
            } finally {
                LOGGER.info("T136 big PDF: requests of the delivery {}, {} bytes of the item in {} requests", //$NON-NLS-1$
                        HtmlViewerTest.deliveryRequests(delivery.text()), ContentServer.get().itemBytesServed(input.stamp()),
                        ContentServer.get().itemRequests(input.stamp()));
            }
            long loadedMs = (System.nanoTime() - start) / 1_000_000;
            assertEquals(3, ui(probe.viewer::loadedPages).intValue());
            ui(() -> browser.execute("PDFViewerApplication.page = 3;")); //$NON-NLS-1$
            waitFor("the last page is drawn", () -> Boolean.TRUE.equals(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "var v = PDFViewerApplication.pdfViewer.getPageView(2); return !!v && v.renderingState === 3;")), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            long served = ContentServer.get().itemBytesServed(input.stamp());
            int requests = ContentServer.get().itemRequests(input.stamp());
            LOGGER.info("T136 big PDF: {} bytes, {} bytes of the item served in {} requests, loaded in {} ms", size, //$NON-NLS-1$
                    served, requests, loadedMs);
            assertTrue("bytes of the item were served", served > 0);
            assertTrue("the item is read by ranges, not whole: " + served + " of " + size, served < size / 8);
            assertTrue("several range requests: " + requests, requests >= 2);
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void h_linksOpenHttpHttpsAndMailtoInTheSystemBrowserOnly() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-links-"); //$NON-NLS-1$
        List<String> launched = new CopyOnWriteArrayList<>();
        PdfJsContentViewer.setLinkLauncher(url -> {
            launched.add(url);
            return true;
        });
        try (HtmlViewerTest.Trap trap = new HtmlViewerTest.Trap(); Probe probe = new Probe("T136 links")) { //$NON-NLS-1$
            String https = "https://t136.invalid/link"; //$NON-NLS-1$
            String mailto = "mailto:someone@t136.invalid"; //$NON-NLS-1$
            String http = trap.base() + "/t136-link"; //$NON-NLS-1$
            String ftp = "ftp://t136.invalid/file"; //$NON-NLS-1$
            Path pdf = PdfFixtures.linkPdf(dir.resolve("t136-links.pdf"), List.of(https, mailto, http, ftp)); //$NON-NLS-1$
            ViewerInput input = probe.show("t136-links.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            Browser browser = probe.waitLoaded(input);
            waitFor("the links of the first page are drawn", () -> HtmlViewerTest.number(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "return document.querySelectorAll('.annotationLayer a').length;")) >= 4, LOAD_TIMEOUT_MS); //$NON-NLS-1$
            String url = String.valueOf(ui(browser::getUrl));
            for (String link : List.of(https, mailto, http, ftp)) {
                ui(() -> browser.execute("Array.prototype.filter.call(document.querySelectorAll('.annotationLayer a')," //$NON-NLS-1$
                        + " function (a) { return a.href.indexOf(" + json(link) + ") === 0; })[0].click();")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            waitFor("the links reach the browser of the system", () -> launched.size() >= 3, LOAD_TIMEOUT_MS);
            Thread.sleep(2_000);
            assertEquals("https, mailto and http go to the browser of the system, ftp does not", List.of(https, mailto, http),
                    List.copyOf(launched));
            assertEquals("the Browser stays on the page of the item", url, String.valueOf(ui(browser::getUrl)));
            assertTrue("no request reached the target of the http link: " + trap.requests(), trap.requests().isEmpty());

            // a link to another page of the document stays in pdf.js
            ui(() -> browser.execute("Array.prototype.filter.call(document.querySelectorAll('.annotationLayer a')," //$NON-NLS-1$
                    + " function (a) { return a.getAttribute('href') && a.getAttribute('href').charAt(0) === '#'; })[0].click();")); //$NON-NLS-1$
            waitFor("the internal link goes to page 2", () -> HtmlViewerTest.number(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "return PDFViewerApplication.page;")) == 2, LOAD_TIMEOUT_MS); //$NON-NLS-1$
            assertEquals("an internal link opens nothing outside", 3, launched.size());
            assertTrue("the Browser stays on the document", String.valueOf(ui(browser::getUrl))
                    .startsWith(url.contains("#") ? url.substring(0, url.indexOf('#')) : url)); //$NON-NLS-1$
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void i_theDownloadButtonSavesACopyWithTheSameHash() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-save-"); //$NON-NLS-1$
        Path target = dir.resolve("saved-copy.pdf"); //$NON-NLS-1$
        List<String> suggested = new CopyOnWriteArrayList<>();
        PdfJsContentViewer.setSaveTarget((shell, name) -> {
            suggested.add(name);
            return target.toString();
        });
        try (Probe probe = new Probe("T136 save")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-save.pdf"), TEXT_PAGES); //$NON-NLS-1$
            ViewerInput input = probe.show("t136 save", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            Browser browser = probe.waitLoaded(input);
            ui(() -> browser.execute("document.getElementById('downloadButton').click();")); //$NON-NLS-1$
            waitFor("the copy is saved", () -> Files.isRegularFile(target) && size(target) == size(pdf), LOAD_TIMEOUT_MS);
            Thread.sleep(500);
            assertEquals("the copy has the hash of the item", sha256(pdf), sha256(target));
            assertEquals("the save dialog suggests the name of the item", List.of("t136 save.pdf"), suggested); //$NON-NLS-1$
            assertEquals("the engine downloads nothing", 0, HtmlViewerTest.number(HtmlViewerTest.eval(browser,
                    "return window.__ipedPdf.downloads;"))); //$NON-NLS-1$
            assertEquals(1, HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return window.__ipedPdf.saveRequests;"))); //$NON-NLS-1$
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void j_copyViewerImageIsTheCurrentPageAtScaleTwo() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-copy-"); //$NON-NLS-1$
        try (Probe probe = new Probe("T136 copy")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-copy.pdf"), TEXT_PAGES); //$NON-NLS-1$
            ViewerInput input = probe.show("t136-copy.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            probe.waitLoaded(input);
            ImageData image = ui(probe.viewer::snapshot);
            assertNotNull("an image of the page", image);
            LOGGER.info("T136 copy viewer image: {}x{}", image.width, image.height); //$NON-NLS-1$
            assertEquals("the width of the page at scale 2", 2 * (int) PdfFixtures.LETTER_WIDTH, image.width, 2);
            assertEquals("the height of the page at scale 2", 2 * (int) PdfFixtures.LETTER_HEIGHT, image.height, 2);
            // the black square of the first page (72..172 pt from the bottom left), white elsewhere
            assertTrue("the square is drawn", dark(rgb(image, 244, image.height - 244)));
            assertFalse("the page is white outside it", dark(rgb(image, 600, 200)));
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void k_theDarkThemeReachesOnlyTheFrame() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-theme-"); //$NON-NLS-1$
        try (Probe probe = new Probe("T136 theme")) { //$NON-NLS-1$
            ui(() -> {
                Composite surface = (Composite) probe.viewer.surface().control();
                Color background = new Color(30, 30, 30);
                Color foreground = new Color(230, 230, 230);
                surface.setBackground(background);
                surface.setForeground(foreground);
                return null;
            });
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-theme.pdf"), TEXT_PAGES); //$NON-NLS-1$
            ViewerInput input = probe.show("t136-theme.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            Browser browser = probe.waitLoaded(input);
            waitFor("the first page is drawn", () -> Boolean.TRUE.equals(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "var v = PDFViewerApplication.pdfViewer.getPageView(0); return !!v && v.renderingState === 3;")), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            assertEquals("the frame of pdf.js in its dark scheme", "dark", HtmlViewerTest.eval(browser, //$NON-NLS-1$ //$NON-NLS-2$
                    "return document.documentElement.style.getPropertyValue('color-scheme');")); //$NON-NLS-1$
            String toolbar = String.valueOf(HtmlViewerTest.eval(browser,
                    "return getComputedStyle(document.getElementById('toolbarContainer')).backgroundColor;")); //$NON-NLS-1$
            assertTrue("the toolbar of pdf.js is dark: " + toolbar, dark(css(toolbar)));
            String pixel = String.valueOf(HtmlViewerTest.eval(browser, "var c = document.querySelector('.page canvas');" //$NON-NLS-1$
                    + " var d = c.getContext('2d').getImageData(Math.floor(c.width * 0.9), Math.floor(c.height * 0.05), 1, 1).data;" //$NON-NLS-1$
                    + " return d[0] + ',' + d[1] + ',' + d[2];")); //$NON-NLS-1$
            assertEquals("the page is drawn as it is (FR-018)", "255,255,255", pixel); //$NON-NLS-1$
            assertEquals("no filter on the pages", "none", HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "return getComputedStyle(document.querySelector('.page')).filter;")); //$NON-NLS-1$
        } finally {
            deleteTree(dir);
        }
    }

    @Test
    public void l_theLocalesOfTheSixCatalogsLoad() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-locale-"); //$NON-NLS-1$
        List<String> loaded = new ArrayList<>();
        try (Probe probe = new Probe("T136 locales"); //$NON-NLS-1$
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-locale.pdf"), TEXT_PAGES.subList(0, 1)); //$NON-NLS-1$
            for (String locale : List.of("pt-BR", "es-AR", "de", "fr", "it", "en-US")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
                PdfJsContentViewer.setLocaleOverride(uiLocale -> locale);
                ViewerInput input = probe.show("t136-locale.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
                Browser browser = probe.waitLoaded(input);
                String language = String.valueOf(HtmlViewerTest.eval(browser, "return PDFViewerApplication.l10n.getLanguage();")); //$NON-NLS-1$
                AtomicReference<String> title = new AtomicReference<>();
                waitFor("the strings of " + locale + " are applied", () -> { //$NON-NLS-1$
                    Object value = HtmlViewerTest.eval(browser,
                            "return document.getElementById('viewFindButton').getAttribute('title');"); //$NON-NLS-1$
                    title.set(value instanceof String text && !text.isBlank() ? text : null);
                    return title.get() != null;
                }, LOAD_TIMEOUT_MS);
                loaded.add(locale + "=" + language + " '" + title.get() + "'"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                assertEquals("the locale of pdf.js", locale.toLowerCase(Locale.ROOT), language.toLowerCase(Locale.ROOT));
            }
            List<String> served = HtmlViewerTest.deliveryRequests(delivery.text());
            for (String locale : List.of("pt-BR", "es-AR", "de", "fr", "it")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                assertTrue("the strings of " + locale + " are served: " + served,
                        served.contains("pdfjs/web/locale/" + locale + "/viewer.ftl 200")); //$NON-NLS-1$ //$NON-NLS-2$
            }
            assertFalse("no locale outside the six catalogs is asked: " + served, served.stream()
                    .anyMatch(r -> r.startsWith("pdfjs/web/locale/") && r.endsWith(" 404"))); //$NON-NLS-1$ //$NON-NLS-2$
            LOGGER.info("T136 locales: {}", loaded); //$NON-NLS-1$
            long titles = loaded.stream().map(l -> l.substring(l.indexOf('\''))).distinct().count();
            assertEquals("each locale has its own strings: " + loaded, 6, titles);
        } finally {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------
    // the degraded mode (VW-10, DV-85)

    @Test
    public void m_withoutABrowserTheFirstPageIsRasterized() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-raster-"); //$NON-NLS-1$
        String previous = System.getProperty(BrowserFactory.FORCE_FAILURE_PROP);
        System.setProperty(BrowserFactory.FORCE_FAILURE_PROP, "true"); //$NON-NLS-1$
        try (Probe probe = new Probe("T136 raster")) { //$NON-NLS-1$
            assertTrue("the probe viewer has no web engine", ui(() -> probe.viewer.surface().isDegraded()));
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-raster.pdf"), TEXT_PAGES); //$NON-NLS-1$
            ViewerInput input = probe.show("t136-raster.pdf", new FileContentSource(pdf.toFile()), Set.of("alpha")); //$NON-NLS-1$ //$NON-NLS-2$
            assertRaster(probe, input, PdfRasterContentViewer.RUNTIME_MISSING_KEY);
            assertNull("no hit navigation on the raster", ui(probe.viewer::hits));
        } finally {
            if (previous == null) {
                System.clearProperty(BrowserFactory.FORCE_FAILURE_PROP);
            } else {
                System.setProperty(BrowserFactory.FORCE_FAILURE_PROP, previous);
            }
            deleteTree(dir);
        }
    }

    @Test
    public void n_whenPdfJsDoesNotRunTheFirstPageIsRasterized() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t136-failure-"); //$NON-NLS-1$
        System.setProperty(PdfJsContentViewer.FORCE_PDFJS_FAILURE_PROP, "true"); //$NON-NLS-1$
        try (Probe probe = new Probe("T136 pdf.js failure")) { //$NON-NLS-1$
            Path pdf = PdfFixtures.textPdf(dir.resolve("t136-failure.pdf"), TEXT_PAGES); //$NON-NLS-1$
            ViewerInput input = probe.show("t136-failure.pdf", new FileContentSource(pdf.toFile()), Set.of()); //$NON-NLS-1$
            waitFor("the page reports that pdf.js does not run", () -> PdfJsContentViewer.engineFailure() != null,
                    LOAD_TIMEOUT_MS);
            assertTrue("the reason names the engine: " + PdfJsContentViewer.engineFailure(),
                    PdfJsContentViewer.engineFailure().contains("Chrome/")); //$NON-NLS-1$
            assertRaster(probe, input, PdfRasterContentViewer.ENGINE_FAILED_KEY);
        } finally {
            System.clearProperty(PdfJsContentViewer.FORCE_PDFJS_FAILURE_PROP);
            PdfJsContentViewer.resetEngineFailure();
            deleteTree(dir);
        }
    }

    private static void assertRaster(Probe probe, ViewerInput input, String noticeKey) {
        waitFor("the raster of the first page", () -> ui(() -> {
            PdfRasterContentViewer raster = probe.viewer.raster();
            return probe.viewer.isRasterShown() && raster.shownInput() != null
                    && raster.shownInput().stamp() == input.stamp() && raster.shownPage() != null;
        }), LOAD_TIMEOUT_MS);
        SWTBot shellBot = new SWTBot(probe.shell);
        assertEquals("the localized notice", Messages.getString(noticeKey),
                shellBot.labelWithId(PdfRasterContentViewer.NOTICE_ID).getText());
        ImageData page = ui(() -> probe.viewer.raster().shownPage());
        // a letter page at most 2000 px on its longest side, at most scale 2: 1224 x 1584
        assertEquals(1224, page.width);
        assertEquals(1584, page.height);
        assertTrue("the square is drawn", dark(rgb(page, 244, page.height - 244)));
        assertFalse("the page is white outside it", dark(rgb(page, 600, 200)));
        assertEquals("copy viewer image copies the raster", page, ui(probe.viewer::snapshot));
        assertTrue("Open externally is enabled",
                shellBot.buttonWithId(PdfRasterContentViewer.OPEN_ID).isEnabled());
    }

    // ------------------------------------------------------------------
    // the find of the page (test only: evaluates, after the page loaded)

    /** Dispatches a find of {@code term} alone and answers its matches per page. */
    private static List<Integer> dispatchFind(Browser browser, String term) {
        ui(() -> browser.execute("PDFViewerApplication.eventBus.dispatch('find', {source: window, type: ''," //$NON-NLS-1$
                + " query: [" + json(term) + "], caseSensitive: false, entireWord: true, highlightAll: true," //$NON-NLS-1$ //$NON-NLS-2$
                + " findPrevious: false, matchDiacritics: true});")); //$NON-NLS-1$
        return waitFind(browser, List.of(term));
    }

    /** Waits until the find of the page is done for {@code query} and answers its matches per page. */
    private static List<Integer> waitFind(Browser browser, List<String> query) {
        String script = FIND_DONE.replace("QUERY", //$NON-NLS-1$
                query.stream().map(PdfViewerTest::json).collect(Collectors.joining(",", "[", "]"))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        AtomicReference<String> counts = new AtomicReference<>();
        waitFor("the find of " + query + " is done", () -> { //$NON-NLS-1$
            Object value = HtmlViewerTest.eval(browser, script);
            counts.set(value instanceof String text ? text : null);
            return counts.get() != null;
        }, LOAD_TIMEOUT_MS);
        String text = counts.get();
        List<Integer> result = new ArrayList<>();
        for (String part : text.substring(1, text.length() - 1).split(",")) { //$NON-NLS-1$
            if (!part.isBlank()) {
                result.add(Integer.parseInt(part.trim()));
            }
        }
        return result;
    }

    private static String selected(Browser browser) {
        return String.valueOf(HtmlViewerTest.eval(browser, "var s = PDFViewerApplication.findController.selected;" //$NON-NLS-1$
                + " return s.pageIdx + ':' + s.matchIdx;")); //$NON-NLS-1$
    }

    private static void waitSelected(Browser browser, String expected) {
        waitFor("the selected match is " + expected, () -> expected.equals(selected(browser)), LOAD_TIMEOUT_MS); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // probe

    /** A probe multi-viewer with the PDF viewer, in a shell of the test. */
    private static final class Probe implements AutoCloseable {

        final PdfJsContentViewer viewer = new PdfJsContentViewer();
        final Shell shell;
        private final SwtMultiViewer viewers;
        private final AtomicLong current = new AtomicLong(-1);
        private final List<Long> shown = new CopyOnWriteArrayList<>();
        private final List<Long> stamps = new ArrayList<>();

        Probe(String title) {
            Shell[] made = new Shell[1];
            SwtMultiViewer[] multi = new SwtMultiViewer[1];
            ui(() -> {
                Display display = Display.getDefault();
                made[0] = new Shell(display, SWT.SHELL_TRIM);
                made[0].setText(title);
                made[0].setLayout(new FillLayout());
                made[0].setSize(1000, 800);
                made[0].setLocation(40, 40);
                multi[0] = new SwtMultiViewer(made[0], new ProbeHost(display), new SwtMultiViewer.Owner() {
                    @Override
                    public boolean isCurrent(ViewerInput input) {
                        return input.stamp() == current.get();
                    }

                    @Override
                    public void shown(ViewerInput input, ContentViewer contentViewer) {
                        if (contentViewer == viewer) {
                            shown.add(input.stamp());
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

        /** Loads a PDF with {@code terms} and waits until the viewer shows it. */
        ViewerInput show(String name, IStreamSource source, Set<String> terms) {
            long stamp = PROBE_STAMPS.incrementAndGet();
            ContentServer.get().openStamp(stamp);
            stamps.add(stamp);
            ViewerInput input = new ViewerInput(stamp, null, null, null, source, PdfJsContentViewer.TYPE,
                    PdfJsContentViewer.TYPE, terms, null, null, null, name);
            ui(() -> {
                current.set(stamp);
                viewers.load(input);
                return null;
            });
            waitFor("the probe viewer shows " + name, () -> shown.contains(stamp), LOAD_TIMEOUT_MS);
            return input;
        }

        /** Waits until pdf.js loaded the document of {@code input}, and answers the browser. */
        Browser waitLoaded(ViewerInput input) {
            Browser browser = ui(() -> viewer.surface().browser());
            assertNotNull("the web engine of the platform is missing", browser);
            try {
                waitFor("pdf.js loads " + input.name(), () -> ui(() -> viewer.shownInput() != null
                        && viewer.shownInput().stamp() == input.stamp() && viewer.loadedPages() > 0), LOAD_TIMEOUT_MS);
            } catch (AssertionError e) {
                Object state = HtmlViewerTest.eval(browser, "var a = window.PDFViewerApplication, s = window.__ipedPdf;" //$NON-NLS-1$
                        + " return JSON.stringify({phase: s && s.phase, reason: s && s.reason, violations: s && s.violations," //$NON-NLS-1$
                        + " app: !!a, task: !!(a && a.pdfLoadingTask), doc: !!(a && a.pdfDocument)," //$NON-NLS-1$
                        + " percent: a && a.loadingBar ? a.loadingBar.percent : null, url: String(location.href).replace(/[0-9a-f]{32}/, '<token>')});"); //$NON-NLS-1$
                throw new AssertionError(e.getMessage() + " (page: " + state + ")", e);
            }
            waitFor("the page of " + input.name() + " is idle", () -> "loaded".equals(HtmlViewerTest.eval(browser, //$NON-NLS-1$ //$NON-NLS-2$
                    "return window.__ipedPdf ? window.__ipedPdf.phase : null;")), LOAD_TIMEOUT_MS); //$NON-NLS-1$
            return browser;
        }

        @Override
        public void close() {
            for (long stamp : stamps) {
                ContentServer.get().retireStamp(stamp);
            }
            ui(() -> {
                viewers.dispose();
                if (!shell.isDisposed()) {
                    shell.dispose();
                }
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
    // helpers

    /**
     * PDFs of the case copy with text, at most {@code max} and
     * {@link #MAX_CASE_BYTES} each. The caller releases them
     * ({@link #release}): {@code getTempFile} writes a copy of each one to the
     * temporary folder of the JVM, which only {@code IItem.dispose} deletes.
     */
    private static List<IItem> casePdfs(int max) throws IOException {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        List<IItem> found = new ArrayList<>();
        MultiSearchResult result = new IPEDSearcher(session.getSource(),
                new org.apache.lucene.search.TermQuery(new org.apache.lucene.index.Term(IndexItem.CONTENTTYPE, "pdf"))) //$NON-NLS-1$
                .multiSearch();
        for (int i = 0; i < result.getLength() && found.size() < max; i++) {
            IItemId engineId = result.getItem(i);
            IItem item = access.resolve(new ItemId(engineId.getSourceId(), engineId.getId()));
            if (item == null) {
                continue;
            }
            if (item.isDir() || item.getMediaType() == null
                    || !PdfJsContentViewer.TYPE.equals(item.getMediaType().toString()) || item.getLength() == null
                    || item.getLength() > MAX_CASE_BYTES || item.getLength() < 1_000) {
                release(item);
                continue;
            }
            boolean kept = false;
            try {
                List<String> texts = PdfFixtures.pageTexts(item.getTempFile());
                if (!PdfFixtures.frequentWords(texts, 1).isEmpty()) {
                    found.add(item);
                    kept = true;
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.info("T136: {} skipped, PDFBox cannot read it: {}", item.getName(), e.toString()); //$NON-NLS-1$
            } finally {
                if (!kept) {
                    release(item);
                }
            }
        }
        return found;
    }

    /** Disposes an item of the case the test resolved: its temporary copy goes. */
    private static void release(IItem item) {
        try {
            item.dispose();
        } catch (RuntimeException e) {
            LOGGER.debug("T136: an item of the case copy was not released: {}", e.toString()); //$NON-NLS-1$
        }
    }

    /**
     * Whether a composite under {@code control} is {@code SWT.EMBEDDED} (the
     * AWT frame of the SWT_AWT bridge deleted in task T143), the web engines and the Office
     * viewer left aside: the {@code Browser} of Edge is an embedded composite
     * too, and so is the composite that holds the window of LibreOffice (task
     * T095, {@code OfficeContentViewer.HOST_ID}).
     */
    private static boolean embeddedUnder(Control control) {
        if (control == null || control.isDisposed() || control instanceof Browser
                || OfficeContentViewer.HOST_ID.equals(control.getData("org.eclipse.swtbot.widget.key"))) { //$NON-NLS-1$
            return false;
        }
        if (control instanceof Composite composite) {
            if ((composite.getStyle() & SWT.EMBEDDED) != 0) {
                return true;
            }
            for (Control child : composite.getChildren()) {
                if (embeddedUnder(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String json(String value) {
        return iped.rcp.viewers.web.BrowserShims.json(value);
    }

    private static RGB rgb(ImageData image, int x, int y) {
        return image.palette.getRGB(image.getPixel(x, y));
    }

    private static boolean dark(RGB rgb) {
        return rgb != null && (0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue) < 128;
    }

    /** An {@code rgb(...)} or {@code rgba(...)} of the computed style. */
    private static RGB css(String value) {
        String[] parts = value.replaceAll("[^0-9,.]", "").split(","); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        if (parts.length < 3) {
            return null;
        }
        return new RGB((int) Double.parseDouble(parts[0]), (int) Double.parseDouble(parts[1]),
                (int) Double.parseDouble(parts[2]));
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1;
        }
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))); //$NON-NLS-1$
    }

    private static void deleteTree(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            for (Path path : walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private void showPart(String partId) {
        ui(() -> window.getContext().get(EPartService.class).showPart(partId, PartState.ACTIVATE));
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("part " + partId + " is created as " + type.getSimpleName(), () -> { //$NON-NLS-1$ //$NON-NLS-2$
            object.set(ui(() -> {
                MPart part = window.getContext().get(EPartService.class).findPart(partId);
                return part == null ? null : part.getObject();
            }));
            return type.isInstance(object.get());
        }, LOAD_TIMEOUT_MS);
        return type.cast(object.get());
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(PdfViewerTest.class).getBundleContext();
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

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
