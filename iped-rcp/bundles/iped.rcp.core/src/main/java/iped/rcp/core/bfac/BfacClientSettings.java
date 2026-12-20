package iped.rcp.core.bfac;

import iped.engine.config.BFACClientConfig;
import iped.engine.config.ConfigurationManager;

/**
 * The settings of the BFAC client of the open case (task T114, inventory
 * EX-05): the {@code conf/BFACConfig.txt} the engine reads into
 * {@link BFACClientConfig} when a case opens ({@code enableBFACClient},
 * default {@code true}; {@code baseUrl}; {@code maxConcurrentUploads}, default
 * 5), as the legacy context menu and dialog read it
 * ({@code MenuClass.java:337-343}, {@code MenuListener.java:445-455},
 * {@code BfacDialog.java:367-372}).
 *
 * <p>
 * Reads only the engine configuration, never a class of the client layer of
 * {@code iped-bfac}: the context menu asks here whether it shows its item, and
 * the client classes load only when the dialog opens (the static initializer
 * of {@code BfacApiClient} turns off the host name verification of the JDK
 * HTTP client of the process, iped-rcp/CLAUDE.md section 4.3). The engine
 * configuration is process wide and keeps the last case opened after it
 * closes, so the menu asks only while a case is open. Toolkit free.
 */
public final class BfacClientSettings {

    /** The {@code maxConcurrentUploads} of the legacy dialog without a configuration. */
    public static final int DEFAULT_MAX_CONCURRENT_UPLOADS = 5;

    private BfacClientSettings() {
    }

    /** Whether the configuration of the open case enables the BFAC client. */
    public static boolean isEnabled() {
        BFACClientConfig config = config();
        return config != null && config.isEnabled();
    }

    /**
     * The base URL of the BFAC backend in the configuration, or {@code null}
     * without one ({@code BfacApiClient} then uses its own default).
     */
    public static String baseUrl() {
        BFACClientConfig config = config();
        return config == null ? null : config.getBaseUrl();
    }

    /** The parallel uploads of a submission ({@link #DEFAULT_MAX_CONCURRENT_UPLOADS} without a configuration). */
    public static int maxConcurrentUploads() {
        BFACClientConfig config = config();
        return config == null ? DEFAULT_MAX_CONCURRENT_UPLOADS : config.getMaxConcurrentUploads();
    }

    /** The configuration the engine loaded, or {@code null} before any case opened. */
    private static BFACClientConfig config() {
        ConfigurationManager manager = ConfigurationManager.get();
        return manager == null ? null : manager.findObject(BFACClientConfig.class);
    }
}
