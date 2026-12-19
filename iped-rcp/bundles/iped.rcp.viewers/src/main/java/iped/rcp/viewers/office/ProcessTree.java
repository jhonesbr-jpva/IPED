package iped.rcp.viewers.office;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * Stops a process with all its descendants by their {@link ProcessHandle}s
 * (task T095): the office the viewer launched and the processes it started,
 * and nothing else. The legacy viewer stopped the office by name
 * ({@code ProcessUtil.killProcess("soffice.bin", "--accept=pipe")}), which
 * looked the process up with {@code wmic} and swallowed the error: on a
 * Windows without {@code wmic} (Windows 11 build 26300, the machine of the
 * smokes of 2026-12-12) the office outlived the UI, and on a machine with
 * {@code wmic} it could kill the first such office of another program. No
 * widget, no UNO: the parity harness checks it on a tree of its own.
 *
 * <p>
 * The handles carry the start time of their process ({@link ProcessHandle}
 * compares and destroys by pid and start time), so a pid reused after the end
 * of a process is never stopped.
 */
final class ProcessTree {

    private ProcessTree() {
    }

    /**
     * @param root a process
     * @return the descendants of {@code root} that run now, the deepest first,
     *         then {@code root}
     */
    static List<ProcessHandle> snapshot(ProcessHandle root) {
        List<ProcessHandle> handles = new ArrayList<>(
                root.descendants().sorted(Comparator.comparingInt(ProcessTree::depthUnder).reversed()).toList());
        handles.add(root);
        return handles;
    }

    /** The number of ancestors of {@code handle} that still run. */
    private static int depthUnder(ProcessHandle handle) {
        int depth = 0;
        ProcessHandle current = handle;
        while (depth < 64) {
            ProcessHandle parent = current.parent().orElse(null);
            if (parent == null) {
                break;
            }
            current = parent;
            depth++;
        }
        return depth;
    }

    /**
     * Stops {@code root} and its descendants (the ones running now, and the
     * {@code known} ones, seen earlier, which may have left the tree when a
     * parent ended), the deepest first, and waits for their end.
     *
     * @param root    the process that was launched
     * @param known   descendants seen earlier
     * @param timeout how long to wait for the ends
     * @return whether no handle runs any more
     */
    static boolean kill(ProcessHandle root, Collection<ProcessHandle> known, Duration timeout) {
        Set<ProcessHandle> handles = new LinkedHashSet<>(snapshot(root));
        handles.addAll(known);
        // descendants of the known ones that the snapshot missed (their parent already ended)
        for (ProcessHandle handle : List.copyOf(handles)) {
            handle.descendants().forEach(handles::add);
        }
        List<ProcessHandle> ordered = new ArrayList<>(handles);
        ordered.remove(root);
        ordered.add(root);
        return killAll(ordered, timeout);
    }

    /**
     * Stops every handle, in order, and waits for their end.
     *
     * @return whether no handle runs any more
     */
    static boolean killAll(List<ProcessHandle> handles, Duration timeout) {
        for (ProcessHandle handle : handles) {
            if (handle.isAlive()) {
                handle.destroyForcibly();
            }
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        for (ProcessHandle handle : handles) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                break;
            }
            try {
                handle.onExit().get(left, TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (ExecutionException | TimeoutException e) {
                // checked below
            }
        }
        return handles.stream().noneMatch(ProcessHandle::isAlive);
    }

    /** The pids of {@code handles}, for log lines. */
    static String pids(Collection<ProcessHandle> handles) {
        return handles.stream().map(h -> Long.toString(h.pid())).collect(Collectors.joining(", ", "[", "]")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    }
}
