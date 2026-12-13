package iped.app.bootstrap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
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
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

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
 *
 * <p>
 * T240 (inventory CI-14): the {@code rcp} profile of this module's pom gives
 * the script it copies to {@code release/bin} mode 755, and on a POSIX file
 * system the script with that mode runs by itself ({@code ./IPED-SearchApp.sh}),
 * as the processing now leaves its copy at the case root.
 */
public class SearchAppLauncherTest {

    private static final Path SCRIPT = Path.of("resources", "rcp", "bin", "IPED-SearchApp.sh");

    /** The pom of this module, whose {@code rcp} profile copies {@link #SCRIPT} to the release. */
    private static final Path POM = Path.of("pom.xml");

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
        File ui = standInLauncher(caseRoot);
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

    /**
     * T240: the {@code rcp} profile gives the script it copies to
     * {@code release/bin} mode 755, as the {@code chmod-linux-launcher} of the
     * product does with {@code ui/iped-ui}. The resources copy does not keep the
     * executable bit, so the release had the script with mode 644. The chmod runs
     * after the copy: both in the {@code package} phase, and
     * {@code maven-antrun-plugin} declared only in the profile, as its last
     * plugin, so Maven appends it after the plugins of the build, which hold
     * {@code maven-resources-plugin}, and runs the executions of a phase in that
     * order. The Ant target names the folder of {@code release.dir} with
     * {@code project.basedir}: Ant does not know
     * {@code project.parent.build.directory}, the root of {@code release.dir},
     * which Maven resolves only in plugin parameters (a {@code release.dir} in the
     * target failed the first Linux build of T240 with "does not exist"). On
     * Windows the Ant {@code chmod} task does nothing.
     */
    @Test
    public void theRcpProfileGivesTheReleaseScriptTheExecutableBit() throws Exception {
        Element project = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(POM.toFile())
                .getDocumentElement();
        Element profile = null;
        for (Element candidate : children(child(project, "profiles"), "profile")) {
            if ("rcp".equals(text(candidate, "id"))) {
                profile = candidate;
            }
        }
        assertNotNull("profile rcp in " + POM.toAbsolutePath(), profile);
        List<Element> plugins = children(child(child(profile, "build"), "plugins"), "plugin");
        Element resources = plugin(plugins, "maven-resources-plugin");
        Element antrun = plugin(plugins, "maven-antrun-plugin");
        Element copy = execution(resources, "copy-rcp-searchapp-sh");
        Element chmod = execution(antrun, "chmod-rcp-searchapp-sh");

        // the copy of this script to the release, and the chmod of the copied file
        Element copyConfiguration = child(copy, "configuration");
        String bin = text(copyConfiguration, "outputDirectory");
        assertEquals("${release.dir}/bin", bin);
        assertEquals("${resources.dir}/rcp/bin",
                text(child(child(copyConfiguration, "resources"), "resource"), "directory"));
        Element task = child(child(child(chmod, "configuration"), "target"), "chmod");
        assertEquals("755", task.getAttribute("perm"));
        Element fileset = child(task, "fileset");
        // release.dir/bin, in the words the Ant target can resolve (the parent of this module is the root pom of
        // the repository, whose build directory is the default target)
        assertEquals("${project.parent.build.directory}/release/iped-${project.version}",
                text(child(project, "properties"), "release.dir"));
        assertEquals("${project.basedir}/../target/release/iped-${project.version}/bin", fileset.getAttribute("dir"));
        assertEquals(SCRIPT.getFileName().toString(), child(fileset, "include").getAttribute("name"));

        // after the copy
        assertEquals("package", text(copy, "phase"));
        assertEquals("package", text(chmod, "phase"));
        assertEquals("maven-antrun-plugin is the last plugin of the profile", plugins.size() - 1,
                plugins.indexOf(antrun));
        assertTrue(plugins.indexOf(resources) < plugins.indexOf(antrun));
        assertNull("maven-antrun-plugin is declared only in the profile",
                plugin(children(child(child(project, "build"), "plugins"), "plugin"), "maven-antrun-plugin"));
        assertEquals("rwxr-xr-x", PosixFilePermissions.toString(permissions(task.getAttribute("perm"))));
    }

