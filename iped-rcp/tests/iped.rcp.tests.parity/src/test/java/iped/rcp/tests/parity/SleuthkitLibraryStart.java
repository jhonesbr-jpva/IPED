package iped.rcp.tests.parity;

import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestPlan;

/**
 * Start hook of the JUnit Platform runs of this module (task T239): before
 * the first test of a run, outside Windows, loads in this JVM the native
 * library of the Sleuthkit of the jar of {@code tskJarPath} of the case copy
 * ({@link TskJarOfCase#loadInThisJvm()}), so the cases of the tests open their
 * {@code sleuth.db} whatever {@code org.sleuthkit:sleuthkit} jar the local
 * Maven repository holds. On Windows, and when the class path already has the
 * library (the child JVMs, which get the jar on their class path), it does
 * nothing.
 *
 * <p>
 * The JUnit Platform launcher registers it through
 * {@code META-INF/services/org.junit.platform.launcher.TestExecutionListener}
 * of the test resources of this module.
 */
public final class SleuthkitLibraryStart implements TestExecutionListener {

    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        TskJarOfCase.loadInThisJvm();
    }
}
