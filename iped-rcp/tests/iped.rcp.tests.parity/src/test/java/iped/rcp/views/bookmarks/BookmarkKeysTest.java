package iped.rcp.views.bookmarks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Event;
import org.junit.jupiter.api.Test;

import iped.rcp.views.bookmarks.BookmarkKeys.ListKey;

/**
 * Headless unit test of {@link BookmarkKeys} (task T108, inventory KB-04):
 * the keys the bookmark manager gives to a bookmark and the keys the results
 * views look up, by the rules of the legacy
 * {@code BookmarksManager.keyPressed} ({@code BookmarksManager.java:608-640}).
 */
class BookmarkKeysTest {

    private static ListKey list(int accelerator) {
        return BookmarkKeys.classifyListKey(accelerator, Set.of());
    }

    @Test
    void theAcceleratorOfAnEventKeepsTheModifiersAndTheKeyCode() {
        Event event = new Event();
        event.keyCode = 'k';
        event.character = 0x0B;
        event.stateMask = SWT.CTRL | SWT.SHIFT | SWT.BUTTON1;
        assertEquals(SWT.CTRL | SWT.SHIFT | 'k', BookmarkKeys.accelerator(event), "mouse buttons are no modifier");
        event.keyCode = SWT.F9;
        event.stateMask = SWT.ALT;
        assertEquals(SWT.ALT | SWT.F9, BookmarkKeys.accelerator(event));
        assertTrue(BookmarkKeys.hasAlt(BookmarkKeys.accelerator(event)));
        assertFalse(BookmarkKeys.hasAlt(SWT.CTRL | 'k'));
    }

    @Test
    void modifiersAloneAndSelectionKeysStayWithTheList() {
        // SWT reports a modifier pressed alone by its bit as key code
        for (int modifier : new int[] { SWT.CTRL, SWT.SHIFT, SWT.ALT, SWT.COMMAND, SWT.ALT_GR, SWT.SHIFT | SWT.CTRL }) {
            assertEquals(ListKey.IGNORED, list(modifier), "modifier 0x" + Integer.toHexString(modifier));
        }
        for (int key : new int[] { SWT.ARROW_LEFT, SWT.ARROW_RIGHT, SWT.ARROW_UP, SWT.ARROW_DOWN, SWT.HOME, SWT.END,
                SWT.PAGE_UP, SWT.PAGE_DOWN }) {
            assertEquals(ListKey.IGNORED, list(key));
            assertEquals(ListKey.IGNORED, list(SWT.SHIFT | key), "with any modifier");
            assertEquals(ListKey.IGNORED, list(SWT.CTRL | key));
        }
        assertEquals(ListKey.IGNORED, list(SWT.CTRL | 'a'), "Ctrl+A selects all");
        assertEquals(ListKey.IGNORED, list(SWT.MOD1 | 'a'));
        assertEquals(ListKey.CANDIDATE, list('a'), "A alone is a key");
    }

    @Test
    void keysOfOtherActionsAreReserved() {
        // legacy: Ctrl+B and Ctrl+C (:616-620), Space and R/P/F/D with any modifier (:632-637)
        for (int key : new int[] { 'b', 'c' }) {
            assertEquals(ListKey.RESERVED, list(SWT.CTRL | key));
            assertEquals(ListKey.RESERVED, list(SWT.CTRL | SWT.SHIFT | key), "Ctrl with other modifiers too");
            assertEquals(ListKey.RESERVED, list(SWT.MOD1 | key));
            assertEquals(ListKey.CANDIDATE, list(key), "without Ctrl it is a key");
        }
        for (int key : new int[] { ' ', 'r', 'p', 'f', 'd' }) {
            assertEquals(ListKey.RESERVED, list(key));
            assertEquals(ListKey.RESERVED, list(SWT.SHIFT | key));
            assertEquals(ListKey.RESERVED, list(SWT.ALT | key));
            assertEquals(ListKey.RESERVED, list(SWT.CTRL | key));
        }
        // the legacy UI takes Ctrl+Q and Ctrl+W before the list (App.java:899-929)
        assertEquals(ListKey.RESERVED, list(SWT.CTRL | 'q'));
        assertEquals(ListKey.RESERVED, list(SWT.CTRL | 'w'));
        assertEquals(ListKey.CANDIDATE, list('q'));
    }

    @Test
    void keysOfTheKeyBindingsAreReserved() {
        Set<Integer> bound = Set.of(BookmarkKeys.normalize(SWT.MOD1 | 'E'), SWT.F5);
        assertEquals(ListKey.RESERVED, BookmarkKeys.classifyListKey(SWT.MOD1 | 'e', bound));
        assertEquals(ListKey.RESERVED, BookmarkKeys.classifyListKey(SWT.F5, bound));
        assertEquals(ListKey.CANDIDATE, BookmarkKeys.classifyListKey(SWT.SHIFT | SWT.F5, bound));
        assertEquals(ListKey.CANDIDATE, BookmarkKeys.classifyListKey('e', bound));
        assertEquals(SWT.MOD1 | 'e', BookmarkKeys.normalize(SWT.MOD1 | 'E'));
        assertEquals(SWT.F5, BookmarkKeys.normalize(SWT.F5));
        assertEquals('7', BookmarkKeys.normalize('7'));
    }

    @Test
    void otherKeysAreCandidates() {
        for (int accelerator : new int[] { 'k', SWT.CTRL | 'k', SWT.SHIFT | 'k', SWT.CTRL | SWT.SHIFT | 'm', '1',
                SWT.F9, SWT.SHIFT | SWT.F9, SWT.KEYPAD_5, SWT.DEL, SWT.INSERT, '+', 0xE7, SWT.ALT | 'k' }) {
            assertEquals(ListKey.CANDIDATE, list(accelerator), "0x" + Integer.toHexString(accelerator));
        }
    }

    @Test
    void theResultsViewsLookUpTheCandidatesWithOrWithoutAlt() {
        assertTrue(BookmarkKeys.isQuickKeyCandidate('k'));
        assertTrue(BookmarkKeys.isQuickKeyCandidate(SWT.ALT | 'k'), "Alt+key removes");
        assertTrue(BookmarkKeys.isQuickKeyCandidate(SWT.CTRL | SWT.ALT | SWT.F9));
        assertFalse(BookmarkKeys.isQuickKeyCandidate(SWT.CTRL | 'c'), "Ctrl+C copies");
        assertFalse(BookmarkKeys.isQuickKeyCandidate(SWT.ALT | 'r'), "Alt+R unchecks with the subitems");
        assertFalse(BookmarkKeys.isQuickKeyCandidate(' '));
        assertFalse(BookmarkKeys.isQuickKeyCandidate(SWT.ARROW_DOWN));
        assertFalse(BookmarkKeys.isQuickKeyCandidate(SWT.CTRL));
    }
}
