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
import java.util.List;
import java.util.Map;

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
 * {@code ~/.iped/ipedRoot.txt}, accepted only when it holds {@code iped.jar}
 * and {@code profiles/}. Those tests pass their own {@code ipedRoot.txt} in a
 * temporary folder (never the real home folder) and restore the system
 * properties they change.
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

    @Test
    void resolveInstallRootHonoursOverride(@TempDir Path tmp) throws IOException {
        Path root = Files.createDirectories(tmp.resolve("iped-root"));
        String previous = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        try {
            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, root.toString());
            assertEquals(root, ProcessingLaunchService.resolveInstallRoot());

            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, tmp.resolve("does-not-exist").toString());
            assertNull(ProcessingLaunchService.resolveInstallRoot(), "non-existent override resolves to null");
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

    @Test
    void launchRejectsInvalidRequest() {
        // Empty request (no sources/output) must fail fast before any process.
        NewCaseRequest invalid = new NewCaseRequest(List.of(), null, "triage", ProcessingMode.NEW, null, null,
                CommonOptions.defaults(), AdvancedOptions.none(), Map.of());
        assertThrows(LaunchException.class, () -> new ProcessingLaunchService().launch(invalid));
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
            assertNull(ProcessingLaunchService.resolveInstallRoot(writeIpedRoot(home, "relative/install")),
                    "a relative record is not trusted");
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

            System.setProperty(ProcessingLaunchService.INSTALL_DIR_PROP, tmp.resolve("missing").toString());
            assertTrue(ProcessingLaunchService.describeMissingInstall(recorded)
                    .contains("-D" + ProcessingLaunchService.INSTALL_DIR_PROP));
        } finally {
            restoreProperties(previous);
        }
    }

    @Test
    void engineVersionComesFromTheEngineJarOfTheInstall(@TempDir Path tmp) throws IOException {
        Path install = createInstall(tmp.resolve("install"));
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

    /** A minimal IPED installation: {@code iped.jar} and a {@code profiles/} folder. */
    private static Path createInstall(Path root) throws IOException {
        Files.createDirectories(root.resolve("profiles").resolve("forensic"));
        Files.createFile(root.resolve("iped.jar"));
        return root;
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
