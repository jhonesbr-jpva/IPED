package iped.rcp.viewers.hex;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.GC;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.ColorDialog;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Spinner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.viewers.hex.HexSettings.BackgroundMode;
import iped.rcp.viewers.hex.HexSettings.CodeType;
import iped.rcp.viewers.hex.HexSettings.ColorKey;
import iped.rcp.viewers.hex.HexSettings.CursorShape;
import iped.rcp.viewers.hex.HexSettings.NumberFormat;
import iped.rcp.viewers.hex.HexSettings.PositionCodeType;
import iped.rcp.viewers.hex.HexSettings.ViewMode;

/**
 * Settings dialog of the hex viewer (task T130, inventory VW-02): the legacy
 * {@code dialogOpcoes} ({@code HexViewerPlus.java:782-1678}) in JFace, with
 * every option, range and label of the legacy dialog, in its rows: the
 * position and selection bars, the line number background, the line break,
 * "show all characters", lower case hexadecimal, the view mode, the header and
 * the line numbers, the base of the bars, of the code area and of the header,
 * the font (the scalable fonts of the system) and its size (1-50), the layout
 * (background mode) and the bytes per line (1-999), the cursor shape (with a
 * blinking example) and blink rate (50-950 ms, steps of 50) and the 15 colors
 * (an SWT color dialog titled {@code HexViewerPlus.selectColor}). As in the
 * legacy dialog each change applies at once and "Close" keeps them.
 *
 * <p>
 * The choice lists show the names of the legacy enumerations, as the legacy
 * combos did (they were never translated).
 *
 * <p>
 * The buttons of the legacy dialog, in its order ({@code :823-827,1235-1316};
 * user decision DS-09 (a) of 2026-12-08): "load default" and "save default"
 * read and write the default settings ({@link Defaults}: the viewer keeps them
 * in {@code ~/.iped/hexviewer.properties}); "load file" and "save file" read
 * and write a settings file in the same format ({@link HexSettingsStore})
 * chosen in the SWT file dialog, which lists the {@code *.properties} files
 * as {@code HexViewerPlus.HvpFileSettings} and every file. "Save file" adds
 * the extension to a name without it and asks before replacing a file
 * ({@code HexViewerPlus.overWriteFile}, "no" by default, legacy
 * {@code verificarSalvarArquivo}, {@code :1693-1707}); a file that cannot be
 * read or written shows {@code HexViewerPlus.failOpenFile} or
 * {@code HexViewerPlus.failSaveFile}. A font the system does not have, from
 * a file or the default, gives the platform text font. No {@code .hvp} file of
 * the legacy viewer is read (DV-105).
 *
 * <p>
 * Task T267: the color boxes, the first color of the color dialog and the
 * cursor example show the colors the viewer paints with, so, while the user
 * picked none, the legacy mix of the dark theme under it, as the legacy dialog
 * showed the colors its settings took from the theme
 * ({@code HexViewerPlus.java:418-446}); the first color picked keeps the
 * others as shown ({@link HexSettings#setColor(ColorKey, RGB, Map)}).
 */
public final class HexSettingsDialog extends Dialog {

    /**
     * System property naming the file of "load file" and "save file" instead
     * of the file dialog (tests: SWTBot does not drive the dialogs of the
     * system).
     */
    public static final String FILE_CHOICE_PROP = "iped.rcp.hexviewer.dialog.file"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(HexSettingsDialog.class);

    /** Where "load default" and "save default" read and write the default settings. */
    public interface Defaults {

        /** A copy of the default settings. */
        HexSettings load();

        /** Makes a copy of {@code values} the default and keeps it. */
        void save(HexSettings values);
    }

    /** Button ids of the button bar (JFace ids, after the standard ones). */
    private static final int LOAD_DEFAULT_ID = IDialogConstants.CLIENT_ID + 1;
    private static final int SAVE_DEFAULT_ID = IDialogConstants.CLIENT_ID + 2;
    private static final int LOAD_FILE_ID = IDialogConstants.CLIENT_ID + 3;
    private static final int SAVE_FILE_ID = IDialogConstants.CLIENT_ID + 4;

