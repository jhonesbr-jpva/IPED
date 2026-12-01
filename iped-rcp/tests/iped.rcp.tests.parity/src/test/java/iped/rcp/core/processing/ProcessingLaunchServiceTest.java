package iped.rcp.core.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T010 (US1) — unit coverage of {@link ProcessingLaunchService}'s pure parts:
 * full command assembly ({@code <java> -jar iped.jar <args>}), the prepared
 * process (command + install-root working directory) and install-root
 * resolution via the {@code iped.install.dir} override
 * (contracts/processing-launch.contract.md). The prepared process is run end
 * to end by the opt-in {@code CaseCreationEquivalenceTest} (T012, needs a real
 * {@code iped.jar} install); the FR-024 conflict guard is exercised by manual
 * runs. These tests never spawn a process.
 *
 * <p>
 * T032 adds the install-root fallback of the analysis UI copied into a case
 * ({@code <case>/iped/ui}): the install root the engine records in
 * {@code ~/.iped/ipedRoot.txt}, accepted only when it is absolute, holds
 * {@code iped.jar} and {@code profiles/}, and this window can launch
 * processing from it (same engine version and, when it bundles one, a Java
 * runtime of the feature release this JVM runs). The wizard launches the
 * installation it resolved once, never a new lookup. Those tests pass their
 * own {@code ipedRoot.txt} in a temporary folder (never the real home folder)
 * and restore the system properties they change.
 *
 * <p>
 * Same package as the class under test so the package-visible helpers are
 * reachable without widening their visibility.
 */
class ProcessingLaunchServiceTest {

    private static final String AREA_PROP = "osgi.install.area";

    private static NewCaseRequest minimal(Path source, Path output) {
        return new NewCaseRequest(List.of(DataSourceEntry.of(source)), output, "triage", ProcessingMode.NEW, null,
                null, CommonOptions.defaults(), AdvancedOptions.none(), Map.of());
    }

    @Test
    void buildFullCommandPrependsJavaJarIpedJar(@TempDir Path tmp) {
        Path java = tmp.resolve("jre/bin/java");
        Path ipedJar = tmp.resolve("iped.jar");
        NewCaseRequest req = minimal(tmp.resolve("ev"), tmp.resolve("case"));

        List<String> cmd = ProcessingLaunchService.buildFullCommand(java, ipedJar, req);

        assertEquals(java.toString(), cmd.get(0));
        assertEquals("-Djava.security.manager=allow", cmd.get(1), "Java 21 SecurityManager flag (iped.bat parity)");
        assertEquals("-jar", cmd.get(2));
        assertEquals(ipedJar.toString(), cmd.get(3));
        assertEquals("-d", cmd.get(4), "Bootstrap args must follow the jar");
        assertTrue(cmd.contains("-profile"));
        assertTrue(cmd.contains("triage"));
    }

    /**
     * T123 (FR-026/FR-031): Bootstrap forwards its JVM arguments and system
     * properties to the processing JVM, where the progress window and the
     * startup error dialog open, so the launch command never carries
     * {@code -Djava.awt.headless}, with every option of the wizard set. The
     * NearLiveProcessingTest adds it to its own processing run on purpose
     * (research R17); the launch service never does.
     */
    @Test
    void theLaunchCommandNeverCarriesTheAwtHeadlessFlag(@TempDir Path tmp) throws Exception {
        Path root = Files.createDirectories(tmp.resolve("iped-root"));
        Files.createFile(root.resolve("iped.jar"));
        Path evidence = Files.createDirectories(tmp.resolve("ev"));
        Path keywords = Files.writeString(tmp.resolve("keywords.txt"), "word", StandardCharsets.UTF_8);
        NewCaseRequest everything = new NewCaseRequest(List.of(new DataSourceEntry(evidence, "Evidence 1", "secret")),
                tmp.resolve("case"), "forensic", ProcessingMode.NEW, "America/Sao_Paulo", keywords,
                new CommonOptions(true, true, true, true, true),
                new AdvancedOptions(4096, List.of("Images"), List.of("Videos"), tmp.resolve("processing.log"), false,
                        "splash text"),
                Map.of("enableOCR", "true"));

        List<String> built = ProcessingLaunchService.buildFullCommand(tmp.resolve("jre/bin/java"),
                root.resolve("iped.jar"), everything);
        List<String> prepared = ProcessingLaunchService.prepareProcess(everything, root).command();

        for (List<String> command : List.of(built, prepared)) {
            assertTrue(command.stream().noneMatch(arg -> arg.contains("java.awt.headless")),
                    "the launch command must not carry -Djava.awt.headless: " + command);
            // the only JVM option before the jar is the SecurityManager opt-in
            assertEquals(List.of("-Djava.security.manager=allow"), command.subList(1, command.indexOf("-jar")),
                    "JVM options of the launch command: " + command);
        }
    }

