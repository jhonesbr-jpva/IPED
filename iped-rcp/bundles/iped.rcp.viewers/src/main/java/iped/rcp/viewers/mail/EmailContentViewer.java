package iped.rcp.viewers.mail;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.swt.widgets.Shell;

import iped.data.IItem;
import iped.rcp.viewers.part.RcpAttachmentSearcher;
import iped.rcp.viewers.spi.ViewerInput;
import iped.rcp.views.common.ExternalOpenUi;
import iped.utils.FileContentSource;

/**
 * The e-mail viewer of the preview in SWT (task T135, inventory VW-05, VW-18,
 * VW-33 and VW-38; FR-011/FR-031): the counterpart of the legacy
 * {@code iped.viewers.EmailViewer}, for {@code message/rfc822} and
 * {@code message/x-emlx} (compared exactly, as {@code EmailViewer.java:105-108};
 * the subtypes, such as the messages of Outlook for Mac and the partial
 * {@code .emlx}, through the parent types of the {@code SwtMultiViewer}). The
 * page is the one of the legacy generator ({@link EmailHtmlGenerator}),
 * shown by {@link AbstractMailViewer}.
 *
 * <p>
 * The attachments open as in the legacy viewer ({@code EmailViewer.java:159-181}):
 * {@code app.open(false, n)} opens attachment {@code n} of the page outside
 * (a temporary copy with its true extension, the confirmation of the
 * double-click policy; {@link ExternalOpenUi#openAttachment}), and
 * {@code app.open(true, query)}, the link of a partial attachment of a
 * {@code .emlx} found in the case, opens that item outside
 * ({@link ExternalOpenUi#openLinkedItem}, legacy
 * {@code HtmlLinkViewer.AttachmentHandler.open}).
 */
public final class EmailContentViewer extends AbstractMailViewer {

    /** The media types of the viewer, compared exactly (legacy {@code EmailViewer.isSupportedType}). */
    public static final Set<String> TYPES = Set.of("message/rfc822", "message/x-emlx"); //$NON-NLS-1$ //$NON-NLS-2$

    @Override
    public String id() {
        return "email"; //$NON-NLS-1$
    }

    @Override
    public boolean supports(String mediaType) {
        return mediaType != null && TYPES.contains(mediaType);
    }

    @Override
    protected GeneratedMail generate(ViewerInput input, EmailHtmlGenerator.PartLinker linker, File tempDir,
            IProgressMonitor monitor) throws IOException {
        RcpAttachmentSearcher searcher = searcher();
        EmailHtmlGenerator.ItemLookup lookup = query -> searcher == null ? List.<IItem> of() : searcher.getItems(query);
        return EmailHtmlGenerator.generate(input.stream(), lookup, linker, tempDir, monitor::isCanceled);
    }

    /** The legacy e-mail viewer had no size limit ({@code HtmlLinkViewer.getMaxHtmlSize}). */
    @Override
    protected boolean isTooBig(long size) {
        return false;
    }

    /**
     * {@code app.open(external, item)} (legacy {@code AttachmentOpen.open}):
     * {@code item} is the index of an attachment of the page, or the query of
     * an item of the case.
     */
    @Override
    protected void open(Object[] arguments, GeneratedMail mail) {
        Shell shell = shell();
        if (shell == null || arguments.length < 2 || arguments[1] == null) {
            return;
        }
        boolean external = Boolean.TRUE.equals(arguments[0]);
        if (external) {
            RcpAttachmentSearcher searcher = searcher();
            if (searcher != null) {
                ExternalOpenUi.openLinkedItem(shell, String.valueOf(arguments[1]), searcher::getItem);
            }
            return;
        }
        int index = indexOf(arguments[1]);
        if (index < 0 || index >= mail.parts().size()) {
            return;
        }
        // the temporary file of the attachment, as the legacy internalAttachOpen
        GeneratedMail.Part part = mail.parts().get(index);
        ExternalOpenUi.openAttachment(shell, part.name(), new FileContentSource(part.file()));
    }

    /** An index of the page: a number, or its text (legacy {@code Integer.parseInt}); -1 otherwise. */
    static int indexOf(Object value) {
        if (value instanceof Number number) {
            double d = number.doubleValue();
            return d == Math.rint(d) && d >= 0 && d <= Integer.MAX_VALUE ? (int) d : -1;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
