package net.metatraderapi;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/**
 * A minimal HTTP/1.1 client for the REST calls.
 *
 * <p>It exists for one reason: the JDK {@code HttpClient} silently re-sends a GET when the
 * connection fails before the first response byte, and every trade endpoint is a GET. Here a
 * request is written at most once. Failures before anything was written raise {@link NotSent};
 * anything later raises a plain {@link IOException} (the request may have been executed).
 *
 * <p>Idle keep-alive connections are reused for calls that allow it (never for trades); a pooled
 * connection is checked for a server-side close before reuse and dropped after 30 s idle.
 * Redirects are never followed.
 */
final class Wire {

    /** The request was provably not written (connect, proxy or TLS handshake failed). */
    static final class NotSent extends IOException {
        private static final long serialVersionUID = 1L;

        NotSent(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** A response: status, lower-case header names, body text (UTF-8). */
    static final class Response {
        final int status;
        final Map<String, List<String>> headers;
        final String body;
        final boolean lengthKnown;

        Response(int status, Map<String, List<String>> headers, String body, boolean lengthKnown) {
            this.status = status;
            this.headers = headers;
            this.body = body;
            this.lengthKnown = lengthKnown;
        }

        String header(String name) {
            List<String> v = headers.get(name);
            return v == null || v.isEmpty() ? null : v.get(0);
        }
    }

    private static final long MAX_IDLE_MS = 30_000;
    private static final int MAX_IDLE_PER_HOST = 8;
    private static final int MAX_HEADER_BYTES = 64 * 1024;

    private final SSLContext ssl;
    private final ProxySelector proxies;
    private final Duration connectTimeout;
    private final Map<String, Deque<Conn>> idle = new HashMap<>();

    Wire(SSLContext ssl, ProxySelector proxies, Duration connectTimeout) {
        this.ssl = ssl;
        this.proxies = proxies;
        this.connectTimeout = connectTimeout;
    }

    private static final class Conn {
        final Socket socket;
        final InputStream in;
        final OutputStream out;
        long idleSince;

        Conn(Socket socket) throws IOException {
            this.socket = socket;
            this.in = new java.io.BufferedInputStream(socket.getInputStream());
            this.out = new java.io.BufferedOutputStream(socket.getOutputStream());
        }

        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }

        /** True when the server has not closed this idle connection. */
        boolean alive() {
            try {
                if (socket.isClosed() || in.available() > 0) {
                    return false; // unexpected bytes on an idle connection: do not trust it
                }
                socket.setSoTimeout(1);
                in.read(); // returns a byte or EOF: either way the connection is unusable
                return false;
            } catch (SocketTimeoutException e) {
                return true; // nothing to read: still open
            } catch (IOException e) {
                return false;
            }
        }
    }

    Response send(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout, boolean reuse)
            throws IOException {
        long deadline = System.nanoTime() + timeout.toNanos();
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : (https ? 443 : 80);
        String key = (https ? "https://" : "http://") + host + ":" + port;

        Proxy proxy = pickProxy(uri);
        boolean viaPlainProxy = proxy != null && !https;
        Conn c = reuse && proxy == null ? takeIdle(key) : null;
        if (c == null) {
            c = open(uri, https, host, port, proxy, deadline);
        }

        StringBuilder head = new StringBuilder();
        String target = uri.getRawPath() + (uri.getRawQuery() != null ? "?" + uri.getRawQuery() : "");
        if (viaPlainProxy) {
            target = "http://" + hostHeader(host, port, false) + target;
        }
        head.append(method).append(' ').append(target).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(hostHeader(host, port, https)).append("\r\n");
        for (Map.Entry<String, String> h : headers.entrySet()) {
            head.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        }
        if (body != null || "POST".equals(method)) {
            head.append("Content-Length: ").append(body == null ? 0 : body.length).append("\r\n");
        }
        if (!reuse) {
            head.append("Connection: close\r\n");
        }
        head.append("\r\n");

        boolean ok = false;
        try {
            // From here on the request may reach the server.
            c.socket.setSoTimeout(remainingMs(deadline));
            c.out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (body != null) {
                c.out.write(body);
            }
            c.out.flush();
            Response r = readResponse(c, method, deadline);
            boolean keep = reuse && !"close".equalsIgnoreCase(r.header("connection")) && r.lengthKnown;
            if (keep) {
                giveBack(key, c);
            } else {
                c.close();
            }
            ok = true;
            return r;
        } catch (SocketTimeoutException e) {
            HttpTimeoutException t = new HttpTimeoutException("request timed out after " + timeout.toMillis() + " ms");
            t.initCause(e);
            throw t;
        } finally {
            if (!ok) {
                c.close();
            }
        }
    }

