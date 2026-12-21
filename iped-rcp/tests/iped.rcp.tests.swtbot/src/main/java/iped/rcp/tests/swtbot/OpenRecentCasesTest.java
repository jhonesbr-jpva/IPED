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
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.results.VoidResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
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

import iped.rcp.casecreation.RecentCases;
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
 * the same {@code CaseOpener} machinery, error dialogs included.
 *
 * <ul>
 * <li>an empty list shows a disabled placeholder; "Clear Recent Cases" empties
 * a populated list, and stays offered when every entry is hidden because its
 * path is missing;</li>
 * <li>a missing path is not listed; an entry whose folder disappears between
 * the menu opening and the click reports "unavailable" and is kept;</li>
 * <li>a stale entry (an existing folder that holds no case) explains why in
 * the UI language and asks whether to remove it: Keep leaves it listed, Remove
 * drops it and leaves valid entries;</li>
 * <li>none of these failed picks closes or changes the open session (the
 * reference case, with {@code -Dcase.dir}): the path is checked before the
 * open case is closed;</li>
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

    private final SWTBot bot = MainWindow.bot();

    /** State and case folders of the session: a failed pick must leave both as they were. */
    private record SessionView(SessionState state, List<Path> cases) {

        static SessionView of(ICaseSessionManager sessions) {
            return new SessionView(sessions.getState(), sessions.getCasePaths());
        }
    }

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
        Throwable failure = null;
        try {
            if (savedStoreFile == null) {
                System.clearProperty(RecentCasesStore.FILE_PROP);
            } else {
                System.setProperty(RecentCasesStore.FILE_PROP, savedStoreFile);
            }
            deleteTree(storeDir);
            deleteTree(staleDir);
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            // task T145: the toolkit probe, after the clean-up
            ToolkitProbe.assertToolkitFree(failure);
        }
    }

    /** The other UI tests of this workbench expect the reference case open. */
    @After
    public void leaveReferenceCaseOpen() throws Exception {
        // closing the not-a-case question this way keeps the entry (no removal)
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

    /** Entries on an unplugged drive are hidden but stored: Clear must still reach them. */
    @Test
    public void clearStaysOfferedWhenEveryEntryIsHidden() {
        RecentCasesStore store = RecentCasesStore.createDefault();
        store.clear();
        Path offline = storeDir.resolve("unplugged-drive").resolve("case"); // never created
        store.record(offline, false);

        SWTBotMenu placeholder = waitForItem(Messages.getString("RcpMenu.RecentCases.NoneAvailable"));
        assertFalse("the placeholder must be disabled", placeholder.isEnabled());
        placeholder.hide();
        assertFalse("a missing path must not be listed", isListed(offline, false));
        assertTrue("a hidden entry stays stored", isStored(store, offline));

        recentCasesMenu().menu(Messages.getString("RcpMenu.RecentCases.Clear")).click();
        waitFor("Clear Recent Cases must also drop hidden entries", () -> store.load().isEmpty(), UI_TIMEOUT_MS);

        SWTBotMenu empty = waitForItem(Messages.getString("RcpMenu.RecentCases.Empty"));
        assertFalse(empty.isEnabled());
        empty.hide();
    }

    /**
     * The folder of an entry disappears after the menu listed it (drive
     * unplugged meanwhile): "unavailable", entry kept, open session unchanged.
     */
    @Test
    public void entryGoneWhenPickedIsReportedUnavailableAndKept() throws Exception {
        ICaseSessionManager sessions = sessionManager();
        assertNotNull("ICaseSessionManager must be registered by iped.rcp.core", sessions);
        RecentCasesStore store = RecentCasesStore.createDefault();
        store.clear();
        Path neverThere = storeDir.resolve("offline-share").resolve("case"); // never created
        Path vanishing = RecentCasesStore.normalize(Files.createTempDirectory("iped-t023-vanishing"));
        try {
            store.record(neverThere, false);
            store.record(vanishing, false);
            SessionView before = SessionView.of(sessions);

            entryItem(vanishing, false); // listed while its folder exists
            assertFalse("a path that does not exist must not be listed", isListed(neverThere, false));
            // isListed closed the submenu: hold a fresh item, then lose its folder
            SWTBotMenu item = entryItem(vanishing, false);
            deleteTree(vanishing);
            assertFalse(Files.exists(vanishing));
            item.click();

            SWTBotShell error = waitForShell(Messages.getString("OpenCase.error.title"));
            String text = dialogText(error);
            assertTrue("localized 'unavailable' message expected: " + text,
                    text.contains(Messages.getString("OpenCase.recent.unavailable", (Object) vanishing.toString())));
            assertEquals("a missing path must not touch the open session", before, SessionView.of(sessions));
            error.close();
            awaitHandlerAndWrites(error);

            assertTrue("an unavailable entry must be kept", isStored(store, vanishing));
            assertTrue("the hidden entry must be kept", isStored(store, neverThere));
            assertFalse("a missing entry is no longer listed", isListed(vanishing, false));
            assertEquals("a missing path must not touch the open session", before, SessionView.of(sessions));
        } finally {
            deleteTree(vanishing);
        }
    }

    /**
     * A stale entry explains why and asks; it is dropped only on request, and
     * the open session is never touched (the path is checked before the open
     * case is closed).
     */
    @Test
    public void staleEntryKeepsTheOpenCaseAndIsRemovedOnlyOnRequest() throws Exception {
        Path caseDir = referenceCase();
        ICaseSessionManager sessions = sessionManager();
        assertNotNull("ICaseSessionManager must be registered by iped.rcp.core", sessions);
        RecentCasesStore store = RecentCasesStore.createDefault();
        store.clear();
        if (caseDir != null) {
            store.record(caseDir, false);
        }
        store.record(staleDir, false);
        SessionView before = SessionView.of(sessions);
        String question = Messages.getString("OpenCase.recent.notACase", (Object) staleDir.toString());

        // 1. Keep: an unmounted drive leaves an empty mount folder that looks the same
        entryItem(staleDir, false).click();
        SWTBotShell dialog = waitForShell(Messages.getString("OpenCase.error.title"));
        String text = dialogText(dialog);
        assertTrue("localized not-a-case question expected: " + text, text.contains(question));
        assertEquals("a path that holds no case must not close the open case", before, SessionView.of(sessions));
        dialog.bot().button(Messages.getString("OpenCase.recent.keep")).click();
        awaitHandlerAndWrites(dialog);
        assertTrue("Keep must leave the entry stored", isStored(store, staleDir));

        // 2. Remove: dropped from the store and the menu, valid entries stay
        entryItem(staleDir, false).click();
        dialog = waitForShell(Messages.getString("OpenCase.error.title"));
        dialog.bot().button(Messages.getString("OpenCase.recent.remove")).click();
        awaitHandlerAndWrites(dialog);
        assertFalse("Remove must drop the stale entry", isStored(store, staleDir));
        assertFalse("the menu must no longer list the stale entry", isListed(staleDir, false));
        if (caseDir != null) {
            assertTrue("the valid entry must survive the stale one", isStored(store, caseDir));
        }
        assertEquals("a path that holds no case must not close the open case", before, SessionView.of(sessions));
    }

    @Test
    public void referenceCaseReopensFromRecentCases() throws Exception {
        Path caseDir = referenceCase();
        assumeTrue("set -Dcase.dir=<reference case> to run the reopen leg", caseDir != null);
        ICaseSessionManager sessions = sessionManager();
        assertNotNull("ICaseSessionManager must be registered by iped.rcp.core", sessions);
        RecentCasesStore store = RecentCasesStore.createDefault();
        store.clear();
        store.record(staleDir, false);
        store.record(caseDir, false); // newest: on top of the stale one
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

    /** The item labelled exactly {@code label}, reopening the submenu until it shows up. */
    private SWTBotMenu waitForItem(String label) {
        waitFor("Recent Cases must show '" + label + "'", () -> recentCasesMenu().menuItems().contains(label),
                UI_TIMEOUT_MS);
        return recentCasesMenu().menu(label);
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

    /** The title and every label of a dialog (a MessageDialog shows its message in a Label). */
    private static String dialogText(SWTBotShell shell) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            StringBuilder texts = new StringBuilder(shell.widget.getText());
            collectLabels(shell.widget, texts);
            return texts.toString();
        });
    }

    private static void collectLabels(Control control, StringBuilder texts) {
        if (control instanceof Label label) {
            texts.append('\n').append(label.getText());
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collectLabels(child, texts);
            }
        }
    }

    /**
     * Waits until {@code dialog} is closed, the menu handler that opened it has
     * returned, and the Recent Cases updates it queued are written. The handler
     * finishes on the UI thread right after the modal dialog returns, without
     * dispatching events, so a runnable queued once the dialog is gone runs
     * after it.
     */
    private void awaitHandlerAndWrites(SWTBotShell dialog) {
        bot.waitUntil(Conditions.shellCloses(dialog), UI_TIMEOUT_MS);
        UIThreadRunnable.syncExec((VoidResult) () -> {
            // nothing: runs once the handler has returned
        });
        assertTrue("Recent Cases updates still pending", RecentCases.awaitPendingWrites(UI_TIMEOUT_MS));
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

    private static boolean isStored(RecentCasesStore store, Path path) {
        return store.load().stream().anyMatch(entry -> sameCase(entry.path(), path));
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
