package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IItem;
import iped.engine.data.Item;
import iped.engine.data.ItemId;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.task.ImageThumbTask;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.rcp.core.filters.SimilarityFilters.SimilarFacesFilter;
import iped.rcp.tests.parity.FaceFixtures;
import iped.rcp.tests.parity.UiLocale;

/**
 * Task T199 (inventory SI-06): the reference that the control of an active
 * similar images or similar faces filter shows, read back from the slot of
 * the filter ({@link SimilarityFilters#similarityReference}), without a case.
 *
 * <ul>
 * <li>the slot gives the reference item and its id in the case, none for an
 * image file outside it, for the filter of each kind of search; nothing for an
 * empty or cleared slot, another kind of filter or another slot, and a new
 * search replaces the reference (legacy {@code setCurrentItem} on each
 * search);</li>
 * <li>an item of the case found again by its id after a near-live reload is
 * the same reference (task T196), an external file only the very same
 * one;</li>
 * <li>the tips are those of the legacy panels ({@code SimilarImagesFilterPanel},
 * {@code SimilarFacesFilterPanel}), run here as the oracle, as plain text:
 * for both kinds of filter and of reference, in English, Brazilian Portuguese
 * and French (whose legacy text is escaped for {@code MessageFormat}).</li>
 * </ul>
 */
class SimilarityReferenceTest {

    private static final String LEGACY_IMAGES_PANEL = "iped.app.ui.SimilarImagesFilterPanel";
    private static final String LEGACY_FACES_PANEL = "iped.app.ui.SimilarFacesFilterPanel";

    /** Attributes the external image reference sets, recorded by the engine in its shared set. */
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
    // the reference of the slot

