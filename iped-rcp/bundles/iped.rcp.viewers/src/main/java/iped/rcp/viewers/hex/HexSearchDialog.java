package iped.rcp.viewers.hex;

import java.math.BigInteger;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowData;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/**
 * Search dialog of the hex viewer (task T130): the legacy
 * {@code dialogPesquisar} ({@code HexViewerPlus.java:2383-2611}) in JFace — the
 * term with the history of the item, text or hexadecimal (hexadecimal accepts
 * only hexadecimal digits and hides the charset and the case option), relative
 * to the start or to the cursor, all hits or at most N (1 to
 * {@value HexSearchJob#MAX_TERMS}), the charset with filter, case sensitive,
 * and the legacy validations and messages.
 *
 * <p>
 * The choices are kept in a {@link State} owned by the viewer, as the legacy
 * dialog was created once per viewer and kept them between searches.
 */
public final class HexSearchDialog extends Dialog {

    /** Choices of the dialog that survive between searches (the history is emptied on every load). */
    public static final class State {
        final List<String> history = new ArrayList<>();
        String term = ""; //$NON-NLS-1$
        boolean text = true;
        boolean fromStart;
        boolean allHits;
        String maxHits = "1"; //$NON-NLS-1$
        boolean caseSensitive;
        /** Charset of a text search; {@code null} until chosen: the viewer's. */
        String charset;
    }

    /** What the user asked for; {@code charset} is {@code null} for a hexadecimal search. */
    public record Request(String term, boolean text, boolean ignoreCase, int maxHits, Charset charset) {
    }

    private final State state;
    private final List<String> charsets;
    private Combo termCombo;
    private Button textButton;
    private Button hexButton;
    private Button startButton;
    private Button cursorButton;
    private Button allButton;
    private Button maxButton;
    private Text maxText;
    private Label charsetLabel;
    private Combo charsetCombo;
    private Button caseButton;
    private Request request;
    private boolean hexMode;

    public HexSearchDialog(Shell parent, State state, List<String> charsets) {
        super(parent);
        this.state = state;
        this.charsets = charsets;
    }

    /** The request of the last OK. */
    public Request request() {
        return request;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(HexViewer.title("HexViewerPlus.search")); //$NON-NLS-1$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(2, false));

        label(area, "HexViewerPlus.search"); //$NON-NLS-1$
        termCombo = new Combo(area, SWT.DROP_DOWN);
        termCombo.setItems(state.history.toArray(new String[0]));
        termCombo.setText(state.term);
        GridData termData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        termData.widthHint = 400;
        termCombo.setLayoutData(termData);
        id(termCombo, "search.term"); //$NON-NLS-1$
        termCombo.addListener(SWT.Verify, event -> {
            if (hexMode) {
                event.doit = isDigits(event.text, 16);
            }
        });

        label(area, "HexViewerPlus.type"); //$NON-NLS-1$
        Composite types = radioRow(area);
        textButton = radio(types, "HexViewerPlus.text", "search.type.text"); //$NON-NLS-1$ //$NON-NLS-2$
        hexButton = radio(types, "HexViewerPlus.hexadecimal", "search.type.hex"); //$NON-NLS-1$ //$NON-NLS-2$
        textButton.setSelection(state.text);
        hexButton.setSelection(!state.text);
        textButton.addListener(SWT.Selection, event -> setHexMode(!textButton.getSelection()));
        hexButton.addListener(SWT.Selection, event -> setHexMode(hexButton.getSelection()));

        label(area, "HexViewerPlus.relative"); //$NON-NLS-1$
        Composite relative = radioRow(area);
        startButton = radio(relative, "HexViewerPlus.start", "search.relative.start"); //$NON-NLS-1$ //$NON-NLS-2$
        cursorButton = radio(relative, "HexViewerPlus.cursor", "search.relative.cursor"); //$NON-NLS-1$ //$NON-NLS-2$
        startButton.setSelection(state.fromStart);
        cursorButton.setSelection(!state.fromStart);

        label(area, "HexViewerPlus.hits"); //$NON-NLS-1$
        Composite hits = radioRow(area);
        allButton = radio(hits, "HexViewerPlus.all", "search.hits.all"); //$NON-NLS-1$ //$NON-NLS-2$
        maxButton = radio(hits, "HexViewerPlus.max", "search.hits.max"); //$NON-NLS-1$ //$NON-NLS-2$
        maxText = new Text(hits, SWT.BORDER | SWT.RIGHT);
        maxText.setLayoutData(new RowData(60, SWT.DEFAULT));
        maxText.setText(state.maxHits);
        id(maxText, "search.max"); //$NON-NLS-1$
        maxText.addListener(SWT.Verify, event -> event.doit = isDigits(event.text, 10));
        allButton.setSelection(state.allHits);
        maxButton.setSelection(!state.allHits);

        charsetLabel = label(area, "HexViewerPlus.charset"); //$NON-NLS-1$
        Composite charsetRow = new Composite(area, SWT.NONE);
        GridLayout charsetLayout = new GridLayout(2, false);
        charsetLayout.marginWidth = 0;
        charsetLayout.marginHeight = 0;
        charsetLayout.horizontalSpacing = 30;
        charsetRow.setLayout(charsetLayout);
        charsetRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        charsetCombo = new Combo(charsetRow, SWT.DROP_DOWN);
        GridData charsetData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        charsetData.widthHint = 150;
        charsetCombo.setLayoutData(charsetData);
        id(charsetCombo, "search.charset"); //$NON-NLS-1$
        String initial = state.charset != null ? state.charset : Charset.defaultCharset().name();
        installCharsetFilter(charsetCombo, charsets, initial, name -> {
            // the choice is only kept on OK
        });
        caseButton = new Button(charsetRow, SWT.CHECK);
        caseButton.setText(HexViewer.text("HexViewerPlus.caseSensitive")); //$NON-NLS-1$
        caseButton.setSelection(state.caseSensitive);
        id(caseButton, "search.case"); //$NON-NLS-1$

        setHexMode(!state.text);
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        Button ok = createButton(parent, IDialogConstants.OK_ID, HexViewer.text("HexViewerPlus.ok"), true); //$NON-NLS-1$
        id(ok, "search.ok"); //$NON-NLS-1$
        Button cancel = createButton(parent, IDialogConstants.CANCEL_ID, HexViewer.text("HexViewerPlus.cancel"), //$NON-NLS-1$
                false);
        id(cancel, "search.cancel"); //$NON-NLS-1$
    }

