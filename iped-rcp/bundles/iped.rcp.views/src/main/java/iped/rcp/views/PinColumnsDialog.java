package iped.rcp.views;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Spinner;

import iped.rcp.core.i18n.Messages;

/**
 * "Pin first columns" of the columns submenu (task T153, inventory TB-10;
 * legacy {@code MenuListener.java:378-384}, a {@code SpinnerDialog}): a modal
 * dialog with the legacy title, the label with a colon, a spinner from
 * {@value ResultColumns#MIN_PINNED_SETTING} to
 * {@value ResultColumns#MAX_PINNED_SETTING} and only the OK button. As in the
 * legacy, the value of the spinner applies however the dialog closes.
 */
final class PinColumnsDialog extends Dialog {

    /** SWTBot id of the spinner. */
    static final String SPINNER_WIDGET_ID = "iped.rcp.views.results.pinColumns.spinner";

    private int value;

    private PinColumnsDialog(Shell parent, int initial) {
        super(parent);
        this.value = initial;
    }

    /**
     * Opens the dialog over the current value of "Pin first columns" and
     * applies the value of the spinner when it closes.
     */
    static void open(Shell parent) {
        PinColumnsDialog dialog = new PinColumnsDialog(parent, ResultColumns.getPinnedSetting());
        dialog.open();
        ResultColumns.setPinnedSetting(dialog.value);
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(text());
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(2, false));
        Label label = new Label(area, SWT.NONE);
        label.setText(text() + ":"); //$NON-NLS-1$
        Spinner spinner = new Spinner(area, SWT.BORDER);
        spinner.setValues(value, ResultColumns.MIN_PINNED_SETTING, ResultColumns.MAX_PINNED_SETTING, 0, 1, 1);
        spinner.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        spinner.setData(SearchBarPart.SWTBOT_KEY, SPINNER_WIDGET_ID);
        spinner.addListener(SWT.Modify, event -> value = spinner.getSelection());
        spinner.addListener(SWT.Selection, event -> value = spinner.getSelection());
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        // the legacy dialog has only its OK button
        createButton(parent, IDialogConstants.OK_ID, IDialogConstants.OK_LABEL, true);
    }

    private static String text() {
        return Messages.getString("MenuListener.PinFirstCols", new Object[0]); //$NON-NLS-1$
    }
}
