package iped.app.bootstrap;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Collectors;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import iped.engine.config.LocalConfig;
import iped.engine.config.LocalConfig.RunTempFolder;

/**
 * T213: on Java 21, {@code File.createTempFile} and {@code Files.createTempFile}
 * use the {@code java.io.tmpdir} the JVM started with, so the Bootstrap creates
 * the temporary folder of the processing run ({@code iped-temp<n>} under the
 * indexTemp, or under the base temporary folder) before it launches the
 * processing JVM, and gives it on the command line with the base folder and
 * {@link LocalConfig#SYS_PROP_RUN_TEMP_DIR}. Checked on the command line, on the
 * cleanup at exit and on a real child JVM ({@link RunTempFolderProbe}).
 */
public class BootstrapRunTempFolderTest {

    private static final String TMPDIR = "java.io.tmpdir";

    /** A temporary folder the JVM of the Bootstrap could have been given. */
    private static final String INHERITED = new File("inherited temp").getAbsolutePath();

    private static final String MAIN = "my.Main";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File writeLocalConfig(String body) throws IOException {
        File dir = tmp.newFolder("install");
        File file = new File(dir, LocalConfig.CONFIG_FILE);
        Files.write(file.toPath(), body.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static List<String> options(List<String> cmd, String property) {
        String prefix = "-D" + property;
        return cmd.stream().filter(arg -> arg.equals(prefix) || arg.startsWith(prefix + "="))
                .collect(Collectors.toList());
    }

    private static String[] runFolders(File dir) {
        String[] names = dir.list((d, name) -> name.startsWith(LocalConfig.RUN_TEMP_DIR_PREFIX));
        if (names == null) {
            return new String[0];
        }
        Arrays.sort(names);
        return names;
    }

    /**
     * Command of a processing run whose Bootstrap JVM was given a temporary
     * folder of its own: as a JVM argument, and in its system properties, which
     * always hold the {@code java.io.tmpdir} of the JVM.
     */
    private static List<String> command(RunTempFolder runTemp, File base) {
        List<String> jvmArgs = Arrays.asList("-D" + TMPDIR + "=" + INHERITED, "-Dsome.option=1", "-D" + TMPDIR);
        List<String> properties = new ArrayList<>(Bootstrap.getSystemProperties());
        properties.add("-D" + LocalConfig.SYS_PROP_BASE_TMPDIR + "=" + INHERITED);
        return Bootstrap.buildCommand("java", "iped.jar", Arrays.asList("-Xmx1024M"), jvmArgs, properties, runTemp,
                base, MAIN, Arrays.asList("-d", "evidence"));
    }

    private static void assertRunFolderOptions(List<String> cmd, RunTempFolder runTemp, File base, String where) {
        String tmpDirOption = "-D" + TMPDIR + "=" + runTemp.folder().getAbsolutePath();
        assertEquals(Arrays.asList(tmpDirOption), options(cmd, TMPDIR));
        assertEquals(Arrays.asList("-D" + LocalConfig.SYS_PROP_BASE_TMPDIR + "=" + base.getAbsolutePath()),
                options(cmd, LocalConfig.SYS_PROP_BASE_TMPDIR));
        assertEquals(Arrays.asList("-D" + LocalConfig.SYS_PROP_RUN_TEMP_DIR + "=" + where),
                options(cmd, LocalConfig.SYS_PROP_RUN_TEMP_DIR));
        // the rest of the command is kept: JVM options before the main class and its arguments
        assertEquals(Arrays.asList("java", "-cp", "iped.jar", "-Xmx1024M"), cmd.subList(0, 4));
        assertEquals(Arrays.asList(MAIN, "-d", "evidence"), cmd.subList(cmd.size() - 3, cmd.size()));
        assertTrue(cmd.contains("-Dsome.option=1"));
        assertTrue(cmd.contains("-Djava.net.useSystemProxies=true"));
        assertTrue(cmd.indexOf(tmpDirOption) < cmd.indexOf(MAIN));
    }

    @Test
    public void configuredIndexTempGivesTheRunFolderUnderItOnTheCommandLine() throws IOException {
        File base = tmp.newFolder("base");
        File indexTemp = new File(tmp.getRoot(), "index temp");
        File config = writeLocalConfig("indexTemp = " + indexTemp.getAbsolutePath() + "\nnumThreads = invalid\n");

        RunTempFolder runTemp = Bootstrap.createRunTempFolder(Arrays.asList(config.toPath()), base);

        // only indexTemp is read: the invalid numThreads fails later, in the processing JVM
        assertNotNull(runTemp);
        assertTrue(runTemp.onIndexTemp());
        assertTrue(runTemp.folder().isDirectory());
        assertEquals(indexTemp.getAbsoluteFile(), runTemp.folder().getParentFile());
        assertTrue(runTemp.folder().getName().startsWith(LocalConfig.RUN_TEMP_DIR_PREFIX));
        assertEquals(0, runFolders(base).length);
        assertRunFolderOptions(command(runTemp, base), runTemp, base, LocalConfig.RUN_TEMP_DIR_ON_INDEX_TEMP);
    }

    @Test
    public void defaultIndexTempGivesTheRunFolderUnderTheBaseFolder() throws IOException {
        File base = tmp.newFolder("base");
        File config = writeLocalConfig("indexTemp = default\nindexTempOnSSD = true\n");

        RunTempFolder runTemp = Bootstrap.createRunTempFolder(Arrays.asList(config.toPath()), base);

        assertNotNull(runTemp);
        assertFalse(runTemp.onIndexTemp());
        assertTrue(runTemp.folder().isDirectory());
        assertEquals(base.getAbsoluteFile(), runTemp.folder().getParentFile());
        assertRunFolderOptions(command(runTemp, base), runTemp, base, LocalConfig.RUN_TEMP_DIR_ON_BASE_TEMP);
    }

    @Test
    public void indexTempThatCannotBeCreatedGivesTheRunFolderUnderTheBaseFolder() throws IOException {
        File base = tmp.newFolder("base");
        File regularFile = tmp.newFile("regular file");
        File config = writeLocalConfig("indexTemp = " + new File(regularFile, "index temp").getAbsolutePath() + "\n");

        RunTempFolder runTemp = Bootstrap.createRunTempFolder(Arrays.asList(config.toPath()), base);

        assertNotNull(runTemp);
        assertFalse(runTemp.onIndexTemp());
        assertEquals(base.getAbsoluteFile(), runTemp.folder().getParentFile());
        assertRunFolderOptions(command(runTemp, base), runTemp, base, LocalConfig.RUN_TEMP_DIR_ON_BASE_TEMP);
    }

    @Test
    public void withoutAFolderTheTemporaryFolderOfTheBootstrapIsForwardedAsBefore() throws IOException {
        File regularFile = tmp.newFile("regular file");
        File base = new File(regularFile, "base");
        File config = writeLocalConfig("indexTemp = default\n");

        RunTempFolder runTemp = Bootstrap.createRunTempFolder(Arrays.asList(config.toPath()), base);

        assertNull(runTemp);
        List<String> jvmArgs = Arrays.asList("-D" + TMPDIR + "=" + INHERITED);
        List<String> properties = Arrays.asList("-Dsome.option=1", "-D" + TMPDIR + "=" + INHERITED);
        List<String> cmd = Bootstrap.buildCommand("java", "iped.jar", Arrays.asList("-Xmx1024M"), jvmArgs,
                properties, null, base, MAIN, Arrays.asList("-d", "evidence"));
        // the processing JVM then creates its folder at run time, as before
        assertEquals(Arrays.asList("-D" + TMPDIR + "=" + INHERITED, "-D" + TMPDIR + "=" + INHERITED),
                options(cmd, TMPDIR));
        assertEquals(Arrays.asList(), options(cmd, LocalConfig.SYS_PROP_BASE_TMPDIR));
        assertEquals(Arrays.asList(), options(cmd, LocalConfig.SYS_PROP_RUN_TEMP_DIR));
        assertEquals(Arrays.asList(MAIN, "-d", "evidence"), cmd.subList(cmd.size() - 3, cmd.size()));
    }

    @Test
    public void onlyTheProcessingRunGetsTheRunFolder() {
        assertTrue(new Bootstrap().isProcessingRun());
        // the Swing analysis UI keeps the temporary folder of the Bootstrap, as before
        assertFalse(new BootstrapUI().isProcessingRun());
    }

    @Test
    public void cleanupRemovesTheCreatedFolderWhenTheChildReportedNone() throws IOException {
        File created = tmp.newFolder(LocalConfig.RUN_TEMP_DIR_PREFIX + "1");
        assertTrue(new File(created, "apache-tika-1.tmp").createNewFile());
        File server = new File(created, "tsk-server-1");
        assertTrue(server.mkdir());
        assertTrue(new File(server, "pipe").createNewFile());

        Bootstrap.cleanTempFolders(created, null);

        assertFalse(created.exists());
    }

    @Test
    public void cleanupKeepsTheIndexOfAnInterruptedRun() throws IOException {
        File created = tmp.newFolder(LocalConfig.RUN_TEMP_DIR_PREFIX + "2");
        File index = new File(created, "index");
        assertTrue(index.mkdir());
        assertTrue(new File(index, "segments_1").createNewFile());
        assertTrue(new File(created, "apache-tika-2.tmp").createNewFile());

        Bootstrap.cleanTempFolders(created, new File(created.getAbsolutePath()));

        assertArrayEquals(new String[] { "index" }, created.list());
        assertTrue(new File(index, "segments_1").isFile());
    }

    @Test
    public void cleanupAlsoRemovesAnotherFolderTheChildReported() throws IOException {
        File created = tmp.newFolder(LocalConfig.RUN_TEMP_DIR_PREFIX + "3");
        File reported = tmp.newFolder(LocalConfig.RUN_TEMP_DIR_PREFIX + "4");
        assertTrue(new File(created, "a.tmp").createNewFile());
        assertTrue(new File(reported, "b.tmp").createNewFile());

        Bootstrap.cleanTempFolders(created, reported);

        assertFalse(created.exists());
        assertFalse(reported.exists());

        // no folder created here (analysis UI, or none could be created): the reported one, as before
        File legacy = tmp.newFolder(LocalConfig.RUN_TEMP_DIR_PREFIX + "5");
        assertTrue(new File(legacy, "c.tmp").createNewFile());
        Bootstrap.cleanTempFolders(null, legacy);
        assertFalse(legacy.exists());
    }

    @Test
    public void childJvmStartedWithTheRunFolderWritesItsTemporaryFilesThere() throws Exception {
        File base = tmp.newFolder("base");
        File indexTemp = new File(tmp.getRoot(), "index temp");
        File config = writeLocalConfig("indexTemp = " + indexTemp.getAbsolutePath() + "\nindexTempOnSSD = true\n");
        RunTempFolder runTemp = Bootstrap.createRunTempFolder(Arrays.asList(config.toPath()), base);
        assertNotNull(runTemp);

        // the inherited java.io.tmpdir, as the system properties of the Bootstrap have it, gives way
        List<String> properties = Arrays.asList("-D" + TMPDIR + "=" + base.getAbsolutePath(),
                "-Dstdout.encoding=UTF-8");
        List<String> cmd = Bootstrap.buildCommand(javaExecutable(), pathingJar().getAbsolutePath(),
                Arrays.asList("-Xmx256M"), Arrays.asList(), properties, runTemp, base,
                RunTempFolderProbe.class.getName(), Arrays.asList(config.getAbsolutePath()));
        Map<String, String> values = runProbe(cmd);

        File folder = runTemp.folder().getCanonicalFile();
        for (String key : Arrays.asList("io", "nio", "tika", "indexerTemp", "tmpdir")) {
            assertEquals(key, folder, new File(values.get(key)).getCanonicalFile());
        }
        assertEquals(new File(folder, "index").getCanonicalFile(), new File(values.get("indexTemp")).getCanonicalFile());
        assertEquals(base.getCanonicalFile(), new File(values.get("basetmpdir")).getCanonicalFile());
        // LocalConfig adopted the folder: no other one under the indexTemp or the base folder
        assertArrayEquals(new String[] { runTemp.folder().getName() }, runFolders(indexTemp));
        assertEquals(0, runFolders(base).length);
    }

    private static String javaExecutable() {
        boolean windows = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
        return new File(System.getProperty("java.home"), "bin" + File.separator + (windows ? "java.exe" : "java"))
                .getAbsolutePath();
    }

    /**
     * @return a jar whose manifest puts the classpath of this JVM on the child's,
     *         so the command line stays short (Surefire's own classpath may be
     *         such a jar, whose manifest is followed too)
     */
    private File pathingJar() throws IOException {
        StringBuilder classPath = new StringBuilder();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.isEmpty()) {
                classPath.append(new File(entry).getAbsoluteFile().toURI().toURL().toExternalForm()).append(' ');
            }
        }
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath.toString().trim());
        File jar = new File(tmp.newFolder("classpath"), "probe-classpath.jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar), manifest)) {
            // the manifest is the whole jar
        }
        return jar;
    }

    /** Runs the probe and returns its {@code key=value} lines; fails on a warning about the temporary folder. */
    private static Map<String, String> runProbe(List<String> cmd) throws Exception {
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        byte[] bytes;
        try (InputStream in = process.getInputStream()) {
            bytes = in.readAllBytes();
        }
        assertTrue("probe JVM did not end", process.waitFor(2, TimeUnit.MINUTES));
        String output = new String(bytes, StandardCharsets.UTF_8);
        assertEquals(output, 0, process.exitValue());
        assertFalse(output, output.contains("java.io.tmpdir directory does not exist"));
        List<String> keys = Arrays.asList("io", "nio", "tika", "indexerTemp", "indexTemp", "tmpdir", "basetmpdir");
        Map<String, String> values = new HashMap<>();
        for (String line : output.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq > 0 && keys.contains(line.substring(0, eq))) {
                values.put(line.substring(0, eq), line.substring(eq + 1));
            }
        }
        assertEquals(output, keys.size(), values.size());
        return values;
    }
}
