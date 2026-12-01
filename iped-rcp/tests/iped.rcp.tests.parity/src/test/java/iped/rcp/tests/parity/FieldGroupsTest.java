package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.tika.metadata.Message;
import org.junit.jupiter.api.Test;

import iped.engine.task.LanguageDetectTask;
import iped.engine.task.NamedEntityTask;
import iped.engine.task.PhotoDNALookup;
import iped.engine.task.index.IndexItem;
import iped.engine.task.regex.RegexTask;
import iped.parsers.evtx.EvtxParser;
import iped.properties.ExtraProperties;
import iped.rcp.core.metadata.FieldGroups;
import iped.rcp.core.metadata.FieldGroups.Group;

/**
 * Rules of the column groups (task T097, parity inventory TB-07) on synthetic
 * fields, without a case: the reading of the legacy
 * {@code ColumnsManager.updateDinamicFields()} that {@link FieldGroups}
 * ports. The comparison with the legacy class itself, on the reference case,
 * is {@link ColumnGroupsParityTest}.
 */
class FieldGroupsTest {

    /** The legacy {@code ColumnsManager.groupNames} keys, in order. */
    private static final List<String> LEGACY_GROUP_KEYS = List.of("ColumnsManager.Basic", "ColumnsManager.HashDB",
            "ColumnsManager.Advanced", "ColumnsManager.Common", "ColumnsManager.Communication",
            "ColumnsManager.Audio", "ColumnsManager.Image", "ColumnsManager.Video", "ColumnsManager.PDF",
            "ColumnsManager.Office", "ColumnsManager.HTML", "ColumnsManager.Regex", "ColumnsManager.Language",
            "ColumnsManager.NamedEntity", "ColumnsManager.PeerToPeer", "ColumnsManager.UFED",
            "ColumnsManager.WindowsEvt", "ColumnsManager.Yara", "ColumnsManager.Other", "ColumnsManager.All");

    private static final String REGEX_ONLY_IN_INDEX = RegexTask.REGEX_PREFIX + "T097_IPV4";
    private static final String CUSTOM_INDEX_FIELD = "t097CustomField";
    private static final String CUSTOM_EXTRA = "t097CustomExtra";

    private static final List<String> INDEX_FIELDS = List.of(IndexItem.NAME, IndexItem.LENGTH, IndexItem.CONTENTTYPE,
            "audio:t097bitrate", "image:t097Width", "video:t097Duration", "pdf:t097Version", "office:t097Author",
            "html:t097title", NamedEntityTask.NER_PREFIX + "T097PERSON", "p2p:t097shared", "ufed:t097Source",
            Message.MESSAGE_PREFIX + "T097From", ExtraProperties.CONVERSATION_PREFIX + "T097Name",
            ExtraProperties.COMMUNICATION_PREFIX + "T097To", ExtraProperties.MESSAGE_SUBJECT, "common:t097title",
            EvtxParser.EVTX_METADATA_PREFIX + "T097EventID", ExtraProperties.YARA_MATCH_PREFIX + "t097_rule_b",
            ExtraProperties.YARA_TAGS, ExtraProperties.YARA_MATCH_PREFIX + "t097_rule_a", REGEX_ONLY_IN_INDEX,
            CUSTOM_INDEX_FIELD);

    private static final List<String> EXTRA_ATTRIBUTES = List.of(RegexTask.REGEX_PREFIX + "T097_EMAIL",
            LanguageDetectTask.LANGUAGE_PREFIX + "t097_detected", ExtraProperties.HASHDB_PREFIX + "t097status",
            PhotoDNALookup.PHOTO_DNA_HIT_PREFIX + "t097hit", CUSTOM_EXTRA);

    @Test
    void groupKeysFollowTheLegacyOrder() {
        assertEquals(LEGACY_GROUP_KEYS, FieldGroups.GROUP_KEYS);
        List<Group> groups = FieldGroups.group(INDEX_FIELDS, EXTRA_ATTRIBUTES);
        List<String> keys = new ArrayList<>();
        for (Group group : groups) {
            keys.add(group.key());
        }
        assertEquals(LEGACY_GROUP_KEYS, keys, "one group per legacy group name, in order");
    }

