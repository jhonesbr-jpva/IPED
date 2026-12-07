package iped.rcp.core.processing;

import java.nio.file.Path;
import java.util.List;

/**
 * Test-only bridge to the package-visible constructor of
 * {@link ProcessingJobHandle}, for tests outside this package that observe a
 * real, short subprocess as a processing job (T147: the near-live wait of
 * {@code iped.rcp.casecreation}, {@code NearLiveWaitTest}).
 *
 * <p>
 * Lives in the test sources under the handle's package (split package on the
 * plain surefire classpath), like {@link WizardLaunchAccess}, so the
 * production visibility of the constructor does not have to be widened.
 */
public final class ProcessingJobAccess {

    private ProcessingJobAccess() {
    }

    /**
     * @param outputDir   the output folder of the job (the case folder it would
     *                    create); it does not have to exist
     * @param commandLine the command line that started {@code process}
     * @param process     the subprocess observed as the job
     * @return the handle of a job of an unknown installation (its log is then
     *         only looked for in the temporary folder)
     */
    public static ProcessingJobHandle handle(Path outputDir, List<String> commandLine, Process process) {
        return new ProcessingJobHandle(outputDir, outputDir.resolve("iped"), commandLine, process);
    }
}
