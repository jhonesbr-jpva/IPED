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
import java.io.PrintStream;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import iped.engine.config.LocalConfig;
import iped.engine.config.LocalConfig.RunTempFolder;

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
 *
 * <p>
 * T229 (inventory CI-12): both shims create the run folder of the JVM of the
 * UI where the engine would create the folder of the session
 * ({@code iped-temp<n>} under the {@code indexTemp} of the
 * {@code LocalConfig.txt} of the case, or under the base temporary folder) and
 * give it after {@code --launcher.appendVmargs -vmargs} as
 * {@code -Djava.io.tmpdir}, {@code -Djava.io.basetmpdir} and
 * {@code -Diped.runTempDir}; the reading of the {@code indexTemp} and the
 * folder are compared with those of {@link LocalConfig}, and a JVM started
 * with the options of the shim writes its temporary files into the folder,
 * which its {@code LocalConfig} adopts ({@link RunTempFolderProbe}, the probe
 * of T213). Without a {@code LocalConfig.txt}, as in the legs of T198 and
 * T228, no folder: the line of before.
 *
 * <p>
 * T095 (option (a) of the user decision "DS-02 (Wayland)"): in a Wayland
 * session with XWayland the Linux script exports {@code GDK_BACKEND=x11}
 * unless the user set one.
 */
public class SearchAppLauncherTest {

    /** The name {@code LocalConfig.adoptRunTempFolder} accepts for a run folder. */
    private static final Pattern RUN_FOLDER_NAME = Pattern.compile("iped-temp-?\\d+");

    /** The name the Linux script gives a run folder (the digits of {@code od}, or of its process id). */
    private static final Pattern SCRIPT_RUN_FOLDER_NAME = Pattern.compile("iped-temp\\d+");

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

