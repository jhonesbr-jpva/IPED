package iped.rcp.tests.swtbot;

import java.util.ArrayList;
import java.util.List;

/**
 * The steps of the tear-down of a test that shares the workbench and the copies
 * of the case with the tests after it: every step runs, whatever happened to
 * the ones before it (a wait that timed out must not keep the bookmark files of
 * the case from being put back), and {@link #end()} throws their failures, the
 * first one as the cause and the others suppressed.
 */
final class TearDown {

    /** A step of the tear-down. */
    interface Step {

        void run() throws Exception;
    }

    private final List<Throwable> failures = new ArrayList<>();

    /** Runs {@code step}; its failure waits for {@link #end()}. */
    void step(Step step) {
        try {
            step.run();
        } catch (Throwable e) {
            failures.add(e);
        }
    }

    /** Fails with the failures of the steps, when there are any. */
    void end() {
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("tear-down: " + failures.get(0), failures.get(0));
            failures.stream().skip(1).forEach(error::addSuppressed);
            throw error;
        }
    }
}
