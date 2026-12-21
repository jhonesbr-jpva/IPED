package iped.rcp.viewers.hex;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.action.LegacyActionTools;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.io.SeekableInputStream;
import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.hex.HexSettings.ColorKey;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.HitNavigator;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;
import iped.utils.IOUtil;

/**
 * The hex viewer of the SWT pipeline (task T130, inventory VW-02): the SWT
 * counterpart of the legacy {@code HexViewerPlus}, without AWT, Swing or
 * DeltaHex. A {@link HexCanvas} over a {@link HexDataSource}, the position bar
 * (position in the chosen base, charset with filter, search result, "Options")
 * and the selection bar of the legacy viewer ({@code HexViewerPlus.java:319-402}),
 * the popup menu with the legacy enabling rules ({@code :635-780}), Ctrl+C
 * (code in the code area, text in the text area), Ctrl+F (search) and Ctrl+G
 * (go to position) ({@code :276-292}), and the JFace dialogs of the search,
 * go to position/hit, block selection and settings.
 *
 * <p>
 * As in the legacy viewer, the highlight terms of the query are not searched
 * by themselves ({@code HexViewerPlus.java:535-543}); the previous/next hit
 * buttons of the part move between the matches of the last search
 * ({@code getHitsSupported() == 1}). A new viewer takes the default settings,
 * read from {@code ~/.iped/hexviewer.properties} on the first use in the
 * process and written by "save default" of the settings dialog (user decision
 * DS-09 (a), {@link HexSettingsStore}).
 *
 * <p>
 * Labels reuse the legacy keys of the viewer catalog
 * ({@code iped-viewer-messages}: {@code HexViewerPlus.*},
 * {@code ProgressDialog.*}) and of the desktop catalog
 * ({@code HexSearcherImpl.*}).
 */
