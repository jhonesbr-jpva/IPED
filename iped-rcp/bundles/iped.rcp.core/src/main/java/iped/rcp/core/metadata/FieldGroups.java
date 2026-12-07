package iped.rcp.core.metadata;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.apache.tika.metadata.Message;

import iped.engine.data.IPEDMultiSource;
import iped.engine.data.Item;
import iped.engine.search.LoadIndexFields;
import iped.engine.search.SimilarFacesSearch;
import iped.engine.task.LanguageDetectTask;
import iped.engine.task.NamedEntityTask;
import iped.engine.task.PhotoDNALookup;
import iped.engine.task.index.IndexItem;
import iped.engine.task.regex.RegexTask;
import iped.engine.task.similarity.ImageSimilarityTask;
import iped.localization.LocalizedProperties;
import iped.parsers.evtx.EvtxParser;
import iped.parsers.ocr.OCRParser;
import iped.parsers.standard.StandardParser;
import iped.properties.ExtraProperties;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.ResultSorter;
import iped.utils.StringUtil;

/**
 * Groups of the fields that the columns dialog offers (task T097, parity
 * inventory TB-07) and that the metadata facet panel lists in its group combo
 * (task T109, MD-06, {@link Group#facetLabels()}). Toolkit-free port of
 * the legacy {@code ColumnsManager.groupNames} and
 * {@code ColumnsManager.updateDinamicFields()}, which live in the Swing UI
 * module and read the case through the {@code App} singleton: same groups,
 * same order, same members and same sort. Any change here is a parity break
 * (SC-001).
 *
 * <p>
 * The inputs are the legacy ones: the index fields of the case
 * ({@link LoadIndexFields}) and the extra attribute names known to this
 * process ({@link Item#getAllExtraAttributes()}). The engine fills that set
 * when a case opens and when an item gets an extra attribute, and never
 * clears it, so it keeps the names of every case this process opened, as in
 * the Swing UI. Extra attribute names make the "Advanced", "Regex",
 * "Language" and "Hash Database" groups whether or not the case indexed them;
 * the other groups take index fields by prefix, and "Other" takes the index
 * fields that no group took.
 *
 * <p>
 * The legacy code names the score and bookmark columns by their localized
 * headers ({@code ResultTableModel.SCORE_COL}/{@code BOOKMARK_COL}); here they
 * are the pseudo-fields {@link #SCORE}/{@link #BOOKMARK} of the RCP results
 * table, sorted and matched by those same headers.
 */
public final class FieldGroups {

    /** Pseudo-field of the score column. */
    public static final String SCORE = ResultSorter.FIELD_SCORE;

    /** Pseudo-field of the bookmark column. */
    public static final String BOOKMARK = ResultSorter.FIELD_BOOKMARK;

    /** Catalog key of the "Basic" group. */
    public static final String BASIC_GROUP = "ColumnsManager.Basic";

    /** Catalog key of the YARA group: the {@code yara:*} index fields. */
    public static final String YARA_GROUP = "ColumnsManager.Yara";

    /** Catalog key of the "Other" group. */
    public static final String OTHER_GROUP = "ColumnsManager.Other";

    /** Catalog key of the "All" group: every index field plus the bookmark column. */
    public static final String ALL_GROUP = "ColumnsManager.All";

    /**
     * Catalog keys of the group names, in the order of the legacy
     * {@code ColumnsManager.groupNames}.
     */
    public static final List<String> GROUP_KEYS = List.of(BASIC_GROUP, "ColumnsManager.HashDB",
            "ColumnsManager.Advanced", "ColumnsManager.Common", "ColumnsManager.Communication",
            "ColumnsManager.Audio", "ColumnsManager.Image", "ColumnsManager.Video", "ColumnsManager.PDF",
            "ColumnsManager.Office", "ColumnsManager.HTML", "ColumnsManager.Regex", "ColumnsManager.Language",
            "ColumnsManager.NamedEntity", "ColumnsManager.PeerToPeer", "ColumnsManager.UFED",
            "ColumnsManager.WindowsEvt", YARA_GROUP, OTHER_GROUP, ALL_GROUP);

