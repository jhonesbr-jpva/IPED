package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.index.MultiTerms;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.util.BytesRef;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.ExportFileTask;
import iped.properties.BasicProps;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ParentChat;
import iped.rcp.core.items.ViewerScroll;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;
import iped.rcp.viewers.html.LinkContentViewer;
import iped.rcp.viewers.part.PreviewViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * Task T153, leg TA-06 (inventory TA-06; the chat viewer of task T134): "Go to
 * chat" of the results context menu, over a case with chats, shows the chat of
 * a message in the chat viewer of the Preview and scrolls the chat to the
 * message, as the legacy {@code MenuListener.java:476-491} does
 * ({@code setElementIDToScroll} with the {@code PARENT_VIEW_POSITION} of the
 * message, then the chat loaded in the viewers).
 *
 * <p>
 * The case is synthetic (the case copy of the other classes has no chat): the
 * release ({@code -Diped.install.dir}) processes, in a new folder of the
 * temporary folder of the system, a folder with the WhatsApp databases of the
 * parser fixtures under the names the WhatsApp parser expects
 * ({@code msgstore.db} and {@code wa.db}, from
 * {@code iped-parsers-impl/src/test/resources/test-files}), with the default
 * configuration of the release and a home, a temporary folder and a log of
 * its own, so the {@code ~/.iped} of the user is not written. The class opens
 * that case in the workbench through the session service, as File ▸ Open Case
 * does once its folder is chosen, and opens the reference case
 * ({@code -Dcase.dir}) again at the end, with its bookmark files put back as
 * they were before its close ({@link CaseBookmarkFiles}), because the other
 * UI tests of the same workbench need it.
 * <ul>
 * <li>the chat with the most messages is shown from its top, and the message
 * with the lowest line is chosen; the chats of the fixtures are short, so on a
 * screen where the Preview shows the whole chat the main window is made lower
 * until that line is below the view (put back after the test);</li>
 * <li>"Go to chat" on that message, listed alone, publishes the chat with the
 * origin of "Go to chat" (DV-61), the coordinator gives the chat viewer of the
 * Preview ({@link LinkContentViewer}) the chat with the scroll target of the
 * id of the message ({@link ViewerScroll}), and the page scrolls to the line
 * of the message; the results keep their row;</li>
 * <li>the related items part made after "Go to chat" lists the related items
 * of the message (task T256).</li>
 * </ul>
 * Test code is outside FR-031 (research R17).
 */
