package iped.rcp.viewers.part;

import java.util.Optional;

import org.eclipse.e4.ui.model.application.ui.basic.MPart;
import org.eclipse.e4.ui.workbench.modeling.EPartService;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.cad.CadContentViewer;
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
import iped.rcp.viewers.office.OfficeLookupViewer;
import iped.rcp.viewers.office.OfficeMissingViewer;
import iped.rcp.viewers.pdf.PdfJsContentViewer;
import iped.rcp.viewers.reference.ReferencedContentViewer;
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
 * Registered viewers (task T095, step 4/4: the final registration), all SWT,
 * in the legacy order of {@code ViewerController.java:105-137}, where the last
 * registered viewer that supports the type or a parent type wins:
 * <ol>
 * <li>the image viewer of task T132 ({@code image/*});</li>
 * <li>the CAD viewer of task T095 ({@link CadContentViewer}: the DWG types,
 * with the button of the external CAD viewer);</li>
 * <li>the HTML viewer of task T133 ({@code text/html},
 * {@code application/xhtml+xml}, {@code text/asp},
 * {@code text/aspdotnet});</li>
 * <li>the e-mail ({@code message/rfc822}, {@code message/x-emlx}) and MSG
 * ({@code application/vnd.ms-outlook}) viewers of task T135;</li>
 * <li>the chats and previews with links of task T134
 * ({@link LinkContentViewer}, the legacy {@code HtmlLinkViewer}: it wins over
 * the HTML and e-mail viewers for its types, subtypes of theirs);</li>
 * <li>the PDF viewer of task T136 ({@link PdfJsContentViewer},
 * {@code application/pdf});</li>
 * <li>the TIFF viewer of task T132 ({@code image/tiff} and its subtypes);</li>
 * <li>the audio viewer of task T134 ({@link AudioContentViewer},
 * {@code audio/*});</li>
 * <li>the referenced file viewer of task T095
 * ({@link ReferencedContentViewer}: the attachments and the P2P entries, shown
 * through the viewer of the referenced content; when the reference cannot be
 * shown, the label of the legacy viewer and the Metadata part brought to the
 * front, as the legacy {@code changeToViewer(metadataViewer)});</li>
 * <li>last, the Office slot of task T095: once the lookup of LibreOffice ends
 * (a job, once per process, as the legacy controller looked it up on a thread
 * of its own and added the viewer when it found the office,
 * {@code ViewerController.java:119-141}), the {@link OfficeContentViewer}
 * when there is an office — it wins over the image viewer for
 * {@code image/x-pcx}, {@code image/vnd.dxf} and {@code image/cdr} and takes
 * {@code text/csv} — else the notice of a missing office
 * ({@link OfficeMissingViewer}, inventory VW-10); a document selected before
 * the lookup ended, or a reference to one, is loaded again then. While the
 * first lookup on Windows extracts the office, the notice of the extraction
 * ({@link OfficeLookupViewer}, the legacy label
 * {@code LOExtractor.DecompressingLO}) takes the Office types until then.</li>
 * </ol>
 * No legacy viewer is left in the preview since task T136, when the
 * transitional fallback (the legacy multi-viewer in an SWT_AWT bridge, task
 * T126) stopped being registered; task T143 deleted it with the bridge, so the
 * preview builds no bridge, no Swing panel and no JavaFX component.
 */
public class PreviewViewerPart extends AbstractViewerPart {

    private static final Logger LOGGER = LoggerFactory.getLogger(PreviewViewerPart.class);

    /** The Metadata part, brought to the front when a reference cannot be shown. */
    static final String METADATA_PART_ID = "iped.rcp.viewers.part.metadata"; //$NON-NLS-1$

    /** The notice of the extraction of the office, while the lookup extracts it; UI thread. */
    private OfficeLookupViewer lookupNotice;
    /** The Office slot is registered; UI thread. */
    private boolean officeSlotRegistered;

    @Override
    protected void registerViewers(SwtMultiViewer multiViewer) {
        multiViewer.addViewer(new ImageContentViewer());
        multiViewer.addViewer(new CadContentViewer());
        multiViewer.addViewer(new HtmlContentViewer());
        multiViewer.addViewer(new EmailContentViewer());
        multiViewer.addViewer(new MsgContentViewer());
        multiViewer.addViewer(new LinkContentViewer());
        multiViewer.addViewer(new PdfJsContentViewer());
        multiViewer.addViewer(new TiffContentViewer());
        multiViewer.addViewer(new AudioContentViewer());
        multiViewer.addViewer(new ReferencedContentViewer(this::showMetadataPart));
        registerOfficeSlot(multiViewer);
    }

    /**
     * Registers the Office slot, last, once the lookup of LibreOffice ended,
     * and the notice of the extraction meanwhile when the lookup extracts the
     * office (task T095).
     */
    private void registerOfficeSlot(SwtMultiViewer multiViewer) {
        Display display = multiViewer.getControl().getDisplay();
        OfficeLookupJob.lookUp(new OfficeLookupJob.Listener() {
            @Override
            public void extracting() {
                asyncExec(display, () -> {
                    if (multiViewer.getControl().isDisposed() || officeSlotRegistered || lookupNotice != null) {
                        return;
                    }
                    lookupNotice = new OfficeLookupViewer();
                    multiViewer.addViewer(lookupNotice);
                    viewerAdded(lookupNotice);
                });
            }

            @Override
            public void found(Optional<OfficeInstallation> installation) {
                asyncExec(display, () -> {
                    if (multiViewer.getControl().isDisposed()) {
                        return;
                    }
                    if (lookupNotice != null) {
                        lookupNotice.lookupEnded();
                    }
                    ContentViewer viewer = officeSlot(installation);
                    officeSlotRegistered = true;
                    multiViewer.addViewer(viewer);
                    viewerAdded(viewer);
                });
            }
        });
    }

    private static void asyncExec(Display display, Runnable runnable) {
        if (display.isDisposed()) {
            return;
        }
        try {
            display.asyncExec(runnable);
        } catch (SWTException e) {
            // the display went meanwhile
        }
    }

    /**
     * The viewer of the Office slot: the Office viewer with an office, else the
     * notice of a missing office (task T095, inventory VW-10).
     */
    public static ContentViewer officeSlot(Optional<OfficeInstallation> installation) {
        return installation.<ContentViewer>map(OfficeContentViewer::new).orElseGet(OfficeMissingViewer::new);
    }

    /**
     * A reference that cannot be shown brings the Metadata part to the front
     * (task T095), as the legacy {@code ViewerController.changeToViewer(metadataViewer)}
     * brought its dock to the front and gave the focus back to where it was
     * ({@code ViewerController.java:113-115,287-296}): {@code bringToTop}, which
     * neither moves the focus nor changes the active part, so the keys of the
     * results table go on working there. UI thread.
     */
    private void showMetadataPart() {
        EPartService parts = getService(EPartService.class);
        if (parts == null) {
            return;
        }
        try {
            MPart metadata = parts.findPart(METADATA_PART_ID);
            if (metadata != null && metadata.isToBeRendered()) {
                parts.bringToTop(metadata);
            }
        } catch (RuntimeException e) {
            // the workbench is going away
            LOGGER.debug("Could not bring the Metadata part to the front: {}", e.toString()); //$NON-NLS-1$
        }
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
