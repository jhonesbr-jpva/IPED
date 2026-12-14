package iped.rcp.tests.parity.webprobe;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

/**
 * Child JVM of {@code WebViewSharingTest} (task T128 2/2, spike S1, Windows
 * half): a plain SWT program, as one UI of IPED, that makes one or more Edge
 * WebView2 browsers with the data folder and the browser arguments it is
 * given, shows a page in each and reports, one line each on its standard
 * output:
 * <ul>
 * <li>{@code PROBE OK <engine> <ms> <runtime version>} once every browser
 * showed its page, or {@code PROBE FAIL <exception>} when the environment or a
 * browser could not be made;</li>
 * <li>with {@code --hold}: {@code PROBE READY}, then it keeps the browsers
 * until a line comes on its standard input, or {@code --seconds} elapse, and
 * ends with {@code PROBE END}.</li>
 * </ul>
 * Arguments: {@code --data <folder>} ({@code org.eclipse.swt.browser.EdgeDataDir}),
 * {@code --args <arguments>} ({@code org.eclipse.swt.browser.EdgeArgs};
 * {@code -} for none), {@code --swtlib <folder>} (where SWT extracts its
 * libraries, out of the home of the user), {@code --browsers <n>},
 * {@code --hold}, {@code --seconds <n>}. The system properties are set before
 * any SWT class is loaded.
 */
public final class WebViewProbe {

    private static final long LOAD_TIMEOUT_MS = 90_000;

    private WebViewProbe() {
    }

    public static void main(String[] args) throws IOException {
        String data = null;
        String arguments = "-"; //$NON-NLS-1$
        String swtLibrary = null;
        int browsers = 1;
        boolean hold = false;
        int seconds = 600;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--data" -> data = args[++i]; //$NON-NLS-1$
                case "--args" -> arguments = args[++i]; //$NON-NLS-1$
                case "--swtlib" -> swtLibrary = args[++i]; //$NON-NLS-1$
                case "--browsers" -> browsers = Integer.parseInt(args[++i]); //$NON-NLS-1$
                case "--hold" -> hold = true; //$NON-NLS-1$
                case "--seconds" -> seconds = Integer.parseInt(args[++i]); //$NON-NLS-1$
                default -> throw new IllegalArgumentException(args[i]);
            }
        }
        if (data != null) {
            System.setProperty("org.eclipse.swt.browser.EdgeDataDir", data); //$NON-NLS-1$
        }
        if (!"-".equals(arguments)) { //$NON-NLS-1$
            System.setProperty("org.eclipse.swt.browser.EdgeArgs", arguments); //$NON-NLS-1$
        }
        if (swtLibrary != null) {
            System.setProperty("swt.library.path", swtLibrary); //$NON-NLS-1$
        }
        Run.run(browsers, hold, seconds);
    }

    /** The SWT part, loaded only after the system properties are set. */
    private static final class Run {

        static void run(int count, boolean hold, int seconds) throws IOException {
            Display display = new Display();
            try {
                Shell shell = new Shell(display);
                shell.setLayout(new FillLayout());
                shell.setSize(800, 600);
                long started = System.nanoTime();
                AtomicInteger loaded = new AtomicInteger();
                String engine = null;
                try {
                    for (int i = 0; i < count; i++) {
                        Browser browser = new Browser(shell, SWT.EDGE);
                        engine = browser.getBrowserType();
                        browser.addProgressListener(new ProgressAdapter() {
                            @Override
                            public void completed(ProgressEvent event) {
                                loaded.incrementAndGet();
                            }
                        });
                        browser.setText("<html><body style=\"background:#00b400\">probe " + i + "</body></html>"); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                } catch (RuntimeException | Error e) {
                    System.out.println("PROBE FAIL " + e); //$NON-NLS-1$
                    System.out.flush();
                    return;
                }
                shell.open();
                long deadline = System.nanoTime() + LOAD_TIMEOUT_MS * 1_000_000;
                while (loaded.get() < count && System.nanoTime() < deadline) {
                    if (!display.readAndDispatch()) {
                        display.timerExec(100, () -> {
                        });
                        display.sleep();
                    }
                }
                if (loaded.get() < count) {
                    System.out.println("PROBE FAIL timeout: " + loaded.get() + " of " + count + " pages loaded"); //$NON-NLS-1$ //$NON-NLS-2$
                    System.out.flush();
                    return;
                }
                System.out.println("PROBE OK " + engine + ' ' + (System.nanoTime() - started) / 1_000_000 + ' ' //$NON-NLS-1$
                        + System.getProperty("org.eclipse.swt.browser.EdgeVersion", "-")); //$NON-NLS-1$ //$NON-NLS-2$
                System.out.flush();
                if (hold) {
                    System.out.println("PROBE READY"); //$NON-NLS-1$
                    System.out.flush();
                    AtomicBoolean stop = new AtomicBoolean();
                    Thread reader = new Thread(() -> {
                        try (BufferedReader in = new BufferedReader(
                                new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                            in.readLine();
                        } catch (IOException e) {
                            // the parent went away: stop as well
                        }
                        stop.set(true);
                        display.wake();
                    }, "probe stdin"); //$NON-NLS-1$
                    reader.setDaemon(true);
                    reader.start();
                    long end = System.nanoTime() + seconds * 1_000_000_000L;
                    while (!stop.get() && System.nanoTime() < end) {
                        if (!display.readAndDispatch()) {
                            display.timerExec(200, () -> {
                            });
                            display.sleep();
                        }
                    }
                    System.out.println("PROBE END"); //$NON-NLS-1$
                    System.out.flush();
                }
                shell.dispose();
            } finally {
                display.dispose();
            }
        }
    }
}
