package iped.rcp.core.processing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import iped.rcp.core.processing.RecentCasesStore.Snapshot;
import iped.rcp.core.processing.RecentCasesStore.Status;
import iped.rcp.tests.parity.ChildClassPath;

/**
 * T023 (feature 005, US2): headless coverage of {@link RecentCasesStore}, the
 * file behind File ▸ Recent Cases (data-model §5). Covers insert/update,
 * dedupe, ordering, cap, missing paths hidden but kept, corrupt and
 * older-version files (repaired), newer-version files (never overwritten), the
 * atomic rewrite, an unreadable file that must not be overwritten, readers
 * against the writers of this JVM, and writers in several processes on the same
 * file ({@link RecentCasesWriterProcess}). Every store works on a
 * {@link TempDir}; nothing touches {@code ~/.iped}.
 *
 * <p>
 * Same package as the class under test, so the package-visible
 * {@link RecentCasesStore#read()} snapshot and {@link RecentCasesStore#key(Path, boolean)}
 * are reachable without widening them.
 */
class RecentCasesStoreTest {

    /** Strictly increasing clock: one second per reading, safe across threads. */
    private static final class TickingClock extends Clock {

        private final AtomicLong seconds = new AtomicLong(Instant.parse("2026-11-28T10:00:00Z").getEpochSecond());