    private static final int SWATCH_SIZE = 16;

    private final HexSettings settings;
    private final Defaults defaults;
    private final Consumer<HexSettings> apply;
    /** The colors the viewer paints with for some settings (task T267). */
    private final Function<HexSettings, Map<ColorKey, RGB>> shownColors;
    /** Set while the widgets are filled from the settings: their events change nothing. */
    private boolean updating;

    private Button showPositionBar;
    private Button showSelectionBar;
    private Button lineNumberBackground;
    private Button lineBreak;
    private Button showUnprintables;
    private Button hexLowerCase;
    private Button showHeader;
    private Button showLineNumbers;
    private Combo mode;
    private Combo positionFormat;
    private Combo codeType;
    private Combo positionCodeType;
    private Combo font;
    private Combo background;
    private Combo cursor;
    private Spinner fontSize;
    private Spinner bytesPerLine;
    private Spinner blink;
    private Canvas cursorExample;
    private boolean cursorExampleOn = true;
    private final Runnable cursorBlink = this::blinkCursorExample;
    private final Map<ColorKey, Button> colorButtons = new EnumMap<>(ColorKey.class);
    private final List<Image> swatches = new ArrayList<>();
    private List<String> fontNames;

    /**
     * @param settings    the settings of the viewer, changed in place
     * @param defaults    the default settings of "load default" and "save default"
     * @param apply       called after each change with {@code settings}
     * @param shownColors the colors the viewer paints with for some settings,
     *                    under the theme of now ({@link HexCanvas#paletteOf})
     */
    public HexSettingsDialog(Shell parent, HexSettings settings, Defaults defaults, Consumer<HexSettings> apply,
            Function<HexSettings, Map<ColorKey, RGB>> shownColors) {
        super(parent);
        this.settings = settings;
        this.defaults = defaults;
        this.apply = apply;
        this.shownColors = shownColors;
    }

    /** The colors the viewer paints with for the settings of now (task T267). */
    private Map<ColorKey, RGB> shownPalette() {
        return shownColors.apply(settings);
    }

