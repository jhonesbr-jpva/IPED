package iped.rcp.core.processing;

import java.nio.file.Path;

/**
 * Outcome of {@link ProcessingLaunchService#lookUpInstall()} (feature 005,
 * T032): the IPED installation a New Case wizard lists its profiles from,
 * names on its Summary page and launches processing from, and the one the
 * profile manager edits.
 *
 * <p>
 * The lookup reads the file system, possibly a network share named by
 * {@code ~/.iped/ipedRoot.txt}, so the UI runs it off the UI thread, once per
 * wizard or manager session, and then uses this one result for everything:
 * what the user reviewed is what gets launched, even when another processing
 * run rewrites {@code ipedRoot.txt} in the meantime.
 *
 * @param root          the installation to use (the folder holding
 *                      {@code iped.jar}), or {@code null} when none was found
 * @param engineVersion the engine version of {@code root}, read from its
 *                      {@code lib/iped-engine-<version>.jar}, or {@code null}
 *                      when it cannot be told
 * @param rejected      the installation recorded in {@code ipedRoot.txt} that
 *                      was found but that this window cannot launch processing
 *                      from, or {@code null}; only set when {@code root} is
 *                      {@code null}
 */
public record InstallLookup(Path root, String engineVersion, Rejected rejected) {

    /** Why an installation recorded in {@code ipedRoot.txt} is not used. */
    public enum Reason {
        /**
         * Its engine version differs from (or cannot be compared with) this
         * window's: the command line, the case layout and the Java runtime the
         * launch relies on are only known for the same engine version.
         */
        ENGINE_VERSION,
        /**
         * Its bundled Java runtime is not the Java feature release this window
         * runs on, so it is not known to run the launch command (this engine is
         * built for Java 21, and {@code -Djava.security.manager=allow} needs
         * Java 12 to 23).
         */
        JAVA_VERSION
    }

    /**
     * An installation found in {@code ipedRoot.txt} that is not used.
     *
     * @param root     the recorded installation
     * @param reason   why it is not used
     * @param found    its engine or Java version, or {@code null} when it cannot
     *                 be told
     * @param required the engine version or Java feature release this window
     *                 needs
     */
    public record Rejected(Path root, Reason reason, String found, String required) {
    }

    /** @return the result for an installation that is used */
    static InstallLookup found(Path root, String engineVersion) {
        return new InstallLookup(root, engineVersion, null);
    }

    /** @return the result when no installation could be found at all */
    static InstallLookup notFound() {
        return new InstallLookup(null, null, null);
    }

    /** @return the result when the only installation found cannot be used */
    static InstallLookup rejected(Rejected rejected) {
        return new InstallLookup(null, null, rejected);
    }

    /** @return true when an installation to use was found */
    public boolean isFound() {
        return root != null;
    }

    /**
     * @return the installation's {@code profiles/} folder (built-in and user
     *         profiles), or {@code null} when no installation was found
     */
    public Path profilesDir() {
        return root == null ? null : root.resolve(ProcessingLaunchService.PROFILES_DIR);
    }
}