    /**
     * T240: on a POSIX file system the script runs by itself
     * ({@code ./IPED-SearchApp.sh}) with the mode the {@code rcp} profile gives
     * the release's copy and the processing gives the case's copy, through its
     * {@code #!/bin/sh} line; with the mode the resources copy and the processing
     * left before T240, the system refuses to run it.
     */
    @Test
    public void theScriptWithTheModeOfTheReleaseRunsByItself() throws Exception {
        File caseRoot = tmp.newFolder("case root");
        assumeTrue("no POSIX permissions on " + caseRoot, Files.getFileStore(caseRoot.toPath())
                .supportsFileAttributeView(PosixFileAttributeView.class));
        File script = new File(caseRoot, "IPED-SearchApp.sh");
        Files.copy(SCRIPT, script.toPath());
        File ui = standInLauncher(caseRoot);
        String marker = UUID.randomUUID().toString();
        Files.writeString(new File(caseRoot, "case-root-marker.txt").toPath(), marker, StandardCharsets.UTF_8);

        Files.setPosixFilePermissions(script.toPath(), PosixFilePermissions.fromString("rw-r--r--"));
        IOException refused = assertThrows(IOException.class,
                () -> new ProcessBuilder(script.getAbsolutePath()).start().destroyForcibly());
        assertTrue(refused.toString(), refused.getMessage().matches("(?s).*error(=|: )13\\b.*"));

        Files.setPosixFilePermissions(script.toPath(), permissions("755"));
        List<String> received = run(List.of(script.getAbsolutePath()), ui);
        assertEquals(received.toString(), 1, received.size());
        assertEquals("the case root first", marker, markerOf(ui));
        received = run(List.of(script.getAbsolutePath(), "--nologfile", "a b"), ui);
        assertEquals(List.of("--nologfile", "a b"), received.subList(1, received.size()));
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

    /**
     * The stand-in launcher {@code <caseRoot>/iped/ui/iped-ui}, executable: it
     * records its arguments in {@code args.txt} and, when its first argument is a
     * folder holding the marker of the case root, that marker in
     * {@code marker.txt}.
     *
     * @return the folder of the launcher
     */
    private static File standInLauncher(File caseRoot) throws IOException {
        File ui = new File(caseRoot, "iped/ui");
        assertTrue(ui.mkdirs());
        File launcher = new File(ui, "iped-ui");
        Files.writeString(launcher.toPath(), "#!/bin/sh\n" //
                + "dir=\"$(dirname \"$0\")\"\n" //
                + "for a in \"$@\"; do printf '%s\\n' \"$a\"; done > \"$dir/args.txt\"\n" //
                + "if [ -f \"$1/case-root-marker.txt\" ]; then cat \"$1/case-root-marker.txt\" > \"$dir/marker.txt\"; fi\n",
                StandardCharsets.UTF_8);
        launcher.setExecutable(true);
        return ui;
    }

    /** Runs the shim with {@code sh}; returns the arguments the stand-in launcher received. */
    private static List<String> runScript(File script, File ui, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("sh", script.getAbsolutePath().replace('\\', '/')));
        command.addAll(Arrays.asList(args));
        return run(command, ui);
    }

    /** Runs {@code command}; returns the arguments the stand-in launcher in {@code ui} received. */
    private static List<String> run(List<String> command, File ui) throws Exception {
        File received = new File(ui, "args.txt");
        Files.deleteIfExists(received.toPath());
        Files.deleteIfExists(new File(ui, "marker.txt").toPath());
        File log = new File(ui.getParentFile(), "sh.log");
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

    /** The permissions of an octal mode such as {@code 755}. */
    private static Set<PosixFilePermission> permissions(String octal) {
        int mode = Integer.parseInt(octal, 8);
        PosixFilePermission[] bits = PosixFilePermission.values(); // OWNER_READ (0400) ... OTHERS_EXECUTE (0001)
        Set<PosixFilePermission> permissions = EnumSet.noneOf(PosixFilePermission.class);
        for (int i = 0; i < bits.length; i++) {
            if ((mode & (1 << (bits.length - 1 - i))) != 0) {
                permissions.add(bits[i]);
            }
        }
        return permissions;
    }

    /** The child elements of {@code parent} named {@code name}, in document order. */
    private static List<Element> children(Element parent, String name) {
        List<Element> children = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && name.equals(node.getNodeName())) {
                children.add((Element) node);
            }
        }
        return children;
    }

    /** The only child element of {@code parent} named {@code name}. */
    private static Element child(Element parent, String name) {
        List<Element> children = children(parent, name);
        assertEquals("<" + name + "> in <" + parent.getNodeName() + ">", 1, children.size());
        return children.get(0);
    }

    private static String text(Element parent, String name) {
        return child(parent, name).getTextContent().trim();
    }

    /** The plugin of {@code plugins} with that artifact id, or {@code null}. */
    private static Element plugin(List<Element> plugins, String artifactId) {
        for (Element plugin : plugins) {
            if (artifactId.equals(text(plugin, "artifactId"))) {
                return plugin;
            }
        }
        return null;
    }

    private static Element execution(Element plugin, String id) {
        assertNotNull(plugin);
        for (Element execution : children(child(plugin, "executions"), "execution")) {
            if (id.equals(text(execution, "id"))) {
                return execution;
            }
        }
        throw new AssertionError("execution " + id + " not found");
    }
}