    /** The color the viewer paints {@code key} with (task T267): what its box shows. */
    private RGB shown(ColorKey key) {
        RGB rgb = shownPalette().get(key);
        return rgb != null ? rgb : settings.color(key);
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(HexViewer.title("HexViewerPlus.settings")); //$NON-NLS-1$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        GridLayout layout = new GridLayout(7, false);
        layout.horizontalSpacing = 10;
        layout.verticalSpacing = 8;
        area.setLayout(layout);

        showPositionBar = check(area, "HexViewerPlus.showPositionBar", "position.bar", 2, //$NON-NLS-1$ //$NON-NLS-2$
                value -> settings.showPositionBar = value);
        showSelectionBar = check(area, "HexViewerPlus.showSelectionBar", "selection.bar", 2, //$NON-NLS-1$ //$NON-NLS-2$
                value -> settings.showSelectionBar = value);
        lineNumberBackground = check(area, "HexViewerPlus.showLineNumberBackground", "line.number.background", 3, //$NON-NLS-1$ //$NON-NLS-2$
                value -> settings.lineNumberBackground = value);

        lineBreak = check(area, "HexViewerPlus.lineBreak", "line.break", 2, value -> settings.lineBreak = value); //$NON-NLS-1$ //$NON-NLS-2$
        showUnprintables = check(area, "HexViewerPlus.showAllCharacters", "all.characters", 2, //$NON-NLS-1$ //$NON-NLS-2$
                value -> settings.showUnprintables = value);
        hexLowerCase = check(area, "HexViewerPlus.hexLowerCase", "lower.case", 3, value -> settings.hexLowerCase = value); //$NON-NLS-1$ //$NON-NLS-2$

        HexSearchDialog.label(area, "HexViewerPlus.mode"); //$NON-NLS-1$
        mode = combo(area, "mode", names(ViewMode.values()), 1, index -> settings.mode = ViewMode.values()[index]); //$NON-NLS-1$
        showHeader = check(area, "HexViewerPlus.showHeader", "header", 2, value -> settings.showHeader = value); //$NON-NLS-1$ //$NON-NLS-2$
        showLineNumbers = check(area, "HexViewerPlus.showLines", "line.numbers", 3, //$NON-NLS-1$ //$NON-NLS-2$
                value -> settings.showLineNumbers = value);

        HexSearchDialog.label(area, "HexViewerPlus.position"); //$NON-NLS-1$
        positionFormat = combo(area, "position.format", names(NumberFormat.values()), 1, //$NON-NLS-1$
                index -> settings.positionFormat = NumberFormat.values()[index]);
        HexSearchDialog.label(area, "HexViewerPlus.codeArea"); //$NON-NLS-1$
        codeType = combo(area, "code.type", names(CodeType.values()), 1, //$NON-NLS-1$
                index -> settings.codeType = CodeType.values()[index]);
        HexSearchDialog.label(area, "HexViewerPlus.header"); //$NON-NLS-1$
        positionCodeType = combo(area, "header.type", names(PositionCodeType.values()), 2, //$NON-NLS-1$
                index -> settings.positionCodeType = PositionCodeType.values()[index]);

        HexSearchDialog.label(area, "HexViewerPlus.font"); //$NON-NLS-1$
        fontNames = fontNames(parent);
        font = combo(area, "font", fontNames.toArray(new String[0]), 1, index -> settings.fontName = fontNames.get(index)); //$NON-NLS-1$
        HexSearchDialog.label(area, "HexViewerPlus.size"); //$NON-NLS-1$
        fontSize = spinner(area, "font.size", HexSettings.MIN_FONT_SIZE, HexSettings.MAX_FONT_SIZE, 1, //$NON-NLS-1$
                value -> settings.fontSize = value);
        HexSearchDialog.label(area, "HexViewerPlus.fontColor"); //$NON-NLS-1$
        colorButton(area, ColorKey.FONT_MAIN);
        colorButton(area, ColorKey.FONT_ALT);

        HexSearchDialog.label(area, "HexViewerPlus.layout"); //$NON-NLS-1$
        background = combo(area, "background", names(BackgroundMode.values()), 1, //$NON-NLS-1$
                index -> settings.background = BackgroundMode.values()[index]);
        HexSearchDialog.label(area, "HexViewerPlus.bytesPerLine"); //$NON-NLS-1$
        bytesPerLine = spinner(area, "bytes.per.line", HexSettings.MIN_BYTES_PER_LINE, HexSettings.MAX_BYTES_PER_LINE, //$NON-NLS-1$
                1, value -> settings.bytesPerLine = value);
        HexSearchDialog.label(area, "HexViewerPlus.backGroundColor"); //$NON-NLS-1$
        colorButton(area, ColorKey.BACKGROUND_MAIN);
        colorButton(area, ColorKey.BACKGROUND_ALT);

        HexSearchDialog.label(area, "HexViewerPlus.cursor"); //$NON-NLS-1$
        cursor = combo(area, "cursor", names(CursorShape.values()), 1, //$NON-NLS-1$
                index -> settings.cursorShape = CursorShape.values()[index]);
        HexSearchDialog.label(area, "HexViewerPlus.blink"); //$NON-NLS-1$
        blink = spinner(area, "blink", HexSettings.MIN_BLINK, HexSettings.MAX_BLINK, HexSettings.BLINK_STEP, //$NON-NLS-1$
                value -> settings.cursorBlink = value);
        HexSearchDialog.label(area, "HexViewerPlus.cursorColor"); //$NON-NLS-1$
        colorButton(area, ColorKey.CURSOR);
        cursorExample = new Canvas(area, SWT.DOUBLE_BUFFERED);
        GridData exampleData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        exampleData.widthHint = 24;
        exampleData.heightHint = 24;
        cursorExample.setLayoutData(exampleData);
        cursorExample.addListener(SWT.Paint, this::paintCursorExample);
        cursorExample.addListener(SWT.Dispose, event -> event.display.timerExec(-1, cursorBlink));

        colorRow(area, "HexViewerPlus.headerLineBackground", ColorKey.HEADER_TEXT, ColorKey.HEADER_BACKGROUND); //$NON-NLS-1$
        colorRow(area, "HexViewerPlus.selectionCharactersMain", ColorKey.SELECTION_MAIN_TEXT, //$NON-NLS-1$
                ColorKey.SELECTION_MAIN_BACKGROUND);
        colorRow(area, "HexViewerPlus.selectionCharactersMirror", ColorKey.SELECTION_MIRROR_TEXT, //$NON-NLS-1$
                ColorKey.SELECTION_MIRROR_BACKGROUND);
        colorRow(area, "HexViewerPlus.searchHitsCurrentMatch", ColorKey.CURRENT_MATCH_TEXT, //$NON-NLS-1$
                ColorKey.CURRENT_MATCH_BACKGROUND);
        colorRow(area, "HexViewerPlus.searchHitsFoundMatch", ColorKey.FOUND_MATCH_TEXT, //$NON-NLS-1$
                ColorKey.FOUND_MATCH_BACKGROUND);

        area.addListener(SWT.Dispose, event -> disposeSwatches());
        refresh();
        cursorExample.getDisplay().timerExec(settings.cursorBlink, cursorBlink);
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        Button load = createButton(parent, LOAD_DEFAULT_ID, HexViewer.text("HexViewerPlus.loadDefault"), false); //$NON-NLS-1$
        HexSearchDialog.id(load, "settings.load.default"); //$NON-NLS-1$
        Button save = createButton(parent, SAVE_DEFAULT_ID, HexViewer.text("HexViewerPlus.saveDefault"), false); //$NON-NLS-1$
        HexSearchDialog.id(save, "settings.save.default"); //$NON-NLS-1$
        Button loadFile = createButton(parent, LOAD_FILE_ID, HexViewer.text("HexViewerPlus.loadFile"), false); //$NON-NLS-1$
        HexSearchDialog.id(loadFile, "settings.load.file"); //$NON-NLS-1$
        Button saveFile = createButton(parent, SAVE_FILE_ID, HexViewer.text("HexViewerPlus.saveFile"), false); //$NON-NLS-1$
        HexSearchDialog.id(saveFile, "settings.save.file"); //$NON-NLS-1$
        Button close = createButton(parent, IDialogConstants.CLOSE_ID, HexViewer.text("HexViewerPlus.close"), true); //$NON-NLS-1$
        HexSearchDialog.id(close, "settings.close"); //$NON-NLS-1$
    }

