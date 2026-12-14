package iped.rcp.viewers.mail;

import java.io.File;
import java.io.IOException;
import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.swt.widgets.Shell;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.properties.MediaTypes;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.common.ExternalOpenUi;
import iped.utils.FileContentSource;

/**
 * The Outlook message viewer of the preview in SWT (task T135, inventory
 * VW-05, VW-33 and VW-38; FR-011/FR-031): the counterpart of the legacy
 * {@code iped.viewers.MsgViewer}, for {@code application/vnd.ms-outlook}
 * ({@code MsgViewer.java:75-78}). The page is the one of the legacy generator
 * ({@link MsgHtmlGenerator}), from the temporary file of the item, shown by
 * {@link AbstractMailViewer}.
 *
 * <p>
 * {@code app.open(n)} opens attachment {@code n} of the page outside, as the
 * legacy {@code AttachmentOpen.open} ({@code MsgViewer.java:587-604}): a
 * temporary copy with its true extension and the confirmation of the
 * double-click policy ({@link ExternalOpenUi#openAttachment}); the links of
 * the embedded messages are fragments of the page. As the legacy viewer
 * extends the plain HTML viewer, a page of more than
 * {@value HtmlContentViewer#MAX_SIZE} bytes is not shown: the page of the
 * plain HTML viewer for a document too big to be shown takes its place, and
 * its link opens a copy of the page outside.
 */
public final class MsgContentViewer extends AbstractMailViewer {

    private static final Logger LOGGER = LoggerFactory.getLogger(MsgContentViewer.class);

    /** The media type of the viewer (legacy {@code MsgViewer.isSupportedType}). */
    public static final String TYPE = MediaTypes.OUTLOOK_MSG.toString();

    @Override
    public String id() {
        return "msg"; //$NON-NLS-1$
    }

    @Override
    public boolean supports(String mediaType) {
        return TYPE.equals(mediaType);
    }

    @Override
    protected GeneratedMail generate(ViewerInput input, EmailHtmlGenerator.PartLinker linker, File tempDir,
            IProgressMonitor monitor) throws IOException {
        File msgFile;
        try {
            msgFile = input.stream().getTempFile();
        } catch (IOException e) {
            // the legacy viewer then showed an empty page
            LOGGER.warn("Could not read the Outlook message {}: {}", input.name(), e.toString()); //$NON-NLS-1$
            return new GeneratedMail(null, List.of(), List.of(), List.of());
        }
        return MsgHtmlGenerator.generate(msgFile, linker, tempDir, monitor::isCanceled);
    }

    /** The limit of the legacy viewer, the one of the plain HTML viewer it extends ({@code HtmlViewer.MAX_SIZE}). */
    @Override
    protected boolean isTooBig(long size) {
        return size > HtmlContentViewer.MAX_SIZE;
    }

    /** {@code app.open(n)} (legacy {@code AttachmentOpen.open(int)}). */
    @Override
    protected void open(Object[] arguments, GeneratedMail mail) {
        Shell shell = shell();
        if (shell == null || arguments.length < 1) {
            return;
        }
        int index = EmailContentViewer.indexOf(arguments[0]);
        if (index < 0 || index >= mail.parts().size()) {
            return;
        }
        GeneratedMail.Part part = mail.parts().get(index);
        ExternalOpenUi.openAttachment(shell, part.name(), new FileContentSource(part.file()));
    }
}
