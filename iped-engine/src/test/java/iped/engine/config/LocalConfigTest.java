package iped.engine.config;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import iped.engine.config.LocalConfig.RunTempFolder;

/**
 * T213: the temporary folder of a processing run. Without
 * {@link LocalConfig#SYS_PROP_RUN_TEMP_DIR} (analysis UI, Web API, tests),
 * {@link LocalConfig} creates the folder as before; with it, set by the
 * Bootstrap on the processing JVM it launches, it adopts the folder the JVM
 * started with as its {@code java.io.tmpdir}, without creating another. The
 * tests change {@code java.io.tmpdir}, {@code java.io.basetmpdir} and the
 * marker, and restore them afterwards.
 */
public class LocalConfigTest {

    private static final String TMPDIR = "java.io.tmpdir";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private String savedTmpDir;
    private String savedBaseTmpDir;
    private String savedRunTempDir;

    private File base;

    @Before
    public void saveProperties() throws IOException {
        savedTmpDir = System.getProperty(TMPDIR);
        savedBaseTmpDir = System.getProperty(LocalConfig.SYS_PROP_BASE_TMPDIR);
        savedRunTempDir = System.getProperty(LocalConfig.SYS_PROP_RUN_TEMP_DIR);
        base = tmp.newFolder("base");
        System.setProperty(LocalConfig.SYS_PROP_BASE_TMPDIR, base.getAbsolutePath());
        System.clearProperty(LocalConfig.SYS_PROP_RUN_TEMP_DIR);
    }

