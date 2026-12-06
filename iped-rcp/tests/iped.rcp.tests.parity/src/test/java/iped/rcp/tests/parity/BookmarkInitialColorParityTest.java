package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.rcp.core.awt.AwtBookmarkValues;
import iped.rcp.core.bookmarks.BookmarkColors;
import iped.rcp.core.bookmarks.BookmarkService;

/**
 * Task T153 (inventory BM-07): the initial color of a new bookmark of the
 * bookmark manager is the one the Swing manager gives
 * ({@code BookmarkColorsUtil.getInitialColor}) for the same name, the same
 * used colors and the same color memory {@code bkmclr.dat}, and the memory is
 * shared: a color the RCP remembers is the initial color in the Swing UI, and
 * the other way round. The legacy class runs in child JVMs
 * ({@link LegacyBookmarkColors}) whose {@code user.home} is a folder of the
 * test: no test reads or writes the memory of the user. No case is needed.
 */
class BookmarkInitialColorParityTest {

    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(3);

    /** Names of every kind: accents, case, digits, spaces, long and short. */
    private static List<String> names() {
        List<String> names = new ArrayList<>(List.of("Relevantes", "relevantes", "RELEVANTES", "Imagens àçãé",
                "Ação", "x", "", " ", "Bookmark 1", "Bookmark 2", "Conversas WhatsApp", "Pornografia infantil",
                "Documentos financeiros 2024", "ÇÃÕ ÁÉÍ", "a b c d e f g h i j k l m n o p q r s t u v w x y z"));
        Random random = new Random(153);
        String letters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 àçãéêíóõú";
        for (int i = 0; i < 120; i++) {
            StringBuilder name = new StringBuilder();
            int length = 1 + random.nextInt(24);
            for (int j = 0; j < length; j++) {
                name.append(letters.charAt(random.nextInt(letters.length())));
            }
            names.add(name.toString());
        }
        return names;
    }

    /** Sets of used colors: none, some standard ones, all of them, and colors out of the palette. */
    private static List<Set<Integer>> usedColorSets() {
        int[] palette = BookmarkColors.palette();
        List<Set<Integer>> sets = new ArrayList<>();
        sets.add(Set.of());
        Set<Integer> firstTen = new HashSet<>();
        for (int i = 0; i < 10; i++) {
            firstTen.add(palette[i]);
        }
        sets.add(firstTen);
        Set<Integer> allStandard = new HashSet<>();
        for (int i = 0; i < BookmarkColors.STANDARD_COUNT; i++) {
            allStandard.add(palette[i]);
        }
        sets.add(allStandard);
        Set<Integer> allButOne = new HashSet<>(allStandard);
        allButOne.remove(palette[17]);
        sets.add(allButOne);
        Random random = new Random(1530);
        Set<Integer> randomSome = new HashSet<>(Set.of(0x123456, 0xFEDCBA, palette[36], palette[37]));
        for (int i = 0; i < 20; i++) {
            randomSome.add(palette[random.nextInt(BookmarkColors.STANDARD_COUNT)]);
        }
        sets.add(randomSome);
        return sets;
    }

