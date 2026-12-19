package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.apache.tika.io.TemporaryResources;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.config.ConfigurationDirectory;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.LocalConfig;
import iped.engine.config.LocalConfig.RunTempFolder;
import iped.engine.data.Item;
import iped.io.SeekableInputStream;
import iped.rcp.core.items.ExternalOpenPolicy;
import iped.rcp.core.session.EngineTempFolder;
import iped.rcp.core.session.SessionTempFiles;
import iped.rcp.progress.AnalysisUiLauncherAccess;
import iped.rcp.viewers.text.TextDocument;
import iped.utils.FileInputStreamFactory;
import iped.utils.SeekableFileInputStream;
import iped.utils.SeekableInputStreamFactory;

/**
 * T229 (inventory CI-12; research R18): the temporary files of the JVM of the
 * analysis UI, in the mold of the {@code RunTempFolderProbe} of T213. A child
 * JVM ({@link Probe}, through {@link ChildJvm}) loads the
 * {@code LocalConfig.txt} of a case as the session of the UI does
 * ({@code ConfigurationManager} and {@code LocalConfig}, the first resource of
 * which decides the session folder), hands the folders over as the UI does
 * (the boot, {@code LifeCycle}: {@link EngineTempFolder#deleteRunFolderOfTheLauncherAfterExit()};
 * the case open, {@code CaseSessionService}: {@link EngineTempFolder#deleteAfterExit()})
 * and creates the temporary files of the JDK ({@code File.createTempFile},
 * {@code Files.createTempFile}), of Tika ({@code TemporaryResources}) and of
 * the RCP itself: the text of the Text viewer ({@link TextDocument}), a file
 * of {@link SessionTempFiles} (the state and the case information of the
 * report) and the copies of {@link ExternalOpenPolicy#prepareFile} (an item
 * read through a stream, and a file of its own with another extension; a file
 * of its own with the extension of its type is handed over itself,
 * read-only).
 *
 * <ul>
 * <li>With the run folder on the command line, built by the harness through
 * the launcher of the "open analysis" button ({@code AnalysisUiLauncher},
 * the same options the shims give; the {@code iped-app} of the harness is the
 * one of the release, without the shim of this change, which
 * {@code SearchAppLauncherTest} covers): everything goes to that folder, which
 * the {@code LocalConfig} adopts, and the folder is gone once the child
 * ended; another {@code iped-temp} folder next to it stays.</li>
 * <li>The {@code ui/iped-ui} launcher run directly (no folder on the command
 * line; the temporary folder of the system stands in a folder of the test):
 * the temporary files of the RCP go to the session folder that the
 * {@code LocalConfig} creates under the {@code indexTemp}, those of the JDK and
 * of Tika to the temporary folder the JVM started with (divergence DV-138),
 * and the session folder is gone once the child ended.</li>
 * </ul>
 * Neither JVM warns about its temporary folder.
 */
class UiRunTempFolderTest {

    /** How long a child is given (it opens no case: a few seconds). */
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(3);

    /** How long the helper is given to delete a folder once the child ended. */
    private static final long GONE_TIMEOUT_MILLIS = 90_000;

    private static final Pattern RUN_FOLDER_NAME = Pattern.compile("iped-temp-?\\d+");

    @TempDir
    Path work;

    @Test
    void withTheRunFolderOnTheCommandLineEverythingGoesThereAndTheFolderGoesAtTheEnd() throws Exception {
        Path indexTemp = work.resolve("index temp");
        Path system = Files.createDirectories(work.resolve("system temp"));
        File caseRoot = caseWithIndexTemp(indexTemp.toString());
        RunTempFolder runTemp = AnalysisUiLauncherAccess.createRunTempFolder(caseRoot, system.toFile());
        assertNotNull(runTemp, "a run folder under the indexTemp of the case");
        List<String> command = AnalysisUiLauncherAccess.command(new File(caseRoot, "iped/ui/iped-ui.exe"), caseRoot,
                runTemp, system.toFile());
        int vmargs = command.indexOf("-vmargs");
        assertEquals("--launcher.appendVmargs", command.get(vmargs - 1));
        List<String> options = command.subList(vmargs + 1, command.size());
        Path folder = runTemp.folder().toPath().toRealPath();
        assertEquals(indexTemp.toRealPath(), folder.getParent());
        Path decoy = Files.createDirectory(indexTemp.resolve("iped-temp7777"));

        Map<String, String> values = runProbe(caseRoot, system, options);

        for (String key : List.of("io", "nio", "tika", "text", "rcp", "copy", "copyOtherExtension", "indexerTemp",
                "session", "tmpdir", "launcherRunFolder", "handedOverAtBoot", "handedOverAtOpen")) {
            assertEquals(folder, real(values.get(key)), key + " " + values);
        }
        assertEquals(system.toRealPath(), real(values.get("basetmpdir")));
        assertEquals("true", values.get("ownReadOnly"), "a file of its own, read-only: " + values);
        assertEquals("true", values.get("ownItself"), "a file of its own, handed over itself: " + values);
        // the LocalConfig adopted the folder: no other one under the indexTemp or the base folder
        assertEquals(List.of(decoy.getFileName().toString(), folder.getFileName().toString()).stream().sorted()
                .toList(), runFolders(indexTemp));
        assertEquals(List.of(), runFolders(system));
        assertEquals(List.of(), names(system), "nothing in the temporary folder of the system");

        assertGone(folder);
        assertTrue(Files.isDirectory(decoy), "another engine folder stays");
        assertEquals(List.of(decoy.getFileName().toString()), runFolders(indexTemp));
        awaitNoReaperFolders(indexTemp);
    }