    /**
     * Fields of the "Basic" group, which are also the default visible columns,
     * in the order of the legacy {@code ColumnsManager.defaultFields}.
     */
    public static final List<String> DEFAULT_FIELDS = List.of(SCORE, BOOKMARK, IndexItem.NAME, IndexItem.EXT,
            IndexItem.TYPE, IndexItem.LENGTH, IndexItem.DELETED, IndexItem.CATEGORY, IndexItem.CREATED,
            IndexItem.MODIFIED, IndexItem.ACCESSED, IndexItem.CHANGED, IndexItem.TIMESTAMP, IndexItem.TIME_EVENT,
            IndexItem.HASH, IndexItem.PATH);

    /**
     * Fields the legacy code always adds to the extra attribute names (the
     * legacy {@code ColumnsManager.extraFields}).
     */
    static final List<String> EXTRA_FIELDS = List.of(IndexItem.CARVED, IndexItem.CONTENTTYPE, IndexItem.HASCHILD,
            IndexItem.ID, IndexItem.ISDIR, IndexItem.ISROOT, IndexItem.PARENTID, IndexItem.PARENTIDs,
            IndexItem.SUBITEMID, IndexItem.ID_IN_SOURCE, IndexItem.SOURCE_PATH, IndexItem.SOURCE_DECODER,
            IndexItem.SUBITEM, IndexItem.TIMEOUT, IndexItem.TREENODE, IndexItem.EVIDENCE_UUID,
            StandardParser.PARSER_EXCEPTION, OCRParser.OCR_CHAR_COUNT, ExtraProperties.CSAM_HASH_HITS,
            ExtraProperties.P2P_REGISTRY_COUNT, ExtraProperties.SHARED_HASHES, ExtraProperties.SHARED_ITEMS,
            ExtraProperties.LINKED_ITEMS, ExtraProperties.TIKA_PARSER_USED, IndexItem.META_ADDRESS,
            IndexItem.MFT_SEQUENCE, IndexItem.FILESYSTEM_ID);

    private static final String SCORE_HEADER_KEY = "ResultTableModel.score";
    private static final String BOOKMARK_HEADER_KEY = "ResultTableModel.bookmark";

    private FieldGroups() {
    }

    /**
     * One group: the catalog key of its name and its fields, sorted as in the
     * legacy {@code fieldGroups}.
     */
    public record Group(String key, List<String> fields) {

        public Group {
            fields = List.copyOf(fields);
        }

        /** Localized group name, the legacy {@code ColumnsManager.groupNames} entry. */
        public String label() {
            return Messages.getString(key);
        }

        /**
         * The fields in the order the legacy dialogs list them: by
         * {@link FieldGroups#labelOf label}, ignoring case, with ties in the group
         * order (the legacy dialogs sort the labels with the stable
         * {@code Collections.sort} and {@code StringUtil.getIgnoreCaseComparator()}).
         */
        public List<String> displayOrder() {
            List<String[]> labeled = new ArrayList<>(fields.size());
            for (String field : fields) {
                labeled.add(new String[] { field, labelOf(field) });
            }
            Comparator<String> ignoreCase = StringUtil.getIgnoreCaseComparator();
            labeled.sort((a, b) -> ignoreCase.compare(a[1], b[1]));
            List<String> ordered = new ArrayList<>(labeled.size());
            for (String[] entry : labeled) {
                ordered.add(entry[0]);
            }
            return ordered;
        }

