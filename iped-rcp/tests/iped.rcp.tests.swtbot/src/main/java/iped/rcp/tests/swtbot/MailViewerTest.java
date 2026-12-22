package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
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
import iped.engine.config.AnalysisConfig;
import iped.engine.config.ConfigurationManager;
import iped.io.IStreamSource;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ExternalOpenPolicy;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.image.TiffContentViewer;
import iped.rcp.viewers.mail.AbstractMailViewer;
import iped.rcp.viewers.mail.EmailContentViewer;
import iped.rcp.viewers.mail.GeneratedMail;
import iped.rcp.viewers.mail.MsgContentViewer;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pdf.PdfJsContentViewer;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.views.common.ExternalOpenUi;
import iped.utils.FileContentSource;

/**
 * Task T135 (inventory VW-05, VW-33 and VW-38; FR-011/FR-031): the SWT e-mail
 * and Outlook message viewers of the preview, over the web infrastructure of
 * task T128, in the workbench under test.
 * <ul>
 * <li>the preview builds no JavaFX component any more: no
 * {@code JavaFX Application Thread} appears in the UI process while it shows
 * an HTML page, an e-mail and an Outlook message (step L2a of task T154; the
 * leg is skipped, with the reason, when an earlier class of the run already
 * started JavaFX, since it could then tell nothing: no part of the RCP does
 * since task T137 — the bridged map did until it, and the bridged metadata
 * viewer until task T131);</li>
 * <li>the hits the viewers highlight ({@code ipedHit-*}) are the hits of the
 * legacy {@code HtmlViewer} that the legacy {@code EmailViewer} and
 * {@code MsgViewer} extend: the legacy {@code highlightNode} — the legacy code
 * itself, as in {@code HtmlViewerTest} — over the document the web engine
 * built for each page of a fixed set of e-mails and Outlook messages (the
 * parser fixtures and generated messages), read back without the hits;</li>
 * <li>previous/next without wrapping and the in-viewer search with wrapping
 * and its "N/M";</li>
 * <li>the attachments open as in the legacy viewers: a link of an attachment
 * of an e-mail or of an Outlook message opens a copy of its bytes with its
 * true extension under the double-click policy (the confirmation of
 * {@code ASK_ALWAYS}, refused, opens nothing), and the page of the item
 * stays; a link of a partial attachment of an {@code .emlx}
 * ({@code app.open(true, query)}) opens the item of the case the query finds,
 * and the legacy message when it finds nothing;</li>
 * <li>a page requests nothing from the network: a loopback trap every remote
 * resource of an e-mail points to gets no request, and the local delivery
 * serves only the page and its parts; the inline {@code cid:} image is
 * shown;</li>
 * <li>e-mails and Outlook messages of the case copy show in the new viewers,
 * and the preview no longer registers the legacy fallback (task T136).</li>
 * </ul>
 * Messages that are not case items go through probe multi-viewers in a shell
 * of the test (inputs with the terms of the test, stamps opened and retired
 * in the local delivery by the test) or through
 * {@link ViewerLoadCoordinator#showContent}; the launcher of
 * {@link ExternalOpenUi} and the double-click policy are replaced and put
 * back by each test.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class MailViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MailViewerTest.class);

    private static final long LOAD_TIMEOUT_MS = 120_000;
    private static final long QUIET_MS = 2_000;
    /** Stamps of the probe pages, far above the stamps of the coordinators and of HtmlViewerTest. */
    private static final AtomicLong PROBE_STAMPS = new AtomicLong(920_000_000_000_000_000L);
    private static final String FX_THREAD = "JavaFX Application Thread"; //$NON-NLS-1$
    private static final String TEST_FILES = "iped-parsers/iped-parsers-impl/src/test/resources/test-files"; //$NON-NLS-1$
    private static final String EMAIL = "message/rfc822"; //$NON-NLS-1$
    private static final String MSG = "application/vnd.ms-outlook"; //$NON-NLS-1$
    private static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="; //$NON-NLS-1$
    private static final String CRLF = "\r\n"; //$NON-NLS-1$
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;
    private ViewerLoadCoordinator coordinator;
    private PreviewViewerPart preview;
    private final List<Path> files = new ArrayList<>();

    @Before
    public void openThePreview() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
        assertNotNull("main window model not found", window);
        showPart(HtmlViewerTest.PREVIEW_PART_ID);
        preview = part(HtmlViewerTest.PREVIEW_PART_ID, PreviewViewerPart.class);
        coordinator = ui(preview::coordinator);
        assertNotNull("the preview part must have a coordinator", coordinator);
        ui(() -> {
            coordinator.setViewerFixed(false);
            return null;
        });
    }

    @After
    public void restoreTheWorkbench() throws IOException {
        if (window != null) {
            select(null);
            showPart(HtmlViewerTest.RELATED_PART_ID);
            showPart(HtmlViewerTest.RESULTS_PART_ID);
        }
        for (Path file : files) {
            Files.deleteIfExists(file);
        }
    }

    // ------------------------------------------------------------------
    // the preview without JavaFX (step L2a of T154)

    @Test
    public void a_thePreviewStartsNoJavaFxForAnHtmlPageAnEmailAndAnOutlookMessage() throws Exception {
        Set<String> before = fxThreads();
        assumeFalse("JavaFX was started earlier in this JVM by another class of the run (no part of the RCP"
                + " starts it since T137), so this leg can tell nothing: " + before,
                !before.isEmpty());
        Path page = write("t135-fx-page.html", ascii("<!DOCTYPE html><html><head><meta charset=\"utf-8\">" //$NON-NLS-1$
                + "<title>T135 page</title></head><body><p>iped page</p></body></html>")); //$NON-NLS-1$
        Path mail = write("t135-fx-mail.eml", plainEmail()); //$NON-NLS-1$
        Path msg = repositoryFile("test_msgSample.msg"); //$NON-NLS-1$
        if (msg == null) {
            msg = write("t135-fx-corrupt.msg", ascii("not an Outlook message")); //$NON-NLS-1$ //$NON-NLS-2$
        }
        showPart(HtmlViewerTest.PREVIEW_PART_ID);
        long htmlStamp = ui(() -> coordinator.showContent("t135-fx-page.html", source(page), "text/html")); //$NON-NLS-1$ //$NON-NLS-2$
        waitPreviewShows(htmlStamp, HtmlContentViewer.class);
        long mailStamp = ui(() -> coordinator.showContent("t135-fx-mail.eml", source(mail), EMAIL)); //$NON-NLS-1$
        AbstractMailViewer email = waitPreviewShows(mailStamp, EmailContentViewer.class);
        HtmlViewerTest.waitPage(ui(() -> email.surface().browser()), mailStamp);
        Path msgFile = msg;
        long msgStamp = ui(() -> coordinator.showContent(msgFile.getFileName().toString(), source(msgFile), MSG));
        AbstractMailViewer outlook = waitPreviewShows(msgStamp, MsgContentViewer.class);
        HtmlViewerTest.waitPage(ui(() -> outlook.surface().browser()), msgStamp);
        Thread.sleep(QUIET_MS);
        Set<String> after = fxThreads();
        assertTrue("the preview started JavaFX: " + after, after.isEmpty());
        LOGGER.info("T135 preview without JavaFX: no '{}' before nor after the preview showed an HTML page, an e-mail" //$NON-NLS-1$
                + " and an Outlook message", FX_THREAD);
    }

    // ------------------------------------------------------------------
    // the hits of the legacy viewer (VW-38)

    @Test
    public void b_emailPagesHighlightTheHitsOfTheLegacyViewer() throws Exception {
        List<Fixture> fixtures = new ArrayList<>();
        fixtures.add(new Fixture("t135-plain.eml", write("t135-plain.eml", plainEmail()), EMAIL, //$NON-NLS-1$ //$NON-NLS-2$
                terms("iped", "evidência", "ação"))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        fixtures.add(new Fixture("t135-multipart.eml", write("t135-multipart.eml", multipartEmail()), EMAIL, //$NON-NLS-1$ //$NON-NLS-2$
                terms("iped", "anexo"))); //$NON-NLS-1$ //$NON-NLS-2$
        for (String name : List.of("test_rfc822", "test_rfc822Base64", "test_rfc822I18NHeaders", "test_rfc822Multipart", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                "test_rfc822Quoted")) { //$NON-NLS-1$
            Path file = repositoryFile(name);
            if (file != null) {
                fixtures.add(new Fixture(name, file, EMAIL, null));
            }
        }
        int total = compareHits(new EmailContentViewer(), "T135 e-mail hits", fixtures); //$NON-NLS-1$
        assertTrue("the fixtures have hits", total > 0);
    }

    @Test
    public void c_msgPagesHighlightTheHitsOfTheLegacyViewer() throws Exception {
        List<Fixture> fixtures = new ArrayList<>();
        for (String name : List.of("test_msgSample.msg", "test_msgSampleAttach.msg")) { //$NON-NLS-1$ //$NON-NLS-2$
            Path file = repositoryFile(name);
            if (file != null) {
                fixtures.add(new Fixture(name, file, MSG, null));
            }
        }
        assumeTrue("the Outlook messages of the parser fixtures are not in this source tree", !fixtures.isEmpty());
        int total = compareHits(new MsgContentViewer(), "T135 MSG hits", fixtures); //$NON-NLS-1$
        assertTrue("the fixtures have hits", total > 0);
    }

    @Test
    public void d_previousNextAndTheSearchInTheViewerOfAnEmail() throws Exception {
        Path mail = write("t135-nav.eml", plainEmail()); //$NON-NLS-1$
        try (Probe probe = new Probe("T135 navigation", new EmailContentViewer())) { //$NON-NLS-1$
            ViewerInput input = probe.show("t135-nav.eml", source(mail), EMAIL, terms("iped")); //$NON-NLS-1$ //$NON-NLS-2$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            int count = HtmlViewerTest.rcpHits(browser).count();
            assertEquals("the subject and the body hold the term", 4, count);
            assertEquals("the first hit is the current one", 0, current(browser));
            HitNavigator hits = ui(probe.viewer::hits);
            assertNotNull(hits);
            assertEquals(HitNavigator.SUPPORT_QUERY_HITS, hits.support());
            assertTrue("the in-viewer search of the legacy HTML family", ui(probe.viewer::supportsSearchInViewer));
            for (int i = 1; i < count; i++) {
                ui(() -> {
                    hits.next(true);
                    return null;
                });
                int expected = i;
                waitFor("next moves to hit " + i, () -> current(browser) == expected, 10_000);
            }
            ui(() -> {
                hits.next(true);
                return null;
            });
            Thread.sleep(500);
            assertEquals("next does not wrap (legacy scrollToNextHit)", count - 1, current(browser));

            AtomicReference<String> position = new AtomicReference<>();
            ui(() -> {
                hits.search("evidência", (n, m) -> position.set(n + "/" + m)); //$NON-NLS-1$ //$NON-NLS-2$
                return null;
            });
            waitFor("the in-viewer search reports N/M", () -> "1/2".equals(position.get()), 10_000); //$NON-NLS-1$
            position.set(null);
            ui(() -> {
                hits.nextSearchHit(true, (n, m) -> position.set(n + "/" + m)); //$NON-NLS-1$
                return null;
            });
            waitFor("the next hit of the search", () -> "2/2".equals(position.get()), 10_000); //$NON-NLS-1$
            position.set(null);
            ui(() -> {
                hits.nextSearchHit(true, (n, m) -> position.set(n + "/" + m)); //$NON-NLS-1$
                return null;
            });
            waitFor("the search wraps around", () -> "1/2".equals(position.get()), 10_000); //$NON-NLS-1$
        }
    }

    // ------------------------------------------------------------------
    // the attachments (VW-33)

    @Test
    public void e_theAttachmentsOfAnEmailOpenOutsideAsInTheLegacyViewer() throws Exception {
        Path mail = write("t135-attach.eml", multipartEmail()); //$NON-NLS-1$
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
        try (Probe probe = new Probe("T135 attachments", new EmailContentViewer())) { //$NON-NLS-1$
            ViewerInput input = probe.show("t135-attach.eml", source(mail), EMAIL, Set.of()); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            GeneratedMail page = ui(probe.viewer::shownMail);
            Map<String, Integer> links = attachmentLinks(browser);
            LOGGER.info("T135 attachment links of the e-mail: {}", links); //$NON-NLS-1$
            for (String name : List.of("loose.png", "relatório.txt")) { //$NON-NLS-1$ //$NON-NLS-2$
                assertTrue("the header lists " + name + ": " + links, links.containsKey(name));
                int index = links.get(name);
                GeneratedMail.Part part = page.parts().get(index);
                assertEquals(name, part.name());
                launched.clear();
                ui(() -> browser.execute("document.querySelectorAll('a[onclick]')[" + linkPosition(links, name) //$NON-NLS-1$
                        + "].click();")); //$NON-NLS-1$
                waitFor("the link of " + name + " opens the attachment outside", () -> !launched.isEmpty(),
                        LOAD_TIMEOUT_MS);
                Path opened = Path.of(launched.get(0));
                files.add(opened);
                String extension = name.substring(name.lastIndexOf('.'));
                assertTrue("a copy with the true extension " + extension + ": " + opened,
                        opened.getFileName().toString().endsWith(extension));
                assertArrayEquals("the copy has the bytes of the attachment, as the legacy viewer wrote them",
                        Files.readAllBytes(part.file().toPath()), Files.readAllBytes(opened));
                // the empty href reloads the page of the item, which the navigation veto lets pass
                HtmlViewerTest.waitPage(browser, input.stamp());
                assertEquals("the page of the item stays", input.stamp(), ui(() -> probe.viewer.shownInput().stamp()).longValue());
            }

            // ASK_ALWAYS: the legacy confirmation; No opens nothing
            analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ASK_ALWAYS"); //$NON-NLS-1$
            launched.clear();
            ui(() -> browser.execute("document.querySelectorAll('a[onclick]')[" + linkPosition(links, "loose.png") //$NON-NLS-1$ //$NON-NLS-2$
                    + "].click();")); //$NON-NLS-1$
            waitFor("ASK_ALWAYS asks first", () -> dialog(ExternalOpenUi.CONFIRM_DIALOG_ID) != null, LOAD_TIMEOUT_MS);
            SWTBotShell confirm = dialog(ExternalOpenUi.CONFIRM_DIALOG_ID);
            String question = ui(() -> {
                for (org.eclipse.swt.widgets.Control child : confirm.widget.getChildren()) {
                    String text = textOf(child);
                    if (text != null && text.contains("loose.png")) { //$NON-NLS-1$
                        return text;
                    }
                }
                return null;
            });
            assertNotNull("the confirmation names the attachment", question);
            confirm.bot().button(IDialogConstants.NO_LABEL).click();
            Thread.sleep(QUIET_MS);
            assertTrue("No opens nothing: " + launched, launched.isEmpty());
        } finally {
            ExternalOpenUi.setLauncher(savedLauncher);
            restorePolicy(analysis, savedPolicy);
        }
    }

    @Test
    public void f_aLinkOfAPartialAttachmentOpensTheItemTheQueryFinds() throws Exception {
        IItem target = firstFileWithHash();
        assumeTrue("no file item with a hash in the listing of the case copy", target != null);
        Path mail = write("t135-linked.eml", plainEmail()); //$NON-NLS-1$
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
        try (Probe probe = new Probe("T135 linked item", new EmailContentViewer())) { //$NON-NLS-1$
            ViewerInput input = probe.show("t135-linked.eml", source(mail), EMAIL, Set.of()); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            // the call of the link the legacy generator writes for a partial attachment found in the case
            Set<String> tempBefore = SystemTemp.names();
            ui(() -> browser.execute("app.open(true,'hash:" + target.getHash() + "');")); //$NON-NLS-1$ //$NON-NLS-2$
            waitFor("the query opens the item of the case outside", () -> !launched.isEmpty(), LOAD_TIMEOUT_MS);
            Path opened = Path.of(launched.get(0));
            assertEquals("the file of the item found by its hash", target.getLength().longValue(), Files.size(opened));
            SystemTemp.assertCopyInTheSessionFolder(opened, tempBefore);

            launched.clear();
            ui(() -> browser.execute("app.open(true,'hash:00000000000000000000000000000000');")); //$NON-NLS-1$
            waitFor("the legacy message of an attachment not found",
                    () -> dialog(ExternalOpenUi.NOT_FOUND_DIALOG_ID) != null, LOAD_TIMEOUT_MS);
            SWTBotShell notFound = dialog(ExternalOpenUi.NOT_FOUND_DIALOG_ID);
            String expected = Messages.getString("iped-viewer-messages", "HtmlLinkViewer.AttachNotFound"); //$NON-NLS-1$ //$NON-NLS-2$
            String shown = ui(() -> {
                for (org.eclipse.swt.widgets.Control child : notFound.widget.getChildren()) {
                    String text = textOf(child);
                    if (expected.equals(text)) {
                        return text;
                    }
                }
                return null;
            });
            assertEquals("the legacy text", expected, shown);
            notFound.bot().button(IDialogConstants.OK_LABEL).click();
            assertTrue("nothing opens for a query that finds nothing", launched.isEmpty());
        } finally {
            ExternalOpenUi.setLauncher(savedLauncher);
            restorePolicy(analysis, savedPolicy);
        }
    }

    @Test
    public void g_theAttachmentsOfAnOutlookMessageOpenOutside() throws Exception {
        Path msg = repositoryFile("test_msgSampleAttach.msg"); //$NON-NLS-1$
        assumeTrue("the Outlook message with attachments of the parser fixtures is not in this source tree", msg != null);
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
        try (Probe probe = new Probe("T135 MSG attachments", new MsgContentViewer())) { //$NON-NLS-1$
            ViewerInput input = probe.show(msg.getFileName().toString(), source(msg), MSG, Set.of());
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            GeneratedMail page = ui(probe.viewer::shownMail);
            assumeTrue("the Outlook message has no attachment with bytes", !page.parts().isEmpty());
            int links = HtmlViewerTest.number(HtmlViewerTest.eval(browser,
                    "return document.querySelectorAll('a[onclick^=\"app.open(\"]').length;")); //$NON-NLS-1$
            assertTrue("the header lists the attachments", links >= page.parts().size());
            ui(() -> browser.execute("document.querySelectorAll('a[onclick^=\"app.open(0)\"]')[0].click();")); //$NON-NLS-1$
            waitFor("the link opens the first attachment outside", () -> !launched.isEmpty(), LOAD_TIMEOUT_MS);
            Path opened = Path.of(launched.get(0));
            files.add(opened);
            assertArrayEquals("the copy has the bytes of the attachment", Files.readAllBytes(page.parts().get(0).file().toPath()),
                    Files.readAllBytes(opened));
            HtmlViewerTest.waitPage(browser, input.stamp());
            LOGGER.info("T135 MSG attachment {} opened as {}", page.parts().get(0).name(), opened.getFileName()); //$NON-NLS-1$
        } finally {
            ExternalOpenUi.setLauncher(savedLauncher);
            restorePolicy(analysis, savedPolicy);
        }
    }

    // ------------------------------------------------------------------
    // no request (VW-29)

    @Test
    public void h_aPageOfAnEmailRequestsNothingButItsOwnParts() throws Exception {
        try (HtmlViewerTest.Trap trap = new HtmlViewerTest.Trap(); Probe probe = new Probe("T135 zero requests", new EmailContentViewer()); //$NON-NLS-1$
                UiLogCapture delivery = UiLogCapture.start(ContentServer.class, "DEBUG")) { //$NON-NLS-1$
            String target = trap.base();
            String html = "<html><head><link rel=\"stylesheet\" href=\"" + target + "/sheet.css\">" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<script src=\"" + target + "/script.js\"></script>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<script>window.__pageRan = true; try { fetch(\"" + target + "/inline-fetch\"); } catch (e) {}</script>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<style>body { background: url(\"" + target + "/background.png\") }</style></head>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<body><p>remote iped</p><img src=\"" + target + "/image.png\" alt=\"\">" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<img id=\"inline\" src=\"cid:inline1@iped\" alt=\"inline\">" //$NON-NLS-1$
                    + "<iframe src=\"" + target + "/frame\"></iframe><object data=\"" + target + "/object\"></object>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + "<video src=\"" + target + "/video.mp4\" preload=\"auto\"></video></body></html>"; //$NON-NLS-1$ //$NON-NLS-2$
            byte[] message = ascii("From: trap@example.com" + CRLF + "Subject: T135 zero requests" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                    + "MIME-Version: 1.0" + CRLF + "Content-Type: multipart/related; boundary=\"R\"" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                    + "--R" + CRLF + "Content-Type: text/html; charset=utf-8" + CRLF + CRLF + html + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                    + "--R" + CRLF + "Content-Type: image/png" + CRLF + "Content-ID: <inline1@iped>" + CRLF //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + "Content-Transfer-Encoding: base64" + CRLF + CRLF + PNG + CRLF + "--R--" + CRLF); //$NON-NLS-1$ //$NON-NLS-2$
            Path mail = write("t135-zero.eml", message); //$NON-NLS-1$
            ViewerInput input = probe.show("t135-zero.eml", source(mail), EMAIL, terms("iped")); //$NON-NLS-1$ //$NON-NLS-2$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            waitFor("the inline cid image is shown from its part", () -> HtmlViewerTest.number(HtmlViewerTest.eval(browser,
                    "var i = document.getElementById('inline'); return i && i.complete ? i.naturalWidth : 0;")) > 0, //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            Thread.sleep(4_000); // media, fonts and frames load lazily
            assertEquals("the scripts of the application run: the hit is highlighted", 1,
                    HtmlViewerTest.rcpHits(browser).count());
            List<String> requests = trap.requests();
            List<String> served = HtmlViewerTest.deliveryRequests(delivery.text());
            LOGGER.info("T135 zero requests: requests that reached the trap {}; connections without a request {};" //$NON-NLS-1$
                    + " requests of the local delivery {}", requests, trap.connectionsWithoutRequest(), served); //$NON-NLS-1$
            assertTrue("no resource and no script of the page reached the network: " + requests, requests.isEmpty());
            for (String request : served) {
                assertTrue("the delivery served only the page and its parts: " + served,
                        request.startsWith("doc/" + input.stamp() + "/ ") || request.startsWith("att/" + input.stamp() + "/") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                                || (request.startsWith("<no token> ") && request.endsWith(" 403"))); //$NON-NLS-1$ //$NON-NLS-2$
            }
            assertTrue("the delivery served the inline image: " + served,
                    served.stream().anyMatch(r -> r.startsWith("att/" + input.stamp() + "/") && r.endsWith(" 200"))); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
    }

    // ------------------------------------------------------------------
    // case items and the fallback (VW-09)

    @Test
    public void i_emailsAndOutlookMessagesOfTheCaseShowInTheNewViewers() throws Exception {
        showPart(HtmlViewerTest.RESULTS_PART_ID);
        List<String> report = new ArrayList<>();
        try {
            for (Map.Entry<String, Class<? extends AbstractMailViewer>> leg : Map.of("contentType:rfc822", //$NON-NLS-1$
                    (Class<? extends AbstractMailViewer>) EmailContentViewer.class, "contentType:\"vnd.ms-outlook\"", //$NON-NLS-1$
                    MsgContentViewer.class).entrySet()) {
                SearchBarDriver.runSearch(bot, leg.getKey(), LOAD_TIMEOUT_MS);
                List<ItemId> items = itemsOf(service(SearchService.class).getCurrent(), leg.getValue(), 3);
                if (items.isEmpty()) {
                    report.add(leg.getKey() + ": none"); //$NON-NLS-1$
                    continue;
                }
                showPart(HtmlViewerTest.PREVIEW_PART_ID);
                for (ItemId item : items) {
                    select(item);
                    AbstractMailViewer viewer = waitPreviewShowsItem(item, leg.getValue());
                    long stamp = ui(() -> viewer.shownInput().stamp());
                    Browser browser = ui(() -> viewer.surface().browser());
                    HtmlViewerTest.waitPage(browser, stamp);
                    assertEquals("the header block of the legacy generator", Boolean.TRUE,
                            HtmlViewerTest.eval(browser, "return document.querySelector('div.ipedtheme') !== null;")); //$NON-NLS-1$
                    report.add(leg.getKey() + " " + ui(() -> viewer.shownInput().name())); //$NON-NLS-1$
                }
                showPart(HtmlViewerTest.RESULTS_PART_ID);
            }
            LOGGER.info("T135 e-mails and Outlook messages of the case copy in the new viewers: {}", report); //$NON-NLS-1$
            assumeTrue("the case copy has no e-mail nor Outlook message: " + report,
                    report.stream().anyMatch(line -> !line.endsWith(": none"))); //$NON-NLS-1$
        } finally {
            select(null);
            showPart(HtmlViewerTest.RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", LOAD_TIMEOUT_MS); //$NON-NLS-1$
        }
    }

    @Test
    public void j_thePreviewHasNoLegacyFallbackSinceT136() {
        List<Class<?>> registered = ui(() -> preview.multiViewer().viewers().stream()
                .map(viewer -> (Class<?>) viewer.getClass()).collect(Collectors.toList()));
        // the e-mail viewer left the legacy fallback in T135 and the PDF viewer, the last
        // legacy viewer of the preview, in T136; T143 deleted the fallback with the bridge
        HtmlViewerTest.assertOnlySwtViewersAndNoFallback(registered);
        int html = registered.indexOf(HtmlContentViewer.class);
        int email = registered.indexOf(EmailContentViewer.class);
        int msg = registered.indexOf(MsgContentViewer.class);
        int pdf = registered.indexOf(PdfJsContentViewer.class);
        int tiff = registered.indexOf(TiffContentViewer.class);
        assertTrue("the legacy order HTML, e-mail, MSG, PDF, TIFF (ViewerController.java:105-137): " + registered,
                html >= 0 && email > html && msg > email && pdf > msg && tiff > pdf);
        // the types the SWT viewers take exactly (message/x-rfc822-mac goes to the e-mail viewer by its parent type)
        for (String type : List.of(EMAIL, "message/x-emlx", MSG)) { //$NON-NLS-1$
            ContentViewer elected = ui(() -> preview.multiViewer().viewers().stream()
                    .filter(viewer -> viewer.supports(type)).reduce((first, second) -> second).orElse(null));
            assertTrue(type + " is rendered by an SWT viewer: " + elected,
                    elected instanceof EmailContentViewer || elected instanceof MsgContentViewer);
        }
    }

    // ------------------------------------------------------------------
    // the hits

    /** A message of the fixed set; {@code null} terms: the two most frequent words of its page. */
    private record Fixture(String name, Path file, String type, Set<String> terms) {
    }

    /** Compares the hits of each fixture with the legacy highlight; the hits compared. */
    private int compareHits(AbstractMailViewer viewer, String title, List<Fixture> fixtures) throws Exception {
        int total = 0;
        List<String> report = new ArrayList<>();
        try (Probe probe = new Probe(title, viewer)) {
            for (Fixture fixture : fixtures) {
                Set<String> terms = fixture.terms();
                if (terms == null) {
                    ViewerInput plain = probe.show(fixture.name(), source(fixture.file()), fixture.type(), Set.of());
                    HtmlViewerTest.waitPage(probe.browser(), plain.stamp());
                    terms = frequentWords(probe.browser(), 2);
                }
                ViewerInput input = probe.show(fixture.name(), source(fixture.file()), fixture.type(), terms);
                Browser browser = probe.browser();
                HtmlViewerTest.waitPage(browser, input.stamp());
                HtmlViewerTest.Highlight rcp = HtmlViewerTest.rcpHits(browser);
                HtmlViewerTest.Highlight legacy = HtmlViewerTest.LegacyHighlight
                        .of((String) HtmlViewerTest.eval(browser, HtmlViewerTest.SERIALIZE), input.highlightTerms());
                assertEquals(fixture.name() + ": hits of the legacy viewer " + legacy.texts() + ", of the RCP " + rcp.texts(),
                        legacy.count(), rcp.count());
                assertEquals(fixture.name() + ": the texts of the hits", legacy.texts(), rcp.texts());
                if (rcp.count() > 0) {
                    assertEquals(fixture.name() + ": the first hit is the current one", 0, current(browser));
                }
                total += rcp.count();
                report.add(fixture.name() + terms + "=" + rcp.count()); //$NON-NLS-1$
            }
        }
        LOGGER.info("{}: {} (the hits of the legacy highlight)", title, report); //$NON-NLS-1$
        return total;
    }

    /** The {@code n} most frequent words of at least 5 letters of the text of the page, in lower case. */
    private static Set<String> frequentWords(Browser browser, int n) {
        String text = String.valueOf(HtmlViewerTest.eval(browser, "return document.body ? document.body.innerText : '';")); //$NON-NLS-1$
        Map<String, Integer> counts = new HashMap<>();
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) { //$NON-NLS-1$
            if (word.length() >= 5) {
                counts.merge(word, 1, Integer::sum);
            }
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer> comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(n).map(Map.Entry::getKey).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static int current(Browser browser) {
        return HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return window.__ipedHL.current();")); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // messages

    private static byte[] plainEmail() {
        return concat(ascii("From: =?UTF-8?Q?Jos=C3=A9?= <jose@example.com>" + CRLF + "To: Maria <maria@example.com>" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Subject: iped report" + CRLF + "Date: Mon, 7 Dec 2026 10:00:00 -0300" + CRLF + "MIME-Version: 1.0" + CRLF //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "Content-Type: text/plain; charset=windows-1252" + CRLF + "Content-Transfer-Encoding: 8bit" + CRLF + CRLF), //$NON-NLS-1$ //$NON-NLS-2$
                utf8("Olá, a evidência da ação iped." + CRLF + "Mais iped aqui, e IPED no fim." + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                        + "Outra evidência." + CRLF)); //$NON-NLS-1$
    }

    private static byte[] multipartEmail() {
        return concat(ascii("From: Ana <ana@example.com>" + CRLF + "To: Bob <bob@example.com>" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Subject: =?UTF-8?B?" + Base64.getEncoder().encodeToString(utf8("Anexos iped")) + "?=" + CRLF //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "MIME-Version: 1.0" + CRLF + "Content-Type: multipart/mixed; boundary=\"MIX\"" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "--MIX" + CRLF + "Content-Type: multipart/related; boundary=\"REL\"" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "--REL" + CRLF + "Content-Type: text/html; charset=utf-8" + CRLF + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "<html><body><p>HTML iped body, see the anexo <img src=\"cid:img1@iped\" alt=\"inline\"></p></body></html>" + CRLF //$NON-NLS-1$
                + "--REL" + CRLF + "Content-Type: image/png" + CRLF + "Content-ID: <img1@iped>" + CRLF //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "Content-Transfer-Encoding: base64" + CRLF + CRLF + PNG + CRLF + "--REL--" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "--MIX" + CRLF + "Content-Type: image/png; name=\"loose.png\"" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: attachment; filename=\"loose.png\"" + CRLF //$NON-NLS-1$
                + "Content-Transfer-Encoding: base64" + CRLF + CRLF + PNG + CRLF //$NON-NLS-1$
                + "--MIX" + CRLF + "Content-Type: text/plain; charset=utf-8" + CRLF //$NON-NLS-1$ //$NON-NLS-2$
                + "Content-Disposition: attachment; filename*=utf-8''relat%C3%B3rio.txt" + CRLF //$NON-NLS-1$
                + "Content-Transfer-Encoding: 8bit" + CRLF + CRLF), //$NON-NLS-1$
                utf8("Texto do anexo iped: evidência." + CRLF), ascii("--MIX--" + CRLF)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** The attachment links of the header of an e-mail page: name to part index. */
    private static Map<String, Integer> attachmentLinks(Browser browser) {
        String json = String.valueOf(HtmlViewerTest.eval(browser, "return JSON.stringify(Array.prototype.map.call(" //$NON-NLS-1$
                + "document.querySelectorAll('a[onclick]'), function (a) { return [a.textContent, a.getAttribute('onclick')]; }));")); //$NON-NLS-1$
        Map<String, Integer> links = new java.util.LinkedHashMap<>();
        for (com.google.gson.JsonElement element : com.google.gson.JsonParser.parseString(json).getAsJsonArray()) {
            com.google.gson.JsonArray pair = element.getAsJsonArray();
            String onclick = pair.get(1).getAsString();
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("app\\.open\\(false,(\\d+)\\)").matcher(onclick); //$NON-NLS-1$
            if (matcher.find()) {
                links.put(pair.get(0).getAsString(), Integer.valueOf(matcher.group(1)));
            }
        }
        return links;
    }

    /** The position of the link of {@code name} among the links with a handler of the page. */
    private static int linkPosition(Map<String, Integer> links, String name) {
        int position = 0;
        for (String key : links.keySet()) {
            if (key.equals(name)) {
                return position;
            }
            position++;
        }
        throw new AssertionError("no link of " + name);
    }

    // ------------------------------------------------------------------
    // the probe multi-viewer

    /**
     * A mail viewer in a multi-viewer of its own, in a shell of the test: the
     * inputs carry the terms of the test, and their stamps are opened in the
     * local delivery here, as the coordinator opens the stamps it publishes.
     * Its host gives the case session, which the links of a partial
     * attachment search.
     */
    private static final class Probe implements AutoCloseable {

        final AbstractMailViewer viewer;
        final Shell shell;
        private final SwtMultiViewer viewers;
        private final AtomicLong current = new AtomicLong(-1);
        private final List<Long> shown = new CopyOnWriteArrayList<>();
        private final List<Long> stamps = new ArrayList<>();

        Probe(String title, AbstractMailViewer mailViewer) {
            viewer = mailViewer;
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

        /** Loads a message with {@code terms} and waits until the viewer shows it. */
        ViewerInput show(String name, IStreamSource source, String type, Set<String> terms) {
            long stamp = PROBE_STAMPS.incrementAndGet();
            ContentServer.get().openStamp(stamp);
            stamps.add(stamp);
            ViewerInput input = new ViewerInput(stamp, null, null, null, source, type, type, terms, null, null, null,
                    name);
            ui(() -> {
                current.set(stamp);
                viewers.load(input);
                return null;
            });
            waitFor("the probe viewer shows " + name, () -> shown.contains(stamp), LOAD_TIMEOUT_MS);
            return input;
        }

        Browser browser() {
            Browser browser = ui(() -> viewer.surface().browser());
            assertNotNull("the web engine of the platform is missing", browser);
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

    /** Host of the probe multi-viewer: the display and the case session, no chrome. */
    private record ProbeHost(Display display) implements ViewerHost {
        @Override
        public Display getDisplay() {
            return display;
        }

        @Override
        public <T> T getService(Class<T> type) {
            return type == ICaseSessionManager.class ? service(type) : null;
        }

        @Override
        public void chromeChanged(ContentViewer contentViewer) {
            // no chrome
        }
    }

    // ------------------------------------------------------------------
    // helpers

    /** The live threads of JavaFX in this JVM (the application thread and the other toolkit threads). */
    private static Set<String> fxThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(Thread::isAlive).map(Thread::getName)
                .filter(name -> name.equals(FX_THREAD) || name.startsWith("QuantumRenderer") //$NON-NLS-1$
                        || name.startsWith("InvokeLaterDispatcher")) //$NON-NLS-1$
                .collect(Collectors.toCollection(java.util.TreeSet::new));
    }

    /** Waits until the preview shows the input of {@code stamp} with a viewer of {@code type}. */
    private <V extends ContentViewer> V waitPreviewShows(long stamp, Class<V> type) {
        AtomicReference<V> found = new AtomicReference<>();
        waitFor("the preview shows stamp " + stamp + " with " + type.getSimpleName(), () -> ui(() -> { //$NON-NLS-1$ //$NON-NLS-2$
            ContentViewer current = preview.multiViewer().currentViewer();
            ViewerInput shown = preview.multiViewer().shownInput();
            if (type.isInstance(current) && shown != null && shown.stamp() == stamp) {
                found.set(type.cast(current));
                return true;
            }
            return false;
        }), LOAD_TIMEOUT_MS);
        return found.get();
    }

    private <V extends AbstractMailViewer> V waitPreviewShowsItem(ItemId item, Class<V> type) {
        AtomicReference<V> found = new AtomicReference<>();
        waitFor("the preview shows " + item + " with " + type.getSimpleName(), () -> ui(() -> { //$NON-NLS-1$ //$NON-NLS-2$
            ContentViewer current = preview.multiViewer().currentViewer();
            ViewerInput shown = preview.multiViewer().shownInput();
            if (type.isInstance(current) && shown != null && item.equals(shown.itemId()) && coordinator.isCurrent(shown)
                    && type.cast(current).shownInput() != null && type.cast(current).shownInput().stamp() == shown.stamp()) {
                found.set(type.cast(current));
                return true;
            }
            return false;
        }), LOAD_TIMEOUT_MS);
        return found.get();
    }

    /** Items of {@code result} the mail viewer of {@code type} shows, at most {@code max}. */
    private static List<ItemId> itemsOf(ResultSet result, Class<? extends AbstractMailViewer> type, int max) {
        List<ItemId> found = new ArrayList<>();
        if (result == null) {
            return found;
        }
        ItemAccessService access = service(ItemAccessService.class);
        for (int i = 0; i < result.size() && i < 200 && found.size() < max; i++) {
            IItemId engineId = result.result().getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item == null || item.isDir() || item.getMediaType() == null || item.getViewFile() != null
                    || item.hasPreview() || item.getLength() == null || item.getLength() > 5_000_000) {
                continue;
            }
            String mediaType = item.getMediaType().toString();
            boolean email = mediaType.equals(EMAIL) || mediaType.equals("message/x-emlx"); //$NON-NLS-1$
            if (type == EmailContentViewer.class ? email : MSG.equals(mediaType)) {
                found.add(id);
            }
        }
        return found;
    }

    /** The first file of the listing with a hash and at most 5 MB, or {@code null}. */
    private static IItem firstFileWithHash() {
        ResultSet result = service(SearchService.class).getCurrent();
        ItemAccessService access = service(ItemAccessService.class);
        for (int i = 0; result != null && i < result.size() && i < 300; i++) {
            IItemId engineId = result.result().getItem(i);
            IItem item = access.resolve(new ItemId(engineId.getSourceId(), engineId.getId()));
            if (item != null && !item.isDir() && item.getHash() != null && !item.getHash().isBlank()
                    && item.getLength() != null && item.getLength() > 0 && item.getLength() < 5_000_000) {
                return item;
            }
        }
        return null;
    }

    /** The visible dialog whose shell has the SWTBot id {@code id}, or {@code null}. */
    private SWTBotShell dialog(String id) {
        for (SWTBotShell shell : bot.shells()) {
            boolean match = ui(() -> !shell.widget.isDisposed() && shell.widget.isVisible()
                    && id.equals(shell.widget.getData(SWTBOT_KEY)));
            if (match) {
                return shell;
            }
        }
        return null;
    }

    /** The text of a label of a dialog, looked for in its children. UI thread. */
    private static String textOf(org.eclipse.swt.widgets.Control control) {
        if (control instanceof org.eclipse.swt.widgets.Label label) {
            return label.getText();
        }
        if (control instanceof org.eclipse.swt.widgets.Composite composite) {
            for (org.eclipse.swt.widgets.Control child : composite.getChildren()) {
                String text = textOf(child);
                if (text != null && !text.isEmpty()) {
                    return text;
                }
            }
        }
        return null;
    }

    private static void restorePolicy(Properties analysis, String saved) {
        if (saved == null) {
            analysis.remove(ExternalOpenPolicy.CONFIG_KEY);
        } else {
            analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, saved);
        }
    }

    /** A file of the parser fixtures of the source tree, or {@code null} when the tree is not there. */
    private static Path repositoryFile(String name) {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath(); //$NON-NLS-1$
        while (base != null) {
            Path file = base.resolve(TEST_FILES).resolve(name);
            if (Files.isRegularFile(file)) {
                return file;
            }
            base = base.getParent();
        }
        return null;
    }

    private Path write(String name, byte[] bytes) throws IOException {
        Path file = Files.createTempFile("iped-rcp-" + name.replace('.', '-') + "-", name.substring(name.lastIndexOf('.'))); //$NON-NLS-1$ //$NON-NLS-2$
        Files.write(file, bytes);
        files.add(file);
        return file;
    }

    private static IStreamSource source(Path file) {
        return new FileContentSource(file.toFile());
    }

    private static Set<String> terms(String... terms) {
        return new LinkedHashSet<>(List.of(terms));
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] concat(byte[]... arrays) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] array : arrays) {
            out.writeBytes(array);
        }
        return out.toByteArray();
    }

    /** Publishes a selection like the results table (null: empty selection). */
    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = item == null ? new SelectionContext(null, List.of(), HtmlViewerTest.RESULTS_PART_ID)
                    : new SelectionContext(item, List.of(item), HtmlViewerTest.RESULTS_PART_ID);
            window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private <T> T part(String partId, Class<T> type) {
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

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(MailViewerTest.class).getBundleContext();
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
