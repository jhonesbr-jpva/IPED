package iped.rcp.tests.swtbot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.e4.ui.model.application.ui.basic.MWindow;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.window.Window;
import org.eclipse.jface.wizard.IWizardPage;
import org.eclipse.jface.wizard.WizardDialog;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swtbot.swt.finder.SWTBot;
import org.eclipse.swtbot.swt.finder.finders.UIThreadRunnable;
import org.eclipse.swtbot.swt.finder.matchers.WidgetMatcherFactory;
import org.eclipse.swtbot.swt.finder.results.BoolResult;
import org.eclipse.swtbot.swt.finder.results.Result;
import org.eclipse.swtbot.swt.finder.results.StringResult;
import org.eclipse.swtbot.swt.finder.waits.Conditions;
import org.eclipse.swtbot.swt.finder.waits.DefaultCondition;
import org.eclipse.swtbot.swt.finder.waits.WaitForObjectCondition;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotButton;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCheckBox;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotCombo;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotShell;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotTable;
import org.eclipse.swtbot.swt.finder.widgets.SWTBotText;
import org.eclipse.swtbot.swt.finder.widgets.TimeoutException;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import iped.rcp.core.i18n.Messages;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.profiles.ProfileDescriptor;

/**
 * SWTBot flow of the profile manager and editor (feature 005, US3, task T031,
 * SC-005, quickstart V4), driven through the real menus and JFace dialogs of
 * the e4 product:
 *
 * <ol>
 * <li><b>File ▸ Manage Profiles</b>, then <b>Clone…</b> on a built-in profile
 * creates a user profile based on it (FR-014/FR-015); the clone starts as a
 * byte-for-byte copy of the built-in's override files and an invalid name is
 * rejected first (FR-019);</li>
 * <li>the user profile is cloned again; its own (now taken) name is rejected
 * first (FR-019);</li>
 * <li>the second clone is edited — one {@code IPEDConfig.txt} boolean toggled
 * — and saved in place: the profile folder must hold only overrides (the
 * source's non-default keys plus the edited one), never the whole base config
 * (lean profiles, contracts/profile-editor.contract.md);</li>
 * <li>editing a built-in profile offers only <b>Save As…</b>: the built-in's
 * name is rejected, the edits land in a new user profile that keeps every file
 * of the built-in, including the list files the editor does not show (such as
 * {@code conf/CategoriesToExpand.txt}) byte for byte (FR-015), and every
 * built-in profile stays byte-for-byte unchanged (FR-018);</li>
 * <li><b>File ▸ New Case</b>: the wizard's profile combo lists the new
 * profiles and accepts one (FR-017, SC-005); the page's <b>Manage
 * Profiles…</b> shortcut creates one more profile, which the combo lists on
 * return while keeping the current choice (FR-014/FR-017); the wizard is then
 * canceled.</li>
 * </ol>
 *
 * <p>
 * {@link #readOnlyProfilesFolderIsBrowseOnly()} (T032) points the UI at a
 * throw-away install in the temp folder whose {@code profiles/} folder rejects
 * new files: the manager must warn and disable New/Clone/Delete, the editor
 * must open without Save, and the wizard must still list the profiles. The
 * real release is never made read-only.
 *
 * <p>
 * <b>Opt-in</b>: user profiles are written to {@code <install>/profiles/<name>/}
 * (research R3), so the test needs a real processing release and is skipped
 * unless {@code -Diped.install.dir=<release>} is set (forwarded by the pom).
 * The release is resolved exactly like the File-menu handlers do
 * ({@link ProcessingLaunchService#profilesDir()}). Every profile it creates is
 * named {@value #NAME_PREFIX}… and deleted afterwards, even on failure; the
 * built-in profiles are only read.
 *
 * <p>
 * Widgets are looked up by labels resolved through {@link Messages} (or JFace's
 * own {@link IDialogConstants} labels), so the test is locale-independent. The
 * wizard's first page only adds sources through native file dialogs, which
 * SWTBot cannot drive, so the test jumps straight to the profile page through
 * the public {@link WizardDialog#showPage(IWizardPage)} API.
 */
public class ManageProfilesTest {

    /** Name prefix of every profile this test creates; nothing else is ever deleted. */
    private static final String NAME_PREFIX = "swtbot-t031-";

    /**
     * Built-in profile used as clone source and Save-As template: it overrides
     * {@code IPEDConfig.txt} keys, {@code conf/} key=value files and
     * {@code .xml} files, so every kind of override is exercised.
     */
    private static final String BUILT_IN = "forensic";

    private static final String ROOT_CONFIG = "IPEDConfig.txt";

    /** Page name of the New Case wizard's profile page ({@code ProfilePage}). */
    private static final String PROFILE_PAGE = "profile";

    private static final long UI_TIMEOUT_MS = 30_000;

