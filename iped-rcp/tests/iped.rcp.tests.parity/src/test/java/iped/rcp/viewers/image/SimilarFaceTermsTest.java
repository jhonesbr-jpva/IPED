package iped.rcp.viewers.image;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.data.IItem;
import iped.engine.search.SimilarFacesSearch;
import iped.rcp.tests.parity.FaceFixtures;
import iped.viewers.ImageViewer;

/**
 * Task T094 (inventory VW-12): the highlight terms that the viewer pipeline
 * adds for a similar faces search ({@link FaceOverlay#similarFaceTerms}) are
 * the ones the legacy {@code FileProcessor} handed to the image viewer
 * ({@code FileProcessor.java:178-183}: each location of
 * {@code SimilarFacesSearch.getMatchLocations} prefixed with
 * {@code ImageViewer.HIGHLIGHT_LOCATION}), and the overlay of the SWT image
 * viewer turns them into the rectangles of the matching faces only. No case:
 * synthetic items with face encodings and locations ({@link FaceFixtures}).
 */
class SimilarFaceTermsTest {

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
    void theTermsAreTheLegacyHighlightsOfTheMatchingFaces() {
        // the literal of the legacy prefix (ImageViewer.java:78), without initializing the Swing class
        assertEquals(ImageViewer.class.getName() + "HighlightLocation:", FaceOverlay.HIGHLIGHT_LOCATION);

        IItem reference = FaceFixtures.reference();
        IItem match = FaceFixtures.match();
        Set<String> legacy = new HashSet<>();
        for (String location : SimilarFacesSearch.getMatchLocations(reference, match)) {
            legacy.add(FaceOverlay.HIGHLIGHT_LOCATION + location);
        }
        List<String> terms = FaceOverlay.similarFaceTerms(reference, match);
        assertEquals(legacy, new HashSet<>(terms));
        assertEquals(2, terms.size(), "two of the three faces match the reference");

        // the overlay draws exactly those faces, grown by the stroke as the legacy did
        List<FaceOverlay.Box> boxes = FaceOverlay.boxes(terms, 1.0, 2, FaceOverlay.SIMILAR_FACE, true);
        assertEquals(List.of(new FaceOverlay.Box(3, 8, 62, 72, FaceOverlay.SIMILAR_FACE),
                new FaceOverlay.Box(188, 198, 262, 272, FaceOverlay.SIMILAR_FACE)), boxes);

        // without a similar faces filter there is nothing to add
        assertEquals(List.of(), FaceOverlay.similarFaceTerms(null, match));
    }
}