    @Test
    void theSlotGivesTheReferenceOfItsSearch() throws Exception {
        FilterStateService filters = new FilterStateService(null);
        IItem caseImage = item("case.jpg");
        IItem caseFace = item("face.jpg");
        IItem externalFace = item("external-face.png");
        ItemId imageId = new ItemId(0, 42);
        ItemId faceId = new ItemId(1, 7);

        assertNull(SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_IMAGES), "no filter");
        assertNull(SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_FACES), "no filter");
        assertNull(SimilarityFilters.similarityReference(null, FilterStateService.SIMILAR_IMAGES),
                "no filter service");

        // the similar images of an item of the case
        filters.setResultSetFilter(FilterStateService.SIMILAR_IMAGES,
                SimilarityFilters.similarImagesRescore(null, caseImage, imageId), "images");
        SimilarityReference images = SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_IMAGES);
        assertNotNull(images);
        assertEquals(FilterStateService.SIMILAR_IMAGES, images.slot());
        assertSame(caseImage, images.item());
        assertEquals(imageId, images.id());
        assertFalse(images.external(), "an item of the case");
        assertEquals("case.jpg", images.name());
        assertArrayEquals(caseImage.getThumb(), images.thumbnail());

        // the similar faces of an item of the case, then of an external face
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(caseFace, faceId, null),
                "faces");
        SimilarityReference faces = SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_FACES);
        assertSame(caseFace, faces.item());
        assertEquals(faceId, faces.id());
        assertFalse(faces.external());
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(externalFace, null),
                "faces");
        faces = SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_FACES);
        assertSame(externalFace, faces.item(), "a new search replaces the reference");
        assertNull(faces.id());
        assertTrue(faces.external(), "an image file outside the case");
        assertSame(caseImage,
                SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_IMAGES).item(),
                "each slot its own reference");

        // the external similar images search through the real setter: both legs, the reference without id
        IItem external = ExternalReferences.similarImage(gradientPicture(temp.resolve("external.png")));
        assertNotNull(external, "the reference of the external image");
        assertTrue(SimilarityFilters.setSimilarImages(filters, null, external));
        images = SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_IMAGES);
        assertSame(external, images.item());
        assertTrue(images.external());
        assertEquals("external.png", images.name());
        assertNotNull(images.thumbnail(), "the JPEG of the external search");

        // another kind of filter in the slot, another slot: no reference
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, SimilarityFilters.duplicates(null), "other");
        assertNull(SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_FACES));
        filters.setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(null), "duplicates");
        assertNull(SimilarityFilters.similarityReference(filters, FilterStateService.DUPLICATES));
        assertNull(SimilarityFilters.similarityReference(filters, FilterStateService.BOOKMARKS));

        // cleared, one slot or all of them: no reference
        filters.clear(FilterStateService.SIMILAR_IMAGES);
        assertNull(SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_IMAGES));
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(caseFace, faceId, null),
                "faces");
        assertNotNull(SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_FACES));
        filters.clearAll();
        assertNull(SimilarityFilters.similarityReference(filters, FilterStateService.SIMILAR_FACES));

        assertThrows(IllegalArgumentException.class,
                () -> new SimilarityReference(FilterStateService.DUPLICATES, caseImage, null));
        assertThrows(NullPointerException.class,
                () -> new SimilarityReference(FilterStateService.SIMILAR_IMAGES, null, null));
    }

    @Test
    void theSameItemOfTheCaseIsTheSameReference() {
        IItem first = item("a.jpg");
        IItem again = item("a.jpg");
        SimilarityReference reference = new SimilarityReference(FilterStateService.SIMILAR_IMAGES, first,
                new ItemId(0, 5));

        // the item found again by its id in the source of a near-live reload (T196)
        assertTrue(reference.sameAs(
                new SimilarityReference(FilterStateService.SIMILAR_IMAGES, again, new ItemId(0, 5))));
        assertFalse(reference.sameAs(
                new SimilarityReference(FilterStateService.SIMILAR_IMAGES, first, new ItemId(0, 6))), "another id");
        assertFalse(reference.sameAs(
                new SimilarityReference(FilterStateService.SIMILAR_IMAGES, first, new ItemId(1, 5))),
                "another case of a multicase");
        assertFalse(reference.sameAs(new SimilarityReference(FilterStateService.SIMILAR_FACES, first,
                new ItemId(0, 5))), "another slot");
        assertFalse(reference.sameAs(new SimilarityReference(FilterStateService.SIMILAR_IMAGES, first, null)),
                "an external reference");
        assertFalse(reference.sameAs(null));

        // an external file: only the very reference of its search
        SimilarityReference external = new SimilarityReference(FilterStateService.SIMILAR_IMAGES, first, null);
        assertTrue(external.sameAs(new SimilarityReference(FilterStateService.SIMILAR_IMAGES, first, null)));
        assertFalse(external.sameAs(new SimilarityReference(FilterStateService.SIMILAR_IMAGES, again, null)),
                "another search of a file of the same name");
    }

    // ------------------------------------------------------------------
    // the tips of the legacy panels

    @Test
    void theTipsAreThoseOfTheLegacyPanels() throws Throwable {
        IItem item = item("Ref <1> & co.jpg");
        for (Locale locale : List.of(Locale.ENGLISH, Locale.forLanguageTag("pt-BR"),
                Locale.forLanguageTag("fr-FR"))) {
            UiLocale.run(locale, () -> {
                iped.app.ui.Messages.resetLocale();
                try {
                    for (boolean external : new boolean[] { false, true }) {
                        assertTips(FilterStateService.SIMILAR_IMAGES, LEGACY_IMAGES_PANEL, item, external);
                        assertTips(FilterStateService.SIMILAR_FACES, LEGACY_FACES_PANEL, item, external);
                    }
                } finally {
                    iped.app.ui.Messages.resetLocale();
                }
            });
        }
        // the French remove tip of the images, escaped for MessageFormat in the catalog, keeps one apostrophe
        UiLocale.run(Locale.forLanguageTag("fr-FR"), () -> assertEquals("Suppression du filtre d'images identiques",
                new SimilarityReference(FilterStateService.SIMILAR_IMAGES, item, null).removeTip()));
    }

    /**
     * Checks the tips of the reference of {@code slot} against those of the
     * legacy panel {@code panelClass} with the same item.
     */
    private static void assertTips(String slot, String panelClass, IItem item, boolean external)
            throws Exception {
        SimilarityReference reference = new SimilarityReference(slot, item, external ? null : new ItemId(0, 1));
        Object panel = Class.forName(panelClass).getDeclaredConstructor().newInstance();
        panel.getClass().getMethod("setCurrentItem", IItem.class, boolean.class).invoke(panel, item, external);
        String legacyReference = (String) legacyMethod(panel, "getDefaultToolTip").invoke(panel);
        String legacyRemove = (String) legacyMethod(panel, "getRemoveToolTip").invoke(panel);
        assertTrue(legacyReference.contains("<b>" + item.getName() + "</b>"),
                "the legacy tip shows the name in bold: " + legacyReference);
        assertEquals(plainText(legacyReference), reference.referenceTip(),
                slot + (external ? " external" : " of the case") + ": the tip over the reference");
        assertEquals(legacyRemove, reference.removeTip(), slot + ": the tip over the x");
        assertFalse(reference.referenceTip().contains("!"), "raw key: " + reference.referenceTip());
    }

    /** The protected method {@code name} of the legacy panel, declared by its class or a superclass. */
    private static Method legacyMethod(Object panel, String name) throws NoSuchMethodException {
        for (Class<?> type = panel.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Method method = type.getDeclaredMethod(name);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException e) {
                // declared higher up
            }
        }
        throw new NoSuchMethodException(name);
    }

    /**
     * The text of the HTML tip of the legacy panel
     * ({@code <HTML>title<br>reference: <b>name</b></HTML>}): the line break
     * as a new line, without the tags (inventory divergence DV-113).
     */
    private static String plainText(String html) {
        String start = "<HTML>";
        String end = "</HTML>";
        assertTrue(html.startsWith(start) && html.endsWith(end), "a legacy HTML tip: " + html);
        String body = html.substring(start.length(), html.length() - end.length());
        int bold = body.lastIndexOf("<b>");
        // the name inside the bold tags stays as it is, with any '<' or '&' of its own
        String head = body.substring(0, bold).replace("<br>", "\n");
        String name = body.substring(bold + "<b>".length(), body.length() - "</b>".length());
        return head + name;
    }

    // ------------------------------------------------------------------
    // helpers

    /** An item named {@code name} with a PNG thumbnail, as the legacy panel needs one to show the name. */
    private static IItem item(String name) {
        Item item = new Item();
        item.setName(name);
        item.setThumb(png(64, 48, Color.BLUE));
        return item;
    }

    /** A PNG of {@code width} x {@code height} in one color. */
    static byte[] png(int width, int height, Color color) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(color);
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", bytes);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    /** A picture of gradients of 320 x 240 written to {@code file}, an external image of the searches. */
    private static Path gradientPicture(Path file) throws IOException {
        BufferedImage image = new BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, (x * 255 / image.getWidth()) << 16 | (y * 255 / image.getHeight()) << 8 | 0x60);
            }
        }
        ImageIO.write(image, "png", file.toFile());
        return file;
    }
}
