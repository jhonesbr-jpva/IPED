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
 * The Office slot of the Preview while the lookup of LibreOffice extracts the
 * office (task T095, step 4/4): on Windows the first lookup extracts the
 * {@code tools/libreoffice.zip} of the installation into the folder of
 * {@code LibreOfficeFinder} ({@link OfficeInstallation}), which takes a while,
 * and the legacy UI showed it in the progress dialog of the extraction, under
 * the legacy label
 * {@code LOExtractor.DecompressingLO} ({@code LOExtractor.java:47-55}). The
 * lookup of the RCP is a Job with no visible progress
 * ({@link OfficeLookupJob}), so an Office document selected meanwhile shows
 * this notice with that label (of the viewer catalog) instead of a blank
 * Preview, until the lookup ends and the Preview registers the Office viewer
 * (or the notice of a missing office) after it; then this viewer takes no
 * type any more. The Preview registers it only while the lookup extracts
 * ({@link OfficeLookupJob.Listener#extracting}); there is no cancel, as the
 * progress dialog of the legacy extraction had (divergence DV-84). It takes
 * the types of the notice of a missing office: the images stay with the image
 * viewer meanwhile. It reads no content and starts no process.
 */
public final class OfficeLookupViewer implements ContentViewer {

    /** The id of the viewer. */
    public static final String ID = "office-lookup"; //$NON-NLS-1$

    /** SWTBot id of the notice. */
    public static final String NOTICE_ID = "iped.rcp.viewers.office.lookup"; //$NON-NLS-1$

    /** The legacy label of the extraction of the office, of the viewer catalog. */
    public static final String EXTRACTING_KEY = "LOExtractor.DecompressingLO"; //$NON-NLS-1$

    private volatile boolean ended;
    private Composite root;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean supports(String mediaType) {
        return !ended && OfficeTypes.isSupportedWithoutOffice(mediaType);
    }

    @Override
    public Control createControl(Composite parent, ViewerHost host) {
        root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(1, false));
        Label notice = new Label(root, SWT.WRAP);
        notice.setText(Messages.getString(OfficeContentViewer.VIEWER_BUNDLE, EXTRACTING_KEY));
        notice.setData(OfficeContentViewer.SWTBOT_KEY, NOTICE_ID);
        GridData data = new GridData(SWT.FILL, SWT.TOP, true, false);
        data.widthHint = 400;
        notice.setLayoutData(data);
        return root;
    }

    /** The lookup ended: the viewer registered after this one takes the Office types. Any thread. */
    public void lookupEnded() {
        ended = true;
    }

    /** Whether the lookup ended. */
    public boolean hasEnded() {
        return ended;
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
