package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * T090/T091 lockstep guard: the Tycho reactor does not inherit from the root
 * {@code iped-parent} pom, so the values it must share with it are manual
 * copies in {@code iped-rcp/pom.xml}. This test fails the RCP build when a copy
 * drifts from the root pom:
 * <ul>
 * <li>the project version (the reactor consumes {@code iped-engine} and the
 * {@code iped-app} classes jar of that version from the local repository);</li>
 * <li>{@code sleuthkit.version}: the {@code iped.rcp.sleuthkit} host bundle
 * wraps that datamodel, and the analysis UI opens the case's
 * {@code sleuth.db} with it in process, while the engine is compiled against
 * the root's version;</li>
 * <li>the URL of the {@code mvn-repo} repository, which serves the Sleuthkit
 * artifact that {@code iped.rcp.sleuthkit} depends on directly;</li>
 * <li>{@code java.dbx.version} and {@code telegram.version}: the plugins the
 * release ships in its plugin folder, which {@code EnginePluginsFrameworkTest}
 * attaches to the engine wrapper (T119; review of the wave 3 integration).</li>
 * </ul>
 * The poms are read as text from the source tree found above the working
 * directory; outside a source checkout the test is skipped.
 */
class RcpReactorLockstepTest {

    private static final Pattern ROOT_VERSION = Pattern
            .compile("<artifactId>iped-parent</artifactId>\\s*<version>([^<]+)</version>");
    private static final Pattern RCP_VERSION = Pattern
            .compile("<artifactId>iped-rcp-parent</artifactId>\\s*<version>([^<]+)</version>");
    private static final Pattern SLEUTHKIT_VERSION = Pattern
            .compile("<sleuthkit\\.version>([^<]+)</sleuthkit\\.version>");
    private static final Pattern MVN_REPO_URL = Pattern
            .compile("<id>mvn-repo</id>\\s*<url>([^<]+)</url>");
    private static final Pattern JAVA_DBX_VERSION = Pattern
            .compile("<java\\.dbx\\.version>([^<]+)</java\\.dbx\\.version>");
    private static final Pattern TELEGRAM_VERSION = Pattern
            .compile("<telegram\\.version>([^<]+)</telegram\\.version>");

    @Test
    void rcpReactorKeepsTheRootValuesItCopies() throws IOException {
        Path root = findSourceRoot();
        assumeTrue(root != null, "source tree not found from " + System.getProperty("user.dir"));

        String rootPom = Files.readString(root.resolve("pom.xml"), StandardCharsets.UTF_8);
        String rcpPom = Files.readString(root.resolve("iped-rcp/pom.xml"), StandardCharsets.UTF_8);

        assertEquals(find(ROOT_VERSION, rootPom, "pom.xml"), find(RCP_VERSION, rcpPom, "iped-rcp/pom.xml"),
                "iped-rcp/pom.xml version differs from the root iped-parent version");
        assertEquals(find(SLEUTHKIT_VERSION, rootPom, "pom.xml"), find(SLEUTHKIT_VERSION, rcpPom, "iped-rcp/pom.xml"),
                "iped-rcp/pom.xml sleuthkit.version differs from the root pom: the analysis UI would open"
                        + " sleuth.db with another datamodel than the engine is built against");
        assertEquals(find(MVN_REPO_URL, rootPom, "pom.xml"), find(MVN_REPO_URL, rcpPom, "iped-rcp/pom.xml"),
                "iped-rcp/pom.xml mvn-repo URL differs from the root pom");
        assertEquals(find(JAVA_DBX_VERSION, rootPom, "pom.xml"), find(JAVA_DBX_VERSION, rcpPom, "iped-rcp/pom.xml"),
                "iped-rcp/pom.xml java.dbx.version differs from the root pom: the T119 test would attach another"
                        + " DBX plugin than the release ships");
        assertEquals(find(TELEGRAM_VERSION, rootPom, "pom.xml"), find(TELEGRAM_VERSION, rcpPom, "iped-rcp/pom.xml"),
                "iped-rcp/pom.xml telegram.version differs from the root pom: the T119 test would attach another"
                        + " Telegram decoder than the release ships");
    }

    private static String find(Pattern pattern, String pom, String file) {
        Matcher matcher = pattern.matcher(pom);
        String value = matcher.find() ? matcher.group(1).trim() : null;
        assertNotNull(value, pattern.pattern() + " not found in " + file);
        return value;
    }

    /** Walks up from the working directory to the folder holding both poms. */
    private static Path findSourceRoot() {
        Path base = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (base != null) {
            if (Files.isRegularFile(base.resolve("pom.xml")) && Files.isRegularFile(base.resolve("iped-rcp/pom.xml"))) {
                return base;
            }
            base = base.getParent();
        }
        return null;
    }
}
