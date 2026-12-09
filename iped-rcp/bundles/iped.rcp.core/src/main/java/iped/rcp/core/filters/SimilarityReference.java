package iped.rcp.core.filters;

import java.util.Objects;

import iped.data.IItem;
import iped.data.IItemId;
import iped.rcp.core.i18n.Messages;

/**
 * The reference of an active similar images or similar faces search, as the
 * legacy panel of that filter shows it in the top bar of the window (task
 * T199, inventory SI-06; {@code SimilarImagesFilterPanel} and
 * {@code SimilarFacesFilterPanel}, shown by
 * {@code SimilarImagesFilterActions.java:141-142} and
 * {@code SimilarFacesFilterActions.java:195}): the reference item — an item of
 * the case, which has an id, or an image file outside the case (task T107),
 * which has none — with its name and thumbnail, and the two tips of the panel,
 * from the legacy texts of the catalogs. Read from the filter of the slot
 * ({@link SimilarityFilters#similarityReference}), so it follows the slot: a
 * new search replaces it, and a cleared slot has none. Toolkit-free: the
 * filters panel draws it.
 *
 * @param slot {@link FilterStateService#SIMILAR_IMAGES} or
 *             {@link FilterStateService#SIMILAR_FACES}
 * @param item the reference item
 * @param id   the id of {@code item} in the case, or {@code null} for an image
 *             file outside the case
 */
public record SimilarityReference(String slot, IItem item, IItemId id) {

    public SimilarityReference {
        Objects.requireNonNull(item, "item");
        if (!FilterStateService.SIMILAR_IMAGES.equals(slot) && !FilterStateService.SIMILAR_FACES.equals(slot)) {
            throw new IllegalArgumentException("Not a slot of a similarity search: " + slot);
        }
    }

    /**
     * Whether the reference is an image file outside the case (legacy
     * {@code isRefExternal}, the {@code external} argument of the search).
     */
    public boolean external() {
        return id == null;
    }

    /** The name of the reference item (legacy {@code refName}), empty when it has none. */
    public String name() {
        String name = item.getName();
        return name == null ? "" : name;
    }

    /**
     * The encoded thumbnail of the reference, as the legacy panel reads it
     * ({@code currentItem.getThumb()}): the stored thumbnail of an item of the
     * case, or the JPEG the external search made of the file; {@code null}
     * when there is none.
     */
    public byte[] thumbnail() {
        return item.getThumb();
    }

    /**
     * Whether {@code other} is this reference: the same slot and the same
     * item of the case, by its id — also when a near-live reload found the
     * item again in a new source (task T196) — or the very same external
     * reference.
     */
    public boolean sameAs(SimilarityReference other) {
        if (other == null || !slot.equals(other.slot)) {
            return false;
        }
        if (id == null || other.id == null) {
            return id == other.id && item == other.item;
        }
        return id.getSourceId() == other.id.getSourceId() && id.getId() == other.id.getId();
    }

    /**
     * The tip of the panel over the thumbnail (legacy
     * {@code getDefaultToolTip}, {@code SimilarImagesFilterPanel.java:50-59},
     * and its override in {@code SimilarFacesFilterPanel}): the kind of the
     * filter and, on a second line, the kind of the reference — of the case
     * or external — and its name. The legacy tip is HTML, with the name in
     * bold; this is the plain text of a native tip (inventory divergence
     * DV-113).
     */
    public String referenceTip() {
        String kind = prefix();
        return legacy(kind + ".FilterTipTitle") + "\n"
                + legacy(kind + (external() ? ".FilterTipExternal" : ".FilterTipInternal")) + ": " + name();
    }

    /**
     * The tip of the panel over its "x" (legacy {@code getRemoveToolTip},
     * {@code SimilarImagesFilterPanel.java:61-63}, and its override in
     * {@code SimilarFacesFilterPanel}).
     */
    public String removeTip() {
        return legacy(prefix() + ".RemoveFilter");
    }

    /** The prefix of the legacy keys of the panel of the slot. */
    private String prefix() {
        return FilterStateService.SIMILAR_IMAGES.equals(slot) ? "ImageSimilarity" : "FaceSimilarity";
    }

    /**
     * A legacy text of the desktop catalog: the catalogs keep the legacy texts
     * escaped for {@code MessageFormat} (e.g. {@code d''images} in French),
     * because the legacy {@code Messages.getString(key)} formats every lookup.
     */
    private static String legacy(String key) {
        return Messages.getString(key, new Object[0]);
    }
}
