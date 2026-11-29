package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.rcp.casecreation.wizard.NewCaseWizard;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingJobHandle;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;

/**
 * SWTBot New Case flow (feature 005, task T017, US1; quickstart V1/V2):
 * File ▸ New Case drives the wizard pages through their typed-path fields
 * (the native file/folder dialogs of FR-004 cannot be driven by SWTBot).
 *
 * <ul>
 * <li>{@link #a_cancelLeavesNoArtifact()} (FR-012, V2): every page filled with
 * valid values, then Cancel — no output folder, no processing job, no
 * processing log, no near-live offer, session untouched. Also checks the
 * per-page FR-008 blocks of typed paths (missing source, relative output).
 * Runs without {@code -Diped.install.dir} too: the install is then resolved
 * like in the product ({@code osgi.install.area}, then
 * {@code ~/.iped/ipedRoot.txt}); when none is found, New Case must show the
 * "no IPED installation" message instead of a wizard (T032) and nothing else
 * happens.</li>
 * <li>{@link #b_fullFlowOpensTheCaseNearLive()} (FR-010/FR-011, V1): a tiny
 * generated evidence folder processed with the {@value #PROFILE} profile;
 * the near-live offer is accepted, the case opens in the UI while processing
 * (session READY on the output folder), the results table eventually lists
 * the items, processing succeeds and the case still opens normally
 * afterwards. Assumption-skipped unless {@code -Diped.install.dir} names a
 * processing release.</li>
 * </ul>
 *
 * <p>
 * Locale-independent: widgets are looked up by the SWTBot ids published by
 * the wizard ({@link NewCaseWizard}) and dialog buttons by the
 * {@link Messages}/JFace labels. The full flow leaves the session as it found
 * it (the reference case other UI tests expect is reopened), stops the
 * processing it started if it is still running, deletes its temporary folders
 * and removes what the run wrote into the release (the processing log under
 * {@code log/} and the Python bytecode caches under {@code scripts/}).
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class NewCaseWizardTest {

    /** Fastest built-in profile; explicitly keeps the index in the case folder (no indexTempOnSSD). */
    static final String PROFILE = "fastmode";

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long PROCESSING_TIMEOUT_MS = 15 * 60_000;
    private static final long FINAL_RELOAD_TIMEOUT_MS = 2 * 60_000;
    private static final long NO_ARTIFACT_GRACE_MS = 3_000;
    private static final long CLEANUP_RETRY_MS = 2 * 60_000;

    /** 1x1 PNG, so the evidence has an image item. */
    private static final String PNG_1X1 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    private final SWTBot bot = new SWTBot();

    // ------------------------------------------------------------------
    // FR-012 — cancel leaves no artifact (V2)
    // ------------------------------------------------------------------

    @Test
    public void a_cancelLeavesNoArtifact() throws Exception {
        ProcessingLaunchService launcher = service(ProcessingLaunchService.class);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> casesBefore = sessions.getCasePaths();
        int jobsBefore = launcher.runningJobs().size();
        if (launcher.profilesDir() == null) {
            assertNoInstallationNotice(launcher, sessions, casesBefore, jobsBefore);
            return;
        }
        Path logDir = installLogDir();
        boolean logDirExisted = logDir != null && Files.isDirectory(logDir);
        Set<String> logsBefore = listLogs(logDir);

        Path work = Files.createTempDirectory("iped-rcp-t017-cancel");
        try {
            Path evidence = createEvidence(work.resolve("evidence"));
            List<String> evidenceBefore = listTree(evidence);
            Path outputParent = work.resolve("out");
            Path output = outputParent.resolve("case");

            SWTBotShell wizard = openNewCaseWizard();
            SWTBot w = wizard.bot();
            fillSources(w, work, evidence);
            next(w);
            fillOutput(w, output);
            next(w);
            if (selectProfile(w, PROFILE)) {
                next(w); // options: all optional
                next(w); // summary
                String summary = w.textWithId(NewCaseWizard.SUMMARY_WIDGET_ID).getText();
                assertTrue("the summary must show the command line: " + summary, summary.contains("-o"));
                assertTrue("all pages valid: Finish must be enabled",
                        w.button(label(IDialogConstants.FINISH_LABEL)).isEnabled());
            }
            w.button(label(IDialogConstants.CANCEL_LABEL)).click();
            bot.waitUntil(Conditions.shellCloses(wizard), UI_TIMEOUT_MS);

            // a (wrong) launch would create the output folder within seconds
            assertStaysAbsent(outputParent, NO_ARTIFACT_GRACE_MS);
            assertEquals("the evidence must be untouched", evidenceBefore, listTree(evidence));
            assertEquals("no processing job may be started", jobsBefore, launcher.runningJobs().size());
            assertNull("no near-live offer after a cancel", findShell(Messages.getString("NewCaseWizard.nearLive.title")));
            assertEquals("the open session must be untouched", casesBefore, sessions.getCasePaths());
            if (logDir != null) {
                assertEquals("no processing log may be written", logsBefore, listLogs(logDir));
                assertEquals(logDirExisted, Files.isDirectory(logDir));
            }
        } finally {
            closeLeftoverDialogs();
            reactivateMainWindow();
            deleteTree(work, 0);
        }
    }

    /**
     * No IPED installation could be resolved (T032): File ▸ New Case explains
     * it with a message instead of opening a wizard that could never launch
     * anything, and dismissing it leaves no job and the session untouched.
     */
    private void assertNoInstallationNotice(ProcessingLaunchService launcher, ICaseSessionManager sessions,
            List<Path> casesBefore, int jobsBefore) {
        try {
            Shell main = mainShell();
            assertNotNull("main window not found", main);
            new SWTBotShell(main).menu()
                    .menu(Messages.getString("RcpMenu.File"), Messages.getString("RcpMenu.NewCase")).click();
            SWTBotShell notice = waitForShell(Messages.getString("CaseCreation.noInstall.title"), UI_TIMEOUT_MS);
            assertNull("no wizard may open without an IPED installation",
                    findShell(Messages.getString("NewCaseWizard.title")));
            notice.bot().button(label(IDialogConstants.OK_LABEL)).click();
            bot.waitUntil(Conditions.shellCloses(notice), UI_TIMEOUT_MS);
            assertEquals("no processing job may be started", jobsBefore, launcher.runningJobs().size());
            assertEquals("the open session must be untouched", casesBefore, sessions.getCasePaths());
        } finally {
            closeLeftoverDialogs();
            reactivateMainWindow();
        }
    }

    // ------------------------------------------------------------------
    // FR-010/FR-011 — full flow, near-live open (V1)
    // ------------------------------------------------------------------

    @Test
    public void b_fullFlowOpensTheCaseNearLive() throws Exception {
        String install = System.getProperty("iped.install.dir", "").trim();
        assumeTrue("set -Diped.install.dir=<processing release> to run the full New Case flow", !install.isEmpty());
        Path installDir = Path.of(install);
        assumeTrue("iped.jar not found in " + installDir, Files.isRegularFile(installDir.resolve("iped.jar")));
        assumeTrue("profile " + PROFILE + " not found in " + installDir,
                Files.isDirectory(installDir.resolve("profiles").resolve(PROFILE)));

        ProcessingLaunchService launcher = service(ProcessingLaunchService.class);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> previousCases = sessions.getCasePaths();
        Path logDir = installDir.resolve("log");
        boolean logDirExisted = Files.isDirectory(logDir);
        Set<String> logsBefore = listLogs(logDir);
        Set<Path> pycacheBefore = pycacheDirs(installDir);

        Path work = Files.createTempDirectory("iped-rcp-t017-flow");
        Path output = work.resolve("case");
        Throwable failure = null;
        try {
            Path evidence = createEvidence(work.resolve("evidence"));

            SWTBotShell wizard = openNewCaseWizard();
            SWTBot w = wizard.bot();
            fillSources(w, work, evidence);
            next(w);
            fillOutput(w, output);
            next(w);
            assertTrue("no profile listed although the install has profiles", selectProfile(w, PROFILE));
            next(w);
            next(w);
            String summary = w.textWithId(NewCaseWizard.SUMMARY_WIDGET_ID).getText();
            assertTrue("the summary must show the chosen profile: " + summary, summary.contains("-profile " + PROFILE));
            w.button(label(IDialogConstants.FINISH_LABEL)).click();
            bot.waitUntil(Conditions.shellCloses(wizard), UI_TIMEOUT_MS);

            // FR-011: once processing started, the wizard offers the near-live open
            SWTBotShell offer = waitForShell(Messages.getString("NewCaseWizard.nearLive.title"), UI_TIMEOUT_MS);
            ProcessingJobHandle job = findJob(launcher, output);
            assertNotNull("processing was not started (or ended at once) for " + output, job);
            offer.bot().button(Messages.getString("NewCaseWizard.nearLive.open")).click();

            // the case opens in the UI while processing (or right after it ended)
            waitForSessionOn(sessions, output);

            // the results reflect the committed items; the near-live refresh
            // re-runs this search on each new consolidation. The helper waits
            // for this search on the new case: until it ends, the table still
            // shows the rows an earlier test listed for the previous case.
            SWTBot main = new SWTBotShell(mainShell()).bot();
            SWTBotTable table = SearchBarDriver.runSearch(main, "*", FINAL_RELOAD_TIMEOUT_MS);
            bot.waitUntil(condition(() -> table.rowCount() > 0 || !job.isAlive(), "processing still running"),
                    PROCESSING_TIMEOUT_MS);
            if (table.rowCount() == 0) {
                // processing ended: the commit monitor's completion check reloads within seconds
                bot.waitUntil(condition(() -> table.rowCount() > 0,
                        "no rows after processing ended (" + job.state() + ", exit " + job.exitCode() + ")"),
                        FINAL_RELOAD_TIMEOUT_MS);
            }

            // processing completes and the case stays openable normally (FR-011)
            assertEquals(ProcessingJobHandle.State.SUCCEEDED,
                    job.onExit().get(PROCESSING_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            sessions.close();
            sessions.open(List.of(output));
            assertTrue(sessions.isOpen());
            assertFalse("a finished case opens as a regular session", sessions.isInteractive());
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            List<String> problems = cleanUp(launcher, sessions, output, work, previousCases, logDir, logDirExisted,
                    logsBefore);
            problems.addAll(deleteNewPycaches(installDir, pycacheBefore));
            if (failure == null && !problems.isEmpty()) {
                fail("clean-up failed: " + problems);
            }
        }
    }

    // ------------------------------------------------------------------
    // wizard driving
    // ------------------------------------------------------------------

    private SWTBotShell openNewCaseWizard() {
        Shell main = mainShell();
        assertNotNull("main window not found", main);
        new SWTBotShell(main).menu().menu(Messages.getString("RcpMenu.File"), Messages.getString("RcpMenu.NewCase"))
                .click();
        return waitForShell(Messages.getString("NewCaseWizard.title"), UI_TIMEOUT_MS);
    }

    /** Sources page: FR-008 rejects a missing typed path, then the evidence folder is typed and added. */
    private static void fillSources(SWTBot w, Path work, Path evidence) {
        SWTBotText path = w.textWithId(NewCaseWizard.SOURCE_PATH_WIDGET_ID);
        path.setText(work.resolve("no-such-evidence").toString());
        w.buttonWithId(NewCaseWizard.SOURCE_ADD_WIDGET_ID).click();
        assertEquals("a missing source must not be listed", 0,
                w.listWithId(NewCaseWizard.SOURCE_LIST_WIDGET_ID).itemCount());
        assertFalse("a missing source must block advancing", w.button(label(IDialogConstants.NEXT_LABEL)).isEnabled());

        path.setText(evidence.toString());
        w.buttonWithId(NewCaseWizard.SOURCE_ADD_WIDGET_ID).click();
        assertEquals(1, w.listWithId(NewCaseWizard.SOURCE_LIST_WIDGET_ID).itemCount());
        assertEquals("the path field is cleared once added", "", path.getText());
        assertTrue(w.button(label(IDialogConstants.NEXT_LABEL)).isEnabled());
    }

    /** Output page: a relative typed path is rejected, the absolute one accepted. */
    private static void fillOutput(SWTBot w, Path output) {
        SWTBotText text = w.textWithId(NewCaseWizard.OUTPUT_PATH_WIDGET_ID);
        text.setText("relative-case-folder");
        assertFalse("a relative output folder must block advancing",
                w.button(label(IDialogConstants.NEXT_LABEL)).isEnabled());
        text.setText(output.toString());
        assertTrue(w.button(label(IDialogConstants.NEXT_LABEL)).isEnabled());
    }

    /** @return false when no profile is listed (no install resolvable). */
    private static boolean selectProfile(SWTBot w, String profile) {
        SWTBotCombo combo = w.comboBoxWithId(NewCaseWizard.PROFILE_WIDGET_ID);
        if (combo.itemCount() == 0) {
            return false;
        }
        if (Arrays.asList(combo.items()).contains(profile)) {
            combo.setSelection(profile);
        }
        return true;
    }

    private static void next(SWTBot w) {
        w.button(label(IDialogConstants.NEXT_LABEL)).click();
    }

    /** JFace labels carry mnemonics; SWTBot matches the text without them. */
    private static String label(String jfaceLabel) {
        return jfaceLabel.replace("&", "");
    }

    // ------------------------------------------------------------------
    // session / processing observation
    // ------------------------------------------------------------------

    /**
     * Waits for the session to be READY on {@code output}, failing fast with
     * the dialog text when the open is reported as impossible.
     */
    private void waitForSessionOn(ICaseSessionManager sessions, Path output) {
        List<String> errorTitles = List.of(Messages.getString("OpenCase.error.title"),
                Messages.getString("NewCaseWizard.nearLive.unavailable.title"));
        bot.waitUntil(condition(() -> isOpenOn(sessions, output) || errorTitles.stream().anyMatch(t -> findShell(t) != null),
                "case session never became READY on " + output + " (state " + sessions.getState() + ")"),
                PROCESSING_TIMEOUT_MS);
        for (String title : errorTitles) {
            Shell error = findShell(title);
            if (error != null) {
                fail("the case could not be opened: " + describe(error));
            }
        }
    }

    private static boolean isOpenOn(ICaseSessionManager sessions, Path output) {
        return sessions.getState() == SessionState.READY
                && sessions.getCasePaths().stream().anyMatch(p -> isSame(p, output));
    }

    private static ProcessingJobHandle findJob(ProcessingLaunchService launcher, Path output) {
        return launcher.runningJobs().stream().filter(j -> isSame(j.outputDir(), output)).findFirst().orElse(null);
    }

    // ------------------------------------------------------------------
    // clean-up
    // ------------------------------------------------------------------

    /**
     * Leaves the workbench as the other UI tests expect it: no processing of
     * ours running, no dialog left open, the temporary case closed and deleted,
     * no log left inside the release and the previous case reopened.
     *
     * @return the problems that could not be fixed (empty when all went well)
     */
    private List<String> cleanUp(ProcessingLaunchService launcher, ICaseSessionManager sessions, Path output,
            Path work, List<Path> previousCases, Path logDir, boolean logDirExisted, Set<String> logsBefore) {
        List<String> problems = new ArrayList<>();
        for (ProcessingJobHandle job : launcher.runningJobs()) {
            if (isSame(job.outputDir(), output)) {
                launcher.cancel(job);
                try {
                    job.onExit().get(CLEANUP_RETRY_MS, TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    problems.add("processing still running: " + e);
                }
            }
        }
        // a stopped run ends any pending wait; an open in progress ends by itself
        closeLeftoverDialogs();
        waitUntilSettled(sessions);
        closeLeftoverDialogs();
        if (sessions.getCasePaths().stream().anyMatch(p -> isSame(p, output))) {
            sessions.close();
        }
        // the processing JVM forked by Bootstrap may need a moment to release its files
        deleteTree(work, CLEANUP_RETRY_MS / 4);
        problems.addAll(deleteNewLogs(logDir, logsBefore, logDirExisted));
        if (!previousCases.isEmpty() && sessions.getState() == SessionState.CLOSED) {
            try {
                sessions.open(previousCases);
            } catch (Exception e) {
                problems.add("could not reopen " + previousCases + ": " + e);
            }
        }
        reactivateMainWindow();
        return problems;
    }

    /** The next UI tests look widgets up through the active shell: give the focus back to the main window. */
    private static void reactivateMainWindow() {
        Shell main = mainShell();
        if (main == null) {
            return;
        }
        try {
            new SWTBotShell(main).activate();
        } catch (RuntimeException e) {
            // the window manager may refuse to switch the foreground window; nothing else to do
        }
    }

    /**
     * Closes any dialog still open (offer, wait, error, wizard) so the next
     * tests see the main window. Workbench windows are never touched.
     */
    private void closeLeftoverDialogs() {
        long deadline = System.currentTimeMillis() + UI_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            List<Shell> others = UIThreadRunnable.syncExec((Result<List<Shell>>) () -> Arrays
                    .stream(Display.getDefault().getShells())
                    .filter(s -> !s.isDisposed() && s.isVisible() && !(s.getData("modelElement") instanceof MWindow))
                    .collect(Collectors.toList()));
            if (others.isEmpty()) {
                return;
            }
            for (Shell shell : others) {
                try {
                    new SWTBotShell(shell).close();
                } catch (RuntimeException e) {
                    // already gone, or a dialog that refused to close now; retried below
                }
            }
            bot.sleep(500);
        }
    }

    private void waitUntilSettled(ICaseSessionManager sessions) {
        try {
            bot.waitUntil(condition(() -> sessions.getState() == SessionState.READY
                    || sessions.getState() == SessionState.CLOSED, "session still opening/closing"), UI_TIMEOUT_MS);
        } catch (RuntimeException e) {
            // best effort
        }
    }

    /** Removes the processing logs this run wrote into the release (never leave files there). */
    private static List<String> deleteNewLogs(Path logDir, Set<String> logsBefore, boolean logDirExisted) {
        List<String> problems = new ArrayList<>();
        if (logDir == null || !Files.isDirectory(logDir)) {
            return problems;
        }
        for (String name : listLogs(logDir)) {
            if (!logsBefore.contains(name) && !deleteWithRetry(logDir.resolve(name), CLEANUP_RETRY_MS)) {
                problems.add("could not delete " + logDir.resolve(name));
            }
        }
        // the folder itself only when this run created it and nothing else lives there
        if (!logDirExisted && isEmptyDir(logDir) && !deleteWithRetry(logDir, CLEANUP_RETRY_MS)) {
            problems.add("could not delete " + logDir);
        }
        return problems;
    }

    private static boolean isEmptyDir(Path dir) {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.findAny().isEmpty();
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Removes the Python bytecode caches ({@code scripts/**}{@code /__pycache__})
     * the processing JVM wrote into the release during this run.
     */
    private static List<String> deleteNewPycaches(Path installDir, Set<Path> before) {
        List<String> problems = new ArrayList<>();
        for (Path dir : pycacheDirs(installDir)) {
            if (!before.contains(dir)) {
                deleteTree(dir, CLEANUP_RETRY_MS / 4);
                if (Files.exists(dir)) {
                    problems.add("could not delete " + dir);
                }
            }
        }
        return problems;
    }

    private static Set<Path> pycacheDirs(Path installDir) {
        Set<Path> dirs = new TreeSet<>();
        Path scripts = installDir.resolve("scripts");
        if (!Files.isDirectory(scripts)) {
            return dirs;
        }
        try (Stream<Path> walk = Files.walk(scripts)) {
            walk.filter(p -> Files.isDirectory(p) && "__pycache__".equals(String.valueOf(p.getFileName())))
                    .forEach(dirs::add);
        } catch (IOException | RuntimeException e) {
            // unreadable: compared as empty
        }
        return dirs;
    }

    private static boolean deleteWithRetry(Path path, long retryMillis) {
        long deadline = System.currentTimeMillis() + retryMillis;
        while (true) {
            try {
                Files.deleteIfExists(path);
                return true;
            } catch (IOException e) {
                if (System.currentTimeMillis() > deadline) {
                    return false;
                }
                pause(1000);
            }
        }
    }

    /** Deletes a temporary tree, retrying while files are still locked; leftovers stay in the temp folder. */
    private static void deleteTree(Path root, long retryMillis) {
        long deadline = System.currentTimeMillis() + retryMillis;
        while (Files.exists(root)) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException e) {
                        // locked: retried on the next pass
                    }
                });
            } catch (IOException | RuntimeException e) {
                // concurrent change: retried on the next pass
            }
            if (!Files.exists(root) || System.currentTimeMillis() > deadline) {
                return;
            }
            pause(1000);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** A tiny evidence folder: text, HTML and a PNG image. */
    private static Path createEvidence(Path dir) throws IOException {
        Files.createDirectories(dir);
        Files.write(dir.resolve("notes.txt"),
                "IPED New Case wizard test evidence\nkeyword: nearlivetoken\n".getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("page.html"),
                "<html><head><title>T017</title></head><body><p>nearlivetoken</p></body></html>"
                        .getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("pixel.png"), Base64.getDecoder().decode(PNG_1X1));
        return dir;
    }

    private static List<String> listTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.map(p -> root.relativize(p).toString()).sorted().collect(Collectors.toList());
        }
    }

    private static Set<String> listLogs(Path logDir) {
        Set<String> names = new TreeSet<>();
        if (logDir == null || !Files.isDirectory(logDir)) {
            return names;
        }
        try (Stream<Path> files = Files.list(logDir)) {
            files.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("IPED-") && n.endsWith(".log"))
                    .forEach(names::add);
        } catch (IOException e) {
            // unreadable folder: compared as empty
        }
        return names;
    }

    /** The release log folder ({@code <iped.install.dir>/log}), or null without an install. */
    private static Path installLogDir() {
        String install = System.getProperty("iped.install.dir", "").trim();
        return install.isEmpty() ? null : Path.of(install).resolve("log");
    }

    private void assertStaysAbsent(Path path, long millis) {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            assertFalse("unexpected artifact created: " + path, Files.exists(path));
            bot.sleep(200);
        }
        assertFalse("unexpected artifact created: " + path, Files.exists(path));
    }

    private static boolean isSame(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException | RuntimeException e) {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        }
    }

    private SWTBotShell waitForShell(String title, long timeout) {
        bot.waitUntil(condition(() -> findShell(title) != null, "no dialog titled '" + title + "'"), timeout);
        return new SWTBotShell(findShell(title));
    }

    /** @return the visible shell with this exact title, or null. */
    private static Shell findShell(String title) {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.isVisible() && title.equals(shell.getText())) {
                    return shell;
                }
            }
            return null;
        });
    }

    /** The main product window (the renderer puts its MWindow in the shell data). */
    private static Shell mainShell() {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow) {
                    return shell;
                }
            }
            return null;
        });
    }

    /** Title and label texts of a dialog, for failure messages. */
    private static String describe(Shell shell) {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            if (shell.isDisposed()) {
                return "(closed)";
            }
            StringBuilder text = new StringBuilder(shell.getText());
            collectLabels(shell, text);
            return text.toString();
        });
    }

    private static void collectLabels(Control control, StringBuilder text) {
        if (control instanceof Label label && !label.getText().isBlank()) {
            text.append(" | ").append(label.getText());
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collectLabels(child, text);
            }
        }
    }

    private static DefaultCondition condition(BooleanSupplier test, String failureMessage) {
        return new DefaultCondition() {
            @Override
            public boolean test() {
                return test.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage;
            }
        };
    }

    private static <T> T service(Class<T> type) {
        BundleContext context = FrameworkUtil.getBundle(NewCaseWizardTest.class).getBundleContext();
        ServiceReference<T> ref = context.getServiceReference(type);
        T service = ref != null ? context.getService(ref) : null;
        assertNotNull(type.getSimpleName() + " must be registered by iped.rcp.core", service);
        return service;
    }
}
