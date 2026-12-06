package iped.rcp.core.filters;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.configuration.IConfigurationDirectory;
import iped.data.IItem;
import iped.engine.config.AbstractTaskPropertiesConfig;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.TaskInstallerConfig;
import iped.engine.data.CaseData;
import iped.engine.task.PythonTask;
import iped.rcp.core.filters.ExternalReferences.FaceRecognitionUnavailableException;
import iped.rcp.core.filters.ExternalReferences.FaceRecognitionUnavailableException.Reason;

/**
 * The face recognition of IPED over an image outside the case (task T107,
 * inventory SI-02): the {@code FaceRecognitionTask.py} script of the case,
 * loaded by an engine {@link PythonTask} through JEP, as the legacy
 * {@code SimilarFacesFilterActions.FaceFeatureExtractor} runs it for
 * "External face...".
 *
 * <p>
 * JEP binds a Python interpreter to the thread that created it, so the task
 * lives on one daemon thread shared by every search of the JVM. It is created
 * at the first search, over the script of the case open then, and kept for the
 * life of the JVM, like the static task of the legacy UI; one recognition
 * process, as the legacy sets it. The script starts its recognition process on
 * the first image; that process ends when the JVM ends (it reads its requests
 * from the standard input of the JVM). The legacy {@code finish} of the task
 * at exit is not repeated: outside the processing it fails before it reaches
 * the script.
 *
 * <p>
 * The search degrades to a warning instead of failing
 * ({@link FaceRecognitionUnavailableException}): on Windows the Python of IPED
 * is the embedded one of the installation root ({@code iped.root}, read from
 * {@code ~/.iped/ipedRoot.txt} when a case opens, as the legacy analysis UI
 * reads it), and without it, or when JEP or the script cannot be loaded, the
 * reason is {@link Reason#PYTHON}; when the script loads but disables itself
 * because its modules (face_recognition, opencv-python, numpy older than 2)
 * are missing, {@link Reason#MODULES}.
 */
public final class PythonFaceEncoder implements ExternalReferences.FaceEncoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(PythonFaceEncoder.class);

    /** The script, under the module folder of the case ({@code <case>/iped}). */
    static final String SCRIPT_PATH = TaskInstallerConfig.SCRIPT_BASE + "/FaceRecognitionTask.py";
    private static final String CONF_FILE = "FaceRecognitionConfig.txt";
    private static final String NUM_PROCESSES = "numFaceRecognitionProcesses";
    private static final long POLL_MS = 200;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "IPED face recognition");
        thread.setDaemon(true);
        return thread;
    });

    /** The task of the JVM; only the thread of {@link #EXECUTOR} touches it. */
    private static PythonTask task;

    private final File moduleDir;

    /**
     * @param moduleDir
     *            module folder of the open case ({@code <case>/iped}), which
     *            holds the script; used when the task is created
     */
    public PythonFaceEncoder(File moduleDir) {
        this.moduleDir = moduleDir;
    }

    @Override
    public void encode(IItem item, BooleanSupplier canceled) throws Exception {
        if (!hasPythonHome()) {
            throw new FaceRecognitionUnavailableException(Reason.PYTHON,
                    "the installation root of IPED (" + IConfigurationDirectory.IPED_ROOT
                            + "), which holds its Python, is unknown or missing: "
                            + System.getProperty(IConfigurationDirectory.IPED_ROOT));
        }
        Future<Void> future = EXECUTOR.submit(() -> {
            recognize(item);
            return null;
        });
        while (true) {
            try {
                future.get(POLL_MS, TimeUnit.MILLISECONDS);
                return;
            } catch (TimeoutException e) {
                if (canceled.getAsBoolean()) {
                    // the script keeps running on its thread; its result is dropped
                    throw new CancellationException("External face search canceled");
                }
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Exception exception) {
                    throw exception;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw e;
            }
        }
    }

    /**
     * Whether the Python of IPED can be found (legacy
     * {@code SimilarFacesFilterActions.isExternalSearchEnabled}): on Windows
     * the embedded Python lives in the installation root; elsewhere the
     * Python of the system is used.
     */
    static boolean hasPythonHome() {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return true;
        }
        String root = System.getProperty(IConfigurationDirectory.IPED_ROOT);
        return root != null && new File(root).exists();
    }

    /** Runs the script over the item, on the thread of {@link #EXECUTOR}. */
    private void recognize(IItem item) throws Exception {
        PythonTask current = task;
        if (current == null) {
            current = newTask();
            task = current;
        }
        if (!current.isEnabled()) {
            throw new FaceRecognitionUnavailableException(Reason.MODULES,
                    "FaceRecognitionTask.py disabled itself (see its error in the log)");
        }
        current.process(item);
    }

    private PythonTask newTask() throws FaceRecognitionUnavailableException {
        File script = new File(moduleDir, SCRIPT_PATH);
        LOGGER.info("Loading the face recognition script {} for the external face searches", script);
        ConfigurationManager configuration = ConfigurationManager.get();
        if (configuration == null) {
            throw new FaceRecognitionUnavailableException(Reason.PYTHON, "no case configuration is loaded");
        }
        PythonTask newTask = new PythonTask(script);
        newTask.setCaseData(new CaseData());
        // without JEP the processing configuration has no configurable for the Python tasks
        if (configuration.getTaskConfigurable(CONF_FILE) instanceof AbstractTaskPropertiesConfig config) {
            config.getConfiguration().setProperty(NUM_PROCESSES, "1");
        }
        newTask.setThrowExceptionInsteadOfLogging(true);
        try {
            newTask.init(configuration);
        } catch (Exception | LinkageError e) {
            throw new FaceRecognitionUnavailableException(Reason.PYTHON,
                    "the face recognition script could not be loaded: " + e, e);
        }
        return newTask;
    }
}
