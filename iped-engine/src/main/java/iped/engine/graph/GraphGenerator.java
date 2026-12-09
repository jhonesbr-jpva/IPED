package iped.engine.graph;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.engine.config.ConfigurationManager;
import iped.engine.config.LocalConfig;
import iped.engine.graph.GraphImportRunner.ImportListener;

/**
 * Orchestrates graph database generation from the CSV files produced by {@link GraphFileWriter}.
 *
 * <p>
 * Both the bulk import and the post-import operations (config post-generation Cypher statements +
 * contact grouping) run in child JVMs with the isolated {@code lib/neo4j/} stack (embedded engine
 * + antlr 4.13.x). They must not run in this process, which never loads the embedded engine.
 * See {@link GraphImportRunner} and {@code iped.engine.graph.server.GraphPostImport}.
 * </p>
 *
 * <p>
 * The import may normalize the CSV files in place without changing their logical content: before the
 * Neo4j 5 bulk import, {@link GraphImportRunner} pads the data rows that are shorter than their header.
 * Callers must therefore pass writable folders. The processing passes {@code <case>/iped/neo4j/csv},
 * which {@link GraphTask} compresses afterwards, so a processed case keeps the padded rows. The
 * multi-case graph of the analysis UI passes the copies prepared by
 * {@link GraphFileWriter#prepareMultiCaseCSVs(File, List)}, so the source cases are not changed.
 * </p>
 */
public class GraphGenerator {

    private static Logger LOGGER = LoggerFactory.getLogger(GraphGenerator.class);

    private static final String POST_IMPORT_CLASS = "iped.engine.graph.server.GraphPostImport";

    /** Same as {@link #generate(ImportListener, File, File...)}, without a listener. */
    public boolean generate(File output, File... input) throws IOException {
        return this.generate(null, output, input);
    }

    /**
     * Imports the CSV files listed by the import argument files of {@code input} into a database under
     * {@code output} and, when the import succeeds, runs the post-import operations. The import may pad
     * the CSV files in place (see the class documentation), so the folders must be writable.
     *
     * @param listener
     *            receives the import output, may be {@code null}
     * @param output
     *            the database home ({@code NEO4J_HOME}); the import runs in its {@code csv} folder, against
     *            which the relative paths of the argument files are resolved
     * @param input
     *            folders holding the {@code import-tool-args-<suffix>.txt} files written by
     *            {@link GraphFileWriter}
     * @return {@code true} when the database was imported; an import failure is logged, not thrown
     */
    public boolean generate(ImportListener listener, File output, File... input) throws IOException {
        boolean imported = importDB(listener, output, input);

        if (imported) {
            runPostImportOps(output);
        }

        return imported;
    }

    private boolean importDB(ImportListener listener, File output, File... input) {
        try {
            LocalConfig localConfig = ConfigurationManager.get().findObject(LocalConfig.class);
            GraphImportRunner runner = new GraphImportRunner(listener, input);
            runner.run(output, GraphTask.DB_NAME, localConfig.isOutputOnSSD());
            return true;
        } catch (Exception e) {
            LOGGER.error("Error generating database.", e);
            return false;
        }
    }

    private void runPostImportOps(File neo4jHome) throws IOException {
        GraphConfiguration config = (GraphConfiguration) ConfigurationManager.get().findObject(GraphTaskConfig.class)
                .getConfiguration();

        // Post-generation statements are passed to the child via a temp file (one statement per line).
        File statementsFile = File.createTempFile("iped-graph-postgen", ".txt");
        try {
            List<String> statements = config.getPostGenerationStatements();
            Files.write(statementsFile.toPath(), statements == null ? Collections.emptyList() : statements,
                    StandardCharsets.UTF_8);

            List<String> cmd = Neo4jChildLauncher.baseCommand();
            cmd.add(POST_IMPORT_CLASS);
            cmd.add(neo4jHome.getAbsolutePath());
            cmd.add(GraphTask.DB_NAME);
            cmd.add(config.getDefaultRelationship());
            cmd.add(statementsFile.getAbsolutePath());

            LOGGER.info("Running graph post-import operations.");
            runChild(cmd);
        } finally {
            statementsFile.delete();
        }
    }

    private void runChild(List<String> cmd) throws IOException {
        ProcessBuilder processBuilder = new ProcessBuilder(cmd);
        processBuilder.redirectErrorStream(true);
        Process process = processBuilder.start();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.submit(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    LOGGER.info(line);
                }
            } catch (IOException e) {
                // child gone
            }
        });
        try {
            int result = process.waitFor();
            if (result != 0) {
                LOGGER.error("Graph post-import operations failed with exit code {}.", result);
            }
        } catch (InterruptedException e) {
            process.destroy();
            Thread.currentThread().interrupt();
        } finally {
            executor.shutdown();
        }
    }
}
