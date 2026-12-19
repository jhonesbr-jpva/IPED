package iped.app.bootstrap;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Case-root shim for the Eclipse RCP analysis UI (feature 004, task T054;
 * case-launcher-packaging contract). This is the tiny program wrapped by
 * {@code IPED-SearchApp.exe} (launch4j) at the root of a processed case: it
 * starts the bundled RCP launcher {@code <case>/iped/ui/iped-ui.exe} on the
 * bundled JRE ({@code <case>/iped/jre/bin}), passes the case folder as the
 * application argument, then exits — the native equinox launcher hosts the UI
 * from then on. The Linux equivalent is the {@code IPED-SearchApp.sh} script.
 *
 * <p>
 * The user's arguments follow the case folder. With
 * {@code -multicases <folder or case list>} among them the case folder is not
 * passed: like the legacy {@code AppMain}, the cases that option names are
 * opened instead of the case of this folder (task T198, inventory CI-07).
 *
 * <p>
 * The system properties given to the JVM of this shim (the {@code -D} lines of
 * the {@code IPED-SearchApp.l4j.ini} next to the exe, such as
 * {@code -DenableTriageGui}) reach the JVM of the UI, as the legacy
 * {@code BootstrapUI} gives the JVM of the Swing UI the system properties of
 * its launcher: they go last, after {@code --launcher.appendVmargs -vmargs},
 * but never one whose key the launcher configuration of the case
 * ({@code <case>/iped/ui/iped-ui.ini}) defines (task T228, inventory CI-11;
 * {@link #forwardedProperties}).
 *
 * <p>
 * The JVM of the UI gets the temporary folder of its run on the command line
 * (task T229, inventory CI-12; research R18), as the {@code Bootstrap} gives
 * it to the processing JVM (task T213): since JDK 17 the temporary files of the
 * JDK and of the libraries (the Tika of the viewers, the engine configuration)
 * go to the {@code java.io.tmpdir} the JVM started with, and the session of
 * the UI points the property to its folder only after the start. So the shim
 * creates the folder as the engine creates it, {@code iped-temp<n>} under the
 * {@code indexTemp} of the {@code LocalConfig.txt} of the case, or under the
 * base temporary folder when that is {@code default} or cannot be used, and
 * passes it with {@code -Djava.io.tmpdir}, {@code -Djava.io.basetmpdir} and
 * {@code -Diped.runTempDir} after {@code --launcher.appendVmargs -vmargs}
 * ({@link #runFolderOptions}); the {@code LocalConfig} of the session adopts
 * it, and the UI has it deleted once its process ends (task T156). This class
 * reads the {@code indexTemp} and names the folder itself, as
 * {@code LocalConfig.readIndexTemp} and {@code LocalConfig.createRunTempFolder}
 * do, since it runs without the engine; {@code SearchAppLauncherTest} compares
 * the two.
 *
 * <p>
 * Replaces the pre-cut-over wiring in which {@code IPED-SearchApp.exe} wrapped
 * {@code lib/iped-search-app.jar} ({@code BootstrapUI}/{@code AppMain}).
 * Deliberately depends on JDK classes only and compiles to this single class
 * file, with no nested, local or anonymous class: it runs from a standalone
 * jar that holds only {@code SearchAppLauncher.class} (execution
 * {@code create-searchapp-launcher-jar} of the {@code rcp} profile), with no
 * class path.
 */
public class SearchAppLauncher {

    /**
     * The option of the legacy {@code AppMain} whose value names the cases to
     * open (a case folder, a folder of cases or a case list) instead of the
     * case of the folder. Matched exactly, as {@code AppMain} and the RCP's
     * {@code CaseArguments} match it.
     */
    static final String MULTICASES_ARG = "-multicases"; //$NON-NLS-1$

    /**
     * The option of the Equinox launcher after which every argument is a VM
     * argument. Matched ignoring case, as the native and the Java parts of the
     * launcher match it.
     */
    static final String VMARGS_ARG = "-vmargs"; //$NON-NLS-1$

    /**
     * The option of the Equinox launcher that appends the VM arguments of the
     * command line to those of the launcher configuration instead of replacing
     * them all. The product has it in its configuration too (task T228); the
     * shim passes it anyway before its {@link #VMARGS_ARG}.
     */
    static final String APPEND_VMARGS_ARG = "--launcher.appendVmargs"; //$NON-NLS-1$

    /** The launcher configuration of the UI of a case, relative to the case folder. */
    static final String LAUNCHER_INI = "iped/ui/iped-ui.ini"; //$NON-NLS-1$

    /**
     * System properties the launch chain sets itself (the class path of the
     * launcher, the native library path of the JVM): never forwarded.
     */
    static final Set<String> LAUNCH_CHAIN_PROPERTIES = Set.of("java.class.path", "java.library.path"); //$NON-NLS-1$ //$NON-NLS-2$

    /**
     * The local configuration of a case, relative to the case folder: the
     * first {@code LocalConfig.txt} the session of the UI loads (the one of
     * the application root of the engine, {@code <case>/iped}), whose
     * {@code indexTemp} decides the folder of the session (task T229).
     */
    static final String LOCAL_CONFIG = "iped/LocalConfig.txt"; //$NON-NLS-1$

    /** The key of the temporary folder in {@code LocalConfig.txt}. */
    static final String INDEX_TEMP_KEY = "indexTemp"; //$NON-NLS-1$

    /** The value of {@link #INDEX_TEMP_KEY} that means the base temporary folder, matched ignoring case. */
    static final String DEFAULT_VALUE = "default"; //$NON-NLS-1$

    /** Name prefix of the temporary folder of a run, {@code iped-temp<n>}, as the engine names it. */
    static final String RUN_TEMP_DIR_PREFIX = "iped-temp"; //$NON-NLS-1$

    /** The system property of the temporary folder of a JVM: the run folder. */
    static final String TMPDIR = "java.io.tmpdir"; //$NON-NLS-1$

    /** The system property of the base temporary folder of the engine ({@code LocalConfig.SYS_PROP_BASE_TMPDIR}). */
    static final String BASE_TMPDIR = "java.io.basetmpdir"; //$NON-NLS-1$

    /**
     * The system property that makes the {@code LocalConfig} of the session
     * adopt the run folder instead of creating another
     * ({@code LocalConfig.SYS_PROP_RUN_TEMP_DIR}).
     */
    static final String RUN_TEMP_DIR = "iped.runTempDir"; //$NON-NLS-1$

    /** Value of {@link #RUN_TEMP_DIR}: the folder is under the configured {@code indexTemp}. */
    static final String RUN_TEMP_DIR_ON_INDEX_TEMP = "indexTemp"; //$NON-NLS-1$

    /** Value of {@link #RUN_TEMP_DIR}: the folder is under the base temporary folder. */
    static final String RUN_TEMP_DIR_ON_BASE_TEMP = "base"; //$NON-NLS-1$

    /** The system properties the run folder gives the JVM of the UI (task T229). */
    static final Set<String> RUN_FOLDER_PROPERTIES = Set.of(TMPDIR, BASE_TMPDIR, RUN_TEMP_DIR);

    public static void main(String[] args) throws Exception {
        File caseRoot = resolveCaseRoot();
        List<String> runFolder = runFolderOptions(caseRoot, args, baseTempDir());
        try {
            new ProcessBuilder(command(caseRoot, args, jvmArguments(), runFolder))
                    .directory(caseRoot)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException | RuntimeException e) {
            // no UI hands the folder over to be deleted: it goes now, still empty
            File folder = runFolderOf(runFolder);
            if (folder != null) {
                folder.delete();
            }
            throw e;
        }
        // Detach on purpose: the equinox launcher keeps running; this shim JVM
        // returns from main and exits immediately.
    }

    /**
     * The command line that starts the RCP launcher of a case: the launcher,
     * {@code -vm} with the bundled JRE, the case folder unless the user's
     * arguments have {@code -multicases} (task T198), the user's arguments as
     * given, then the system properties of this JVM that the UI gets too (task
     * T228, {@link #forwardedProperties}): after
     * {@code --launcher.appendVmargs -vmargs}, or, when the user's arguments
     * already have a {@code -vmargs}, after them, without a second one. Without
     * a property to forward, the line of before.
     *
     * @param caseRoot the case folder, parent of its {@code iped/} folder
     * @param args     the user's arguments; null is none
     * @param jvmArgs  the arguments of the JVM of this shim
     *                 ({@link #jvmArguments()}); null is none
     * @return the command, launcher first
     */
    static List<String> command(File caseRoot, String[] args, List<String> jvmArgs) {
        return command(caseRoot, args, jvmArgs, List.of());
    }

    /**
     * {@link #command(File, String[], List)} with the options of the run folder
     * of the UI (task T229, {@link #runFolderOptions}): they go last, after the
     * forwarded properties, which then never have one of their keys (the run
     * folder takes the place of a {@code java.io.tmpdir} given to this JVM, as
     * the {@code Bootstrap} does for the processing JVM). Without them, the
     * line of {@link #command(File, String[], List)}.
     *
     * @param runFolder the options of the run folder; null or empty is none
     */
    static List<String> command(File caseRoot, String[] args, List<String> jvmArgs, List<String> runFolder) {
        List<String> folderOptions = runFolder == null ? List.of() : runFolder;
        List<String> userArgs = args == null ? List.of() : Arrays.asList(args);
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(caseRoot, "iped/ui/iped-ui.exe").getAbsolutePath()); //$NON-NLS-1$
        cmd.add("-vm"); //$NON-NLS-1$
        cmd.add(new File(caseRoot, "iped/jre/bin").getAbsolutePath()); //$NON-NLS-1$
        // AppMain opens the case of its folder unless -multicases names the cases
        if (!userArgs.contains(MULTICASES_ARG)) {
            cmd.add(caseRoot.getAbsolutePath());
        }
        cmd.addAll(userArgs);
        List<String> properties = new ArrayList<>(forwardedProperties(caseRoot, userArgs, jvmArgs));
        if (!folderOptions.isEmpty()) {
            properties.removeIf(property -> RUN_FOLDER_PROPERTIES.contains(propertyKey(property)));
            properties.addAll(folderOptions);
        }
        if (!properties.isEmpty()) {
            if (vmargsIndex(userArgs) < 0) {
                cmd.add(APPEND_VMARGS_ARG);
                cmd.add(VMARGS_ARG);
            }
            cmd.addAll(properties);
        }
        return cmd;
    }

    /**
     * The system properties of this JVM that the JVM of the UI gets too (task
     * T228), as the legacy {@code BootstrapUI} passes the system properties of
     * its JVM to the JVM of the Swing UI ({@code Bootstrap.getSystemProperties}):
     * the {@code -D<key>[=<value>]} options of {@code jvmArgs}, as given and in
     * their order, but none whose key
     * <ul>
     * <li>a {@code -D} line of the launcher configuration of the case
     * ({@link #LAUNCHER_INI}) defines: the file is read now, so a property the
     * product adds later stays excluded without a change here. The Equinox
     * launcher puts the VM arguments of the command line after those of the
     * file (the product and this line have {@code --launcher.appendVmargs}),
     * and the last value of a key wins: a property of the product is never
     * overridden from here;</li>
     * <li>the VM arguments of the user's own {@code -vmargs} define: what the
     * user writes on the command line wins over the configuration of the
     * shim;</li>
     * <li>the launch chain sets itself ({@link #LAUNCH_CHAIN_PROPERTIES}).</li>
     * </ul>
     * Other JVM options (the memory ones, such as {@code -Xmx}, the module and
     * agent ones) are not system properties and are never forwarded.
     *
     * @param caseRoot the case folder
     * @param userArgs the user's arguments
     * @param jvmArgs  the arguments of the JVM of this shim; null is none
     * @return the options to forward; none when {@code jvmArgs} has no system
     *         property or when the launcher configuration cannot be read (then
     *         the line is the one of before)
     */
    static List<String> forwardedProperties(File caseRoot, List<String> userArgs, List<String> jvmArgs) {
        List<String> properties = new ArrayList<>();
        if (jvmArgs != null) {
            for (String arg : jvmArgs) {
                if (propertyKey(arg) != null) {
                    properties.add(arg);
                }
            }
        }
        if (properties.isEmpty()) {
            return properties;
        }
        Set<String> excluded = iniPropertyKeys(new File(caseRoot, LAUNCHER_INI));
        if (excluded == null) {
            // without the keys of the product, a forwarded property could override one of them
            return new ArrayList<>();
        }
        excluded.addAll(LAUNCH_CHAIN_PROPERTIES);
        int vmargs = vmargsIndex(userArgs);
        if (vmargs >= 0) {
            for (String arg : userArgs.subList(vmargs + 1, userArgs.size())) {
                String key = propertyKey(arg);
                if (key != null) {
                    excluded.add(key);
                }
            }
        }
        List<String> forwarded = new ArrayList<>();
        for (String property : properties) {
            if (!excluded.contains(propertyKey(property))) {
                forwarded.add(property);
            }
        }
        return forwarded;
    }

    /**
     * The key of a system property option, {@code -D<key>} or
     * {@code -D<key>=<value>}.
     *
     * @return the key, or null when {@code option} is no such option or its key
     *         is empty
     */
    static String propertyKey(String option) {
        if (option == null || !option.startsWith("-D")) { //$NON-NLS-1$
            return null;
        }
        int equals = option.indexOf('=');
        String key = equals < 0 ? option.substring(2) : option.substring(2, equals);
        return key.isEmpty() ? null : key;
    }

    /**
     * The keys of the system properties a launcher configuration defines: the
     * key of every line that starts with {@code -D}, without its trailing
     * blanks (the Equinox launcher drops them too). Read as UTF-8, with
     * malformed bytes replaced, never failing on them.
     *
     * @param ini the launcher configuration
     * @return the keys, or null when the file cannot be read
     */
    static Set<String> iniPropertyKeys(File ini) {
        String text;
        try {
            text = new String(Files.readAllBytes(ini.toPath()), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        Set<String> keys = new HashSet<>();
        for (String line : text.split("\\R")) { //$NON-NLS-1$
            String key = propertyKey(line.stripTrailing());
            if (key != null) {
                keys.add(key);
            }
        }
        return keys;
    }

    /**
     * The index of the first {@code -vmargs} of the arguments, matched ignoring
     * case as the Equinox launcher matches it.
     *
     * @return the index, or -1 when there is none
     */
    static int vmargsIndex(List<String> args) {
        for (int i = 0; i < args.size(); i++) {
            if (VMARGS_ARG.equalsIgnoreCase(args.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Creates the run folder of the JVM of the UI of the case and returns the
     * options that give it to that JVM (task T229):
     * {@code -Djava.io.tmpdir=<folder>},
     * {@code -Djava.io.basetmpdir=<base folder>} and
     * {@code -Diped.runTempDir=<indexTemp|base>}, as the {@code Bootstrap}
     * gives the run folder to the processing JVM (task T213). The folder goes
     * where the engine would put the folder of the session
     * ({@link #createRunFolder}), by the {@code indexTemp} of the
     * {@link #LOCAL_CONFIG} of the case: with {@code -multicases} too, whose
     * first case loads its own, which does not move the adopted folder.
     * None, and no folder created, when:
     * <ul>
     * <li>the case has no {@link #LOCAL_CONFIG} that can be read: not a case
     * the UI can open (the line of before);</li>
     * <li>the VM arguments of the user's own {@code -vmargs} or a {@code -D}
     * line of the launcher configuration of the case ({@link #LAUNCHER_INI})
     * define one of the {@link #RUN_FOLDER_PROPERTIES}: an explicit choice of
     * the user or of the product wins, as over the forwarded properties (task
     * T228);</li>
     * <li>no folder can be created under the {@code indexTemp} nor under the
     * base folder.</li>
     * </ul>
     *
     * @param caseRoot    the case folder
     * @param args        the user's arguments; null is none
     * @param baseTempDir the base temporary folder ({@link #baseTempDir()})
     * @return the three options, or none
     */
    static List<String> runFolderOptions(File caseRoot, String[] args, File baseTempDir) {
        File localConfig = new File(caseRoot, LOCAL_CONFIG);
        if (!localConfig.isFile()) {
            return List.of();
        }
        List<String> userArgs = args == null ? List.of() : Arrays.asList(args);
        Set<String> chosen = new HashSet<>();
        int vmargs = vmargsIndex(userArgs);
        if (vmargs >= 0) {
            for (String arg : userArgs.subList(vmargs + 1, userArgs.size())) {
                String key = propertyKey(arg);
                if (key != null) {
                    chosen.add(key);
                }
            }
        }
        Set<String> iniKeys = iniPropertyKeys(new File(caseRoot, LAUNCHER_INI));
        if (iniKeys != null) {
            chosen.addAll(iniKeys);
        }
        for (String key : RUN_FOLDER_PROPERTIES) {
            if (chosen.contains(key)) {
                return List.of();
            }
        }
        String indexTemp;
        try {
            indexTemp = readIndexTemp(localConfig);
        } catch (IOException | RuntimeException e) {
            // the UI cannot read it either
            return List.of();
        }
        return createRunFolder(indexTemp, baseTempDir);
    }

    /**
     * Creates the run folder as {@code LocalConfig.createRunTempFolder}
     * creates the folder of a run, {@code iped-temp} and a random long: under
     * the {@code indexTemp} when it is set (not {@code default}, ignoring
     * case, after trimming) and exists or can be created, else under
     * {@code baseTempDir}, and under {@code baseTempDir} again when the folder
     * cannot be created under the {@code indexTemp}. A relative
     * {@code indexTemp} is relative to the working folder of this JVM, the case
     * folder (launch4j {@code chdir=.}), which is also the one of the UI.
     *
     * @param indexTemp   the {@code indexTemp} of the case, or null
     * @param baseTempDir the base temporary folder
     * @return the options of the folder ({@link #runFolderOptions}), or none
     *         when it could not be created
     */
    static List<String> createRunFolder(String indexTemp, File baseTempDir) {
        File configured = null;
        File parent = baseTempDir;
        String value = indexTemp != null ? indexTemp.trim() : null;
        if (value != null && !value.equalsIgnoreCase(DEFAULT_VALUE)) {
            configured = new File(value);
            if (configured.exists() || configured.mkdirs()) {
                parent = configured;
            }
        }
        Random random = new Random();
        File folder = new File(parent, RUN_TEMP_DIR_PREFIX + random.nextLong());
        if (!folder.mkdirs()) {
            parent = baseTempDir;
            folder = new File(parent, RUN_TEMP_DIR_PREFIX + random.nextLong());
            folder.mkdirs();
        }
        if (!folder.isDirectory()) {
            return List.of();
        }
        String where = parent == configured ? RUN_TEMP_DIR_ON_INDEX_TEMP : RUN_TEMP_DIR_ON_BASE_TEMP;
        return List.of("-D" + TMPDIR + "=" + folder.getAbsolutePath(), //$NON-NLS-1$ //$NON-NLS-2$
                "-D" + BASE_TMPDIR + "=" + baseTempDir.getAbsolutePath(), //$NON-NLS-1$ //$NON-NLS-2$
                "-D" + RUN_TEMP_DIR + "=" + where); //$NON-NLS-1$ //$NON-NLS-2$
    }

    /**
     * The run folder of options of {@link #runFolderOptions}: the value of
     * their {@code -Djava.io.tmpdir}.
     *
     * @return the folder, or null when there is none
     */
    static File runFolderOf(List<String> runFolder) {
        String prefix = "-D" + TMPDIR + "="; //$NON-NLS-1$ //$NON-NLS-2$
        if (runFolder != null) {
            for (String option : runFolder) {
                if (option.startsWith(prefix)) {
                    return new File(option.substring(prefix.length()));
                }
            }
        }
        return null;
    }

    /**
     * The {@code indexTemp} of a {@code LocalConfig.txt}, read as the engine
     * reads it ({@code UTF8Properties.load}, then
     * {@code LocalConfig.readIndexTemp}): UTF-8 with malformed bytes replaced,
     * lines ended by LF, CR or CRLF, a byte order mark at the start dropped,
     * empty lines and lines that start with {@code #} skipped, the key and the
     * value split at the first {@code =} without a backslash before it (a line
     * without one, or that starts with it, is skipped), {@code \=} read as
     * {@code =} in both, both trimmed, and the last line of the key wins.
     *
     * @return the trimmed value, or null when the file has no such key
     * @throws IOException when the file cannot be read
     */
    static String readIndexTemp(File localConfig) throws IOException {
        String text = new String(Files.readAllBytes(localConfig.toPath()), StandardCharsets.UTF_8);
        String value = null;
        boolean first = true;
        for (String line : text.split("\r\n|\r|\n")) { //$NON-NLS-1$
            if (first) {
                first = false;
                if (line.startsWith("\uFEFF")) { //$NON-NLS-1$
                    line = line.substring(1);
                }
            }
            if (line.isEmpty() || line.charAt(0) == '#') {
                continue;
            }
            int equals = line.indexOf('=');
            while (equals > 0 && line.charAt(equals - 1) == '\\') {
                equals = line.indexOf('=', equals + 1);
            }
            if (equals > 0
                    && INDEX_TEMP_KEY.equals(line.substring(0, equals).replace("\\=", "=").trim())) { //$NON-NLS-1$ //$NON-NLS-2$
                value = line.substring(equals + 1).replace("\\=", "=").trim(); //$NON-NLS-1$ //$NON-NLS-2$
            }
        }
        return value;
    }

    /**
     * The base temporary folder of this JVM, as {@code LocalConfig.getBaseTempDir}
     * gives it: its {@code java.io.basetmpdir} when set, else its
     * {@code java.io.tmpdir} (the temporary folder of the system, or the one
     * the {@code IPED-SearchApp.l4j.ini} gives).
     */
    static File baseTempDir() {
        return baseTempDir(System.getProperty(BASE_TMPDIR), System.getProperty(TMPDIR));
    }

    /** {@link #baseTempDir()} for the given values of the two properties. */
    static File baseTempDir(String baseTmpDir, String tmpDir) {
        return new File(baseTmpDir != null && !baseTmpDir.isBlank() ? baseTmpDir : tmpDir).getAbsoluteFile();
    }

    /**
     * The arguments of this JVM: the options launch4j gives it (the
     * {@code -Djava.security.manager=allow} of the {@code l4j-searchapp}
     * execution of the {@code iped-app} pom) and the lines of the
     * {@code IPED-SearchApp.l4j.ini} next to the exe, with those of
     * {@code JAVA_TOOL_OPTIONS} first; none when they cannot be read.
     */
    static List<String> jvmArguments() {
        try {
            return ManagementFactory.getRuntimeMXBean().getInputArguments();
        } catch (RuntimeException | LinkageError e) {
            // a runtime without java.management, or management denied: the line of before
            return List.of();
        }
    }

    /**
     * The case root is the parent of {@code iped/} — i.e. three levels above
     * this jar at {@code <case>/iped/lib/iped-searchapp-launcher.jar}. Falls
     * back to the working directory (launch4j {@code chdir=.} keeps it at the
     * case root) if the jar location cannot be resolved.
     */
    private static File resolveCaseRoot() {
        try {
            File jar = new File(SearchAppLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            File root = jar.getParentFile().getParentFile().getParentFile();
            if (root != null && root.isDirectory()) {
                return root.getAbsoluteFile();
            }
        } catch (Exception e) {
            // fall through to the working directory
        }
        return new File(System.getProperty("user.dir")).getAbsoluteFile(); //$NON-NLS-1$
    }
}