    @Test
    void resolveInstallRootHonoursOverride(@TempDir Path tmp) throws IOException {
        Path root = Files.createDirectories(tmp.resolve("iped-root"));
        String previous = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        try {
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, root.toString());
            assertEquals(root, ProcessingLaunchService.resolveInstallRoot());

            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, tmp.resolve("does-not-exist").toString());
            assertNull(ProcessingLaunchService.resolveInstallRoot(), "non-existent override resolves to null");

            // the launched process runs from the install root, so its iped.jar path must not be relative
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, ".");
            Path relative = ProcessingLaunchService.resolveInstallRoot();
            assertNotNull(relative);
            assertTrue(relative.isAbsolute(), "a relative override is made absolute: " + relative);
        } finally {
            restore(ProcessingLaunchService.INSTALL_DIR_PROP, previous);
        }
    }

    @Test
    void prepareProcessRunsBootstrapFromInstallRoot(@TempDir Path tmp) throws Exception {
        Path root = Files.createDirectories(tmp.resolve("iped-root"));
        Path ipedJar = Files.createFile(root.resolve("iped.jar"));
        Path evidence = Files.createDirectories(tmp.resolve("ev"));
        String previous = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        try {
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, root.toString());

            ProcessBuilder pb = ProcessingLaunchService.prepareProcess(minimal(evidence, tmp.resolve("case")));

            assertEquals(root.toFile(), pb.directory(), "Bootstrap must run from the install root");
            assertEquals(ProcessingLaunchService.resolveJava(root).toString(), pb.command().get(0));
            assertEquals(ipedJar.toString(), pb.command().get(3));
            assertEquals("-d", pb.command().get(4), "Bootstrap args must follow the jar");
        } finally {
            restore(ProcessingLaunchService.INSTALL_DIR_PROP, previous);
        }
    }

    @Test
    void prepareProcessRejectsInstallRootWithoutIpedJar(@TempDir Path tmp) throws IOException {
        Path root = Files.createDirectories(tmp.resolve("iped-root"));
        Path evidence = Files.createDirectories(tmp.resolve("ev"));
        String previous = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        try {
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, root.toString());
            assertThrows(LaunchException.class,
                    () -> ProcessingLaunchService.prepareProcess(minimal(evidence, tmp.resolve("case"))));
        } finally {
            restore(ProcessingLaunchService.INSTALL_DIR_PROP, previous);
        }
    }

    /**
     * V7: the wizard launches the installation it listed the profiles from and
     * showed on its Summary page, not whatever a new lookup would find at Finish
     * (another processing run may have rewritten {@code ipedRoot.txt} since).
     */
    @Test
    void prepareProcessRunsTheGivenInstallNotANewLookup(@TempDir Path tmp) throws Exception {
        Path reviewed = createInstall(tmp.resolve("reviewed"));
        Path current = createInstall(tmp.resolve("found-now"));
        Path evidence = Files.createDirectories(tmp.resolve("ev"));
        NewCaseRequest request = minimal(evidence, tmp.resolve("case"));
        String previous = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        try {
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, current.toString());
            assertEquals(current, ProcessingLaunchService.resolveInstallRoot(), "a new lookup finds another install");

            ProcessBuilder pb = ProcessingLaunchService.prepareProcess(request, reviewed);
            assertEquals(reviewed.toFile(), pb.directory(), "Bootstrap must run from the reviewed install");
            assertEquals(reviewed.resolve("iped.jar").toString(), pb.command().get(3));
            assertEquals(ProcessingLaunchService.resolveJava(reviewed).toString(), pb.command().get(0));

            assertThrows(LaunchException.class, () -> ProcessingLaunchService.prepareProcess(request, null),
                    "no install to launch from");
            Path noJar = Files.createDirectories(tmp.resolve("no-jar"));
            assertThrows(LaunchException.class, () -> ProcessingLaunchService.prepareProcess(request, noJar),
                    "the given folder must hold iped.jar");
        } finally {
            restore(ProcessingLaunchService.INSTALL_DIR_PROP, previous);
        }
    }

    @Test
    void launchRejectsInvalidRequest() {
        // Empty request (no sources/output) must fail fast before any process.
        NewCaseRequest invalid = new NewCaseRequest(List.of(), null, "triage", ProcessingMode.NEW, null, null,
                CommonOptions.defaults(), AdvancedOptions.none(), Map.of());
        assertThrows(LaunchException.class, () -> new ProcessingLaunchService().launch(invalid));
        assertThrows(LaunchException.class, () -> new ProcessingLaunchService().launch(invalid, Path.of("install")),
                "the request is validated before the install is even looked at");
    }

    // ------------------------------------------------------------------
    // T032 — install root of the analysis UI copied into a case
    // ------------------------------------------------------------------

    @Test
    void caseEmbeddedUiFallsBackToTheRecordedInstall(@TempDir Path tmp) throws IOException {
        Path caseUi = createCaseWithEmbeddedUi(tmp.resolve("case"));
        Path install = createInstall(tmp.resolve("install"));
        Path recorded = writeIpedRoot(tmp.resolve("home"), install.toString());
        String[] previous = saveProperties();
        try {
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(caseUi));

            assertEquals(install, ProcessingLaunchService.resolveInstallRoot(recorded),
                    "the case holds no iped.jar: the install recorded by the engine must be used");
            assertNull(ProcessingLaunchService.resolveInstallRoot(tmp.resolve("home").resolve("absent.txt")),
                    "without a recorded install the case-embedded UI has no installation");
            assertNull(ProcessingLaunchService.resolveInstallRoot(null));

            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, "  ");
            assertEquals(install, ProcessingLaunchService.resolveInstallRoot(recorded),
                    "a blank iped.install.dir is ignored");
        } finally {
            restoreProperties(previous);
        }
    }

    @Test
    void recordedRootThatIsNotAnInstallIsRejected(@TempDir Path tmp) throws IOException {
        Path caseUi = createCaseWithEmbeddedUi(tmp.resolve("case"));
        Path caseModule = caseUi.getParent();
        Path noProfiles = Files.createDirectories(tmp.resolve("no-profiles"));
        Files.createFile(noProfiles.resolve("iped.jar"));
        Path noJar = Files.createDirectories(tmp.resolve("no-jar").resolve("profiles").resolve("forensic"))
                .getParent().getParent();
        Path install = createInstall(tmp.resolve("install"));
        Path home = tmp.resolve("home");
        String[] previous = saveProperties();
        try {
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(caseUi));

            assertNull(ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, noProfiles.toString())),
                    "a folder without profiles/ is not an installation");
            assertNull(ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, noJar.toString())),
                    "a folder without iped.jar is not an installation");
            assertNull(ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, caseModule.toString())),
                    "the install root must never resolve to a case folder");
            assertNull(ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, "")), "an empty record");
            assertNull(ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, tmp.resolve("gone").toString())),
                    "a record naming a missing folder");

            // the engine writes the bare path; a trailing newline or BOM from a hand edit is tolerated
            assertEquals(install,
                    ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, "\uFEFF" + install + "\r\n")));

            assertTrue(ProcessingLaunchService.isInstallRoot(install));
            assertFalse(ProcessingLaunchService.isInstallRoot(caseModule), "a case is never an installation");
            assertFalse(ProcessingLaunchService.isInstallRoot(null));
        } finally {
            restoreProperties(previous);
        }
    }

    /**
     * The engine records an absolute path; a relative one would resolve
     * against this UI's working folder. The record must name a usable install
     * from that folder, so only the absolute-path rule can reject it.
     */
    @Test
    void relativeRecordIsNotTrustedEvenWhenItNamesAnInstall(@TempDir Path tmp) throws IOException {
        Path caseUi = createCaseWithEmbeddedUi(tmp.resolve("case"));
        Path workingDir = Path.of("").toAbsolutePath();
        Path parent = Files.isDirectory(workingDir.resolve("target")) ? workingDir.resolve("target") : workingDir;
        Path install = createInstall(Files.createTempDirectory(parent, "t032-relative-install-"));
        String[] previous = saveProperties();
        try {
            Path relative = workingDir.relativize(install);
            assertFalse(relative.isAbsolute());
            assertTrue(ProcessingLaunchService.isInstallRoot(relative),
                    "precondition: the relative record names an install from the working folder");
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(caseUi));
            Path home = tmp.resolve("home");

            assertNull(ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, relative.toString())),
                    "a relative record is not trusted");
            assertEquals(install, ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, install.toString())),
                    "the same install recorded with its absolute path is used");
        } finally {
            restoreProperties(previous);
            deleteTree(install);
        }
    }

    /**
     * V6: every processing run of any IPED installation rewrites
     * {@code ipedRoot.txt}, but this window only launches processing from an
     * installation of its own engine version; another one is reported, with
     * its version, instead of being launched.
     */
    @Test
    void recordedInstallOfAnotherEngineVersionIsNotUsed(@TempDir Path tmp) throws IOException {
        Path caseUi = createCaseWithEmbeddedUi(tmp.resolve("case"));
        Path older = createInstall(tmp.resolve("older"), "4.1.4");
        Path unknown = createInstall(tmp.resolve("unknown"), null);
        Path sameVersion = createInstall(tmp.resolve("same"),
                ProcessingLaunchService.runningEngineVersion().toUpperCase(Locale.ROOT));
        Path home = tmp.resolve("home");
        String running = ProcessingLaunchService.runningEngineVersion();
        String[] previous = saveProperties();
        try {
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(caseUi));

            Path record = writeIpedRoot(home, older.toString());
            InstallLookup lookup = ProcessingLaunchService.lookUpInstall(record);
            assertFalse(lookup.isFound(), "an install of another version must not be launched: " + lookup);
            assertNull(lookup.root());
            assertNull(lookup.profilesDir());
            assertEquals(new InstallLookup.Rejected(older, InstallLookup.Reason.ENGINE_VERSION, "4.1.4", running),
                    lookup.rejected());
            String message = ProcessingLaunchService.describeMissingInstall(record, lookup);
            assertTrue(message.contains(older.toString()) && message.contains("4.1.4") && message.contains(running),
                    "the launch error names the install found, its version and this window's: " + message);
            assertNull(ProcessingLaunchService.resolveInstallRoot(record));

            Path unknownRecord = writeIpedRoot(home, unknown.toString());
            InstallLookup noVersion = ProcessingLaunchService.lookUpInstall(unknownRecord);
            assertFalse(noVersion.isFound(), "an install whose version cannot be told is not used");
            assertEquals(InstallLookup.Reason.ENGINE_VERSION, noVersion.rejected().reason());
            assertNull(noVersion.rejected().found());
            String unknownMessage = ProcessingLaunchService.describeMissingInstall(unknownRecord, noVersion);
            assertTrue(unknownMessage.contains("unknown version") && !unknownMessage.contains("null"),
                    "an unreadable version is said so: " + unknownMessage);

            // lib/iped-engine-4.4.0-SNAPSHOT.jar against Version 4.4.0-snapshot: the case is ignored
            InstallLookup same = ProcessingLaunchService.lookUpInstall(writeIpedRoot(home, sameVersion.toString()));
            assertEquals(sameVersion, same.root());
            assertEquals(sameVersion.resolve("profiles"), same.profilesDir());
            assertNull(same.rejected());
        } finally {
            restoreProperties(previous);
        }
    }

    /**
     * V6: an install of the same version string can still bundle a Java the
     * launch command cannot run on (an upstream {@code 4.4.0-snapshot} build
     * bundles Java 11, which aborts on {@code -Djava.security.manager=allow}):
     * its bundled runtime must be the Java feature release this JVM runs.
     */
    @Test
    void recordedInstallBundlingAnotherJavaIsNotUsed(@TempDir Path tmp) throws IOException {
        Path caseUi = createCaseWithEmbeddedUi(tmp.resolve("case"));
        Path java11 = bundleJre(createInstall(tmp.resolve("java11")), "11.0.13");
        Path noRelease = bundleJre(createInstall(tmp.resolve("no-release")), null);
        String feature = Integer.toString(Runtime.version().feature());
        Path sameJava = bundleJre(createInstall(tmp.resolve("same-java")), feature + ".0.1");
        Path home = tmp.resolve("home");
        String[] previous = saveProperties();
        try {
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(caseUi));

            Path record = writeIpedRoot(home, java11.toString());
            InstallLookup lookup = ProcessingLaunchService.lookUpInstall(record);
            assertFalse(lookup.isFound(), "an install whose bundled Java cannot run the launch must not be used");
            assertEquals(new InstallLookup.Rejected(java11, InstallLookup.Reason.JAVA_VERSION, "11.0.13", feature),
                    lookup.rejected());
            String message = ProcessingLaunchService.describeMissingInstall(record, lookup);
            assertTrue(message.contains(java11.toString()) && message.contains("11.0.13"),
                    "the launch error names the install and its Java: " + message);

            InstallLookup unreadable = ProcessingLaunchService.lookUpInstall(writeIpedRoot(home, noRelease.toString()));
            assertEquals(InstallLookup.Reason.JAVA_VERSION, unreadable.rejected().reason(),
                    "a bundled Java whose version cannot be read is not trusted");
            assertNull(unreadable.rejected().found());

            InstallLookup accepted = ProcessingLaunchService.lookUpInstall(writeIpedRoot(home, sameJava.toString()));
            assertEquals(sameJava, accepted.root());
            assertEquals(ProcessingLaunchService.runningEngineVersion().toLowerCase(Locale.ROOT),
                    accepted.engineVersion().toLowerCase(Locale.ROOT));
            assertEquals(sameJava.resolve("jre").resolve("bin").resolve(javaExecutable()),
                    ProcessingLaunchService.resolveJava(sameJava), "the launch runs the bundled Java checked here");
        } finally {
            restoreProperties(previous);
        }
    }

    @Test
    void javaFeatureReleaseIsParsedFromTheReleaseFileValue() {
        assertEquals(21, ProcessingLaunchService.javaFeature("21.0.11"));
        assertEquals(11, ProcessingLaunchService.javaFeature("11.0.13"));
        assertEquals(8, ProcessingLaunchService.javaFeature("1.8.0_392"));
        assertEquals(22, ProcessingLaunchService.javaFeature("22-ea"));
        assertEquals(-1, ProcessingLaunchService.javaFeature("unknown"));
        assertEquals(-1, ProcessingLaunchService.javaFeature(""));
    }

    /**
     * {@link ProcessingLaunchService#IPED_ROOT_FILE_PROP} only moves where this
     * UI reads the record from (so the UI tests never touch the real home
     * folder); the lookup then goes through the same checks.
     */
    @Test
    void recordedRootFileCanBeRedirectedForTests(@TempDir Path tmp) throws IOException {
        Path caseUi = createCaseWithEmbeddedUi(tmp.resolve("case"));
        Path install = createInstall(tmp.resolve("install"));
        Path record = writeIpedRoot(tmp.resolve("elsewhere"), install.toString());
        String previousRecord = System.getProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP);
        String[] previous = saveProperties();
        try {
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(caseUi));
            System.setProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP, record.toString());
            assertEquals(record, ProcessingLaunchService.defaultIpedRootFile());
            InstallLookup lookup = new ProcessingLaunchService().lookUpInstall();
            assertEquals(install, lookup.root());
            assertNotNull(lookup.engineVersion(), "the lookup reports the engine version of the install found");

            System.setProperty(ProcessingLaunchService.IPED_ROOT_FILE_PROP, " ");
            assertEquals(Path.of(System.getProperty("user.home"), ".iped", "ipedRoot.txt"),
                    ProcessingLaunchService.defaultIpedRootFile(), "a blank value is ignored");
        } finally {
            restore(ProcessingLaunchService.IPED_ROOT_FILE_PROP, previousRecord);
            restoreProperties(previous);
        }
    }

    @Test
    void releaseUiAndOverrideKeepPrecedenceOverTheRecordedInstall(@TempDir Path tmp) throws IOException {
        Path release = createInstall(tmp.resolve("release"));
        Path releaseUi = Files.createDirectories(release.resolve("ui"));
        Path other = createInstall(tmp.resolve("other-install"));
        Path recorded = writeIpedRoot(tmp.resolve("home"), other.toString());
        String[] previous = saveProperties();
        try {
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(releaseUi));
            assertEquals(release, ProcessingLaunchService.resolveInstallRoot(recorded),
                    "the release UI (<root>/ui) resolves its own install first");

            Path override = Files.createDirectories(tmp.resolve("dev-root"));
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, override.toString());
            assertEquals(override, ProcessingLaunchService.resolveInstallRoot(recorded),
                    "iped.install.dir wins over everything");

            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, tmp.resolve("missing").toString());
            assertNull(ProcessingLaunchService.resolveInstallRoot(recorded),
                    "a missing iped.install.dir is authoritative: no fallback");
        } finally {
            restoreProperties(previous);
        }
    }

    @Test
    void missingInstallMessageNamesWhatWasChecked(@TempDir Path tmp) throws IOException {
        Path caseUi = createCaseWithEmbeddedUi(tmp.resolve("case"));
        Path recorded = tmp.resolve("home").resolve(".iped").resolve("ipedRoot.txt");
        String[] previous = saveProperties();
        try {
            System.clearProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
            System.setProperty(AREA_PROP, areaUrl(caseUi));
            String message = ProcessingLaunchService.describeMissingInstall(recorded);
            assertTrue(message.contains(areaUrl(caseUi)), "the checked application folder is named: " + message);
            assertFalse(message.contains("is not set"), "osgi.install.area is set: " + message);
            assertTrue(message.contains(recorded.toString()), "the checked ipedRoot.txt is named: " + message);

            System.clearProperty(AREA_PROP);
            assertTrue(ProcessingLaunchService.describeMissingInstall(recorded).contains(AREA_PROP + " is not set"));

            // the override is authoritative: the message names that folder, not the fallbacks
            Path missing = tmp.resolve("missing");
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, missing.toString());
            String overrideMessage = ProcessingLaunchService.describeMissingInstall(recorded);
            assertTrue(overrideMessage.contains(missing.toString()), "the missing override is named: " + overrideMessage);
            assertTrue(overrideMessage.contains("-D" + ProcessingLaunchService.INSTALL_DIR_PROP), overrideMessage);
            assertFalse(overrideMessage.contains("No IPED installation found"),
                    "no fallback is described for an authoritative override: " + overrideMessage);
        } finally {
            restoreProperties(previous);
        }
    }

    @Test
    void engineVersionComesFromTheEngineJarOfTheInstall(@TempDir Path tmp) throws IOException {
        Path install = createInstall(tmp.resolve("install"), null);
        assertNull(ProcessingLaunchService.engineVersion(install), "no lib/ folder");
        Path lib = Files.createDirectories(install.resolve("lib"));
        Files.createFile(lib.resolve("iped-engine-api-helper.jar"));
        Files.createFile(lib.resolve("iped-utils-4.4.0-SNAPSHOT.jar"));
        assertNull(ProcessingLaunchService.engineVersion(install), "no engine jar");
        Files.createFile(lib.resolve("iped-engine-4.4.0-SNAPSHOT.jar"));
        assertEquals("4.4.0-SNAPSHOT", ProcessingLaunchService.engineVersion(install));
        assertNull(ProcessingLaunchService.engineVersion(null));
        assertNotNull(ProcessingLaunchService.runningEngineVersion());
    }

    /** A processed case as {@code Manager.prepareOutputFolder} lays it out, with the UI copied into it. */
    private static Path createCaseWithEmbeddedUi(Path caseDir) throws IOException {
        Path module = Files.createDirectories(caseDir.resolve("iped"));
        Files.createDirectories(module.resolve("lib"));
        Files.createDirectories(module.resolve("conf"));
        Files.createDirectories(module.resolve("profile"));
        Files.writeString(module.resolve("IPEDConfig.txt"), "enableHash = true\n", StandardCharsets.UTF_8);
        return Files.createDirectories(module.resolve("ui"));
    }

    /**
     * A minimal IPED installation this window can launch processing from:
     * {@code iped.jar}, a {@code profiles/} folder and the engine jar of the
     * running version (no bundled Java: the launch would run this JVM's).
     */
    private static Path createInstall(Path root) throws IOException {
        return createInstall(root, ProcessingLaunchService.runningEngineVersion());
    }

    /** {@link #createInstall(Path)} with {@code lib/iped-engine-<engineVersion>.jar}, or no {@code lib/} for null. */
    private static Path createInstall(Path root, String engineVersion) throws IOException {
        Files.createDirectories(root.resolve("profiles").resolve("forensic"));
        Files.createFile(root.resolve("iped.jar"));
        if (engineVersion != null) {
            Files.createFile(Files.createDirectories(root.resolve("lib")).resolve("iped-engine-" + engineVersion + ".jar"));
        }
        return root;
    }

    /**
     * Adds a bundled Java runtime to {@code install}: the java launcher (an
     * empty file) and, unless {@code javaVersion} is null, a {@code release}
     * file the way JDK images write it.
     */
    private static Path bundleJre(Path install, String javaVersion) throws IOException {
        Path jre = Files.createDirectories(install.resolve("jre"));
        Files.createFile(Files.createDirectories(jre.resolve("bin")).resolve(javaExecutable()));
        if (javaVersion != null) {
            Files.writeString(jre.resolve("release"),
                    "IMPLEMENTOR=\"Test\"\nJAVA_RUNTIME_VERSION=\"" + javaVersion + "+1\"\nJAVA_VERSION=\"" + javaVersion
                            + "\"\n",
                    StandardCharsets.UTF_8);
        }
        return install;
    }

    private static String javaExecutable() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /** Writes {@code <home>/.iped/ipedRoot.txt} the way the engine does (UTF-8 bytes of the path). */
    private static Path writeIpedRoot(Path home, String content) throws IOException {
        Path file = Files.createDirectories(home.resolve(".iped")).resolve("ipedRoot.txt");
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /** Equinox form of {@code osgi.install.area}: {@code file:/C:/dir/} on Windows, {@code file:/dir/} elsewhere. */
    private static String areaUrl(Path dir) {
        String path = dir.toAbsolutePath().toString().replace('\\', '/');
        return "file:" + (path.startsWith("/") ? "" : "/") + path + "/";
    }

    private static String[] saveProperties() {
        return new String[] { System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP),
                System.getProperty(AREA_PROP) };
    }

    private static void restoreProperties(String[] previous) {
        restore(ProcessingLaunchService.INSTALL_DIR_PROP, previous[0]);
        restore(AREA_PROP, previous[1]);
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
}
