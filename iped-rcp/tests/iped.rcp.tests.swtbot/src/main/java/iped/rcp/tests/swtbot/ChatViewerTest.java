package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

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
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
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
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.Version;
import iped.engine.config.AnalysisConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.Item;
import iped.io.IStreamSource;
import iped.parsers.util.ChatUtil;
import iped.properties.ExtraProperties;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ExternalOpenPolicy;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.html.AudioContentViewer;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.html.LinkContentViewer;
import iped.rcp.viewers.mail.EmailContentViewer;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.web.ContentServer;
import iped.rcp.viewers.web.WebSurface;
import iped.rcp.views.ResultsTablePart;
import iped.rcp.views.common.ExternalOpenUi;
import iped.utils.FileContentSource;

/**
 * Task T134 (inventory VW-04, VW-05, VW-31, VW-38, TA-05 and TA-06;
 * FR-011/FR-031) and the part of task T112 that needs the chat viewer
 * (inventory VW-15): the SWT viewers of the chats, of the previews with links
 * and of the audio card, over the web infrastructure of task T128, in the
 * workbench under test.
 * <ul>
 * <li>the preview elects them for the types of the legacy
 * {@code HtmlLinkViewer} and {@code AudioViewer}, over the HTML and e-mail
 * viewers for their subtypes;</li>
 * <li>the attachment boxes of a chat show the checked state of the case (the
 * first box of each hash, as the legacy sync), a click ({@code app.check})
 * sets the state through the {@code BookmarkService}, which posts the change
 * the results table shows, and a change made elsewhere (the service, "uncheck
 * all") checks and unchecks the boxes of the page; the boxes stay, the page
 * seeing the user agent of the legacy WebView;</li>
 * <li>an attachment opens outside as in the legacy viewer: the copy of the item
 * the query finds, the confirmation of the double-click policy, the legacy
 * message for a query that finds nothing; the page stays;</li>
 * <li>the hits of the chats and previews ({@code ipedHit-*}) are the hits of
 * the legacy highlight over the document the engine built, previous/next do
 * not wrap and the in-viewer search wraps with its "N/M"; the audio card has
 * the hits and no in-viewer search;</li>
 * <li>the messages selected in a chat ({@code msgApp}) go to the bookmarks of
 * the active item of the shared selection and come back marked when the chat
 * is shown again;</li>
 * <li>the chat scrolls to the element of an id and the preview with links to
 * the first element of a name, and the scroll request of a view reaches the
 * input of the selection it was made for, only;</li>
 * <li>the sticker of a Discord chat plays under the policy of the viewer
 * ({@code lottie-player.js}, which fetches its {@code data:} animation);</li>
 * <li>a page requests nothing from the network.</li>
 * </ul>
 * The pages are written in the shape of the parser generators, with the chat
 * template, style sheet, script and navigation controls of the parsers (the
 * case copy has no chat); the attachments are items of the case copy.
 * Pages that are not case items go through probe multi-viewers in a shell of
 * the test (stamps opened and retired in the local delivery by the test, the
 * services of the window) or through {@link ViewerLoadCoordinator#showContent};
 * the bookmark files of the case copy are put back
 * ({@link CaseBookmarkFiles}), and the launcher of {@link ExternalOpenUi} and
 * the double-click policy are replaced and put back by each test.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class ChatViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ChatViewerTest.class);

    private static final long LOAD_TIMEOUT_MS = 120_000;
    private static final long QUIET_MS = 2_000;
    /** Stamps of the probe pages, far above the stamps of the coordinators and of the other web viewer tests. */
    private static final AtomicLong PROBE_STAMPS = new AtomicLong(930_000_000_000_000_000L);
    private static final String TELEGRAM_CHAT = "application/x-telegram-chat"; //$NON-NLS-1$
    private static final String PREVIEW_WITH_LINKS = "application/x-preview-with-links"; //$NON-NLS-1$
    private static final String DISCORD_CHAT = "application/x-discord-chat"; //$NON-NLS-1$
    private static final String AUDIO = "audio/mpeg"; //$NON-NLS-1$
    private static final String UNKNOWN_HASH = "00000000000000000000000000000000"; //$NON-NLS-1$
    private static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    private static final String SYNCED = "return window.__ipedSyncDone === true;"; //$NON-NLS-1$
    private static final String BOXES = "return JSON.stringify(Array.prototype.map.call(" //$NON-NLS-1$
            + "document.getElementsByClassName('check'), function (b) { return [b.getAttribute('name'), b.checked]; }));"; //$NON-NLS-1$
    /** A minimal Lottie animation: one red square, 30 frames. */
    private static final String LOTTIE = "{\"v\":\"5.5.2\",\"fr\":30,\"ip\":0,\"op\":30,\"w\":100,\"h\":100,\"nm\":\"t134\"," //$NON-NLS-1$
            + "\"ddd\":0,\"assets\":[],\"layers\":[{\"ddd\":0,\"ind\":1,\"ty\":4,\"nm\":\"square\",\"sr\":1," //$NON-NLS-1$
            + "\"ks\":{\"o\":{\"a\":0,\"k\":100},\"r\":{\"a\":0,\"k\":0},\"p\":{\"a\":0,\"k\":[50,50,0]}," //$NON-NLS-1$
            + "\"a\":{\"a\":0,\"k\":[0,0,0]},\"s\":{\"a\":0,\"k\":[100,100,100]}},\"ao\":0," //$NON-NLS-1$
            + "\"shapes\":[{\"ty\":\"rc\",\"d\":1,\"s\":{\"a\":0,\"k\":[40,40]},\"p\":{\"a\":0,\"k\":[0,0]}," //$NON-NLS-1$
            + "\"r\":{\"a\":0,\"k\":0},\"nm\":\"rect\"},{\"ty\":\"fl\",\"c\":{\"a\":0,\"k\":[1,0,0,1]}," //$NON-NLS-1$
            + "\"o\":{\"a\":0,\"k\":100},\"r\":1,\"nm\":\"fill\"}],\"ip\":0,\"op\":30,\"st\":0,\"bm\":0}]}"; //$NON-NLS-1$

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
    // the viewers of the preview

    @Test
    public void a_thePreviewElectsTheChatAndAudioViewersForTheLegacyTypes() {
        List<ContentViewer> viewers = ui(() -> preview.multiViewer().viewers());
        for (String type : LinkContentViewer.TYPES) {
            assertTrue(type, elect(viewers, type) instanceof LinkContentViewer);
        }
        // subtypes of the HTML family the chat viewer wins (registered after the HTML and e-mail viewers)
        assertTrue(elect(viewers, "application/x-ufed-chat-preview") instanceof LinkContentViewer); //$NON-NLS-1$
        for (String type : List.of("audio/mpeg", "audio/ogg", "audio/x-wav", "audio/opus")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
            assertTrue(type, elect(viewers, type) instanceof AudioContentViewer);
        }
        assertTrue(elect(viewers, "text/html") instanceof HtmlContentViewer); //$NON-NLS-1$
        assertTrue(elect(viewers, "message/rfc822") instanceof EmailContentViewer); //$NON-NLS-1$
        int link = indexOf(viewers, LinkContentViewer.class);
        int audio = indexOf(viewers, AudioContentViewer.class);
        assertTrue("the chat viewer after the e-mail viewers, as the legacy HtmlLinkViewer",
                link > indexOf(viewers, EmailContentViewer.class));
        assertTrue("the audio viewer after the chat viewer, as the legacy AudioViewer", audio > link);
    }

    // ------------------------------------------------------------------
    // the attachment boxes (VW-31)

    @Test
    public void b_theAttachmentBoxesShowAndSetTheCheckedStateOfTheCase() throws Exception {
        List<Listed> items = listedItems(3);
        assumeTrue("three files with distinct hashes in the listing of the case copy", items.size() == 3);
        Listed a = items.get(0);
        Listed b = items.get(1);
        Listed c = items.get(2);
        BookmarkService bookmarks = service(BookmarkService.class);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        CaseSession session = sessions.getSession();
        CaseBookmarkFiles saved = CaseBookmarkFiles.snapshot(session.getCasePaths());
        boolean[] before = { bookmarks.isChecked(a.id()), bookmarks.isChecked(b.id()), bookmarks.isChecked(c.id()) };
        List<IItemId> checkedBefore = bookmarks.getTotalChecked() <= 10_000 ? bookmarks.getCheckedItems() : null;
        AtomicInteger changes = new AtomicInteger();
        ServiceRegistration<EventHandler> counter = countBookmarkChanges(changes);
        try {
            ui(() -> {
                bookmarks.setChecked(a.id(), true);
                bookmarks.setChecked(b.id(), false);
                bookmarks.setChecked(c.id(), false);
                return null;
            });
            String messages = line("t134b1", "Ana", "the first attachment", a.hash()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + line("t134b2", "Bob", "the second attachment", b.hash()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + line("t134b3", "Ana", "the first one again", a.hash()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + line("t134b4", "Bob", "the third attachment", c.hash()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + line("t134b5", "Ana", "not in the case", UNKNOWN_HASH); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            Path page = write("t134-boxes.html", chatPage("T134 boxes", messages)); //$NON-NLS-1$ //$NON-NLS-2$
            // the results part made (the table whose check column follows the change), the preview in front
            showPart(HtmlViewerTest.RESULTS_PART_ID);
            showPart(HtmlViewerTest.PREVIEW_PART_ID);
            long stamp = ui(() -> coordinator.showContent("t134-boxes.html", source(page), TELEGRAM_CHAT)); //$NON-NLS-1$
            LinkContentViewer viewer = waitPreviewShows(stamp, LinkContentViewer.class);
            Browser browser = ui(() -> viewer.surface().browser());
            assertNotNull("the web engine of the platform is missing", browser);
            HtmlViewerTest.waitPage(browser, stamp);
            waitSynced(browser);

            // the user agent of the legacy WebView: chat.js keeps the boxes
            assertTrue("the page sees JavaFX in the user agent",
                    String.valueOf(HtmlViewerTest.eval(browser, "return navigator.userAgent;")).contains("JavaFX")); //$NON-NLS-1$ //$NON-NLS-2$
            List<Box> boxes = boxes(browser);
            assertEquals("the boxes of the page stay: " + boxes, 5, boxes.size());
            assertEquals(List.of(new Box(a.hash(), true), new Box(b.hash(), false), new Box(a.hash(), false),
                    new Box(c.hash(), false), new Box(UNKNOWN_HASH, false)), boxes);
            assertEquals("the hashes in view", Set.of(a.hash(), b.hash(), c.hash(), UNKNOWN_HASH),
                    ui(() -> viewer.bridge().hashesInView()));

            // a click checks the item: the BookmarkService, the change, the results table
            int seen = changes.get();
            ui(() -> browser.execute("document.getElementsByName('" + b.hash() + "')[0].click();")); //$NON-NLS-1$ //$NON-NLS-2$
            waitFor("the click checks the item of the box", () -> bookmarks.isChecked(b.id()), LOAD_TIMEOUT_MS);
            waitFor("the change is posted", () -> changes.get() > seen, LOAD_TIMEOUT_MS);
            waitFor("the results table shows the item checked", () -> Boolean.TRUE.equals(tableChecked(b)), LOAD_TIMEOUT_MS);
            assertEquals("the boxes of the page", List.of(new Box(a.hash(), true), new Box(b.hash(), true),
                    new Box(a.hash(), false), new Box(c.hash(), false), new Box(UNKNOWN_HASH, false)), boxes(browser));

            // app.check of the page (the handler of the boxes), unchecking
            ui(() -> browser.execute("app.check('hash:" + b.hash() + "', false);")); //$NON-NLS-1$ //$NON-NLS-2$
            waitFor("app.check unchecks the item", () -> !bookmarks.isChecked(b.id()), LOAD_TIMEOUT_MS);
            waitFor("the results table shows the item unchecked", () -> Boolean.FALSE.equals(tableChecked(b)),
                    LOAD_TIMEOUT_MS);

            // a change made elsewhere checks the boxes of the page
            ui(() -> {
                bookmarks.setChecked(c.id(), true);
                return null;
            });
            waitFor("the box of an item checked elsewhere is checked",
                    () -> boxes(browser).contains(new Box(c.hash(), true)), LOAD_TIMEOUT_MS);
            ui(() -> {
                bookmarks.setChecked(a.id(), false);
                return null;
            });
            waitFor("both boxes of an item unchecked elsewhere are unchecked",
                    () -> !boxes(browser).contains(new Box(a.hash(), true)), LOAD_TIMEOUT_MS);

            // "uncheck all" unchecks every box
            if (checkedBefore != null) {
                ui(() -> {
                    bookmarks.setChecked(a.id(), true);
                    return null;
                });
                waitFor("the boxes of the item checked again", () -> boxes(browser).contains(new Box(a.hash(), true)),
                        LOAD_TIMEOUT_MS);
                bookmarks.clearChecked(session);
                waitFor("uncheck all unchecks every box",
                        () -> boxes(browser).stream().noneMatch(Box::checked), LOAD_TIMEOUT_MS);
                LOGGER.info("T134 uncheck all: the boxes of the page followed"); //$NON-NLS-1$
            } else {
                LOGGER.info("T134: more than 10000 items checked in the case copy; the leg of uncheck all is skipped"); //$NON-NLS-1$
            }
            LOGGER.info("T134 boxes: {} changes posted, the boxes followed both ways", changes.get() - seen); //$NON-NLS-1$
        } finally {
            counter.unregister();
            if (checkedBefore != null) {
                bookmarks.clearChecked(session);
                bookmarks.setCheckedEngine(checkedBefore, true);
            }
            bookmarks.setChecked(a.id(), before[0]);
            bookmarks.setChecked(b.id(), before[1]);
            bookmarks.setChecked(c.id(), before[2]);
            bookmarks.flush();
            saved.restore();
        }
    }

    // ------------------------------------------------------------------
    // opening an attachment

    @Test
    public void c_anAttachmentOpensOutsideAsInTheLegacyViewer() throws Exception {
        List<Listed> items = listedItems(1);
        assumeTrue("a file with a hash in the listing of the case copy", !items.isEmpty());
        Listed a = items.get(0);
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
        try (Probe<LinkContentViewer> probe = new Probe<>("T134 attachments", new LinkContentViewer(), //$NON-NLS-1$
                LinkContentViewer::surface)) {
            String messages = line("t134c1", "Ana", "an attachment", a.hash()) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + line("t134c2", "Bob", "a lost one", UNKNOWN_HASH); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            Path page = write("t134-open.html", chatPage("T134 open", messages)); //$NON-NLS-1$ //$NON-NLS-2$
            ViewerInput input = probe.show("t134-open.html", source(page), TELEGRAM_CHAT, Set.of(), null); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            waitSynced(browser);
            Set<String> tempBefore = SystemTemp.names();
            ui(() -> browser.execute("document.querySelectorAll('a[onclick]')[0].click();")); //$NON-NLS-1$
            waitFor("the link opens the item of the case outside", () -> !launched.isEmpty(), LOAD_TIMEOUT_MS);
            Path opened = Path.of(launched.get(0));
            assertEquals("the file of the item found by its hash", a.item().getLength().longValue(), Files.size(opened));
            SystemTemp.assertCopyInTheSessionFolder(opened, tempBefore);
            Thread.sleep(QUIET_MS);
            assertEquals("the page of the chat stays (the link to the exported file does not navigate)",
                    input.stamp(), ui(() -> probe.viewer.shownInput().stamp()).longValue());
            assertTrue(String.valueOf(ui(browser::getUrl)).contains("/doc/" + input.stamp() + "/")); //$NON-NLS-1$ //$NON-NLS-2$

            // ASK_ALWAYS: the legacy confirmation; No opens nothing
            analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ASK_ALWAYS"); //$NON-NLS-1$
            launched.clear();
            ui(() -> browser.execute("document.querySelectorAll('a[onclick]')[0].click();")); //$NON-NLS-1$
            waitFor("ASK_ALWAYS asks first", () -> dialog(ExternalOpenUi.CONFIRM_DIALOG_ID) != null, LOAD_TIMEOUT_MS);
            dialog(ExternalOpenUi.CONFIRM_DIALOG_ID).bot().button(IDialogConstants.NO_LABEL).click();
            Thread.sleep(QUIET_MS);
            assertTrue("No opens nothing: " + launched, launched.isEmpty());

            // a query that finds nothing: the legacy message
            analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
            ui(() -> browser.execute("document.querySelectorAll('a[onclick]')[1].click();")); //$NON-NLS-1$
            waitFor("the legacy message of an attachment not found",
                    () -> dialog(ExternalOpenUi.NOT_FOUND_DIALOG_ID) != null, LOAD_TIMEOUT_MS);
            dialog(ExternalOpenUi.NOT_FOUND_DIALOG_ID).bot().button(IDialogConstants.OK_LABEL).click();
            assertTrue("nothing opens for a query that finds nothing", launched.isEmpty());
            // the copy of the item is in the session folder, which goes once the process ends (T229)
        } finally {
            ExternalOpenUi.setLauncher(savedLauncher);
            restorePolicy(analysis, savedPolicy);
        }
    }

    // ------------------------------------------------------------------
    // the hits (VW-38)

    @Test
    public void d_chatsAndPreviewsHighlightTheHitsOfTheLegacyViewer() throws Exception {
        List<Page> pages = new ArrayList<>();
        pages.add(new Page("t134-chat.html", write("t134-chat.html", chatPage("T134 iped chat", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                line("t134d1", "Ana iped", "Olá, a evidência do iped.", null) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        + line("t134d2", "Bob", "IPED no meio e no fim: iped", null) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        + line("t134d3", "Ana iped", "nada aqui", UNKNOWN_HASH) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        + line("t134d4", "Bob", "outra evidência, ipediped", null))), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                TELEGRAM_CHAT, terms("iped", "evidência"))); //$NON-NLS-1$ //$NON-NLS-2$
        pages.add(new Page("t134-links.html", write("t134-links.html", linksPage(40, "iped-file")), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                PREVIEW_WITH_LINKS, terms("iped", "file-1"))); //$NON-NLS-1$ //$NON-NLS-2$
        pages.add(new Page("t134-script.html", write("t134-script.html", utf8("<!DOCTYPE html><html><head>" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + "<meta charset=\"utf-8\"><script>var iped = 'iped in a script';</script>" //$NON-NLS-1$
                + "<style>.iped { color: red }</style></head><body><p class=\"iped\">iped</p>" //$NON-NLS-1$
                + "<details id=\"closed\"><summary>sum</summary><p>hidden iped</p></details></body></html>")), //$NON-NLS-1$
                "application/x-skype-conversation", terms("iped"))); //$NON-NLS-1$ //$NON-NLS-2$
        int total = 0;
        try (Probe<LinkContentViewer> probe = new Probe<>("T134 hits", new LinkContentViewer(), LinkContentViewer::surface)) { //$NON-NLS-1$
            for (Page page : pages) {
                ViewerInput input = probe.show(page.name(), source(page.file()), page.type(), page.terms(), null);
                Browser browser = probe.browser();
                HtmlViewerTest.waitPage(browser, input.stamp());
                waitSynced(browser);
                HtmlViewerTest.Highlight rcp = HtmlViewerTest.rcpHits(browser);
                HtmlViewerTest.Highlight legacy = HtmlViewerTest.LegacyHighlight
                        .of((String) HtmlViewerTest.eval(browser, HtmlViewerTest.SERIALIZE), input.highlightTerms());
                assertEquals(page.name() + ": hits of the legacy viewer " + legacy.texts() + ", of the RCP " + rcp.texts(),
                        legacy.count(), rcp.count());
                assertEquals(page.name() + ": the texts of the hits", legacy.texts(), rcp.texts());
                assertTrue(page.name() + " has hits", rcp.count() > 0);
                assertEquals(page.name() + ": the first hit is the current one", 0, current(browser));
                total += rcp.count();
                LOGGER.info("T134 page {}: {} hits, as the legacy highlight", page.name(), rcp.count()); //$NON-NLS-1$
            }
            assertEquals("the details holding a hit open", Boolean.TRUE,
                    HtmlViewerTest.eval(probe.browser(), "return document.getElementById('closed').open;")); //$NON-NLS-1$

            // previous/next without wrapping, the in-viewer search with wrapping and its N/M (VW-38)
            Page chat = pages.get(0);
            ViewerInput input = probe.show(chat.name(), source(chat.file()), chat.type(), terms("iped"), null); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            waitSynced(browser);
            int count = HtmlViewerTest.rcpHits(browser).count();
            assertTrue("the chat holds the term more than once", count > 2);
            HitNavigator hits = ui(probe.viewer::hits);
            assertNotNull(hits);
            assertEquals(HitNavigator.SUPPORT_QUERY_HITS, hits.support());
            assertTrue("the in-viewer search of the chats", ui(probe.viewer::supportsSearchInViewer));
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
            for (String expected : List.of("2/2", "1/2")) { //$NON-NLS-1$ //$NON-NLS-2$
                position.set(null);
                ui(() -> {
                    hits.nextSearchHit(true, (n, m) -> position.set(n + "/" + m)); //$NON-NLS-1$
                    return null;
                });
                waitFor("the search moves to " + expected + ", wrapping around", () -> expected.equals(position.get()),
                        10_000);
            }
        }
        LOGGER.info("T134 chats and previews: {} pages, {} hits, the same as the legacy highlight", pages.size(), total); //$NON-NLS-1$
    }

    @Test
    public void e_theAudioCardHighlightsTheTranscriptionAndPlaysOutside() throws Exception {
        List<Listed> items = listedItems(1);
        assumeTrue("a file with a hash in the listing of the case copy", !items.isEmpty());
        Listed a = items.get(0);
        Item audio = new Item();
        audio.getMetadata().set(ExtraProperties.TRANSCRIPT_ATTR, "Olá, a evidência do iped. Mais iped e IPED."); //$NON-NLS-1$
        audio.getMetadata().set(ExtraProperties.CONFIDENCE_ATTR, "0.87"); //$NON-NLS-1$
        audio.getMetadata().set(ExtraProperties.AUDIO_META_PREFIX + "xmpDM:duration", "125.3"); //$NON-NLS-1$ //$NON-NLS-2$
        audio.setType("mp3"); //$NON-NLS-1$
        audio.setHash(a.hash());
        List<String> launched = new CopyOnWriteArrayList<>();
        Predicate<String> savedLauncher = ExternalOpenUi.setLauncher(path -> {
            launched.add(path);
            return true;
        });
        Properties analysis = ConfigurationManager.get().findObject(AnalysisConfig.class).getConfiguration();
        String savedPolicy = analysis.getProperty(ExternalOpenPolicy.CONFIG_KEY);
        analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, "ALWAYS"); //$NON-NLS-1$
        try (Probe<AudioContentViewer> probe = new Probe<>("T134 audio", new AudioContentViewer(), //$NON-NLS-1$
                AudioContentViewer::surface)) {
            ViewerInput input = probe.show("t134.mp3", audio, AUDIO, terms("iped", "evidência"), null); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            String text = String.valueOf(HtmlViewerTest.eval(browser, "return document.body.innerText;")); //$NON-NLS-1$
            String title = Messages.getString("iped-viewer-messages", "AudioViewer.TranscriptionTitle"); //$NON-NLS-1$ //$NON-NLS-2$
            assertTrue("the card has the legacy title, the confidence, the duration and the type: " + text,
                    text.contains(title) && text.contains("[87%]") && text.contains("2m 5s") && text.contains("(mp3)")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            HtmlViewerTest.Highlight rcp = HtmlViewerTest.rcpHits(browser);
            HtmlViewerTest.Highlight legacy = HtmlViewerTest.LegacyHighlight
                    .of((String) HtmlViewerTest.eval(browser, HtmlViewerTest.SERIALIZE), input.highlightTerms());
            assertEquals("hits of the legacy viewer " + legacy.texts() + ", of the RCP " + rcp.texts(), legacy.count(),
                    rcp.count());
            assertEquals(4, rcp.count());
            HitNavigator hits = ui(probe.viewer::hits);
            assertNotNull("previous/next through the transcription", hits);
            assertFalse("no in-viewer search, as the legacy audio viewer", ui(probe.viewer::supportsSearchInViewer));
            ui(() -> {
                hits.next(true);
                return null;
            });
            waitFor("next moves through the transcription", () -> current(browser) == 1, 10_000);

            Set<String> tempBefore = SystemTemp.names();
            ui(() -> browser.execute("document.querySelector('a.play').click();")); //$NON-NLS-1$
            waitFor("the play button opens the item outside", () -> !launched.isEmpty(), LOAD_TIMEOUT_MS);
            Path opened = Path.of(launched.get(0));
            assertEquals("the file of the item of the hash", a.item().getLength().longValue(), Files.size(opened));
            SystemTemp.assertCopyInTheSessionFolder(opened, tempBefore);
        } finally {
            ExternalOpenUi.setLauncher(savedLauncher);
            restorePolicy(analysis, savedPolicy);
        }
    }

    // ------------------------------------------------------------------
    // the selected messages (T112, VW-15)

    @Test
    public void f_theMessagesSelectedInAChatGoToTheBookmarksOfTheSelectedItem() throws Exception {
        List<Listed> items = listedItems(1);
        assumeTrue("an item in the listing of the case copy", !items.isEmpty());
        Listed chat = items.get(0);
        BookmarkService bookmarks = service(BookmarkService.class);
        CaseSession session = service(ICaseSessionManager.class).getSession();
        List<String> ids = List.of("t134f1", "t134f2", "t134f3", "t134f4"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
        for (String id : ids) {
            assertFalse("no mark of this test left in the case copy: " + id, bookmarks.isChatMessageSelected(chat.id(), id));
        }
        CaseBookmarkFiles saved = CaseBookmarkFiles.snapshot(session.getCasePaths());
        StringBuilder messages = new StringBuilder();
        for (String id : ids) {
            messages.append(line(id, "Ana", "message " + id, null)); //$NON-NLS-1$ //$NON-NLS-2$
        }
        Path page = write("t134-messages.html", chatPage("T134 messages", messages.toString())); //$NON-NLS-1$ //$NON-NLS-2$
        try (Probe<LinkContentViewer> probe = new Probe<>("T134 messages", new LinkContentViewer(), //$NON-NLS-1$
                LinkContentViewer::surface)) {
            select(chat.id());
            ViewerInput input = probe.show("t134-messages.html", source(page), TELEGRAM_CHAT, Set.of(), null); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            waitSynced(browser);
            assertEquals("no line marked", 0, HtmlViewerTest.number(HtmlViewerTest.eval(browser,
                    "return document.querySelectorAll('#conversation .line.sel').length;"))); //$NON-NLS-1$

            // a click on a line selects the message of the chat (chat.js calls msgApp.selectMessage)
            ui(() -> browser.execute("document.getElementById('t134f2').click();")); //$NON-NLS-1$
            waitFor("the message is selected in the bookmarks of the chat",
                    () -> bookmarks.isChatMessageSelected(chat.id(), "t134f2"), LOAD_TIMEOUT_MS); //$NON-NLS-1$
            assertEquals("the counter of the chat", "1 / 1", //$NON-NLS-1$
                    HtmlViewerTest.eval(browser, "return document.getElementById('nav-counter').textContent;")); //$NON-NLS-1$

            // the chat shown again marks the selected message (legacy updateMessageSelection)
            ViewerInput again = probe.show("t134-messages.html", source(page), TELEGRAM_CHAT, Set.of(), null); //$NON-NLS-1$
            HtmlViewerTest.waitPage(browser, again.stamp());
            waitSynced(browser);
            assertEquals("the selected message comes back marked", "[\"t134f2\"]", //$NON-NLS-1$
                    HtmlViewerTest.eval(browser, "return JSON.stringify(Array.prototype.map.call(" //$NON-NLS-1$
                            + "document.querySelectorAll('#conversation .line.sel'), function (l) { return l.id; }));")); //$NON-NLS-1$
            assertEquals("the counter counts it", "1 / 1", //$NON-NLS-1$
                    HtmlViewerTest.eval(browser, "return document.getElementById('nav-counter').textContent;")); //$NON-NLS-1$

            // a second click unselects it
            ui(() -> browser.execute("document.getElementById('t134f2').click();")); //$NON-NLS-1$
            waitFor("the message is unselected", () -> !bookmarks.isChatMessageSelected(chat.id(), "t134f2"), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);

            // without an active item nothing is written (legacy without a last selected document)
            select(null);
            ui(() -> browser.execute("document.getElementById('t134f3').click();")); //$NON-NLS-1$
            Thread.sleep(QUIET_MS);
            assertFalse("no chat, no mark", bookmarks.isChatMessageSelected(chat.id(), "t134f3")); //$NON-NLS-1$
        } finally {
            for (String id : ids) {
                bookmarks.setChatMessageSelected(chat.id(), id, false);
            }
            bookmarks.flush();
            saved.restore();
        }
    }

    // ------------------------------------------------------------------
    // the scroll targets (TA-05, TA-06)

    @Test
    public void g_theChatScrollsToTheMessageAndThePreviewToTheEntryOfTheItem() throws Exception {
        StringBuilder lines = new StringBuilder();
        for (int i = 1; i <= 300; i++) {
            lines.append(line("t134g" + i, "Ana", "message " + i, null)); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }
        Path chat = write("t134-long-chat.html", chatPage("T134 long chat", lines.toString())); //$NON-NLS-1$ //$NON-NLS-2$
        Path links = write("t134-long-links.html", linksPage(300, "entry")); //$NON-NLS-1$ //$NON-NLS-2$
        try (Probe<LinkContentViewer> probe = new Probe<>("T134 scroll", new LinkContentViewer(), LinkContentViewer::surface)) { //$NON-NLS-1$
            // "go to chat": the element of the id of the message
            ViewerInput byId = probe.show("t134-long-chat.html", source(chat), TELEGRAM_CHAT, Set.of(), //$NON-NLS-1$
                    ViewerScroll.byId("t134g250")); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, byId.stamp());
            waitSynced(browser);
            waitFor("the chat scrolls to the message", () -> inView(browser, "document.getElementById('t134g250')"), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            assertTrue("the chat scrolled down", HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return Math.round(window.scrollY);")) > 0); //$NON-NLS-1$

            // "referenced by": the first element of the name of the entry
            ViewerInput byName = probe.show("t134-long-links.html", source(links), PREVIEW_WITH_LINKS, Set.of(), //$NON-NLS-1$
                    ViewerScroll.byName(linkName(240)));
            HtmlViewerTest.waitPage(browser, byName.stamp());
            waitSynced(browser);
            waitFor("the preview scrolls to the entry",
                    () -> inView(browser, "document.getElementsByName('" + linkName(240) + "')[0]"), LOAD_TIMEOUT_MS); //$NON-NLS-1$ //$NON-NLS-2$

            // without a target the page starts at the top
            ViewerInput none = probe.show("t134-long-links.html", source(links), PREVIEW_WITH_LINKS, Set.of(), null); //$NON-NLS-1$
            HtmlViewerTest.waitPage(browser, none.stamp());
            waitSynced(browser);
            assertEquals("no scroll", 0, HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return Math.round(window.scrollY);"))); //$NON-NLS-1$
        }

        // the request of a view reaches the input of its very selection, and that one only
        List<Listed> items = listedItems(2);
        assumeTrue("two items in the listing of the case copy", items.size() == 2);
        MApplication application = ui(() -> window.getContext().get(MApplication.class));
        SelectionContext requested = new SelectionContext(items.get(0).id(), List.of(items.get(0).id()),
                HtmlViewerTest.RESULTS_PART_ID);
        ui(() -> {
            application.getContext().set(ViewerScroll.KEY, ViewerScroll.of(requested, ViewerScroll.byId("t134-message"))); //$NON-NLS-1$
            application.getContext().set(UiEventTopics.SELECTION_KEY, requested);
            return null;
        });
        ViewerInput resolved = waitResolved(items.get(0).id());
        assertEquals("the target of the request of the selection", "id:t134-message", resolved.scrollTarget()); //$NON-NLS-1$
        select(items.get(1).id());
        assertNull("another selection has no target", waitResolved(items.get(1).id()).scrollTarget());
        select(items.get(0).id());
        assertNull("the same item selected again is another selection, without the old request",
                waitResolved(items.get(0).id()).scrollTarget());
    }

    // ------------------------------------------------------------------
    // the stickers of Discord and the network

    @Test
    public void h_theStickerOfADiscordChatPlaysUnderThePolicyOfTheViewer() throws Exception {
        String lottie;
        try (InputStream in = Version.class.getResourceAsStream("/iped/parsers/discord/lottie-player.js")) { //$NON-NLS-1$
            assumeTrue("the lottie player of the Discord parser is not in the wrapper", in != null);
            lottie = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (HtmlViewerTest.Trap trap = new HtmlViewerTest.Trap();
                Probe<LinkContentViewer> probe = new Probe<>("T134 Discord", new LinkContentViewer(), //$NON-NLS-1$
                        LinkContentViewer::surface)) {
            // the head of DiscordHTMLReport, with a sticker as it writes one
            String html = "<!DOCTYPE html>\n<HTML>\n<HEAD>\n <meta http-equiv=\"Content-Type\" content=\"text/html; charset=UTF-8\" />\n" //$NON-NLS-1$
                    + "<script>\n" + ChatUtil.readResourceAsString("js/chat.js") + "\n</script>\n" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + "<script>\n" + lottie + "\n</script>\n</HEAD>\n<BODY>\n<TABLE><tr><td>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<lottie-player src=\"data:application/json;base64, " //$NON-NLS-1$
                    + Base64.getEncoder().encodeToString(LOTTIE.getBytes(StandardCharsets.UTF_8))
                    + "\" background=\"transparent\"  speed=\"1\"  style=\"width: 300px; height: 300px;\" loop controls autoplay><lottie-player>" //$NON-NLS-1$
                    + "</td></tr></TABLE>\n<img src=\"" + trap.base() + "/sticker.png\">\n</BODY>\n</HTML>\n"; //$NON-NLS-1$ //$NON-NLS-2$
            Path page = write("t134-discord.html", utf8(html)); //$NON-NLS-1$
            ViewerInput input = probe.show("t134-discord.html", source(page), DISCORD_CHAT, Set.of(), null); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            waitFor("the sticker plays", () -> "true".equals(String.valueOf(HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "var p = document.querySelector('lottie-player');" //$NON-NLS-1$
                            + "return String(!!(p && p.shadowRoot && p.shadowRoot.querySelector('svg g')"
                            + " && p.currentState !== 'error' && p.currentState !== 'loading'));"))), //$NON-NLS-1$
                    LOAD_TIMEOUT_MS);
            LOGGER.info("T134 Discord sticker: state {}", HtmlViewerTest.eval(browser, //$NON-NLS-1$
                    "return document.querySelector('lottie-player').currentState;")); //$NON-NLS-1$
            Thread.sleep(QUIET_MS);
            assertEquals("no request reaches the network: " + trap.requests(), List.of(), trap.requests());

            // the policy of task T128 without data: in connect-src refuses the fetch of the animation
            String strict = ContentServer.CSP_WITH_PAGE_SCRIPTS.replace("connect-src swt: data:", "connect-src swt:"); //$NON-NLS-1$ //$NON-NLS-2$
            assertFalse("the policy lets the scripts fetch data: URLs", strict.equals(ContentServer.CSP_WITH_PAGE_SCRIPTS));
            long stamp = PROBE_STAMPS.incrementAndGet();
            ContentServer.get().openStamp(stamp);
            try {
                assertTrue(ContentServer.get().publishDocument(stamp,
                        ContentServer.Content.ofBytes(utf8(html), "text/html; charset=UTF-8"), strict)); //$NON-NLS-1$
                String url = ContentServer.get().documentUri(stamp).toString();
                ui(() -> {
                    probe.viewer.surface().setUrl(url);
                    return null;
                });
                waitFor("the page under the stricter policy loads", () -> String.valueOf(ui(browser::getUrl))
                        .contains("/doc/" + stamp + "/") //$NON-NLS-1$ //$NON-NLS-2$
                        && "complete".equals(HtmlViewerTest.eval(browser, "return document.readyState;")), //$NON-NLS-1$ //$NON-NLS-2$
                        LOAD_TIMEOUT_MS);
                waitFor("without data: in connect-src the sticker fails to load", () -> "error".equals( //$NON-NLS-1$
                        HtmlViewerTest.eval(browser, "var p = document.querySelector('lottie-player');" //$NON-NLS-1$
                                + "return p ? String(p.currentState) : null;")), //$NON-NLS-1$
                        LOAD_TIMEOUT_MS);
                LOGGER.info("T134 Discord sticker under the policy without data: in connect-src: state error"); //$NON-NLS-1$
            } finally {
                ContentServer.get().retireStamp(stamp);
            }
        }
    }

    @Test
    public void i_aChatPageRequestsNothing() throws Exception {
        try (HtmlViewerTest.Trap trap = new HtmlViewerTest.Trap();
                Probe<LinkContentViewer> probe = new Probe<>("T134 zero requests", new LinkContentViewer(), //$NON-NLS-1$
                        LinkContentViewer::surface)) {
            String remote = trap.base();
            String messages = line("t134i1", "Ana", "<img src=\"" + remote + "/img.png\">" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    + "<a id=\"away\" href=\"" + remote + "/page.html\">away</a>" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<span style=\"background-image: url('" + remote + "/bg.png')\">bg</span>", UNKNOWN_HASH) //$NON-NLS-1$ //$NON-NLS-2$
                    + "<link rel=\"stylesheet\" href=\"" + remote + "/style.css\">" //$NON-NLS-1$ //$NON-NLS-2$
                    + "<script>try { fetch('" + remote + "/fetch'); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                    + "try { var x = new XMLHttpRequest(); x.open('GET', '" + remote + "/xhr'); x.send(); } catch (e) {}" //$NON-NLS-1$ //$NON-NLS-2$
                    + "new Image().src = '" + remote + "/image';</script>"; //$NON-NLS-1$ //$NON-NLS-2$
            Path page = write("t134-requests.html", chatPage("T134 requests", messages)); //$NON-NLS-1$ //$NON-NLS-2$
            ViewerInput input = probe.show("t134-requests.html", source(page), TELEGRAM_CHAT, Set.of(), null); //$NON-NLS-1$
            Browser browser = probe.browser();
            HtmlViewerTest.waitPage(browser, input.stamp());
            waitSynced(browser);
            ui(() -> browser.execute("document.getElementById('away').click();")); //$NON-NLS-1$
            Thread.sleep(QUIET_MS);
            assertEquals("the page of the chat stays", input.stamp(), ui(() -> probe.viewer.shownInput().stamp()).longValue());
            assertEquals("no request reaches the network: " + trap.requests(), List.of(), trap.requests());
            LOGGER.info("T134 zero requests: {} connections without a request", trap.connectionsWithoutRequest()); //$NON-NLS-1$
        }
    }

    // ------------------------------------------------------------------
    // pages

    /** A chat page of the chat template of the parsers, with its style sheet, script and navigation controls. */
    private static byte[] chatPage(String title, String messages) {
        String page = ChatUtil.readResourceAsString("chat-html-template.txt") //$NON-NLS-1$
                .replace("${id}", title).replace("${favicon}", "") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                .replace("${css}", ChatUtil.readResourceAsString("css/chat.css")) //$NON-NLS-1$ //$NON-NLS-2$
                .replace("${javascript}", ChatUtil.readResourceAsString("js/chat.js")) //$NON-NLS-1$ //$NON-NLS-2$
                .replace("${topbarclass}", "").replace("${avatar}", "") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                .replace("${title}", title).replace("${navcontrols}", ChatUtil.getNavControls()) //$NON-NLS-1$ //$NON-NLS-2$
                .replace("${deleted}", "").replace("${messages}", messages); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return utf8(page);
    }

    /**
     * A message line as the Telegram generator writes it, with the check box
     * and the link of an attachment of hash {@code hash} (none for
     * {@code null}).
     */
    private static String line(String id, String from, String text, String hash) {
        StringBuilder line = new StringBuilder();
        line.append("<div class=\"line\" id=\"").append(id).append("\">") //$NON-NLS-1$ //$NON-NLS-2$
                .append("<div class=\"bbl\"><div class=\"aw\"><div class=\"awl\"></div></div><div class=\"incoming from\">") //$NON-NLS-1$
                .append("<span style=\"font-family: Arial; color: #b4c74b;\">").append(from).append("</span><br>") //$NON-NLS-1$ //$NON-NLS-2$
                .append(text).append("<br>"); //$NON-NLS-1$
        if (hash != null) {
            line.append("<input class=\"check\" type=\"checkbox\" onclick=\"app.check('hash:").append(hash) //$NON-NLS-1$
                    .append("', this.checked)\" name=\"").append(hash).append("\" />") //$NON-NLS-1$ //$NON-NLS-2$
                    .append("<div><a onclick=\"app.open('hash:").append(hash).append("')\" href=\"../../../../export/") //$NON-NLS-1$ //$NON-NLS-2$
                    .append(hash).append(".jpg\"><div class=\"imageImg\" title=\"Image\"></div></a></div><br>"); //$NON-NLS-1$
        }
        line.append("<span class=\"time\">2021-06-14 18:55:54 -03:00</span></div></div></div>\n"); //$NON-NLS-1$
        return line.toString();
    }

    /** A preview with links as the P2P parsers write it: a table whose rows are named by the hash of their entry. */
    private static byte[] linksPage(int rows, String label) {
        StringBuilder page = new StringBuilder("<!--Preview With Links-->\n<html><head><meta charset=\"UTF-8\"></head><body>" //$NON-NLS-1$
                + "<table><tr class=\"rh\"><td><b>#</b></td><td><b>Name</b></td></tr>\n"); //$NON-NLS-1$
        for (int i = 1; i <= rows; i++) {
            page.append("<tr class=\"").append(i % 2 == 0 ? "ra" : "rb").append("\" name=\"").append(linkName(i)) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    .append("\"><td>").append(i).append("</td><td>").append(label).append('-').append(i) //$NON-NLS-1$ //$NON-NLS-2$
                    .append(" <a onclick=\"app.open(&quot;hash:").append(linkName(i)).append("&quot;)\" href=\"../x/") //$NON-NLS-1$ //$NON-NLS-2$
                    .append(i).append(".bin\">link</a></td></tr>\n"); //$NON-NLS-1$
        }
        return utf8(page.append("</table></body></html>").toString()); //$NON-NLS-1$
    }

    /** The name of row {@code i} of {@link #linksPage}: an upper-case hash, as the parsers name the rows. */
    private static String linkName(int i) {
        return String.format("%032X", i * 7919L); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // the probe multi-viewer

    /**
     * A web viewer in a multi-viewer of its own, in a shell of the test: the
     * inputs carry the terms and the scroll target of the test, and their
     * stamps are opened in the local delivery here, as the coordinator opens
     * the stamps it publishes. Its host gives the services of the window (the
     * case session, the bookmarks, the event broker, the application with the
     * shared selection).
     */
    private final class Probe<V extends ContentViewer> implements AutoCloseable {

        final V viewer;
        final Shell shell;
        private final Function<V, WebSurface> surface;
        private final SwtMultiViewer viewers;
        private final AtomicLong current = new AtomicLong(-1);
        private final List<Long> shown = new CopyOnWriteArrayList<>();
        private final List<Long> stamps = new ArrayList<>();

        Probe(String title, V contentViewer, Function<V, WebSurface> surfaceOf) {
            viewer = contentViewer;
            surface = surfaceOf;
            Shell[] made = new Shell[1];
            SwtMultiViewer[] multi = new SwtMultiViewer[1];
            ui(() -> {
                Display display = Display.getDefault();
                made[0] = new Shell(display, SWT.SHELL_TRIM);
                made[0].setText(title);
                made[0].setLayout(new FillLayout());
                made[0].setSize(900, 700);
                made[0].setLocation(80, 80);
                multi[0] = new SwtMultiViewer(made[0], new WindowHost(display), new SwtMultiViewer.Owner() {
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

        /** Loads a page with {@code terms} and {@code scrollTarget} and waits until the viewer shows it. */
        ViewerInput show(String name, IStreamSource source, String type, Set<String> terms, String scrollTarget) {
            long stamp = PROBE_STAMPS.incrementAndGet();
            ContentServer.get().openStamp(stamp);
            stamps.add(stamp);
            ViewerInput input = new ViewerInput(stamp, null, null, null, source, type, type, terms, null, scrollTarget,
                    null, name);
            ui(() -> {
                current.set(stamp);
                viewers.load(input);
                return null;
            });
            waitFor("the probe viewer shows " + name, () -> shown.contains(stamp), LOAD_TIMEOUT_MS);
            return input;
        }

        Browser browser() {
            Browser browser = ui(() -> surface.apply(viewer).browser());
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

    /** Host of the probe multi-viewer: the display and the services of the main window, no chrome. */
    private final class WindowHost implements ViewerHost {

        private final Display display;

        WindowHost(Display display) {
            this.display = display;
        }

        @Override
        public Display getDisplay() {
            return display;
        }

        @Override
        public <T> T getService(Class<T> type) {
            return window.getContext().get(type);
        }

        @Override
        public void chromeChanged(ContentViewer contentViewer) {
            // no chrome
        }
    }

    // ------------------------------------------------------------------
    // helpers

    /** A file of the listing: its id, its row, the item and its hash. */
    private record Listed(ItemId id, int row, IItem item, String hash) {
    }

    /** One check box of a page: the hash it is named by and whether it is checked. */
    private record Box(String hash, boolean checked) {
    }

    private record Page(String name, Path file, String type, Set<String> terms) {
    }

    /**
     * The first {@code n} files of the listing with a hash, at most 5 MB, of
     * distinct hashes. The listing of the open case first: an earlier class
     * may leave the case just opened again with its listing still running
     * ({@code CaseSwitchTest}), and the result set of a session is never the
     * current one of the next (review of wave 6 lane C: since task T145 this
     * class can start before that listing ends, and its legs skipped).
     */
    private static List<Listed> listedItems(int n) {
        List<Listed> found = new ArrayList<>();
        Set<String> hashes = new HashSet<>();
        SearchService search = service(SearchService.class);
        waitFor("the open case is listed", () -> search.getCurrent() != null, LOAD_TIMEOUT_MS);
        ResultSet result = search.getCurrent();
        ItemAccessService access = service(ItemAccessService.class);
        for (int i = 0; result != null && i < result.size() && i < 300 && found.size() < n; i++) {
            IItemId engineId = result.result().getItem(i);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            IItem item = access.resolve(id);
            if (item != null && !item.isDir() && item.getHash() != null && !item.getHash().isBlank()
                    && item.getLength() != null && item.getLength() > 0 && item.getLength() < 5_000_000
                    && hashes.add(item.getHash())) {
                found.add(new Listed(id, i, item, item.getHash()));
            }
        }
        return found;
    }

    /** Counts every {@code bookmarks/CHANGED} published while registered (as {@code SearchBarTest} does). */
    private static ServiceRegistration<EventHandler> countBookmarkChanges(AtomicInteger changes) {
        BundleContext context = FrameworkUtil.getBundle(ChatViewerTest.class).getBundleContext();
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(EventConstants.EVENT_TOPIC, UiEventTopics.BOOKMARKS_CHANGED);
        return context.registerService(EventHandler.class, event -> changes.incrementAndGet(), properties);
    }

    /** The check boxes of the page, in document order. */
    private static List<Box> boxes(Browser browser) {
        List<Box> boxes = new ArrayList<>();
        for (JsonElement element : JsonParser.parseString(String.valueOf(HtmlViewerTest.eval(browser, BOXES)))
                .getAsJsonArray()) {
            JsonArray pair = element.getAsJsonArray();
            boxes.add(new Box(pair.get(0).isJsonNull() ? null : pair.get(0).getAsString(), pair.get(1).getAsBoolean()));
        }
        return boxes;
    }

    /** Waits until the sync of the viewer ran in the page (the boxes, the messages, the scroll). */
    private static void waitSynced(Browser browser) {
        waitFor("the sync of the page runs", () -> Boolean.TRUE.equals(HtmlViewerTest.eval(browser, SYNCED)),
                LOAD_TIMEOUT_MS);
    }

    /** Whether the element of {@code expression} is in the view of the page. */
    private static boolean inView(Browser browser, String expression) {
        Object inside = HtmlViewerTest.eval(browser, "var e = " + expression + "; if (!e) { return false; }" //$NON-NLS-1$ //$NON-NLS-2$
                + "var r = e.getBoundingClientRect(); return r.top >= 0 && r.bottom <= window.innerHeight;"); //$NON-NLS-1$
        return Boolean.TRUE.equals(inside);
    }

    private static int current(Browser browser) {
        return HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return window.__ipedHL.current();")); //$NON-NLS-1$
    }

    /** The viewer the multi-viewer elects for {@code type}: the last that supports it or a parent type. */
    private static ContentViewer elect(List<ContentViewer> viewers, String type) {
        return ui(() -> {
            ContentViewer elected = null;
            for (ContentViewer viewer : viewers) {
                if (SwtMultiViewer.supports(viewer, type)) {
                    elected = viewer;
                }
            }
            return elected;
        });
    }

    private static int indexOf(List<ContentViewer> viewers, Class<?> type) {
        for (int i = 0; i < viewers.size(); i++) {
            if (type.isInstance(viewers.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether the results table shows {@code item} checked, read on the row
     * of the listing where it was found (the table shows the rows of the
     * current result set; a change of the bookmarks clears its items, which
     * are filled again here); {@code null} when that row holds another item.
     */
    private Boolean tableChecked(Listed item) {
        // the table of the results part, shown or behind another tab (the finders of SWTBot see visible widgets)
        Table table = ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : findTable(main, ResultsTablePart.TABLE_WIDGET_ID);
        });
        assertNotNull("the results table of the main window", table);
        return ui(() -> {
            if (table.isDisposed() || item.row() >= table.getItemCount()) {
                return null;
            }
            TableItem row = table.getItem(item.row());
            // the rows of the results table hold the engine id of their item
            boolean same = row.getData() instanceof IItemId engineId && engineId.getSourceId() == item.id().sourceId()
                    && engineId.getId() == item.id().id();
            return same ? row.getChecked() : null;
        });
    }

    /** The table of the SWTBot id {@code id} under {@code control}, or {@code null}. UI thread. */
    private static Table findTable(org.eclipse.swt.widgets.Control control, String id) {
        if (control instanceof Table table && id.equals(table.getData(SWTBOT_KEY))) {
            return table;
        }
        if (control instanceof org.eclipse.swt.widgets.Composite composite) {
            for (org.eclipse.swt.widgets.Control child : composite.getChildren()) {
                Table found = findTable(child, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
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

    /** Waits until the coordinator published the input of {@code item}, and gives it. */
    private ViewerInput waitResolved(ItemId item) {
        AtomicReference<ViewerInput> input = new AtomicReference<>();
        waitFor("the viewers resolve " + item, () -> ui(() -> { //$NON-NLS-1$
            ViewerInput current = coordinator.currentInput();
            if (!coordinator.isPending() && current != null && item.equals(current.itemId())) {
                input.set(current);
                return true;
            }
            return false;
        }), LOAD_TIMEOUT_MS);
        return input.get();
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

    private static void restorePolicy(Properties analysis, String saved) {
        if (saved == null) {
            analysis.remove(ExternalOpenPolicy.CONFIG_KEY);
        } else {
            analysis.setProperty(ExternalOpenPolicy.CONFIG_KEY, saved);
        }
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

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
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
        BundleContext context = FrameworkUtil.getBundle(ChatViewerTest.class).getBundleContext();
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
