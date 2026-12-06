package iped.rcp.viewers.part;

import iped.rcp.viewers.SwtMultiViewer;
import iped.rcp.viewers.hex.HexViewer;

/**
 * Hex part (legacy "Hex" dock, {@code HexViewerPlus}): a top-level tab whose
 * {@link SwtMultiViewer} holds the SWT {@link HexViewer} (task T130, inventory
 * VW-02), which shows every item (legacy {@code isSupportedType} always
 * {@code true}). The content is the item itself, as the legacy dock loaded the
 * item and not its view file.
 *
 * <p>
 * Chrome (inventory VW-25): previous/next hit, always enabled while an item
 * is shown (legacy {@code getHitsSupported() == 1}: they move between the
 * matches of the last search), and "fix viewer"; the legacy hex viewer had no
 * toolbar of its own, so the toolbar button stays disabled.
 */
public class HexViewerPart extends AbstractViewerPart {

    @Override
    protected void registerViewers(SwtMultiViewer multiViewer) {
        multiViewer.addViewer(new HexViewer());
    }
}
