package iped.rcp.core.awt;

import java.awt.Color;
import java.awt.event.KeyEvent;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import javax.swing.KeyStroke;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IMultiBookmarks;

/**
 * AWT values of the engine bookmark model (task T122, spec FR-005/FR-031): the
 * engine API {@link IMultiBookmarks} takes and returns {@code java.awt.Color}
 * and {@code javax.swing.KeyStroke}, and the legacy bookmark manager keeps a
 * color memory of serialized colors. This class turns them into plain values
 * of the RCP, RGB ints ({@code 0xRRGGBB}) and SWT accelerators, so that no
 * other RCP class names those types (package comment in {@link AwtImages}).
 *
 * <p>
 * The persisted values stay the legacy ones (FR-005, SC-009): a color or key
 * the Swing UI set reads back here, and what is set here reads back in the
 * Swing UI. {@code KeyStroke} is used as a value only; building one needs no
 * toolkit. The setters do not save the bookmark state: the caller does, as
 * every bookmark change of the RCP goes through {@code BookmarkService}. The
 * quick bookmark keys (task T108) are compared here as the legacy manager
 * compares them, by key stroke: the text it lists, the lookup of the bookmark
 * of a typed key and of its Alt variant.
 *
 * <p>
 * The key codes are mapped by constant: the {@code KeyEvent.VK_*} codes, which
 * the compiler inlines (it records {@code KeyEvent} in the class without
 * loading it), and the SWT constants, mirrored here because
 * {@code iped.rcp.core} does not depend on SWT. The AWT modifier masks are
 * mirrored too, so that no second AWT event type is recorded. The unit test of
 * this class checks every mirrored value against {@code org.eclipse.swt.SWT}
 * and {@code java.awt.event.InputEvent}.
 */
public final class AwtBookmarkValues {

    private static final Logger LOGGER = LoggerFactory.getLogger(AwtBookmarkValues.class);

    // --- org.eclipse.swt.SWT modifier bits -----------------------------------
    static final int SWT_ALT_GR = 1 << 15;
    static final int SWT_ALT = 1 << 16;
    static final int SWT_SHIFT = 1 << 17;
    static final int SWT_CTRL = 1 << 18;
    static final int SWT_COMMAND = 1 << 22;

    // --- org.eclipse.swt.SWT key codes ------------------------------------
    static final int SWT_KEYCODE_BIT = 1 << 24;
    static final int SWT_ARROW_UP = SWT_KEYCODE_BIT + 1;
    static final int SWT_ARROW_DOWN = SWT_KEYCODE_BIT + 2;
    static final int SWT_ARROW_LEFT = SWT_KEYCODE_BIT + 3;
    static final int SWT_ARROW_RIGHT = SWT_KEYCODE_BIT + 4;
    static final int SWT_PAGE_UP = SWT_KEYCODE_BIT + 5;
    static final int SWT_PAGE_DOWN = SWT_KEYCODE_BIT + 6;
    static final int SWT_HOME = SWT_KEYCODE_BIT + 7;
    static final int SWT_END = SWT_KEYCODE_BIT + 8;
    static final int SWT_INSERT = SWT_KEYCODE_BIT + 9;
    static final int SWT_F1 = SWT_KEYCODE_BIT + 10;
    static final int SWT_F13 = SWT_KEYCODE_BIT + 22;
    static final int SWT_KEYPAD_MULTIPLY = SWT_KEYCODE_BIT + 42;
    static final int SWT_KEYPAD_ADD = SWT_KEYCODE_BIT + 43;
    static final int SWT_KEYPAD_SUBTRACT = SWT_KEYCODE_BIT + 45;
    static final int SWT_KEYPAD_DECIMAL = SWT_KEYCODE_BIT + 46;
    static final int SWT_KEYPAD_DIVIDE = SWT_KEYCODE_BIT + 47;
    static final int SWT_KEYPAD_0 = SWT_KEYCODE_BIT + 48;
    static final int SWT_KEYPAD_CR = SWT_KEYCODE_BIT + 80;
    static final int SWT_HELP = SWT_KEYCODE_BIT + 81;
    static final int SWT_CAPS_LOCK = SWT_KEYCODE_BIT + 82;
    static final int SWT_NUM_LOCK = SWT_KEYCODE_BIT + 83;
    static final int SWT_SCROLL_LOCK = SWT_KEYCODE_BIT + 84;
    static final int SWT_PAUSE = SWT_KEYCODE_BIT + 85;
    static final int SWT_PRINT_SCREEN = SWT_KEYCODE_BIT + 87;
    static final int SWT_BS = '\b';
    static final int SWT_TAB = '\t';
    static final int SWT_LF = '\n';
    static final int SWT_CR = '\r';
    static final int SWT_ESC = 0x1B;
    static final int SWT_DEL = 0x7F;

