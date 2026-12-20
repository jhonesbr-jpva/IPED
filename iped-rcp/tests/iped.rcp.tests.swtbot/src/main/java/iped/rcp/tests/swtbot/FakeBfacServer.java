package iped.rcp.tests.swtbot;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A BFAC backend on the loopback for the tests of the BFAC client (task
 * T114): every endpoint {@code iped.bfac.api.BfacApiClient} calls, in memory,
 * with the records the tests check and the failure modes they need. Never a
 * real server: the tests reach only {@code 127.0.0.1}.
 *
 * <p>
 * Endpoints (paths of {@code BfacApiClient}): {@code POST api/auth/token}
 * (form; {@link #USER}/{@link #PASSWORD} only), {@code POST
 * api/auth/users/renew_token}, {@code GET api/auth/users/me}, {@code GET
 * api/v1/categories/}, {@code GET api/v1/submissions/?closed=..}, {@code POST
 * api/v1/submissions/}, {@code POST api/v1/submissions/{id}/files/hashes} and
 * {@code .../hashes_batched}, {@code GET api/v1/file-transfer/{id}/status},
 * {@code POST api/v1/file-transfer/status-batch}, {@code POST
 * api/v1/file-transfer/{id}/upload-segment?offset=..&segment_size=..},
 * {@code POST api/v1/file-transfer/upload-segments-batch} (multipart: the
 * manifest and the payload) and any other {@code GET} (the reachability check
 * of the client, any answer). Every authenticated call wants a token this
 * server gave; {@link #unauthorized} makes an endpoint answer 401.
 *
 * <p>
 * A copy of the {@code FakeBfacServer} of the parity harness
 * ({@code iped.rcp.core.bfac}, the unit of {@code BfacSubmissionJob}): the two
 * test modules share no code.
 */
final class FakeBfacServer implements AutoCloseable {

    static final String USER = "t114-user";
    static final String PASSWORD = "t114-password";

    /** Names of the endpoints, for {@link #unauthorized} and the counts. */
    static final String LOGIN = "login";
    static final String RENEW = "renew";
    static final String ME = "me";
    static final String CATEGORIES = "categories";
    static final String SUBMISSIONS = "submissions";
    static final String CREATE = "create";
    static final String HASHES = "hashes";
    static final String HASHES_BATCHED = "hashes_batched";
    static final String STATUS = "status";
    static final String STATUS_BATCH = "status-batch";
    static final String SEGMENT = "upload-segment";
    static final String SEGMENTS_BATCH = "upload-segments-batch";
    static final String REACHABILITY = "reachability";

    private static final Gson GSON = new Gson();
    private static final Pattern PART_NAME = Pattern.compile("[;\\s]name=\"([^\"]+)\"");

    private final HttpServer server;
    private final ExecutorService executor;
    private final AtomicInteger tokens = new AtomicInteger();
    private final Set<String> validTokens = ConcurrentHashMap.newKeySet();
    private final AtomicInteger submissionIds = new AtomicInteger(500);
    private final AtomicInteger fileIds = new AtomicInteger(9000);

    /** Endpoints that answer 401 whatever the token. */
    final Set<String> unauthorized = ConcurrentHashMap.newKeySet();
    /** The batch of hashes, counted from 0, from which {@code hashes_batched} answers 401; -1 never. */
    volatile int unauthorizedFromHashBatch = -1;
    /** The segment, counted from 0, from which {@code upload-segment} answers 401; -1 never. */
    volatile int unauthorizedFromSegment = -1;
    /** The segment size the backend announces. */
    volatile int segmentSize = 16 * 1024;
    /** A pause before answering each segment. */
    volatile long segmentDelayMillis;
    /** When set, each segment waits for it (at most 60 s) before it is answered. */
    volatile CountDownLatch segmentGate;
    /** When set, each batch of hashes waits for it (at most 60 s) before it is answered. */
    volatile CountDownLatch hashGate;
    /** Whether the backend already has the file of a hash (its {@code has_file}). */
    volatile Predicate<JsonObject> hasFile = hash -> false;

    /** The categories and the open submissions of the backend. */
    final List<JsonObject> categories = new ArrayList<>();
    final List<JsonObject> openSubmissions = new ArrayList<>();

    /** What the clients asked: one line per request ({@code METHOD path}). */
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();
    /** The submissions created (their JSON). */
    final List<JsonObject> created = Collections.synchronizedList(new ArrayList<>());
    /** The sizes of the batches of hashes, in order, and the submission of each. */
    final List<Integer> hashBatchSizes = Collections.synchronizedList(new ArrayList<>());
    final List<Integer> hashBatchSubmissions = Collections.synchronizedList(new ArrayList<>());
    /** Every hash received, in order, and the hash of each file id. */
    final List<JsonObject> hashes = Collections.synchronizedList(new ArrayList<>());
    final Map<Integer, JsonObject> fileHashes = new ConcurrentHashMap<>();
    /** The file ids of each {@code status-batch} and of each {@code upload-segments-batch}. */
    final List<List<Integer>> statusBatches = Collections.synchronizedList(new ArrayList<>());
    final List<List<Integer>> segmentBatches = Collections.synchronizedList(new ArrayList<>());
    /** The segments received ({@code fileId@offset}), in order. */
    final List<String> segments = Collections.synchronizedList(new ArrayList<>());
    private final Map<Integer, byte[]> contents = new ConcurrentHashMap<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger peakInFlight = new AtomicInteger();
    private final AtomicInteger segmentCount = new AtomicInteger();
    private final AtomicInteger hashBatchCount = new AtomicInteger();

    private FakeBfacServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        AtomicInteger threads = new AtomicInteger();
        executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "t114-fake-bfac-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        categories.add(category(1, "Malware", "Malicious files"));
        categories.add(category(2, "Known good", "Known files"));
        categories.add(category(3, "CSAM", "Material"));
        openSubmissions.add(submission(41, "Operation T114 A", "Known good"));
        openSubmissions.add(submission(42, "Operation T114 B", "Malware"));
    }

    /** A server on an ephemeral port of the loopback. */
    static FakeBfacServer start() throws IOException {
        FakeBfacServer fake = new FakeBfacServer();
        fake.server.start();
        return fake;
    }

    /** The base URL of the server, on the loopback. */
    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    int count(String endpoint) {
        AtomicInteger count = counts.get(endpoint);
        return count == null ? 0 : count.get();
    }

    /** The most segments answered at the same time. */
    int peakInFlight() {
        return peakInFlight.get();
    }

    /** The segments in flight now. */
    int inFlight() {
        return inFlight.get();
    }

    int segmentCount() {
        return segmentCount.get();
    }

    /** What was uploaded of a file, from offset 0. */
    byte[] content(int fileId) {
        byte[] content = contents.get(fileId);
        return content == null ? new byte[0] : content.clone();
    }

    /** Forgets the records of the earlier requests and turns the failure modes off. */
    void reset() {
        unauthorized.clear();
        unauthorizedFromHashBatch = -1;
        unauthorizedFromSegment = -1;
        segmentSize = 16 * 1024;
        segmentDelayMillis = 0;
        segmentGate = null;
        hashGate = null;
        hasFile = hash -> false;
        requests.clear();
        counts.clear();
        created.clear();
        hashBatchSizes.clear();
        hashBatchSubmissions.clear();
        hashes.clear();
        fileHashes.clear();
        statusBatches.clear();
        segmentBatches.clear();
        segments.clear();
        contents.clear();
        inFlight.set(0);
        peakInFlight.set(0);
        segmentCount.set(0);
        hashBatchCount.set(0);
    }

    @Override
    public void close() {
        CountDownLatch gate = segmentGate;
        if (gate != null) {
            gate.countDown();
        }
        CountDownLatch hashWait = hashGate;
        if (hashWait != null) {
            hashWait.countDown();
        }
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            URI uri = exchange.getRequestURI();
            String path = uri.getPath();
            String method = exchange.getRequestMethod();
            requests.add(method + " " + path);
            byte[] body = exchange.getRequestBody().readAllBytes();
            if ("POST".equals(method) && path.equals("/api/auth/token")) {
                login(exchange, body);
            } else if (path.startsWith("/api/")) {
                api(exchange, method, path, uri.getRawQuery(), body);
            } else {
                // the reachability check: any answer
                counted(REACHABILITY);
                send(exchange, 200, "text/plain", "BFAC fake".getBytes(StandardCharsets.UTF_8));
            }
        } catch (RuntimeException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            send(exchange, 500, "application/json", json(error(String.valueOf(e))));
        } finally {
            exchange.close();
        }
    }

    private void login(HttpExchange exchange, byte[] body) throws IOException {
        counted(LOGIN);
        Map<String, String> form = query(new String(body, StandardCharsets.UTF_8));
        if (unauthorized.contains(LOGIN) || !USER.equals(form.get("username"))
                || !PASSWORD.equals(form.get("password"))) {
            send(exchange, 401, "application/json", json(error("Invalid credentials")));
            return;
        }
        sendJson(exchange, 200, token());
    }

    private void api(HttpExchange exchange, String method, String path, String query, byte[] body)
            throws IOException, InterruptedException {
        String endpoint = endpoint(method, path);
        counted(endpoint);
        if (!authorized(exchange) || unauthorized.contains(endpoint)) {
            send(exchange, 401, "application/json", json(error("Not authenticated")));
            return;
        }
        switch (endpoint) {
            case RENEW -> sendJson(exchange, 200, token());
            case ME -> {
                JsonObject me = new JsonObject();
                me.addProperty("username", USER);
                sendJson(exchange, 200, me);
            }
            case CATEGORIES -> {
                JsonObject answer = new JsonObject();
                answer.add("data", array(categories));
                sendJson(exchange, 200, answer);
            }
            case SUBMISSIONS -> {
                JsonObject answer = new JsonObject();
                answer.add("data", array(openSubmissions));
                JsonObject pagination = new JsonObject();
                pagination.addProperty("limit", 100);
                pagination.addProperty("has_more", false);
                pagination.addProperty("cursor_field", "created_at");
                JsonObject meta = new JsonObject();
                meta.add("pagination", pagination);
                answer.add("meta", meta);
                sendJson(exchange, 200, answer);
            }
            case CREATE -> {
                JsonObject submission = parse(body);
                created.add(submission);
                JsonObject data = new JsonObject();
                data.addProperty("id", submissionIds.incrementAndGet());
                JsonObject answer = new JsonObject();
                answer.add("data", data);
                sendJson(exchange, 201, answer);
            }
            case HASHES -> {
                JsonObject hash = parse(body);
                JsonObject answer = new JsonObject();
                answer.add("data", received(hash));
                sendJson(exchange, 200, answer);
            }
            case HASHES_BATCHED -> hashesBatched(exchange, path, body);
            case STATUS -> sendJson(exchange, 200, status(fileId(path)));
            case STATUS_BATCH -> {
                List<Integer> ids = new ArrayList<>();
                JsonArray items = new JsonArray();
                for (JsonElement id : parse(body).getAsJsonArray("file_ids")) {
                    int fileId = id.getAsInt();
                    ids.add(fileId);
                    JsonObject item = new JsonObject();
                    item.addProperty("file_id", fileId);
                    boolean found = fileHashes.containsKey(fileId);
                    item.addProperty("found", found);
                    item.addProperty("status_code", found ? 200 : 404);
                    if (found) {
                        item.add("status", status(fileId));
                    }
                    items.add(item);
                }
                statusBatches.add(ids);
                JsonObject answer = new JsonObject();
                answer.add("items", items);
                sendJson(exchange, 200, answer);
            }
            case SEGMENT -> segment(exchange, path, query, body);
            case SEGMENTS_BATCH -> segmentsBatch(exchange, body);
            default -> send(exchange, 404, "application/json", json(error("No such endpoint: " + path)));
        }
    }

    private void hashesBatched(HttpExchange exchange, String path, byte[] body) throws IOException, InterruptedException {
        int batch = hashBatchCount.getAndIncrement();
        CountDownLatch gate = hashGate;
        if (gate != null) {
            gate.await(60, TimeUnit.SECONDS);
        }
        if (unauthorizedFromHashBatch >= 0 && batch >= unauthorizedFromHashBatch) {
            send(exchange, 401, "application/json", json(error("Token expired")));
            return;
        }
        JsonArray fileData = parse(body).getAsJsonArray("file_data");
        hashBatchSizes.add(fileData.size());
        hashBatchSubmissions.add(Integer.parseInt(path.split("/")[4]));
        JsonArray data = new JsonArray();
        for (JsonElement element : fileData) {
            data.add(received(element.getAsJsonObject()));
        }
        JsonObject answer = new JsonObject();
        answer.add("data", data);
        sendJson(exchange, 200, answer);
    }

    /** A hash received: a new file id and whether the backend has the file. */
    private JsonObject received(JsonObject hash) {
        hashes.add(hash);
        int fileId = fileIds.incrementAndGet();
        fileHashes.put(fileId, hash);
        JsonObject data = new JsonObject();
        data.addProperty("id", fileId);
        data.addProperty("has_file", hasFile.test(hash));
        return data;
    }

    private void segment(HttpExchange exchange, String path, String query, byte[] body)
            throws IOException, InterruptedException {
        int index = segmentCount.getAndIncrement();
        int now = inFlight.incrementAndGet();
        peakInFlight.accumulateAndGet(now, Math::max);
        try {
            CountDownLatch gate = segmentGate;
            if (gate != null) {
                gate.await(60, TimeUnit.SECONDS);
            }
            long delay = segmentDelayMillis;
            if (delay > 0) {
                Thread.sleep(delay);
            }
            if (unauthorizedFromSegment >= 0 && index >= unauthorizedFromSegment) {
                send(exchange, 401, "application/json", json(error("Token expired")));
                return;
            }
            int fileId = fileId(path);
            long offset = Long.parseLong(query(query).get("offset"));
            write(fileId, offset, body);
            segments.add(fileId + "@" + offset);
            sendJson(exchange, 200, status(fileId));
        } finally {
            inFlight.decrementAndGet();
        }
    }

    private void segmentsBatch(HttpExchange exchange, byte[] body) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        String boundary = contentType.substring(contentType.indexOf("boundary=") + "boundary=".length());
        Map<String, byte[]> parts = multipart(body, boundary);
        JsonObject manifest = parse(parts.get("manifest"));
        byte[] payload = parts.get("payload");
        List<Integer> ids = new ArrayList<>();
        JsonArray items = new JsonArray();
        for (JsonElement element : manifest.getAsJsonArray("items")) {
            JsonObject entry = element.getAsJsonObject();
            int fileId = entry.get("file_id").getAsInt();
            int payloadOffset = entry.get("payload_offset").getAsInt();
            int length = entry.get("length").getAsInt();
            byte[] data = new byte[length];
            System.arraycopy(payload, payloadOffset, data, 0, length);
            write(fileId, entry.get("offset").getAsLong(), data);
            ids.add(fileId);
            JsonObject item = new JsonObject();
            item.addProperty("file_id", fileId);
            item.addProperty("success", true);
            item.addProperty("status_code", 200);
            item.add("status", status(fileId));
            items.add(item);
        }
        segmentBatches.add(ids);
        JsonObject answer = new JsonObject();
        answer.add("items", items);
        sendJson(exchange, 200, answer);
    }

    private synchronized void write(int fileId, long offset, byte[] data) {
        byte[] current = contents.getOrDefault(fileId, new byte[0]);
        int end = (int) offset + data.length;
        byte[] next = current.length >= end ? current : java.util.Arrays.copyOf(current, end);
        System.arraycopy(data, 0, next, (int) offset, data.length);
        contents.put(fileId, next);
    }

    private JsonObject status(int fileId) {
        JsonObject hash = fileHashes.get(fileId);
        long total = hash == null ? 0 : hash.get("file_size").getAsLong();
        long uploaded = contents.getOrDefault(fileId, new byte[0]).length;
        JsonObject status = new JsonObject();
        status.addProperty("total_size", total);
        status.addProperty("uploaded_size", uploaded);
        status.addProperty("segment_size", segmentSize);
        status.addProperty("is_complete", total > 0 && uploaded >= total);
        return status;
    }

    private JsonObject token() {
        String token = "t114-token-" + tokens.incrementAndGet();
        validTokens.add(token);
        JsonObject answer = new JsonObject();
        answer.addProperty("access_token", token);
        answer.addProperty("token_type", "bearer");
        return answer;
    }

    private boolean authorized(HttpExchange exchange) {
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        return header != null && header.startsWith("Bearer ") && validTokens.contains(header.substring(7));
    }

    private static String endpoint(String method, String path) {
        if (path.equals("/api/auth/users/renew_token")) {
            return RENEW;
        }
        if (path.equals("/api/auth/users/me")) {
            return ME;
        }
        if (path.equals("/api/v1/categories/")) {
            return CATEGORIES;
        }
        if (path.equals("/api/v1/submissions/")) {
            return "POST".equals(method) ? CREATE : SUBMISSIONS;
        }
        if (path.endsWith("/files/hashes_batched")) {
            return HASHES_BATCHED;
        }
        if (path.endsWith("/files/hashes")) {
            return HASHES;
        }
        if (path.equals("/api/v1/file-transfer/status-batch")) {
            return STATUS_BATCH;
        }
        if (path.equals("/api/v1/file-transfer/upload-segments-batch")) {
            return SEGMENTS_BATCH;
        }
        if (path.endsWith("/upload-segment")) {
            return SEGMENT;
        }
        if (path.endsWith("/status")) {
            return STATUS;
        }
        return path;
    }

    private void counted(String endpoint) {
        counts.computeIfAbsent(endpoint, name -> new AtomicInteger()).incrementAndGet();
    }

    private static int fileId(String path) {
        // /api/v1/file-transfer/{id}/...
        return Integer.parseInt(path.split("/")[4]);
    }

    /** The parts of a multipart body by name. */
    private static Map<String, byte[]> multipart(byte[] body, String boundary) {
        byte[] delimiter = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        Map<String, byte[]> parts = new HashMap<>();
        int start = indexOf(body, delimiter, 0);
        while (start >= 0) {
            int headersStart = start + delimiter.length + 2; // CRLF after the delimiter
            if (headersStart > body.length || body[start + delimiter.length] == '-') {
                break;
            }
            int headersEnd = indexOf(body, "\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1), headersStart);
            String headers = new String(body, headersStart, headersEnd - headersStart, StandardCharsets.UTF_8);
            int contentStart = headersEnd + 4;
            int next = indexOf(body, delimiter, contentStart);
            int contentEnd = next - 2; // CRLF before the delimiter
            // the name of the part, not the filename of the payload part
            Matcher matcher = PART_NAME.matcher(headers);
            String name = matcher.find() ? matcher.group(1) : headers;
            byte[] content = new byte[contentEnd - contentStart];
            System.arraycopy(body, contentStart, content, 0, content.length);
            parts.put(name, content);
            start = next;
        }
        return parts;
    }

    private static int indexOf(byte[] data, byte[] pattern, int from) {
        outer: for (int i = Math.max(0, from); i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static Map<String, String> query(String query) {
        Map<String, String> values = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return values;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = equals < 0 ? "" : URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
            values.put(key, value);
        }
        return values;
    }

    private static JsonObject parse(byte[] body) {
        return GSON.fromJson(new String(body, StandardCharsets.UTF_8), JsonObject.class);
    }

    private static JsonArray array(List<JsonObject> objects) {
        JsonArray array = new JsonArray();
        synchronized (objects) {
            for (JsonObject object : objects) {
                array.add(object);
            }
        }
        return array;
    }

    static JsonObject category(int id, String name, String description) {
        JsonObject category = new JsonObject();
        category.addProperty("id", id);
        category.addProperty("name", name);
        category.addProperty("description", description);
        category.addProperty("ignorable", false);
        category.addProperty("alert", false);
        return category;
    }

    static JsonObject submission(int id, String name, String categoryName) {
        JsonObject submission = new JsonObject();
        submission.addProperty("id", id);
        submission.addProperty("name", name);
        submission.addProperty("category_name", categoryName);
        submission.addProperty("vote_count", 0);
        submission.addProperty("closed", false);
        submission.addProperty("created_at", "2026-12-20T10:00:00");
        return submission;
    }

    private static JsonObject error(String detail) {
        JsonObject error = new JsonObject();
        error.addProperty("detail", detail);
        return error;
    }

    private static byte[] json(JsonObject object) {
        return GSON.toJson(object).getBytes(StandardCharsets.UTF_8);
    }

    private static void sendJson(HttpExchange exchange, int status, JsonObject object) throws IOException {
        send(exchange, status, "application/json", json(object));
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }
}
