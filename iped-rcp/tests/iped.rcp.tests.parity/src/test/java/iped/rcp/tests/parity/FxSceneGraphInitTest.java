package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.viewers.bridge.FxSceneGraphInit;

/**
 * Fix of the hung full suite of checkpoint s2 of wave 5 lane C (task T135): the
 * class initialization order of the JavaFX scene graph that the bridged legacy
 * JavaFX components (the map until T137; the metadata viewer until T131) need
 * since the preview starts no JavaFX ({@link FxSceneGraphInit}).
 *
 * <p>
 * In the s2 run the map was the first JavaFX user of the UI process, and the
 * EDT ({@code JFXPanel.addNotify}, through {@code SwingNodeHelper}, a
 * {@code NodeHelper}) and the JavaFX thread (the {@code new WebView()} of
 * {@code MapCanvasOpenStreet}) each held the class initialization of one class
 * of the pair {@code Node}/{@code NodeHelper} and waited for the other. Each
 * leg runs in a child JVM where JavaFX is still cold ({@link ChildJvm}), and
 * {@link FxSceneGraphInitProbe} stages the race so that it always takes the
 * same turn:
 * <ul>
 * <li>the order of the legacy components deadlocks in the JavaFX of this JRE
 * (what the helper is for; should a JavaFX update remove the cycle, this leg
 * fails and the helper can go);</li>
 * <li>the helper, called while the JavaFX thread is inside the initialization
 * of {@code Node}, waits for it and both threads end;</li>
 * <li>called before the race, as the bridged parts do before they build the
 * legacy component, it leaves both sides of the race nothing to wait for.</li>
 * </ul>
 * The run-time leg in the workbench, the map as the first JavaFX user of the
 * process with the EDT and the JavaFX thread answering, is the SWTBot
 * {@code SpecializedViewsTest}.
 */
class FxSceneGraphInitTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(FxSceneGraphInitTest.class);

    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    @Test
    void theOrderOfTheLegacyComponentsDeadlocks() throws Exception {
        Outcome outcome = run("legacy"); //$NON-NLS-1$
        assertTrue(outcome.staged(), "the race was not staged (the fx-like thread never waited inside the class"
                + " initialization of Node for the Toolkit monitor): " + outcome);
        assertEquals("DEADLOCK", outcome.result(), "the EDT side (NodeHelper) against the JavaFX side (Node) of" //$NON-NLS-1$
                + " the JavaFX of this JRE no longer deadlocks, and FxSceneGraphInit may be unnecessary: " + outcome);
        assertTrue(outcome.lines().stream().anyMatch(line -> line.startsWith("fx-like waiting at") //$NON-NLS-1$
                && line.contains("javafx.scene.Node.<clinit>")), "the fx-like thread waits inside Node: " + outcome); //$NON-NLS-1$
        assertTrue(outcome.lines().stream().anyMatch(line -> line.startsWith("edt-like waiting at") //$NON-NLS-1$
                && line.contains("com.sun.javafx.scene.NodeHelper.<clinit>")), //$NON-NLS-1$
                "the edt-like thread waits inside NodeHelper: " + outcome);
        LOGGER.info("JavaFX scene graph, order of the legacy components: {}", outcome.line()); //$NON-NLS-1$
    }

    @Test
    void theHelperWaitsForAnInitializationOfTheJavaFxThreadAndBothEnd() throws Exception {
        Outcome outcome = run("helper-concurrent"); //$NON-NLS-1$
        assertTrue(outcome.staged(), "the race was not staged: " + outcome);
        assertEquals("COMPLETED", outcome.result(), "the helper deadlocked against the JavaFX thread: " + outcome); //$NON-NLS-1$
        assertTrue(outcome.line().endsWith("errors=[]"), "the class initializations failed: " + outcome); //$NON-NLS-1$
        LOGGER.info("JavaFX scene graph, helper during the initialization of the JavaFX thread: {}", outcome.line()); //$NON-NLS-1$
    }

    @Test
    void afterTheHelperTheLegacyComponentsHaveNothingToWaitFor() throws Exception {
        Outcome outcome = run("helper-first"); //$NON-NLS-1$
        assertEquals("COMPLETED", outcome.result(), "the order of the legacy components after the helper: " + outcome); //$NON-NLS-1$
        assertTrue(!outcome.staged(), "Node was not initialized by the helper: " + outcome);
        assertTrue(outcome.line().endsWith("errors=[]"), "the class initializations failed: " + outcome); //$NON-NLS-1$
        LOGGER.info("JavaFX scene graph, legacy order after the helper: {}", outcome.line()); //$NON-NLS-1$
    }

    /** The output of a child JVM and its result line. */
    private record Outcome(List<String> lines, String line, String result, boolean staged) {

        @Override
        public String toString() {
            return String.join("\n", lines); //$NON-NLS-1$
        }
    }

    private static Outcome run(String mode) throws Exception {
        List<String> lines = ChildJvm.run(FxSceneGraphInitProbe.class, TIMEOUT, mode);
        String line = lines.stream().filter(l -> l.startsWith(FxSceneGraphInitProbe.RESULT)).findFirst()
                .orElseThrow(() -> new AssertionError("no result line from the probe:\n" + String.join("\n", lines))); //$NON-NLS-1$ //$NON-NLS-2$
        String[] words = line.substring(FxSceneGraphInitProbe.RESULT.length()).split(" "); //$NON-NLS-1$
        return new Outcome(lines, line, words[0], line.contains(" staged=true ")); //$NON-NLS-1$
    }
}
