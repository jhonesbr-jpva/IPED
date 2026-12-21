package iped.rcp.core.session;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.data.IIPEDSource;
import iped.engine.config.Configuration;
import iped.engine.config.ConfigurationManager;
import iped.engine.core.EvidenceStatus;
import iped.engine.data.Bookmarks;
import iped.engine.data.IPEDMultiSource;
import iped.engine.data.IPEDSource;
import iped.engine.preview.PreviewRepositoryManager;
import iped.engine.task.HashTask;
import iped.engine.util.TikaInitializer;
import iped.exception.IPEDException;
import iped.rcp.api.ICaseSessionService;
import iped.rcp.api.UiEventTopics;
import iped.rcp.core.events.IUiEventPublisher;
import iped.utils.IOUtil;

/**
 * Case session lifecycle service (task T008, data-model "CaseSession"):
 * {@code OPENING -> READY -> CLOSING -> CLOSED} over an
 * {@link IPEDMultiSource}, with single and multicase support (FR-001/FR-002)
 * and read-only media detection.
 *
 * <p>
 * Differences from the legacy Swing loader ({@code UICaseDataLoader}) are
 * deliberate:
 * <ul>
 * <li>cases are always opened with {@code askImagePathIfNotFound=false} — a
 * service must never pop the engine's Swing dialog ({@code
 * SelectImagePathWithDialog}). A Sleuthkit image that the engine can neither
 * find nor relocate ({@code fixImagePathsToLocalEnvironment}) fails the
 * constructor, and the open then asks for it through the
 * {@link IMovedDataSourceResolver} (a file only), derives its segments as the
 * legacy {@code askNewImagePath} does, writes the new paths to the
 * {@code sleuth.db} of the case as the legacy UI does and opens the cases
 * again, one missing image at a time ({@link MovedDataSources.ImageQuestions},
 * task T209, decision CI-09 (a) of the user, 2026-12-08). Without a new
 * location (no resolver, the question cancelled, a segment missing, read-only
 * media) the case is refused with a {@link CaseOpenException} for the UI layer
 * to handle; the near-live reloads never ask;</li>
 * <li>the containers of the sources that are not Sleuthkit images (UFDR, AD1,
 * folders...) are checked before the session is READY, where the legacy UI
 * asks on the first load of an item of the source: a missing one is asked for
 * through the {@link IMovedDataSourceResolver} (the SWT question of the
 * application) and its new location recorded in the case as the legacy UI
 * does, so the engine never reaches its Swing dialog; without a new location
 * the case is refused ({@link MovedDataSources}, task T125, divergence
 * DV-109);</li>
 * <li>there is no in-process {@code Manager} handshake: the analysis UI is
 * always a separate process from processing (research R14), so the
 * processing-time branches of the legacy loader do not exist here;</li>
 * <li>one process opens more than one case (multicase, case switch, near-live
 * reload), where the legacy UI opens one per process: the robust image
 * reading of the engine reads the content of every Sleuthkit image item
 * through servers that keep the {@code sleuth.db} of the first case that
 * starts them, so a multicase turns it off, as the legacy {@code App.init}
 * does, and so does a case whose {@code sleuth.db} is not the one of the first
 * case opened with it on; the content of the image items is then read in this
 * process, from the database of their own case, and a native failure of the
 * Sleuthkit there takes the process down, as in a legacy multicase
 * ({@link RobustImageReading}, task T220).</li>
 * </ul>
 *
 * <p>
 * Event broker publication ({@code iped/rcp/case/OPENED|CLOSED}) is wired on
 * top of {@link #addSessionListener(Consumer)} by the e4 integration (task
 * T012); this service stays UI-toolkit free so the headless parity harness
 * (T013/T015) can drive it directly.
 *
 * <p>
 * Near-live mode (task T063, FR-029): a reload replaces the source of the
 * session and keeps the replaced one open until the next reload. A long read
 * that must stay on one source, as an export of the context menus, borrows
 * the source of the session ({@link #borrowSource}, task T196): a source on
 * loan that two reloads replaced closes when its last loan is returned, and
 * the reloads are never held back. Closing the session closes every source,
 * also the ones on loan.
 */
