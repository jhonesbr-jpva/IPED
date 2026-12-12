package iped.engine.config;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.DirectoryStream.Filter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import org.slf4j.Logger;

import iped.utils.UTF8Properties;

public class LocalConfig extends AbstractPropertiesConfigurable {

    /**
     * 
     */
    private static final long serialVersionUID = 1L;

    public static final String CONFIG_FILE = "LocalConfig.txt"; //$NON-NLS-1$

    public static final String SYS_PROP_APPEND = "iped.appending"; //$NON-NLS-1$

    /**
     * Base temporary folder of a JVM: the {@code java.io.tmpdir} it had before
     * {@link #processProperties} pointed that property to the temporary folder of
     * the run. The Bootstrap passes it to the processing JVM it launches, set to
     * its own {@code java.io.tmpdir}, the system temporary folder (T213).
     */
    public static final String SYS_PROP_BASE_TMPDIR = "java.io.basetmpdir"; //$NON-NLS-1$

    /**
     * System property the Bootstrap passes to the processing JVM it launches
     * (T213). That JVM starts with the temporary folder of the run
     * ({@code iped-temp<n>}, created by the Bootstrap with
     * {@link #createRunTempFolder}) as its {@code java.io.tmpdir}, and
     * {@link #processProperties} adopts that folder instead of creating another.
     * Since JDK 17, {@code File.createTempFile} and {@code Files.createTempFile}
     * use the {@code java.io.tmpdir} the JVM started with, so a folder set at run
     * time does not receive the temporary files of the JDK and of the libraries
     * that rely on it (Tika, POI, Java 2D, ImageIO): only a folder given on the
     * command line does. Value: {@link #RUN_TEMP_DIR_ON_INDEX_TEMP} or
     * {@link #RUN_TEMP_DIR_ON_BASE_TEMP}.
     */
    public static final String SYS_PROP_RUN_TEMP_DIR = "iped.runTempDir"; //$NON-NLS-1$

    /** Value of {@link #SYS_PROP_RUN_TEMP_DIR}: the folder is under the configured indexTemp. */
    public static final String RUN_TEMP_DIR_ON_INDEX_TEMP = "indexTemp"; //$NON-NLS-1$

    /**
     * Value of {@link #SYS_PROP_RUN_TEMP_DIR}: the folder is under the base
     * temporary folder, because indexTemp is {@code default} or could not be used.
     */
    public static final String RUN_TEMP_DIR_ON_BASE_TEMP = "base"; //$NON-NLS-1$

    /** Name prefix of the temporary folder of a run, {@code iped-temp<n>}. */
    public static final String RUN_TEMP_DIR_PREFIX = "iped-temp"; //$NON-NLS-1$

    /**
     * Name of a run folder as {@link #createRunTempFolder} creates it: the
     * prefix and a random long.
     */
    private static final Pattern RUN_TEMP_DIR_NAME = Pattern
            .compile(Pattern.quote(RUN_TEMP_DIR_PREFIX) + "-?\\d+"); //$NON-NLS-1$

    public static final String NUM_THREADS = "numThreads";

    private static final String HASH_DB = "hashesDB";

    private static final String IPED_TEMP = "indexTemp";

    private static final String TEMP_ON_SSD = "indexTempOnSSD";

    private static final String OUTPUT_ON_SSD = "outputOnSSD";

    private static final String DEFAULT_VAL = "default";

    public static final DirectoryStream.Filter<Path> filter = new Filter<Path>() {
        @Override
        public boolean accept(Path entry) throws IOException {
            return entry.endsWith(CONFIG_FILE);
        }
    };

    private boolean indexTempOnSSD = false;
    private boolean outputOnSSD = false;
    private File ipedTemp, indexTemp;
    private int numThreads;
    private File hashDbFile;

    @Override
    public Filter<Path> getResourceLookupFilter() {
        return filter;
    }

