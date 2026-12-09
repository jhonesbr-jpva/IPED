/*
 * Copyright 2012-2014, Luis Filipe da Cruz Nassif
 * 
 * This file is part of Indexador e Processador de Evidências Digitais (IPED).
 *
 * IPED is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * IPED is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with IPED.  If not, see <http://www.gnu.org/licenses/>.
 */
package iped.engine.task;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.commons.codec.binary.Hex;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.configuration.Configurable;
import iped.data.IItem;
import iped.engine.config.ConfigurationManager;
import iped.engine.config.HashTaskConfig;
import iped.parsers.whatsapp.WhatsAppParser;

/**
 * Task for calculating and handling hashes.
 */
public class HashTask extends AbstractTask {

    private static final Logger LOGGER = LoggerFactory.getLogger(HashTask.class);

    private static final int HASH_BUFFER_LEN = 1024 * 1024;

    // Bounded pool: with W workers hashing large files in parallel, digest
    // threads beyond the CPU count just oversubscribe the machine.
    private static final ExecutorService executorService = Executors
            .newFixedThreadPool(Runtime.getRuntime().availableProcessors());

    public enum HASH {
        MD5("md5"),
        SHA1("sha-1"),
        SHA256("sha-256"),
        SHA512("sha-512"),
        EDONKEY("edonkey");

        private String name;

