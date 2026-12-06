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
import iped.rcp.views.common.IconSizes;

/**
 * "Icon size" of the "Layout and appearance" submenu (task T153, inventory
 * WS-09; legacy {@code MenuListener.java:502-535}): a modal dialog with the
 * legacy title, the three legacy labels over three spinners (categories,
 * gallery, tables and others; {@value IconSizes#MIN} to
 * {@value IconSizes#MAX} by {@value IconSizes#STEP}, changed by the arrows
 * only, as the legacy spinner editor takes no typing) and only the OK
 * button. Each change applies and is saved at once ({@link IconSizes#set}),
 * as in the legacy dialog.
 */
final class IconSizeDialog extends Dialog {

    /** SWTBot ids of the spinners, by {@link IconSizes} kind. */
    static final String[] SPINNER_WIDGET_IDS = { "iped.rcp.views.iconSize.categories",
            "iped.rcp.views.iconSize.gallery", "iped.rcp.views.iconSize.tables" };

    private static final String[] LABEL_KEYS = { "CategoryTreeModel.RootName", "App.Gallery", //$NON-NLS-1$ //$NON-NLS-2$
            "MenuListener.TableAndOthers" }; //$NON-NLS-1$

    private IconSizeDialog(Shell parent) {
        super(parent);
    }

    /** Opens the dialog over the current sizes. UI thread. */
    static void open(Shell parent) {
        new IconSizeDialog(parent).open();
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(legacy("MenuClass.IconSize")); //$NON-NLS-1$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        GridLayout layout = new GridLayout(LABEL_KEYS.length, true);
        layout.horizontalSpacing = 5;
        layout.verticalSpacing = 5;
        area.setLayout(layout);
        for (String key : LABEL_KEYS) {
            new Label(area, SWT.NONE).setText(legacy(key));
        }
        for (int kind = 0; kind < LABEL_KEYS.length; kind++) {
            int sizeKind = kind;
            Spinner spinner = new Spinner(area, SWT.BORDER | SWT.READ_ONLY);
            int current = Math.max(IconSizes.MIN, Math.min(IconSizes.MAX, IconSizes.get(sizeKind)));
            spinner.setValues(current, IconSizes.MIN, IconSizes.MAX, 0, IconSizes.STEP, IconSizes.STEP);
            spinner.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            spinner.setData(SearchBarPart.SWTBOT_KEY, SPINNER_WIDGET_IDS[sizeKind]);
            // the arrows send both events on Windows; a programmatic change
            // may send only one of them on other platforms
            spinner.addListener(SWT.Modify, event -> IconSizes.set(sizeKind, spinner.getSelection()));
            spinner.addListener(SWT.Selection, event -> IconSizes.set(sizeKind, spinner.getSelection()));
        }
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        // the legacy JOptionPane has only its OK button
        createButton(parent, IDialogConstants.OK_ID, IDialogConstants.OK_LABEL, true);
    }

    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }
}