        @Override
        public Instant instant() {
            return Instant.ofEpochSecond(seconds.incrementAndGet());
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private static RecentCasesStore store(Path dir) {
        return new RecentCasesStore(dir.resolve(RecentCasesStore.FILE_NAME), new TickingClock());
    }

    private static List<Path> paths(List<RecentCase> entries) {
        return entries.stream().map(RecentCase::path).toList();
    }

    private static Path folder(Path parent, String name) throws IOException {
        return Files.createDirectories(parent.resolve(name));
    }

    private static void writeFile(RecentCasesStore store, String content) throws IOException {
        Files.createDirectories(store.getFile().getParent());
        Files.writeString(store.getFile(), content, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------
    // insert / update / dedupe / order / cap
    // ------------------------------------------------------------------

    @Test
    void missingFileReadsAsEmptyWithoutCreatingIt(@TempDir Path tmp) {
        RecentCasesStore store = store(tmp);

        assertTrue(store.load().isEmpty());
        assertEquals(Status.MISSING, store.read().status());
        assertFalse(Files.exists(store.getFile()), "reading must not create the file");

        store.clear();
        assertFalse(Files.exists(store.getFile()), "clearing an absent list writes nothing");
    }

    @Test
    void recordPersistsAVersionedJsonFileReadableByAnotherInstance(@TempDir Path tmp) throws IOException {
        Path caseA = folder(tmp, "caseA");
        RecentCasesStore store = store(tmp);

        List<RecentCase> returned = store.record(caseA, false);

        List<RecentCase> reloaded = new RecentCasesStore(store.getFile()).load();
        assertEquals(returned, reloaded, "a fresh instance must read back what was written");
        assertEquals(1, reloaded.size());
        assertEquals(RecentCasesStore.normalize(caseA), reloaded.get(0).path());
        assertFalse(reloaded.get(0).multicase());

        JsonObject root = JsonParser.parseString(Files.readString(store.getFile(), StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals(RecentCasesStore.FORMAT_ID, root.get("format").getAsString());
        assertEquals(RecentCasesStore.FORMAT_VERSION, root.get("version").getAsInt());
        JsonObject entry = root.getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals(RecentCasesStore.normalize(caseA).toString(), entry.get("path").getAsString());
        assertEquals(reloaded.get(0).lastOpened(), Instant.parse(entry.get("lastOpened").getAsString()));
        assertFalse(entry.get("multicase").getAsBoolean());
    }

    @Test
    void reopeningMovesTheEntryToTheTopWithANewTimestamp(@TempDir Path tmp) throws IOException {
        Path a = folder(tmp, "a");
        Path b = folder(tmp, "b");
        Path c = folder(tmp, "c");
        RecentCasesStore store = store(tmp);
        store.record(a, false);
        store.record(b, false);
        Instant firstOpenOfA = store.load().get(1).lastOpened(); // order now: b, a
        store.record(c, false);
        assertEquals(List.of(c, b, a), paths(store.load()), "newest first");

        store.record(a, true);

        List<RecentCase> entries = store.load();
        assertEquals(List.of(a, c, b), paths(entries), "reopened entry goes to the top, no duplicate");
        assertTrue(entries.get(0).lastOpened().isAfter(firstOpenOfA), "timestamp refreshed");
        assertTrue(entries.get(0).multicase(), "flag follows the latest open");
    }

    @Test
    void dedupeUsesTheNormalizedAbsolutePath(@TempDir Path tmp) throws IOException {
        Path caseA = folder(tmp, "caseA");
        RecentCasesStore store = store(tmp);

        store.record(caseA, false);
        store.record(tmp.resolve("other").resolve("..").resolve("caseA"), false);
        store.record(caseA.resolve("."), false);
        store.record(Path.of(caseA.toString() + File.separator), false);

        assertEquals(List.of(caseA), paths(store.load()));
    }

    @Test
    void dedupeIgnoresCaseOnWindowsOnly(@TempDir Path tmp) {
        Path upper = tmp.resolve("CASE");
        Path lower = tmp.resolve("case");
        assertEquals(RecentCasesStore.key(upper, true), RecentCasesStore.key(lower, true));
        assertNotEquals(RecentCasesStore.key(upper, false), RecentCasesStore.key(lower, false));

        RecentCasesStore store = store(tmp);
        store.record(upper, false);
        store.record(lower, false);
        int expected = File.separatorChar == '\\' ? 1 : 2;
        assertEquals(expected, store.load().size(), "Windows paths differing only in case are the same case");
        // compare text: WindowsPath.equals itself ignores case
        assertEquals(lower.toString(), store.load().get(0).path().toString(), "the latest spelling is kept");
    }

    @Test
    void entriesAreReadNewestFirstEvenFromAnUnsortedFile(@TempDir Path tmp) throws IOException {
        RecentCasesStore store = store(tmp);
        Path old = tmp.resolve("old");
        Path recent = tmp.resolve("recent");
        writeFile(store, "{\"format\":\"iped-recent-cases\",\"version\":1,\"entries\":["
                + entryJson(old, "2026-01-01T00:00:00Z", false) + ","
                + entryJson(recent, "2026-06-01T00:00:00Z", true) + ","
                + entryJson(old, "2025-01-01T00:00:00Z", false) + "]}");

        List<RecentCase> entries = store.load();

        assertEquals(List.of(recent, old), paths(entries), "sorted by lastOpened, duplicates collapsed");
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), entries.get(1).lastOpened(), "the newest copy wins");
        assertTrue(entries.get(0).multicase());
    }

    @Test
    void listIsCappedToTheNewestEntries(@TempDir Path tmp) throws IOException {
        RecentCasesStore store = store(tmp);
        List<Path> recorded = new ArrayList<>();
        for (int i = 0; i < RecentCasesStore.MAX_ENTRIES + 2; i++) {
            Path dir = folder(tmp, "case" + i);
            recorded.add(dir);
            store.record(dir, false);
        }

        List<Path> kept = paths(store.load());

        assertEquals(RecentCasesStore.MAX_ENTRIES, kept.size());
        assertEquals(recorded.get(recorded.size() - 1), kept.get(0), "newest on top");
        assertFalse(kept.contains(recorded.get(0)), "oldest dropped");
        assertFalse(kept.contains(recorded.get(1)), "second oldest dropped");

        // a longer file (hand edit, other build) is capped on read as well
        StringBuilder json = new StringBuilder("{\"format\":\"iped-recent-cases\",\"version\":1,\"entries\":[");
        for (int i = 0; i < 15; i++) {
            json.append(i == 0 ? "" : ",").append(entryJson(tmp.resolve("x" + i), "2026-02-0" + (i % 9 + 1) + "T00:00:00Z", false));
        }
        writeFile(store, json.append("]}").toString());
        assertEquals(RecentCasesStore.MAX_ENTRIES, store.load().size());
    }

    // ------------------------------------------------------------------
    // missing paths: hidden for display, kept on disk
    // ------------------------------------------------------------------

    @Test
    void missingPathsAreHiddenForDisplayButKeptInTheFile(@TempDir Path tmp) throws IOException {
        Path present = folder(tmp, "present");
        Path offline = tmp.resolve("offline-drive").resolve("case"); // never created
        Path other = folder(tmp, "other");
        RecentCasesStore store = store(tmp);
        store.record(present, false);
        store.record(offline, false);
        store.record(other, false);

        assertEquals(List.of(other, present), paths(store.listForDisplay()));
        assertEquals(List.of(other, offline, present), paths(store.load()), "hidden, not dropped");

        store.record(folder(tmp, "another"), false);
        assertTrue(paths(store.load()).contains(offline), "an unavailable entry survives later updates");

        assertEquals(List.of(other), paths(store.listForDisplay(path -> path.equals(other))),
                "the availability predicate is pluggable (UI probes off the UI thread)");
    }

    // ------------------------------------------------------------------
    // corrupt / foreign / invalid content
    // ------------------------------------------------------------------

    @Test
    void corruptFilesReadAsEmptyAndAreRepairedWithABackup(@TempDir Path tmp) throws IOException {
        List<String> garbage = List.of("{ \"format\": \"iped-recent-cases\", \"version\": 1, \"entr", // truncated
                "not json at all", "", "[]", "{\"version\":1,\"entries\":[]}", // no format id
                "{\"format\":\"something-else\",\"version\":1,\"entries\":[]}",
                "{\"format\":\"iped-recent-cases\",\"entries\":[]}", // no version
                "{\"format\":\"iped-recent-cases\",\"version\":1}", // no entries
                "\u0000\u0001ÿ binary");
        Path caseA = folder(tmp, "caseA");
        int index = 0;
        for (String content : garbage) {
            RecentCasesStore store = store(folder(tmp, "store" + index++));
            writeFile(store, content);

            assertTrue(store.load().isEmpty(), "corrupt content must read as empty: " + content);
            assertEquals(Status.CORRUPT, store.read().status(), content);

            store.record(caseA, false);

            assertEquals(List.of(caseA), paths(store.load()), "next update rewrites a valid file: " + content);
            Path backup = store.getFile().resolveSibling(RecentCasesStore.FILE_NAME + ".bak");
            assertEquals(content, Files.readString(backup, StandardCharsets.UTF_8), "bad file kept aside");
        }
    }

    @Test
    void olderVersionReadsAsEmptyAndIsReplacedByTheCurrentVersion(@TempDir Path tmp) throws IOException {
        RecentCasesStore store = store(tmp);
        String older = "{\"format\":\"iped-recent-cases\",\"version\":" + (RecentCasesStore.FORMAT_VERSION - 1)
                + ",\"entries\":[" + entryJson(tmp.resolve("from-an-older-format"), "2026-11-01T00:00:00Z", false)
                + "]}";
        writeFile(store, older);

        assertTrue(store.load().isEmpty());
        assertEquals(Status.FOREIGN_VERSION, store.read().status());

        Path caseA = folder(tmp, "caseA");
        store.record(caseA, false);

        assertEquals(Status.OK, store.read().status());
        assertEquals(List.of(caseA), paths(store.load()));
        assertEquals(older, Files.readString(store.getFile().resolveSibling(RecentCasesStore.FILE_NAME + ".bak"),
                StandardCharsets.UTF_8));
    }

    /**
     * Every case carries the UI build it was processed with, so an older build
     * runs next to a newer one on the same {@code ~/.iped}: it must not replace
     * the newer build's list with its own format (nor back it up and drop it).
     */
    @Test
    void newerVersionReadsAsEmptyAndIsNeverOverwritten(@TempDir Path tmp) throws IOException {
        RecentCasesStore store = store(tmp);
        Path fromNewer = tmp.resolve("from-a-newer-iped");
        String newer = "{\"format\":\"iped-recent-cases\",\"version\":" + (RecentCasesStore.FORMAT_VERSION + 1)
                + ",\"entries\":[" + entryJson(fromNewer, "2026-11-01T00:00:00Z", false) + "],\"pinned\":[]}";
        writeFile(store, newer);
        byte[] original = Files.readAllBytes(store.getFile());

        assertTrue(store.load().isEmpty(), "a newer format is not interpreted");
        assertTrue(store.listForDisplay().isEmpty());
        assertEquals(Status.NEWER_VERSION, store.read().status());

        Path caseA = folder(tmp, "caseA");
        assertTrue(store.record(caseA, false).isEmpty(), "nothing recorded over a newer file");
        assertTrue(store.recordOpened(List.of(caseA), List.of(caseA)).isEmpty());
        assertFalse(store.remove(fromNewer), "nothing removed from a newer file");
        store.clear();

        assertArrayEquals(original, Files.readAllBytes(store.getFile()), "the newer file must stay byte for byte");
        assertEquals(Status.NEWER_VERSION, store.read().status());
        Set<String> names;
        try (Stream<Path> files = Files.list(tmp)) {
            names = files.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(RecentCasesStore.FILE_NAME))
                    .collect(Collectors.toSet());
        }
        assertEquals(Set.of(RecentCasesStore.FILE_NAME), names, "no backup or temporary file either");
    }

    @Test
    void invalidEntriesAreSkippedAndOptionalFieldsDefault(@TempDir Path tmp) throws IOException {
        RecentCasesStore store = store(tmp);
        Path good = tmp.resolve("good");
        Path noTimestamp = tmp.resolve("no-timestamp");
        writeFile(store, "{\"format\":\"iped-recent-cases\",\"version\":1,\"entries\":["
                + "\"just a string\","
                + "{\"lastOpened\":\"2026-05-01T00:00:00Z\"},"
                + "{\"path\":\"  \"},"
                + "{\"path\":\"relative" + File.separator.replace("\\", "\\\\") + "case\"},"
                + "{\"path\":" + jsonString(noTimestamp.toString()) + ",\"lastOpened\":\"yesterday\"},"
                + "{\"path\":" + jsonString(good.toString()) + ",\"lastOpened\":\"2026-05-01T00:00:00Z\"}"
                + "]}");

        List<RecentCase> entries = store.load();

        assertEquals(Status.OK, store.read().status());
        assertEquals(List.of(good, noTimestamp), paths(entries), "invalid entries skipped, bad timestamp sorts last");
        assertEquals(Instant.EPOCH, entries.get(1).lastOpened());
        assertFalse(entries.get(0).multicase(), "missing multicase reads as false");
    }

    // ------------------------------------------------------------------
    // atomic rewrite / unreadable file
    // ------------------------------------------------------------------

    @Test
    void rewritesLeaveOnlyTheCompleteFileBehind(@TempDir Path tmp) throws IOException {
        RecentCasesStore store = store(tmp);
        for (int i = 0; i < 5; i++) {
            store.record(folder(tmp, "case" + i), i % 2 == 0);
        }
        store.remove(tmp.resolve("case2"));

        Set<String> names;
        try (Stream<Path> files = Files.list(store.getFile().getParent())) {
            names = files.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(RecentCasesStore.FILE_NAME))
                    .collect(Collectors.toSet());
        }
        assertEquals(Set.of(RecentCasesStore.FILE_NAME), names, "no temporary or backup file left behind");
        assertEquals(Status.OK, store.read().status());
        assertEquals(4, store.load().size());
    }

    @Test
    void anUnreadableFileIsNeverOverwritten(@TempDir Path tmp) throws IOException {
        RecentCasesStore store = store(tmp);
        // a directory where the file should be: exists, but cannot be read as one
        Path blocker = Files.createDirectories(store.getFile());
        Files.writeString(blocker.resolve("keep.txt"), "user data", StandardCharsets.UTF_8);

        assertEquals(Status.UNREADABLE, store.read().status());
        store.record(folder(tmp, "caseA"), false);
        store.clear();

        assertTrue(Files.isDirectory(blocker), "an unreadable target must not be replaced");
        assertEquals("user data", Files.readString(blocker.resolve("keep.txt"), StandardCharsets.UTF_8));
        try (Stream<Path> files = Files.list(tmp)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "no temporary file left");
        }
    }