    // --- java.awt.event.InputEvent extended modifier masks ------------------
    static final int AWT_SHIFT_DOWN_MASK = 1 << 6;
    static final int AWT_CTRL_DOWN_MASK = 1 << 7;
    static final int AWT_META_DOWN_MASK = 1 << 8;
    static final int AWT_ALT_DOWN_MASK = 1 << 9;
    static final int AWT_ALT_GRAPH_DOWN_MASK = 1 << 13;

    /** Modifier bits of an SWT accelerator this class maps. */
    private static final int SWT_MODIFIERS = SWT_ALT_GR | SWT_ALT | SWT_SHIFT | SWT_CTRL | SWT_COMMAND;

    /** SWT modifier bits and their AWT extended modifier masks, in the same order. */
    private static final int[] SWT_MODIFIER_BITS = { SWT_CTRL, SWT_SHIFT, SWT_ALT, SWT_COMMAND, SWT_ALT_GR };
    private static final int[] AWT_MODIFIER_MASKS = { AWT_CTRL_DOWN_MASK, AWT_SHIFT_DOWN_MASK, AWT_ALT_DOWN_MASK,
            AWT_META_DOWN_MASK, AWT_ALT_GRAPH_DOWN_MASK };
    /**
     * The pre-1.4 AWT masks of the same modifiers ({@code InputEvent.CTRL_MASK},
     * {@code SHIFT_MASK}, {@code ALT_MASK}, {@code META_MASK},
     * {@code ALT_GRAPH_MASK}, deprecated): a {@code KeyStroke} reports both forms.
     */
    static final int[] AWT_OLD_MODIFIER_MASKS = { 1 << 1, 1 << 0, 1 << 3, 1 << 2, 1 << 5 };

    /** SWT key code to AWT virtual key ({@code KeyEvent.VK_*}). */
    private static final Map<Integer, Integer> SWT_TO_AWT_KEYS = new HashMap<>();
    /** AWT virtual key to the SWT key code of SWT key events (letters in lower case). */
    private static final Map<Integer, Integer> AWT_TO_SWT_KEYS = new HashMap<>();

