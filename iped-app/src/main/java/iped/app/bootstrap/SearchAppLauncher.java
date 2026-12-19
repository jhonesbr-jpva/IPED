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

    public static void main(String[] args) throws Exception {
        File caseRoot = resolveCaseRoot();
        new ProcessBuilder(command(caseRoot, args, jvmArguments()))
                .directory(caseRoot)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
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
        List<String> properties = forwardedProperties(caseRoot, userArgs, jvmArgs);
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
