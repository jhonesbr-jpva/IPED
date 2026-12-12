package iped.rcp.core.session;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.ConfigurationManager;
import iped.engine.config.FileSystemConfig;
import iped.engine.data.IPEDSource;

/**
 * Keeps the content of the items of a Sleuthkit image read from the
 * {@code sleuth.db} of their own case when one process opens more than one
 * case: in a multicase and after a case switch (task T220, inventory CI-10).
 *
 * <p>
 * With the robust image reading of the engine on ({@code robustImageReading},
 * {@code true} by default in {@code conf/FileSystemConfig.txt}), the content
 * of a TSK item is read out of process, by the {@code SleuthkitServer}
 * processes that {@code SleuthkitInputStreamFactory} starts on the first read
 * of the process, with the {@code sleuth.db} of the case read. They keep that
 * database until the process ends ({@code SleuthkitClient.initSleuthkitServers}
 * returns at once after its first call) and are asked for an item by its TSK
 * id only, so the item of another case is read in the database of the first
 * one: the file with the same id there, or a failure, without a warning. With
 * the flag off, the engine reads the content in this process, from the
 * {@code SleuthkitCase} of the item's own case, through the native library of
 * the Sleuthkit ({@code libtsk_jni}, which this process loads anyway to open a
 * {@code sleuth.db}). The engine reads the flag at each stream, so turning it
 * off takes effect at once, without changing the engine (FR-028).
 *
 * <p>
 * The legacy UI opens one case per process and turns the flag off for a
 * multicase, once the configuration is loaded ({@code App.init}: "Currently
 * robust Image reading does not work with multicases"), as the processing of
 * a multicase read as a source does ({@code IPEDReader}). The rule here holds
 * for the whole process:
 * <ol>
 * <li>a multicase turns the flag off once the engine configuration is loaded
 * and before its cases open ({@link #beforeMulticase});</li>
 * <li>the {@code sleuth.db} of the first case opened with the flag on that has
 * one is kept ({@link #opened}, after an open and after a near-live reload,
 * since a case opened while its processing had not created the database yet
 * gets it later): the only database the servers of this process can have
 * started with. A case with another {@code sleuth.db} turns the flag off
 * before it opens ({@link #beforeCase}); reopening the same case (a near-live
 * reload, the same case again from the menu) changes nothing;</li>
 * <li>once off, the flag stays off until the process ends: the servers of the
 * first case are never asked again. A flag the configuration turns off is left
 * as it is.</li>
 * </ol>
 * The side effect is the one of a legacy multicase: a native failure of the
 * Sleuthkit while it reads in this process takes the UI down, where the engine
 * would restart a failed server. A switch also stops reading through servers
 * started from the {@code appRoot} of the first case of the process, which
 * the engine waits for without a timeout when that folder is gone (task T165).
 */
final class RobustImageReading {

    private static final Logger LOGGER = LoggerFactory.getLogger(RobustImageReading.class);

    /** The engine flag, behind an interface for the unit test of the rule. */
    interface Flag {

        /**
         * @return whether the robust image reading is on, or null while no
         *         engine configuration is loaded in this process
         */
        Boolean isOn();

        /** Turns the robust image reading off for the whole process. */
        void turnOff();
    }

    /** The flag of {@link FileSystemConfig}, read and set through the loaded engine configuration. */
    private static final class EngineFlag implements Flag {

        @Override
        public Boolean isOn() {
            FileSystemConfig config = config();
            return config == null ? null : config.isRobustImageReading();
        }

        @Override
        public void turnOff() {
            FileSystemConfig config = config();
            if (config != null) {
                config.setRobustImageReading(false);
            }
        }

        private static FileSystemConfig config() {
            ConfigurationManager manager = ConfigurationManager.get();
            return manager == null ? null : manager.findObject(FileSystemConfig.class);
        }
    }

    /** The rule of this process: the engine configuration and the servers are process-wide. */
    private static final RobustImageReading PROCESS = new RobustImageReading(new EngineFlag());

    private final Flag flag;

    /**
     * The canonical {@code sleuth.db} of the first case opened with the flag on
     * that has one, or null. Guarded by this.
     */
    private Path serversDatabase;

    RobustImageReading(Flag flag) {
        this.flag = flag;
    }

    /** The rule of this process. */
    static RobustImageReading process() {
        return PROCESS;
    }

    /**
     * Rule 1, called once the engine configuration is loaded and before the
     * cases of a multicase open: turns the flag off.
     *
     * @param caseDirs the case folders of the multicase
     */
    synchronized void beforeMulticase(List<File> caseDirs) {
        if (turnOff()) {
            LOGGER.info("Robust image reading turned off until the process ends: a multicase of {} cases reads the "
                    + "content of the items of each Sleuthkit image in this process, from the sleuth.db of its own "
                    + "case, as the legacy UI does with a multicase", caseDirs.size());
        }
    }

    /**
     * Rule 2, called before a single case opens: when the {@code sleuth.db} of
     * another case is kept, a case with its own {@code sleuth.db} turns the
     * flag off.
     *
     * @param caseDir the case folder
     */
    synchronized void beforeCase(File caseDir) {
        if (serversDatabase == null) {
            return;
        }
        Path database = database(caseDir);
        if (database == null || database.equals(serversDatabase)) {
            return;
        }
        if (turnOff()) {
            LOGGER.info("Robust image reading turned off until the process ends: case {} has another Sleuthkit "
                    + "database ({}) than the one the Sleuthkit servers of this process may have started with ({}); "
                    + "the content of its image items is read in this process, from its own database", caseDir,
                    database, serversDatabase);
        }
    }

    /**
     * Rule 2, called once the cases opened and after each near-live reload:
     * keeps the {@code sleuth.db} of a single case when it is the first one
     * opened with the flag on.
     *
     * @param caseDirs the case folders of the session that opened or reloaded
     */
    synchronized void opened(List<File> caseDirs) {
        if (serversDatabase != null || caseDirs.size() != 1 || !Boolean.TRUE.equals(flag.isOn())) {
            return;
        }
        Path database = database(caseDirs.get(0));
        if (database != null) {
            serversDatabase = database;
            LOGGER.debug("Sleuthkit database kept for the robust image reading of this process: {}", database);
        }
    }

    /** The {@code sleuth.db} kept by rule 2, or null; for the tests. */
    synchronized Path serversDatabase() {
        return serversDatabase;
    }

    /** @return true when the flag was on and is now off */
    private boolean turnOff() {
        if (!Boolean.TRUE.equals(flag.isOn())) {
            return false;
        }
        flag.turnOff();
        return true;
    }

    /**
     * The {@code sleuth.db} of a case folder ({@code <case>/sleuth.db}, where
     * the engine opens it), canonical, or null when the case has none.
     */
    static Path database(File caseDir) {
        Path database = caseDir.toPath().resolve(IPEDSource.SLEUTH_DB);
        if (!Files.isRegularFile(database)) {
            return null;
        }
        try {
            return database.toRealPath();
        } catch (IOException e) {
            return database.toAbsolutePath().normalize();
        }
    }
}
