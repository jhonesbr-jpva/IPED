package iped.rcp.tests.parity.webprobe;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.Configurator;
import org.eclipse.swt.SWT;
import org.eclipse.swt.browser.Browser;
import org.eclipse.swt.browser.LocationAdapter;
import org.eclipse.swt.browser.LocationEvent;
import org.eclipse.swt.browser.ProgressAdapter;
import org.eclipse.swt.browser.ProgressEvent;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

import com.sun.net.httpserver.HttpServer;

import iped.rcp.viewers.web.BrowserFactory;
import iped.rcp.viewers.web.EdgeSettings;
import iped.rcp.viewers.web.WebSurface;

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
 * <li>with {@code --report <seconds>}: after the pages loaded it keeps
 * them that long, then prints {@code PROBE REPORT <value>}, the value the
 * function {@code window.__probe} of the page of the first browser gives (the
 * dead proxy of task T128 (c): what the page measured);</li>
 * <li>with {@code --hold}: {@code PROBE READY}, then it keeps the browsers
 * until a line comes on its standard input, or {@code --seconds} elapse, and
 * ends with {@code PROBE END};</li>
 * <li>with {@code --veto}: {@code PROBE VETOED <URL>} for each navigation the
 * veto refused (task T137 (b)).</li>
 * <li>with {@code --factory}: the browsers are made as the viewers make them,
 * by {@code BrowserFactory.create} (task T262: the probe classifies its
 * failure through the factory), and the pages are shown through their
 * {@code WebSurface}; a surface that degrades ends the probe with
 * {@code PROBE DEGRADED <key of its notice>} (instead of
 * {@code PROBE FAIL}); after {@code PROBE OK}, the line
 * {@code PROBE SETTINGS statusBar=<v> script=<v> defaultContextMenus=<v> devTools=<v>}
 * gives the settings of the WebView2 of the first browser
 * ({@code EdgeSettings}, task T272; {@code ?} for a setting that cannot be
 * read).</li>
 * </ul>
 * Arguments: {@code --data <folder>} ({@code org.eclipse.swt.browser.EdgeDataDir}),
 * {@code --args <arguments>} ({@code org.eclipse.swt.browser.EdgeArgs};
 * {@code -} for none), {@code --argsfile <file>} (the same, read from a UTF-8
 * file: arguments with quotes, such as {@code --host-resolver-rules="MAP ..."},
 * which a command line of a child JVM would not carry as they are; task
 * T137 (b)), {@code --swtlib <folder>} (where SWT extracts its
 * libraries, out of the home of the user), {@code --browsers <n>},
 * {@code --hold}, {@code --seconds <n>}, {@code --serve} (the pages come from
 * an HTTP server of the probe on {@code 127.0.0.1}, under opaque paths as the
 * local delivery of the viewers gives them, instead of {@code setText}),
 * {@code --page <file>} (with {@code --serve}: the page served, the bytes of
 * that HTML file, instead of the green page), {@code --text <file>} (without
 * {@code --serve}: the HTML of that UTF-8 file shown by {@code setText}, as the
 * map page is shown, task T137 (b)), {@code --veto} (every navigation
 * but the one to the page of a browser is vetoed in
 * {@code LocationListener.changing}, as the navigation veto of the viewers
 * does: the engine still sends the request of a vetoed navigation, spike S1),
 * {@code --report <seconds>}, {@code --factory} (not with {@code --veto}). The
 * system properties are set before any SWT class is loaded; the hook of the
 * factory that fails every creation ({@code -Diped.rcp.browser.forceFailure=true})
 * is a system property of the JVM of the probe.
 */
public final class WebViewProbe {

    private static final long LOAD_TIMEOUT_MS = 90_000;

    /** The package of the web control of the viewers ({@code BrowserFactory}, {@code WebSurface}). */
    private static final String WEB_PACKAGE = "iped.rcp.viewers.web"; //$NON-NLS-1$

    private WebViewProbe() {
    }

