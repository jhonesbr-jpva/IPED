package iped.rcp.core.bfac;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.bfac.FileUploadResult;
import iped.bfac.FileUploadTask;
import iped.bfac.api.BfacApiClient;
import iped.bfac.api.BfacApiClient.BatchFileUploadStatusItem;
import iped.bfac.api.BfacApiClient.BatchUploadSegmentInput;
import iped.bfac.api.BfacApiClient.BatchUploadSegmentResult;
import iped.bfac.api.FileHashInfo;
import iped.bfac.api.FileUploadStatus;
import iped.bfac.api.LoginResult;
import iped.bfac.api.SendHashResult;
import iped.bfac.api.SubmissionResult;
import iped.bfac.localization.Messages;
import iped.data.IIPEDSource;
import iped.data.IItem;
import iped.data.IItemId;
import iped.data.IMultiBookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.search.IPEDSearcher;
import iped.engine.search.MultiSearchResult;
import iped.search.IMultiSearchResult;

/**
 * A submission of the BFAC client (task T114, inventory EX-05; decision (a′)
 * of the user, 2026-12-12): the toolkit-free port of the legacy
 * {@code SubmissionWorker} of {@code iped-bfac} (a {@code SwingWorker}),
 * over the client layer of that module reused unchanged ({@link BfacApiClient}
 * and its DTOs, {@link FileUploadTask}, {@link FileUploadResult} and the
 * texts of {@link Messages}, catalogs {@code iped-bfac-messages*}).
 *
 * <p>
 * {@link #run()} does what {@code doInBackground} did, on the calling thread
 * (the dialog runs it in a Job), in the legacy steps and with the legacy log
 * lines: it creates the submission or uses an open one; collects the hashes of
 * the items of the chosen bookmarks ({@code IPEDSearcher} over the whole case
 * filtered by the bookmarks); sends them in batches of {@value #BATCH_SIZE};
 * and, when asked, uploads the files the backend does not have, the small ones
 * grouped in batch requests and the others in segments, in parallel by
 * {@code maxConcurrentUploads} ({@link FileUploadTask}). The token is renewed
 * before the uploads and then every 12 hours, and an HTTP 401 ends the
 * submission with {@link Outcome#authenticationError()}, after which the
 * dialog goes back to the login. Then it writes what {@code done()} wrote. The
 * {@link Listener} gets the log lines ({@code publish}), the progress
 * ({@code setProgress}) and the uploaded bytes ({@code uploadBytes}), from this
 * thread and from the upload threads.
 *
 * <p>
 * {@link #cancel()} is the legacy {@code cancelOperation}: the steps stop at
 * their next check and the uploads after the segment in flight. It differs
 * from the legacy one in what the log shows at the end (divergence DV-143):
 * the {@code SwingWorker.cancel} of the legacy ran {@code done()} at once,
 * which wrote {@code ERROR: null} (the message of the
 * {@code CancellationException} of {@code get()}) and let the dialog take the
 * operation for finished while the background part still ran and logged; here
 * {@link #run()} returns once the work stopped, and the log ends with "Operation
 * cancelled by user." in every step.
 *
 * <p>
 * One submission at a time is the active one ({@link #isAnyActive()}), from
 * {@link #begin()} — called before the job is scheduled, so an exit asked
 * meanwhile sees it — until {@link #run()} returns: the exit of the
 * application asks the legacy question while it runs
 * ({@code BfacDialog.confirmApplicationClose}, {@code BfacDialog.java:216-240})
 * and cancels it on "Yes" ({@link #cancelActive()}).
 */
public final class BfacSubmissionJob {

    /** Hashes per batch request (legacy {@code SubmissionWorker.BATCH_SIZE}). */
    public static final int BATCH_SIZE = 50;

    /** Interval of the token renewal during uploads (legacy {@code TOKEN_RENEWAL_INTERVAL_MS}). */
    public static final long TOKEN_RENEWAL_INTERVAL_MS = 12L * 60 * 60 * 1000;

    private static final Logger LOGGER = LoggerFactory.getLogger(BfacSubmissionJob.class);

    /** The submission that runs, or {@code null}. */
    private static final AtomicReference<BfacSubmissionJob> ACTIVE = new AtomicReference<>();

