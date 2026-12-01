package iped.rcp.viewers.part;

import iped.rcp.viewers.SwtMultiViewer;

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
 * {@link LegacyPreviewFallbackViewer} (the legacy multi-viewer with the image,
 * HTML, e-mail, PDF and TIFF viewers, transitional until task T143) serves
 * every type no SWT viewer renders yet. Tasks T095 and T132-T136 register the
 * SWT viewers after it, in the legacy order of {@code ViewerController.java:105-137}
 * (image, CAD, HTML, e-mail, MSG, HTML link, PDF, TIFF, audio, referenced
 * file, and the office viewer last).
 */
public class PreviewViewerPart extends AbstractViewerPart {

    @Override
    protected void registerViewers(SwtMultiViewer multiViewer) {
        multiViewer.addViewer(new LegacyPreviewFallbackViewer());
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
