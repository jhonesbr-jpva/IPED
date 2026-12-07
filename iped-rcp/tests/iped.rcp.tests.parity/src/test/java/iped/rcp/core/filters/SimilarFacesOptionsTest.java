package iped.rcp.core.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import iped.data.IItem;
import iped.engine.search.SimilarFacesSearch;
import iped.rcp.core.filters.SimilarityFilters.FaceOptions;
import iped.rcp.tests.parity.FaceFixtures;

/**
 * Task T174 (inventory SI-05): the options of the similar faces search
 * ({@link FaceOptions}) go to the statics of the engine through its public
 * setters, as the OK of the legacy {@code SimilarFacesOptionsDialog} sends
 * them ({@code SimilarFacesFilterActions.java:172-175}), and the score and
 * the mode are remembered for the next dialog of the process, 50 and OR before
 * the first search, as the statics of the legacy
 * {@code SimilarFacesFilterActions} ({@code :62-63}, read by reflection). The
 * chosen faces and score decide the faces that match, which the viewers
 * highlight ({@link SimilarityFilters#similarFaceLocations}). No case: the
 * effect of the mode on the scores is the guarded leg of
 * {@code ExternalSimilarityParityTest}. The statics are process-wide: each
 * test puts them back as they were.
 */
class SimilarFacesOptionsTest {

    private static final String LEGACY_ACTIONS = "iped.app.ui.SimilarFacesFilterActions";

    private Set<String> attributeNames;
    private FaceOptions optionsBefore;
    private Object distanceBefore;
    private Object modeBefore;
    private Object facesBefore;

    @BeforeEach
    void rememberTheStatics() throws ReflectiveOperationException {
        attributeNames = FaceFixtures.attributeNames();
        optionsBefore = SimilarityFilters.faceOptions();
        distanceBefore = engineStatic("minDistSquared");
        modeBefore = engineStatic("mode");
        facesBefore = engineStatic("selectedIdxs");
    }

    @AfterEach
    void restoreTheStatics() throws ReflectiveOperationException {
        SimilarityFilters.applyFaceOptions(optionsBefore);
        setEngineStatic("minDistSquared", distanceBefore);
        setEngineStatic("mode", modeBefore);
        setEngineStatic("selectedIdxs", facesBefore);
        FaceFixtures.forgetNewFaceAttributes(attributeNames);
    }

    @Test
    void theFirstDialogOpensWithTheLegacyDefaults() throws ReflectiveOperationException {
        SimilarityFilters.resetFaceOptions();
        FaceOptions first = SimilarityFilters.faceOptions();
        assertEquals(legacyStatic("minScore"), first.minScore(), "score of the first dialog");
        assertEquals(legacyStatic("mode"), first.mode(), "mode of the first dialog");
        assertEquals(Set.of(), first.faces());
        // the engine as a new process has it: the default distance 0.5, OR, every face
        assertEquals(0.5f * 0.5f, engineStatic("minDistSquared"));
        assertEquals(0, engineStatic("mode"));
        assertNull(engineStatic("selectedIdxs"));
        assertEquals(50, SimilarFacesSearch.getMinScore());
    }

    @Test
    void theOptionsGoToTheEngineAndTheScoreAndTheModeAreRemembered() throws ReflectiveOperationException {
        SimilarityFilters.resetFaceOptions();
        SimilarityFilters.applyFaceOptions(new FaceOptions(65, FaceOptions.AND, Set.of(2, 0)));

        // what the legacy setters store for the choice (SimilarFacesSearch.java:57-67)
        float distance = 1 - ((float) 65 / 100);
        assertEquals(distance * distance, engineStatic("minDistSquared"));
        assertEquals(1, engineStatic("mode"));
        assertEquals(Set.of(0, 2), engineStatic("selectedIdxs"));

        // the next dialog: the score and the mode of the last search, every face
        assertEquals(new FaceOptions(65, FaceOptions.AND, Set.of()), SimilarityFilters.faceOptions());

        SimilarityFilters.applyFaceOptions(new FaceOptions(5, FaceOptions.OR, Set.of()));
        assertEquals(new FaceOptions(5, FaceOptions.OR, null), SimilarityFilters.faceOptions());
        assertEquals(0, engineStatic("mode"));
        assertEquals(Set.of(), engineStatic("selectedIdxs"));
    }

