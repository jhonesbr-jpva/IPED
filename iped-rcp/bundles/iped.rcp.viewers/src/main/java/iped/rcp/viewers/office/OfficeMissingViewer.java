package iped.rcp.viewers.office;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;

import iped.rcp.core.i18n.Messages;
import iped.rcp.viewers.spi.ContentViewer;
import iped.rcp.viewers.spi.ViewerHost;
import iped.rcp.viewers.spi.ViewerInput;

/**
 * The Office slot of the Preview without LibreOffice (task T095; inventory
 * VW-10; the LibreOffice dependency of the spec: "sem LibreOffice, a
 * pré-visualização Office degrada com mensagem localizada, o Texto segue
 * mostrando o conteúdo"): the Office viewer is not registered, and this notice
 * takes the Office types instead, except the images
 * ({@link OfficeTypes#isSupportedWithoutOffice}), which the image viewer renders
 * as in the legacy UI without LibreOffice. It reads no content and starts no
 * process; the Text part goes on showing the content. The legacy viewer had no
 * such notice: without an office the Preview of these types was blank.
 */
public final class OfficeMissingViewer implements ContentViewer {

    /** The id of the viewer. */
    public static final String ID = "office-missing"; //$NON-NLS-1$

    /** SWTBot id of the notice. */
    public static final String NOTICE_ID = "iped.rcp.viewers.office.missing"; //$NON-NLS-1$

    /** The notice of the desktop catalogs (no {@code MessageFormat}). */
    public static final String MISSING_KEY = "RcpOffice.Missing"; //$NON-NLS-1$

    private Composite root;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean supports(String mediaType) {
        return OfficeTypes.isSupportedWithoutOffice(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost host) {
        root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(1, false));
        Label notice = new Label(root, SWT.WRAP);
        notice.setText(Messages.getString(MISSING_KEY));
        notice.setData(OfficeContentViewer.SWTBOT_KEY, NOTICE_ID);
        GridData data = new GridData(SWT.FILL, SWT.TOP, true, false);
        data.widthHint = 400;
        notice.setLayoutData(data);
        return root;
    }

    @Override
    public void prepare(ViewerInput input, IProgressMonitor monitor) {
        // nothing to read: the notice is the same for every document
    }

    @Override
    public void show(ViewerInput input) {
        // the notice is always there
    }

    @Override
    public void clear() {
        // nothing shown but the notice
    }

    @Override
    public void dispose() {
        // the widgets go with the part
    }

    /** The control of the notice (probe). */
    public Composite control() {
        return root;
    }
}
