package iped.rcp.viewers.part;

import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.html.AudioContentViewer;
import iped.rcp.viewers.html.HtmlContentViewer;
import iped.rcp.viewers.html.LinkContentViewer;
import iped.rcp.viewers.image.ImageContentViewer;
import iped.rcp.viewers.image.TiffContentViewer;
import iped.rcp.viewers.mail.EmailContentViewer;
import iped.rcp.viewers.mail.MsgContentViewer;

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
 * Registered viewers, lowest priority first: the
 * {@link LegacyPreviewFallbackViewer} (the legacy multi-viewer with the PDF
 * viewer, transitional until task T143) serves every type no SWT viewer
 * renders yet; then the SWT viewers, in the legacy order of
 * {@code ViewerController.java:105-137} (image, CAD, HTML, e-mail, MSG, HTML
 * link, PDF, TIFF, audio, referenced file, and the office viewer last): today
 * the image viewer and the TIFF viewer of task T132, which win over the
 * fallback for {@code image/*} and for {@code image/tiff} and its subtypes,
 * and between them the HTML viewer of task T133 ({@code text/html},
 * {@code application/xhtml+xml}, {@code text/asp}, {@code text/aspdotnet})
 * and the e-mail ({@code message/rfc822}, {@code message/x-emlx}) and MSG
 * ({@code application/vnd.ms-outlook}) viewers of task T135, which the
 * fallback no longer has (since tasks T133 and T135 no legacy viewer of the
 * preview builds a JavaFX component), and the viewers of task T134: the chats
 * and previews with links after the MSG viewer ({@link LinkContentViewer}, the
 * legacy {@code HtmlLinkViewer}: it wins over the HTML and e-mail viewers for
 * its types, subtypes of theirs) and the audio viewer after the TIFF one
 * ({@link AudioContentViewer}, {@code audio/*}). Tasks T095 and T136 insert
 * theirs at their legacy places.
 */
public class PreviewViewerPart extends AbstractViewerPart {

    @Override
    protected void registerViewers(SwtMultiViewer multiViewer) {
        multiViewer.addViewer(new LegacyPreviewFallbackViewer());
        multiViewer.addViewer(new ImageContentViewer());
        multiViewer.addViewer(new HtmlContentViewer());
        multiViewer.addViewer(new EmailContentViewer());
        multiViewer.addViewer(new MsgContentViewer());
        multiViewer.addViewer(new LinkContentViewer());
        multiViewer.addViewer(new TiffContentViewer());
        multiViewer.addViewer(new AudioContentViewer());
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
