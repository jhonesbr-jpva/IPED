package iped.rcp.core.bfac;

import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.bfac.config.BfacConfig;

/**
 * The folder of the BFAC client of the user (task T114): the
 * {@link BfacConfig} of {@code iped-bfac}, reused unchanged (decision (a′) of
 * the user, 2026-12-12), keeps the token and the user name in
 * {@code ~/.bfac/credentials.json} and {@code ~/.bfac/config.json}, the folder
 * of the {@code bfac_cli_frontend}, and makes the folder when it is first
 * asked for: it reads {@code user.home} once, in the constructor of its
 * process-wide instance ({@code BfacConfig.java:32-50}).
 *
 * <p>
 * Test seam: with the system property {@link #HOME_PROP} set (the test
 * harnesses set it to a folder under {@code target/}), the first call of
 * {@link #config()} makes that instance with {@code user.home} pointed at that
 * folder for the duration of the call, and puts {@code user.home} back
 * before it returns: the client then reads and writes only the
 * {@code .bfac} of the test folder, and the real {@code ~/.bfac} of the user
 * is never touched. Since {@code user.home} is a system property of the whole
 * process, the tests call it first on the UI thread while no Job runs. Without
 * the property (the product), {@link #config()} is
 * {@link BfacConfig#getInstance()}.
 *
 * <p>
 * Every use of the client layer by the RCP goes through {@link #config()}
 * first (the dialog calls it before it makes its {@code BfacApiClient}, whose
 * constructors call {@link BfacConfig#getInstance()}).
 */
public final class BfacHome {

    /**
     * System property of the tests: the folder that stands for the home of
     * the user for the BFAC client of this process.
     */
    public static final String HOME_PROP = "iped.rcp.bfac.home";

    private static final Logger LOGGER = LoggerFactory.getLogger(BfacHome.class);

    /** Whether {@link #config()} ran once: only the first call can make the instance. */
    private static boolean asked;

    private BfacHome() {
    }

    /**
     * The instance of the client configuration of the process, made under the
     * test home of {@link #HOME_PROP} by the first call when the property is
     * set.
     */
    public static synchronized BfacConfig config() {
        String testHome = System.getProperty(HOME_PROP);
        if (asked || testHome == null || testHome.isBlank()) {
            asked = true;
            return BfacConfig.getInstance();
        }
        asked = true;
        Path folder = Path.of(testHome).toAbsolutePath();
        String userHome = System.getProperty("user.home");
        BfacConfig config;
        System.setProperty("user.home", folder.toString());
        try {
            config = BfacConfig.getInstance();
        } finally {
            System.setProperty("user.home", userHome);
        }
        if (config.getBfacFolder().startsWith(folder)) {
            LOGGER.info("BFAC client folder of the tests: {}", config.getBfacFolder());
        } else {
            // made before this seam was first asked: the tests must fail on it
            LOGGER.error("The BFAC client folder {} is not under the test home {}", config.getBfacFolder(), folder);
        }
        return config;
    }
}
