package iped.rcp.core.profiles;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T030 (US3) — headless coverage of the file-driven {@link ProfileService}
 * editor operations: base+override merge, save round-trip (overrides only,
 * stale removal), built-in isolation, and name collision/validation
 * (FR-018/FR-019, contracts/profile-editor.contract.md), and the Save As of a
 * built-in, whose copy must keep every file of the source, list files the
 * model does not cover included (FR-015). Pure logic over a synthetic config
 * root — no release or case data required.
 *
 * <p>
 * T032 adds the writability probe behind the read-only guard of the profile
 * manager and editor. The read-only folder is made with POSIX permissions or,
 * on Windows (where the DOS read-only attribute does not stop file creation in
 * a folder), with a deny ACL for the current user; both are always restored.
 */
class ProfileServiceTest {

    private final ProfileService service = new ProfileService();

    /** Builds a synthetic {@code config/} root and returns its {@code profiles/} dir. */
    private Path setUpConfigRoot(Path tmp) throws IOException {
        Path root = Files.createDirectories(tmp.resolve("config"));
        Files.writeString(root.resolve("IPEDConfig.txt"), """
                ########################################################################
                # Processing Settings
                ########################################################################

                # Enables file hashes calculation.
                enableHash = true

                # Enables carving.
                enableCarving = false

                # Number of carving threads.
                carvingThreads = 4
                """, StandardCharsets.UTF_8);
        Path conf = Files.createDirectories(root.resolve("conf"));
        Files.writeString(conf.resolve("CarverConfig.xml"), "<carving>\n  <base/>\n</carving>\n",
                StandardCharsets.UTF_8);
        return Files.createDirectories(root.resolve("profiles"));
    }

    @Test
    void loadModelMergesBaseWithProfileOverrides(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        Path forensic = Files.createDirectories(profilesDir.resolve("forensic"));
        Files.writeString(forensic.resolve("IPEDConfig.txt"), "enableCarving = true\n", StandardCharsets.UTF_8);

        ProfileConfigModel model = service.loadModel(profilesDir, "forensic");

        ConfigOption hash = model.findOption("IPEDConfig.txt", "enableHash").orElseThrow();
        assertEquals("true", hash.effectiveValue());
        assertFalse(hash.overridden(), "enableHash is not redefined by the profile");
        assertEquals("Enables file hashes calculation.", hash.description());
        assertEquals(ConfigOption.Type.BOOLEAN, hash.type());

        ConfigOption carving = model.findOption("IPEDConfig.txt", "enableCarving").orElseThrow();
        assertEquals("true", carving.effectiveValue(), "overridden by the profile");
        assertEquals("false", carving.baseValue());
        assertTrue(carving.overridden());

        ConfigOption threads = model.findOption("IPEDConfig.txt", "carvingThreads").orElseThrow();
        assertEquals(ConfigOption.Type.INT, threads.type());

        AdvancedFile xml = model.advancedFiles().stream().filter(f -> f.fileName().equals("conf/CarverConfig.xml"))
                .findFirst().orElseThrow();
        assertFalse(xml.overridden());
        assertTrue(xml.content().contains("<base/>"));
    }

    @Test
    void saveModelWritesOnlyOverridesAndPrunesStaleKeys(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        // clone the (synthetic) base into a user profile, pre-seeded with one override
        Path forensic = Files.createDirectories(profilesDir.resolve("forensic"));
        Files.writeString(forensic.resolve("IPEDConfig.txt"), "enableCarving = true\n", StandardCharsets.UTF_8);

        ProfileDescriptor created = service.createProfile(profilesDir, "my-case", "forensic");
        assertEquals(ProfileDescriptor.Kind.USER, created.kind());
        assertEquals("forensic", created.basedOn());
        assertTrue(service.profileExists(profilesDir, "my-case"));

        ProfileConfigModel model = service.loadModel(profilesDir, "my-case");
        // redefine enableHash, drop the inherited enableCarving override
        model.findOption("IPEDConfig.txt", "enableHash").orElseThrow().setValue("false");
        model.findOption("IPEDConfig.txt", "enableCarving").orElseThrow().resetToBase();

        service.saveModel(profilesDir, "my-case", model);

        Path written = profilesDir.resolve("my-case").resolve("IPEDConfig.txt");
        String content = Files.readString(written, StandardCharsets.UTF_8);
        assertTrue(content.contains("enableHash = false"), "override must be written");
        assertFalse(content.contains("enableCarving"), "reset key must not be written (lean profile)");

        // round-trip: reload reflects exactly the saved overrides
        ProfileConfigModel reloaded = service.loadModel(profilesDir, "my-case");
        assertTrue(reloaded.findOption("IPEDConfig.txt", "enableHash").orElseThrow().overridden());
        assertFalse(reloaded.findOption("IPEDConfig.txt", "enableCarving").orElseThrow().overridden());
        assertEquals(1, reloaded.overriddenOptionCount());
    }

