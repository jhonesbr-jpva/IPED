package iped.rcp.tests.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.eclipse.osgi.launch.EquinoxFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.Constants;
import org.osgi.framework.launch.Framework;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.tests.parity.webprobe.HttpProbe;

/**
 * T128 (1/2; research R15.1, R15.2 and R15.11, spike S1) — the web engine
 * settings of the product and the HTTP server of the local delivery in the
 * runtime of the product:
 * <ul>
 * <li>the launcher of every materialized platform boot-delegates
 * {@code com.sun.*} (how the bundle of the viewers reaches
 * {@code com.sun.net.httpserver}, module {@code jdk.httpserver}), the Windows
 * one asks for Edge ({@code -Dorg.eclipse.swt.browser.DefaultType=edge}: the
 * default {@code Browser} of SWT 3.126 is Internet Explorer there) and none
 * sets the data folder of WebView2, which the e4 life cycle sets at
 * startup;</li>
 * <li>the JRE the release ships ({@code <iped.install.dir>/jre}, Windows) has
 * the module {@code jdk.httpserver}, and a bundle without imports, in the
 * framework of the product (Equinox 3.20) with the boot delegation of its
 * launcher and without the compatibility fallback to the parent loader,
 * started on that JRE, loads {@code com.sun.net.httpserver} from the platform
 * loader and serves a page on {@code 127.0.0.1}.</li>
 * </ul>
 * The same resolution inside the workbench under test is a leg of the SWTBot
 * {@code WebContentSafetyTest}.
 */
class WebRuntimeProductTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebRuntimeProductTest.class);

    private static final String LINE = "T128-PROBE ";
    private static final String BOOT_DELEGATION = "-Dorg.osgi.framework.bootdelegation=";
    private static final String EDGE_DEFAULT = "-Dorg.eclipse.swt.browser.DefaultType=edge";
    private static final Duration CHILD_TIMEOUT = Duration.ofMinutes(3);

    @TempDir
    Path work;

    @Test
    void theLaunchersBootDelegateComSunAndOnlyWindowsAsksForEdge() throws IOException {
        Path root = MaterializedProduct.root();
        assumeTrue(root != null, "the product of the reactor build is not materialized, skipping");
        List<Path> folders = MaterializedProduct.pluginFolders(root);
        assumeFalse(folders.isEmpty(), "no materialized platform");
        for (Path plugins : folders) {
            Path ini = plugins.getParent().resolve("iped-ui.ini");
            assertTrue(Files.isRegularFile(ini), "launcher configuration " + ini);
            List<String> lines = Files.readAllLines(ini, StandardCharsets.UTF_8).stream().map(String::trim).toList();
            String platform = root.relativize(plugins).getName(0).toString();
            String delegation = lines.stream().filter(l -> l.startsWith(BOOT_DELEGATION)).findFirst().orElse(null);
            assertNotNull(delegation, platform + ": no boot delegation in " + ini);
            assertTrue(List.of(delegation.substring(BOOT_DELEGATION.length()).split(",")).contains("com.sun.*"),
                    platform + ": " + delegation);
            assertEquals("win32".equals(platform), lines.contains(EDGE_DEFAULT), platform + ": " + EDGE_DEFAULT);
            assertFalse(lines.stream().anyMatch(l -> l.startsWith("-Dorg.eclipse.swt.browser.EdgeDataDir")),
                    platform + ": the data folder of WebView2 is set by the life cycle, not the launcher");
            assertFalse(lines.stream().anyMatch(l -> l.startsWith("-Dorg.eclipse.swt.browser.EdgeArgs")),
                    platform + ": the fixed arguments of WebView2 are set by the life cycle (T128 2/2), not the launcher");
            LOGGER.info("T128 launcher of {}: {}{}", platform, delegation,
                    lines.contains(EDGE_DEFAULT) ? ", " + EDGE_DEFAULT : "");
        }
    }

    @Test
    void aBundleOfTheProductFrameworkServesOverTheHttpServerOfTheReleaseJre() throws Exception {
        String install = System.getProperty("iped.install.dir", "");
        assumeTrue(!install.isBlank() && !install.contains("${"), "-Diped.install.dir is not set, skipping");
        Path jre = Path.of(install).resolve("jre");
        Path release = jre.resolve("release");
        assumeTrue(Files.isRegularFile(release),
                "the release has no embedded JRE (Linux runs the system Java), skipping: " + release);
        String modules = Files.readAllLines(release, StandardCharsets.UTF_8).stream()
                .filter(l -> l.startsWith("MODULES=")).findFirst().orElse("MODULES=\"\"");
        List<String> names = List.of(modules.substring("MODULES=".length()).replace("\"", "").trim().split("\\s+"));
        assertTrue(names.contains("jdk.httpserver"), "the release JRE lacks jdk.httpserver: " + modules);

        String delegation = productBootDelegation();
        Path bundle = probeBundle(work.resolve("probe.jar"));
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path java = jre.resolve("bin").resolve(windows ? "java.exe" : "java");
        assertTrue(Files.isRegularFile(java), "the java of the release: " + java);
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-Dfile.encoding=UTF-8", Child.class.getName(),
                bundle.toString(), work.resolve("configuration").toString(), delegation);
        builder.redirectErrorStream(true);
        Process process = ChildClassPath.start(builder);
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    lines.add(line);
                }
            } catch (IOException e) {
                lines.add("READ FAILED " + e);
            }
        }, "T128 probe output");
        reader.setDaemon(true);
        reader.start();
        if (!process.waitFor(CHILD_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor(30, TimeUnit.SECONDS);
            throw new AssertionError("the probe JVM did not end in " + CHILD_TIMEOUT.toMinutes() + " min:\n"
                    + String.join("\n", new ArrayList<>(lines)));
        }
        reader.join(TimeUnit.SECONDS.toMillis(30));
        List<String> output = new ArrayList<>(lines);
        String text = String.join("\n", output);
        assertEquals(0, process.exitValue(), "probe JVM failed:\n" + text);
        Map<String, String> values = new HashMap<>();
        for (String line : output) {
            if (line.startsWith(LINE)) {
                String entry = line.substring(LINE.length());
                int space = entry.indexOf(' ');
                values.put(space < 0 ? entry : entry.substring(0, space), space < 0 ? "" : entry.substring(space + 1));
            }
        }
        assertEquals("jdk.httpserver", values.get("MODULE"), text);
        assertEquals("platform", values.get("LOADER"), "boot delegation reaches the platform loader: " + text);
        assertTrue(values.getOrDefault("PROBE-LOADER", "").startsWith("org.eclipse.osgi"),
                "the probe class is defined by the bundle: " + text);
        assertEquals("200 probe", values.get("SERVED"), text);
        assertEquals("false", values.get("COMPATIBILITY-BOOTDELEGATION"), text);
        LOGGER.info("T128 the release JRE {} serves through com.sun.net.httpserver in a bundle of Equinox {} (boot"
                + " delegation {}): {}", jre, values.get("FRAMEWORK"), delegation, values);
    }

    /** The boot delegation of the Windows launcher of the product, else the one of the product file. */
    private static String productBootDelegation() throws IOException {
        Path root = MaterializedProduct.root();
        if (root != null) {
            for (Path plugins : MaterializedProduct.pluginFolders(root)) {
                Path ini = plugins.getParent().resolve("iped-ui.ini");
                if (Files.isRegularFile(ini)) {
                    for (String line : Files.readAllLines(ini, StandardCharsets.UTF_8)) {
                        if (line.trim().startsWith(BOOT_DELEGATION)) {
                            return line.trim().substring(BOOT_DELEGATION.length());
                        }
                    }
                }
            }
        }
        return "javafx.*,com.sun.*,jdk.*";
    }

    /** A bundle without imports that holds {@link HttpProbe} only. */
    private static Path probeBundle(Path jar) throws IOException {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.putValue(Constants.BUNDLE_MANIFESTVERSION, "2");
        main.putValue(Constants.BUNDLE_SYMBOLICNAME, "iped.rcp.tests.t128.httpprobe");
        main.putValue(Constants.BUNDLE_VERSION, "1.0.0");
        String entry = HttpProbe.class.getName().replace('.', '/') + ".class";
        try (OutputStream file = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(file, manifest);
                InputStream classFile = HttpProbe.class.getClassLoader().getResourceAsStream(entry)) {
            assertNotNull(classFile, "the compiled probe " + entry);
            out.putNextEntry(new JarEntry(entry));
            classFile.transferTo(out);
            out.closeEntry();
        }
        return jar;
    }

    /**
     * Entry point of the probe JVM: the probe bundle, the storage of the
     * framework and the boot delegation of the product.
     */
    static final class Child {

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            int status = 0;
            try {
                Map<String, String> config = new HashMap<>();
                config.put(Constants.FRAMEWORK_STORAGE, args[1]);
                config.put(Constants.FRAMEWORK_STORAGE_CLEAN, Constants.FRAMEWORK_STORAGE_CLEAN_ONFIRSTINIT);
                config.put(Constants.FRAMEWORK_BOOTDELEGATION, args[2]);
                // only the boot delegation of the product: no fallback to the parent loader
                config.put("osgi.compatibility.bootdelegation", "false");
                Framework framework = new EquinoxFactory().newFramework(config);
                framework.start();
                try {
                    out.println(LINE + "FRAMEWORK " + framework.getVersion());
                    out.println(LINE + "COMPATIBILITY-BOOTDELEGATION "
                            + framework.getBundleContext().getProperty("osgi.compatibility.bootdelegation"));
                    Bundle probe = framework.getBundleContext().installBundle(Path.of(args[0]).toUri().toString());
                    Class<?> type = probe.loadClass(HttpProbe.class.getName());
                    String report = (String) type.getMethod("serve").invoke(null);
                    for (String line : report.split("\n")) {
                        out.println(LINE + line);
                    }
                } finally {
                    framework.stop();
                    framework.waitForStop(Duration.ofMinutes(1).toMillis());
                }
            } catch (Throwable e) {
                LoggerFactory.getLogger(Child.class).error("T128 probe child failed", e);
                out.println(LINE + "FAILED " + e);
                status = 1;
            }
            System.exit(status);
        }
    }
}
