package iped.rcp.core.processing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sleuthkit.datamodel.SleuthkitCase;
import org.sleuthkit.datamodel.TskCoreException;
import org.sleuthkit.datamodel.TskData;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseOpenException;
import iped.rcp.core.session.CaseOpenMessages;
import iped.rcp.core.session.CaseReadiness;
import iped.rcp.core.session.CaseReadiness.Stage;
import iped.rcp.core.session.CaseSessionService;

/**
 * T015 (US1, FR-011) — headless integration leg of the near-live open offered
 * after the New Case wizard: a REAL processing of a tiny evidence folder is
 * observed with {@link CaseReadiness} (the criterion the wizard flow waits
 * on); as soon as it reports {@link Stage#NEAR_LIVE} the case is opened with
 * {@link CaseSessionService} (what {@code CaseOpener} does in the UI). The
 * session must be READY, the items must appear once committed (near-live
 * reload by the commit monitor, or the final index if processing completed
 * first), processing must succeed and the finished case must reopen as a
 * regular session. The finished case is then reused for the open of a case
 * whose evidence image is gone (feature 005, US2): given a Sleuthkit database
 * naming an image that does not exist, it must fail as missing evidence
 * naming that image, explained in the UI language.
 *
 * <p>
 * Opt-in: requires {@code -Diped.install.dir=<processing release>} (skipped
 * otherwise). Unlike the interactive flow the run is headless
 * ({@code --nogui} + {@code java.awt.headless}: no window on the desktop) and
 * writes its log to the work folder ({@code -log}). The only other trace a
 * processing run leaves in the release — the Python bytecode caches
 * ({@code scripts/**}{@code /__pycache__}) of the embedded interpreter — is
 * removed afterwards, so nothing is left inside the release. It runs with a
 * home folder in the work folder ({@code user.home}, which the Bootstrap
 * passes on to the processing JVM), where it records the installation it ran
 * from: the {@code ~/.iped/ipedRoot.txt} of the user is not written (checked
 * at the end).
 *
 * <p>
 * The work folder is managed by the test, not by {@code @TempDir}: opening the
 * first case of a JVM loads the Sleuthkit native libraries from the case's
 * {@code iped/tools/tsk}, which Windows keeps locked until the JVM exits. Those
 * few files are left behind and swept by a later run once this JVM has exited.
 * The folder name carries the PID of the JVM that created it, because runs in
 * other worktrees share {@code java.io.tmpdir}: a run never sweeps the folder
 * of one still running.
 */
class NearLiveProcessingTest {

    private static final String PROFILE = "fastmode";
    private static final String WORK_PREFIX = "iped-rcp-nearlive-it-";

    /** Work folder name: prefix, PID of the creating JVM, random suffix of {@code createTempDirectory}. */
    private static final Pattern WORK_FOLDER = Pattern.compile(Pattern.quote(WORK_PREFIX) + "(\\d{1,18})-\\d+");

    /**
     * Age after which a work folder is swept whatever its name says: folders
     * of older test versions carry no PID, and a PID can be reused. Far longer
     * than a run (at most the two timeouts below).
     */
    private static final Duration LEFTOVER_AGE = Duration.ofDays(1);

    private static final Duration READY_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration PROCESSING_TIMEOUT = Duration.ofMinutes(15);
    private static final long PROBE_INTERVAL_MS = 100;

    /** Where a processing records the installation it runs from, under its {@code user.home}. */
    private static final Path IPED_ROOT_FILE = Path.of(".iped", "ipedRoot.txt");
    private static final Path USER_IPED_ROOT = Path.of(System.getProperty("user.home")).resolve(IPED_ROOT_FILE);

    @Test
    void caseOpensNearLiveWhileProcessingAndShowsTheCommittedItems() throws Exception {
        String install = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP, "").trim();
        assumeTrue(!install.isEmpty(), "set -D" + ProcessingLaunchService.INSTALL_DIR_PROP
                + "=<processing release> to run the near-live processing leg");
        Path root = Path.of(install);
        assumeTrue(Files.isRegularFile(root.resolve("iped.jar")), "iped.jar not found in " + root);
        assumeTrue(Files.isDirectory(root.resolve("profiles").resolve(PROFILE)), PROFILE + " profile not found");
        byte[] userIpedRoot = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;

