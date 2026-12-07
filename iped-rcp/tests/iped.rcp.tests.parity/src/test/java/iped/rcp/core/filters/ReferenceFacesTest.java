package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import org.apache.tika.mime.MediaType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.data.Item;
import iped.engine.search.SimilarFacesSearch;
import iped.rcp.core.awt.LegacyFaceDialog;
import iped.rcp.core.image.ImageSize;
import iped.rcp.tests.parity.FaceFixtures;
import iped.utils.FileInputStreamFactory;

/**
 * Task T174 (inventory SI-05): the image and the faces of the reference that
 * the similar faces options dialog shows ({@link ReferenceFaces}) are those
 * of the legacy {@code SimilarFacesOptionsDialog}: the rectangles of its
 * {@code toRectList} and {@code getZoom} (called by reflection) and the image
 * of its chain — view file, item, orientation, nothing — copied in
 * {@link LegacyFaceDialog}, over generated pictures. No case and no display;
 * the preview leg is the guarded one of {@code ExternalSimilarityParityTest},
 * on a case with {@code face_encodings}.
 */
class ReferenceFacesTest {

    private static final int WIDTH = 320;
    private static final int HEIGHT = 240;

    @TempDir
    Path dir;

    private Set<String> attributeNames;

    @BeforeEach
    void rememberAttributeNames() {
        attributeNames = FaceFixtures.attributeNames();
    }

    @AfterEach
    void forgetFaceAttributes() {
        FaceFixtures.forgetNewFaceAttributes(attributeNames);
    }

    @Test
    void theFacesAreThoseOfTheLegacyToRectList() throws Exception {
        List<Object> cases = List.of(
                // texts of the index, several faces and one face
                FaceFixtures.LOCATIONS, "[10, 60, 70, 5]",
                // lists of numbers of the face recognition (JEP gives longs)
                List.of(List.of(30L, 100L, 110L, 20L), List.of(130L, 300L, 220L, 220L)),
                // sides out of the image are clamped; values of other types are skipped
                List.of("[-5, 400, 300, -3]", 42, List.of(1, 2, 3, 4), List.of(0.5, 9.9, 7.2, 1.1)),
                List.of());
        for (Object locations : cases) {
            for (double zoom : new double[] { 1, 0.5, 1.7, 0.123 }) {
                List<ReferenceFaces.Face> faces = ReferenceFaces.faces(locations, zoom, WIDTH, HEIGHT);
                List<Rectangle2D> legacy = LegacyFaceDialog.toRectList(locations, zoom, WIDTH, HEIGHT);
                String what = locations + " at zoom " + zoom;
                assertEquals(legacy.size(), faces.size(), what);
                for (int i = 0; i < faces.size(); i++) {
                    assertEquals(legacy.get(i).getX(), faces.get(i).x(), what + ", x of face " + i);
                    assertEquals(legacy.get(i).getY(), faces.get(i).y(), what + ", y of face " + i);
                    assertEquals(legacy.get(i).getWidth(), faces.get(i).width(), what + ", width of face " + i);
                    assertEquals(legacy.get(i).getHeight(), faces.get(i).height(), what + ", height of face " + i);
                }
            }
        }
        // a value that is neither a list nor a text: no face on both sides
        assertEquals(List.of(), ReferenceFaces.faces(7, 1, WIDTH, HEIGHT));
        assertEquals(List.of(), LegacyFaceDialog.toRectList(7, 1, WIDTH, HEIGHT));
    }

    @Test
    void theZoomIsThatOfTheLegacy() throws Exception {
        int[][] cases = { { 640, 480, 320, 240 }, { 480, 640, 240, 320 }, { 2000, 1500, 1000, 750 },
                { 300, 200, 300, 200 }, { 0, 0, 10, 10 }, { 7, 3, 1024, 439 } };
        for (int[] c : cases) {
            double legacy = LegacyFaceDialog.getZoom(new Dimension(c[0], c[1]),
                    new BufferedImage(c[2], c[3], BufferedImage.TYPE_INT_RGB));
            assertEquals(legacy, ReferenceFaces.zoom(new ImageSize(c[0], c[1]), c[2], c[3]),
                    () -> "zoom of " + c[0] + "x" + c[1] + " shown as " + c[2] + "x" + c[3]);
        }
    }

