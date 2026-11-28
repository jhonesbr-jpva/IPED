package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotMenu;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;

import iped.rcp.casecreation.RecentCasesMenu;
import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.RecentCase;
import iped.rcp.core.processing.RecentCasesStore;
import iped.rcp.core.session.ICaseSessionManager;
import iped.rcp.core.session.SessionState;

/**
 * SWTBot flow of File ▸ Recent Cases (feature 005, US2, task T023, quickstart
 * V3). Open Case uses a native {@code DirectoryDialog}, which SWTBot cannot
 * drive, so the open path is exercised through Recent Cases. That path runs
 * the same {@code CaseOpener} machinery, error dialog included.
 *
 * <ul>
 * <li>an empty list shows a disabled placeholder; "Clear Recent Cases" empties
 * a populated list;</li>
 * <li>a stale entry (an existing folder that holds no case) shows the Open
 * Case error dialog and is dropped from the list, leaving valid entries;</li>
 * <li>the reference case reopens from its entry and stays on top of the list
 * (needs {@code -Dcase.dir}, forwarded as {@value #CASE_DIR_PROP};
 * assumption-skipped when blank).</li>
 * </ul>
 *
 * <p>
 * Isolation: while this class runs, the store is redirected
 * ({@link RecentCasesStore#FILE_PROP}) to a temporary file; the app resolves
 * the location on every operation, so the running product follows. Labels
 * come from {@link Messages} and {@link RecentCasesMenu#displayText}, so the
 * lookups work in any desktop locale. With a reference case, the case is
 * opened again in {@link #leaveReferenceCaseOpen()} if a leg left it closed,
 * because the other UI tests of the same workbench need it.
 */
public class OpenRecentCasesTest {

    /** Reference case path forwarded by the harness (pom: {@code -Dcase.dir}). */
    public static final String CASE_DIR_PROP = "iped.rcp.test.case.dir";

    private static final long UI_TIMEOUT_MS = 30_000;
    private static final long OPEN_TIMEOUT_MS = 300_000;

    private static String savedStoreFile;
    private static Path storeDir;
    private static Path staleDir;

    private final SWTBot bot = new SWTBot();

    @BeforeClass
    public static void isolateStore() throws IOException {
        savedStoreFile = System.getProperty(RecentCasesStore.FILE_PROP);
        storeDir = Files.createTempDirectory("iped-t023-store");
        System.setProperty(RecentCasesStore.FILE_PROP, storeDir.resolve(RecentCasesStore.FILE_NAME).toString());
        // exists, but holds no case: the shape of a stale Recent Cases entry
        staleDir = RecentCasesStore.normalize(Files.createTempDirectory("iped-t023-stale"));
    }

    @AfterClass
    public static void restoreStore() {
        if (savedStoreFile == null) {
            System.clearProperty(RecentCasesStore.FILE_PROP);
        } else {
            System.setProperty(RecentCasesStore.FILE_PROP, savedStoreFile);
        }
        deleteTree(storeDir);
        deleteTree(staleDir);
    }

    /** The other UI tests of this workbench expect the reference case open. */
    @After
    public void leaveReferenceCaseOpen() throws Exception {
        closeShellIfOpen(Messages.getString("OpenCase.error.title"));
        Path caseDir = referenceCase();
        ICaseSessionManager sessions = sessionManager();
        if (caseDir == null || sessions == null) {
            return;
        }
        waitFor("session left OPENING/CLOSING", () -> sessions.getState() == SessionState.READY
                || sessions.getState() == SessionState.CLOSED, OPEN_TIMEOUT_MS);
        if (isOpenOn(sessions, caseDir)) {
            return;
        }
        if (sessions.getState() == SessionState.READY) {
            sessions.close();
        }
        // test thread, never the UI thread: open() blocks on the index load
        sessions.open(List.of(caseDir));
    }

    @Test
    public void emptyListShowsADisabledPlaceholderAndClearEmptiesTheList() {
        RecentCasesStore store = RecentCasesStore.createDefault();
        store.clear();

        SWTBotMenu placeholder = recentCasesMenu().menu(Messages.getString("RcpMenu.RecentCases.Empty"));
        assertFalse("the empty-state item must be disabled", placeholder.isEnabled());
        placeholder.hide();

        store.record(staleDir, false); // listed: an entry is only validated when opened
        assertTrue("an existing entry must be listed and enabled", entryItem(staleDir, false).isEnabled());

        recentCasesMenu().menu(Messages.getString("RcpMenu.RecentCases.Clear")).click();
        waitFor("Clear Recent Cases must empty the store", () -> store.load().isEmpty(), UI_TIMEOUT_MS);

        SWTBotMenu cleared = recentCasesMenu().menu(Messages.getString("RcpMenu.RecentCases.Empty"));
        assertFalse(cleared.isEnabled());
        cleared.hide();
    }