    @Test
    void advancedFileRoundTrip(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        service.createProfile(profilesDir, "adv", null);

        ProfileConfigModel model = service.loadModel(profilesDir, "adv");
        AdvancedFile xml = model.advancedFiles().stream().filter(f -> f.fileName().equals("conf/CarverConfig.xml"))
                .findFirst().orElseThrow();
        xml.setContent("<carving>\n  <custom/>\n</carving>\n");
        assertTrue(xml.overridden());
        service.saveModel(profilesDir, "adv", model);

        Path written = profilesDir.resolve("adv").resolve("conf").resolve("CarverConfig.xml");
        assertTrue(Files.exists(written));
        assertTrue(Files.readString(written, StandardCharsets.UTF_8).contains("<custom/>"));

        // reset → override file pruned on save
        ProfileConfigModel reloaded = service.loadModel(profilesDir, "adv");
        reloaded.advancedFiles().stream().filter(f -> f.fileName().equals("conf/CarverConfig.xml")).findFirst()
                .orElseThrow().resetToBase();
        service.saveModel(profilesDir, "adv", reloaded);
        assertFalse(Files.exists(written), "non-overridden advanced file must be pruned");
    }

    @Test
    void builtInProfilesAreReadOnly(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        Files.createDirectories(profilesDir.resolve("forensic"));
        ProfileConfigModel model = service.loadModel(profilesDir, "forensic");

        assertThrows(IllegalStateException.class, () -> service.saveModel(profilesDir, "forensic", model));
        assertThrows(IllegalStateException.class, () -> service.deleteProfile(profilesDir, "forensic"));
    }

    @Test
    void createRejectsCollisionAndInvalidNames(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        service.createProfile(profilesDir, "dup", null);

        assertThrows(IllegalArgumentException.class, () -> service.createProfile(profilesDir, "dup", null));
        assertThrows(IllegalArgumentException.class, () -> service.createProfile(profilesDir, "bad name!", null));
        assertFalse(service.isValidProfileName("bad name!"));
        assertTrue(service.isValidProfileName("ok-name_1.2"));
    }

    @Test
    void deleteRemovesUserProfile(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        service.createProfile(profilesDir, "temp", null);
        assertTrue(service.profileExists(profilesDir, "temp"));

        service.deleteProfile(profilesDir, "temp");
        assertFalse(service.profileExists(profilesDir, "temp"));
    }

    // ------------------------------------------------------------------
    // Save As of a built-in profile (FR-015/FR-018)
    // ------------------------------------------------------------------

    /**
     * A built-in like the shipped {@code forensic}: a key=value override, a
     * list file without any {@code key=value} line (the model has no group for
     * it, like {@code conf/CategoriesToExpand.txt}), an advanced-file override
     * and a file the base config does not have.
     */
    private static Path setUpListBuiltIn(Path profilesDir) throws IOException {
        Path conf = profilesDir.getParent().resolve("conf");
        Files.writeString(conf.resolve("CategoriesToExpand.txt"), "# Categories expanded by default\nInstant Messages\n",
                StandardCharsets.UTF_8);
        Path forensic = Files.createDirectories(profilesDir.resolve("forensic").resolve("conf"))
                .getParent();
        Files.writeString(forensic.resolve("IPEDConfig.txt"), "enableCarving = true\n", StandardCharsets.UTF_8);
        Files.writeString(forensic.resolve("conf").resolve("CategoriesToExpand.txt"),
                "# forensic list\r\nEvent Files\r\nInstant Messages\r\n", StandardCharsets.UTF_8);
        Files.writeString(forensic.resolve("conf").resolve("CarverConfig.xml"), "<carving>\n  <forensic/>\n</carving>\n",
                StandardCharsets.UTF_8);
        Files.writeString(Files.createDirectories(forensic.resolve("notes")).resolve("ProfileOnly.txt"),
                "kept as is\n", StandardCharsets.UTF_8);
        return forensic;
    }

