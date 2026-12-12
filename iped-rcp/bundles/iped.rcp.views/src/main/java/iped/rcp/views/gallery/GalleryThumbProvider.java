package iped.rcp.views.gallery;

import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.lucene.document.Document;
import org.apache.lucene.util.BytesRef;
import org.eclipse.swt.graphics.ImageData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.ImageThumbTaskConfig;
import iped.engine.data.IPEDMultiSource;
import iped.engine.preview.PreviewConstants;
import iped.engine.preview.PreviewKey;
import iped.engine.preview.PreviewRepositoryManager;
import iped.engine.task.ImageThumbTask;
import iped.engine.task.ThumbTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.video.VideoThumbTask;
import iped.engine.util.Util;
import iped.parsers.util.MetadataUtil;
import iped.properties.ExtraProperties;
import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.image.ArgbImage;
import iped.rcp.core.items.ItemIcons;
import iped.rcp.views.common.SwtImageData;
import iped.utils.HashValue;

/**
 * Thumbnail production for the gallery (task T026, FR-008, research R12):
 * faithful port of the decode pipeline of the legacy {@code GalleryModel}
 * (index THUMB field, view/preview repository, embedded jpeg thumb,
 * subsampled decode, external converter fallback), decoupled from Swing —
 * the output is an SWT {@code ImageData} instead of an {@code ImageIcon}.
 * Since T122 (FR-031) every decode and the resize go through the headless
 * boundary {@link AwtImages}, which hands out {@link ArgbImage} pixels, and
 * {@link SwtImageData} turns them into image data: this class names no AWT
 * type. Instances are driven by the gallery's worker pool, never by the UI
 * thread.
 *
 * <p>
 * Task T189 (inventory GA-08): besides the thumbnail, the decode says what a
 * cell without one shows ({@link GalleryCellState}), as the legacy
 * {@code GalleryValue}: the folder or type icon of an unsupported item, or the
 * error icon when nothing came out of the decode or it failed (an image that
 * came out before the failure stays the thumbnail, {@link #failed}). As in the
 * legacy, an empty THUMB field (the mark the processing leaves when it could
 * not make the thumbnail: "zero size thumb means thumb error",
 * {@code ThumbTask}) and a view image or preview of the case that no reader
 * decodes are the legacy {@code errorImg}: the error icon, with no other
 * attempt.
 */
class GalleryThumbProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(GalleryThumbProvider.class);

    /**
     * Max Sleuthkit connection pool size — same legacy cap to avoid TSK
     * deadlocks when many streams are requested at once.
     */
    static final int MAX_TSK_POOL_SIZE = 20;

    /**
     * The legacy {@code errorImg} (task T189): stands for a thumbnail the
     * processing could not make and for a view image that does not decode;
     * compared by identity, never shown.
     */
    static final ArgbImage FAILED = new ArgbImage(1, 1, new int[1]);

    /**
     * Decode outcome: the display name, the thumbnail ({@code null} without
     * one) and what the cell shows without it (task T189).
     */
    record Thumb(String name, ImageData image, GalleryCellState state) {
    }

    private final IPEDMultiSource source;
    private ImageThumbTask imgThumbTask;
    private int galleryThreads = 1;
    private boolean logRendering = false;

    /** Video thumbs in gallery tiles (legacy {@code useVideoThumbsInGallery}). */
    private volatile boolean useVideoThumbsInGallery = false;

    GalleryThumbProvider(IPEDMultiSource source) {
        this.source = source;
        try {
            imgThumbTask = new ImageThumbTask();
            imgThumbTask.init(ConfigurationManager.get());
            galleryThreads = Math.min(imgThumbTask.getImageThumbConfig().getGalleryThreads(), MAX_TSK_POOL_SIZE);
            logRendering = imgThumbTask.getImageThumbConfig().isLogGalleryRendering();
        } catch (Exception e) {
            LOGGER.warn("Could not init image thumb config, using defaults", e);
        }
    }

    int getGalleryThreads() {
        return galleryThreads;
    }

    int getThumbSize() {
        return imgThumbTask != null ? imgThumbTask.getThumbSize() : ImageThumbTaskConfig.DEFAULT_THUMB_SIZE;
    }

    /** Decodes the thumbnail of an item (worker thread). */
    Thumb decode(IItemId id) {
        ArgbImage image = null;
        InputStream stream = null;
        String name = "";
        boolean unsupported = false;
        ItemIcons.Icon icon = null;
        try {
            int docId = source.getLuceneId(id);
            Document doc = source.getSearcher().doc(docId);
            name = String.valueOf(doc.get(IndexItem.NAME));
            failReadForTests(id);

            if (logRendering) {
                LOGGER.info("Gallery rendering {}", doc.get(IndexItem.PATH));
            }

            String mediaType = doc.get(IndexItem.CONTENTTYPE);

            BytesRef bytesRef = doc.getBinaryValue(IndexItem.THUMB);
            if (bytesRef != null
                    && ((!isSupportedVideo(mediaType) && !isAnimationImage(doc, mediaType))
                            || useVideoThumbsInGallery)) {
                byte[] thumb = bytesRef.bytes;
                // an empty thumbnail: the processing could not make one (legacy errorImg, T189)
                image = thumb.length > 0 ? AwtImages.decode(thumb) : FAILED;
            }

            if (image == null) {
                String hash = doc.get(IndexItem.HASH);
                if (hash != null && !hash.isEmpty()) {
                    image = getViewImage(docId, hash, isSupportedVideo(mediaType) || isAnimationImage(doc, mediaType));
                }

                // T189: the folder icon, or the icon of the type, at the gallery
                // icon size (legacy getFolderIconGallery and getFileIconGallery:
                // the media type, the type, else the file icon, the drive icon of
                // the roots of the table not included)
                if (Boolean.parseBoolean(doc.get(IndexItem.ISDIR))) {
                    unsupported = true;
                    icon = ItemIcons.folder();
                } else if (image == null && !isSupportedImage(mediaType) && !isSupportedVideo(mediaType)) {
                    unsupported = true;
                    icon = ItemIcons.forItem(false, false, mediaType, doc.get(IndexItem.TYPE));
                }

                if (image == null && !unsupported && isSupportedImage(mediaType)) {
                    stream = source.getItemByLuceneID(docId).getBufferedInputStream();
                }

                if (stream != null) {
                    stream.mark(10000000);
                }

                if (image == null && stream != null && imgThumbTask != null
                        && imgThumbTask.getImageThumbConfig().isExtractThumb() && "image/jpeg".equals(mediaType)) {
                    image = AwtImages.exifThumb(closeShield(stream));
                    stream.reset();
                }

                if (image == null && stream != null) {
                    image = AwtImages.subsampled(stream, getThumbSize(), null);
                    stream.reset();
                }

                if (image == null && stream != null) {
                    String sizeStr = doc.get(IndexItem.LENGTH);
                    Long size = sizeStr == null ? null : Long.parseLong(sizeStr);
                    image = AwtImages.external(stream, getThumbSize(), size);
                }
            }

            if (image != null && image != FAILED) {
                // resize only if too large (> 2x the desired thumb size)
                if (image.width() > getThumbSize() * 2 || image.height() > getThumbSize() * 2) {
                    image = AwtImages.resizeIfLarger(image, getThumbSize());
                }
                // a folder with an image keeps its icon in the state, as the
                // legacy value does, and shows the image: the legacy cell paints
                // the image alone when it has one (GalleryCellRenderer.java:179-211)
                return new Thumb(name, SwtImageData.toImageData(image),
                        unsupported ? new GalleryCellState(true, icon, false) : GalleryCellState.THUMBNAIL);
            }
            // nothing came out: the error icon, unless the folder or type icon
            // stands for the item (legacy GalleryModel.java:287-289)
            return new Thumb(name, null, new GalleryCellState(unsupported, icon, icon == null));
        } catch (Throwable e) {
            LOGGER.warn("Error rendering gallery thumb of item {}", id, e);
            return failed(name, image, unsupported, icon);
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException e) {
                    LOGGER.warn("Error closing thumb stream", e);
                }
            }
        }
    }

    /**
     * The outcome of a decode that failed (task T189, legacy
     * {@code GalleryModel.java:304-306,318-320}): the error icon takes the
     * place of the folder or type icon, but an image that came out before the
     * failure is still the thumbnail, because the legacy sets the image of the
     * value after its {@code catch} and its cell paints the image whenever it
     * has one — for instance an image decoded from the content whose stream
     * then cannot be reset, having read past the mark of 10,000,000 bytes. The
     * image is kept as it came out, not resized, as in the legacy.
     *
     * @param name
     *            the name of the item, empty when the failure came first
     * @param cameOut
     *            the image that came out before the failure, {@code null} or
     *            {@link #FAILED} without one
     * @param unsupported
     *            whether the item was found unsupported before the failure
     * @param icon
     *            its folder or type icon, {@code null} without one
     */
    static Thumb failed(String name, ArgbImage cameOut, boolean unsupported, ItemIcons.Icon icon) {
        ImageData image = null;
        if (cameOut != null && cameOut != FAILED) {
            try {
                image = SwtImageData.toImageData(cameOut);
            } catch (RuntimeException | OutOfMemoryError e) {
                LOGGER.debug("Image of a failed gallery decode not kept: {}", e.toString());
            }
        }
        return new Thumb(name, image, new GalleryCellState(unsupported, icon, true));
    }

    /**
     * Test hook (task T189): the item, {@code <source id>:<item id>}, whose
     * read fails in the decode of its thumbnail; {@code null} for none. Only
     * the tests set it, through {@link GalleryPart#setFailReadForTests}; kept
     * here so that the decode never loads the part class (the parity harness
     * decodes in a plain JVM, without the workbench).
     */
    private static volatile String failReadItem;

    /** Sets the item of the test hook ({@link GalleryPart#setFailReadForTests}). */
    static void setFailReadForTests(String item) {
        failReadItem = item;
    }

    /**
     * Test hook (task T189): reading the item the tests named
     * ({@link GalleryPart#setFailReadForTests}, {@code <source id>:<item id>})
     * fails, as a read error of its content does, so a test shows the error
     * icon on a case whose items all read.
     */
    private static void failReadForTests(IItemId id) throws IOException {
        String item = failReadItem;
        if (item != null && item.equals(id.getSourceId() + ":" + id.getId())) { //$NON-NLS-1$
            throw new IOException("Simulated read failure of gallery item " + item + " (test hook)"); //$NON-NLS-1$ //$NON-NLS-2$
        }
    }

    /**
     * Legacy {@code GalleryModel.getViewImage}: thumb/preview from the case;
     * {@link #FAILED} when the file or the preview exists but no reader
     * decodes it (legacy {@code errorImg}, task T189), {@code null} without
     * one.
     */
    private ArgbImage getViewImage(int docId, String hash, boolean isVideo) throws IOException {
        File modulesDir = source.getAtomicSource(docId).getModuleDir();
        File baseFolder;
        String ext;
        if (isVideo) {
            baseFolder = new File(modulesDir, PreviewConstants.VIEW_FOLDER_NAME);
            ext = VideoThumbTask.PREVIEW_EXT;
        } else {
            // for old cases, when image thumbs were not stored in the index
            baseFolder = new File(modulesDir, ImageThumbTask.THUMBS_FOLDER_NAME);
            ext = ThumbTask.THUMB_EXT;
        }

        File hashFile = Util.getFileFromHash(baseFolder, hash, ext);
        if (hashFile.exists()) {
            ArgbImage image = AwtImages.decode(Files.readAllBytes(hashFile.toPath()));
            return image != null ? image : FAILED;
        }
        try {
            PreviewKey key = new PreviewKey(new HashValue(hash).getBytes());
            AtomicReference<ArgbImage> result = new AtomicReference<>();
            PreviewRepositoryManager.get(baseFolder.getParentFile()).consumePreview(key, inputStream -> {
                // a preview that is not an image, such as the HTML preview of a
                // database or a link file, is the legacy errorImg too
                ArgbImage image = AwtImages.decode(inputStream.readAllBytes());
                result.set(image != null ? image : FAILED);
            });
            return result.get();
        } catch (Exception e) {
            LOGGER.warn("Error reading preview of hash {}", hash, e);
            return null;
        }
    }

    void setUseVideoThumbsInGallery(boolean useVideoThumbs) {
        this.useVideoThumbsInGallery = useVideoThumbs;
    }

    private static boolean isSupportedImage(String mediaType) {
        return MetadataUtil.isImageType(mediaType);
    }

    private static boolean isAnimationImage(Document doc, String mediaType) {
        return MetadataUtil.isImageSequence(mediaType) || doc.get(ExtraProperties.ANIMATION_FRAMES_PROP) != null;
    }

    private static boolean isSupportedVideo(String mediaType) {
        return MetadataUtil.isVideoType(mediaType);
    }

    /** commons-io is not exported by the wrapper: minimal close shield. */
    private static InputStream closeShield(InputStream stream) {
        return new FilterInputStream(stream) {
            @Override
            public void close() {
                // shield: the caller resets and reuses the underlying stream
            }
        };
    }
}
