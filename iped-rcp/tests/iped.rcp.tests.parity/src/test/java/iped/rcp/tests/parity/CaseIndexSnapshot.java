package iped.rcp.tests.parity;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.PostingsEnum;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;

import iped.properties.BasicProps;
import iped.properties.ExtraProperties;

/**
 * Canonical view of a processed case's Lucene index that leaves out
 * everything specific to one processing run, so two cases created from the
 * same evidence and profile can be compared field by field (feature 005,
 * T012, FR-013/SC-004).
 *
 * <p>
 * Read with plain Lucene, not {@code IPEDSource}: opening an IPED case loads
 * process-global engine state (configuration singleton, preview repository),
 * while this only needs the index files. Every stored value is kept in memory,
 * so this is meant for small test cases, not for real ones.
 *
 * <h2>Model</h2>
 * IPED indexes each item as a Lucene block: one or more content-fragment
 * documents (indexed {@code content} text, nothing stored) followed by the
 * item's metadata document (every stored property). Each item gets a stable
 * key, {@code /<path relative to its evidence root> #<hash>}: the evidence
 * root name and all case paths stay out of it, and the hash tells apart
 * items that share a path. The record of an item holds all its stored fields
 * (binary values as length plus MD5), minus the exclusions below, plus these
 * synthetic entries:
 * <ul>
 * <li>{@value #PARENT} / {@value #ANCESTORS}: keys of the parent and of the
 * whole ancestor chain (the parent relation, independent of item ids);</li>
 * <li>{@value #CONTENT_TERMS} / {@value #FRAGMENTS}: indexed {@code content}
 * terms with their frequencies, and the number of content fragments;</li>
 * <li>{@value #TIMELINE}: the timeline as sorted {@code "<timestamp> <event>"}
 * pairs (stored {@code timeStamp}/{@code timeEvent} are parallel lists).</li>
 * </ul>
 *
 * <h2>Exclusions</h2>
 * Only values that differ between two processings of the same evidence by
 * nature are left out:
 * <ul>
 * <li>the fields in {@link #EXCLUDED_FIELDS} (order-dependent ids and random
 * data-source UUIDs, each with its reason);</li>
 * <li>for items read straight from the evidence file system (neither subitem
 * nor carved): {@code accessed} and the {@code accessed} timeline pair. The
 * evidence is a live folder whose last-access time the processings change:
 * each run's directory listing and the first run's content reads update it,
 * so two runs over the same folder cannot record the same value. Subitems keep
 * it, since it comes from container metadata (for example zip entries).</li>
 * </ul>
 * Everything else is compared as is, including {@code trackId} (an MD5 of
 * stable item properties) and {@code dataSourcePath} (a path relative to the
 * case, equal when both cases sit at the same depth, as the test arranges).
 */
final class CaseIndexSnapshot {

    static final String PARENT = "~parent";
    static final String ANCESTORS = "~ancestors";
    static final String CONTENT_TERMS = "~content";
    static final String FRAGMENTS = "~fragments";
    static final String TIMELINE = "~timeline";

    /** Stored fields left out of the per-item comparison, with the reason. */
    static final Map<String, String> EXCLUDED_FIELDS = excludedFields();

    private static final String MISSING = "<missing>";
    private static final int MAX_RENDERED_CHARS = 300;
    private static final int MAX_LISTED_VALUES = 12;

    /** Index folder that was read. */
    final Path indexDir;

    /** Live Lucene documents: item metadata documents plus content fragments. */
    final int totalDocs;

    /** Live content fragments without a live item document closing their block (expected 0). */
    final int orphanContentDocs;

    /** Index schema: field name to a descriptor of its index options. */
    final SortedMap<String, String> fieldSchema;

    /** Number of items per category value. */
    final SortedMap<String, Integer> categoryCounts;

    /** Item records per stable key (a list in case two items share a key). */
    final SortedMap<String, List<SortedMap<String, List<String>>>> items;

