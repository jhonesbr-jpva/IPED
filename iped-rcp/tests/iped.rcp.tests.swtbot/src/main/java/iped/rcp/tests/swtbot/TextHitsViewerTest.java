package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.MElementContainer;
import org.eclipse.e4.ui.model.application.ui.MUIElement;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.custom.ST;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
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
import iped.engine.task.index.IndexItem;
import iped.engine.task.index.IndexTask;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.HitsViewerPart;
import iped.rcp.viewers.part.TextViewerPart;
import iped.rcp.viewers.pipeline.ViewerLoadCoordinator;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.viewers.text.LuceneHitCollector;
import iped.rcp.viewers.text.TextDocument;
import iped.rcp.viewers.text.TextParseJob;
import iped.utils.LocalizedFormat;

/**
 * T129 (inventory VW-01, VW-36; research R17, spike S4): the SWT Text and Hits
 * parts in the running workbench, over the case copy.
 *
 * <ul>
 * <li>with a search whose term is in the content, selecting an item lists its
 * hits in the Hits part — created at startup and never shown before — with the
 * number of hits in the part label, the first hit selected and the searched
 * term highlighted in the rows, while the hidden Text part loads the same
 * document (VW-36);</li>
 * <li>choosing a hit brings the Text part forward with the caret on the hit,
 * and "next hit" in the Text part moves the selected row;</li>
 * <li>without highlight terms a hidden Text part does not load, and the Hits
 * part reads "No hits";</li>
 * <li>Ctrl+C in the text copies the whole lines of the selection, each with
 * the characters of its line break as spaces and ended by CRLF (legacy
 * {@code ATextViewer.java:235,256-275}); the test writes the system clipboard
 * and puts its former text back, and is skipped in a session that cannot write
 * the clipboard;</li>
 * <li>the text of an item of more than one block of 1,000,000 characters
 * appears block by block while the parse goes on, with its hits, as the legacy
 * viewer showed it ({@code TextParser.java:257-374}); a Cancel in the progress
 * window, when the parse lasts long enough for it to open, keeps the text read
 * until then;</li>
 * <li>a text of 100,000,000 characters (200 MB in the temporary file, fifty
 * times the 2,000,000-character cut of the bridged viewer) scrolls from end to
 * end while the UI thread never goes a second without processing events
 * (spike S4), also while it grows block by block in the widget;</li>
 * <li>a viewer disposed after its widget, as e4 closes a window, releases the
 * document it showed, with its temporary file.</li>
 * </ul>
 * The parity of the hits themselves (count, offsets, highlighted terms) with
 * the legacy highlighter is {@code TextHitsParityTest} of the parity harness.
 */
