package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.ScrollBar;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.Test;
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
import iped.io.SeekableInputStream;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.items.ItemAccessService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.viewers.hex.HexCanvas;
import iped.rcp.viewers.hex.HexCanvas.ScrollMap;
import iped.rcp.viewers.hex.HexDataSource;
import iped.rcp.viewers.hex.HexSearchJob;
import iped.rcp.viewers.hex.HexSearchJob.Match;
import iped.rcp.viewers.hex.HexSettings;
import iped.rcp.viewers.hex.HexViewer;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.HexViewerPart;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * SWTBot flow of the SWT hex viewer (task T130, inventory VW-02), in the
 * application with the case of {@code -Dcase.dir}:
 * <ul>
 * <li>Ctrl+F on the code area opens the search dialog; a text search (from
 * the start, all hits) and a hexadecimal one find the matches the search
 * algorithm finds on the bytes of the item read on their own, put the caret
 * after the first one and write the legacy "Hit 1 of N"; the next hit button
 * of the part moves to the second match ("Hit 2 of N");</li>
 * <li>Ctrl+G goes to a position (from the start or the cursor, clamped to the
 * size); "select block" selects an interval and a size as the legacy dialog
 * did; Ctrl+A selects everything;</li>
 * <li>Ctrl+C copies the codes in the code area and the bytes as text in the
 * text area;</li>
 * <li>the settings dialog applies a change at once and "load default"
 * restores the default;</li>
 * <li>a virtual 5 GiB content (no case needed) is browsed with Ctrl+End,
 * Page Up, Ctrl+Home, the scroll bar and thousands of jumps, at one byte per
 * line too (more lines than an {@code int} scroll bar holds), keeping at most
 * 2000 pages of 4 KiB in memory.</li>
 * </ul>
 * The positions themselves are compared with the legacy search by the parity
 * harness ({@code HexViewerParityTest}).
 */