        /**
         * Labels of the properties the metadata facet panel lists for this
         * group (task T109, parity inventory MD-06), as the legacy
         * {@code MetadataPanel.updateProps()} lists them with an empty property
         * filter: the {@link #displayOrder()} labels without the score and
         * bookmark columns and without the image and face similarity features
         * (labels that start with {@link ImageSimilarityTask#IMAGE_FEATURES} or
         * {@link SimilarFacesSearch#FACE_FEATURES}), which have no values to
         * count. The legacy code compares the labels with the column headers.
         */
        public List<String> facetLabels() {
            String scoreHeader = legacyName(SCORE);
            String bookmarkHeader = legacyName(BOOKMARK);
            List<String> labels = new ArrayList<>();
            for (String field : displayOrder()) {
                String label = labelOf(field);
                if (label.equals(bookmarkHeader) || label.equals(scoreHeader)
                        || label.startsWith(ImageSimilarityTask.IMAGE_FEATURES)
                        || label.startsWith(SimilarFacesSearch.FACE_FEATURES)) {
                    continue;
                }
                labels.add(label);
            }
            return labels;
        }

        /**
         * The {@link #facetLabels()} that pass the property filter of the
         * metadata facet panel (task T176, parity inventory MD-08), as the
         * legacy {@code MetadataPanel.updateProps()} lists them: the labels
         * whose lower case contains the lower case of {@code filterText}, taken
         * as typed (not trimmed); every label for an empty text.
         */
        public List<String> facetLabels(String filterText) {
            List<String> labels = facetLabels();
            String filter = filterText == null ? "" : filterText.toLowerCase(); //$NON-NLS-1$
            if (filter.isEmpty()) {
                return labels;
            }
            List<String> matching = new ArrayList<>();
            for (String label : labels) {
                if (label.toLowerCase().contains(filter)) {
                    matching.add(label);
                }
            }
            return matching;
        }

        /**
         * {@link #displayOrder()} with only the fields that pass the name filter
         * of the columns dialog ({@link FieldGroups#matchesNameFilter}; task
         * T162, parity inventory TB-12); every field for an empty filter.
         */
        public List<String> displayOrder(String filterText) {
            List<String> ordered = displayOrder();
            if (normalizedFilter(filterText).isEmpty()) {
                return ordered;
            }
            List<String> matching = new ArrayList<>();
            for (String field : ordered) {
                if (matchesNameFilter(field, filterText)) {
                    matching.add(field);
                }
            }
            return matching;
        }
    }

    /**
     * Name filter of the columns dialog (task T162, parity inventory TB-12):
     * as the legacy {@code ColumnsManagerUI.updatePanelList()}, a field passes
     * when its {@link #labelOf label} contains the typed text, trimmed and
     * ignoring case; every field passes an empty filter.
     */
    public static boolean matchesNameFilter(String field, String filterText) {
        String filter = normalizedFilter(filterText);
        return filter.isEmpty() || labelOf(field).toLowerCase().indexOf(filter) >= 0;
    }

    /** The legacy normalization of the typed filter: trimmed, lower case. */
    private static String normalizedFilter(String filterText) {
        return filterText == null ? "" : filterText.trim().toLowerCase();
    }

    /**
     * Index of the property the metadata facet panel shows chosen among the
     * {@code labels} it lists for a group (tasks T109 and T176): as the legacy
     * {@code MetadataPanel.updateProps()}, whose combo chooses the first
     * property it lists and then {@code setSelectedItem(lastPropSel)}, the
     * property counted last when listed, else the first one; none (-1) before
     * the first count ({@code lastCounted} null) or when no property is
     * listed. Listing the properties counts nothing.
     */
    public static int chosenFacetIndex(List<String> labels, String lastCounted) {
        if (lastCounted == null || labels.isEmpty()) {
            return -1;
        }
        return Math.max(0, labels.indexOf(lastCounted));
    }

    /**
     * Groups of a case: its index fields and the extra attribute names known to
     * this process. With no case ({@code null}) only the groups that do not come
     * from the index have fields. Reads only index metadata already in memory.
     */
    public static List<Group> of(IPEDMultiSource source) {
        List<String> indexFields = source == null ? List.of()
                : Arrays.asList(LoadIndexFields.getFields(source.getAtomicSources()));
        return group(indexFields, knownExtraAttributes());
    }