public final class HexViewer implements ContentViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(HexViewer.class);

    /** SWTBot widget id key. */
    public static final String SWTBOT_KEY = "org.eclipse.swtbot.widget.key"; //$NON-NLS-1$
    /** Prefix of the SWTBot ids of the hex viewer widgets. */
    public static final String ID_PREFIX = "iped.rcp.viewers.hex."; //$NON-NLS-1$
    public static final String CANVAS_ID = ID_PREFIX + "canvas"; //$NON-NLS-1$
    public static final String POSITION_ID = ID_PREFIX + "position"; //$NON-NLS-1$
    public static final String CHARSET_ID = ID_PREFIX + "charset"; //$NON-NLS-1$
    public static final String RESULT_ID = ID_PREFIX + "result"; //$NON-NLS-1$
    public static final String OPTIONS_ID = ID_PREFIX + "options"; //$NON-NLS-1$
    public static final String SELECTION_START_ID = ID_PREFIX + "selection.start"; //$NON-NLS-1$
    public static final String SELECTION_END_ID = ID_PREFIX + "selection.end"; //$NON-NLS-1$

    /** Catalog of the legacy viewer labels. */
    static final String VIEWER_BUNDLE = "iped-viewer-messages"; //$NON-NLS-1$

    /** Width of the position and selection fields (legacy {@code Dimension(200, ...)}). */
    private static final int FIELD_WIDTH = 200;

    /**
     * What makes the menu of the viewer visible from the "Options" button: the
     * native popup or, in the SWTBot harness, a recorder (a visible popup menu
     * runs a modal loop that only a real click ends). Task T268.
     */
    private static volatile Consumer<Menu> menuOpener = HexViewer::showMenu;

    /**
     * Default settings of the process, {@code null} until the first viewer
     * reads them from {@link HexSettingsStore#defaultFile()}; "save default"
     * replaces them and writes the file, "load default" restores them (the
     * legacy {@code defaultSettings}, read from {@code ~/.iped/iped.hvp} by
     * each new viewer, {@code HexViewerPlus.java:406-413,1235-1249}). UI
     * thread.
     */
    private static HexSettings defaults;

    private ViewerHost host;
    private Composite root;
    private HexCanvas canvas;
    private Composite positionBar;
    private Composite selectionBar;
    private Text position;
    private Combo charsetCombo;
    private Label result;
    private Text selectionStart;
    private Text selectionEnd;
    private Menu menu;
    private MenuItem searchItem;
    private MenuItem nextHitItem;
    private MenuItem previousHitItem;
    private MenuItem goToHitItem;
    private MenuItem goToPositionItem;
    private MenuItem selectBlockItem;
    private MenuItem selectAllItem;
    private MenuItem copyHexItem;
    private MenuItem copyTextItem;
    private MenuItem settingsItem;

    private final HexSettings settings = defaultSettings().copy();
    private final HexSearchDialog.State searchState = new HexSearchDialog.State();
    private final HexGoToDialog.State goToState = new HexGoToDialog.State();
    private final HexGoToDialog.State goToHitState = new HexGoToDialog.State();
    private final HexSelectBlockDialog.State selectState = new HexSelectBlockDialog.State();
    private final List<String> charsets = new ArrayList<>(Charset.availableCharsets().keySet());
    private HexSearchJob runningSearch;
    private ViewerInput shown;
    private final Object preparedLock = new Object();
    /** Content opened by {@link #prepare} for the input of the same stamp; guarded by {@link #preparedLock}. */
    private Prepared prepared;
    private final Navigator navigator = new Navigator();

    private record Prepared(long stamp, HexDataSource source) {
    }

    // ------------------------------------------------------------------
    // labels

    /** A label of the legacy viewer catalog (plain text, not a {@code MessageFormat} pattern). */
    static String text(String key) {
        return Messages.getString(VIEWER_BUNDLE, key);
    }

    /** A label of the desktop catalog. */
    static String desktopText(String key) {
        return Messages.getString(key);
    }

    /** Title of the legacy dialogs: {@code "<name> - Hex Viewer Plus"}. */
    static String title(String key) {
        return text(key) + " - " + text("HexViewerPlus.appName"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    // ------------------------------------------------------------------
    // default settings

    /**
     * The default settings of the process, read from the settings file on the
     * first call: a missing file, one that cannot be read and invalid values
     * give the legacy defaults, without an error (the store logs a WARN for
     * the last two). UI thread.
     */
    static HexSettings defaultSettings() {
        if (defaults == null) {
            Path file = HexSettingsStore.defaultFile();
            defaults = HexSettingsStore.read(file).settings();
            LOGGER.debug("Hex viewer default settings read from {}", file);
        }
        return defaults;
    }

    /**
     * "Save default": {@code values} become the default settings of the
     * process and are written to the settings file. A failed write leaves a
     * WARN, as the legacy {@code HVPSettings.saveObject} did. UI thread.
     */
    static void saveDefaultSettings(HexSettings values) {
        defaults = values.copy();
        Path file = HexSettingsStore.defaultFile();
        try {
            HexSettingsStore.write(file, defaults);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not save the default settings of the hex viewer to {}", file, e);
        }
    }

    /**
     * Test hook: forgets the default settings read on the first use, so the
     * next viewer reads the settings file again, as at a new start of the UI.
     * UI thread.
     */
    public static void dropDefaultSettings() {
        defaults = null;
    }

    /**
     * Test hook of the SWTBot harness (task T268): replaces what makes the
     * menu visible from the "Options" button ({@code null}: the native popup)
     * and returns the previous opener.
     */
    public static Consumer<Menu> setMenuOpener(Consumer<Menu> next) {
        Consumer<Menu> previous = menuOpener;
        menuOpener = next == null ? HexViewer::showMenu : next;
        return previous;
    }

    private static void showMenu(Menu menu) {
        menu.setVisible(true);
    }

    // ------------------------------------------------------------------
    // ContentViewer

    @Override
    public String id() {
        return "hex"; //$NON-NLS-1$
    }

    /** Every type (legacy {@code HexViewerPlus.isSupportedType}). */
    @Override
    public boolean supports(String mediaType) {
        return true;
    }

    @Override
    public Control createControl(Composite parent, ViewerHost viewerHost) {
        this.host = viewerHost;
        root = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        layout.verticalSpacing = 0;
        root.setLayout(layout);

        // a font of a settings file that this system does not have: the platform text font
        settings.fontName = HexCanvas.installedFont(parent.getDisplay(), settings.fontName);
        canvas = new HexCanvas(root);
        canvas.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        canvas.setData(SWTBOT_KEY, CANVAS_ID);
        canvas.setSettings(settings);
        canvas.addCaretListener(this::updatePosition);
        canvas.addSelectionListener(this::updateSelection);
        canvas.addListener(SWT.KeyDown, this::shortcut);

        createPositionBar();
        createSelectionBar();
        createMenu();
        canvas.setMenu(menu);
        applyBars();
        updatePosition();
        updateSelection();
        return root;
    }

    /**
     * The position bar (legacy {@code HexViewerPlus.java:318-351}): the
     * position and the charset from the left edge, the search result and
     * "Options" against the right edge. Task T268: the button always ends at
     * the right edge of the bar, whole; the result shrinks first, then the bar
     * wraps the result and the button to a second row ({@link PositionBarLayout});
     * the controls keep their order.
     */
    private void createPositionBar() {
        positionBar = new Composite(root, SWT.NONE);
        // GridLayout spacing and the former margins of the bar
        positionBar.setLayout(new PositionBarLayout(2, 5));
        positionBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        label(positionBar, text("HexViewerPlus.position")); //$NON-NLS-1$
        position = readOnlyField(positionBar, POSITION_ID, new PositionBarLayout.Width(FIELD_WIDTH));
        new Label(positionBar, SWT.NONE).setText("    "); //$NON-NLS-1$
        label(positionBar, text("HexViewerPlus.charset")); //$NON-NLS-1$
        charsetCombo = new Combo(positionBar, SWT.DROP_DOWN);
        charsetCombo.setData(SWTBOT_KEY, CHARSET_ID);
        charsetCombo.setLayoutData(new PositionBarLayout.Width(150));
        HexSearchDialog.installCharsetFilter(charsetCombo, charsets, canvas.getCharset().name(), this::charsetChosen);
        result = new Label(positionBar, SWT.NONE);
        result.setData(SWTBOT_KEY, RESULT_ID);
        // its preferred width; it takes the room left between the charset and the button
        result.setLayoutData(new PositionBarLayout.Width(FIELD_WIDTH));
        result.setAlignment(SWT.RIGHT);
        Button options = new Button(positionBar, SWT.PUSH);
        options.setText(text("HexViewerPlus.options")); //$NON-NLS-1$
        options.setData(SWTBOT_KEY, OPTIONS_ID);
        options.addListener(SWT.Selection, event -> {
            updateMenu();
            Point at = options.toDisplay(0, options.getSize().y);
            menu.setLocation(at);
            menuOpener.accept(menu);
        });
    }

    private void createSelectionBar() {
        selectionBar = new Composite(root, SWT.NONE);
        GridLayout layout = new GridLayout(4, false);
        layout.marginHeight = 2;
        layout.marginWidth = 2;
        selectionBar.setLayout(layout);
        selectionBar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        label(selectionBar, text("HexViewerPlus.selection")); //$NON-NLS-1$
        selectionStart = readOnlyField(selectionBar, SELECTION_START_ID, fieldGridData());
        label(selectionBar, text("HexViewerPlus.to")); //$NON-NLS-1$
        selectionEnd = readOnlyField(selectionBar, SELECTION_END_ID, fieldGridData());
    }

    private static Label label(Composite parent, String text) {
        Label label = new Label(parent, SWT.NONE);
        label.setText(text);
        return label;
    }

    private static GridData fieldGridData() {
        GridData data = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        data.widthHint = FIELD_WIDTH;
        return data;
    }

    private static Text readOnlyField(Composite parent, String id, Object layoutData) {
        Text field = new Text(parent, SWT.BORDER | SWT.READ_ONLY | SWT.RIGHT);
        field.setLayoutData(layoutData);
        field.setData(SWTBOT_KEY, id);
        return field;
    }

    private void createMenu() {
        menu = new Menu(canvas);
        searchItem = item(text("HexViewerPlus.search") + '\t' + LegacyActionTools.convertAccelerator(SWT.MOD1 | 'F'), //$NON-NLS-1$
                this::openSearch);
        nextHitItem = item(text("HexViewerPlus.nextHit"), () -> scrollToNextHit(true)); //$NON-NLS-1$
        previousHitItem = item(text("HexViewerPlus.preHit"), () -> scrollToNextHit(false)); //$NON-NLS-1$
        goToHitItem = item(text("HexViewerPlus.goToHit"), this::openGoToHit); //$NON-NLS-1$
        new MenuItem(menu, SWT.SEPARATOR);
        goToPositionItem = item(text("HexViewerPlus.goToPosition") + '\t' //$NON-NLS-1$
                + LegacyActionTools.convertAccelerator(SWT.MOD1 | 'G'), this::openGoToPosition);
        new MenuItem(menu, SWT.SEPARATOR);
        selectBlockItem = item(text("HexViewerPlus.selectBlock"), this::openSelectBlock); //$NON-NLS-1$
        selectAllItem = item(text("HexViewerPlus.selectAll"), () -> canvas.selectAll()); //$NON-NLS-1$
        new MenuItem(menu, SWT.SEPARATOR);
        copyHexItem = item(text("HexViewerPlus.copyHex"), this::copyHex); //$NON-NLS-1$
        copyTextItem = item(text("HexViewerPlus.copyText"), this::copyText); //$NON-NLS-1$
        new MenuItem(menu, SWT.SEPARATOR);
        settingsItem = item(text("HexViewerPlus.settings"), this::openSettings); //$NON-NLS-1$
        menu.addListener(SWT.Show, event -> updateMenu());
    }

    private MenuItem item(String label, Runnable action) {
        MenuItem item = new MenuItem(menu, SWT.PUSH);
        item.setText(label);
        item.addListener(SWT.Selection, event -> action.run());
        return item;
    }

    /** Legacy {@code verifyEnabledItensPopupMenu} ({@code HexViewerPlus.java:757-780}). */
    private void updateMenu() {
        int total = canvas.getMatches().size();
        int current = canvas.getCurrentMatch();
        goToHitItem.setEnabled(total > 0);
        nextHitItem.setEnabled(total > 0 && current < total - 1);
        previousHitItem.setEnabled(total > 0 && current > 0);
        boolean selection = canvas.hasSelection();
        copyHexItem.setEnabled(selection);
        copyTextItem.setEnabled(selection);
        searchItem.setEnabled(true);
        goToPositionItem.setEnabled(true);
        selectBlockItem.setEnabled(true);
        selectAllItem.setEnabled(true);
        settingsItem.setEnabled(true);
    }

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) throws Exception {
        IItem item = input.item();
        SeekableInputStream stream = item.getSeekableInputStream();
        HexDataSource source;
        try {
            source = new HexDataSource(stream);
        } catch (Exception e) {
            IOUtil.closeQuietly(stream);
            throw e;
        }
        // reads the first page now, off the UI thread
        source.byteAt(0);
        if (monitor.isCanceled()) {
            source.close();
            return;
        }
        Prepared stale;
        synchronized (preparedLock) {
            stale = prepared;
            prepared = new Prepared(input.stamp(), source);
        }
        if (stale != null) {
            stale.source().close();
        }
    }

    @Override
    public void show(ViewerInput input) {
        HexDataSource source = null;
        synchronized (preparedLock) {
            if (prepared != null && prepared.stamp() == input.stamp()) {
                source = prepared.source();
                prepared = null;
            }
        }
        if (source == null) {
            LOGGER.debug("No prepared content for input {}", input.stamp());
            source = new HexDataSource();
        }
        discardSearch();
        HexDataSource old = canvas.getDataSource();
        canvas.setDataSource(source);
        if (old != source) {
            old.close();
        }
        shown = input;
        // legacy loadFile: hits and result cleared, search history emptied
        result.setText(""); //$NON-NLS-1$
        searchState.history.clear();
        searchState.term = ""; //$NON-NLS-1$
        updatePosition();
        updateSelection();
    }

    @Override
    public void clear() {
        discardSearch();
        HexDataSource old = canvas.getDataSource();
        canvas.setDataSource(new HexDataSource());
        old.close();
        closePrepared();
        shown = null;
        result.setText(""); //$NON-NLS-1$
        searchState.history.clear();
        searchState.term = ""; //$NON-NLS-1$
    }

    @Override
    public void dispose() {
        discardSearch();
        closePrepared();
        if (menu != null && !menu.isDisposed()) {
            menu.dispose();
        }
    }

    private void closePrepared() {
        Prepared stale;
        synchronized (preparedLock) {
            stale = prepared;
            prepared = null;
        }
        if (stale != null) {
            stale.source().close();
        }
    }

    @Override
    public HitNavigator hits() {
        return navigator;
    }

    // ------------------------------------------------------------------
    // bars

    private void updatePosition() {
        if (position != null && !position.isDisposed()) {
            position.setText(settings.positionFormat.format(canvas.caretPosition()));
        }
    }

    private void updateSelection() {
        if (selectionStart == null || selectionStart.isDisposed()) {
            return;
        }
        if (canvas.hasSelection()) {
            selectionStart.setText(settings.positionFormat.format(canvas.selectionFirst()));
            selectionEnd.setText(settings.positionFormat.format(canvas.selectionLast()));
        } else {
            selectionStart.setText(""); //$NON-NLS-1$
            selectionEnd.setText(""); //$NON-NLS-1$
        }
    }

    private void applyBars() {
        setBarVisible(positionBar, settings.showPositionBar);
        setBarVisible(selectionBar, settings.showSelectionBar);
        root.layout(true, true);
    }

    private static void setBarVisible(Composite bar, boolean visible) {
        ((GridData) bar.getLayoutData()).exclude = !visible;
        bar.setVisible(visible);
    }

    private void charsetChosen(String name) {
        try {
            if (Charset.isSupported(name) && Charset.forName(name).canEncode()) {
                canvas.setCharset(Charset.forName(name));
                // legacy: the search dialog follows the charset of the bar
                searchState.charset = name;
            }
        } catch (IllegalArgumentException e) {
            LOGGER.debug("Charset {} not available", name);
        }
    }

    // ------------------------------------------------------------------
    // commands

    /**
     * Ctrl+C, Ctrl+F and Ctrl+G of the legacy viewer ({@code HexViewerPlus.java:276-292})
     * and Ctrl+A, which the DeltaHex code area handled itself
     * ({@code setHandleClipboard(true)}: select all).
     */
    private void shortcut(Event event) {
        if ((event.stateMask & SWT.MOD1) == 0 || (event.stateMask & (SWT.SHIFT | SWT.ALT)) != 0) {
            return;
        }
        switch (Character.toLowerCase((char) event.keyCode)) {
            case 'a' -> canvas.selectAll();
            case 'c' -> copy();
            case 'f' -> openSearch();
            case 'g' -> openGoToPosition();
            default -> {
                return;
            }
        }
        event.doit = false;
    }

    /** Legacy Ctrl+C: the code in the code area ({@code copyAsCode}), the bytes as text in the text area ({@code copy}). */
    private void copy() {
        if (!canvas.hasSelection()) {
            return;
        }
        if (canvas.isTextSectionActive()) {
            // DeltaHex copy(): the text flavor of the bytes is UTF-8
            byte[] bytes = selectedBytes();
            if (bytes != null) {
                toClipboard(new String(bytes, StandardCharsets.UTF_8));
            }
        } else {
            copyHex();
        }
    }

    /** "Copy hexadecimal": the codes of the selected bytes ({@code copyAsCode}). */
    private void copyHex() {
        byte[] bytes = selectedBytes();
        if (bytes != null) {
            try {
                toClipboard(HexSettings.codeText(bytes, bytes.length, settings.codeType, settings.hexLowerCase));
            } catch (OutOfMemoryError e) {
                LOGGER.warn("The selection of {} bytes is too large to copy", bytes.length);
            }
        }
    }

    /** "Copy text": the selected bytes decoded in the charset of the viewer. */
    private void copyText() {
        byte[] bytes = selectedBytes();
        if (bytes != null) {
            toClipboard(new String(bytes, canvas.getCharset()));
        }
    }

    /**
     * The bytes from {@code getFirst()} to {@code getLast()} of the selection
     * (DeltaHex {@code data.copy(first, last - first + 1)}), at most
     * {@link Integer#MAX_VALUE} as in the legacy {@code ByteArraySeekData.copy},
     * or {@code null} without a selection or memory.
     */
    private byte[] selectedBytes() {
        if (!canvas.hasSelection()) {
            return null;
        }
        HexDataSource data = canvas.getDataSource();
        long first = Math.max(0, canvas.selectionFirst());
        long last = Math.min(canvas.selectionLast(), data.size() - 1);
        if (last < first) {
            return null;
        }
        long length = Math.min(last - first + 1, Integer.MAX_VALUE - 8);
        try {
            byte[] bytes = new byte[(int) length];
            int read = data.read(first, bytes, 0, bytes.length);
            if (read < bytes.length) {
                byte[] shorter = new byte[read];
                System.arraycopy(bytes, 0, shorter, 0, read);
                return shorter;
            }
            return bytes;
        } catch (OutOfMemoryError e) {
            LOGGER.warn("The selection of {} bytes is too large to copy", length);
            return null;
        }
    }

    private void toClipboard(String text) {
        if (text.isEmpty()) {
            return;
        }
        Clipboard clipboard = new Clipboard(canvas.getDisplay());
        try {
            clipboard.setContents(new Object[] { text }, new Transfer[] { TextTransfer.getInstance() });
        } catch (SWTError | IllegalArgumentException e) {
            LOGGER.warn("Could not put the hex viewer selection on the clipboard", e);
        } finally {
            clipboard.dispose();
        }
    }

    private Shell shell() {
        return canvas.getShell();
    }

    private void openSearch() {
        HexSearchDialog dialog = new HexSearchDialog(shell(), searchState, charsets);
        if (dialog.open() != HexSearchDialog.OK || shown == null || shown.item() == null) {
            // legacy: the dialog opens without an item too, and its OK then searches nothing
            return;
        }
        HexSearchDialog.Request request = dialog.request();
        long offset = searchState.fromStart ? 0 : canvas.caretPosition();
        Charset charset = request.charset() != null ? request.charset() : canvas.getCharset();
        HexSearchJob.Request search = new HexSearchJob.Request(shown.item(), charset, request.term(), offset,
                request.text(), request.ignoreCase(), request.maxHits());
        discardSearch();
        ViewerInput input = shown;
        HexSearchJob job = new HexSearchJob(shell(), search, outcome -> {
            if (input == shown && !canvas.isDisposed()) {
                showResult(outcome);
            }
        });
        runningSearch = job;
        job.schedule();
    }

    /** Legacy end of {@code GetResultsSearch.doInBackground} ({@code HexSearcherImpl.java:245-262}). */
    private void showResult(HexSearchJob.Result outcome) {
        List<HexSearchJob.Match> matches = outcome.matches();
        canvas.setMatches(matches);
        if (!matches.isEmpty()) {
            canvas.setCurrentMatch(0);
            HexSearchJob.Match first = matches.get(0);
            canvas.revealPosition(first.position());
            canvas.setCaretPosition(first.position() + first.length());
            result.setText(desktopText("HexSearcherImpl.hit") + " 1 " + desktopText("HexSearcherImpl.of") + " " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
                    + matches.size());
        } else {
            result.setText(desktopText("HexSearcherImpl.noHits")); //$NON-NLS-1$
        }
        positionBar.layout(true);
    }

    private void discardSearch() {
        HexSearchJob job = runningSearch;
        runningSearch = null;
        if (job != null && !job.isDone()) {
            job.discard();
        }
    }

    /** Legacy {@code scrollToNextHit}: no wrap-around ({@code HexViewerPlus.java:569-596}). */
    void scrollToNextHit(boolean forward) {
        List<HexSearchJob.Match> matches = canvas.getMatches();
        int total = matches.size();
        if (total == 0) {
            return;
        }
        int current = canvas.getCurrentMatch();
        int next = forward ? current + 1 : current - 1;
        if (next >= 0 && next < total) {
            goToMatch(next);
            canvas.forceFocus();
        }
        showHitPosition();
    }

    private void goToMatch(int index) {
        canvas.setCurrentMatch(index);
        HexSearchJob.Match match = canvas.getMatches().get(index);
        canvas.revealPosition(match.position());
        canvas.setCaretPosition(match.position() + match.length());
    }

    private void showHitPosition() {
        result.setText(text("HexViewerPlus.hit") + " " + (canvas.getCurrentMatch() + 1) + " " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + text("HexViewerPlus.of") + " " + canvas.getMatches().size()); //$NON-NLS-1$ //$NON-NLS-2$
        positionBar.layout(true);
    }

    private void openGoToPosition() {
        HexGoToDialog dialog = new HexGoToDialog(shell(), goToState, HexGoToDialog.Kind.POSITION, 0);
        if (dialog.open() != HexGoToDialog.OK) {
            return;
        }
        long target = dialog.value();
        if (!goToState.fromStart) {
            // both are non-negative: saturate instead of overflowing
            long caret = canvas.caretPosition();
            target = target > Long.MAX_VALUE - caret ? Long.MAX_VALUE : target + caret;
        }
        long size = canvas.getDataSource().size();
        target = Math.min(target, size);
        canvas.revealPosition(target);
        canvas.setCaretPosition(target);
    }

    private void openGoToHit() {
        int total = canvas.getMatches().size();
        if (total == 0) {
            return;
        }
        HexGoToDialog dialog = new HexGoToDialog(shell(), goToHitState, HexGoToDialog.Kind.HIT, total);
        if (dialog.open() != HexGoToDialog.OK) {
            return;
        }
        goToMatch((int) dialog.value() - 1);
        showHitPosition();
    }

    private void openSelectBlock() {
        HexSelectBlockDialog dialog = new HexSelectBlockDialog(shell(), selectState);
        if (dialog.open() != HexSelectBlockDialog.OK) {
            return;
        }
        long first = dialog.start();
        long second = dialog.end();
        if (selectState.bySize) {
            // both are non-negative: saturate instead of overflowing
            second = second > Long.MAX_VALUE - first ? Long.MAX_VALUE : second + first;
        }
        long size = canvas.getDataSource().size();
        first = Math.min(first, size);
        second = Math.min(second, size);
        canvas.revealPosition(second);
        canvas.setCaretPosition(second);
        canvas.setSelection(first, second);
    }

    private void openSettings() {
        HexSettingsDialog dialog = new HexSettingsDialog(shell(), settings, new HexSettingsDialog.Defaults() {
            @Override
            public HexSettings load() {
                return defaultSettings().copy();
            }

            @Override
            public void save(HexSettings values) {
                saveDefaultSettings(values);
            }
        }, this::applySettings, this::shownColors);
        dialog.open();
    }

    /**
     * The colors the code area paints with for {@code values} under the theme
     * of now (task T267), which the color boxes of the settings dialog show;
     * the colors of {@code values} once the code area is gone.
     */
    private Map<ColorKey, RGB> shownColors(HexSettings values) {
        return canvas == null || canvas.isDisposed() ? values.palette(null, null) : canvas.paletteOf(values);
    }

    /** Applies the settings while the dialog changes them (the legacy dialog applied each change at once). */
    private void applySettings(HexSettings values) {
        if (values != settings) {
            settings.copyFrom(values);
        }
        canvas.setSettings(settings);
        applyBars();
        updatePosition();
        updateSelection();
    }

    // ------------------------------------------------------------------
    // probes (SWTBot) — UI thread

    /** The code area. */
    public HexCanvas canvas() {
        return canvas;
    }

    /** The search result shown in the position bar. */
    public String resultText() {
        return result.getText();
    }

    /** Whether no search is running. */
    public boolean isSearchIdle() {
        return runningSearch == null || runningSearch.isDone();
    }

    /** The settings in effect (a copy). */
    public HexSettings settings() {
        return settings.copy();
    }

    /** Hit navigation of the part chrome: always enabled (legacy {@code getHitsSupported() == 1}). */
    private final class Navigator implements HitNavigator {
        @Override
        public int support() {
            return SUPPORT_ALWAYS;
        }

        @Override
        public void next(boolean forward) {
            scrollToNextHit(forward);
        }
    }

    /** Upper-case hexadecimal of {@code value} (legacy {@code Long.toHexString(...).toUpperCase()}). */
    static String hex(long value) {
        return Long.toHexString(value).toUpperCase(Locale.ROOT);
    }
}
