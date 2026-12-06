package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.engine.data.Item;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.task.ImageThumbTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.index.IndexItem.KnnVector;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.rcp.core.filters.ExternalReferences.FaceRecognitionUnavailableException;
import iped.rcp.core.filters.ExternalReferences.FaceRecognitionUnavailableException.Reason;
import iped.rcp.core.filters.ExternalReferences.NoFaceFoundException;
import iped.rcp.core.filters.SimilarityFilters.SimilarFacesFilter;
import iped.rcp.core.i18n.Messages;
import iped.rcp.tests.parity.FaceFixtures;
import iped.rcp.tests.parity.SimilarityImages;
import iped.rcp.tests.parity.SimilarityImages.LegacyImageReference;

/**
 * Task T107 (FR-013, inventory SI-01, SI-02 and VW-12): the references of the
 * similarity searches from an image file outside the case, without a case.
 *
 * <ul>
 * <li>external image: the reference item holds the similarity features and
 * the JPEG thumbnail of the legacy pipeline
 * ({@code SimilarImagesFilterActions.searchSimilarImages(true)}, replicated by
 * {@link SimilarityImages#legacyReference}), byte for byte, for every image
 * format and type that pipeline treats differently, and there is no reference
 * where the legacy shows "Unable to open the selected image";</li>
 * <li>external face: the item handed to the face recognition is the one of the
 * legacy {@code FaceFeatureExtractor} (media type, thumbnail flag, MD5, the
 * file itself as its temporary file), the encodings the script stores become
 * the {@code byte[]} encodings of the engine as the legacy converts them, no
 * face is the legacy error and an unavailable recognition is the warning of
 * the RCP (the encoder is a stub: the Python leg runs in
 * {@code ExternalSimilarityParityTest});</li>
 * <li>the faces an external reference highlights in an item of the case are
 * the match locations of the engine (VW-12);</li>
 * <li>the six catalogs hold the texts of the external searches.</li>
 * </ul>
 */
class ExternalReferencesTest {

    private static final List<String> LOCALES = List.of("", "_pt_BR", "_de_DE", "_es_AR", "_fr_FR", "_it_IT");
    private static final List<String> LEGACY_KEYS = List.of("MenuClass.FindSimilarImages",
            "MenuClass.FindSimilarImages.Current", "MenuClass.FindSimilarImages.External",
            "MenuClass.FindSimilarFaces", "MenuClass.FindSimilarFaces.Current", "MenuClass.FindSimilarFaces.External",
            "ImageSimilarity.ExternalTitle", "ImageSimilarity.Image", "ImageSimilarity.ExternalError",
            "FaceSimilarity.ExternalTitle", "FaceSimilarity.Image", "FaceSimilarity.LoadingFace",
            "FaceSimilarity.ExternalFaceNotFound", "FilterValue.SimilarImage", "FilterValue.SimilarFace",
            "SearchBar.Searching");
    private static final List<String> RCP_KEYS = List.of("RcpFaceSimilarity.PythonUnavailable",
            "RcpFaceSimilarity.ModulesUnavailable", "RcpFaceSimilarity.SeeManual");
    /** Attributes the references set, recorded by the engine in its shared set of extra attributes. */
    private static final List<String> REFERENCE_ATTRIBUTES = List.of(ImageSimilarityTask.IMAGE_FEATURES,
            ImageThumbTask.HAS_THUMB, SimilarFacesSearch.FACE_FEATURES, SimilarFacesSearch.FACE_LOCATIONS);

    @TempDir
    Path temp;

    private Set<String> attributeNames;

    @BeforeEach
    void rememberAttributeNames() {
        attributeNames = FaceFixtures.attributeNames();
    }

    @AfterEach
    void forgetReferenceAttributes() {
        for (String name : REFERENCE_ATTRIBUTES) {
            if (!attributeNames.contains(name)) {
                Item.getAllExtraAttributes().remove(name);
            }
        }
    }

    // ------------------------------------------------------------------
    // SI-01: external image

