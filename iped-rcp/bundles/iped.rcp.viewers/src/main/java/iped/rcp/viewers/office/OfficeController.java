package iped.rcp.viewers.office;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The office of one Office viewer (task T095, step 2/4; decision DS-02 (a) of
 * the user, 2026-12-08): the runtime of task T095 (1/4), the frame embedded in
 * the composite of the viewer and the documents loaded in it, ported from the
 * process side of the legacy {@code LibreOfficeViewer}
 * ({@code LibreOfficeViewer.java:161-492}). No widget: the viewer hands it the
 * native window of its composite and gets its news through a {@link Listener}.
 *
 * <p>
 * <b>Threads</b>: every UNO call runs on the worker thread of the controller
 * ({@value #WORKER_NAME}), one at a time, in the order of the requests, never
 * on the UI thread (on Windows the window of the office sends synchronous
 * messages to the UI thread, research R15.9). The UI thread only queues
 * requests: {@link #load}, {@link #clear}, {@link #snapshot}. The legacy viewer
 * ran each load on a thread of its own; here a request superseded by a newer
 * one before it runs is skipped.
 *
 * <p>
 * <b>Restarts</b> (inventory VW-34), as the legacy viewer, by the process tree
 * the UI launched, never by name (divergence DV-84):
 * <ul>
 * <li>a UI thread held while a document is shown — the watchdog,
 * {@link OfficeWatchdog}, legacy {@code monitorEventThreadBlocking},
 * {@code :425-459} — kills the office ({@link #freezeDetected}), which frees a
 * UI thread blocked by its window, and restarts it;</li>
 * <li>an office that ends by itself (the {@code disposing} of the UNO bridge,
 * the legacy {@code DisposedException}) is restarted;</li>
 * <li>a load still running {@value OfficeWatchdog#PERIOD_MILLIS} ms after a
 * newer document was asked kills the office, and the newer document is loaded
 * by a new one ({@link #rescueStuckLoad}; the legacy viewer restarted the
 * office as soon as a load came while another one ran, {@code :333-341}).</li>
 * </ul>
 * Every restart shows the legacy message {@code LibreOfficeViewer.RestartingViewer}
 * ({@link Listener#restarting}), and the document asked last is loaded again
 * once: the legacy {@code numTries}, set back to zero by every document the
 * user asks ({@code reloadLastFile}, {@code :319-326}).
 *
 * <p>
 * <b>Copies</b>: the viewer loads copies ({@link OfficeCopies}); the
 * controller deletes a copy when another document or the blank one replaced it
 * in the frame, and every copy left at {@link #close()}.
 */
final class OfficeController {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeController.class);

    /** The name of the worker thread. */
    static final String WORKER_NAME = "iped-office-worker"; //$NON-NLS-1$

    /** How long the start of the office may take. */
    static final long START_TIMEOUT_MILLIS = OfficeRuntime.DEFAULT_START_TIMEOUT_MILLIS;

    /**
     * After a start of the office failed, how long the requests show the
     * notice without starting it again: a start that fails takes up to
     * {@link #START_TIMEOUT_MILLIS}, and each document asked would wait as long.
     */
    static final long START_RETRY_MILLIS = 120_000;

    /** What the controller tells its viewer, on the worker thread (the viewer moves it to the UI thread). */
    interface Listener {

        /** The office restarts: the legacy message {@code LibreOfficeViewer.RestartingViewer}. */
        void restarting();

        /** The office could not be started: the notice of a missing office. */
        void unavailable();

        /** The office is ready again after a restart, with or without the document reloaded. */
        void ready();

        /** A document was loaded in the frame. */
        void loaded(OfficeLoad load);

        /** A document could not be loaded: the frame shows the blank document. */
        void loadFailed(OfficeDocument document);
    }

    private static final AtomicInteger WORKERS = new AtomicInteger();

    private final OfficeInstallation installation;
    private final Supplier<Path> folder;
    private final Listener listener;
    private final ExecutorService worker;

    /** Every request of the UI moves it; a load of an older generation is skipped. */
    private final AtomicLong generation = new AtomicLong();
    /** The legacy {@code numTries}: zero after each document the user asks, one after the reload. */
    private final AtomicInteger tries = new AtomicInteger();
    private final AtomicInteger restarts = new AtomicInteger();
    private final AtomicInteger reloads = new AtomicInteger();
    private final AtomicInteger loads = new AtomicInteger();
    private final AtomicInteger deaths = new AtomicInteger();
    private final List<Long> startMillis = new CopyOnWriteArrayList<>();
    /** The copies not deleted yet. */
    private final Set<Path> copies = ConcurrentHashMap.newKeySet();

    private volatile boolean closed;
    private volatile OfficeRuntime runtime;
    /** The legacy {@code lastFile}: the document asked last, {@code null} after a clear. */
    private volatile OfficeDocument requested;
    private volatile long requestedWindow;
    /** {@code System.nanoTime()} at the start of the load that runs, 0 when none runs. */
    private volatile long loadingSince;
    private volatile long loadingGeneration;
    private volatile OfficeLoad lastLoad;
    private volatile long frameWindow;
    /** {@code System.nanoTime()} of the last start that failed, 0 after a start that worked. */
    private volatile long startFailedAt;
    /**
     * An image of the window was taken from this office: it is replaced before
     * the next document ({@link #snapshot()}).
     */
    private volatile boolean snapshotTaken;

    // worker thread only
    private OfficeFrame frame;
    private long frameParent;
    private OfficeDocument shown;

    /**
     * @param installation the office
     * @param folder       the session folder, where the folder of each runtime
     *                     is created (read at each start)
     * @param listener     the viewer
     */
    OfficeController(OfficeInstallation installation, Supplier<Path> folder, Listener listener) {
        this.installation = installation;
        this.folder = folder;
        this.listener = listener;
        int number = WORKERS.incrementAndGet();
        this.worker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, WORKER_NAME + "-" + number); //$NON-NLS-1$
            thread.setDaemon(true);
            return thread;
        });
    }

    // ------------------------------------------------------------------
    // requests of the UI thread

    /**
     * Starts the office now, as the legacy viewer started it when it was
     * registered ({@code ViewerController.java:119-141}).
     */
    void start() {
        submit(() -> {
            if (!closed && runtime == null) {
                startRuntime();
            }
        });
    }

    /**
     * Loads {@code document} read-only in a frame embedded in the native window
     * {@code parentWindow} (built again when the window changed). The copy
     * belongs to the controller from now on.
     */
    void load(OfficeDocument document, long parentWindow) {
        if (closed) {
            OfficeCopies.delete(document.file());
            return;
        }
        // asked before it is a copy of the controller: the sweep of the worker keeps the copy asked last
        requested = document;
        requestedWindow = parentWindow;
        tries.set(0);
        copies.add(document.file());
        long requestGeneration = generation.incrementAndGet();
        submit(() -> doLoad(requestGeneration, document, parentWindow));
    }

    /** Replaces the document of the frame by the blank one (legacy {@code loadFile(null)}). */
    void clear() {
        if (closed) {
            return;
        }
        long requestGeneration = generation.incrementAndGet();
        requested = null;
        tries.set(0);
        submit(() -> doBlank(requestGeneration));
    }

    /**
     * An image of the shown document (BMP bytes), or {@code null}; taken on the
     * worker thread. The image of the window of LibreOffice 6.1.5
     * ({@code XDevice.createBitmap}) leaves the office to end by itself at the
     * next load, also with the sequence of the legacy viewer (spike S3, step
     * 2/4, research R15.11): the office of a snapshot is restarted before the
     * next document ({@link #restartAfterSnapshot}), with the legacy message,
     * so the next load does not fail into the restart of a dead office.
     */
    Future<byte[]> snapshot() {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        try {
            return worker.submit(() -> {
                if (frame == null || shown == null) {
                    return null;
                }
                byte[] image = frame.snapshot();
                snapshotTaken = true;
                return image;
            });
        } catch (RejectedExecutionException e) {
            return CompletableFuture.completedFuture(null);
        }
    }

    /**
     * Moves to the next or previous hit of the query terms. The highlight and
     * its hits come in step 3/4 of task T095 ({@code LibreOfficeViewer.java:636-919}):
     * no hit yet.
     */
    void nextHit(boolean forward) {
        LOGGER.debug("No hit to move to in the Office viewer yet (forward: {})", forward); //$NON-NLS-1$
    }

    /**
     * Stops the office with its process tree, the worker and the watchdog
     * requests, and deletes the copies. Idempotent; may run on the UI thread
     * (no UNO call).
     */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        OfficeRuntime current = runtime;
        if (current != null) {
            current.close();
        }
        worker.shutdownNow();
        deleteCopies();
    }

    // ------------------------------------------------------------------
    // requests of the watchdog thread

    /** Whether a document is shown or asked: the watchdog acts only then (legacy {@code lastFile != null}). */
    boolean hasDocument() {
        return !closed && requested != null;
    }

    /**
     * The UI thread is held while a document is shown (legacy
     * {@code monitorEventThreadBlocking}): the office is killed now, from the
     * watchdog thread — which frees a UI thread blocked by a synchronous
     * message to its window — and restarted on the worker, with the document
     * reloaded once.
     */
    void freezeDetected() {
        OfficeRuntime current = runtime;
        if (closed || current == null) {
            return;
        }
        LOGGER.info("UI freeze detected while an Office document is shown: the office is restarted"); //$NON-NLS-1$
        current.close();
        submit(() -> doRestart(current, true));
    }

    /**
     * Kills the office when a load has run for {@code graceNanos} while a newer
     * request waits behind it; the newer request starts a new office.
     */
    void rescueStuckLoad(long graceNanos) {
        long since = loadingSince;
        OfficeRuntime current = runtime;
        if (closed || current == null || since == 0 || System.nanoTime() - since < graceNanos
                || loadingGeneration == generation.get()) {
            return;
        }
        LOGGER.info("The office has been loading a document for {} s while a newer one waits: the office is restarted", //$NON-NLS-1$
                TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - since));
        current.close();
    }

    // ------------------------------------------------------------------
    // the worker thread

    private void doLoad(long requestGeneration, OfficeDocument document, long parentWindow) {
        if (closed) {
            return;
        }
        if (requestGeneration != generation.get()) {
            return; // a newer document or a clear came: this one is never loaded (the sweep deletes it)
        }
        OfficeRuntime current = runtime;
        if (document == shown && frame != null && current != null && current.isAlive()) {
            return; // already shown: loaded again by a restart
        }
        restartAfterSnapshot(true);
        if (!ensureRuntime()) {
            listener.unavailable();
            return;
        }
        long started = System.nanoTime();
        loadingGeneration = requestGeneration;
        loadingSince = started;
        boolean reload = tries.get() > 0;
        try {
            ensureFrame(parentWindow);
            OfficeDocumentState state = frame.loadReadOnly(document.file().toUri(), document.filterName(),
                    document.filterOptions());
            OfficeLayoutState layout = frame.adjustLayout();
            boolean slideShow = OfficeTypes.isPresentation(document.contentType()) && frame.isSlideShowRunning();
            replaceShown(document);
            OfficeLoad load = new OfficeLoad(document, state, layout, slideShow,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), reload, loads.incrementAndGet());
            lastLoad = load;
            LOGGER.debug("Office document {} loaded in {} ms: {}", document.name(), load.millis(), state); //$NON-NLS-1$
            listener.loaded(load);
        } catch (IOException | RuntimeException e) {
            OfficeRuntime after = runtime;
            if (closed) {
                return;
            }
            if (after == null || !after.isAlive()) {
                // killed by the watchdog or by the rescue of a stuck load, or ended by itself:
                // the restart is in the queue, or the next request starts the office again
                LOGGER.info("The office stopped while it loaded {}: {}", document.name(), e.toString()); //$NON-NLS-1$
            } else {
                LOGGER.info("The office could not load {}: {}", document.name(), e.toString()); //$NON-NLS-1$
                blankFrame();
                replaceShown(null);
                listener.loadFailed(document);
            }
        } finally {
            loadingSince = 0;
        }
    }

    private void doBlank(long requestGeneration) {
        if (closed || requestGeneration != generation.get()) {
            return;
        }
        if (restartAfterSnapshot(false)) {
            return; // a new office has no document to blank
        }
        blankFrame();
        replaceShown(null);
    }

    /**
     * Replaces the office an image was taken from (see {@link #snapshot()}):
     * kills it and starts a new one, with the legacy restart message when a
     * document will show.
     *
     * @param message whether to show the restart message (a document is asked)
     * @return whether the office was replaced
     */
    private boolean restartAfterSnapshot(boolean message) {
        OfficeRuntime current = runtime;
        if (!snapshotTaken || current == null) {
            return false;
        }
        snapshotTaken = false;
        LOGGER.info("The office an image was taken from is restarted before it loads another document"); //$NON-NLS-1$
        restarts.incrementAndGet();
        if (message) {
            listener.restarting();
        }
        current.close();
        dropFrame();
        boolean started = startRuntime();
        if (message && started) {
            listener.ready();
        }
        return true;
    }

    /** The blank document in the frame, when there is a frame of a running office. */
    private void blankFrame() {
        OfficeRuntime current = runtime;
        if (frame == null || current == null || !current.isAlive()) {
            return;
        }
        try {
            frame.loadBlank();
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("The blank document could not be loaded in the office frame: {}", e.toString()); //$NON-NLS-1$
        }
    }

    /**
     * Restarts the office that {@code dead} was, unless it was already replaced
     * (a later request started a new one), and loads the document asked last
     * again once.
     */
    private void doRestart(OfficeRuntime dead, boolean reload) {
        if (closed || runtime != dead) {
            return;
        }
        restarts.incrementAndGet();
        listener.restarting();
        dead.close();
        dropFrame();
        if (!startRuntime()) {
            listener.unavailable();
            return;
        }
        OfficeDocument document = requested;
        if (reload && document != null && tries.getAndIncrement() == 0) {
            reloads.incrementAndGet();
            doLoad(generation.get(), document, requestedWindow);
        }
        listener.ready();
    }

    /** The office runs, started now when it was not or when it stopped (then with the restart message). */
    private boolean ensureRuntime() {
        OfficeRuntime current = runtime;
        if (current != null && current.isAlive()) {
            return true;
        }
        if (current != null) {
            // killed or ended by itself, and not restarted yet: this start is a restart
            restarts.incrementAndGet();
            listener.restarting();
            current.close();
            dropFrame();
        }
        boolean started = startRuntime();
        if (started && current != null) {
            listener.ready();
        }
        return started;
    }

    /**
     * Starts a new office; {@code false} when it cannot be started, or when a
     * start failed less than {@value #START_RETRY_MILLIS} ms ago.
     */
    private boolean startRuntime() {
        long failed = startFailedAt;
        if (failed != 0 && System.nanoTime() - failed < TimeUnit.MILLISECONDS.toNanos(START_RETRY_MILLIS)) {
            return false;
        }
        long started = System.nanoTime();
        try {
            OfficeRuntime created = OfficeRuntime.start(installation, folder.get(), START_TIMEOUT_MILLIS);
            if (closed) {
                created.close();
                return false;
            }
            created.bridge().addDisposeListener(() -> bridgeGone(created));
            runtime = created;
            startFailedAt = 0;
            dropFrame();
            startMillis.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return true;
        } catch (IOException | RuntimeException e) {
            if (!closed) {
                startFailedAt = System.nanoTime();
                LOGGER.warn("LibreOffice could not be started for the Office viewer: {}", e.toString()); //$NON-NLS-1$
            }
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** The frame of the dead office goes with it, and so does the document it showed. */
    private void dropFrame() {
        frame = null;
        frameParent = 0;
        frameWindow = 0;
        shown = null;
    }

    /** A frame embedded in {@code parentWindow}, built again when the native window changed. */
    private void ensureFrame(long parentWindow) throws IOException {
        if (parentWindow == 0) {
            throw new IOException("no native window to embed the office in"); //$NON-NLS-1$
        }
        if (frame != null && frameParent == parentWindow) {
            return;
        }
        if (frame != null) {
            // a part moved to another stack or window may get a new native window (an X11
            // socket of GTK): the frame of the old one cannot follow it
            LOGGER.info("The native window of the Office viewer changed ({} to {}): the office frame is built again", //$NON-NLS-1$
                    frameParent, parentWindow);
            OfficeFrame old = frame;
            frame = null;
            old.dispose();
            replaceShown(null);
        }
        frame = runtime.embed(parentWindow, OfficeHost.isXEmbed());
        frameParent = parentWindow;
        frameWindow = frame.windowHandle();
    }

    /** The document now in the frame; the sweep deletes the copy it replaced. */
    private void replaceShown(OfficeDocument document) {
        shown = document;
    }

    /**
     * Deletes every copy that the frame does not show and that is not the
     * document asked last (superseded, replaced, or of a dead office). Worker
     * thread, after each request.
     */
    private void sweep() {
        OfficeDocument inFrame = shown;
        OfficeDocument asked = requested;
        Path keepShown = inFrame == null ? null : inFrame.file();
        Path keepAsked = asked == null ? null : asked.file();
        copies.removeIf(file -> !file.equals(keepShown) && !file.equals(keepAsked) && OfficeCopies.delete(file));
    }

    /** The UNO bridge of {@code dead} went: an office that ended by itself is restarted. */
    private void bridgeGone(OfficeRuntime dead) {
        if (closed || dead.isClosed()) {
            return; // stopped on purpose: whoever stopped it restarts it
        }
        deaths.incrementAndGet();
        LOGGER.warn("The office of the Office viewer ended by itself: it is restarted"); //$NON-NLS-1$
        submit(() -> doRestart(dead, true));
    }

    private void submit(Runnable task) {
        if (closed) {
            return;
        }
        try {
            worker.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException | LinkageError e) {
                    if (!closed) {
                        LOGGER.warn("A request of the Office viewer failed", e); //$NON-NLS-1$
                    }
                } finally {
                    if (!closed) {
                        sweep();
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            // closed meanwhile
        }
    }

    /** Deletes the copies left, trying again for a while: the processes just ended. */
    private void deleteCopies() {
        for (int attempt = 0; attempt < 10 && !copies.isEmpty(); attempt++) {
            copies.removeIf(OfficeCopies::delete);
            if (!copies.isEmpty()) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        for (Path copy : copies) {
            if (Files.exists(copy)) {
                LOGGER.warn("The copy {} of the Office viewer could not be deleted", copy); //$NON-NLS-1$
            }
        }
        copies.clear();
    }

    // ------------------------------------------------------------------
    // probes (tests) — any thread

    /** The last document loaded, or {@code null}. */
    OfficeLoad lastLoad() {
        return lastLoad;
    }

    /** The restarts of the office (watchdog, office ended, stuck load). */
    int restarts() {
        return restarts.get();
    }

    /** The reloads after a restart. */
    int reloads() {
        return reloads.get();
    }

    /** The documents loaded. */
    int loads() {
        return loads.get();
    }

    /** The offices that ended by themselves (not killed by the viewer). */
    int deaths() {
        return deaths.get();
    }

    /** How long each start of the office took, in order (the first one is the cold start). */
    List<Long> startMillis() {
        return List.copyOf(startMillis);
    }

    /** The office that runs now, or {@code null}. */
    OfficeRuntime runtime() {
        return runtime;
    }

    /** The processes of the office that runs now, empty when none runs. */
    Set<ProcessHandle> processes() {
        OfficeRuntime current = runtime;
        return current == null ? Set.of() : current.processes();
    }

    /** The native window of the container of the frame (the HWND on Windows), 0 without a frame. */
    long frameWindow() {
        return frameWindow;
    }

    /** The copies not deleted yet. */
    Set<Path> copies() {
        return Set.copyOf(copies);
    }

    /** Whether the controller was closed. */
    boolean isClosed() {
        return closed;
    }
}