    private Proxy pickProxy(URI uri) {
        if (proxies == null) {
            return null;
        }
        List<Proxy> list;
        try {
            list = proxies.select(uri);
        } catch (RuntimeException e) {
            return null;
        }
        for (Proxy p : list) {
            if (p.type() == Proxy.Type.DIRECT) {
                return null;
            }
            if (p.type() == Proxy.Type.HTTP && p.address() instanceof InetSocketAddress) {
                return p;
            }
        }
        return null;
    }

    private Conn open(URI uri, boolean https, String host, int port, Proxy proxy, long deadline) throws NotSent {
        Socket raw = new Socket();
        try {
            InetSocketAddress target = proxy != null ? (InetSocketAddress) proxy.address() : new InetSocketAddress(host, port);
            if (target.isUnresolved() && proxy != null) {
                target = new InetSocketAddress(target.getHostString(), target.getPort());
            }
            int ct = (int) Math.min(connectTimeout.toMillis(), remainingMs(deadline));
            raw.connect(target, Math.max(1, ct));
            raw.setTcpNoDelay(true);
            raw.setSoTimeout(remainingMs(deadline));
            Socket s = raw;
            if (proxy != null && https) {
                tunnel(raw, host, port);
            }
            if (https) {
                SSLSocket t = (SSLSocket) ssl.getSocketFactory().createSocket(raw, host, port, true);
                SSLParameters p = t.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                t.setSSLParameters(p);
                t.setSoTimeout(remainingMs(deadline));
                t.startHandshake();
                s = t;
            }
            return new Conn(s);
        } catch (IOException e) {
            try {
                raw.close();
            } catch (IOException ignored) {
                // closing anyway
            }
            throw new NotSent("could not connect to " + host + ":" + port + ": " + e, e);
        }
    }

    private static void tunnel(Socket raw, String host, int port) throws IOException {
        OutputStream o = raw.getOutputStream();
        String hp = host + ":" + port;
        o.write(("CONNECT " + hp + " HTTP/1.1\r\nHost: " + hp + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        o.flush();
        InputStream in = raw.getInputStream();
        String status = readLine(in);
        if (status == null || !status.matches("HTTP/1\\.[01] 2\\d\\d.*")) {
            throw new IOException("proxy refused the tunnel: " + status);
        }
        String l;
        while ((l = readLine(in)) != null && !l.isEmpty()) {
            // skip proxy headers
        }
    }

    private Response readResponse(Conn c, String method, long deadline) throws IOException {
        while (true) {
            c.socket.setSoTimeout(remainingMs(deadline));
            String statusLine = readLine(c.in);
            if (statusLine == null) {
                throw new EOFException("connection closed before any response");
            }
            String[] parts = statusLine.split(" ", 3);
            if (parts.length < 2 || !parts[0].startsWith("HTTP/1.")) {
                throw new IOException("not an HTTP/1.x response: " + abbreviate(statusLine));
            }
            int status;
            try {
                status = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                throw new IOException("bad status line: " + abbreviate(statusLine));
            }
            Map<String, List<String>> headers = new LinkedHashMap<>();
            String l;
            int total = 0;
            while ((l = readLine(c.in)) != null && !l.isEmpty()) {
                total += l.length();
                if (total > MAX_HEADER_BYTES) {
                    throw new IOException("response headers too large");
                }
                int i = l.indexOf(':');
                if (i > 0) {
                    headers.computeIfAbsent(l.substring(0, i).trim().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                            .add(l.substring(i + 1).trim());
                }
            }
            if (l == null) {
                throw new EOFException("connection closed inside the response headers");
            }
            if (status >= 100 && status < 200) {
                continue; // interim response
            }
            byte[] body;
            boolean lengthKnown = true;
            String te = first(headers, "transfer-encoding");
            String cl = first(headers, "content-length");
            if ("HEAD".equals(method) || status == 204 || status == 304) {
                body = new byte[0];
            } else if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
                body = readChunked(c, deadline);
            } else if (cl != null) {
                long n;
                try {
                    n = Long.parseLong(cl.trim());
                } catch (NumberFormatException e) {
                    throw new IOException("bad content-length: " + abbreviate(cl));
                }
                if (n < 0 || n > 64L * 1024 * 1024) {
                    throw new IOException("response too large: " + n + " bytes");
                }
                body = readN(c, (int) n, deadline);
            } else {
                body = readToEof(c, deadline);
                lengthKnown = false;
            }
            Map<String, List<String>> frozen = new LinkedHashMap<>();
            headers.forEach((k, v) -> frozen.put(k, Collections.unmodifiableList(v)));
            return new Response(status, Collections.unmodifiableMap(frozen), new String(body, StandardCharsets.UTF_8),
                    lengthKnown);
        }
    }

    private static String first(Map<String, List<String>> h, String k) {
        List<String> v = h.get(k);
        return v == null || v.isEmpty() ? null : v.get(0);
    }

    private static byte[] readN(Conn c, int n, long deadline) throws IOException {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            c.socket.setSoTimeout(remainingMs(deadline));
            int r = c.in.read(b, off, n - off);
            if (r < 0) {
                throw new EOFException("connection closed inside the response body");
            }
            off += r;
        }
        return b;
    }

    private static byte[] readChunked(Conn c, long deadline) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            c.socket.setSoTimeout(remainingMs(deadline));
            String size = readLine(c.in);
            if (size == null) {
                throw new EOFException("connection closed inside a chunked body");
            }
            int semi = size.indexOf(';');
            int n;
            try {
                n = Integer.parseInt((semi >= 0 ? size.substring(0, semi) : size).trim(), 16);
            } catch (NumberFormatException e) {
                throw new IOException("bad chunk size: " + abbreviate(size));
            }
            if (n < 0 || out.size() + (long) n > 64L * 1024 * 1024) {
                throw new IOException("response too large");
            }
            if (n == 0) {
                String l;
                while ((l = readLine(c.in)) != null && !l.isEmpty()) {
                    // trailers
                }
                return out.toByteArray();
            }
            out.write(readN(c, n, deadline));
            readLine(c.in); // CRLF after the chunk
        }
    }

