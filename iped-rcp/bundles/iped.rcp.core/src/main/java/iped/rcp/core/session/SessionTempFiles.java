package iped.rcp.core.session;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The folder of the temporary files the RCP writes itself (task T229,
 * inventory CI-12; research R18): the text of the Text viewer, the state and
 * the case information of the HTML report, the copies of items opened in the
 * program of the system, and those of the viewers that come next (the profile
 * of the office of task T095). It is the session folder, the engine temporary
 * folder of this JVM ({@code iped-temp<n>}, {@link EngineTempFolder#ofThisJvm()}),
 * which goes once the process ends (task T156); before a case open loaded the
 * engine configuration, the {@code java.io.tmpdir} of now: the run folder a
 * launcher of the fork gave this JVM, which the session adopts, or the
 * temporary folder of the system.
 *
 * <p>
 * Never the folder of {@code File.createTempFile} or
 * {@code Files.createTempFile} without a folder: since JDK 17 those use the
 * {@code java.io.tmpdir} the JVM started with, and the session points the
 * property to its folder only after the start, so with the {@code ui/iped-ui}
 * launcher run directly (without a launcher of the fork, which gives the
 * folder on the command line) they wrote into the temporary folder of the
 * system, out of the {@code indexTemp} and of the clean-up of the session.
 * The temporary files of the engine and of the libraries in this JVM (Tika,
 * the engine configuration) still go there in that case: divergence DV-138.
 */
public final class SessionTempFiles {

    private static final Logger LOGGER = LoggerFactory.getLogger(SessionTempFiles.class);

    private SessionTempFiles() {
    }

    /**
     * The folder of the temporary files of the RCP: the engine temporary
     * folder of this JVM, else the {@code java.io.tmpdir} of now, created when
     * it is not there (a failure is logged; the file created in it then
     * fails).
     */
    public static Path folder() {
        Path folder = EngineTempFolder.ofThisJvm().orElseGet(SessionTempFiles::currentTmpDir);
        if (!Files.isDirectory(folder)) {
            try {
                Files.createDirectories(folder);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not create the folder of the temporary files {}: {}", folder, e.toString()); //$NON-NLS-1$
            }
        }
        return folder;
    }

    /**
     * A new empty file of {@link #folder()}, as
     * {@code Files.createTempFile(folder(), prefix, suffix)}.
     *
     * @param prefix the start of the name, or null
     * @param suffix the end of the name, or null for {@code .tmp}
     * @return the file
     * @throws IOException when the file cannot be created
     */
    public static Path createFile(String prefix, String suffix) throws IOException {
        return Files.createTempFile(folder(), prefix, suffix);
    }

    /** The {@code java.io.tmpdir} of now, which the session moves to its folder. */
    private static Path currentTmpDir() {
        String tmpDir = System.getProperty("java.io.tmpdir"); //$NON-NLS-1$
        try {
            return Path.of(tmpDir).toAbsolutePath();
        } catch (InvalidPathException | NullPointerException e) {
            throw new IllegalStateException("No temporary folder in java.io.tmpdir: " + tmpDir, e); //$NON-NLS-1$
        }
    }
}