    private CaseIndexSnapshot(Path indexDir, int totalDocs, int orphanContentDocs,
            SortedMap<String, String> fieldSchema, SortedMap<String, Integer> categoryCounts,
            SortedMap<String, List<SortedMap<String, List<String>>>> items) {
        this.indexDir = indexDir;
        this.totalDocs = totalDocs;
        this.orphanContentDocs = orphanContentDocs;
        this.fieldSchema = fieldSchema;
        this.categoryCounts = categoryCounts;
        this.items = items;
    }

    private static Map<String, String> excludedFields() {
        Map<String, String> excluded = new LinkedHashMap<>();
        excluded.put(BasicProps.ID, "sequence number assigned in processing order (the data-source walker and the "
                + "worker threads race for it); the relations it encodes are compared through " + PARENT + " and "
                + ANCESTORS);
        excluded.put(BasicProps.PARENTID, "sequence id of the parent; replaced by " + PARENT);
        excluded.put(BasicProps.PARENTIDs, "sequence ids of the ancestors; replaced by " + ANCESTORS);
        excluded.put(BasicProps.EVIDENCE_UUID,
                "random UUID created for each data source of each processing (DataSource constructor)");
        excluded.put(ExtraProperties.GLOBAL_ID,
                "MD5 of the trackId inputs plus " + BasicProps.EVIDENCE_UUID + ", so it inherits the random UUID");
        return Collections.unmodifiableMap(excluded);
    }

    /** Reads the index of a processed case ({@code <case>/iped/index}). */
    static CaseIndexSnapshot read(Path indexDir) throws IOException {
        try (FSDirectory directory = FSDirectory.open(indexDir);
                DirectoryReader reader = DirectoryReader.open(directory)) {
            SortedMap<String, String> schema = new TreeMap<>();
            for (FieldInfo info : FieldInfos.getMergedFieldInfos(reader)) {
                schema.put(info.name, describe(info));
            }

            List<RawItem> rawItems = new ArrayList<>();
            int orphans = 0;
            for (LeafReaderContext leaf : reader.leaves()) {
                LeafReader leafReader = leaf.reader();
                Bits liveDocs = leafReader.getLiveDocs();
                RawItem[] fragmentOwner = new RawItem[leafReader.maxDoc()];
                List<Integer> pendingFragments = new ArrayList<>();
                for (int doc = 0; doc < leafReader.maxDoc(); doc++) {
                    boolean live = liveDocs == null || liveDocs.get(doc);
                    // stored fields stay readable for deleted documents, which still delimit blocks
                    Document stored = leafReader.document(doc);
                    if (stored.getField(BasicProps.ID) == null) {
                        // content fragment: belongs to the next item document of its block
                        if (live) {
                            pendingFragments.add(doc);
                        }
                        continue;
                    }
                    if (!live) {
                        // deleted item (e.g. replaced on --continue): its live fragments belong to no item
                        orphans += pendingFragments.size();
                        pendingFragments.clear();
                        continue;
                    }
                    RawItem item = new RawItem(stored, pendingFragments.size());
                    for (int fragment : pendingFragments) {
                        fragmentOwner[fragment] = item;
                    }
                    pendingFragments.clear();
                    rawItems.add(item);
                }
                orphans += pendingFragments.size();
                collectContentTerms(leafReader, liveDocs, fragmentOwner);
            }
            return build(indexDir, reader.numDocs(), orphans, schema, rawItems);
        }
    }

    private static String describe(FieldInfo info) {
        return "index=" + info.getIndexOptions() + " docValues=" + info.getDocValuesType() + " pointDims="
                + info.getPointDimensionCount() + " termVectors=" + info.hasVectors() + " omitNorms="
                + info.omitsNorms();
    }

    /** Adds the indexed content terms (and frequencies) of each fragment to its owning item. */
    private static void collectContentTerms(LeafReader leafReader, Bits liveDocs, RawItem[] fragmentOwner)
            throws IOException {
        Terms terms = leafReader.terms(BasicProps.CONTENT);
        if (terms == null) {
            return;
        }
        TermsEnum termsEnum = terms.iterator();
        PostingsEnum postings = null;
        for (BytesRef term = termsEnum.next(); term != null; term = termsEnum.next()) {
            String text = term.utf8ToString();
            postings = termsEnum.postings(postings, PostingsEnum.FREQS);
            for (int doc = postings.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = postings.nextDoc()) {
                RawItem owner = fragmentOwner[doc];
                if (owner != null && (liveDocs == null || liveDocs.get(doc))) {
                    owner.contentTerms.merge(text, (long) postings.freq(), Long::sum);
                }
            }
        }
    }

