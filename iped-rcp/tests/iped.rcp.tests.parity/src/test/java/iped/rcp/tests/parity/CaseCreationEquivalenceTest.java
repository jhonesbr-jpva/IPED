package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.processing.AdvancedOptions;
import iped.rcp.core.processing.CommonOptions;
import iped.rcp.core.processing.DataSourceEntry;
import iped.rcp.core.processing.NewCaseRequest;
import iped.rcp.core.processing.ProcessingLaunchService;
import iped.rcp.core.processing.ProcessingMode;
import iped.rcp.core.processing.WizardLaunchAccess;

/**
 * T012 (US1, FR-013/SC-004): engine equivalence of case creation. A case
 * created through the New Case wizard's launch path ({@link NewCaseRequest}
 * &rarr; {@code BootstrapCommandBuilder} &rarr; {@link ProcessingLaunchService},
 * that is the very process the UI spawns) and a case created by the direct CLI
 * ({@code java -Djava.security.manager=allow -jar iped.jar -d <evidence> -o <out> -profile <p>},
 * as {@code iped.bat}/{@code iped.exe} run it), with the same profile and
 * evidence, must hold the same universe of items, categories and indexed
 * fields (contracts/new-case-wizard.contract.md, processing-launch.contract.md).
 *
 * <h2>Opt-in</h2>
 * Runs only when {@code -Diped.install.dir} points to a processing release
 * (absolute path of the folder holding {@code iped.jar}); skipped otherwise, as
 * on CI. Run it alone with:
 *
 * <pre>
 * mvn -B -f iped-rcp/pom.xml clean verify -Diped.install.dir=&lt;release&gt; \
 *     -Dtest=CaseCreationEquivalenceTest -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * Cost: two processings of about a minute each and about 1.3 GB of temporary
 * disk per case (a case folder carries a copy of the release).
 * {@code -Diped.test.keep=true} keeps the work folder (evidence, both cases,
 * console and processing logs); {@code -Diped.test.processing.timeout.minutes}
 * bounds each run (default {@value #DEFAULT_TIMEOUT_MINUTES}).
 *
 * <h2>Profile</h2>
 * Built-in {@value #PROFILE}: on top of the root configuration it inherits
 * ({@code enableHash}, {@code processFileSignatures}, {@code enableFileParsing},
 * {@code expandContainers}, {@code indexFileContents}, thumbnails, language
 * detection, regex, graph), its own {@code CategoriesToExpand.txt} expands
 * <em>Compressed Archives</em>, so the zip becomes subitems. {@code triage}
 * turns off container expansion, hashing and signature detection (the
 * quickstart results note it does not expand a RAR), and {@code fastmode} also
 * turns off parsing and content indexing: both would leave the zip unexpanded
 * and the items without the hash of the identity key. {@code pedo} adds slow
 * AI tasks and {@code blind} exports files. {@value #PROFILE} is also the
 * profile of the quickstart V1 wizard run.
 *
 * <h2>Harness additions</h2>
 * Applied identically to both runs; none of them reaches the case:
 * <ul>
 * <li>{@code --nogui}: console progress instead of the progress window (the
 * wizard itself never passes it, FR-010);</li>
 * <li>{@code -log <work>/<run>-processing.log}: keeps the processing log out of
 * the release ({@code <release>/log/} by default). The wizard run sets it in
 * the {@link AdvancedOptions#logFile()} of its request, which
 * {@code BootstrapCommandBuilder} maps to {@code -log}; the New Case wizard of
 * the UI has no such field and builds its request with
 * {@link AdvancedOptions#none()}, so its runs log to {@code <release>/log/}.
 * The CLI run types it;</li>
 * <li>{@code -splash:<missing file>}, a java launcher option before
 * {@code -jar}: overrides the jar's {@code SplashScreen-Image}, so no splash
 * window opens. The launcher consumes it, so Bootstrap does not forward it to
 * the processing JVM;</li>
 * <li>{@code -Djava.io.tmpdir=<work>/tmp-<run>}, plus the {@code TMP},
 * {@code TEMP} and {@code TMPDIR} environment variables: keep the temp files
 * inside the work folder, even when a run is killed. Bootstrap forwards the
 * property to the processing JVM; the environment covers the child processes
 * it does not configure, such as the Neo4j JVM of the graph step (which would
 * otherwise leave a JNA library in the system temp) and native tools.</li>
 * </ul>
 * Every other token of the wizard run, and its working directory (the install
 * root), comes from {@code ProcessingLaunchService.prepareProcess}, exactly as
 * in the UI. The CLI run is assembled independently from the literal CLI syntax
 * and runs from the work folder, like a shell. Both case folders are siblings,
 * so the case-relative evidence path ({@code dataSourcePath}) is comparable.
 *
 * <h2>Comparison</h2>
 * {@link CaseIndexSnapshot} reads both indexes with plain Lucene and compares
 * the item and document counts, the index schema (every field name with its
 * index options), the category counts, the set of items keyed by
 * {@code /<path relative to the evidence root> #<hash>}, and per item every
 * stored value, the parent relation, the timeline and the indexed content
 * terms. Its Javadoc lists the few exclusions and why each one is
 * nondeterministic. Before comparing, both cases are checked against the known
 * evidence (every file and the zip entry present with the expected MD5,
 * keywords indexed), so the equivalence cannot hold vacuously.
 *
 * <h2>Side effects outside the work folder</h2>
 * A processing also writes the embedded Python's bytecode caches
 * ({@code __pycache__} under the release's {@code scripts/}) and
 * {@code ~/.iped/ipedRoot.txt} (the last install root used). The test removes
 * the {@code __pycache__} folders that did not exist before it started and
 * restores {@code ipedRoot.txt}, also on failure.
 */
class CaseCreationEquivalenceTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CaseCreationEquivalenceTest.class);

    /** Built-in profile used by both runs (see the class Javadoc for the choice). */
    static final String PROFILE = "forensic";

    static final String KEEP_PROP = "iped.test.keep";
    static final String TIMEOUT_PROP = "iped.test.processing.timeout.minutes";
    static final long DEFAULT_TIMEOUT_MINUTES = 20;

    private static final String WIZARD = "wizard";
    private static final String CLI = "cli";
    private static final int MAX_REPORTED_DIFFERENCES = 80;

    @Test
    void wizardLaunchPathCreatesCaseEquivalentToDirectCli() throws Exception {
        Path installRoot = installRootOrSkip();
        assertTrue(Files.isDirectory(installRoot.resolve("profiles").resolve(PROFILE)),
                "built-in profile '" + PROFILE + "' missing in " + installRoot);
        Duration timeout = Duration.ofMinutes(Long.getLong(TIMEOUT_PROP, DEFAULT_TIMEOUT_MINUTES));

        Path work = Files.createTempDirectory("iped-t012-").toRealPath();
        try (PycacheGuard pycache = PycacheGuard.snapshot(installRoot);
                IpedRootFileGuard ipedRoot = IpedRootFileGuard.snapshot(installRoot)) {
            Path evidence = work.resolve("evidence");
            Map<String, String> expectedMd5 = EquivalenceEvidence.create(evidence);

            ProcessingRun wizard = runWizardLaunchPath(evidence, work, timeout);
            assertSucceeded(wizard);
            ProcessingRun cli = runDirectCli(installRoot, evidence, work, timeout);
            assertSucceeded(cli);

            CaseIndexSnapshot wizardCase = readCase(wizard, work.resolve(caseFolder(WIZARD)));
            CaseIndexSnapshot cliCase = readCase(cli, work.resolve(caseFolder(CLI)));
            assertProcessedEvidence(cliCase, CLI, expectedMd5);
            assertProcessedEvidence(wizardCase, WIZARD, expectedMd5);

            List<String> differences = CaseIndexSnapshot.differences(cliCase, CLI, wizardCase, WIZARD);
            LOGGER.info("Profile {}: wizard run {} s, CLI run {} s", PROFILE, wizard.elapsed.toMillis() / 1000.0,
                    cli.elapsed.toMillis() / 1000.0);
            LOGGER.info("Compared {} items in {} Lucene docs, {} index fields, {} item fields (stored values plus "
                    + "parent/content/timeline entries), categories {}; excluded fields {} (plus 'accessed' of live "
                    + "file-system items); {} differences",
                    cliCase.itemCount(), cliCase.totalDocs, cliCase.fieldSchema.size(),
                    cliCase.comparedFieldCount(), cliCase.categoryCounts,
                    CaseIndexSnapshot.EXCLUDED_FIELDS.keySet(), differences.size());
            assertTrue(differences.isEmpty(), () -> report(differences));
        } finally {
            cleanUp(work);
        }
    }

    /** Wizard launch path: the request the wizard builds, through the exact UI process preparation. */
    private static ProcessingRun runWizardLaunchPath(Path evidence, Path work, Duration timeout) throws Exception {
        Path processingLog = work.resolve(WIZARD + "-processing.log");
        NewCaseRequest request = new NewCaseRequest(List.of(DataSourceEntry.of(evidence)),
                work.resolve(caseFolder(WIZARD)), PROFILE, ProcessingMode.NEW, null, null, CommonOptions.defaults(),
                new AdvancedOptions(null, List.of(), List.of(), processingLog, false, null), Map.of());
        ProcessBuilder builder = withHarness(WizardLaunchAccess.prepareProcess(request), work, WIZARD);
        return ProcessingRun.run(WIZARD, builder, work.resolve(WIZARD + "-console.log"), processingLog, timeout);
    }

    /** Direct CLI: the command a user types (iped.bat / iped.exe), built independently of the wizard code. */
    private static ProcessingRun runDirectCli(Path installRoot, Path evidence, Path work, Duration timeout)
            throws Exception {
        Path processingLog = work.resolve(CLI + "-processing.log");
        List<String> command = List.of(cliJava(installRoot).toString(), "-Djava.security.manager=allow", "-jar",
                installRoot.resolve("iped.jar").toString(), "-d", evidence.toString(), "-o",
                work.resolve(caseFolder(CLI)).toString(), "-profile", PROFILE, "-log", processingLog.toString());
        ProcessBuilder builder = withHarness(new ProcessBuilder(command).directory(work.toFile()), work, CLI);
        return ProcessingRun.run(CLI, builder, work.resolve(CLI + "-console.log"), processingLog, timeout);
    }

    /** Adds the harness options of the class Javadoc to {@code builder}; identical for both runs. */
    private static ProcessBuilder withHarness(ProcessBuilder builder, Path work, String run) throws IOException {
        Path tempDir = Files.createDirectories(work.resolve("tmp-" + run));
        List<String> command = new ArrayList<>(builder.command());
        command.add(1, "-splash:" + work.resolve("no-splash.png"));
        command.add(2, "-Djava.io.tmpdir=" + tempDir);
        command.add("--nogui");
        builder.command(command);
        // Child processes that Bootstrap does not configure (e.g. the Neo4j JVM of the graph step,
        // native tools) take their default temp folder from the environment.
        for (String variable : List.of("TMP", "TEMP", "TMPDIR")) {
            builder.environment().put(variable, tempDir.toString());
        }
        return builder;
    }

    /** The java of a CLI user: the release's bundled JRE (as iped.bat/iped.exe use it), else the system Java. */
    private static Path cliJava(Path installRoot) {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path bundled = installRoot.resolve("jre").resolve("bin").resolve(exe);
        return Files.isRegularFile(bundled) ? bundled : Path.of(System.getProperty("java.home"), "bin", exe);
    }

    private static String caseFolder(String run) {
        return "case-" + run;
    }

    private static Path installRootOrSkip() {
        String value = System.getProperty(ProcessingLaunchService.INSTALL_DIR_PROP);
        assumeTrue(value != null && !value.isBlank(),
                "-D" + ProcessingLaunchService.INSTALL_DIR_PROP + " not set, skipping the equivalence test");
        Path root = Path.of(value.trim()).toAbsolutePath().normalize();
        assumeTrue(Files.isRegularFile(root.resolve("iped.jar")),
                "no iped.jar in " + root + ", skipping the equivalence test");
        return root;
    }

    private static void assertSucceeded(ProcessingRun run) {
        if (!run.succeeded()) {
            fail(run.failureReport());
        }
    }

    private static CaseIndexSnapshot readCase(ProcessingRun run, Path output) throws IOException {
        Path index = output.resolve("iped").resolve("index");
        if (!Files.isDirectory(index)) {
            fail("No case index at " + index + " although processing run [" + run.label + "] exited with 0.\n"
                    + run.logTails());
        }
        return CaseIndexSnapshot.read(index);
    }

    /** Guards against a vacuous equivalence: each case must reflect the known evidence. */
    private static void assertProcessedEvidence(CaseIndexSnapshot snapshot, String label,
            Map<String, String> expectedMd5) {
        expectedMd5.forEach((path, md5) -> assertTrue(snapshot.hasItem(path, md5), () -> label
                + " case has no item /" + path + " with MD5 " + md5 + "; items: " + snapshot.items.keySet()));
        assertTrue(snapshot.contentHasTerm(EquivalenceEvidence.REPORT, EquivalenceEvidence.KEYWORD),
                () -> label + " case did not index '" + EquivalenceEvidence.KEYWORD + "' in "
                        + EquivalenceEvidence.REPORT);
        assertTrue(snapshot.contentHasTerm(EquivalenceEvidence.ZIP_ENTRY, EquivalenceEvidence.ZIP_KEYWORD),
                () -> label + " case did not index '" + EquivalenceEvidence.ZIP_KEYWORD + "' in the zip entry "
                        + EquivalenceEvidence.ZIP_ENTRY);
    }

    private static String report(List<String> differences) {
        StringBuilder text = new StringBuilder("The case created through the wizard launch path differs from the CLI ")
                .append("case (profile ").append(PROFILE).append(", ").append(differences.size())
                .append(" differences):");
        differences.stream().limit(MAX_REPORTED_DIFFERENCES).forEach(d -> text.append("\n  - ").append(d));
        if (differences.size() > MAX_REPORTED_DIFFERENCES) {
            text.append("\n  ... ").append(differences.size() - MAX_REPORTED_DIFFERENCES).append(" more");
        }
        return text.append("\nRe-run with -D").append(KEEP_PROP).append("=true to keep both cases.").toString();
    }

    private static void cleanUp(Path work) {
        String keep = System.getProperty(KEEP_PROP);
        if (keep != null && !keep.isBlank() && !"false".equalsIgnoreCase(keep.trim())) {
            LOGGER.info("Kept the work folder {} ({}={})", work, KEEP_PROP, keep);
            return;
        }
        try {
            deleteRecursively(work);
        } catch (IOException e) {
            LOGGER.warn("Could not delete the work folder {}: {}", work, e.toString());
        }
    }

    /** Deletes {@code root} and its content, retrying for files transiently locked on Windows. */
    static void deleteRecursively(Path root) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 5 && Files.exists(root); attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            last = deleteTree(root);
        }
        if (Files.exists(root)) {
            throw last != null ? last : new IOException("Could not delete " + root);
        }
    }

    /** One deletion pass; returns the first failure (or {@code null}) instead of stopping at it. */
    private static IOException deleteTree(Path root) throws IOException {
        IOException[] firstFailure = new IOException[1];
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                delete(dir);
                return FileVisitResult.CONTINUE;
            }

            private void delete(Path path) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    if (firstFailure[0] == null) {
                        firstFailure[0] = e;
                    }
                }
            }
        });
        return firstFailure[0];
    }

    /**
     * Removes the {@code __pycache__} folders that the processing JVM's embedded
     * Python writes into the release (its {@code scripts/} modules), keeping the
     * ones that existed before the test.
     */
    static final class PycacheGuard implements AutoCloseable {

        private static final String PYCACHE = "__pycache__";

        private final Path installRoot;
        private final Set<Path> existing;

        private PycacheGuard(Path installRoot, Set<Path> existing) {
            this.installRoot = installRoot;
            this.existing = existing;
        }

        static PycacheGuard snapshot(Path installRoot) throws IOException {
            return new PycacheGuard(installRoot, find(installRoot));
        }

        @Override
        public void close() throws IOException {
            for (Path dir : find(installRoot)) {
                if (!existing.contains(dir)) {
                    deleteRecursively(dir);
                    LOGGER.info("Removed {} written into the release by the processing runs", dir);
                }
            }
        }

        private static Set<Path> find(Path root) throws IOException {
            Set<Path> found = new HashSet<>();
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.getFileName() != null && PYCACHE.equals(dir.getFileName().toString())) {
                        found.add(dir);
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    // the release is shared: other tests may delete their files meanwhile
                    return FileVisitResult.CONTINUE;
                }
            });
            return found;
        }
    }

    /**
     * Restores {@code ~/.iped/ipedRoot.txt}, which every processing overwrites
     * with its install root ({@code Configuration.saveIpedRoot}): its content
     * and its modification time, also when the processing wrote the same
     * content again (audit of the wave 4 integration, 2026-12-12). Left alone
     * when someone else changed it meanwhile (it then names another root).
     */
    static final class IpedRootFileGuard implements AutoCloseable {

        private static final Path FILE = Path.of(System.getProperty("user.home"), ".iped", "ipedRoot.txt");

        private final Path installRoot;
        private final byte[] previous; // null when the file did not exist
        private final FileTime previousTime; // null when the file did not exist

        private IpedRootFileGuard(Path installRoot, byte[] previous, FileTime previousTime) {
            this.installRoot = installRoot;
            this.previous = previous;
            this.previousTime = previousTime;
        }

        static IpedRootFileGuard snapshot(Path installRoot) throws IOException {
            if (!Files.isRegularFile(FILE)) {
                return new IpedRootFileGuard(installRoot, null, null);
            }
            FileTime time = Files.getLastModifiedTime(FILE);
            return new IpedRootFileGuard(installRoot, Files.readAllBytes(FILE), time);
        }

        @Override
        public void close() {
            try {
                byte[] current = Files.isRegularFile(FILE) ? Files.readAllBytes(FILE) : null;
                if (Arrays.equals(previous, current)) {
                    // written again with the same content: the date goes back too
                    restoreTime();
                    return;
                }
                if (current != null && !namesInstallRoot(current)) {
                    LOGGER.warn("{} was changed by another process during the test; left as is", FILE);
                    return;
                }
                if (previous == null) {
                    Files.deleteIfExists(FILE);
                } else {
                    Files.write(FILE, previous);
                    restoreTime();
                }
            } catch (NoSuchFileException e) {
                LOGGER.debug("{} vanished meanwhile", FILE, e);
            } catch (IOException e) {
                LOGGER.warn("Could not restore {}: {}", FILE, e.toString());
            }
        }

        private void restoreTime() throws IOException {
            if (previousTime != null && !previousTime.equals(Files.getLastModifiedTime(FILE))) {
                Files.setLastModifiedTime(FILE, previousTime);
            }
        }

        private boolean namesInstallRoot(byte[] content) {
            try {
                return Files.isSameFile(Path.of(new String(content, StandardCharsets.UTF_8).trim()), installRoot);
            } catch (IOException | InvalidPathException e) {
                return false;
            }
        }
    }
}
