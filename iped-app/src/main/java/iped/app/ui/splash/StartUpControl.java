package iped.app.ui.splash;

import java.io.File;
import java.lang.management.ManagementFactory;

import iped.engine.config.LocalConfig;

public class StartUpControl {
    public static final String ipedChildProcessPID = "iped.childProcessPID";

    public static int getCurrentProcessSize() {
        // Coarse startup-progress signal: the number of classes loaded so far.
        // This used to read the private ClassLoader.classes field by reflection, which no
        // longer works on modern JDKs (the field was removed and strong encapsulation blocks
        // such access). The public class-loading MXBean gives an equivalent, growing count.
        return ManagementFactory.getClassLoadingMXBean().getLoadedClassCount();
    }

    /**
     * @return the folder of the startup control files, shared by the Bootstrap
     *         and the child JVM it launches: under the base temporary folder of
     *         the JVM. The processing JVM starts with the temporary folder of its
     *         run as {@code java.io.tmpdir} and the {@code java.io.tmpdir} of the
     *         Bootstrap as {@code java.io.basetmpdir} (T213).
     */
    public static File getTempFolder() {
        return new File(LocalConfig.getBaseTempDir(), "iped-start");
    }

    public static File getStartUpFile(File tmpFolder, long pid) {
        return new File(tmpFolder, pid + ".tmp");
    }
}