    // ------------------------------------------------------------------
    // two writers (two IPED UI instances share ~/.iped)
    // ------------------------------------------------------------------

    @Test
    void everyUpdateReReadsWhatTheOtherInstanceWrote(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve(RecentCasesStore.FILE_NAME);
        TickingClock clock = new TickingClock();
        RecentCasesStore first = new RecentCasesStore(file, clock);
        RecentCasesStore second = new RecentCasesStore(file, clock);
        Path x = folder(tmp, "x");
        Path y = folder(tmp, "y");
        Path z = folder(tmp, "z");

        first.record(x, false);
        second.record(y, false); // must not drop x, written by the other instance
        assertEquals(List.of(y, x), paths(first.load()));

        first.remove(y);
        second.record(z, false); // must not resurrect y
        assertEquals(List.of(z, x), paths(first.load()));
        assertEquals(paths(first.load()), paths(second.load()));
    }

    /**
     * Two stores of this JVM write while a third one reads. The JVM-wide update
     * lock serializes the two writers, so this covers readers against writers
     * of the same process; {@link #writersInSeveralProcessesNeverCorruptTheFile}
     * covers writers that nothing serializes.
     */
    @Test
    void readersNeverSeeATornFileWhileThisJvmWrites(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve(RecentCasesStore.FILE_NAME);
        int perWriter = 25;
        List<Path> writerA = new ArrayList<>();
        List<Path> writerB = new ArrayList<>();
        for (int i = 0; i < perWriter; i++) {
            writerA.add(folder(tmp, "a" + i));
            writerB.add(folder(tmp, "b" + i));
        }
        TickingClock sharedClock = new TickingClock();
        RecentCasesStore storeA = new RecentCasesStore(file, sharedClock);
        RecentCasesStore storeB = new RecentCasesStore(file, sharedClock);
        RecentCasesStore reader = new RecentCasesStore(file);

        AtomicBoolean writing = new AtomicBoolean(true);
        List<Status> badReads = new CopyOnWriteArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<?> readerTask = pool.submit(() -> {
                start.await();
                while (writing.get()) {
                    Snapshot snapshot = reader.read();
                    if (RecentCasesWriterProcess.isBad(snapshot.status())) {
                        badReads.add(snapshot.status());
                    }
                    // still hundreds of reads per write, but the file is not held
                    // open all the time: Windows refuses to rename over an open
                    // file, and the store would spend its retry budget waiting
                    LockSupport.parkNanos(200_000);
                }
                return null;
            });
            Future<?> a = pool.submit(() -> {
                start.await();
                writerA.forEach(path -> storeA.record(path, false));
                return null;
            });
            Future<?> b = pool.submit(() -> {
                start.await();
                writerB.forEach(path -> storeB.record(path, true));
                return null;
            });
            start.countDown();
            a.get(60, TimeUnit.SECONDS);
            b.get(60, TimeUnit.SECONDS);
            writing.set(false);
            readerTask.get(60, TimeUnit.SECONDS);
        } finally {
            writing.set(false);
            pool.shutdownNow();
        }