    @Test
    void theScoreIsClampedAndTheModeChecked() {
        // the legacy clamps the spinner value: Math.max(1, Math.min(100, resMinScore))
        assertEquals(1, new FaceOptions(0, FaceOptions.OR, null).minScore());
        assertEquals(1, new FaceOptions(-40, FaceOptions.OR, null).minScore());
        assertEquals(100, new FaceOptions(101, FaceOptions.AND, null).minScore());
        assertEquals(Set.of(), new FaceOptions(50, FaceOptions.OR, null).faces());
        assertEquals(List.of(0, 1, 3), List.copyOf(new FaceOptions(50, FaceOptions.OR, Set.of(3, 0, 1)).faces()),
                "the faces in ascending order");
        assertThrows(IllegalArgumentException.class, () -> new FaceOptions(50, 2, null));
        assertThrows(UnsupportedOperationException.class,
                () -> new FaceOptions(50, FaceOptions.OR, Set.of(1)).faces().add(2));
    }

    @Test
    void theChosenFacesAndScoreDecideTheFacesThatMatch() {
        // the reference has faces 0 and 1; the first and the third face of the match are them,
        // at the squared distances 0.0128 (score 88.7) and 0.0512 (score 77.4)
        IItem reference = FaceFixtures.reference();
        IItem match = FaceFixtures.match();
        String first = FaceFixtures.LOCATIONS.get(0);
        String third = FaceFixtures.LOCATIONS.get(2);

        SimilarityFilters.applyFaceOptions(new FaceOptions(50, FaceOptions.OR, Set.of()));
        assertEquals(List.of(first, third), SimilarityFilters.similarFaceLocations(reference, match), "every face");
        SimilarityFilters.applyFaceOptions(new FaceOptions(50, FaceOptions.OR, Set.of(0, 1)));
        assertEquals(List.of(first, third), SimilarityFilters.similarFaceLocations(reference, match), "both faces");
        SimilarityFilters.applyFaceOptions(new FaceOptions(50, FaceOptions.AND, Set.of(0)));
        assertEquals(List.of(first), SimilarityFilters.similarFaceLocations(reference, match), "face 0 only");
        SimilarityFilters.applyFaceOptions(new FaceOptions(50, FaceOptions.OR, Set.of(1)));
        assertEquals(List.of(third), SimilarityFilters.similarFaceLocations(reference, match), "face 1 only");
        SimilarityFilters.applyFaceOptions(new FaceOptions(80, FaceOptions.OR, Set.of()));
        assertEquals(List.of(first), SimilarityFilters.similarFaceLocations(reference, match), "score 80");
        SimilarityFilters.applyFaceOptions(new FaceOptions(99, FaceOptions.OR, Set.of()));
        assertEquals(List.of(), SimilarityFilters.similarFaceLocations(reference, match), "score 99");

        // the same as the engine with the legacy setters
        SimilarFacesSearch.setMinScore(80);
        SimilarFacesSearch.setMode(0);
        SimilarFacesSearch.setSelectedIdxs(null);
        assertEquals(List.of(first), SimilarFacesSearch.getMatchLocations(reference, match));
    }

    private static Object engineStatic(String name) throws ReflectiveOperationException {
        Field field = SimilarFacesSearch.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    private static void setEngineStatic(String name, Object value) throws ReflectiveOperationException {
        Field field = SimilarFacesSearch.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private static Object legacyStatic(String name) throws ReflectiveOperationException {
        Field field = Class.forName(LEGACY_ACTIONS).getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }
}