public class TextHitsViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(TextHitsViewerTest.class);

    static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables";
    static final String TEXT_PART_ID = "iped.rcp.viewers.part.text";
    static final String HITS_PART_ID = HitsViewerPart.PART_ID;

    /** A content term of many text items of the case. */
    private static final String HITS_SEARCH = "content:linux";
    private static final String HIT_TERM = "linux";

    private static final long TIMEOUT_MS = 120_000;
    /** SC-004: no freeze of the interface longer than one second. */
    private static final long MAX_UI_GAP_MS = 1_000;
    private static final int HEARTBEAT_MS = 50;
    /** Largest item the tests select (keeps the parse short). */
    private static final long MAX_ITEM_BYTES = 200_000;
    /** Items of the result looked at for the hits test. */
    private static final int HIT_CANDIDATES = 8;
    /** Characters of the large text (UTF-16 in the temporary file: 200 MB). */
    private static final long LARGE_TEXT_CHARS = 100_000_000L;
    private static final int LARGE_LINE_CHARS = 80;
    private static final int LARGE_BLOCK_CHARS = 1_000_000;
    private static final int CLIPBOARD_ATTEMPTS = 3;
    /** Longest text of the item whose text grows block by block (bounds the parse). */
    private static final long MAX_LARGE_ITEM_CHARS = 9_000_000L;
    /** SWTBot id of the Cancel button of the parse progress ({@code TextDocumentLoader.PROGRESS_CANCEL_ID}). */
    private static final String PROGRESS_CANCEL_ID = "iped.rcp.viewers.text.progress.cancel"; //$NON-NLS-1$
    private static final String CLIPBOARD_SENTINEL = "iped-t129-clipboard-sentinel"; //$NON-NLS-1$

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;

    @Before
    public void findTheWindow() {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
    }

    @After
    public void restoreTheWorkbench() {
        if (window != null) {
            showPart(RESULTS_PART_ID);
            SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    // ------------------------------------------------------------------
    // VW-01, VW-36: the hits list, the count, the navigation

    @Test
    public void hitsListTheFragmentsAndLeadTheText() {
        // the Text part exists, hidden behind the results; the Hits part is
        // not shown before its rows are checked
        showPart(TEXT_PART_ID);
        TextViewerPart textPart = part(TEXT_PART_ID, TextViewerPart.class);
        showPart(RELATED_PART_ID);
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, HITS_SEARCH, TIMEOUT_MS);
        List<ItemId> candidates = textItems(service(SearchService.class).getCurrent(), HIT_CANDIDATES);
        assumeTrue("no small text item among the first results of '" + HITS_SEARCH + "'", !candidates.isEmpty());
        HitsViewerPart hits = part(HITS_PART_ID, HitsViewerPart.class);
        assertFalse("the Hits part must not be the visible tab", isVisible(HITS_PART_ID));

        // an item with three hits or more, else the first one with a hit
        TextDocument document = null;
        ItemId withHits = null;
        for (ItemId candidate : candidates) {
            select(candidate);
            TextDocument listed = waitHitsListed(hits, candidate);
            if (listed.hitCount() >= 3) {
                document = listed;
                break;
            }
            if (withHits == null && listed.hitCount() > 0) {
                withHits = candidate;
            }
        }
        if (document == null && withHits != null) {
            select(withHits);
            document = waitHitsListed(hits, withHits);
        }
        assertNotNull("none of the first text items of '" + HITS_SEARCH + "' has a hit in its parsed text",
                document);
        TextDocument listed = document;
        int count = listed.hitCount();

        // the legacy dock title, the rows, the first hit selected
        String expected = LocalizedFormat.format(count) + " " + label("TextParserListener.hits"); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("label of the Hits part", expected, partLabel(HITS_PART_ID));
        assertEquals("rows of the hits list", count, (int) sync(() -> hits.table().getItemCount()));
        assertEquals("the first hit must be selected", 0, (int) sync(() -> hits.table().getSelectionIndex()));
        HitsViewerPart.Row row = sync(() -> HitsViewerPart.row(listed, 0));
        assertFalse("the row of a hit highlights its terms: " + row.text(), row.highlights().isEmpty());
        int[] range = row.highlights().get(0);
        String term = row.text().substring(range[0], range[0] + range[1]);
        assertTrue("highlighted '" + term + "' instead of the searched term",
                term.toLowerCase(Locale.ROOT).contains(HIT_TERM));

        // VW-36: the hidden Text part loaded the same document
        assertFalse("the Text part must still be hidden", isVisible(TEXT_PART_ID));
        waitUntil("the hidden Text part did not load the document of the hits",
                () -> sync(() -> textPart.textViewer().shownDocument() == listed));

        // choosing a hit brings the Text part forward with the caret on it
        showPart(HITS_PART_ID);
        int chosen = Math.min(1, count - 1);
        SWTBotTable table = bot.tableWithId(HitsViewerPart.TABLE_WIDGET_ID);
        table.select(chosen);
        waitUntil("choosing a hit did not bring the Text part forward",
                () -> TEXT_PART_ID.equals(selectedTabOf(TEXT_PART_ID)));
        waitUntil("the text did not move to hit " + chosen, () -> sync(() -> listed.currentHit() == chosen
                && textPart.textViewer().styledText().getCaretOffset() == listed.hitStart(chosen)));
        assertTrue("the Hits part must stay visible", isVisible(HITS_PART_ID));

        // "next hit" of the Text part moves the selected row
        if (chosen + 1 < count) {
            bot.toolbarButtonWithId(sync(() -> textPart.widgetId(AbstractViewerPart.NEXT_HIT))).click();
            waitUntil("next hit did not select the next row",
                    () -> sync(() -> hits.table().getSelectionIndex()) == chosen + 1);
            assertEquals("current hit after next", chosen + 1, (int) sync(listed::currentHit));
            assertEquals("caret after next", listed.hitStart(chosen + 1),
                    (int) sync(() -> textPart.textViewer().styledText().getCaretOffset()));
        }
        LOGGER.info("T129 hits: {} hits listed and navigated, label '{}'", count, expected);
    }

    @Test
    public void hiddenTextStaysIdleWithoutHits() throws InterruptedException {
        showPart(TEXT_PART_ID);
        TextViewerPart textPart = part(TEXT_PART_ID, TextViewerPart.class);
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        List<ItemId> items = plainTextItems(1);
        assumeTrue("the case has no small plain text item", !items.isEmpty());
        ItemId item = items.get(0);

        select(item);
        waitResolved(item);
        Thread.sleep(2_000);
        assertFalse("the Text part must be hidden", isVisible(TEXT_PART_ID));
        assertNull("a hidden Text part loaded an item without hits", sync(() -> textPart.multiViewer().shownInput()));
        assertNull("a hidden Text part holds a document", sync(() -> textPart.textViewer().shownDocument()));
        assertEquals("label of the Hits part without highlight terms", label("AppListener.NoHits"), //$NON-NLS-1$
                partLabel(HITS_PART_ID));

        // shown, it loads the item
        showPart(TEXT_PART_ID);
        waitTextShows(textPart, item);
    }

    // ------------------------------------------------------------------
    // the text grows block by block (legacy TextParser.java:257-374)

    @Test
    public void theTextOfALargeItemAppearsBlockByBlock() throws InterruptedException {
        showPart(TEXT_PART_ID);
        TextViewerPart textPart = part(TEXT_PART_ID, TextViewerPart.class);
        HitsViewerPart hits = part(HITS_PART_ID, HitsViewerPart.class);
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, HITS_SEARCH, TIMEOUT_MS);
        ItemId large = largeTextItem(service(SearchService.class).getCurrent());
        assumeTrue("no text item of more than one block of text among the first results of '" + HITS_SEARCH + "'",
                large != null);
        showPart(TEXT_PART_ID);

        select(large);
        TextDocument document = waitTextShows(textPart, large);
        int partial = sync(() -> textPart.textViewer().partialStatesShown());
        assertTrue("the text of " + large + " appeared only at the end of its parse", partial >= 1);
        assertTrue("a text of more than one block: " + document.textLength(),
                document.textLength() > TextParseJob.BLOCK_SIZE);
        assertFalse("the parse ended canceled", document.isCanceled());
        StyledText text = sync(() -> textPart.textViewer().styledText());
        assertEquals("characters in the widget", document.charCount(), (int) sync(text::getCharCount));
        assertEquals("lines in the widget", document.lineCount(), (int) sync(text::getLineCount));
        TextDocument listed = waitHitsListed(hits, large);
        assertTrue("the Hits part lists another document", listed == document);
        assertEquals("label of the Hits part", LocalizedFormat.format(document.hitCount()) + " " //$NON-NLS-1$
                + label("TextParserListener.hits"), partLabel(HITS_PART_ID)); //$NON-NLS-1$
        assertEquals("rows of the hits list", document.hitCount(), (int) sync(() -> hits.table().getItemCount()));
        LOGGER.info("T129 growth: {} characters of {} shown in {} steps before the end of the parse, {} hits",
                document.textLength(), large, partial, document.hitCount());
        // the next selection closes this document: what the Cancel is compared with
        String wholeText = sync(() -> document.parsedText(0, document.charCount()));
        long wholeLength = document.textLength();
        int wholeHits = document.hitCount();

        // a Cancel in the progress window keeps the text read until then
        select(large);
        Button cancel = waitProgressCancel(textPart, large);
        if (cancel == null) {
            LOGGER.info("T129 growth: the parse of {} ended before its progress window opened; Cancel not tried",
                    large);
            return;
        }
        UIThreadRunnable.syncExec((VoidResult) () -> {
            if (!cancel.isDisposed()) {
                Event click = new Event();
                cancel.notifyListeners(SWT.Selection, click);
            }
        });
        TextDocument kept = waitTextShows(textPart, large);
        TextDocument keptHits = waitHitsListed(hits, large);
        assertTrue("the Hits part lists another document after the Cancel", keptHits == kept);
        if (!kept.isCanceled()) {
            LOGGER.info("T129 growth: the parse of {} ended before the Cancel took effect", large);
            return;
        }
        assertTrue("the Cancel kept more text than the item has", kept.textLength() <= wholeLength);
        assertTrue("the Cancel kept more hits than the item has", kept.hitCount() <= wholeHits);
        String keptText = sync(() -> kept.parsedText(0, kept.charCount()));
        assertEquals("the kept text is not the start of the text", wholeText.substring(0, keptText.length()),
                keptText);
        assertEquals("characters in the widget after the Cancel", kept.charCount(),
                (int) sync(text::getCharCount));
        assertEquals("rows of the hits list after the Cancel", kept.hitCount(),
                (int) sync(() -> hits.table().getItemCount()));
        LOGGER.info("T129 growth: Cancel kept {} of {} characters and {} of {} hits", kept.textLength(),
                wholeLength, kept.hitCount(), wholeHits);
    }

    /**
     * The Cancel button of the parse progress of {@code item}, once it opens,
     * or {@code null} when the Text part shows the whole parse first.
     */
    private Button waitProgressCancel(TextViewerPart textPart, ItemId item) throws InterruptedException {
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            Button found = sync(() -> {
                for (Shell shell : Display.getDefault().getShells()) {
                    Button button = findButton(shell, PROGRESS_CANCEL_ID);
                    if (button != null && button.isVisible()) {
                        return button;
                    }
                }
                return null;
            });
            if (found != null) {
                return found;
            }
            boolean done = sync(() -> {
                ViewerInput current = coordinator.currentInput();
                ViewerInput input = textPart.multiViewer().shownInput();
                return current != null && input != null && !coordinator.isPending()
                        && current.stamp() == input.stamp() && item.equals(input.itemId())
                        && textPart.textViewer().shownStamp() == input.stamp()
                        && textPart.textViewer().isShowingComplete();
            });
            if (done) {
                return null;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("neither the progress of the parse of " + item + " nor its whole text showed up");
    }

    private static Button findButton(Composite parent, String id) {
        for (Control child : parent.getChildren()) {
            if (child instanceof Button button && id.equals(button.getData(AbstractViewerPart.SWTBOT_KEY))) {
                return button;
            }
            if (child instanceof Composite composite) {
                Button found = findButton(composite, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * The text item with the longest parsed text among the first results
     * whose text has more than one block of 1,000,000 characters and at most
     * {@value #MAX_LARGE_ITEM_CHARS} (bounds the parse; the longer the parse,
     * the likelier its progress window opens for the Cancel leg), or
     * {@code null}.
     */
    private static ItemId largeTextItem(ResultSet result) {
        IPEDMultiSource source = service(ICaseSessionManager.class).getSession().getSource();
        ItemId largest = null;
        long largestChars = 0;
        try {
            for (int row = 0; row < Math.min(result.size(), 20_000); row++) {
                IItemId engineId = result.result().getItem(row);
                Document doc = source.getReader().document(source.getLuceneId(engineId));
                String size = doc.get(IndexTask.TEXT_SIZE);
                String type = doc.get(IndexItem.CONTENTTYPE);
                if (size == null || type == null || !type.startsWith("text/")) { //$NON-NLS-1$
                    continue;
                }
                long chars = Long.parseLong(size);
                if (chars > TextParseJob.BLOCK_SIZE * 3L / 2 && chars <= MAX_LARGE_ITEM_CHARS && chars > largestChars) {
                    largest = new ItemId(engineId.getSourceId(), engineId.getId());
                    largestChars = chars;
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new AssertionError("could not read the text size of the results: " + e, e);
        }
        return largest;
    }

    // ------------------------------------------------------------------
    // Ctrl+C

    @Test
    public void ctrlCCopiesTheWholeLinesOfTheSelection() throws InterruptedException {
        showPart(RESULTS_PART_ID);
        SearchBarDriver.runSearch(bot, "", TIMEOUT_MS);
        showPart(TEXT_PART_ID);
        TextViewerPart textPart = part(TEXT_PART_ID, TextViewerPart.class);
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        InputRecorder inputs = new InputRecorder();
        UIThreadRunnable.syncExec((VoidResult) () -> coordinator.addListener(inputs));
        // the text of the developer's clipboard comes back at the end
        String savedClipboard = sync(TextHitsViewerTest::clipboardText);
        try {
            ItemId shownItem = null;
            int line = -1;
            for (ItemId item : plainTextItems(10)) {
                select(item);
                line = twoFilledLines(waitTextShows(textPart, item));
                if (line >= 0) {
                    shownItem = item;
                    break;
                }
            }
            assumeTrue("no plain text item with two consecutive lines of text", line >= 0);

            // part of two lines selected: both whole lines are copied
            Copy lines = copyWithCtrlC(textPart, line, line + 1, true);
            assertEquals("the Text part changed item; inputs " + inputs, shownItem, lines.item());
            assertEquals("Ctrl+C must copy the whole selected lines", lines.expected(), lines.copied());
            // legacy ATextViewer.java:235: the line break of the first line copied as a space
            String firstCopied = lines.copied().substring(0, lines.copied().indexOf("\r\n")); //$NON-NLS-1$
            assertTrue("the line break of line " + line + " was not copied as a space: '" + firstCopied + "'",
                    firstCopied.endsWith(" ")); //$NON-NLS-1$

            // no selection: the line of the caret
            Copy caretLine = copyWithCtrlC(textPart, line + 1, line + 1, false);
            assertEquals("the Text part changed item; inputs " + inputs, shownItem, caretLine.item());
            assertEquals("Ctrl+C without a selection copies the line of the caret", caretLine.expected(),
                    caretLine.copied());
            LOGGER.info("T129 Ctrl+C: lines {} and {} of {} copied with CRLF; viewer inputs {}", line, line + 1,
                    shownItem, inputs);
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> coordinator.removeListener(inputs));
            if (savedClipboard != null) {
                setClipboard(savedClipboard);
            }
        }
    }

    /**
     * What one Ctrl+C put on the clipboard and the lines it had to copy (each
     * followed by CRLF), read from the document shown at that moment.
     */
    private record Copy(String expected, String copied, ItemId item) {
    }

    /**
     * In one step of the UI thread: selects from the second character of line
     * {@code first} to the second character of line {@code last} (only puts
     * the caret there when {@code select} is false), sends Ctrl+C to the text
     * and reads the clipboard.
     */
    private static Copy copyWithCtrlC(TextViewerPart textPart, int first, int last, boolean select)
            throws InterruptedException {
        boolean writable = false;
        for (int attempt = 1; attempt <= CLIPBOARD_ATTEMPTS; attempt++) {
            if (!setClipboard(CLIPBOARD_SENTINEL)) {
                Thread.sleep(500); // another process holds the clipboard
                continue;
            }
            writable = true;
            Copy copy = sync(() -> {
                TextDocument document = textPart.textViewer().shownDocument();
                ViewerInput input = textPart.multiViewer().shownInput();
                StyledText text = textPart.textViewer().styledText();
                int start = document.lineStart(select ? first : last) + 1;
                text.setSelection(start, select ? document.lineStart(last) + 1 : start);
                Event event = new Event();
                event.keyCode = 'c';
                event.character = (char) 3;
                event.stateMask = SWT.MOD1;
                text.notifyListeners(SWT.KeyDown, event);
                StringBuilder expected = new StringBuilder();
                for (int line = first; line <= last; line++) {
                    expected.append(legacyCopy(document, line));
                }
                return new Copy(expected.toString(), clipboardText(), input == null ? null : input.itemId());
            });
            if (copy.copied() != null && !copy.copied().isEmpty() && !CLIPBOARD_SENTINEL.equals(copy.copied())) {
                return copy;
            }
            Thread.sleep(500); // another process held the clipboard
        }
        // a session without access to the system clipboard (sandboxed, no
        // interactive desktop) cannot run this leg
        assumeTrue("the system clipboard is not writable in this session", writable);
        throw new AssertionError("Ctrl+C put nothing on the clipboard in " + CLIPBOARD_ATTEMPTS + " attempts");
    }

    /** The inputs of the coordinator while a test runs, for its failure messages. UI thread. */
    private static final class InputRecorder implements ViewerLoadCoordinator.Listener {

        private final List<String> events = new CopyOnWriteArrayList<>();

        @Override
        public void inputChanged(ViewerInput input) {
            events.add("input " + input.stamp() + " " + input.itemId() + " from " + input.originPartId()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        }

        @Override
        public void inputPending(long stamp, String originPartId) {
            events.add("pending " + stamp + " from " + originPartId); //$NON-NLS-1$ //$NON-NLS-2$
        }

        @Override
        public String toString() {
            return events.toString();
        }
    }

    /**
     * First line ended by a line break of the text and followed by another
     * line, both with at least three characters; -1 for none.
     */
    private static int twoFilledLines(TextDocument document) {
        for (int line = 0; line + 1 < Math.min(document.lineCount(), 200); line++) {
            if (document.line(line).strip().length() >= 3 && document.line(line + 1).strip().length() >= 3
                    && parsedLine(document, line).endsWith("\n")) { //$NON-NLS-1$
                return line;
            }
        }
        return -1;
    }

    /** The text the parser gave for {@code line}: its own line break included, a break the document added not. */
    private static String parsedLine(TextDocument document, int line) {
        int next = line + 1 < document.lineCount() ? document.lineStart(line + 1) : document.charCount();
        return document.parsedText(document.lineStart(line), next);
    }

    /**
     * The legacy copy of {@code line} ({@code ATextViewer.java:235,256-275}):
     * the text of the row with {@code '\n'} and {@code '\r'} as spaces, then
     * CRLF.
     */
    private static String legacyCopy(TextDocument document, int line) {
        return parsedLine(document, line).replace('\n', ' ').replace('\r', ' ') + "\r\n"; //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // spike S4: 200 MB of text

    @Test
    public void aTextOfTwoHundredMegabytesScrollsWithoutFreezing() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t129-");
        TextDocument document = largeDocument(dir);
        AtomicReference<Shell> shell = new AtomicReference<>();
        AtomicReference<TextViewerPart.SwtTextViewer> viewer = new AtomicReference<>();
        Display display = Display.getDefault();
        try {
            assertEquals("text of the document", LARGE_TEXT_CHARS, document.textLength());
            // the reference the viewer takes over (released when it is disposed)
            assertTrue("the document was released", document.retain());
            UIThreadRunnable.syncExec((VoidResult) () -> {
                TextViewerPart.SwtTextViewer textViewer = probeViewer(display, "T129 large text", shell); //$NON-NLS-1$
                viewer.set(textViewer);
                textViewer.showDocument(document, 1);
            });
            StyledText text = sync(() -> viewer.get().styledText());
            assertEquals("characters in the widget", document.charCount(), (int) sync(text::getCharCount));
            assertEquals("lines in the widget", document.lineCount(), (int) sync(text::getLineCount));

            UiHeartbeat heartbeat = UiHeartbeat.start(display, HEARTBEAT_MS);
            long gap;
            try {
                scrollFromEndToEnd(text, viewer.get());
            } finally {
                gap = heartbeat.stopMillis();
            }
            LOGGER.info("T129 S4: {} characters in {} lines, longest UI thread gap {} ms (timer every {} ms)",
                    document.charCount(), document.lineCount(), gap, HEARTBEAT_MS);
            assertTrue("the UI thread went " + gap + " ms without processing events", gap < MAX_UI_GAP_MS);

            // the widget reads the end of the file, far beyond any 2,000,000-character cut
            int last = document.lineCount() - 2;
            assertEquals("a line at the end of the text", document.line(last), sync(() -> text.getLine(last)));
            assertEquals("current hit after ten 'next'", 10, (int) sync(document::currentHit));
            assertEquals("caret on the current hit", document.hitStart(10), (int) sync(text::getCaretOffset));
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                if (viewer.get() != null) {
                    viewer.get().dispose();
                }
                if (shell.get() != null && !shell.get().isDisposed()) {
                    shell.get().dispose();
                }
            });
            document.close();
        }
        assertTrue("the text file must go with the last reference", document.isReleased());
        deleteTree(dir);
    }

    /**
     * S4 while the text grows: the viewer shows the document from the start of
     * its parse, the {@value #LARGE_TEXT_CHARS} characters are appended block
     * by block, each announced to the UI thread as in the parse of the
     * viewers, and the widget shows them as they come; the first hit becomes
     * current as soon as it is there. Neither the growth nor the scroll that
     * follows may hold the UI thread for a second.
     */
    @Test
    public void aTextOfTwoHundredMegabytesGrowsAndScrollsWithoutFreezing() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t129-");
        Display display = Display.getDefault();
        // the blocks are announced on the UI thread, as the parse of the viewers does
        TextDocument.Builder builder = TextDocument.builder(dir, display::asyncExec);
        TextDocument document = builder.document();
        AtomicReference<Shell> shell = new AtomicReference<>();
        AtomicReference<TextViewerPart.SwtTextViewer> viewer = new AtomicReference<>();
        try {
            // the reference the viewer takes over (released when it is disposed)
            assertTrue("the document was released", document.retain());
            UIThreadRunnable.syncExec((VoidResult) () -> {
                TextViewerPart.SwtTextViewer textViewer = probeViewer(display, "T129 growing text", shell); //$NON-NLS-1$
                viewer.set(textViewer);
                // shown when the parse starts, before its first block
                textViewer.showDocument(document, 1);
            });
            StyledText text = sync(() -> viewer.get().styledText());
            assertEquals("characters in the widget before the first block", 0, (int) sync(text::getCharCount));

            UiHeartbeat heartbeat = UiHeartbeat.start(display, HEARTBEAT_MS);
            long growthGap;
            long started = System.nanoTime();
            try {
                appendLargeText(builder);
                builder.build(false);
                waitUntil("the widget did not show the whole text", () -> sync(() -> viewer.get().isShowingComplete()));
            } finally {
                growthGap = heartbeat.stopMillis();
            }
            long growthMillis = (System.nanoTime() - started) / 1_000_000;
            int partial = sync(() -> viewer.get().partialStatesShown());
            assertEquals("text of the document", LARGE_TEXT_CHARS, document.textLength());
            assertTrue("the widget showed the text only at the end of the parse", partial >= 2);
            assertEquals("characters in the widget", document.charCount(), (int) sync(text::getCharCount));
            assertEquals("lines in the widget", document.lineCount(), (int) sync(text::getLineCount));
            // legacy auto-selection: the first hit became current when it arrived, and the text went to it
            assertEquals("current hit while growing", 0, (int) sync(document::currentHit));
            assertEquals("caret on the first hit", document.hitStart(0), (int) sync(text::getCaretOffset));

            heartbeat = UiHeartbeat.start(display, HEARTBEAT_MS);
            long scrollGap;
            try {
                scrollFromEndToEnd(text, viewer.get());
            } finally {
                scrollGap = heartbeat.stopMillis();
            }
            LOGGER.info("T129 S4 growing: {} characters in {} lines appended in {} ms, {} blocks shown while"
                    + " growing; longest UI thread gap {} ms while growing and {} ms while scrolling (timer every"
                    + " {} ms)", document.charCount(), document.lineCount(), growthMillis, partial, growthGap,
                    scrollGap, HEARTBEAT_MS);
            assertTrue("the UI thread went " + growthGap + " ms without processing events while the text grew",
                    growthGap < MAX_UI_GAP_MS);
            assertTrue("the UI thread went " + scrollGap + " ms without processing events while scrolling",
                    scrollGap < MAX_UI_GAP_MS);
            int last = document.lineCount() - 2;
            assertEquals("a line at the end of the text", document.line(last), sync(() -> text.getLine(last)));
            assertEquals("current hit after ten 'next'", 10, (int) sync(document::currentHit));
            assertEquals("caret on the current hit", document.hitStart(10), (int) sync(text::getCaretOffset));
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                if (viewer.get() != null) {
                    viewer.get().dispose();
                }
                if (shell.get() != null && !shell.get().isDisposed()) {
                    shell.get().dispose();
                }
            });
            if (!builder.isBuilt()) {
                builder.abort();
            }
            document.close();
        }
        assertTrue("the text file must go with the last reference", document.isReleased());
        deleteTree(dir);
    }

    /**
     * Review of lane B of wave 4 (2026-12-08): e4 disposes the widgets of a
     * part before its {@code @PreDestroy}, which disposes the viewers, and the
     * Text viewer gave its shown document back only through its widget, so
     * when the window closed the temporary file of the text it showed (in the
     * default temporary folder of the JVM, which no reaper deletes) and its
     * channel stayed behind. A viewer disposed after its widget releases the
     * document, and the file goes with the last reference.
     */
    @Test
    public void aViewerDisposedAfterItsWidgetReleasesItsDocument() throws Exception {
        Path dir = Files.createTempDirectory("iped-rcp-t129-");
        Display display = Display.getDefault();
        AtomicReference<Shell> shell = new AtomicReference<>();
        AtomicReference<TextViewerPart.SwtTextViewer> viewer = new AtomicReference<>();
        String text = "first line with a hit\nsecond line\n"; //$NON-NLS-1$
        TextDocument.Builder builder = TextDocument.builder(dir);
        TextDocument document;
        try {
            builder.append(text,
                    List.of(new LuceneHitCollector.Fragment(0, text.length(), 1f, new int[] { 18, 21 })));
            document = builder.build(false);
        } catch (IOException | RuntimeException | Error e) {
            builder.abort();
            deleteTree(dir);
            throw e;
        }
        try {
            // the reference the viewer takes over
            assertTrue("the document was released", document.retain());
            UIThreadRunnable.syncExec((VoidResult) () -> {
                TextViewerPart.SwtTextViewer textViewer = probeViewer(display, "T129 disposed widget", shell); //$NON-NLS-1$
                viewer.set(textViewer);
                textViewer.showDocument(document, 1);
            });
            assertTrue("the viewer does not show the document",
                    sync(() -> viewer.get().shownDocument() == document));
            // the reference of the creator goes, as the coordinator closes the shared document
            document.close();
            assertFalse("the document went while the viewer showed it", document.isReleased());
            UIThreadRunnable.syncExec((VoidResult) () -> {
                // as e4 closes a window: the widgets first, then the part disposes its viewers
                shell.get().dispose();
                viewer.get().dispose();
            });
            assertTrue("the viewer disposed after its widget kept the document and its text file",
                    document.isReleased());
            assertNull("the disposed viewer still shows a document", sync(() -> viewer.get().shownDocument()));
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                if (shell.get() != null && !shell.get().isDisposed()) {
                    shell.get().dispose();
                }
            });
            document.close();
            if (!document.isReleased()) {
                // the reference a viewer kept (the defect this test guards against): the file goes anyway
                document.release();
            }
            deleteTree(dir);
        }
    }

    /** One step of the scroll, then time for the UI thread to paint. */
    private static void step(Runnable action) throws InterruptedException {
        UIThreadRunnable.syncExec((VoidResult) action::run);
        Thread.sleep(100);
    }

    /**
     * A document of {@value #LARGE_TEXT_CHARS} characters ({@link #appendLargeText}).
     */
    private static TextDocument largeDocument(Path dir) throws IOException {
        TextDocument.Builder builder = TextDocument.builder(dir);
        try {
            appendLargeText(builder);
            return builder.build(false);
        } catch (IOException | RuntimeException | Error e) {
            builder.abort();
            throw e;
        }
    }

    /**
     * Appends {@value #LARGE_TEXT_CHARS} characters in lines of
     * {@value #LARGE_LINE_CHARS}, in blocks of {@value #LARGE_BLOCK_CHARS}
     * characters with one hit (a fragment of 100 characters with a highlighted
     * word) in the middle of every block.
     */
    private static void appendLargeText(TextDocument.Builder builder) throws IOException {
        Random random = new Random(129);
        StringBuilder line = new StringBuilder();
        for (long written = 0; written < LARGE_TEXT_CHARS; written += LARGE_BLOCK_CHARS) {
            StringBuilder block = new StringBuilder(LARGE_BLOCK_CHARS);
            while (block.length() < LARGE_BLOCK_CHARS) {
                line.setLength(0);
                while (line.length() < LARGE_LINE_CHARS - 1) {
                    line.append((char) ('a' + random.nextInt(26)));
                    if (random.nextInt(6) == 0) {
                        line.append(' ');
                    }
                }
                line.setLength(LARGE_LINE_CHARS - 1);
                line.append('\n');
                block.append(line, 0, Math.min(line.length(), LARGE_BLOCK_CHARS - block.length()));
            }
            int middle = LARGE_BLOCK_CHARS / 2;
            List<LuceneHitCollector.Fragment> fragments = List.of(
                    new LuceneHitCollector.Fragment(0, middle, 0f, new int[0]),
                    new LuceneHitCollector.Fragment(middle, middle + 100, 1f,
                            new int[] { middle + 10, middle + 15 }),
                    new LuceneHitCollector.Fragment(middle + 100, LARGE_BLOCK_CHARS, 0f, new int[0]));
            assertTrue("the document is full", builder.append(block.toString(), fragments));
        }
    }

    /** The scroll of the S4 legs, each step followed by time for the UI thread to paint. */
    private static void scrollFromEndToEnd(StyledText text, TextViewerPart.SwtTextViewer viewer)
            throws InterruptedException {
        step(() -> text.invokeAction(ST.TEXT_END));
        step(() -> text.setTopIndex(text.getLineCount() / 2));
        step(() -> text.invokeAction(ST.TEXT_START));
        for (int i = 0; i < 20; i++) {
            step(() -> text.invokeAction(ST.PAGE_DOWN));
        }
        for (int i = 0; i < 10; i++) {
            step(() -> viewer.next(true));
        }
        step(() -> text.setTopIndex(text.getLineCount() - 1));
    }

    /** A probe shell with a Text viewer, outside the workbench. UI thread. */
    private static TextViewerPart.SwtTextViewer probeViewer(Display display, String title,
            AtomicReference<Shell> shell) {
        Shell probe = new Shell(display);
        probe.setText(title);
        probe.setLayout(new FillLayout());
        probe.setSize(900, 600);
        TextViewerPart.SwtTextViewer textViewer = new TextViewerPart.SwtTextViewer(() -> null);
        textViewer.createControl(probe, new ProbeHost(display));
        shell.set(probe);
        probe.open();
        return textViewer;
    }

    // ------------------------------------------------------------------
    // helpers: waits

    private TextDocument waitHitsListed(HitsViewerPart hits, ItemId item) {
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        AtomicReference<TextDocument> listed = new AtomicReference<>();
        waitUntil("the Hits part did not list the hits of " + item, () -> sync(() -> {
            ViewerInput current = coordinator.currentInput();
            TextDocument document = hits.shownDocument();
            listed.set(document);
            // the rows of the whole parse: the hits come block by block
            return document != null && current != null && !coordinator.isPending()
                    && item.equals(current.itemId()) && hits.shownStamp() == current.stamp()
                    && hits.isListingComplete();
        }));
        return listed.get();
    }

    /**
     * Waits until the Text part shows {@code item} under the latest stamp:
     * selecting again the item shown already gets a new stamp (and a new
     * document), so the input shown before must not satisfy the wait.
     */
    private TextDocument waitTextShows(TextViewerPart textPart, ItemId item) {
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        AtomicReference<TextDocument> shown = new AtomicReference<>();
        waitUntil("the Text part did not show " + item, () -> sync(() -> {
            ViewerInput current = coordinator.currentInput();
            ViewerInput input = textPart.multiViewer().shownInput();
            shown.set(textPart.textViewer().shownDocument());
            // the text of the whole parse: it comes block by block
            return current != null && input != null && !coordinator.isPending() && current.stamp() == input.stamp()
                    && item.equals(input.itemId()) && shown.get() != null
                    && textPart.textViewer().shownStamp() == input.stamp()
                    && textPart.textViewer().isShowingComplete();
        }));
        return shown.get();
    }

    private void waitResolved(ItemId item) {
        ViewerLoadCoordinator coordinator = sync(() -> ViewerLoadCoordinator.forWindow(window));
        waitUntil("the coordinator did not resolve " + item, () -> sync(() -> {
            ViewerInput input = coordinator.currentInput();
            return !coordinator.isPending() && input != null && item.equals(input.itemId());
        }));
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

    // ------------------------------------------------------------------
    // helpers: case items

    /** The first items of the result with a text type and at most {@value #MAX_ITEM_BYTES} bytes. */
    private static List<ItemId> textItems(ResultSet result, int max) {
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        for (int row = 0; row < Math.min(500, result.size()) && found.size() < max; row++) {
            IItemId engineId = result.result().getItem(row);
            ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
            if (isSmallText(access.resolve(id), "text/")) { //$NON-NLS-1$
                found.add(id);
            }
        }
        return found;
    }

    /** Plain text items of at most {@value #MAX_ITEM_BYTES} bytes, in index order. */
    private static List<ItemId> plainTextItems(int max) {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        List<ItemId> found = new ArrayList<>();
        try {
            MultiSearchResult result = new IPEDSearcher(session.getSource(),
                    new TermQuery(new Term(IndexItem.CONTENTTYPE, "plain"))).multiSearch(); //$NON-NLS-1$
            for (int i = 0; i < result.getLength() && found.size() < max; i++) {
                IItemId engineId = result.getItem(i);
                ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
                if (isSmallText(access.resolve(id), "text/plain")) { //$NON-NLS-1$
                    found.add(id);
                }
            }
        } catch (IOException e) {
            throw new AssertionError("item search failed: " + e, e);
        }
        return found;
    }

    private static boolean isSmallText(IItem item, String typePrefix) {
        return item != null && !item.isDir() && item.getMediaType() != null
                && item.getMediaType().toString().startsWith(typePrefix) && item.getLength() != null
                && item.getLength() > 0 && item.getLength() <= MAX_ITEM_BYTES;
    }

    /** Publishes a selection like the results table. Any thread but the UI thread. */
    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = new SelectionContext(item, List.of(item), RESULTS_PART_ID);
            window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    // ------------------------------------------------------------------
    // helpers: parts

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private boolean isVisible(String partId) {
        return sync(() -> partService().isPartVisible(partService().findPart(partId)));
    }

    private String partLabel(String partId) {
        return sync(() -> partService().findPart(partId).getLabel());
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitUntil("part " + partId + " was not created as " + type.getSimpleName(), () -> {
            object.set(sync(() -> {
                MPart part = partService().findPart(partId);
                return part == null ? null : part.getObject();
            }));
            return type.isInstance(object.get());
        });
        return type.cast(object.get());
    }

    /** Element id of the selected tab of the stack holding {@code partId}. */
    private String selectedTabOf(String partId) {
        return sync(() -> {
            MPart part = partService().findPart(partId);
            MElementContainer<MUIElement> stack = part.getParent();
            MUIElement selected = stack == null ? null : stack.getSelectedElement();
            return selected == null ? null : selected.getElementId();
        });
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return sync(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) { //$NON-NLS-1$
                    return w;
                }
            }
            return null;
        });
    }

    // ------------------------------------------------------------------
    // helpers: misc

    /** A legacy desktop text as the viewer parts format it ({@code AbstractViewerPart.label}). */
    private static String label(String key) {
        return Messages.getString(key, new Object[0]);
    }

    private static <T> T sync(Result<T> result) {
        return UIThreadRunnable.syncExec(result);
    }

    /** UI thread. */
    private static String clipboardText() {
        Clipboard clipboard = new Clipboard(Display.getDefault());
        try {
            return (String) clipboard.getContents(TextTransfer.getInstance());
        } finally {
            clipboard.dispose();
        }
    }

    /** @return whether the text reached the system clipboard */
    private static boolean setClipboard(String value) {
        return sync(() -> {
            Clipboard clipboard = new Clipboard(Display.getDefault());
            try {
                clipboard.setContents(new Object[] { value }, new Transfer[] { TextTransfer.getInstance() });
                return true;
            } catch (SWTError e) {
                // another process holds the clipboard: the caller retries
                return false;
            } finally {
                clipboard.dispose();
            }
        });
    }

    private static void deleteTree(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    path.toFile().deleteOnExit();
                }
            });
        } catch (IOException e) {
            root.toFile().deleteOnExit();
        }
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(TextHitsViewerTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    /** Host of the probe text viewer of the large text. */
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
        public void chromeChanged(ContentViewer viewer) {
            // no chrome
        }
    }

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