@Component(service = { ICaseSessionService.class, ICaseSessionManager.class })
public class CaseSessionService implements ICaseSessionManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(CaseSessionService.class);

    /**
     * Message prefix of the engine's {@code IPEDSource} constructor when an
     * evidence image can be neither found nor relocated (see
     * {@link #missingImage}). Hard-coded English in the engine.
     */
    static final String ENGINE_IMAGE_NOT_FOUND = "Image not found: ";

    /**
     * Preview database file inside a case module dir; mirrors the private
     * DB_NAME + DB_FILE_EXT of the engine's {@link PreviewRepositoryManager}.
     */
    private static final String PREVIEW_DB_FILE = "previews.mv.db";

    /**
     * Canonical module dirs whose preview database did not exist when their
     * repository was configured (see {@link #configurePreviewRepositories}).
     */
    private final Set<File> previewDbMissingDirs = ConcurrentHashMap.newKeySet();

    private final Object lock = new Object();
    private volatile SessionState state = SessionState.CLOSED;
    private volatile CaseSession session;
    private final List<Consumer<Boolean>> listeners = new CopyOnWriteArrayList<>();

    // near-live mode (T063): reload cycles are serialized by reloadLock; the
    // previous source is retired (kept open) until the NEXT reload, as a
    // grace period for in-flight readers of the old result set
    private final Object reloadLock = new Object();
    private final List<SessionReloadListener> reloadListeners = new CopyOnWriteArrayList<>();
    private volatile CommitMonitor commitMonitor;
    private IPEDMultiSource retiredSource;

    /**
     * The loans of the sources of the session (task T196): how many readers
     * hold each source lent, by identity. Guarded by {@link #lock}.
     */
    private final Map<IPEDMultiSource, Integer> loans = new IdentityHashMap<>();

    /**
     * Sources that two reloads replaced while on loan: each closes when its
     * last loan is returned, or with the session. Guarded by {@link #lock}.
     */
    private final Set<IPEDMultiSource> closeOnReturn = Collections.newSetFromMap(new IdentityHashMap<>());

    /**
     * Optional so the service also runs outside OSGi (parity harness):
     * events degrade to no-ops there (T012).
     */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.STATIC)
    private IUiEventPublisher eventPublisher;

    /**
     * The question about a moved data source container (task T125): the SWT
     * dialog of the application, bound by OSGi DS, dynamic and greedy (a
     * resolver registered later, or with a higher ranking, replaces it
     * without restarting this service). Empty outside OSGi, where the parity
     * harness sets its own, and while no resolver is registered: a moved
     * container then refuses the case.
     */
    private final AtomicReference<IMovedDataSourceResolver> movedDataSourceResolver = new AtomicReference<>();

    /**
     * Binds the question about a moved data source container (OSGi DS; also
     * the seam of the headless parity harness).
     *
     * @param resolver the question asked from now on
     */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY, unbind = "unsetMovedDataSourceResolver")
    public void setMovedDataSourceResolver(IMovedDataSourceResolver resolver) {
        movedDataSourceResolver.set(resolver);
    }

    /**
     * Opens the engine sources of the case folders of a session: by default
     * {@link #openMultiSource}. The seam of the unit tests of the failures the
     * engine throws while it opens a case (tasks T239 and T209).
     */
    interface SourcesOpener {

        /**
         * @param caseDirs the case folders, not empty
         * @return the source over them
         * @throws CaseOpenException a {@link MissingImageException} when the
         *                           engine could neither find nor relocate a
         *                           Sleuthkit image of a case (task T209)
         */
        IPEDMultiSource open(List<File> caseDirs) throws CaseOpenException;
    }

    private final SourcesOpener sourcesOpener;

    /** The service of the application (OSGi DS), which opens the cases with the engine. */
    public CaseSessionService() {
        this.sourcesOpener = this::openMultiSource;
    }

    /**
     * For the tests: a service that opens the sources of the case folders with
     * {@code opener} instead of the engine.
     */
    CaseSessionService(SourcesOpener opener) {
        this.sourcesOpener = opener;
    }

    /**
     * Unbinds {@code resolver} when it is the one bound (OSGi DS binds the
     * replacement of a greedy reference before it unbinds the replaced one).
     *
     * @param resolver the question that goes away
     */
    public void unsetMovedDataSourceResolver(IMovedDataSourceResolver resolver) {
        movedDataSourceResolver.compareAndSet(resolver, null);
    }

    @Override
    public CaseSession open(List<Path> casePaths) throws CaseOpenException {
        requirePaths(casePaths);
        synchronized (lock) {
            if (state != SessionState.CLOSED) {
                throw new IllegalStateException("A case session is already " + state);
            }
            state = SessionState.OPENING;
        }

        IPEDMultiSource source = null;
        boolean ready = false;
        try {
            // the parsers Tika creates below log a missing plugin at the level
            // of the analysis application (T119)
            AnalysisApplication.mark();
            loadIpedRootQuietly();

            List<File> caseDirs = resolveCaseDirs(casePaths);
            LOGGER.info("Opening case session with {} case(s)", caseDirs.size());

            appendCaseLibsToJavaClassPath(caseDirs);

            // Probe the processing status BEFORE loading the index: when the
            // processing finishes while a (possibly empty) commit is being
            // loaded, the session must still start in near-live mode, so the
            // commit monitor's completion check runs the final reload. Probing
            // after the load would read "finished" and freeze the stale
            // snapshot (case opened right after the New Case wizard, FR-011).
            boolean interactive = false;
            for (File caseDir : caseDirs) {
                interactive |= isStillProcessing(caseDir);
            }

            // a Sleuthkit image the engine cannot find is asked for, and the
            // cases opened again with its new paths (task T209)
            source = openSources(caseDirs);
            try {
                // Same post-open validation as the current UI: fail fast if
                // evidence images referenced by the TSK DB are gone.
                source.checkImagePaths();
            } catch (IPEDException e) {
                // the engine's (localized) message names the missing image
                throw new CaseOpenException(CaseOpenException.Reason.EVIDENCE_NOT_FOUND, null,
                        "Evidence image check failed: " + e.getMessage(), e);
            } catch (Exception e) {
                throw new CaseOpenException("Evidence image check failed: " + e.getMessage(), e);
            }
            configurePreviewRepositories(source);
            // the plugin folder is known once the configuration is loaded, and
            // the parsers look for their plugins when Tika creates them (T119)
            EnginePlugins.attachConfiguredFolder();
            // hash flags first: the WhatsApp parser reads them when Tika creates it
            initializeHashTask();
            initializeTika();

            // the containers of the sources that are not Sleuthkit images,
            // checked with the decoders of the engine and of its plugins
            // (attached above): a missing one is asked for and its new
            // location recorded now, before any item of the source loads, so
            // the engine reads it and never reaches its Swing dialog; without
            // a new location the case is refused (task T125, DV-109). Each
            // case of a multicase is checked; the near-live reloads are not.
            MovedDataSources.relocate(source, movedDataSourceResolver.get());

            List<Path> resolvedPaths = new ArrayList<>();
            List<Path> readOnlyPaths = new ArrayList<>();
            for (IPEDSource atomic : source.getAtomicSources()) {
                Path caseDir = atomic.getCaseDir().toPath();
                resolvedPaths.add(caseDir);
                if (!isBookmarkAreaWritable(atomic)) {
                    readOnlyPaths.add(caseDir);
                }
            }
            if (!readOnlyPaths.isEmpty()) {
                LOGGER.warn("Read-only media detected, bookmark writes will be disabled for: {}", readOnlyPaths);
            }
            if (interactive) {
                LOGGER.info("Case still being processed on disk: session opened in interactive (near-live) mode");
            }

            // the first single case opened with the robust image reading on
            // keeps its sleuth.db for the process: a case switch to another
            // one turns the reading off (task T220)
            RobustImageReading.process().opened(caseDirs);

            CaseSession newSession = new CaseSession(resolvedPaths, readOnlyPaths, source, interactive);
            synchronized (lock) {
                session = newSession;
                state = SessionState.READY;
            }
            ready = true;
            LOGGER.info("Case session READY: {}", resolvedPaths);
            notifyListeners(true);
            publish(UiEventTopics.CASE_OPENED, toStrings(resolvedPaths));
            if (interactive) {
                // near-live mode (T063, FR-029): follow index consolidations
                commitMonitor = new CommitMonitor(this, resolvedPaths);
                commitMonitor.start();
            }
            return newSession;

        } catch (RuntimeException | LinkageError e) {
            // Engine constructors throw unchecked ("Index not found",
            // "Image not found", config/IO errors wrapped by IPEDSource). A
            // native library that cannot be loaded or linked throws a
            // LinkageError, as the UnsatisfiedLinkError of the Sleuthkit when
            // the jar of tskJarPath has no library of this system (task T239):
            // a failed open too, as a multicase already reported it (the
            // ExecutionException of the case that threw it)
            throw openFailure(e);
        } finally {
            if (!ready) {
                closeQuietly(source);
                releasePreviewRepositories(source);
                synchronized (lock) {
                    session = null;
                    state = SessionState.CLOSED;
                }
            }
            // the engine temporary folder exists once a case open loaded the
            // engine configuration, also an open that failed after that: the
            // helper that deletes it when the process ends starts now, so any
            // way the process ends deletes it (T156, review of the wave 3
            // integration); once per process
            EngineTempFolder.deleteAfterExit();
        }
    }

    /**
     * Opens the sources of the case folders of {@link #open} (task T209,
     * decision CI-09 (a) of the user, 2026-12-08): when the engine can neither
     * find nor relocate a Sleuthkit image of a case (for a multicase, of the
     * case whose loading failed), the image is asked for through the
     * {@link IMovedDataSourceResolver}, its new paths are written to the
     * {@code sleuth.db} of the case ({@link MovedDataSources.ImageQuestions})
     * and the cases are opened again, one missing image at a time, until they
     * open or one is refused. Runs in the thread that opens the case, without
     * the lock of the session: the resolver shows its dialogs on the UI thread.
     * The near-live reloads call the opener directly and never ask.
     *
     * @throws CaseOpenException the failure of the opener, or the refusal of a
     *                           missing image without a new location
     */
    private IPEDMultiSource openSources(List<File> caseDirs) throws CaseOpenException {
        MovedDataSources.ImageQuestions questions = new MovedDataSources.ImageQuestions();
        while (true) {
            try {
                return sourcesOpener.open(caseDirs);
            } catch (MissingImageException missing) {
                // throws the refusal when the image gets no new location
                questions.relocate(missing, movedDataSourceResolver.get());
                LOGGER.info("Opening {} again with the new paths of its Sleuthkit image", missing.caseDir());
            }
        }
    }

    @Override
    public List<Path> resolveCaseFolders(List<Path> casePaths) throws CaseOpenException {
        requirePaths(casePaths);
        try {
            return resolveCaseDirs(casePaths).stream().map(File::toPath).toList();
        } catch (RuntimeException e) {
            // unchecked file system errors (SecurityException...), wrapped as open() does
            throw new CaseOpenException("Error resolving case folders: " + e.getMessage(), e);
        }
    }

    private static void requirePaths(List<Path> casePaths) throws CaseOpenException {
        if (casePaths == null || casePaths.isEmpty()) {
            throw new CaseOpenException("At least one case path is required");
        }
    }

    @Override
    public void close() {
        IPEDMultiSource source;
        List<Path> closedPaths;
        synchronized (lock) {
            if (state != SessionState.READY) {
                return;
            }
            state = SessionState.CLOSING;
            source = session.getSource();
            closedPaths = session.getCasePaths();
        }
        LOGGER.info("Closing case session");
        stopCommitMonitor();
        try {
            closeQuietly(source);
            synchronized (reloadLock) {
                closeQuietly(retiredSource);
                retiredSource = null;
            }
            // the session ends its readers too: the sources still on loan
            // close now, and their loans return nothing (task T196)
            List<IPEDMultiSource> onLoan;
            synchronized (lock) {
                onLoan = new ArrayList<>(closeOnReturn);
                closeOnReturn.clear();
                loans.clear();
            }
            onLoan.forEach(this::closeQuietly);
        } finally {
            // the retired source covers the same case folders as the current one
            releasePreviewRepositories(source);
            synchronized (lock) {
                session = null;
                state = SessionState.CLOSED;
            }
        }
        notifyListeners(false);
        publish(UiEventTopics.CASE_CLOSED, toStrings(closedPaths));
    }

    @Override
    public CaseSession getSession() {
        return state == SessionState.READY ? session : null;
    }

    @Override
    public SessionState getState() {
        return state;
    }

    @Override
    public boolean isOpen() {
        return state == SessionState.READY;
    }

    @Override
    public List<Path> getCasePaths() {
        CaseSession current = getSession();
        return current != null ? current.getCasePaths() : List.of();
    }

    @Override
    public boolean isInteractive() {
        CaseSession current = getSession();
        return current != null && current.isInteractive();
    }

    @Override
    public Runnable addSessionListener(Consumer<Boolean> openStateListener) {
        listeners.add(openStateListener);
        return () -> listeners.remove(openStateListener);
    }

    @Override
    public Runnable addReloadListener(SessionReloadListener listener) {
        reloadListeners.add(listener);
        return () -> reloadListeners.remove(listener);
    }

    /** Reload cycles run under {@code reloadLock}: {@code action} runs between two of them. */
    @Override
    public void runBetweenReloads(Runnable action) {
        synchronized (reloadLock) {
            action.run();
        }
    }

    /**
     * Lends the source {@code expected} reads now (task T196): the loan is
     * counted under the lock of the source swap, so a source lent is the
     * current one and a reload that replaces it later finds the loan. Cheap:
     * no I/O.
     */
    @Override
    public SourceLoan borrowSource(CaseSession expected) {
        synchronized (lock) {
            if (expected == null || state != SessionState.READY || session != expected) {
                return null;
            }
            IPEDMultiSource source = expected.getSource();
            loans.merge(source, 1, Integer::sum);
            return new SourceLoan(source, () -> giveBack(source));
        }
    }

    /**
     * A loan of {@code source} is returned (task T196): the last one closes
     * the source when two reloads replaced it meanwhile. A loan of a session
     * that was closed since returns nothing: its sources are closed.
     */
    private void giveBack(IPEDMultiSource source) {
        boolean close;
        synchronized (lock) {
            Integer count = loans.get(source);
            if (count == null) {
                return;
            }
            if (count > 1) {
                loans.put(source, count - 1);
                return;
            }
            loans.remove(source);
            close = closeOnReturn.remove(source);
        }
        if (close) {
            LOGGER.info("Near-live reload: the case source replaced while it was on loan is closed now that its last reader ended");
            closeQuietly(source);
        }
    }

    /**
     * Closes {@code retired}, the source a reload replaced one reload ago,
     * unless a long read holds it on loan (task T196): it then closes when
     * its last loan is returned ({@link #giveBack}), or with the session.
     */
    private void retire(IPEDMultiSource retired) {
        if (retired == null) {
            return;
        }
        synchronized (lock) {
            Integer count = loans.get(retired);
            if (count != null) {
                closeOnReturn.add(retired);
                LOGGER.info("Near-live reload: a case source replaced twice stays open for {} reader(s) until they end",
                        count);
                return;
            }
        }
        closeQuietly(retired);
    }

    /**
     * Near-live reload cycle (task T063, FR-029/FR-030): reopens the engine
     * source over the same case folders and swaps it atomically into the open
     * session. The OLD source is not closed immediately — it is retired until
     * the next cycle, so in-flight readers of the previous result set finish
     * undisturbed (reload cadence is the processing commit interval, which is
     * orders of magnitude longer than any UI read).
     *
     * <p>
     * Called by the {@link CommitMonitor}; failures (a {@link CaseOpenException},
     * a {@link RuntimeException} and, since task T254, a {@link LinkageError})
     * keep the previous source active and are retried on the next
     * consolidation. Public only for the monitor and the headless parity
     * harness — not part of the extension API ({@code x-internal} package).
     *
     * @return true when the swap happened
     */
    public boolean reloadSources() {
        synchronized (reloadLock) {
            CaseSession current;
            synchronized (lock) {
                if (state != SessionState.READY) {
                    return false;
                }
                current = session;
            }
            List<File> caseDirs = current.getCasePaths().stream().map(Path::toFile).toList();

            for (SessionReloadListener listener : reloadListeners) {
                try {
                    listener.beforeReload();
                } catch (RuntimeException e) {
                    LOGGER.error("Reload listener failed (beforeReload)", e);
                }
            }

            IPEDMultiSource newSource;
            try {
                long start = System.currentTimeMillis();
                newSource = sourcesOpener.open(caseDirs);
                configurePreviewRepositories(newSource);
                LOGGER.info("Near-live reload: source reopened in {}ms", System.currentTimeMillis() - start);
            } catch (CaseOpenException | RuntimeException | LinkageError e) {
                // index/storages mid-move or mid-commit: normal transient
                // state during processing, retry on the next consolidation. A
                // native library that cannot be loaded or linked fails the
                // reopen the same way (task T254), as it fails the open since
                // task T239: the UnsatisfiedLinkError of the Sleuthkit, for
                // one, when the first sleuth.db of the process only shows up
                // in a reload and the jar of tskJarPath has no library of this
                // system; before, it ended the thread of the commit monitor
                LOGGER.warn("Near-live reload failed, keeping the previous source: {}", e.toString());
                return false;
            }

            IPEDMultiSource oldSource;
            synchronized (lock) {
                if (state != SessionState.READY || session != current) {
                    closeQuietly(newSource);
                    return false;
                }
                oldSource = current.getSource();
                current.swapSource(newSource);
            }
            // a case opened while its processing had not created its
            // sleuth.db yet gets one later: keep it now, as on the open, so a
            // switch to another case turns the robust image reading off (T220)
            RobustImageReading.process().opened(caseDirs);

            for (SessionReloadListener listener : reloadListeners) {
                try {
                    listener.afterReload();
                } catch (RuntimeException e) {
                    LOGGER.error("Reload listener failed (afterReload)", e);
                }
            }
            publish(UiEventTopics.CASE_RELOADED, toStrings(current.getCasePaths()));

            // grace-period retirement: close the source retired by the
            // PREVIOUS cycle, unless a long read holds it on loan (T196), and
            // keep the one just replaced until the next one
            retire(retiredSource);
            retiredSource = oldSource;
            return true;
        }
    }

    private void stopCommitMonitor() {
        CommitMonitor monitor = commitMonitor;
        if (monitor != null) {
            commitMonitor = null;
            monitor.stop();
        }
    }

    private void notifyListeners(boolean open) {
        for (Consumer<Boolean> listener : listeners) {
            try {
                listener.accept(open);
            } catch (RuntimeException e) {
                LOGGER.error("Session listener failed", e);
            }
        }
    }

    private void publish(String topic, Object data) {
        IUiEventPublisher publisher = eventPublisher;
        if (publisher != null) {
            publisher.post(topic, data);
        }
    }

    private static List<String> toStrings(List<Path> paths) {
        return paths.stream().map(Path::toString).toList();
    }

    /**
     * Expands the input paths into concrete case folders (see
     * {@link ICaseSessionManager#open(List)} for the accepted shapes). Shared
     * by {@link #open} and {@link #resolveCaseFolders}, so the probe the UI
     * runs before closing the open case fails exactly as the open would.
     * Discovery of folder trees and txt lists mirrors the private logic of
     * {@link IPEDMultiSource}'s File constructor, which cannot be reused
     * because it would reopen the engine's Swing repath dialog. A path that
     * does not exist fails as {@link CaseOpenException.Reason#PATH_NOT_FOUND}
     * alone, among several or listed in a case list (task T197), and so does a
     * line of a case list that is not even a valid path here (task T230).
     */
    private List<File> resolveCaseDirs(List<Path> casePaths) throws CaseOpenException {
        List<File> caseDirs = new ArrayList<>();
        if (casePaths.size() == 1) {
            File file = casePaths.get(0).toFile().getAbsoluteFile();
            if (!file.exists()) {
                throw new CaseOpenException(CaseOpenException.Reason.PATH_NOT_FOUND, file.toPath(),
                        "Case path not found: " + file);
            }
            if (IPEDSource.checkIfIsCaseFolder(file)) {
                caseDirs.add(file);
            } else if (file.isDirectory()) {
                searchCasesInFolder(file, caseDirs);
                if (caseDirs.isEmpty()) {
                    throw new NotACaseException(file.toPath(), "No case folders found under: " + file);
                }
            } else {
                caseDirs.addAll(loadCasesFromTxtFile(file));
            }
        } else {
            for (Path path : casePaths) {
                caseDirs.add(namedCaseFolder(path.toFile().getAbsoluteFile()));
            }
        }
        return caseDirs;
    }

    /**
     * One of several case paths, or a line of a case list: it must be a case
     * folder itself, as in {@link IPEDMultiSource}, in the order given (task
     * T197, inventory CI-06). A path that does not exist is
     * {@link CaseOpenException.Reason#PATH_NOT_FOUND}, like a single case path
     * that is not there ("this case is not available", naming it); a folder
     * that exists and is not a case folder is
     * {@link CaseOpenException.Reason#INVALID_CASE_FOLDER}, and a file that
     * exists, as a case list next to another case, is
     * {@link CaseOpenException.Reason#INVALID_CASE_FILE}, whose text does not
     * call it a folder (task T230). The legacy UI refuses them all alike, with
     * "Invalid case path" and the stack trace.
     *
     * @param file the path, absolute and valid on this system
     * @return {@code file}, a case folder
     */
    private static File namedCaseFolder(File file) throws CaseOpenException {
        if (!file.exists()) {
            throw new CaseOpenException(CaseOpenException.Reason.PATH_NOT_FOUND, file.toPath(),
                    "Case path not found: " + file);
        }
        if (!file.isDirectory()) {
            throw new CaseOpenException(CaseOpenException.Reason.INVALID_CASE_FILE, file.toPath(),
                    "Invalid case path, not a folder: " + file);
        }
        if (!IPEDSource.checkIfIsCaseFolder(file)) {
            throw new CaseOpenException(CaseOpenException.Reason.INVALID_CASE_FOLDER, file.toPath(),
                    "Invalid case path: " + file);
        }
        return file;
    }

    /**
     * A line of a case list as an absolute path. A line that is not even a
     * valid path on this system (a reserved character such as {@code ?} on
     * Windows, a NUL character) names a case that cannot exist: it fails as
     * {@link CaseOpenException.Reason#PATH_NOT_FOUND} named as written, as a
     * case path given at startup that is not a valid path (task T230; T177).
     * Before, it failed without a path, and the UI showed the generic failure
     * text without naming the line.
     *
     * @param line the line, trimmed
     * @return the path it names, absolute
     */
    private static File listedCase(String line) throws CaseOpenException {
        File file = new File(line).getAbsoluteFile();
        try {
            file.toPath();
        } catch (InvalidPathException e) {
            throw CaseOpenException.invalidPath(line, "Invalid case path in the case list: " + line, e);
        }
        return file;
    }

    private void searchCasesInFolder(File folder, List<File> result) {
        File[] subFiles = folder.listFiles();
        if (subFiles == null) {
            return;
        }
        for (File file : subFiles) {
            if (file.isDirectory()) {
                if (IPEDSource.checkIfIsCaseFolder(file)) {
                    result.add(file);
                } else {
                    searchCasesInFolder(file, result);
                }
            }
        }
    }

    private List<File> loadCasesFromTxtFile(File file) throws CaseOpenException {
        List<File> caseDirs = new ArrayList<>();
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            // strip UTF-8 BOM, as the current UI accepts files saved with one
            if (bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF) {
                bytes[0] = bytes[1] = bytes[2] = ' ';
            }
            for (String line : new String(bytes, StandardCharsets.UTF_8).split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                caseDirs.add(namedCaseFolder(listedCase(line)));
            }
        } catch (IOException e) {
            throw new CaseOpenException(CaseOpenException.Reason.UNREADABLE_CASE_LIST, file.toPath(),
                    "Error reading multicase list: " + file, e);
        }
        if (caseDirs.isEmpty()) {
            throw new NotACaseException(file.toPath(), "No case folders listed in: " + file);
        }
        return caseDirs;
    }

    /**
     * Opens the atomic sources (in parallel for multicase, like the engine
     * does) and wraps them in a single {@link IPEDMultiSource}. Before the
     * cases open, the rule of {@link RobustImageReading} turns the robust image
     * reading of the engine off for a multicase, and for a case whose
     * {@code sleuth.db} is not the one kept for the process (task T220), and,
     * outside Windows, the native library of the Sleuthkit of the jar of
     * {@code tskJarPath} joins the class space of the datamodel
     * ({@link SleuthkitNativeLibrary}, task T239). A Sleuthkit image the engine
     * can neither find nor relocate fails as a {@link MissingImageException}
     * naming the case ({@link #openCase}, task T209); a multicase that fails
     * waits for its other cases and closes the ones that opened, so the open
     * that asks for the image and opens the cases again leaves none open
     * behind.
     */
    private IPEDMultiSource openMultiSource(List<File> caseDirs) throws CaseOpenException {
        if (caseDirs.size() == 1) {
            if (!SleuthkitNativeLibrary.isWindows(System.getProperty("os.name", ""))) { //$NON-NLS-1$ //$NON-NLS-2$
                // the configuration names the jar of tskJarPath, whose native
                // library must be in the class space of the datamodel before
                // the case opens its sleuth.db (task T239); on Windows the case
                // loads the configuration itself, as before
                loadConfigurationBeforeOpen(caseDirs.get(0));
                SleuthkitNativeLibrary.prepareConfigured();
            }
            RobustImageReading.process().beforeCase(caseDirs.get(0));
            return new IPEDMultiSource(openCase(caseDirs.get(0)));
        }
        loadConfigurationBeforeOpen(caseDirs.get(0));
        // before the cases open their sleuth.db in parallel (task T239; nothing on Windows)
        SleuthkitNativeLibrary.prepareConfigured();
        // after the load, as the legacy App.init does (task T220)
        RobustImageReading.process().beforeMulticase(caseDirs);
        List<IIPEDSource> sources = new ArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors());
        try {
            List<Future<IPEDSource>> futures = new ArrayList<>();
            for (File caseDir : caseDirs) {
                futures.add(executor.submit(() -> {
                    LOGGER.info("Loading {}", caseDir.getAbsolutePath());
                    return openCase(caseDir);
                }));
            }
            // every case ends before the open goes on or fails: a case that
            // opened after another one failed would otherwise stay open (its
            // index readers), once more at each question of task T209; the
            // failure reported is the one of the first case in the list
            Throwable failure = null;
            for (Future<IPEDSource> future : futures) {
                try {
                    sources.add(future.get());
                } catch (ExecutionException e) {
                    if (failure == null) {
                        failure = e.getCause() != null ? e.getCause() : e;
                    }
                }
            }
            if (failure != null) {
                closeAllQuietly(sources);
                throw failure instanceof CaseOpenException open ? open : openFailure(failure);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            closeAllQuietly(sources);
            throw new CaseOpenException("Case opening interrupted", e);
        } finally {
            executor.shutdownNow();
        }
        return new IPEDMultiSource(sources);
    }

    /**
     * Opens one case on the engine, without its Swing dialog
     * ({@code askImagePathIfNotFound=false}). The failure of a Sleuthkit image
     * that the engine can neither find nor relocate is a
     * {@link MissingImageException} that names the case (task T209); any other
     * failure is thrown as the engine threw it.
     *
     * @param caseDir the case folder
     * @return the case opened
     */
    private static IPEDSource openCase(File caseDir) throws MissingImageException {
        try {
            return new IPEDSource(caseDir, null, false);
        } catch (RuntimeException e) {
            if (missingImage(e) != null) {
                throw new MissingImageException(caseDir, e);
            }
            throw e;
        }
    }

    /**
     * Loads the process-wide engine configuration, which also loads the
     * native libraries sleuthkit needs on Windows, from the first case of a
     * multicase before its cases are opened in parallel (task T158, FR-002),
     * and, outside Windows, from a single case before it opens (task T239).
     * The constructor of each {@code IPEDSource} loads it from its own case,
     * but the engine marks it loaded as soon as the first load starts: the
     * other cases skip the load and reach sleuthkit before its libraries are
     * loaded, so a multicase opened first in the process (the product started
     * with {@code -multicases}) failed with an {@code UnsatisfiedLinkError}.
     * The current UI ({@code AppMain}) and the Web API ({@code Sources}) also
     * load the configuration before opening the cases. Outside Windows the
     * configuration names the jar of {@code tskJarPath}, whose native library
     * of the Sleuthkit {@link SleuthkitNativeLibrary} then adds to the class
     * space of the datamodel, before any case opens its {@code sleuth.db}.
     * No-op once a case was opened in the process: the configuration is
     * loaded once per process.
     */
    private static void loadConfigurationBeforeOpen(File firstCaseDir) throws CaseOpenException {
        try {
            Configuration.getInstance()
                    .loadConfigurables(new File(firstCaseDir, IPEDSource.MODULE_DIR).getAbsolutePath(), true);
        } catch (IOException | RuntimeException e) {
            throw openFailure(e);
        }
    }

    /**
     * Wraps a failure of the engine while it loads a case. The image of an
     * evidence that is gone (moved, or on a drive or share that is offline)
     * becomes {@link CaseOpenException.Reason#EVIDENCE_NOT_FOUND} with that
     * image as the path, so the UI explains it in the user's language (since
     * task T209 the opener throws it as a {@link MissingImageException}, the
     * same failure with the case it is about, and the open asks for the image
     * first); any other failure is {@link CaseOpenException.Reason#LOAD_FAILED}.
     * Package-visible for the tests.
     *
     * @param failure what the engine threw (for a multicase, the failure of
     *                one of its cases)
     */
    static CaseOpenException openFailure(Throwable failure) {
        String message = "Error opening case: " + failure.getMessage();
        Path image = missingImage(failure);
        if (image != null) {
            return new CaseOpenException(CaseOpenException.Reason.EVIDENCE_NOT_FOUND, image, message, failure);
        }
        return new CaseOpenException(message, failure);
    }

    /**
     * The image named by the failure of the {@code IPEDSource} constructor
     * when it can neither find an evidence image of the case's Sleuthkit
     * database nor relocate it ({@code fixImagePathsToLocalEnvironment}: the
     * relative path on a Windows share, the drive letter of the case, the tail
     * of the recorded path under each folder above the {@code sleuth.db}):
     * with {@code askImagePathIfNotFound=false} it throws a plain
     * {@link RuntimeException} whose message is {@value #ENGINE_IMAGE_NOT_FOUND}
     * followed by the first path of the image, in English whatever the locale,
     * where the legacy UI asks through the Swing {@code SelectImagePathWithDialog}.
     * This is the usual failure of an evidence drive that is unplugged or of an
     * image that was moved; the open then asks for the image through the
     * {@link IMovedDataSourceResolver} (task T209, {@link MovedDataSources.ImageQuestions}).
     * The localized {@code checkImagePaths} check after a successful load only
     * sees the images the constructor did not fail on.
     *
     * @return the missing image, or {@code null} for any other failure
     */
    static Path missingImage(Throwable failure) {
        if (failure == null || failure.getClass() != RuntimeException.class) {
            return null;
        }
        String message = failure.getMessage();
        if (message == null || !message.startsWith(ENGINE_IMAGE_NOT_FOUND)) {
            return null;
        }
        String image = message.substring(ENGINE_IMAGE_NOT_FOUND.length()).strip();
        try {
            return image.isEmpty() ? null : Path.of(image);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * Configures preview repositories in read-only mode, as the standalone
     * analysis UI does. Failures are not fatal: previews degrade, the case
     * still opens (parity with the current UI behavior).
     *
     * <p>
     * Since sepinf-inc/IPED#3071 the engine serves a read-only repository
     * whose database does not exist as an empty one, and keeps that empty
     * repository for the whole process. A case opened while it is still being
     * processed (near-live mode) gets its database later, so module dirs
     * without a database are tracked here; once the database shows up (next
     * reload cycle or reopen), the repository is closed and configured again,
     * so the next lookup opens the database. Closing drops an empty repository
     * (it has no data source), is a no-op when no lookup happened in the
     * meantime, and otherwise only costs reopening the pool: the items visible
     * before the database appeared have no preview in it.
     */
    private void configurePreviewRepositories(IPEDMultiSource source) {
        for (IPEDSource atomic : source.getAtomicSources()) {
            File moduleDir = atomic.getModuleDir();
            File key = canonicalFile(moduleDir);
            boolean databaseExists = new File(moduleDir, PREVIEW_DB_FILE).exists();
            try {
                if (databaseExists && previewDbMissingDirs.remove(key)) {
                    LOGGER.info("Preview database created after the case was opened, reopening its repository: {}",
                            moduleDir);
                    PreviewRepositoryManager.close(moduleDir);
                }
                PreviewRepositoryManager.configureReadOnly(moduleDir);
            } catch (IOException e) {
                LOGGER.error("Error configuring preview repository for {}", atomic.getCaseDir(), e);
            } catch (IllegalStateException e) {
                // the manager is process-global: an already configured
                // repository (reload cycles, test harness) is legitimate
                LOGGER.debug("Preview repository already configured for {}", atomic.getCaseDir());
            }
            if (!databaseExists) {
                previewDbMissingDirs.add(key);
            }
        }
    }

    /**
     * Closes the preview repositories of the given source's cases. The engine
     * manager is process-global and keeps every repository until it is closed:
     * without this, reopening a case in the same process (File &gt; Open Case)
     * would reuse the previous session's repository, including an empty one
     * cached while the database did not exist, and the read-only H2 pool would
     * keep the database file open after the case was closed.
     */
    private void releasePreviewRepositories(IPEDMultiSource source) {
        if (source == null) {
            return;
        }
        for (IPEDSource atomic : source.getAtomicSources()) {
            File moduleDir = atomic.getModuleDir();
            try {
                PreviewRepositoryManager.close(moduleDir);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Error closing preview repository for {}", atomic.getCaseDir(), e);
            }
            previewDbMissingDirs.remove(canonicalFile(moduleDir));
        }
    }

    private static File canonicalFile(File file) {
        try {
            return file.getCanonicalFile();
        } catch (IOException e) {
            return file.getAbsoluteFile();
        }
    }

    /**
     * Initializes a {@link HashTask} over the case configuration, as the legacy
     * {@code App.init} does since sepinf-inc/IPED#2941. Its only effect here is
     * to record in system properties that hashing and SHA-256 are enabled, which
     * the WhatsApp parser checks once per process when its supported types are
     * first asked for (while {@link #initializeTika()} creates the Tika
     * configuration). Without it the parser logs the "HashTask is disabled" and
     * "SHA-256 is disabled" errors as soon as Tika creates it. The properties are
     * only ever set, never cleared, as in the legacy UI. A failure is not fatal.
     */
    private void initializeHashTask() {
        try {
            new HashTask().init(ConfigurationManager.get());
        } catch (Exception e) {
            LOGGER.warn("Error initializing the hash configuration; on-the-fly chat parsing may log errors", e);
        }
    }

    /**
     * Sets up the process-global Tika state after the case configurables were
     * loaded by the {@link IPEDSource} constructor, as the legacy
     * {@code UICaseDataLoader} does: custom signatures, parsing options and the
     * shared {@code TikaConfig} of {@code TikaManager}. Since sepinf-inc/IPED#2550
     * the parsers ({@code StandardParser}), the viewers and the media type lookups
     * ({@code MediaTypes}) throw {@link IllegalStateException} until it is done.
     * It runs once per process (later calls are no-ops). A failure is not fatal:
     * the case still opens, only parsing-based features (text, previews) degrade.
     */
    private void initializeTika() {
        try {
            TikaInitializer.init(ConfigurationManager.get());
        } catch (RuntimeException e) {
            LOGGER.error("Error initializing Tika (custom signatures, parsing options); "
                    + "text extraction and previews may not work", e);
        }
    }

    /**
     * Detects read-only media with the same probe the engine uses when
     * deciding where to save bookmarks ({@code BitmapBookmarks.saveState}):
     * the case is writable when the bookmarks state file accepts appends, or
     * does not exist yet but the module dir accepts new files.
     */
    private boolean isBookmarkAreaWritable(IPEDSource atomic) {
        File stateFile = new File(atomic.getModuleDir(), Bookmarks.STATEFILENAME);
        return IOUtil.canWrite(stateFile) || (!stateFile.exists() && IOUtil.canCreateFile(atomic.getModuleDir()));
    }

    /**
     * On-disk heuristic for "case still being processed" (data-model
     * {@code CaseSession.interactive}): the processing status file exists and
     * still lists unfinished evidences. A crashed/failed processing looks the
     * same from disk; the commit monitor (T063) tolerates that — it simply
     * sees no new index generations. To be refined with the T062 spike.
     */
    private boolean isStillProcessing(File caseDir) {
        try {
            List<String> unfinished = new EvidenceStatus(caseDir).getFailedEvidences();
            return unfinished != null && !unfinished.isEmpty();
        } catch (RuntimeException e) {
            LOGGER.warn("Could not read processing status of {}", caseDir, e);
            return false;
        }
    }

    /**
     * Makes Java packages importable from the case's Python scripts when
     * running under OSGi. The engine's jep {@code ClassEnquirer}
     * ({@code JEPClassFinder}) discovers Java packages by scanning the
     * {@code java.class.path} property, which under the equinox launcher
     * contains only the launcher jar — so {@code from iped.engine... import}
     * in script tasks raised {@code ModuleNotFoundError}. The self-contained
     * case ships the engine jars in {@code <case>/iped/lib}; appending them
     * to the property lets the enquirer enumerate the packages. This is
     * name enumeration only: classes still load through the engine wrapper
     * bundle (jep resolves them via the caller's class loader).
     *
     * <p>
     * Must run before the first Python interpreter starts (the enquirer is a
     * lazy singleton, initialized during {@code loadConfigurables} of the
     * first case opened).
     */
    private void appendCaseLibsToJavaClassPath(List<File> caseDirs) {
        String pathSeparator = System.getProperty("path.separator");
        StringBuilder classPath = new StringBuilder(System.getProperty("java.class.path", ""));
        int appended = 0;
        for (File caseDir : caseDirs) {
            File[] jars = new File(caseDir, IPEDSource.MODULE_DIR + File.separator + "lib")
                    .listFiles((dir, name) -> name.toLowerCase().endsWith(".jar"));
            if (jars == null) {
                continue;
            }
            for (File jar : jars) {
                String path = jar.getAbsolutePath();
                if (classPath.indexOf(path) < 0) {
                    classPath.append(pathSeparator).append(path);
                    appended++;
                }
            }
        }
        if (appended > 0) {
            System.setProperty("java.class.path", classPath.toString());
            LOGGER.info("Appended {} case lib jars to java.class.path for the Python class enquirer", appended);
        }
    }

    private void loadIpedRootQuietly() {
        try {
            // resolves the IPED install root used for external tool paths;
            // missing/unreadable is fine outside a full install
            Configuration.getInstance().loadIpedRoot();
        } catch (IOException e) {
            LOGGER.warn("Could not load iped root location", e);
        }
    }

    private void closeQuietly(IPEDMultiSource source) {
        if (source == null) {
            return;
        }
        try {
            source.close();
        } catch (RuntimeException e) {
            LOGGER.error("Error closing case source", e);
        }
    }

    private void closeAllQuietly(List<IIPEDSource> sources) {
        for (IIPEDSource source : sources) {
            try {
                source.close();
            } catch (RuntimeException e) {
                LOGGER.error("Error closing case source", e);
            }
        }
    }
}