    @Test
    void fieldsGoToTheLegacyGroups() {
        Map<String, Set<String>> groups = byKey(FieldGroups.group(INDEX_FIELDS, EXTRA_ATTRIBUTES));

        assertEquals(new HashSet<>(FieldGroups.DEFAULT_FIELDS), groups.get("ColumnsManager.Basic"));
        assertEquals(Set.of(ExtraProperties.HASHDB_PREFIX + "t097status", PhotoDNALookup.PHOTO_DNA_HIT_PREFIX + "t097hit"),
                groups.get("ColumnsManager.HashDB"));
        // extra attribute names that are not regex, language or hash database,
        // plus the fields the legacy code always adds, indexed or not
        Set<String> advanced = groups.get("ColumnsManager.Advanced");
        assertTrue(advanced.contains(CUSTOM_EXTRA), "custom extra attribute in Advanced: " + advanced);
        assertTrue(advanced.contains(IndexItem.CONTENTTYPE) && advanced.contains(IndexItem.EVIDENCE_UUID)
                && advanced.contains(ExtraProperties.LINKED_ITEMS), "legacy extra fields in Advanced: " + advanced);
        assertFalse(advanced.contains(RegexTask.REGEX_PREFIX + "T097_EMAIL"));
        assertEquals(Set.of("common:t097title"), groups.get("ColumnsManager.Common"));
        assertEquals(Set.of(Message.MESSAGE_PREFIX + "T097From", ExtraProperties.CONVERSATION_PREFIX + "T097Name",
                ExtraProperties.COMMUNICATION_PREFIX + "T097To", ExtraProperties.MESSAGE_SUBJECT),
                groups.get("ColumnsManager.Communication"));
        assertEquals(Set.of("audio:t097bitrate"), groups.get("ColumnsManager.Audio"));
        assertEquals(Set.of("image:t097Width"), groups.get("ColumnsManager.Image"));
        assertEquals(Set.of("video:t097Duration"), groups.get("ColumnsManager.Video"));
        assertEquals(Set.of("pdf:t097Version"), groups.get("ColumnsManager.PDF"));
        assertEquals(Set.of("office:t097Author"), groups.get("ColumnsManager.Office"));
        assertEquals(Set.of("html:t097title"), groups.get("ColumnsManager.HTML"));
        // regex and language groups come from the extra attribute names only
        assertEquals(Set.of(RegexTask.REGEX_PREFIX + "T097_EMAIL"), groups.get("ColumnsManager.Regex"));
        assertEquals(Set.of(LanguageDetectTask.LANGUAGE_PREFIX + "t097_detected"), groups.get("ColumnsManager.Language"));
        assertEquals(Set.of(NamedEntityTask.NER_PREFIX + "T097PERSON"), groups.get("ColumnsManager.NamedEntity"));
        assertEquals(Set.of("p2p:t097shared"), groups.get("ColumnsManager.PeerToPeer"));
        assertEquals(Set.of("ufed:t097Source"), groups.get("ColumnsManager.UFED"));
        assertEquals(Set.of(EvtxParser.EVTX_METADATA_PREFIX + "T097EventID"), groups.get("ColumnsManager.WindowsEvt"));
        assertEquals(Set.of(ExtraProperties.YARA_MATCH_PREFIX + "t097_rule_a",
                ExtraProperties.YARA_MATCH_PREFIX + "t097_rule_b", ExtraProperties.YARA_TAGS),
                groups.get(FieldGroups.YARA_GROUP));
        // "Other": index fields that no group took (a regex field that is not
        // an extra attribute name included)
        assertEquals(Set.of(REGEX_ONLY_IN_INDEX, CUSTOM_INDEX_FIELD), groups.get(FieldGroups.OTHER_GROUP));
        // "All": every index field plus the bookmark column, not the score one
        Set<String> all = new HashSet<>(INDEX_FIELDS);
        all.add(FieldGroups.BOOKMARK);
        assertEquals(all, groups.get(FieldGroups.ALL_GROUP));
    }

    @Test
    void groupsAreSortedAndListedLikeTheLegacyDialog() {
        Group yara = groupOf(FieldGroups.group(INDEX_FIELDS, EXTRA_ATTRIBUTES), FieldGroups.YARA_GROUP);
        assertEquals(List.of(ExtraProperties.YARA_MATCH_PREFIX + "t097_rule_a",
                ExtraProperties.YARA_MATCH_PREFIX + "t097_rule_b", ExtraProperties.YARA_TAGS), yara.fields());

        // a group is sorted by the Collator (accents fold: e-acute before f),
        // while the dialogs list the labels with the legacy ignore-case
        // comparator (code points: e-acute after f); fields without a
        // localized name show their own name
        String eAcute = "t097_é";
        Group other = groupOf(FieldGroups.group(List.of("t097_f", eAcute, "T097_A"), List.of()),
                FieldGroups.OTHER_GROUP);
        assertEquals(List.of("T097_A", eAcute, "t097_f"), other.fields(), "Collator order of the legacy groups");
        assertEquals(List.of("T097_A", "t097_f", eAcute), other.displayOrder(), "order the legacy dialogs list");
    }

    @Test
    void withoutACaseOnlyTheGroupsOutsideTheIndexHaveFields() {
        Map<String, Set<String>> groups = byKey(FieldGroups.group(List.of(), List.of()));
        assertEquals(new HashSet<>(FieldGroups.DEFAULT_FIELDS), groups.get("ColumnsManager.Basic"));
        assertTrue(groups.get("ColumnsManager.Advanced").contains(IndexItem.EVIDENCE_UUID));
        assertTrue(groups.get(FieldGroups.YARA_GROUP).isEmpty());
        assertTrue(groups.get(FieldGroups.OTHER_GROUP).isEmpty());
        assertEquals(Set.of(FieldGroups.BOOKMARK), groups.get(FieldGroups.ALL_GROUP));
    }

    private static Map<String, Set<String>> byKey(List<Group> groups) {
        Map<String, Set<String>> byKey = new LinkedHashMap<>();
        for (Group group : groups) {
            assertEquals(group.fields().size(), new HashSet<>(group.fields()).size(),
                    "no field twice in " + group.key());
            byKey.put(group.key(), new HashSet<>(group.fields()));
        }
        return byKey;
    }

    private static Group groupOf(List<Group> groups, String key) {
        return groups.stream().filter(group -> group.key().equals(key)).findFirst()
                .orElseThrow(() -> new AssertionError("no group " + key));
    }
}