    private static final AtomicInteger UPLOAD_THREADS = new AtomicInteger();

    /** What the submission does: the choices of the submission page. */
    public record Request(boolean newSubmission, int submissionId, String name, String comment,
            String categoryName, Set<String> bookmarks, boolean uploadFiles) {

        public Request {
            bookmarks = Set.copyOf(bookmarks);
        }
    }

    /** What the submission reports while it runs. Called from several threads. */
    public interface Listener {

        /** A line of the log ({@code publish}); empty for a blank line. */
        void log(String message);

        /** The progress, 0 to 100 ({@code setProgress}). */
        default void progress(int percent) {
        }

        /** The bytes uploaded and to upload ({@code uploadBytes}). */
        default void uploadBytes(long uploaded, long total) {
        }
    }

    /**
     * How a submission ended: {@code success} as the legacy {@code get()} of
     * {@code done()}; the legacy {@code onComplete} reported
     * {@link #completed()}.
     */
    public record Outcome(boolean success, boolean authenticationError, boolean cancelled,
            boolean uploadHadErrors) {

        /** Whether the submission completed without an error (legacy {@code onComplete(success && !uploadHadErrors)}). */
        public boolean completed() {
            return success && !uploadHadErrors && !authenticationError && !cancelled;
        }
    }

    /** The hashes of the items of the chosen bookmarks (test seam of the collection). */
    @FunctionalInterface
    interface HashCollector {
        List<FileHashInfo> collect(BfacSubmissionJob job, Set<String> bookmarks);
    }

    private final BfacApiClient apiClient;
    private final IIPEDSource source;
    private final Request request;
    private final int maxConcurrentUploads;
    private final Listener listener;
    private final HashCollector collector;
    private final LongSupplier clock;

    private int submissionId;
    private volatile boolean cancelled;
    private volatile boolean authenticationError;
    private volatile boolean uploadHadErrors;
    private boolean cancelLogged;
    private int totalItems;
    private int processedItems;
    private int successCount;
    private int errorCount;
    private final Object renewalLock = new Object();
    private long lastTokenRenewalTime;
    private volatile ExecutorService uploadExecutor;
    private final boolean[] cancelledFlag = new boolean[] { false };
    private final boolean[] authErrorFlag = new boolean[] { false };
    private volatile boolean finished;

    /**
     * @param apiClient            the client of the dialog (logged in)
     * @param source               the source of the open case (a loan of the
     *                             session), whose bookmarks and items are read
     * @param request              the choices of the submission page
     * @param maxConcurrentUploads the parallel uploads ({@code maxConcurrentUploads}
     *                             of {@code BFACConfig.txt})
     * @param listener             what gets the log, the progress and the bytes
     */
    public BfacSubmissionJob(BfacApiClient apiClient, IIPEDSource source, Request request, int maxConcurrentUploads,
            Listener listener) {
        this(apiClient, source, request, maxConcurrentUploads, listener, BfacSubmissionJob::collectFromBookmarks,
                System::currentTimeMillis);
    }

    /** With the collection of the hashes and the clock of the token renewal of a test. */
    BfacSubmissionJob(BfacApiClient apiClient, IIPEDSource source, Request request, int maxConcurrentUploads,
            Listener listener, HashCollector collector, LongSupplier clock) {
        this.apiClient = Objects.requireNonNull(apiClient, "apiClient");
        this.source = source;
        this.request = Objects.requireNonNull(request, "request");
        this.maxConcurrentUploads = Math.max(1, maxConcurrentUploads);
        this.listener = Objects.requireNonNull(listener, "listener");
        this.collector = collector;
        this.clock = clock;
        this.submissionId = request.submissionId();
    }

    /** Whether a submission is the active one: begun and not ended. */
    public static boolean isAnyActive() {
        return ACTIVE.get() != null;
    }

    /**
     * Cancels the active submission, if any (the "Yes" of the exit question,
     * legacy {@code confirmApplicationClose}).
     *
     * @return whether one was cancelled
     */
    public static boolean cancelActive() {
        BfacSubmissionJob active = ACTIVE.get();
        if (active == null) {
            return false;
        }
        active.cancel();
        return true;
    }

