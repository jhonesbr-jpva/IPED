package iped.rcp.app.settings;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The user's UI scale setting, {@code ~/.iped/UiScale.txt} (task T124,
 * FR-019/FR-031): reader and writer ported from the legacy Swing
 * {@code iped.app.ui.utils.UiScale}, so the analysis UI no longer loads that
 * class while both UIs and the processing JVM keep sharing one file in one
 * format: key {@code uiScale}, value {@code auto} (the default: native
 * scaling, per monitor) or a fixed factor such as {@code 1.5}.
 *
 * <p>
 * The file is parsed as the legacy reader parses it (the rules of
 * {@code iped.utils.UTF8Properties}: UTF-8, BOM skipped, {@code #} comment
 * lines, {@code key = value} split at the first unescaped {@code =}, both sides
 * trimmed, the last occurrence wins), and written byte for byte as the legacy
 * writer writes it (its three comment lines, then {@code uiScale = <value>},
 * each line ended by the platform line separator), but atomically: readers
 * never see a missing or half-written file. A missing file reads as
 * {@code auto}, without being created.
 *
 * <p>
 * Plain JDK on purpose: {@link iped.rcp.app.startup.EarlyStartup} reads the
 * setting before SWT, the engine and the logging are loaded, so this class
 * references none of them and returns the problems it meets to its caller
 * instead of logging them.
 */
public final class UiScaleSettings {

    /** Native scaling: the value of a missing or unreadable setting. */
    public static final String AUTO = "auto";

    /** Key of the setting in the file. */
    public static final String KEY = "uiScale";

    /** File name, in the {@code .iped} folder of the user's home. */
    public static final String FILE_NAME = "UiScale.txt";

    /** The comment lines the legacy writer puts before the setting. */
    private static final List<String> HEADER = List.of("# Sets the user interface scaling factor.",
            "# \"" + AUTO + "\" to use the default automatic scaling based on the screen resolution.",
            "# Use a float point value to set a fixed scale, e.g. " + KEY + " = 1.5");

    /** UTF-8 byte order mark, skipped at the start of the file as the legacy reader does. */
    private static final String BOM = "\uFEFF";

    private UiScaleSettings() {
    }

    /**
     * The setting read from the file.
     *
     * @param value   {@link #AUTO}, or the fixed factor in the legacy reader's
     *                format ({@code 0.000}, e.g. {@code 1.500})
     * @param factor  the fixed factor, or {@code null} for {@link #AUTO}
     * @param problem why the file could not be read or holds no valid value
     *                (the setting is then {@link #AUTO}), or {@code null}
     */
    public record Reading(String value, Double factor, Exception problem) {

        static Reading auto(Exception problem) {
            return new Reading(AUTO, null, problem);
        }

        /** Whether the setting is native scaling. */
        public boolean isAuto() {
            return factor == null;
        }

        /**
         * The {@code swt.autoScale} value of the setting: the percentage of a
         * fixed factor ({@code 1.5} is {@code 150}), empty for native scaling,
         * which is the SWT default.
         */
        public Optional<String> swtAutoScale() {
            return factor == null ? Optional.empty() : Optional.of(String.valueOf(Math.round(factor * 100)));
        }
    }

    /** {@code <user.home>/.iped/UiScale.txt}, the file of the legacy UI too. */
    public static Path defaultFile() {
        return Path.of(System.getProperty("user.home"), ".iped", FILE_NAME);
    }

    /**
     * Reads the setting of {@code file}. Never throws: a missing file is
     * {@link #AUTO} without a problem, and an unreadable file, or a value that
     * is neither {@code auto} nor a positive factor, is {@link #AUTO} with the
     * problem.
     */
    public static Reading read(Path file) {
        String raw;
        try {
            raw = rawValue(file);
        } catch (NoSuchFileException e) {
            return Reading.auto(null);
        } catch (IOException | RuntimeException e) {
            return Reading.auto(new IOException("Cannot read the UI scale setting " + file + ": " + e, e));
        }
        if (raw == null || raw.equalsIgnoreCase(AUTO)) {
            return Reading.auto(null);
        }
        try {
            double factor = parseFactor(raw);
            return new Reading(format(factor), factor, null);
        } catch (IllegalArgumentException e) {
            return Reading.auto(new IllegalArgumentException("Invalid " + KEY + " value '" + raw + "' in " + file
                    + " (" + AUTO + " or a positive factor such as 1.5 expected): native scaling used", e));
        }
    }

    /**
     * Writes {@code value} as the setting, replacing the file atomically, in
     * the legacy writer's format. {@code value} is written as given (trimmed),
     * as the legacy dialog does: check it with {@link #isValid(String)} first.
     *
     * @throws IOException if the file or its folder cannot be written
     */
    public static void write(Path file, String value) throws IOException {
        Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        List<String> lines = new java.util.ArrayList<>(HEADER);
        lines.add(KEY + " = " + value.trim());
        Path temp = folder.resolve(FILE_NAME + "." + ProcessHandle.current().pid() + "." + System.nanoTime() + ".tmp");
        try {
            Files.write(temp, lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Whether {@code text} is a setting the dialog accepts: {@code auto}, in
     * any case, or a positive finite factor ({@code Double.parseDouble}
     * syntax, as the legacy reader parses it).
     */
    public static boolean isValid(String text) {
        if (text == null) {
            return false;
        }
        String value = text.trim();
        if (value.equalsIgnoreCase(AUTO)) {
            return true;
        }
        try {
            parseFactor(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * The value to write for a valid dialog input: {@link #AUTO} for any case
     * of {@code auto}, otherwise the trimmed input as typed (legacy dialog).
     */
    public static String normalize(String text) {
        String value = text.trim();
        return value.equalsIgnoreCase(AUTO) ? AUTO : value;
    }

    /**
     * The last {@code uiScale} value of the file, trimmed, or null. Bytes that
     * are not UTF-8 (a comment saved in another encoding) are replaced, never
     * fatal, as with the legacy reader's {@code InputStreamReader}.
     */
    private static String rawValue(Path file) throws IOException {
        String value = null;
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            boolean first = true;
            while ((line = in.readLine()) != null) {
                if (first) {
                    first = false;
                    if (line.startsWith(BOM)) {
                        line = line.substring(1);
                    }
                }
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                int separator = line.indexOf('=');
                while (separator > 0 && line.charAt(separator - 1) == '\\') {
                    separator = line.indexOf('=', separator + 1);
                }
                if (separator > 0) {
                    String key = line.substring(0, separator).replace("\\=", "=").trim();
                    if (key.equals(KEY)) {
                        value = line.substring(separator + 1).replace("\\=", "=").trim();
                    }
                }
            }
        }
        return value;
    }

    /** A positive finite factor, or IllegalArgumentException. */
    private static double parseFactor(String value) {
        double factor = Double.parseDouble(value.trim()); // NumberFormatException is an IllegalArgumentException
        if (!Double.isFinite(factor) || factor <= 0) {
            throw new IllegalArgumentException("not a positive finite factor: " + value);
        }
        return factor;
    }

    /** The legacy reader's format of a factor: {@code 0.000}, US digits. */
    private static String format(double factor) {
        return new DecimalFormat("0.000", DecimalFormatSymbols.getInstance(Locale.US)).format(factor);
    }
}
