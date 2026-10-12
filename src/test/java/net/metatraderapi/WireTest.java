package net.metatraderapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;

/** The HTTP/1.1 transport: framing, keep-alive, no hidden resend. */
class WireTest {

    /** Scripted raw server: the function gets (connection number, request number on it) and returns raw bytes or null to drop. */
    static final class Raw implements AutoCloseable {
        final ServerSocket ss = new ServerSocket();
        final AtomicInteger conns = new AtomicInteger();
        final List<String> requests = new CopyOnWriteArrayList<>();
        final BiFunction<Integer, Integer, String> script;

        Raw(BiFunction<Integer, Integer, String> script) throws Exception {
            this.script = script;
            ss.bind(new InetSocketAddress("localhost", 0));
            Thread t = new Thread(() -> {
                while (!ss.isClosed()) {
                    try {
                        Socket s = ss.accept();
                        int n = conns.incrementAndGet();
                        Thread w = new Thread(() -> serve(s, n));
                        w.setDaemon(true);
                        w.start();
                    } catch (Exception e) {
                        return;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        void serve(Socket s, int conn) {
            try (s) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                OutputStream out = s.getOutputStream();
                for (int i = 1; ; i++) {
                    String first = in.readLine();
                    if (first == null) {
                        return;
                    }
                    String l;
                    int len = 0;
                    while ((l = in.readLine()) != null && !l.isEmpty()) {
                        if (l.toLowerCase().startsWith("content-length:")) {
                            len = Integer.parseInt(l.substring(15).trim());
                        }
                    }
                    char[] body = new char[len];
                    int off = 0;
                    while (off < len) {
                        off += in.read(body, off, len - off);
                    }
                    requests.add(first + (len > 0 ? " " + new String(body) : ""));
                    String resp = script.apply(conn, i);
                    if (resp == null) {
                        return;
                    }
                    boolean closeAfter = resp.startsWith("!");
                    out.write((closeAfter ? resp.substring(1) : resp).getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    if (closeAfter || resp.toLowerCase().contains("connection: close")) {
                        return; // "!" = keep-alive answer, then the server closes the idle connection
                    }
                }
            } catch (Exception ignored) {
                // closed
            }
        }

        URI uri(String path) {
            return URI.create("http://localhost:" + ss.getLocalPort() + path);
        }

        @Override
        public void close() throws Exception {
            ss.close();
        }
    }

    static Wire wire() throws Exception {
        return new Wire(SSLContext.getDefault(), null, Duration.ofSeconds(5));
    }

    static String ok(String body) {
        return "HTTP/1.1 200 OK\r\ncontent-type: application/json\r\ncontent-length: " + body.length() + "\r\n\r\n" + body;
    }

    @Test
    void chunkedAndUntilEofBodies() throws Exception {
        try (Raw r = new Raw((c, i) -> i == 1
                ? "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n4\r\n{\"a\"\r\n3;ext=1\r\n:1}\r\n0\r\nx-trailer: y\r\n\r\n"
                : "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n[1,2,3]")) {
            Wire w = wire();
            Wire.Response a = w.send("GET", r.uri("/a"), Map.of(), null, Duration.ofSeconds(5), true);
            assertEquals("{\"a\":1}", a.body);
            Wire.Response b = w.send("GET", r.uri("/b"), Map.of(), null, Duration.ofSeconds(5), true);
            assertEquals("[1,2,3]", b.body);
            assertEquals(1, r.conns.get(), "the chunked answer left the connection reusable");
        }
    }

    @Test
    void keepAliveIsReusedOnlyWhenAllowed() throws Exception {
        try (Raw r = new Raw((c, i) -> ok("{}"))) {
            Wire w = wire();
            for (int i = 0; i < 3; i++) {
                w.send("GET", r.uri("/read"), Map.of(), null, Duration.ofSeconds(5), true);
            }
            assertEquals(1, r.conns.get());
            w.send("GET", r.uri("/OrderSend"), Map.of(), null, Duration.ofSeconds(5), false);
            w.send("GET", r.uri("/OrderSend"), Map.of(), null, Duration.ofSeconds(5), false);
            assertEquals(3, r.conns.get(), "trades never use a pooled connection");
        }
    }

    @Test
    void staleIdleConnectionIsDetectedAndNotResent() throws Exception {
        try (Raw r = new Raw((c, i) -> c == 1 ? "!" + ok("{\"n\":1}") : ok("{\"n\":2}"))) {
            Wire w = wire();
            assertEquals("{\"n\":1}", w.send("GET", r.uri("/a"), Map.of(), null, Duration.ofSeconds(5), true).body);
            Thread.sleep(100); // the server has closed the idle connection by now
            assertEquals("{\"n\":2}", w.send("GET", r.uri("/b"), Map.of(), null, Duration.ofSeconds(5), true).body,
                    "the stale pooled connection was noticed before writing");
            assertEquals(2, r.conns.get());
            assertEquals(2, r.requests.size(), "each call was written once: " + r.requests);
        }
    }

    @Test
    void dropAfterSendIsAnIoErrorAndWrittenOnce() throws Exception {
        try (Raw r = new Raw((c, i) -> null)) {
            Wire w = wire();
            java.io.IOException e = assertThrows(java.io.IOException.class,
                    () -> w.send("GET", r.uri("/OrderClose"), Map.of(), null, Duration.ofSeconds(5), false));
            assertTrue(!(e instanceof Wire.NotSent), "it was written: not provably unsent");
            Thread.sleep(100);
            assertEquals(1, r.requests.size());
        }
    }

    @Test
    void connectFailureIsNotSent() throws Exception {
        assertThrows(Wire.NotSent.class, () -> wire().send("GET", URI.create("http://localhost:1/x"), Map.of(), null,
                Duration.ofSeconds(5), false));
    }

    @Test
    void timeoutIsReported() throws Exception {
        try (Raw r = new Raw((c, i) -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException ignored) {
                // test end
            }
            return ok("{}");
        })) {
            assertThrows(java.net.http.HttpTimeoutException.class, () -> wire().send("GET", r.uri("/slow"), Map.of(), null,
                    Duration.ofMillis(300), true));
        }
    }

    @Test
    void postBodyAndHeaders() throws Exception {
        try (Raw r = new Raw((c, i) -> ok("{\"ok\":true}"))) {
            Wire.Response resp = wire().send("POST", r.uri("/v1/seats"), Map.of("Authorization", "Bearer x"),
                    "{\"a\":1}".getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(5), false);
            assertEquals(200, resp.status);
            assertEquals("POST /v1/seats HTTP/1.1 {\"a\":1}", r.requests.get(0));
            assertEquals("application/json", resp.header("content-type"));
        }
    }
}
