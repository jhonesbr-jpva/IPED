package iped.rcp.viewers.hex;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/**
 * "Select block" dialog of the hex viewer (task T130, inventory VW-02): the
 * legacy {@code dialogSelecionar} ({@code HexViewerPlus.java:1838-2093}) in
 * JFace. A start position and an end position — or a size, with the "size"
 * type, whose second field label follows the choice — in hexadecimal, decimal
 * (the default) or octal; changing the base converts both numbers typed. The
 * legacy checks and messages, in the legacy order: start not valid or negative
 * ({@code HexViewerPlus.invalidStartPosition}), end or size not valid or
 * negative ({@code HexViewerPlus.invalidEndPosition} or
 * {@code HexViewerPlus.invalidSize}). The viewer adds the size to the start,
 * clamps both to the size of the content and selects as the legacy
 * {@code new SelectionRange(start, end)} did.
 */
public final class HexSelectBlockDialog extends Dialog {

    /** Choices that survive between openings (the legacy dialog was created once per viewer). */
    public static final class State {
        String start = ""; //$NON-NLS-1$
        String end = ""; //$NON-NLS-1$
        /** The second number is a size (legacy "size" type) instead of an end position. */
        boolean bySize;
        /** Base of both numbers: decimal by default, as in the legacy dialog. */
        int radix = 10;
    }

    private final State state;
    private Text startText;
    private Text endText;
    private Label endLabel;
    private Button intervalButton;
    private Button sizeButton;
    private int radix;
    private long start;
    private long end;

    public HexSelectBlockDialog(Shell parent, State state) {
        super(parent);
        this.state = state;
        this.radix = state.radix;
    }

    /** The start position of the last OK. */
    public long start() {
        return start;
    }

    /** The end position, or the size with {@link State#bySize}, of the last OK. */
    public long end() {
        return end;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(HexViewer.title("HexViewerPlus.selectBlock")); //$NON-NLS-1$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(4, false));

        HexSearchDialog.label(area, "HexViewerPlus.startPosition"); //$NON-NLS-1$
        startText = numberField(area, "select.start", state.start); //$NON-NLS-1$
        endLabel = HexSearchDialog.label(area, state.bySize ? "HexViewerPlus.size" : "HexViewerPlus.endPosition"); //$NON-NLS-1$ //$NON-NLS-2$
        GridData endLabelData = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
        endLabelData.horizontalIndent = 16;
        endLabelData.widthHint = Math.max(endLabel.computeSize(SWT.DEFAULT, SWT.DEFAULT).x,
                widthOf(area, "HexViewerPlus.endPosition", "HexViewerPlus.size")); //$NON-NLS-1$ //$NON-NLS-2$
        endLabel.setLayoutData(endLabelData);
        endText = numberField(area, "select.end", state.end); //$NON-NLS-1$

        HexSearchDialog.label(area, "HexViewerPlus.type"); //$NON-NLS-1$
        Composite types = HexSearchDialog.radioRow(area);
        ((GridData) types.getLayoutData()).horizontalSpan = 3;
        intervalButton = HexSearchDialog.radio(types, "HexViewerPlus.interval", "select.type.interval"); //$NON-NLS-1$ //$NON-NLS-2$
        sizeButton = HexSearchDialog.radio(types, "HexViewerPlus.size", "select.type.size"); //$NON-NLS-1$ //$NON-NLS-2$
        intervalButton.setSelection(!state.bySize);
        sizeButton.setSelection(state.bySize);
        intervalButton.addListener(SWT.Selection, event -> {
            if (intervalButton.getSelection()) {
                endLabel.setText(HexViewer.text("HexViewerPlus.endPosition")); //$NON-NLS-1$
            }
        });
        sizeButton.addListener(SWT.Selection, event -> {
            if (sizeButton.getSelection()) {
                endLabel.setText(HexViewer.text("HexViewerPlus.size")); //$NON-NLS-1$
            }
        });

        HexSearchDialog.label(area, "HexViewerPlus.format"); //$NON-NLS-1$
        Composite bases = HexSearchDialog.radioRow(area);
        ((GridData) bases.getLayoutData()).horizontalSpan = 3;
        Button hex = HexSearchDialog.radio(bases, "HexViewerPlus.hexadecimal", "select.format.hex"); //$NON-NLS-1$ //$NON-NLS-2$
        Button dec = HexSearchDialog.radio(bases, "HexViewerPlus.decimal", "select.format.dec"); //$NON-NLS-1$ //$NON-NLS-2$
        Button oct = HexSearchDialog.radio(bases, "HexViewerPlus.octal", "select.format.oct"); //$NON-NLS-1$ //$NON-NLS-2$
        hex.setSelection(radix == 16);
        dec.setSelection(radix == 10);
        oct.setSelection(radix == 8);
        hex.addListener(SWT.Selection, event -> baseChosen(hex, 16));
        dec.addListener(SWT.Selection, event -> baseChosen(dec, 10));
        oct.addListener(SWT.Selection, event -> baseChosen(oct, 8));
        return area;
    }

