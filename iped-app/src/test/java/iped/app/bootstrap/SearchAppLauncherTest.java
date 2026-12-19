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
import java.io.InputStream;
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
import java.util.Collections;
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
 *
 * <p>
 * T228 (inventory CI-11): the system properties given to the JVM of the
 * Windows shim (the {@code -D} options launch4j gives it: its own and the
 * lines of {@code IPED-SearchApp.l4j.ini}), and the leading {@code -D}
 * arguments of the Linux script, go last, after
 * {@code --launcher.appendVmargs -vmargs} (or after the user's own
 * {@code -vmargs}), without the keys the launcher configuration of the case
 * ({@code iped/ui/iped-ui.ini}) or the user's own VM arguments define, nor
 * {@code java.class.path} and {@code java.library.path}; other JVM options are
 * not forwarded, and without a readable {@code iped-ui.ini} the line is the
 * one of before.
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
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, new String[0], List.of()));
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, null, null));
        // the other arguments follow it, as given
        assertEquals(launcher(caseRoot, folder, "--nologfile", "a b"),
                SearchAppLauncher.command(caseRoot, new String[] { "--nologfile", "a b" }, List.of()));
        // matched exactly, as AppMain and the RCP's CaseArguments match it
        assertEquals(launcher(caseRoot, folder, "-MULTICASES", "list.txt"),
                SearchAppLauncher.command(caseRoot, new String[] { "-MULTICASES", "list.txt" }, List.of()));
        assertEquals(launcher(caseRoot, folder, "-multicases=list.txt"),
                SearchAppLauncher.command(caseRoot, new String[] { "-multicases=list.txt" }, List.of()));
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
            assertEquals(Arrays.toString(args), launcher(caseRoot, args), SearchAppLauncher.command(caseRoot, args, List.of()));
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
            Method command = shim.getDeclaredMethod("command", File.class, String[].class, List.class);
            command.setAccessible(true);
            Method jvmArguments = shim.getDeclaredMethod("jvmArguments");
            jvmArguments.setAccessible(true);

            File root = (File) resolveCaseRoot.invoke(null);
            assertEquals(caseRoot.getCanonicalFile(), root.getCanonicalFile());
            assertEquals("the arguments of this JVM", SearchAppLauncher.jvmArguments(), jvmArguments.invoke(null));
            writeIni(caseRoot, "-Dorg.osgi.framework.bootdelegation=com.sun.*");
            List<String> jvmArgs = List.of("-Djava.security.manager=allow", "-DenableTriageGui", "-Xmx64m",
                    "-Dorg.osgi.framework.bootdelegation=x");
            for (String[] args : new String[][] { {}, { "--nologfile" }, { SearchAppLauncher.MULTICASES_ARG, list } }) {
                for (List<String> given : List.of(List.<String> of(), jvmArgs)) {
                    assertEquals(Arrays.toString(args) + " " + given, SearchAppLauncher.command(root, args, given),
                            command.invoke(null, root, args, given));
                }
            }
            assertEquals(launcher(root, root.getAbsolutePath(), "--launcher.appendVmargs", "-vmargs",
                    "-Djava.security.manager=allow", "-DenableTriageGui"), command.invoke(null, root, new String[0], jvmArgs));
        }
    }

    /**
     * T228: without a system property among the arguments of its JVM, the shim
     * builds the line of before: none at all, only other JVM options (the
     * memory ones, such as {@code -Xmx}, and the module and agent ones are
     * never forwarded), or only properties the launcher configuration of the
     * case defines.
     */
    @Test
    public void withoutAPropertyToForwardTheLineIsTheOneOfBefore() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String folder = caseRoot.getAbsolutePath();
        writeIni(caseRoot, PRODUCT_VM_ARGS);
        for (List<String> jvmArgs : List.of(List.<String> of(),
                List.of("-Xmx4g", "-Xms512m", "-Xss4m", "-XX:MaxRAMPercentage=50",
                        "--add-opens=java.base/java.util=ALL-UNNAMED", "-javaagent:agent.jar", "-ea"),
                List.of("-Djava.security.manager=allow", "-Dfile.encoding=Cp1252",
                        "-Dorg.osgi.framework.bootdelegation=x", "-Djava.class.path=a.jar", "-Djava.library.path=lib"),
                List.of("-D", "-D=value"))) {
            assertEquals(jvmArgs.toString(), launcher(caseRoot, folder),
                    SearchAppLauncher.command(caseRoot, new String[0], jvmArgs));
            assertEquals(jvmArgs.toString(), launcher(caseRoot, folder, "--nologfile"),
                    SearchAppLauncher.command(caseRoot, new String[] { "--nologfile" }, jvmArgs));
        }
    }

    /**
     * T228: a property of the JVM of the shim, {@code -DenableTriageGui} as the
     * {@code IPED-SearchApp.l4j.ini} gives it (T191), goes after
     * {@code --launcher.appendVmargs -vmargs}, after the case and the user's
     * arguments, with the others the configuration does not define, as given
     * and in their order; the {@code -Djava.security.manager=allow} of
     * launch4j, which the configuration defines, and the memory options do
     * not.
     */
    @Test
    public void thePropertiesOfTheShimJvmGoAfterAppendVmargs() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String folder = caseRoot.getAbsolutePath();
        writeIni(caseRoot, PRODUCT_VM_ARGS);
        List<String> jvmArgs = List.of("-Djava.security.manager=allow", "-DenableTriageGui", "-Xmx4g",
                "-Duser.language=en", "-Dsome.path=C:\\my cases\\a b", "-Dempty=");
        List<String> tail = List.of("--launcher.appendVmargs", "-vmargs", "-DenableTriageGui", "-Duser.language=en",
                "-Dsome.path=C:\\my cases\\a b", "-Dempty=");

        assertEquals(concat(launcher(caseRoot, folder), tail), SearchAppLauncher.command(caseRoot, new String[0], jvmArgs));
        assertEquals(concat(launcher(caseRoot, folder, "--nologfile", "a b"), tail),
                SearchAppLauncher.command(caseRoot, new String[] { "--nologfile", "a b" }, jvmArgs));
        String list = new File(tmp.getRoot(), "case list.txt").getAbsolutePath();
        // -multicases: only the user's arguments, then the properties
        assertEquals(concat(launcher(caseRoot, SearchAppLauncher.MULTICASES_ARG, list), tail),
                SearchAppLauncher.command(caseRoot, new String[] { SearchAppLauncher.MULTICASES_ARG, list }, jvmArgs));
        // the key of a property given twice is forwarded twice, so the last value wins in the UI too
        assertEquals(concat(launcher(caseRoot, folder), List.of("--launcher.appendVmargs", "-vmargs", "-Da=1", "-Da=2")),
                SearchAppLauncher.command(caseRoot, new String[0], List.of("-Da=1", "-Da=2")));
    }

    /**
     * T228: a key the launcher configuration of the case defines is never
     * forwarded, so the shim never overrides a property of the product: the
     * ones it has today and those a later task adds to it, such as
     * {@code -Djava.awt.headless=true} (T145) — the file is read when the shim
     * runs. Lines with CRLF, a key without value and trailing blanks count as
     * the Equinox launcher reads them; neither do {@code java.class.path} and
     * {@code java.library.path}, which the launch chain sets itself.
     */
    @Test
    public void theKeysTheLauncherConfigurationDefinesAreNeverForwarded() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String folder = caseRoot.getAbsolutePath();
        List<String> ini = new ArrayList<>(PRODUCT_VM_ARGS);
        ini.add("-Djava.awt.headless=true");
        ini.add("-Dsome.flag   ");
        writeIniCrlf(caseRoot, ini);
        List<String> jvmArgs = List.of("-Djava.awt.headless=false", "-DenableTriageGui",
                "-Dorg.osgi.framework.bootdelegation=javafx.*", "-Dosgi.instance.area.default=@user.home/x",
                "-Djava.net.useSystemProxies=false", "-Dsome.flag=1", "-Djava.class.path=x.jar",
                "-Djava.library.path=lib", "-Dorg.eclipse.swt.browser.DefaultType=ie");
        assertEquals(concat(launcher(caseRoot, folder), List.of("--launcher.appendVmargs", "-vmargs", "-DenableTriageGui")),
                SearchAppLauncher.command(caseRoot, new String[0], jvmArgs));
    }

    /**
     * T228: without a readable launcher configuration (none, or a folder in
     * its place) the shim does not know the keys of the product and builds
     * the line of before, as a property could otherwise override one of them.
     */
    @Test
    public void withoutTheLauncherConfigurationTheLineIsTheOneOfBefore() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String folder = caseRoot.getAbsolutePath();
        List<String> jvmArgs = List.of("-DenableTriageGui");
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, new String[0], jvmArgs));
        assertTrue(new File(caseRoot, SearchAppLauncher.LAUNCHER_INI).mkdirs());
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, new String[0], jvmArgs));
    }

    /**
     * T228: with a {@code -vmargs} among the user's arguments (matched ignoring
     * case, as the Equinox launcher matches it), the properties go after the
     * user's VM arguments, without a second {@code -vmargs}; a key those VM
     * arguments define is not forwarded, so what the user writes on the
     * command line wins over the configuration of the shim. Precedence in the
     * JVM of the UI (the last value of a key wins): the {@code iped-ui.ini}
     * of the product, then the user's VM arguments, then the properties of the
     * shim, which no key of the two others is.
     */
    @Test
    public void theVmArgumentsOfTheUserComeFirstAndWin() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String folder = caseRoot.getAbsolutePath();
        writeIni(caseRoot, PRODUCT_VM_ARGS);
        List<String> jvmArgs = List.of("-DenableTriageGui", "-Duser.language=en", "-Duser.country=US");
        for (String vmargs : List.of("-vmargs", "-VMARGS", "-VmArgs")) {
            String[] args = { "--nologfile", vmargs, "-Xmx8g", "-Duser.language=pt" };
            assertEquals(vmargs, concat(concat(launcher(caseRoot, folder), Arrays.asList(args)),
                    List.of("-DenableTriageGui", "-Duser.country=US")),
                    SearchAppLauncher.command(caseRoot, args, jvmArgs));
        }
        // a -D of the user before -vmargs is an application argument, not a VM argument
        String[] args = { "-Duser.language=pt", "-vmargs", "-Xmx8g" };
        assertEquals(concat(concat(launcher(caseRoot, folder), Arrays.asList(args)), List.of("-DenableTriageGui",
                "-Duser.language=en", "-Duser.country=US")), SearchAppLauncher.command(caseRoot, args, jvmArgs));
    }

    /**
     * T228: the shim as launch4j runs it — {@code java <options> -jar
     * iped-searchapp-launcher.jar}, where the options are the
     * {@code -Djava.security.manager=allow} of launch4j and the lines of the
     * {@code IPED-SearchApp.l4j.ini} — reads its properties from the arguments
     * of its JVM ({@code jvmArguments}, which {@code main} passes to
     * {@code command}). A child JVM with such options, the jar of the shim
     * and a probe that prints that line; the environment without the
     * variables whose options the JVM would add.
     */
    @Test
    public void theShimReadsThePropertiesGivenToItsJvm() throws Exception {
        Path classFile = Path.of(SearchAppLauncher.class.getResource("SearchAppLauncher.class").toURI());
        Path probeClass = Path.of(SearchAppLauncherTest.class.getResource("SearchAppLauncherProbe.class").toURI());
        File caseRoot = tmp.newFolder("processed case");
        File jar = new File(caseRoot, "iped/lib/iped-searchapp-launcher.jar");
        assertTrue(jar.getParentFile().mkdirs());
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            out.putNextEntry(new JarEntry("iped/app/bootstrap/SearchAppLauncher.class"));
            Files.copy(classFile, out);
            out.closeEntry();
        }
        writeIni(caseRoot, PRODUCT_VM_ARGS);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = jar.getAbsolutePath() + File.pathSeparator + probeClass.getParent().getParent().getParent()
                .getParent().toString();
        ProcessBuilder builder = new ProcessBuilder(java, "-Djava.security.manager=allow", "-DenableTriageGui",
                "-Xmx64m", "-Duser.language=en", "-cp", classPath, "iped.app.bootstrap.SearchAppLauncherProbe",
                caseRoot.getAbsolutePath(), "--nologfile");
        for (String variable : List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
            builder.environment().remove(variable);
        }
        File output = new File(tmp.getRoot(), "probe.txt");
        Process process = builder.redirectErrorStream(true).redirectOutput(output).start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("the probe JVM did not end");
        }
        List<String> lines = Files.readAllLines(output.toPath(), StandardCharsets.UTF_8);
        assertEquals(lines.toString(), 0, process.exitValue());
        assertEquals(concat(launcher(caseRoot, caseRoot.getAbsolutePath(), "--nologfile"),
                List.of("--launcher.appendVmargs", "-vmargs", "-DenableTriageGui", "-Duser.language=en")), lines);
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
     * T228: the Linux shim with the {@code sh} of the machine moves the
     * {@code -D...} arguments that come before the others to the end, after
     * {@code --launcher.appendVmargs -vmargs} or after the user's own
     * {@code -vmargs}, without the keys the {@code iped-ui.ini} of the case (by
     * its {@code -D} lines, CRLF included) or the user's VM arguments define,
     * nor {@code java.class.path} and {@code java.library.path}; with
     * {@code -multicases} without the case; and without a readable
     * {@code iped-ui.ini} it leaves them where they are, as before.
     */
    @Test
    public void theLinuxScriptForwardsTheLeadingProperties() throws Exception {
        assumeTrue("no sh on the PATH", shellAvailable());
        File caseRoot = tmp.newFolder("case root");
        File script = new File(caseRoot, "IPED-SearchApp.sh");
        Files.copy(SCRIPT, script.toPath());
        File ui = standInLauncher(caseRoot);
        String marker = UUID.randomUUID().toString();
        Files.writeString(new File(caseRoot, "case-root-marker.txt").toPath(), marker, StandardCharsets.UTF_8);
        String list = new File(tmp.getRoot(), "my cases" + File.separator + "case list.txt").getAbsolutePath();

        // without iped-ui.ini: the arguments as given, after the case, as before
        List<String> received = runScript(script, ui, "-DenableTriageGui", "--nologfile");
        assertEquals(List.of("-DenableTriageGui", "--nologfile"), received.subList(1, received.size()));
        assertEquals("the case root first", marker, markerOf(ui));

        List<String> ini = new ArrayList<>(PRODUCT_VM_ARGS);
        ini.add("-Djava.awt.headless=true");
        ini.add("-Dsome.flag   ");
        writeIniCrlf(caseRoot, ini);
        // no property: as before
        received = runScript(script, ui, "--nologfile", "a b");
        assertEquals(List.of("--nologfile", "a b"), received.subList(1, received.size()));
        assertEquals("the case root first", marker, markerOf(ui));
        // a property goes after --launcher.appendVmargs -vmargs, after the user's arguments
        received = runScript(script, ui, "-DenableTriageGui");
        assertEquals(List.of("--launcher.appendVmargs", "-vmargs", "-DenableTriageGui"), received.subList(1, received.size()));
        assertEquals("the case root first", marker, markerOf(ui));
        received = runScript(script, ui, "-DenableTriageGui", "-Dsome.path=/my cases/a b", "--nologfile", "a b");
        assertEquals(List.of("--nologfile", "a b", "--launcher.appendVmargs", "-vmargs", "-DenableTriageGui",
                "-Dsome.path=/my cases/a b"), received.subList(1, received.size()));
        assertEquals("the case root first", marker, markerOf(ui));
        // the keys of the ini and of the launch chain are never forwarded
        received = runScript(script, ui, "-Djava.awt.headless=false", "-Dorg.osgi.framework.bootdelegation=x",
                "-Dsome.flag=1", "-Djava.class.path=x.jar", "-Djava.library.path=lib", "-D", "-DenableTriageGui",
                "--nologfile");
        assertEquals(List.of("--nologfile", "--launcher.appendVmargs", "-vmargs", "-DenableTriageGui"),
                received.subList(1, received.size()));
        // only keys of the ini: as before, without the properties
        received = runScript(script, ui, "-Djava.awt.headless=false", "--nologfile");
        assertEquals(List.of("--nologfile"), received.subList(1, received.size()));
        assertEquals("the case root first", marker, markerOf(ui));
        // the user's own -vmargs (any case): after the user's VM arguments, whose keys win
        for (String vmargs : List.of("-vmargs", "-VMARGS")) {
            received = runScript(script, ui, "-DenableTriageGui", "-Duser.language=en", "--nologfile", vmargs, "-Xmx8g",
                    "-Duser.language=pt");
            assertEquals(vmargs, List.of("--nologfile", vmargs, "-Xmx8g", "-Duser.language=pt", "-DenableTriageGui"),
                    received.subList(1, received.size()));
            assertEquals("the case root first", marker, markerOf(ui));
        }
        // -multicases: only the user's arguments, then the properties
        assertEquals(List.of("-multicases", list, "--launcher.appendVmargs", "-vmargs", "-DenableTriageGui"),
                runScript(script, ui, "-DenableTriageGui", "-multicases", list));
        assertFalse("no case root with -multicases", new File(ui, "marker.txt").exists());
        // a -D after another argument is an application argument, as before
        received = runScript(script, ui, "--nologfile", "-DenableTriageGui");
        assertEquals(List.of("--nologfile", "-DenableTriageGui"), received.subList(1, received.size()));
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

    /**
     * The VM arguments of the launcher configuration of the product
     * ({@code iped-ui.product}, the {@code iped-ui.ini} of the release), with
     * the {@code -Dorg.eclipse.swt.browser.DefaultType=edge} of Windows.
     */
    private static final List<String> PRODUCT_VM_ARGS = List.of("--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-exports=java.desktop/sun.awt.image=ALL-UNNAMED", "-Djava.security.manager=allow",
            "-Dorg.osgi.framework.bootdelegation=javafx.*,com.sun.*,jdk.*", "-Dfile.encoding=UTF-8",
            "-Djava.net.useSystemProxies=true", "-Dosgi.bundlefile.limit=2000",
            "-Dosgi.instance.area.default=@user.home/.iped/ui-workspaces/default",
            "-Dorg.eclipse.swt.browser.DefaultType=edge");

    /**
     * Writes {@code <caseRoot>/iped/ui/iped-ui.ini} as the product has it: the
     * launcher arguments, {@code -vmargs}, then {@code vmArgs}, with LF.
     */
    private static void writeIni(File caseRoot, String... vmArgs) throws IOException {
        writeIni(caseRoot, Arrays.asList(vmArgs));
    }

    private static void writeIni(File caseRoot, List<String> vmArgs) throws IOException {
        Files.writeString(iniFile(caseRoot), String.join("\n", iniLines(vmArgs)) + "\n", StandardCharsets.UTF_8);
    }

    /** As {@link #writeIni(File, List)}, with CRLF, as the release built on Windows has it. */
    private static void writeIniCrlf(File caseRoot, List<String> vmArgs) throws IOException {
        Files.writeString(iniFile(caseRoot), String.join("\r\n", iniLines(vmArgs)) + "\r\n", StandardCharsets.UTF_8);
    }

    private static Path iniFile(File caseRoot) {
        File ini = new File(caseRoot, SearchAppLauncher.LAUNCHER_INI);
        ini.getParentFile().mkdirs();
        return ini.toPath();
    }

    private static List<String> iniLines(List<String> vmArgs) {
        List<String> lines = new ArrayList<>(List.of("-startup", "plugins/org.eclipse.equinox.launcher_1.6.800.jar",
                "--launcher.library", "plugins/org.eclipse.equinox.launcher.win32.win32.x86_64_1.2.1000", "-nosplash",
                "--launcher.appendVmargs", "-vm", "../jre/bin", "-vmargs"));
        lines.addAll(vmArgs);
        return lines;
    }

    private static List<String> concat(List<String> first, List<String> second) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return Collections.unmodifiableList(all);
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
