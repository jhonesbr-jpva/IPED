package iped.rcp.tests.swtbot;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.BytesRef;

import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.task.HashTask;
import iped.engine.task.index.IndexItem;
import iped.engine.task.jumplist.JumpListTask;
import iped.exception.ParseException;
import iped.exception.QueryNodeException;
import iped.parsers.ares.AresParser;
import iped.parsers.emule.KnownMetParser;
import iped.parsers.shareaza.ShareazaLibraryDatParser;
import iped.properties.BasicProps;
import iped.properties.ExtraProperties;

/**
 * The related items of the legacy UI, the oracle of the tables of related
 * items and of the check keys of the RCP (task T151, inventory TA-01..TA-04
 * and KB-05): the queries of the legacy table models and the listing of
 * {@code BaseTableModel.listItems}.
 * <ul>
 * <li>the subitems, the parent and the duplicates are copies of
 * {@code SubitemTableModel.createQuery}, {@code ParentTableModel.createQuery}
 * and {@code DuplicatesTableModel.createQuery}, which read only the document
 * (task T207: this bundle no longer reaches the legacy models through the
 * iped-app classes jar of the {@code iped.rcp.libs} wrapper, which leaves it
 * in task T144); {@code LegacyRelatedQueriesCopiesTest} of the parity harness
 * compiles this file and compares the three copies with the legacy models,
 * whose jar is on its test class path;</li>
 * <li>the references and the referenced-by items are copies of
 * {@code ReferencingTableModel.createQuery} and
 * {@code ReferencedByTableModel.createQuery} with the case source in place of
 * {@code App.get().appCase}: the legacy methods would create the Swing
 * application window.</li>
 * </ul>
 * The copies keep the code of the legacy methods as it is.
 */
final class LegacyRelatedQueries {

    private LegacyRelatedQueries() {
    }

    /** Copy of {@code SubitemTableModel.createQuery}, {@code SubitemTableModel.java:54-64}. */
    static Query subitems(Document doc) {

        String id = doc.get(BasicProps.ID);
        String sourceUUID = doc.get(BasicProps.EVIDENCE_UUID);

        BooleanQuery.Builder queryBuilder = new BooleanQuery.Builder();
        queryBuilder.add(IntPoint.newExactQuery(BasicProps.PARENTID, Integer.parseInt(id)), Occur.MUST);
        queryBuilder.add(new TermQuery(new Term(BasicProps.EVIDENCE_UUID, sourceUUID)), Occur.MUST);

        return queryBuilder.build();
    }

    /**
     * Copy of {@code ParentTableModel.createQuery},
     * {@code ParentTableModel.java:64-78}: {@code null} for an item without
     * parent.
     */
    static Query parent(Document doc) {

        String parentId = doc.get(BasicProps.PARENTID);
        if (parentId == null) {
            return null;
        }

        String sourceUUID = doc.get(BasicProps.EVIDENCE_UUID);

        BooleanQuery.Builder queryBuilder = new BooleanQuery.Builder();
        queryBuilder.add(IntPoint.newExactQuery(BasicProps.ID, Integer.parseInt(parentId)), Occur.MUST);
        queryBuilder.add(new TermQuery(new Term(BasicProps.EVIDENCE_UUID, sourceUUID)), Occur.MUST);

        return queryBuilder.build();
    }

    /**
     * Copy of {@code DuplicatesTableModel.createQuery},
     * {@code DuplicatesTableModel.java:75-92}: {@code null} for an item without
     * hash. The hash is lower-cased in the default locale, as in the legacy.
     */
    static Query duplicates(Document doc) {
        String hash = doc.get(IndexItem.HASH);
        if (StringUtils.isBlank(hash)) {
            return null;
        }

        String id = doc.get(IndexItem.ID);
        String sourceUUID = doc.get(IndexItem.EVIDENCE_UUID);

        BooleanQuery.Builder queryBuilder = new BooleanQuery.Builder();
        queryBuilder.add(new TermQuery(new Term(IndexItem.HASH, hash.toLowerCase())), Occur.MUST);
        queryBuilder.add(new BooleanClause(new BooleanQuery.Builder()
                .add(IntPoint.newExactQuery(IndexItem.ID, Integer.parseInt(id)), Occur.MUST)
                .add(new TermQuery(new Term(IndexItem.EVIDENCE_UUID, sourceUUID)), Occur.MUST)
                .build(), Occur.MUST_NOT));

        return queryBuilder.build();
    }

