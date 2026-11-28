package iped.rcp.core.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.FSDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import iped.engine.CmdLineArgs;
import iped.engine.core.EvidenceStatus;
import iped.rcp.core.session.CaseReadiness.Stage;

/**
 * T015 (US1, FR-011) — {@link CaseReadiness}, the on-disk readiness probe the
 * New Case flow polls before opening a case still being processed in
 * near-live mode. The case layouts are staged in the order the processing JVM
 * ({@code Manager.process}) produces them, using the engine's own
 * {@link EvidenceStatus} and a real Lucene commit, so the probe is checked
 * against exactly what {@code CaseSessionService.open} needs.
 */
class CaseReadinessTest {

    /** Mirrors the private {@code EvidenceStatus.STATUS_FILE} of the engine. */
    private static final String STATUS_FILE = "iped/data/evidences_processing_status";

    @Test
    void stagesFollowTheProcessingOrder(@TempDir Path tmp) throws Exception {
        Path caseDir = tmp.resolve("case");
        assertEquals(Stage.PREPARING, CaseReadiness.probe(caseDir), "output folder not created yet");

        Path module = caseDir.resolve("iped");
        Files.createDirectories(module.resolve("lib"));
        assertEquals(Stage.PREPARING, CaseReadiness.probe(caseDir), "skeleton copy still running (no data/)");

        Files.createDirectories(module.resolve("data"));
        assertEquals(Stage.WAITING_INDEX, CaseReadiness.probe(caseDir), "index not created yet");

        Path index = Files.createDirectories(module.resolve("index"));
        assertEquals(Stage.WAITING_INDEX, CaseReadiness.probe(caseDir), "index folder without a commit");

        commitEmptyIndex(index);
        assertEquals(Stage.WAITING_STATUS, CaseReadiness.probe(caseDir),
                "committed, but the processing status does not list the evidence yet");
        assertFalse(Stage.WAITING_STATUS.isOpenable(), "opening now would give a static session");

        CmdLineArgs args = argsFor(tmp.resolve("evidence").toFile());
        EvidenceStatus status = new EvidenceStatus(caseDir.toFile());
        status.addProcessingEvidences(args);
        status.save();
        assertEquals(Stage.NEAR_LIVE, CaseReadiness.probe(caseDir));
        assertTrue(Stage.NEAR_LIVE.isOpenable());

        status.addSuccessfulEvidences(args);
        status.save();
        assertEquals(Stage.COMPLETE, CaseReadiness.probe(caseDir));
        assertTrue(Stage.COMPLETE.isOpenable());
    }

    @Test
    void indexBuiltInTheProcessingTempFolderIsReported(@TempDir Path tmp) throws IOException {
        Path caseDir = tmp.resolve("case");
        Path module = caseDir.resolve("iped");
        Files.createDirectories(module.resolve("lib"));
        Files.createDirectories(module.resolve("data"));
        Path temp = Files.createDirectories(tmp.resolve("iped-temp42"));
        // Manager.saveCurrentTempDir: the temp folder is advertised before the index exists
        Files.write(module.resolve("data/prevTempDir.txt"), temp.toString().getBytes(StandardCharsets.UTF_8));
        assertEquals(Stage.WAITING_INDEX, CaseReadiness.probe(caseDir));

        Files.createDirectories(temp.resolve("index"));
        assertEquals(Stage.TEMP_INDEX, CaseReadiness.probe(caseDir),
                "indexTempOnSSD: the case folder only gets its index when processing finishes");
        assertFalse(Stage.TEMP_INDEX.isOpenable());
    }

    @Test
    void unreadableStatusMeansNotReadyYet(@TempDir Path tmp) throws Exception {
        Path caseDir = tmp.resolve("case");
        Path module = caseDir.resolve("iped");
        Files.createDirectories(module.resolve("lib"));
        Files.createDirectories(module.resolve("data"));
        commitEmptyIndex(Files.createDirectories(module.resolve("index")));

        // a status file caught mid-write by the processing JVM
        Files.write(caseDir.resolve(STATUS_FILE), new byte[] { (byte) 0xAC, (byte) 0xED, 0x00 });
        assertEquals(Stage.WAITING_STATUS, CaseReadiness.probe(caseDir));
    }

    /** The processing writes an empty first commit right after creating a new index. */
    private static void commitEmptyIndex(Path index) throws IOException {
        try (FSDirectory dir = FSDirectory.open(index);
                IndexWriter writer = new IndexWriter(dir, new IndexWriterConfig())) {
            writer.commit();
        }
    }

    /** Minimal command line: only what EvidenceStatus reads. */
    private static CmdLineArgs argsFor(File evidence) {
        return (CmdLineArgs) Proxy.newProxyInstance(CaseReadinessTest.class.getClassLoader(),
                new Class<?>[] { CmdLineArgs.class }, (proxy, method, methodArgs) -> switch (method.getName()) {
                    case "getDatasources" -> List.of(evidence);
                    case "getDataSourceName" -> ((File) methodArgs[0]).getName();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
