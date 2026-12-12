package iped.rcp.views.gallery;

import iped.rcp.core.items.ItemIcons;

/**
 * What the decode of a gallery cell found besides the name and the thumbnail
 * (task T189, inventory GA-08): the legacy {@code GalleryValue} that
 * {@code GalleryModel.getValueAt} fills, without its name and image. Toolkit
 * free.
 *
 * <p>
 * In the legacy gallery a folder, and an item without a thumbnail whose type
 * is neither a supported image nor a video, is "unsupported" and shows the
 * folder icon or the icon of its type, at the gallery icon size
 * ({@code IconManager.getFolderIconGallery()} and
 * {@code getFileIconGallery(contentType, type)}, {@code GalleryModel.java:250-259});
 * an item from which nothing came out of the decode, or whose decode failed,
 * shows the error icon ({@code ErrorIcon}, which takes the place of the folder
 * or type icon, {@code GalleryModel.java:287-289,305-306}). A folder for which
 * an image came out (a view image or a preview of the case found by its hash)
 * keeps its icon in the value, but the legacy cell paints the image
 * ({@link #lookOf}).
 *
 * @param unsupported
 *            the legacy {@code unsupportedType}
 * @param icon
 *            the folder or type icon of an unsupported item, or {@code null}
 * @param error
 *            the legacy {@code ErrorIcon}: nothing came out of the decode, or
 *            it failed
 */
record GalleryCellState(boolean unsupported, ItemIcons.Icon icon, boolean error) {

    /** The state of a cell that has its thumbnail. */
    static final GalleryCellState THUMBNAIL = new GalleryCellState(false, null, false);

    /** What the thumbnail area of a cell shows. */
    enum Look {
        /** "..." while the thumbnail loads. */
        LOADING,
        /** The thumbnail. */
        THUMBNAIL,
        /** The folder or type icon, with the notice in the warning color. */
        ICON_NOTICE,
        /** The error icon, with the notice in the warning color. */
        ERROR_NOTICE,
        /** The error icon alone. */
        ERROR
    }

    /**
     * The look of a cell, by the rules of the legacy {@code GalleryThumbLabel}
     * ({@code GalleryCellRenderer.java:158-211}): "..." until the decode ends
     * (no icon and no image); the image whenever the cell has one, because
     * {@code paintComponent} paints only the image then, over the icon and
     * the text that {@code setValue} set (a folder with an image shows the
     * image); the icon of an unsupported item with the notice; the error icon
     * alone.
     *
     * @param state
     *            the state the decode left on the cell, {@code null} before it
     *            ends
     * @param hasImage
     *            whether the cell holds its thumbnail
     */
    static Look lookOf(GalleryCellState state, boolean hasImage) {
        if (state == null) {
            return Look.LOADING;
        }
        // legacy paintComponent: "value.image != null" paints the image alone
        if (hasImage) {
            return Look.THUMBNAIL;
        }
        // legacy setValue: "value.icon != null && value.unsupportedType", the
        // icon being the folder or type icon, or the error icon that takes its
        // place
        if (state.unsupported() && (state.icon() != null || state.error())) {
            return state.error() ? Look.ERROR_NOTICE : Look.ICON_NOTICE;
        }
        if (state.error()) {
            return Look.ERROR;
        }
        // a thumbnail the cell no longer holds (the image cache let it go): it
        // is asked for again, as the legacy asks again for a value its cache
        // let go
        return Look.LOADING;
    }
}
