package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.NavigableSet;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import iped.engine.task.index.IndexItem;
import iped.localization.LocalizedProperties;
import iped.properties.ExtraProperties;
import iped.rcp.core.metadata.AutoManagedColumns;
import iped.rcp.core.metadata.FieldGroups;

/**
 * Rule of the columns managed automatically after a search (task T162,
 * parity inventory TB-13) on synthetic fields, without a case: the reading of
 * the legacy {@code ColumnsManagerUI.updateDinamicCols()} that
 * {@link AutoManagedColumns#arrange} ports (legacy view indexes minus the two
 * fixed columns of the legacy table). The sample of a real result is
 * {@link AutoManagedColumnsCaseTest}; the table itself, {@code ColumnsDialogTest}
 * (SWTBot).
 */
class AutoManagedColumnsTest {

    private static final int PINNED = AutoManagedColumns.DEFAULT_PINNED_COLUMNS;

    @Test
    void theColumnsChangeOnlyAfterAResultThatIsNeitherTheWholeCaseNorEmpty() {
        assertTrue(AutoManagedColumns.appliesTo(10, 100));
        assertFalse(AutoManagedColumns.appliesTo(100, 100), "a result with every item keeps the columns");
        assertFalse(AutoManagedColumns.appliesTo(0, 100), "an empty result keeps the columns");
        assertEquals(8, PINNED, "legacy firstColsToPin (10) without the two fixed columns of the legacy table");
    }

    @Test
    void unusedColumnsAreHiddenExceptThePinnedOnesAndTheSize() {
        List<String> visible = fields("p", 1, 8);
        visible.add("x1");
        visible.add(IndexItem.LENGTH);
        visible.add("x2");
        // the sample uses none of them
        assertEquals(join(fields("p", 1, 8), List.of(IndexItem.LENGTH)),
                AutoManagedColumns.arrange(visible, used(), PINNED));
    }

    @Test
    void usedFieldsThatAreNotShownAreAppendedInTheOrderOfTheSample() {
        List<String> visible = fields("p", 1, 8);
        visible.add("kept");
        NavigableSet<String> used = used("zeta", "alpha", "kept", "Beta");
        // a set that ignores case and accents, in collator order
        assertEquals(join(fields("p", 1, 8), List.of("kept", "alpha", "Beta", "zeta")),
                AutoManagedColumns.arrange(visible, used, PINNED));
        assertTrue(used.contains("KEPT"), "the sample ignores case, as the legacy Collator.PRIMARY set");
    }

    @Test
    void newMessageAndCommunicationColumnsGoRightAfterThePinnedOnesFollowedByTheNewUfedOnes() {
        List<String> visible = fields("p", 1, 8);
        visible.add("x1");
        visible.add("x2");
        String from = ExtraProperties.MESSAGE_PREFIX + "From";
        String to = ExtraProperties.COMMUNICATION_PREFIX + "To";
        String ufed = ExtraProperties.UFED_META_PREFIX + "id";
        NavigableSet<String> used = used("x1", "zeta", ufed, from, to);
        used.addAll(fields("p", 1, 8));
        // x2 hidden; Communication:To, Message-From, ufed:id and zeta appended, then moved
        assertEquals(join(fields("p", 1, 8), List.of(to, from, ufed, "x1", "zeta")),
                AutoManagedColumns.arrange(visible, used, PINNED));
    }

    @Test
    void shownMessageColumnsMoveBeforeTheNewOnes() {
        String subject = ExtraProperties.MESSAGE_PREFIX + "Subject";
        String from = ExtraProperties.MESSAGE_PREFIX + "From";
        List<String> visible = fields("p", 1, 8);
        visible.add("x1");
        visible.add(subject);
        NavigableSet<String> used = used("x1", subject, from);
        used.addAll(fields("p", 1, 8));
        assertEquals(join(fields("p", 1, 8), List.of(subject, from, "x1")),
                AutoManagedColumns.arrange(visible, used, PINNED));
    }

    @Test
    void aTableWithFewerColumnsThanThePinnedOnesTakesTheNewColumnsAtTheEnd() {
        String from = ExtraProperties.MESSAGE_PREFIX + "From";
        // the legacy table fails moving the column past its end; here it stays last
        assertEquals(List.of("a", "b", from), AutoManagedColumns.arrange(List.of("a", "b"), used("a", "b", from), PINNED));
    }

    @Test
    void theScoreAndBookmarkColumnsArePinnedOnlyAmongTheFirstColumns() {
        List<String> visible = new ArrayList<>(List.of(FieldGroups.SCORE, FieldGroups.BOOKMARK));
        visible.addAll(fields("p", 1, 8));
        visible.add("z9");
        // the pseudo-fields are no index fields: kept by their position only
        List<String> arranged = AutoManagedColumns.arrange(visible, used(), PINNED);
        assertEquals(join(List.of(FieldGroups.SCORE, FieldGroups.BOOKMARK), fields("p", 1, 6)), arranged);

        List<String> late = join(fields("p", 1, 8), List.of(FieldGroups.BOOKMARK));
        assertEquals(fields("p", 1, 8), AutoManagedColumns.arrange(late, used(), PINNED),
                "the bookmark column past the pinned ones is hidden");
    }

    /**
     * Legacy quirk kept: a pinned column is recognized by its header (the
     * localized label) compared with the field name, so a pinned column whose
     * label is localized is hidden when the sample does not use it.
     */
    @Test
    void aPinnedColumnIsRecognizedByItsHeaderAsInTheLegacyTable() {
        String field = IndexItem.DELETED;
        List<String> visible = new ArrayList<>(List.of(field));
        visible.addAll(fields("p", 1, 3));
        List<String> arranged = AutoManagedColumns.arrange(visible, used(), PINNED);
        boolean localized = !LocalizedProperties.getLocalizedField(field).equalsIgnoreCase(field);
        assertEquals(!localized, arranged.contains(field), "label of '" + field + "' in this locale: '"
                + LocalizedProperties.getLocalizedField(field) + "'");
    }

    private static NavigableSet<String> used(String... fields) {
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        NavigableSet<String> used = new TreeSet<>(collator);
        used.addAll(List.of(fields));
        return used;
    }

    /** {@code prefix + from} ... {@code prefix + to}. */
    private static List<String> fields(String prefix, int from, int to) {
        List<String> fields = new ArrayList<>();
        for (int i = from; i <= to; i++) {
            fields.add(prefix + i);
        }
        return fields;
    }

    private static List<String> join(Collection<String> first, Collection<String> second) {
        List<String> joined = new ArrayList<>(first);
        joined.addAll(second);
        return joined;
    }
}