    /** Copy of {@code ReferencingTableModel.createQuery}, {@code ReferencingTableModel.java:65-117}. */
    static Query referencing(IPEDMultiSource source, Document doc) {
        BooleanQuery.Builder queryBuilder = new BooleanQuery.Builder();

        // linkedItems queries
        String[] linkedItems = doc.getValues(ExtraProperties.LINKED_ITEMS);
        if (linkedItems.length > 0) {
            QueryBuilder b = new QueryBuilder(source);
            for (String q : linkedItems) {
                try {
                    queryBuilder.add(b.getQuery(q), Occur.SHOULD);
                } catch (ParseException | QueryNodeException e) {
                    // the legacy model prints the stack trace and goes on
                }
            }
        }

        // sharedHashes
        String[] sharedHashes = doc.getValues(ExtraProperties.SHARED_HASHES);
        if (sharedHashes.length > 0) {
            String field;
            String mediaType = doc.get(BasicProps.CONTENTTYPE);
            if (KnownMetParser.isKnownMetMimeType(mediaType)) {
                field = HashTask.HASH.EDONKEY.toString();
            } else if (AresParser.ARES_MIME_TYPE.equals(mediaType)) {
                field = HashTask.HASH.SHA1.toString();
            } else if (ShareazaLibraryDatParser.LIBRARY_DAT_MIME_TYPE.equals(mediaType)) {
                field = HashTask.HASH.MD5.toString();
            } else {
                field = BasicProps.HASH;
            }

            Set<BytesRef> hashes = Arrays.asList(sharedHashes).stream().filter(StringUtils::isNotBlank)
                    .map(h -> new BytesRef(h)).collect(Collectors.toSet());
            queryBuilder.add(new TermInSetQuery(field, hashes), Occur.SHOULD);
        }

        // ufed:jumpTargets
        String[] jumpTargets = doc.getValues(ExtraProperties.UFED_JUMP_TARGETS);
        for (String jumpTarget : jumpTargets) {
            queryBuilder.add(new TermQuery(new Term(ExtraProperties.UFED_ID, jumpTarget)), Occur.SHOULD);
        }

        // ufed:file_id
        String fileId = doc.get(ExtraProperties.UFED_FILE_ID);
        if (StringUtils.isNotBlank(fileId)) {
            queryBuilder.add(new TermQuery(new Term(ExtraProperties.UFED_ID, fileId)), Occur.SHOULD);
        }

        // don't reference itself
        queryBuilder.add(IntPoint.newExactQuery(BasicProps.ID, Integer.parseInt(doc.get(BasicProps.ID))),
                Occur.MUST_NOT);

        return queryBuilder.build();
    }

