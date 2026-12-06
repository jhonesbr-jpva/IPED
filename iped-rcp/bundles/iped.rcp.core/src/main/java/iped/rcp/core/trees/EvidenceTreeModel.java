package iped.rcp.core.trees;

import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.AlreadyClosedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IIPEDSource;
import iped.data.IItemId;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.engine.search.QueryBuilder;
import iped.engine.task.index.IndexItem;

/**
 * Headless evidence/filesystem tree model (task T027, FR-009/AR-01): port of
 * the legacy {@code TreeViewModel} queries — roots are {@code isRoot:true},
 * children are {@code parentId + evidenceUUID} restricted to folders or
 * items with children, sorted by name with a PRIMARY-strength collator. Also
 * builds the selection filter queries of the legacy {@code TreeListener}
 * (direct children listing vs recursive subtree).
 */
public class EvidenceTreeModel {

    private static final Logger LOGGER = LoggerFactory.getLogger(EvidenceTreeModel.class);

    private final IPEDMultiSource source;
    private final Collator collator;

    /** A filesystem node: global Lucene doc id + lazy stored document. */
    public class Node {

        public final int docId;
        private Document doc;
        private List<Node> children;

        Node(int docId) {
            this.docId = docId;
        }

        /**
         * The stored document, loaded on first use. Once the source is closed
         * (case closed or switched, or a near-live reload retired it) the
         * document cannot be read; the node then reads as empty instead of
         * failing the tree that renders it.
         */
        public Document getDoc() {
            if (doc == null) {
                try {
                    doc = source.getReader().document(docId);
                } catch (AlreadyClosedException e) {
                    LOGGER.debug("Tree node doc {} not loaded, its source was closed", docId);
                    doc = new Document();
                } catch (IOException e) {
                    LOGGER.warn("Error loading tree node doc {}", docId, e);
                    doc = new Document();
                }
            }
            return doc;
        }

        public String getName() {
            String name = getDoc().get(IndexItem.NAME);
            return name != null ? name : "";
        }

        /**
         * The node's item, resolved through the source this node was listed
         * from: {@link #docId} is a doc id of that source's reader and may
         * point to another document in a source reopened by a near-live
         * reload. The returned id itself is stable across reloads.
         */
        public IItemId getItemId() {
            return source.getItemId(docId);
        }

        /**
         * Identity of the node's item that survives a reopen of the source
         * (unlike {@link #docId}, a Lucene doc id that segment merges
         * renumber): the evidence UUID and the item id, which together also
         * tell apart the items of a multicase. Used to keep the expansion and
         * the selection of a tree rebuilt on a near-live reload.
         *
         * @return the key, or null when the document lacks these fields
         */
        public String key() {
            Document document = getDoc();
            String evidence = document.get(IndexItem.EVIDENCE_UUID);
            String id = document.get(IndexItem.ID);
            return evidence == null || id == null ? null : evidence + '/' + id;
        }

        /** Lazy children (legacy listSubItens query), computed once. */
        public List<Node> getChildren() {
            if (children == null) {
                Document document = getDoc();
                String parentId = document.get(IndexItem.ID);
                String sourceUUID = document.get(IndexItem.EVIDENCE_UUID);
                String textQuery = "(" + IndexItem.PARENTID + ":" + parentId + " && " + IndexItem.EVIDENCE_UUID + ":"
                        + sourceUUID + ") && (" + IndexItem.ISDIR + ":true || " + IndexItem.HASCHILD + ":true)";
                children = searchNodes(textQuery);
            }
            return children;
        }
    }

    public EvidenceTreeModel(IPEDMultiSource source) {
        this.source = source;
        this.collator = Collator.getInstance();
        this.collator.setStrength(Collator.PRIMARY);
    }

