package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.data.IItem;
import iped.engine.search.SimilarFacesSearch;
import iped.rcp.core.filters.SimilarityFilters.SimilarFacesFilter;
import iped.rcp.tests.parity.FaceFixtures;

/**
 * Task T094 (inventory VW-12): the similar faces filter keeps its reference
 * item for the viewers — the legacy {@code App.similarFacesRefItem}, set by
 * {@code SimilarFacesFilterActions} and cleared by its {@code clear} — and the
 * faces the viewers highlight are the locations of the engine
 * ({@code SimilarFacesSearch.getMatchLocations}, legacy
 * {@code FileProcessor.java:178-183}). No case: synthetic items with face
 * encodings and locations ({@link FaceFixtures}).
 */
class SimilarFacesReferenceTest {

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
    void theFilterSlotHoldsTheReferenceUntilItIsCleared() {
        FilterStateService filters = new FilterStateService(null);
        AtomicInteger changes = new AtomicInteger();
        filters.addChangeListener(changes::incrementAndGet);
        IItem first = FaceFixtures.reference();
        IItem second = FaceFixtures.match();

        assertNull(SimilarityFilters.similarFacesReference(filters), "no filter, no reference");
        assertNull(SimilarityFilters.similarFacesReference(null), "no filter service, no reference");

        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(first, null), "first");
        assertSame(first, SimilarityFilters.similarFacesReference(filters));
        assertSame(first, assertInstanceOf(SimilarFacesFilter.class,
                filters.getResultSetFilter(FilterStateService.SIMILAR_FACES)).reference());

        // a new search replaces the reference (legacy searchSimilarFaces sets it again)
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(second, null), "second");
        assertSame(second, SimilarityFilters.similarFacesReference(filters));

        // the other slots do not matter
        filters.setResultSetFilter(FilterStateService.DUPLICATES, SimilarityFilters.duplicates(null), "duplicates");
        assertSame(second, SimilarityFilters.similarFacesReference(filters));
        assertNull(filters.getResultSetFilter("absent"));

        // clearing the slot, or every filter, drops it (legacy clear: similarFacesRefItem = null)
        filters.clear(FilterStateService.SIMILAR_FACES);
        assertNull(SimilarityFilters.similarFacesReference(filters));
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, new SimilarFacesFilter(first, null), "first");
        assertSame(first, SimilarityFilters.similarFacesReference(filters));
        filters.clearAll();
        assertNull(SimilarityFilters.similarFacesReference(filters));

        // another kind of filter in the slot is no reference
        filters.setResultSetFilter(FilterStateService.SIMILAR_FACES, SimilarityFilters.duplicates(null), "other");
        assertNull(SimilarityFilters.similarFacesReference(filters));

        // every change reached the listeners (the viewer coordinator is one)
        assertEquals(7, changes.get(), "filter change notifications");
    }

    @Test
    void theHighlightedFacesAreTheMatchLocationsOfTheEngine() {
        IItem reference = FaceFixtures.reference();
        IItem match = FaceFixtures.match();

        List<String> engine = SimilarFacesSearch.getMatchLocations(reference, match);
        assertEquals(List.of(FaceFixtures.LOCATIONS.get(0), FaceFixtures.LOCATIONS.get(2)), engine,
                "fixture: the first and the third face are those of the reference");
        assertEquals(engine, SimilarityFilters.similarFaceLocations(reference, match));

        // the reference against itself: no locations, nothing to highlight on either side
        assertEquals(Collections.singletonList(null), SimilarFacesSearch.getMatchLocations(reference, reference));
        assertEquals(List.of(), SimilarityFilters.similarFaceLocations(reference, reference));
    }

    @Test
    void itemsWithoutComparableFacesHighlightNothing() {
        IItem reference = FaceFixtures.reference();
        IItem match = FaceFixtures.match();

        // no face locations: the legacy turned the missing location into a
        // highlight term that matched nothing
        IItem plain = FaceFixtures.item("plain.jpg", null, null);
        assertEquals(Collections.singletonList(null), SimilarFacesSearch.getMatchLocations(reference, plain));
        assertEquals(List.of(), SimilarityFilters.similarFaceLocations(reference, plain));

        // no reference (filter cleared) or no item
        assertEquals(List.of(), SimilarityFilters.similarFaceLocations(null, match));
        assertEquals(List.of(), SimilarityFilters.similarFaceLocations(reference, null));

        // one location that is not a list: the engine passes it on without comparing
        IItem single = FaceFixtures.item("single.jpg", FaceFixtures.encoding(7, 0), "[1, 2, 3, 4]");
        assertEquals(SimilarFacesSearch.getMatchLocations(reference, single),
                SimilarityFilters.similarFaceLocations(reference, single));

        // locations without encodings: the engine cannot compare them
        IItem broken = FaceFixtures.item("broken.jpg", null, FaceFixtures.LOCATIONS);
        assertEquals(List.of(), SimilarityFilters.similarFaceLocations(reference, broken));
    }
}