    @Test
    void directlyTheTemporaryFilesOfTheRcpGoToTheSessionFolderAndThoseOfTheJdkStayInTheSystemOne() throws Exception {
        Path indexTemp = work.resolve("index temp");
        Path system = Files.createDirectories(work.resolve("system temp"));
        File caseRoot = caseWithIndexTemp(indexTemp.toString());

        Map<String, String> values = runProbe(caseRoot, system, List.of());

        Path session = real(values.get("session"));
        assertEquals(indexTemp.toRealPath(), session.getParent(), "the session folder under the indexTemp");
        assertTrue(RUN_FOLDER_NAME.matcher(session.getFileName().toString()).matches(), session.toString());
        for (String key : List.of("text", "rcp", "copy", "copyOtherExtension", "indexerTemp", "tmpdir",
                "handedOverAtOpen")) {
            assertEquals(session, real(values.get(key)), key + " " + values);
        }
        assertEquals("", values.get("launcherRunFolder"), "no run folder of a launcher");
        assertEquals("", values.get("handedOverAtBoot"));
        // the residue of DV-138: what relies on the folder the JVM started with
        for (String key : List.of("io", "nio", "tika")) {
            assertEquals(system.toRealPath(), real(values.get(key)), key + " " + values);
        }
        assertEquals(system.toRealPath(), real(values.get("basetmpdir")));
        assertEquals(List.of(), names(system), "the probe deleted what it wrote there");

        assertGone(session);
        assertEquals(List.of(), runFolders(indexTemp));
        awaitNoReaperFolders(indexTemp);
    }

    /** A case folder whose {@code iped/LocalConfig.txt} has {@code indexTemp = <value>}. */
    private File caseWithIndexTemp(String value) throws IOException {
        Path caseRoot = work.resolve("case");
        Path localConfig = Files.createDirectories(caseRoot.resolve("iped")).resolve(LocalConfig.CONFIG_FILE);
        Files.writeString(localConfig, "indexTemp = " + value + "\r\nindexTempOnSSD = true\r\nnumThreads = default\r\n",
                StandardCharsets.UTF_8);
        return caseRoot.toFile();
    }

    /**
     * Runs the probe with {@code options} on the command line and the folder
     * {@code system} as the temporary folder the JVM starts with (the one of
     * the system, which the options replace when they have a run folder).
     */
    private Map<String, String> runProbe(File caseRoot, Path system, List<String> options) throws Exception {
        List<String> jvmOptions = new ArrayList<>();
        if (options.stream().noneMatch(option -> option.startsWith("-Djava.io.tmpdir="))) {
            jvmOptions.add("-Djava.io.tmpdir=" + system);
        }
        jvmOptions.addAll(options);
        Path files = Files.createDirectories(work.resolve("item files"));
        List<String> output = ChildJvm.run(Probe.class, CHILD_TIMEOUT, Map.of(), jvmOptions,
                new File(caseRoot, "iped/" + LocalConfig.CONFIG_FILE).getAbsolutePath(), files.toString());
        String joined = String.join("\n", output);
        assertFalse(joined.contains("java.io.tmpdir directory does not exist"), joined);
        Map<String, String> values = new HashMap<>();
        for (String line : output) {
            if (line.startsWith(Probe.PREFIX)) {
                int equals = line.indexOf('=');
                values.put(line.substring(Probe.PREFIX.length(), equals), line.substring(equals + 1));
            }
        }
        assertTrue(values.containsKey("session"), joined);
        return values;
    }

    private static Path real(String path) throws IOException {
        assertNotNull(path);
        return Path.of(path).toRealPath();
    }

    /** Waits for {@code folder} to be deleted by the helper process once the child ended. */
    private static void assertGone(Path folder) throws InterruptedException {
        long deadline = System.currentTimeMillis() + GONE_TIMEOUT_MILLIS;
        while (Files.exists(folder) && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
        }
        assertFalse(Files.exists(folder), "the folder goes once the JVM ended: " + folder);
    }

    private static List<String> runFolders(Path dir) throws IOException {
        return names(dir).stream().filter(name -> RUN_FOLDER_NAME.matcher(name).matches()).toList();
    }

