package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import net.metatraderapi.model.Json;

/** HTTP transport with the documented retry policy. Shared by both clients. */
final class HttpCore {

    /** How a call may be retried. */
    enum Kind {
        /** Reads: retry 429 (except the auth block), 500, 503 and the CDN's 520-524. */
        READ,
        /** Trades: retry only when the error proves the request was never sent. */
        TRADE,
        /** Provisioning: retry only 429 {@code RATE_LIMITED}. */
        PROVISIONING
    }

    static final String VERSION = "1.0.0";
    static final String USER_AGENT = "metatraderapi-java/" + VERSION;
    static final int MAX_WAIT_SECONDS = 30;
    /** A read can take about 65 s (the API retries a timed-out read once). */
    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(75);

    final String baseUrl;
    final HttpClient http;
    /** REST transport (see {@link Wire}); {@link #http} is used for the WebSocket. */
    final Wire wire;
    final Duration timeout;
    final int maxRetries;
    final Sleeper sleeper;

    HttpCore(String baseUrl, HttpClient http, Duration timeout, int maxRetries, Sleeper sleeper) {
        String b = baseUrl == null ? MetaTraderApi.DEFAULT_BASE_URL : baseUrl.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        if (!b.startsWith("https://") && !b.startsWith("http://")) {
            throw new IllegalArgumentException("baseUrl must start with https:// or http://");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
        this.baseUrl = b;
        // Plain http (local proxies, tests): HTTP/1.1, no h2c upgrade attempt. https: HTTP/2 via ALPN.
        this.http = http != null ? http : HttpClient.newBuilder()
                .version(b.startsWith("https://") ? HttpClient.Version.HTTP_2 : HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.timeout = timeout != null ? timeout : DEFAULT_TIMEOUT;
        this.maxRetries = maxRetries;
        this.sleeper = sleeper != null ? sleeper : Sleeper.SYSTEM;
        javax.net.ssl.SSLContext ctx = this.http.sslContext();
        if (ctx == null) {
            try {
                ctx = javax.net.ssl.SSLContext.getDefault();
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException("no TLS available", e);
            }
        }
        this.wire = new Wire(ctx, this.http.proxy().orElse(null), this.http.connectTimeout().orElse(Duration.ofSeconds(10)));
    }

    static String query(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            sb.append(sb.length() == 0 ? '?' : '&')
                    .append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        return sb.toString();
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * Sends a request and returns the parsed JSON body of a 2xx answer.
     *
     * @param method   GET, POST or DELETE
     * @param path     path starting with "/"
     * @param params   query parameters (may be empty)
     * @param jsonBody request body or {@code null}
     * @param headers  auth headers
     */
    JsonNode send(String method, String path, Map<String, String> params, JsonNode jsonBody,
                  Map<String, String> headers, Kind kind) {
        URI uri = URI.create(baseUrl + path + query(params));
        int attempt = 0;
        while (true) {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Accept", "application/json");
            h.put("User-Agent", USER_AGENT);
            headers.forEach(h::put);
            byte[] bytes = null;
            if (jsonBody != null) {
                h.put("Content-Type", "application/json");
                bytes = jsonBody.toString().getBytes(StandardCharsets.UTF_8);
            }
            // Pooled connections only for GETs that are not trades; every request is written at most once.
            boolean reuse = "GET".equals(method) && kind != Kind.TRADE;
            Wire.Response resp;
            try {
                resp = wire.send(method, uri, h, bytes, timeout, reuse);
            } catch (IOException e) {
                throw transportError(path, e, kind);
            }
            lastHeaders.set(resp.headers);

            int status = resp.status;
            String text = resp.body == null ? "" : resp.body;
            JsonNode parsed = parse(text);

            if (status >= 200 && status < 300) {
                if (parsed != null) {
                    return parsed;
                }
                return text.isEmpty() ? Json.MAPPER.nullNode() : TextNode.valueOf(text);
            }

            ApiException err = toException(status, parsed, text,
                    retryAfterHeader(resp.header("retry-after")), path, kind);
            if (attempt < maxRetries && shouldRetry(err, kind)) {
                Duration wait = waitFor(err, attempt);
                if (wait != null) {
                    attempt++;
                    try {
                        sleeper.sleep(wait);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw err;
                    }
                    continue;
                }
            }
            throw err;
        }
    }

    /** Response headers of the last completed call on this thread (immutable, lower-case names). */
    final ThreadLocal<Map<String, java.util.List<String>>> lastHeaders = ThreadLocal.withInitial(Map::of);

    /**
     * A network failure. On a trade, anything but a failed connect means the request may have
     * reached the API: {@link RequestTimeoutException} (status 0), never retried.
     */
    static MetaTraderApiException transportError(String path, IOException e, Kind kind) {
        boolean notSent = e instanceof Wire.NotSent;
        if (kind == Kind.TRADE && !notSent) {
            RequestTimeoutException t = new RequestTimeoutException(0, null,
                    "network error after the request was sent (it may have been executed): " + e.getClass().getSimpleName(),
                    null, "", null, path);
            t.initCause(e);
            return t;
        }
        return new TransportException(path, e);
    }

    static JsonNode parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Json.MAPPER.readTree(text);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** True for the CDN statuses 520-524 (HTML body, not from the API itself). */
    static boolean isCdn(int status) {
        return status >= 520 && status <= 524;
    }

    /** The documented retry decision (docs/errors.md), plus the SDK's provisioning rule. */
    static boolean shouldRetry(ApiException e, Kind kind) {
        int s = e.status();
        if (e.isAuthFlood()) {
            return false;
        }
        switch (kind) {
            case READ:
                return s == 429 || s == 500 || s == 503 || isCdn(s);
            case TRADE:
                return (s == 429 || s == 503) && e.isNotSent();
            case PROVISIONING:
                return s == 429 && Errors.RATE_LIMITED.equals(e.code());
            default:
                return false;
        }
    }

    /**
     * Retry-After (or retryAfterSeconds) when given, else 1, 2, 4 ... seconds. Returns {@code null}
     * (do not retry) when the server asks for a wait longer than {@link #MAX_WAIT_SECONDS}.
     */
    static Duration waitFor(ApiException e, int attempt) {
        Integer ra = e.retryAfterSeconds();
        if (ra != null) {
            if (ra > MAX_WAIT_SECONDS) {
                return null;
            }
            return Duration.ofSeconds(Math.max(0, ra));
        }
        long s = Math.min(MAX_WAIT_SECONDS, 1L << Math.min(attempt, 5));
        return Duration.ofSeconds(s);
    }

    static ApiException toException(int status, JsonNode body, String raw, Integer retryAfterHeader,
                                    String path, Kind kind) {
        String code = null;
        String msg = null;
        Integer bodyRetry = null;
        if (body != null && body.isObject()) {
            JsonNode ev = body.get("error");
            code = ev != null && ev.isTextual() ? ev.asText() : null;
            msg = Json.text(body, "message");
            JsonNode br = body.get("retryAfterSeconds");
            bodyRetry = br != null && br.isNumber() && br.doubleValue() >= 0 && br.doubleValue() <= Integer.MAX_VALUE
                    ? (int) Math.ceil(br.doubleValue()) : null;
        }
        Integer retry = retryAfterHeader;
        if (retry == null) {
            retry = bodyRetry;
        }
        if (code == null && body == null && raw != null && !raw.isBlank() && msg == null) {
            msg = raw.length() > 300 ? raw.substring(0, 300) : raw;
        }
        if (status == 401 || status == 403) {
            return new AuthException(status, code, msg, body, raw, retry, path);
        }
        if (status == 400 || status == 422) {
            return new BadRequestException(status, code, msg, body, raw, retry, path);
        }
        if (status == 402) {
            return new PaymentRequiredException(status, code, msg, body, raw, retry, path);
        }
        if (status == 404) {
            return new NotFoundException(status, code, msg, body, raw, retry, path);
        }
        if (status == 409) {
            return new ConflictException(status, code, msg, body, raw, retry, path);
        }
        if (status == 429) {
            return new RateLimitedException(status, code, msg, body, raw, retry, path);
        }
        if (isCdn(status)) {
            // From the CDN in front of the API: the request may have been executed.
            return new RequestTimeoutException(status, code, msg, body, raw, retry, path);
        }
        if (status == 503) {
            if (Errors.TIMEOUT.equals(code)
                    || (kind == Kind.TRADE && (code == null || !Errors.NOT_SENT.contains(code)))) {
                // Not provably unsent (TIMEOUT, CONNECTION_NOT_READY, BILLING_UNAVAILABLE, empty, HTML...):
                // the trade may have been executed.
                return new RequestTimeoutException(status, code, msg, body, raw, retry, path);
            }
            return new ConnectionNotReadyException(status, code, msg, body, raw, retry, path);
        }
        if (status == 500 || status == 501) {
            ServerException se = new ServerException(status, code, msg, body, raw, retry, path);
            if (status == 500 && kind == Kind.TRADE) {
                se.markMayHaveExecuted();
            }
            return se;
        }
        return new ApiException(status, code, msg, body, raw, retry, path);
    }

    private static final java.util.regex.Pattern SECONDS = java.util.regex.Pattern.compile("^\\d+(\\.\\d+)?$");

    /**
     * Retry-After: integer or decimal seconds (rounded up), or an HTTP-date (seconds until then, at
     * least 0). Anything else ({@code -1}, {@code 0x10}, {@code 1d}, garbage) is ignored ({@code null}).
     */
    static Integer retryAfterHeader(String v) {
        return retryAfterHeader(v, java.time.Instant.now());
    }

    static Integer retryAfterHeader(String v, java.time.Instant now) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        if (SECONDS.matcher(s).matches()) {
            double d = Double.parseDouble(s);
            return (int) Math.min(Integer.MAX_VALUE, Math.ceil(d));
        }
        try {
            java.time.ZonedDateTime t = java.time.ZonedDateTime.parse(s, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME);
            long ms = java.time.Duration.between(now, t.toInstant()).toMillis();
            return (int) Math.min(Integer.MAX_VALUE, Math.max(0, (ms + 999) / 1000));
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }
}
