package iped.rcp.tests.parity;

import java.awt.Color;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import iped.app.ui.bookmarks.BookmarkColorsUtil;

/**
 * Child process of {@link BookmarkInitialColorParityTest} (task T153): runs
 * the legacy {@code BookmarkColorsUtil} of the Swing bookmark manager with
 * {@code user.home} set to a folder of the test, so that its color memory is
 * {@code <home>/.iped/bkmclr.dat} and never the memory of the user. The legacy
 * class reads the memory once, when it is loaded: the home is set first, and
 * each scenario runs in its own process.
 *
 * <p>
 * Usage:
 * <ul>
 * <li>{@code initial <home> <scenarios>}: for each line {@code used|name} of
 * the UTF-8 file {@code scenarios} ({@code used}: the used colors, hex
 * {@code RRGGBB} separated by commas, maybe none), prints
 * {@code INITIAL|RRGGBB} with {@code BookmarkColorsUtil.getInitialColor};</li>
 * <li>{@code store <home> <RRGGBB> <name>}: remembers the color of the name
 * ({@code storeNameToColor}; the name as hex of its UTF-8 bytes, which a
 * command line keeps whatever the accents) and prints {@code STORE_OK}.</li>
 * </ul>
 */
public final class LegacyBookmarkColors {

    private LegacyBookmarkColors() {
    }

    public static void main(String[] args) throws Exception {
        // before the legacy class is loaded: it reads the memory of this home
        System.setProperty("user.home", args[1]);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        switch (args[0]) {
            case "initial" -> {
                List<String> lines = Files.readAllLines(Path.of(args[2]), StandardCharsets.UTF_8);
                for (String line : lines) {
                    int bar = line.indexOf('|');
                    Set<Color> used = new HashSet<>();
                    for (String hex : line.substring(0, bar).split(",")) {
                        if (!hex.isBlank()) {
                            used.add(new Color(Integer.parseInt(hex, 16)));
                        }
                    }
                    Color color = BookmarkColorsUtil.getInitialColor(used, line.substring(bar + 1));
                    out.println("INITIAL|" + String.format("%06X", color.getRGB() & 0xFFFFFF));
                }
            }
            case "store" -> {
                String name = new String(HexFormat.of().parseHex(args[3]), StandardCharsets.UTF_8);
                BookmarkColorsUtil.storeNameToColor(name, new Color(Integer.parseInt(args[2], 16)));
                out.println("STORE_OK");
            }
            default -> throw new IllegalArgumentException("Unknown mode: " + args[0]);
        }
    }
}