    static {
        for (int i = 0; i < 26; i++) {
            mapKey('a' + i, KeyEvent.VK_A + i);
            // accelerators may name a letter in upper case (SWT.MOD1 + 'B')
            SWT_TO_AWT_KEYS.put('A' + i, KeyEvent.VK_A + i);
        }
        for (int i = 0; i < 10; i++) {
            mapKey('0' + i, KeyEvent.VK_0 + i);
            mapKey(SWT_KEYPAD_0 + i, KeyEvent.VK_NUMPAD0 + i);
        }
        for (int i = 0; i < 12; i++) {
            mapKey(SWT_F1 + i, KeyEvent.VK_F1 + i);
        }
        for (int i = 0; i < 8; i++) {
            mapKey(SWT_F13 + i, KeyEvent.VK_F13 + i);
        }
        mapKey(SWT_KEYPAD_MULTIPLY, KeyEvent.VK_MULTIPLY);
        mapKey(SWT_KEYPAD_ADD, KeyEvent.VK_ADD);
        mapKey(SWT_KEYPAD_SUBTRACT, KeyEvent.VK_SUBTRACT);
        mapKey(SWT_KEYPAD_DECIMAL, KeyEvent.VK_DECIMAL);
        mapKey(SWT_KEYPAD_DIVIDE, KeyEvent.VK_DIVIDE);
        mapKey(SWT_ARROW_UP, KeyEvent.VK_UP);
        mapKey(SWT_ARROW_DOWN, KeyEvent.VK_DOWN);
        mapKey(SWT_ARROW_LEFT, KeyEvent.VK_LEFT);
        mapKey(SWT_ARROW_RIGHT, KeyEvent.VK_RIGHT);
        mapKey(SWT_PAGE_UP, KeyEvent.VK_PAGE_UP);
        mapKey(SWT_PAGE_DOWN, KeyEvent.VK_PAGE_DOWN);
        mapKey(SWT_HOME, KeyEvent.VK_HOME);
        mapKey(SWT_END, KeyEvent.VK_END);
        mapKey(SWT_INSERT, KeyEvent.VK_INSERT);
        mapKey(SWT_HELP, KeyEvent.VK_HELP);
        mapKey(SWT_CAPS_LOCK, KeyEvent.VK_CAPS_LOCK);
        mapKey(SWT_NUM_LOCK, KeyEvent.VK_NUM_LOCK);
        mapKey(SWT_SCROLL_LOCK, KeyEvent.VK_SCROLL_LOCK);
        mapKey(SWT_PAUSE, KeyEvent.VK_PAUSE);
        mapKey(SWT_PRINT_SCREEN, KeyEvent.VK_PRINTSCREEN);
        mapKey(SWT_ESC, KeyEvent.VK_ESCAPE);
        mapKey(SWT_TAB, KeyEvent.VK_TAB);
        mapKey(SWT_BS, KeyEvent.VK_BACK_SPACE);
        mapKey(SWT_DEL, KeyEvent.VK_DELETE);
        mapKey(SWT_CR, KeyEvent.VK_ENTER);
        // AWT has one Enter key code (the key location tells the keypad apart)
        SWT_TO_AWT_KEYS.put(SWT_LF, KeyEvent.VK_ENTER);
        SWT_TO_AWT_KEYS.put(SWT_KEYPAD_CR, KeyEvent.VK_ENTER);
        mapKey(' ', KeyEvent.VK_SPACE);
        mapKey(',', KeyEvent.VK_COMMA);
        mapKey('-', KeyEvent.VK_MINUS);
        mapKey('.', KeyEvent.VK_PERIOD);
        mapKey('/', KeyEvent.VK_SLASH);
        mapKey(';', KeyEvent.VK_SEMICOLON);
        mapKey('=', KeyEvent.VK_EQUALS);
        mapKey('[', KeyEvent.VK_OPEN_BRACKET);
        mapKey('\\', KeyEvent.VK_BACK_SLASH);
        mapKey(']', KeyEvent.VK_CLOSE_BRACKET);
        mapKey('\'', KeyEvent.VK_QUOTE);
        mapKey('`', KeyEvent.VK_BACK_QUOTE);
        // characters with a virtual key of their own (task T108): AWT reports
        // these codes for keys that type them unshifted on other layouts
        // (e.g. '+' of the German layout), where SWT reports the character
        mapKey('!', KeyEvent.VK_EXCLAMATION_MARK);
        mapKey('"', KeyEvent.VK_QUOTEDBL);
        mapKey('#', KeyEvent.VK_NUMBER_SIGN);
        mapKey('$', KeyEvent.VK_DOLLAR);
        mapKey('&', KeyEvent.VK_AMPERSAND);
        mapKey('(', KeyEvent.VK_LEFT_PARENTHESIS);
        mapKey(')', KeyEvent.VK_RIGHT_PARENTHESIS);
        mapKey('*', KeyEvent.VK_ASTERISK);
        mapKey('+', KeyEvent.VK_PLUS);
        mapKey(':', KeyEvent.VK_COLON);
        mapKey('<', KeyEvent.VK_LESS);
        mapKey('>', KeyEvent.VK_GREATER);
        mapKey('@', KeyEvent.VK_AT);
        mapKey('^', KeyEvent.VK_CIRCUMFLEX);
        mapKey('_', KeyEvent.VK_UNDERSCORE);
        mapKey('{', KeyEvent.VK_BRACELEFT);
        mapKey('}', KeyEvent.VK_BRACERIGHT);
        mapKey('\u00A1', KeyEvent.VK_INVERTED_EXCLAMATION_MARK);
        mapKey('\u20AC', KeyEvent.VK_EURO_SIGN);
    }

