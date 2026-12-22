package iped.rcp.core.bfac;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;

import iped.bfac.api.BfacApiClient;
import iped.bfac.api.FileHashInfo;
import iped.bfac.config.BfacConfig;
import iped.bfac.localization.Messages;
import iped.data.IIPEDSource;
import iped.data.IItem;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.data.Item;
import iped.engine.data.ItemId;

/**
 * Harness unit of the BFAC submission of task T114 (inventory EX-05; decision
 * (a′) of the user, 2026-12-12): {@link BfacSubmissionJob}, the port of the
 * legacy {@code SubmissionWorker}, over the client layer of {@code iped-bfac}
 * reused unchanged ({@link BfacApiClient}, {@code FileUploadTask}), against
 * the loopback {@link FakeBfacServer}: the batches of 50 hashes, the new and
 * the open submission, the parallel uploads in segments and the small files in
 * one batch request, the token renewed before the uploads and every 12 hours,
 * the HTTP 401 that ends the submission for the login, the cancellation
 * (divergence DV-143) and the active submission the exit asks about. Also: the
 * client follows the default {@link ProxySelector} of the JVM (task T266), and
 * the home of the client is the test one ({@link BfacHome}, {@code -Diped.rcp.bfac.home} of the
 * harness): the real {@code ~/.bfac} of the user is the same at the end.
 *
 * <p>
 * The hashes come from the collection seam of the job (the collection from the
 * bookmarks of a case is the SWTBot {@code BfacClientTest}, on the case copy);
 * the files of the uploads are items of an atomic source made without its
 * constructor (as {@code InMemoryCase}) whose content is a temporary file.
 */
class BfacSubmissionJobTest {

    private static final long TIMEOUT_MS = 60_000;
    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    private static FakeBfacServer server;
    private static String hostnamePropertyBefore;
    private static Path realHome;
    private static Map<String, String> realHomeBefore;

    /** The items of the fake atomic source, by id. */
    private static final Map<Integer, IItem> ITEMS = new ConcurrentHashMap<>();

    @TempDir
    Path files;

    @BeforeAll
    static void startTheServer() throws Exception {
        // the JDK HTTP client stack of this JVM is set up before the client
        // class loads: the JDK reads the JVM-wide property of the static
        // initializer of BfacApiClient once, when that stack is first used, so
        // the property then turns off the host name checks of no other test of
        // this JVM, which the parity tests share (the clients here only reach
        // the loopback over plain HTTP)
        hostnamePropertyBefore = System.getProperty(HOSTNAME_PROPERTY);
        try (HttpClient warmUp = HttpClient.newHttpClient()) {
            assertNotNull(warmUp);
        }
        String testHome = System.getProperty(BfacHome.HOME_PROP);
        assertNotNull(testHome, "the harness must give the BFAC client a test home (-D" + BfacHome.HOME_PROP + ")");
        realHome = Path.of(System.getProperty("user.home"), ".bfac");
        realHomeBefore = snapshot(realHome);
        assertFalse(Path.of(testHome).toAbsolutePath().startsWith(Path.of(System.getProperty("user.home"), ".bfac")),
                "the test home is not the real one");
        BfacConfig config = BfacHome.config();
        assertTrue(config.getBfacFolder().startsWith(Path.of(testHome).toAbsolutePath()),
                "the folder of the client is under the test home: " + config.getBfacFolder());
        server = FakeBfacServer.start();
        assertTrue(InetAddress.getByName(URI.create(server.baseUrl()).getHost()).isLoopbackAddress(),
                "the fake server is on the loopback");
    }

    @AfterAll
    static void stopTheServer() throws Exception {
        if (server != null) {
            server.close();
        }
        if (hostnamePropertyBefore == null) {
            System.clearProperty(HOSTNAME_PROPERTY);
        } else {
            System.setProperty(HOSTNAME_PROPERTY, hostnamePropertyBefore);
        }
        if (realHome != null) {
            assertEquals(realHomeBefore, snapshot(realHome), "the real ~/.bfac of the user is untouched");
        }
    }

    @BeforeEach
    void resetTheServer() {
        server.reset();
        ITEMS.clear();
    }

