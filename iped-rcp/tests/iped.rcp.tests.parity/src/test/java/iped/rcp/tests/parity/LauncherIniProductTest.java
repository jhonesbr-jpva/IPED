package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The launcher configuration of the product, the {@code iped-ui.ini} of every
 * materialized platform ({@link MaterializedProduct}; the release copies the
 * product as {@code ui/}, and the processing copies it into each case):
 * <ul>
 * <li>task T266 (inventory MP-12): the JVM of the UI starts with
 * {@code -Djava.net.useSystemProxies=true}, once, among the VM arguments
 * (after {@code -vmargs}), as the legacy {@code Bootstrap} starts the JVM of
 * the Swing UI ({@code Bootstrap.java:270}, upstream #1446): its default
 * {@code ProxySelector}, which the tile delivery of the map takes
 * ({@code MapTileServerTest}), follows the proxy configured in the
 * system.</li>
 * <li>task T228 (inventory CI-11): {@code --launcher.appendVmargs} comes
 * before {@code -vmargs}, with the {@code -nosplash} of before, so the VM
 * arguments of a {@code -vmargs} on the command line (the user's own, such as
 * {@code -Xmx}, and the {@code -D} the {@code IPED-SearchApp} shims forward)
 * are appended to those of the product instead of replacing them all (the boot
 * delegation, the security manager, the add-opens and add-exports, the Edge
 * default, the bundle file limit, the default instance area).</li>
 * <li>task T145 (inventory AN-08; FR-031): the JVM of the UI is headless,
 * {@code -Djava.awt.headless=true} once among the VM arguments: no AWT window,
 * dialog or {@code Robot} can be made in it, as in the JVM of the SWTBot
 * suite, whose toolkit probe checks the same flag; the shims never forward a
 * key this file defines (CI-11), so a {@code -D} of the user cannot turn it
 * off through them.</li>
 * </ul>
 */
class LauncherIniProductTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(LauncherIniProductTest.class);

    private static final String VMARGS = "-vmargs";
    private static final String SYSTEM_PROXIES = "-Djava.net.useSystemProxies=true";
    private static final String APPEND_VMARGS = "--launcher.appendVmargs";
    private static final String HEADLESS = "-Djava.awt.headless=true";

    @Test
    void theUiJvmFollowsTheProxyOfTheSystem() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assumeFalse(folders.isEmpty(), "no materialized platform");
        for (Path plugins : folders) {
            Path ini = plugins.getParent().resolve("iped-ui.ini");
            assertTrue(Files.isRegularFile(ini), "launcher configuration " + ini);
            String platform = root.relativize(plugins).getName(0).toString();
            List<String> lines = Files.readAllLines(ini, StandardCharsets.UTF_8).stream().map(String::strip).toList();
            int vmargs = lines.indexOf(VMARGS);
            assertTrue(vmargs > 0, platform + ": no " + VMARGS + " in " + ini + ": " + lines);
            List<String> vm = lines.subList(vmargs + 1, lines.size());
            assertTrue(vm.contains(SYSTEM_PROXIES), platform + ": no " + SYSTEM_PROXIES + " among the VM arguments: " + vm);
            assertEquals(1, lines.stream().filter(l -> l.startsWith("-Djava.net.useSystemProxies")).count(),
                    platform + ": one java.net.useSystemProxies in " + lines);
            LOGGER.info("T266 launcher of {}: {}", platform, SYSTEM_PROXIES);
        }
    }

    @Test
    void theVmArgumentsOfTheCommandLineAreAppendedToThoseOfTheProduct() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assumeFalse(folders.isEmpty(), "no materialized platform");
        for (Path plugins : folders) {
            Path ini = plugins.getParent().resolve("iped-ui.ini");
            assertTrue(Files.isRegularFile(ini), "launcher configuration " + ini);
            String platform = root.relativize(plugins).getName(0).toString();
            List<String> lines = Files.readAllLines(ini, StandardCharsets.UTF_8).stream().map(String::strip).toList();
            int vmargs = lines.indexOf(VMARGS);
            assertTrue(vmargs > 0, platform + ": no " + VMARGS + " in " + ini + ": " + lines);
            List<String> launcher = lines.subList(0, vmargs);
            assertEquals(1, launcher.stream().filter(APPEND_VMARGS::equals).count(),
                    platform + ": one " + APPEND_VMARGS + " before " + VMARGS + ": " + lines);
            assertTrue(launcher.contains("-nosplash"), platform + ": -nosplash kept: " + lines);
            assertEquals(1, lines.stream().filter(VMARGS::equals).count(), platform + ": one " + VMARGS + ": " + lines);
            LOGGER.info("T228 launcher of {}: {} before {}", platform, APPEND_VMARGS, VMARGS);
        }
    }

    @Test
    void theUiJvmIsHeadless() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assumeFalse(folders.isEmpty(), "no materialized platform");
        for (Path plugins : folders) {
            Path ini = plugins.getParent().resolve("iped-ui.ini");
            assertTrue(Files.isRegularFile(ini), "launcher configuration " + ini);
            String platform = root.relativize(plugins).getName(0).toString();
            List<String> lines = Files.readAllLines(ini, StandardCharsets.UTF_8).stream().map(String::strip).toList();
            int vmargs = lines.indexOf(VMARGS);
            assertTrue(vmargs > 0, platform + ": no " + VMARGS + " in " + ini + ": " + lines);
            List<String> vm = lines.subList(vmargs + 1, lines.size());
            assertTrue(vm.contains(HEADLESS), platform + ": no " + HEADLESS + " among the VM arguments: " + vm);
            assertEquals(1, lines.stream().filter(l -> l.startsWith("-Djava.awt.headless")).count(),
                    platform + ": one java.awt.headless in " + lines);
            LOGGER.info("T145 launcher of {}: {}", platform, HEADLESS);
        }
    }
}
