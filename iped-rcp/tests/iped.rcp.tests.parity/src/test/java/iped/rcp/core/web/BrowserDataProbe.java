package iped.rcp.core.web;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

/**
 * Child JVM of {@code BrowserDataCleanupTest} (task T208): one UI of IPED on a
 * data folder of the web engine, or the cleanup of another process. One line
 * of each event on its standard output:
 * <ul>
 * <li>as a UI ({@code --folder <folder>}): points the engine at the folder as
 * the e4 life cycle does ({@link BrowserDataFolder#configure()}) and takes the
 * shared lock as the first {@code Browser} does
 * ({@link BrowserDataFolder#ensureExists()}): {@code PROBE LOCKED <held>};
 * with {@code --browser} (Windows), it then makes an Edge WebView2 browser and
 * shows a page, as a UI with a web part: {@code PROBE OK <engine>} or
 * {@code PROBE FAIL <exception>}; then {@code PROBE READY}, and it keeps
 * everything until a line or the end comes on its standard input, or
 * {@code --seconds} elapse, and ends with {@code PROBE END};</li>
 * <li>as a cleanup ({@code --exclusive}): takes the exclusive lock of the lock
 * file as the helper process does ({@code PROBE HELD}); on a line
 * {@code delete} on its standard input it deletes the lock file while it holds
 * the lock, as the helper does, and reports {@code PROBE DELETED <deleted>};
 * then it releases the lock and ends ({@code PROBE END}).</li>
 * </ul>
 * {@code --swtlib <folder>}: where SWT extracts its libraries, out of the home
 * of the user. The system properties are set before any SWT class is loaded.
 */
public final class BrowserDataProbe {

    private static final long LOAD_TIMEOUT_MS = 90_000;

    private BrowserDataProbe() {
    }

    public static void main(String[] args) throws IOException {
        String folder = null;
        String swtLibrary = null;
        boolean browser = false;
        boolean exclusive = false;
        int seconds = 300;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--folder" -> folder = args[++i]; //$NON-NLS-1$
                case "--swtlib" -> swtLibrary = args[++i]; //$NON-NLS-1$
                case "--browser" -> browser = true; //$NON-NLS-1$
                case "--exclusive" -> exclusive = true; //$NON-NLS-1$
                case "--seconds" -> seconds = Integer.parseInt(args[++i]); //$NON-NLS-1$
                default -> throw new IllegalArgumentException(args[i]);
            }
        }
        if (folder == null) {
            throw new IllegalArgumentException("--folder is missing"); //$NON-NLS-1$
        }
        System.setProperty(BrowserDataFolder.FOLDER_PROP, folder);
        if (swtLibrary != null) {
            System.setProperty("swt.library.path", swtLibrary); //$NON-NLS-1$
        }
        if (exclusive) {
            cleanup();
        } else {
            BrowserDataFolder.configure();
            BrowserDataFolder.ensureExists();
            say("PROBE LOCKED " + BrowserDataFolder.holdsSharedLock()); //$NON-NLS-1$
            if (browser) {
                Ui.run(seconds);
            } else {
                say("PROBE READY"); //$NON-NLS-1$
                awaitLine(seconds);
            }
        }
        say("PROBE END"); //$NON-NLS-1$
        System.exit(0);
    }

    /** The exclusive lock of a cleanup, and the deletion of the lock file under it. */
    private static void cleanup() throws IOException {
        Path lockFile = BrowserDataFolder.lockFile();
        Files.createDirectories(lockFile.getParent());
        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE)) {
            FileLock lock = channel.lock(0, Long.MAX_VALUE, false);
            say("PROBE HELD " + lock.isValid()); //$NON-NLS-1$
            String line = readLine();
            if ("delete".equals(line)) { //$NON-NLS-1$
                boolean deleted;
                try {
                    Files.delete(lockFile);
                    deleted = true;
                } catch (IOException e) {
                    deleted = false;
                }
                say("PROBE DELETED " + deleted); //$NON-NLS-1$
            }
        }
    }

    private static String readLine() {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            return in.readLine();
        } catch (IOException e) {
            return null;
        }
    }

    /** Waits for a line or the end of the standard input, at most {@code seconds}. */
    private static void awaitLine(int seconds) {
        Thread reader = new Thread(BrowserDataProbe::readLine, "probe stdin"); //$NON-NLS-1$
        reader.setDaemon(true);
        reader.start();
        try {
            reader.join(seconds * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void say(String line) {
        System.out.println(line);
        System.out.flush();
    }

    /** The SWT part, loaded only after the system properties are set. */
    private static final class Ui {

        static void run(int seconds) {
            Display display = new Display();
            try {
                Shell shell = new Shell(display);
                shell.setLayout(new FillLayout());
                shell.setSize(640, 480);
                AtomicBoolean loaded = new AtomicBoolean();
                String engine;
                try {
                    Browser browser = new Browser(shell, SWT.EDGE);
                    engine = browser.getBrowserType();
                    browser.addProgressListener(new ProgressAdapter() {
                        @Override
                        public void completed(ProgressEvent event) {
                            loaded.set(true);
                        }
                    });
                    browser.setText("<html><body style=\"background:#00b400\">T208 probe</body></html>"); //$NON-NLS-1$
                } catch (RuntimeException | Error e) {
                    say("PROBE FAIL " + e); //$NON-NLS-1$
                    return;
                }
                shell.open();
                long deadline = System.nanoTime() + LOAD_TIMEOUT_MS * 1_000_000;
                while (!loaded.get() && System.nanoTime() < deadline) {
                    pump(display);
                }
                if (!loaded.get()) {
                    say("PROBE FAIL timeout: the page did not load"); //$NON-NLS-1$
                    return;
                }
                say("PROBE OK " + engine); //$NON-NLS-1$
                say("PROBE READY"); //$NON-NLS-1$
                AtomicReference<Boolean> stop = new AtomicReference<>(Boolean.FALSE);
                Thread reader = new Thread(() -> {
                    readLine();
                    stop.set(Boolean.TRUE);
                    display.wake();
                }, "probe stdin"); //$NON-NLS-1$
                reader.setDaemon(true);
                reader.start();
                long end = System.nanoTime() + seconds * 1_000_000_000L;
                while (!stop.get() && System.nanoTime() < end) {
                    pump(display);
                }
                shell.dispose();
            } finally {
                display.dispose();
            }
        }

        private static void pump(Display display) {
            if (!display.readAndDispatch()) {
                display.timerExec(100, () -> {
                });
                display.sleep();
            }
        }
    }
}