        HASH(String val) {
            this.name = val;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private final HashMap<String, MessageDigest> digestMap = new LinkedHashMap<String, MessageDigest>();
    private HashTaskConfig hashConfig;
    private byte[] seqBuf;

    private static final int ED2K_CHUNK_SIZE = 9500 * 1024;
    private int ed2kChunk = 0, ed2kTotal = 0;
    private final ByteArrayOutputStream ed2kOut = new ByteArrayOutputStream();
    
    @Override
    public boolean isEnabled() {
        return hashConfig.isEnabled();
    }

    @Override
    public List<Configurable<?>> getConfigurables() {
        return Arrays.asList(new HashTaskConfig());
    }

    @Override
    public void init(ConfigurationManager configurationManager) throws Exception {
        hashConfig = configurationManager.findObject(HashTaskConfig.class);

        for (String algorithm : hashConfig.getAlgorithms()) {
            MessageDigest digest = null;
            if (!algorithm.equalsIgnoreCase(HASH.EDONKEY.toString())) {
                digest = MessageDigest.getInstance(algorithm.toUpperCase());
            } else {
                digest = MessageDigest.getInstance("MD4");
            }
            digestMap.put(algorithm, digest);
            if (HASH.SHA256.toString().equals(algorithm)) {
                System.setProperty(WhatsAppParser.SHA256_ENABLED_SYSPROP, Boolean.TRUE.toString());
            }
        }
        if (isEnabled()) {
            System.setProperty(WhatsAppParser.HASH_TASK_ENABLED_SYSPROP, Boolean.TRUE.toString());
        }
    }

    @Override
    public void finish() throws Exception {
        if (!executorService.isShutdown()) {
            executorService.shutdown();
        }
    }

    /**
     * Hashes the item with every configured algorithm. A worker reuses its task
     * instance, digests included, for all its items, so this method never returns,
     * not even with an exception, while a hashing job of the item may still be
     * running, and it always leaves the digests and the eDonkey state reset. An item
     * whose content is not completely read and hashed gets no hash: after a failed
     * read (with the ioError attribute for an IOException), a failed digest update
     * or hashing job, Error included for a job, or an interruption, whose status is
     * kept for the worker. An Error thrown on the worker thread, by the read or by
     * an inline digest update, is propagated.
     */
    public void process(IItem evidence) {

        if (evidence.isQueueEnd()) {
            return;
        }

        if (evidence.getHash() != null || digestMap.isEmpty()
                || evidence.getExtraAttribute(IgnoreHardLinkTask.IGNORE_HARDLINK_ATTR) != null) {
            return;
        }

        if (evidence.getLength() == null) {
            evidence.setHash("");
            return;
        }

        try (InputStream in = evidence.getBufferedInputStream()) {

            if (evidence.getLength() <= HASH_BUFFER_LEN) {
                hashSequential(in);
            } else {
                hashPipelined(in);
            }

            boolean defaultHash = true;
            for (String algo : digestMap.keySet()) {
                byte[] hash;
                if (!algo.equals(HASH.EDONKEY.toString())) {
                    hash = digestMap.get(algo).digest();
                } else {
                    hash = digestEd2k();
                }

                String hashString = getHashString(hash);
                evidence.setExtraAttribute(algo, hashString);

                if (defaultHash) {
                    evidence.setHash(hashString);
                }
                defaultHash = false;
            }

        } catch (InterruptedException e) {
            // not completely hashed: no hash, and the worker must still see the interruption
            Thread.currentThread().interrupt();

        } catch (Exception e) {
            if (e instanceof IOException) {
                evidence.setExtraAttribute("ioError", "true");
                stats.incIoErrors();
            }
            LOGGER.warn("{} Error computing hash {}\t{}", Thread.currentThread().getName(), evidence.getPath(), //$NON-NLS-1$
                    e.toString());

        } finally {
            // the next item of this worker reuses the digests: discard what this item left
            // in them after a failure or an interruption (a complete hash already reset them)
            resetDigests();
        }
    }

    /**
     * Single-chunk items (the vast majority): updating the digests inline is
     * cheaper than one executor round-trip + wait per algorithm, and there is
     * no next chunk to overlap with anyway. Throws InterruptedException, with the
     * interrupt status cleared, if the read was interrupted.
     */
    private void hashSequential(InputStream in) throws Exception {
        if (seqBuf == null) {
            seqBuf = new byte[HASH_BUFFER_LEN];
        }
        int len;
        while ((len = in.read(seqBuf)) >= 0 && !Thread.currentThread().isInterrupted()) {
            for (String algo : digestMap.keySet()) {
                if (!algo.equals(HASH.EDONKEY.toString())) {
                    digestMap.get(algo).update(seqBuf, 0, len);
                } else {
                    updateEd2k(seqBuf, len);
                }
            }
        }
        // an interrupted read never produces a hash
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
    }

    /**
     * Multi-chunk items: double buffering overlaps reading the next chunk with
     * digesting the current one, and the digests of a chunk run in parallel.
     * Never returns, not even with an exception, while one of its hashing jobs
     * may still be running. A failed job, Error included, is rethrown on the
     * worker thread; an interrupted read throws InterruptedException, with the
     * interrupt status cleared.
     */
    private void hashPipelined(InputStream in) throws Exception {

        byte[] readBuf = new byte[HASH_BUFFER_LEN];
        byte[] hashBuf = new byte[HASH_BUFFER_LEN];
        byte[] tempBuf = null;
        int len;

        // each hashing job releases one permit when it ends
        Semaphore finishedJobs = new Semaphore(0);
        // jobs submitted and not waited for yet: they may still be running
        int pendingJobs = 0;
        AtomicReference<Throwable> jobFailure = new AtomicReference<>(null);

        try {
            while ((len = in.read(readBuf)) >= 0 && !Thread.currentThread().isInterrupted()) {

                // wait for the jobs of the previous chunk
                finishedJobs.acquire(pendingJobs);
                pendingJobs = 0;

                throwIfJobFailed(jobFailure);

                // swap hashBuf <-> readBuf
                tempBuf = hashBuf;
                hashBuf = readBuf;
                readBuf = tempBuf;

                final int currLen = len;
                final byte[] currHashBuf = hashBuf;
                for (String algo : digestMap.keySet()) {
                    executorService.execute(() -> {
                        try {
                            if (!algo.equals(HASH.EDONKEY.toString())) {
                                digestMap.get(algo).update(currHashBuf, 0, currLen);
                            } else {
                                updateEd2k(currHashBuf, currLen);
                            }
                        } catch (Throwable t) {
                            // Errors too: otherwise they would only end this pool thread and the item would
                            // get a hash without this chunk; nothing is allocated here, as an
                            // OutOfMemoryError could strike again
                            jobFailure.set(t);
                        } finally {
                            finishedJobs.release();
                        }
                    });
                    pendingJobs++;
                }
            }

            // wait for the jobs of the last chunk; throws InterruptedException if the thread is
            // interrupted, even without pending jobs, so an interrupted read never produces a hash
            finishedJobs.acquire(pendingJobs);
            pendingJobs = 0;

            throwIfJobFailed(jobFailure);

        } finally {
            // after a failure or an interruption, the jobs already submitted may still update the
            // digests: wait for them before process() resets the digests for the next item
            finishedJobs.acquireUninterruptibly(pendingJobs);
        }
    }

    /**
     * Rethrows on the worker thread the failure of a hashing job, if any. An Error
     * is wrapped here rather than in the job, so that it is reported as a failure of
     * the item.
     */
    private static void throwIfJobFailed(AtomicReference<Throwable> jobFailure) throws Exception {
        Throwable failure = jobFailure.get();
        if (failure != null) {
            throw failure instanceof Exception ? (Exception) failure : new ExecutionException(failure);
        }
    }

    private void updateEd2k(byte[] buffer, int len) throws IOException {

        MessageDigest md4 = digestMap.get(HASH.EDONKEY.toString());
        if (ed2kChunk + len >= ED2K_CHUNK_SIZE) {
            int offset = ED2K_CHUNK_SIZE - ed2kChunk;
            md4.update(buffer, 0, offset);
            ed2kOut.write(md4.digest());
            ed2kChunk = len - offset;
            md4.update(buffer, offset, ed2kChunk);
        } else {
            md4.update(buffer, 0, len);
            ed2kChunk += len;
        }
        ed2kTotal += len;
    }

    private byte[] digestEd2k() throws IOException {

        MessageDigest md4 = digestMap.get(HASH.EDONKEY.toString());
        if (ed2kTotal == 0 || ed2kTotal % ED2K_CHUNK_SIZE != 0) {
            ed2kOut.write(md4.digest());
        }

        if (ed2kOut.size() > md4.getDigestLength()) {
            md4.update(ed2kOut.toByteArray());
            ed2kOut.reset();
            ed2kOut.write(md4.digest());
        }

        byte[] ed2k = ed2kOut.toByteArray();

        ed2kChunk = 0;
        ed2kTotal = 0;
        ed2kOut.reset();

        return ed2k;
    }

    /**
     * Discards any data already added to the digests, the eDonkey state included.
     */
    private void resetDigests() {
        for (MessageDigest digest : digestMap.values()) {
            digest.reset();
        }
        ed2kChunk = 0;
        ed2kTotal = 0;
        ed2kOut.reset();
    }

    public static String getHashString(byte[] hash) {
        return Hex.encodeHexString(hash, false);
    }
}