    /** Waits for the helper to delete the folder of its class, which it deletes last. */
    private static void awaitNoReaperFolders(Path dir) throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + GONE_TIMEOUT_MILLIS;
        while (!reaperFolders(dir).isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
        }
        assertEquals(List.of(), reaperFolders(dir), "the folder of the helper class goes too");
    }

    private static List<String> reaperFolders(Path dir) throws IOException {
        return names(dir).stream().filter(name -> name.startsWith("iped-rcp-reaper")).toList();
    }

    private static List<String> names(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(dir)) {
            return children.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    /**
     * The child JVM: {@code args[0]} is the {@code LocalConfig.txt} of the
     * case, {@code args[1]} a folder for the files of the items. Prints one
     * {@value #PREFIX}{@code key=value} line per result.
     */
    static final class Probe {

        static final String PREFIX = "T229 ";

        private static final byte[] CONTENT = "the content of an item\n".getBytes(StandardCharsets.UTF_8);

        public static void main(String[] args) throws Exception {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            // the boot of the UI (LifeCycle) hands the run folder of the launcher over first
            print(out, "launcherRunFolder", EngineTempFolder.runFolderOfTheLauncher().map(Path::toString).orElse(""));
            print(out, "handedOverAtBoot",
                    EngineTempFolder.deleteRunFolderOfTheLauncherAfterExit().map(Path::toString).orElse(""));

            // the case open loads the engine configuration of the case (Configuration.loadConfigurables)
            ConfigurationManager manager = ConfigurationManager
                    .createInstance(new ConfigurationDirectory(Path.of(args[0])));
            LocalConfig local = new LocalConfig();
            manager.addObject(local);
            manager.loadConfig(local);
            print(out, "handedOverAtOpen", EngineTempFolder.deleteAfterExit().map(Path::toString).orElse(""));
            print(out, "indexerTemp", local.getIndexerTemp());
            print(out, "session", SessionTempFiles.folder());
            print(out, "tmpdir", System.getProperty("java.io.tmpdir"));
            print(out, "basetmpdir", System.getProperty(LocalConfig.SYS_PROP_BASE_TMPDIR));

            // the JDK and Tika
            File io = File.createTempFile("probe-io-", ".tmp");
            Path nio = Files.createTempFile("probe-nio-", ".tmp");
            print(out, "io", io.getParentFile());
            print(out, "nio", nio.getParent());
            try (TemporaryResources resources = new TemporaryResources()) {
                print(out, "tika", resources.createTempFile().getParent());
            }
            Files.delete(io.toPath());
            Files.delete(nio);

            // the RCP: the text of the Text viewer, a file of the report, the copies of an external open
            Path session = SessionTempFiles.folder();
            List<String> before = textFiles(session);
            try (TextDocument.Builder builder = TextDocument.builder(null)) {
                List<String> after = textFiles(session);
                after.removeAll(before);
                print(out, "text", after.size() == 1 ? session.toString() : "new text files " + after);
            }
            Path rcp = SessionTempFiles.createFile("report", ".iped");
            print(out, "rcp", rcp.getParent());
            Files.delete(rcp);

            Item streamed = new Item();
            streamed.setType("txt");
            streamed.setIdInDataSource("item");
            streamed.setInputStreamFactory(new MemoryFactory());
            File copy = ExternalOpenPolicy.prepareFile(streamed);
            check(copy, ".txt");
            print(out, "copy", copy.getParentFile());

            Path files = Path.of(args[1]);
            Files.write(files.resolve("own.bin"), CONTENT);
            Files.write(files.resolve("own.txt"), CONTENT);
            File otherExtension = ExternalOpenPolicy.prepareFile(ownFile(files, "own.bin"));
            check(otherExtension, ".txt");
            print(out, "copyOtherExtension", otherExtension.getParentFile());
            File own = ExternalOpenPolicy.prepareFile(ownFile(files, "own.txt"));
            print(out, "ownItself", own.equals(files.resolve("own.txt").toFile()));
            print(out, "ownReadOnly", !own.canWrite());
            own.setWritable(true);
            Files.delete(copy.toPath());
            Files.delete(otherExtension.toPath());
            out.flush();
        }

        private static Item ownFile(Path files, String name) {
            Item item = new Item();
            item.setType("txt");
            item.setIdInDataSource(name);
            item.setInputStreamFactory(new FileInputStreamFactory(files));
            return item;
        }

        private static void check(File copy, String extension) throws IOException {
            if (!copy.getName().endsWith(extension) || !Arrays.equals(CONTENT, Files.readAllBytes(copy.toPath()))) {
                throw new AssertionError("not the copy of the item with the extension " + extension + ": " + copy);
            }
        }

        private static List<String> textFiles(Path folder) throws IOException {
            try (Stream<Path> children = Files.list(folder)) {
                return new ArrayList<>(children.map(path -> path.getFileName().toString())
                        .filter(name -> name.startsWith("iped-text-")).toList());
            }
        }

        private static void print(PrintStream out, String key, Object value) {
            out.println(PREFIX + key + "=" + (value instanceof Optional<?> optional ? optional.orElse("") : value));
        }

        /** The content of an item that is no file of its own (a TSK image, a container). */
        private static final class MemoryFactory extends SeekableInputStreamFactory {

            MemoryFactory() {
                super(URI.create("memory:items"));
            }

            @Override
            public SeekableInputStream getSeekableInputStream(String identifier) throws IOException {
                return new SeekableFileInputStream(new SeekableInMemoryByteChannel(CONTENT));
            }
        }
    }
}