        sweepLeftovers(Path.of(System.getProperty("java.io.tmpdir")), NearLiveProcessingTest::isRunning,
                Instant.now());
        Set<Path> pycacheBefore = pycacheDirs(root);
        Path tmp = Files.createTempDirectory(workFolderPrefix());
        Path evidence = createEvidence(tmp.resolve("evidence"));
        Path output = tmp.resolve("case");
        Path log = tmp.resolve("processing.log");
        Path home = Files.createDirectories(tmp.resolve("home"));
        NewCaseRequest request = new NewCaseRequest(List.of(DataSourceEntry.of(evidence)), output, PROFILE,
                ProcessingMode.NEW, null, null, CommonOptions.defaults(),
                new AdvancedOptions(null, List.of(), List.of(), log, false, null), Map.of());
        assertTrue(BootstrapCommandBuilder.validate(request).isEmpty(), "request must be valid");

        List<String> command = new ArrayList<>(ProcessingLaunchService.buildFullCommand(
                ProcessingLaunchService.resolveJava(root), root.resolve("iped.jar"), request));
        command.add(1, "-Djava.awt.headless=true"); // no launcher splash, no window
        command.add(1, "-Duser.home=" + home); // never the ~/.iped of the user
        command.add("--nogui"); // console progress (the interactive wizard never passes it)
        Process process = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        ProcessingJobHandle job = new ProcessingJobHandle(output, output.resolve("iped"), command, process);

