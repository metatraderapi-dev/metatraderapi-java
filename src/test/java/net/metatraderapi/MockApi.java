package net.metatraderapi;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Local HTTP server that replays scripted responses and records every request. */
final class MockApi implements AutoCloseable {

    record Resp(int status, String body, Map<String, String> headers) {
    }

    record Req(String method, String path, Map<String, String> query, Map<String, List<String>> headers, String body) {
        String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name)) {
                    return e.getValue().get(0);
                }
            }
            return null;
        }
    }

    private final HttpServer server;
    private final Map<String, Deque<Resp>> scripts = new HashMap<>();
    private final Map<String, Resp> sticky = new HashMap<>();
    final List<Req> requests = Collections.synchronizedList(new ArrayList<>());

    MockApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    String baseUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    /** Queue one response for a path (consumed in order). */
    synchronized MockApi enqueue(String path, int status, String body, String... headerPairs) {
        scripts.computeIfAbsent(path, k -> new ArrayDeque<>()).add(new Resp(status, body, pairs(headerPairs)));
        return this;
    }

    /** Response used for a path whenever its queue is empty. */
    synchronized MockApi always(String path, int status, String body, String... headerPairs) {
        sticky.put(path, new Resp(status, body, pairs(headerPairs)));
        return this;
    }

    private static Map<String, String> pairs(String[] kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    List<Req> requestsTo(String path) {
        synchronized (requests) {
            return requests.stream().filter(r -> r.path().equals(path)).toList();
        }
    }

    Req last() {
        synchronized (requests) {
            return requests.get(requests.size() - 1);
        }
    }

    private synchronized Resp next(String path) {
        Deque<Resp> q = scripts.get(path);
        if (q != null && !q.isEmpty()) {
            return q.poll();
        }
        Resp s = sticky.get(path);
        return s != null ? s : new Resp(404, "{\"message\":\"Route GET:" + path + " not found\",\"error\":\"Not Found\",\"statusCode\":404}",
                Map.of("content-type", "application/json"));
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        Map<String, String> q = new LinkedHashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw != null) {
            for (String kv : raw.split("&")) {
                int i = kv.indexOf('=');
                String k = URLDecoder.decode(i < 0 ? kv : kv.substring(0, i), StandardCharsets.UTF_8);
                String v = i < 0 ? "" : URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8);
                q.put(k, v);
            }
        }
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Req(ex.getRequestMethod(), path, q, new HashMap<>(ex.getRequestHeaders()), body));
        Resp r = next(path);
        byte[] out = r.body().getBytes(StandardCharsets.UTF_8);
        boolean hasType = r.headers().keySet().stream().anyMatch(h -> h.equalsIgnoreCase("content-type"));
        if (!hasType) {
            ex.getResponseHeaders().add("content-type", "application/json; charset=utf-8");
        }
        r.headers().forEach((k, v) -> ex.getResponseHeaders().add(k, v));
        ex.getResponseHeaders().add("x-ratelimit-limit", "40");
        ex.getResponseHeaders().add("x-ratelimit-remaining", "39");
        ex.sendResponseHeaders(r.status(), out.length == 0 ? -1 : out.length);
        if (out.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        }
        ex.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** Sleeper that records waits instead of sleeping. */
    static class RecordingSleeper implements Sleeper {
        final List<Duration> waits = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void sleep(Duration d) {
            waits.add(d);
        }
    }
}
