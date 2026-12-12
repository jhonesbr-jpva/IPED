package iped.engine.graph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * T213: the Neo4j child JVMs (import, post-import and the Bolt server) get the
 * {@code java.io.tmpdir} of the JVM that launches them, the temporary folder of
 * the run in the processing, instead of the system temporary folder.
 */
public class Neo4jChildLauncherTest {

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

    private static List<String> tmpDirOptions(List<String> cmd) {
        return cmd.stream().filter(arg -> arg.startsWith("-D" + TMPDIR)).collect(Collectors.toList());
    }

    @Test
    public void baseCommandGivesTheChildTheTemporaryFolderOfThisJvm() throws IOException {
        File runFolder = tmp.newFolder("run temp");
        System.setProperty(TMPDIR, runFolder.getAbsolutePath());

        List<String> cmd = Neo4jChildLauncher.baseCommand();

        String option = "-D" + TMPDIR + "=" + runFolder.getAbsolutePath();
        assertEquals(List.of(option), tmpDirOptions(cmd));
        // a JVM option: before the classpath, and so before the main class the callers append
        assertTrue(cmd.toString(), cmd.indexOf(option) > 0 && cmd.indexOf(option) < cmd.indexOf("-cp"));
        assertEquals(Neo4jChildLauncher.getJreExecutable().getAbsolutePath(), cmd.get(0));
    }

    @Test
    public void baseCommandLeavesOutATemporaryFolderThatDoesNotExist() throws IOException {
        System.setProperty(TMPDIR, new File(tmp.getRoot(), "missing").getAbsolutePath());

        List<String> cmd = Neo4jChildLauncher.baseCommand();

        assertEquals(List.of(), tmpDirOptions(cmd));
        assertTrue(cmd.toString(), cmd.contains("-cp"));
    }
}