    @Test
    void theExternalImageReferenceIsTheLegacyOne() throws Exception {
        int images = 0;
        for (Path file : SimilarityImages.writeFormats(temp.resolve("formats"))) {
            LegacyImageReference legacy = SimilarityImages.legacyReference(file.toFile());
            IItem reference = ExternalReferences.similarImage(file);
            String name = file.getFileName().toString();
            if (legacy == null) {
                assertNull(reference, name + ": the legacy shows \"Unable to open the selected image\"");
                continue;
            }
            images++;
            assertNotNull(reference, name + ": the legacy searches with this image");
            assertEquals(name, reference.getName(), "the reference is named after the file");
            assertArrayEquals(legacy.features(),
                    (byte[]) reference.getExtraAttribute(ImageSimilarityTask.IMAGE_FEATURES),
                    name + ": similarity features");
            assertArrayEquals(legacy.thumbnail(), reference.getThumb(), name + ": JPEG thumbnail");
            BufferedImage thumb = ImageIO.read(new ByteArrayInputStream(reference.getThumb()));
            assertNotNull(thumb, name + ": the thumbnail is a JPEG");
            assertEquals(256, Math.max(thumb.getWidth(), thumb.getHeight()), name + ": thumbnail size");
            assertNull(reference.getHash(), "an external image has no hash (no identical score)");
        }
        assertEquals(6, images, "every image of the fixture is readable by the legacy pipeline");
    }

    @Test
    void anExternalImageThatCannotBeReadHasNoReference() throws IOException {
        Path empty = Files.createFile(temp.resolve("empty.png"));
        assertNull(SimilarityImages.legacyReference(empty.toFile()));
        assertNull(ExternalReferences.similarImage(empty));
        Path missing = temp.resolve("missing.jpg");
        assertNull(SimilarityImages.legacyReference(missing.toFile()));
        assertNull(ExternalReferences.similarImage(missing));
    }

    @Test
    void theSimilarImagesSlotIsSetOnlyWithFeatures() throws Exception {
        FilterStateService filters = new FilterStateService(null);
        Path file = SimilarityImages.writeFormats(temp.resolve("formats")).get(0);
        IItem reference = ExternalReferences.similarImage(file);

        assertTrue(SimilarityFilters.setSimilarImages(filters, null, reference));
        assertTrue(filters.hasQueryFilters(), "candidate query leg");
        assertNotNull(filters.getResultSetFilter(FilterStateService.SIMILAR_IMAGES), "score and cut leg");
        assertEquals(Messages.getString("FilterValue.SimilarImage") + " " + reference.getName(),
                filters.getActiveFilters().get(FilterStateService.SIMILAR_IMAGES), "legacy label");

        filters.clearAll();
        Item plain = new Item();
        plain.setName("plain.jpg");
        assertFalse(SimilarityFilters.setSimilarImages(filters, null, plain), "no features, no search");
        assertNull(filters.getResultSetFilter(FilterStateService.SIMILAR_IMAGES));
        assertFalse(filters.hasQueryFilters());
    }

    // ------------------------------------------------------------------
    // SI-02: external face

