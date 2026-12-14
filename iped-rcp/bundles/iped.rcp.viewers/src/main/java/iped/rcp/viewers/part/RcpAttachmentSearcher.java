package iped.rcp.viewers.part;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.lucene.DocValuesUtil;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.properties.BasicProps;
import iped.rcp.core.session.ICaseSessionManager;
import iped.viewers.api.AttachmentSearcher;

/**
 * {@link AttachmentSearcher} of the RCP viewer host (task T020): resolves
 * chat/e-mail attachment references through the open case session — the same
 * engine search path as the legacy {@code AttachmentSearcherImpl}, without
 * the {@code App} singleton.
 *
 * <p>
 * Task T134 ports the selection cache of the legacy searcher
 * ({@code AttachmentSearcherImpl.updateSelectionCache},
 * {@code AttachmentSearcherImpl.java:96-151}): before each load of a chat or a
 * preview with links, {@link #updateSelectionCache()} goes once over the items
 * of the case and keeps the hashes of the checked ones, read from the doc
 * values of the hash field; the check boxes of the page then ask
 * {@link #isChecked(String)} for every hash at once
 * ({@code __ipedCheckedOf}), with no search per hash. As in the legacy, a hash
 * is checked when any item with it is checked. The cache is a snapshot of the
 * load; {@link #invalidateSelectionCache()} marks it stale when the checked
 * state changes, and the owner builds it again before it reads it once more
 * (a page loaded again).
 *
 * <p>
 * Threads: the searches and the cache build read the index (off the UI
 * thread); {@link #isChecked(String)} only reads the snapshot, so any thread.
 */