public class GoToChatTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(GoToChatTest.class);

    private static final long UI_TIMEOUT_MS = 120_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;
    private static final Duration PROCESSING_TIMEOUT = Duration.ofMinutes(20);

    /** The parser fixtures of the source tree. */
    private static final String TEST_FILES = "iped-parsers/iped-parsers-impl/src/test/resources/test-files"; //$NON-NLS-1$

    /** The fixtures, by the names the WhatsApp parser expects. */
    private static final Map<String, String> FIXTURES = new LinkedHashMap<>();

    static {
        FIXTURES.put("msgstore.db", "test_whatsAppMsgStore.db"); //$NON-NLS-1$ //$NON-NLS-2$
        FIXTURES.put("wa.db", "test_whatsApp.db"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** The type of the messages the WhatsApp parser extracts ({@code WhatsAppParser.WHATSAPP_MESSAGE}). */
    private static final String WHATSAPP_MESSAGE = "message/x-whatsapp-message"; //$NON-NLS-1$

    /** The origin of the selection of "Go to chat" ({@code NavigationActions}). */
    private static final String GO_TO_CHAT_ORIGIN = "iped.rcp.views.results.goToChat"; //$NON-NLS-1$

    /** The sync of the chat viewer ran in the page (the boxes, the messages, the scroll). */
    private static final String SYNCED = "return window.__ipedSyncDone === true;"; //$NON-NLS-1$

    /** The id and the top, relative to the view, of each line of a chat page. */
    private static final String LINE_TOPS = "return JSON.stringify(Array.prototype.map.call(" //$NON-NLS-1$
            + "document.querySelectorAll('div.line[id]'), function (e) {" //$NON-NLS-1$
            + " return [e.id, Math.round(e.getBoundingClientRect().top)]; }));"; //$NON-NLS-1$

    private static Path work;
    private static Path chatCase;
    private static List<Path> referenceCase;
    private static CaseBookmarkFiles referenceFiles;
    /** Whether this class closed the reference case, which it then opens again. */
    private static boolean referenceClosed;
    /** Whether a failure keeps the folder of the case with chats, for its processing log (diagnostics). */
    private static boolean keepWork;

    /** The place of the main window, and whether it was maximized. */
    private record Placement(Rectangle bounds, boolean maximized) {
    }

    private final SWTBot bot = MainWindow.bot();
    /** The place of the main window before the test made it lower, or {@code null} when it did not. */
    private Placement placedBefore;
    private MWindow window;
    private PreviewViewerPart preview;
    private ViewerLoadCoordinator coordinator;

    @BeforeClass
    public static void processTheChatsAndOpenTheirCase() throws Exception {
        String install = System.getProperty("iped.install.dir"); //$NON-NLS-1$
        assumeTrue("set -Diped.install.dir=<release> to process the case with chats",
                install != null && !install.isBlank());
        Path installRoot = Path.of(install.trim()).toAbsolutePath().normalize();
        assumeTrue("no iped.jar in " + installRoot, Files.isRegularFile(installRoot.resolve("iped.jar")));
        String reference = System.getProperty(OpenRecentCasesTest.CASE_DIR_PROP);
        assumeTrue("set -Dcase.dir=<reference case>, opened again at the end", reference != null && !reference.isBlank());
        Map<String, Path> fixtures = new LinkedHashMap<>();
        for (Map.Entry<String, String> fixture : FIXTURES.entrySet()) {
            Path file = repositoryFile(fixture.getValue());
            assumeTrue("the parser fixture " + fixture.getValue() + " is not in the source tree", file != null);
            fixtures.put(fixture.getKey(), file);
        }
        ICaseSessionManager sessions = sessionManager();
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        referenceCase = sessions.getCasePaths();

        work = Files.createTempDirectory("iped-rcp-t153-chats-").toRealPath();
        Path evidence = Files.createDirectories(work.resolve("evidence"));
        for (Map.Entry<String, Path> fixture : fixtures.entrySet()) {
            Files.copy(fixture.getValue(), evidence.resolve(fixture.getKey()));
        }
        chatCase = work.resolve("case");
        long start = System.nanoTime();
        process(installRoot, evidence, chatCase, work);
        LOGGER.info("T153 TA-06: the release processed the WhatsApp fixtures into {} in {} s", chatCase,
                TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start));

        // the reference case closes (its bookmarks saved), and the case with chats opens
        referenceFiles = CaseBookmarkFiles.snapshot(referenceCase);
        sessions.close();
        referenceClosed = true;
        SearchBarDriver.openCase(MainWindow.bot(), List.of(chatCase), OPEN_TIMEOUT_MS);
    }

    /** The other UI tests of this workbench expect the reference case open. */
    @AfterClass
    public static void openTheReferenceCaseAgain() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        try {
            if (referenceClosed) {
                referenceClosed = false;
                ICaseSessionManager sessions = sessionManager();
                attempt(failures, () -> {
                    if (sessions.getState() == SessionState.READY) {
                        sessions.close();
                    }
                });
                // the reference case reads its bookmark files as they were before its close
                attempt(failures, () -> referenceFiles.restore());
                attempt(failures, () -> SearchBarDriver.openCase(MainWindow.bot(), referenceCase, OPEN_TIMEOUT_MS));
            }
        } finally {
            if (keepWork) {
                LOGGER.warn("T153 TA-06: the folder of the case with chats is kept for diagnostics: {}", work); //$NON-NLS-1$
            } else if (work != null) {
                closeStorageConnections(work);
                deleteTree(work);
            }
            work = null;
        }
        AssertionError error = null;
        if (!failures.isEmpty()) {
            error = new AssertionError("the reference case was not opened again");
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
        window = ui(() -> {
            Shell main = MainWindow.find();
            return main == null ? null : (MWindow) main.getData("modelElement"); //$NON-NLS-1$
        });
        assertNotNull("main window model not found", window);
        showPart(HtmlViewerTest.RESULTS_PART_ID);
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
    public void putTheWorkbenchBack() {
        try {
            if (placedBefore != null) {
                UIThreadRunnable.syncExec((VoidResult) () -> {
                    Shell shell = MainWindow.find();
                    shell.setBounds(placedBefore.bounds());
                    shell.setMaximized(placedBefore.maximized());
                });
            }
        } finally {
            if (window != null) {
                select(null);
                showPart(HtmlViewerTest.RELATED_PART_ID);
                showPart(HtmlViewerTest.RESULTS_PART_ID);
            }
        }
    }

    /**
     * TA-06: "Go to chat" on a WhatsApp message shows its chat in the chat
     * viewer of the Preview, scrolled to the line of the message.
     */
    @Test
    public void goToChatShowsTheChatScrolledToTheMessage() throws Exception {
        IPEDMultiSource source = sessionManager().getSession().getSource();
        Map.Entry<IItemId, List<IItemId>> chat = theLongestChat(source);
        ItemId chatId = new ItemId(chat.getKey().getSourceId(), chat.getKey().getId());

        // the chat from its top, in the Preview in front: the message with the lowest line
        showPart(HtmlViewerTest.PREVIEW_PART_ID);
        select(chatId);
        ViewerInput plain = waitChatShown(chatId, null, -1);
        assertNull("a plain selection has no scroll target", plain.scrollTarget());
        Browser browser = chatBrowser();
        HtmlViewerTest.waitPage(browser, plain.stamp());
        waitSynced(browser);
        assertEquals("the chat is shown from its top", 0, scrollY(browser));
        Map<String, Integer> tops = lineTops(browser);
        IItemId target = null;
        String position = null;
        int lowest = -1;
        for (IItemId message : chat.getValue()) {
            String id = ParentChat.positionIn(source.getItemByItemId(message));
            Integer top = id == null ? null : tops.get(id);
            if (top != null && top > lowest) {
                lowest = top;
                target = message;
                position = id;
            }
        }
        assertNotNull("the page of the chat must have a line of its messages: " + tops, target);
        String targetLine = position;
        int shownHeight = viewHeight(browser);
        lowerTheViewTo(browser, lowest);
        int viewHeight = viewHeight(browser);
        int targetTop = lineTops(browser).get(targetLine);
        LOGGER.info("T153 TA-06: chat {} with {} messages and {} lines, view of {} px ({} px before the window was"
                + " made lower); target message {}/{} at {} px", chatId, chat.getValue().size(), tops.size(),
                viewHeight, shownHeight, target.getSourceId(), target.getId(), targetTop);
        assertTrue("the line of the message, at " + targetTop + " px, must be below the view of " + viewHeight
                + " px", targetTop >= viewHeight);

        // "Go to chat" on the message, listed alone in the results table, in front of the Preview (the
        // same stack of the default layout: the hidden Preview resolves the selection, and shows it when
        // it comes to the front, AbstractViewerPart)
        select(null);
        showPart(HtmlViewerTest.RESULTS_PART_ID);
        SWTBotTable table = SearchBarDriver.runSearch(bot, BasicProps.ID + ":" + target.getId(), UI_TIMEOUT_MS); //$NON-NLS-1$
        assertEquals("the search lists the message alone", 1, table.rowCount());
        table.select(0);
        goToChat(table, chatId);
        assertEquals("the results keep their row (DV-61)", 1, table.rowCount());
        showPart(HtmlViewerTest.PREVIEW_PART_ID);
        ViewerInput input = waitChatShown(chatId, ViewerScroll.byId(targetLine), plain.stamp());
        assertEquals("the scroll target of the message (legacy setElementIDToScroll)",
                ViewerScroll.byId(targetLine), input.scrollTarget());
        Browser shown = chatBrowser();
        HtmlViewerTest.waitPage(shown, input.stamp());
        waitSynced(shown);
        waitFor("the chat scrolls to the line of the message",
                () -> inView(shown, "document.getElementById('" + targetLine + "')")); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue("the chat scrolled down to the message", scrollY(shown) > 0);
        LOGGER.info("T153 TA-06: \"Go to chat\" showed chat {} scrolled to {} px with the line {} in view", chatId,
                scrollY(shown), targetLine);
    }

    /**
     * Task T256 (inventory TA-01..TA-04 and TA-06): the related items part made
     * after "Go to chat" lists the related items of the message, as the legacy
     * tables, which keep them while the viewers show the chat
     * ({@code MenuListener.java:476-491}, {@code FileProcessor} without
     * {@code listRelated}). With the part out of the rendering (e4 disposes it),
     * a message is highlighted and "Go to chat" chosen on it; the part comes
     * back (e4 makes it) and its tabs list the rows of the legacy tables for
     * the message, its chat alone in the parent tab. Without the fix they stay
     * empty. The same with the origin of the action over the reference case:
     * {@code AuxTablesTest}.
     */
    @Test
    public void theRelatedItemsPartMadeAfterGoToChatListsThoseOfTheMessage() throws Exception {
        IPEDMultiSource source = sessionManager().getSession().getSource();
        Map.Entry<IItemId, List<IItemId>> chat = theLongestChat(source);
        ItemId chatId = new ItemId(chat.getKey().getSourceId(), chat.getKey().getId());
        IItemId target = chat.getValue().get(0);
        ItemId message = new ItemId(target.getSourceId(), target.getId());
        showPart(HtmlViewerTest.RESULTS_PART_ID);
        SWTBotTable table = SearchBarDriver.runSearch(bot, BasicProps.ID + ":" + message.id(), UI_TIMEOUT_MS); //$NON-NLS-1$
        assertEquals("the search lists the message alone", 1, table.rowCount());

        // another part in front in the stack of the related items while they are gone
        showPart(ViewerPipelineTest.HITS_PART_ID);
        renderRelatedItems(false);
        try {
            table.select(0);
            goToChat(table, chatId);
        } finally {
            renderRelatedItems(true);
        }
        List<List<ItemId>> legacy = AuxTablesTest.legacyRows(source, message);
        for (int tab = 0; tab < legacy.size(); tab++) {
            int each = tab;
            List<ItemId> expected = legacy.get(tab);
            waitFor("the tab " + tab + " of the related items lists " + expected, //$NON-NLS-1$ //$NON-NLS-2$
                    () -> expected.equals(relatedItems(each)));
        }
        assertEquals("the parent tab lists the chat of the message", List.of(chatId),
                relatedItems(AuxTablesTest.PARENT_TAB));
        LOGGER.info("T256 TA-06: the related items part made after \"Go to chat\" on {} listed its related items: {}",
                message, legacy);
    }

    /** "Go to chat" on the highlighted message, until the shared selection is {@code chat}, with its origin. */
    private void goToChat(SWTBotTable table, ItemId chat) {
        table.contextMenu(Messages.getString("MenuClass.GoToChat", new Object[0])).click(); //$NON-NLS-1$
        waitFor("the shared selection is the chat, with the origin of \"Go to chat\"", () -> {
            SelectionContext shared = ui(() -> (SelectionContext) application().getContext()
                    .get(UiEventTopics.SELECTION_KEY));
            return shared != null && GO_TO_CHAT_ORIGIN.equals(shared.originPartId())
                    && chat.equals(shared.activeItem());
        });
    }

    // ------------------------------------------------------------------
    // the case

    /** The chat with the most messages of the case, with them; without a chat the test fails. */
    private static Map.Entry<IItemId, List<IItemId>> theLongestChat(IPEDMultiSource source) throws IOException {
        Map<IItemId, List<IItemId>> byChat = messagesByChat(source);
        if (byChat.isEmpty()) {
            keepWork = true;
        }
        assertFalse("the processing must extract WhatsApp messages with their chats (see " + work + "): "
                + describe(source), byChat.isEmpty());
        return byChat.entrySet().stream().max(Comparator.comparingInt(e -> e.getValue().size())).get();
    }

    /** The WhatsApp messages of the case that have a chat, by chat. */
    private static Map<IItemId, List<IItemId>> messagesByChat(IPEDMultiSource source) throws IOException {
        MultiSearchResult messages = whatsAppMessages(source);
        Map<IItemId, List<IItemId>> byChat = new LinkedHashMap<>();
        for (int i = 0; i < messages.getLength(); i++) {
            IItemId message = messages.getItem(i);
            if (!ParentChat.isEnabledFor(source.getItemByItemId(message))) {
                continue;
            }
            IItemId chat = ParentChat.chatOf(source, message);
            if (chat != null) {
                byChat.computeIfAbsent(chat, key -> new ArrayList<>()).add(message);
            }
        }
        return byChat;
    }

    /**
     * The WhatsApp messages of the case: the exact type in the doc values of
     * the content type (the indexed field is tokenized, so a term of the whole
     * type matches nothing).
     */
    private static MultiSearchResult whatsAppMessages(IPEDMultiSource source) throws IOException {
        IPEDSearcher searcher = new IPEDSearcher(source,
                SortedDocValuesField.newSlowExactQuery(BasicProps.CONTENTTYPE, new BytesRef(WHATSAPP_MESSAGE)));
        searcher.setRewritequery(false);
        return searcher.multiSearch();
    }

    /**
     * What the case has, for a failure message: the number of items, the
     * terms "whatsapp" and "chat" of the (tokenized) content type with the
     * number of items that have them, and the type, chat rule and parent of
     * the first WhatsApp messages.
     */
    private static String describe(IPEDMultiSource source) {
        StringBuilder text = new StringBuilder("items=" + source.getTotalItems()); //$NON-NLS-1$
        try {
            Terms terms = MultiTerms.getTerms(source.getReader(), BasicProps.CONTENTTYPE);
            if (terms != null) {
                TermsEnum each = terms.iterator();
                for (BytesRef term = each.next(); term != null; term = each.next()) {
                    String type = term.utf8ToString();
                    if (type.contains("whatsapp") || type.contains("chat")) { //$NON-NLS-1$ //$NON-NLS-2$
                        text.append(", term ").append(type).append('=').append(each.docFreq()); //$NON-NLS-1$
                    }
                }
            }
            MultiSearchResult messages = whatsAppMessages(source);
            text.append("; messages=").append(messages.getLength()); //$NON-NLS-1$
            for (int i = 0; i < Math.min(3, messages.getLength()); i++) {
                IItemId message = messages.getItem(i);
                var item = source.getItemByItemId(message);
                text.append("; ").append(message).append(" type=").append(item.getMediaType()) //$NON-NLS-1$ //$NON-NLS-2$
                        .append(" enabled=").append(ParentChat.isEnabledFor(item)) //$NON-NLS-1$
                        .append(" parent=").append(source.getAtomicSourceBySourceId(message.getSourceId()) //$NON-NLS-1$
                                .getParentId(message.getId()))
                        .append(" position=").append(ParentChat.positionIn(item)); //$NON-NLS-1$
            }
        } catch (IOException | RuntimeException e) {
            text.append("; ").append(e); //$NON-NLS-1$
        }
        return text.toString();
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

    /**
     * Processes {@code evidence} into {@code caseDir} with the release, as a
     * user of the CLI does, with the default configuration of the release and
     * a home, a temporary folder and a log of its own, so the {@code ~/.iped}
     * of the user is not written (as {@code MovedDataSourceDialogTest}).
     */
    private static void process(Path installRoot, Path evidence, Path caseDir, Path work) throws Exception {
        Path temp = Files.createDirectories(work.resolve("tmp")); //$NON-NLS-1$
        Path home = Files.createDirectories(work.resolve("home")); //$NON-NLS-1$
        Path log = work.resolve("processing.log"); //$NON-NLS-1$
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe); //$NON-NLS-1$ //$NON-NLS-2$
        Path java = Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe); //$NON-NLS-1$ //$NON-NLS-2$
        List<String> command = List.of(java.toString(), "-splash:" + work.resolve("no-splash.png"), //$NON-NLS-1$ //$NON-NLS-2$
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + temp, "-Djava.security.manager=allow", "-jar", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o", caseDir.toString(), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                "-log", log.toString(), "--nogui"); //$NON-NLS-1$ //$NON-NLS-2$
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true)
                .redirectOutput(work.resolve("processing-console.log").toFile()); //$NON-NLS-1$
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            builder.environment().put(variable, temp.toString());
        }
        builder.environment().put("PYTHONDONTWRITEBYTECODE", "1"); //$NON-NLS-1$ //$NON-NLS-2$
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
            throw new AssertionError("the processing did not end in " + PROCESSING_TIMEOUT + ": " + tail(log));
        }
        for (ProcessHandle handle : tree) {
            handle.onExit().get(30, TimeUnit.SECONDS);
        }
        process.getOutputStream().close();
        assertEquals("the processing must succeed: " + tail(log), 0, process.exitValue());
        assertTrue("the processing must create the case", Files.isDirectory(caseDir.resolve(IPEDSource.MODULE_DIR)));
    }

    /** The last lines of the processing log, for a failure message. */
    private static String tail(Path log) {
        try {
            List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
            return String.join("\n", lines.subList(Math.max(0, lines.size() - 30), lines.size())); //$NON-NLS-1$
        } catch (IOException | RuntimeException e) {
            return "(no processing log: " + e + ")"; //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Closes the connections to the storage databases ({@code storage-<n>.db})
     * of the cases under {@code folder} that the engine keeps for the whole
     * process: {@code ExportFileTask.storageCon}, a static cache filled when the
     * content of an item in the storage is read (the page of a chat), which the
     * close of a case does not empty (finding of wave 5, lane D, step 4). On
     * Windows the open databases keep the folder of the case from being deleted
     * until this JVM ends. Test code: the field is read by reflection, and only
     * the entries of the closed case with chats are taken out.
     */
    private static void closeStorageConnections(Path folder) {
        try {
            Field field = ExportFileTask.class.getDeclaredField("storageCon"); //$NON-NLS-1$
            field.setAccessible(true);
            Map<?, ?> storage = (Map<?, ?>) field.get(null);
            List<Object> connections = new ArrayList<>();
            synchronized (ExportFileTask.class) {
                storage.entrySet().removeIf(entry -> {
                    boolean ours = entry.getKey() instanceof File output
                            && output.toPath().toAbsolutePath().normalize().startsWith(folder);
                    if (ours && entry.getValue() instanceof Map<?, ?> byIndex) {
                        connections.addAll(byIndex.values());
                    }
                    return ours;
                });
            }
            for (Object connection : connections) {
                ((Connection) connection).close();
            }
        } catch (ReflectiveOperationException | SQLException | RuntimeException e) {
            LOGGER.warn("Could not close the storage connections of the case with chats under {}", folder, e); //$NON-NLS-1$
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        List<Path> left = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    left.add(path);
                }
            });
        } catch (IOException e) {
            LOGGER.warn("Could not delete the folder of the case with chats {}", root, e); //$NON-NLS-1$
        }
        if (!left.isEmpty()) {
            LOGGER.warn("T153 TA-06: {} files of the folder of the case with chats were not deleted: {}", //$NON-NLS-1$
                    left.size(), left);
        }
    }

    // ------------------------------------------------------------------
    // the preview

    /**
     * Waits until the Preview shows the chat {@code chat} with the chat viewer,
     * from an input newer than {@code afterStamp} with the scroll target
     * {@code target} ({@code null}: no target), and gives that input.
     */
    private ViewerInput waitChatShown(ItemId chat, String target, long afterStamp) {
        AtomicReference<ViewerInput> found = new AtomicReference<>();
        waitFor("the preview shows the chat " + chat + " with the chat viewer and the scroll target " + target, //$NON-NLS-1$ //$NON-NLS-2$
                () -> ui(() -> {
                    ContentViewer current = preview.multiViewer().currentViewer();
                    ViewerInput shown = preview.multiViewer().shownInput();
                    if (current instanceof LinkContentViewer && shown != null && chat.equals(shown.itemId())
                            && shown.stamp() > afterStamp && coordinator.isCurrent(shown)
                            && Objects.equals(target, shown.scrollTarget())) {
                        found.set(shown);
                        return true;
                    }
                    return false;
                }));
        return found.get();
    }

    /** The web engine of the chat viewer the Preview shows. */
    private Browser chatBrowser() {
        Browser browser = ui(() -> preview.multiViewer().currentViewer() instanceof LinkContentViewer viewer
                ? viewer.surface().browser()
                : null);
        assertNotNull("the web engine of the platform is missing", browser);
        return browser;
    }

    /** Waits until the sync of the chat viewer ran in the page. */
    private static void waitSynced(Browser browser) {
        waitFor("the sync of the page runs", () -> Boolean.TRUE.equals(HtmlViewerTest.eval(browser, SYNCED)));
    }

    /** Whether the element of {@code expression} is in the view of the page (as {@code ChatViewerTest}). */
    private static boolean inView(Browser browser, String expression) {
        Object inside = HtmlViewerTest.eval(browser, "var e = " + expression + "; if (!e) { return false; }" //$NON-NLS-1$ //$NON-NLS-2$
                + "var r = e.getBoundingClientRect(); return r.top >= 0 && r.bottom <= window.innerHeight;"); //$NON-NLS-1$
        return Boolean.TRUE.equals(inside);
    }

    /**
     * Makes the main window lower when the view of the chat reaches
     * {@code top}, the top of a line of the chat shown from its start, so the
     * line is below the view. The window keeps its width, so the lines keep
     * their places, and its height shrinks in the proportion that takes the view
     * to three quarters of {@code top}: what surrounds the Preview (the search
     * bar, the tabs) keeps its height, so the view gets at least that low.
     */
    private void lowerTheViewTo(Browser browser, int top) {
        int view = viewHeight(browser);
        if (view <= top) {
            return;
        }
        placedBefore = ui(() -> {
            Shell shell = MainWindow.find();
            return new Placement(shell.getBounds(), shell.getMaximized());
        });
        Rectangle bounds = placedBefore.bounds();
        int height = (int) ((long) bounds.height * top * 3 / (4L * view));
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Shell shell = MainWindow.find();
            shell.setMaximized(false);
            shell.setBounds(bounds.x, bounds.y, bounds.width, height);
        });
        waitFor("the window of " + height + " points leaves the line at " + top + " px below the view", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                () -> viewHeight(browser) <= top);
    }

    private static int viewHeight(Browser browser) {
        return HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return window.innerHeight;")); //$NON-NLS-1$
    }

    private static int scrollY(Browser browser) {
        return HtmlViewerTest.number(HtmlViewerTest.eval(browser, "return Math.round(window.scrollY);")); //$NON-NLS-1$
    }

    /** The top of each line of the chat page, relative to the view, by the id of the line. */
    private static Map<String, Integer> lineTops(Browser browser) {
        Map<String, Integer> tops = new LinkedHashMap<>();
        for (JsonElement element : JsonParser.parseString(String.valueOf(HtmlViewerTest.eval(browser, LINE_TOPS)))
                .getAsJsonArray()) {
            JsonArray pair = element.getAsJsonArray();
            tops.put(pair.get(0).getAsString(), pair.get(1).getAsInt());
        }
        return tops;
    }

    // ------------------------------------------------------------------
    // the workbench

    /** Publishes {@code item} as the selection of the results table, as a click on its row does ({@code null}: none). */
    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = item == null
                    ? new SelectionContext(null, List.of(), HtmlViewerTest.RESULTS_PART_ID)
                    : new SelectionContext(item, List.of(item), HtmlViewerTest.RESULTS_PART_ID);
            application().getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    private MApplication application() {
        return window.getContext().get(MApplication.class);
    }

    /** Takes the related items part out of the rendering (e4 disposes it), or puts it back (e4 makes it). */
    private void renderRelatedItems(boolean rendered) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().findPart(HtmlViewerTest.RELATED_PART_ID)
                .setToBeRendered(rendered));
    }

    /** The items the tab {@code tab} of the related items lists, in order. */
    private List<ItemId> relatedItems(int tab) {
        return AuxTablesTest.auxItems(ui(() -> {
            Control part = (Control) partService().findPart(HtmlViewerTest.RELATED_PART_ID).getWidget();
            return (Table) AuxTablesTest.descendant(part, CTabFolder.class).getItem(tab).getControl();
        }));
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
        });
        return type.cast(object.get());
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static ICaseSessionManager sessionManager() {
        BundleContext context = FrameworkUtil.getBundle(GoToChatTest.class).getBundleContext();
        ServiceReference<ICaseSessionManager> ref = context.getServiceReference(ICaseSessionManager.class);
        assertNotNull("ICaseSessionManager must be registered by iped.rcp.core", ref);
        return context.getService(ref);
    }

    private static <T> T ui(Result<T> action) {
        return UIThreadRunnable.syncExec(action);
    }

    private static void waitFor(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + UI_TIMEOUT_MS * 1_000_000;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("timed out (" + UI_TIMEOUT_MS + " ms): " + what); //$NON-NLS-1$ //$NON-NLS-2$
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting: " + what, e); //$NON-NLS-1$
            }
        }
    }

    /** What a step of the clean-up does. */
    private interface Step {
        void run() throws Exception;
    }

    /** Runs a step of the clean-up, collecting its failure, so the next steps still run. */
    private static void attempt(List<Throwable> failures, Step step) {
        try {
            step.run();
        } catch (Throwable t) {
            failures.add(t);
        }
    }
}