            // T229: the run folder, from the jar alone
            Method runFolderOptions = shim.getDeclaredMethod("runFolderOptions", File.class, String[].class, File.class);
            runFolderOptions.setAccessible(true);
            Method withRunFolder = shim.getDeclaredMethod("command", File.class, String[].class, List.class, List.class);
            withRunFolder.setAccessible(true);
            File indexTemp = new File(tmp.getRoot(), "jar index temp");
            writeLocalConfig(root, "indexTemp = " + indexTemp.getAbsolutePath() + "\n");
            File base = tmp.newFolder("jar base");
            @SuppressWarnings("unchecked")
            List<String> options = (List<String>) runFolderOptions.invoke(null, root, new String[0], base);
            assertEquals(options.toString(), 3, options.size());
            assertEquals(indexTemp.getAbsoluteFile(), SearchAppLauncher.runFolderOf(options).getParentFile());
            assertEquals(SearchAppLauncher.command(root, new String[0], jvmArgs, options),
                    withRunFolder.invoke(null, root, new String[0], jvmArgs, options));
        }
    }

    /**
     * T229: the {@code main} of the shim, as launch4j runs it from the jar
     * alone, deletes the run folder it created for a launcher that cannot
     * start (none here), and ends with the error; the base folder is the
     * {@code java.io.tmpdir} of its JVM (the {@code IPED-SearchApp.l4j.ini}
     * may give one).
     */
    @Test
    public void theShimDeletesItsRunFolderWhenTheLauncherCannotStart() throws Exception {
        Path classFile = Path.of(SearchAppLauncher.class.getResource("SearchAppLauncher.class").toURI());
        File caseRoot = tmp.newFolder("processed case");
        File jar = new File(caseRoot, "iped/lib/iped-searchapp-launcher.jar");
        assertTrue(jar.getParentFile().mkdirs());
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            out.putNextEntry(new JarEntry("iped/app/bootstrap/SearchAppLauncher.class"));
            Files.copy(classFile, out);
            out.closeEntry();
        }
        File base = tmp.newFolder("base");
        for (String indexTemp : List.of("default", new File(tmp.getRoot(), "index temp").getAbsolutePath())) {
            writeLocalConfig(caseRoot, "indexTemp = " + indexTemp + "\n");
            ProcessBuilder builder = new ProcessBuilder(javaExecutable(), "-Djava.io.tmpdir=" + base.getAbsolutePath(),
                    "-cp", jar.getAbsolutePath(), SearchAppLauncher.class.getName());
            for (String variable : List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
                builder.environment().remove(variable);
            }
            File output = new File(tmp.getRoot(), "shim-main.txt");
            Process process = builder.directory(caseRoot).redirectErrorStream(true).redirectOutput(output).start();
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("the shim JVM did not end");
            }
            // the message of the system is in its own code page: read byte by byte
            String log = new String(Files.readAllBytes(output.toPath()), StandardCharsets.ISO_8859_1);
            assertTrue(log, process.exitValue() != 0);
            assertTrue(log, log.contains("iped-ui"));
            assertEquals(indexTemp, List.of(), runFolders(base));
            assertEquals(indexTemp, List.of(), runFolders(new File(tmp.getRoot(), "index temp")));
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
     * and a probe that prints that line ({@link CommandProbe}); the
     * environment without the variables whose options the JVM would add.
     */
    @Test
    public void theShimReadsThePropertiesGivenToItsJvm() throws Exception {
        Path classFile = Path.of(SearchAppLauncher.class.getResource("SearchAppLauncher.class").toURI());
        // the class file of the nested probe, named by its binary name (SearchAppLauncherTest$CommandProbe)
        String probeFile = CommandProbe.class.getName().substring(CommandProbe.class.getPackageName().length() + 1)
                + ".class";
        Path probeClass = Path.of(CommandProbe.class.getResource(probeFile).toURI());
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
                "-Xmx64m", "-Duser.language=en", "-cp", classPath, CommandProbe.class.getName(),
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
     * Entry point of the child JVM of {@link #theShimReadsThePropertiesGivenToItsJvm()}:
     * prints, one per line in UTF-8, the command line the shim builds for the
     * case folder of its first argument, with the user's arguments that follow
     * and the arguments of this JVM ({@link SearchAppLauncher#jvmArguments()}),
     * as {@code SearchAppLauncher.main} builds it, without starting anything.
     * Nested in this test class, the only test file of the shim the fork may
     * change (T198, T228): it reads nothing of the outer class, so the child
     * JVM loads it from the test classes without the test libraries.
     */
    public static final class CommandProbe {

        private CommandProbe() {
        }

        public static void main(String[] args) {
            PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            for (String part : SearchAppLauncher.command(new File(args[0]), Arrays.copyOfRange(args, 1, args.length),
                    SearchAppLauncher.jvmArguments())) {
                out.println(part);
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
     * T095 (option (a) of the user decision "DS-02 (Wayland)"): the Linux shim
     * with the {@code sh} of the machine exports {@code GDK_BACKEND=x11} in a
     * Wayland session with XWayland ({@code WAYLAND_DISPLAY} and
     * {@code DISPLAY} set) when {@code GDK_BACKEND} is not set (an empty one
     * counts as unset), so the UI runs on X11 through XWayland and the Office
     * preview embeds the window of LibreOffice; a {@code GDK_BACKEND} the user
     * set is kept, and without XWayland (no {@code DISPLAY}), in an X11 session
     * (no {@code WAYLAND_DISPLAY}) or with neither, nothing is exported. The
     * arguments are those of before, with and without {@code -multicases}.
     */
    @Test
    public void theLinuxScriptExportsGdkBackendX11UnderXWayland() throws Exception {
        assumeTrue("no sh on the PATH", shellAvailable());
        File caseRoot = tmp.newFolder("case root");
        File script = new File(caseRoot, "IPED-SearchApp.sh");
        Files.copy(SCRIPT, script.toPath());
        File ui = standInLauncher(caseRoot);
        String marker = UUID.randomUUID().toString();
        Files.writeString(new File(caseRoot, "case-root-marker.txt").toPath(), marker, StandardCharsets.UTF_8);
        String list = new File(tmp.getRoot(), "my cases" + File.separator + "case list.txt").getAbsolutePath();
        String[] args = { "--nologfile", "a b" };
        List<String> expected = runScriptWithEnvironment(script, ui, Map.of(), args);
        assertEquals("the case root first", marker, markerOf(ui));
        assertEquals("unset", gdkBackendOf(ui));

        Map<String, String> xwayland = Map.of("WAYLAND_DISPLAY", "wayland-0", "DISPLAY", ":0");
        assertEquals(expected, runScriptWithEnvironment(script, ui, xwayland, args));
        assertEquals("the UI runs on X11 through XWayland", "set:x11", gdkBackendOf(ui));
        assertEquals("the case root first", marker, markerOf(ui));
        // the same with -multicases, which only passes the user's arguments
        assertEquals(List.of("-multicases", list), runScriptWithEnvironment(script, ui, xwayland, "-multicases", list));
        assertEquals("set:x11", gdkBackendOf(ui));
        assertNull("no case root with -multicases", markerOf(ui));

        // a GDK_BACKEND the user set is kept
        for (String backend : List.of("wayland", "x11", "wayland,x11")) {
            Map<String, String> environment = new HashMap<>(xwayland);
            environment.put("GDK_BACKEND", backend);
            assertEquals(expected, runScriptWithEnvironment(script, ui, environment, args));
            assertEquals("the GDK_BACKEND of the user is kept", "set:" + backend, gdkBackendOf(ui));
        }
        // an empty GDK_BACKEND counts as unset (GDK opens no display with it)
        Map<String, String> empty = new HashMap<>(xwayland);
        empty.put("GDK_BACKEND", "");
        assertEquals(expected, runScriptWithEnvironment(script, ui, empty, args));
        assertEquals("set:x11", gdkBackendOf(ui));

        // a native Wayland session without XWayland, an X11 session: nothing exported
        assertEquals(expected, runScriptWithEnvironment(script, ui, Map.of("WAYLAND_DISPLAY", "wayland-0"), args));
        assertEquals("no XWayland: the UI stays on Wayland (DV-83)", "unset", gdkBackendOf(ui));
        assertEquals(expected, runScriptWithEnvironment(script, ui, Map.of("DISPLAY", ":0"), args));
        assertEquals("an X11 session needs nothing", "unset", gdkBackendOf(ui));
        Map<String, String> emptyWayland = Map.of("WAYLAND_DISPLAY", "", "DISPLAY", ":0");
        assertEquals(expected, runScriptWithEnvironment(script, ui, emptyWayland, args));
        assertEquals("an empty WAYLAND_DISPLAY is no Wayland session", "unset", gdkBackendOf(ui));
    }

    /**
     * T229: the shim reads the {@code indexTemp} of the {@code LocalConfig.txt}
     * of the case as the engine reads it ({@code UTF8Properties} and
     * {@link LocalConfig#readIndexTemp}): the byte order mark, CRLF and lone
     * CR lines, comments, blanks around the key and the value, the escaped
     * {@code =}, a key without {@code =}, the last line of the key, the case of
     * the key, an empty value, non-ASCII and malformed UTF-8.
     */
    @Test
    public void theIndexTempOfTheCaseIsReadAsLocalConfigReadsIt() throws IOException {
        List<byte[]> bodies = new ArrayList<>();
        for (String body : List.of("indexTemp = C:\\iped\\temp\n", //
                "\uFEFFindexTemp = /data/temp\r\nnumThreads = 8\r\n", //
                "# indexTemp = commented\nindexTemp=  spaced value  \n", //
                "indexTemp = first\nindexTemp = second\n", //
                " \tindexTemp\t = leading blanks\n", //
                "#indexTemp = x\n", //
                "indexTemp\nnumThreads = 2\n", //
                "indexTemp = a\\=b\\=c\n", //
                "index\\=Temp = x\n", //
                "indexTemp\\=x = y\n", //
                "indexTemp =\n", //
                "=indexTemp\n", //
                "indexTemp = default\n", //
                "IndexTemp = case differs\n", //
                "indexTemp : colon\n", //
                "other = 1\rindexTemp = lone cr\r", //
                "indexTemp = tab\tinside\t\n", //
                "", //
                "\n\n", //
                "indexTemp = no line break at the end", //
                "indexTemp = \u00e7\u00e3o \u00e9\n")) {
            bodies.add(body.getBytes(StandardCharsets.UTF_8));
        }
        // malformed UTF-8 in the value, and a byte order mark that does not start the file
        bodies.add(new byte[] { 'i', 'n', 'd', 'e', 'x', 'T', 'e', 'm', 'p', '=', 'a', (byte) 0xC3, '(', 'b', (byte) 0xFF,
                '\n' });
        bodies.add("numThreads = 2\n\uFEFFindexTemp = after\n".getBytes(StandardCharsets.UTF_8));
        for (byte[] body : bodies) {
            File file = new File(tmp.newFolder(), LocalConfig.CONFIG_FILE);
            Files.write(file.toPath(), body);
            String label = new String(body, StandardCharsets.UTF_8).replace("\r", "\\r").replace("\n", "\\n");
            assertEquals(label, LocalConfig.readIndexTemp(List.of(file.toPath())), SearchAppLauncher.readIndexTemp(file));
        }
    }

    /**
     * T229: the shim creates the run folder where {@link LocalConfig} creates
     * the folder of a run ({@code createRunTempFolder}): under the
     * {@code indexTemp} when it is set and can be used, else under the base
     * folder, with the name {@code LocalConfig.adoptRunTempFolder} accepts and
     * the {@code -Diped.runTempDir} of the same place; and none when it cannot
     * be created under either.
     */
    @Test
    public void theRunFolderIsCreatedWhereLocalConfigCreatesIt() throws IOException {
        File base = tmp.newFolder("base");
        File indexTemp = new File(tmp.getRoot(), "index temp");
        File regularFile = tmp.newFile("regular file");
        for (String value : Arrays.asList(null, "default", "DEFAULT", "", "  ", indexTemp.getAbsolutePath(),
                "  " + indexTemp.getAbsolutePath() + "  ", new File(indexTemp, "deeper/still").getAbsolutePath(),
                new File(regularFile, "sub").getAbsolutePath(), regularFile.getAbsolutePath())) {
            List<String> options = SearchAppLauncher.createRunFolder(value, base);
            RunTempFolder engine = LocalConfig.createRunTempFolder(value, base, null);
            try {
                assertEquals(value, 3, options.size());
                File folder = SearchAppLauncher.runFolderOf(options);
                assertTrue(value + ": " + folder, folder.isDirectory());
                assertTrue(folder.getName(), RUN_FOLDER_NAME.matcher(folder.getName()).matches());
                assertTrue(folder.isAbsolute());
                assertEquals(value, engine.folder().getParentFile(), folder.getParentFile());
                assertEquals(value, List.of("-Djava.io.tmpdir=" + folder.getAbsolutePath(),
                        "-D" + LocalConfig.SYS_PROP_BASE_TMPDIR + "=" + base.getAbsolutePath(),
                        "-D" + LocalConfig.SYS_PROP_RUN_TEMP_DIR + "=" + engine.runTempDirValue()), options);
            } finally {
                deleteFolder(SearchAppLauncher.runFolderOf(options));
                deleteFolder(engine.folder());
            }
        }
        // no folder under either parent
        File noBase = new File(regularFile, "base");
        assertEquals(List.of(), SearchAppLauncher.createRunFolder("default", noBase));
        assertEquals(List.of(), SearchAppLauncher.createRunFolder(new File(regularFile, "x").getAbsolutePath(), noBase));
        assertFalse(LocalConfig.createRunTempFolder("default", noBase, null).folder().isDirectory());
        // the base temporary folder of the JVM, as LocalConfig.getBaseTempDir gives it
        assertEquals(base.getAbsoluteFile(), SearchAppLauncher.baseTempDir(base.getPath(), "other"));
        assertEquals(base.getAbsoluteFile(), SearchAppLauncher.baseTempDir(null, base.getPath()));
        assertEquals(base.getAbsoluteFile(), SearchAppLauncher.baseTempDir(" ", base.getPath()));
    }

    /**
     * T229: the run folder of a case follows its {@code LocalConfig.txt}: no
     * folder without one (the line of before), under its {@code indexTemp},
     * or under the base folder when that is {@code default}; and no folder
     * when the user's own VM arguments or the {@code iped-ui.ini} of the case
     * define a key of the run folder (their choice wins).
     */
    @Test
    public void theRunFolderOfTheCaseFollowsItsLocalConfig() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        File base = tmp.newFolder("base");
        File indexTemp = new File(tmp.getRoot(), "index temp");
        assertEquals("no LocalConfig.txt", List.of(), SearchAppLauncher.runFolderOptions(caseRoot, null, base));
        assertEquals(0, runFolders(base).size());

        writeLocalConfig(caseRoot, "indexTemp = " + indexTemp.getAbsolutePath() + "\r\nnumThreads = default\r\n");
        List<String> options = SearchAppLauncher.runFolderOptions(caseRoot, new String[] { "--nologfile" }, base);
        File folder = SearchAppLauncher.runFolderOf(options);
        assertEquals(indexTemp.getAbsoluteFile(), folder.getParentFile());
        assertEquals("-Diped.runTempDir=indexTemp", options.get(2));
        assertEquals("-Djava.io.basetmpdir=" + base.getAbsolutePath(), options.get(1));
        // with -multicases too: the folder of the case of the shim
        File multicase = SearchAppLauncher.runFolderOf(SearchAppLauncher.runFolderOptions(caseRoot,
                new String[] { SearchAppLauncher.MULTICASES_ARG, "list.txt" }, base));
        assertEquals(indexTemp.getAbsoluteFile(), multicase.getParentFile());

        writeLocalConfig(caseRoot, "indexTemp = Default\n");
        options = SearchAppLauncher.runFolderOptions(caseRoot, new String[0], base);
        assertEquals(base.getAbsoluteFile(), SearchAppLauncher.runFolderOf(options).getParentFile());
        assertEquals("-Diped.runTempDir=base", options.get(2));

        // the user's own VM arguments, or the product, define a key of the run folder: no folder
        writeLocalConfig(caseRoot, "indexTemp = " + indexTemp.getAbsolutePath() + "\n");
        int before = runFolders(indexTemp).size();
        for (String[] args : new String[][] { { "-vmargs", "-Djava.io.tmpdir=D:\\elsewhere" },
                { "--nologfile", "-VMARGS", "-Xmx2g", "-Djava.io.basetmpdir=x" }, { "-vmargs", "-Diped.runTempDir" } }) {
            assertEquals(Arrays.toString(args), List.of(), SearchAppLauncher.runFolderOptions(caseRoot, args, base));
        }
        assertEquals(before, runFolders(indexTemp).size());
        // a -D of the user before -vmargs is an application argument
        assertEquals(3, SearchAppLauncher.runFolderOptions(caseRoot, new String[] { "-Djava.io.tmpdir=x" }, base).size());
        assertEquals(before + 1, runFolders(indexTemp).size());
        writeIni(caseRoot, "-Djava.io.tmpdir=D:\\fast");
        assertEquals("a key of iped-ui.ini", List.of(), SearchAppLauncher.runFolderOptions(caseRoot, null, base));
        writeIni(caseRoot, PRODUCT_VM_ARGS);
        assertEquals(3, SearchAppLauncher.runFolderOptions(caseRoot, null, base).size());
        assertEquals(before + 2, runFolders(indexTemp).size());
    }

    /**
     * T229: the options of the run folder go last, after
     * {@code --launcher.appendVmargs -vmargs} (or after the user's own VM
     * arguments, without a second {@code -vmargs}) and after the forwarded
     * properties, which then lose the keys of the run folder (a
     * {@code -Djava.io.tmpdir} of the {@code IPED-SearchApp.l4j.ini}: it gave
     * the base folder); without them, the line of before, with that property
     * forwarded.
     */
    @Test
    public void theRunFolderGoesLastAfterTheForwardedProperties() throws IOException {
        File caseRoot = tmp.newFolder("case root");
        String folder = caseRoot.getAbsolutePath();
        writeIni(caseRoot, PRODUCT_VM_ARGS);
        List<String> runFolder = List.of("-Djava.io.tmpdir=C:\\iped\\temp\\iped-temp42",
                "-Djava.io.basetmpdir=C:\\Temp", "-Diped.runTempDir=indexTemp");
        List<String> head = List.of("--launcher.appendVmargs", "-vmargs");

        assertEquals(concat(concat(launcher(caseRoot, folder), head), runFolder),
                SearchAppLauncher.command(caseRoot, new String[0], List.of(), runFolder));
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, new String[0], List.of(), null));
        assertEquals(launcher(caseRoot, folder), SearchAppLauncher.command(caseRoot, new String[0], List.of(), List.of()));
        List<String> jvmArgs = List.of("-Djava.security.manager=allow", "-DenableTriageGui", "-Djava.io.tmpdir=D:\\t",
                "-Djava.io.basetmpdir=D:\\b", "-Diped.runTempDir=base", "-Xmx64m");
        assertEquals(concat(concat(concat(launcher(caseRoot, folder, "--nologfile"), head), List.of("-DenableTriageGui")),
                runFolder), SearchAppLauncher.command(caseRoot, new String[] { "--nologfile" }, jvmArgs, runFolder));
        // without a run folder those properties are forwarded, as before T229
        assertEquals(concat(concat(launcher(caseRoot, folder), head), List.of("-DenableTriageGui", "-Djava.io.tmpdir=D:\\t",
                "-Djava.io.basetmpdir=D:\\b", "-Diped.runTempDir=base")),
                SearchAppLauncher.command(caseRoot, new String[0], jvmArgs, List.of()));
        // the user's own -vmargs: after the user's VM arguments, without a second one
        String[] args = { "-VMARGS", "-Xmx8g" };
        assertEquals(concat(concat(concat(launcher(caseRoot, folder), Arrays.asList(args)), List.of("-DenableTriageGui")), runFolder),
                SearchAppLauncher.command(caseRoot, args, jvmArgs, runFolder));
        // -multicases: only the user's arguments, then the properties and the folder
        String list = new File(tmp.getRoot(), "case list.txt").getAbsolutePath();
        assertEquals(concat(concat(launcher(caseRoot, SearchAppLauncher.MULTICASES_ARG, list), head), runFolder),
                SearchAppLauncher.command(caseRoot, new String[] { SearchAppLauncher.MULTICASES_ARG, list }, List.of(),
                        runFolder));
    }

    /**
     * T229: a JVM started with the options of the run folder the shim gives
     * the UI of a case (the probe of T213, {@link RunTempFolderProbe}, loads
     * the {@code LocalConfig.txt} of the case as the session of the UI does)
     * writes the temporary files of {@code File.createTempFile},
     * {@code Files.createTempFile} and the {@code TemporaryResources} of Tika
     * into the folder, which its {@code LocalConfig} adopts as the folder of
     * the session instead of creating another; the base folder is the one the
     * shim gave, and the JVM does not warn about its temporary folder.
     */
    @Test
    public void aJvmStartedWithTheRunFolderOfTheShimWritesItsTemporaryFilesThere() throws Exception {
        File caseRoot = tmp.newFolder("processed case");
        File indexTemp = new File(tmp.getRoot(), "index temp");
        File localConfig = writeLocalConfig(caseRoot,
                "indexTemp = " + indexTemp.getAbsolutePath() + "\nindexTempOnSSD = true\n");
        File base = tmp.newFolder("base");
        List<String> options = SearchAppLauncher.runFolderOptions(caseRoot, new String[0], base);
        assertEquals(options.toString(), 3, options.size());
        File folder = SearchAppLauncher.runFolderOf(options).getCanonicalFile();

        List<String> cmd = new ArrayList<>(List.of(javaExecutable(), "-cp", pathingJar().getAbsolutePath(), "-Xmx256m"));
        cmd.addAll(options);
        cmd.add(RunTempFolderProbe.class.getName());
        cmd.add(localConfig.getAbsolutePath());
        Map<String, String> values = runProbe(cmd);

        for (String key : List.of("io", "nio", "tika", "indexerTemp", "tmpdir")) {
            assertEquals(key, folder, new File(values.get(key)).getCanonicalFile());
        }
        assertEquals(new File(folder, "index").getCanonicalFile(), new File(values.get("indexTemp")).getCanonicalFile());
        assertEquals(base.getCanonicalFile(), new File(values.get("basetmpdir")).getCanonicalFile());
        // the LocalConfig of the JVM adopted the folder: no other one under the indexTemp or the base folder
        assertEquals(List.of(folder.getName()), runFolders(indexTemp));
        assertEquals(List.of(), runFolders(base));
    }

    /**
     * T229: the Linux shim with the {@code sh} of the machine creates the run
     * folder under the {@code indexTemp} of the {@code LocalConfig.txt} of the
     * case (read as the engine reads it: the byte order mark, CRLF, comments,
     * blanks and the escaped {@code =}), or under the base folder (the
     * leading {@code -Djava.io.tmpdir}, which it does not forward then) when
     * that is {@code default}, and gives it after
     * {@code --launcher.appendVmargs -vmargs}, or after the user's own VM
     * arguments, without a second {@code -vmargs}; none when the user's own VM
     * arguments define a key of the run folder, and the folder goes again when
     * there is no launcher to start. Relative folders, relative to the working
     * folder of the script, keep the paths of the shell of Git for Windows out
     * of the comparison; {@code /tmp}, the base folder without a leading
     * {@code -Djava.io.tmpdir}, is a Linux leg of T154.
     */
    @Test
    public void theLinuxScriptGivesTheRunFolderOfTheCase() throws Exception {
        assumeTrue("no sh on the PATH", shellAvailable());
        File caseRoot = tmp.newFolder("case root");
        File script = new File(caseRoot, "IPED-SearchApp.sh");
        Files.copy(SCRIPT, script.toPath());
        File ui = standInLauncher(caseRoot);
        String marker = UUID.randomUUID().toString();
        Files.writeString(new File(caseRoot, "case-root-marker.txt").toPath(), marker, StandardCharsets.UTF_8);
        writeIniCrlf(caseRoot, PRODUCT_VM_ARGS);
        File work = tmp.newFolder("work folder");
        File indexTemp = new File(work, "index temp");
        File base = new File(work, "base dir");

        // without LocalConfig.txt: as before
        List<String> received = runScriptIn(work, script, ui, "--nologfile");
        assertEquals(List.of("--nologfile"), received.subList(1, received.size()));
        assertFalse(indexTemp.exists() || base.exists());

        // under the indexTemp, read as the engine reads it
        File localConfig = writeLocalConfig(caseRoot,
                "\uFEFF# indexTemp = commented\r\nindexTemp = wrong\r\n  indexTemp\t=  index temp  \r\nnumThreads = 8\r\n");
        assertEquals("index temp", LocalConfig.readIndexTemp(List.of(localConfig.toPath())));
        received = runScriptIn(work, script, ui, "-Djava.io.tmpdir=base dir", "-DenableTriageGui", "--nologfile");
        assertEquals("the case root first", marker, markerOf(ui));
        assertEquals(List.of("--nologfile", "--launcher.appendVmargs", "-vmargs", "-DenableTriageGui"),
                received.subList(1, 5));
        assertScriptRunFolder(received.subList(5, received.size()), indexTemp, "/index temp/", "/base dir", "indexTemp");

        // an escaped = in the value
        writeLocalConfig(caseRoot, "indexTemp = index\\=temp\n");
        File escaped = new File(work, "index=temp");
        received = runScriptIn(work, script, ui, "-Djava.io.tmpdir=base dir");
        assertEquals(List.of("--launcher.appendVmargs", "-vmargs"), received.subList(1, 3));
        assertScriptRunFolder(received.subList(3, received.size()), escaped, "/index=temp/", "/base dir", "indexTemp");

        // default: under the base folder; the user's own -vmargs, without a second one
        writeLocalConfig(caseRoot, "indexTemp = DEFAULT\n");
        received = runScriptIn(work, script, ui, "-Djava.io.tmpdir=base dir", "-vmargs", "-Xmx2g");
        assertEquals(List.of("-vmargs", "-Xmx2g"), received.subList(1, 3));
        assertScriptRunFolder(received.subList(3, received.size()), base, "/base dir/", "/base dir", "base");
        // -multicases: only the user's arguments, then the folder
        String list = "my cases/case list.txt";
        received = runScriptIn(work, script, ui, "-Djava.io.tmpdir=base dir", "-multicases", list);
        assertEquals(List.of("-multicases", list, "--launcher.appendVmargs", "-vmargs"), received.subList(0, 4));
        assertScriptRunFolder(received.subList(4, received.size()), base, "/base dir/", "/base dir", "base");
        assertFalse("no case root with -multicases", new File(ui, "marker.txt").exists());

        // the user's own VM arguments define a key of the run folder: no folder, the arguments as given
        writeLocalConfig(caseRoot, "indexTemp = index temp\n");
        int folders = scriptRunFolders(indexTemp).size();
        received = runScriptIn(work, script, ui, "--nologfile", "-vmargs", "-Djava.io.tmpdir=elsewhere");
        assertEquals(List.of("--nologfile", "-vmargs", "-Djava.io.tmpdir=elsewhere"), received.subList(1, received.size()));
        assertEquals(folders, scriptRunFolders(indexTemp).size());

        // no launcher to start: the folder goes again
        assertTrue(new File(ui, "iped-ui").delete());
        Process process = new ProcessBuilder("sh", script.getAbsolutePath().replace('\\', '/')).directory(work)
                .redirectErrorStream(true).redirectOutput(new File(caseRoot, "sh-missing.log")).start();
        assertTrue("sh did not end", process.waitFor(60, TimeUnit.SECONDS));
        assertTrue("the launcher could not start", process.exitValue() != 0);
        assertEquals("no run folder is left", folders, scriptRunFolders(indexTemp).size());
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

    /**
     * Writes {@code <caseRoot>/iped/LocalConfig.txt} with {@code body} in
     * UTF-8.
     */
    private static File writeLocalConfig(File caseRoot, String body) throws IOException {
        File file = new File(caseRoot, SearchAppLauncher.LOCAL_CONFIG);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), body.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /** The names of the run folders ({@link #RUN_FOLDER_NAME}) of {@code dir}, sorted. */
    private static List<String> runFolders(File dir) {
        return folders(dir, RUN_FOLDER_NAME);
    }

    /** The names of the run folders the Linux script makes ({@link #SCRIPT_RUN_FOLDER_NAME}) in {@code dir}. */
    private static List<String> scriptRunFolders(File dir) {
        return folders(dir, SCRIPT_RUN_FOLDER_NAME);
    }

    private static List<String> folders(File dir, Pattern name) {
        String[] names = dir.list((d, n) -> name.matcher(n).matches() && new File(d, n).isDirectory());
        if (names == null) {
            return List.of();
        }
        Arrays.sort(names);
        return List.of(names);
    }

    /**
     * Checks the three options of the run folder the Linux script gave: the
     * folder they name, in the form of the paths of the shell, ends with
     * {@code pathPart} and a name of {@link #SCRIPT_RUN_FOLDER_NAME} that is a
     * folder of {@code parent}; the base folder ends with {@code basePart}; and
     * the place is {@code where}.
     */
    private static void assertScriptRunFolder(List<String> options, File parent, String pathPart, String basePart,
            String where) {
        assertEquals(options.toString(), 3, options.size());
        String tmpDir = options.get(0);
        assertTrue(tmpDir, tmpDir.startsWith("-Djava.io.tmpdir=/"));
        int at = tmpDir.lastIndexOf(pathPart);
        assertTrue(tmpDir + " in " + pathPart, at > 0);
        String name = tmpDir.substring(at + pathPart.length());
        assertTrue(name, SCRIPT_RUN_FOLDER_NAME.matcher(name).matches());
        assertTrue("the folder " + name + " exists in " + parent, new File(parent, name).isDirectory());
        assertTrue(options.get(1),
                options.get(1).startsWith("-Djava.io.basetmpdir=/") && options.get(1).endsWith(basePart));
        assertEquals("-Diped.runTempDir=" + where, options.get(2));
    }

    private static void deleteFolder(File folder) {
        if (folder != null) {
            folder.delete();
        }
    }

    private static String javaExecutable() {
        boolean windows = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
        return new File(System.getProperty("java.home"), "bin" + File.separator + (windows ? "java.exe" : "java"))
                .getAbsolutePath();
    }

    /**
     * @return a jar whose manifest puts the class path of this JVM on the
     *         child's, so the command line stays short (the class path of
     *         Surefire may be such a jar, whose manifest is followed too), as
     *         in {@code BootstrapRunTempFolderTest}
     */
    private File pathingJar() throws IOException {
        StringBuilder classPath = new StringBuilder();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.isEmpty()) {
                classPath.append(new File(entry).getAbsoluteFile().toURI().toURL().toExternalForm()).append(' ');
            }
        }
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath.toString().trim());
        File jar = new File(tmp.newFolder("classpath"), "probe-classpath.jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar), manifest)) {
            // the manifest is the whole jar
        }
        return jar;
    }

    /**
     * Runs {@link RunTempFolderProbe} and returns its {@code key=value} lines;
     * fails on a warning about the temporary folder.
     */
    private static Map<String, String> runProbe(List<String> cmd) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(cmd).redirectErrorStream(true);
        for (String variable : List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
            builder.environment().remove(variable);
        }
        Process process = builder.start();
        byte[] bytes;
        try (InputStream in = process.getInputStream()) {
            bytes = in.readAllBytes();
        }
        assertTrue("probe JVM did not end", process.waitFor(2, TimeUnit.MINUTES));
        String output = new String(bytes, StandardCharsets.UTF_8);
        assertEquals(output, 0, process.exitValue());
        assertFalse(output, output.contains("java.io.tmpdir directory does not exist"));
        List<String> keys = List.of("io", "nio", "tika", "indexerTemp", "indexTemp", "tmpdir", "basetmpdir");
        Map<String, String> values = new HashMap<>();
        for (String line : output.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq > 0 && keys.contains(line.substring(0, eq))) {
                values.put(line.substring(0, eq), line.substring(eq + 1));
            }
        }
        assertEquals(output, keys.size(), values.size());
        return values;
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
     * records its arguments in {@code args.txt}, when its first argument is a
     * folder holding the marker of the case root, that marker in
     * {@code marker.txt}, and its {@code GDK_BACKEND} in {@code gdk.txt}
     * ({@code set:<value>} or {@code unset}; T095).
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
                + "if [ -f \"$1/case-root-marker.txt\" ]; then cat \"$1/case-root-marker.txt\" > \"$dir/marker.txt\"; fi\n"
                + "if [ -n \"${GDK_BACKEND+x}\" ]; then printf 'set:%s\\n' \"$GDK_BACKEND\"; else printf 'unset\\n'; fi"
                + " > \"$dir/gdk.txt\"\n",
                StandardCharsets.UTF_8);
        launcher.setExecutable(true);
        return ui;
    }

    /** Runs the shim with {@code sh}; returns the arguments the stand-in launcher received. */
    private static List<String> runScript(File script, File ui, String... args) throws Exception {
        return runScriptIn(null, script, ui, args);
    }

    /**
     * Runs the shim with {@code sh} with the display variables of
     * {@code environment} ({@code WAYLAND_DISPLAY}, {@code DISPLAY} and
     * {@code GDK_BACKEND}; the ones it does not name are removed); returns the
     * arguments the stand-in launcher received (T095).
     */
    private static List<String> runScriptWithEnvironment(File script, File ui, Map<String, String> environment,
            String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("sh", script.getAbsolutePath().replace('\\', '/')));
        command.addAll(Arrays.asList(args));
        File received = new File(ui, "args.txt");
        Files.deleteIfExists(received.toPath());
        Files.deleteIfExists(new File(ui, "marker.txt").toPath());
        Files.deleteIfExists(new File(ui, "gdk.txt").toPath());
        File log = new File(ui.getParentFile(), "sh.log");
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log);
        Map<String, String> env = builder.environment();
        for (String variable : List.of("WAYLAND_DISPLAY", "DISPLAY", "GDK_BACKEND")) {
            env.remove(variable);
        }
        env.putAll(environment);
        Process process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("sh did not end: " + command);
        }
        String output = Files.readString(log.toPath(), StandardCharsets.UTF_8);
        assertEquals(command + " " + environment + ": " + output, 0, process.exitValue());
        assertTrue(command + ": the launcher was not started: " + output, received.isFile());
        return Files.readAllLines(received.toPath(), StandardCharsets.UTF_8);
    }

    /** The {@code GDK_BACKEND} the stand-in launcher had: {@code set:<value>} or {@code unset}. */
    private static String gdkBackendOf(File ui) throws IOException {
        File gdk = new File(ui, "gdk.txt");
        assertTrue("the stand-in launcher recorded no GDK_BACKEND", gdk.isFile());
        return Files.readString(gdk.toPath(), StandardCharsets.UTF_8).trim();
    }

    /**
     * Runs the shim with {@code sh} in the working folder {@code dir} (null:
     * the one of this JVM); returns the arguments the stand-in launcher
     * received.
     */
    private static List<String> runScriptIn(File dir, File script, File ui, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("sh", script.getAbsolutePath().replace('\\', '/')));
        command.addAll(Arrays.asList(args));
        return run(dir, command, ui);
    }

    /** Runs {@code command}; returns the arguments the stand-in launcher in {@code ui} received. */
    private static List<String> run(List<String> command, File ui) throws Exception {
        return run(null, command, ui);
    }

    /**
     * Runs {@code command} in the working folder {@code dir} (null: the one of
     * this JVM); returns the arguments the stand-in launcher in {@code ui}
     * received.
     */
    private static List<String> run(File dir, List<String> command, File ui) throws Exception {
        File received = new File(ui, "args.txt");
        Files.deleteIfExists(received.toPath());
        Files.deleteIfExists(new File(ui, "marker.txt").toPath());
        File log = new File(ui.getParentFile(), "sh.log");
        Process process = new ProcessBuilder(command).directory(dir).redirectErrorStream(true).redirectOutput(log)
                .start();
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