    @Override
    protected void buttonPressed(int buttonId) {
        if (buttonId == LOAD_DEFAULT_ID) {
            // legacy loadSettings(defaultSettings)
            adopt(defaults.load());
        } else if (buttonId == SAVE_DEFAULT_ID) {
            // legacy saveSettings(defaultSettings) and HVPSettings.saveObject(defaultSettingsPath, ...)
            defaults.save(settings.copy());
        } else if (buttonId == LOAD_FILE_ID) {
            loadFile();
        } else if (buttonId == SAVE_FILE_ID) {
            saveFile();
        } else if (buttonId == IDialogConstants.CLOSE_ID) {
            setReturnCode(OK);
            close();
        } else {
            super.buttonPressed(buttonId);
        }
    }

    /** Takes every value of {@code values} (legacy {@code loadSettings}) and applies them. */
    private void adopt(HexSettings values) {
        settings.copyFrom(values);
        settings.fontName = HexCanvas.installedFont(getShell().getDisplay(), settings.fontName);
        refresh();
        changed();
    }

    // ------------------------------------------------------------------
    // settings files (legacy buttonLoad and buttonSave)

    /** "Load file": the settings of a file chosen by the user, or {@code failOpenFile}. */
    private void loadFile() {
        String chosen = chooseFile(SWT.OPEN, "HexViewerPlus.loadFile"); //$NON-NLS-1$
        if (chosen == null) {
            return;
        }
        HexSettingsStore.Loaded loaded;
        try {
            loaded = HexSettingsStore.read(Path.of(chosen));
        } catch (InvalidPathException e) {
            LOGGER.warn("Invalid path of a hex viewer settings file: {}", chosen); //$NON-NLS-1$
            loaded = null;
        }
        if (loaded == null || loaded.status() != HexSettingsStore.Status.READ) {
            error("HexViewerPlus.failOpenFile"); //$NON-NLS-1$
            return;
        }
        adopt(loaded.settings());
    }

