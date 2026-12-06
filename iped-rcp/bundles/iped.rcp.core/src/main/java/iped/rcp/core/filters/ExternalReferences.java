package iped.rcp.core.filters;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.apache.tika.mime.MediaType;
import org.apache.tika.parser.ParseContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.engine.data.Item;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.task.ImageThumbTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.index.IndexItem.KnnVector;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.parsers.standard.StandardParser;
import iped.parsers.util.IgnoreContentHandler;
import iped.rcp.core.awt.AwtImages;
import iped.rcp.core.awt.AwtImages.SimilarImageReference;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.image.ArgbImage;
import iped.utils.FileInputStreamFactory;

/**
 * References of the similarity searches from an image file outside the case
 * (task T107, FR-013, inventory SI-01 and SI-02): the item that the
 * "External image..." and "External face..." menu items of the legacy UI build
 * ({@code SimilarImagesFilterActions.searchSimilarImages(true)},
 * {@code SimilarFacesFilterActions.searchSimilarFaces(true)}), searched by the
 * same engine filters as an item of the case ({@link SimilarityFilters}).
 *
 * <p>
 * The reference items are not in the case: no source, no id. Like the legacy
 * ones, setting their attributes records the attribute names in the set of
 * extra attributes of the engine ({@code Item.getAllExtraAttributes}).
 *
 * <p>
 * Every method reads the file and blocks: call them from Jobs, never from the
 * UI thread.
 */
