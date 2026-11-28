package iped.rcp.core.processing;

/**
 * Test-only bridge to the package-visible launch preparation of
 * {@link ProcessingLaunchService}, for tests outside this package (feature
 * 005, T012 engine-equivalence test in {@code iped.rcp.tests.parity}).
 *
 * <p>
 * Lives in the test sources under the service's package (split package on
 * the plain surefire classpath), so the production visibility of
 * {@link ProcessingLaunchService#prepareProcess(NewCaseRequest)} does not have
 * to be widened. Spawns nothing.
 */
public final class WizardLaunchAccess {

    private WizardLaunchAccess() {
    }

    /**
     * @return the process builder that {@link ProcessingLaunchService#launch}
     *         would start for {@code request}: the validated
     *         {@code <java> -Djava.security.manager=allow -jar <root>/iped.jar <args>}
     *         command and the install root as working directory (streams not
     *         configured yet)
     * @throws LaunchException if the request is invalid or the install folder
     *             ({@value ProcessingLaunchService#INSTALL_DIR_PROP}) cannot be
     *             resolved
     */
    public static ProcessBuilder prepareProcess(NewCaseRequest request) throws LaunchException {
        return ProcessingLaunchService.prepareProcess(request);
    }
}
