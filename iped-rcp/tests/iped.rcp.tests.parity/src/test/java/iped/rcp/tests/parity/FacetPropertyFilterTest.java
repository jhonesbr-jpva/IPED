package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;

/**
 * Property filter of the metadata facet panel (task T176, parity inventory
 * MD-08) on synthetic fields, without a case: the legacy
 * {@code MetadataPanel.updateProps()} lists the properties of the group whose
 * label contains the typed text, both in lower case, the text taken as typed
 * (not trimmed, unlike the name filter of the columns dialog), and then
 * chooses the property counted last when it lists it, else the first one, or
 * none before the first count. The comparison with the legacy panel itself,
 * on the case copy, is {@code FacetPanelParityTest}; the panel,
 * {@code FacetPanelTest} (SWTBot).
 */
class FacetPropertyFilterTest {

    private static final List<String> FIELDS = List.of("t176Alpha", "t176beta", "T176GAMMA:x", "other");

    @Test
    void theFilterKeepsTheLabelsContainingTheTextIgnoringCase() {
        Group other = group(FieldGroups.OTHER_GROUP);
        assertEquals(List.of("t176Alpha"), other.facetLabels("ALPHA"));
        assertEquals(List.of("t176Alpha", "t176beta", "T176GAMMA:x"), other.facetLabels("t176"),
                "every match, in the order the panel lists the group");
        assertEquals(List.of("T176GAMMA:x"), other.facetLabels("a:X"));
        assertEquals(List.of(), other.facetLabels("t176delta"), "no match");
        assertEquals(List.of(), other.facetLabels(" alpha"), "not trimmed");
        assertEquals(List.of(), other.facetLabels("alpha "), "not trimmed");
    }

    @Test
    void anEmptyFilterKeepsEveryProperty() {
        Group other = group(FieldGroups.OTHER_GROUP);
        assertEquals(4, other.facetLabels().size());
        assertEquals(other.facetLabels(), other.facetLabels(""));
        assertEquals(other.facetLabels(), other.facetLabels(null));
    }

    @Test
    void thePropertiesThePanelNeverListsStayOut() {
        // the All group has the bookmark column, which the panel does not list
        Group all = group(FieldGroups.ALL_GROUP);
        String bookmark = FieldGroups.labelOf(FieldGroups.BOOKMARK);
        assertTrue(all.displayOrder().contains(FieldGroups.BOOKMARK));
        assertFalse(all.facetLabels().contains(bookmark));
        assertFalse(all.facetLabels(bookmark).contains(bookmark));
        assertFalse(all.facetLabels(bookmark.toUpperCase()).contains(bookmark));
    }

    @Test
    void theChosenPropertyIsTheCountedOneWhenListedElseTheFirst() {
        List<String> labels = List.of("t176Alpha", "t176beta");
        assertEquals(-1, FieldGroups.chosenFacetIndex(labels, null), "none before the first count");
        assertEquals(1, FieldGroups.chosenFacetIndex(labels, "t176beta"));
        assertEquals(0, FieldGroups.chosenFacetIndex(labels, "T176GAMMA:x"), "the first when not listed");
        assertEquals(-1, FieldGroups.chosenFacetIndex(List.of(), "t176beta"), "none when nothing is listed");
        Group other = group(FieldGroups.OTHER_GROUP);
        assertEquals(other.facetLabels("beta").indexOf("t176beta"),
                FieldGroups.chosenFacetIndex(other.facetLabels("beta"), "t176beta"));
    }

    private static Group group(String key) {
        for (Group group : FieldGroups.group(FIELDS, List.of())) {
            if (key.equals(group.key())) {
                return group;
            }
        }
        throw new AssertionError("no group " + key);
    }
}