    @Override
    public void processProperties(UTF8Properties properties) {

        Logger logger = Configuration.getInstance().logger;

        if (System.getProperty(SYS_PROP_BASE_TMPDIR) == null) {
            System.setProperty(SYS_PROP_BASE_TMPDIR, System.getProperty("java.io.tmpdir")); //$NON-NLS-1$
        }

        String value;

        value = properties.getProperty(IPED_TEMP); // $NON-NLS-1$
        if (value != null) {
            value = value.trim();
        }
        if (ipedTemp == null) {
            // the folder is decided on the first LocalConfig.txt processed, the one of
            // the installation root (see readIndexTemp)
            RunTempFolder runTemp = adoptRunTempFolder(value, logger);
            if (runTemp == null) {
                runTemp = createRunTempFolder(value, new File(System.getProperty(SYS_PROP_BASE_TMPDIR)), logger);
            }
            ipedTemp = runTemp.folder();
            if (ipedTemp.exists()) {
                System.setProperty("java.io.tmpdir", ipedTemp.getAbsolutePath()); //$NON-NLS-1$
            }
            if (runTemp.onIndexTemp()) {
                indexTemp = new File(ipedTemp, "index"); //$NON-NLS-1$
            }
        }
        if (ipedTemp != null) {
            ipedTemp.mkdirs();
        }

        value = properties.getProperty(NUM_THREADS); // $NON-NLS-1$
        if (value != null) {
            value = value.trim();
        }
        if (value != null && !value.equalsIgnoreCase(DEFAULT_VAL)) { // $NON-NLS-1$
            numThreads = Integer.valueOf(value);
        } else {
            numThreads = Runtime.getRuntime().availableProcessors();
        }

        value = properties.getProperty(TEMP_ON_SSD); // $NON-NLS-1$
        if (value != null) {
            value = value.trim();
        }
        if (value != null && !value.isEmpty()) {
            indexTempOnSSD = Boolean.valueOf(value);
        }

        value = properties.getProperty(OUTPUT_ON_SSD); // $NON-NLS-1$
        if (value != null) {
            value = value.trim();
        }
        if (value != null && !value.isEmpty()) {
            outputOnSSD = Boolean.valueOf(value);
        }

        if (outputOnSSD || !indexTempOnSSD || Boolean.valueOf(System.getProperty(SYS_PROP_APPEND)))
            indexTemp = null;

        value = properties.getProperty(HASH_DB);
        if (value != null) {
            setHashDbFile(new File(value.trim()));
        }

    }

    /**
     * Temporary folder of a processing run.
     *
     * @param folder      the {@code iped-temp<n>} folder; it does not exist when
     *                    it could not be created
     * @param onIndexTemp whether it is under the configured indexTemp, where the
     *                    index may be created during the run (see
     *                    {@code indexTempOnSSD}), instead of under the base
     *                    temporary folder
     */
    public static record RunTempFolder(File folder, boolean onIndexTemp) {

        /** @return the value of {@link LocalConfig#SYS_PROP_RUN_TEMP_DIR} that describes this folder */
        public String runTempDirValue() {
            return onIndexTemp ? RUN_TEMP_DIR_ON_INDEX_TEMP : RUN_TEMP_DIR_ON_BASE_TEMP;
        }
    }

    /**
     * Creates the temporary folder of a processing run, {@code iped-temp<n>} with
     * a random {@code n}: under {@code indexTemp} when it is set (not
     * {@code default}) and the folders can be created there, else under
     * {@code baseTempDir}. Used by {@link #processProperties} and, before it
     * launches the processing JVM, by the Bootstrap (T213).
     *
     * @param indexTempValue the indexTemp setting; null or {@code default} for the
     *                       base temporary folder
     * @param baseTempDir    the base temporary folder
     * @param logger         where to log an indexTemp that cannot be created; may
     *                       be null
     * @return the absolute folder; it does not exist when it could not be created
     *         under either parent
     */
    public static RunTempFolder createRunTempFolder(String indexTempValue, File baseTempDir, Logger logger) {
        File newTmp = null, tmp = baseTempDir;
        String value = indexTempValue != null ? indexTempValue.trim() : null;
        if (value != null && !value.equalsIgnoreCase(DEFAULT_VAL)) {
            newTmp = new File(value);
            if (!newTmp.exists() && !newTmp.mkdirs()) {
                if (logger != null)
                    logger.info("Fail to create temp directory" + newTmp.getAbsolutePath()); //$NON-NLS-1$
            } else {
                tmp = newTmp;
            }
        }
        Random rand = new Random();
        File folder = new File(tmp, RUN_TEMP_DIR_PREFIX + rand.nextLong());
        if (!folder.mkdirs()) {
            tmp = baseTempDir;
            folder = new File(tmp, RUN_TEMP_DIR_PREFIX + rand.nextLong());
            folder.mkdirs();
        }
        return new RunTempFolder(folder.getAbsoluteFile(), tmp == newTmp);
    }