    @Test
    void theInitialColorIsTheLegacyOneWithoutMemory(@TempDir Path tmp) throws Exception {
        Path home = Files.createDirectories(tmp.resolve("home"));
        List<String> scenarios = new ArrayList<>();
        List<Integer> expected = new ArrayList<>();
        for (Set<Integer> used : usedColorSets()) {
            for (String name : names()) {
                scenarios.add(hexList(used) + "|" + name);
                expected.add(BookmarkColors.initialColor(AwtBookmarkValues.colorMemoKey(name), used, Map.of()));
            }
        }
        List<Integer> legacy = legacyInitialColors(home, scenarios, tmp.resolve("scenarios.txt"));
        assertEquals(expected.size(), legacy.size(), "one legacy color per scenario");
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(hex(legacy.get(i)), hex(expected.get(i)), "initial color of: " + scenarios.get(i));
        }
        assertFalse(Files.exists(home.resolve(".iped").resolve("bkmclr.dat")), "reading writes no memory");
    }

    @Test
    void aColorTheRcpRemembersIsTheInitialColorOfTheSwingUi(@TempDir Path tmp) throws Exception {
        Path home = Files.createDirectories(tmp.resolve("home"));
        Path memo = home.resolve(".iped").resolve("bkmclr.dat");
        int[] palette = BookmarkColors.palette();
        AwtBookmarkValues.storeColorMemo(memo, "Relevantes", palette[3]);
        AwtBookmarkValues.storeColorMemo(memo, "Imagens àçãé", 0x10A0F0); // out of the palette
        AwtBookmarkValues.storeColorMemo(memo, "relevantes", palette[30]); // replaces, case ignored
        AwtBookmarkValues.storeColorMemo(memo, "Conversas", palette[0]);
        assertTrue(Files.isRegularFile(memo), "the memory is written, its folder created");
        assertEquals(List.of(AwtBookmarkValues.colorMemoKey("Relevantes"),
                AwtBookmarkValues.colorMemoKey("Imagens àçãé"), AwtBookmarkValues.colorMemoKey("Conversas")),
                new ArrayList<>(AwtBookmarkValues.readColorMemo(memo).keySet()), "a name keeps its place");
        assertFalse(Files.exists(memo.resolveSibling("bkmclr.dat.tmp")), "no temporary file is left");

        // the Swing UI reads it: the remembered color, whatever the case of the name
        List<String> scenarios = List.of("|relevantes", "|RELEVANTES", "|Imagens ÀÇÃÉ", "|conversas", "|Other");
        List<Integer> legacy = legacyInitialColors(home, scenarios, tmp.resolve("scenarios.txt"));
        assertEquals(List.of(hex(palette[30]), hex(palette[30]), hex(0x10A0F0), hex(palette[0]),
                hex(BookmarkColors.initialColor(AwtBookmarkValues.colorMemoKey("Other"), Set.of(), Map.of()))),
                legacy.stream().map(BookmarkInitialColorParityTest::hex).collect(Collectors.toList()));
        // and so does the RCP
        Map<Integer, Integer> read = AwtBookmarkValues.readColorMemo(memo);
        assertEquals(palette[30], BookmarkColors.initialColor(AwtBookmarkValues.colorMemoKey("RELEVANTES"),
                Set.of(), read));
    }

    @Test
    void aColorTheSwingUiRemembersIsTheInitialColorOfTheRcp(@TempDir Path tmp) throws Exception {
        Path home = Files.createDirectories(tmp.resolve("home"));
        Files.createDirectories(home.resolve(".iped")); // the legacy writer does not create it
        Path memo = home.resolve(".iped").resolve("bkmclr.dat");
        int[] palette = BookmarkColors.palette();
        legacyStore(home, palette[12], "Ação");
        legacyStore(home, palette[25], "Pornografia infantil");
        Map<Integer, Integer> read = AwtBookmarkValues.readColorMemo(memo);
        assertEquals(palette[12], BookmarkColors.initialColor(AwtBookmarkValues.colorMemoKey("AÇÃO"),
                Set.of(palette[12]), read), "a remembered color even when a bookmark uses it");
        assertEquals(palette[25],
                BookmarkColors.initialColor(AwtBookmarkValues.colorMemoKey("pornografia infantil"), Set.of(), read));

        // the RCP adds a name: the colors the Swing UI remembered stay, in order
        AwtBookmarkValues.storeColorMemo(memo, "Nova", palette[5]);
        assertEquals(List.of(AwtBookmarkValues.colorMemoKey("Ação"),
                AwtBookmarkValues.colorMemoKey("Pornografia infantil"), AwtBookmarkValues.colorMemoKey("Nova")),
                new ArrayList<>(AwtBookmarkValues.readColorMemo(memo).keySet()));
        List<Integer> legacy = legacyInitialColors(home, List.of("|nova", "|ação"), tmp.resolve("scenarios.txt"));
        assertEquals(List.of(hex(palette[5]), hex(palette[12])),
                legacy.stream().map(BookmarkInitialColorParityTest::hex).collect(Collectors.toList()));
    }

    @Test
    void theServiceReadsTheMemoryOfItsProperty() {
        String previous = System.getProperty(BookmarkService.COLOR_MEMO_FILE_PROP);
        try {
            System.setProperty(BookmarkService.COLOR_MEMO_FILE_PROP, "  target/x/bkmclr.dat ");
            assertEquals(Path.of("target/x/bkmclr.dat"), BookmarkService.colorMemoFile());
            System.clearProperty(BookmarkService.COLOR_MEMO_FILE_PROP);
            assertEquals(AwtBookmarkValues.colorMemoFile(), BookmarkService.colorMemoFile(),
                    "without the property, the memory of the legacy manager");
        } finally {
            if (previous != null) {
                System.setProperty(BookmarkService.COLOR_MEMO_FILE_PROP, previous);
            }
        }
    }

    private static List<Integer> legacyInitialColors(Path home, List<String> scenarios, Path file) throws Exception {
        Files.write(file, scenarios, StandardCharsets.UTF_8);
        List<Integer> colors = new ArrayList<>();
        for (String line : ChildJvm.run(LegacyBookmarkColors.class, CHILD_TIMEOUT, "initial", home.toString(),
                file.toString())) {
            if (line.startsWith("INITIAL|")) {
                colors.add(Integer.parseInt(line.substring("INITIAL|".length()), 16));
            }
        }
        return colors;
    }

    private static void legacyStore(Path home, int rgb, String name) throws Exception {
        // the name as hex of its UTF-8 bytes: a command line may not keep accents
        List<String> output = ChildJvm.run(LegacyBookmarkColors.class, CHILD_TIMEOUT, "store", home.toString(),
                hex(rgb), HexFormat.of().formatHex(name.getBytes(StandardCharsets.UTF_8)));
        assertTrue(output.contains("STORE_OK"), "the legacy store must end: " + output);
    }

    private static String hexList(Set<Integer> colors) {
        return colors.stream().map(BookmarkInitialColorParityTest::hex).collect(Collectors.joining(","));
    }

    private static String hex(int rgb) {
        return String.format("%06X", rgb & 0xFFFFFF);
    }
}
