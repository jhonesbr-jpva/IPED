package iped.rcp.tests.parity;

import java.nio.file.Path;
import java.util.Optional;

import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestPlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.session.EngineTempFolder;

/**
 * End hook of the JUnit Platform runs of this module (task T201): once a test
 * plan finished, hands the engine temporary folder of this JVM
 * ({@code iped-temp<n>}, created by the {@code LocalConfig} of the first case
 * opened in the JVM) over to the helper process of task T156, which deletes it
 * once the JVM ended, and no other folder. The case session already hands it
 * over when it opens a case, and the children that open a case on the plain
 * engine do it through {@link PlainEngineCase}: this hook covers a JVM of this
 * module where the engine configuration was loaded some other way (the
 * surefire JVM of a run of a few classes; the child JVMs that run test classes
 * through the JUnit launcher, as the one of {@link MulticaseFilterParityTest}).
 * Without a loaded configuration it does nothing.
 *
 * <p>
 * Task T221: it ends the JVM as the exit of the UI does
 * ({@link EngineTempFolder#releaseAtExit()}): the {@code SleuthkitServer}
 * processes this JVM started to read the content of image items stop first,
 * while the JVM still runs, so none holds files of the folder when the helper
 * deletes it; a later read in the same JVM would start a server again.
 *
 * <p>
 * The JUnit Platform launcher registers it through
 * {@code META-INF/services/org.junit.platform.launcher.TestExecutionListener}
 * of the test resources of this module.
 */
public final class EngineTempFolderHandOver implements TestExecutionListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(EngineTempFolderHandOver.class);

    @Override
    public void testPlanExecutionFinished(TestPlan testPlan) {
        Optional<Path> folder = EngineTempFolder.releaseAtExit();
        if (folder.isPresent()) {
            LOGGER.info("T201: the engine temporary folder {} of this JVM is deleted once it ended", folder.get());
        }
    }
}