        assertTrue(badReads.isEmpty(), "a reader saw a partial file: " + badReads);
        List<RecentCase> finalList = reader.load();
        assertEquals(RecentCasesStore.MAX_ENTRIES, finalList.size());
        Set<Path> all = new HashSet<>(writerA);
        all.addAll(writerB);
        assertTrue(all.containsAll(paths(finalList)), "only recorded paths");
        assertEquals(finalList.size(), new HashSet<>(paths(finalList)).size(), "no duplicates");
        assertEquals(Status.OK, reader.read().status());
    }

    /**
     * Writers in several processes, as IPED UI instances sharing
     * {@code ~/.iped}: nothing serializes them, so only the unique temporary
     * file of each write and the atomic replace keep the file whole.
     * {@value #WRITER_PROCESSES} other JVMs ({@link RecentCasesWriterProcess})
     * record entries while this JVM records others and keeps reading. No process
     * may ever read a torn or mixed file, and the final file must be a valid list
     * of recorded paths. The last writer wins, so an entry recorded at the same
     * moment by another process may be lost (documented); that is not checked.
     */
    @Test
    void writersInSeveralProcessesNeverCorruptTheFile(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve(RecentCasesStore.FILE_NAME);
        int perWriter = 120;
        Set<Path> recorded = new HashSet<>();
        for (int i = 0; i < perWriter; i++) {
            recorded.add(tmp.resolve("parent" + i));
        }
        RecentCasesStore writer = new RecentCasesStore(file);
        RecentCasesStore reader = new RecentCasesStore(file);
        AtomicBoolean writing = new AtomicBoolean(true);
        List<Status> badReads = new CopyOnWriteArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        List<WriterProcess> children = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int c = 0; c < WRITER_PROCESSES; c++) {
                String prefix = "child" + c + "-";
                for (int i = 0; i < perWriter; i++) {
                    recorded.add(tmp.resolve(prefix + i));
                }
                children.add(WriterProcess.start(file, tmp, prefix, perWriter, tmp.resolve(prefix + "errors.log")));
            }
            for (WriterProcess child : children) {
                child.awaitReady();
            }
            Future<?> readerTask = pool.submit(() -> {
                start.await();
                while (writing.get()) {
                    Status status = reader.read().status();
                    if (RecentCasesWriterProcess.isBad(status)) {
                        badReads.add(status);
                    }
                    // not held open all the time (see readersNeverSeeATornFileWhileThisJvmWrites)
                    LockSupport.parkNanos(500_000);
                }
                return null;
            });
            Future<?> writerTask = pool.submit(() -> {
                start.await();
                for (int i = 0; i < perWriter; i++) {
                    writer.record(tmp.resolve("parent" + i), i % 2 != 0);
                }
                return null;
            });
            for (WriterProcess child : children) {
                child.go();
            }
            start.countDown();

