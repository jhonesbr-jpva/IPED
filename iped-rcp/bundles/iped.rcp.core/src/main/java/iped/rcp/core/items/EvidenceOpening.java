package iped.rcp.core.items;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IItem;
import iped.datasource.IDataSource;
import iped.engine.datasource.AD1DataSourceReader.AD1InputStreamFactory;
import iped.engine.io.ZIPInputStreamFactory;
import iped.engine.sleuthkit.SleuthkitInputStreamFactory;
import iped.io.ISeekableInputStreamFactory;

/**
 * First access to an evidence image or container (task T127, inventory
 * VW-23): the first read of an item of a Sleuthkit, ZIP or AD1 evidence opens
 * the evidence, which can take a while, so the legacy {@code FileProcessor}
 * read one byte of the item under a process-wide lock behind an "Opening
 * evidence" indicator before loading the viewers, once per evidence and
 * process ({@code FileProcessor.java:202-246}). Toolkit-free: the caller turns
 * the indicator callbacks into UI.
 */
public final class EvidenceOpening {

    private static final Logger LOGGER = LoggerFactory.getLogger(EvidenceOpening.class);

    /** UUIDs of the evidences already opened in this process (legacy {@code dataSourceOpened}). */
    private static final Set<String> OPENED = ConcurrentHashMap.newKeySet();

    /** Serializes the openings (legacy {@code openEvidenceLock}). */
    private static final Object LOCK = new Object();

    private EvidenceOpening() {
    }

    /**
     * Whether reading {@code item} will be the first access to its evidence in
     * this process: an item of a Sleuthkit, ZIP or AD1 evidence not opened yet.
     */
    public static boolean isFirstAccess(IItem item) {
        String uuid = evidenceUuid(item);
        return uuid != null && opensEvidence(item.getInputStreamFactory()) && !OPENED.contains(uuid);
    }

    /**
     * Opens the evidence of {@code item} when this is its first access: under
     * the process-wide lock, calls {@code indicator} with {@code true}, reads
     * one byte of the item, then calls it with {@code false}. A read failure
     * is logged and the evidence counts as opened, as in the legacy UI.
     *
     * @param canceled checked before the opening starts; when it answers
     *                 {@code true} nothing is read
     * @return {@code false} only when {@code canceled} stopped the opening
     */
    public static boolean awaitOpening(IItem item, Consumer<Boolean> indicator, BooleanSupplier canceled) {
        if (!isFirstAccess(item)) {
            return true;
        }
        String uuid = evidenceUuid(item);
        synchronized (LOCK) {
            if (canceled.getAsBoolean()) {
                return false;
            }
            if (OPENED.contains(uuid)) {
                // another thread opened it while this one waited for the lock
                return true;
            }
            indicator.accept(Boolean.TRUE);
            try (InputStream is = item.getSeekableInputStream()) {
                is.read();
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not open the evidence of {}: {}", item.getPath(), e.toString()); //$NON-NLS-1$
            } finally {
                indicator.accept(Boolean.FALSE);
            }
            OPENED.add(uuid);
        }
        return true;
    }

    /** Factories whose first read opens an evidence (legacy {@code waitEvidenceOpening}). */
    static boolean opensEvidence(ISeekableInputStreamFactory factory) {
        return factory instanceof SleuthkitInputStreamFactory || factory instanceof ZIPInputStreamFactory
                || factory instanceof AD1InputStreamFactory;
    }

    private static String evidenceUuid(IItem item) {
        IDataSource dataSource = item.getDataSource();
        return dataSource == null ? null : dataSource.getUUID();
    }
}