    /**
     * @return the run folder the Bootstrap created and gave this JVM as its
     *         {@code java.io.tmpdir}, when {@link #SYS_PROP_RUN_TEMP_DIR} says so,
     *         the folder has the name {@link #createRunTempFolder} gives
     *         ({@code iped-temp<n>}) and it exists (or can be created again);
     *         otherwise null, and the caller creates a folder as before. The name
     *         is checked because the run folder is deleted at the end of the run
     *         ({@code Manager.deleteTempDir}, and the Bootstrap cleans the folder
     *         the processing JVM reports): a marker inherited by mistake must not
     *         make another folder, such as the temporary folder of the system,
     *         the run folder.
     */
    private static RunTempFolder adoptRunTempFolder(String indexTempValue, Logger logger) {
        String where = System.getProperty(SYS_PROP_RUN_TEMP_DIR);
        if (where == null) {
            return null;
        }
        File folder = new File(System.getProperty("java.io.tmpdir")).getAbsoluteFile(); //$NON-NLS-1$
        if (!RUN_TEMP_DIR_NAME.matcher(folder.getName()).matches()) {
            if (logger != null)
                logger.warn("Temp folder {} is not a run folder of the Bootstrap, creating another one", //$NON-NLS-1$
                        folder);
            return null;
        }
        if (!folder.isDirectory() && !folder.mkdirs()) {
            if (logger != null)
                logger.warn("Temp folder {} given by the Bootstrap not found, creating another one", folder); //$NON-NLS-1$
            return null;
        }
        boolean onIndexTemp = RUN_TEMP_DIR_ON_INDEX_TEMP.equals(where.trim());
        if (!onIndexTemp && indexTempValue != null && !indexTempValue.equalsIgnoreCase(DEFAULT_VAL) && logger != null) {
            logger.info("indexTemp {} could not be used, temp folder is {}", indexTempValue, folder); //$NON-NLS-1$
        }
        return new RunTempFolder(folder, onIndexTemp);
    }

    /**
     * Reads the indexTemp setting from which a processing JVM creates its run
     * folder, without reading or checking the other keys: the value of the first
     * {@code LocalConfig.txt} of {@code resources}, because
     * {@link #processProperties} decides the folder on the first resource it
     * processes (the one of the installation root, see
     * {@code Configuration.loadConfigurables}); a later one, of a profile, does
     * not move it. Used by the Bootstrap before it launches the processing JVM
     * (T213).
     *
     * @param resources the {@code LocalConfig.txt} resources of the configuration
     *                  directory, in lookup order
     * @return the trimmed value, or null when there is no resource or no indexTemp
     *         key
     */
    public static String readIndexTemp(List<Path> resources) throws IOException {
        if (resources == null || resources.isEmpty()) {
            return null;
        }
        UTF8Properties properties = new UTF8Properties();
        properties.load(resources.get(0).toFile());
        String value = properties.getProperty(IPED_TEMP);
        return value != null ? value.trim() : null;
    }

    /**
     * @return the base temporary folder of this JVM: {@link #SYS_PROP_BASE_TMPDIR}
     *         when set, else {@code java.io.tmpdir}. The processing JVM launched
     *         by the Bootstrap has its run folder, deleted at the end of the run,
     *         as {@code java.io.tmpdir} from the start, and the base folder in
     *         {@link #SYS_PROP_BASE_TMPDIR} (T213).
     */
    public static File getBaseTempDir() {
        String base = System.getProperty(SYS_PROP_BASE_TMPDIR);
        return new File(base != null && !base.isBlank() ? base : System.getProperty("java.io.tmpdir")); //$NON-NLS-1$
    }

    public void setIndexerTemp(File temp) {
        ipedTemp = temp;
        indexTemp = new File(ipedTemp, "index"); //$NON-NLS-1$
    }

    public File getIndexerTemp() {
        return ipedTemp;
    }

    public boolean isIndexTempOnSSD() {
        return indexTempOnSSD;
    }

    public File getIndexTemp() {
        return indexTemp;
    }

    public boolean isOutputOnSSD() {
        return outputOnSSD;
    }

    public int getNumThreads() {
        return numThreads;
    }

    public File getHashDbFile() {
        return hashDbFile;
    }

    public void setHashDbFile(File hashDbFile) {
        this.hashDbFile = hashDbFile;
    }

    public static void clearLocalParameters(File localConfig) throws IOException {
        List<String> lines = Files.readAllLines(localConfig.toPath());
        ArrayList<String> newLines = new ArrayList<>();
        for (String line : lines) {
            line = line.trim();
            if (line.startsWith(NUM_THREADS)) {
                line = NUM_THREADS + " = " + DEFAULT_VAL;
            } else if (line.startsWith(TEMP_ON_SSD)) {
                line = TEMP_ON_SSD + " = false";
            } else if (line.startsWith(IPED_TEMP)) {
                line = IPED_TEMP + " = " + DEFAULT_VAL;
            } else if (line.startsWith(HASH_DB)) {
                line = "#" + line;
            } else if (line.startsWith(OUTPUT_ON_SSD)) {
                line = OUTPUT_ON_SSD + " = false";
            }
            newLines.add(line);
        }
        Files.write(localConfig.toPath(), newLines);
    }
}
