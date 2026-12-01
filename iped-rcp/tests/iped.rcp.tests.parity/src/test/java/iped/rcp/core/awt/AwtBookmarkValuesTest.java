package iped.rcp.core.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.BufferedOutputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

import javax.swing.KeyStroke;

import org.eclipse.swt.SWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.data.IMultiBookmarks;

/**
 * Headless unit tests of the bookmark value boundary {@link AwtBookmarkValues}
 * (task T122, FR-005/FR-031): colors as RGB ints over the engine bookmark API,
 * the legacy color memory {@code ~/.iped/bkmclr.dat}, and bookmark keys as SWT
 * accelerators stored as the key strokes the Swing bookmark manager builds.
 * The round trip of colors through the bookmark file of a real case is the
 * {@code BookmarkRoundTripTest} harness ({@code -Dcase.dir}).
 */
class AwtBookmarkValuesTest {

    /** In-memory {@link IMultiBookmarks}: colors and key strokes only. */
    private static final class FakeBookmarks {
        final Map<String, Color> colors = new HashMap<>();
        final Map<String, KeyStroke> keys = new HashMap<>();

        IMultiBookmarks proxy() {
            return (IMultiBookmarks) Proxy.newProxyInstance(IMultiBookmarks.class.getClassLoader(),
                    new Class<?>[] { IMultiBookmarks.class }, (self, method, args) -> switch (method.getName()) {
                        case "getBookmarkColor" -> colors.get(args[0]);
                        case "setBookmarkColor" -> colors.put((String) args[0], (Color) args[1]);
                        case "getUsedColors" -> new HashSet<>(colors.values());
                        case "getBookmarkKeyStroke" -> keys.get(args[0]);
                        case "setBookmarkKeyStroke" -> keys.put((String) args[0], (KeyStroke) args[1]);
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }

    // ------------------------------------------------------------------
    // Colors
    // ------------------------------------------------------------------

    @Test
    void colorsRoundTripAsRgbInts() {
        FakeBookmarks fake = new FakeBookmarks();
        IMultiBookmarks bookmarks = fake.proxy();

        assertTrue(AwtBookmarkValues.color(bookmarks, "none").isEmpty());
        AwtBookmarkValues.setColor(bookmarks, "a", 0x1A2B3C);
        assertEquals(new Color(0x1A2B3C), fake.colors.get("a"), "stored as the opaque legacy Color");
        assertEquals(255, fake.colors.get("a").getAlpha());
        assertEquals(OptionalInt.of(0x1A2B3C), AwtBookmarkValues.color(bookmarks, "a"));

        AwtBookmarkValues.setColor(bookmarks, "b", 0xFF123456);
        assertEquals(OptionalInt.of(0x123456), AwtBookmarkValues.color(bookmarks, "b"), "higher bits ignored");

        // a color the Swing UI set (translucent colors keep only their RGB)
        fake.colors.put("swing", new Color(0x40, 0x80, 0xC0, 0x7F));
        assertEquals(OptionalInt.of(0x4080C0), AwtBookmarkValues.color(bookmarks, "swing"));
        assertEquals(Set.of(0x1A2B3C, 0x123456, 0x4080C0), AwtBookmarkValues.usedColors(bookmarks));
    }

    @Test
    void colorMemoReadsTheLegacyFile(@TempDir Path tmp) throws Exception {
        assertTrue(AwtBookmarkValues.colorMemoFile().endsWith(Path.of(".iped", "bkmclr.dat")));
        assertEquals("Hits".toLowerCase().hashCode(), AwtBookmarkValues.colorMemoKey("HITS"));

        // written exactly as BookmarkColorsUtil.writeColorsMemo does
        Map<Integer, Color> memo = Collections.synchronizedMap(new LinkedHashMap<Integer, Color>());
        memo.put(AwtBookmarkValues.colorMemoKey("Hits"), new Color(0xC81E1E));
        memo.put(AwtBookmarkValues.colorMemoKey("Relevant"), new Color(0.25f, 0.5f, 0.75f));
        memo.put(AwtBookmarkValues.colorMemoKey("Other"), new Color(0x10, 0x20, 0x30, 0x40));
        Path file = tmp.resolve("bkmclr.dat");
        try (ObjectOutputStream out = new ObjectOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
            out.writeObject(memo);
        }

        Map<Integer, Integer> colors = AwtBookmarkValues.readColorMemo(file);
        assertEquals(List.of(AwtBookmarkValues.colorMemoKey("Hits"), AwtBookmarkValues.colorMemoKey("Relevant"),
                AwtBookmarkValues.colorMemoKey("Other")), new ArrayList<>(colors.keySet()), "stored order");
        assertEquals(0xC81E1E, colors.get(AwtBookmarkValues.colorMemoKey("hits")));
        assertEquals(new Color(0.25f, 0.5f, 0.75f).getRGB() & 0xFFFFFF,
                colors.get(AwtBookmarkValues.colorMemoKey("RELEVANT")));
        assertEquals(0x102030, colors.get(AwtBookmarkValues.colorMemoKey("Other")));

        assertTrue(AwtBookmarkValues.readColorMemo(tmp.resolve("missing.dat")).isEmpty());
    }

    @Test
    void colorMemoRejectsOtherContent(@TempDir Path tmp) throws Exception {
        // a class outside the memo (here a File value) fails the filter: empty memory
        Map<Integer, Object> foreign = new LinkedHashMap<>();
        foreign.put(1, new java.io.File("x"));
        Path file = tmp.resolve("foreign.dat");
        try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(file))) {
            out.writeObject(foreign);
        }
        assertTrue(AwtBookmarkValues.readColorMemo(file).isEmpty());

        Path corrupt = Files.write(tmp.resolve("corrupt.dat"), new byte[] { 1, 2, 3 });
        assertTrue(AwtBookmarkValues.readColorMemo(corrupt).isEmpty());

        Path notAMap = tmp.resolve("list.dat");
        try (ObjectOutputStream out = new ObjectOutputStream(Files.newOutputStream(notAMap))) {
            out.writeObject(Integer.valueOf(7));
        }
        assertTrue(AwtBookmarkValues.readColorMemo(notAMap).isEmpty());
    }