    @After
    public void restoreProperties() {
        restore(TMPDIR, savedTmpDir);
        restore(LocalConfig.SYS_PROP_BASE_TMPDIR, savedBaseTmpDir);
        restore(LocalConfig.SYS_PROP_RUN_TEMP_DIR, savedRunTempDir);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private File writeConfig(String name, String body) throws IOException {
        File dir = new File(tmp.getRoot(), "conf");
        dir.mkdirs();
        File file = new File(dir, name);
        Files.write(file.toPath(), body.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private LocalConfig load(String body) throws IOException {
        LocalConfig config = new LocalConfig();
        config.processConfig(writeConfig(LocalConfig.CONFIG_FILE, body).toPath());
        return config;
    }

    private static String[] runFolders(File dir) {
        String[] names = dir.list((d, name) -> name.startsWith(LocalConfig.RUN_TEMP_DIR_PREFIX));
        if (names == null) {
            return new String[0];
        }
        Arrays.sort(names);
        return names;
    }

    @Test
    public void withoutTheMarkerTheFolderIsCreatedUnderIndexTemp() throws IOException {
        File indexTemp = new File(tmp.getRoot(), "index temp");

        LocalConfig config = load("indexTemp = " + indexTemp.getAbsolutePath() + "\nindexTempOnSSD = true\n");

        File folder = config.getIndexerTemp();
        assertTrue(folder.isDirectory());
        assertEquals(indexTemp.getAbsoluteFile(), folder.getParentFile());
        assertTrue(folder.getName().startsWith(LocalConfig.RUN_TEMP_DIR_PREFIX));
        // changed at run time, as before: on JDK 17+ File.createTempFile does not see it
        assertEquals(folder.getAbsolutePath(), System.getProperty(TMPDIR));
        assertEquals(new File(folder, "index"), config.getIndexTemp());
        assertEquals(0, runFolders(base).length);
    }

    @Test
    public void withoutTheMarkerDefaultIndexTempGoesUnderTheBaseFolder() throws IOException {
        LocalConfig config = load("indexTemp = default\nindexTempOnSSD = true\n");

        File folder = config.getIndexerTemp();
        assertTrue(folder.isDirectory());
        assertEquals(base.getAbsoluteFile(), folder.getParentFile());
        assertEquals(folder.getAbsolutePath(), System.getProperty(TMPDIR));
        // the index is only put in the run folder when it is under the configured indexTemp
        assertNull(config.getIndexTemp());
    }

    @Test
    public void withTheMarkerTheFolderOfTheCommandLineIsAdopted() throws IOException {
        File indexTemp = tmp.newFolder("index temp");
        File folder = new File(indexTemp, LocalConfig.RUN_TEMP_DIR_PREFIX + "42");
        assertTrue(folder.mkdir());
        System.setProperty(TMPDIR, folder.getAbsolutePath());
        System.setProperty(LocalConfig.SYS_PROP_RUN_TEMP_DIR, LocalConfig.RUN_TEMP_DIR_ON_INDEX_TEMP);

        LocalConfig config = load("indexTemp = " + indexTemp.getAbsolutePath() + "\nindexTempOnSSD = true\n");

        assertEquals(folder.getAbsoluteFile(), config.getIndexerTemp());
        // no other folder: neither under the indexTemp nor under the base folder
        assertArrayEquals(new String[] { folder.getName() }, runFolders(indexTemp));
        assertEquals(0, runFolders(base).length);
        assertEquals(folder.getAbsolutePath(), System.getProperty(TMPDIR));
        assertEquals(base.getAbsolutePath(), System.getProperty(LocalConfig.SYS_PROP_BASE_TMPDIR));
        assertEquals(new File(folder, "index"), config.getIndexTemp());
    }

    @Test
    public void withTheMarkerOnTheBaseFolderTheIndexIsNotPutInTheRunFolder() throws IOException {
        File indexTemp = new File(tmp.getRoot(), "index temp");
        File folder = new File(base, LocalConfig.RUN_TEMP_DIR_PREFIX + "-7");
        assertTrue(folder.mkdir());
        System.setProperty(TMPDIR, folder.getAbsolutePath());
        System.setProperty(LocalConfig.SYS_PROP_RUN_TEMP_DIR, LocalConfig.RUN_TEMP_DIR_ON_BASE_TEMP);

        LocalConfig config = load("indexTemp = " + indexTemp.getAbsolutePath() + "\nindexTempOnSSD = true\n");

        assertEquals(folder.getAbsoluteFile(), config.getIndexerTemp());
        assertNull(config.getIndexTemp());
        // the Bootstrap already chose the base folder: the indexTemp is not created here
        assertFalse(indexTemp.exists());
        assertArrayEquals(new String[] { folder.getName() }, runFolders(base));
    }

    @Test
    public void withTheMarkerAFolderThatCannotBeCreatedIsReplacedAsBefore() throws IOException {
        File indexTemp = tmp.newFolder("index temp");
        File regularFile = tmp.newFile("regular file");
        System.setProperty(TMPDIR, new File(regularFile, LocalConfig.RUN_TEMP_DIR_PREFIX + "1").getAbsolutePath());
        System.setProperty(LocalConfig.SYS_PROP_RUN_TEMP_DIR, LocalConfig.RUN_TEMP_DIR_ON_INDEX_TEMP);

        LocalConfig config = load("indexTemp = " + indexTemp.getAbsolutePath() + "\n");

        File folder = config.getIndexerTemp();
        assertTrue(folder.isDirectory());
        assertEquals(indexTemp.getAbsoluteFile(), folder.getParentFile());
        assertEquals(folder.getAbsolutePath(), System.getProperty(TMPDIR));
    }

    @Test
    public void withTheMarkerAFolderThatIsNotARunFolderIsNotAdopted() throws IOException {
        File indexTemp = tmp.newFolder("index temp");
        // the temporary folder of the system, say, with a marker inherited by mistake: as the run
        // folder, it would be deleted at the end of the run
        File systemTemp = tmp.newFolder("Temp");
        File otherFile = new File(systemTemp, "other.tmp");
        assertTrue(otherFile.createNewFile());
        System.setProperty(TMPDIR, systemTemp.getAbsolutePath());
        System.setProperty(LocalConfig.SYS_PROP_RUN_TEMP_DIR, LocalConfig.RUN_TEMP_DIR_ON_INDEX_TEMP);

        LocalConfig config = load("indexTemp = " + indexTemp.getAbsolutePath() + "\nindexTempOnSSD = true\n");

        File folder = config.getIndexerTemp();
        assertTrue(folder.isDirectory());
        assertEquals(indexTemp.getAbsoluteFile(), folder.getParentFile());
        assertTrue(folder.getName().startsWith(LocalConfig.RUN_TEMP_DIR_PREFIX));
        assertEquals(folder.getAbsolutePath(), System.getProperty(TMPDIR));
        assertEquals(new File(folder, "index"), config.getIndexTemp());
        assertEquals(0, runFolders(systemTemp).length);
        assertTrue(otherFile.isFile());
    }

    @Test
    public void aLaterLocalConfigDoesNotMoveTheFolder() throws IOException {
        File indexTemp = new File(tmp.getRoot(), "index temp");
        File profileTemp = new File(tmp.getRoot(), "profile temp");
        LocalConfig config = new LocalConfig();
        config.processConfig(writeConfig("root.txt", "indexTemp = " + indexTemp.getAbsolutePath() + "\n").toPath());
        File folder = config.getIndexerTemp();

        config.processConfig(writeConfig("profile.txt", "indexTemp = " + profileTemp.getAbsolutePath() + "\n").toPath());

        assertEquals(folder, config.getIndexerTemp());
        assertFalse(profileTemp.exists());
    }

    @Test
    public void createRunTempFolderUsesIndexTempWhenItCanBeCreated() {
        File indexTemp = new File(tmp.getRoot(), "a" + File.separator + "index temp");

        RunTempFolder runTemp = LocalConfig.createRunTempFolder("  " + indexTemp.getPath() + "  ", base, null);

        assertTrue(runTemp.onIndexTemp());
        assertEquals(LocalConfig.RUN_TEMP_DIR_ON_INDEX_TEMP, runTemp.runTempDirValue());
        assertTrue(runTemp.folder().isAbsolute());
        assertTrue(runTemp.folder().isDirectory());
        assertEquals(indexTemp.getAbsoluteFile(), runTemp.folder().getParentFile());
    }

    @Test
    public void createRunTempFolderFallsBackToTheBaseFolder() throws IOException {
        File regularFile = tmp.newFile("regular file");

        for (String indexTemp : new String[] { null, "default", " DEFAULT ",
                new File(regularFile, "index temp").getAbsolutePath() }) {
            RunTempFolder runTemp = LocalConfig.createRunTempFolder(indexTemp, base, null);
            assertFalse(indexTemp, runTemp.onIndexTemp());
            assertEquals(LocalConfig.RUN_TEMP_DIR_ON_BASE_TEMP, runTemp.runTempDirValue());
            assertTrue(indexTemp, runTemp.folder().isDirectory());
            assertEquals(indexTemp, base.getAbsoluteFile(), runTemp.folder().getParentFile());
        }
    }

    @Test
    public void createRunTempFolderMayCreateNoFolder() throws IOException {
        File regularFile = tmp.newFile("regular file");

        RunTempFolder runTemp = LocalConfig.createRunTempFolder("default", new File(regularFile, "base"), null);

        assertFalse(runTemp.folder().exists());
        assertFalse(runTemp.onIndexTemp());
    }

    @Test
    public void readIndexTempReadsTheFirstLocalConfigOnly() throws IOException {
        Path root = writeConfig("root.txt", "numThreads = not a number\n indexTemp =  X:\\iped temp  \n").toPath();
        Path profile = writeConfig("profile.txt", "indexTemp = Y:\\other\n").toPath();
        Path noKey = writeConfig("nokey.txt", "indexTempOnSSD = true\n").toPath();

        // the other keys are not read: an invalid numThreads does not throw
        assertEquals("X:\\iped temp", LocalConfig.readIndexTemp(Arrays.asList(root, profile)));
        assertNull(LocalConfig.readIndexTemp(Arrays.asList(noKey, profile)));
        assertNull(LocalConfig.readIndexTemp(Collections.emptyList()));
        assertNull(LocalConfig.readIndexTemp(null));
    }

    @Test
    public void baseTempDirIsTheBaseFolderWhenSetElseTheTemporaryFolder() {
        assertEquals(base.getAbsoluteFile(), LocalConfig.getBaseTempDir().getAbsoluteFile());

        System.setProperty(LocalConfig.SYS_PROP_BASE_TMPDIR, " ");
        assertEquals(new File(System.getProperty(TMPDIR)), LocalConfig.getBaseTempDir());

        System.clearProperty(LocalConfig.SYS_PROP_BASE_TMPDIR);
        assertEquals(new File(System.getProperty(TMPDIR)), LocalConfig.getBaseTempDir());
    }
}
