package iped.engine.sleuthkit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * T213: the temporary folder of a {@code SleuthkitServer}
 * ({@code tsk-server-<n>} under the {@code java.io.tmpdir} of the JVM that
 * launches it) exists before the server JVM starts with it as its
 * {@code java.io.tmpdir}; otherwise the JDK 21 of the server warns
 * "java.io.tmpdir directory does not exist".
 */
public class SleuthkitClientTempDirTest {

    private static final String TMPDIR = "java.io.tmpdir";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private String savedTmpDir;

    @Before
    public void saveTmpDir() {
        savedTmpDir = System.getProperty(TMPDIR);
    }

    @After
    public void restoreTmpDir() {
        System.setProperty(TMPDIR, savedTmpDir);
    }

    @Test
    public void serverTempDirIsCreatedUnderTheTemporaryFolderBeforeTheLaunch() throws IOException {
        File runFolder = tmp.newFolder("run temp");
        System.setProperty(TMPDIR, runFolder.getAbsolutePath());

        File dir = SleuthkitClient.createServerTempDir(-42L);

        assertEquals(new File(runFolder, "tsk-server-42"), dir);
        assertTrue(dir.isDirectory());
        // a folder that already exists is kept
        assertEquals(dir, SleuthkitClient.createServerTempDir(42L));
        assertTrue(dir.isDirectory());
    }
}