    // ------------------------------------------------------------------
    // Keys
    // ------------------------------------------------------------------

    /** The key stroke the Swing bookmark manager stores for a key event (BookmarksManager.java:637). */
    private static KeyStroke swing(int keyCode, int modifiersEx) {
        return KeyStroke.getKeyStroke(keyCode, modifiersEx, true);
    }

    @Test
    void keysMatchTheStrokesOfTheSwingBookmarkManager() {
        Object[][] cases = {
                { SWT.CTRL | 'b', swing(KeyEvent.VK_B, InputEvent.CTRL_DOWN_MASK) },
                { (int) 'x', swing(KeyEvent.VK_X, 0) },
                { (int) '7', swing(KeyEvent.VK_7, 0) },
                { SWT.SHIFT | SWT.ALT | SWT.F5, swing(KeyEvent.VK_F5, InputEvent.SHIFT_DOWN_MASK | InputEvent.ALT_DOWN_MASK) },
                { SWT.F13, swing(KeyEvent.VK_F13, 0) },
                { SWT.F20, swing(KeyEvent.VK_F20, 0) },
                { SWT.KEYPAD_3, swing(KeyEvent.VK_NUMPAD3, 0) },
                { SWT.CTRL | SWT.KEYPAD_ADD, swing(KeyEvent.VK_ADD, InputEvent.CTRL_DOWN_MASK) },
                { (int) SWT.DEL, swing(KeyEvent.VK_DELETE, 0) },
                { (int) SWT.CR, swing(KeyEvent.VK_ENTER, 0) },
                { (int) SWT.ESC, swing(KeyEvent.VK_ESCAPE, 0) },
                { SWT.CTRL | (int) ' ', swing(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK) },
                { SWT.ARROW_LEFT, swing(KeyEvent.VK_LEFT, 0) },
                { SWT.HOME, swing(KeyEvent.VK_HOME, 0) },
                { SWT.INSERT, swing(KeyEvent.VK_INSERT, 0) },
                { (int) ',', swing(KeyEvent.VK_COMMA, 0) },
                { (int) '\'', swing(KeyEvent.VK_QUOTE, 0) },
                { (int) '`', swing(KeyEvent.VK_BACK_QUOTE, 0) },
                { SWT.COMMAND | 'k', swing(KeyEvent.VK_K, InputEvent.META_DOWN_MASK) },
                { SWT.ALT_GR | 'q', swing(KeyEvent.VK_Q, InputEvent.ALT_GRAPH_DOWN_MASK) },
                { SWT.CTRL | SWT.SHIFT | SWT.ALT | SWT.COMMAND | 'z', swing(KeyEvent.VK_Z,
                        InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK | InputEvent.ALT_DOWN_MASK
                                | InputEvent.META_DOWN_MASK) } };
        for (Object[] entry : cases) {
            int accelerator = (Integer) entry[0];
            KeyStroke legacy = (KeyStroke) entry[1];
            String label = "accelerator 0x" + Integer.toHexString(accelerator) + " / " + legacy;

            // RCP -> bookmark file: the stroke the Swing UI looks up
            FakeBookmarks fake = new FakeBookmarks();
            AwtBookmarkValues.setSwtAccelerator(fake.proxy(), "bookmark", accelerator);
            assertEquals(legacy, fake.keys.get("bookmark"), label);
            assertTrue(fake.keys.get("bookmark").isOnKeyRelease(), label);

            // Swing -> RCP
            FakeBookmarks swingSet = new FakeBookmarks();
            swingSet.keys.put("bookmark", legacy);
            assertEquals(OptionalInt.of(accelerator), AwtBookmarkValues.swtAccelerator(swingSet.proxy(), "bookmark"),
                    label);
        }
    }

