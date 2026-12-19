package iped.rcp.viewers.part;

import java.util.Optional;

import org.eclipse.swt.SWTException;
import org.eclipse.swt.widgets.Display;

import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.html.AudioContentViewer;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.html.LinkContentViewer;
import iped.rcp.viewers.image.ImageContentViewer;
import iped.rcp.viewers.image.TiffContentViewer;
import iped.rcp.viewers.mail.EmailContentViewer;
import iped.rcp.viewers.mail.MsgContentViewer;
import iped.rcp.viewers.office.OfficeContentViewer;
import iped.rcp.viewers.office.OfficeInstallation;
import iped.rcp.viewers.office.OfficeLookupJob;
import iped.rcp.viewers.office.OfficeMissingViewer;
import iped.rcp.viewers.pdf.PdfJsContentViewer;
import iped.rcp.viewers.spi.ContentViewer;

/**
 * Preview part (legacy "Pré-visualização" dock, the {@code MultiViewer} of the
 * {@code ViewerController}): a {@link SwtMultiViewer} that elects, for the
 * view type of the selected item, the last registered viewer that supports it
 * (task T126, inventory VW-09). Unlike the legacy dock, the metadata viewer is
 * not a fallback here: item metadata has its own {@link MetadataViewerPart}
 * tab, so the preview is blank for types no format viewer renders, as in the
 * legacy dock.
 *
 * <p>
 * Chrome (inventory VW-25): in-viewer search ("N/M", HTML family), copy viewer
 * image, previous/next hit, fix viewer and show/hide the viewer toolbar.
 *
 * <p>
 * Registered viewers, in the legacy order of {@code ViewerController.java:105-137}
 * (image, CAD, HTML, e-mail, MSG, HTML link, PDF, TIFF, audio, referenced
 * file, and the office viewer last; the last registered viewer that supports
 * the type or a parent type wins): the image viewer of task T132
 * ({@code image/*}), the HTML viewer of task T133 ({@code text/html},
 * {@code application/xhtml+xml}, {@code text/asp}, {@code text/aspdotnet}),
 * the e-mail ({@code message/rfc822}, {@code message/x-emlx}) and MSG
 * ({@code application/vnd.ms-outlook}) viewers of task T135, the chats and
 * previews with links of task T134 ({@link LinkContentViewer}, the legacy
 * {@code HtmlLinkViewer}: it wins over the HTML and e-mail viewers for its
 * types, subtypes of theirs), the PDF viewer of task T136
 * ({@link PdfJsContentViewer}, {@code application/pdf}), the TIFF viewer of
 * task T132 ({@code image/tiff} and its subtypes), the audio viewer of task
 * T134 ({@link AudioContentViewer}, {@code audio/*}) and, last, the Office
 * slot of task T095: once the lookup of LibreOffice ends (a job, once per
 * process, as the legacy controller looked it up on a thread of its own and
 * added the viewer when it found the office, {@code ViewerController.java:119-141}),
 * the {@link OfficeContentViewer} when there is an office — it wins over the
 * image viewer for {@code image/x-pcx}, {@code image/vnd.dxf} and
 * {@code image/cdr} and takes {@code text/csv} — else the notice of a missing
 * office ({@link OfficeMissingViewer}, inventory VW-10); a document selected
 * before the lookup ended is loaded again then. Task T095 inserts the CAD and
 * referenced file viewers at their legacy places (step 4/4). Since task T136
 * no legacy viewer is left in the preview: the transitional
 * {@link LegacyPreviewFallbackViewer} (the legacy multi-viewer in an SWT_AWT
 * bridge, which last held the IcePDF viewer) is no longer registered, so the
 * preview builds no bridge, no Swing panel and no JavaFX component; task T143
 * deletes the class.
 */
public class PreviewViewerPart extends AbstractViewerPart {

    @Override
    protected void registerViewers(SwtMultiViewer multiViewer) {
        multiViewer.addViewer(new ImageContentViewer());
        multiViewer.addViewer(new HtmlContentViewer());
        multiViewer.addViewer(new EmailContentViewer());
        multiViewer.addViewer(new MsgContentViewer());
        multiViewer.addViewer(new LinkContentViewer());
        multiViewer.addViewer(new PdfJsContentViewer());
        multiViewer.addViewer(new TiffContentViewer());
        multiViewer.addViewer(new AudioContentViewer());
        registerOfficeSlot(multiViewer);
    }

    /**
     * Registers the Office slot, last, once the lookup of LibreOffice ended
     * (task T095).
     */
    private void registerOfficeSlot(SwtMultiViewer multiViewer) {
        Display display = multiViewer.getControl().getDisplay();
        OfficeLookupJob.lookUp(installation -> {
            if (display.isDisposed()) {
                return;
            }
            try {
                display.asyncExec(() -> {
                    if (multiViewer.getControl().isDisposed()) {
                        return;
                    }
                    ContentViewer viewer = officeSlot(installation);
                    multiViewer.addViewer(viewer);
                    viewerAdded(viewer);
                });
            } catch (SWTException e) {
                // the display went meanwhile
            }
        });
    }

    /**
     * The viewer of the Office slot: the Office viewer with an office, else the
     * notice of a missing office (task T095, inventory VW-10).
     */
    public static ContentViewer officeSlot(Optional<OfficeInstallation> installation) {
        return installation.<ContentViewer>map(OfficeContentViewer::new).orElseGet(OfficeMissingViewer::new);
    }

    @Override
    protected SwtMultiViewer.ContentRole contentRole() {
        return SwtMultiViewer.ContentRole.PREVIEW;
    }

    @Override
    protected boolean hasSearchInViewer() {
        return true;
    }

    @Override
    protected boolean hasCopyImage() {
        return true;
    }
}