    @Test
    void saveModelAsCopiesEveryFileOfTheSourceThenAppliesTheEdits(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        Path forensic = setUpListBuiltIn(profilesDir);
        Map<String, byte[]> builtInBefore = snapshot(forensic);

        ProfileConfigModel model = service.loadModel(profilesDir, "forensic");
        assertTrue(model.groups().stream().noneMatch(g -> g.fileName().equals("conf/CategoriesToExpand.txt")),
                "a list file has no key=value group in the model");
        model.findOption("IPEDConfig.txt", "enableHash").orElseThrow().setValue("false");

        ProfileDescriptor saved = service.saveModelAs(profilesDir, "forensic-copy", "forensic", model);

        assertEquals(ProfileDescriptor.Kind.USER, saved.kind());
        assertEquals("forensic", saved.basedOn());
        Path copy = profilesDir.resolve("forensic-copy");
        Map<String, byte[]> copied = snapshot(copy);
        assertEquals(builtInBefore.keySet(), copied.keySet(), "the copy must hold every file of the built-in");
        for (String file : List.of("conf/CategoriesToExpand.txt", "conf/CarverConfig.xml", "notes/ProfileOnly.txt")) {
            assertArrayEquals(builtInBefore.get(file), copied.get(file), file + " must be copied byte for byte");
        }
        ProfileConfigModel reloaded = service.loadModel(profilesDir, "forensic-copy");
        assertEquals("false", reloaded.findOption("IPEDConfig.txt", "enableHash").orElseThrow().effectiveValue(),
                "the edit must be saved");
        assertEquals("true", reloaded.findOption("IPEDConfig.txt", "enableCarving").orElseThrow().effectiveValue(),
                "the built-in's override must be kept");
        assertEquals(2, reloaded.overriddenOptionCount(), "only overrides are written (lean profile)");
        assertEquals(builtInBefore.keySet(), snapshot(forensic).keySet());
        snapshot(forensic).forEach((file, bytes) -> assertArrayEquals(builtInBefore.get(file), bytes,
                "the built-in must stay unchanged: " + file));
    }