    /** Profiles this test asked the UI to create, recorded before the UI creates them. */
    private static final Set<String> CREATED = new LinkedHashSet<>();

    private static Path installDir;
    private static Path profilesDir;
    private static String runPrefix;

    private final SWTBot bot = MainWindow.bot();

    @BeforeClass
    public static void requireProcessingRelease() {
        String install = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        assumeTrue("set -D" + ProcessingLaunchService.INSTALL_DIR_PROP
                + "=<processing release> to run the profile manager flow", install != null && !install.isBlank());
        Path dir = new ProcessingLaunchService().profilesDir();
        assumeTrue("no profiles/ folder in the processing release " + install, dir != null && Files.isDirectory(dir));
        profilesDir = dir.toAbsolutePath().normalize();
        installDir = profilesDir.getParent();
        assumeTrue("the release has no base " + ROOT_CONFIG, Files.isRegularFile(installDir.resolve(ROOT_CONFIG)));
        assumeTrue("the release has no built-in profile " + BUILT_IN,
                Files.isRegularFile(profilesDir.resolve(BUILT_IN).resolve(ROOT_CONFIG)));

        deleteTestProfiles(); // leftovers of an aborted earlier run (NAME_PREFIX folders only)
        runPrefix = NAME_PREFIX + Long.toString(System.currentTimeMillis(), Character.MAX_RADIX) + "-";
    }

    @After
    public void closeDialogsAndDeleteProfiles() {
        try {
            closeOpenDialogs();
        } finally {
            deleteTestProfiles();
        }
    }

    @AfterClass
    public static void leaveNoProfileBehind() {
        Throwable failure = null;
        try {
            if (profilesDir == null) {
                return; // skipped before the release was resolved
            }
            deleteTestProfiles();
            List<String> left = listProfileNames().stream().filter(ManageProfilesTest::isTestProfile).toList();
            assertTrue("test profiles left in " + profilesDir + ": " + left, left.isEmpty());
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            // task T145: the toolkit probe, after the clean-up
            ToolkitProbe.assertToolkitFree(failure);
        }
    }

