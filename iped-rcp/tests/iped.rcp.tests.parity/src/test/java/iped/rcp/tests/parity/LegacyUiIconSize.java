package iped.rcp.tests.parity;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import iped.app.ui.utils.UiIconSize;

/**
 * Child process of {@link IconSizesParityTest} (task T153): runs the legacy
 * {@code UiIconSize} of the Swing UI with {@code user.home} set to a folder of
 * the test, so that its file is {@code <home>/.iped/UiIconSize.txt} and never
 * the file of the user. The legacy class fixes its file when it is loaded: the
 * home is set first.
 *
 * <p>
 * Usage:
 * <ul>
 * <li>{@code load <home> <scenarios>}: for each file of the folder
 * {@code scenarios}, by name ({@code missing} deletes the file of the home
 * instead), puts its content in the file of the home, reads the sizes with
 * {@code loadUserSetting} and prints
 * {@code SIZES|<scenario>|<categories>,<gallery>,<tables>|<rewritten>}, where
 * {@code rewritten} tells whether the legacy reader wrote the file;</li>
 * <li>{@code save <home> <categories>,<gallery>,<tables>}: writes the sizes
 * with {@code saveUserSetting} and prints {@code SAVE_OK}.</li>
 * </ul>
 */
public final class LegacyUiIconSize {

    /** The name of the scenario without a file. */
    static final String MISSING = "missing";

    private LegacyUiIconSize() {
    }

    public static void main(String[] args) throws Exception {
        // before the legacy class is loaded: it fixes the file of this home
        System.setProperty("user.home", args[1]);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        Path file = Path.of(args[1], ".iped", "UiIconSize.txt");
        switch (args[0]) {
            case "load" -> {
                List<Path> scenarios;
                try (Stream<Path> files = Files.list(Path.of(args[2]))) {
                    scenarios = new ArrayList<>(files.sorted().toList());
                }
                for (Path scenario : scenarios) {
                    String name = scenario.getFileName().toString();
                    byte[] before;
                    if (name.equals(MISSING)) {
                        Files.deleteIfExists(file);
                        before = null;
                    } else {
                        Files.createDirectories(file.getParent());
                        Files.copy(scenario, file, StandardCopyOption.REPLACE_EXISTING);
                        before = Files.readAllBytes(file);
                    }
                    int[] sizes = UiIconSize.loadUserSetting();
                    boolean rewritten = Files.exists(file)
                            && (before == null || !Arrays.equals(before, Files.readAllBytes(file)));
                    out.println("SIZES|" + name + "|" + join(sizes) + "|" + rewritten);
                }
            }
            case "save" -> {
                String[] values = args[2].split(",");
                UiIconSize.saveUserSetting(IntStream.range(0, values.length)
                        .map(i -> Integer.parseInt(values[i])).toArray());
                out.println("SAVE_OK");
            }
            default -> throw new IllegalArgumentException("Unknown mode: " + args[0]);
        }
    }

    static String join(int[] sizes) {
        return IntStream.of(sizes).mapToObj(Integer::toString).collect(Collectors.joining(","));
    }
}