    /**
     * Only the classes of the color memory are deserialized: the synchronized
     * map of the legacy, its map (whose {@code readObject} checks the size of a
     * {@code Map.Entry[]} table with the filter), the keys and the colors (with
     * their float arrays).
     */
    private static final Set<Class<?>> COLOR_MEMO_CLASSES = Set.of(
            Collections.synchronizedMap(new HashMap<>()).getClass(), LinkedHashMap.class, HashMap.class,
            Map.Entry.class, Integer.class, Number.class, Color.class);

    private static final ObjectInputFilter COLOR_MEMO_FILTER = info -> {
        if (info.depth() > 8 || info.references() > 100_000 || info.streamBytes() > 16_000_000) {
            return ObjectInputFilter.Status.REJECTED;
        }
        Class<?> type = info.serialClass();
        if (type == null) {
            return ObjectInputFilter.Status.UNDECIDED;
        }
        while (type.isArray()) {
            type = type.getComponentType();
        }
        return type.isPrimitive() || COLOR_MEMO_CLASSES.contains(type) ? ObjectInputFilter.Status.ALLOWED
                : ObjectInputFilter.Status.REJECTED;
    };

    private AwtBookmarkValues() {
    }

    private static void mapKey(int swtKey, int awtKey) {
        SWT_TO_AWT_KEYS.put(swtKey, awtKey);
        AWT_TO_SWT_KEYS.put(awtKey, swtKey);
    }

    // ------------------------------------------------------------------
    // Colors
    // ------------------------------------------------------------------

    /** The color of a bookmark as {@code 0xRRGGBB}, empty when it has none. */
    public static OptionalInt color(IMultiBookmarks bookmarks, String bookmarkName) {
        Color color = bookmarks.getBookmarkColor(bookmarkName);
        return color == null ? OptionalInt.empty() : OptionalInt.of(color.getRGB() & 0xFFFFFF);
    }

    /** Sets the color of a bookmark from {@code 0xRRGGBB} (higher bits ignored, opaque). */
    public static void setColor(IMultiBookmarks bookmarks, String bookmarkName, int rgb) {
        bookmarks.setBookmarkColor(bookmarkName, new Color(rgb & 0xFFFFFF));
    }

    /** The colors the bookmarks of the case use, as {@code 0xRRGGBB}. */
    public static Set<Integer> usedColors(IMultiBookmarks bookmarks) {
        Set<Integer> colors = new HashSet<>();
        for (Color color : bookmarks.getUsedColors()) {
            if (color != null) {
                colors.add(color.getRGB() & 0xFFFFFF);
            }
        }
        return colors;
    }

    /** The color memory of the legacy bookmark manager: {@code ~/.iped/bkmclr.dat}. */
    public static Path colorMemoFile() {
        return Path.of(System.getProperty("user.home"), ".iped", "bkmclr.dat");
    }

    /**
     * Key of a bookmark name in the color memory, as the legacy computes it
     * ({@code BookmarkColorsUtil.nameToKey}: lower case in the default locale,
     * then {@code hashCode}).
     */
    public static int colorMemoKey(String bookmarkName) {
        return bookmarkName.toLowerCase().hashCode();
    }

