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
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.lucene.search.MatchAllDocsQuery;
import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Tree;
import org.eclipse.swt.widgets.TreeItem;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotLabel;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.junit.AfterClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.engine.search.IPEDSearcher;
import iped.rcp.casecreation.wizard.NewCaseWizard;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.InstallLookup;
import iped.rcp.core.processing.ProcessingJobHandle;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.search.ResultSet;
import iped.rcp.core.search.SearchService;
import iped.rcp.core.session.CaseSession;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;

/**
 * SWTBot New Case flow (feature 005, task T017, US1; quickstart V1/V2/V6):
 * File ▸ New Case drives the wizard pages through their typed-path fields
 * (the native file/folder dialogs of FR-004 cannot be driven by SWTBot).
 *
 * <ul>
 * <li>{@link #a_cancelLeavesNoArtifact()} (FR-012, V2): every page filled with
 * valid values, then Cancel — no output folder, no processing job, no
 * processing log, no near-live offer, session untouched. Also checks the
 * per-page FR-008 blocks of typed paths (missing source, relative output).
 * Runs on every desktop: the install is resolved like in the product
 * ({@code -Diped.install.dir}, {@code osgi.install.area}, then
 * {@code ~/.iped/ipedRoot.txt}), and when none is found a throw-away install
 * in the temp folder is used (never launched: the wizard is cancelled).</li>
 * <li>{@link #b_fullFlowOpensTheCaseNearLive()} (FR-010/FR-011, V1): a tiny
 * generated evidence folder processed with the {@value #PROFILE} profile;
 * the near-live offer is accepted and the case must open in the UI in
 * near-live mode, while processing runs (a session opened only after the end
 * is static and fails the leg); the results table eventually lists the items,
 * the trees rebuilt by the near-live reload show them under expanded roots
 * (the session opens on the first, empty commit, where the roots have nothing
 * to expand), processing succeeds and the case still opens normally
 * afterwards, listing its own items with the count in the status line before
 * any search (task T150: the only case of the suite other than the reference
 * case). Assumption-skipped unless {@code -Diped.install.dir} names a
 * processing release.</li>
 * <li>{@link #c_withoutUsableInstallationTheCommandsExplainWhy()} (T032, V6):
 * File ▸ New Case and File ▸ Manage Profiles show the "no IPED installation"
 * message instead of a wizard or a manager, both with no installation at all
 * (a {@code -Diped.install.dir} that does not exist, which is authoritative)
 * and with a recorded installation of another engine version (the recorded
 * root is read from a temporary file through
 * {@link ProcessingLaunchService#IPED_ROOT_FILE_PROP}, never from the real
 * home folder), which the message must name. Runs on every desktop.</li>
 * <li>{@link #d_finishLaunchesTheInstallationTheWizardShowed()} (T032, V7):
 * the installation is looked up once, when New Case runs. A throw-away
 * installation A, with a profile only A has, is the recorded one then; the
 * record is rewritten to another installation B of the same version while
 * the wizard is open. The wizard must still list A's profiles, name A on the
 * Summary page and launch A: the job runs A's {@code iped.jar}. That jar is
 * empty, so the launched JVM exits at once and nothing is processed. Runs on
 * every desktop.</li>
 * <li>{@link #e_acceptingTheOfferForARunThatEndsAtOnceNamesItsLog()} (T147,
 * PG-15): the near-live offer is accepted for a run that ends before its case
 * exists (the empty {@code iped.jar} of a throw-away installation): the wait
 * ends with the "processing ended" dialog, which names the exit code and the
 * processing log, and the session is untouched. Runs on every desktop.</li>
 * </ul>
 *
 * <p>
 * Locale-independent: widgets are looked up by the SWTBot ids published by
 * the wizard ({@link NewCaseWizard}) and dialog buttons by the
 * {@link Messages}/JFace labels. The full flow leaves the session as it found
 * it (the reference case other UI tests expect is reopened), stops the
 * processing it started if it is still running (waiting for the whole process
 * tree), deletes its temporary folders and removes what the run wrote into the
 * release (the processing log under {@code log/} and the Python bytecode
 * caches under {@code scripts/}). Opening the temporary case loads its
 * Sleuthkit native libraries ({@code iped/tools/tsk}) into this JVM, and
 * Windows keeps them locked until the JVM exits: those few files are left in
 * the temp folder and swept by the next run of this class.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class NewCaseWizardTest {

    /** Fastest built-in profile; explicitly keeps the index in the case folder (no indexTempOnSSD). */
    static final String PROFILE = "fastmode";

    /** Name prefix of every temporary folder of this class (swept by later runs). */
    private static final String WORK_PREFIX = "iped-rcp-t017-";

    /** Engine version of the throw-away installation the recorded root names in the V6 leg. */
    private static final String OTHER_ENGINE_VERSION = "0.0.1-t032";

    /** Profile that only the installation reviewed in the V7 leg has. */
    private static final String REVIEWED_ONLY_PROFILE = "swtbot-v7-reviewed-only";

    /**
     * SWTBot ids of the tree parts rebuilt on a near-live reload (published by
     * {@code iped.rcp.views}, which this bundle does not depend on): evidence
     * tree and category tree.
     */
    private static final List<String> RELOADED_TREE_IDS = List.of("iped.rcp.views.evidence.tree",
            "iped.rcp.views.categories.tree");

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long PROCESSING_TIMEOUT_MS = 15 * 60_000;
    private static final long FINAL_RELOAD_TIMEOUT_MS = 2 * 60_000;
    private static final long NO_ARTIFACT_GRACE_MS = 3_000;
    private static final long CLEANUP_RETRY_MS = 2 * 60_000;

    /**
     * Retry window of the temp-folder deletion once the processing tree is
     * gone: what stays locked then is held by this JVM (the loaded native
     * libraries), apart from brief handles such as an antivirus scan.
     */
    private static final long PINNED_RETRY_MS = 10_000;

    /**
     * Minimum age of a temporary folder of an earlier run before it is swept:
     * well above the length of a run, so the folder of a run still going on in
     * another JVM is never touched.
     */
    private static final Duration SWEEP_MIN_AGE = Duration.ofHours(1);

    /** 1x1 PNG, so the evidence has an image item. */
    private static final String PNG_1X1 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    private final SWTBot bot = MainWindow.bot();

    // ------------------------------------------------------------------
    // FR-012 — cancel leaves no artifact (V2)
    // ------------------------------------------------------------------

    @Test
    public void a_cancelLeavesNoArtifact() throws Exception {
        ProcessingLaunchService launcher = service(ProcessingLaunchService.class);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> casesBefore = sessions.getCasePaths();
        int jobsBefore = launcher.runningJobs().size();
        String previousInstall = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        Path work = Files.createTempDirectory(WORK_PREFIX + "cancel");
        try {
            InstallLookup install = launcher.lookUpInstall();
            if (!install.isFound()) {
                // FR-008/FR-012 need the wizard; it is cancelled, so this install never runs
                System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP,
                        createThrowAwayInstall(work.resolve("install"), null).toString());
                install = launcher.lookUpInstall();
                assertTrue("the throw-away install must be used: " + install, install.isFound());
            }
            Path logDir = install.root().resolve("log");
            boolean logDirExisted = Files.isDirectory(logDir);
            Set<String> logsBefore = listLogs(logDir);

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
            assertTrue("no profile listed although the install has profiles", selectProfile(w, PROFILE));
            next(w); // options: all optional
            next(w); // summary
            String summary = awaitSummary(w);
            assertTrue("the summary must show the command line: " + summary, summary.contains("-o"));
            assertTrue("all pages valid: Finish must be enabled",
                    w.button(label(IDialogConstants.FINISH_LABEL)).isEnabled());
            w.button(label(IDialogConstants.CANCEL_LABEL)).click();
            bot.waitUntil(Conditions.shellCloses(wizard), UI_TIMEOUT_MS);

            // a (wrong) launch would create the output folder within seconds
            assertStaysAbsent(outputParent, NO_ARTIFACT_GRACE_MS);
            assertEquals("the evidence must be untouched", evidenceBefore, listTree(evidence));
            assertEquals("no processing job may be started", jobsBefore, launcher.runningJobs().size());
            assertNull("no near-live offer after a cancel", findShell(Messages.getString("NewCaseWizard.nearLive.title")));
            assertEquals("the open session must be untouched", casesBefore, sessions.getCasePaths());
            assertEquals("no processing log may be written", logsBefore, listLogs(logDir));
            assertEquals(logDirExisted, Files.isDirectory(logDir));
        } finally {
            closeLeftoverDialogs();
            reactivateMainWindow();
            restoreProperty(ProcessingLaunchService.INSTALL_DIR_PROP, previousInstall);
            deleteTree(work, 0);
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

        Path work = Files.createTempDirectory(WORK_PREFIX + "flow");
        sweepEarlierRuns(work);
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
            String summary = awaitSummary(w);
            assertTrue("the summary must show the chosen profile: " + summary, summary.contains("-profile " + PROFILE));
            QuietButton.click(w.button(label(IDialogConstants.FINISH_LABEL)));
            bot.waitUntil(Conditions.shellCloses(wizard), UI_TIMEOUT_MS);

            // FR-011: once processing started, the wizard offers the near-live open
            SWTBotShell offer = waitForShell(Messages.getString("NewCaseWizard.nearLive.title"), UI_TIMEOUT_MS);
            ProcessingJobHandle job = findJob(launcher, output);
            assertNotNull("processing was not started (or ended at once) for " + output, job);

            // what processing was doing at the very moment the session became READY on the new case
            AtomicReference<String> atOpen = new AtomicReference<>();
            Runnable stopWatching = sessions.addSessionListener(open -> {
                if (Boolean.TRUE.equals(open) && isOpenOn(sessions, output)) {
                    atOpen.compareAndSet(null, "processing " + job.state() + ", near-live " + sessions.isInteractive());
                }
            });
            try {
                offer.bot().button(Messages.getString("NewCaseWizard.nearLive.open")).click();
                waitForSessionOn(sessions, output);
            } finally {
                stopWatching.run();
            }
            // FR-011: the case opens while processing runs, in near-live mode. A
            // session opened once processing ended (the offer's fallback for a
            // finished run) is static: this leg must not pass through it. The
            // mode is fixed when the session opens, so the check is race-free.
            assertTrue("the case must open in near-live mode while processing runs (at the open: " + atOpen.get()
                    + "; processing now " + job.state() + ")", sessions.isInteractive());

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
            // FR-029 (U4): the reload that brought the rows also rebuilt the trees
            assertTreesOpenAfterReload();

            // processing completes and the case stays openable normally (FR-011)
            assertEquals(ProcessingJobHandle.State.SUCCEEDED,
                    job.onExit().get(PROCESSING_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            sessions.close();
            sessions.open(List.of(output));
            assertTrue(sessions.isOpen());
            assertFalse("a finished case opens as a regular session", sessions.isInteractive());
            // T150 (inventory BU-04): this case is not the reference case the other
            // UI tests open, so it shows that a case lists its own items when it
            // opens (CaseSwitchTest can only switch to the reference case again)
            awaitInitialListing(main, table, sessions);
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
    // T032 — no usable installation (V6)
    // ------------------------------------------------------------------

    /**
     * Without a usable IPED installation, File ▸ New Case and File ▸ Manage
     * Profiles explain it instead of opening a wizard that could never launch
     * anything or an empty manager, and nothing else happens. Both states are
     * forced, so the leg runs on any desktop: no installation at all, then a
     * recorded installation of another engine version, which the message names
     * with its version. The system properties are restored and nothing is
     * written outside the temp folder.
     */
    @Test
    public void c_withoutUsableInstallationTheCommandsExplainWhy() throws Exception {
        ProcessingLaunchService launcher = service(ProcessingLaunchService.class);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> casesBefore = sessions.getCasePaths();
        int jobsBefore = launcher.runningJobs().size();
        String previousInstall = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        String previousRecord = System.getProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP);
        Path work = Files.createTempDirectory(WORK_PREFIX + "noinstall");
        try {
            // (1) no installation: a missing -Diped.install.dir is authoritative (no
            // osgi.install.area, no ipedRoot.txt fallback, whatever this desktop holds)
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, work.resolve("no-such-install").toString());
            assertFalse("a missing -Diped.install.dir must resolve to no installation",
                    launcher.lookUpInstall().isFound());
            for (String command : List.of("RcpMenu.NewCase", "RcpMenu.ManageProfiles")) {
                noInstallationNotice(command);
            }

            // (2) the only installation found is the recorded one, of another engine version
            Path other = createThrowAwayInstall(work.resolve("other-version"), OTHER_ENGINE_VERSION);
            Path record = Files.write(work.resolve("ipedRoot.txt"), other.toString().getBytes(StandardCharsets.UTF_8));
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP, record.toString());
            InstallLookup lookup = launcher.lookUpInstall();
            assertNotNull("the harness install area holds no iped.jar, so the recorded installation must be checked "
                    + "and rejected: " + lookup, lookup.rejected());
            assertEquals(other, lookup.rejected().root());
            for (String command : List.of("RcpMenu.NewCase", "RcpMenu.ManageProfiles")) {
                String text = noInstallationNotice(command);
                assertTrue("the message must name the installation found: " + text, text.contains(other.toString()));
                assertTrue("the message must name its version: " + text, text.contains(OTHER_ENGINE_VERSION));
            }

            assertEquals("no processing job may be started", jobsBefore, launcher.runningJobs().size());
            assertEquals("the open session must be untouched", casesBefore, sessions.getCasePaths());
        } finally {
            closeLeftoverDialogs();
            restoreProperty(ProcessingLaunchService.INSTALL_DIR_PROP, previousInstall);
            restoreProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP, previousRecord);
            reactivateMainWindow();
            deleteTree(work, 0);
        }
    }

    /**
     * Runs File ▸ {@code commandKey}, which must show the "no IPED
     * installation" message (and neither the wizard nor the profile manager),
     * then dismisses it.
     *
     * @return the text of the message dialog
     */
    private String noInstallationNotice(String commandKey) {
        Shell main = mainShell();
        assertNotNull("main window not found", main);
        new SWTBotShell(main).menu().menu(Messages.getString("RcpMenu.File"), Messages.getString(commandKey)).click();
        SWTBotShell notice = waitForShell(Messages.getString("CaseCreation.noInstall.title"), UI_TIMEOUT_MS);
        String text = describe(notice.widget);
        List<String> forbidden = List.of(Messages.getString("NewCaseWizard.title"),
                Messages.getString("ProfileManager.shell.title"));
        for (String title : forbidden) {
            assertNull(commandKey + ": '" + title + "' may not open without a usable installation", findShell(title));
        }
        notice.bot().button(label(IDialogConstants.OK_LABEL)).click();
        bot.waitUntil(Conditions.shellCloses(notice), UI_TIMEOUT_MS);
        for (String title : forbidden) {
            assertNull(commandKey + ": '" + title + "' opened after the message", findShell(title));
        }
        return text;
    }

    // ------------------------------------------------------------------
    // T032 — Finish launches the reviewed installation (V7)
    // ------------------------------------------------------------------

    /**
     * The wizard works on the installation New Case looked up, even when
     * another processing run records a different one while the wizard is open
     * ({@code ~/.iped/ipedRoot.txt} names the installation of the last run).
     * Both installations are throw-away ones of this engine version, so both
     * would be accepted by a new lookup: only the one looked up first may be
     * listed, shown and launched. The recorded root is read from a temporary
     * file ({@link ProcessingLaunchService#IPED_ROOT_FILE_PROP}); the launched
     * JVM fails on the empty {@code iped.jar} at once, so nothing is processed
     * and nothing is written outside the temp folder.
     */
    @Test
    public void d_finishLaunchesTheInstallationTheWizardShowed() throws Exception {
        ProcessingLaunchService launcher = service(ProcessingLaunchService.class);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> casesBefore = sessions.getCasePaths();
        String previousInstall = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        String previousRecord = System.getProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP);
        Path work = Files.createTempDirectory(WORK_PREFIX + "reviewed");
        ProcessingJobHandle job = null;
        try {
            String version = ProcessingLaunchService.runningEngineVersion();
            Path reviewed = createThrowAwayInstall(work.resolve("reviewed"), version);
            Files.createDirectories(reviewed.resolve("profiles").resolve(REVIEWED_ONLY_PROFILE));
            Path other = createThrowAwayInstall(work.resolve("other"), version);
            Path record = Files.write(work.resolve("ipedRoot.txt"),
                    reviewed.toString().getBytes(StandardCharsets.UTF_8));
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP, record.toString());
            InstallLookup lookup = launcher.lookUpInstall();
            assertEquals("the harness install area holds no iped.jar, so the recorded installation must be found: "
                    + lookup, reviewed, lookup.root());

            Path evidence = createEvidence(work.resolve("evidence"));
            Path outputParent = work.resolve("out");
            Path output = outputParent.resolve("case");
            SWTBotShell wizardShell = openNewCaseWizard();
            NewCaseWizard wizard = wizardOf(wizardShell);
            // another processing run records another installation while the wizard is open
            Files.write(record, other.toString().getBytes(StandardCharsets.UTF_8));
            assertEquals("a new lookup would now find the other installation", other, launcher.lookUpInstall().root());

            SWTBot w = wizardShell.bot();
            fillSources(w, work, evidence);
            next(w);
            fillOutput(w, output);
            next(w);
            SWTBotCombo profiles = w.comboBoxWithId(NewCaseWizard.PROFILE_WIDGET_ID);
            assertTrue("the profile page must list the profiles of the installation looked up: "
                    + Arrays.toString(profiles.items()), Arrays.asList(profiles.items()).contains(REVIEWED_ONLY_PROFILE));
            profiles.setSelection(REVIEWED_ONLY_PROFILE);
            next(w);
            next(w);
            String summary = awaitSummary(w);
            assertTrue("the summary must show the chosen profile: " + summary,
                    summary.contains("-profile " + REVIEWED_ONLY_PROFILE));
            String page = describe(wizardShell.widget);
            assertTrue("the Summary page must name the installation looked up: " + page,
                    page.contains(reviewed.toString()));
            assertFalse("the Summary page names the installation recorded afterwards: " + page,
                    page.contains(other.toString()));
            QuietButton.click(w.button(label(IDialogConstants.FINISH_LABEL)));
            bot.waitUntil(Conditions.shellCloses(wizardShell), UI_TIMEOUT_MS);

            job = wizard.getLaunchedJob();
            assertNotNull("Finish launched nothing", job);
            assertEquals("Finish must launch the installation the wizard showed", reviewed, job.installRoot());
            assertTrue("the job must run the iped.jar of that installation: " + job.commandLine(),
                    job.commandLine().contains(reviewed.resolve("iped.jar").toString()));

            // the near-live offer still comes: decline it, then dismiss the "processing started" note
            SWTBotShell offer = waitForShell(Messages.getString("NewCaseWizard.nearLive.title"), UI_TIMEOUT_MS);
            offer.bot().button(Messages.getString("NewCaseWizard.nearLive.later")).click();
            SWTBotShell started = waitForShell(Messages.getString("NewCaseWizard.started.title"), UI_TIMEOUT_MS);
            started.bot().button(label(IDialogConstants.OK_LABEL)).click();
            bot.waitUntil(Conditions.shellCloses(started), UI_TIMEOUT_MS);

            assertEquals("the empty iped.jar must end the launched JVM at once", ProcessingJobHandle.State.FAILED,
                    job.onExit().get(UI_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            assertFalse("nothing may be processed: unexpected " + outputParent, Files.exists(outputParent));
            assertEquals("the open session must be untouched", casesBefore, sessions.getCasePaths());
        } finally {
            if (job != null && job.isAlive()) {
                List<ProcessHandle> tree = job.processTree();
                launcher.cancel(job);
                awaitExit(tree, UI_TIMEOUT_MS);
            }
            closeLeftoverDialogs();
            restoreProperty(ProcessingLaunchService.INSTALL_DIR_PROP, previousInstall);
            restoreProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP, previousRecord);
            reactivateMainWindow();
            deleteTree(work, PINNED_RETRY_MS);
        }
    }

    // ------------------------------------------------------------------
    // T147 — the processing ends before the case can be opened
    // ------------------------------------------------------------------

    /**
     * T147 (PG-15): the near-live offer is accepted for a run that ends before
     * its case exists, the empty {@code iped.jar} of a throw-away installation,
     * whose JVM fails at once. The wait ends with the "processing ended"
     * dialog, naming the exit code and the processing log; the wait looks the
     * log up off the UI thread ({@code NearLiveWait}, whose headless test
     * checks the thread), and the dialog only shows it. Nothing is processed
     * and the session is untouched.
     */
    @Test
    public void e_acceptingTheOfferForARunThatEndsAtOnceNamesItsLog() throws Exception {
        ProcessingLaunchService launcher = service(ProcessingLaunchService.class);
        ICaseSessionManager sessions = service(ICaseSessionManager.class);
        List<Path> casesBefore = sessions.getCasePaths();
        String previousInstall = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        Path work = Files.createTempDirectory(WORK_PREFIX + "ended");
        ProcessingJobHandle job = null;
        try {
            Path install = createThrowAwayInstall(work.resolve("install"),
                    ProcessingLaunchService.runningEngineVersion());
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, install.toString());
            assertEquals("the throw-away installation must be used", install, launcher.lookUpInstall().root());

            Path evidence = createEvidence(work.resolve("evidence"));
            Path outputParent = work.resolve("out");
            SWTBotShell wizardShell = openNewCaseWizard();
            NewCaseWizard wizard = wizardOf(wizardShell);
            SWTBot w = wizardShell.bot();
            fillSources(w, work, evidence);
            next(w);
            fillOutput(w, outputParent.resolve("case"));
            next(w);
            assertTrue("no profile listed although the install has profiles", selectProfile(w, PROFILE));
            next(w);
            next(w);
            awaitSummary(w);
            QuietButton.click(w.button(label(IDialogConstants.FINISH_LABEL)));
            bot.waitUntil(Conditions.shellCloses(wizardShell), UI_TIMEOUT_MS);
            job = wizard.getLaunchedJob();
            assertNotNull("Finish launched nothing", job);

            SWTBotShell offer = waitForShell(Messages.getString("NewCaseWizard.nearLive.title"), UI_TIMEOUT_MS);
            offer.bot().button(Messages.getString("NewCaseWizard.nearLive.open")).click();
            SWTBotShell ended = waitForShell(Messages.getString("NewCaseWizard.nearLive.unavailable.title"),
                    UI_TIMEOUT_MS);
            String shown = describe(ended.widget);
            assertEquals("the empty iped.jar must end the launched JVM at once", ProcessingJobHandle.State.FAILED,
                    job.onExit().get(UI_TIMEOUT_MS, TimeUnit.MILLISECONDS));
            // a run of this installation that wrote no log: its log folder
            String expected = Messages.getString("NewCaseWizard.nearLive.ended",
                    Integer.toString(job.exitCode().getAsInt()), launcher.processingLog(job).toString());
            assertTrue("the dialog must name the exit code and the processing log (" + expected + "): " + shown,
                    shown.contains(expected));
            ended.bot().button(label(IDialogConstants.OK_LABEL)).click();
            bot.waitUntil(Conditions.shellCloses(ended), UI_TIMEOUT_MS);

            assertFalse("nothing may be processed: unexpected " + outputParent, Files.exists(outputParent));
            assertEquals("the open session must be untouched", casesBefore, sessions.getCasePaths());
        } finally {
            if (job != null && job.isAlive()) {
                List<ProcessHandle> tree = job.processTree();
                launcher.cancel(job);
                awaitExit(tree, UI_TIMEOUT_MS);
            }
            closeLeftoverDialogs();
            restoreProperty(ProcessingLaunchService.INSTALL_DIR_PROP, previousInstall);
            reactivateMainWindow();
            deleteTree(work, PINNED_RETRY_MS);
        }
    }

    /** The wizard shown by {@code wizardShell} (JFace keeps the dialog in its shell's data). */
    private static NewCaseWizard wizardOf(SWTBotShell wizardShell) {
        NewCaseWizard wizard = UIThreadRunnable.syncExec((Result<NewCaseWizard>) () -> {
            if (wizardShell.widget.getData() instanceof WizardDialog dialog
                    && dialog.getCurrentPage().getWizard() instanceof NewCaseWizard found) {
                return found;
            }
            return null;
        });
        assertNotNull("the New Case dialog does not show a NewCaseWizard", wizard);
        return wizard;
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
        QuietButton.click(w.buttonWithId(NewCaseWizard.SOURCE_ADD_WIDGET_ID));
        assertEquals("a missing source must not be listed", 0,
                w.listWithId(NewCaseWizard.SOURCE_LIST_WIDGET_ID).itemCount());
        assertFalse("a missing source must block advancing", w.button(label(IDialogConstants.NEXT_LABEL)).isEnabled());

        path.setText(evidence.toString());
        QuietButton.click(w.buttonWithId(NewCaseWizard.SOURCE_ADD_WIDGET_ID));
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
        QuietButton.click(w.button(label(IDialogConstants.NEXT_LABEL)));
    }

    /**
     * Waits until the Summary page shows the outcome of its validation and
     * returns that text. The page validates in a runnable forked by the wizard
     * container (the checks read the file system), and the event loop the
     * container runs meanwhile also runs SWTBot's own steps: the click on Next
     * can return while the page is still validating, its text empty and the
     * wizard buttons disabled.
     */
    private String awaitSummary(SWTBot w) {
        SWTBotText summary = w.textWithId(NewCaseWizard.SUMMARY_WIDGET_ID);
        bot.waitUntil(condition(() -> !summary.getText().isEmpty(), "the Summary page never showed its validation"),
                UI_TIMEOUT_MS);
        return summary.getText();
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

    /**
     * FR-029 (U4): waits until each tree part rebuilt by the near-live reload
     * shows the reloaded case like a fresh open does, its root expanded over
     * the new children. The session opened on the first, empty commit, where
     * the roots had no children and could not be expanded; a rebuild that
     * carried that state over left the evidence and the categories hidden
     * behind collapsed roots. A tree part that was never shown has no tree yet
     * (e4 creates parts lazily) and loads fresh when first shown: skipped.
     */
    private void assertTreesOpenAfterReload() {
        for (String id : RELOADED_TREE_IDS) {
            Tree tree = findTree(id);
            if (tree != null) {
                bot.waitUntil(condition(() -> rootOpen(tree),
                        id + ": the root of the tree rebuilt by the near-live reload is not expanded over its children ("
                                + describeTree(tree) + ")"),
                        FINAL_RELOAD_TIMEOUT_MS);
            }
        }
    }

    /** The tree with SWTBot id {@code id} in the main window, shown or not; null when its part was never created. */
    private static Tree findTree(String id) {
        return UIThreadRunnable.syncExec((Result<Tree>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (shell.getData("modelElement") instanceof MWindow) {
                    return findTree(shell, id);
                }
            }
            return null;
        });
    }

    private static Tree findTree(Control control, String id) {
        if (control instanceof Tree tree && id.equals(tree.getData(NewCaseWizard.SWTBOT_KEY))) {
            return tree;
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                Tree found = findTree(child, id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** True when the single root item of {@code tree} is expanded over child items with a label. */
    private static boolean rootOpen(Tree tree) {
        return UIThreadRunnable.syncExec((BoolResult) () -> {
            if (tree.isDisposed() || tree.getItemCount() != 1) {
                return false;
            }
            TreeItem root = tree.getItem(0);
            return root.getExpanded() && root.getItemCount() > 0 && !root.getItem(0).getText().isEmpty();
        });
    }

    /** Root label, expansion and child count of {@code tree}, for failure messages. */
    private static String describeTree(Tree tree) {
        return UIThreadRunnable.syncExec((Result<String>) () -> {
            if (tree.isDisposed()) {
                return "disposed";
            }
            if (tree.getItemCount() == 0) {
                return "no root";
            }
            TreeItem root = tree.getItem(0);
            return "root '" + root.getText() + "', expanded " + root.getExpanded() + ", " + root.getItemCount()
                    + " child item(s)";
        });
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
                // snapshot first: once Bootstrap is destroyed, the processing JVM it
                // forked can no longer be reached through it, and it exits a moment later
                List<ProcessHandle> tree = job.processTree();
                launcher.cancel(job);
                problems.addAll(awaitExit(tree, CLEANUP_RETRY_MS));
            }
        }
        // a stopped run ends any pending wait; an open in progress ends by itself
        closeLeftoverDialogs();
        waitUntilSettled(sessions);
        closeLeftoverDialogs();
        if (sessions.getCasePaths().stream().anyMatch(p -> isSame(p, output))) {
            sessions.close();
        }
        // no process of the run is left: what stays locked is held by this JVM (the case's
        // Sleuthkit native libraries it loaded), so a long retry would only wait in vain
        deleteTree(work, PINNED_RETRY_MS);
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

    /**
     * Waits until every process of {@code tree} has exited, killing the ones
     * still alive once {@code timeoutMillis} is over.
     *
     * @return the processes that could not be stopped
     */
    private static List<String> awaitExit(List<ProcessHandle> tree, long timeoutMillis) {
        List<String> problems = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        for (ProcessHandle process : tree) {
            try {
                process.onExit().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (Exception e) {
                process.destroyForcibly();
                try {
                    process.onExit().get(UI_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                } catch (Exception stillAlive) {
                    problems.add("processing process " + process.pid() + " still running");
                }
            }
        }
        return problems;
    }

    /**
     * Removes the temporary folders earlier runs of this class left next to
     * {@code current} (the native libraries a JVM loaded from its temporary
     * case are released once that JVM exits). Only folders untouched for
     * {@link #SWEEP_MIN_AGE} are swept, so a run going on in another JVM keeps
     * its files.
     */
    private static void sweepEarlierRuns(Path current) {
        Path temp = current.getParent();
        if (temp == null) {
            return;
        }
        Instant cutoff = Instant.now().minus(SWEEP_MIN_AGE);
        try (Stream<Path> entries = Files.list(temp)) {
            for (Path dir : entries.filter(p -> !p.equals(current))
                    .filter(p -> String.valueOf(p.getFileName()).startsWith(WORK_PREFIX)).toList()) {
                FileTime modified = Files.getLastModifiedTime(dir);
                if (Files.isDirectory(dir) && modified.toInstant().isBefore(cutoff)) {
                    deleteTree(dir, 0);
                }
            }
        } catch (IOException | RuntimeException e) {
            // best effort: a folder still locked is swept by a later run
        }
    }

    private static void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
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

    /**
     * A throw-away IPED installation in the temp folder: an empty
     * {@code iped.jar} and empty {@value #PROFILE} and {@code forensic}
     * profiles, plus {@code lib/iped-engine-<engineVersion>.jar} when a version
     * is given. Never launched.
     */
    private static Path createThrowAwayInstall(Path root, String engineVersion) throws IOException {
        Files.createDirectories(root.resolve("profiles").resolve(PROFILE));
        Files.createDirectories(root.resolve("profiles").resolve("forensic"));
        Files.createFile(root.resolve("iped.jar"));
        if (engineVersion != null) {
            Files.createFile(Files.createDirectories(root.resolve("lib")).resolve("iped-engine-" + engineVersion + ".jar"));
        }
        return root;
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

    /**
     * Task T150: waits until the open case lists, with no search, as many
     * items as the legacy UI lists when it loads a case ({@code UICaseDataLoader}:
     * a {@code MatchAllDocsQuery} through {@code CaseSearcherFilter}, no UI
     * filter active yet), in a result set of this session (the search service
     * hides the result sets of other sessions), and until the results table
     * and the status line show that total.
     */
    private void awaitInitialListing(SWTBot main, SWTBotTable table, ICaseSessionManager sessions)
            throws IOException {
        SearchService search = service(SearchService.class);
        CaseSession session = sessions.getSession();
        assertNotNull("no case session is open", session);
        long total = new IPEDSearcher(session.getSource(), new MatchAllDocsQuery()).multiSearch().getLength();
        assertTrue("the processed case must have items", total > 0);
        String count = TriageFlowTest.countText(total);
        SWTBotLabel status = main.labelWithId(TriageFlowTest.STATUS_COUNT_ID);
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                ResultSet current = search.getCurrent();
                return current != null && "".equals(current.queryText()) && current.size() == total
                        && table.rowCount() == total && count.equals(status.getText());
            }

            @Override
            public String getFailureMessage() {
                ResultSet current = search.getCurrent();
                String active = current == null ? "none"
                        : "'" + current.queryText() + "' with " + current.size() + " items";
                return "the case did not list its " + total + " items when it opened: active result " + active
                        + ", table rows " + table.rowCount() + ", status line '" + status.getText()
                        + "' (expected '" + count + "')";
            }
        }, UI_TIMEOUT_MS);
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

    /** Task T145: the toolkit probe ({@link ToolkitProbe}) after the tests of this class; a leak fails the class that caused it. */
    @AfterClass
    public static void toolkitProbe() {
        ToolkitProbe.assertToolkitFree();
    }
}