    /** Legacy: a hexadecimal search hides the charset and the case option and accepts only hexadecimal digits. */
    private void setHexMode(boolean hex) {
        hexMode = hex;
        charsetLabel.setVisible(!hex);
        charsetCombo.setVisible(!hex);
        caseButton.setVisible(!hex);
    }

    @Override
    protected void okPressed() {
        String term = termCombo.getText();
        boolean text = textButton.getSelection();
        if (text) {
            if (term.trim().isEmpty()) {
                error("HexViewerPlus.invalidSearchText"); //$NON-NLS-1$
                termCombo.setFocus();
                return;
            }
        } else if (term.isEmpty() || !isDigits(term, 16)) {
            error("HexViewerPlus.invalidHexadecimalText"); //$NON-NLS-1$
            termCombo.setFocus();
            return;
        }
        int maxHits;
        if (allButton.getSelection()) {
            maxHits = HexSearchJob.MAX_TERMS;
        } else {
            String value = maxText.getText();
            if (value.isEmpty() || !isDigits(value, 10)) {
                error("HexViewerPlus.invalidMax"); //$NON-NLS-1$
                return;
            }
            try {
                maxHits = Integer.parseInt(value.trim());
            } catch (NumberFormatException e) {
                maxHitsError();
                return;
            }
            if (maxHits > HexSearchJob.MAX_TERMS || maxHits <= 0) {
                maxHitsError();
                return;
            }
        }
        Charset charset = null;
        String charsetName = charsetCombo.getText();
        if (text) {
            if (!isSupported(charsetName)) {
                MessageDialog.openError(getShell(), HexViewer.text("HexViewerPlus.appName"), //$NON-NLS-1$
                        HexViewer.text("HexViewerPlus.charset") + " \"" + charsetName + "\" " //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                                + HexViewer.text("HexViewerPlus.invalid") + "!"); //$NON-NLS-1$ //$NON-NLS-2$
                return;
            }
            charset = Charset.forName(charsetName);
        }
        if (!state.history.contains(term)) {
            state.history.add(term);
        }
        state.term = term;
        state.text = text;
        state.fromStart = startButton.getSelection();
        state.allHits = allButton.getSelection();
        state.maxHits = maxText.getText();
        state.caseSensitive = caseButton.getSelection();
        if (text) {
            state.charset = charsetName;
        }
        request = new Request(term, text, !caseButton.getSelection(), maxHits, charset);
        super.okPressed();
    }

    private void maxHitsError() {
        MessageDialog.openError(getShell(), HexViewer.text("HexViewerPlus.appName"), //$NON-NLS-1$
                HexViewer.text("HexViewerPlus.invalidMaxLessThen") + HexSearchJob.MAX_TERMS); //$NON-NLS-1$
    }

    private void error(String key) {
        MessageDialog.openError(getShell(), HexViewer.text("HexViewerPlus.appName"), HexViewer.text(key)); //$NON-NLS-1$
    }

    private static boolean isSupported(String name) {
        try {
            return name != null && !name.isEmpty() && Charset.isSupported(name);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // shared helpers of the hex dialogs

    /** Whether {@code value} has only digits of {@code radix} (legacy {@code isDigitBase}). */
    static boolean isDigits(String value, int radix) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            // ASCII digits and letters only, as the legacy isDigitBase
            if (c > 'z' || Character.digit(c, radix) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Legacy {@code isValidNumber}: a non-empty number of {@code radix}. */
    static boolean isValidNumber(String value, int radix) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        try {
            new BigInteger(value, radix);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Converts the number of {@code field} from one base to another, or
     * empties the field when it holds no valid number (legacy radio buttons of
     * the go-to and select-block dialogs).
     */
    static void convert(Text field, int fromRadix, int toRadix) {
        String value = field.getText();
        if (isValidNumber(value, fromRadix)) {
            try {
                long number = Long.parseLong(value, fromRadix);
                field.setText(Long.toString(number, toRadix).toUpperCase(Locale.ROOT));
                return;
            } catch (NumberFormatException e) {
                // larger than a long: keep it as the legacy dialogs did
                return;
            }
        }
        field.setText(""); //$NON-NLS-1$
    }

    static Label label(Composite parent, String key) {
        Label label = new Label(parent, SWT.NONE);
        label.setText(HexViewer.text(key));
        return label;
    }

    static Button radio(Composite parent, String key, String idSuffix) {
        Button button = new Button(parent, SWT.RADIO);
        button.setText(HexViewer.text(key));
        id(button, idSuffix);
        return button;
    }

    /**
     * A row for one group of radio buttons: SWT makes the radio buttons of one
     * parent a single group, so each legacy {@code ButtonGroup} gets its own
     * row.
     */
    static Composite radioRow(Composite parent) {
        Composite row = new Composite(parent, SWT.NONE);
        RowLayout layout = new RowLayout(SWT.HORIZONTAL);
        layout.marginLeft = 0;
        layout.marginRight = 0;
        layout.marginTop = 0;
        layout.marginBottom = 0;
        layout.spacing = 16;
        layout.center = true;
        row.setLayout(layout);
        row.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        return row;
    }

    static void id(Control control, String suffix) {
        control.setData(HexViewer.SWTBOT_KEY, HexViewer.ID_PREFIX + suffix);
    }

    /**
     * The legacy {@code FilterComboBox} ({@code HexViewerPlus.java:3136-3203})
     * on an editable SWT combo: typing filters the charsets that contain the
     * text and shows the list; choosing one (or Enter) calls {@code chosen}.
     */
    static void installCharsetFilter(Combo combo, List<String> entries, String initial, Consumer<String> chosen) {
        combo.setItems(entries.toArray(new String[0]));
        combo.setText(initial);
        boolean[] filtering = { false };
        combo.addListener(SWT.Modify, event -> {
            if (filtering[0]) {
                return;
            }
            String typed = combo.getText();
            if (entries.contains(typed)) {
                return;
            }
            List<String> filtered = new ArrayList<>();
            String lower = typed.toLowerCase(Locale.ROOT);
            for (String entry : entries) {
                if (entry.toLowerCase(Locale.ROOT).contains(lower)) {
                    filtered.add(entry);
                }
            }
            filtering[0] = true;
            try {
                if (!filtered.isEmpty()) {
                    combo.setItems(filtered.toArray(new String[0]));
                    combo.setText(typed);
                    combo.setSelection(new Point(typed.length(), typed.length()));
                    combo.setListVisible(true);
                } else {
                    combo.setListVisible(false);
                }
            } finally {
                filtering[0] = false;
            }
        });
        combo.addListener(SWT.Selection, event -> chosen.accept(combo.getText()));
        combo.addListener(SWT.DefaultSelection, event -> chosen.accept(combo.getText()));
        combo.addListener(SWT.FocusOut, (Event event) -> {
            if (!entries.contains(combo.getText())) {
                return;
            }
            // back to the full list once a charset is chosen
            String text = combo.getText();
            filtering[0] = true;
            try {
                combo.setItems(entries.toArray(new String[0]));
                combo.setText(text);
            } finally {
                filtering[0] = false;
            }
        });
    }
}
