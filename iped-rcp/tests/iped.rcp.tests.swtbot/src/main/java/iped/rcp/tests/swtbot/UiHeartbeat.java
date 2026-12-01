package iped.rcp.tests.swtbot;

import org.eclipse.swt.widgets.Display;

/**
 * Heartbeat probe of the SWT UI thread (task T126, inventory VW-13, SC-004): a
 * timer that re-arms itself every {@code interval} ms and records the longest
 * time between two beats. The UI thread only runs a timer while it processes
 * events, so the longest gap bounds the longest stretch the UI thread spent
 * without processing events (plus one interval).
 */
final class UiHeartbeat {

    private final Display display;
    private final int intervalMs;
    private boolean running;
    private long lastBeat;
    private long maxGapNanos;
    private int beats;

    private UiHeartbeat(Display display, int intervalMs) {
        this.display = display;
        this.intervalMs = intervalMs;
    }

    /** Starts beating; call from any thread but the UI thread. */
    static UiHeartbeat start(Display display, int intervalMs) {
        UiHeartbeat heartbeat = new UiHeartbeat(display, intervalMs);
        display.syncExec(() -> {
            heartbeat.running = true;
            heartbeat.lastBeat = System.nanoTime();
            display.timerExec(intervalMs, heartbeat::beat);
        });
        return heartbeat;
    }

    private void beat() {
        if (!running) {
            return;
        }
        record();
        beats++;
        display.timerExec(intervalMs, this::beat);
    }

    private void record() {
        long now = System.nanoTime();
        maxGapNanos = Math.max(maxGapNanos, now - lastBeat);
        lastBeat = now;
    }

    /** Stops beating and returns the longest gap between beats, in ms; call from any thread but the UI thread. */
    long stopMillis() {
        long[] result = new long[2];
        display.syncExec(() -> {
            record();
            running = false;
            result[0] = maxGapNanos / 1_000_000;
            result[1] = beats;
        });
        if (result[1] == 0) {
            throw new AssertionError("the UI thread heartbeat never beat");
        }
        return result[0];
    }
}