    @Test
    void unreadableLocationsGiveNoFaceWhereTheLegacyFailed() throws Exception {
        for (Object locations : List.of(List.of("[1, 2, 3]"), List.of("[1,2,3,4]"), List.of(List.of(1L, 2L)),
                List.of(List.of("1", "2", "3", "4")), "")) {
            InvocationTargetException legacy = assertThrows(InvocationTargetException.class,
                    () -> LegacyFaceDialog.toRectList(locations, 1, WIDTH, HEIGHT), () -> "legacy over " + locations);
            assertInstanceOf(RuntimeException.class, legacy.getCause());
            assertThrows(RuntimeException.class, () -> ReferenceFaces.faces(locations, 1, WIDTH, HEIGHT));
        }
        // the reference: its image, without faces
        Item item = item(writeImage("broken.png", 640, 480, "png"), MediaType.image("png"));
        item.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, List.of("[10, 60, 70, 5]", "[1, 2, 3]"));
        ReferenceFaces faces = ReferenceFaces.of(item);
        assertNotNull(faces.image(), "the image of the reference");
        assertEquals(List.of(), faces.faces(), "unreadable locations give no face");
    }

    @Test
    void theImageAndTheFacesAreThoseOfTheLegacyChain() throws Exception {
        List<String> locations = List.of("[30, 100, 110, 20]", "[30, 200, 110, 120]", "[130, 300, 220, 220]");

        // the item itself, as decoded, and subsampled when larger than 1024 pixels
        Item png = item(writeImage("faces.png", 640, 480, "png"), MediaType.image("png"));
        png.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, locations);
        assertSameAsLegacy(png, "PNG item", 640, 480, 3);

        Item large = item(writeImage("large.jpg", 2400, 1800, "jpg"), MediaType.image("jpeg"));
        large.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS,
                List.of(List.of(300L, 1000L, 1100L, 200L), List.of(900L, 2600L, 2000L, 1500L)));
        // subsampled by a whole factor of 2 (ImageUtil.getSamplingFactor): 1200x900, the faces at half size
        assertSameAsLegacy(large, "large JPEG item", 1200, 900, 2);

        // the view file of the processing first: its image and its dimensions
        Item viewed = item(writeText("content.bin"), MediaType.image("heic"));
        viewed.setViewFile(writeImage("view.jpg", 800, 600, "jpg").toFile());
        viewed.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, "[100, 500, 400, 200]");
        assertSameAsLegacy(viewed, "item with a view file", 800, 600, 1);

        // the TIFF orientation of the metadata turns the image of the item, not the dimensions that
        // bound the faces (a legacy quirk the RCP keeps: the face reaches past the turned image)
        Item turned = item(writeImage("turned.jpg", 400, 300, "jpg"), MediaType.image("jpeg"));
        turned.getMetadata().set(ReferenceFaces.ORIENTATION, "6");
        turned.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, List.of("[10, 390, 290, 10]"));
        assertSameAsLegacy(turned, "item turned by orientation 6", 300, 400, 1);

        // no locations: the image alone
        Item plain = item(writeImage("plain.png", 200, 100, "png"), MediaType.image("png"));
        assertSameAsLegacy(plain, "item without faces", 200, 100, 0);

        // nothing decodes the item (the external converter is off in the test JVM)
        Item text = item(writeText("notimage.png"), MediaType.image("png"));
        text.setExtraAttribute(SimilarFacesSearch.FACE_LOCATIONS, locations);
        ReferenceFaces none = ReferenceFaces.of(text);
        assertNull(none.image(), "no image of a text file");
        assertEquals(List.of(), none.faces());
        LegacyFaceDialog.compare(LegacyFaceDialog.read(text), none, "text file");
    }

    private static void assertSameAsLegacy(Item item, String what, int width, int height, int faces)
            throws Exception {
        ReferenceFaces rcp = ReferenceFaces.of(item);
        LegacyFaceDialog.compare(LegacyFaceDialog.read(item), rcp, what);
        assertNotNull(rcp.image(), what + ": image");
        assertEquals(width, rcp.image().width(), what + ": width");
        assertEquals(height, rcp.image().height(), what + ": height");
        assertEquals(faces, rcp.faces().size(), what + ": faces");
    }

    /** An item over a file, as the external reference builds it. */
    private static Item item(Path file, MediaType mediaType) {
        Item item = new Item();
        item.setName(file.getFileName().toString());
        item.setIdInDataSource("");
        item.setInputStreamFactory(new FileInputStreamFactory(file));
        item.setMediaType(mediaType);
        return item;
    }

    /** A picture of gradients and a grid, so that a turn or a crop shows in the pixels. */
    private Path writeImage(String name, int width, int height, String format) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int grid = (x / 37 + y / 23) % 2 == 0 ? 0x30 : 0xC0;
                image.setRGB(x, y, (x * 255 / width) << 16 | (y * 255 / height) << 8 | grid);
            }
        }
        Path file = dir.resolve(name);
        assertTrue(ImageIO.write(image, format, file.toFile()), "no writer for " + format);
        return file;
    }

    private Path writeText(String name) throws IOException {
        return Files.writeString(dir.resolve(name), "not an image\n", StandardCharsets.UTF_8);
    }
}
