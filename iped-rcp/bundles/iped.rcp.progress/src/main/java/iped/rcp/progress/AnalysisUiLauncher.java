package iped.rcp.progress;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.Configuration;
import iped.engine.config.LocalConfig;
import iped.engine.config.LocalConfig.RunTempFolder;

/**
 * Resolution and launch of the RCP analysis product from the processing JVM
 * (task T040, contract case-launcher-packaging): the "open analysis" button
 * starts the e4 product as a SEPARATE process over the case folder — during
 * the processing this is the near-live mode (FR-029, the product detects the
 * in-progress case on disk and enables the commit monitor), and after the end
 * it is the regular case opening (FR-026).
 *
 * <p>
 * Launcher resolution order:
 * <ol>
 * <li>{@code -Diped.rcp.ui.home} / {@code IPED_RCP_UI_HOME} env var — dev
 * runs against the materialized product
 * ({@code iped-rcp/products/.../target/products/...}) until the packaging
 * tasks T052/T054 land;</li>
 * <li>{@code <case>/iped/ui} — self-contained case (T053);</li>
 * <li>{@code <install root>/ui} — the release the processing is running
 * from (T052).</li>
 * </ol>
 * Outside Windows a launcher without the executable bit is skipped with a
 * warning and the next one is tried (T240): in a case processed on Linux before
 * T240 the copy of {@code ui/} had no executable bit, and running it failed with
 * "error: 13 (Permission denied)".
 *
 * <p>
 * Task T229 (inventory CI-12; research R18): the JVM of the UI gets the
 * temporary folder of its run on the command line, as the {@code Bootstrap}
 * gives it to the processing JVM (task T213). Since JDK 17 the temporary files
 * of the JDK and of the libraries (the Tika of the viewers, the text of the
 * Text viewer, the copies opened in the program of the system) go to the
 * {@code java.io.tmpdir} the JVM started with, and the session of the UI
 * points the property to its folder only after the start: without the folder
 * on the command line they went to the temporary folder of the system. The
 * launch creates the folder as {@code LocalConfig} creates it
 * ({@code iped-temp<n>} under the {@code indexTemp} of the
 * {@code LocalConfig.txt} of the case, the one the session of the UI reads, or
 * under the base temporary folder of this JVM) and passes it with
 * {@code -Djava.io.tmpdir}, {@code -Djava.io.basetmpdir} and
 * {@code -Diped.runTempDir} after {@code --launcher.appendVmargs -vmargs}
 * ({@link #command}); the {@code LocalConfig} of the session adopts it, and the
 * UI has it deleted once its process ends (task T156).
 */
public class AnalysisUiLauncher {

    /** System property pointing at the product folder (dev override). */
    public static final String UI_HOME_PROP = "iped.rcp.ui.home";

    /** Environment variable alternative to {@link #UI_HOME_PROP}. */
    public static final String UI_HOME_ENV = "IPED_RCP_UI_HOME";

    /**
     * The option of the Equinox launcher that appends the VM arguments of the
     * command line to those of its configuration instead of replacing them.
     */
    static final String APPEND_VMARGS_ARG = "--launcher.appendVmargs";

    /** The option of the Equinox launcher after which every argument is a VM argument. */
    static final String VMARGS_ARG = "-vmargs";

    private static final Logger LOGGER = LoggerFactory.getLogger(AnalysisUiLauncher.class);

    /** Whether this JVM runs on Windows, where any existing file can be run. */
    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase().contains("windows");

    private AnalysisUiLauncher() {
    }

    /**
     * @return the product launcher executable for this case, or {@code null}
     *         when no product installation could be found
     */
    public static File resolveLauncher(File caseRoot) {
        return resolveLauncher(caseRoot, System.getProperty(UI_HOME_PROP, System.getenv(UI_HOME_ENV)),
                Configuration.getInstance().appRoot, WINDOWS);
    }

    /**
     * {@link #resolveLauncher(File)} with the override, the installation root and
     * the system given (T240, for the tests).
     *
     * @param override
     *            the product folder of {@link #UI_HOME_PROP} or {@link #UI_HOME_ENV},
     *            or {@code null}
     * @param appRoot
     *            the installation root of the processing, or {@code null}
     * @param windows
     *            whether the launcher is {@code iped-ui.exe}, which needs no
     *            executable bit
     */
    static File resolveLauncher(File caseRoot, String override, String appRoot, boolean windows) {
        List<File> candidates = new ArrayList<>();
        if (override != null && !override.isBlank()) {
            candidates.add(new File(override));
        }
        if (caseRoot != null) {
            candidates.add(new File(caseRoot, "iped" + File.separator + "ui"));
        }
        if (appRoot != null) {
            candidates.add(new File(appRoot, "ui"));
        }
        String launcherName = windows ? "iped-ui.exe" : "iped-ui";
        for (File dir : candidates) {
            File launcher = new File(dir, launcherName);
            if (!launcher.isFile()) {
                continue;
            }
            if (!windows && !launcher.canExecute()) {
                LOGGER.warn("Analysis UI launcher {} is not executable; trying the next location", launcher);
                continue;
            }
            return launcher;
        }
        LOGGER.warn("Analysis UI product not found; tried: {}", candidates);
        return null;
    }

