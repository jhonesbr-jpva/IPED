package iped.rcp.views.export;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import iped.rcp.core.i18n.Messages;
import iped.rcp.views.SearchBarPart;

/**
 * The MD5 of an exported ZIP (task T152, parity inventory EX-02 and EX-07): a
 * port of the legacy modal {@code iped.app.ui.HashDialog}, titled
 * {@code HashDialog.MD5Title}, with that title and the path of the file
 * ({@code ExportFileTree}; none for {@code ExportFilesToZip}) over the hash in
 * upper case, in a read-only field with a large centered font, so it can be
 * copied. The legacy window has no button; this one has OK.
 */
public final class ExportHashDialog extends Dialog {

    /** SWTBot id of the hash field. */
    public static final String HASH_WIDGET_ID = "iped.rcp.views.export.md5";

    private final String hash;
    private final String path;
    private Font hashFont;

    /**
     * @param path the path the legacy dialog shows under its title, possibly empty
     */
    public ExportHashDialog(Shell parent, String hash, String path) {
        super(parent);
        this.hash = hash;
        this.path = path == null ? "" : path; //$NON-NLS-1$
    }

    /** The title of the dialog, the legacy {@code HashDialog.MD5Title}. */
    public static String title() {
        return Messages.getString("HashDialog.MD5Title", new Object[0]); //$NON-NLS-1$
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(title());
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label label = new Label(area, SWT.WRAP);
        label.setText(title() + ":\n" + path); //$NON-NLS-1$
        label.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        Text text = new Text(area, SWT.BORDER | SWT.READ_ONLY | SWT.CENTER | SWT.SINGLE);
        text.setText(hash.toUpperCase());
        text.setData(SearchBarPart.SWTBOT_KEY, HASH_WIDGET_ID);
        FontData[] data = text.getFont().getFontData();
        for (FontData fontData : data) {
            // the legacy field font is derived at 20 px, 15 pt
            fontData.setHeight(15);
        }
        hashFont = new Font(text.getDisplay(), data);
        text.setFont(hashFont);
        text.addListener(SWT.Dispose, event -> hashFont.dispose());
        GridData textData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        textData.widthHint = 540;
        text.setLayoutData(textData);
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, IDialogConstants.OK_LABEL, true);
    }
}
