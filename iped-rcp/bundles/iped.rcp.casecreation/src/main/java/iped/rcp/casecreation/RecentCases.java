package iped.rcp.casecreation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import iped.rcp.core.processing.RecentCase;
import iped.rcp.core.processing.RecentCasesStore;

/**
 * UI-side access to the {@link RecentCasesStore} (feature 005, US2, T021). It
 * keeps file system work that may be slow off the UI thread:
 * <ul>
 * <li>{@link #listForMenu()} reads the stored list, a small local file in
 * {@code ~/.iped}, on the caller's thread. The same bounded small-file read
 * is done on the UI thread for the theme, UI scale and profile files. The
 * existence check of each entry can hang for many seconds on an unreachable
 * share, so it runs on background threads, and the caller waits at most
 * {@value #PROBE_BUDGET_MILLIS} ms. An entry whose check is still pending
 * stays visible; {@link CaseOpener#openRecent} re-checks it before touching
 * the open session.</li>
 * <li>Removals and clears from menu actions run on one background thread, in
 * order. Recording a successful open runs on the thread that opened the case,
 * which is never the UI thread ({@link CaseOpener}'s forked worker, or the
 * lifecycle before the workbench exists).</li>
 * </ul>
 * The store location is resolved on every call
 * ({@link RecentCasesStore#createDefault()}), so the test override
 * {@value RecentCasesStore#FILE_PROP} applies at runtime.
 */
public final class RecentCases {

    /** Longest the Recent Cases menu waits on the UI thread for existence probes. */
    public static final long PROBE_BUDGET_MILLIS = 200;

    private static final Logger LOGGER = LoggerFactory.getLogger(RecentCases.class);

    /** Serial lane for store updates triggered from the UI thread. */
    private static final ExecutorService WRITES = Executors
            .newSingleThreadExecutor(daemonThreads("IPED recent cases writer"));

    /** Existence probes; a probe stuck on an offline share only parks its own thread. */
    private static final ExecutorService PROBES = Executors.newCachedThreadPool(daemonThreads("IPED recent case probe"));

    /** One probe in flight per path, shared by consecutive menu openings. */
    private static final ConcurrentMap<String, CompletableFuture<Boolean>> IN_FLIGHT = new ConcurrentHashMap<>();

    /**
     * What the Recent Cases menu shows ({@link #listForMenu()}).
     *
     * @param stored every stored entry, newest first, hidden ones included
     * @param shown  the entries to list: {@code stored} minus those found
     *               missing
     */
    public record Listing(List<RecentCase> stored, List<RecentCase> shown) {
    }

    private RecentCases() {
    }

    /** The per-user store (location resolved on each call). */
    public static RecentCasesStore store() {
        return RecentCasesStore.createDefault();
    }

    /**
     * Records a successful open (see {@link RecentCasesStore#recordOpened}).
     * Blocking file I/O: call off the UI thread. Never throws.
     */
    public static void recordOpened(List<Path> chosen, List<Path> resolved) {
        try {
            store().recordOpened(chosen, resolved);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not record {} in Recent Cases", chosen, e);
        }
    }

    /** Removes the entry for {@code path} in the background. */
    public static void removeAsync(Path path) {
        submitWrite(() -> store().remove(path));
    }

    /** Removes every entry in the background. */
    public static void clearAsync() {
        submitWrite(() -> store().clear());
    }

    /**
     * Waits until the removals and clears submitted so far are done (written,
     * or failed and logged), for callers that must observe their result, such
     * as UI tests. Never call on the UI thread.
     *
     * @return false when they were still pending after {@code timeoutMillis}
     */
    public static boolean awaitPendingWrites(long timeoutMillis) {
        CompletableFuture<Void> marker = new CompletableFuture<>();
        try {
            // the lane is serial: the marker runs after everything submitted before it
            WRITES.execute(() -> marker.complete(null));
            marker.get(timeoutMillis, TimeUnit.MILLISECONDS);
            return true;
        } catch (RejectedExecutionException | ExecutionException | TimeoutException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * The stored list and the entries to show in the menu, both newest first.
     * The shown ones are the stored ones minus those found missing within
     * {@value #PROBE_BUDGET_MILLIS} ms (see the class comment). Never throws.
     */
    public static Listing listForMenu() {
        List<RecentCase> entries;
        try {
            entries = store().load();
        } catch (RuntimeException e) {
            LOGGER.warn("Could not load Recent Cases", e);
            return new Listing(List.of(), List.of());
        }
        Map<String, CompletableFuture<Boolean>> probes = new HashMap<>();
        for (RecentCase entry : entries) {
            probes.put(RecentCasesStore.key(entry.path()), probe(entry.path()));
        }
        try {
            CompletableFuture.allOf(probes.values().toArray(new CompletableFuture<?>[0]))
                    .get(PROBE_BUDGET_MILLIS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            LOGGER.debug("Recent case availability still pending after {} ms; showing those entries",
                    PROBE_BUDGET_MILLIS);
        } catch (ExecutionException e) {
            LOGGER.debug("Recent case availability probe failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new Listing(entries, RecentCasesStore.filterAvailable(entries, path -> {
            CompletableFuture<Boolean> probe = probes.get(RecentCasesStore.key(path));
            // unknown yet (or failed): show it, the open re-checks the path
            return probe == null || !probe.isDone() || probe.getNow(Boolean.TRUE);
        }));
    }

    /** Starts, or joins, the existence probe of {@code path}. */
    private static CompletableFuture<Boolean> probe(Path path) {
        String key = RecentCasesStore.key(path);
        CompletableFuture<Boolean> running = IN_FLIGHT.get(key);
        if (running != null) {
            return running;
        }
        CompletableFuture<Boolean> created = new CompletableFuture<>();
        running = IN_FLIGHT.putIfAbsent(key, created);
        if (running != null) {
            return running;
        }
        try {
            PROBES.execute(() -> {
                try {
                    created.complete(Files.exists(path));
                } catch (RuntimeException e) {
                    created.complete(Boolean.TRUE); // e.g. SecurityException: unknown, keep it visible
                } finally {
                    IN_FLIGHT.remove(key, created);
                }
            });
        } catch (RejectedExecutionException e) {
            IN_FLIGHT.remove(key, created);
            created.complete(Boolean.TRUE);
        }
        return created;
    }

    private static void submitWrite(Runnable update) {
        try {
            WRITES.execute(() -> {
                try {
                    update.run();
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not update Recent Cases", e);
                }
            });
        } catch (RejectedExecutionException e) {
            LOGGER.warn("Recent Cases update rejected", e);
        }
    }

    private static ThreadFactory daemonThreads(String name) {
        AtomicInteger count = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, name + " " + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
