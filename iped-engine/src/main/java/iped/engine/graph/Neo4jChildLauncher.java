package iped.engine.graph;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import iped.io.URLUtil;

/**
 * Builds the base command line for the out-of-process Neo4j child JVMs (import,
 * post-import and the Bolt {@code GraphServer}).
 *
 * <p>
 * Those children run with the isolated {@code lib/neo4j/} classpath, which carries
 * the embedded Neo4j 5 engine and antlr4-runtime 4.13.x. The main IPED process never
 * loads the embedded engine. It was isolated because libfqlite then required antlr
 * 4.9.2, whose ATN serialization is incompatible with 4.13.x; libfqlite 1.57.09 moved to
 * antlr 4.13.2. See {@code GraphServer} and {@code GraphServiceImpl}. Part of the Java 21
 * migration (003).
 * </p>
 */
public class Neo4jChildLauncher {

    /** Sub-directory of the runtime {@code lib/} folder holding the isolated Neo4j stack. */
    public static final String NEO4J_LIB_DIR = "neo4j";

    /**
     * System property that overrides the {@code lib/neo4j/} location. No production code sets
     * it: the RCP UI set it while it hosted the graph (T082), and since T206 the RCP GUI of this
     * release has no graph. It is kept as the hook of the T210 tests
     * ({@code GraphImportRunnerTest.runPadsTheCsvFilesBeforeLaunchingTheImport} points it at an
     * empty {@code lib/neo4j}, and {@code GraphImportRunnerIntegrationTest} only runs with it)
     * and of IDE runs, where the engine classes are not loaded from a jar sitting next to
     * {@code lib/neo4j/}: there the jar-relative resolution points at a directory with no
     * {@code neo4j/} sibling, and a child JVM would start with a bogus classpath and never report
     * a Bolt port. When unset, the directory is resolved relative to the engine jar (release and
     * case layouts).
     */
    public static final String NEO4J_LIB_DIR_PROPERTY = "iped.neo4j.lib.dir";

    // The embedded Neo4j 5 engine needs reflective access to a few JDK internals on Java 17+.
    private static final String[] ADD_OPENS = {
            "--add-opens=java.base/java.lang=ALL-UNNAMED",
            "--add-opens=java.base/java.util=ALL-UNNAMED",
            "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
            "--add-opens=java.base/java.nio=ALL-UNNAMED",
            "--add-opens=java.base/java.io=ALL-UNNAMED",
            "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED" };

    private Neo4jChildLauncher() {
    }

    /**
     * Locates {@code lib/neo4j/}. Honors the {@link #NEO4J_LIB_DIR_PROPERTY} override first
     * (set only by tests and IDE runs, see that constant); otherwise resolves it relative to the
     * jar this class is loaded from (the iped-engine jar lives in the runtime {@code lib/} folder).
     */
    public static File getNeo4jLibDir() throws IOException {
        String override = System.getProperty(NEO4J_LIB_DIR_PROPERTY);
        if (override != null && !override.isBlank()) {
            return new File(override);
        }
        try {
            URL url = URLUtil.getURL(Neo4jChildLauncher.class);
            File jarDir = new File(url.toURI()).getParentFile();
            return new File(jarDir, NEO4J_LIB_DIR);
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
    }

    /**
     * Base command: {@code <java> -XX:+IgnoreUnrecognizedVMOptions <add-opens...> -Djava.io.tmpdir=<tmp> -cp lib/neo4j/*}.
     * Callers append the main class and its arguments.
     *
     * <p>
     * {@code <tmp>} is the {@code java.io.tmpdir} of this JVM, the temporary folder of the run in the
     * processing (T213): a child started without it writes its temporary files (the native library
     * JNA extracts, for one) to the system temporary folder. It is left out when that folder does
     * not exist, so the child does not start with a missing temporary folder.
     * </p>
     */
    public static List<String> baseCommand() throws IOException {
        List<String> cmd = new ArrayList<>();
        cmd.add(getJreExecutable().getAbsolutePath());
        cmd.add("-XX:+IgnoreUnrecognizedVMOptions");
        for (String addOpens : ADD_OPENS) {
            cmd.add(addOpens);
        }
        String tmpDir = System.getProperty("java.io.tmpdir");
        if (tmpDir != null && new File(tmpDir).isDirectory()) {
            cmd.add("-Djava.io.tmpdir=" + tmpDir);
        }
        cmd.add("-cp");
        cmd.add(getNeo4jLibDir().getAbsolutePath() + File.separator + "*");
        return cmd;
    }

    public static File getJreExecutable() throws FileNotFoundException {
        String jreDirectory = System.getProperty("java.home");
        if (jreDirectory == null) {
            throw new IllegalStateException("java.home");
        }
        String os = System.getProperty("os.name", "").toLowerCase();
        File exe = new File(jreDirectory, os.startsWith("windows") ? "bin/java.exe" : "bin/java");
        if (!exe.isFile()) {
            throw new FileNotFoundException(exe.toString());
        }
        return exe;
    }
}