    public static void main(String[] args) throws IOException {
        String data = null;
        String arguments = "-"; //$NON-NLS-1$
        String swtLibrary = null;
        int browsers = 1;
        boolean hold = false;
        boolean serve = false;
        boolean veto = false;
        boolean factory = false;
        int seconds = 600;
        int report = -1;
        String page = null;
        String text = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--factory" -> factory = true; //$NON-NLS-1$
                case "--data" -> data = args[++i]; //$NON-NLS-1$
                case "--args" -> arguments = args[++i]; //$NON-NLS-1$
                case "--argsfile" -> arguments = Files.readString(Path.of(args[++i]), StandardCharsets.UTF_8).strip(); //$NON-NLS-1$
                case "--text" -> text = Files.readString(Path.of(args[++i]), StandardCharsets.UTF_8); //$NON-NLS-1$
                case "--swtlib" -> swtLibrary = args[++i]; //$NON-NLS-1$
                case "--browsers" -> browsers = Integer.parseInt(args[++i]); //$NON-NLS-1$
                case "--hold" -> hold = true; //$NON-NLS-1$
                case "--seconds" -> seconds = Integer.parseInt(args[++i]); //$NON-NLS-1$
                case "--serve" -> serve = true; //$NON-NLS-1$
                case "--page" -> page = args[++i]; //$NON-NLS-1$
                case "--veto" -> veto = true; //$NON-NLS-1$
                case "--report" -> report = Integer.parseInt(args[++i]); //$NON-NLS-1$
                default -> throw new IllegalArgumentException(args[i]);
            }
        }
        if (factory && veto) {
            throw new IllegalArgumentException("--factory and --veto: the surfaces of the factory have their own veto"); //$NON-NLS-1$
        }
        if (factory) {
            // the WARN of the factory with the cause of a degradation reaches the
            // output (the harness configuration keeps other loggers at ERROR)
            Configurator.setLevel(Map.of(WEB_PACKAGE, Level.WARN));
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
        HttpServer server = serve ? pages(page == null ? null : Files.readAllBytes(Path.of(page))) : null;
        try {
            Run.run(browsers, hold, seconds,
                    server == null ? null : "http://127.0.0.1:" + server.getAddress().getPort() //$NON-NLS-1$
                            + "/0123456789abcdef0123456789abcdef/doc/", //$NON-NLS-1$
                    text, veto, report, factory);
        } finally {
            if (server != null) {
                server.stop(0);
            }
        }
    }

    /** A loopback server that answers every path with {@code page}, or a green page when it is {@code null}. */
    private static HttpServer pages(byte[] page) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }), 0),
                0);
        server.createContext("/", exchange -> { //$NON-NLS-1$
            byte[] body = page != null ? page
                    : "<html><body style=\"background:#00b400\">probe</body></html>".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8"); //$NON-NLS-1$ //$NON-NLS-2$
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return server;
    }

    /** The SWT part, loaded only after the system properties are set. */
    private static final class Run {

        /** The name of {@code flag} in the line {@code PROBE SETTINGS}. */
        static String settingName(EdgeSettings.Flag flag) {
            return switch (flag) {
                case STATUS_BAR -> "statusBar"; //$NON-NLS-1$
                case SCRIPT -> "script"; //$NON-NLS-1$
                case DEFAULT_CONTEXT_MENUS -> "defaultContextMenus"; //$NON-NLS-1$
                case DEV_TOOLS -> "devTools"; //$NON-NLS-1$
            };
        }

        static void run(int count, boolean hold, int seconds, String base, String text, boolean veto, int report,
                boolean factory) throws IOException {
            Display display = new Display();
            try {
                Shell shell = new Shell(display);
                shell.setLayout(new FillLayout());
                shell.setSize(800, 600);
                long started = System.nanoTime();
                AtomicInteger loaded = new AtomicInteger();
                String engine = null;
                Browser first = null;
                try {
                    for (int i = 0; i < count; i++) {
                        WebSurface surface = null;
                        Browser browser;
                        if (factory) {
                            // as a viewer makes its web control (task T262)
                            surface = BrowserFactory.create(shell, null);
                            if (surface.isDegraded()) {
                                System.out.println("PROBE DEGRADED " + surface.noticeKey()); //$NON-NLS-1$
                                System.out.flush();
                                return;
                            }
                            browser = surface.browser();
                            shell.layout(true, true);
                        } else {
                            browser = new Browser(shell, SWT.EDGE);
                        }
                        engine = browser.getBrowserType();
                        if (first == null) {
                            first = browser;
                        }
                        if (veto && base != null) {
                            String own = base + (i + 1) + '/';
                            browser.addLocationListener(new LocationAdapter() {
                                @Override
                                public void changing(LocationEvent event) {
                                    event.doit = own.equals(event.location);
                                    if (!event.doit) {
                                        System.out.println("PROBE VETOED " + event.location); //$NON-NLS-1$
                                        System.out.flush();
                                    }
                                }
                            });
                            browser.addOpenWindowListener(event -> event.required = true);
                        }
                        browser.addProgressListener(new ProgressAdapter() {
                            @Override
                            public void completed(ProgressEvent event) {
                                loaded.incrementAndGet();
                            }
                        });
                        String html = text != null ? text
                                : "<html><body style=\"background:#00b400\">probe " + i + "</body></html>"; //$NON-NLS-1$ //$NON-NLS-2$
                        if (surface != null) {
                            // through the surface: its veto lets the navigation it marked pass
                            if (base == null) {
                                surface.setText(html);
                            } else {
                                surface.setUrl(base + (i + 1) + '/');
                            }
                        } else if (base == null) {
                            browser.setText(html);
                        } else {
                            browser.setUrl(base + (i + 1) + '/');
                        }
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
                if (factory) {
                    // the settings of the engine after the factory made the browser (task T272)
                    StringBuilder settings = new StringBuilder("PROBE SETTINGS"); //$NON-NLS-1$
                    for (EdgeSettings.Flag flag : EdgeSettings.Flag.values()) {
                        settings.append(' ').append(settingName(flag)).append('=')
                                .append(EdgeSettings.get(first, flag).map(String::valueOf).orElse("?")); //$NON-NLS-1$
                    }
                    System.out.println(settings);
                }
                System.out.flush();
                if (report >= 0) {
                    long until = System.nanoTime() + report * 1_000_000_000L;
                    while (System.nanoTime() < until) {
                        if (!display.readAndDispatch()) {
                            display.timerExec(100, () -> {
                            });
                            display.sleep();
                        }
                    }
                    Object value;
                    try {
                        value = first.evaluate("return typeof window.__probe === 'function' ? String(window.__probe()) : null;"); //$NON-NLS-1$
                    } catch (RuntimeException e) {
                        value = "evaluate failed: " + e; //$NON-NLS-1$
                    }
                    System.out.println("PROBE REPORT " + value); //$NON-NLS-1$
                    System.out.flush();
                }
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