    @Test
    void acceleratorsNamingUpperCaseLettersStoreTheSameKey() {
        assertEquals(swing(KeyEvent.VK_B, InputEvent.CTRL_DOWN_MASK), AwtBookmarkValues.toKeyStroke(SWT.CTRL | 'B'));
        assertEquals(swing(KeyEvent.VK_ENTER, 0), AwtBookmarkValues.toKeyStroke(SWT.KEYPAD_CR));
        assertEquals(swing(KeyEvent.VK_ENTER, 0), AwtBookmarkValues.toKeyStroke(SWT.LF));
    }

    @Test
    void keysWithoutCounterpartAreRejectedOrEmpty() {
        FakeBookmarks fake = new FakeBookmarks();
        IMultiBookmarks bookmarks = fake.proxy();
        assertTrue(AwtBookmarkValues.swtAccelerator(bookmarks, "none").isEmpty());

        fake.keys.put("dead", swing(KeyEvent.VK_DEAD_ACUTE, 0));
        assertTrue(AwtBookmarkValues.swtAccelerator(bookmarks, "dead").isEmpty());

        assertThrows(IllegalArgumentException.class,
                () -> AwtBookmarkValues.setSwtAccelerator(bookmarks, "x", SWT.KEYCODE_BIT + 200));
        assertThrows(IllegalArgumentException.class,
                () -> AwtBookmarkValues.setSwtAccelerator(bookmarks, "x", SWT.BUTTON1 | 'a'));
        assertNull(fake.keys.get("x"));

        // mouse button masks of the stored stroke are ignored
        fake.keys.put("button", swing(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK | InputEvent.BUTTON1_DOWN_MASK));
        assertEquals(OptionalInt.of(SWT.CTRL | 'a'), AwtBookmarkValues.swtAccelerator(bookmarks, "button"));
    }

    /** The AWT modifier masks mirrored in the boundary are InputEvent's. */
    @Test
    @SuppressWarnings("deprecation")
    void mirroredAwtMasksAreInputEvents() {
        assertEquals(InputEvent.SHIFT_DOWN_MASK, AwtBookmarkValues.AWT_SHIFT_DOWN_MASK);
        assertEquals(InputEvent.CTRL_DOWN_MASK, AwtBookmarkValues.AWT_CTRL_DOWN_MASK);
        assertEquals(InputEvent.META_DOWN_MASK, AwtBookmarkValues.AWT_META_DOWN_MASK);
        assertEquals(InputEvent.ALT_DOWN_MASK, AwtBookmarkValues.AWT_ALT_DOWN_MASK);
        assertEquals(InputEvent.ALT_GRAPH_DOWN_MASK, AwtBookmarkValues.AWT_ALT_GRAPH_DOWN_MASK);
        // old masks in the order of the extended ones: CTRL, SHIFT, ALT, META, ALT_GRAPH
        assertEquals(List.of(InputEvent.CTRL_MASK, InputEvent.SHIFT_MASK, InputEvent.ALT_MASK, InputEvent.META_MASK,
                InputEvent.ALT_GRAPH_MASK), java.util.Arrays.stream(AwtBookmarkValues.AWT_OLD_MODIFIER_MASKS).boxed()
                        .toList());
    }

