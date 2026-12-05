package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;

/**
 * Name filter of the columns dialog (task T162, parity inventory TB-12) on
 * synthetic fields, without a case: the legacy
 * {@code ColumnsManagerUI.updatePanelList()} keeps the fields whose label
 * contains the typed text, trimmed, ignoring case. The dialog itself is
 * {@code ColumnsDialogTest} (SWTBot).
 */
class ColumnNameFilterTest {

    private static final List<String> FIELDS = List.of("t162Alpha", "t162beta", "T162GAMMA:x", "other");

    @Test
    void theFilterKeepsTheFieldsWhoseLabelContainsTheTextIgnoringCase() {
        Group other = otherGroup();
        assertEquals(List.of("t162Alpha"), other.displayOrder(" ALPHA "), "trimmed, ignoring case");
        assertEquals(List.of("t162Alpha", "t162beta", "T162GAMMA:x"), other.displayOrder("t162"),
                "every match, in the order the dialog lists the group");
        assertEquals(List.of("T162GAMMA:x"), other.displayOrder("a:X"));
        assertEquals(List.of(), other.displayOrder("t162delta"), "no match");
    }

    @Test
    void anEmptyFilterKeepsEveryField() {
        Group other = otherGroup();
        assertEquals(other.displayOrder(), other.displayOrder(""));
        assertEquals(other.displayOrder(), other.displayOrder("   "));
        assertEquals(other.displayOrder(), other.displayOrder(null));
    }

    @Test
    void theMatchIsOnTheLabelOfTheField() {
        // the score and bookmark columns are listed by their localized headers
        String bookmarkLabel = FieldGroups.labelOf(FieldGroups.BOOKMARK);
        assertTrue(FieldGroups.matchesNameFilter(FieldGroups.BOOKMARK, bookmarkLabel.toUpperCase()));
        assertFalse(FieldGroups.matchesNameFilter(FieldGroups.BOOKMARK, FieldGroups.BOOKMARK + "-no-such-label"));
        assertTrue(FieldGroups.matchesNameFilter("anything", ""));
    }

    private static Group otherGroup() {
        for (Group group : FieldGroups.group(FIELDS, List.of())) {
            if (FieldGroups.OTHER_GROUP.equals(group.key())) {
                return group;
            }
        }
        throw new AssertionError("no Other group");
    }
}
