package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Multicase filter parity (task T158, FR-002, inventory BU-05): runs
 * {@link MulticaseFilterLegs}, every leg of {@link FilterParityTest} on one
 * session over {@code -Dcase.dir} and {@code -Dcase.dir2}, in a child JVM
 * ({@link ChildJvm}) where that multicase is the first case session, as in the
 * product started with {@code -multicases} (scenario 9 of quickstart.md).
 *
 * <p>
 * The engine maps the items of a multicase to index documents through a list
 * that every multicase source of the process appends to and reads by case
 * position ({@code IPEDMultiSource}), so the mapping is right only for the
 * first multicase source of the process. In the JVM the tests of this module
 * share, the single-case sessions of the other classes come first, and the
 * legs that read the documents of the second case (metadata facets, duplicates,
 * the combined tree) would read documents of the first one: the gap of the
 * runtime switch into a multicase, shown by {@link MulticaseLuceneIdTest}. The
 * child JVM also opens the multicase as the first case of the process, the path
 * in which its cases failed to load until {@code CaseSessionService} loaded the
 * engine configuration before opening them in parallel.
 *
 * <p>
 * Each leg prints one line in the output of this test (surefire report).
 * Skipped without {@code -Dcase.dir} and {@code -Dcase.dir2}.
 */
class MulticaseFilterParityTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(MulticaseFilterParityTest.class);

    /** Opening the two cases and running the legs take a few minutes at most. */
    private static final long CHILD_TIMEOUT_MINUTES = 15;

    /** Prefix of the line the child prints for each leg. */
    private static final String LEG_LINE = "T158-LEG ";

    /**
     * Prefix of the line the child prints with the counts of the run: legs
     * found, succeeded, failed, aborted and skipped, then the classes that
     * failed and that were aborted.
     */
    private static final String SUMMARY_LINE = "T158-LEGS ";

    /** The legs that only a multicase has (see {@link MulticaseFilterLegs}). */
    private static final List<String> MULTICASE_LEGS = List.of("theSessionListsTheItemsOfBothCases()",
            "bookmarkSelectionKeepsTheItemsOfBothCases()", "theTimeChartCountsTheItemsOfBothCases()");

    @Test
    void everyFilterLegHoldsOnAMulticaseOpenedFirst() throws Exception {
        String caseDir = System.getProperty("case.dir");
        String caseDir2 = System.getProperty("case.dir2");
        assumeTrue(caseDir != null && !caseDir.isBlank(), "-Dcase.dir not set, skipping multicase filter parity");
        assumeTrue(caseDir2 != null && !caseDir2.isBlank(), "-Dcase.dir2 not set, skipping multicase filter parity");

        List<String> lines = ChildJvm.run(Child.class, Duration.ofMinutes(CHILD_TIMEOUT_MINUTES), caseDir, caseDir2);
        String output = String.join("\n", lines);
        // evidence in the surefire report (the test output is kept there)
        lines.stream().filter(line -> line.startsWith(LEG_LINE) || line.startsWith(SUMMARY_LINE))
                .forEach(line -> System.out.println("T158 " + line));
        String summary = lines.stream().filter(line -> line.startsWith(SUMMARY_LINE)).findFirst()
                .orElseThrow(() -> new AssertionError("the child JVM did not run the legs:\n" + output));
        long[] counts = Arrays.stream(summary.substring(SUMMARY_LINE.length()).split(" "))
                .mapToLong(Long::parseLong).toArray();
        long found = counts[0], succeeded = counts[1], failed = counts[2], aborted = counts[3], skipped = counts[4];
        assertEquals(0, counts[5], "the multicase session failed to open or to close:\n" + output);
        assertEquals(0, counts[6], "the legs were skipped as a whole:\n" + output);
        assertEquals(0, failed, "filter legs failed on the multicase:\n" + output);
        assertTrue(succeeded > 0, "no filter leg ran:\n" + output);
        assertEquals(found, succeeded + aborted + skipped, "filter legs that did not end:\n" + output);
        for (String leg : MULTICASE_LEGS) {
            assertTrue(lines.contains(LEG_LINE + TestExecutionResult.Status.SUCCESSFUL + " " + leg),
                    leg + " did not pass:\n" + output);
        }
    }

    /**
     * Entry point of the child JVM: {@code <case> <case2>}. Runs
     * {@link MulticaseFilterLegs} with the JUnit launcher, prints one line per
     * leg, the failures and the counts, and exits with status 0 once the legs
     * ran (the parent judges the counts); status 1 when they could not run.
     */
    static final class Child {

        private Child() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                // the legs read the cases from the same properties as in surefire
                System.setProperty("case.dir", args[0]);
                System.setProperty("case.dir2", args[1]);
                LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                        .selectors(DiscoverySelectors.selectClass(MulticaseFilterLegs.class)).build();
                SummaryGeneratingListener summaryListener = new SummaryGeneratingListener();
                LauncherFactory.create().execute(request, summaryListener, new LegPrinter(out));
                TestExecutionSummary summary = summaryListener.getSummary();
                StringWriter failures = new StringWriter();
                try (PrintWriter writer = new PrintWriter(failures)) {
                    summary.printFailuresTo(writer, 25);
                }
                out.print(failures);
                out.println(SUMMARY_LINE + summary.getTestsFoundCount() + " " + summary.getTestsSucceededCount() + " "
                        + summary.getTestsFailedCount() + " " + summary.getTestsAbortedCount() + " "
                        + summary.getTestsSkippedCount() + " " + summary.getContainersFailedCount() + " "
                        + summary.getContainersAbortedCount());
            } catch (Throwable e) {
                LOGGER.error("T158 multicase filter legs could not run", e);
                out.println("T158-LEGS-FAILED " + e);
                status = 1;
            }
            // threads of the engine would keep the JVM alive after the session closed
            System.exit(status);
        }
    }

    /** Prints one line per leg: its status, its name and the failure, if any. */
    private static final class LegPrinter implements TestExecutionListener {

        private final PrintStream out;

        LegPrinter(PrintStream out) {
            this.out = out;
        }

        @Override
        public void executionFinished(TestIdentifier test, TestExecutionResult result) {
            if (test.isTest()) {
                out.println(LEG_LINE + result.getStatus() + " " + test.getDisplayName()
                        + result.getThrowable().map(e -> " " + e).orElse(""));
            }
        }

        @Override
        public void executionSkipped(TestIdentifier test, String reason) {
            if (test.isTest()) {
                out.println(LEG_LINE + "SKIPPED " + test.getDisplayName() + " " + reason);
            }
        }
    }
}
