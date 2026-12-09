package iped.rcp.tests.swtbot;

import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.swt.widgets.Display;

/**
 * Times the UI thread (task T168, also task T183): from a thread of its own,
 * posts an empty task to the UI thread every {@value #PING_MS} ms and keeps the
 * longest wait for one to run, until closed. A step that holds the UI thread
 * makes the task posted during it wait as long, so the longest wait is the
 * longest time the UI thread was held while the probe ran.
 */
final class UiThreadHold implements AutoCloseable {

    /** Period of the empty tasks. */
    static final long PING_MS = 50;

    /** How long {@link #close()} waits for the last task to run. */
    private static final long CLOSE_WAIT_MS = 60_000;

    private final AtomicLong longestMs = new AtomicLong();
    private final Thread pinger;
    private volatile boolean stopped;

    UiThreadHold(Display display) {
        pinger = new Thread(() -> {
            while (!stopped && !display.isDisposed()) {
                long start = System.nanoTime();
                display.syncExec(() -> {
                    // nothing: the time the UI thread takes to get to it
                });
                longestMs.accumulateAndGet((System.nanoTime() - start) / 1_000_000, Math::max);
                try {
                    Thread.sleep(PING_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "UI thread hold probe");
        pinger.setDaemon(true);
        pinger.start();
    }

    /** The longest wait so far, in milliseconds. */
    long longestMs() {
        return longestMs.get();
    }

    /** Stops the tasks, once the last one ran. */
    @Override
    public void close() throws InterruptedException {
        stopped = true;
        pinger.join(CLOSE_WAIT_MS);
    }
}
