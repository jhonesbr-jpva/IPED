package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.e4.ui.model.application.MApplication;
import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.e4.ui.workbench.modeling.EPartService.PartState;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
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
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.css.CSSStyleDeclaration;

import iped.data.IItem;
import iped.data.IItemId;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.index.IndexItem;
import iped.io.SeekableInputStream;
import iped.rcp.api.ItemId;
import iped.rcp.api.SelectionContext;
import iped.rcp.api.UiEventTopics;
import iped.rcp.app.theme.ThemeManager;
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
import iped.rcp.viewers.hex.HexSettings.ColorKey;
import iped.rcp.viewers.hex.HexSettingsDialog;
import iped.rcp.viewers.hex.HexSettingsStore;
import iped.rcp.viewers.hex.HexSettingsStore.Loaded;
import iped.rcp.viewers.hex.HexSettingsStore.Status;
import iped.rcp.viewers.hex.HexViewer;
import iped.rcp.viewers.part.AbstractViewerPart;
import iped.rcp.viewers.part.HexViewerPart;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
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
 * <li>the settings files (user decision DS-09 (a)), on new viewers in shells
 * of their own (no case needed): "save default" writes the default file of
 * the harness ({@code -Diped.rcp.hexviewer.file}, in {@code target/}) without
 * colors when none was picked, and a new start (the default read again) applies
 * it; "load default" restores it; "save file" adds the extension, asks before
 * replacing a file ("no" keeps it, "yes" replaces it) and shows the legacy
 * error when it cannot write; "load file" applies a file, its colors too, and
 * shows the legacy error for a file that is not a settings file; a missing,
 * corrupted or out of range default file opens with the legacy defaults,
 * without an error, and a font the system does not have gives the platform
 * text font (the file dialog is replaced by
 * {@link HexSettingsDialog#FILE_CHOICE_PROP});</li>
 * <li>a virtual 5 GiB content (no case needed) is browsed with Ctrl+End,
 * Page Up, Ctrl+Home, the scroll bar and thousands of jumps, at one byte per
 * line too (more lines than an {@code int} scroll bar holds), keeping at most
 * 2000 pages of 4 KiB in memory;</li>
 * <li>task T268: the "Options" button stays whole against the right edge of
 * the position bar at the width of the hex part in the default layout and
 * narrower, and opens the menu of the viewer;</li>
 * <li>task T267: under the dark theme the code area paints with the legacy mix
 * of the colors of the text areas, its settings dialog shows them, and "save
 * default" writes no color; the light theme as before.</li>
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

    /** A viewer host without a part: the hex viewer only keeps it. */
    private static final ViewerHost PROBE_HOST = new ViewerHost() {
        @Override
        public Display getDisplay() {
            return Display.getDefault();
        }

        @Override
        public <T> T getService(Class<T> type) {
            return null;
        }

        @Override
        public void chromeChanged(ContentViewer viewer) {
            // no chrome
        }
    };

    private final SWTBot bot = MainWindow.bot();
    private MWindow window;
    private HexViewerPart part;
    private Shell hugeShell;
    /** Shells and viewers of the settings file legs; UI thread. */
    private final List<Shell> probeShells = new ArrayList<>();
    private final List<HexViewer> probeViewers = new ArrayList<>();
    /** Whether a test changed the default settings file of the harness, and its bytes before ({@code null}: none). */
    private boolean defaultFileTouched;
    private byte[] defaultFileBefore;

    @After
    public void restoreTheWorkbench() throws IOException {
        System.clearProperty(HexSettingsDialog.FILE_CHOICE_PROP);
        UIThreadRunnable.syncExec((VoidResult) () -> {
            closeViewerDialogs();
            boolean disposed = false;
            for (HexViewer viewer : probeViewers) {
                viewer.dispose();
            }
            probeViewers.clear();
            for (Shell shell : probeShells) {
                if (!shell.isDisposed()) {
                    shell.dispose();
                    disposed = true;
                }
            }
            probeShells.clear();
            if (hugeShell != null && !hugeShell.isDisposed()) {
                hugeShell.dispose();
                disposed = true;
            }
            if (disposed) {
                for (Shell shell : Display.getDefault().getShells()) {
                    if (shell.getData("modelElement") instanceof MWindow) { //$NON-NLS-1$
                        shell.setActive();
                    }
                }
            }
        });
        if (defaultFileTouched) {
            // the next viewers of the suite start as before this test
            Path file = HexSettingsStore.defaultFile();
            if (defaultFileBefore == null) {
                Files.deleteIfExists(file);
            } else {
                Files.write(file, defaultFileBefore);
            }
            UIThreadRunnable.syncExec((VoidResult) HexViewer::dropDefaultSettings);
            defaultFileTouched = false;
        }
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
    // settings files (user decision DS-09 (a))

    /**
     * "Save default" writes the default settings file, without colors when
     * none was picked (they keep following the theme, DV-106); a new start,
     * whose first viewer reads the file again, applies it; "load default"
     * restores it after a change. Does not use the case.
     */
    @Test
    public void saveDefaultWritesTheFileAndANewStartAppliesIt() throws Exception {
        Path file = startWithoutDefaultFile();
        HexViewer first = probeViewer();
        assertEquals("without a file a new viewer takes the legacy defaults", snapshot(HexSettings.defaults()),
                snapshot(ui(first::settings)));

        SWTBot settingsDialog = openSettings(first);
        if (settingsDialog.checkBoxWithId(HexViewer.ID_PREFIX + "settings.line.break").isChecked()) { //$NON-NLS-1$
            settingsDialog.checkBoxWithId(HexViewer.ID_PREFIX + "settings.line.break").click(); //$NON-NLS-1$
        }
        settingsDialog.spinnerWithId(HexViewer.ID_PREFIX + "settings.bytes.per.line").setSelection(8); //$NON-NLS-1$
        settingsDialog.comboBoxWithId(HexViewer.ID_PREFIX + "settings.code.type").setSelection("OCTAL"); //$NON-NLS-1$ //$NON-NLS-2$
        settingsDialog.checkBoxWithId(HexViewer.ID_PREFIX + "settings.selection.bar").click(); //$NON-NLS-1$
        waitFor("the changes were not applied", () -> {
            HexSettings applied = ui(first::settings);
            return !applied.lineBreak && applied.bytesPerLine == 8 && applied.codeType == HexSettings.CodeType.OCTAL
                    && !applied.showSelectionBar;
        });
        assertFalse("nothing is written before save default", Files.exists(file));
        settingsDialog.buttonWithId(HexViewer.ID_PREFIX + "settings.save.default").click(); //$NON-NLS-1$
        waitFor("save default wrote no file " + file, () -> Files.isRegularFile(file));

        Loaded saved = HexSettingsStore.read(file);
        assertEquals(Status.READ, saved.status());
        assertEquals(List.of(), saved.invalidKeys());
        HexSettings applied = ui(first::settings);
        assertEquals("the file holds the settings of the viewer", snapshot(applied), snapshot(saved.settings()));
        Properties written = properties(file);
        assertEquals("1", written.getProperty("version")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("false", written.getProperty("colors.custom")); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue("no color unless picked: " + written,
                written.stringPropertyNames().stream().noneMatch(key -> key.startsWith("color."))); //$NON-NLS-1$
        settingsDialog.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$

        // a new start: the first viewer reads the file again
        UIThreadRunnable.syncExec((VoidResult) HexViewer::dropDefaultSettings);
        HexViewer restarted = probeViewer();
        HexSettings started = ui(restarted::settings);
        assertEquals("a new start applies the saved default", snapshot(applied), snapshot(started));
        assertFalse("no color was picked: they follow the theme after the save too", started.hasCustomColors());
        assertEquals(8, (int) ui(() -> restarted.canvas().bytesPerLine()));

        // load default restores the saved default after a change
        SWTBot again = openSettings(restarted);
        again.spinnerWithId(HexViewer.ID_PREFIX + "settings.bytes.per.line").setSelection(12); //$NON-NLS-1$
        waitFor("12 bytes per line were not applied", () -> ui(restarted::settings).bytesPerLine == 12);
        again.buttonWithId(HexViewer.ID_PREFIX + "settings.load.default").click(); //$NON-NLS-1$
        assertEquals("load default restores the saved default", snapshot(applied), snapshot(ui(restarted::settings)));
        assertEquals(8, again.spinnerWithId(HexViewer.ID_PREFIX + "settings.bytes.per.line").getSelection()); //$NON-NLS-1$
        again.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$
        LOGGER.info("T130 save default: {} applied at a new start", file);
    }

    /**
     * "Save file" and "load file" of the settings dialog, with the file
     * dialog replaced by {@link HexSettingsDialog#FILE_CHOICE_PROP}: the
     * extension added to a name without it, the question before replacing a
     * file, a file applied with its colors (and saved again as the default
     * with them), and the legacy errors of a file that is not a settings file
     * and of one that cannot be written. Does not use the case.
     */
    @Test
    public void settingsFilesAreSavedAndLoadedThroughTheDialog() throws Exception {
        Path defaultFile = startWithoutDefaultFile();
        Path folder = Files.createDirectories(defaultFile.getParent().resolve("t130-hex-settings")); //$NON-NLS-1$
        for (String name : List.of("chosen.properties", "chosen", "other.properties", "iped.hvp", "blocked")) { //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
            Files.deleteIfExists(folder.resolve(name));
        }
        HexViewer viewer = probeViewer();
        SWTBot dialog = openSettings(viewer);
        dialog.comboBoxWithId(HexViewer.ID_PREFIX + "settings.code.type").setSelection("DECIMAL"); //$NON-NLS-1$ //$NON-NLS-2$
        dialog.spinnerWithId(HexViewer.ID_PREFIX + "settings.font.size").setSelection(20); //$NON-NLS-1$
        waitFor("the changes were not applied", () -> {
            HexSettings applied = ui(viewer::settings);
            return applied.codeType == HexSettings.CodeType.DECIMAL && applied.fontSize == 20;
        });
        HexSettings chosen = ui(viewer::settings);

        // save file: a name without the extension gets it
        Path saved = folder.resolve("chosen.properties"); //$NON-NLS-1$
        System.setProperty(HexSettingsDialog.FILE_CHOICE_PROP, folder.resolve("chosen").toString()); //$NON-NLS-1$
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.save.file").click(); //$NON-NLS-1$
        waitFor("save file wrote no " + saved, () -> Files.isRegularFile(saved));
        assertFalse("the file gets the extension", Files.exists(folder.resolve("chosen"))); //$NON-NLS-1$
        assertEquals(snapshot(chosen), snapshot(HexSettingsStore.read(saved).settings()));

        // saving over it asks first: "no" keeps the file, "yes" replaces it
        dialog.spinnerWithId(HexViewer.ID_PREFIX + "settings.font.size").setSelection(30); //$NON-NLS-1$
        waitFor("font size 30 was not applied", () -> ui(viewer::settings).fontSize == 30);
        System.setProperty(HexSettingsDialog.FILE_CHOICE_PROP, saved.toString());
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.save.file").click(); //$NON-NLS-1$
        SWTBotShell question = messageBox();
        question.bot().label("'" + saved + "' " + viewerText("HexViewerPlus.overWriteFile")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        question.bot().button(viewerText("HexViewerPlus.no")).click(); //$NON-NLS-1$
        bot.waitUntil(Conditions.shellCloses(question), LOAD_TIMEOUT_MS);
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // barrier: the save handler returned
        });
        assertEquals("no keeps the file", 20, HexSettingsStore.read(saved).settings().fontSize);
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.save.file").click(); //$NON-NLS-1$
        question = messageBox();
        question.bot().button(viewerText("HexViewerPlus.yes")).click(); //$NON-NLS-1$
        bot.waitUntil(Conditions.shellCloses(question), LOAD_TIMEOUT_MS);
        waitFor("yes did not replace the file", () -> HexSettingsStore.read(saved).settings().fontSize == 30);

        // load file: the settings of another file, its colors too
        HexSettings other = HexSettings.defaults();
        other.codeType = HexSettings.CodeType.BINARY;
        other.bytesPerLine = 4;
        // without the line break the canvas takes the bytes per line of the settings
        other.lineBreak = false;
        other.showHeader = false;
        other.setColor(ColorKey.FOUND_MATCH_BACKGROUND, new RGB(255, 0, 255));
        Path otherFile = folder.resolve("other.properties"); //$NON-NLS-1$
        HexSettingsStore.write(otherFile, other);
        System.setProperty(HexSettingsDialog.FILE_CHOICE_PROP, otherFile.toString());
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.load.file").click(); //$NON-NLS-1$
        waitFor("load file did not apply " + otherFile, () -> ui(viewer::settings).bytesPerLine == 4);
        assertEquals("load file applies every value, the colors too", snapshot(other), snapshot(ui(viewer::settings)));
        assertEquals("the dialog shows the values loaded", "BINARY", //$NON-NLS-1$
                dialog.comboBoxWithId(HexViewer.ID_PREFIX + "settings.code.type").getText()); //$NON-NLS-1$
        assertEquals(4, dialog.spinnerWithId(HexViewer.ID_PREFIX + "settings.bytes.per.line").getSelection()); //$NON-NLS-1$
        assertEquals(4, (int) ui(() -> viewer.canvas().bytesPerLine()));

        // picked colors go to the default file
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.save.default").click(); //$NON-NLS-1$
        waitFor("save default wrote no file", () -> Files.isRegularFile(defaultFile));
        Properties written = properties(defaultFile);
        assertEquals("true", written.getProperty("colors.custom")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals("#ff00ff", written.getProperty("color.foundMatchBackground")); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(15, written.stringPropertyNames().stream().filter(key -> key.startsWith("color.")).count()); //$NON-NLS-1$

        // a legacy .hvp is not a settings file: failOpenFile, the settings stay
        Path legacy = folder.resolve("iped.hvp"); //$NON-NLS-1$
        Files.write(legacy, new byte[] { (byte) 0xAC, (byte) 0xED, 0x00, 0x05, 0x73, 0x72 });
        System.setProperty(HexSettingsDialog.FILE_CHOICE_PROP, legacy.toString());
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.load.file").click(); //$NON-NLS-1$
        SWTBotShell error = messageBox();
        error.bot().label(viewerText("HexViewerPlus.failOpenFile")); //$NON-NLS-1$
        error.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(error), LOAD_TIMEOUT_MS);
        assertEquals("a file that cannot be loaded changes nothing", snapshot(other), snapshot(ui(viewer::settings)));

        // a file that cannot be written: failSaveFile
        Path blocked = folder.resolve("blocked"); //$NON-NLS-1$
        Files.writeString(blocked, "a file, not a folder", StandardCharsets.UTF_8); //$NON-NLS-1$
        System.setProperty(HexSettingsDialog.FILE_CHOICE_PROP, blocked.resolve("settings").toString()); //$NON-NLS-1$
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.save.file").click(); //$NON-NLS-1$
        error = messageBox();
        error.bot().label(viewerText("HexViewerPlus.failSaveFile")); //$NON-NLS-1$
        error.bot().button(IDialogConstants.OK_LABEL).click();
        bot.waitUntil(Conditions.shellCloses(error), LOAD_TIMEOUT_MS);
        System.clearProperty(HexSettingsDialog.FILE_CHOICE_PROP);
        dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$
        LOGGER.info("T130 settings files saved and loaded in {}", folder);
    }

    /**
     * A default settings file that is missing, corrupted (a legacy
     * {@code .hvp} copied over it) or out of range opens with the legacy
     * defaults, without an error, keeping its valid values; a font the
     * system does not have gives the platform text font. Does not use the
     * case.
     */
    @Test
    public void aDefaultFileThatCannotBeUsedOpensWithTheDefaultsWithoutError() throws Exception {
        Path file = startWithoutDefaultFile();
        Map<String, Object> defaults = snapshot(HexSettings.defaults());
        assertEquals("a missing file", defaults, snapshot(ui(probeViewer()::settings)));

        Files.write(file, new byte[] { (byte) 0xAC, (byte) 0xED, 0x00, 0x05, 0x73, 0x72, 0x00, 0x16 });
        UIThreadRunnable.syncExec((VoidResult) HexViewer::dropDefaultSettings);
        assertEquals("a corrupted file", defaults, snapshot(ui(probeViewer()::settings)));

        Files.writeString(file, String.join("\n", "version=1", "bytesPerLine=0", "fontSize=51", "cursorBlink=10", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
                "codeType=HEXA", "showHeader=false", "fontName=No Such Font T130 7f3a"), StandardCharsets.UTF_8); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        UIThreadRunnable.syncExec((VoidResult) HexViewer::dropDefaultSettings);
        HexSettings started = ui(probeViewer()::settings);
        HexSettings legacy = HexSettings.defaults();
        assertEquals(legacy.bytesPerLine, started.bytesPerLine);
        assertEquals(legacy.fontSize, started.fontSize);
        assertEquals(legacy.cursorBlink, started.cursorBlink);
        assertEquals(legacy.codeType, started.codeType);
        assertFalse("the valid values of the file apply", started.showHeader);
        assertEquals("a font the system does not have: the platform text font", null, started.fontName);
        String name = viewerText("HexViewerPlus.appName"); //$NON-NLS-1$
        assertFalse("no error is shown", ui(() -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.getText().equals(name)) {
                    return true;
                }
            }
            return false;
        }));
    }

    // ------------------------------------------------------------------
    // T268: the "Options" button of the position bar

    /**
     * Task T268 (inventory VW-02): the "Options" button of the position bar
     * stays whole against the right edge of the bar, as in the legacy
     * {@code BorderLayout} ({@code HexViewerPlus.java:318-351}), at the width
     * of the hex part in the default layout of a 1400×900 window (the center
     * stack, {@value #DEFAULT_LAYOUT_WIDTH} points) and narrower: the search
     * result shrinks first, then the bar wraps the result and the button to a
     * second row; the controls keep their order, and the menu of the viewer
     * opens from the button (through the opener hook: a visible popup menu
     * would wait for a real click). New viewers of exact widths in shells of
     * their own (no case needed), then the hex part of the workbench when the
     * harness has a case.
     */
    @Test
    public void theOptionsButtonStaysWholeAtTheRightEdgeOfThePositionBar() throws Exception {
        List<Menu> opened = new ArrayList<>();
        Consumer<Menu> previous = ui(() -> HexViewer.setMenuOpener(opened::add));
        try {
            int wrappedFrom = -1;
            for (int width : new int[] { DEFAULT_LAYOUT_WIDTH, 620, 560, 500, 440, 380, 320, 260, 200, 160 }) {
                HexViewer viewer = probeViewer(width, 400);
                BarState bar = ui(() -> barState(viewer));
                assertEquals("the viewer of the leg is " + width + " points wide", width, bar.rootWidth());
                assertBarKeepsTheButton(bar, "a viewer " + width + " points wide");
                if (width == DEFAULT_LAYOUT_WIDTH) {
                    assertFalse("the default layout keeps the bar on one row: " + bar, bar.wrapped());
                    assertTrue("the position field is whole: " + bar,
                            bar.position().x + bar.position().width <= bar.combo().x);
                    assertTrue("the charset is whole before the result: " + bar,
                            bar.combo().x + bar.combo().width <= bar.result().x);
                } else if (bar.wrapped() && wrappedFrom < 0) {
                    wrappedFrom = width;
                }
                assertMenuOpensFromTheButton(viewer, opened, width == DEFAULT_LAYOUT_WIDTH);
            }
            assertTrue("a narrow viewer wraps the result and the button to a second row", wrappedFrom > 0);

            ICaseSessionManager sessions = service(ICaseSessionManager.class);
            if (sessions.getSession() == null) {
                LOGGER.info("T268: no case in the harness, the hex part of the workbench is not checked");
                return;
            }
            Shown shown = showAnItem();
            BarState part = ui(() -> barState(shown.viewer()));
            assertBarKeepsTheButton(part, "the hex part of the workbench");
            assertMenuOpensFromTheButton(shown.viewer(), opened, false);
            LOGGER.info("T268: options button whole in the hex part of the workbench ({} points wide, {}); the bar"
                    + " wraps below {} points", part.rootWidth(), part.wrapped() ? "two rows" : "one row",
                    wrappedFrom);
        } finally {
            ui(() -> HexViewer.setMenuOpener(previous));
        }
    }

    /** Width of the center stack in the default layout of a 1400×900 window (smoke D of rel-5). */
    private static final int DEFAULT_LAYOUT_WIDTH = 682;

    /** The position bar of a viewer: bounds in the bar for the controls, in the viewer for the bar. */
    private record BarState(int rootWidth, int rootHeight, Rectangle bar, Rectangle client, Rectangle position,
            Rectangle combo, Rectangle result, Rectangle button, Point buttonPreferred, List<String> order) {

        /** Whether the button went to a second row, below the charset. */
        boolean wrapped() {
            return button.y >= combo.y + combo.height;
        }
    }

    /** UI thread: the position bar of {@code viewer}, found by the ids of its controls. */
    private static BarState barState(HexViewer viewer) {
        Composite root = viewer.canvas().getParent();
        Control button = findById(root, HexViewer.OPTIONS_ID);
        assertNotNull("the options button of the position bar", button);
        Composite bar = button.getParent();
        List<String> order = new ArrayList<>();
        for (Control child : bar.getChildren()) {
            Object id = child.getData(HexViewer.SWTBOT_KEY);
            order.add(id == null ? "-" : id.toString()); //$NON-NLS-1$
        }
        Rectangle rootArea = root.getClientArea();
        return new BarState(rootArea.width, rootArea.height, bar.getBounds(), bar.getClientArea(),
                findById(bar, HexViewer.POSITION_ID).getBounds(), findById(bar, HexViewer.CHARSET_ID).getBounds(),
                findById(bar, HexViewer.RESULT_ID).getBounds(), button.getBounds(),
                button.computeSize(SWT.DEFAULT, SWT.DEFAULT), order);
    }

    private static Control findById(Composite parent, String id) {
        for (Control child : parent.getChildren()) {
            if (id.equals(child.getData(HexViewer.SWTBOT_KEY))) {
                return child;
            }
            if (child instanceof Composite composite) {
                Control found = findById(composite, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * The button is whole, inside the client area of the bar, against its
     * right edge; the bar lies inside the viewer; the result never overlaps the
     * button; the controls keep their order.
     */
    private static void assertBarKeepsTheButton(BarState bar, String where) {
        Rectangle client = bar.client();
        Rectangle button = bar.button();
        assertEquals(where + ": the controls keep their order",
                List.of("-", HexViewer.POSITION_ID, "-", "-", HexViewer.CHARSET_ID, HexViewer.RESULT_ID, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                        HexViewer.OPTIONS_ID),
                bar.order());
        assertEquals(where + ": the button keeps its width " + bar, bar.buttonPreferred().x, button.width);
        assertTrue(where + ": the button inside the bar " + bar, button.x >= client.x && button.y >= client.y
                && button.x + button.width <= client.x + client.width
                && button.y + button.height <= client.y + client.height);
        int gap = client.x + client.width - (button.x + button.width);
        assertTrue(where + ": the button against the right edge of the bar " + bar, gap >= 0 && gap <= 2);
        assertTrue(where + ": the bar inside the viewer " + bar, bar.bar().x >= 0
                && bar.bar().x + bar.bar().width <= bar.rootWidth() && bar.bar().y + bar.bar().height <= bar.rootHeight());
        assertTrue(where + ": the result never overlaps the button " + bar,
                bar.result().x + bar.result().width <= button.x);
    }

    /**
     * The "Options" button opens the menu of the viewer, with the legacy
     * enabling rules applied (nothing selected: no copy; the settings always);
     * with {@code choose}, its "Settings" item opens the settings dialog.
     */
    private void assertMenuOpensFromTheButton(HexViewer viewer, List<Menu> opened, boolean choose) {
        opened.clear();
        Menu menu = ui(() -> {
            viewer.canvas().clearSelection();
            Control button = findById(viewer.canvas().getParent(), HexViewer.OPTIONS_ID);
            button.notifyListeners(SWT.Selection, new Event());
            return viewer.canvas().getMenu();
        });
        assertEquals("the button opens one menu", 1, opened.size());
        assertSame("the button opens the menu of the viewer", menu, opened.get(0));
        String settings = viewerText("HexViewerPlus.settings"); //$NON-NLS-1$
        String copyHex = viewerText("HexViewerPlus.copyHex"); //$NON-NLS-1$
        MenuItem settingsItem = ui(() -> {
            for (MenuItem item : menu.getItems()) {
                if (item.getText().startsWith(settings)) {
                    return item;
                }
            }
            return null;
        });
        assertNotNull("the menu has the settings item", settingsItem);
        assertTrue("the settings item is enabled", ui(settingsItem::isEnabled));
        Boolean copyEnabled = ui(() -> {
            for (MenuItem item : menu.getItems()) {
                if (item.getText().startsWith(copyHex)) {
                    return item.isEnabled();
                }
            }
            return null;
        });
        assertEquals("nothing selected: no copy (the legacy enabling rules ran)", Boolean.FALSE, copyEnabled);
        if (choose) {
            Display.getDefault().asyncExec(() -> settingsItem.notifyListeners(SWT.Selection, new Event()));
            SWTBot dialog = dialog("HexViewerPlus.settings"); //$NON-NLS-1$
            dialog.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$
        }
    }

    // ------------------------------------------------------------------
    // T267: the dark theme

    /**
     * Task T267 (inventory VW-02, AN-06, DV-106): under the dark theme of the
     * application, switched through the theme engine of the workbench as the
     * theme menu switches it live (never through the preference file of the
     * user), the code area of the hex part takes the colors of the text areas,
     * which the {@code Canvas} rule of {@code css/dark.css} does not give a
     * subclass, and, without colors picked, paints with the legacy mix of them
     * ({@code HexViewerPlus.java:432-442}): the font and the cursor in the
     * foreground, the backgrounds and the header mixed with gray, on the
     * printed canvas too; the color boxes of the settings dialog show the same
     * colors; "save default" in the dark theme writes no color; no rule of the
     * dark theme gives a color to the other subclasses of {@code Canvas} of the
     * application, whichever parts exist by then ({@link #recolored}); in the
     * light theme the code area paints with the legacy defaults, as before.
     */
    @Test
    public void theDarkThemeGivesTheCodeAreaTheLegacyMixOfItsColors() throws Exception {
        Path file = startWithoutDefaultFile();
        Shown shown = showAnItem();
        HexViewer viewer = shown.viewer();
        HexCanvas canvas = shown.canvas();
        // the legacy defaults of a start without the settings file: no color picked
        SWTBot loading = openSettings(viewer);
        loading.buttonWithId(HexViewer.ID_PREFIX + "settings.load.default").click(); //$NON-NLS-1$
        loading.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$
        assertFalse("no color picked", ui(viewer::settings).hasCustomColors());

        IThemeEngine engine = ui(() -> window.getContext().get(IThemeEngine.class));
        assumeTrue("no theme engine in the workbench under test", engine != null);
        ITheme before = ui(engine::getActiveTheme);
        assumeTrue("no active theme to put back", before != null);
        Map<Control, RGB> others = ui(() -> {
            // two subclasses of Canvas that css/dark.css does not name, besides those of the application, in a window
            // with the background mode of the workbench windows, so that the leg meets both cases on its own: the one
            // without scroll bars reports the background around it, as the chart of the timeline, the other its own
            Shell probe = new Shell(Display.getDefault());
            probe.setText("T267 other canvas"); //$NON-NLS-1$
            probeShells.add(probe);
            probe.setBackgroundMode(SWT.INHERIT_DEFAULT);
            probe.setLayout(new FillLayout());
            for (int style : new int[] { SWT.NONE, SWT.V_SCROLL }) {
                new org.eclipse.swt.widgets.Canvas(probe, style) {
                    // nothing of its own: the dark theme must give it no color
                };
            }
            probe.setSize(160, 100);
            probe.open();
            return otherCanvasColors();
        });
        assertFalse("a subclass of Canvas that the dark theme does not name is checked", others.isEmpty());
        try {
            long stamp = switchTheme(engine, ThemeManager.DARK_THEME_ID, shownStamp());
            RGB background = ui(() -> canvas.getBackground().getRGB());
            RGB foreground = ui(() -> canvas.getForeground().getRGB());
            assertEquals("the dark theme gives the code area the background of the text areas", TEXT_AREA_BACKGROUND,
                    background);
            assertEquals("the dark theme gives the code area the text color of the text areas", TEXT_AREA_FOREGROUND,
                    foreground);
            Map<ColorKey, RGB> mix = legacyDarkMix(background, foreground);
            assertEquals("the palette of the code area is the legacy mix of the theme", mix, ui(canvas::palette));
            assertPainted(canvas, mix, "the dark theme", "hex-dark.png"); //$NON-NLS-1$

            SWTBot dark = openSettings(viewer);
            assertSwatches(dark, mix, "the dark theme");
            dark.buttonWithId(HexViewer.ID_PREFIX + "settings.save.default").click(); //$NON-NLS-1$
            waitFor("save default wrote no file " + file, () -> Files.isRegularFile(file));
            Properties written = properties(file);
            assertEquals("false", written.getProperty("colors.custom")); //$NON-NLS-1$ //$NON-NLS-2$
            assertTrue("no color saved in the dark theme either (DV-106): " + written,
                    written.stringPropertyNames().stream().noneMatch(key -> key.startsWith("color."))); //$NON-NLS-1$
            dark.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$
            assertTrue("the CSS engine tells that the dark theme names the code area",
                    ui(() -> coloredByTheme(engine, canvas)));
            assertEquals("the dark theme gives no color to the other subclasses of Canvas", List.of(),
                    ui(() -> recolored(engine, others)));

            switchTheme(engine, ThemeManager.NATIVE_THEME_ID, stamp);
            RGB light = ui(() -> canvas.getBackground().getRGB());
            assertFalse("the native theme gives the code area its light default back: " + light, isDark(light));
            Map<ColorKey, RGB> legacy = legacyColors();
            assertEquals("the light theme paints with the legacy defaults", legacy, ui(canvas::palette));
            assertPainted(canvas, legacy, "the light theme", "hex-light.png"); //$NON-NLS-1$
            SWTBot lightDialog = openSettings(viewer);
            assertSwatches(lightDialog, legacy, "the light theme");
            lightDialog.buttonWithId(HexViewer.ID_PREFIX + "settings.close").click(); //$NON-NLS-1$
            LOGGER.info("T267: hex code area {} / {} under the dark theme, palette {}; no color of the theme for {}"
                    + " other Canvas subclasses", background, foreground, mix, others.size());
        } finally {
            ui(() -> {
                engine.setTheme(before, false);
                return null;
            });
        }
    }

    /** {@code #2F2F2F} and {@code #DDDDDD}: the text areas of {@code css/dark.css} (Table, Tree, List, StyledText). */
    private static final RGB TEXT_AREA_BACKGROUND = new RGB(0x2F, 0x2F, 0x2F);
    private static final RGB TEXT_AREA_FOREGROUND = new RGB(0xDD, 0xDD, 0xDD);

    /** {@code java.awt.Color.gray}, which the legacy viewer mixed the theme colors with. */
    private static final RGB GRAY = new RGB(128, 128, 128);

    /** The colors of the legacy {@code HVPSettings} ({@code HexViewerPlus.java:3234-3249}). */
    private static Map<ColorKey, RGB> legacyColors() {
        Map<ColorKey, RGB> colors = new EnumMap<>(ColorKey.class);
        RGB black = new RGB(0, 0, 0);
        RGB white = new RGB(255, 255, 255);
        colors.put(ColorKey.FONT_MAIN, black);
        colors.put(ColorKey.FONT_ALT, black);
        colors.put(ColorKey.BACKGROUND_MAIN, new RGB(246, 248, 253));
        colors.put(ColorKey.BACKGROUND_ALT, new RGB(230, 232, 237));
        colors.put(ColorKey.SELECTION_MAIN_TEXT, white);
        colors.put(ColorKey.SELECTION_MAIN_BACKGROUND, new RGB(0, 0, 255));
        colors.put(ColorKey.SELECTION_MIRROR_TEXT, white);
        colors.put(ColorKey.SELECTION_MIRROR_BACKGROUND, new RGB(149, 149, 149));
        colors.put(ColorKey.FOUND_MATCH_TEXT, black);
        colors.put(ColorKey.FOUND_MATCH_BACKGROUND, new RGB(255, 255, 0));
        colors.put(ColorKey.CURRENT_MATCH_TEXT, black);
        colors.put(ColorKey.CURRENT_MATCH_BACKGROUND, new RGB(0, 255, 0));
        colors.put(ColorKey.CURSOR, black);
        colors.put(ColorKey.HEADER_TEXT, new RGB(28, 31, 37));
        colors.put(ColorKey.HEADER_BACKGROUND, new RGB(188, 191, 197));
        return colors;
    }

    /**
     * The colors of the legacy viewer under a dark theme without a settings
     * file ({@code HexViewerPlus.java:432-442}, with {@code UiUtil.mix}): the
     * theme colors of the viewer, mixed with gray.
     */
    private static Map<ColorKey, RGB> legacyDarkMix(RGB background, RGB foreground) {
        Map<ColorKey, RGB> colors = legacyColors();
        colors.put(ColorKey.FONT_MAIN, foreground);
        colors.put(ColorKey.FONT_ALT, foreground);
        colors.put(ColorKey.BACKGROUND_MAIN, legacyMix(background, GRAY, 0.9));
        colors.put(ColorKey.BACKGROUND_ALT, legacyMix(background, GRAY, 0.8));
        colors.put(ColorKey.CURSOR, foreground);
        colors.put(ColorKey.HEADER_TEXT, legacyMix(foreground, GRAY, 0.4));
        colors.put(ColorKey.HEADER_BACKGROUND, legacyMix(background, GRAY, 0.4));
        return colors;
    }

    /** {@code UiUtil.mix}: {@code c1 * weight + c2 * (1 - weight)}, rounded. */
    private static RGB legacyMix(RGB c1, RGB c2, double weight) {
        return new RGB((int) Math.round(c1.red * weight + c2.red * (1 - weight)),
                (int) Math.round(c1.green * weight + c2.green * (1 - weight)),
                (int) Math.round(c1.blue * weight + c2.blue * (1 - weight)));
    }

    private static boolean isDark(RGB rgb) {
        return 0.299 * rgb.red + 0.587 * rgb.green + 0.114 * rgb.blue < 128;
    }

    /** The stamp of the input the hex part shows. */
    private long shownStamp() {
        return ui(() -> part.multiViewer().shownInput().stamp());
    }

    /**
     * Switches the CSS theme as the theme menu does live, and waits until the
     * hex part shows its item again (the coordinator re-renders the viewers
     * on a theme change); returns the stamp of the input shown then.
     */
    private long switchTheme(IThemeEngine engine, String themeId, long stamp) {
        ui(() -> {
            engine.setTheme(themeId, false);
            return null;
        });
        AtomicReference<Long> shownAgain = new AtomicReference<>();
        waitFor("the hex part did not show its item again after the theme change", () -> ui(() -> {
            ViewerInput shown = part.multiViewer().shownInput();
            if (shown != null && shown.stamp() > stamp && part.multiViewer().currentViewer() instanceof HexViewer hex
                    && hex.canvas().getDataSource().size() > 0) {
                shownAgain.set(shown.stamp());
                return true;
            }
            return false;
        }));
        return shownAgain.get();
    }

    /**
     * The printed code area has the line backgrounds and the header of
     * {@code colors}: the right end of the first two lines, after the text
     * preview (the line break leaves room there), and of the header. The
     * printed image is kept as {@code evidence} under
     * {@code target/t267-screenshots}, for the inspection of task T058.
     */
    private static void assertPainted(HexCanvas canvas, Map<ColorKey, RGB> colors, String what, String evidence) {
        PaintedLines painted = ui(() -> {
            ImageData printed = print(canvas);
            if (printed == null) {
                return null;
            }
            int offset = canvas.getBorderWidth();
            int x = canvas.getClientArea().width - 2 + offset;
            int header = canvas.headerHeight();
            int line = canvas.lineHeight();
            return new PaintedLines(pixel(printed, x, header / 2 + offset), pixel(printed, x, header + line / 2 + offset),
                    pixel(printed, x, header + line + line / 2 + offset), (canvas.topLine() & 1) == 1, printed);
        });
        assumeTrue("Control.print is not supported here", painted != null);
        saveEvidence(painted.image(), evidence);
        // the stripes of the legacy layout: the odd lines in the alternate background
        assertEquals(what + ": the header", colors.get(ColorKey.HEADER_BACKGROUND), painted.header());
        assertEquals(what + ": the first line",
                colors.get(painted.firstOdd() ? ColorKey.BACKGROUND_ALT : ColorKey.BACKGROUND_MAIN), painted.first());
        assertEquals(what + ": the second line",
                colors.get(painted.firstOdd() ? ColorKey.BACKGROUND_MAIN : ColorKey.BACKGROUND_ALT), painted.second());
    }

    /** Pixels of the printed code area: the header and the first two lines shown, and whether the first is odd. */
    private record PaintedLines(RGB header, RGB first, RGB second, boolean firstOdd, ImageData image) {
    }

    /**
     * Saves a printed image as a PNG under {@code target/t267-screenshots} (the
     * folder of the harness settings file, {@code -Diped.rcp.hexviewer.file});
     * nothing without it.
     */
    private static void saveEvidence(ImageData image, String name) {
        String property = System.getProperty(HexSettingsStore.FILE_PROP);
        if (image == null || property == null || property.isBlank()) {
            return;
        }
        Path file = Path.of(property).toAbsolutePath().getParent().resolve("t267-screenshots").resolve(name); //$NON-NLS-1$
        try {
            Files.createDirectories(file.getParent());
            ImageLoader loader = new ImageLoader();
            loader.data = new ImageData[] { image };
            loader.save(file.toString(), SWT.IMAGE_PNG);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not save the evidence image {}: {}", file, e.toString());
        }
    }

    /** The color boxes of the settings dialog show {@code colors}. */
    private static void assertSwatches(SWTBot dialog, Map<ColorKey, RGB> colors, String what) {
        for (ColorKey key : ColorKey.values()) {
            SWTBotButton button = dialog
                    .buttonWithId(HexViewer.ID_PREFIX + "settings.color." + key.name().toLowerCase(Locale.ROOT)); //$NON-NLS-1$
            RGB shown = ui(() -> {
                ImageData data = button.widget.getImage().getImageData();
                return pixel(data, data.width / 2, data.height / 2);
            });
            assertEquals(what + ": the box of " + key, colors.get(key), shown);
        }
    }

    /**
     * The backgrounds of the subclasses of {@code Canvas} of the application
     * and of this test, in every shell, other than the code area and the
     * gallery, which the dark theme names (the timeline, its legend and the
     * image viewer, when created, and the probes of the test). UI thread.
     */
    private static Map<Control, RGB> otherCanvasColors() {
        Map<Control, RGB> colors = new LinkedHashMap<>();
        for (Shell shell : Display.getDefault().getShells()) {
            collectOtherCanvases(shell, colors);
        }
        return colors;
    }

    /**
     * The canvases of {@code before}, of those still alive, that the theme in
     * use recolored: a rule of its style sheet gives them a color, or they
     * report a background that is neither the one they had then nor that of
     * the composite around them. The background around them is no color of
     * their own: the renderer makes the workbench windows with
     * {@code SWT.INHERIT_DEFAULT} ({@code WBWRenderer}), and in them SWT gives
     * a composite without scroll bars the background of its parent
     * ({@code Control.findBackgroundControl}). So the chart of the timeline
     * reports that of its {@code SashForm}, which the theme darkens, and its
     * legend, which has a scroll bar, the default of the widget. UI thread.
     */
    private static List<String> recolored(IThemeEngine engine, Map<Control, RGB> before) {
        List<String> recolored = new ArrayList<>();
        before.forEach((canvas, former) -> {
            if (canvas.isDisposed()) {
                return;
            }
            boolean colored = coloredByTheme(engine, canvas);
            RGB shown = canvas.getBackground().getRGB();
            RGB around = canvas.getParent().getBackground().getRGB();
            String found = canvas.getClass().getName() + ": colored by a rule " + colored + ", background " + former
                    + " -> " + shown + ", around it " + around;
            LOGGER.info("T267: {}", found);
            if (colored || !shown.equals(former) && !shown.equals(around)) {
                recolored.add(found);
            }
        });
        return recolored;
    }

    /**
     * Whether a rule of the style sheet in use gives {@code control} itself a
     * background or a text color, as the CSS engine computes its style. The
     * color a control reports does not tell it ({@link #recolored}). UI thread.
     */
    private static boolean coloredByTheme(IThemeEngine engine, Control control) {
        // getStyle answers null also for a widget the engine never styled, which would pass for one without a rule:
        // style it first, as the skin listener of the engine does when a widget is created
        engine.applyStyles(control, false);
        CSSStyleDeclaration style = engine.getStyle(control);
        return style != null && Stream.of("background", "background-color", "color") //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                .anyMatch(property -> style.getPropertyCSSValue(property) != null);
    }

    private static void collectOtherCanvases(Composite parent, Map<Control, RGB> colors) {
        for (Control child : parent.getChildren()) {
            String type = child.getClass().getName();
            if (child instanceof org.eclipse.swt.widgets.Canvas && type.startsWith("iped.rcp.") //$NON-NLS-1$
                    && !(child instanceof HexCanvas) && !type.endsWith(".ResultGallery")) { //$NON-NLS-1$
                colors.put(child, child.getBackground().getRGB());
            }
            if (child instanceof Composite composite) {
                collectOtherCanvases(composite, colors);
            }
        }
    }

    /**
     * The control as it draws itself, through {@code Control.print} (it works
     * with the desktop locked, where a window gets no paint), or {@code null}
     * when the platform cannot print it. UI thread.
     */
    private static ImageData print(Control control) {
        Rectangle size = control.getBounds();
        Image image = new Image(control.getDisplay(), Math.max(1, size.width), Math.max(1, size.height));
        try {
            GC gc = new GC(image);
            try {
                if (!control.print(gc)) {
                    return null;
                }
            } finally {
                gc.dispose();
            }
            return image.getImageData();
        } finally {
            image.dispose();
        }
    }

    private static RGB pixel(ImageData data, int x, int y) {
        return data.palette.getRGB(data.getPixel(x, y));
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
    // helpers: settings files

    /**
     * The default settings file of the harness ({@code -Diped.rcp.hexviewer.file},
     * in {@code target/}, never the file of the user), backed up for the end of
     * the test, deleted, and the default of the process dropped: the next
     * viewer starts as on a machine without the file.
     */
    private Path startWithoutDefaultFile() throws IOException {
        String property = System.getProperty(HexSettingsStore.FILE_PROP);
        assertNotNull("the harness must point -D" + HexSettingsStore.FILE_PROP + " into target/", property); //$NON-NLS-1$ //$NON-NLS-2$
        Path file = HexSettingsStore.defaultFile();
        assertFalse("never the file of the user: " + file,
                file.startsWith(Path.of(System.getProperty("user.home"), ".iped"))); //$NON-NLS-1$ //$NON-NLS-2$
        if (!defaultFileTouched) {
            defaultFileBefore = Files.exists(file) ? Files.readAllBytes(file) : null;
            defaultFileTouched = true;
        }
        Files.deleteIfExists(file);
        UIThreadRunnable.syncExec((VoidResult) HexViewer::dropDefaultSettings);
        return file;
    }

    /** A new hex viewer in a shell of its own, as a new part creates one: it takes the default settings. */
    private HexViewer probeViewer() {
        return ui(() -> {
            Shell shell = new Shell(Display.getDefault());
            shell.setText("T130 hex settings"); //$NON-NLS-1$
            shell.setLayout(new FillLayout());
            probeShells.add(shell);
            HexViewer viewer = new HexViewer();
            probeViewers.add(viewer);
            viewer.createControl(shell, PROBE_HOST);
            shell.setSize(700, 400);
            shell.open();
            return viewer;
        });
    }

    /**
     * A new hex viewer of exactly {@code width} by {@code height} points, in a
     * composite of that size in a shell of its own (task T268): the shell has
     * no layout, so its size limits never change the width of the viewer.
     */
    private HexViewer probeViewer(int width, int height) {
        return ui(() -> {
            Shell shell = new Shell(Display.getDefault());
            shell.setText("T268 hex position bar " + width); //$NON-NLS-1$
            probeShells.add(shell);
            Composite holder = new Composite(shell, SWT.NONE);
            holder.setLayout(new FillLayout());
            HexViewer viewer = new HexViewer();
            probeViewers.add(viewer);
            viewer.createControl(holder, PROBE_HOST);
            Rectangle trim = shell.computeTrim(0, 0, width + 20, height + 20);
            shell.setSize(trim.width, trim.height);
            holder.setBounds(0, 0, width, height);
            shell.open();
            holder.layout(true, true);
            return viewer;
        });
    }

    /** Opens the settings dialog of {@code viewer} from its menu. */
    private SWTBot openSettings(HexViewer viewer) {
        selectMenu(ui(viewer::canvas), "HexViewerPlus.settings"); //$NON-NLS-1$
        return dialog("HexViewerPlus.settings"); //$NON-NLS-1$
    }

    /** The message box of the viewer (titled {@code HexViewerPlus.appName}), once it is open. */
    private SWTBotShell messageBox() {
        WaitForObjectCondition<Shell> opened = Conditions
                .waitForShell(WidgetMatcherFactory.withText(viewerText("HexViewerPlus.appName"))); //$NON-NLS-1$
        bot.waitUntil(opened, LOAD_TIMEOUT_MS);
        return new SWTBotShell(opened.get(0));
    }

    private static Properties properties(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    /** Every value of the settings, the 15 colors and whether they were picked included. */
    private static Map<String, Object> snapshot(HexSettings settings) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("mode", settings.mode); //$NON-NLS-1$
        values.put("codeType", settings.codeType); //$NON-NLS-1$
        values.put("positionCodeType", settings.positionCodeType); //$NON-NLS-1$
        values.put("background", settings.background); //$NON-NLS-1$
        values.put("fontName", settings.fontName); //$NON-NLS-1$
        values.put("fontSize", settings.fontSize); //$NON-NLS-1$
        values.put("positionFormat", settings.positionFormat); //$NON-NLS-1$
        values.put("cursorShape", settings.cursorShape); //$NON-NLS-1$
        values.put("hexLowerCase", settings.hexLowerCase); //$NON-NLS-1$
        values.put("showHeader", settings.showHeader); //$NON-NLS-1$
        values.put("showLineNumbers", settings.showLineNumbers); //$NON-NLS-1$
        values.put("lineBreak", settings.lineBreak); //$NON-NLS-1$
        values.put("showUnprintables", settings.showUnprintables); //$NON-NLS-1$
        values.put("lineNumberBackground", settings.lineNumberBackground); //$NON-NLS-1$
        values.put("showPositionBar", settings.showPositionBar); //$NON-NLS-1$
        values.put("showSelectionBar", settings.showSelectionBar); //$NON-NLS-1$
        values.put("cursorBlink", settings.cursorBlink); //$NON-NLS-1$
        values.put("bytesPerLine", settings.bytesPerLine); //$NON-NLS-1$
        values.put("customColors", settings.hasCustomColors()); //$NON-NLS-1$
        for (ColorKey key : ColorKey.values()) {
            values.put(key.name(), settings.color(key));
        }
        return values;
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

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