    /**
     * Copy of the extra attribute names known to this process
     * ({@link Item#getAllExtraAttributes()}, a synchronized set that the engine
     * may grow while it is read).
     */
    public static List<String> knownExtraAttributes() {
        Set<String> names = Item.getAllExtraAttributes();
        synchronized (names) {
            return new ArrayList<>(names);
        }
    }

    /**
     * The legacy grouping of {@code ColumnsManager.updateDinamicFields()} over
     * the given index fields and extra attribute names, one {@link Group} per
     * entry of {@link #GROUP_KEYS}.
     */
    public static List<Group> group(Collection<String> indexFields, Collection<String> extraAttributes) {
        // extra attribute names, plus the fields the legacy code always adds:
        // regex, language and hash database groups, the rest is "Advanced"
        TreeSet<String> allExtraAttributes = new TreeSet<>(EXTRA_FIELDS);
        allExtraAttributes.addAll(extraAttributes);
        List<String> hashDbFields = new ArrayList<>();
        List<String> advancedFields = new ArrayList<>();
        List<String> regexFields = new ArrayList<>();
        List<String> languageFields = new ArrayList<>();
        for (String field : allExtraAttributes) {
            if (field.startsWith(RegexTask.REGEX_PREFIX)) {
                regexFields.add(field);
            } else if (field.startsWith(LanguageDetectTask.LANGUAGE_PREFIX)) {
                languageFields.add(field);
            } else if (field.startsWith(ExtraProperties.HASHDB_PREFIX)
                    || field.startsWith(PhotoDNALookup.PHOTO_DNA_HIT_PREFIX)) {
                hashDbFields.add(field);
            } else {
                advancedFields.add(field);
            }
        }

        // index fields: one group per metadata prefix, first match wins
        List<String> audioFields = new ArrayList<>();
        List<String> imageFields = new ArrayList<>();
        List<String> videoFields = new ArrayList<>();
        List<String> pdfFields = new ArrayList<>();
        List<String> officeFields = new ArrayList<>();
        List<String> htmlFields = new ArrayList<>();
        List<String> nerFields = new ArrayList<>();
        List<String> p2pFields = new ArrayList<>();
        List<String> ufedFields = new ArrayList<>();
        List<String> communicationFields = new ArrayList<>();
        List<String> commonFields = new ArrayList<>();
        List<String> winEvtFields = new ArrayList<>();
        List<String> yaraFields = new ArrayList<>();
        for (String field : indexFields) {
            if (field.startsWith(ExtraProperties.AUDIO_META_PREFIX)) {
                audioFields.add(field);
            } else if (field.startsWith(ExtraProperties.IMAGE_META_PREFIX)) {
                imageFields.add(field);
            } else if (field.startsWith(ExtraProperties.VIDEO_META_PREFIX)) {
                videoFields.add(field);
            } else if (field.startsWith(ExtraProperties.PDF_META_PREFIX)) {
                pdfFields.add(field);
            } else if (field.startsWith(ExtraProperties.OFFICE_META_PREFIX)) {
                officeFields.add(field);
            } else if (field.startsWith(ExtraProperties.HTML_META_PREFIX)) {
                htmlFields.add(field);
            } else if (field.startsWith(NamedEntityTask.NER_PREFIX)) {
                nerFields.add(field);
            } else if (field.startsWith(ExtraProperties.P2P_META_PREFIX)) {
                p2pFields.add(field);
            } else if (field.startsWith(ExtraProperties.UFED_META_PREFIX)) {
                ufedFields.add(field);
            } else if (field.startsWith(Message.MESSAGE_PREFIX) || field.startsWith(ExtraProperties.CONVERSATION_PREFIX)
                    || field.startsWith(ExtraProperties.COMMUNICATION_PREFIX)
                    || ExtraProperties.COMMUNICATION_BASIC_PROPS.contains(field)) {
                communicationFields.add(field);
            } else if (field.startsWith(ExtraProperties.COMMON_META_PREFIX)) {
                commonFields.add(field);
            } else if (field.startsWith(EvtxParser.EVTX_METADATA_PREFIX)) {
                winEvtFields.add(field);
            } else if (field.startsWith(ExtraProperties.YARA_PREFIX)) {
                yaraFields.add(field);
            }
        }

        // the groups before "Other", in the order of GROUP_KEYS
        List<List<String>> customGroups = List.of(new ArrayList<>(DEFAULT_FIELDS), hashDbFields, advancedFields,
                commonFields, communicationFields, audioFields, imageFields, videoFields, pdfFields, officeFields,
                htmlFields, regexFields, languageFields, nerFields, p2pFields, ufedFields, winEvtFields, yaraFields);

        // "Other": index fields that no group above lists, compared by the
        // legacy names (the headers for the score and bookmark columns)
        Set<String> grouped = new HashSet<>();
        for (List<String> fields : customGroups) {
            for (String field : fields) {
                grouped.add(legacyName(field));
            }
        }
        List<String> otherFields = new ArrayList<>();
        for (String field : indexFields) {
            if (!grouped.contains(field)) {
                otherFields.add(field);
            }
        }

        // "All": every index field plus the bookmark column (upstream #2958/#2960)
        List<String> allFields = new ArrayList<>(indexFields);
        allFields.add(BOOKMARK);

        // each group sorted like Arrays.sort(fields, Collator.getInstance())
        Collator collator = Collator.getInstance();
        Comparator<String> legacyOrder = (a, b) -> collator.compare(legacyName(a), legacyName(b));
        List<Group> groups = new ArrayList<>(GROUP_KEYS.size());
        for (int i = 0; i < customGroups.size(); i++) {
            groups.add(new Group(GROUP_KEYS.get(i), sorted(customGroups.get(i), legacyOrder)));
        }
        groups.add(new Group(OTHER_GROUP, sorted(otherFields, legacyOrder)));
        groups.add(new Group(ALL_GROUP, sorted(allFields, legacyOrder)));
        return List.copyOf(groups);
    }