    @Test
    public void createCloneEditSaveAsAndPickInWizard() throws IOException {
        String base = runPrefix + "base";
        String clone = runPrefix + "clone";
        String saveAs = runPrefix + "saveas";
        String fromWizard = runPrefix + "wizard";

        Map<String, byte[]> builtInsBefore = snapshotBuiltIns();
        Map<String, byte[]> builtInFiles = snapshot(profilesDir.resolve(BUILT_IN));
        assertFalse(BUILT_IN + " must hold a list file (such as conf/CategoriesToExpand.txt) for the copy checks: "
                + builtInFiles.keySet(), listFiles(builtInFiles).isEmpty());
        Map<String, String> defaults = readKeyValues(installDir.resolve(ROOT_CONFIG));
        Map<String, String> builtInRoot = readKeyValues(profilesDir.resolve(BUILT_IN).resolve(ROOT_CONFIG));
        String option = pickOptionToToggle(defaults, builtInRoot);
        boolean defaultValue = Boolean.parseBoolean(defaults.get(option));
        boolean editedValue = !defaultValue;
        Map<String, String> expectedRoot = expectedRootOverrides(defaults, builtInRoot, option, editedValue);

        SWTBotShell manager = openFromFileMenu("RcpMenu.ManageProfiles", label("ProfileManager.shell.title"));
        SWTBotTable table = manager.bot().table();
        SWTBotButton editButton = manager.bot().button(label("ProfileManager.button.edit"));
        SWTBotButton cloneButton = manager.bot().button(label("ProfileManager.button.clone"));
        SWTBotButton deleteButton = manager.bot().button(label("ProfileManager.button.delete"));

        // (1) a user profile based on a built-in one: Clone... on the built-in
        selectProfile(table, BUILT_IN);
        waitUntil("selecting " + BUILT_IN + " must enable Edit and Clone",
                () -> editButton.isEnabled() && cloneButton.isEnabled());
        assertFalse("built-in profiles must not be deletable (FR-018)", deleteButton.isEnabled());
        cloneButton.click();
        enterProfileName(waitForShell(label("ProfileManager.clone.title")), "invalid name!",
                "ProfileManager.error.invalidName", base);
        assertListedAsUserProfile(table, base);
        assertSameFiles("a clone of a built-in must start as a copy of its overrides", builtInFiles,
                snapshot(profilesDir.resolve(base)));

        // (2) clone the user profile; the colliding name is rejected first (FR-019)
        selectProfile(table, base);
        waitUntil("user profiles must be deletable", deleteButton::isEnabled);
        cloneButton.click();
        enterProfileName(waitForShell(label("ProfileManager.clone.title")), base, "ProfileManager.error.exists", clone);
        assertListedAsUserProfile(table, clone);
        Map<String, byte[]> baseFiles = snapshot(profilesDir.resolve(base));
        assertSameFiles("a clone must start as a copy of its source profile", baseFiles,
                snapshot(profilesDir.resolve(clone)));

        // (3) edit the clone: change one option and save it in place
        selectProfile(table, clone);
        editButton.click();
        // (Object) forces the formatting overload, not getString(bundle, key)
        SWTBotShell editor = waitForShell(Messages.getString("ProfileEditor.shell.title", (Object) clone));
        setRootOption(editor, option, defaultValue, editedValue);
        editor.bot().button(label("ProfileEditor.button.save")).click();
        waitUntilClosed(editor);
        assertLeanProfile(clone, baseFiles, expectedRoot);
        assertSameFiles("editing a clone must not touch its source profile", baseFiles,
                snapshot(profilesDir.resolve(base)));

        // (4) a built-in is a read-only template: its edits go to "Save As..." (FR-018)
        selectProfile(table, BUILT_IN);
        editButton.click();
        SWTBotShell builtInEditor = waitForShell(
                Messages.getString("ProfileEditor.shell.title.builtin", (Object) BUILT_IN));
        setRootOption(builtInEditor, option, defaultValue, editedValue);
        builtInEditor.bot().button(label("ProfileEditor.button.saveAs")).click();
        enterProfileName(waitForShell(label("ProfileEditor.saveAs.title")), BUILT_IN, "ProfileManager.error.exists",
                saveAs);
        waitUntilClosed(builtInEditor);
        assertListedAsUserProfile(table, saveAs);
        assertSameFiles("built-in profiles must stay byte-for-byte unchanged (FR-018)", builtInsBefore,
                snapshotBuiltIns());
        // the Save-As copy is a clone of the built-in plus the edits: no list file may fall back to the root one
        assertLeanProfile(saveAs, builtInFiles, expectedRoot);

        manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
        waitUntilClosed(manager);

        // (5) the New Case wizard lists the new profiles (FR-017, SC-005)
        SWTBotShell wizard = openFromFileMenu("RcpMenu.NewCase", label("NewCaseWizard.title"));
        showWizardPage(wizard, PROFILE_PAGE);
        SWTBotCombo combo = wizard.bot().comboBoxWithLabel(label("NewCaseWizard.profile.label"));
        List<String> listed = Arrays.asList(combo.items());
        for (String name : List.of(base, clone, saveAs)) {
            assertTrue("the wizard must list profile " + name + ": " + listed, listed.contains(name));
        }
        combo.setSelection(saveAs);
        assertEquals(saveAs, combo.selection());
        assertTrue("a listed user profile must complete the profile page",
                wizard.bot().button(IDialogConstants.NEXT_LABEL).isEnabled());

        // the page's "Manage Profiles..." shortcut (FR-014): a profile created there
        // is listed on return and the current choice is kept (FR-017)
        wizard.bot().button(label("NewCaseWizard.profile.manage")).click();
        SWTBotShell nestedManager = waitForShell(label("ProfileManager.shell.title"));
        nestedManager.bot().button(label("ProfileManager.button.new")).click();
        enterProfileName(waitForShell(label("ProfileManager.new.title")), null, null, fromWizard);
        assertListedAsUserProfile(nestedManager.bot().table(), fromWizard);
        assertTrue("New... must create an empty profile (every option inherited)",
                snapshot(profilesDir.resolve(fromWizard)).isEmpty());
        nestedManager.bot().button(IDialogConstants.CLOSE_LABEL).click();
        waitUntilClosed(nestedManager);
        waitUntil("the wizard must re-scan the profiles when Manage Profiles closes",
                () -> Arrays.asList(combo.items()).contains(fromWizard));
        assertEquals("the profile choice must survive the re-scan", saveAs, combo.selection());

        wizard.bot().button(IDialogConstants.CANCEL_LABEL).click();
        waitUntilClosed(wizard);

        assertSameFiles("built-in profiles must stay byte-for-byte unchanged (FR-018)", builtInsBefore,
                snapshotBuiltIns());
    }

