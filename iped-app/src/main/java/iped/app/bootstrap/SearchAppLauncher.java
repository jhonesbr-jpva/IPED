package iped.app.bootstrap;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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

    public static void main(String[] args) throws Exception {
        File caseRoot = resolveCaseRoot();
        new ProcessBuilder(command(caseRoot, args))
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
     * arguments have {@code -multicases} (task T198), then the user's
     * arguments as given.
     *
     * @param caseRoot the case folder, parent of its {@code iped/} folder
     * @param args     the user's arguments; null is none
     * @return the command, launcher first
     */
    static List<String> command(File caseRoot, String[] args) {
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
        return cmd;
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