    /**
     * Label of a field in the columns dialog and in the results table header:
     * the localized header for the score and bookmark columns, otherwise the
     * localized field name (the legacy {@code LocalizedProperties.getLocalizedField}).
     */
    public static String labelOf(String field) {
        return LocalizedProperties.getLocalizedField(legacyName(field));
    }

    /**
     * Index field of a label of the metadata facet panel (task T109): the
     * inverse of {@link #labelOf}, as the legacy {@code MetadataPanel} turns the
     * chosen property into a field ({@code LocalizedProperties.getNonLocalizedField}
     * of the trimmed label).
     */
    public static String fieldOf(String label) {
        return LocalizedProperties.getNonLocalizedField(label.trim());
    }

    /**
     * Name the legacy code gives a field: the localized header for the score
     * and bookmark columns, the field itself otherwise. The properties export
     * keeps its choice and names its CSV columns by these names (task T152).
     */
    public static String legacyName(String field) {
        if (SCORE.equals(field)) {
            return Messages.getString(SCORE_HEADER_KEY);
        }
        if (BOOKMARK.equals(field)) {
            return Messages.getString(BOOKMARK_HEADER_KEY);
        }
        return field;
    }

    /**
     * The field of a {@link #legacyName legacy name}: the pseudo-field of the
     * score or bookmark column for their localized headers, the name itself
     * otherwise.
     */
    public static String fieldOfLegacyName(String legacyName) {
        if (Messages.getString(SCORE_HEADER_KEY).equals(legacyName)) {
            return SCORE;
        }
        if (Messages.getString(BOOKMARK_HEADER_KEY).equals(legacyName)) {
            return BOOKMARK;
        }
        return legacyName;
    }

    private static List<String> sorted(List<String> fields, Comparator<String> order) {
        List<String> copy = new ArrayList<>(fields);
        // List.sort is the stable Arrays.sort of the legacy code
        copy.sort(order);
        return copy;
    }
}