    /**
     * Reads the color memory of the legacy bookmark manager
     * ({@code BookmarkColorsUtil.readColorsMemo}, {@link #colorMemoFile()}): the
     * color last given to each bookmark name, by {@link #colorMemoKey(String)},
     * in the stored order, as {@code 0xRRGGBB}. A missing file is an empty
     * memory, and so is an unreadable one (logged). Only the classes of the
     * memory are deserialized.
     */
    public static Map<Integer, Integer> readColorMemo(Path file) {
        Map<Integer, Integer> colors = new LinkedHashMap<>();
        for (Map.Entry<Integer, Color> entry : readRawColorMemo(file).entrySet()) {
            colors.put(entry.getKey(), entry.getValue().getRGB() & 0xFFFFFF);
        }
        return colors;
    }

    /**
     * Remembers the color of a bookmark name in the color memory of the legacy
     * bookmark manager, as {@code BookmarkColorsUtil.storeNameToColor} does
     * when "Edit" changes the color of a bookmark (task T153, inventory
     * BM-07): the memory gets the color (opaque) under
     * {@link #colorMemoKey(String)}, the other names keep theirs, and the file
     * is written in the legacy format (a serialized synchronized
     * {@code LinkedHashMap} of {@code Integer} to {@code java.awt.Color}),
     * first to {@code <file>.tmp}, then moved over {@code file}. Unlike the
     * legacy, which reads the memory once per process, the file is read again
     * first, so that a color another IPED process remembered meanwhile stays;
     * and the folder of the file is created when missing. A failure is logged,
     * as the legacy only prints it.
     *
     * @param file
     *            the color memory ({@link #colorMemoFile()}, or the file of
     *            the tests)
     */
    public static synchronized void storeColorMemo(Path file, String bookmarkName, int rgb) {
        Map<Integer, Color> memo = Collections.synchronizedMap(new LinkedHashMap<Integer, Color>());
        memo.putAll(readRawColorMemo(file));
        memo.put(colorMemoKey(bookmarkName), new Color(rgb & 0xFFFFFF));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (ObjectOutputStream out = new ObjectOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeObject(memo);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not write the bookmark color memory {}", file, e);
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // nothing more to clean up
            }
        }
    }

    /**
     * The entries of the color memory as stored (colors with their alpha), in
     * the stored order; empty when the file is missing or unreadable (logged).
     * Only the classes of the memory are deserialized.
     */
    private static synchronized Map<Integer, Color> readRawColorMemo(Path file) {
        Map<Integer, Color> colors = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return colors;
        }
        try (ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            in.setObjectInputFilter(COLOR_MEMO_FILTER);
            Object memo = in.readObject();
            if (!(memo instanceof Map<?, ?> map)) {
                LOGGER.warn("Ignoring the bookmark color memory {}: not a map but {}", file,
                        memo == null ? null : memo.getClass().getName());
                return colors;
            }
            synchronized (map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() instanceof Integer key && entry.getValue() instanceof Color color) {
                        colors.put(key, color);
                    }
                }
            }
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            LOGGER.warn("Could not read the bookmark color memory {}", file, e);
            colors.clear();
        }
        return colors;
    }

    // ------------------------------------------------------------------
    // Keys
    // ------------------------------------------------------------------

    /**
     * The key of a bookmark as an SWT accelerator: the SWT modifier bits
     * ({@code SWT.CTRL}, {@code SHIFT}, {@code ALT}, {@code COMMAND},
     * {@code ALT_GR}) plus the key code of SWT key events (letters in lower
     * case).
     *
     * @return the accelerator, or empty when the bookmark has no key or its key
     *         has no SWT counterpart
     */
    public static OptionalInt swtAccelerator(IMultiBookmarks bookmarks, String bookmarkName) {
        KeyStroke stroke = bookmarks.getBookmarkKeyStroke(bookmarkName);
        if (stroke == null) {
            return OptionalInt.empty();
        }
        OptionalInt accelerator = toSwtAccelerator(stroke.getKeyCode(), stroke.getModifiers());
        if (accelerator.isEmpty()) {
            LOGGER.debug("Key of bookmark {} has no SWT counterpart: key code {}, modifiers {}", bookmarkName,
                    stroke.getKeyCode(), stroke.getModifiers());
        }
        return accelerator;
    }

    /**
     * Sets the key of a bookmark from an SWT accelerator. It is stored as the
     * key stroke the legacy bookmark manager builds from a key event
     * ({@code KeyStroke.getKeyStroke(keyCode, modifiersEx, true)},
     * {@code BookmarksManager.java:641}), so the Swing UI finds it.
     *
     * @throws IllegalArgumentException
     *             when the accelerator has a key or a modifier without AWT
     *             counterpart ({@link #isStorableKey(int)})
     */
    public static void setSwtAccelerator(IMultiBookmarks bookmarks, String bookmarkName, int accelerator) {
        bookmarks.setBookmarkKeyStroke(bookmarkName, toKeyStroke(accelerator));
    }

    /**
     * Whether an SWT accelerator can be stored as a bookmark key
     * ({@link #setSwtAccelerator}): its key has an AWT virtual key, or it types
     * a character (see {@link #toKeyStroke(int)}), and it has no other bits
     * than the mapped modifiers.
     */
    public static boolean isStorableKey(int accelerator) {
        return toKeyStrokeOrNull(accelerator) != null;
    }

    /**
     * The key of a bookmark as the legacy bookmark manager lists it after the
     * bookmark name ({@code BookmarkAndKey.toString}: the text of the key
     * stroke without {@code "released "}, e.g. {@code "ctrl K"} or
     * {@code "shift ctrl F9"}), also for keys without an SWT counterpart.
     *
     * @return the text, or empty when the bookmark has no key
     */
    public static Optional<String> keyText(IMultiBookmarks bookmarks, String bookmarkName) {
        KeyStroke stroke = bookmarks.getBookmarkKeyStroke(bookmarkName);
        return stroke == null ? Optional.empty() : Optional.of(stroke.toString().replace("released ", ""));
    }

    /**
     * Whether the key of a bookmark is the key stroke of an SWT accelerator
     * (the legacy manager compares the key of the selected bookmark with the
     * typed stroke, {@code BookmarksManager.java:658}).
     */
    public static boolean hasKey(IMultiBookmarks bookmarks, String bookmarkName, int accelerator) {
        KeyStroke stroke = toKeyStrokeOrNull(accelerator);
        return stroke != null && stroke.equals(bookmarks.getBookmarkKeyStroke(bookmarkName));
    }

    /**
     * The bookmark that an SWT key event selects, looked up as the legacy
     * bookmark manager does ({@code keystrokeToBookmark},
     * {@code BookmarksManager.java:284-290,679-680}): the key of each bookmark
     * selects it, and so does the same key with Alt ({@code getRemoveKey},
     * {@code :711-713}). When several bookmarks have the same key, the last one
     * of {@code bookmarkNames} wins, as the last one put in the legacy map.
     *
     * @param bookmarkNames the bookmarks, in the order of the legacy list
     * @param accelerator   the SWT modifier bits plus the key code of the event
     * @return the bookmark, or empty when none has that key or the accelerator
     *         cannot be a key ({@link #isStorableKey(int)})
     */
    public static Optional<String> bookmarkOfKey(IMultiBookmarks bookmarks, Iterable<String> bookmarkNames,
            int accelerator) {
        KeyStroke stroke = toKeyStrokeOrNull(accelerator);
        if (stroke == null) {
            return Optional.empty();
        }
        String found = null;
        for (String name : bookmarkNames) {
            KeyStroke key = bookmarks.getBookmarkKeyStroke(name);
            if (key != null && (stroke.equals(key) || stroke.equals(removeKey(key)))) {
                found = name;
            }
        }
        return Optional.ofNullable(found);
    }

    /**
     * Whether a bookmark has a single key: a digit or a letter without Ctrl,
     * Alt or Shift (legacy {@code BookmarksManager.hasSingleKeyShortcut},
     * {@code BookmarksManager.java:719-730}). The type-to-find of the results
     * table is off while one exists (task T169): those keys would both add
     * to the bookmark and type the text. The legacy map also holds each key
     * with Alt (the remove keys), which never counts, so only the keys
     * themselves are looked at.
     *
     * @param bookmarkNames the bookmarks to look at
     */
    public static boolean hasSingleKeyShortcut(IMultiBookmarks bookmarks, Iterable<String> bookmarkNames) {
        for (String name : bookmarkNames) {
            KeyStroke key = bookmarks.getBookmarkKeyStroke(name);
            if (key != null
                    && (key.getModifiers() & (AWT_CTRL_DOWN_MASK | AWT_ALT_DOWN_MASK | AWT_SHIFT_DOWN_MASK)) == 0) {
                int code = key.getKeyCode();
                if ((code >= KeyEvent.VK_0 && code <= KeyEvent.VK_9) || (code >= KeyEvent.VK_A && code <= KeyEvent.VK_Z)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The key stroke that removes from a bookmark: its key with Alt (legacy {@code getRemoveKey}). */
    private static KeyStroke removeKey(KeyStroke key) {
        return KeyStroke.getKeyStroke(key.getKeyCode(), key.getModifiers() | AWT_ALT_DOWN_MASK, true);
    }

    /**
     * The legacy key stroke of an SWT accelerator ({@link #setSwtAccelerator}).
     * A character without a virtual key of its own (the {@code 'ç'} key of the
     * Brazilian ABNT2 layout, for one) gets {@code KeyEvent.VK_UNDEFINED}: the
     * key code AWT gives such keys on Windows, which the legacy manager stores
     * for them ({@code BookmarksManager.java:641}). So, as in the Swing UI, all
     * those keys are one same key.
     *
     * @throws IllegalArgumentException when the accelerator cannot be a key
     *                                  ({@link #isStorableKey(int)})
     */
    static KeyStroke toKeyStroke(int accelerator) {
        KeyStroke stroke = toKeyStrokeOrNull(accelerator);
        if (stroke == null) {
            throw new IllegalArgumentException(
                    "SWT accelerator without AWT key counterpart: 0x" + Integer.toHexString(accelerator));
        }
        return stroke;
    }

    private static KeyStroke toKeyStrokeOrNull(int accelerator) {
        int swtModifiers = accelerator & SWT_MODIFIERS;
        int swtKey = accelerator & ~SWT_MODIFIERS;
        Integer awtKey = SWT_TO_AWT_KEYS.get(swtKey);
        if (awtKey == null) {
            if (!isCharacter(swtKey)) {
                return null;
            }
            awtKey = KeyEvent.VK_UNDEFINED;
        }
        int awtModifiers = 0;
        for (int i = 0; i < SWT_MODIFIER_BITS.length; i++) {
            if ((swtModifiers & SWT_MODIFIER_BITS[i]) != 0) {
                awtModifiers |= AWT_MODIFIER_MASKS[i];
            }
        }
        return KeyStroke.getKeyStroke(awtKey, awtModifiers, true);
    }

    /** Whether an SWT key code is a printable character (SWT reports such keys by the character). */
    private static boolean isCharacter(int swtKey) {
        return swtKey > ' ' && swtKey <= Character.MAX_VALUE && !Character.isISOControl(swtKey)
                && !Character.isSurrogate((char) swtKey) && Character.isDefined(swtKey);
    }

    /**
     * The SWT accelerator of an AWT key code and modifiers (old or extended
     * masks; mouse button masks are ignored).
     */
    static OptionalInt toSwtAccelerator(int awtKeyCode, int awtModifiers) {
        Integer swtKey = AWT_TO_SWT_KEYS.get(awtKeyCode);
        if (swtKey == null) {
            return OptionalInt.empty();
        }
        int accelerator = swtKey;
        for (int i = 0; i < SWT_MODIFIER_BITS.length; i++) {
            if ((awtModifiers & (AWT_MODIFIER_MASKS[i] | AWT_OLD_MODIFIER_MASKS[i])) != 0) {
                accelerator |= SWT_MODIFIER_BITS[i];
            }
        }
        return OptionalInt.of(accelerator);
    }
}
