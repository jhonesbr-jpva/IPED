package iped.rcp.viewers.office;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.swt.SWTException;
import org.eclipse.swt.widgets.Display;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The watchdog of the Office viewer (task T095; inventory VW-34), the legacy
 * {@code monitorEventThreadBlocking} ({@code LibreOfficeViewer.java:425-459})
 * on the UI thread of SWT: a heartbeat posted by {@code Display.asyncExec}
 * every {@value #PERIOD_MILLIS} ms; when the UI thread has not run it after a
 * period and a document is shown, the office is killed and restarted
 * ({@link OfficeController#freezeDetected}). On Windows the window of the
 * office is a child of the composite of the viewer, so a hung office can hold
 * the UI thread in a synchronous message to it; killing the process frees the
 * UI thread. After a restart the watchdog waits for the UI thread to answer
 * before it restarts the office again (the legacy watchdog waited in
 * {@code invokeAndWait} on the EDT).
 *
 * <p>
 * Every period it also asks the controller to rescue a load stuck behind a
 * newer request ({@link OfficeController#rescueStuckLoad}). One daemon thread
 * per viewer ({@value #THREAD_NAME}), stopped with the viewer or when the
 * display is disposed.
 */
final class OfficeWatchdog implements Runnable {

    private static final Logger LOGGER = LoggerFactory.getLogger(OfficeWatchdog.class);

    /** The period of the heartbeat, as the legacy watchdog. */
    static final long PERIOD_MILLIS = 5_000;

    /** The name of the thread. */
    static final String THREAD_NAME = "iped-office-watchdog"; //$NON-NLS-1$

    private final Display display;
    private final OfficeController controller;
    private final Thread thread;
    private final AtomicInteger freezes = new AtomicInteger();
    private volatile boolean stopped;
    private volatile boolean blocked;
    /** A freeze was handled: no new one until the UI thread ran a heartbeat. */
    private volatile boolean waitingForUi;

    OfficeWatchdog(Display display, OfficeController controller) {
        this.display = display;
        this.controller = controller;
        this.thread = new Thread(this, THREAD_NAME);
        this.thread.setDaemon(true);
    }

    void start() {
        thread.start();
    }

    void stop() {
        stopped = true;
        thread.interrupt();
    }

    /** The freezes the watchdog handled (probe). */
    int freezes() {
        return freezes.get();
    }

    @Override
    public void run() {
        long period = PERIOD_MILLIS;
        while (!stopped) {
            blocked = true;
            try {
                if (display.isDisposed()) {
                    return;
                }
                display.asyncExec(() -> {
                    blocked = false;
                    waitingForUi = false;
                });
            } catch (SWTException e) {
                return; // the display is gone
            }
            try {
                Thread.sleep(period);
            } catch (InterruptedException e) {
                return;
            }
            if (stopped || controller.isClosed()) {
                return;
            }
            if (blocked && !waitingForUi && controller.hasDocument()) {
                freezes.incrementAndGet();
                waitingForUi = true;
                try {
                    controller.freezeDetected();
                } catch (RuntimeException e) {
                    LOGGER.warn("The Office viewer could not restart the office after a UI freeze", e); //$NON-NLS-1$
                }
            }
            controller.rescueStuckLoad(TimeUnit.MILLISECONDS.toNanos(period));
        }
    }
}