    /**
     * Makes this submission the active one; {@link #run()} does it too. Called
     * before the job that runs it is scheduled.
     */
    public void begin() {
        if (!finished) {
            ACTIVE.set(this);
        }
    }

    /** Whether {@link #run()} returned. */
    public boolean isFinished() {
        return finished;
    }

    /** Whether {@link #cancel()} was called. */
    public boolean isCancelled() {
        return cancelled;
    }

    /**
     * Stops the submission (legacy {@code cancelOperation}): the steps stop at
     * their next check, the uploads not started send nothing, and the running
     * ones stop after the segment in flight. Any thread, any number of times.
     *
     * <p>
     * Only the flags tell it: unlike the legacy method, it does not shut the
     * upload threads down, because the uploads queued then would be thrown away
     * without a result and {@link #run()}, which takes one result for each
     * upload it handed over, would wait for them for ever. A queued upload
     * looks at the flag before anything else and ends at once.
     */
    public void cancel() {
        // the plain flag first: whoever sees the volatile one set sees both
        cancelledFlag[0] = true;
        cancelled = true;
    }

    /**
     * Runs the submission on this thread and writes the end of the log; the
     * submission stops being the active one when it returns.
     */
    public Outcome run() {
        begin();
        try {
            boolean success;
            try {
                success = submit();
            } catch (Exception e) {
                // legacy doInBackground: the message of any failure, then false
                LOGGER.warn("BFAC submission failed", e);
                log(Messages.getString("SubmissionWorker.ErrorPrefix", e.getMessage()));
                success = false;
            }
            return finish(success);
        } finally {
            ExecutorService executor = uploadExecutor;
            if (executor != null) {
                executor.shutdownNow();
            }
            finished = true;
            ACTIVE.compareAndSet(this, null);
        }
    }

    /** The legacy {@code done()}, with the end of a cancelled submission of DV-143. */
    private Outcome finish(boolean success) {
        if (cancelled) {
            if (!cancelLogged) {
                log("");
                log(Messages.getString("SubmissionWorker.OperationCancelled"));
            }
            return new Outcome(false, authenticationError, true, uploadHadErrors);
        }
        if (authenticationError) {
            log("");
            log(Messages.getString("SubmissionWorker.AuthFailedLoginAgain"));
            return new Outcome(false, true, false, uploadHadErrors);
        }
        if (success) {
            log("");
            log(Messages.getString(
                    uploadHadErrors ? "SubmissionWorker.CompletedWithErrors" : "SubmissionWorker.CompletedSuccessfully"));
        }
        return new Outcome(success, false, false, uploadHadErrors);
    }

