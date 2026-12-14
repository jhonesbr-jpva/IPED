package iped.rcp.viewers.part;

import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.meta.MetadataContentViewer;

/**
 * Item metadata part (legacy "Metadados" dock, {@code MetadataViewer}): a
 * top-level tab whose {@link SwtMultiViewer} holds the SWT/JFace
 * {@link MetadataContentViewer} (task T131, inventory VW-32, MD-04 and VW-25;
 * decision DS-10 (b) of the user, 2026-12-08), which shows every item (legacy
 * {@code isSupportedType} always {@code true}). In the legacy
 * {@code ViewerController} this was a standalone dock, not a sub-tab of the
 * preview; it is distinct from the metadata facet panel on the right
 * ({@code MetadataPanelPart}), which counts field values for filtering. The
 * content is the item itself, as the legacy dock loaded the item and not its
 * view file.
 *
 * <p>
 * Chrome (inventory VW-25; legacy dock actions, {@code App.java:1136-1222}):
 * previous/next hit, enabled while the item shown has highlight terms (legacy
 * {@code getHitsSupported() == 0}: they move between the hits of the visible
 * tab), and "fix viewer", which keeps the tab chosen when a metadata entry is
 * shown; the legacy metadata viewer had no toolbar of its own, so the toolbar
 * button stays disabled.
 */
public class MetadataViewerPart extends AbstractViewerPart {

    @Override
    protected void registerViewers(SwtMultiViewer multiViewer) {
        multiViewer.addViewer(new MetadataContentViewer());
    }
}
