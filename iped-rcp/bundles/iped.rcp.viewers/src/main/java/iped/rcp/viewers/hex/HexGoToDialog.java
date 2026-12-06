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
 * "Go to position" and "go to hit" dialogs of the hex viewer (task T130,
 * inventory VW-02): the legacy {@code dialogIrParaEndereco}
 * ({@code HexViewerPlus.java:2195-2381}) and {@code dialogIrParaResultado}
 * ({@code :2095-2193}) in JFace.
 *
 * <ul>
 * <li>Position: the number in hexadecimal, decimal (the default) or octal —
 * changing the base converts the number typed —, relative to the start (the
 * default) or to the cursor; a number that is not valid, does not fit in a
 * {@code long} or is negative shows {@code HexViewerPlus.invalidPosition}.
 * The viewer clamps the position to the size of the content.</li>
 * <li>Hit: a decimal number from 1 to the number of matches, else
 * {@code HexViewerPlus.invalidHit}.</li>
 * </ul>
 * Only the digits of the base can be typed (legacy {@code HVPTextField}).
 * The choices are kept in a {@link State} owned by the viewer, as the legacy
 * dialogs were created once per viewer and kept them.
 */
public final class HexGoToDialog extends Dialog {

    /** Which legacy dialog. */
    public enum Kind {
        POSITION, HIT
    }

    /** Choices that survive between openings. */
    public static final class State {
        String value = ""; //$NON-NLS-1$
        /** Base of {@link #value}: decimal by default, as in the legacy dialog. */
        int radix = 10;
        /** Relative to the start (legacy default) or to the cursor. */
        boolean fromStart = true;
    }

    private final State state;
    private final Kind kind;
    private final int totalHits;
    private Text valueText;
    private Button hexButton;
    private Button decButton;
    private Button octButton;
    private Button startButton;
    private Button cursorButton;
    private int radix;
    private long value;

    /**
     * @param totalHits number of matches, for {@link Kind#HIT} (ignored for a
     *                  position)
     */
    public HexGoToDialog(Shell parent, State state, Kind kind, int totalHits) {
        super(parent);
        this.state = state;
        this.kind = kind;
        this.totalHits = totalHits;
        this.radix = kind == Kind.HIT ? 10 : state.radix;
    }

