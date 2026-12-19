package iped.rcp.progress;

import java.io.File;
import java.util.List;

import iped.engine.config.LocalConfig.RunTempFolder;

/**
 * The package-private methods of {@link AnalysisUiLauncher} for the tests of
 * other packages of the parity module (task T229: {@code UiRunTempFolderTest}
 * starts a JVM with the options the launcher builds). The parity module runs
 * on a flat class path, where this class and the launcher share the package.
 */
public final class AnalysisUiLauncherAccess {

    private AnalysisUiLauncherAccess() {
    }

    /** {@link AnalysisUiLauncher#createRunTempFolder(File, File)}. */
    public static RunTempFolder createRunTempFolder(File caseRoot, File baseTempDir) {
        return AnalysisUiLauncher.createRunTempFolder(caseRoot, baseTempDir);
    }

    /** {@link AnalysisUiLauncher#command(File, File, RunTempFolder, File)}. */
    public static List<String> command(File launcher, File caseRoot, RunTempFolder runTemp, File baseTempDir) {
        return AnalysisUiLauncher.command(launcher, caseRoot, runTemp, baseTempDir);
    }
}
