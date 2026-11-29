package iped.rcp.views.trees;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.swt.widgets.TreeItem;

/**
 * Expansion and selection of a tree viewer, recorded by element key, so that
 * a part can rebuild its tree over a new model without collapsing what the
 * user opened or dropping what is selected. The tree parts rebuild on each
 * near-live reload (FR-029), where the model elements are new objects for
 * the same items.
 *
 * <p>
 * Keys must identify an element across models (a category name, an item's
 * evidence UUID and id); a {@code null} key is never matched. The tree
 * selection drives the part's filter, so a part restores it with its
 * selection listener muted: the filter it set before the rebuild stays valid.
 *
 * <p>
 * A top-level element opens as in a fresh tree (the parts' default,
 * {@code expandToLevel(2)}: the top-level elements expanded over their
 * children) unless the user collapsed it. An element that had no children
 * when the state was recorded could not be expanded at all (SWT does not
 * expand an item without children), which is not a choice of the user: that
 * is how every tree looks on the first, empty commit a near-live case opens
 * on (U4), and carrying it over would hide the evidence and the categories
 * behind the expanders at every later reload.
 */
final class TreeViewState {

    private final Function<Object, String> keyOf;
    private final Set<String> expanded = new HashSet<>();
    private final Set<String> selected = new HashSet<>();

    /** Top-level elements the user collapsed: they had child items but were not expanded. */
    private final Set<String> collapsed = new HashSet<>();

    private TreeViewState(Function<Object, String> keyOf) {
        this.keyOf = keyOf;
    }

    /** Records the expanded and selected elements of {@code viewer}. UI thread. */
    static TreeViewState capture(TreeViewer viewer, Function<Object, String> keyOf) {
        TreeViewState state = new TreeViewState(keyOf);
        for (Object element : viewer.getExpandedElements()) {
            state.addKey(state.expanded, element);
        }
        for (Object element : viewer.getStructuredSelection().toList()) {
            state.addKey(state.selected, element);
        }
        for (TreeItem item : viewer.getTree().getItems()) {
            // an item that was never expanded holds a placeholder child, so
            // only an item without any child item could not be expanded
            Object element = item.getData();
            if (element != null && !item.getExpanded() && item.getItemCount() > 0) {
                state.addKey(state.collapsed, element);
            }
        }
        return state;
    }

    /** @return true when the element with the same key as {@code element} was expanded */
    boolean wasExpanded(Object element) {
        String key = keyOf.apply(element);
        return key != null && expanded.contains(key);
    }

    /**
     * Expands and selects, in the viewer's current input, the elements whose
     * keys were recorded, and expands the top-level elements the user did not
     * collapse (see the class comment). Below the top level it only walks into
     * recorded expanded elements, so it lists no more children than the user
     * had opened. UI thread; selection events fire, so the caller mutes its
     * listener.
     */
    void restore(TreeViewer viewer) {
        ITreeContentProvider provider = (ITreeContentProvider) viewer.getContentProvider();
        List<Object> expandedNow = new ArrayList<>();
        List<Object> selectedNow = new ArrayList<>();
        for (Object element : provider.getElements(viewer.getInput())) {
            String key = keyOf.apply(element);
            if (key != null) {
                visit(provider, element, key, expanded.contains(key) || !collapsed.contains(key), expandedNow,
                        selectedNow);
            }
        }
        viewer.setExpandedElements(expandedNow.toArray());
        viewer.setSelection(new StructuredSelection(selectedNow));
    }

    private void collect(ITreeContentProvider provider, Object[] elements, List<Object> expandedNow,
            List<Object> selectedNow) {
        for (Object element : elements) {
            String key = keyOf.apply(element);
            if (key != null) {
                visit(provider, element, key, expanded.contains(key), expandedNow, selectedNow);
            }
        }
    }

    private void visit(ITreeContentProvider provider, Object element, String key, boolean expand,
            List<Object> expandedNow, List<Object> selectedNow) {
        if (selected.contains(key)) {
            selectedNow.add(element);
        }
        if (expand) {
            expandedNow.add(element);
            collect(provider, provider.getChildren(element), expandedNow, selectedNow);
        }
    }

    private void addKey(Set<String> keys, Object element) {
        String key = keyOf.apply(element);
        if (key != null) {
            keys.add(key);
        }
    }
}