            writerTask.get(120, TimeUnit.SECONDS);
            for (WriterProcess child : children) {
                assertTrue(child.process.waitFor(120, TimeUnit.SECONDS), "a writer process did not finish: " + child);
            }
            writing.set(false);
            readerTask.get(60, TimeUnit.SECONDS);
        } finally {
            writing.set(false);
            pool.shutdownNow();
            children.forEach(child -> child.process.destroyForcibly());
        }

        for (WriterProcess child : children) {
            List<String> lines = child.finishedLines();
            assertEquals(0, child.process.exitValue(), "another process read a bad file: " + child);
            assertTrue(lines.contains(RecentCasesWriterProcess.DONE + 0), "a writer process must finish: " + child);
        }
        assertTrue(badReads.isEmpty(), "this process read a bad file: " + badReads);
        Snapshot last = reader.read();
        assertEquals(Status.OK, last.status());
        List<Path> kept = paths(last.entries());
        assertFalse(kept.isEmpty());
        assertTrue(kept.size() <= RecentCasesStore.MAX_ENTRIES, "capped: " + kept);
        assertTrue(recorded.containsAll(kept), "only recorded paths: " + kept);
        assertEquals(kept.size(), new HashSet<>(kept).size(), "no duplicates: " + kept);
        // every update re-reads the file first and backs a damaged one up before
        // repairing it, so each writer is a reader too: a backup means one saw it torn
        assertFalse(Files.exists(file.resolveSibling(RecentCasesStore.FILE_NAME + ".bak")),
                "an update found a torn file and repaired it");
        try (Stream<Path> files = Files.list(tmp)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "no temporary file left");
        }
    }

    /** Other JVMs writing in {@link #writersInSeveralProcessesNeverCorruptTheFile}. */
    private static final int WRITER_PROCESSES = 3;

    /** One {@link RecentCasesWriterProcess} in a plain JVM with this JVM's classpath, and its output. */
    private static final class WriterProcess {

        final Process process;
        private final Path errorLog;
        private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        private final List<String> seen = new CopyOnWriteArrayList<>();
        private final Thread pump;

        private WriterProcess(Process process, Path errorLog) {
            this.process = process;
            this.errorLog = errorLog;
            this.pump = new Thread(this::pumpOutput, "recent cases writer process output");
            pump.setDaemon(true);
            pump.start();
        }

        static WriterProcess start(Path file, Path folder, String prefix, int count, Path errorLog)
                throws IOException {
            String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe"
                    : "java";
            List<String> command = List.of(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                    "-Dfile.encoding=UTF-8", RecentCasesWriterProcess.class.getName(), file.toString(),
                    folder.toString(), prefix, Integer.toString(count));
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(errorLog.toFile());
            // the class path of this JVM goes in an argument file of the java
            // launcher (T243): once this JVM has opened a few cases, it is longer
            // than Linux takes for one argument or environment string
            return new WriterProcess(ChildClassPath.start(builder), errorLog);
        }

        private void pumpOutput() {
            try (BufferedReader output = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = output.readLine(); line != null; line = output.readLine()) {
                    seen.add(line.strip());
                    lines.add(line.strip());
                }
            } catch (IOException e) {
                // the process ended or was destroyed: no more lines
            }
        }

        /** Waits for {@code READY}, failing fast when the process dies first. */
        void awaitReady() throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (System.nanoTime() - deadline < 0) {
                String line = lines.poll(1, TimeUnit.SECONDS);
                if (RecentCasesWriterProcess.READY.equals(line)) {
                    return;
                }
                if (line == null && !process.isAlive() && lines.isEmpty()) {
                    break;
                }
            }
            throw new AssertionError("no " + RecentCasesWriterProcess.READY + " from a writer process: " + this);
        }

        /** Sends the start signal (and closes the process input). */
        void go() throws IOException {
            try (Writer input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)) {
                input.write(RecentCasesWriterProcess.GO + "\n");
            }
        }

        /** Every output line, once the process has ended. */
        List<String> finishedLines() throws InterruptedException {
            pump.join(TimeUnit.SECONDS.toMillis(30));
            return List.copyOf(seen);
        }

        @Override
        public String toString() {
            String errors;
            try {
                errors = Files.exists(errorLog) ? new String(Files.readAllBytes(errorLog), StandardCharsets.UTF_8)
                        : "(none)";
            } catch (IOException e) {
                errors = "(unreadable: " + e + ")";
            }
            return "output " + seen + ", alive " + process.isAlive() + ", error log: " + errors;
        }
    }

    // ------------------------------------------------------------------
    // what the user chose vs. what it resolved to
    // ------------------------------------------------------------------

    @Test
    void recordOpenedStoresTheUsersChoiceAndFlagsMulticase(@TempDir Path tmp) throws IOException {
        Path single = folder(tmp, "single");
        Path multi = folder(tmp, "multi");
        Path holder = folder(tmp, "holder");
        Path list = tmp.resolve("cases.txt");
        RecentCasesStore store = store(tmp);

        store.recordOpened(List.of(single), List.of(single));
        assertFalse(store.load().get(0).multicase(), "a case folder resolves to itself");

        // the session resolves non-normalized input to the same folder
        store.recordOpened(List.of(tmp.resolve("x").resolve("..").resolve("single")), List.of(single));
        assertEquals(1, store.load().size());
        assertFalse(store.load().get(0).multicase());

        store.recordOpened(List.of(multi), List.of(multi.resolve("c1"), multi.resolve("c2")));
        assertEquals(multi, store.load().get(0).path(), "the folder chosen, not its sub-cases");
        assertTrue(store.load().get(0).multicase());

        store.recordOpened(List.of(holder), List.of(holder.resolve("only")));
        assertTrue(store.load().get(0).multicase(), "a folder holding one case is still a multicase choice");

        store.recordOpened(List.of(list), List.of(single));
        assertEquals(list, store.load().get(0).path(), "a case list file is stored as chosen");
        assertTrue(store.load().get(0).multicase());

        Path c1 = folder(tmp, "c1");
        Path c2 = folder(tmp, "c2");
        store.recordOpened(List.of(c1, c2), List.of(c1, c2));
        List<RecentCase> entries = store.load();
        assertEquals(List.of(c1, c2), paths(entries).subList(0, 2), "several explicit cases: one entry each");
        assertFalse(entries.get(0).multicase());
        assertFalse(entries.get(1).multicase());
        assertEquals(6, entries.size());
    }

    @Test
    void removeAndClear(@TempDir Path tmp) throws IOException {
        Path a = folder(tmp, "a");
        Path b = folder(tmp, "b");
        RecentCasesStore store = store(tmp);
        store.record(a, false);
        store.record(b, false);

        assertTrue(store.remove(a.resolve(".")), "removal matches the normalized path");
        assertFalse(store.remove(a), "nothing left to remove");
        assertEquals(List.of(b), paths(store.load()));

        store.clear();
        assertTrue(store.load().isEmpty());
        assertEquals(Status.OK, store.read().status(), "an empty but valid list stays on disk");
        JsonArray entries = JsonParser.parseString(Files.readString(store.getFile(), StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonArray("entries");
        assertEquals(0, entries.size());
    }

    @Test
    void defaultFileHonorsTheOverrideProperty(@TempDir Path tmp) {
        String saved = System.getProperty(RecentCasesStore.FILE_PROP);
        try {
            Path override = tmp.resolve("custom").resolve("recent.json");
            System.setProperty(RecentCasesStore.FILE_PROP, override.toString());
            assertEquals(override, RecentCasesStore.defaultFile());
            assertEquals(RecentCasesStore.normalize(override), RecentCasesStore.createDefault().getFile());

            System.clearProperty(RecentCasesStore.FILE_PROP);
            assertEquals(Path.of(System.getProperty("user.home"), ".iped", RecentCasesStore.FILE_NAME),
                    RecentCasesStore.defaultFile(), "per-user IPED folder by default");
        } finally {
            if (saved == null) {
                System.clearProperty(RecentCasesStore.FILE_PROP);
            } else {
                System.setProperty(RecentCasesStore.FILE_PROP, saved);
            }
        }
    }

    // ------------------------------------------------------------------

    private static String entryJson(Path path, String lastOpened, boolean multicase) {
        return "{\"path\":" + jsonString(path.toString()) + ",\"lastOpened\":\"" + lastOpened + "\",\"multicase\":"
                + multicase + "}";
    }

    private static String jsonString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