public final class ExternalReferences {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExternalReferences.class);

    /** Larger side of the thumbnail of a face reference ({@code SimilarFacesFilterActions}). */
    static final int FACE_THUMB_SIZE = 100;

    private ExternalReferences() {
    }

    /**
     * The reference of a similar images search from an image file: an item
     * named after the file with the JPEG thumbnail and the similarity features
     * of the image ({@link AwtImages#similarImageReference}).
     *
     * @return the reference, or null when the file cannot be decoded as an
     *         image
     */
    public static IItem similarImage(Path file) {
        SimilarImageReference reference = AwtImages.similarImageReference(file);
        if (reference == null) {
            return null;
        }
        Item item = new Item();
        item.setName(fileName(file));
        item.setThumb(reference.thumbnail());
        item.setExtraAttribute(ImageSimilarityTask.IMAGE_FEATURES, reference.features());
        return item;
    }

    /**
     * The reference of a similar faces search from an image file: an item over
     * the file, with the metadata the image parser reads from it (the TIFF
     * orientation the face recognition turns the image by), a thumbnail, the
     * MD5 of the file and the encodings of the faces that {@code encoder}
     * finds, stored as the engine reads them (one {@code byte[]} of 128
     * big-endian floats per face).
     *
     * @param encoder
     *            the face recognition ({@link PythonFaceEncoder})
     * @param canceled
     *            polled while the face recognition runs
     * @throws FaceRecognitionUnavailableException
     *             when the face recognition cannot run (Python or its modules
     *             missing)
     * @throws NoFaceFoundException
     *             when the face recognition finds no face in the file
     * @throws java.util.concurrent.CancellationException
     *             when {@code canceled} turned true
     * @throws IOException
     *             when the file cannot be read
     * @throws Exception
     *             when the face recognition fails otherwise
     */
    public static IItem similarFaces(Path file, FaceEncoder encoder, BooleanSupplier canceled) throws Exception {
        Item item = new Item();
        item.setName(fileName(file));
        item.setIdInDataSource("");
        item.setInputStreamFactory(new FileInputStreamFactory(file));
        parseMetadata(file, item);
        item.setThumb(faceThumbnail(file));

        // what FaceRecognitionTask.py looks at before reading the image (legacy FaceFeatureExtractor)
        item.setMediaType(MediaType.image("unknown"));
        item.setExtraAttribute(ImageThumbTask.HAS_THUMB, true);
        item.setHash(md5Hex(file));

        encoder.encode(item, canceled);
        List<byte[]> encodings = faceEncodings(item.getExtraAttribute(SimilarFacesSearch.FACE_FEATURES));
        if (encodings.isEmpty()) {
            throw new NoFaceFoundException(file);
        }
        item.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, encodings);
        return item;
    }

    /**
     * The face encodings that {@code FaceRecognitionTask.py} stores (a list of
     * {@code KnnVector} of doubles) as the engine stores and searches them:
     * one {@code byte[]} of big-endian floats per face
     * ({@code IndexItem.convDoubleToFloatArray} and
     * {@code convFloatArrayToByteArray}, as the legacy
     * {@code FaceFeatureExtractor} converts them).
     *
     * @return the encodings, empty when there is none
     */
    static List<byte[]> faceEncodings(Object faces) {
        List<byte[]> encodings = new ArrayList<>();
        if (faces instanceof Collection<?> collection) {
            for (Object face : collection) {
                if (face instanceof KnnVector vector) {
                    encodings.add(
                            IndexItem.convFloatArrayToByteArray(IndexItem.convDoubleToFloatArray(vector.getArray())));
                }
            }
        }
        return encodings;
    }

    /**
     * Reads the metadata of the file into the item with the parser of the
     * engine, in this process (legacy: the auto parser of the UI, with the
     * fork parser off): it holds the TIFF orientation that the face
     * recognition applies and the dimensions by which it skips small images.
     * Best effort, as in the legacy UI.
     */
    private static void parseMetadata(Path file, Item item) {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            StandardParser parser = new StandardParser();
            parser.setForkParserAllowed(false);
            parser.parse(in, new IgnoreContentHandler(), item.getMetadata(), new ParseContext());
        } catch (Exception | LinkageError e) {
            LOGGER.warn("Could not read the metadata of the external face image {}: {}", file, e.toString());
        }
    }

    /** JPEG of the image subsampled to about {@value #FACE_THUMB_SIZE} pixels, or null. */
    private static byte[] faceThumbnail(Path file) {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            ArgbImage image = AwtImages.subsampled(in, FACE_THUMB_SIZE, null);
            return image == null ? null : AwtImages.toJpeg(image);
        } catch (IOException e) {
            LOGGER.debug("No thumbnail of the external face image {}: {}", file, e.toString());
            return null;
        }
    }

    /** Lowercase hex MD5 of the file content (legacy {@code DigestUtils.md5Hex}). */
    static String md5Hex(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 is not available", e);
        }
        try (InputStream in = new DigestInputStream(new BufferedInputStream(Files.newInputStream(file)), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String fileName(Path file) {
        Path name = file.getFileName();
        return name == null ? file.toString() : name.toString();
    }

    /**
     * The face recognition run over a reference item that is not in the case.
     */
    @FunctionalInterface
    public interface FaceEncoder {

        /**
         * Detects the faces of the image of {@code item} and stores them as
         * {@code FaceRecognitionTask.py} does: their encodings in
         * {@code face_encodings} (a list of {@code KnnVector}) and their
         * locations in {@code face_locations}; nothing when there is no face.
         *
         * @param canceled
         *            polled while waiting for the recognition
         * @throws FaceRecognitionUnavailableException
         *             when the face recognition cannot run
         * @throws java.util.concurrent.CancellationException
         *             when {@code canceled} turned true
         */
        void encode(IItem item, BooleanSupplier canceled) throws Exception;
    }

    /**
     * The face recognition cannot run in this installation: the search from an
     * external face degrades to a warning (task T107).
     */
    public static final class FaceRecognitionUnavailableException extends Exception {

        private static final long serialVersionUID = 1L;

        /** Why the face recognition cannot run. */
        public enum Reason {
            /**
             * The Python of IPED or the script of the face recognition could not
             * be loaded: no installation root, no JEP, or a script error.
             */
            PYTHON,
            /**
             * The script loaded but disabled itself: the modules
             * face_recognition, opencv-python or numpy (older than 2) are
             * missing or unusable.
             */
            MODULES
        }

        private final Reason reason;

        public FaceRecognitionUnavailableException(Reason reason, String message) {
            this(reason, message, null);
        }

        public FaceRecognitionUnavailableException(Reason reason, String message, Throwable cause) {
            super(message, cause);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }

        /**
         * The localized warning shown instead of the search: why the face
         * recognition is not available and where its setup is described.
         */
        public String userMessage() {
            String key = reason == Reason.PYTHON ? "RcpFaceSimilarity.PythonUnavailable"
                    : "RcpFaceSimilarity.ModulesUnavailable";
            return Messages.getString(key) + "\n\n" + Messages.getString("RcpFaceSimilarity.SeeManual");
        }
    }

    /**
     * The face recognition found no face in the external file (legacy
     * "Face not found in external file!").
     */
    public static final class NoFaceFoundException extends Exception {

        private static final long serialVersionUID = 1L;

        public NoFaceFoundException(Path file) {
            super("No face found in " + file);
        }

        /** The localized message of the legacy UI. */
        public String userMessage() {
            // legacy key, escaped for MessageFormat like every legacy text
            return Messages.getString("FaceSimilarity.ExternalFaceNotFound", new Object[0]);
        }
    }
}