    /** The SWT constants mirrored in iped.rcp.core (which does not depend on SWT) are SWT's. */
    @Test
    void mirroredSwtConstantsAreSwts() {
        assertEquals(SWT.ALT_GR, AwtBookmarkValues.SWT_ALT_GR);
        assertEquals(SWT.ALT, AwtBookmarkValues.SWT_ALT);
        assertEquals(SWT.SHIFT, AwtBookmarkValues.SWT_SHIFT);
        assertEquals(SWT.CTRL, AwtBookmarkValues.SWT_CTRL);
        assertEquals(SWT.COMMAND, AwtBookmarkValues.SWT_COMMAND);
        assertEquals(SWT.KEYCODE_BIT, AwtBookmarkValues.SWT_KEYCODE_BIT);
        assertEquals(SWT.ARROW_UP, AwtBookmarkValues.SWT_ARROW_UP);
        assertEquals(SWT.ARROW_DOWN, AwtBookmarkValues.SWT_ARROW_DOWN);
        assertEquals(SWT.ARROW_LEFT, AwtBookmarkValues.SWT_ARROW_LEFT);
        assertEquals(SWT.ARROW_RIGHT, AwtBookmarkValues.SWT_ARROW_RIGHT);
        assertEquals(SWT.PAGE_UP, AwtBookmarkValues.SWT_PAGE_UP);
        assertEquals(SWT.PAGE_DOWN, AwtBookmarkValues.SWT_PAGE_DOWN);
        assertEquals(SWT.HOME, AwtBookmarkValues.SWT_HOME);
        assertEquals(SWT.END, AwtBookmarkValues.SWT_END);
        assertEquals(SWT.INSERT, AwtBookmarkValues.SWT_INSERT);
        assertEquals(SWT.F1, AwtBookmarkValues.SWT_F1);
        assertEquals(SWT.F12, AwtBookmarkValues.SWT_F1 + 11);
        assertEquals(SWT.F13, AwtBookmarkValues.SWT_F13);
        assertEquals(SWT.F20, AwtBookmarkValues.SWT_F13 + 7);
        assertEquals(SWT.KEYPAD_MULTIPLY, AwtBookmarkValues.SWT_KEYPAD_MULTIPLY);
        assertEquals(SWT.KEYPAD_ADD, AwtBookmarkValues.SWT_KEYPAD_ADD);
        assertEquals(SWT.KEYPAD_SUBTRACT, AwtBookmarkValues.SWT_KEYPAD_SUBTRACT);
        assertEquals(SWT.KEYPAD_DECIMAL, AwtBookmarkValues.SWT_KEYPAD_DECIMAL);
        assertEquals(SWT.KEYPAD_DIVIDE, AwtBookmarkValues.SWT_KEYPAD_DIVIDE);
        assertEquals(SWT.KEYPAD_0, AwtBookmarkValues.SWT_KEYPAD_0);
        assertEquals(SWT.KEYPAD_9, AwtBookmarkValues.SWT_KEYPAD_0 + 9);
        assertEquals(SWT.KEYPAD_CR, AwtBookmarkValues.SWT_KEYPAD_CR);
        assertEquals(SWT.HELP, AwtBookmarkValues.SWT_HELP);
        assertEquals(SWT.CAPS_LOCK, AwtBookmarkValues.SWT_CAPS_LOCK);
        assertEquals(SWT.NUM_LOCK, AwtBookmarkValues.SWT_NUM_LOCK);
        assertEquals(SWT.SCROLL_LOCK, AwtBookmarkValues.SWT_SCROLL_LOCK);
        assertEquals(SWT.PAUSE, AwtBookmarkValues.SWT_PAUSE);
        assertEquals(SWT.PRINT_SCREEN, AwtBookmarkValues.SWT_PRINT_SCREEN);
        assertEquals(SWT.BS, AwtBookmarkValues.SWT_BS);
        assertEquals(SWT.TAB, AwtBookmarkValues.SWT_TAB);
        assertEquals(SWT.LF, AwtBookmarkValues.SWT_LF);
        assertEquals(SWT.CR, AwtBookmarkValues.SWT_CR);
        assertEquals(SWT.ESC, AwtBookmarkValues.SWT_ESC);
        assertEquals(SWT.DEL, AwtBookmarkValues.SWT_DEL);
        assertFalse(AwtBookmarkValues.toSwtAccelerator(KeyEvent.VK_A, 0).isEmpty());
    }
}