public class HexViewerTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(HexViewerTest.class);

    static final String HEX_PART_ID = "iped.rcp.viewers.part.hex";
    static final String RESULTS_PART_ID = "iped.rcp.views.part.results";
    static final String RELATED_PART_ID = "iped.rcp.views.part.auxtables";

    private static final String VIEWER_BUNDLE = "iped-viewer-messages";
    private static final long LOAD_TIMEOUT_MS = 120_000;
    private static final long MIN_ITEM = 2_048;
    private static final long MAX_ITEM = 2_000_000;
    private static final long HUGE = 5L << 30;
    private static final String SENTINEL = "T130 clipboard sentinel"; //$NON-NLS-1$

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;
    private HexViewerPart part;
    private Shell hugeShell;

    @After
    public void restoreTheWorkbench() {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            closeViewerDialogs();
            if (hugeShell != null && !hugeShell.isDisposed()) {
                hugeShell.dispose();
                for (Shell shell : Display.getDefault().getShells()) {
                    if (shell.getData("modelElement") instanceof MWindow) { //$NON-NLS-1$
                        shell.setActive();
                    }
                }
            }
        });
        if (window != null) {
            showPart(RELATED_PART_ID);
            showPart(RESULTS_PART_ID);
        }
    }

    /** A failed step may leave a dialog of the viewer open: closes them, innermost first. UI thread. */
    private static void closeViewerDialogs() {
        String name = viewerText("HexViewerPlus.appName"); //$NON-NLS-1$
        for (int round = 0; round < 10; round++) {
            Shell innermost = null;
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.isDisposed()) {
                    continue;
                }
                String title = shell.getText();
                boolean ours = title.equals(name) || title.endsWith(" - " + name); //$NON-NLS-1$
                boolean hasChildren = false;
                for (Shell child : shell.getShells()) {
                    hasChildren |= !child.isDisposed();
                }
                if (ours && !hasChildren) {
                    innermost = shell;
                    break;
                }
            }
            if (innermost == null) {
                return;
            }
            LOGGER.warn("Closing the dialog left open: {}", innermost.getText());
            innermost.close();
        }
    }

    // ------------------------------------------------------------------
    // Ctrl+F: the search of the legacy viewer

    @Test
    public void ctrlFFindsWhatTheSearchFindsOnTheItemBytes() throws Exception {
        Shown shown = showAnItem();
        byte[] content = shown.content();
        HexCanvas canvas = shown.canvas();

        // a text term: five letters of the item, from the start, all hits, the default case option
        String word = letters(content, 5);
        if (word != null) {
            pressOnCanvas(canvas, 'f');
            SWTBot search = dialog("HexViewerPlus.search"); //$NON-NLS-1$
            search.radioWithId(HexViewer.ID_PREFIX + "search.type.text").click(); //$NON-NLS-1$
            search.comboBoxWithId(HexViewer.ID_PREFIX + "search.term").setText(word); //$NON-NLS-1$
            search.radioWithId(HexViewer.ID_PREFIX + "search.relative.start").click(); //$NON-NLS-1$
            search.radioWithId(HexViewer.ID_PREFIX + "search.hits.all").click(); //$NON-NLS-1$
            String charsetName = search.comboBoxWithId(HexViewer.ID_PREFIX + "search.charset").getText(); //$NON-NLS-1$
            boolean caseSensitive = search.checkBoxWithId(HexViewer.ID_PREFIX + "search.case").isChecked(); //$NON-NLS-1$
            search.buttonWithId(HexViewer.ID_PREFIX + "search.ok").click(); //$NON-NLS-1$
            List<Match> expected = HexSearchJob.Algorithm.search(new BytesStream(content), Charset.forName(charsetName),
                    Set.of(word), 0, true, !caseSensitive, HexSearchJob.MAX_TERMS, HexSearchJob.Monitor.NONE);
            assertFalse("the word comes from the item: " + word, expected.isEmpty());
            expectSearchResult(shown, expected);
            LOGGER.info("T130 Ctrl+F text \"{}\" in {}: {} matches", word, charsetName, expected.size());

            if (expected.size() > 1) {
                bot.toolbarButtonWithId(part.widgetId(AbstractViewerPart.NEXT_HIT)).click();
                assertEquals(1, (int) ui(canvas::getCurrentMatch));
                assertEquals(expected.get(1).position() + expected.get(1).length(), (long) ui(canvas::caretPosition));
                assertEquals(viewerText("HexViewerPlus.hit") + " 2 " + viewerText("HexViewerPlus.of") + " " //$NON-NLS-1$ //$NON-NLS-2$
                        + expected.size(), ui(shown.viewer()::resultText));
            }
        }

        // a hexadecimal term: three bytes of the middle of the item
        int at = content.length / 3;
        String hex = HexFormat.of().withUpperCase().formatHex(content, at, at + 3);
        pressOnCanvas(canvas, 'f');
        SWTBot search = dialog("HexViewerPlus.search"); //$NON-NLS-1$
        search.radioWithId(HexViewer.ID_PREFIX + "search.type.hex").click(); //$NON-NLS-1$
        search.comboBoxWithId(HexViewer.ID_PREFIX + "search.term").setText(hex); //$NON-NLS-1$
        search.radioWithId(HexViewer.ID_PREFIX + "search.relative.start").click(); //$NON-NLS-1$
        search.radioWithId(HexViewer.ID_PREFIX + "search.hits.all").click(); //$NON-NLS-1$
        search.buttonWithId(HexViewer.ID_PREFIX + "search.ok").click(); //$NON-NLS-1$
        List<Match> expected = HexSearchJob.Algorithm.search(new BytesStream(content), StandardCharsets.UTF_8,
                Set.of(hex), 0, false, true, HexSearchJob.MAX_TERMS, HexSearchJob.Monitor.NONE);
        assertFalse("the bytes come from the item: " + hex, expected.isEmpty());
        expectSearchResult(shown, expected);
        LOGGER.info("T130 Ctrl+F hex {}: {} matches", hex, expected.size());
    }

    private void expectSearchResult(Shown shown, List<Match> expected) {
        HexViewer viewer = shown.viewer();
        HexCanvas canvas = shown.canvas();
        waitFor("the search did not finish", () -> ui(() -> viewer.isSearchIdle() && !viewer.resultText().isEmpty()));
        assertEquals("the matches of the viewer", expected, ui(canvas::getMatches));
        assertEquals(0, (int) ui(canvas::getCurrentMatch));
        assertEquals("the caret goes after the first match", expected.get(0).position() + expected.get(0).length(),
                (long) ui(canvas::caretPosition));
        assertEquals(desktopText("HexSearcherImpl.hit") + " 1 " + desktopText("HexSearcherImpl.of") + " " //$NON-NLS-1$ //$NON-NLS-2$
                + expected.size(), ui(viewer::resultText));
    }

    // ------------------------------------------------------------------
    // Ctrl+G, select block, Ctrl+A

    @Test
    public void ctrlGAndSelectBlockMoveAndSelectAsTheLegacyViewer() throws Exception {
        Shown shown = showAnItem();
        HexCanvas canvas = shown.canvas();
        long size = shown.content().length;

        // decimal, from the start (the legacy defaults)
        pressOnCanvas(canvas, 'g');
        SWTBot goTo = dialog("HexViewerPlus.goToPosition"); //$NON-NLS-1$
        goTo.radioWithId(HexViewer.ID_PREFIX + "goto.type.dec").click(); //$NON-NLS-1$
        goTo.textWithId(HexViewer.ID_PREFIX + "goto.value").setText("100"); //$NON-NLS-1$ //$NON-NLS-2$
        goTo.radioWithId(HexViewer.ID_PREFIX + "goto.relative.start").click(); //$NON-NLS-1$
        goTo.buttonWithId(HexViewer.ID_PREFIX + "goto.ok").click(); //$NON-NLS-1$
        assertEquals(100L, (long) ui(canvas::caretPosition));

        // hexadecimal, from the cursor: 100 + 0x10
        pressOnCanvas(canvas, 'g');
        goTo = dialog("HexViewerPlus.goToPosition"); //$NON-NLS-1$
        goTo.radioWithId(HexViewer.ID_PREFIX + "goto.type.hex").click(); //$NON-NLS-1$
        goTo.textWithId(HexViewer.ID_PREFIX + "goto.value").setText("10"); //$NON-NLS-1$ //$NON-NLS-2$
        goTo.radioWithId(HexViewer.ID_PREFIX + "goto.relative.cursor").click(); //$NON-NLS-1$
        goTo.buttonWithId(HexViewer.ID_PREFIX + "goto.ok").click(); //$NON-NLS-1$
        assertEquals(116L, (long) ui(canvas::caretPosition));

        // beyond the end: the size (legacy clamp)
        pressOnCanvas(canvas, 'g');
        goTo = dialog("HexViewerPlus.goToPosition"); //$NON-NLS-1$
        goTo.textWithId(HexViewer.ID_PREFIX + "goto.value").setText("FFFFFFFF"); //$NON-NLS-1$ //$NON-NLS-2$
        goTo.radioWithId(HexViewer.ID_PREFIX + "goto.relative.start").click(); //$NON-NLS-1$
        goTo.buttonWithId(HexViewer.ID_PREFIX + "goto.ok").click(); //$NON-NLS-1$
        assertEquals(size, (long) ui(canvas::caretPosition));

        // select block: an interval includes its end (SelectionRange(16, 31))
        selectMenu(canvas, "HexViewerPlus.selectBlock"); //$NON-NLS-1$
        SWTBot select = dialog("HexViewerPlus.selectBlock"); //$NON-NLS-1$
        select.radioWithId(HexViewer.ID_PREFIX + "select.format.dec").click(); //$NON-NLS-1$
        select.radioWithId(HexViewer.ID_PREFIX + "select.type.interval").click(); //$NON-NLS-1$
        select.textWithId(HexViewer.ID_PREFIX + "select.start").setText("16"); //$NON-NLS-1$ //$NON-NLS-2$
        select.textWithId(HexViewer.ID_PREFIX + "select.end").setText("31"); //$NON-NLS-1$ //$NON-NLS-2$
        select.buttonWithId(HexViewer.ID_PREFIX + "select.ok").click(); //$NON-NLS-1$
        assertEquals(16L, (long) ui(canvas::selectionFirst));
        assertEquals(31L, (long) ui(canvas::selectionLast));
        assertEquals(31L, (long) ui(canvas::caretPosition));

        // a size is added to the start: SelectionRange(16, 32), as the legacy dialog did
        selectMenu(canvas, "HexViewerPlus.selectBlock"); //$NON-NLS-1$
        select = dialog("HexViewerPlus.selectBlock"); //$NON-NLS-1$
        select.radioWithId(HexViewer.ID_PREFIX + "select.type.size").click(); //$NON-NLS-1$
        select.textWithId(HexViewer.ID_PREFIX + "select.end").setText("16"); //$NON-NLS-1$ //$NON-NLS-2$
        select.buttonWithId(HexViewer.ID_PREFIX + "select.ok").click(); //$NON-NLS-1$
        assertEquals(16L, (long) ui(canvas::selectionFirst));
        assertEquals(32L, (long) ui(canvas::selectionLast));

        // Ctrl+A: DeltaHex selectAll, SelectionRange(0, size - 1)
        pressOnCanvas(canvas, 'a');
        assertEquals(0L, (long) ui(canvas::selectionFirst));
        assertEquals(size - 1, (long) ui(canvas::selectionLast));
    }

    // ------------------------------------------------------------------
    // Ctrl+C

    @Test
    public void ctrlCCopiesTheCodesOrTheText() throws Exception {
        Shown shown = showAnItem();
        HexCanvas canvas = shown.canvas();
        byte[] content = shown.content();
        // 16 bytes without NUL: the text of the system clipboard ends at the first NUL
        int from = withoutNul(content, 16);
        assumeTrue("the item has no 16 bytes in a row without NUL", from >= 0);
        byte[] selected = new byte[16];
        System.arraycopy(content, from, selected, 0, 16);
        String saved = ui(() -> clipboard(c -> (String) c.getContents(TextTransfer.getInstance())));
        assumeTrue("the system clipboard is not writable in this session", trySetClipboardText(SENTINEL));
        try {
            UIThreadRunnable.syncExec((VoidResult) () -> {
                canvas.setSelection(from, from + 15);
                canvas.setTextSectionActive(false);
            });
            HexSettings settings = ui(shown.viewer()::settings);
            pressOnCanvas(canvas, 'c');
            assertEquals("Ctrl+C in the code area copies the codes",
                    HexSettings.codeText(selected, selected.length, settings.codeType, settings.hexLowerCase),
                    waitClipboardChange());

            assumeTrue(trySetClipboardText(SENTINEL));
            UIThreadRunnable.syncExec((VoidResult) () -> canvas.setTextSectionActive(true));
            pressOnCanvas(canvas, 'c');
            assertEquals("Ctrl+C in the text area copies the bytes as text (DeltaHex copy: UTF-8)",
                    new String(selected, StandardCharsets.UTF_8), waitClipboardChange());
        } finally {
            UIThreadRunnable.syncExec((VoidResult) () -> canvas.setTextSectionActive(false));
            if (saved != null) {
                trySetClipboardText(saved);
            }
        }
    }

    /** Start of the first {@code length} bytes of {@code content} without a zero byte, or -1. */
    private static int withoutNul(byte[] content, int length) {
        int run = 0;
        for (int i = 0; i < content.length; i++) {
            run = content[i] == 0 ? 0 : run + 1;
            if (run == length) {
                return i - length + 1;
            }
        }
        return -1;
    }

    private String waitClipboardChange() {
        AtomicReference<String> text = new AtomicReference<>();
        waitFor("nothing was copied", () -> {
            String now = ui(() -> clipboard(c -> (String) c.getContents(TextTransfer.getInstance())));
            text.set(now);
            return now != null && !now.equals(SENTINEL);
        });
        return text.get();
    }

    // ------------------------------------------------------------------
    // settings

    @Test
    public void settingsApplyAtOnceAndLoadDefaultRestoresThem() throws Exception {
        Shown shown = showAnItem();
        HexCanvas canvas = shown.canvas();
        HexViewer viewer = shown.viewer();
        selectMenu(canvas, "HexViewerPlus.settings"); //$NON-NLS-1$
        SWTBot settingsDialog = dialog("HexViewerPlus.settings"); //$NON-NLS-1$
        if (settingsDialog.checkBoxWithId(HexViewer.ID_PREFIX + "settings.line.break").isChecked()) { //$NON-NLS-1$
            settingsDialog.checkBoxWithId(HexViewer.ID_PREFIX + "settings.line.break").click(); //$NON-NLS-1$
        }
        settingsDialog.spinnerWithId(HexViewer.ID_PREFIX + "settings.bytes.per.line").setSelection(8); //$NON-NLS-1$
        waitFor("8 bytes per line were not applied", () -> ui(canvas::bytesPerLine) == 8);
        assertFalse(ui(viewer::settings).lineBreak);
        settingsDialog.comboBoxWithId(HexViewer.ID_PREFIX + "settings.code.type").setSelection("DECIMAL"); //$NON-NLS-1$ //$NON-NLS-2$
        waitFor("the decimal code type was not applied",
                () -> ui(viewer::settings).codeType == HexSettings.CodeType.DECIMAL);

        settingsDialog.buttonWithId(HexViewer.ID_PREFIX + "settings.load.default").click(); //$NON-NLS-1$
        HexSettings restored = ui(viewer::settings);
        HexSettings defaults = HexSettings.defaults();
        assertEquals("load default restores the line break", defaults.lineBreak, restored.lineBreak);
        assertEquals(defaults.codeType, restored.codeType);
        assertEquals(defaults.bytesPerLine, restored.bytesPerLine);
        settingsDialog.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // a read error

    /**
     * A failed read switches the canvas to the text preview through a runnable
     * posted to the UI thread (legacy {@code fireReadError}). When another
     * content is shown before that runnable runs, the new content keeps its
     * view mode (review of T130). Does not use the case.
     */
    @Test
    public void aReadErrorOfAReplacedContentLeavesTheNewContentAlone() throws Exception {
        HexCanvas canvas = ui(() -> {
            hugeShell = new Shell(Display.getDefault());
            hugeShell.setText("T130 read error"); //$NON-NLS-1$
            hugeShell.setLayout(new FillLayout());
            HexCanvas created = new HexCanvas(hugeShell);
            hugeShell.setSize(600, 400);
            hugeShell.open();
            return created;
        });
        long size = 16L * HexDataSource.PAGE_SIZE;
        long unreadable = 8L * HexDataSource.PAGE_SIZE;

        // alone, the failing content switches to the text preview
        HexDataSource alone = new HexDataSource(new FailingStream(size, unreadable));
        UIThreadRunnable.syncExec((VoidResult) () -> {
            canvas.setDataSource(alone);
            alone.byteAt(unreadable);
        });
        // a syncExec runs after the runnables posted before it
        assertTrue("the read of the unreadable page failed", ui(alone::hasReadError));
        assertEquals("a read error shows the text preview", HexSettings.ViewMode.TEXT_PREVIEW,
                ui(canvas::effectiveMode));

        // the content is replaced before the switch posted by its read error runs
        HexDataSource failing = new HexDataSource(new FailingStream(size, unreadable));
        HexDataSource next = new HexDataSource(new VirtualStream(size));
        UIThreadRunnable.syncExec((VoidResult) () -> {
            canvas.setDataSource(failing);
            failing.byteAt(unreadable);
            canvas.setDataSource(next);
            // the canvas does not close the contents it no longer shows: its owner does
            alone.close();
            failing.close();
        });
        assertEquals("the next content keeps its view mode", HexSettings.defaults().mode,
                ui(canvas::effectiveMode));
        assertEquals("the next content is shown whole", size, (long) ui(() -> canvas.getDataSource().size()));
    }

    // ------------------------------------------------------------------
    // a 5 GiB content

    @Test
    public void fiveGigabytesAreBrowsedWithBoundedMemory() throws Exception {
        VirtualStream stream = new VirtualStream(HUGE);
        HexCanvas canvas = ui(() -> {
            hugeShell = new Shell(Display.getDefault());
            hugeShell.setText("T130 5 GiB"); //$NON-NLS-1$
            hugeShell.setLayout(new FillLayout());
            HexCanvas created = new HexCanvas(hugeShell);
            hugeShell.setSize(900, 600);
            hugeShell.open();
            hugeShell.layout(true, true);
            try {
                created.setDataSource(new HexDataSource(stream));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return created;
        });
        HexDataSource data = ui(canvas::getDataSource);
        assertEquals(HUGE, (long) ui(data::size));

        browse(canvas, data, "default settings"); //$NON-NLS-1$
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // one byte per line: more lines than an int scroll bar holds
            HexSettings settings = HexSettings.defaults();
            settings.lineBreak = false;
            settings.bytesPerLine = 1;
            canvas.setSettings(settings);
        });
        assertEquals(1, (int) ui(canvas::bytesPerLine));
        browse(canvas, data, "1 byte per line"); //$NON-NLS-1$

        // the end of the scroll bar shows the last page of lines
        long top = ui(() -> {
            ScrollBar bar = canvas.getVerticalBar();
            bar.setSelection(bar.getMaximum() - bar.getThumb());
            bar.notifyListeners(SWT.Selection, new Event());
            return canvas.topLine();
        });
        long lines = HUGE + 1;
        int visible = ui(canvas::visibleLines);
        assertEquals("the end of the scroll bar shows the last line", ScrollMap.maxTop(lines, visible), top);
        assertTrue("more pages were read than kept: " + stream.pagesRead(),
                stream.pagesRead() > HexDataSource.MAX_PAGES);
        LOGGER.info("T130 5 GiB: {} pages read, {} kept, {} lines of 1 byte", stream.pagesRead(),
                ui(data::cachedPages), lines);
    }

    private void browse(HexCanvas canvas, HexDataSource data, String context) {
        // Ctrl+End: the caret after the last byte, the last page of lines on screen
        key(canvas, SWT.END, SWT.MOD1);
        assertEquals(context, HUGE, (long) ui(canvas::caretPosition));
        long lines = HUGE / ui(canvas::bytesPerLine) + 1;
        int visible = ui(canvas::visibleLines);
        assertEquals(context + ": Ctrl+End shows the last line", ScrollMap.maxTop(lines, visible),
                (long) ui(canvas::topLine));
        boolean painted = ui(() -> {
            canvas.redraw();
            canvas.update();
            return data.cachedPages() > 0;
        });
        assumeTrue("the test shell was not painted (no desktop to paint on)", painted);

        for (int i = 0; i < 100; i++) {
            key(canvas, SWT.PAGE_UP, 0);
        }
        assertTrue(context + ": Page Up moves back", ui(canvas::caretPosition) < HUGE);

        // jumps all over the content: each paint reads the visible lines only
        Random random = new Random(130);
        for (int batch = 0; batch < 25; batch++) {
            int kept = ui(() -> {
                for (int i = 0; i < 100; i++) {
                    long position = (random.nextLong() >>> 1) % HUGE;
                    canvas.revealPosition(position);
                    canvas.setCaretPosition(position);
                    canvas.update();
                }
                return data.cachedPages();
            });
            assertTrue(context + ": " + kept + " pages kept", kept <= HexDataSource.MAX_PAGES);
        }
        assertEquals(context + ": the content was read through the full cache", HexDataSource.MAX_PAGES,
                (int) ui(data::cachedPages));
        assertEquals(context + ": the last byte", VirtualStream.valueAt(HUGE - 1), (int) ui(() -> data.byteAt(HUGE - 1)));

        key(canvas, SWT.HOME, SWT.MOD1);
        assertEquals(context, 0L, (long) ui(canvas::caretPosition));
        assertEquals(context, 0L, (long) ui(canvas::topLine));
    }

    // ------------------------------------------------------------------
    // helpers: the shown item

    /** The hex part showing a case item: its viewer, its code area and the item bytes read on their own. */
    private record Shown(HexViewer viewer, HexCanvas canvas, byte[] content) {
    }

    private Shown showAnItem() throws IOException {
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        assumeTrue("the UI harness has no case open (-Dcase.dir)", sessions.getSession() != null);
        window = findMainWindow();
        assertNotNull("main window model not found", window);
        ItemId item = smallItem();
        assumeTrue("the case has no file of " + MIN_ITEM + " to " + MAX_ITEM + " bytes", item != null);
        showPart(HEX_PART_ID);
        part = part(HEX_PART_ID, HexViewerPart.class);
        select(item);
        AtomicReference<HexViewer> viewer = new AtomicReference<>();
        waitFor("the hex part did not show " + item, () -> ui(() -> {
            ViewerInput shown = part.multiViewer().shownInput();
            ContentViewer current = part.multiViewer().currentViewer();
            if (shown != null && item.equals(shown.itemId()) && current instanceof HexViewer hex
                    && hex.canvas().getDataSource().size() > 0) {
                viewer.set(hex);
                return true;
            }
            return false;
        }));
        byte[] content;
        IItem resolved = service(ItemAccessService.class).resolve(item);
        try (InputStream in = resolved.getSeekableInputStream()) {
            content = in.readAllBytes();
        }
        HexCanvas canvas = ui(viewer.get()::canvas);
        assertEquals("the viewer shows the whole item", content.length,
                (long) ui(() -> canvas.getDataSource().size()));
        UIThreadRunnable.syncExec((VoidResult) () -> {
            canvas.clearSelection();
            canvas.setCaretPosition(0);
            canvas.setFocus();
        });
        return new Shown(viewer.get(), canvas, content);
    }

    /** A file of the case between {@link #MIN_ITEM} and {@link #MAX_ITEM} bytes, plain text first. */
    private static ItemId smallItem() {
        CaseSession session = service(ICaseSessionManager.class).getSession();
        ItemAccessService access = service(ItemAccessService.class);
        for (Query query : List.of(new TermQuery(new Term(IndexItem.CONTENTTYPE, "plain")), //$NON-NLS-1$
                new MatchAllDocsQuery())) {
            try {
                MultiSearchResult result = new IPEDSearcher(session.getSource(), query).multiSearch();
                for (int i = 0; i < result.getLength() && i < 5000; i++) {
                    IItemId engineId = result.getItem(i);
                    ItemId id = new ItemId(engineId.getSourceId(), engineId.getId());
                    IItem item = access.resolve(id);
                    Long length = item == null ? null : item.getLength();
                    if (item != null && !item.isDir() && length != null && length >= MIN_ITEM
                            && length <= MAX_ITEM) {
                        return id;
                    }
                }
            } catch (IOException e) {
                throw new AssertionError("item search failed: " + e, e);
            }
        }
        return null;
    }

    /** The first run of {@code length} ASCII letters of the content, or {@code null}. */
    private static String letters(byte[] content, int length) {
        int run = 0;
        for (int i = 0; i < content.length; i++) {
            byte b = content[i];
            boolean letter = (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z');
            run = letter ? run + 1 : 0;
            if (run == length) {
                return new String(content, i - length + 1, length, StandardCharsets.US_ASCII);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // helpers: input

    /** Ctrl+{@code letter} on the code area; sent asynchronously, as it may open a modal dialog. */
    private static void pressOnCanvas(HexCanvas canvas, char letter) {
        Display.getDefault().asyncExec(() -> {
            Event event = new Event();
            event.keyCode = letter;
            event.character = (char) (letter & 0x1f);
            event.stateMask = SWT.MOD1;
            canvas.notifyListeners(SWT.KeyDown, event);
        });
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // barrier: the key was handled, or its dialog is open
        });
    }

    /** A navigation key on the code area (no dialog). */
    private static void key(HexCanvas canvas, int keyCode, int stateMask) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            Event event = new Event();
            event.keyCode = keyCode;
            event.stateMask = stateMask;
            canvas.notifyListeners(SWT.KeyDown, event);
        });
    }

    /**
     * The bot of the dialog of the viewer whose title names {@code key}
     * ({@code "<name> - Hex Viewer Plus"}, as {@code HexViewer.title}), once it
     * is open: its widgets are looked up under its shell, active or not (task
     * T232).
     */
    private SWTBot dialog(String key) {
        String title = viewerText(key) + " - " + viewerText("HexViewerPlus.appName"); //$NON-NLS-1$ //$NON-NLS-2$
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        bot.waitUntil(opened, LOAD_TIMEOUT_MS);
        return new SWTBotShell(opened.get(0)).bot();
    }

    /** Chooses the popup menu item labeled by {@code key}; asynchronously, as the dialogs are modal. */
    private static void selectMenu(HexCanvas canvas, String key) {
        String label = viewerText(key);
        MenuItem item = ui(() -> {
            Menu menu = canvas.getMenu();
            menu.notifyListeners(SWT.Show, new Event());
            for (MenuItem candidate : menu.getItems()) {
                if (candidate.getText().startsWith(label) && candidate.isEnabled()) {
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("no enabled menu item " + label, item);
        Display.getDefault().asyncExec(() -> item.notifyListeners(SWT.Selection, new Event()));
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // barrier: the dialog is open
        });
    }

    // ------------------------------------------------------------------
    // helpers: workbench

    private void select(ItemId item) {
        UIThreadRunnable.syncExec((VoidResult) () -> {
            SelectionContext selection = new SelectionContext(item, List.of(item), RESULTS_PART_ID);
            window.getContext().get(MApplication.class).getContext().set(UiEventTopics.SELECTION_KEY, selection);
        });
    }

    private void showPart(String partId) {
        UIThreadRunnable.syncExec((VoidResult) () -> partService().showPart(partId, PartState.ACTIVATE));
    }

    private <T> T part(String partId, Class<T> type) {
        AtomicReference<Object> object = new AtomicReference<>();
        waitFor("part " + partId + " was not created as " + type.getSimpleName(), () -> {
            object.set(ui(() -> {
                MPart found = partService().findPart(partId);
                return found == null ? null : found.getObject();
            }));
            return type.isInstance(object.get());
        });
        return type.cast(object.get());
    }

    private EPartService partService() {
        return window.getContext().get(EPartService.class);
    }

    private static MWindow findMainWindow() {
        return UIThreadRunnable.syncExec((Result<MWindow>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow w) { //$NON-NLS-1$
                    return w;
                }
            }
            return null;
        });
    }

    private void waitFor(String failure, Supplier<Boolean> condition) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.get();
            }

            @Override
            public String getFailureMessage() {
                return failure;
            }
        }, LOAD_TIMEOUT_MS);
    }

    private static <T> T ui(Supplier<T> supplier) {
        return UIThreadRunnable.syncExec((Result<T>) supplier::get);
    }

    private static String viewerText(String key) {
        return Messages.getString(VIEWER_BUNDLE, key);
    }

    private static String desktopText(String key) {
        return Messages.getString(key);
    }

    private static <T> T clipboard(Function<Clipboard, T> action) {
        Clipboard clipboard = new Clipboard(Display.getDefault());
        try {
            return action.apply(clipboard);
        } finally {
            clipboard.dispose();
        }
    }

    /** Puts {@code text} on the clipboard, retrying while another process holds it. */
    private static boolean trySetClipboardText(String text) throws InterruptedException {
        for (int attempt = 0; attempt < 12; attempt++) {
            try {
                UIThreadRunnable.syncExec((VoidResult) () -> clipboard(c -> {
                    c.setContents(new Object[] { text }, new Transfer[] { TextTransfer.getInstance() });
                    return null;
                }));
                return true;
            } catch (SWTException e) {
                Thread.sleep(250);
            }
        }
        return false;
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(HexViewerTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered", service);
        return service;
    }

    // ------------------------------------------------------------------
    // streams

    /** The bytes of the item, as a seekable stream for the search algorithm. */
    private static final class BytesStream extends SeekableInputStream {

        private final byte[] content;
        private long position;

        BytesStream(byte[] content) {
            this.content = content;
        }

        @Override
        public void seek(long pos) {
            position = pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return content.length;
        }

        @Override
        public int read() {
            return position < content.length ? content[(int) position++] & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (len == 0) {
                return 0;
            }
            if (position >= content.length) {
                return -1;
            }
            int n = (int) Math.min(len, content.length - position);
            System.arraycopy(content, (int) position, b, off, n);
            position += n;
            return n;
        }
    }

    /** A content of any size computed from the position, counting the reads (one per page). */
    private static final class VirtualStream extends SeekableInputStream {

        private final long size;
        private long position;
        private volatile long reads;

        VirtualStream(long size) {
            this.size = size;
        }

        static int valueAt(long position) {
            return (int) ((position * 0x9E3779B97F4A7C15L) >>> 56);
        }

        long pagesRead() {
            return reads;
        }

        @Override
        public void seek(long pos) {
            position = pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public int read() {
            byte[] one = new byte[1];
            return read(one, 0, 1) == 1 ? one[0] & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (len == 0) {
                return 0;
            }
            if (position >= size) {
                return -1;
            }
            int n = (int) Math.min(len, size - position);
            for (int i = 0; i < n; i++) {
                b[off + i] = (byte) valueAt(position + i);
            }
            position += n;
            reads++;
            return n;
        }
    }

    /** A content whose bytes from {@code unreadableFrom} on cannot be read (a bad sector). */
    private static final class FailingStream extends SeekableInputStream {

        private final long size;
        private final long unreadableFrom;
        private long position;

        FailingStream(long size, long unreadableFrom) {
            this.size = size;
            this.unreadableFrom = unreadableFrom;
        }

        @Override
        public void seek(long pos) {
            position = pos;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == 1 ? one[0] & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (position >= size) {
                return -1;
            }
            if (position >= unreadableFrom) {
                throw new IOException("unreadable test sector at " + position); //$NON-NLS-1$
            }
            int n = (int) Math.min(len, Math.min(size, unreadableFrom) - position);
            for (int i = 0; i < n; i++) {
                b[off + i] = (byte) VirtualStream.valueAt(position + i);
            }
            position += n;
            return n;
        }
    }
}
