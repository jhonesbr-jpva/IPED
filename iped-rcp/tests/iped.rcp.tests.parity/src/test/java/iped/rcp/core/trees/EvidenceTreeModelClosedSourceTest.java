package iped.rcp.core.trees;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.lucene.index.MultiReader;
import org.apache.lucene.store.AlreadyClosedException;
import org.junit.jupiter.api.Test;

import iped.engine.data.IPEDMultiSource;
import iped.rcp.core.session.FakeSessionManager;

/**
 * An evidence tree model whose source was closed under it: the case was
 * closed or switched (Open Case, Recent Cases, the near-live open after New
 * Case), or a near-live reload retired the source, while the tree still
 * renders the model. Rendering reads the nodes lazily on the UI thread, so a
 * closed reader must read as an empty node, never as an
 * {@link AlreadyClosedException} thrown into the tree widget (seen at
 * {@code EvidenceTreePart.expandToLevel} in every full SWTBot run before the
 * fix). The children queries need a loaded engine configuration, so they are
 * left to the case-backed suites.
 */
class EvidenceTreeModelClosedSourceTest {

    @Test
    void nodesOfAClosedSourceReadAsEmpty() throws Exception {
        MultiReader reader = new MultiReader();
        IPEDMultiSource source = FakeSessionManager.source(reader);
        EvidenceTreeModel model = new EvidenceTreeModel(source);
        EvidenceTreeModel.Node node = model.new Node(0);
        reader.close();
        // precondition: the double really reads through a closed reader
        assertThrows(AlreadyClosedException.class, () -> reader.document(0));

        // the label provider and the children query both start here
        assertTrue(assertDoesNotThrow(node::getDoc).getFields().isEmpty(), "the document of a closed source");
        assertEquals("", node.getName(), "the label of a node whose source closed");
        assertNull(node.key(), "a node without stored fields has no key to carry across a reload");
    }
}
