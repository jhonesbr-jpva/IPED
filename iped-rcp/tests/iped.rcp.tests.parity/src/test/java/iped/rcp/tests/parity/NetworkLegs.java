package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The legs that reach a host outside this machine (tile servers of the
 * internet, the Maps JavaScript API of Google) are opt-in: they run only with
 * {@code -Diped.rcp.tests.network=true}, which the pom of this module passes
 * from the Maven command line to the test JVM ({@code false} by default). The
 * other legs of a default run only reach addresses of this machine; the traffic
 * measurement of {@link WebViewSharingTest} has an opt-in of its own.
 */
public final class NetworkLegs {

    /** The system property that runs the legs ({@code true}). */
    public static final String NETWORK_PROP = "iped.rcp.tests.network";

    private NetworkLegs() {
    }

    /** Skips the calling test unless the run asked for the legs that reach {@code hosts}. */
    public static void assumeOptedIn(String hosts) {
        assumeTrue(Boolean.getBoolean(NETWORK_PROP),
                "this leg reaches " + hosts + ": set -D" + NETWORK_PROP + "=true to run it");
    }
}