    /** Copy of {@code ReferencedByTableModel.createQuery}, {@code ReferencedByTableModel.java:82-139}. */
    static Query referencedBy(IPEDMultiSource source, Document doc) {
        BooleanQuery.Builder queryBuilder = new BooleanQuery.Builder();
        QueryBuilder b = new QueryBuilder(source);

        // hashes
        String md5 = doc.get(HashTask.HASH.MD5.toString());
        String sha1 = doc.get(HashTask.HASH.SHA1.toString());
        String sha256 = doc.get(HashTask.HASH.SHA256.toString());
        String edonkey = doc.get(HashTask.HASH.EDONKEY.toString());
        String hashes = Arrays.asList(md5, sha1, sha256, edonkey).stream().filter(StringUtils::isNotBlank)
                .collect(Collectors.joining(" "));
        if (!hashes.isEmpty()) {
            try {
                queryBuilder.add(b.getQuery(ExtraProperties.LINKED_ITEMS + ":(" + hashes + ") "), Occur.SHOULD);
                queryBuilder.add(b.getQuery(ExtraProperties.SHARED_HASHES + ":(" + hashes + ")"), Occur.SHOULD);
            } catch (ParseException | QueryNodeException e) {
                // the legacy model prints the stack trace and goes on
            }
        }

        // trackId
        String trackId = doc.get(BasicProps.TRACK_ID);
        if (StringUtils.isNotBlank(trackId)) {
            String trackIdQuery = QueryBuilder.escape(BasicProps.TRACK_ID + ":" + trackId);
            try {
                queryBuilder.add(b.getQuery(ExtraProperties.LINKED_ITEMS + ":\"" + trackIdQuery + "\""),
                        Occur.SHOULD);
            } catch (ParseException | QueryNodeException e) {
                // the legacy model prints the stack trace and goes on
            }
        }

        // jumpList:ids
        String[] appIds = doc.getValues(JumpListTask.JUMPLIST_PROGRAM_APP_IDS);
        for (String appId : appIds) {
            String appIdQuery = QueryBuilder.escape(JumpListTask.JUMPLIST_PROGRAM_APP_IDS) + ":" + appId;
            try {
                queryBuilder.add(b.getQuery(ExtraProperties.LINKED_ITEMS + ":\"" + appIdQuery + "\""),
                        Occur.SHOULD);
            } catch (ParseException | QueryNodeException e) {
                // the legacy model prints the stack trace and goes on
            }
        }

        // ufed:id
        String ufedId = doc.get(ExtraProperties.UFED_ID);
        if (StringUtils.isNotBlank(ufedId)) {
            queryBuilder.add(new TermQuery(new Term(ExtraProperties.UFED_JUMP_TARGETS, ufedId)), Occur.SHOULD);
            queryBuilder.add(new TermQuery(new Term(ExtraProperties.UFED_FILE_ID, ufedId)), Occur.SHOULD);
            try {
                queryBuilder.add(b.getQuery(ExtraProperties.LINKED_ITEMS + ":\"" + ufedId + "\""), Occur.SHOULD);
            } catch (ParseException | QueryNodeException e) {
                // the legacy model prints the stack trace and goes on
            }
        }

        // don't be referenced by itself
        queryBuilder.add(IntPoint.newExactQuery(BasicProps.ID, Integer.parseInt(doc.get(BasicProps.ID))),
                Occur.MUST_NOT);

        return queryBuilder.build();
    }

    /**
     * The rows of a legacy table of related items ({@code BaseTableModel.listItems}):
     * the query sorted by {@code sortField} ({@code BaseTableModel.sortResultsBy}:
     * the name, the path for the duplicates), not rewritten; empty for a
     * {@code null} query.
     */
    static List<IItemId> list(IPEDMultiSource source, Query query, String sortField) throws IOException {
        if (query == null) {
            return List.of();
        }
        IPEDSearcher task = new IPEDSearcher(source, query, sortField);
        task.setRewritequery(false);
        MultiSearchResult result = task.multiSearch();
        List<IItemId> items = new ArrayList<>(result.getLength());
        for (int i = 0; i < result.getLength(); i++) {
            items.add(result.getItem(i));
        }
        return items;
    }

    /**
     * The items a legacy check key adds to the highlighted item
     * ({@code ResultTableListener.itemSelectionAndResultsByQuery}): the query
     * run in the engine order, not rewritten; empty for a {@code null} query.
     */
    static List<IItemId> checkedWith(IPEDMultiSource source, Query query) throws IOException {
        if (query == null) {
            return List.of();
        }
        IPEDSearcher task = new IPEDSearcher(source, query);
        task.setRewritequery(false);
        MultiSearchResult result = task.multiSearch();
        List<IItemId> items = new ArrayList<>(result.getLength());
        for (int i = 0; i < result.getLength(); i++) {
            items.add(result.getItem(i));
        }
        return items;
    }
}