    @Test
    void saveModelAsRejectsTakenInvalidAndBuiltInNamesWithoutTouchingAnything(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        setUpListBuiltIn(profilesDir);
        ProfileConfigModel model = service.loadModel(profilesDir, "forensic");
        Path taken = Files.createDirectories(profilesDir.resolve("taken"));
        Files.writeString(taken.resolve("IPEDConfig.txt"), "enableHash = false\n", StandardCharsets.UTF_8);
        Path plainFile = Files.writeString(profilesDir.resolve("plain-file"), "not a profile", StandardCharsets.UTF_8);

        assertThrows(IllegalArgumentException.class,
                () -> service.saveModelAs(profilesDir, "taken", "forensic", model));
        assertEquals("enableHash = false\n", Files.readString(taken.resolve("IPEDConfig.txt"), StandardCharsets.UTF_8));
        try (Stream<Path> entries = Files.list(taken)) {
            assertEquals(1, entries.count(), "nothing may be copied into an existing profile");
        }
        assertThrows(IllegalArgumentException.class,
                () -> service.saveModelAs(profilesDir, "plain-file", "forensic", model));
        assertEquals("not a profile", Files.readString(plainFile, StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,
                () -> service.saveModelAs(profilesDir, "bad name!", "forensic", model));
        assertThrows(IllegalStateException.class, () -> service.saveModelAs(profilesDir, "triage", "forensic", model));
        assertFalse(Files.exists(profilesDir.resolve("triage")), "no built-in folder may be created");
    }

    @Test
    void saveModelAsLeavesNothingBehindWhenTheSaveFails(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        Path forensic = Files.createDirectories(profilesDir.resolve("forensic"));
        // a folder where the edited model writes IPEDConfig.txt: saving the copy fails after the copy
        Files.writeString(Files.createDirectories(forensic.resolve("IPEDConfig.txt")).resolve("stray.txt"), "x",
                StandardCharsets.UTF_8);
        ProfileConfigModel model = service.loadModel(profilesDir, "forensic");
        model.findOption("IPEDConfig.txt", "enableHash").orElseThrow().setValue("false");

        assertThrows(UncheckedIOException.class,
                () -> service.saveModelAs(profilesDir, "forensic-copy", "forensic", model));
        assertFalse(Files.exists(profilesDir.resolve("forensic-copy")), "a failed Save As must leave no profile");
        assertTrue(Files.isRegularFile(forensic.resolve("IPEDConfig.txt").resolve("stray.txt")),
                "the source profile must stay untouched");
    }

    @Test
    void copiesOfAReadOnlyBuiltInStayEditable(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        Path forensic = setUpListBuiltIn(profilesDir);
        List<Path> builtInFiles;
        try (Stream<Path> walk = Files.walk(forensic)) {
            builtInFiles = walk.filter(Files::isRegularFile).toList();
        }
        try {
            builtInFiles.forEach(file -> file.toFile().setReadOnly()); // a built-in protected by its owner
            assumeTrue(!Files.isWritable(forensic.resolve("IPEDConfig.txt")),
                    "the OS still lets this user write read-only files (e.g. root)");
            ProfileConfigModel model = service.loadModel(profilesDir, "forensic");
            model.findOption("IPEDConfig.txt", "enableHash").orElseThrow().setValue("false");
            model.advancedFiles().stream().filter(f -> f.fileName().equals("conf/CarverConfig.xml")).findFirst()
                    .orElseThrow().resetToBase(); // the save must prune this copied override

            service.saveModelAs(profilesDir, "forensic-copy", "forensic", model);

            Path copy = profilesDir.resolve("forensic-copy");
            assertEquals("false", service.loadModel(profilesDir, "forensic-copy")
                    .findOption("IPEDConfig.txt", "enableHash").orElseThrow().effectiveValue());
            assertFalse(Files.exists(copy.resolve("conf").resolve("CarverConfig.xml")), "the reset override is pruned");
            assertTrue(Files.isWritable(copy.resolve("conf").resolve("CategoriesToExpand.txt")),
                    "a copied list file must stay editable");

            service.createProfile(profilesDir, "forensic-clone", "forensic");
            assertTrue(Files.isWritable(profilesDir.resolve("forensic-clone").resolve("IPEDConfig.txt")),
                    "a clone must be editable in place");
            assertFalse(Files.isWritable(forensic.resolve("IPEDConfig.txt")), "the built-in keeps its protection");
        } finally {
            builtInFiles.forEach(file -> file.toFile().setWritable(true));
        }
    }

    /** Every file under {@code dir} (relative path with '/' → bytes). */
    private static Map<String, byte[]> snapshot(Path dir) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path file : walk.filter(Files::isRegularFile).toList()) {
                files.put(dir.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
            }
        }
        return files;
    }

    // ------------------------------------------------------------------
    // T032 — writability probe of the read-only guard
    // ------------------------------------------------------------------

    @Test
    void isWritableOnAWritableFolderLeavesNothingBehind(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);

        assertTrue(service.isWritable(profilesDir));
        assertTrue(service.isWritable(profilesDir.resolve("not-created-yet")),
                "a missing folder is probed through its first existing ancestor");
        try (Stream<Path> entries = Files.list(profilesDir)) {
            assertEquals(0, entries.count(), "the probe must delete its temporary file");
        }
        assertFalse(service.isWritable(null));
    }

    @Test
    void isWritableIsFalseUnderARegularFile(@TempDir Path tmp) throws IOException {
        Path file = Files.writeString(tmp.resolve("not-a-folder.txt"), "x", StandardCharsets.UTF_8);

        assertFalse(service.isWritable(file.resolve("profiles")));
        assertFalse(service.isWritable(file));
    }

    @Test
    void isWritableIsFalseForAReadOnlyFolder(@TempDir Path tmp) throws IOException {
        Path profilesDir = setUpConfigRoot(tmp);
        Files.createDirectories(profilesDir.resolve("forensic"));

        try (ReadOnlyFolder readOnly = ReadOnlyFolder.apply(profilesDir)) {
            assertFalse(service.isWritable(profilesDir), "a read-only profiles/ folder");
            assertFalse(service.isWritable(profilesDir.resolve("new-profile")),
                    "a profile folder that cannot be created");
            // browsing still works: the built-in profiles stay listed and loadable
            assertEquals(List.of("forensic"),
                    service.listProfiles(profilesDir).stream().map(ProfileDescriptor::name).toList());
            assertTrue(service.loadModel(profilesDir, "forensic").findOption("IPEDConfig.txt", "enableHash")
                    .isPresent());
        }
        assertTrue(service.isWritable(profilesDir), "the folder is writable again once restored");
    }

    /**
     * Makes a folder reject new files for the current user, and restores it on
     * {@link #close()}: POSIX permissions where supported, otherwise a Windows
     * deny ACL (the DOS read-only attribute does not stop file creation in a
     * folder). Skips the test (assumption) when the OS still lets the user
     * write, e.g. when running as root.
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
                assumeTrue(acl != null, "no POSIX nor ACL view to make " + dir + " read-only");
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
                assumeTrue(false, "the OS still lets this user write into " + dir + " (e.g. root)");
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
}
