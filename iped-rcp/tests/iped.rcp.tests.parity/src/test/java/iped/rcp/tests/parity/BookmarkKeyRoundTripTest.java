package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.Collator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeSet;

import javax.swing.KeyStroke;

import org.eclipse.swt.SWT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.rcp.core.bookmarks.BookmarkService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.CaseSessionService;
import iped.rcp.core.session.ICaseSessionManager;

/**
 * Round trip of the quick bookmark keys through the bookmark file of a case
 * (task T108, inventory KB-04, FR-005), in the style of the T064 harness
 * ({@link BookmarkRoundTripTest}); {@code -Dcase.dir} names the case.
 *
 * <p>
 * <b>Swing to RCP</b>: a plain-engine JVM, on the flat class path of the
 * Swing UI, gives bookmarks the key strokes that the legacy manager builds
 * from key events ({@code KeyStroke.getKeyStroke(keyCode, modifiersEx, true)},
 * {@code BookmarksManager.java:641}, stored by {@code setKeyStroke},
 * {@code :690-696}) and saves; the RCP stack reads them back: the text of the
 * legacy list, the SWT accelerator, and the bookmark that the key (adds) and
 * Alt+key (removes) select. <b>RCP to Swing</b>: keys set through
 * {@link BookmarkService} read back in the plain JVM as the same key strokes,
 * and the lookup map of the legacy manager ({@code keystrokeToBookmark}, built
 * as its {@code updateList} builds it, {@code :255-290}) selects the bookmark
 * by the key and by Alt+key. A key removed in the RCP is gone for the Swing UI
 * too. The keys applied in the results table and the gallery are the SWTBot
 * test {@code QuickBookmarkKeysTest}.
 *
 * <p>
 * The case is left as found: the bookmarks created here carry the
 * {@code T108} prefix and are deleted at the end, and the bookmark files are
 * put back byte for byte ({@link CaseBookmarkFiles}). The keys of the test
 * must be free in the case; the test is skipped otherwise.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BookmarkKeyRoundTripTest {

    private static final String PREFIX = "T108 ";

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(5);

    /** A key in both forms: the SWT accelerator and the key event of the Swing manager. */
    private record Key(String bookmark, int accelerator, int keyCode, int modifiersEx) {

        /** The key stroke the Swing manager stores for the key event. */
        KeyStroke legacyStroke() {
            return KeyStroke.getKeyStroke(keyCode, modifiersEx, true);
        }

        /** The key as the legacy list shows it after the name ({@code BookmarkAndKey.toString}). */
        String legacyText() {
            return legacyStroke().toString().replace("released ", "");
        }
    }

    /** Keys given in the Swing UI. */
    private static final List<Key> SWING_KEYS = List.of(
            new Key(PREFIX + "swing ctrl shift K", SWT.CTRL | SWT.SHIFT | 'k', KeyEvent.VK_K,
                    InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
            new Key(PREFIX + "swing ctrl 9", SWT.CTRL | '9', KeyEvent.VK_9, InputEvent.CTRL_DOWN_MASK),
            new Key(PREFIX + "swing shift F11", SWT.SHIFT | SWT.F11, KeyEvent.VK_F11, InputEvent.SHIFT_DOWN_MASK),
            new Key(PREFIX + "swing ctrl numpad 7", SWT.CTRL | SWT.KEYPAD_7, KeyEvent.VK_NUMPAD7,
                    InputEvent.CTRL_DOWN_MASK));

    /**
     * Keys given in the RCP, with a character that has a virtual key of its own
     * ('+') and one that has none (the 'ç' key of the ABNT2 layout, the
     * VK_UNDEFINED key of the Swing UI).
     */
    private static final List<Key> RCP_KEYS = List.of(
            new Key(PREFIX + "rcp ctrl shift M àç", SWT.CTRL | SWT.SHIFT | 'm', KeyEvent.VK_M,
                    InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
            new Key(PREFIX + "rcp ctrl mais", SWT.CTRL | '+', KeyEvent.VK_PLUS, InputEvent.CTRL_DOWN_MASK),
            new Key(PREFIX + "rcp shift delete", SWT.SHIFT | SWT.DEL, KeyEvent.VK_DELETE,
                    InputEvent.SHIFT_DOWN_MASK),
            new Key(PREFIX + "rcp ctrl cedilha", SWT.CTRL | 0xE7, KeyEvent.VK_UNDEFINED, InputEvent.CTRL_DOWN_MASK));

    private static ICaseSessionManager manager;
    private static CaseSession session;
    private static BookmarkService bookmarks;
    private static String caseDir;
    private static CaseBookmarkFiles caseBookmarks;

    @BeforeAll
    static void openCase() throws Exception {
        caseDir = System.getProperty("case.dir");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping the bookmark key round trip");
        manager = new CaseSessionService();
        session = manager.open(List.of(Path.of(caseDir)));
        caseBookmarks = CaseBookmarkFiles.snapshot(session.getCasePaths());
        bookmarks = new BookmarkService(manager);
        for (List<Key> keys : List.of(SWING_KEYS, RCP_KEYS)) {
            for (Key key : keys) {
                assumeTrue(bookmarks.getBookmarkOfKey(key.accelerator()).isEmpty(),
                        "the case already has the key " + key.legacyText());
                assumeTrue(!bookmarks.getBookmarkNames().contains(key.bookmark()),
                        "the case already has the bookmark " + key.bookmark());
            }
        }
    }

    @AfterAll
    static void cleanup() throws Exception {
        if (session == null) {
            return;
        }
        try {
            try {
                for (String name : bookmarks.getBookmarkNames()) {
                    if (name.startsWith(PREFIX)) {
                        bookmarks.deleteBookmark(name);
                    }
                }
                bookmarks.flush();
            } finally {
                manager.close();
            }
        } finally {
            if (caseBookmarks != null) {
                caseBookmarks.restore();
            }
        }
    }

    @Test
    @Order(1)
    void keysGivenInSwingWorkInTheRcp() throws Exception {
        List<String> args = new ArrayList<>(List.of("writekeys", caseDir));
        for (Key key : SWING_KEYS) {
            args.add(key.bookmark() + "|" + key.keyCode() + "|" + key.modifiersEx());
        }
        List<String> output = ChildJvm.run(Child.class, CHILD_TIMEOUT, args.toArray(String[]::new));
        assertTrue(output.contains("WRITE_OK"), "the plain engine JVM must write the keys: " + output);

        // the state the other process saved
        session.getSource().getMultiBookmarks().loadState();
        for (Key key : SWING_KEYS) {
            String name = key.bookmark();
            assertTrue(bookmarks.getBookmarkNames().contains(name), name);
            assertEquals(Optional.of(key.legacyText()), bookmarks.getKeyText(name), "text of the key of " + name);
            assertEquals(OptionalInt.of(key.accelerator()), bookmarks.getKey(name), "accelerator of " + name);
            assertTrue(bookmarks.hasKey(name, key.accelerator()), name);
            assertEquals(Optional.of(name), bookmarks.getBookmarkOfKey(key.accelerator()),
                    "the key " + key.legacyText() + " must add to " + name);
            assertEquals(Optional.of(name), bookmarks.getBookmarkOfKey(key.accelerator() | SWT.ALT),
                    "Alt+" + key.legacyText() + " must remove from " + name);
        }
    }

    @Test
    @Order(2)
    void keysGivenInTheRcpWorkInSwing() throws Exception {
        for (Key key : RCP_KEYS) {
            bookmarks.createBookmark(key.bookmark());
            assertTrue(bookmarks.isStorableKey(key.accelerator()), key.bookmark());
            bookmarks.setKey(key.bookmark(), key.accelerator());
            assertEquals(Optional.of(key.legacyText()), bookmarks.getKeyText(key.bookmark()));
        }
        bookmarks.flush();

        List<String> output = ChildJvm.run(Child.class, CHILD_TIMEOUT, "keys", PREFIX + "rcp", caseDir);
        for (Key key : RCP_KEYS) {
            String name = key.bookmark();
            KeyStroke expected = key.legacyStroke();
            assertEquals("KEY|" + name + "|" + expected.getKeyCode() + "|" + expected.getModifiers() + "|true",
                    line(output, "KEY|" + name + "|"), "key stroke the Swing UI reads for " + name);
            assertEquals("LOOKUP|" + name + "|" + name + "|" + name, line(output, "LOOKUP|" + name + "|"),
                    "the Swing manager must select " + name + " by the key and by Alt+key");
        }
    }

    @Test
    @Order(3)
    void aKeyRemovedInTheRcpIsGoneForSwing() throws Exception {
        Key key = RCP_KEYS.get(0);
        String name = key.bookmark();
        assumeTrue(bookmarks.hasKey(name, key.accelerator()), "needs the key given by the previous test");
        bookmarks.removeKey(name);
        bookmarks.flush();
        assertTrue(bookmarks.getKeyText(name).isEmpty());
        assertTrue(bookmarks.getBookmarkOfKey(key.accelerator()).isEmpty());

        List<String> output = ChildJvm.run(Child.class, CHILD_TIMEOUT, "keys", PREFIX + "rcp", caseDir);
        assertEquals("KEY|" + name + "|-", line(output, "KEY|" + name + "|"));
        assertEquals("LOOKUP|" + name + "|-|-", line(output, "LOOKUP|" + name + "|"));
        // the other keys stay
        Key other = RCP_KEYS.get(1);
        assertEquals("LOOKUP|" + other.bookmark() + "|" + other.bookmark() + "|" + other.bookmark(),
                line(output, "LOOKUP|" + other.bookmark() + "|"));
    }

    private static String line(List<String> output, String start) {
        return output.stream().filter(l -> l.startsWith(start)).findFirst()
                .orElseThrow(() -> new AssertionError("no line '" + start + "...' in the child output: " + output));
    }

    /**
     * Plain-classpath child: the engine as the Swing UI uses it, without OSGi.
     *
     * <ul>
     * <li>{@code writekeys <caseDir> <name|keyCode|modifiersEx>...} - creates
     * each bookmark and gives it the key stroke of the Swing manager, then
     * saves synchronously;</li>
     * <li>{@code keys <prefix> <caseDir>} - for each bookmark whose name starts
     * with the prefix, prints {@code KEY|name|keyCode|modifiers|onKeyRelease}
     * (or {@code KEY|name|-}) and {@code LOOKUP|name|byKey|byAltKey}: the
     * bookmarks that the map of the legacy manager gives for the key and for
     * the key with Alt ({@code -} when none).</li>
     * </ul>
     */
    static final class Child {

        public static void main(String[] args) throws Exception {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            String mode = args[0];
            if ("writekeys".equals(mode)) {
                IPEDMultiSource source = open(args[1]);
                try {
                    IMultiBookmarks marks = source.getMultiBookmarks();
                    for (int i = 2; i < args.length; i++) {
                        String[] parts = args[i].split("\\|");
                        marks.newBookmark(parts[0]);
                        marks.setBookmarkKeyStroke(parts[0],
                                KeyStroke.getKeyStroke(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), true));
                    }
                    marks.saveState(true);
                } finally {
                    source.close();
                }
                out.println("WRITE_OK");
            } else if ("keys".equals(mode)) {
                IPEDMultiSource source = open(args[2]);
                try {
                    keys(out, source.getMultiBookmarks(), args[1]);
                } finally {
                    source.close();
                }
                out.println("KEYS_OK");
            } else {
                throw new IllegalArgumentException("Unknown mode: " + mode);
            }
        }

        private static IPEDMultiSource open(String caseDir) {
            List<iped.data.IIPEDSource> sources = new ArrayList<>();
            sources.add(new IPEDSource(new File(caseDir), null, false));
            return new IPEDMultiSource(sources);
        }

        private static void keys(PrintStream out, IMultiBookmarks marks, String prefix) {
            // the map of the legacy manager, as updateList builds it: the
            // bookmarks in the collator order of BookmarkAndKey, each key and
            // its Alt variant (getRemoveKey)
            Collator collator = Collator.getInstance();
            collator.setStrength(Collator.PRIMARY);
            List<String> ordered = new ArrayList<>(marks.getBookmarkSet());
            ordered.sort(collator);
            Map<KeyStroke, String> keystrokeToBookmark = new HashMap<>();
            for (String name : ordered) {
                KeyStroke key = marks.getBookmarkKeyStroke(name);
                if (key != null) {
                    keystrokeToBookmark.put(key, name);
                    keystrokeToBookmark.put(removeKey(key), name);
                }
            }
            for (String name : new TreeSet<>(marks.getBookmarkSet())) {
                if (!name.startsWith(prefix)) {
                    continue;
                }
                KeyStroke key = marks.getBookmarkKeyStroke(name);
                if (key == null) {
                    out.println("KEY|" + name + "|-");
                    out.println("LOOKUP|" + name + "|-|-");
                    continue;
                }
                out.println("KEY|" + name + "|" + key.getKeyCode() + "|" + key.getModifiers() + "|"
                        + key.isOnKeyRelease());
                out.println("LOOKUP|" + name + "|" + keystrokeToBookmark.getOrDefault(key, "-") + "|"
                        + keystrokeToBookmark.getOrDefault(removeKey(key), "-"));
            }
        }

        /** {@code BookmarksManager.getRemoveKey} ({@code :711-713}). */
        private static KeyStroke removeKey(KeyStroke key) {
            return KeyStroke.getKeyStroke(key.getKeyCode(), key.getModifiers() | InputEvent.ALT_DOWN_MASK, true);
        }
    }
}