    private static CaseIndexSnapshot build(Path indexDir, int totalDocs, int orphans, SortedMap<String, String> schema,
            List<RawItem> rawItems) {
        Map<String, RawItem> byId = new HashMap<>();
        Map<String, String> rootPathByEvidence = new HashMap<>();
        for (RawItem item : rawItems) {
            byId.put(item.first(BasicProps.ID), item);
            if (Boolean.parseBoolean(item.first(BasicProps.ISROOT))) {
                rootPathByEvidence.put(item.first(BasicProps.EVIDENCE_UUID), item.first(BasicProps.PATH));
            }
        }
        for (RawItem item : rawItems) {
            item.key = stableKey(item, rootPathByEvidence.get(item.first(BasicProps.EVIDENCE_UUID)));
        }

        SortedMap<String, Integer> categories = new TreeMap<>();
        SortedMap<String, List<SortedMap<String, List<String>>>> items = new TreeMap<>();
        for (RawItem item : rawItems) {
            for (String category : item.values(BasicProps.CATEGORY)) {
                categories.merge(category, 1, Integer::sum);
            }
            items.computeIfAbsent(item.key, k -> new ArrayList<>()).add(record(item, byId));
        }
        Comparator<SortedMap<String, List<String>>> byContent = Comparator.comparing(Object::toString);
        items.values().forEach(records -> records.sort(byContent));
        return new CaseIndexSnapshot(indexDir, totalDocs, orphans, Collections.unmodifiableSortedMap(schema),
                Collections.unmodifiableSortedMap(categories), Collections.unmodifiableSortedMap(items));
    }

    /** {@code /<path relative to the evidence root> #<hash>}; the root itself is {@code /}. */
    private static String stableKey(RawItem item, String rootPath) {
        String path = Objects.requireNonNullElse(item.first(BasicProps.PATH), "");
        String relative;
        if (rootPath == null) {
            relative = "?" + path; // no root found for this data source: keep the full path, visibly marked
        } else if (path.equals(rootPath)) {
            relative = "";
        } else if (path.startsWith(rootPath + "/")) {
            relative = path.substring(rootPath.length() + 1);
        } else {
            relative = "?" + path;
        }
        String hash = item.first(BasicProps.HASH);
        return keyOf(relative, hash == null || hash.isEmpty() ? null : hash);
    }

    /** Builds the stable key of the item at {@code relativePath} with the given hash ({@code null} = none). */
    static String keyOf(String relativePath, String hash) {
        return "/" + relativePath + " #" + (hash == null ? "-" : hash.toUpperCase(Locale.ROOT));
    }

