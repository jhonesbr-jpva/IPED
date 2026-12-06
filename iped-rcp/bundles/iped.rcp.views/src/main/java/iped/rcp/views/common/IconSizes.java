package iped.rcp.views.common;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.utils.UTF8Properties;

/**
 * The icon sizes of "Icon size" (task T153, inventory WS-09; legacy
 * {@code iped.app.ui.utils.UiIconSize} and {@code MenuListener.java:502-535}):
 * the size, in points at 100%, of the category icons, of the gallery icons
 * and of the icons of the tables and the other views, kept in the file of the
 * legacy UI, {@code ~/.iped/UiIconSize.txt}, in its format, so the two UIs
 * share it. The property {@value #FILE_PROP} names another file (the tests
 * point it to their target folder, so they never touch the user's file).
 *
 * <p>
 * The file is read once per program, with the legacy rules: a missing size
 * is the default, and a file without one of the sizes or without its
 * {@code LastSaved} line has the sizes under the defaults raised to them. A
 * missing file reads as the defaults; the legacy reader writes it then, the
 * RCP only when a size changes. A change ({@link #set}) writes the file as
 * the legacy writer does and calls the listeners of that size. UI thread.
 */
public final class IconSizes {

    private static final Logger LOGGER = LoggerFactory.getLogger(IconSizes.class);

    /** System property naming the file of the sizes instead of {@code ~/.iped/UiIconSize.txt}. */
    public static final String FILE_PROP = "iped.rcp.iconsize.file";

    /** The size of the category icons (legacy {@code CatIconSize}). */
    public static final int CATEGORIES = 0;

    /** The size of the gallery icons (legacy {@code GalleryIconSize}). */
    public static final int GALLERY = 1;

    /** The size of the icons of the tables and the other views (legacy {@code TableIconSize}). */
    public static final int TABLES = 2;

    /** The range and step of the spinners of the legacy dialog. */
    public static final int MIN = 16;
    public static final int MAX = 32;
    public static final int STEP = 2;

    /**
     * The defaults ({@code IconManager.defaultCategorySize},
     * {@code defaultGallerySize} and {@code defaultSize}).
     */
    static final int[] DEFAULTS = { 20, 24, 18 };

    private static final String[] KEYS = { "CatIconSize", "GalleryIconSize", "TableIconSize" }; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    private static final String[] COMMENTS = { "for categories", "in the gallery", //$NON-NLS-1$ //$NON-NLS-2$
            "in tables and other UI elements" }; //$NON-NLS-1$
    private static final String LAST_SAVED_KEY = "LastSaved"; //$NON-NLS-1$

    /** The sizes in use, read on first use. UI thread. */
    private static int[] sizes;

    private static final List<List<Runnable>> LISTENERS = List.of(new CopyOnWriteArrayList<>(),
            new CopyOnWriteArrayList<>(), new CopyOnWriteArrayList<>());

    private IconSizes() {
    }

    /** The size of {@code kind} ({@link #CATEGORIES}, {@link #GALLERY} or {@link #TABLES}). */
    public static int get(int kind) {
        return sizes()[kind];
    }

    /** The default size of {@code kind}. */
    public static int defaultOf(int kind) {
        return DEFAULTS[kind];
    }

    /**
     * Sets the size of {@code kind}, writes the file and calls the listeners
     * of that size when it changed (legacy: each change of a spinner applies
     * and saves at once).
     */
    public static void set(int kind, int size) {
        int[] current = sizes();
        if (current[kind] == size) {
            return;
        }
        current[kind] = size;
        try {
            write(file(), current);
        } catch (IOException e) {
            LOGGER.warn("Could not save the icon sizes to {}", file(), e);
        }
        for (Runnable listener : LISTENERS.get(kind)) {
            try {
                listener.run();
            } catch (RuntimeException e) {
                LOGGER.warn("A view failed to apply the icon size", e);
            }
        }
    }

    /**
     * Calls {@code listener} after each change of the size of {@code kind}
     * (UI thread).
     *
     * @return the action that removes the listener
     */
    public static Runnable addListener(int kind, Runnable listener) {
        LISTENERS.get(kind).add(listener);
        return () -> LISTENERS.get(kind).remove(listener);
    }

    private static int[] sizes() {
        if (sizes == null) {
            sizes = read(file());
        }
        return sizes;
    }

    /** The file of the sizes: {@value #FILE_PROP}, else the legacy one. */
    static Path file() {
        String override = System.getProperty(FILE_PROP);
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        return Path.of(System.getProperty("user.home"), ".iped", "UiIconSize.txt"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * Reads the sizes of {@code file} as the legacy {@code loadUserSetting}
     * does (without writing a missing or incomplete file). Never throws: what
     * cannot be read keeps its default. Public for the parity test of the
     * shared file; the views use {@link #get}.
     */
    public static int[] read(Path file) {
        int[] read = DEFAULTS.clone();
        File source = file.toFile();
        if (!source.isFile()) {
            return read;
        }
        try {
            UTF8Properties properties = new UTF8Properties();
            properties.load(source);
            boolean missing = properties.getProperty(LAST_SAVED_KEY) == null;
            for (int i = 0; i < KEYS.length; i++) {
                String value = properties.getProperty(KEYS[i]);
                if (value != null) {
                    read[i] = Integer.parseInt(value.trim());
                } else {
                    missing = true;
                }
            }
            if (missing) {
                for (int i = 0; i < KEYS.length; i++) {
                    read[i] = Math.max(read[i], DEFAULTS[i]);
                }
            }
        } catch (IOException | RuntimeException e) {
            // the legacy reader keeps the sizes read before the failure
            LOGGER.warn("Could not read the icon sizes of {}", file, e);
        }
        return read;
    }

    /**
     * Writes {@code values} as the legacy {@code saveUserSetting} does: a
     * comment and a line per size, a blank line after each, and the time of
     * the save, in UTF-8 with the platform line separator. Public for the
     * parity test of the shared file; the views use {@link #set}.
     */
    public static void write(Path file, int[] values) throws IOException {
        Path folder = file.toAbsolutePath().getParent();
        if (folder != null) {
            Files.createDirectories(folder);
        }
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < KEYS.length; i++) {
            lines.add("# Size of icons used " + COMMENTS[i]); //$NON-NLS-1$
            lines.add(KEYS[i] + " = " + values[i]); //$NON-NLS-1$
            lines.add(""); //$NON-NLS-1$
        }
        lines.add(LAST_SAVED_KEY + " = " + new Date()); //$NON-NLS-1$
        Files.write(file, lines, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.CREATE);
    }
}
