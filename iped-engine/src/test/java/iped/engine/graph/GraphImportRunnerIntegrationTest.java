package iped.engine.graph;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Integration test of the padding of short CSV rows with the real Neo4j 5 bulk importer: a padded column
 * must become an absent property, as the missing trailing columns did with Neo4j 4.4, never an empty
 * string. Port of the {@code Neo4jImportRunnerIT} of feature 010 (commit 0f0afd1d9), with synthetic data.
 *
 * <p>
 * Gated: runs only when the system property {@code iped.neo4j.lib.dir}
 * ({@link Neo4jChildLauncher#NEO4J_LIB_DIR_PROPERTY}) points to the {@code lib/neo4j} folder of a
 * release, which holds the Neo4j engine and the {@code iped-graph-server} jar, for example
 * {@code mvn -pl iped-engine -am test -Dtest=GraphImportRunnerIntegrationTest
 * -Dsurefire.failIfNoSpecifiedTests=false -Diped.neo4j.lib.dir=<release>/lib/neo4j}. Otherwise it is
 * skipped.
 * </p>
 *
 * <p>
 * The test points {@code java.io.tmpdir} to a folder of its own while it runs: the importer writes its
 * empty {@code neo4j.conf} there and the Neo4j child JVMs get it as their temporary folder
 * ({@link Neo4jChildLauncher#baseCommand()}), so nothing is left in the temporary folder of the system.
 * </p>
 */
public class GraphImportRunnerIntegrationTest {

    private static final String TMPDIR = "java.io.tmpdir";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static File write(File dir, String name, String content) throws IOException {
        File file = new File(dir, name);
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /** Runs a query that returns a single row with a single column and returns that value. */
    private static Object single(GraphServiceImpl service, String query) {
        List<Map<String, Object>> rows = new ArrayList<>();
        service.advancedSearch(query, new FreeQueryListener() {
            @Override
            public void columnsFound(List<String> columns) {
            }

            @Override
            public void resultFound(Map<String, Object> row) {
                rows.add(row);
            }
        });
        assertEquals(query, 1, rows.size());
        assertEquals(query, 1, rows.get(0).size());
        return rows.get(0).values().iterator().next();
    }

    private static boolean hasNeo4jEngine(File neo4jLib) {
        String[] jars = neo4jLib.list((dir, name) -> name.startsWith("neo4j-") && name.endsWith(".jar"));
        return jars != null && jars.length > 0;
    }

    @Test
    public void paddedColumnsAreImportedAsAbsentProperties() throws Exception {
        String neo4jLibPath = System.getProperty(Neo4jChildLauncher.NEO4J_LIB_DIR_PROPERTY);
        assumeTrue(Neo4jChildLauncher.NEO4J_LIB_DIR_PROPERTY + " not set: import integration test skipped",
                neo4jLibPath != null && !neo4jLibPath.isBlank());
        File neo4jLib = new File(neo4jLibPath).getCanonicalFile();
        assertTrue("no Neo4j engine in " + neo4jLib, hasNeo4jEngine(neo4jLib));

        // the database home needs a canonical path, as in LoadGraphDatabaseWorker (#1288)
        File dbHome = tmp.newFolder(GraphTask.DB_HOME_DIR).getCanonicalFile();
        File csvDir = new File(dbHome, GraphTask.CSVS_DIR);
        assertTrue(csvDir.mkdir());
        write(csvDir, "nodes_PERSON_headers_iped.csv", "nodeId:ID,label:LABEL,name:string,userAccount:string");
        File data = write(csvDir, "nodes_PERSON_iped.csv", "\"p1\",\"PERSON\",\"Alice\",\"alice-account\"\r\n"
                + "\"p2\",\"PERSON\",\"Bob\"\r\n"); // written before userAccount first appeared
        write(csvDir, GraphImportRunner.ARGS_FILE_NAME + "-iped.txt",
                "--nodes=nodes_PERSON_headers_iped.csv,nodes_PERSON_iped.csv\r\n");
        List<String> output = new CopyOnWriteArrayList<>();

        String previousTmpDir = System.getProperty(TMPDIR);
        System.setProperty(TMPDIR, tmp.newFolder("jvm-tmp").getAbsolutePath());
        try {
            importAndQuery(output, dbHome, csvDir, data);
        } finally {
            System.setProperty(TMPDIR, previousTmpDir);
        }
    }

    private void importAndQuery(List<String> output, File dbHome, File csvDir, File data) throws Exception {
        new GraphImportRunner(output::add, csvDir).run(dbHome, GraphTask.DB_NAME, false);

        assertEquals("\"p1\",\"PERSON\",\"Alice\",\"alice-account\"\r\n\"p2\",\"PERSON\",\"Bob\",\"\"\r\n",
                new String(Files.readAllBytes(data.toPath()), StandardCharsets.UTF_8));
        assertEquals(0, csvDir.list((dir, name) -> name.endsWith(".padding.tmp")).length);
        // another thread reads the import output: wait for its summary
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!hasLine(output, "5 properties") && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertTrue(output.toString(), output.stream().anyMatch(line -> line.startsWith("IMPORT DONE")));
        assertTrue(output.toString(), hasLine(output, "2 nodes"));
        // nodeId and name of both nodes, userAccount only of p1: the padded column is no property
        assertTrue(output.toString(), hasLine(output, "5 properties"));

        GraphServiceImpl service = new GraphServiceImpl();
        try {
            service.start(dbHome);
            assertEquals(2L, single(service, "MATCH (n:PERSON) RETURN count(n) AS nodes"));
            assertEquals(Boolean.TRUE,
                    single(service, "MATCH (n:PERSON {nodeId: 'p2'}) RETURN n.userAccount IS NULL AS absent"));
            assertEquals("Bob", single(service, "MATCH (n:PERSON {nodeId: 'p2'}) RETURN n.name AS name"));
            assertEquals("alice-account",
                    single(service, "MATCH (n:PERSON {nodeId: 'p1'}) RETURN n.userAccount AS account"));
            assertEquals(0L, single(service,
                    "MATCH (n) UNWIND keys(n) AS key WITH n, key WHERE n[key] = '' RETURN count(*) AS empty"));
        } finally {
            service.stop();
        }
    }

    private static boolean hasLine(List<String> output, String line) {
        return output.stream().anyMatch(l -> l.trim().equals(line));
    }

}