    @Test
    void theExternalFaceItemIsTheOneOfTheLegacyExtractor() throws Exception {
        Path file = SimilarityImages.writeFormats(temp.resolve("formats")).get(3); // photo.jpg, 1600x1200
        double[] first = face(1);
        double[] second = face(2);
        AtomicReference<IItem> recognized = new AtomicReference<>();

        IItem reference = ExternalReferences.similarFaces(file, (item, canceled) -> {
            recognized.set(item);
            assertFalse(canceled.getAsBoolean());
            // what FaceRecognitionTask.py reads before it runs (legacy FaceFeatureExtractor)
            assertEquals("image/unknown", String.valueOf(item.getMediaType()));
            assertEquals(Boolean.TRUE, item.getExtraAttribute(ImageThumbTask.HAS_THUMB));
            assertEquals(md5Hex(file), item.getHash(), "the hash the script caches the faces by");
            assertEquals(file.toFile().getCanonicalFile(), item.getTempFile().getCanonicalFile(),
                    "the script reads the file itself");
            assertEquals("", item.getIdInDataSource());
            // what the script stores: KnnVectors of doubles and lists of locations
            item.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES,
                    new ArrayList<>(List.of(new KnnVector(first), new KnnVector(second))));
            item.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS,
                    new ArrayList<>(List.of(List.of(1, 2, 3, 4), List.of(5, 6, 7, 8))));
        }, () -> false);

        assertSame(recognized.get(), reference, "the recognized item is the reference");
        assertEquals("photo.jpg", reference.getName());
        assertNotNull(reference.getThumb(), "thumbnail of the face reference");
        BufferedImage thumb = ImageIO.read(new ByteArrayInputStream(reference.getThumb()));
        assertNotNull(thumb, "the thumbnail is a JPEG");
        assertTrue(Math.max(thumb.getWidth(), thumb.getHeight()) <= 2 * ExternalReferences.FACE_THUMB_SIZE,
                "the thumbnail is subsampled to about " + ExternalReferences.FACE_THUMB_SIZE + " pixels: "
                        + thumb.getWidth() + "x" + thumb.getHeight());

        // legacy FaceFeatureExtractor: convFloatArrayToByteArray(convDoubleToFloatArray(...)) per face
        List<?> encodings = assertInstanceOf(List.class,
                reference.getExtraAttribute(SimilarFacesSearch.FACE_FEATURES));
        assertEquals(2, encodings.size());
        assertArrayEquals(legacyEncoding(first), (byte[]) encodings.get(0));
        assertArrayEquals(legacyEncoding(second), (byte[]) encodings.get(1));
        // the engine reads them back as the floats of the script
        float[] read = toFloats((byte[]) encodings.get(0));
        for (int i = 0; i < first.length; i++) {
            assertEquals((float) first[i], read[i], 0f, "dimension " + i);
        }
    }

    @Test
    void anImageWithoutFacesIsTheLegacyError() throws Exception {
        Path file = SimilarityImages.writeFormats(temp.resolve("formats")).get(0);
        NoFaceFoundException none = assertThrows(NoFaceFoundException.class,
                () -> ExternalReferences.similarFaces(file, (item, canceled) -> {
                }, () -> false));
        assertTrue(none.getMessage().contains(file.toString()), none.getMessage());
        assumeLocalization();
        assertEquals(MessageFormat.format(Messages.getString("FaceSimilarity.ExternalFaceNotFound"), new Object[0]),
                none.userMessage());

        // the script stores no encodings when it finds faces it cannot encode
        assertThrows(NoFaceFoundException.class, () -> ExternalReferences.similarFaces(file,
                (item, canceled) -> item.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, List.of()), () -> false));
    }

    @Test
    void anUnavailableRecognitionIsTheWarningOfTheRcp() throws Exception {
        Path file = SimilarityImages.writeFormats(temp.resolve("formats")).get(0);
        for (Reason reason : Reason.values()) {
            FaceRecognitionUnavailableException unavailable = assertThrows(FaceRecognitionUnavailableException.class,
                    () -> ExternalReferences.similarFaces(file, (item, canceled) -> {
                        throw new FaceRecognitionUnavailableException(reason, "test");
                    }, () -> false));
            assertSame(reason, unavailable.reason());
            assumeLocalization();
            String key = reason == Reason.PYTHON ? "RcpFaceSimilarity.PythonUnavailable"
                    : "RcpFaceSimilarity.ModulesUnavailable";
            String message = unavailable.userMessage();
            assertEquals(Messages.getString(key) + "\n\n" + Messages.getString("RcpFaceSimilarity.SeeManual"),
                    message);
            assertFalse(message.contains("!RcpFaceSimilarity"), "raw key: " + message);
            assertTrue(message.contains("https://github.com/sepinf-inc/IPED/wiki/User-Manual#facerecognition"),
                    "the manual of the face recognition setup: " + message);
        }
    }

    @Test
    void aCanceledRecognitionPropagates() throws Exception {
        Path file = SimilarityImages.writeFormats(temp.resolve("formats")).get(0);
        assertThrows(CancellationException.class, () -> ExternalReferences.similarFaces(file, (item, canceled) -> {
            throw new CancellationException("canceled");
        }, () -> true));
    }

    @Test
    void anExternalFileThatCannotBeReadFailsBeforeTheRecognition() {
        Path missing = temp.resolve("missing.jpg");
        assertThrows(IOException.class, () -> ExternalReferences.similarFaces(missing, (item, canceled) -> {
            throw new AssertionError("no recognition without the file");
        }, () -> false));
    }

    @Test
    void theConversionKeepsOnlyTheVectorsOfTheScript() {
        double[] face = face(3);
        assertEquals(List.of(), ExternalReferences.faceEncodings(null));
        assertEquals(List.of(), ExternalReferences.faceEncodings("not a list"));
        List<byte[]> encodings = ExternalReferences.faceEncodings(List.of("text", new KnnVector(face)));
        assertEquals(1, encodings.size());
        assertArrayEquals(legacyEncoding(face), encodings.get(0));
    }

    // ------------------------------------------------------------------
    // VW-12: the faces of an external reference in an item of the case

    @Test
    void anExternalFaceReferenceHighlightsTheMatchingFaces() throws Exception {
        Path file = SimilarityImages.writeFormats(temp.resolve("formats")).get(0);
        byte[] face0 = FaceFixtures.encoding(0, 0);
        byte[] face1 = FaceFixtures.encoding(1, 0);
        // the script's doubles of the faces 0 and 1 of the fixtures
        List<KnnVector> faces = List.of(new KnnVector(toDoubles(face0)), new KnnVector(toDoubles(face1)));
        IItem reference = ExternalReferences.similarFaces(file,
                (item, canceled) -> item.setExtraAttribute(SimilarFacesSearch.FACE_FEATURES, faces), () -> false);
        IItem match = FaceFixtures.match();

        List<String> engine = SimilarFacesSearch.getMatchLocations(reference, match);
        assertEquals(List.of(FaceFixtures.LOCATIONS.get(0), FaceFixtures.LOCATIONS.get(2)), engine,
                "the first and the third face of the match are those of the external file");
        assertEquals(engine, SimilarityFilters.similarFaceLocations(reference, match));

        // while the slot holds the external reference, the viewers highlight with it
        FilterStateService filters = new FilterStateService(null);
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(reference, null),
                "external");
        assertSame(reference, SimilarityFilters.similarFacesReference(filters));
        filters.clear(FilterStateService.SIMILAR_FACES);
        assertNull(SimilarityFilters.similarFacesReference(filters));
    }

    // ------------------------------------------------------------------
    // Catalogs

    @Test
    void theCatalogsHoldTheTextsOfTheExternalSearches() throws IOException {
        Path dir = findLocalizationDir();
        assumeTrue(dir != null, "localization folder not found from " + System.getProperty("user.dir"));
        for (String locale : LOCALES) {
            Properties catalog = load(dir.resolve(Messages.DESKTOP_BUNDLE + locale + ".properties"));
            for (String key : concat(LEGACY_KEYS, RCP_KEYS)) {
                String value = catalog.getProperty(key);
                assertNotNull(value, "missing in " + Messages.DESKTOP_BUNDLE + locale + ": " + key);
                assertFalse(value.isBlank(), Messages.DESKTOP_BUNDLE + locale + ": " + key + " is blank");
            }
            for (String key : RCP_KEYS) {
                // plain lookups: one apostrophe, never the MessageFormat escape of the legacy texts
                assertFalse(catalog.getProperty(key).contains("''"),
                        Messages.DESKTOP_BUNDLE + locale + ": " + key + " is escaped for MessageFormat");
            }
        }
        // the French text of the error keeps its single apostrophe once formatted
        Properties french = load(dir.resolve(Messages.DESKTOP_BUNDLE + "_fr_FR.properties"));
        assertEquals("Impossible d'ouvrir le fichier image sélectionné.",
                MessageFormat.format(french.getProperty("ImageSimilarity.ExternalError"), new Object[0]));
    }

    // ------------------------------------------------------------------
    // helpers

    /** The face {@code seed} as the doubles of the face recognition script (128 dimensions). */
    private static double[] face(int seed) {
        double[] face = new double[FaceFixtures.DIMENSIONS];
        for (int i = 0; i < face.length; i++) {
            face[i] = Math.cos(seed * 17 + i) * 0.25 + 0.001 * seed;
        }
        return face;
    }

    /** The conversion of the legacy {@code FaceFeatureExtractor} ({@code SimilarFacesFilterActions}). */
    private static byte[] legacyEncoding(double[] face) {
        return IndexItem.convFloatArrayToByteArray(IndexItem.convDoubleToFloatArray(face));
    }

    private static float[] toFloats(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        float[] floats = new float[bytes.length / Float.BYTES];
        for (int i = 0; i < floats.length; i++) {
            floats[i] = buffer.getFloat();
        }
        return floats;
    }

    private static double[] toDoubles(byte[] encoding) {
        float[] floats = toFloats(encoding);
        double[] doubles = new double[floats.length];
        for (int i = 0; i < floats.length; i++) {
            doubles[i] = floats[i];
        }
        return doubles;
    }

    /** Lowercase hex MD5, computed independently of the production code. */
    private static String md5Hex(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("MD5");
        try (InputStream in = Files.newInputStream(file)) {
            digest.update(in.readAllBytes());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static List<String> concat(List<String> first, List<String> second) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private static void assumeLocalization() {
        assumeTrue(findLocalizationDir() != null, "localization folder not found");
    }

    private static Properties load(Path file) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        return properties;
    }

    /** Walks up from the working directory to the source tree (same as the dev-mode resolver). */
    private static Path findLocalizationDir() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            Path dir = base.resolve("iped-app/resources/localization");
            if (Files.isDirectory(dir)) {
                return dir;
            }
            base = base.getParent();
        }
        return null;
    }
}
