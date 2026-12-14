package iped.rcp.core.items;

import java.util.Objects;

import iped.rcp.api.SelectionContext;

/**
 * Where the content viewers scroll to when they show the item of one selection
 * (task T134, inventory TA-05 and TA-06): the counterpart of the legacy
 * {@code HtmlLinkViewer.setElementNameToScroll} and
 * {@code setElementIDToScroll}, which the "referenced by" table
 * ({@code ReferencedByTableModel.java:61-75}: the entry of the item in the
 * preview of a {@code known.met}, of an Ares or Shareaza library, or the check
 * box of the attachment in a chat) and "go to chat"
 * ({@code MenuListener.java:476-491}: the message in the chat) set right
 * before the item was loaded.
 *
 * <p>
 * The view that publishes a selection puts the request in the application
 * context under {@link #KEY} right before it sets the selection
 * ({@code UiEventTopics.SELECTION_KEY}); the coordinator of the viewers takes
 * it when it resolves that very selection (the same object), and never for
 * another selection, so a request left in the context does nothing once a
 * newer selection comes. The views bundle never needs the viewers bundle for
 * it (rule (8) of the subsection "UI somente SWT/JFace" of tasks.md).
 *
 * <p>
 * The target travels in the input of the viewers as a text
 * ({@code ViewerInput.scrollTarget}): {@link #byId} or {@link #byName}, read
 * back by {@link #idOf} and {@link #nameOf}. Immutable; any thread.
 *
 * @param selection the selection the request is for
 * @param target    the target, as {@link #byId} or {@link #byName} wrote it
 */
public record ViewerScroll(SelectionContext selection, String target) {

    /** Key of the request in the application context. */
    public static final String KEY = "iped.rcp.viewers.scroll"; //$NON-NLS-1$

    private static final String ID_PREFIX = "id:"; //$NON-NLS-1$
    private static final String NAME_PREFIX = "name:"; //$NON-NLS-1$

    public ViewerScroll {
        Objects.requireNonNull(selection, "selection"); //$NON-NLS-1$
        Objects.requireNonNull(target, "target"); //$NON-NLS-1$
    }

    /**
     * A request for {@code selection} to scroll to {@code target}, or
     * {@code null} (no request) when {@code target} is {@code null}: the value
     * to put under {@link #KEY}, which also replaces an older request.
     */
    public static ViewerScroll of(SelectionContext selection, String target) {
        return target == null ? null : new ViewerScroll(selection, target);
    }

    /**
     * The target that {@code contextValue}, the value under {@link #KEY},
     * requests for {@code selection}, or {@code null} when it is no request
     * made for that very selection.
     */
    public static String targetOf(Object contextValue, SelectionContext selection) {
        if (selection != null && contextValue instanceof ViewerScroll request && request.selection() == selection) {
            return request.target();
        }
        return null;
    }

    /** The target of the element of the id {@code id} (legacy {@code setElementIDToScroll}), or {@code null}. */
    public static String byId(String id) {
        return id == null || id.isEmpty() ? null : ID_PREFIX + id;
    }

    /** The target of the first element of the name {@code name} (legacy {@code setElementNameToScroll}), or {@code null}. */
    public static String byName(String name) {
        return name == null || name.isEmpty() ? null : NAME_PREFIX + name;
    }

    /** The id of a target written by {@link #byId}, or {@code null}. */
    public static String idOf(String target) {
        return target != null && target.startsWith(ID_PREFIX) ? target.substring(ID_PREFIX.length()) : null;
    }

    /** The name of a target written by {@link #byName}, or {@code null}. */
    public static String nameOf(String target) {
        return target != null && target.startsWith(NAME_PREFIX) ? target.substring(NAME_PREFIX.length()) : null;
    }
}
