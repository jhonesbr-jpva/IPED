package iped.rcp.core.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import iped.rcp.core.search.SearchService;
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
 * regular session.
 *
 * <p>
 * Opt-in: requires {@code -Diped.install.dir=<processing release>} (skipped
 * otherwise). Unlike the interactive flow the run is headless
 * ({@code --nogui} + {@code java.awt.headless}: no window on the desktop) and
 * writes its log to the work folder ({@code -log}). The only other trace a
 * processing run leaves in the release — the Python bytecode caches
 * ({@code scripts/**}{@code /__pycache__}) of the embedded interpreter — is
 * removed afterwards, so nothing is left inside the release.
 *
 * <p>
 * The work folder is managed by the test, not by {@code @TempDir}: opening the
 * first case of a JVM loads the Sleuthkit native libraries from the case's
 * {@code iped/tools/tsk}, which Windows keeps locked until the JVM exits. Those
 * few files are left behind and swept by the next run.
 */
class NearLiveProcessingTest {

    private static final String PROFILE = "fastmode";
    private static final String WORK_PREFIX = "iped-rcp-nearlive-it-";
    private static final Duration READY_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration PROCESSING_TIMEOUT = Duration.ofMinutes(15);
    private static final long PROBE_INTERVAL_MS = 100;

    @Test
    void caseOpensNearLiveWhileProcessingAndShowsTheCommittedItems() throws Exception {
        String install = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP, "").trim();
        assumeTrue(!install.isEmpty(), "set -D" + ProcessingLaunchService.INSTALL_DIR_PROP
                + "=<processing release> to run the near-live processing leg");
        Path root = Path.of(install);
        assumeTrue(Files.isRegularFile(root.resolve("iped.jar")), "iped.jar not found in " + root);
        assumeTrue(Files.isDirectory(root.resolve("profiles").resolve(PROFILE)), PROFILE + " profile not found");

        sweepPreviousRuns();
        Set<Path> pycacheBefore = pycacheDirs(root);
        Path tmp = Files.createTempDirectory(WORK_PREFIX);
        Path evidence = createEvidence(tmp.resolve("evidence"));
        Path output = tmp.resolve("case");
        Path log = tmp.resolve("processing.log");
        NewCaseRequest request = new NewCaseRequest(List.of(DataSourceEntry.of(evidence)), output, PROFILE,
                ProcessingMode.NEW, null, null, CommonOptions.defaults(),
                new AdvancedOptions(null, List.of(), List.of(), log, false, null), Map.of());
        assertTrue(BootstrapCommandBuilder.validate(request).isEmpty(), "request must be valid");

        List<String> command = new ArrayList<>(ProcessingLaunchService.buildFullCommand(
                ProcessingLaunchService.resolveJava(root), root.resolve("iped.jar"), request));
        command.add(1, "-Djava.awt.headless=true"); // no launcher splash, no window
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

            // after processing ends the case opens normally (static session)
            sessions.close();
            sessions.open(List.of(output));
            assertFalse(sessions.isInteractive());
            assertTrue(countItems(search) > 0);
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

    /** Removes work folders of earlier runs (their locked native libraries are released by now). */
    private static void sweepPreviousRuns() {
        Path temp = Path.of(System.getProperty("java.io.tmpdir"));
        try (Stream<Path> entries = Files.list(temp)) {
            entries.filter(p -> String.valueOf(p.getFileName()).startsWith(WORK_PREFIX))
                    .forEach(NearLiveProcessingTest::deleteTree);
        } catch (IOException | RuntimeException e) {
            // best effort
        }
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
