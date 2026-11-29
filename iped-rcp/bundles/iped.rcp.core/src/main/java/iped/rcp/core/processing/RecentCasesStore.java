package iped.rcp.core.processing;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Persistent list of recently opened cases behind File ▸ Recent Cases (feature
 * 005, US2, FR-002, data-model §5, research R6). Toolkit-free and
 * headless-testable: an instance is bound to the storage file given to its
 * constructor, and {@link #createDefault()} resolves the per-user location.
 *
 * <h2>Location</h2>
 * {@code ~/.iped/recent-cases.json}, the per-user IPED folder that already holds
 * the UI preferences of feature 004 ({@code UiTheme.txt}, {@code UiScale.txt},
 * {@code ui-workspaces/}). It never lives inside a case, which stays immutable.
 * The {@value #FILE_PROP} system property overrides the file (test harness).
 *
 * <h2>On-disk format, version {@value #FORMAT_VERSION}</h2>
 * A UTF-8 JSON object, newest entry first:
 *
 * <pre>
 * {
 *   "format": "iped-recent-cases",
 *   "version": 1,
 *   "entries": [
 *     { "path": "F:\\cases\\op-123", "lastOpened": "2026-11-28T12:34:56.789Z", "multicase": false }
 *   ]
 * }
 * </pre>
 *
 * {@code path} is absolute; {@code lastOpened} is an ISO-8601 instant;
 * {@code multicase} is true when the path is a multicase folder or case list
 * ({@link RecentCase}). Entries with a missing or invalid path are skipped;
 * a missing or invalid {@code lastOpened} sorts last; a missing
 * {@code multicase} reads as false.
 *
 * <h2>Rules</h2>
 * <ul>
 * <li>Newest first, at most {@value #MAX_ENTRIES} entries.</li>
 * <li>Deduplicated by normalized absolute path, case-insensitive on Windows
 * ({@link #key(Path)}). Links are not resolved: resolving needs file system
 * access, which can block on an offline share.</li>
 * <li>Missing paths are hidden by {@link #listForDisplay()} but kept in the
 * file. An unplugged USB drive or an unreachable share must not erase the
 * entry. Entries leave the file only through the cap, {@link #remove(Path)}
 * (when the user agrees to drop an entry that still exists but no longer holds
 * a case) or {@link #clear()}.</li>
 * <li>A missing or corrupt file, or one of an older format version, is logged
 * and read as an empty list; nothing here throws. The next update copies the
 * bad file to {@code recent-cases.json.bak} and writes a valid one. A file that
 * exists but cannot be read at all (locked) is never overwritten.</li>
 * <li>A file of a newer format version is read as an empty list and is never
 * overwritten: no update, removal or clear touches it, and it is logged once
 * per JVM. Every case carries the UI build it was processed with
 * ({@code <case>/iped/ui}, started by {@code IPED-SearchApp}), so older and
 * newer builds share {@code ~/.iped}, and an older build must not replace the
 * list of a newer one.</li>
 * <li>Writes are atomic: the new list goes to a temporary file in the same
 * folder, is forced to disk and then renamed over the target with
 * {@code ATOMIC_MOVE}, falling back to a plain replacing rename when the file
 * system has no atomic move. A reader sees the old list or the new one, never
 * a torn file. Windows refuses the rename while anyone holds the target open,
 * so it is retried for about a second. An update that still fails is logged
 * and dropped, and the previous file stays intact.</li>
 * <li>Every update re-reads the file first. Updates are serialized inside the
 * JVM, so they never lose each other. Two IPED UI processes are not
 * coordinated: the last writer wins, which can drop an entry the other process
 * recorded at the same moment, but never corrupts the file.</li>
 * </ul>
 */
public final class RecentCasesStore {

    /** Maximum number of entries kept (newest first). */
    public static final int MAX_ENTRIES = 10;

    /** System property overriding the storage file (tests and test harness). */
    public static final String FILE_PROP = "iped.rcp.recentcases.file";

    /** File name in the per-user IPED folder. */
    public static final String FILE_NAME = "recent-cases.json";

    /** Value of the {@code format} member identifying this file. */
    public static final String FORMAT_ID = "iped-recent-cases";

    /**
     * Version written by this class. Files of other versions read as empty;
     * files of a newer version are never overwritten.
     */
    public static final int FORMAT_VERSION = 1;

    /** Sanity bound: a larger file is treated as corrupt rather than parsed. */
    static final long MAX_FILE_BYTES = 1024 * 1024;

    private static final Logger LOGGER = LoggerFactory.getLogger(RecentCasesStore.class);

    /** Serializes the read-modify-write cycles of every store in this JVM. */
    private static final Object UPDATE_LOCK = new Object();

    /** Files already reported as written by a newer build: logged once, not on every menu opening. */
    private static final Set<Path> REPORTED_NEWER = ConcurrentHashMap.newKeySet();

    private static final boolean IGNORE_CASE = File.separatorChar == '\\';

    /**
     * Read attempts on transient failures, about 100 ms in all. Reads may run on
     * the UI thread (menu), so this budget stays small.
     */
    private static final int READ_ATTEMPTS = 5;
    private static final long READ_RETRY_STEP_MILLIS = 10;

    /**
     * Replace attempts, about 0.8 s in all. Windows refuses to rename over a
     * file that another thread or process (reader, antivirus, indexer) holds
     * open, even with delete sharing. Updates run off the UI event loop (the
     * forked open worker, the background writer of the UI, or the lifecycle
     * before the workbench exists), so a longer budget is affordable.
     */
    private static final int MOVE_ATTEMPTS = 20;
    private static final long MOVE_RETRY_STEP_MILLIS = 5;
    private static final long MOVE_RETRY_MAX_MILLIS = 50;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Outcome of reading the storage file. */
    enum Status {
        /** No file yet. */
        MISSING,
        /** Parsed successfully (invalid entries skipped). */
        OK,
        /** Not a recent-cases file, not JSON, or too large. */
        CORRUPT,
        /** A recent-cases file of an older format version; the next update replaces it. */
        FOREIGN_VERSION,
        /**
         * A recent-cases file written by a newer IPED build (higher format
         * version); read as empty and never overwritten.
         */
        NEWER_VERSION,
        /** The file exists but could not be read. */
        UNREADABLE
    }

    /** Result of {@link #read()}: the status and the entries (empty unless OK). */
    record Snapshot(Status status, List<RecentCase> entries) {
    }

    private final Path file;
    private final Clock clock;

    /** Store over {@code file}, timestamping with the system clock. */
    public RecentCasesStore(Path file) {
        this(file, Clock.systemUTC());
    }

    /** Store over {@code file}, timestamping with {@code clock} (tests). */
    public RecentCasesStore(Path file, Clock clock) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Store over the per-user file ({@link #defaultFile()}). The location is
     * resolved on every call, so a {@value #FILE_PROP} set at runtime applies
     * to the next operation.
     */
    public static RecentCasesStore createDefault() {
        return new RecentCasesStore(defaultFile());
    }

    /** {@code ~/.iped/recent-cases.json}, or the {@value #FILE_PROP} override. */
    public static Path defaultFile() {
        String override = System.getProperty(FILE_PROP);
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim());
        }
        return Path.of(System.getProperty("user.home"), ".iped", FILE_NAME);
    }

    /** The storage file of this store. */
    public Path getFile() {
        return file;
    }

    /**
     * All stored entries, newest first, including those whose path is
     * currently missing. Reads the (small, local) file; never throws.
     */
    public List<RecentCase> load() {
        return read().entries();
    }

    /**
     * The entries to show: {@link #load()} minus the entries whose path does
     * not exist. Hidden entries stay in the file. {@link Files#exists} can block
     * for a long time on an unreachable network share, so UI callers should
     * probe off the UI thread and use {@link #listForDisplay(Predicate)}.
     */
    public List<RecentCase> listForDisplay() {
        return listForDisplay(Files::exists);
    }

    /** {@link #load()} filtered by {@code available} (see {@link #listForDisplay()}). */
    public List<RecentCase> listForDisplay(Predicate<Path> available) {
        return filterAvailable(load(), available);
    }

    /** Keeps the entries whose path passes {@code available}, in order. */
    public static List<RecentCase> filterAvailable(List<RecentCase> entries, Predicate<Path> available) {
        List<RecentCase> shown = new ArrayList<>(entries.size());
        for (RecentCase entry : entries) {
            if (available.test(entry.path())) {
                shown.add(entry);
            }
        }
        return List.copyOf(shown);
    }

    /**
     * Records {@code path} as the most recently opened case: inserts it, or
     * moves an existing entry for the same path to the top with a new
     * timestamp, then applies the cap. Never throws; a failed write is logged.
     *
     * @return the resulting list (what was written, or would have been)
     */
    public List<RecentCase> record(Path path, boolean multicase) {
        RecentCase entry = new RecentCase(normalize(path), clock.instant(), multicase);
        return update(current -> upsert(current, List.of(entry)));
    }

    /**
     * Records a successful open in terms of what the user chose, not the
     * sub-cases it resolved to. One chosen path becomes one entry, flagged
     * {@code multicase} unless it resolved to exactly itself (a single case
     * folder). Several chosen paths, which the session service only accepts
     * as explicit case folders (command line), become one single-case entry
     * each, the first chosen path on top.
     *
     * @param chosen
     *            the paths given to {@code ICaseSessionManager.open}
     * @param resolved
     *            the case folders of the opened session
     *            ({@code CaseSession.getCasePaths()})
     * @return the resulting list
     */
    public List<RecentCase> recordOpened(List<Path> chosen, List<Path> resolved) {
        if (chosen == null || chosen.isEmpty()) {
            return load();
        }
        Instant now = clock.instant();
        List<RecentCase> newest = new ArrayList<>(chosen.size());
        if (chosen.size() == 1) {
            Path choice = normalize(chosen.get(0));
            boolean multicase = resolved != null && !resolved.isEmpty()
                    && (resolved.size() != 1 || !key(choice).equals(key(resolved.get(0))));
            newest.add(new RecentCase(choice, now, multicase));
        } else {
            for (Path path : chosen) {
                newest.add(new RecentCase(normalize(path), now, false));
            }
        }
        return update(current -> upsert(current, newest));
    }

    /**
     * Removes the entry for {@code path}, if any. Never throws.
     *
     * @return true when an entry was removed
     */
    public boolean remove(Path path) {
        String removedKey = key(path);
        boolean[] removed = { false };
        update(current -> {
            removed[0] = current.removeIf(entry -> key(entry.path()).equals(removedKey));
            return current;
        });
        return removed[0];
    }

    /** Removes every entry. Never throws. */
    public void clear() {
        update(current -> new ArrayList<>());
    }

    /** The absolute, normalized form of {@code path} (no file system access). */
    public static Path normalize(Path path) {
        return path.toAbsolutePath().normalize();
    }

    /**
     * Identity of a path in the list: its {@link #normalize normalized} string,
     * lower-cased on Windows, whose file systems ignore case.
     */
    public static String key(Path path) {
        return key(path, IGNORE_CASE);
    }

    /** {@link #key(Path)} with explicit case handling (tests). */
    static String key(Path path, boolean ignoreCase) {
        String normalized = normalize(path).toString();
        return ignoreCase ? normalized.toLowerCase(Locale.ROOT) : normalized;
    }

    // ------------------------------------------------------------------
    // read-modify-write
    // ------------------------------------------------------------------

    /**
     * One update cycle under the JVM-wide lock: re-read the file, apply
     * {@code change} to a mutable copy, cap, and write atomically when the list
     * changed or the file needs repair. An unreadable file and a file of a newer
     * format version are left as they are.
     */
    private List<RecentCase> update(UnaryOperator<List<RecentCase>> change) {
        synchronized (UPDATE_LOCK) {
            Snapshot current = read();
            if (current.status() == Status.UNREADABLE) {
                // writing now would replace entries this process never saw
                LOGGER.warn("Recent cases file {} could not be read; update skipped", file);
                return current.entries();
            }
            if (current.status() == Status.NEWER_VERSION) {
                // the list of a newer IPED build (reported once by read()): never replace it
                LOGGER.debug("Recent cases file {} belongs to a newer IPED build; update skipped", file);
                return current.entries();
            }
            List<RecentCase> updated = List.copyOf(cap(change.apply(new ArrayList<>(current.entries()))));
            boolean healthy = current.status() == Status.OK || current.status() == Status.MISSING;
            if (healthy && updated.equals(current.entries())) {
                return updated;
            }
            if (!healthy) {
                backupQuietly();
            }
            try {
                write(updated);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not save recent cases to {}", file, e);
            }
            return updated;
        }
    }

    /**
     * Reads and parses the storage file, retrying transient I/O failures.
     * Package-visible for the tests.
     */
    Snapshot read() {
        for (int attempt = 1;; attempt++) {
            try {
                if (Files.size(file) > MAX_FILE_BYTES) {
                    LOGGER.warn("Recent cases file {} is larger than {} bytes; ignoring it", file, MAX_FILE_BYTES);
                    return new Snapshot(Status.CORRUPT, List.of());
                }
                // decode leniently: malformed UTF-8 is corruption, not an I/O error
                return parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            } catch (NoSuchFileException e) {
                return new Snapshot(Status.MISSING, List.of());
            } catch (IOException e) {
                if (attempt >= READ_ATTEMPTS || !pause(READ_RETRY_STEP_MILLIS * attempt)) {
                    LOGGER.warn("Could not read recent cases file {}", file, e);
                    return new Snapshot(Status.UNREADABLE, List.of());
                }
            }
        }
    }

    private Snapshot parse(String text) {
        String json = text.startsWith("\uFEFF") ? text.substring(1) : text;
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            LOGGER.warn("Recent cases file {} is not valid JSON ({}); starting with an empty list", file,
                    e.getMessage());
            return new Snapshot(Status.CORRUPT, List.of());
        }
        if (!root.isJsonObject() || !FORMAT_ID.equals(stringMember(root.getAsJsonObject(), "format"))) {
            LOGGER.warn("{} is not a recent cases file; starting with an empty list", file);
            return new Snapshot(Status.CORRUPT, List.of());
        }
        JsonObject object = root.getAsJsonObject();
        Integer version = intMember(object, "version");
        if (version == null) {
            LOGGER.warn("Recent cases file {} has no format version; starting with an empty list", file);
            return new Snapshot(Status.CORRUPT, List.of());
        }
        if (version > FORMAT_VERSION) {
            if (REPORTED_NEWER.add(file)) {
                LOGGER.warn("Recent cases file {} has format version {}, newer than this build supports ({}); "
                        + "Recent Cases stays empty here and the file is never overwritten", file, version,
                        FORMAT_VERSION);
            }
            return new Snapshot(Status.NEWER_VERSION, List.of());
        }
        if (version != FORMAT_VERSION) {
            LOGGER.warn("Recent cases file {} has format version {} (supported: {}); starting with an empty list",
                    file, version, FORMAT_VERSION);
            return new Snapshot(Status.FOREIGN_VERSION, List.of());
        }
        JsonElement entries = object.get("entries");
        if (entries == null || !entries.isJsonArray()) {
            LOGGER.warn("Recent cases file {} has no entry list; starting with an empty list", file);
            return new Snapshot(Status.CORRUPT, List.of());
        }

        List<RecentCase> parsed = new ArrayList<>();
        int skipped = 0;
        for (JsonElement element : entries.getAsJsonArray()) {
            RecentCase entry = parseEntry(element);
            if (entry != null) {
                parsed.add(entry);
            } else {
                skipped++;
            }
        }
        if (skipped > 0) {
            LOGGER.warn("Skipped {} invalid entries of recent cases file {}", skipped, file);
        }
        // stable sort: entries with equal timestamps keep the file order
        parsed.sort(Comparator.comparing(RecentCase::lastOpened).reversed());
        List<RecentCase> unique = new ArrayList<>(parsed.size());
        Set<String> keys = new HashSet<>();
        for (RecentCase entry : parsed) {
            if (keys.add(key(entry.path()))) {
                unique.add(entry);
            }
        }
        return new Snapshot(Status.OK, List.copyOf(cap(unique)));
    }

    private static RecentCase parseEntry(JsonElement element) {
        if (!element.isJsonObject()) {
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        String pathText = stringMember(object, "path");
        if (pathText == null || pathText.isBlank()) {
            return null;
        }
        Path path;
        try {
            path = Path.of(pathText);
        } catch (InvalidPathException e) {
            return null;
        }
        if (!path.isAbsolute()) {
            return null;
        }
        Instant lastOpened = Instant.EPOCH;
        String instantText = stringMember(object, "lastOpened");
        if (instantText != null) {
            try {
                lastOpened = Instant.parse(instantText);
            } catch (DateTimeParseException e) {
                // keep EPOCH: the entry stays, sorted last
            }
        }
        JsonElement multicase = object.get("multicase");
        boolean isMulticase = multicase != null && multicase.isJsonPrimitive()
                && multicase.getAsJsonPrimitive().isBoolean() && multicase.getAsBoolean();
        return new RecentCase(normalize(path), lastOpened, isMulticase);
    }

    private static String stringMember(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            return element.getAsString();
        }
        return null;
    }

    private static Integer intMember(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber()) {
            return null;
        }
        try {
            return primitive.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // atomic write
    // ------------------------------------------------------------------

    private void write(List<RecentCase> entries) throws IOException {
        Path folder = file.getParent();
        Files.createDirectories(folder);
        byte[] bytes = toJson(entries).getBytes(StandardCharsets.UTF_8);
        // same folder as the target, so the final rename never crosses volumes;
        // a unique name, so two processes writing at once never share it
        Path temp = Files.createTempFile(folder, file.getFileName() + ".", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                // on disk before the rename: a crash must not leave an empty list
                channel.force(true);
            }
            moveIntoPlace(temp, file);
        } finally {
            try {
                Files.deleteIfExists(temp); // only still there when the rename failed
            } catch (IOException e) {
                LOGGER.debug("Could not delete temporary file {}", temp, e);
            }
        }
    }

    private static void moveIntoPlace(Path source, Path target) throws IOException {
        for (int attempt = 1;; attempt++) {
            try {
                try {
                    Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    // no atomic rename on this file system: a replacing rename in
                    // the same folder is the closest safe equivalent
                    Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (NoSuchFileException e) {
                throw e;
            } catch (FileSystemException e) {
                // Windows: the target is briefly held open (see MOVE_ATTEMPTS)
                if (attempt >= MOVE_ATTEMPTS
                        || !pause(Math.min(MOVE_RETRY_STEP_MILLIS * attempt, MOVE_RETRY_MAX_MILLIS))) {
                    throw e;
                }
            }
        }
    }

    private void backupQuietly() {
        Path backup = file.resolveSibling(file.getFileName() + ".bak");
        try {
            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
            LOGGER.info("Previous recent cases file kept as {}", backup);
        } catch (IOException e) {
            LOGGER.debug("Could not back up recent cases file {}", file, e);
        }
    }

    private static String toJson(List<RecentCase> entries) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT_ID);
        root.addProperty("version", FORMAT_VERSION);
        JsonArray array = new JsonArray();
        for (RecentCase entry : entries) {
            JsonObject object = new JsonObject();
            object.addProperty("path", entry.path().toString());
            object.addProperty("lastOpened", entry.lastOpened().toString());
            object.addProperty("multicase", entry.multicase());
            array.add(object);
        }
        root.add("entries", array);
        return GSON.toJson(root) + "\n";
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** {@code newest} on top, then {@code current}, keeping the first entry per {@link #key}. */
    private static List<RecentCase> upsert(List<RecentCase> current, List<RecentCase> newest) {
        List<RecentCase> result = new ArrayList<>(newest.size() + current.size());
        Set<String> keys = new HashSet<>();
        for (RecentCase entry : newest) {
            if (keys.add(key(entry.path()))) {
                result.add(entry);
            }
        }
        for (RecentCase entry : current) {
            if (keys.add(key(entry.path()))) {
                result.add(entry);
            }
        }
        return result;
    }

    private static List<RecentCase> cap(List<RecentCase> entries) {
        return entries.size() > MAX_ENTRIES ? new ArrayList<>(entries.subList(0, MAX_ENTRIES)) : entries;
    }

    /**
     * Sleeps {@code millis} before the next attempt.
     *
     * @return false when interrupted (interrupt status restored; stop retrying)
     */
    private static boolean pause(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