    /**
     * The doc ids of the nodes from the evidence root down to the parent of
     * {@code item}, root first (task T153, "Go to parent"; legacy
     * {@code TreeListener.navigateToParent}): each document's
     * {@code parentId} read in its own case and made global with the base of
     * that case. Empty for an evidence root.
     *
     * @throws IOException
     *             when a document cannot be read
     * @throws IllegalStateException
     *             when a parent is not in the index (legacy message)
     */
    public List<Integer> parentPath(IItemId item) throws IOException {
        LinkedList<Integer> path = new LinkedList<>();
        int docId = source.getLuceneId(item);
        if (docId < 0) {
            throw new IllegalStateException("Item " + item + " not found in the index");
        }
        String parentId;
        do {
            Document document = source.getReader().document(docId);
            parentId = document.get(IndexItem.PARENTID);
            if (parentId != null) {
                IIPEDSource atomic = source.getAtomicSource(docId);
                int parentDoc = atomic.getLuceneId(Integer.parseInt(parentId));
                if (parentDoc == -1) {
                    throw new IllegalStateException("Parent with id = " + parentId + " not found in the index");
                }
                docId = parentDoc + source.getBaseLuceneId(atomic);
                path.addFirst(docId);
            }
        } while (parentId != null);
        return path;
    }

    /** Evidence roots ({@code isRoot:true}), name-sorted (legacy root query). */
    public List<Node> getRoots() {
        return searchNodes(IndexItem.ISROOT + ":true");
    }

    /**
     * Filter query for the selected nodes, non-recursive (legacy
     * {@code TreeListener.treeQuery}: direct children of each selection).
     */
    public Query directChildrenQuery(List<Node> selection) {
        StringBuilder textQuery = new StringBuilder();
        for (Node node : selection) {
            Document doc = node.getDoc();
            textQuery.append('(').append(IndexItem.PARENTID).append(':').append(doc.get(IndexItem.ID)).append(" && ")
                    .append(IndexItem.EVIDENCE_UUID).append(':').append(doc.get(IndexItem.EVIDENCE_UUID))
                    .append(") ");
        }
        try {
            return new QueryBuilder(source).getQuery(textQuery.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Error building tree filter query", e);
        }
    }

    /**
     * Filter query for the selected nodes, recursive (legacy
     * {@code TreeListener.recursiveTreeQuery}: whole subtree via parentIds).
     */
    public Query recursiveQuery(List<Node> selection) {
        BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (Node node : selection) {
            Document doc = node.getDoc();
            BooleanQuery.Builder subQuery = new BooleanQuery.Builder();
            subQuery.add(new TermQuery(new Term(IndexItem.PARENTIDs, doc.get(IndexItem.ID))), Occur.MUST);
            subQuery.add(new TermQuery(new Term(IndexItem.EVIDENCE_UUID, doc.get(IndexItem.EVIDENCE_UUID))),
                    Occur.MUST);
            builder.add(subQuery.build(), Occur.SHOULD);
        }
        return builder.build();
    }

    private List<Node> searchNodes(String textQuery) {
        try {
            IPEDSearcher searcher = new IPEDSearcher(source, textQuery);
            searcher.setTreeQuery(true);
            MultiSearchResult result = searcher.multiSearch();

            List<Integer> docIds = new ArrayList<>(result.getLength());
            for (IItemId item : result.getIterator()) {
                docIds.add(source.getLuceneId(item));
            }
            docIds.sort(nameComparator());

            List<Node> nodes = new ArrayList<>(docIds.size());
            for (int docId : docIds) {
                nodes.add(new Node(docId));
            }
            return nodes;
        } catch (Exception e) {
            if (isClosedSource(e)) {
                // case closed or switched, or the source retired by a
                // near-live reload: the part replaces this model
                LOGGER.debug("Evidence tree nodes not listed, the source was closed");
            } else {
                LOGGER.error("Error listing evidence tree nodes", e);
            }
            return List.of();
        }
    }

    /** True when {@code failure} comes from reading an already closed index reader. */
    private static boolean isClosedSource(Throwable failure) {
        Throwable t = failure;
        for (int depth = 0; t != null && depth < 16; depth++, t = t.getCause()) {
            if (t instanceof AlreadyClosedException) {
                return true;
            }
        }
        return false;
    }

    private Comparator<Integer> nameComparator() {
        final Set<String> fields = new HashSet<>();
        fields.add(IndexItem.NAME);
        return (a, b) -> {
            try {
                Document doc1 = source.getReader().document(a, fields);
                Document doc2 = source.getReader().document(b, fields);
                return collator.compare(String.valueOf(doc1.get(IndexItem.NAME)),
                        String.valueOf(doc2.get(IndexItem.NAME)));
            } catch (IOException e) {
                return 0;
            }
        };
    }
}
