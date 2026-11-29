package iped.rcp.views.trees;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TreeViewer;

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
 */
final class TreeViewState {

    private final Function<Object, String> keyOf;
    private final Set<String> expanded = new HashSet<>();
    private final Set<String> selected = new HashSet<>();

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
        return state;
    }

    /** @return true when the element with the same key as {@code element} was expanded */
    boolean wasExpanded(Object element) {
        String key = keyOf.apply(element);
        return key != null && expanded.contains(key);
    }

    /**
     * Expands and selects, in the viewer's current input, the elements whose
     * keys were recorded. It only walks into recorded expanded elements, so it
     * lists no more children than the user had opened. UI thread; selection
     * events fire, so the caller mutes its listener.
     */
    void restore(TreeViewer viewer) {
        ITreeContentProvider provider = (ITreeContentProvider) viewer.getContentProvider();
        List<Object> expandedNow = new ArrayList<>();
        List<Object> selectedNow = new ArrayList<>();
        collect(provider, provider.getElements(viewer.getInput()), expandedNow, selectedNow);
        viewer.setExpandedElements(expandedNow.toArray());
        viewer.setSelection(new StructuredSelection(selectedNow));
    }

    private void collect(ITreeContentProvider provider, Object[] elements, List<Object> expandedNow,
            List<Object> selectedNow) {
        for (Object element : elements) {
            String key = keyOf.apply(element);
            if (key == null) {
                continue;
            }
            if (selected.contains(key)) {
                selectedNow.add(element);
            }
            if (expanded.contains(key)) {
                expandedNow.add(element);
                collect(provider, provider.getChildren(element), expandedNow, selectedNow);
            }
        }
    }

    private void addKey(Set<String> keys, Object element) {
        String key = keyOf.apply(element);
        if (key != null) {
            keys.add(key);
        }
    }
}
