package iped.rcp.core.session;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.apache.lucene.index.SegmentInfos;
import org.apache.lucene.store.FSDirectory;

import iped.engine.core.EvidenceStatus;
import iped.engine.data.IPEDSource;

/**
 * On-disk readiness of a case folder that is being (or has just been)
 * processed, seen from {@link CaseSessionService#open}: tells the New Case flow
 * (feature 005, FR-011, research R7) when a case still being processed can be
 * opened in the read-only near-live mode of feature 004.
 *
 * <p>
 * The stages follow the order in which the processing JVM
 * ({@code Manager.process}) produces what opening a session needs:
 * <ol>
 * <li>{@link Stage#PREPARING} — the case skeleton is incomplete:
 * {@code Manager.prepareOutputFolder} copies {@code iped/lib}, the
 * configuration files ({@code IPEDConfig.txt}, {@code LocalConfig.txt},
 * {@code conf/}, which {@code IPEDSource} loads) and only then creates
 * {@code iped/data};</li>
 * <li>{@link Stage#WAITING_INDEX} — {@code iped/index} does not exist yet or
 * has no commit: {@code IPEDSource.checkIfIsCaseFolder} needs the folder and
 * {@code DirectoryReader.open} needs a {@code segments_N} file (the processing
 * writes an empty first commit right after creating a new index);</li>
 * <li>{@link Stage#TEMP_INDEX} — the index is being built in the processing
 * temporary folder ({@code indexTempOnSSD}) and only moves into the case when
 * processing finishes, so the session service rejects the folder until
 * then;</li>
 * <li>{@link Stage#WAITING_STATUS} — the processing status file does not list
 * the evidence being processed yet (it is written after the workers start).
 * Opening earlier would produce a static session: near-live mode (the
 * {@link CommitMonitor}) only starts when the status reports unfinished
 * evidences;</li>
 * <li>{@link Stage#NEAR_LIVE} — openable, and the session follows each new
 * commit;</li>
 * <li>{@link Stage#COMPLETE} — openable; every listed evidence is finished
 * (also the state of an existing case before an append run registers its new
 * evidence).</li>
 * </ol>
 *
 * <p>
 * Read-only and toolkit-free, with the {@link CommitMonitor} disciplines: no
 * locks are taken and the index directory is only opened for the duration of
 * a generation probe. Every failure to read a file that is being written is a
 * normal transient state, reported as "not ready yet".
 */
public final class CaseReadiness {

    /** Readiness stages of a case folder, in processing order. */
    public enum Stage {
        PREPARING, WAITING_INDEX, TEMP_INDEX, WAITING_STATUS, NEAR_LIVE, COMPLETE;

        /** @return true when {@link CaseSessionService#open} can load the case now. */
        public boolean isOpenable() {
            return this == NEAR_LIVE || this == COMPLETE;
        }
    }

    private CaseReadiness() {
    }

    /**
     * Probes {@code caseFolder} (the processing output folder, the one that
     * contains {@code iped/} and is passed to {@link ICaseSessionManager#open}).
     *
     * @return the current stage; never {@code null}
     */
    public static Stage probe(Path caseFolder) {
        File caseDir = caseFolder.toFile();
        File moduleDir = new File(caseDir, IPEDSource.MODULE_DIR);
        if (!new File(moduleDir, IPEDSource.LIB_DIR).isDirectory()
                || !new File(moduleDir, IPEDSource.DATA_DIR).isDirectory()) {
            return Stage.PREPARING;
        }
        File index = new File(moduleDir, IPEDSource.INDEX_DIR);
        if (!index.isDirectory()) {
            return isTempIndexPresent(moduleDir) ? Stage.TEMP_INDEX : Stage.WAITING_INDEX;
        }
        if (lastCommitGeneration(index.toPath()) <= 0) {
            return Stage.WAITING_INDEX;
        }
        List<String> unfinished = unfinishedEvidences(caseDir);
        if (unfinished == null) {
            return Stage.WAITING_STATUS;
        }
        return unfinished.isEmpty() ? Stage.COMPLETE : Stage.NEAR_LIVE;
    }

    /**
     * @return true when {@code data/prevTempDir.txt} points to an existing
     *         temporary index (the {@code IPEDSource} fallback when the case has
     *         no {@code index/} folder)
     */
    private static boolean isTempIndexPresent(File moduleDir) {
        try {
            return IPEDSource.getTempIndexDir(moduleDir).isDirectory();
        } catch (IOException | RuntimeException e) {
            // no temp dir info yet: normal early state
            return false;
        }
    }

    /** Short read-only probe (same as {@link CommitMonitor}); -1 while no commit is readable. */
    private static long lastCommitGeneration(Path indexPath) {
        try (FSDirectory dir = FSDirectory.open(indexPath)) {
            return SegmentInfos.getLastCommitGeneration(dir);
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    /**
     * @return the evidences the processing status lists as unfinished, or
     *         {@code null} when there is no status yet or it cannot be read
     *         (being rewritten by the processing JVM)
     */
    private static List<String> unfinishedEvidences(File caseDir) {
        try {
            return new EvidenceStatus(caseDir).getFailedEvidences();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
