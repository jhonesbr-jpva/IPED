package iped.app.bootstrap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * T198 (inventory CI-07): the {@code IPED-SearchApp} shims at the root of a
 * case pass the case of their folder to the RCP launcher only when the user's
 * arguments have no {@code -multicases}. With it, like the legacy
 * {@code AppMain} ({@code start}: the cases file of {@code -multicases}, else
 * the case of the folder), only the user's arguments go, so the multicase of
 * the list opens instead of failing with the folder's case joined to it. The
 * Windows shim ({@link SearchAppLauncher}, wrapped by {@code IPED-SearchApp.exe})
 * is checked from its command line and as the standalone jar runs it; the
 * Linux script ({@code resources/rcp/bin/IPED-SearchApp.sh}) runs with the
 * {@code sh} of the machine and a stand-in launcher that records its
 * arguments, and is skipped where there is no {@code sh} on the PATH.
 */
public class SearchAppLauncherTest {

    private static final Path SCRIPT = Path.of("resources", "rcp", "bin", "IPED-SearchApp.sh");

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void withoutMulticasesTheCaseOfTheFolderGoesFirst() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String folder = caseRoot.getAbsolutePath();

        // no arguments: the case of the folder, as before
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, new String[0]));
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, null));
        // the other arguments follow it, as given
        assertEquals(launcher(caseRoot, folder, "--nologfile", "a b"),
                SearchAppLauncher.command(caseRoot, new String[] { "--nologfile", "a b" }));
        // matched exactly, as AppMain and the RCP's CaseArguments match it
        assertEquals(launcher(caseRoot, folder, "-MULTICASES", "list.txt"),
                SearchAppLauncher.command(caseRoot, new String[] { "-MULTICASES", "list.txt" }));
        assertEquals(launcher(caseRoot, folder, "-multicases=list.txt"),
                SearchAppLauncher.command(caseRoot, new String[] { "-multicases=list.txt" }));
    }

    @Test
    public void withMulticasesOnlyTheArgumentsOfTheUserGo() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String list = new File(tmp.getRoot(), "my cases" + File.separator + "case list.txt").getAbsolutePath();

        for (String[] args : new String[][] { { SearchAppLauncher.MULTICASES_ARG, list },
                { "--nologfile", SearchAppLauncher.MULTICASES_ARG, list },
                { SearchAppLauncher.MULTICASES_ARG, list, "--nologfile" },
                // a folder of cases, or a case folder, as AppMain takes them
                { SearchAppLauncher.MULTICASES_ARG, tmp.getRoot().getAbsolutePath() } }) {
            assertEquals(Arrays.toString(args), launcher(caseRoot, args), SearchAppLauncher.command(caseRoot, args));
        }
    }

    /**
     * The jar of the {@code rcp} profile holds only {@code SearchAppLauncher.class},
     * at {@code <case>/iped/lib/iped-searchapp-launcher.jar}, and launch4j runs
     * it with no class path: the class must compile to that single file and
     * need nothing but the JDK, and it finds the case three folders above the
     * jar.
     */
    @Test
    public void theStandaloneJarFindsItsCaseAndBuildsTheSameCommand() throws Exception {
        Path classFile = Path.of(SearchAppLauncher.class.getResource("SearchAppLauncher.class").toURI());
        try (Stream<Path> siblings = Files.list(classFile.getParent())) {
            assertEquals("classes the jar would leave out", List.of(), siblings.map(p -> p.getFileName().toString())
                    .filter(name -> name.startsWith("SearchAppLauncher$")).toList());
        }
        File caseRoot = tmp.newFolder("processed case");
        File jar = new File(caseRoot, "iped/lib/iped-searchapp-launcher.jar");
        assertTrue(jar.getParentFile().mkdirs());
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            out.putNextEntry(new JarEntry("iped/app/bootstrap/SearchAppLauncher.class"));
            Files.copy(classFile, out);
            out.closeEntry();
        }

        String list = new File(tmp.getRoot(), "list.txt").getAbsolutePath();
        try (URLClassLoader loader = new URLClassLoader(new URL[] { jar.toURI().toURL() },
                ClassLoader.getPlatformClassLoader())) {
            Class<?> shim = Class.forName(SearchAppLauncher.class.getName(), true, loader);
            assertNotSame("loaded from the jar alone", SearchAppLauncher.class, shim);
            Method resolveCaseRoot = shim.getDeclaredMethod("resolveCaseRoot");
            resolveCaseRoot.setAccessible(true);
            Method command = shim.getDeclaredMethod("command", File.class, String[].class);
            command.setAccessible(true);

            File root = (File) resolveCaseRoot.invoke(null);
            assertEquals(caseRoot.getCanonicalFile(), root.getCanonicalFile());
            for (String[] args : new String[][] { {}, { "--nologfile" }, { SearchAppLauncher.MULTICASES_ARG, list } }) {
                assertEquals(Arrays.toString(args), SearchAppLauncher.command(root, args),
                        command.invoke(null, root, args));
            }
        }
    }

    /**
     * The Linux shim with the {@code sh} of the machine (dash on Ubuntu; the
     * one of Git for Windows here). The stand-in launcher records its
     * arguments and, when its first argument is a folder holding the marker
     * of the case root, that marker: the case root as the shell names it
     * ({@code pwd}), whatever form the shell gives its paths.
     */
    @Test
    public void theLinuxScriptPassesTheCaseOnlyWithoutMulticases() throws Exception {
        assumeTrue("no sh on the PATH", shellAvailable());
        assertTrue("script not found from " + System.getProperty("user.dir") + ": " + SCRIPT,
                Files.isRegularFile(SCRIPT));
        File caseRoot = tmp.newFolder("case root");
        File script = new File(caseRoot, "IPED-SearchApp.sh");
        Files.copy(SCRIPT, script.toPath());
        File ui = new File(caseRoot, "iped/ui");
        assertTrue(ui.mkdirs());
        File launcher = new File(ui, "iped-ui");
        Files.writeString(launcher.toPath(), "#!/bin/sh\n" //
                + "dir=\"$(dirname \"$0\")\"\n" //
                + "for a in \"$@\"; do printf '%s\\n' \"$a\"; done > \"$dir/args.txt\"\n" //
                + "if [ -f \"$1/case-root-marker.txt\" ]; then cat \"$1/case-root-marker.txt\" > \"$dir/marker.txt\"; fi\n",
                StandardCharsets.UTF_8);
        launcher.setExecutable(true);
        String marker = UUID.randomUUID().toString();
        Files.writeString(new File(caseRoot, "case-root-marker.txt").toPath(), marker, StandardCharsets.UTF_8);
        String list = new File(tmp.getRoot(), "my cases" + File.separator + "case list.txt").getAbsolutePath();

        // no arguments: the case root alone, as before
        List<String> received = runScript(script, ui);
        assertEquals(received.toString(), 1, received.size());
        assertEquals("the case root first", marker, markerOf(ui));
        // other arguments follow the case root, as given
        received = runScript(script, ui, "--nologfile", "a b");
        assertEquals(List.of("--nologfile", "a b"), received.subList(1, received.size()));
        assertEquals("the case root first", marker, markerOf(ui));
        received = runScript(script, ui, "-MULTICASES", list);
        assertEquals(List.of("-MULTICASES", list), received.subList(1, received.size()));
        assertEquals("the case root first", marker, markerOf(ui));
        // -multicases: only the user's arguments
        for (String[] args : new String[][] { { "-multicases", list }, { "--nologfile", "-multicases", list },
                { "-multicases", list, "--nologfile" } }) {
            assertEquals(Arrays.toString(args), Arrays.asList(args), runScript(script, ui, args));
            assertFalse("no case root with " + Arrays.toString(args), new File(ui, "marker.txt").exists());
        }
    }

    /** The launcher of the case, {@code -vm} with its JRE, then {@code rest}. */
    private static List<String> launcher(File caseRoot, String... rest) {
        List<String> command = new ArrayList<>(List.of(new File(caseRoot, "iped/ui/iped-ui.exe").getAbsolutePath(),
                "-vm", new File(caseRoot, "iped/jre/bin").getAbsolutePath()));
        command.addAll(Arrays.asList(rest));
        return command;
    }

    private static boolean shellAvailable() throws InterruptedException {
        try {
            Process process = new ProcessBuilder("sh", "-c", "exit 0").redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** Runs the shim with {@code sh}; returns the arguments the stand-in launcher received. */
    private static List<String> runScript(File script, File ui, String... args) throws Exception {
        File received = new File(ui, "args.txt");
        Files.deleteIfExists(received.toPath());
        Files.deleteIfExists(new File(ui, "marker.txt").toPath());
        File log = new File(ui.getParentFile(), "sh.log");
        List<String> command = new ArrayList<>(List.of("sh", script.getAbsolutePath().replace('\\', '/')));
        command.addAll(Arrays.asList(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("sh did not end: " + command);
        }
        String output = Files.readString(log.toPath(), StandardCharsets.UTF_8);
        assertEquals(command + ": " + output, 0, process.exitValue());
        assertTrue(command + ": the launcher was not started: " + output, received.isFile());
        return Files.readAllLines(received.toPath(), StandardCharsets.UTF_8);
    }

    private static String markerOf(File ui) throws IOException {
        File marker = new File(ui, "marker.txt");
        return marker.isFile() ? Files.readString(marker.toPath(), StandardCharsets.UTF_8) : null;
    }
}