    /** The legacy {@code doInBackground}, step by step. */
    private boolean submit() throws Exception {
        // Step 1: create the submission or use an open one
        if (request.newSubmission()) {
            log(Messages.getString("SubmissionWorker.CreatingSubmission", request.name()));
            SubmissionResult result = apiClient.createSubmission(request.name(), request.comment(),
                    request.categoryName());
            if (!result.isSuccess()) {
                log(Messages.getString("SubmissionWorker.ErrorPrefix", result.getMessage()));
                if (result.isUnauthorized()) {
                    authenticationError = true;
                }
                return false;
            }
            submissionId = result.getSubmissionId();
            log(Messages.getString("SubmissionWorker.SubmissionCreatedWithId", submissionId));
        } else {
            log(Messages.getString("SubmissionWorker.UsingExistingSubmission", request.name(), submissionId));
        }

        if (cancelled || authenticationError) {
            return false;
        }

        // Step 2: the items of the bookmarks
        log("");
        log(Messages.getString("SubmissionWorker.CollectingItems"));
        List<FileHashInfo> hashInfos = collector.collect(this, request.bookmarks());

        List<FileHashInfo> validHashInfos = new ArrayList<>();
        int invalidHashInfoCount = 0;
        for (FileHashInfo hashInfo : hashInfos) {
            boolean hasValidName = hashInfo.getFileName() != null && !hashInfo.getFileName().trim().isEmpty();
            boolean hasValidSize = hashInfo.getFileSize() > 0;
            if (hasValidName && hasValidSize) {
                validHashInfos.add(hashInfo);
            } else {
                invalidHashInfoCount++;
            }
        }
        hashInfos = validHashInfos;

        totalItems = hashInfos.size();
        log(Messages.getString("SubmissionWorker.FoundItemsToProcess", totalItems));
        if (invalidHashInfoCount > 0) {
            log(Messages.getString("SubmissionWorker.SkippedInvalidMetadata", invalidHashInfoCount));
        }

        if (totalItems == 0) {
            log("");
            log(Messages.getString("SubmissionWorker.NoItemsInBookmarks"));
            return true;
        }

        if (cancelled) {
            return false;
        }

        // Step 3: the hashes, in batches
        log("");
        log(Messages.getString("SubmissionWorker.SendingHashes"));
        Map<Integer, FileHashInfo> filesToUpload = new LinkedHashMap<>();
        for (int i = 0; i < hashInfos.size() && !cancelled && !authenticationError; i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, hashInfos.size());
            List<FileHashInfo> batch = hashInfos.subList(i, end);

            List<SendHashResult> results = apiClient.sendHashesBatch(submissionId, batch);

            for (int j = 0; j < results.size(); j++) {
                SendHashResult result = results.get(j);
                if (result.isSuccess()) {
                    successCount++;
                    // a file the backend does not have, when the files go too
                    if (request.uploadFiles() && !result.isFileExistsInBackend() && result.getFileId() > 0) {
                        filesToUpload.put(result.getFileId(), batch.get(j));
                    }
                } else {
                    errorCount++;
                    if (result.isUnauthorized()) {
                        log(Messages.getString("SubmissionWorker.AuthFailedSessionExpired"));
                        authenticationError = true;
                        break;
                    }
                }
                processedItems++;
            }

            listener.progress((processedItems * 100) / totalItems);
            log(Messages.getString("SubmissionWorker.ProcessedItems", processedItems, totalItems));
        }

        if (cancelled || authenticationError) {
            if (cancelled) {
                log("");
                log(Messages.getString("SubmissionWorker.OperationCancelled"));
                cancelLogged = true;
            }
            return false;
        }

        // Step 4: the summary of the hashes
        log("");
        log(Messages.getString("SubmissionWorker.HashUploadComplete"));
        log(Messages.getString("SubmissionWorker.TotalItems", totalItems));
        log(Messages.getString("SubmissionWorker.SuccessfullySent", successCount));
        if (errorCount > 0) {
            log(Messages.getString("SubmissionWorker.Errors", errorCount));
        }