    /**
     * "Save file": the settings of the viewer to a file chosen by the user,
     * with the extension added when missing, after the legacy question when
     * the file exists; {@code failSaveFile} when it cannot be written.
     */
    private void saveFile() {
        String chosen = chooseFile(SWT.SAVE, "HexViewerPlus.saveFile"); //$NON-NLS-1$
        if (chosen == null) {
            return;
        }
        String path = chosen.endsWith(HexSettingsStore.EXTENSION) ? chosen : chosen + HexSettingsStore.EXTENSION;
        try {
            Path file = Path.of(path);
            if (Files.exists(file) && !confirmOverwrite(path)) {
                return;
            }
            HexSettingsStore.write(file, settings);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not save the hex viewer settings to {}", path, e); //$NON-NLS-1$
            error("HexViewerPlus.failSaveFile"); //$NON-NLS-1$
        }
    }

    /**
     * The file of "load file" or "save file": {@value #FILE_CHOICE_PROP} when
     * set, else the choice of the SWT file dialog; {@code null} when canceled.
     */
    private String chooseFile(int style, String titleKey) {
        String preset = System.getProperty(FILE_CHOICE_PROP);
        if (preset != null && !preset.isBlank()) {
            return preset.trim();
        }
        FileDialog dialog = new FileDialog(getShell(), style);
        dialog.setText(HexViewer.text(titleKey));
        // every file too, as the "All Files" filter the legacy JFileChooser kept
        String every = "win32".equals(SWT.getPlatform()) ? "*.*" : "*"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        dialog.setFilterExtensions(new String[] { extensionPattern(), every });
        dialog.setFilterNames(new String[] {
                HexViewer.text("HexViewerPlus.HvpFileSettings") + " (*" + HexSettingsStore.EXTENSION + ")", every }); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        return dialog.open();
    }

    /**
     * The filter of the settings files, case insensitive as the legacy filter:
     * the Windows dialog ignores case, the GTK one does not, so it also gets
     * the upper-case pattern.
     */
    private static String extensionPattern() {
        String lower = "*" + HexSettingsStore.EXTENSION; //$NON-NLS-1$
        if ("win32".equals(SWT.getPlatform())) { //$NON-NLS-1$
            return lower;
        }
        return lower + ";" + lower.toUpperCase(Locale.ROOT); //$NON-NLS-1$
    }

