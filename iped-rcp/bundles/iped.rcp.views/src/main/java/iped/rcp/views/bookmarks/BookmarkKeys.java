package iped.rcp.views.bookmarks;

import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Event;

/**
 * Which keys can be quick bookmark keys (task T108, inventory KB-04): the
 * rules of the legacy {@code BookmarksManager.keyPressed}
 * ({@code iped-app/src/main/java/iped/app/ui/BookmarksManager.java:608-640}),
 * shared by the bookmark manager, where the selected bookmark gets the typed
 * key, and by the results table and the gallery, where the key of a bookmark
 * adds the highlighted items to it and Alt+key removes them
 * ({@code ResultKeyActions}).
 *
 * <p>
 * A key is an SWT accelerator: the modifier bits of a key event plus its key
 * code (letters in lower case), as {@link #accelerator(Event)} builds it. The
 * case keeps it as the key stroke of the legacy manager
 * ({@code BookmarkService.setKey}).
 *
 * <p>
 * Reserved keys: Ctrl+B (bookmark manager) and Ctrl+C (copy), and Space, R,
 * P, F and D with any modifier (the checked-state shortcuts), as in the legacy
 * manager; Ctrl+Q and Ctrl+W, which the legacy UI takes before any list sees
 * them ({@code App.java:899-929}; Ctrl+Q also exits the RCP); and, in the
 * manager, the keys of the key bindings of the application model, which never
 * reach the results views. The legacy manager ignores Ctrl+Q and Ctrl+W
 * silently, the RCP warns as for the other reserved keys. Ctrl stands for
 * {@code SWT.MOD1} too (Command on macOS), the modifier of the RCP shortcuts.
 */
public final class BookmarkKeys {

    /** What a key typed in the bookmark list of the manager does. */
    public enum ListKey {
        /** A modifier alone or a selection key of the list: the list keeps it. */
        IGNORED,
        /** The key of another action: the manager warns ({@code KeyStrokeAlert4}). */
        RESERVED,
        /** A key the selected bookmark may get. */
        CANDIDATE
    }

    /** Selection and navigation keys of the list, the table and the gallery, with any modifier. */
    private static final Set<Integer> NAVIGATION_KEYS = Set.of(SWT.ARROW_LEFT, SWT.ARROW_RIGHT, SWT.ARROW_UP,
            SWT.ARROW_DOWN, SWT.HOME, SWT.END, SWT.PAGE_UP, SWT.PAGE_DOWN);

    /** Keys of the checked-state shortcuts, with any modifier: Space and R, P, F, D. */
    private static final Set<Integer> CHECK_KEYS = Set.of((int) ' ', (int) 'r', (int) 'p', (int) 'f', (int) 'd');

    /** Keys of the Ctrl shortcuts of other actions. */
    private static final Set<Integer> CTRL_KEYS = Set.of((int) 'b', (int) 'c', (int) 'q', (int) 'w');

    private BookmarkKeys() {
    }

    /** The accelerator of a key event: its modifier bits plus its key code. */
    public static int accelerator(Event event) {
        return (event.stateMask & SWT.MODIFIER_MASK) | event.keyCode;
    }

    /** Whether the accelerator has Alt, which removes from the bookmark of the key. */
    public static boolean hasAlt(int accelerator) {
        return (accelerator & SWT.ALT) != 0;
    }

    /**
     * What a key typed in the bookmark list of the manager does, in the order
     * of the legacy checks ({@code BookmarksManager.java:612-636}).
     *
     * @param boundAccelerators accelerators of the key bindings of the
     *                          application model ({@link BoundKeys})
     */
    public static ListKey classifyListKey(int accelerator, Set<Integer> boundAccelerators) {
        int key = key(accelerator);
        if (key == 0) {
            return ListKey.IGNORED;
        }
        boolean ctrl = (accelerator & (SWT.CTRL | SWT.MOD1)) != 0;
        if (ctrl && CTRL_KEYS.contains(key)) {
            return ListKey.RESERVED;
        }
        if ((ctrl && key == 'a') || NAVIGATION_KEYS.contains(key)) {
            return ListKey.IGNORED;
        }
        if (CHECK_KEYS.contains(key) || boundAccelerators.contains(normalize(accelerator))) {
            return ListKey.RESERVED;
        }
        return ListKey.CANDIDATE;
    }

    /**
     * Whether a key typed in the results table or the gallery may be the key
     * of a bookmark: the keys the legacy manager can give a bookmark, with or
     * without Alt ({@code BookmarksManager.java:612-640}).
     */
    public static boolean isQuickKeyCandidate(int accelerator) {
        return classifyListKey(accelerator, Set.of()) == ListKey.CANDIDATE;
    }

    /**
     * The accelerator with its key as SWT key events report it: letters in
     * lower case (accelerators of key bindings name them in upper case).
     */
    public static int normalize(int accelerator) {
        int key = key(accelerator);
        if (key <= Character.MAX_VALUE && Character.isUpperCase(key)) {
            return (accelerator & SWT.MODIFIER_MASK) | Character.toLowerCase(key);
        }
        return accelerator;
    }

    /** The key of an accelerator without its modifiers; 0 for a modifier key alone. */
    private static int key(int accelerator) {
        return accelerator & ~SWT.MODIFIER_MASK;
    }
}
