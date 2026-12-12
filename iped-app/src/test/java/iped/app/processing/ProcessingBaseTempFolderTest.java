package iped.app.processing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import iped.app.config.LogConfiguration;
import iped.app.ui.splash.StartUpControl;
import iped.engine.config.LocalConfig;

/**
 * T213: the processing JVM starts with the temporary folder of its run as
 * {@code java.io.tmpdir}, deleted at the end of the run, and the system
 * temporary folder of the Bootstrap as {@code java.io.basetmpdir}. What must
 * outlive the run or be shared with the Bootstrap goes to the base folder: the
 * log when {@code <root>/log} cannot be written (where the RCP looks for it)
 * and the startup control files of the splash screen.
 */
public class ProcessingBaseTempFolderTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private String savedBaseTmpDir;

    @Before
    public void saveBaseTmpDir() {
        savedBaseTmpDir = System.getProperty(LocalConfig.SYS_PROP_BASE_TMPDIR);
    }

    @After
    public void restoreBaseTmpDir() {
        if (savedBaseTmpDir == null) {
            System.clearProperty(LocalConfig.SYS_PROP_BASE_TMPDIR);
        } else {
            System.setProperty(LocalConfig.SYS_PROP_BASE_TMPDIR, savedBaseTmpDir);
        }
    }

    @Test
    public void logGoesToTheBaseFolderWhenTheLogFolderCannotBeWritten() throws IOException {
        File root = tmp.newFolder("install");
        // a file where the log folder should be: the folder can be neither created nor written
        assertTrue(new File(root, "log").createNewFile());
        File base = tmp.newFolder("base");
        System.setProperty(LocalConfig.SYS_PROP_BASE_TMPDIR, base.getAbsolutePath());

        Main main = new Main(new String[0], false);
        main.rootPath = root.getAbsolutePath();
        LogConfiguration logConfiguration = new LogConfiguration(main, null);

        File logFile = logConfiguration.getLogFile();
        assertEquals(base.getAbsoluteFile(), logFile.getParentFile().getAbsoluteFile());
        assertTrue(logFile.getName(), logFile.getName().startsWith("IPED-") && logFile.getName().endsWith(".log"));
        assertEquals(logFile, main.getLogFile());
    }

    @Test
    public void startupControlFilesAreUnderTheBaseFolder() throws IOException {
        File base = tmp.newFolder("base");
        System.setProperty(LocalConfig.SYS_PROP_BASE_TMPDIR, base.getAbsolutePath());
        assertEquals(new File(base, "iped-start"), StartUpControl.getTempFolder());

        // the Bootstrap, which has no base folder property: its java.io.tmpdir
        System.clearProperty(LocalConfig.SYS_PROP_BASE_TMPDIR);
        assertEquals(new File(System.getProperty("java.io.tmpdir"), "iped-start"), StartUpControl.getTempFolder());
    }
}
