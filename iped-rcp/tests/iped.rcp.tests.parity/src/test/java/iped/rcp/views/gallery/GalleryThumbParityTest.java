package iped.rcp.views.gallery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.apache.lucene.document.Document;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.util.BytesRef;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.PaletteData;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.config.ConfigurationManager;
import iped.engine.data.IPEDMultiSource;
import iped.engine.preview.PreviewConstants;
import iped.engine.preview.PreviewKey;
import iped.engine.preview.PreviewRepositoryManager;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.task.ImageThumbTask;
import iped.engine.task.ThumbTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.video.VideoThumbTask;
import iped.engine.util.Util;
import iped.parsers.util.MetadataUtil;
import iped.properties.ExtraProperties;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.utils.ExternalImageConverter;
import iped.utils.HashValue;
import iped.utils.ImageUtil;
import iped.viewers.util.ImageMetadataUtil;

/**
 * Gallery thumbnails through the headless boundary (task T122, FR-008/FR-031,
 * inventory GA-01): for a sample of 50 items of the reference case that have a
 * thumbnail (images, and videos through their preview), the
 * {@link GalleryThumbProvider} output (decoding by {@code AwtImages}, pixels as
 * {@code ArgbImage}, image data by {@code SwtImageData}) shows the same pixels
 * as the pre-T122 pipeline, kept below as it was ({@code BufferedImage},
 * {@code ImageIO}, {@code ImageMetadataUtil}, {@code ImageUtil} and the
 * {@code Graphics2D} conversion of {@code SwtImages}). Opaque pixels must be
 * equal; translucent ones equal on screen (equal alpha and premultiplied
 * color: the old conversion drew with SrcOver onto a transparent image).
 *
 * <p>
 * Requires {@code -Dcase.dir=<disposable copy of the reference case>}; the
 * case is only read.
 */
class GalleryThumbParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(GalleryThumbParityTest.class);

    private static final int SAMPLE = 50;
    /** At most this many videos in the sample, the rest images. */
    private static final int MAX_VIDEOS = 10;
    /** Items probed across the listing before a sequential scan. */
    private static final int SPREAD_PROBES = 4000;

    @Test
    void thumbnailsMatchThePreBoundaryPipeline() throws Exception {
        String caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping reference case test");

        ICaseSessionManager manager = new CaseSessionService();
        CaseSession session = manager.open(List.of(Path.of(caseDir)));
        try {
            IPEDMultiSource source = session.getSource();
            GalleryThumbProvider provider = new GalleryThumbProvider(source);
            LegacyPipeline legacy = new LegacyPipeline(source, provider.getThumbSize());
            MultiSearchResult all = new IPEDSearcher(source, new MatchAllDocsQuery()).multiSearch();
            int total = all.getLength();
            assertTrue(total > 0, "the case lists no item");

            Tally tally = new Tally();
            for (int probe = 0; probe < SPREAD_PROBES && tally.compared < SAMPLE; probe++) {
                compareIfSampled(source, provider, legacy, all.getItem((int) ((long) probe * total / SPREAD_PROBES)),
                        tally);
            }
            for (int i = 0; i < total && tally.compared < SAMPLE; i++) {
                compareIfSampled(source, provider, legacy, all.getItem(i), tally);
            }
            LOGGER.info("T122 gallery parity: {} thumbnails compared ({} videos), {} identical, {} equal on screen;"
                    + " {} sampled items without thumbnail on both paths; thumb size {}", tally.compared,
                    tally.videos, tally.identical, tally.compared - tally.identical, tally.bothEmpty,
                    provider.getThumbSize());
            assertEquals(SAMPLE, tally.compared, "the case must have " + SAMPLE + " items with a thumbnail");
        } finally {
            manager.close();
        }
    }

    private static final class Tally {
        int compared;
        int videos;
        int identical;
        int bothEmpty;
        final java.util.Set<IItemId> seen = new java.util.HashSet<>();
    }

    private static void compareIfSampled(IPEDMultiSource source, GalleryThumbProvider provider, LegacyPipeline legacy,
            IItemId id, Tally tally) throws IOException {
        if (!tally.seen.add(id)) {
            return;
        }
        Document doc = source.getSearcher().doc(source.getLuceneId(id));
        String mediaType = doc.get(IndexItem.CONTENTTYPE);
        boolean video = MetadataUtil.isVideoType(mediaType);
        if (!MetadataUtil.isImageType(mediaType) && !video) {
            return;
        }
        if (video && tally.videos >= MAX_VIDEOS) {
            return;
        }
        GalleryThumbProvider.Thumb expected = legacy.decode(id);
        GalleryThumbProvider.Thumb actual = provider.decode(id);
        String label = id + " " + doc.get(IndexItem.PATH) + " (" + mediaType + ")";
        assertEquals(expected.name(), actual.name(), label);
        assertEquals(expected.unsupported(), actual.unsupported(), label);
        if (expected.image() == null) {
            assertNull(actual.image(), label + ": no thumbnail on the old path");
            tally.bothEmpty++;
            return;
        }
        assertNotNull(actual.image(), label + ": thumbnail lost");
        ImageData before = expected.image();
        ImageData after = actual.image();
        assertEquals(before.width, after.width, label);
        assertEquals(before.height, after.height, label);
        boolean identical = true;
        for (int y = 0; y < before.height; y++) {
            for (int x = 0; x < before.width; x++) {
                int old = argb(before, x, y);
                int now = argb(after, x, y);
                if (old != now) {
                    identical = false;
                    int px = x;
                    int py = y;
                    assertTrue(sameOnScreen(old, now), () -> label + " pixel " + px + "," + py + ": old "
                            + Integer.toHexString(old) + ", boundary " + Integer.toHexString(now));
                }
            }
        }
        tally.compared++;
        if (video) {
            tally.videos++;
        }
        if (identical) {
            tally.identical++;
        }
    }

    private static int argb(ImageData data, int x, int y) {
        return data.getAlpha(x, y) << 24 | (data.getPixel(x, y) & 0xFFFFFF);
    }

    private static int mul8(int alpha, int value) {
        return (alpha * value + 127) / 255;
    }

    private static boolean sameOnScreen(int expected, int actual) {
        int alpha = expected >>> 24;
        if (alpha != actual >>> 24) {
            return false;
        }
        for (int shift = 0; shift <= 16; shift += 8) {
            if (mul8(alpha, (expected >> shift) & 0xFF) != mul8(alpha, (actual >> shift) & 0xFF)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The gallery decode pipeline as it was before T122 ({@code GalleryThumbProvider}
     * at {@code 3a05cca2b} and its {@code SwtImages.toImageData}), the reference of
     * the comparison.
     */
    private static final class LegacyPipeline {

        private final IPEDMultiSource source;
        private final int thumbSize;
        private final boolean extractThumb;
        private ExternalImageConverter externalImageConverter;

        LegacyPipeline(IPEDMultiSource source, int thumbSize) throws Exception {
            this.source = source;
            this.thumbSize = thumbSize;
            ImageThumbTask task = new ImageThumbTask();
            task.init(ConfigurationManager.get());
            this.extractThumb = task.getImageThumbConfig().isExtractThumb();
        }

        GalleryThumbProvider.Thumb decode(IItemId id) {
            BufferedImage image = null;
            InputStream stream = null;
            String name = "";
            boolean unsupported = false;
            try {
                int docId = source.getLuceneId(id);
                Document doc = source.getSearcher().doc(docId);
                name = String.valueOf(doc.get(IndexItem.NAME));
                String mediaType = doc.get(IndexItem.CONTENTTYPE);
                BytesRef bytesRef = doc.getBinaryValue(IndexItem.THUMB);
                if (bytesRef != null && !isSupportedVideo(mediaType) && !isAnimationImage(doc, mediaType)) {
                    byte[] thumb = bytesRef.bytes;
                    if (thumb.length > 0) {
                        image = ImageIO.read(new ByteArrayInputStream(thumb));
                    }
                }
                if (image == null) {
                    String hash = doc.get(IndexItem.HASH);
                    if (hash != null && !hash.isEmpty()) {
                        image = getViewImage(docId, hash, isSupportedVideo(mediaType) || isAnimationImage(doc, mediaType));
                    }
                    if (Boolean.parseBoolean(doc.get(IndexItem.ISDIR))) {
                        unsupported = true;
                    } else if (image == null && !MetadataUtil.isImageType(mediaType) && !isSupportedVideo(mediaType)) {
                        unsupported = true;
                    }
                    if (image == null && !unsupported && MetadataUtil.isImageType(mediaType)) {
                        stream = source.getItemByLuceneID(docId).getBufferedInputStream();
                    }
                    if (stream != null) {
                        stream.mark(10000000);
                    }
                    if (image == null && stream != null && extractThumb && "image/jpeg".equals(mediaType)) {
                        image = ImageMetadataUtil.getThumb(new FilterInputStream(stream) {
                            @Override
                            public void close() {
                            }
                        });
                        stream.reset();
                    }
                    if (image == null && stream != null) {
                        image = ImageUtil.getSubSampledImage(stream, thumbSize);
                        stream.reset();
                    }
                    if (image == null && stream != null) {
                        String sizeStr = doc.get(IndexItem.LENGTH);
                        Long size = sizeStr == null ? null : Long.parseLong(sizeStr);
                        image = externalConverter().getImage(stream, thumbSize, false, size);
                    }
                }
                if (image != null) {
                    if (image.getWidth() > thumbSize * 2 || image.getHeight() > thumbSize * 2) {
                        image = ImageUtil.resizeImage(image, thumbSize, thumbSize);
                    }
                    return new GalleryThumbProvider.Thumb(name, toImageData(image), false);
                }
            } catch (Throwable e) {
                LOGGER.warn("Old pipeline failed on item {}", id, e);
            } finally {
                if (stream != null) {
                    try {
                        stream.close();
                    } catch (IOException e) {
                        LOGGER.warn("Error closing thumb stream", e);
                    }
                }
            }
            return new GalleryThumbProvider.Thumb(name, null, unsupported);
        }

        private BufferedImage getViewImage(int docId, String hash, boolean isVideo) throws IOException {
            File modulesDir = source.getAtomicSource(docId).getModuleDir();
            File baseFolder;
            String ext;
            if (isVideo) {
                baseFolder = new File(modulesDir, PreviewConstants.VIEW_FOLDER_NAME);
                ext = VideoThumbTask.PREVIEW_EXT;
            } else {
                baseFolder = new File(modulesDir, ImageThumbTask.THUMBS_FOLDER_NAME);
                ext = ThumbTask.THUMB_EXT;
            }
            File hashFile = Util.getFileFromHash(baseFolder, hash, ext);
            if (hashFile.exists()) {
                return ImageIO.read(hashFile);
            }
            try {
                PreviewKey key = new PreviewKey(new HashValue(hash).getBytes());
                AtomicReference<BufferedImage> result = new AtomicReference<>();
                PreviewRepositoryManager.get(baseFolder.getParentFile()).consumePreview(key, inputStream -> {
                    result.set(ImageIO.read(inputStream));
                });
                return result.get();
            } catch (Exception e) {
                LOGGER.warn("Error reading preview of hash {}", hash, e);
                return null;
            }
        }

        private synchronized ExternalImageConverter externalConverter() {
            if (externalImageConverter == null) {
                externalImageConverter = new ExternalImageConverter();
            }
            return externalImageConverter;
        }

        private static boolean isAnimationImage(Document doc, String mediaType) {
            return MetadataUtil.isImageSequence(mediaType) || doc.get(ExtraProperties.ANIMATION_FRAMES_PROP) != null;
        }

        private static boolean isSupportedVideo(String mediaType) {
            return MetadataUtil.isVideoType(mediaType);
        }

        /** {@code SwtImages.toImageData} before T122: through {@code Graphics2D} into INT_ARGB. */
        private static ImageData toImageData(BufferedImage image) {
            BufferedImage argb;
            if (image.getType() == BufferedImage.TYPE_INT_ARGB) {
                argb = image;
            } else {
                argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = argb.createGraphics();
                try {
                    graphics.drawImage(image, 0, 0, null);
                } finally {
                    graphics.dispose();
                }
            }
            int width = argb.getWidth();
            int height = argb.getHeight();
            int[] pixels = ((DataBufferInt) argb.getRaster().getDataBuffer()).getData();
            PaletteData palette = new PaletteData(0x00FF0000, 0x0000FF00, 0x000000FF);
            ImageData data = new ImageData(width, height, 32, palette);
            for (int y = 0; y < height; y++) {
                data.setPixels(0, y, width, pixels, y * width);
            }
            byte[] alpha = new byte[width * height];
            for (int i = 0; i < alpha.length; i++) {
                alpha[i] = (byte) ((pixels[i] >> 24) & 0xFF);
            }
            data.alphaData = alpha;
            return data;
        }
    }
}
