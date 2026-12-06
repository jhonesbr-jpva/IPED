package iped.rcp.core.bookmarks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.PrimitiveIterator;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.BytesRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.lucene.DocValuesUtil;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.properties.BasicProps;

/**
 * "Add duplicates (hash)" of the bookmark manager (task T153, inventory BM-03
 * and BM-07): a port of the legacy {@code BookmarksManager.includeDuplicates}
 * ({@code BookmarksManager.java:296-424}), which adds to the items a bookmark
 * action acts on every other item of the case with the hash of one of them.
 * The items without a hash, with an empty hash or with the hash of empty data
 * bring no duplicates.
 *
 * <p>
 * As in the legacy manager, one of two searches runs, by the estimate of the
 * legacy of which is faster ({@link #usesHashSearch}): for few items, a search
 * of their hashes in the index; for many, a pass over the hash doc values of
 * every document, with a progress that can be canceled. A canceled pass stops,
 * and the duplicates found until then stay in the list: the legacy then goes
 * on with the bookmark action over them.
 *
 * <p>
 * One difference (divergence DV-53): the pass reads the hash of the items in
 * index order, while the legacy reads them in the order of the list (the row
 * order of the results table). The doc values of Lucene only move forward, so
 * the legacy can miss the hash of an item listed after an item further down
 * the index (a result sorted by another column) and add fewer duplicates; in
 * index order (the checked items, or a result in index order) both read every
 * hash and add the same duplicates.
 */
public final class BookmarkDuplicates {

    /** The progress of a search for duplicates. */
    public interface Progress {

        /**
         * Whether the search was canceled: the pass over the documents stops,
         * keeping the duplicates found until then (the search of the hashes
         * runs to the end, as in the legacy).
         */
        boolean isCanceled();

        /** The search has no known number of steps (the search of the hashes). */
        void setIndeterminate();

        /** The search has {@code max} steps (the pass over the documents). */
        void setMaximum(long max);

        /** {@code done} steps of {@link #setMaximum(long)} are done. */
        void setProgress(long done);
    }

    /** A progress that is never canceled and shows nothing. */
    public static final Progress NO_PROGRESS = new Progress() {
        @Override
        public boolean isCanceled() {
            return false;
        }

        @Override
        public void setIndeterminate() {
        }

        @Override
        public void setMaximum(long max) {
        }

        @Override
        public void setProgress(long done) {
        }
    };

    private static final Logger LOGGER = LoggerFactory.getLogger(BookmarkDuplicates.class);

    /**
     * The MD5, SHA-1 and SHA-256 of empty data, upper case: the items with one
     * of them bring no duplicates (legacy {@code getEmptyDataHashes}).
     */
    static final List<String> EMPTY_DATA_HASHES = List.of(emptyDataHash("MD5"), emptyDataHash("SHA-1"),
            emptyDataHash("SHA-256"));

    private BookmarkDuplicates() {
    }

    /**
     * Whether the legacy searches the hashes of {@code selected} items in the
     * index rather than passing over the {@code maxDoc} documents
     * ({@code includeDuplicatesUsingHash}): a case of 44 million items takes
     * about 2,600 ms in the pass, and the search of the hashes of 1,000 items
     * about 2,200 ms, so the search runs when its estimate is lower.
     */
    public static boolean usesHashSearch(int selected, int maxDoc) {
        return 2200L * selected / 1000 < 2600L * maxDoc / 44_000_000;
    }

    /**
     * Adds to {@code items} the other items of the case with the hash of one
     * of them, after them (the search of the hashes adds them in the order of
     * its result, the pass in index order).
     *
     * @param items
     *            the items of the bookmark action, without repetitions; the
     *            duplicates are appended
     * @return how many duplicates were added
     * @throws IOException
     *             when the index cannot be read; the duplicates added until
     *             then stay in {@code items}
     */
    public static int addDuplicates(IPEDMultiSource source, List<IItemId> items, Progress progress)
            throws IOException {
        LeafReader reader = source.getLeafReader();
        long start = System.currentTimeMillis();
        boolean hashSearch = usesHashSearch(items.size(), reader.maxDoc());
        int duplicates = hashSearch ? searchHashes(source, items, progress) : passOverDocuments(source, reader, items,
                progress);
        LOGGER.info("{} duplicated {} found in {}ms", duplicates, hashSearch ? "items" : "docs",
                System.currentTimeMillis() - start);
        return duplicates;
    }