    private static byte[] readToEof(Conn c, long deadline) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        while (true) {
            c.socket.setSoTimeout(remainingMs(deadline));
            int r = c.in.read(buf);
            if (r < 0) {
                return out.toByteArray();
            }
            out.write(buf, 0, r);
            if (out.size() > 64 * 1024 * 1024) {
                throw new IOException("response too large");
            }
        }
    }

    /** One line without CR/LF, or {@code null} at EOF before any byte. */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(64);
        int ch;
        boolean any = false;
        while ((ch = in.read()) != -1) {
            any = true;
            if (ch == '\n') {
                break;
            }
            if (ch != '\r') {
                b.write(ch);
            }
            if (b.size() > MAX_HEADER_BYTES) {
                throw new IOException("line too long");
            }
        }
        if (!any) {
            return null;
        }
        return b.toString(StandardCharsets.ISO_8859_1);
    }

    private static int remainingMs(long deadline) throws SocketTimeoutException {
        long ms = (deadline - System.nanoTime()) / 1_000_000L;
        if (ms <= 0) {
            throw new SocketTimeoutException("deadline reached");
        }
        return (int) Math.min(Integer.MAX_VALUE, ms);
    }

    private static String hostHeader(String host, int port, boolean https) {
        String h = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        boolean dflt = (https && port == 443) || (!https && port == 80);
        return dflt ? h : h + ":" + port;
    }

    private static String abbreviate(String s) {
        return s.length() > 80 ? s.substring(0, 80) + "..." : s;
    }

    private synchronized Conn takeIdle(String key) {
        Deque<Conn> q = idle.get(key);
        long now = System.nanoTime();
        while (q != null && !q.isEmpty()) {
            Conn c = q.pollFirst();
            if ((now - c.idleSince) / 1_000_000L < MAX_IDLE_MS && c.alive()) {
                return c;
            }
            c.close();
        }
        return null;
    }

    private synchronized void giveBack(String key, Conn c) {
        c.idleSince = System.nanoTime();
        Deque<Conn> q = idle.computeIfAbsent(key, k -> new ArrayDeque<>());
        q.addFirst(c);
        while (q.size() > MAX_IDLE_PER_HOST) {
            q.pollLast().close();
        }
    }
}