    private static SortedMap<String, List<String>> record(RawItem item, Map<String, RawItem> byId) {
        SortedMap<String, List<String>> record = new TreeMap<>(item.stored);
        EXCLUDED_FIELDS.keySet().forEach(record::remove);

        String parentId = item.first(BasicProps.PARENTID);
        if (parentId != null) {
            record.put(PARENT, List.of(keyOrMissing(byId.get(parentId))));
        }
        String parentIds = item.first(BasicProps.PARENTIDs);
        if (parentIds != null && !parentIds.isBlank()) {
            record.put(ANCESTORS, Arrays.stream(parentIds.trim().split("\\s+")).map(id -> keyOrMissing(byId.get(id)))
                    .collect(Collectors.toList()));
        }

        boolean liveFileSystemItem = !Boolean.parseBoolean(item.first(BasicProps.SUBITEM))
                && !Boolean.parseBoolean(item.first(BasicProps.CARVED));
        if (liveFileSystemItem) {
            record.remove(BasicProps.ACCESSED);
        }
        List<String> timestamps = record.remove(BasicProps.TIMESTAMP);
        List<String> events = record.remove(BasicProps.TIME_EVENT);
        if (timestamps != null || events != null) {
            timestamps = timestamps == null ? List.of() : timestamps;
            events = events == null ? List.of() : events;
            if (timestamps.size() == events.size()) {
                List<String> timeline = new ArrayList<>();
                for (int i = 0; i < timestamps.size(); i++) {
                    if (liveFileSystemItem && BasicProps.ACCESSED.equalsIgnoreCase(events.get(i))) {
                        continue;
                    }
                    timeline.add(timestamps.get(i) + " " + events.get(i));
                }
                Collections.sort(timeline);
                record.put(TIMELINE, timeline);
            } else {
                // unexpected shape: compare the raw lists so a difference is reported, never hidden
                record.put(BasicProps.TIMESTAMP, timestamps);
                record.put(BasicProps.TIME_EVENT, events);
            }
        }

        record.put(FRAGMENTS, List.of(Integer.toString(item.fragments)));
        if (!item.contentTerms.isEmpty()) {
            record.put(CONTENT_TERMS, item.contentTerms.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue())
                    .collect(Collectors.toList()));
        }
        return Collections.unmodifiableSortedMap(record);
    }

    private static String keyOrMissing(RawItem item) {
        return item == null ? MISSING : item.key;
    }

    /** @return the number of items (metadata documents). */
    int itemCount() {
        return items.values().stream().mapToInt(List::size).sum();
    }

    /** @return the number of distinct stored field names compared across all item records. */
    int comparedFieldCount() {
        Set<String> names = new TreeSet<>();
        items.values().forEach(records -> records.forEach(record -> names.addAll(record.keySet())));
        return names.size();
    }

    /** @return true when an item exists at {@code relativePath} with the given hash. */
    boolean hasItem(String relativePath, String hash) {
        return items.containsKey(keyOf(relativePath, hash));
    }

    /** @return true when some item at {@code relativePath} has {@code term} in its indexed content. */
    boolean contentHasTerm(String relativePath, String term) {
        String prefix = "/" + relativePath + " #";
        return items.entrySet().stream().filter(e -> e.getKey().startsWith(prefix))
                .flatMap(e -> e.getValue().stream())
                .map(record -> record.getOrDefault(CONTENT_TERMS, List.of()))
                .anyMatch(terms -> terms.stream().anyMatch(t -> t.startsWith(term + ":")));
    }

    /**
     * Lists the differences of {@code actual} against {@code expected}.
     *
     * @return human-readable differences; empty when the cases are equivalent
     */
    static List<String> differences(CaseIndexSnapshot expected, String expectedLabel, CaseIndexSnapshot actual,
            String actualLabel) {
        List<String> out = new ArrayList<>();
        String labels = " (" + expectedLabel + " vs " + actualLabel + ")";
        compareCount(out, "Lucene documents (items + content fragments)" + labels, expected.totalDocs,
                actual.totalDocs);
        compareCount(out, "items" + labels, expected.itemCount(), actual.itemCount());
        compareCount(out, "orphan content documents" + labels, expected.orphanContentDocs, actual.orphanContentDocs);
        compareMaps(out, "index field", expected.fieldSchema, actual.fieldSchema, expectedLabel, actualLabel);
        compareMaps(out, "category count", expected.categoryCounts, actual.categoryCounts, expectedLabel,
                actualLabel);

        for (String key : union(expected.items.keySet(), actual.items.keySet())) {
            List<SortedMap<String, List<String>>> left = expected.items.getOrDefault(key, List.of());
            List<SortedMap<String, List<String>>> right = actual.items.getOrDefault(key, List.of());
            if (left.size() != right.size()) {
                out.add("item " + key + ": " + left.size() + " in " + expectedLabel + ", " + right.size() + " in "
                        + actualLabel);
                continue;
            }
            for (int i = 0; i < left.size(); i++) {
                compareRecords(out, key, left.get(i), right.get(i), expectedLabel, actualLabel);
            }
        }
        return out;
    }

    private static void compareCount(List<String> out, String what, int expected, int actual) {
        if (expected != actual) {
            out.add(what + ": " + expected + " vs " + actual);
        }
    }

    private static <V> void compareMaps(List<String> out, String what, Map<String, V> expected, Map<String, V> actual,
            String expectedLabel, String actualLabel) {
        for (String key : union(expected.keySet(), actual.keySet())) {
            V left = expected.get(key);
            V right = actual.get(key);
            if (!Objects.equals(left, right)) {
                out.add(what + " '" + key + "': " + expectedLabel + "=" + (left == null ? MISSING : left) + ", "
                        + actualLabel + "=" + (right == null ? MISSING : right));
            }
        }
    }

    private static void compareRecords(List<String> out, String key, SortedMap<String, List<String>> expected,
            SortedMap<String, List<String>> actual, String expectedLabel, String actualLabel) {
        for (String field : union(expected.keySet(), actual.keySet())) {
            List<String> left = expected.get(field);
            List<String> right = actual.get(field);
            if (Objects.equals(left, right)) {
                continue;
            }
            String prefix = "item " + key + " field '" + field + "': ";
            if (left == null || right == null) {
                out.add(prefix + "only in " + (left == null ? actualLabel : expectedLabel) + " = "
                        + render(left == null ? right : left));
            } else if (left.size() + right.size() > 2 * MAX_LISTED_VALUES) {
                out.add(prefix + "only in " + expectedLabel + " " + render(minus(left, right)) + ", only in "
                        + actualLabel + " " + render(minus(right, left)));
            } else {
                out.add(prefix + expectedLabel + "=" + render(left) + ", " + actualLabel + "=" + render(right));
            }
        }
    }

    /** Multiset difference {@code a - b}, keeping order. */
    private static List<String> minus(List<String> a, List<String> b) {
        Map<String, Integer> remaining = new HashMap<>();
        b.forEach(v -> remaining.merge(v, 1, Integer::sum));
        List<String> result = new ArrayList<>();
        for (String value : a) {
            if (remaining.merge(value, -1, Integer::sum) < 0) {
                result.add(value);
            }
        }
        return result;
    }

    private static String render(List<String> values) {
        List<String> shown = values.size() > MAX_LISTED_VALUES ? values.subList(0, MAX_LISTED_VALUES) : values;
        String text = shown.toString();
        if (values.size() > MAX_LISTED_VALUES) {
            text += " (+" + (values.size() - MAX_LISTED_VALUES) + " more)";
        }
        return text.length() > MAX_RENDERED_CHARS ? text.substring(0, MAX_RENDERED_CHARS) + "..." : text;
    }

    private static Set<String> union(Collection<String> a, Collection<String> b) {
        Set<String> all = new TreeSet<>(a);
        all.addAll(b);
        return all;
    }

    /** One item document as read from the index, before canonicalization. */
    private static final class RawItem {

        /** Stored values per field name, in stored order (binary values as length + MD5). */
        final SortedMap<String, List<String>> stored = new TreeMap<>();

        /** Indexed content terms of the item's fragments and their summed frequencies. */
        final SortedMap<String, Long> contentTerms = new TreeMap<>();

        final int fragments;

        String key;

        RawItem(Document document, int fragments) {
            this.fragments = fragments;
            for (IndexableField field : document.getFields()) {
                stored.computeIfAbsent(field.name(), k -> new ArrayList<>()).add(canonical(field));
            }
        }

        String first(String field) {
            List<String> values = stored.get(field);
            return values == null || values.isEmpty() ? null : values.get(0);
        }

        List<String> values(String field) {
            return stored.getOrDefault(field, List.of());
        }

        private static String canonical(IndexableField field) {
            BytesRef binary = field.binaryValue();
            if (binary != null) {
                byte[] bytes = Arrays.copyOfRange(binary.bytes, binary.offset, binary.offset + binary.length);
                return "bin:" + bytes.length + ":" + EquivalenceEvidence.md5Hex(bytes);
            }
            Number number = field.numericValue();
            if (number != null) {
                return number.toString();
            }
            return Objects.requireNonNullElse(field.stringValue(), "");
        }
    }
}