    /** The position, or the hit (1-based), of the last OK. */
    public long value() {
        return value;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(HexViewer.title(kind == Kind.POSITION ? "HexViewerPlus.goToPosition" //$NON-NLS-1$
                : "HexViewerPlus.goToHit")); //$NON-NLS-1$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(2, false));
        String prefix = kind == Kind.POSITION ? "goto." : "gotohit."; //$NON-NLS-1$ //$NON-NLS-2$

        HexSearchDialog.label(area, kind == Kind.POSITION ? "HexViewerPlus.position" : "HexViewerPlus.hit"); //$NON-NLS-1$ //$NON-NLS-2$
        Composite valueRow = new Composite(area, SWT.NONE);
        GridLayout valueLayout = new GridLayout(2, false);
        valueLayout.marginWidth = 0;
        valueLayout.marginHeight = 0;
        valueRow.setLayout(valueLayout);
        valueRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        valueText = new Text(valueRow, SWT.BORDER | SWT.RIGHT);
        GridData valueData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        valueData.widthHint = kind == Kind.POSITION ? 250 : 100;
        valueText.setLayoutData(valueData);
        HexSearchDialog.id(valueText, prefix + "value"); //$NON-NLS-1$
        valueText.setText(state.value);
        valueText.addListener(SWT.Verify, event -> event.doit = HexSearchDialog.isDigits(event.text, radix));
        if (kind == Kind.HIT) {
            Label total = new Label(valueRow, SWT.NONE);
            total.setText(HexViewer.text("HexViewerPlus.of") + " " + totalHits); //$NON-NLS-1$ //$NON-NLS-2$
            HexSearchDialog.id(total, prefix + "total"); //$NON-NLS-1$
        } else {
            new Label(valueRow, SWT.NONE);

            HexSearchDialog.label(area, "HexViewerPlus.type"); //$NON-NLS-1$
            Composite types = HexSearchDialog.radioRow(area);
            hexButton = HexSearchDialog.radio(types, "HexViewerPlus.hexadecimal", prefix + "type.hex"); //$NON-NLS-1$ //$NON-NLS-2$
            decButton = HexSearchDialog.radio(types, "HexViewerPlus.decimal", prefix + "type.dec"); //$NON-NLS-1$ //$NON-NLS-2$
            octButton = HexSearchDialog.radio(types, "HexViewerPlus.octal", prefix + "type.oct"); //$NON-NLS-1$ //$NON-NLS-2$
            hexButton.setSelection(radix == 16);
            decButton.setSelection(radix == 10);
            octButton.setSelection(radix == 8);
            hexButton.addListener(SWT.Selection, event -> baseChosen(hexButton, 16));
            decButton.addListener(SWT.Selection, event -> baseChosen(decButton, 10));
            octButton.addListener(SWT.Selection, event -> baseChosen(octButton, 8));

            HexSearchDialog.label(area, "HexViewerPlus.relative"); //$NON-NLS-1$
            Composite relative = HexSearchDialog.radioRow(area);
            startButton = HexSearchDialog.radio(relative, "HexViewerPlus.start", prefix + "relative.start"); //$NON-NLS-1$ //$NON-NLS-2$
            cursorButton = HexSearchDialog.radio(relative, "HexViewerPlus.cursor", prefix + "relative.cursor"); //$NON-NLS-1$ //$NON-NLS-2$
            startButton.setSelection(state.fromStart);
            cursorButton.setSelection(!state.fromStart);
        }
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        String prefix = kind == Kind.POSITION ? "goto." : "gotohit."; //$NON-NLS-1$ //$NON-NLS-2$
        Button ok = createButton(parent, IDialogConstants.OK_ID, HexViewer.text("HexViewerPlus.ok"), true); //$NON-NLS-1$
        HexSearchDialog.id(ok, prefix + "ok"); //$NON-NLS-1$
        Button cancel = createButton(parent, IDialogConstants.CANCEL_ID, HexViewer.text("HexViewerPlus.cancel"), //$NON-NLS-1$
                false);
        HexSearchDialog.id(cancel, prefix + "cancel"); //$NON-NLS-1$
    }

    /** Legacy radio buttons of the base: the number typed is converted, or emptied when it is not valid. */
    private void baseChosen(Button button, int newRadix) {
        if (!button.getSelection() || newRadix == radix) {
            return;
        }
        int oldRadix = radix;
        // the verify listener checks the digits of the new base
        radix = newRadix;
        HexSearchDialog.convert(valueText, oldRadix, newRadix);
    }

    @Override
    protected void okPressed() {
        String text = valueText.getText().trim();
        String error = kind == Kind.POSITION ? "HexViewerPlus.invalidPosition" : "HexViewerPlus.invalidHit"; //$NON-NLS-1$ //$NON-NLS-2$
        if (!HexSearchDialog.isValidNumber(text, radix)) {
            error(error);
            return;
        }
        long parsed;
        try {
            parsed = kind == Kind.POSITION ? Long.parseLong(text, radix) : Integer.parseInt(text, radix);
        } catch (NumberFormatException e) {
            error(error);
            return;
        }
        if (kind == Kind.POSITION ? parsed < 0 : parsed > totalHits || parsed <= 0) {
            error(error);
            return;
        }
        value = parsed;
        super.okPressed();
    }

    private void error(String key) {
        valueText.setFocus();
        MessageDialog.openError(getShell(), HexViewer.text("HexViewerPlus.appName"), HexViewer.text(key)); //$NON-NLS-1$
    }

    /** Keeps the choices for the next opening, whichever way the dialog closes. */
    @Override
    public boolean close() {
        if (valueText != null && !valueText.isDisposed()) {
            state.value = valueText.getText();
            if (kind == Kind.POSITION) {
                state.radix = radix;
                state.fromStart = startButton.getSelection();
            }
        }
        return super.close();
    }
}