        CaseSessionService sessions = new CaseSessionService();
        SearchService search = new SearchService(sessions);
        boolean passed = false;
        try {
            List<Stage> seen = new ArrayList<>();
            Stage stage = awaitNearLive(job, output, seen);
            String context = "stages " + seen + ", job " + job.state() + " " + job.exitCode() + ", log " + log;
            assertEquals(Stage.NEAR_LIVE, stage, context);
            for (int i = 1; i < seen.size(); i++) {
                assertTrue(seen.get(i - 1).ordinal() <= seen.get(i).ordinal(), "stages must only advance: " + context);
            }

            sessions.open(List.of(output));
            assertTrue(sessions.isOpen(), context);

            // the committed items show up in the open session
            waitFor(() -> countItems(search) > 0, PROCESSING_TIMEOUT,
                    "no item ever visible in the session (" + context + ")");

            assertEquals(ProcessingJobHandle.State.SUCCEEDED,
                    job.onExit().get(PROCESSING_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS), context);
            assertEquals(Stage.COMPLETE, CaseReadiness.probe(output));

            // the processing recorded its installation in the home of the test, not in the one of the user
            assertTrue(Files.isRegularFile(home.resolve(IPED_ROOT_FILE)), "the processing ran with the home " + home);
            byte[] after = Files.isRegularFile(USER_IPED_ROOT) ? Files.readAllBytes(USER_IPED_ROOT) : null;
            assertArrayEquals(userIpedRoot, after, USER_IPED_ROOT + " must be untouched");

            // after processing ends the case opens normally (static session)
            sessions.close();
            sessions.open(List.of(output));
            assertFalse(sessions.isInteractive());
            assertTrue(countItems(search) > 0);

            // US2 (SC-007): a case whose evidence image is gone (drive unplugged) is
            // explained as missing evidence, not as a generic failure with the engine's
            // English message. The finished case is given a Sleuthkit database naming an
            // image that does not exist; the engine fails on it while loading the case.
            sessions.close();
            Path image = tmp.resolve("unplugged").resolve("disk.E01");
            addMissingImage(output.resolve("sleuth.db"), image);
            CaseOpenException failure = assertThrows(CaseOpenException.class, () -> sessions.open(List.of(output)));
            assertEquals(CaseOpenException.Reason.EVIDENCE_NOT_FOUND, failure.getReason(), failure.toString());
            assertEquals(image, failure.getPath());
            assertEquals(Messages.getString("OpenCase.error.evidenceNotFound",
                    (Object) (Messages.getString("iped-engine-messages", "IPEDSource.ImageNotFound") + image)),
                    CaseOpenMessages.describe(failure));
            assertFalse(sessions.isOpen(), "a failed open must leave no session");
            passed = true;
        } finally {
            sessions.close();
            if (job.isAlive()) {
                job.cancel();
                try {
                    job.onExit().get(2, TimeUnit.MINUTES);
                } catch (Exception e) {
                    // best effort: the primary failure is what matters
                }
            }
            for (Path dir : pycacheDirs(root)) {
                if (!pycacheBefore.contains(dir)) {
                    deleteTree(dir);
                }
            }
            if (passed) {
                // on failure the work folder (processing log, case) is kept for diagnosis
                deleteTree(tmp);
            }
        }
    }

    /**
     * Creates the Sleuthkit database {@code caseDb} with one evidence image at
     * {@code image}, through the Sleuthkit data model like the processing of
     * a disk image does: the case then refers to an image that is not there.
     *
     * <p>
     * The first use of {@link SleuthkitCase} in a JVM replaces the system
     * properties with a copy that only falls back to them, so that
     * {@link System#clearProperty} no longer clears anything for the tests
     * that run later in this JVM (IPED issue 1176). The system properties
     * object is put back afterwards, as the engine does around its own first
     * use ({@code SleuthkitInputStreamFactory.openSleuthkitCase}).
     */
    private static void addMissingImage(Path caseDb, Path image) throws TskCoreException {
        assertFalse(Files.exists(image), "the image must be missing: " + image);
        Properties systemProperties = System.getProperties();
        try {
            SleuthkitCase tsk = SleuthkitCase.newCase(caseDb.toString());
            try {
                SleuthkitCase.CaseDbTransaction transaction = tsk.beginTransaction();
                try {
                    tsk.addImage(TskData.TSK_IMG_TYPE_ENUM.TSK_IMG_TYPE_DETECT, 512, 0,
                            image.getFileName().toString(), List.of(image.toString()), "UTC", null, null, null,
                            UUID.randomUUID().toString(), transaction);
                    transaction.commit();
                } catch (TskCoreException | RuntimeException e) {
                    transaction.rollback();
                    throw e;
                }
            } finally {
                tsk.close();
            }
        } finally {
            Properties current = System.getProperties();
            if (current != systemProperties) {
                // keep what was set meanwhile (the data model's own entries), on the original object
                for (Map.Entry<Object, Object> entry : current.entrySet()) {
                    systemProperties.put(entry.getKey(), entry.getValue());
                }
                System.setProperties(systemProperties);
            }
        }
    }

    /**
     * The sweep at the start of a run spares the work folders of runs that
     * are still going (another worktree running this test at the same time)
     * and removes only those of ended runs, plus any folder older than
     * {@link #LEFTOVER_AGE}. Headless: needs no processing release.
     */
    @Test
    void sweepRemovesOnlyTheWorkFoldersOfEndedRuns(@TempDir Path temp) throws IOException {
        long runningPid = 4242;
        long endedPid = 4343;
        Instant now = Instant.now();
        Path running = workFolder(temp, WORK_PREFIX + runningPid + "-1", now.minus(Duration.ofMinutes(20)));
        Path ended = workFolder(temp, WORK_PREFIX + endedPid + "-2", now.minus(Duration.ofMinutes(20)));
        Path reusedPid = workFolder(temp, WORK_PREFIX + runningPid + "-3", now.minus(Duration.ofDays(2)));
        Path oldWithoutPid = workFolder(temp, WORK_PREFIX + "4", now.minus(Duration.ofDays(2)));
        Path recentWithoutPid = workFolder(temp, WORK_PREFIX + "5", now.minus(Duration.ofHours(1)));
        Path foreign = workFolder(temp, "iped-rcp-other-6", now.minus(Duration.ofDays(2)));

        sweepLeftovers(temp, pid -> pid == runningPid, now);

        assertTrue(Files.exists(running), "the work folder of a running instance must be kept");
        assertFalse(Files.exists(ended), "the work folder of an ended run must be swept");
        assertFalse(Files.exists(reusedPid), "a work folder older than a day must be swept");
        assertFalse(Files.exists(oldWithoutPid), "an old work folder without a PID must be swept");
        assertTrue(Files.exists(recentWithoutPid), "a recent work folder without a PID must be kept");
        assertTrue(Files.exists(foreign), "folders of other tests must be kept");
    }

    /** The folder a run creates names this JVM, so the sweep of another run keeps it. */
    @Test
    void sweepKeepsTheWorkFolderOfALiveJvm(@TempDir Path temp) throws IOException {
        Path mine = Files.createTempDirectory(temp, workFolderPrefix());
        sweepLeftovers(temp, NearLiveProcessingTest::isRunning, Instant.now());
        assertTrue(Files.exists(mine), "the work folder of a running JVM was swept: " + mine);
    }

    /** A work folder holding a file, as a run leaves it, last modified at {@code modified}. */
    private static Path workFolder(Path temp, String name, Instant modified) throws IOException {
        Path folder = Files.createDirectory(temp.resolve(name));
        Files.writeString(folder.resolve("processing.log"), "log", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(folder, FileTime.from(modified));
        return folder;
    }

    /** Polls the readiness probe like the wizard flow does, recording the stage changes. */
    private static Stage awaitNearLive(ProcessingJobHandle job, Path output, List<Stage> seen)
            throws InterruptedException {
        long deadline = System.nanoTime() + READY_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            boolean alive = job.isAlive();
            Stage stage = CaseReadiness.probe(output);
            if (seen.isEmpty() || seen.get(seen.size() - 1) != stage) {
                seen.add(stage);
            }
            if (stage == Stage.NEAR_LIVE || stage == Stage.TEMP_INDEX || !alive) {
                return stage;
            }
            Thread.sleep(PROBE_INTERVAL_MS);
        }
        return CaseReadiness.probe(output);
    }

    /** Match-all count over the session's current source; 0 while a reload swaps it. */
    private static long countItems(SearchService search) {
        try {
            return search.runSearch("").result().getLength();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static void waitFor(BooleanSupplier condition, Duration timeout, String message)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(message);
            }
            Thread.sleep(500);
        }
    }

    /** A tiny evidence folder: text and HTML. */
    private static Path createEvidence(Path dir) throws IOException {
        Files.createDirectories(dir);
        Files.write(dir.resolve("notes.txt"), "near-live test evidence\n".getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("page.html"),
                "<html><body><p>near-live test</p></body></html>".getBytes(StandardCharsets.UTF_8));
        return dir;
    }

    /** Python bytecode caches under the release scripts (written by a processing JVM). */
    private static Set<Path> pycacheDirs(Path root) throws IOException {
        Path scripts = root.resolve("scripts");
        if (!Files.isDirectory(scripts)) {
            return new HashSet<>();
        }
        try (Stream<Path> walk = Files.walk(scripts)) {
            return walk.filter(p -> Files.isDirectory(p) && "__pycache__".equals(String.valueOf(p.getFileName())))
                    .collect(Collectors.toSet());
        }
    }

    /** Name prefix of the work folders this JVM creates. */
    private static String workFolderPrefix() {
        return WORK_PREFIX + ProcessHandle.current().pid() + "-";
    }

    /**
     * Removes the work folders that ended runs left in {@code temp} (their
     * locked native libraries are released once their JVM has exited). Runs
     * in parallel share {@code java.io.tmpdir}, so a folder is removed only
     * when the JVM named in it is no longer running, or when it is older than
     * {@link #LEFTOVER_AGE}.
     *
     * @param isRunning tells whether the JVM with a given PID still runs
     */
    static void sweepLeftovers(Path temp, LongPredicate isRunning, Instant now) {
        try (Stream<Path> entries = Files.list(temp)) {
            entries.filter(p -> String.valueOf(p.getFileName()).startsWith(WORK_PREFIX))
                    .filter(p -> isLeftover(p, isRunning, now)).forEach(NearLiveProcessingTest::deleteTree);
        } catch (IOException | RuntimeException e) {
            // best effort
        }
    }

    private static boolean isLeftover(Path folder, LongPredicate isRunning, Instant now) {
        try {
            if (Files.getLastModifiedTime(folder).toInstant().isBefore(now.minus(LEFTOVER_AGE))) {
                return true;
            }
        } catch (IOException e) {
            return false; // gone or unreadable: nothing to sweep now
        }
        Matcher name = WORK_FOLDER.matcher(String.valueOf(folder.getFileName()));
        return name.matches() && !isRunning.test(Long.parseLong(name.group(1)));
    }

    private static boolean isRunning(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    /** Best-effort recursive delete: files still locked by this JVM are left behind. */
    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    // locked (loaded native library): swept by the next run
                }
            });
        } catch (IOException | RuntimeException e) {
            // best effort
        }
    }
}
