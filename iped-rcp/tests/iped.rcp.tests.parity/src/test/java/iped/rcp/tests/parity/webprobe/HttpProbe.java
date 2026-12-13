package iped.rcp.tests.parity.webprobe;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpServer;

/**
 * Class of the probe bundle of {@code WebRuntimeProductTest} (task T128):
 * packed alone in a bundle without imports, it is defined by the class loader
 * of that bundle, so its reference to {@code com.sun.net.httpserver} resolves
 * the way a class of {@code iped.rcp.viewers} resolves it in the product —
 * through the boot delegation of the framework. It serves one request on
 * {@code 127.0.0.1} and reports what it saw, one {@code KEY value} per line.
 * No anonymous class: the bundle holds this class file only.
 */
public final class HttpProbe {

    private HttpProbe() {
    }

    /** Serves and fetches one page; returns the report lines. */
    public static String serve() throws Exception {
        HttpServer server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }), 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = "probe".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            HttpURLConnection connection = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/").toURL()
                    .openConnection();
            int code = connection.getResponseCode();
            String body = new String(connection.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            ClassLoader loader = HttpServer.class.getClassLoader();
            return "MODULE " + HttpServer.class.getModule().getName() + "\nLOADER "
                    + (loader == null ? "boot" : loader.getName()) + "\nPROBE-LOADER "
                    + HttpProbe.class.getClassLoader().getClass().getName() + "\nSERVED " + code + ' ' + body;
        } finally {
            server.stop(0);
        }
    }
}