    private Text numberField(Composite parent, String idSuffix, String initial) {
        Text field = new Text(parent, SWT.BORDER | SWT.RIGHT);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = 130;
        field.setLayoutData(data);
        HexSearchDialog.id(field, idSuffix);
        field.setText(initial);
        field.addListener(SWT.Verify, event -> event.doit = HexSearchDialog.isDigits(event.text, radix));
        return field;
    }

    /** Width of the widest of the labels, so that switching the end label does not clip it. */
    private static int widthOf(Composite parent, String... keys) {
        Label probe = new Label(parent, SWT.NONE);
        try {
            int width = 0;
            for (String key : keys) {
                probe.setText(HexViewer.text(key));
                width = Math.max(width, probe.computeSize(SWT.DEFAULT, SWT.DEFAULT).x);
            }
            return width;
        } finally {
            probe.dispose();
        }
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        Button ok = createButton(parent, IDialogConstants.OK_ID, HexViewer.text("HexViewerPlus.ok"), true); //$NON-NLS-1$
        HexSearchDialog.id(ok, "select.ok"); //$NON-NLS-1$
        Button cancel = createButton(parent, IDialogConstants.CANCEL_ID, HexViewer.text("HexViewerPlus.cancel"), //$NON-NLS-1$
                false);
        HexSearchDialog.id(cancel, "select.cancel"); //$NON-NLS-1$
    }

    /** Legacy radio buttons of the base: both numbers typed are converted, or emptied when not valid. */
    private void baseChosen(Button button, int newRadix) {
        if (!button.getSelection() || newRadix == radix) {
            return;
        }
        int oldRadix = radix;
        // the verify listeners check the digits of the new base
        radix = newRadix;
        HexSearchDialog.convert(startText, oldRadix, newRadix);
        HexSearchDialog.convert(endText, oldRadix, newRadix);
    }

    @Override
    protected void okPressed() {
        String endError = sizeButton.getSelection() ? "HexViewerPlus.invalidSize" //$NON-NLS-1$
                : "HexViewerPlus.invalidEndPosition"; //$NON-NLS-1$
        String startValue = startText.getText().trim();
        String endValue = endText.getText().trim();
        if (!HexSearchDialog.isValidNumber(startValue, radix)) {
            error(startText, "HexViewerPlus.invalidStartPosition"); //$NON-NLS-1$
            return;
        }
        if (!HexSearchDialog.isValidNumber(endValue, radix)) {
            error(endText, endError);
            return;
        }
        long first;
        long second;
        try {
            first = Long.parseLong(startValue, radix);
        } catch (NumberFormatException e) {
            error(startText, "HexViewerPlus.invalidStartPosition"); //$NON-NLS-1$
            return;
        }
        try {
            second = Long.parseLong(endValue, radix);
        } catch (NumberFormatException e) {
            error(endText, endError);
            return;
        }
        if (first < 0) {
            error(startText, "HexViewerPlus.invalidStartPosition"); //$NON-NLS-1$
            return;
        }
        if (second < 0) {
            error(endText, endError);
            return;
        }
        start = first;
        end = second;
        super.okPressed();
    }

    private void error(Text field, String key) {
        field.setFocus();
        MessageDialog.openError(getShell(), HexViewer.text("HexViewerPlus.appName"), HexViewer.text(key)); //$NON-NLS-1$
    }

    /** Keeps the choices for the next opening, whichever way the dialog closes. */
    @Override
    public boolean close() {
        if (startText != null && !startText.isDisposed()) {
            state.start = startText.getText();
            state.end = endText.getText();
            state.bySize = sizeButton.getSelection();
            state.radix = radix;
        }
        return super.close();
    }
}