    /**
     * The legacy steps of a new submission without files: created with the
     * name, the category and the comment; the items with an empty name or no
     * size skipped; the hashes in batches of 50 with their names, sizes and
     * digests; the legacy log and the progress up to 100.
     */
    @Test
    void aNewSubmissionSendsTheHashesInBatchesOf50() throws Exception {
        List<FileHashInfo> infos = hashInfos(120, 1000);
        FileHashInfo noName = info("", 10, 1);
        FileHashInfo noSize = info("empty.bin", 0, 2);
        List<FileHashInfo> all = new ArrayList<>(infos);
        all.add(noName);
        all.add(noSize);
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 batches", "a comment", "Malware",
                Set.of("Bookmark A"), false), all, recorder, 5, System::currentTimeMillis, null);

        BfacSubmissionJob.Outcome outcome = job.run();

        assertTrue(outcome.completed(), "the submission completes: " + outcome);
        assertEquals(1, server.created.size(), "one submission created");
        JsonObject created = server.created.get(0);
        assertEquals("T114 batches", created.get("name").getAsString());
        assertEquals("Malware", created.get("category_name").getAsString());
        assertEquals("a comment", created.get("comment").getAsString());
        assertEquals(List.of(50, 50, 20), server.hashBatchSizes, "the hashes in batches of 50");
        assertEquals(infos.size(), server.hashes.size());
        for (int i = 0; i < infos.size(); i++) {
            FileHashInfo expected = infos.get(i);
            JsonObject sent = server.hashes.get(i);
            assertEquals(expected.getFileName(), sent.getAsJsonArray("filenames").get(0).getAsString());
            assertEquals(expected.getFileSize(), sent.get("file_size").getAsLong());
            assertEquals(expected.getMd5(), sent.get("md5").getAsString());
            assertEquals(expected.getSha1(), sent.get("sha1").getAsString());
            assertEquals(expected.getSha256(), sent.get("sha256").getAsString());
            assertEquals(expected.getEd2k(), sent.get("ed2k").getAsString());
        }
        assertEquals(0, server.count(FakeBfacServer.SEGMENT) + server.count(FakeBfacServer.STATUS_BATCH),
                "no file goes without \"Upload files\"");
        int id = server.hashBatchSubmissions.get(0);
        assertEquals(List.of(id, id, id), server.hashBatchSubmissions, "every batch goes to the new submission");
        List<String> log = recorder.lines();
        assertInOrder(log, text("SubmissionWorker.CreatingSubmission", "T114 batches"),
                text("SubmissionWorker.SubmissionCreatedWithId", id), text("SubmissionWorker.CollectingItems"),
                text("SubmissionWorker.FoundItemsToProcess", 120), text("SubmissionWorker.SkippedInvalidMetadata", 2),
                text("SubmissionWorker.SendingHashes"), text("SubmissionWorker.ProcessedItems", 50, 120),
                text("SubmissionWorker.ProcessedItems", 100, 120), text("SubmissionWorker.ProcessedItems", 120, 120),
                text("SubmissionWorker.HashUploadComplete"), text("SubmissionWorker.TotalItems", 120),
                text("SubmissionWorker.SuccessfullySent", 120), text("SubmissionWorker.CompletedSuccessfully"));
        assertEquals(100, recorder.progress.get(recorder.progress.size() - 1), "the progress ends at 100");
        System.out.println("T114 hashes: 122 items, 2 skipped, batches " + server.hashBatchSizes + " to submission "
                + id + "; log of " + log.size() + " lines ending with \"" + log.get(log.size() - 1) + "\"");
    }

    /** An open submission is used as it is: nothing created, the hashes go to it. */
    @Test
    void anExistingSubmissionReceivesTheHashes() throws Exception {
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(false, 42, "Operation T114 B", null, "Malware",
                Set.of("Bookmark A"), true), hashInfos(3, 2000), recorder, 5, System::currentTimeMillis, null);
        server.hasFile = hash -> true;

        BfacSubmissionJob.Outcome outcome = job.run();

        assertTrue(outcome.completed(), "the submission completes: " + outcome);
        assertEquals(0, server.created.size(), "nothing created");
        assertEquals(List.of(42), server.hashBatchSubmissions, "the hashes go to the open submission");
        assertTrue(recorder.lines().contains(text("SubmissionWorker.UsingExistingSubmission", "Operation T114 B", 42)));
        // every file is in the backend: nothing to upload
        assertTrue(recorder.lines().contains(text("SubmissionWorker.NoFilesToUpload")), recorder.lines().toString());
        assertEquals(0, server.count(FakeBfacServer.STATUS_BATCH));
    }

    /**
     * The files the backend does not have: the small ones next to each other
     * in one batch request; the others in segments, in parallel by
     * {@code maxConcurrentUploads}; every byte as the item has it; the bytes
     * and the progress up to the total; a fresh token before the uploads.
     */
    @Test
    void theFilesGoInParallelSegmentsAndTheSmallOnesInOneBatchRequest() throws Exception {
        server.segmentSize = 4096;
        server.segmentDelayMillis = 120;
        int[] sizes = { 1000, 2000, 3 * 4096, 5 * 4096 + 17, 2 * 4096 + 1, 4 * 4096 };
        List<FileHashInfo> infos = new ArrayList<>();
        Map<String, byte[]> bytesByName = new TreeMap<>();
        for (int i = 0; i < sizes.length; i++) {
            byte[] content = content(i, sizes[i]);
            FileHashInfo info = itemInfo("upload-" + i + ".bin", content, i);
            infos.add(info);
            bytesByName.put(info.getFileName(), content);
        }
        // one file the backend already has: not uploaded
        byte[] known = content(99, 3000);
        FileHashInfo knownInfo = itemInfo("known.bin", known, 99);
        infos.add(2, knownInfo);
        server.hasFile = hash -> hash.get("md5").getAsString().equals(knownInfo.getMd5());
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 uploads", "", "Malware",
                Set.of("Bookmark A"), true), infos, recorder, 3, System::currentTimeMillis, multiSource());

        BfacSubmissionJob.Outcome outcome = job.run();

        assertTrue(outcome.completed(), "the submission completes: " + outcome + "\n" + recorder.lines());
        assertEquals(1, server.statusBatches.size(), "one status request for the files to upload");
        List<Integer> pending = server.statusBatches.get(0);
        assertEquals(sizes.length, pending.size(), "every file but the known one is uploaded");
        assertEquals(List.of(List.of(pending.get(0), pending.get(1))), server.segmentBatches,
                "the two small files next to each other go in one batch request");
        int expectedSegments = 0;
        for (int i = 2; i < sizes.length; i++) {
            expectedSegments += (sizes[i] + 4095) / 4096;
        }
        assertEquals(expectedSegments, server.segmentCount(), "the large files go in segments");
        assertTrue(server.peakInFlight() >= 2 && server.peakInFlight() <= 3,
                "the segments go in parallel, at most maxConcurrentUploads: " + server.peakInFlight());
        long total = 0;
        for (int fileId : pending) {
            String name = server.fileHashes.get(fileId).getAsJsonArray("filenames").get(0).getAsString();
            assertArrayEquals(bytesByName.get(name), server.content(fileId), "the bytes of " + name);
            total += bytesByName.get(name).length;
        }
        assertEquals(1, server.count(FakeBfacServer.RENEW), "a fresh token before the uploads");
        long[] lastBytes = recorder.bytes.get();
        assertArrayEquals(new long[] { total, total }, lastBytes, "the bytes uploaded end at the total");
        assertEquals(100, recorder.progress.get(recorder.progress.size() - 1), "the progress ends at 100");
        assertTrue(recorder.monotonicBytes(), "the bytes uploaded never go back: " + recorder.uploaded);
        assertInOrder(recorder.lines(), text("SubmissionWorker.StartingFileUpload"),
                text("SubmissionWorker.FilesToUpload", sizes.length), text("SubmissionWorker.ConcurrentUploads", 3),
                text("SubmissionWorker.RenewingToken"), text("SubmissionWorker.TokenRenewed"),
                text("SubmissionWorker.FileUploadComplete"), text("SubmissionWorker.FilesUploaded", sizes.length),
                text("SubmissionWorker.TotalData", BfacSubmissionJob.formatBytes(total)),
                text("SubmissionWorker.CompletedSuccessfully"));
        System.out.println("T114 uploads: " + sizes.length + " files (" + total + " bytes), batch request "
                + server.segmentBatches + ", " + server.segmentCount() + " segments with at most "
                + server.peakInFlight() + " in flight of maxConcurrentUploads 3, every byte as the item has it");
    }

    /**
     * The token is renewed before the uploads and then once every 12 hours
     * (legacy {@code TOKEN_RENEWAL_INTERVAL_MS}): with the clock 13 hours
     * later from the third segment on, once more; 11 hours later, not.
     */
    @Test
    void theTokenIsRenewedEvery12HoursOfUploads() throws Exception {
        for (long hours : new long[] { 13, 11 }) {
            server.reset();
            ITEMS.clear();
            server.segmentSize = 1024;
            byte[] content = content(7, 6 * 1024);
            List<FileHashInfo> infos = List.of(itemInfo("long-upload.bin", content, 7));
            long start = 1_000_000L;
            LongSupplier clock = () -> start
                    + (server.segmentCount() >= 2 ? TimeUnit.HOURS.toMillis(hours) : 0);
            Recorder recorder = new Recorder();
            BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 renewal", "", "Malware",
                    Set.of("Bookmark A"), true), infos, recorder, 1, clock, multiSource());

            BfacSubmissionJob.Outcome outcome = job.run();

            assertTrue(outcome.completed(), "the submission completes: " + outcome);
            assertEquals(6, server.segmentCount());
            assertEquals(hours >= 12 ? 2 : 1, server.count(FakeBfacServer.RENEW),
                    "renewals with the clock " + hours + " h later");
            System.out.println("T114 token renewal: " + server.count(FakeBfacServer.RENEW)
                    + " renewals with the clock " + hours + " h later from the third segment");
        }
    }

    /**
     * An HTTP 401 while the hashes go ends the submission for the login: no
     * other batch, the legacy lines, {@link BfacSubmissionJob.Outcome#authenticationError()}.
     */
    @Test
    void a401WhileSendingTheHashesEndsTheSubmissionForTheLogin() throws Exception {
        server.unauthorizedFromHashBatch = 1;
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 401", "", "Malware",
                Set.of("Bookmark A"), true), hashInfos(120, 500), recorder, 5, System::currentTimeMillis, null);

        BfacSubmissionJob.Outcome outcome = job.run();

        assertTrue(outcome.authenticationError(), "an authentication error: " + outcome);
        assertFalse(outcome.success());
        assertEquals(List.of(50), server.hashBatchSizes, "no batch after the 401");
        assertEquals(2, server.count(FakeBfacServer.HASHES_BATCHED), "the batch of the 401 was the last one");
        List<String> log = recorder.lines();
        assertInOrder(log, text("SubmissionWorker.AuthFailedSessionExpired"), "",
                text("SubmissionWorker.AuthFailedLoginAgain"));
        assertEquals(text("SubmissionWorker.AuthFailedLoginAgain"), log.get(log.size() - 1));
        assertEquals(0, server.count(FakeBfacServer.STATUS_BATCH), "no upload after the 401");
    }

    /** An HTTP 401 creating the submission: nothing more is sent. */
    @Test
    void a401CreatingTheSubmissionEndsItForTheLogin() throws Exception {
        server.unauthorized.add(FakeBfacServer.CREATE);
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 401 create", "", "Malware",
                Set.of("Bookmark A"), false), hashInfos(5, 500), recorder, 5, System::currentTimeMillis, null);

        BfacSubmissionJob.Outcome outcome = job.run();

        assertTrue(outcome.authenticationError(), "an authentication error: " + outcome);
        assertEquals(0, server.count(FakeBfacServer.HASHES_BATCHED), "no hash after the 401");
        assertEquals(text("SubmissionWorker.AuthFailedLoginAgain"), recorder.lines().get(recorder.lines().size() - 1));
    }

    /** An HTTP 401 on a segment stops the other uploads too. */
    @Test
    void a401WhileUploadingStopsTheOtherUploads() throws Exception {
        server.segmentSize = 1024;
        server.segmentDelayMillis = 50;
        server.unauthorizedFromSegment = 3;
        List<FileHashInfo> infos = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            infos.add(itemInfo("big-" + i + ".bin", content(i, 20 * 1024), i));
        }
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 401 upload", "", "Malware",
                Set.of("Bookmark A"), true), infos, recorder, 2, System::currentTimeMillis, multiSource());

        BfacSubmissionJob.Outcome outcome = job.run();

        assertTrue(outcome.authenticationError(), "an authentication error: " + outcome);
        assertTrue(server.segmentCount() < 4 * 20, "the uploads stop after the 401: " + server.segmentCount());
        assertEquals(text("SubmissionWorker.AuthFailedLoginAgain"), recorder.lines().get(recorder.lines().size() - 1));
    }

    /**
     * Cancelling during the uploads (divergence DV-143): the uploads stop
     * after the segment in flight, {@link BfacSubmissionJob#run()} returns
     * once they stopped, the log ends with "Operation cancelled by user."
     * (the legacy one wrote {@code ERROR: null}), and no segment arrives after
     * it returned.
     */
    @Test
    void cancellingStopsTheUploadsAndTheLogEndsWithTheCancellation() throws Exception {
        server.segmentSize = 1024;
        CountDownLatch gate = new CountDownLatch(1);
        server.segmentGate = gate;
        List<FileHashInfo> infos = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            infos.add(itemInfo("slow-" + i + ".bin", content(i, 30 * 1024), i));
        }
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 cancel", "", "Malware",
                Set.of("Bookmark A"), true), infos, recorder, 2, System::currentTimeMillis, multiSource());
        AtomicReference<BfacSubmissionJob.Outcome> outcome = new AtomicReference<>();
        Thread runner = new Thread(() -> outcome.set(job.run()), "t114-runner");
        runner.start();
        waitUntil("a segment is in flight", () -> server.inFlight() > 0);
        assertTrue(BfacSubmissionJob.isAnyActive(), "the running submission is the active one");

        job.cancel();
        gate.countDown();
        runner.join(TIMEOUT_MS);

        assertFalse(runner.isAlive(), "run() returns once the uploads stopped");
        assertTrue(outcome.get().cancelled(), "a cancelled submission: " + outcome.get());
        assertFalse(outcome.get().completed());
        assertFalse(BfacSubmissionJob.isAnyActive(), "no active submission after it ended");
        int segments = server.segmentCount();
        Thread.sleep(500);
        assertEquals(segments, server.segmentCount(), "no segment after run() returned");
        assertTrue(segments < 3 * 30, "the uploads stopped: " + segments + " segments");
        List<String> log = recorder.lines();
        assertEquals(text("SubmissionWorker.OperationCancelled"), log.get(log.size() - 1));
        assertFalse(log.contains(text("SubmissionWorker.ErrorPrefix", (Object) null)), "no legacy ERROR: null");
        waitUntil("the upload threads end", () -> Thread.getAllStackTraces().keySet().stream()
                .noneMatch(t -> t.getName().startsWith("iped-bfac-upload-") && t.isAlive()));
        System.out.println("T114 cancel during the uploads (DV-143): " + segments
                + " segments before the cancellation, none after, the log ends with \"" + log.get(log.size() - 1)
                + "\"");
    }

    /**
     * Cancelling while the files are being handed to the upload threads (cross
     * audit of wave 6): some run, some are queued and some are not handed over
     * yet, and {@link BfacSubmissionJob#run()} still returns. The legacy
     * cancellation ({@code shutdownNow} of the pool) threw the queued uploads
     * away without a result, and the submission waited for them for ever: the
     * log without an end, the Close button off and the exit question at each
     * exit. The cancellation comes, on the thread of the submission, from the
     * status the job reads for the fifth of the six files.
     */
    @Test
    void cancellingWhileTheFilesAreHandedToTheThreadsStillEndsTheSubmission() throws Exception {
        server.segmentSize = 1024;
        CountDownLatch gate = new CountDownLatch(1);
        server.segmentGate = gate;
        int count = 6;
        List<FileHashInfo> infos = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            infos.add(itemInfo("handed-" + i + ".bin", content(i, 8 * 1024), i));
        }
        AtomicReference<BfacSubmissionJob> running = new AtomicReference<>();
        AtomicReference<Integer> readsAtTheCancellation = new AtomicReference<>();
        BfacApiClient client = new BfacApiClient(server.baseUrl()) {
            @Override
            public Map<Integer, BatchFileUploadStatusItem> getUploadStatusBatch(List<Integer> fileIds) {
                Map<Integer, BatchFileUploadStatusItem> answer = super.getUploadStatusBatch(fileIds);
                // read once per file to group the small ones (none here) and once more to hand each file over
                return new HashMap<>(answer) {
                    private static final long serialVersionUID = 1L;
                    private int reads;

                    @Override
                    public BatchFileUploadStatusItem get(Object fileId) {
                        reads++;
                        if (reads == count + 5) {
                            readsAtTheCancellation.set(reads);
                            running.get().cancel();
                        }
                        return super.get(fileId);
                    }
                };
            }
        };
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(client, new BfacSubmissionJob.Request(true, 0, "T114 cancel queued", "", "Malware",
                Set.of("Bookmark A"), true), infos, recorder, 2, System::currentTimeMillis, multiSource());
        running.set(job);
        AtomicReference<BfacSubmissionJob.Outcome> outcome = new AtomicReference<>();
        Thread runner = new Thread(() -> outcome.set(job.run()), "t114-runner");
        runner.setDaemon(true);
        runner.start();
        try {
            waitUntil("the submission is cancelled while the files are handed over", job::isCancelled);
            gate.countDown();
            runner.join(TIMEOUT_MS);

            assertFalse(runner.isAlive(), "run() returns although uploads were queued");
        } finally {
            if (runner.isAlive()) {
                // the next tests need no active submission
                runner.interrupt();
                runner.join(TIMEOUT_MS);
            }
        }
        assertEquals(count + 5, readsAtTheCancellation.get(), "cancelled between the files handed over");
        assertTrue(outcome.get().cancelled(), "a cancelled submission: " + outcome.get());
        assertFalse(BfacSubmissionJob.isAnyActive(), "no active submission after it ended");
        assertTrue(server.segmentCount() <= 2, "only the segments in flight went: " + server.segmentCount());
        List<String> log = recorder.lines();
        assertEquals(text("SubmissionWorker.OperationCancelled"), log.get(log.size() - 1));
        waitUntil("the upload threads end", () -> Thread.getAllStackTraces().keySet().stream()
                .noneMatch(t -> t.getName().startsWith("iped-bfac-upload-") && t.isAlive()));
        System.out.println("T114 cancel while the files are handed over: ended with " + server.segmentCount()
                + " segments sent");
    }

    /** Cancelling while the hashes go: the batch in flight is the last one, and the cancellation is told once. */
    @Test
    void cancellingWhileTheHashesGoStopsAfterTheBatchInFlight() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        server.hashGate = gate;
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 cancel hashes", "", "Malware",
                Set.of("Bookmark A"), false), hashInfos(200, 100), recorder, 5, System::currentTimeMillis, null);
        AtomicReference<BfacSubmissionJob.Outcome> outcome = new AtomicReference<>();
        Thread runner = new Thread(() -> outcome.set(job.run()), "t114-runner");
        runner.start();
        waitUntil("a batch is in flight", () -> server.count(FakeBfacServer.HASHES_BATCHED) > 0);

        assertTrue(BfacSubmissionJob.cancelActive(), "the exit cancels the active submission");
        gate.countDown();
        runner.join(TIMEOUT_MS);

        assertTrue(outcome.get().cancelled());
        assertEquals(List.of(50), server.hashBatchSizes, "the batch in flight was the last one");
        List<String> log = recorder.lines();
        assertEquals(1, Collections.frequency(log, text("SubmissionWorker.OperationCancelled")),
                "the cancellation told once: " + log);
        assertEquals(text("SubmissionWorker.OperationCancelled"), log.get(log.size() - 1));
    }

    /** The active submission: from {@code begin()} until {@code run()} returns. */
    @Test
    void theActiveSubmissionIsTheOneBegunAndNotEnded() throws Exception {
        assertFalse(BfacSubmissionJob.isAnyActive());
        assertFalse(BfacSubmissionJob.cancelActive(), "nothing to cancel");
        Recorder recorder = new Recorder();
        BfacSubmissionJob job = job(new BfacSubmissionJob.Request(true, 0, "T114 active", "", "Malware",
                Set.of("Bookmark A"), false), hashInfos(2, 100), recorder, 5, System::currentTimeMillis, null);
        job.begin();
        assertTrue(BfacSubmissionJob.isAnyActive(), "active once begun, before it runs");
        assertTrue(job.run().completed());
        assertFalse(BfacSubmissionJob.isAnyActive(), "not active once ended");
        job.begin();
        assertFalse(BfacSubmissionJob.isAnyActive(), "an ended submission does not become active again");
    }

    /**
     * The client follows the default {@link ProxySelector} of the JVM, which
     * the product points at the proxy of the system
     * ({@code -Djava.net.useSystemProxies=true}, task T266): its
     * {@code HttpClient} has no selector of its own.
     */
    @Test
    void theClientFollowsTheDefaultProxySelector() throws Exception {
        ProxySelector previous = ProxySelector.getDefault();
        List<URI> asked = Collections.synchronizedList(new ArrayList<>());
        ProxySelector recording = new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                asked.add(uri);
                return List.of(Proxy.NO_PROXY);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException e) {
                // nothing to do: the loopback answers
            }
        };
        ProxySelector.setDefault(recording);
        try {
            BfacApiClient client = new BfacApiClient(server.baseUrl());
            assertEquals(null, client.checkServerReachable(), "the server answers");
            assertTrue(client.login(FakeBfacServer.USER, FakeBfacServer.PASSWORD).isSuccess());
        } finally {
            ProxySelector.setDefault(previous);
        }
        URI base = URI.create(server.baseUrl());
        assertTrue(asked.stream().anyMatch(uri -> base.getHost().equals(uri.getHost()) && uri.getPort() == base.getPort()),
                "the default selector was asked for the server: " + asked);
        System.out.println("T114 proxy: the BFAC client asked the default ProxySelector for " + asked);
    }

    /** The token and the user name go to the test home, never to the real one. */
    @Test
    void theLoginWritesToTheTestHomeOnly() throws Exception {
        BfacApiClient client = new BfacApiClient(server.baseUrl());
        assertFalse(client.login(FakeBfacServer.USER, "wrong").isSuccess(), "a wrong password is refused");
        assertTrue(client.login(FakeBfacServer.USER, FakeBfacServer.PASSWORD).isSuccess());
        Path folder = BfacHome.config().getBfacFolder();
        assertTrue(Files.isRegularFile(folder.resolve("credentials.json")), "the token in the test home");
        assertEquals(FakeBfacServer.USER, client.getStoredUsername());
        assertEquals(realHomeBefore, snapshot(realHome), "the real ~/.bfac of the user is untouched");
        client.logout();
        assertFalse(client.hasStoredCredentials(), "the logout clears the token");
    }

    // ---- helpers ----

    /** A logged-in client and a job over {@code infos}, with {@code source} for the uploads. */
    private BfacSubmissionJob job(BfacSubmissionJob.Request request, List<FileHashInfo> infos, Recorder recorder,
            int maxConcurrentUploads, LongSupplier clock, IIPEDSource source) {
        return job(new BfacApiClient(server.baseUrl()), request, infos, recorder, maxConcurrentUploads, clock, source);
    }

    /** As above with {@code client}, which logs in here. */
    private BfacSubmissionJob job(BfacApiClient client, BfacSubmissionJob.Request request, List<FileHashInfo> infos,
            Recorder recorder, int maxConcurrentUploads, LongSupplier clock, IIPEDSource source) {
        assertTrue(client.login(FakeBfacServer.USER, FakeBfacServer.PASSWORD).isSuccess(), "the login");
        server.requests.clear();
        server.counts.clear();
        return new BfacSubmissionJob(client, source, request, maxConcurrentUploads, recorder,
                (job, bookmarks) -> new ArrayList<>(infos), clock);
    }

    private static List<FileHashInfo> hashInfos(int count, long size) {
        List<FileHashInfo> infos = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            infos.add(info("file-" + i + ".bin", size + i, i));
        }
        return infos;
    }

    private static FileHashInfo info(String name, long size, int seed) {
        FileHashInfo info = new FileHashInfo(name, size, hex(seed, 16), hex(seed, 20), hex(seed, 32));
        info.setEd2k(hex(seed + 7, 16));
        return info;
    }

    /** The hash info of an item of the fake source with {@code content}. */
    private FileHashInfo itemInfo(String name, byte[] content, int id) throws Exception {
        Path file = files.resolve(name);
        Files.write(file, content);
        Item item = new Item();
        item.setName(name);
        item.setLength((long) content.length);
        item.setTempFile(file.toFile());
        ITEMS.put(id, item);
        FileHashInfo info = new FileHashInfo(name, content.length, digest("MD5", content), digest("SHA-1", content),
                digest("SHA-256", content));
        info.setItemId(new ItemId(0, id));
        return info;
    }

    /** A multi-source whose only atomic source answers the items of {@link #ITEMS}. */
    private static IPEDMultiSource multiSource() throws Exception {
        IPEDSource atomic = FakeAtomicSource.allocate();
        List<IIPEDSource> sources = new ArrayList<>();
        sources.add(atomic);
        return new IPEDMultiSource(sources) {
            @Override
            public void init() {
                // nothing to open
            }
        };
    }

    /** An atomic source made without its constructor (which opens a case), answering {@link #ITEMS}. */
    static class FakeAtomicSource extends IPEDSource {

        FakeAtomicSource() {
            super(null);
        }

        @Override
        public IItem getItemByID(int id) {
            return ITEMS.get(id);
        }

        static IPEDSource allocate() throws ReflectiveOperationException {
            Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeType.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object unsafe = theUnsafe.get(null);
            return (IPEDSource) unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe,
                    FakeAtomicSource.class);
        }
    }

    private static byte[] content(int seed, int size) {
        byte[] content = new byte[size];
        for (int i = 0; i < size; i++) {
            content[i] = (byte) (seed * 31 + i * 7 + (i >> 8));
        }
        return content;
    }

    private static String digest(String algorithm, byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(content));
    }

    private static String hex(int seed, int bytes) {
        byte[] value = new byte[bytes];
        for (int i = 0; i < bytes; i++) {
            value[i] = (byte) (seed + i * 13);
        }
        return HexFormat.of().formatHex(value);
    }

    private static String text(String key, Object... args) {
        return Messages.getString(key, args);
    }

    private static void assertInOrder(List<String> log, String... expected) {
        int at = 0;
        for (String line : expected) {
            int found = -1;
            for (int i = at; i < log.size(); i++) {
                if (log.get(i).equals(line)) {
                    found = i;
                    break;
                }
            }
            assertTrue(found >= 0, "the log must have \"" + line + "\" after line " + at + ": " + log);
            at = found + 1;
        }
    }

    private static void waitUntil(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (!condition.getAsBoolean()) {
            assertTrue(System.currentTimeMillis() < deadline, "timed out: " + what);
            Thread.sleep(20);
        }
    }

    /** File names with their size and SHA-256, or nothing when the folder does not exist. */
    private static Map<String, String> snapshot(Path folder) throws Exception {
        Map<String, String> state = new TreeMap<>();
        if (!Files.exists(folder)) {
            state.put("<exists>", "false");
            return state;
        }
        state.put("<exists>", "true");
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                try (InputStream in = Files.newInputStream(path)) {
                    byte[] bytes = in.readAllBytes();
                    state.put(folder.relativize(path).toString(), bytes.length + ":" + digest("SHA-256", bytes)
                            + ":" + Files.getLastModifiedTime(path).toMillis());
                }
            }
        }
        return state;
    }

    /** What a job reports. */
    private static final class Recorder implements BfacSubmissionJob.Listener {

        private final List<String> lines = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> progress = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<long[]> bytes = new AtomicReference<>();
        final List<Long> uploaded = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void log(String message) {
            lines.add(message);
        }

        @Override
        public void progress(int percent) {
            progress.add(percent);
        }

        @Override
        public void uploadBytes(long done, long total) {
            bytes.set(new long[] { done, total });
            uploaded.add(done);
        }

        /** Whether the bytes reported never went back. */
        boolean monotonicBytes() {
            synchronized (uploaded) {
                for (int i = 1; i < uploaded.size(); i++) {
                    if (uploaded.get(i) < uploaded.get(i - 1)) {
                        return false;
                    }
                }
                return true;
            }
        }

        List<String> lines() {
            synchronized (lines) {
                return new ArrayList<>(lines);
            }
        }
    }
}
