package iped.rcp.app.settings;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The user's choice of View ▸ "Clear browser data on exit" (task T208; user
 * decision DS-06(d) of 2026-12-08; inventory MP-12, DV-91), in
 * {@code ~/.iped/UiBrowserData.txt}: per user, never per case, in the style of
 * the {@code UiTheme.txt} of the theme ({@code ThemePreferences}): a
 * properties file with the key {@value #KEY}, {@code true} or {@code false},
 * off when the file is missing or holds anything else. Read by the exit of the
 * UI and by its start (the cleanup and its retry, {@code BrowserDataFolder})
 * and by the menu item, which writes it.
 *
 * <p>
 * The system property {@value #FILE_PROP} replaces the file (the SWTBot
 * {@code <argLine>} points it into {@code target/}, so no test touches the
 * {@code ~/.iped} of the user). The file is written atomically: the other UIs
 * of the user, which read it at their exit, never see it half written.
 */
public final class BrowserDataSettings {

    /** System property that replaces {@code ~/.iped/UiBrowserData.txt} (test harness hook). */
    public static final String FILE_PROP = "iped.rcp.browserdata.file"; //$NON-NLS-1$

    /** File name, in the {@code .iped} folder of the user's home. */
    public static final String FILE_NAME = "UiBrowserData.txt"; //$NON-NLS-1$

    /** Key of the choice in the file. */
    public static final String KEY = "clearOnExit"; //$NON-NLS-1$

    /**
     * The comment of the file: the data folder holds the profile of the engine
     * (cookies, cache); the map tiles come through the local tile delivery of
     * the map, with {@code no-store}, and never reach it (task T137; DV-133 (d)).
     */
    private static final String COMMENT = "IPED analysis UI: delete the data of the web engine (cookies, cache and " //$NON-NLS-1$
            + "the rest of its profile) when the UI exits: true or false"; //$NON-NLS-1$

    private static final Logger LOGGER = LoggerFactory.getLogger(BrowserDataSettings.class);

    private BrowserDataSettings() {
    }

    /** {@value #FILE_PROP}, else {@code <user.home>/.iped/UiBrowserData.txt}. */
    public static Path file() {
        String override = System.getProperty(FILE_PROP);
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".iped", FILE_NAME); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /** Whether the data of the web engine is deleted when the UI exits (off by default). */
    public static boolean isClearOnExit() {
        return read(file());
    }

    /**
     * Records the choice, replacing the file atomically.
     *
     * @throws IOException if the file or its folder cannot be written
     */
    public static void setClearOnExit(boolean clear) throws IOException {
        write(file(), clear);
    }

    /**
     * The choice in {@code file}: {@code true} only for a {@value #KEY} of
     * {@code true} (any case, trimmed); a missing file is off without a log,
     * an unreadable one off with a WARN.
     */
    static boolean read(Path file) {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (NoSuchFileException e) {
            return false;
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read {}: the browser data is not deleted at exit ({})", file, e.toString()); //$NON-NLS-1$
            return false;
        }
        String value = properties.getProperty(KEY);
        return value != null && Boolean.parseBoolean(value.trim());
    }

    /** Writes {@code clear} as the choice in {@code file}, atomically. */
    static void write(Path file, boolean clear) throws IOException {
        Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        Properties properties = new Properties();
        properties.setProperty(KEY, Boolean.toString(clear));
        Path temp = folder.resolve(file.getFileName() + "." + ProcessHandle.current().pid() + "." + System.nanoTime() //$NON-NLS-1$ //$NON-NLS-2$
                + ".tmp"); //$NON-NLS-1$
        try {
            try (OutputStream out = Files.newOutputStream(temp, StandardOpenOption.CREATE_NEW)) {
                properties.store(out, COMMENT);
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