    @Test
    public void staleEntryIsDroppedAndTheReferenceCaseReopensFromRecentCases() throws Exception {
        Path caseDir = referenceCase();
        RecentCasesStore store = RecentCasesStore.createDefault();
        store.clear();
        store.record(staleDir, false);
        if (caseDir != null) {
            store.record(caseDir, false); // newest: on top of the stale one
        }

        // 1. stale entry: same error dialog as Open Case, then dropped
        entryItem(staleDir, false).click();
        SWTBotShell error = waitForShell(Messages.getString("OpenCase.error.title"));
        error.close();
        waitFor("the stale entry must be removed from Recent Cases",
                () -> store.load().stream().noneMatch(entry -> sameCase(entry.path(), staleDir)), UI_TIMEOUT_MS);
        assertFalse("the menu must no longer list the stale entry", isListed(staleDir, false));

        // 2. valid entry: reopens the reference case
        assumeTrue("set -Dcase.dir=<reference case> to run the reopen leg", caseDir != null);
        assertTrue("the valid entry must survive the stale one",
                store.load().stream().anyMatch(entry -> sameCase(entry.path(), caseDir)));
        ICaseSessionManager sessions = sessionManager();
        assertNotNull("ICaseSessionManager must be registered by iped.rcp.core", sessions);
        Instant seededAt = lastOpened(store, caseDir);

        entryItem(caseDir, false).click();
        waitFor("the reference case must reopen from Recent Cases", () -> isOpenOn(sessions, caseDir),
                OPEN_TIMEOUT_MS);
        // recorded by CaseOpener right after the session reaches READY
        waitFor("the reopen must be recorded in Recent Cases", () -> {
            Instant now = lastOpened(store, caseDir);
            return now != null && now.isAfter(seededAt);
        }, UI_TIMEOUT_MS);

        List<RecentCase> entries = store.load();
        assertTrue("the reopened case must be the most recent entry", sameCase(entries.get(0).path(), caseDir));
        assertEquals("one entry per case", 1,
                entries.stream().filter(entry -> sameCase(entry.path(), caseDir)).count());
    }

    // ------------------------------------------------------------------
    // menu helpers
    // ------------------------------------------------------------------

    /** File ▸ Recent Cases, opened (its items generated) on the main window. */
    private SWTBotMenu recentCasesMenu() {
        return mainWindow().menu().menu(Messages.getString("RcpMenu.File"), Messages.getString("RcpMenu.RecentCases"));
    }

    /**
     * The item of {@code path}, reopening the submenu until it is listed. SWTBot
     * strips mnemonics, so the match is on the text after the position number.
     */
    private SWTBotMenu entryItem(Path path, boolean multicase) {
        String wanted = RecentCasesMenu.displayText(path, multicase).replace("&", "");
        String[] label = new String[1];
        waitFor("Recent Cases must list " + path, () -> {
            label[0] = findLabel(recentCasesMenu().menuItems(), wanted);
            return label[0] != null;
        }, UI_TIMEOUT_MS);
        return recentCasesMenu().menu(label[0]);
    }

    private boolean isListed(Path path, boolean multicase) {
        String wanted = RecentCasesMenu.displayText(path, multicase).replace("&", "");
        SWTBotMenu menu = recentCasesMenu();
        boolean listed = findLabel(menu.menuItems(), wanted) != null;
        menu.hide();
        return listed;
    }

    private static String findLabel(List<String> labels, String wanted) {
        return labels.stream().filter(label -> label.endsWith(wanted)).findFirst().orElse(null);
    }

    /** The workbench window (the e4 renderer stores its MWindow on the shell). */
    private static SWTBotShell mainWindow() {
        Shell shell = UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell candidate : Display.getDefault().getShells()) {
                if (candidate.getData("modelElement") instanceof MWindow) {
                    return candidate;
                }
            }
            return null;
        });
        assertNotNull("main workbench window not found", shell);
        return new SWTBotShell(shell);
    }

    private SWTBotShell waitForShell(String title) {
        SWTBotShell[] found = new SWTBotShell[1];
        waitFor("dialog '" + title + "' must open", () -> {
            for (SWTBotShell shell : bot.shells()) {
                if (title.equals(shell.getText()) && shell.isOpen()) {
                    found[0] = shell;
                    return true;
                }
            }
            return false;
        }, OPEN_TIMEOUT_MS);
        return found[0];
    }

    private void closeShellIfOpen(String title) {
        for (SWTBotShell shell : bot.shells()) {
            try {
                if (title.equals(shell.getText()) && shell.isOpen()) {
                    shell.close();
                }
            } catch (RuntimeException e) {
                // disposed while scanning: nothing left to close
            }
        }
    }

    private void waitFor(String failure, BooleanSupplier condition, long timeoutMs) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return condition.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failure;
            }
        }, timeoutMs);
    }

    // ------------------------------------------------------------------
    // session / store helpers
    // ------------------------------------------------------------------

    private static Path referenceCase() {
        String value = System.getProperty(CASE_DIR_PROP);
        return value == null || value.isBlank() ? null : RecentCasesStore.normalize(Path.of(value.trim()));
    }

    private static boolean isOpenOn(ICaseSessionManager sessions, Path caseDir) {
        return sessions.isOpen() && sessions.getCasePaths().stream().anyMatch(path -> sameCase(path, caseDir));
    }

    private static boolean sameCase(Path a, Path b) {
        return RecentCasesStore.key(a).equals(RecentCasesStore.key(b));
    }

    private static Instant lastOpened(RecentCasesStore store, Path caseDir) {
        return store.load().stream().filter(entry -> sameCase(entry.path(), caseDir)).map(RecentCase::lastOpened)
                .findFirst().orElse(null);
    }

    private static ICaseSessionManager sessionManager() {
        BundleContext context = FrameworkUtil.getBundle(OpenRecentCasesTest.class).getBundleContext();
        ServiceReference<ICaseSessionManager> ref = context.getServiceReference(ICaseSessionManager.class);
        return ref != null ? context.getService(ref) : null;
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // best effort: a leftover temp folder is harmless
                }
            });
        } catch (IOException e) {
            // best effort
        }
    }
}