    /**
     * T032 — read-only install: a {@code profiles/} folder that rejects new
     * files makes the manager and the editor browse-only, while the profiles
     * stay selectable in the New Case wizard. Runs on a copy of the release's
     * base config in the temp folder ({@code iped.install.dir} is switched for
     * the test and restored), so nothing is ever made read-only in, or written
     * to, the real release.
     */
    @Test
    public void readOnlyProfilesFolderIsBrowseOnly() throws IOException {
        String userProfile = runPrefix + "ro-user";
        Path fakeInstall = Files.createTempDirectory("iped-rcp-t032-readonly");
        String previousInstall = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        try {
            Path fakeProfiles = createThrowAwayInstall(fakeInstall, userProfile);
            Map<String, byte[]> profilesBefore = snapshot(fakeProfiles);
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, fakeInstall.toString());
            try (ReadOnlyFolder readOnly = ReadOnlyFolder.apply(fakeProfiles)) {
                SWTBotShell manager = openFromFileMenu("RcpMenu.ManageProfiles", label("ProfileManager.shell.title"));
                assertTrue("the manager must warn that " + fakeProfiles + " is read-only: " + shellTexts(manager),
                        shellTexts(manager).contains(fakeProfiles.toString()));
                SWTBotTable table = manager.bot().table();
                SWTBotButton newButton = manager.bot().button(label("ProfileManager.button.new"));
                SWTBotButton editButton = manager.bot().button(label("ProfileManager.button.edit"));
                SWTBotButton cloneButton = manager.bot().button(label("ProfileManager.button.clone"));
                SWTBotButton deleteButton = manager.bot().button(label("ProfileManager.button.delete"));
                assertFalse("New must be disabled on a read-only profiles folder", newButton.isEnabled());

                for (String name : List.of(BUILT_IN, userProfile)) {
                    selectProfile(table, name);
                    waitUntil("Edit must stay available for browsing " + name, editButton::isEnabled);
                    assertFalse("Clone must be disabled on a read-only profiles folder", cloneButton.isEnabled());
                    assertFalse("Delete must be disabled on a read-only profiles folder", deleteButton.isEnabled());
                }

                // the editor opens browse-only: Save stays disabled on every page
                editButton.click();
                SWTBotShell editor = waitForShell(
                        Messages.getString("ProfileEditor.shell.title.builtin", (Object) userProfile));
                SWTBotButton save = editor.bot().button(label("ProfileEditor.button.save"));
                assertFalse("Save must be disabled in a read-only editor", save.isEnabled());
                editor.bot().tree().getTreeItem(label("ProfileEditor.category.conf")).select();
                assertFalse("switching pages must not re-enable Save", save.isEnabled());
                editor.bot().tree().getTreeItem(ROOT_CONFIG).select();
                assertFalse("switching pages must not re-enable Save", save.isEnabled());
                assertTrue("the editor must say why it cannot save: " + shellTexts(editor),
                        shellTexts(editor).contains(fakeProfiles.toString()));
                editor.bot().button(IDialogConstants.CANCEL_LABEL).click();
                waitUntilClosed(editor);
                manager.bot().button(IDialogConstants.CLOSE_LABEL).click();
                waitUntilClosed(manager);

                // the existing profiles stay selectable for a new case
                SWTBotShell wizard = openFromFileMenu("RcpMenu.NewCase", label("NewCaseWizard.title"));
                showWizardPage(wizard, PROFILE_PAGE);
                SWTBotCombo combo = wizard.bot().comboBoxWithLabel(label("NewCaseWizard.profile.label"));
                List<String> listed = Arrays.asList(combo.items());
                assertTrue("the wizard must list " + BUILT_IN + " and " + userProfile + ": " + listed,
                        listed.contains(BUILT_IN) && listed.contains(userProfile));
                combo.setSelection(userProfile);
                assertTrue("a profile of a read-only folder must complete the profile page",
                        wizard.bot().button(IDialogConstants.NEXT_LABEL).isEnabled());
                wizard.bot().button(IDialogConstants.CANCEL_LABEL).click();
                waitUntilClosed(wizard);
            }
            assertSameFiles("nothing may be written into a read-only profiles folder", profilesBefore,
                    snapshot(fakeProfiles));
        } finally {
            closeOpenDialogs();
            if (previousInstall == null) {
                System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            } else {
                System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, previousInstall);
            }
            deleteTree(fakeInstall);
        }
    }

    /**
     * A throw-away install: an empty {@code iped.jar}, the release's base
     * {@value #ROOT_CONFIG}, one small {@code conf/} file (so the editor has a
     * second page), a copy of the built-in {@value #BUILT_IN} profile and an
     * empty user profile.
     *
     * @return its {@code profiles/} folder
     */
    private static Path createThrowAwayInstall(Path root, String userProfile) throws IOException {
        Files.createFile(root.resolve("iped.jar"));
        Files.copy(installDir.resolve(ROOT_CONFIG), root.resolve(ROOT_CONFIG), StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(Files.createDirectories(root.resolve("conf")).resolve("T032Config.txt"),
                "# Throw-away option of the read-only profile editor test.\nt032Option = true\n",
                StandardCharsets.UTF_8);
        Path profiles = Files.createDirectories(root.resolve("profiles"));
        Path builtIn = Files.createDirectories(profiles.resolve(BUILT_IN));
        Files.copy(profilesDir.resolve(BUILT_IN).resolve(ROOT_CONFIG), builtIn.resolve(ROOT_CONFIG));
        Files.createDirectories(profiles.resolve(userProfile));
        return profiles;
    }

    /**
     * Text and tooltip of every label and text field of a dialog: the
     * TitleAreaDialog/PreferenceDialog message areas are text fields, and a
     * PreferenceDialog shortens a long message but keeps it whole in the tooltip.
     */
    private static String shellTexts(SWTBotShell shell) {
        return UIThreadRunnable.syncExec((StringResult) () -> {
            StringBuilder texts = new StringBuilder(shell.widget.getText());
            collectTexts(shell.widget, texts);
            return texts.toString();
        });
    }

    private static void collectTexts(Control control, StringBuilder texts) {
        if (control instanceof Label label) {
            texts.append(" | ").append(label.getText());
        } else if (control instanceof Text text) {
            texts.append(" | ").append(text.getText());
        }
        if (control.getToolTipText() != null) {
            texts.append(" | ").append(control.getToolTipText());
        }
        if (control instanceof Composite composite) {
            for (Control child : composite.getChildren()) {
                collectTexts(child, texts);
            }
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            // best effort: a leftover stays in the temp folder, never in the release
        }
    }

    /**
     * Makes a folder reject new files for the current user and restores it on
     * {@link #close()}: POSIX permissions where supported, otherwise a Windows
     * deny ACL (the DOS read-only attribute does not stop file creation in a
     * folder). Skips the test when the OS still lets the user write (e.g. root).
     */
    private static final class ReadOnlyFolder implements AutoCloseable {

        private final Path dir;
        private final Set<PosixFilePermission> posixBefore;
        private final List<AclEntry> aclBefore;

        private ReadOnlyFolder(Path dir, Set<PosixFilePermission> posixBefore, List<AclEntry> aclBefore) {
            this.dir = dir;
            this.posixBefore = posixBefore;
            this.aclBefore = aclBefore;
        }

        static ReadOnlyFolder apply(Path dir) throws IOException {
            ReadOnlyFolder folder;
            if (Files.getFileAttributeView(dir, PosixFileAttributeView.class) != null) {
                Set<PosixFilePermission> before = Files.getPosixFilePermissions(dir);
                Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"));
                folder = new ReadOnlyFolder(dir, before, null);
            } else {
                AclFileAttributeView acl = Files.getFileAttributeView(dir, AclFileAttributeView.class);
                assumeTrue("no POSIX nor ACL view to make " + dir + " read-only", acl != null);
                List<AclEntry> before = acl.getAcl();
                AclEntry deny = AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(currentUser(dir))
                        .setPermissions(EnumSet.of(AclEntryPermission.ADD_FILE, AclEntryPermission.ADD_SUBDIRECTORY,
                                AclEntryPermission.WRITE_DATA, AclEntryPermission.APPEND_DATA))
                        .build();
                List<AclEntry> denied = new ArrayList<>();
                denied.add(deny);
                denied.addAll(before);
                acl.setAcl(denied);
                folder = new ReadOnlyFolder(dir, null, before);
            }
            boolean writable;
            try {
                writable = folder.stillWritable();
            } catch (IOException | RuntimeException e) {
                folder.close(); // never leave a read-only folder behind
                throw e;
            }
            if (writable) {
                folder.close();
                assumeTrue("the OS still lets this user write into " + dir + " (e.g. root)", false);
            }
            return folder;
        }

        private static UserPrincipal currentUser(Path dir) throws IOException {
            try {
                return dir.getFileSystem().getUserPrincipalLookupService()
                        .lookupPrincipalByName(System.getProperty("user.name"));
            } catch (IOException e) {
                return Files.getOwner(dir); // the creator of the temporary folder
            }
        }

        private boolean stillWritable() throws IOException {
            Path probe = dir.resolve("write-probe.tmp");
            try {
                Files.createFile(probe);
            } catch (FileSystemException e) {
                return false; // AccessDeniedException and the like: the folder is read-only
            }
            Files.delete(probe);
            return true;
        }

        @Override
        public void close() throws IOException {
            if (posixBefore != null) {
                Files.setPosixFilePermissions(dir, posixBefore);
            } else {
                Files.getFileAttributeView(dir, AclFileAttributeView.class).setAcl(aclBefore);
            }
        }
    }

    // ------------------------------------------------------------------
    // UI steps
    // ------------------------------------------------------------------

    /** Clicks <b>File ▸ item</b> on the workbench window and waits for the dialog it opens. */
    private SWTBotShell openFromFileMenu(String itemKey, String dialogTitle) {
        waitUntil("the workbench window is not open", () -> findWorkbenchShell() != null);
        new SWTBotShell(findWorkbenchShell()).menu().menu(label("RcpMenu.File"), label(itemKey)).click();
        return waitForShell(dialogTitle);
    }

    private void selectProfile(SWTBotTable table, String name) {
        waitUntil("profile " + name + " is not listed", () -> table.indexOf(name) >= 0);
        table.select(name);
    }

    private void assertListedAsUserProfile(SWTBotTable table, String name) {
        waitUntil("profile " + name + " must be listed once created", () -> table.indexOf(name) >= 0);
        assertEquals(name + " must be listed as a user profile", label("ProfileManager.kind.user"),
                table.cell(table.indexOf(name), 1));
        assertTrue(name + " must exist in " + profilesDir, Files.isDirectory(profilesDir.resolve(name)));
    }

    /**
     * Answers a JFace name prompt: when {@code rejected} is given, it must be
     * refused with the {@code rejectionKey} message and a disabled OK button
     * (FR-019); then {@code name} is entered and confirmed. The name is recorded
     * for cleanup before the UI creates the profile.
     */
    private void enterProfileName(SWTBotShell prompt, String rejected, String rejectionKey, String name) {
        SWTBot promptBot = prompt.bot();
        SWTBotText text = promptBot.text();
        SWTBotButton ok = promptBot.button(IDialogConstants.OK_LABEL);
        if (rejected != null) {
            text.setText(rejected);
            promptBot.text(label(rejectionKey)); // the validator message must show up
            waitUntil("OK must stay disabled for the name '" + rejected + "' (FR-019)", () -> !ok.isEnabled());
        }
        text.setText(name);
        // OK reads the field when pressed: make sure it holds our name, never the
        // prompt's "<source>-copy" default (which would land outside NAME_PREFIX)
        waitUntil("the name prompt must accept '" + name + "'", () -> name.equals(text.getText()) && ok.isEnabled());
        CREATED.add(name);
        ok.click();
        waitUntilClosed(prompt);
    }

    /**
     * Shows the {@code IPEDConfig.txt} page of the profile editor and sets the
     * {@code option} checkbox, which must first show the inherited default.
     */
    private void setRootOption(SWTBotShell editor, String option, boolean inherited, boolean value) {
        editor.bot().tree().getTreeItem(ROOT_CONFIG).select();
        SWTBotCheckBox checkBox = editor.bot().checkBox(option);
        assertEquals(option + " must show the inherited default before the edit", inherited, checkBox.isChecked());
        if (value) {
            checkBox.select();
        } else {
            checkBox.deselect();
        }
        assertEquals(option + " must show the edited value", value, checkBox.isChecked());
    }

    /** Jumps the wizard to {@code pageName} (page 1 needs native dialogs SWTBot cannot drive). */
    private static void showWizardPage(SWTBotShell wizardShell, String pageName) {
        String problem = UIThreadRunnable.syncExec((StringResult) () -> {
            if (!(wizardShell.widget.getData() instanceof WizardDialog dialog) || dialog.getCurrentPage() == null) {
                return "the New Case shell is not an open WizardDialog";
            }
            IWizardPage page = dialog.getCurrentPage().getWizard().getPage(pageName);
            if (page == null) {
                return "the New Case wizard has no page named '" + pageName + "'";
            }
            dialog.showPage(page);
            return null;
        });
        assertNull(problem, problem);
    }

    private SWTBotShell waitForShell(String title) {
        WaitForObjectCondition<Shell> opened = Conditions.waitForShell(WidgetMatcherFactory.withText(title));
        try {
            bot.waitUntil(opened, UI_TIMEOUT_MS);
        } catch (TimeoutException e) {
            throw new AssertionError("dialog '" + title + "' did not open; open shells: " + openShellTitles(), e);
        }
        return new SWTBotShell(opened.get(0));
    }

    private void waitUntilClosed(SWTBotShell shell) {
        bot.waitUntil(Conditions.shellCloses(shell), UI_TIMEOUT_MS);
    }

    private void waitUntil(String failureMessage, BooleanSupplier check) {
        bot.waitUntil(new DefaultCondition() {
            @Override
            public boolean test() {
                return check.getAsBoolean();
            }

            @Override
            public String getFailureMessage() {
                return failureMessage;
            }
        }, UI_TIMEOUT_MS);
    }

    private static Shell findWorkbenchShell() {
        return UIThreadRunnable.syncExec((Result<Shell>) () -> {
            for (Shell shell : Display.getDefault().getShells()) {
                if (!shell.isDisposed() && shell.getData("modelElement") instanceof MWindow) {
                    return shell;
                }
            }
            return null;
        });
    }

    private static String openShellTitles() {
        return UIThreadRunnable.syncExec((StringResult) () -> Arrays.stream(Display.getDefault().getShells())
                .filter(s -> !s.isDisposed() && s.isVisible()).map(s -> "'" + s.getText() + "'")
                .collect(Collectors.joining(", ")));
    }

    /**
     * Closes every open JFace dialog, innermost first. The order matters: a
     * dialog disposed through its parent returns {@link Window#OK} (JFace's
     * initial return code), so a name prompt would hand back its
     * {@code "<source>-copy"} default and the manager would create that
     * profile. Closing the innermost shell first makes each dialog cancel.
     */
    private static void closeOpenDialogs() {
        for (int i = 0; i < 20; i++) {
            Boolean closed = UIThreadRunnable.syncExec((BoolResult) () -> {
                Shell innermost = findInnermostDialog();
                if (innermost == null) {
                    return false;
                }
                innermost.close();
                return true;
            });
            if (!Boolean.TRUE.equals(closed)) {
                return;
            }
        }
    }

    private static Shell findInnermostDialog() {
        for (Shell shell : Display.getDefault().getShells()) {
            if (isOpenDialog(shell) && Arrays.stream(shell.getShells()).noneMatch(ManageProfilesTest::isOpenDialog)) {
                return shell;
            }
        }
        return null;
    }

    private static boolean isOpenDialog(Shell shell) {
        return !shell.isDisposed() && shell.isVisible() && shell.getData() instanceof Window
                && !(shell.getData("modelElement") instanceof MWindow);
    }

    private static String label(String key) {
        return Messages.getString(key);
    }

    // ------------------------------------------------------------------
    // On-disk expectations (lean overrides, built-in integrity)
    // ------------------------------------------------------------------

    /** First boolean option of the base {@code IPEDConfig.txt} that the built-in does not redefine. */
    private static String pickOptionToToggle(Map<String, String> defaults, Map<String, String> builtInRoot) {
        return defaults.entrySet().stream().filter(e -> isBoolean(e.getValue()))
                .filter(e -> !builtInRoot.containsKey(e.getKey())).map(Map.Entry::getKey).findFirst()
                .orElseThrow(() -> new AssertionError("no boolean option of " + ROOT_CONFIG + " left to toggle"));
    }

    /**
     * The {@code IPEDConfig.txt} the editor must write for a profile whose
     * source redefines {@code sourceRoot}: the source overrides that differ from
     * the default (the page shown in the editor drops redundant ones) plus the
     * edited option. Nothing else of the base config may appear.
     */
    private static Map<String, String> expectedRootOverrides(Map<String, String> defaults,
            Map<String, String> sourceRoot, String option, boolean value) {
        Map<String, String> expected = new TreeMap<>();
        sourceRoot.forEach((key, v) -> {
            if (!v.equals(defaults.get(key))) {
                expected.put(key, v);
            }
        });
        expected.put(option, String.valueOf(value));
        return expected;
    }

    /**
     * Asserts the lean-override contract on a profile saved by the editor from a
     * model whose source profile holds {@code sourceFiles}: {@code IPEDConfig.txt}
     * holds exactly {@code expectedRoot}; the other key=value files hold no key
     * beyond the source's and lose none of its non-default overrides; every
     * other file of the source is kept byte for byte, both the
     * {@code .xml}/{@code .json} overrides and the list files the editor model
     * does not cover (such as {@code conf/CategoriesToExpand.txt}); no file
     * appears that the source did not have. It holds for a clone edited in place
     * and for a Save-As copy of a built-in alike (FR-015).
     */
    private static void assertLeanProfile(String profile, Map<String, byte[]> sourceFiles,
            Map<String, String> expectedRoot) throws IOException {
        Map<String, byte[]> saved = snapshot(profilesDir.resolve(profile));
        assertNotNull(profile + " must hold an " + ROOT_CONFIG + " override", saved.get(ROOT_CONFIG));
        assertEquals(profile + "/" + ROOT_CONFIG + " must hold only the profile's overrides", expectedRoot,
                new TreeMap<>(parseKeyValues(saved.get(ROOT_CONFIG))));
        for (String file : saved.keySet()) {
            assertTrue(profile + "/" + file + " is not an override of the source profile",
                    file.equals(ROOT_CONFIG) || sourceFiles.containsKey(file));
        }
        for (Map.Entry<String, byte[]> source : sourceFiles.entrySet()) {
            String file = source.getKey();
            if (file.equals(ROOT_CONFIG)) {
                continue;
            }
            byte[] savedBytes = saved.get(file);
            Map<String, String> sourceKeys = isKeyValueFile(file) ? parseKeyValues(source.getValue()) : Map.of();
            if (!sourceKeys.isEmpty()) {
                assertLeanCopy(profile + "/" + file, sourceKeys, defaultsOf(file),
                        savedBytes == null ? Map.of() : parseKeyValues(savedBytes));
            } else {
                assertNotNull(profile + "/" + file + " of the source profile was lost", savedBytes);
                assertArrayEquals(profile + "/" + file + " differs from the source", source.getValue(), savedBytes);
            }
        }
    }

    /**
     * The list files of a profile: neither a key=value override (no
     * {@code key = value} line) nor an {@code .xml}/{@code .json} file, such as
     * {@code conf/CategoriesToExpand.txt}. The editor model does not cover them.
     */
    private static Set<String> listFiles(Map<String, byte[]> files) {
        return files.entrySet().stream()
                .filter(e -> !isAdvancedFile(e.getKey()) && parseKeyValues(e.getValue()).isEmpty())
                .map(Map.Entry::getKey).collect(Collectors.toCollection(TreeSet::new));
    }

    /** A key=value override file the editor did not show: no foreign key, no non-default override lost. */
    private static void assertLeanCopy(String file, Map<String, String> source, Map<String, String> defaults,
            Map<String, String> saved) {
        saved.forEach((key, value) -> assertEquals(file + ": key '" + key + "' is not an override of the source",
                source.get(key), value));
        source.forEach((key, value) -> {
            if (!value.equals(defaults.get(key))) {
                assertEquals(file + ": the override of '" + key + "' was lost", value, saved.get(key));
            }
        });
    }

    private static Map<String, String> defaultsOf(String file) throws IOException {
        Path base = installDir.resolve(file);
        return Files.isRegularFile(base) ? readKeyValues(base) : Map.of();
    }

    private static boolean isKeyValueFile(String file) {
        String name = file.toLowerCase();
        return name.endsWith(".txt") || name.endsWith(".properties");
    }

    private static boolean isAdvancedFile(String file) {
        String name = file.toLowerCase();
        return name.endsWith(".xml") || name.endsWith(".json");
    }

    private static boolean isBoolean(String value) {
        return "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
    }

    private static Map<String, String> readKeyValues(Path file) throws IOException {
        return parseKeyValues(Files.readString(file, StandardCharsets.UTF_8));
    }

    private static Map<String, String> parseKeyValues(byte[] content) {
        return parseKeyValues(new String(content, StandardCharsets.UTF_8));
    }

    /**
     * Independent {@code key = value} reader for the assertions: {@code #}
     * comments and blank lines skipped, the first {@code =} splits, BOMs ignored.
     */
    private static Map<String, String> parseKeyValues(String content) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String raw : content.split("\\R")) {
            String line = raw.replace("﻿", "").strip();
            if (line.isEmpty() || line.charAt(0) == '#') {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq > 0) {
                result.put(line.substring(0, eq).strip(), line.substring(eq + 1).strip());
            }
        }
        return result;
    }

    /** Every file under {@code dir} (relative path with '/' → bytes); empty when {@code dir} is absent. */
    private static Map<String, byte[]> snapshot(Path dir) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path file : walk.filter(Files::isRegularFile).toList()) {
                    files.put(dir.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
                }
            }
        }
        return files;
    }

    /** All files of the five built-in profiles, keyed {@code <profile>/<relative path>}. */
    private static Map<String, byte[]> snapshotBuiltIns() throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        for (String name : new TreeSet<>(ProfileDescriptor.BUILT_IN_NAMES)) {
            for (Map.Entry<String, byte[]> file : snapshot(profilesDir.resolve(name)).entrySet()) {
                files.put(name + "/" + file.getKey(), file.getValue());
            }
        }
        return files;
    }

    private static void assertSameFiles(String message, Map<String, byte[]> expected, Map<String, byte[]> actual) {
        assertEquals(message + " (file set)", expected.keySet(), actual.keySet());
        for (Map.Entry<String, byte[]> file : expected.entrySet()) {
            assertArrayEquals(message + " (" + file.getKey() + ")", file.getValue(), actual.get(file.getKey()));
        }
    }

    // ------------------------------------------------------------------
    // Cleanup (only NAME_PREFIX folders directly under profiles/)
    // ------------------------------------------------------------------

    private static void deleteTestProfiles() {
        if (profilesDir == null) {
            return;
        }
        Set<String> names = new LinkedHashSet<>(CREATED);
        listProfileNames().stream().filter(ManageProfilesTest::isTestProfile).forEach(names::add);
        names.forEach(ManageProfilesTest::deleteTestProfile);
        CREATED.clear();
    }

    private static boolean isTestProfile(String name) {
        return name.startsWith(NAME_PREFIX) && !ProfileDescriptor.BUILT_IN_NAMES.contains(name);
    }

    private static void deleteTestProfile(String name) {
        Path dir = profilesDir.resolve(name).normalize();
        if (!isTestProfile(name) || !profilesDir.equals(dir.getParent()) || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            // best effort here: leaveNoProfileBehind() fails the class if anything is left
        }
    }

    private static List<String> listProfileNames() {
        try (Stream<Path> entries = Files.list(profilesDir)) {
            return entries.filter(Files::isDirectory).map(p -> p.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list " + profilesDir, e);
        }
    }
}