    /**
     * Starts the product detached, with the case folder as the argument and the
     * run folder of its JVM (task T229, {@link #command}); a folder created for
     * a launch that fails is deleted again.
     */
    public static Process launch(File launcher, File caseRoot) throws IOException {
        File baseTempDir = LocalConfig.getBaseTempDir();
        RunTempFolder runTemp = createRunTempFolder(caseRoot, baseTempDir);
        ProcessBuilder pb = new ProcessBuilder(command(launcher, caseRoot, runTemp, baseTempDir));
        pb.directory(launcher.getParentFile());
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        try {
            return pb.start();
        } catch (IOException | RuntimeException e) {
            // no UI hands the folder over to be deleted: it goes now, still empty
            if (runTemp != null && !runTemp.folder().delete()) {
                LOGGER.warn("Could not delete the run folder {} of the analysis UI", runTemp.folder());
            }
            throw e;
        }
    }

    /**
     * The command that starts the product over the case (task T229): the
     * launcher, the case folder and, with a run folder,
     * {@code --launcher.appendVmargs -vmargs} followed by
     * {@code -Djava.io.tmpdir=<run folder>},
     * {@code -Djava.io.basetmpdir=<base temporary folder>} and
     * {@code -Diped.runTempDir=<indexTemp|base>}, the options the
     * {@code Bootstrap} gives the processing JVM (task T213), which make the
     * {@code LocalConfig} of the session adopt the folder. Without a run
     * folder, the command of before.
     *
     * @param runTemp     the run folder ({@link #createRunTempFolder}), or null
     * @param baseTempDir the base temporary folder of this JVM, used with
     *                    {@code runTemp}
     */
    static List<String> command(File launcher, File caseRoot, RunTempFolder runTemp, File baseTempDir) {
        List<String> command = new ArrayList<>(List.of(launcher.getAbsolutePath(), caseRoot.getAbsolutePath()));
        if (runTemp != null) {
            command.add(APPEND_VMARGS_ARG);
            command.add(VMARGS_ARG);
            command.add("-Djava.io.tmpdir=" + runTemp.folder().getAbsolutePath()); //$NON-NLS-1$
            command.add("-D" + LocalConfig.SYS_PROP_BASE_TMPDIR + "=" + baseTempDir.getAbsolutePath()); //$NON-NLS-1$ //$NON-NLS-2$
            command.add("-D" + LocalConfig.SYS_PROP_RUN_TEMP_DIR + "=" + runTemp.runTempDirValue()); //$NON-NLS-1$ //$NON-NLS-2$
        }
        return command;
    }

    /**
     * Creates the run folder of the JVM of the UI of a case (task T229), as the
     * {@code Bootstrap} creates the one of the processing JVM (task T213), by
     * {@code LocalConfig}: {@code iped-temp<n>} under the {@code indexTemp} of
     * {@code <case>/iped/LocalConfig.txt} (the first {@code LocalConfig.txt}
     * the session of the UI loads, which decides its folder), or under
     * {@code baseTempDir} when it is {@code default} or cannot be used.
     *
     * @return the folder, or null when the case has no {@code LocalConfig.txt}
     *         (the UI cannot open it: the command of before), it cannot be read
     *         or no folder could be created (logged)
     */
    static RunTempFolder createRunTempFolder(File caseRoot, File baseTempDir) {
        File localConfig = new File(caseRoot, "iped" + File.separator + LocalConfig.CONFIG_FILE); //$NON-NLS-1$
        if (!localConfig.isFile()) {
            LOGGER.warn("No {}: the analysis UI starts without a run folder", localConfig);
            return null;
        }
        String indexTemp;
        try {
            indexTemp = LocalConfig.readIndexTemp(List.of(localConfig.toPath()));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read {}: the analysis UI starts without a run folder", localConfig, e);
            return null;
        }
        RunTempFolder runTemp = LocalConfig.createRunTempFolder(indexTemp, baseTempDir, LOGGER);
        if (!runTemp.folder().isDirectory()) {
            LOGGER.warn("Could not create a run folder for the analysis UI under {} nor under {}", indexTemp,
                    baseTempDir);
            return null;
        }
        return runTemp;
    }
}