    /** The search of the hashes of the items in the index (few items). */
    private static int searchHashes(IPEDMultiSource source, List<IItemId> items, Progress progress)
            throws IOException {
        progress.setIndeterminate();
        Set<String> hashes = new HashSet<>();
        Set<IItemId> itemsWithHash = new HashSet<>();
        for (IItemId itemId : items) {
            String hash = hash(source, itemId);
            if (hash != null && !hash.isEmpty() && !EMPTY_DATA_HASHES.contains(hash)) {
                hashes.add(hash.toLowerCase());
                itemsWithHash.add(itemId);
            }
        }
        if (hashes.isEmpty()) {
            return 0;
        }
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        for (String hash : hashes) {
            query.add(new TermQuery(new Term(BasicProps.HASH, hash)), Occur.SHOULD);
        }
        MultiSearchResult result = new IPEDSearcher(source, query.build()).multiSearch();
        int duplicates = 0;
        for (IItemId duplicate : result.getIterator()) {
            if (!itemsWithHash.contains(duplicate)) {
                items.add(duplicate);
                duplicates++;
            }
        }
        return duplicates;
    }

    /**
     * The hash of an item as the legacy reads it from the item of the index
     * ({@code IndexItem.getItem}: the stored hash, upper case), or
     * {@code null}.
     */
    private static String hash(IPEDMultiSource source, IItemId itemId) throws IOException {
        Document doc = source.getReader().document(source.getLuceneId(itemId), Set.of(BasicProps.HASH));
        String hash = doc.get(BasicProps.HASH);
        return hash == null ? null : hash.toUpperCase();
    }

    /** The pass over the hash doc values of every document (many items). */
    private static int passOverDocuments(IPEDMultiSource source, LeafReader reader, List<IItemId> items,
            Progress progress) throws IOException {
        SortedDocValues hashValues = reader.getSortedDocValues(BasicProps.HASH);
        if (hashValues == null) {
            // no item of the case has a hash
            return 0;
        }
        long max = (long) items.size() + reader.maxDoc();
        long step = Math.max(1, max / 100);
        long done = 0;
        progress.setMaximum(max);

        int emptyDataOrd = emptyDataHashOrd(hashValues);
        int emptyValueOrd = hashValues.lookupTerm(new BytesRef(""));
        if (emptyValueOrd < 0) {
            emptyValueOrd = -1;
        }
        BitSet hashOrds = new BitSet(hashValues.getValueCount());
        BitSet selectedDocs = new BitSet(reader.maxDoc());
        // index order: the doc values only move forward (DV-53)
        int[] luceneIds = new int[items.size()];
        for (int i = 0; i < luceneIds.length; i++) {
            luceneIds[i] = source.getLuceneId(items.get(i));
        }
        Arrays.sort(luceneIds);
        for (int luceneId : luceneIds) {
            int ord = DocValuesUtil.getOrd(hashValues, luceneId);
            if (ord > emptyValueOrd && ord != emptyDataOrd) {
                hashOrds.set(ord);
            }
            selectedDocs.set(luceneId);
            if (++done % step == 0) {
                progress.setProgress(done);
            }
            if (progress.isCanceled()) {
                return 0;
            }
        }

        // a new instance to read from the first document again
        hashValues = reader.getSortedDocValues(BasicProps.HASH);
        List<IItemId> found = new ArrayList<>();
        PrimitiveIterator.OfInt docs = source.getLuceneIdStream().iterator();
        try {
            while (docs.hasNext()) {
                int doc = docs.nextInt();
                int ord = DocValuesUtil.getOrd(hashValues, doc);
                if (ord != -1 && hashOrds.get(ord) && !selectedDocs.get(doc)) {
                    found.add(source.getItemId(doc));
                }
                if (++done % step == 0) {
                    progress.setProgress(done);
                }
                if (progress.isCanceled()) {
                    break;
                }
            }
        } finally {
            items.addAll(found);
        }
        return found.size();
    }

    /**
     * The doc values ordinal of the hash of empty data (MD5, else SHA-1, else
     * SHA-256), or a negative value when the case has none of them (legacy
     * {@code getEmptyDataHashOrd}).
     */
    private static int emptyDataHashOrd(SortedDocValues hashValues) throws IOException {
        int ord = -1;
        for (String hash : EMPTY_DATA_HASHES) {
            ord = hashValues.lookupTerm(new BytesRef(hash));
            if (ord >= 0) {
                return ord;
            }
        }
        return ord;
    }

    private static String emptyDataHash(String algorithm) {
        try {
            byte[] digest = MessageDigest.getInstance(algorithm).digest("".getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().withUpperCase().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Missing digest algorithm " + algorithm, e);
        }
    }
}