        // Step 5: the files, in parallel
        if (request.uploadFiles() && !filesToUpload.isEmpty()) {
            uploadFiles(filesToUpload);
        } else if (request.uploadFiles()) {
            log("");
            log(Messages.getString("SubmissionWorker.NoFilesToUpload"));
        }
        return true;
    }

    /** Step 5 of the legacy {@code doInBackground}: the files the backend does not have. */
    private void uploadFiles(Map<Integer, FileHashInfo> filesToUpload) {
        log("");
        log(Messages.getString("SubmissionWorker.StartingFileUpload"));
        log(Messages.getString("SubmissionWorker.FilesToUpload", filesToUpload.size()));
        log(Messages.getString("SubmissionWorker.ConcurrentUploads", maxConcurrentUploads));

        // the uploads can last days: a fresh token first
        renewTokenIfNeeded(true);

        listener.progress(0);
        int totalFilesToUpload = filesToUpload.size();
        long totalBytesToUpload = 0;
        for (FileHashInfo info : filesToUpload.values()) {
            totalBytesToUpload += info.getFileSize();
        }
        AtomicLong globalBytesUploaded = new AtomicLong(0);
        long finalTotalBytesToUpload = totalBytesToUpload;
        listener.uploadBytes(0, finalTotalBytesToUpload);

        // the cancelled flag is only ever set, by cancel(), which can come at any moment
        authErrorFlag[0] = false;

        Runnable tokenRenewalCallback = () -> renewTokenIfNeeded(false);
        Consumer<String> logCallback = this::log;
        // one report at a time, the counter read inside: the bytes and the
        // progress the listener gets never go back (the threads race otherwise)
        Object progressLock = new Object();
        Runnable progressCallback = () -> {
            if (finalTotalBytesToUpload > 0) {
                synchronized (progressLock) {
                    long uploaded = globalBytesUploaded.get();
                    int progress = (int) ((uploaded * 100) / finalTotalBytesToUpload);
                    listener.progress(Math.min(progress, 100));
                    listener.uploadBytes(uploaded, finalTotalBytesToUpload);
                }
            }
        };

        ExecutorService executor = Executors.newFixedThreadPool(maxConcurrentUploads, uploadThreads());
        uploadExecutor = executor;

        IPEDMultiSource multiSource = source instanceof IPEDMultiSource multi ? multi : null;

        List<Map.Entry<Integer, FileHashInfo>> pendingUploads = new ArrayList<>(filesToUpload.entrySet());
        List<Map.Entry<Integer, FileHashInfo>> uploadsForTasks = new ArrayList<>();
        List<Integer> pendingFileIds = new ArrayList<>();
        for (Map.Entry<Integer, FileHashInfo> entry : pendingUploads) {
            pendingFileIds.add(entry.getKey());
        }
        Map<Integer, BatchFileUploadStatusItem> statusByFileId = apiClient.getUploadStatusBatch(pendingFileIds);

        int batchUploadedCount = 0;
        int batchSkippedCount = 0;
        int batchErrorCount = 0;
        long batchBytesUploaded = 0;

        // the small files the backend has not started, grouped in batch requests
        int uploadIndex = 0;
        while (uploadIndex < pendingUploads.size() && !cancelledFlag[0] && !authErrorFlag[0]) {
            Map.Entry<Integer, FileHashInfo> currentEntry = pendingUploads.get(uploadIndex);
            int currentFileId = currentEntry.getKey();
            FileHashInfo currentHashInfo = currentEntry.getValue();

            BatchFileUploadStatusItem currentStatusItem = statusByFileId.get(currentFileId);
            if (currentStatusItem == null || !currentStatusItem.isFound() || currentStatusItem.getStatus() == null) {
                if (currentStatusItem != null && currentStatusItem.isUnauthorized()) {
                    authErrorFlag[0] = true;
                    authenticationError = true;
                    break;
                }
                uploadsForTasks.add(currentEntry);
                uploadIndex++;
                continue;
            }
            FileUploadStatus currentStatus = currentStatusItem.getStatus();

            long currentSize = Math.max(0, currentHashInfo.getFileSize());
            long groupedLimit = Math.max(1, currentStatus.getSegmentSize());
            if (currentStatus.isComplete() || currentStatus.getUploadedSize() > 0 || currentSize == 0
                    || currentSize > groupedLimit) {
                uploadsForTasks.add(currentEntry);
                uploadIndex++;
                continue;
            }

            List<Integer> groupedIndices = new ArrayList<>();
            groupedIndices.add(uploadIndex);
            long groupedTotal = currentSize;
            int cursor = uploadIndex + 1;
            while (cursor < pendingUploads.size()) {
                Map.Entry<Integer, FileHashInfo> nextEntry = pendingUploads.get(cursor);
                BatchFileUploadStatusItem nextStatusItem = statusByFileId.get(nextEntry.getKey());
                if (nextStatusItem == null || !nextStatusItem.isFound() || nextStatusItem.getStatus() == null) {
                    break;
                }
                FileUploadStatus nextStatus = nextStatusItem.getStatus();
                if (nextStatus.isComplete() || nextStatus.getUploadedSize() > 0) {
                    break;
                }
                long nextSize = Math.max(0, nextEntry.getValue().getFileSize());
                long nextLimit = Math.max(1, nextStatus.getSegmentSize());
                if (nextSize == 0 || nextSize > nextLimit) {
                    break;
                }
                groupedLimit = Math.min(groupedLimit, nextLimit);
                if (groupedTotal + nextSize > groupedLimit) {
                    break;
                }
                groupedIndices.add(cursor);
                groupedTotal += nextSize;
                cursor++;
            }

            if (groupedIndices.size() > 1 && multiSource != null) {
                List<BatchUploadSegmentInput> segments = new ArrayList<>();
                boolean segmentBuildFailed = false;
                for (Integer groupedIndex : groupedIndices) {
                    Map.Entry<Integer, FileHashInfo> groupedEntry = pendingUploads.get(groupedIndex);
                    try {
                        IItemId itemId = groupedEntry.getValue().getItemId();
                        IItem groupedItem = itemId != null ? multiSource.getItemByItemId(itemId) : null;
                        long groupedSize = Math.max(0, groupedEntry.getValue().getFileSize());
                        if (groupedItem == null || groupedSize > Integer.MAX_VALUE) {
                            segmentBuildFailed = true;
                            break;
                        }
                        byte[] segmentData;
                        try (InputStream groupedStream = groupedItem.getBufferedInputStream()) {
                            segmentData = groupedStream.readAllBytes();
                        }
                        if (segmentData.length != groupedSize) {
                            segmentBuildFailed = true;
                            break;
                        }
                        segments.add(new BatchUploadSegmentInput(groupedEntry.getKey(), 0, segmentData.length,
                                segmentData));
                    } catch (Exception e) {
                        LOGGER.debug("Could not read {} for a batch upload", groupedEntry.getValue().getFileName(), e);
                        segmentBuildFailed = true;
                        break;
                    }
                }

                if (!segmentBuildFailed) {
                    List<BatchUploadSegmentResult> batchResults = apiClient.uploadFileSegmentsBatch(segments);
                    Map<Integer, BatchUploadSegmentResult> byFileId = new HashMap<>();
                    for (BatchUploadSegmentResult item : batchResults) {
                        byFileId.put(item.getFileId(), item);
                    }

                    boolean fatalBatchAuthError = false;
                    for (Integer groupedIndex : groupedIndices) {
                        BatchUploadSegmentResult batchResult = byFileId.get(pendingUploads.get(groupedIndex).getKey());
                        if (batchResult != null && batchResult.isUnauthorized()) {
                            authErrorFlag[0] = true;
                            authenticationError = true;
                            fatalBatchAuthError = true;
                            break;
                        }
                    }
                    if (fatalBatchAuthError) {
                        break;
                    }

                    for (Integer groupedIndex : groupedIndices) {
                        Map.Entry<Integer, FileHashInfo> groupedEntry = pendingUploads.get(groupedIndex);
                        BatchUploadSegmentResult batchResult = byFileId.get(groupedEntry.getKey());
                        long groupedSize = Math.max(0, groupedEntry.getValue().getFileSize());
                        if (batchResult != null && batchResult.isSuccess()) {
                            batchUploadedCount++;
                            batchBytesUploaded += groupedSize;
                            globalBytesUploaded.addAndGet(groupedSize);
                            progressCallback.run();
                        } else {
                            uploadsForTasks.add(groupedEntry);
                        }
                    }

                    uploadIndex += groupedIndices.size();
                    continue;
                }
            }

            uploadsForTasks.add(currentEntry);
            uploadIndex++;
        }

        // the other files, each in segments, in parallel (results in the order they complete)
        CompletionService<FileUploadResult> completionService = new ExecutorCompletionService<>(executor);
        int submittedCount = 0;
        for (Map.Entry<Integer, FileHashInfo> entry : uploadsForTasks) {
            if (cancelled) {
                // the files left are not sent
                break;
            }
            BatchFileUploadStatusItem statusItem = statusByFileId.get(entry.getKey());
            FileUploadStatus initialStatus = statusItem != null ? statusItem.getStatus() : null;
            FileUploadTask task = new FileUploadTask(entry.getKey(), entry.getValue(), apiClient, multiSource,
                    globalBytesUploaded, finalTotalBytesToUpload, logCallback, tokenRenewalCallback,
                    progressCallback, initialStatus, cancelledFlag, authErrorFlag);
            completionService.submit(task);
            submittedCount++;
        }
        // no other upload; the ones handed over all run, so each gives a result
        executor.shutdown();

        int uploadedCount = batchUploadedCount;
        int uploadErrorCount = batchErrorCount;
        int skippedCount = batchSkippedCount;
        long totalBytesUploaded = batchBytesUploaded;
        for (int i = 0; i < submittedCount; i++) {
            try {
                Future<FileUploadResult> future = completionService.take();
                FileUploadResult result = future.get();
                if (result.isSuccess()) {
                    if (result.isSkipped()) {
                        skippedCount++;
                    } else {
                        uploadedCount++;
                    }
                    totalBytesUploaded += result.getBytesUploaded();
                } else {
                    uploadErrorCount++;
                    if (result.isAuthenticationError()) {
                        authenticationError = true;
                        // the other uploads stop at their next segment
                        authErrorFlag[0] = true;
                    }
                }
                int processed = uploadedCount + uploadErrorCount + skippedCount;
                log(Messages.getString("SubmissionWorker.ProcessedFiles", processed, totalFilesToUpload));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                uploadErrorCount++;
                log(Messages.getString("SubmissionWorker.ErrorProcessingUploadResult", e.getMessage()));
                break;
            } catch (Exception e) {
                uploadErrorCount++;
                log(Messages.getString("SubmissionWorker.ErrorProcessingUploadResult", e.getMessage()));
            }
        }

        log("");
        log(Messages.getString("SubmissionWorker.FileUploadComplete"));
        log(Messages.getString("SubmissionWorker.FilesUploaded", uploadedCount));
        if (skippedCount > 0) {
            log(Messages.getString("SubmissionWorker.FilesSkipped", skippedCount));
        }
        log(Messages.getString("SubmissionWorker.TotalData", formatBytes(totalBytesUploaded)));
        if (uploadErrorCount > 0) {
            uploadHadErrors = true;
            log(Messages.getString("SubmissionWorker.UploadErrors", uploadErrorCount));
            if (uploadedCount == 0 && skippedCount == 0) {
                log(Messages.getString("SubmissionWorker.AllFileUploadsFailed"));
            } else {
                log(Messages.getString("SubmissionWorker.SomeFileUploadsFailed", uploadErrorCount,
                        totalFilesToUpload));
            }
        }
    }

    /**
     * Renews the token when {@code force} or when 12 hours went by since the
     * last renewal (legacy {@code renewTokenIfNeeded}); one renewal at a time
     * for the upload threads.
     *
     * @return whether the token is valid (renewed or still recent)
     */
    private boolean renewTokenIfNeeded(boolean force) {
        synchronized (renewalLock) {
            long currentTime = clock.getAsLong();
            if (!force && lastTokenRenewalTime > 0 && (currentTime - lastTokenRenewalTime) < TOKEN_RENEWAL_INTERVAL_MS) {
                return true;
            }
            log(Messages.getString("SubmissionWorker.RenewingToken"));
            LoginResult result = apiClient.renewToken();
            if (result.isSuccess()) {
                lastTokenRenewalTime = currentTime;
                log(Messages.getString("SubmissionWorker.TokenRenewed"));
                return true;
            }
            log(Messages.getString("SubmissionWorker.TokenRenewalFailed", result.getMessage()));
            return false;
        }
    }

    /**
     * The hashes of the items of {@code bookmarks}, as the legacy
     * {@code collectHashInfoFromBookmarks}: the whole case listed by an
     * {@code IPEDSearcher} without scoring, filtered by the bookmarks; the
     * folders and the items without an MD5, SHA-1 or SHA-256 left out.
     */
    private static List<FileHashInfo> collectFromBookmarks(BfacSubmissionJob job, Set<String> bookmarks) {
        List<FileHashInfo> hashInfos = new ArrayList<>();
        if (job.source == null) {
            job.log(Messages.getString("SubmissionWorker.NoIpedSource"));
            job.log(Messages.getString("SubmissionWorker.DemoMode"));
            return hashInfos;
        }
        if (!(job.source instanceof IPEDMultiSource multiSource)) {
            job.log(Messages.getString("SubmissionWorker.NotMultiSource"));
            return hashInfos;
        }
        try {
            IMultiBookmarks multiBookmarks = multiSource.getMultiBookmarks();
            if (multiBookmarks == null) {
                job.log(Messages.getString("SubmissionWorker.NoBookmarks"));
                return hashInfos;
            }
            job.log(Messages.getString("SubmissionWorker.SearchingBookmarks"));
            IPEDSearcher searcher = new IPEDSearcher(multiSource, "*:*"); //$NON-NLS-1$
            searcher.setNoScoring(true);
            MultiSearchResult allResults = searcher.multiSearch();
            IMultiSearchResult filteredResults = multiBookmarks.filterBookmarks(allResults, bookmarks);

            int total = filteredResults.getLength();
            job.log(Messages.getString("SubmissionWorker.FoundItemsInBookmarks", total));
            int processed = 0;
            for (IItemId itemId : filteredResults.getIterator()) {
                if (job.cancelled) {
                    break;
                }
                try {
                    IItem item = multiSource.getItemByItemId(itemId);
                    if (item == null || item.isDir()) {
                        continue;
                    }
                    FileHashInfo hashInfo = extractHashInfo(item);
                    if (hasValidHash(hashInfo)) {
                        hashInfo.setItemId(itemId);
                        hashInfos.add(hashInfo);
                    }
                    processed++;
                    if (processed % 1000 == 0) {
                        job.log(Messages.getString("SubmissionWorker.CollectedItems", processed, total));
                    }
                } catch (Exception e) {
                    // an item that fails is left out, as in the legacy
                    LOGGER.debug("BFAC: could not read item {}", itemId, e);
                }
            }
        } catch (Exception e) {
            job.log(Messages.getString("SubmissionWorker.ErrorCollectingItems", e.getMessage()));
            LOGGER.warn("BFAC: error collecting the items of the bookmarks", e);
        }
        return hashInfos;
    }

    /** The hashes, name, size, path and media type of an item (legacy {@code extractHashInfo}). */
    static FileHashInfo extractHashInfo(IItem item) {
        FileHashInfo hashInfo = new FileHashInfo();
        hashInfo.setFileName(item.getName());
        hashInfo.setFileSize(item.getLength() != null ? item.getLength() : 0);
        hashInfo.setFilePath(item.getPath());
        hashInfo.setMimeType(item.getMediaType() != null ? item.getMediaType().toString() : null);

        Object md5 = item.getExtraAttribute("md5"); //$NON-NLS-1$
        if (md5 != null) {
            hashInfo.setMd5(md5.toString().toLowerCase());
        }
        Object sha1 = item.getExtraAttribute("sha-1"); //$NON-NLS-1$
        if (sha1 != null) {
            hashInfo.setSha1(sha1.toString().toLowerCase());
        } else if (item.getHash() != null && !item.getHash().isEmpty()) {
            // the default hash is usually the first one configured
            hashInfo.setSha1(item.getHash().toLowerCase());
        }
        Object sha256 = item.getExtraAttribute("sha-256"); //$NON-NLS-1$
        if (sha256 != null) {
            hashInfo.setSha256(sha256.toString().toLowerCase());
        }
        Object edonkey = item.getExtraAttribute("edonkey"); //$NON-NLS-1$
        if (edonkey != null) {
            hashInfo.setEd2k(edonkey.toString().toLowerCase());
        }
        return hashInfo;
    }

    /** Whether the item has an MD5, a SHA-1 or a SHA-256 (legacy {@code hasValidHash}). */
    static boolean hasValidHash(FileHashInfo hashInfo) {
        return (hashInfo.getMd5() != null && !hashInfo.getMd5().isEmpty())
                || (hashInfo.getSha1() != null && !hashInfo.getSha1().isEmpty())
                || (hashInfo.getSha256() != null && !hashInfo.getSha256().isEmpty());
    }

    /** The legacy {@code formatBytes}. */
    static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B"; //$NON-NLS-1$
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0); //$NON-NLS-1$
        }
        if (bytes < 1024 * 1024 * 1024) {
            return String.format("%.1f MB", bytes / (1024.0 * 1024)); //$NON-NLS-1$
        }
        return String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024)); //$NON-NLS-1$
    }

    /** A line of the log, for the listener. */
    private void log(String message) {
        listener.log(message == null ? "" : message); //$NON-NLS-1$
    }

    /** Daemon threads for the uploads: an exit with a cancelled upload is not held by them. */
    private static ThreadFactory uploadThreads() {
        return runnable -> {
            Thread thread = new Thread(runnable, "iped-bfac-upload-" + UPLOAD_THREADS.incrementAndGet()); //$NON-NLS-1$
            thread.setDaemon(true);
            return thread;
        };
    }
}