    /** Legacy {@code verificarSalvarArquivo}: "'<file>' already exists. Overwrite?", "no" by default. */
    private boolean confirmOverwrite(String path) {
        MessageDialog question = new MessageDialog(getShell(), HexViewer.text("HexViewerPlus.appName"), null, //$NON-NLS-1$
                "'" + path + "' " + HexViewer.text("HexViewerPlus.overWriteFile"), MessageDialog.QUESTION, 1, //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                HexViewer.text("HexViewerPlus.yes"), HexViewer.text("HexViewerPlus.no")); //$NON-NLS-1$ //$NON-NLS-2$
        return question.open() == 0;
    }

    /** The legacy error message of a settings file, titled with the name of the viewer. */
    private void error(String key) {
        MessageDialog.openError(getShell(), HexViewer.text("HexViewerPlus.appName"), HexViewer.text(key)); //$NON-NLS-1$
    }

    // ------------------------------------------------------------------
    // widgets

    private Button check(Composite parent, String key, String idSuffix, int span, Consumer<Boolean> setter) {
        Button button = new Button(parent, SWT.CHECK);
        button.setText(HexViewer.text(key));
        button.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false, span, 1));
        HexSearchDialog.id(button, "settings." + idSuffix); //$NON-NLS-1$
        button.addListener(SWT.Selection, event -> {
            if (!updating) {
                setter.accept(button.getSelection());
                changed();
            }
        });
        return button;
    }

    private Combo combo(Composite parent, String idSuffix, String[] items, int span, Consumer<Integer> setter) {
        Combo combo = new Combo(parent, SWT.DROP_DOWN | SWT.READ_ONLY);
        combo.setItems(items);
        combo.setVisibleItemCount(Math.min(20, items.length));
        GridData data = new GridData(SWT.FILL, SWT.CENTER, false, false, span, 1);
        data.widthHint = 150;
        combo.setLayoutData(data);
        HexSearchDialog.id(combo, "settings." + idSuffix); //$NON-NLS-1$
        combo.addListener(SWT.Selection, event -> {
            if (!updating && combo.getSelectionIndex() >= 0) {
                setter.accept(combo.getSelectionIndex());
                changed();
            }
        });
        return combo;
    }

    private Spinner spinner(Composite parent, String idSuffix, int min, int max, int step, Consumer<Integer> setter) {
        Spinner spinner = new Spinner(parent, SWT.BORDER);
        spinner.setValues(min, min, max, 0, step, step * 10);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, false, false);
        data.widthHint = 80;
        spinner.setLayoutData(data);
        HexSearchDialog.id(spinner, "settings." + idSuffix); //$NON-NLS-1$
        // typing sends Modify; the arrows and a programmatic change may send only Selection
        Listener listener = event -> {
            if (!updating) {
                setter.accept(spinner.getSelection());
                changed();
            }
        };
        spinner.addListener(SWT.Modify, listener);
        spinner.addListener(SWT.Selection, listener);
        return spinner;
    }

    private void colorButton(Composite parent, ColorKey key) {
        Button button = new Button(parent, SWT.PUSH);
        button.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false));
        HexSearchDialog.id(button, "settings.color." + key.name().toLowerCase(Locale.ROOT)); //$NON-NLS-1$
        button.setToolTipText(HexViewer.text("HexViewerPlus.selectColor")); //$NON-NLS-1$
        button.addListener(SWT.Selection, event -> pickColor(key));
        colorButtons.put(key, button);
    }

    /** A legacy color row: its title, then "font color" and "background color" with their buttons. */
    private void colorRow(Composite parent, String titleKey, ColorKey text, ColorKey back) {
        Label title = HexSearchDialog.label(parent, titleKey);
        title.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false, 2, 1));
        HexSearchDialog.label(parent, "HexViewerPlus.fontColor"); //$NON-NLS-1$
        colorButton(parent, text);
        HexSearchDialog.label(parent, "HexViewerPlus.backGroundColor"); //$NON-NLS-1$
        colorButton(parent, back);
        new Label(parent, SWT.NONE);
    }

    private void pickColor(ColorKey key) {
        ColorDialog dialog = new ColorDialog(getShell());
        dialog.setText(HexViewer.text("HexViewerPlus.selectColor")); //$NON-NLS-1$
        dialog.setRGB(shown(key));
        RGB chosen = dialog.open();
        if (chosen != null) {
            // the first pick keeps the other colors as their boxes show them (T267)
            settings.setColor(key, chosen, shownPalette());
            for (ColorKey shownKey : colorButtons.keySet()) {
                updateSwatch(shownKey);
            }
            changed();
        }
    }

    private void updateSwatch(ColorKey key) {
        Button button = colorButtons.get(key);
        Image old = button.getImage();
        Image swatch = new Image(button.getDisplay(), SWATCH_SIZE, SWATCH_SIZE);
        GC gc = new GC(swatch);
        Color color = new Color(shown(key));
        try {
            gc.setBackground(color);
            gc.fillRectangle(0, 0, SWATCH_SIZE, SWATCH_SIZE);
            gc.setForeground(button.getDisplay().getSystemColor(SWT.COLOR_WIDGET_DARK_SHADOW));
            gc.drawRectangle(0, 0, SWATCH_SIZE - 1, SWATCH_SIZE - 1);
        } finally {
            gc.dispose();
        }
        button.setImage(swatch);
        swatches.add(swatch);
        if (old != null) {
            swatches.remove(old);
            old.dispose();
        }
    }

    private void disposeSwatches() {
        for (Image image : swatches) {
            if (!image.isDisposed()) {
                image.dispose();
            }
        }
        swatches.clear();
    }

    /** Fills the widgets from the settings (legacy {@code loadSettings}). */
    private void refresh() {
        updating = true;
        try {
            showPositionBar.setSelection(settings.showPositionBar);
            showSelectionBar.setSelection(settings.showSelectionBar);
            lineNumberBackground.setSelection(settings.lineNumberBackground);
            lineBreak.setSelection(settings.lineBreak);
            showUnprintables.setSelection(settings.showUnprintables);
            hexLowerCase.setSelection(settings.hexLowerCase);
            showHeader.setSelection(settings.showHeader);
            showLineNumbers.setSelection(settings.showLineNumbers);
            mode.select(settings.mode.ordinal());
            positionFormat.select(settings.positionFormat.ordinal());
            codeType.select(settings.codeType.ordinal());
            positionCodeType.select(settings.positionCodeType.ordinal());
            background.select(settings.background.ordinal());
            cursor.select(settings.cursorShape.ordinal());
            font.select(fontIndex(settings.fontName));
            fontSize.setSelection(settings.fontSize);
            bytesPerLine.setSelection(settings.bytesPerLine);
            blink.setSelection(settings.cursorBlink);
            for (ColorKey key : colorButtons.keySet()) {
                updateSwatch(key);
            }
            cursorExample.redraw();
        } finally {
            updating = false;
        }
    }

    private void changed() {
        apply.accept(settings);
        if (cursorExample != null && !cursorExample.isDisposed()) {
            cursorExampleOn = true;
            cursorExample.redraw();
        }
    }

    // ------------------------------------------------------------------
    // fonts

    /**
     * The scalable fonts of the system, sorted, with the platform text font
     * (the default, legacy {@code Font.MONOSPACED}) and the font of the
     * settings among them.
     */
    private List<String> fontNames(Composite parent) {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (FontData data : parent.getDisplay().getFontList(null, true)) {
            String name = data.getName();
            if (name != null && !name.isBlank() && !name.startsWith("@")) { //$NON-NLS-1$
                names.add(name);
            }
        }
        names.add(HexCanvas.defaultFontName());
        if (settings.fontName != null && !settings.fontName.isBlank()) {
            names.add(settings.fontName);
        }
        return new ArrayList<>(names);
    }

    private int fontIndex(String name) {
        String wanted = name == null || name.isBlank() ? HexCanvas.defaultFontName() : name;
        for (int i = 0; i < fontNames.size(); i++) {
            if (fontNames.get(i).equalsIgnoreCase(wanted)) {
                return i;
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------
    // cursor example (legacy CursorComponent)

    private void paintCursorExample(Event event) {
        Rectangle area = cursorExample.getClientArea();
        Color back = new Color(shown(ColorKey.BACKGROUND_MAIN));
        Color fore = new Color(shown(ColorKey.CURSOR));
        event.gc.setBackground(back);
        event.gc.fillRectangle(area);
        if (cursorExampleOn) {
            event.gc.setBackground(fore);
            event.gc.setForeground(fore);
            int width = Math.max(4, area.width / 2);
            int height = Math.max(4, area.height - 6);
            HexCanvas.drawCursorShape(event.gc, settings.cursorShape, (area.width - width) / 2,
                    (area.height - height) / 2, width, height);
        }
    }

    private void blinkCursorExample() {
        if (cursorExample == null || cursorExample.isDisposed()) {
            return;
        }
        cursorExampleOn = !cursorExampleOn;
        cursorExample.redraw();
        cursorExample.getDisplay().timerExec(settings.cursorBlink, cursorBlink);
    }

    private static String[] names(Enum<?>[] values) {
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].name();
        }
        return names;
    }
}
