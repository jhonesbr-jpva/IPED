package iped.rcp.core.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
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
 * Same package as the class under test so the package-visible helpers are
 * reachable without widening their visibility.
 */
class ProcessingLaunchServiceTest {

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

    private static void restore(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
}