public class RcpAttachmentSearcher implements AttachmentSearcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(RcpAttachmentSearcher.class);

    private final ICaseSessionManager sessionManager;

    /** The hashes of the checked items when the cache was last built; immutable. */
    private volatile Set<String> checkedHashes = Set.of();
    /** The checked state changed since the cache was last built. */
    private volatile boolean stale = true;

    public RcpAttachmentSearcher(ICaseSessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    @Override
    public File getTmpFile(String luceneQuery) {
        IItem item = getItem(luceneQuery);
        if (item == null) {
            return null;
        }
        try {
            return item.getTempFile();
        } catch (IOException e) {
            LOGGER.warn("Error materializing attachment for query {}", luceneQuery, e);
            return null;
        }
    }

    @Override
    public IItem getItem(String luceneQuery) {
        List<IItem> items = getItems(luceneQuery);
        return items.isEmpty() ? null : items.get(0);
    }

    @Override
    public List<IItem> getItems(String luceneQuery) {
        List<IItem> items = new ArrayList<>();
        IPEDMultiSource source = source();
        if (source == null) {
            return items;
        }
        try {
            MultiSearchResult result = new IPEDSearcher(source, luceneQuery).multiSearch();
            for (IItemId itemId : result.getIterator()) {
                IItem item = source.getItemByItemId(itemId);
                if (item != null) {
                    items.add(item);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Attachment query failed: {}", luceneQuery, e);
        }
        return items;
    }

    /**
     * The items {@code luceneQuery} finds in the open case (the attachment of a
     * check box of a chat, legacy {@code AttachmentSearcherImpl.checkItem}),
     * in the order of the search; empty without a case or for a query that
     * cannot run. Reads the index: never on the UI thread.
     */
    public List<IItemId> itemIdsOf(String luceneQuery) {
        List<IItemId> ids = new ArrayList<>();
        IPEDMultiSource source = source();
        if (source == null || luceneQuery == null) {
            return ids;
        }
        try {
            MultiSearchResult result = new IPEDSearcher(source, luceneQuery).multiSearch();
            for (IItemId itemId : result.getIterator()) {
                ids.add(itemId);
            }
        } catch (Exception e) {
            LOGGER.warn("Attachment query failed: {}", luceneQuery, e);
        }
        return ids;
    }

    @Override
    public void checkItem(String luceneQuery, boolean checked) {
        IPEDMultiSource source = source();
        if (source == null) {
            return;
        }
        try {
            MultiSearchResult result = new IPEDSearcher(source, luceneQuery).multiSearch();
            for (IItemId itemId : result.getIterator()) {
                source.getMultiBookmarks().setChecked(checked, itemId);
            }
            source.getMultiBookmarks().saveState();
        } catch (Exception e) {
            LOGGER.warn("Error checking items of query {}", luceneQuery, e);
        }
    }

    /**
     * Whether an item with the hash {@code hash} was checked when the cache was
     * last built (legacy {@code AttachmentSearcherImpl.isChecked}: the
     * ordinal of the hash in the set of the checked ones). The hash is
     * compared as the page and the doc values write it (upper case). Any
     * thread.
     */
    @Override
    public boolean isChecked(String hash) {
        return hash != null && checkedHashes.contains(hash);
    }

    /**
     * The hash of an item, read from the doc values of the hash field (legacy
     * {@code AttachmentSearcherImpl.getHash}), or {@code null}. Reads the
     * index.
     */
    @Override
    public String getHash(IItemId itemId) {
        IPEDMultiSource source = source();
        if (source == null || itemId == null) {
            return null;
        }
        try {
            SortedDocValues values = source.getAtomicReader().getSortedDocValues(BasicProps.HASH);
            if (values == null) {
                return null;
            }
            int luceneId = source.getLuceneId(itemId);
            return luceneId < 0 ? null : DocValuesUtil.getVal(values, luceneId);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Hash of item {} unavailable: {}", itemId, e.toString());
            return null;
        }
    }

    /**
     * Builds the cache of the checked hashes again (legacy
     * {@code AttachmentSearcherImpl.updateSelectionCache}): every item of the
     * case, in index order, and the doc value of the hash of the checked ones.
     * Without a case, or with no item checked, the cache is empty. Reads the
     * index: never on the UI thread.
     */
    @Override
    public void updateSelectionCache() {
        stale = false;
        IPEDMultiSource source = source();
        if (source == null) {
            checkedHashes = Set.of();
            return;
        }
        try {
            checkedHashes = Set.copyOf(checkedHashesOf(source));
        } catch (IOException | RuntimeException e) {
            // the session closed or was swapped meanwhile: nothing is shown checked
            LOGGER.debug("Selection cache of the attachments not built: {}", e.toString());
            checkedHashes = Set.of();
        }
    }

    /** The hashes of the checked items of {@code source}. */
    static Set<String> checkedHashesOf(IPEDMultiSource source) throws IOException {
        IMultiBookmarks marks = source.getMultiBookmarks();
        if (marks.getTotalChecked() == 0) {
            return Set.of();
        }
        LeafReader reader = source.getAtomicReader();
        SortedDocValues values = reader.getSortedDocValues(BasicProps.HASH);
        if (values == null) {
            return Set.of();
        }
        BitSet ords = new BitSet();
        source.getLuceneIdStream().forEach(luceneId -> {
            if (marks.isChecked(source.getItemId(luceneId))) {
                int ord = DocValuesUtil.getOrd(values, luceneId);
                if (ord > -1) {
                    ords.set(ord);
                }
            }
        });
        Set<String> hashes = new HashSet<>();
        for (int ord = ords.nextSetBit(0); ord >= 0; ord = ords.nextSetBit(ord + 1)) {
            hashes.add(values.lookupOrd(ord).utf8ToString());
        }
        return hashes;
    }

    /** Marks the cache stale: the checked state changed after it was built. Any thread. */
    public void invalidateSelectionCache() {
        stale = true;
    }

    /** Whether the cache was built and the checked state did not change since. Any thread. */
    public boolean isSelectionCacheCurrent() {
        return !stale;
    }

    @Override
    public String escapeQuery(String query) {
        return QueryBuilder.escape(query);
    }

    private IPEDMultiSource source() {
        return sessionManager.getSession() == null ? null : sessionManager.getSession().getSource();
    }
}
