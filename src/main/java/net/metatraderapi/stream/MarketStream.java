package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.metatraderapi.model.Json;

/**
 * The account's WebSocket stream ({@code /v1/stream}): quotes, candles, positions, pending orders,
 * trades and a heartbeat over one socket.
 *
 * <p>Authenticates with the {@code x-api-key} header and selects the account with {@code ?id=}.
 * Subscriptions are remembered and re-sent after every reconnect. On an abnormal close (including
 * {@code 1011}, the account's API connection down too long), a network error or a dead socket (no
 * frame and no pong for 25 s; a ping is sent every 10 s) the stream reconnects with backoff
 * (1, 2, 4 ... 30 s), up to 20 consecutive attempts. The first connection is retried for up to
 * 60 s. It does not reconnect after {@code 1008} (authentication, scope, subscription, account not
 * ACTIVE yet, or stream limit) or an HTTP 4xx on the handshake: {@link StreamListener#onClosed}
 * receives the reason and {@link #closedFuture()} fails with {@link StreamRejectedException}.
 *
 * <p>Create with {@code MetaTraderApi.stream(listener)}. Thread-safe.
 */
public final class MarketStream implements AutoCloseable {

    /** Close code: authentication, scope or subscription problem, or more than 25 streams for the account. */
    public static final int CLOSE_POLICY = 1008;
    /** Close code: the broker connection was unavailable for too long. */
    public static final int CLOSE_UNAVAILABLE = 1011;
    /** Close code: normal closure. */
    public static final int CLOSE_NORMAL = 1000;

    private final HttpClient http;
    private final String baseStreamUrl;
    private final String apiKey;
    private final String accountId;
    private final StreamListener listener;
    private final StreamOptions options;
    private final ScheduledExecutorService scheduler;

    private final Object lock = new Object();
    /** symbol -> candle timeframes (empty = quotes only). Insertion-ordered. */
    private final Map<String, Set<String>> subscriptions = new LinkedHashMap<>();
    private final CompletableFuture<Void> closedFuture = new CompletableFuture<>();

    private volatile WebSocket socket;
    private volatile StreamState state = StreamState.CONNECTING;
    private volatile LinkState linkState = LinkState.UNKNOWN;
    private volatile String linkRaw;
    private volatile String lastHeartbeatRaw;
    private final java.util.concurrent.atomic.AtomicBoolean started = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile Heartbeat lastHeartbeat;
    private volatile boolean userClosed;
    private volatile int lastCloseCode = -1;
    private volatile String lastCloseReason;
    private int failedAttempts;
    private long generation;
    private boolean everOpened;
    private Throwable lastError;
    private ScheduledFuture<?> watchdog;
    private volatile CompletableFuture<WebSocket> pendingHandshake;
    private volatile long lastActivityNanos = System.nanoTime();
    private volatile long startedNanos = System.nanoTime();
    private volatile Throwable failure;
    private final java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
    private final CompletableFuture<Void> openFuture = new CompletableFuture<>();
    private static final byte[] PING = "ping".getBytes(StandardCharsets.US_ASCII);
    private CompletableFuture<?> sendChain = CompletableFuture.completedFuture(null);

    /** Use {@code MetaTraderApi.stream(...)}. */
    public MarketStream(HttpClient http, String baseStreamUrl, String apiKey, String accountId,
                        StreamListener listener, StreamOptions options) {
        this.http = ownClient(Objects.requireNonNull(http, "http"));
        this.baseStreamUrl = Objects.requireNonNull(baseStreamUrl, "baseStreamUrl");
        this.apiKey = Objects.requireNonNull(apiKey, "apiKey");
        this.accountId = Objects.requireNonNull(accountId, "accountId");
        this.listener = listener != null ? listener : new StreamListener() { };
        this.options = options != null ? options : StreamOptions.defaults();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "metatraderapi-stream");
            t.setDaemon(true);
            return t;
        });
    }

    /** The URL used to connect (without the key). */
    public URI uri() {
        StringBuilder sb = new StringBuilder(baseStreamUrl)
                .append("?id=").append(URLEncoder.encode(accountId, StandardCharsets.UTF_8));
        if (!options.heartbeat()) {
            sb.append("&heartbeat=0");
        }
        return URI.create(sb.toString());
    }

    /**
     * Starts the first connection. Called by {@code MetaTraderApi.stream}; a second call does nothing.
     *
     * @throws IllegalStateException when the stream was already closed: a closed stream cannot be
     *                               reopened, create a new one with {@code api.stream(...)}
     */
    public void start() {
        if (finished.get()) {
            throw new IllegalStateException("this stream is closed; open a new one with api.stream(...)");
        }
        if (!started.compareAndSet(false, true)) {
            return;
        }
        state = StreamState.CONNECTING;
        startedNanos = System.nanoTime();
        connect();
    }

    // ------------------------------------------------------------------ subscriptions

    /** Quotes for a symbol (use the broker's exact name from {@code symbolList()}). */
    public void subscribe(String symbol) {
        subscribe(symbol, null);
    }

    /** Quotes for a symbol, and candles for the given timeframes (M1, M5, H1, ...) when not empty. */
    public void subscribe(String symbol, Collection<String> timeframes) {
        symbol = requireSymbol(symbol);
        List<String> tfs = clean(timeframes);
        synchronized (lock) {
            subscriptions.computeIfAbsent(symbol, k -> new LinkedHashSet<>()).addAll(tfs);
        }
        ObjectNode m = action("subscribe", symbol);
        if (!tfs.isEmpty()) {
            m.set("timeframes", array(tfs));
        }
        send(m);
    }

    /** Stops quotes and candles of a symbol. */
    public void unsubscribe(String symbol) {
        symbol = requireSymbol(symbol);
        synchronized (lock) {
            subscriptions.remove(symbol);
        }
        send(action("unsubscribe", symbol));
    }

    /** Candles (and quotes) for a symbol. Empty timeframes = the server default, M1. */
    public void subscribeCandles(String symbol, Collection<String> timeframes) {
        symbol = requireSymbol(symbol);
        List<String> tfs = clean(timeframes);
        synchronized (lock) {
            Set<String> s = subscriptions.computeIfAbsent(symbol, k -> new LinkedHashSet<>());
            s.addAll(tfs.isEmpty() ? List.of("M1") : tfs);
        }
        ObjectNode m = action("subscribe_candles", symbol);
        if (!tfs.isEmpty()) {
            m.set("timeframes", array(tfs));
        }
        send(m);
    }

    /** Stops candles of a symbol (all of them when {@code timeframes} is null or empty); quotes continue. */
    public void unsubscribeCandles(String symbol, Collection<String> timeframes) {
        symbol = requireSymbol(symbol);
        List<String> tfs = clean(timeframes);
        synchronized (lock) {
            Set<String> s = subscriptions.get(symbol);
            if (s != null) {
                if (tfs.isEmpty()) {
                    s.clear();
                } else {
                    s.removeAll(tfs);
                }
            }
        }
        ObjectNode m = action("unsubscribe_candles", symbol);
        if (!tfs.isEmpty()) {
            m.set("timeframes", array(tfs));
        }
        send(m);
    }

    /** Current subscriptions: symbol to candle timeframes (empty set = quotes only). */
    public Map<String, Set<String>> subscriptions() {
        synchronized (lock) {
            Map<String, Set<String>> copy = new LinkedHashMap<>();
            subscriptions.forEach((k, v) -> copy.put(k, Collections.unmodifiableSet(new LinkedHashSet<>(v))));
            return Collections.unmodifiableMap(copy);
        }
    }

    /** Sends any JSON message as-is (for actions newer than this SDK). Not remembered across reconnects. */
    public void sendRaw(JsonNode message) {
        send(Objects.requireNonNull(message, "message"));
    }

    // ------------------------------------------------------------------ state

    /** Socket state. */
    public StreamState state() {
        return state;
    }

    /**
     * Link state: {@link LinkState#UNKNOWN} until the first HEARTBEAT, then its {@code connection}
     * value; {@code RECONNECTING} while the SDK's socket is down; after a successful reconnect the
     * last HEARTBEAT value again (or {@code CONNECTED} if none was seen); {@code CLOSED} at the end.
     */
    public LinkState linkState() {
        return linkState;
    }

    /**
     * The same state as text, exactly as in the other SDKs: {@code null} until the first HEARTBEAT,
     * then the heartbeat's {@code connection} string as sent (also values this SDK does not know),
     * {@code "reconnecting"} while the socket is down, {@code "closed"} at the end.
     */
    public String heartbeatState() {
        return linkRaw;
    }

    /** The last HEARTBEAT, or {@code null}. */
    public Heartbeat lastHeartbeat() {
        return lastHeartbeat;
    }

    /** Code of the last close the server sent, or -1. */
    public int lastCloseCode() {
        return lastCloseCode;
    }

    /** Reason text of the last close, or {@code null}. */
    public String lastCloseReason() {
        return lastCloseReason;
    }

    /**
     * Completes when the stream is closed for good (state {@link StreamState#CLOSED}): normally after
     * {@link #close()} or a {@code 1000} close; exceptionally with {@link StreamRejectedException}
     * ({@code 1008}, or HTTP 4xx on the handshake) or {@link StreamConnectException} (gave up).
     */
    public CompletableFuture<Void> closedFuture() {
        return closedFuture;
    }

    /**
     * Completes when the socket is open for the first time, or exceptionally when the stream ends
     * before that (see {@link #closedFuture()}).
     */
    public CompletableFuture<Void> openFuture() {
        return openFuture;
    }

    /** Why the stream ended, or {@code null} while it runs or after a normal close. */
    public Throwable failure() {
        return failure;
    }

    /** Closes the socket and stops reconnecting. State and link state become CLOSED. */
    @Override
    public void close() {
        userClosed = true;
        WebSocket ws = socket;
        socket = null;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "client closed")
                        .orTimeout(2, TimeUnit.SECONDS)
                        .whenComplete((w, e) -> ws.abort());
            } catch (RuntimeException ignored) {
                ws.abort();
            }
        }
        finish(null);
    }

    /** Never contains the API key. */
    @Override
    public String toString() {
        return "MarketStream{uri=" + uri() + ", state=" + state + ", link=" + linkState + "}";
    }

    // ------------------------------------------------------------------ internals

    private void connect() {
        if (userClosed || finished.get()) {
            return;
        }
        final long gen;
        synchronized (lock) {
            gen = ++generation;
        }
        CompletableFuture<WebSocket> f;
        try {
            f = http.newWebSocketBuilder()
                    .header("x-api-key", apiKey)
                    .header("User-Agent", "metatraderapi-java/1.0.0")
                    .connectTimeout(options.connectTimeout())
                    .buildAsync(uri(), new Handler(gen));
        } catch (RuntimeException e) {
            failed(gen, e);
            return;
        }
        pendingHandshake = f;
        f.whenComplete((ws, err) -> {
            if (err != null) {
                failed(gen, err);
            } else if (ws != null && (finished.get() || !current(gen))) {
                ws.abort(); // closed while the handshake was running: never leave a socket behind
            }
        });
    }

    private boolean current(long gen) {
        synchronized (lock) {
            return gen == generation;
        }
    }

    /** Marks a socket generation as finished; true only for the first final event (close or error) of the current one. */
    private boolean retire(long gen) {
        synchronized (lock) {
            if (gen != generation) {
                return false;
            }
            generation++;
            return true;
        }
    }

    private void touch() {
        lastActivityNanos = System.nanoTime();
    }

    private void opened(long gen, WebSocket ws) {
        if (!current(gen) || finished.get()) {
            ws.abort();
            return;
        }
        if (userClosed) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "client closed");
            return;
        }
        touch();
        socket = ws;
        state = StreamState.OPEN;
        boolean reopened;
        synchronized (lock) {
            reopened = everOpened;
        }
        if (reopened) {
            setLink(lastHeartbeatRaw != null ? lastHeartbeatRaw : "connected");
        }
        List<ObjectNode> replay = new ArrayList<>();
        synchronized (lock) {
            everOpened = true;
            failedAttempts = 0;
            lastError = null;
            subscriptions.forEach((sym, tfs) -> {
                ObjectNode m = action("subscribe", sym);
                if (!tfs.isEmpty()) {
                    m.set("timeframes", array(new ArrayList<>(tfs)));
                }
                replay.add(m);
            });
        }
        replay.forEach(this::send);
        startWatchdog(gen, ws);
        openFuture.complete(null);
        safe(listener::onOpen);
    }

    /** Pings every {@code pingInterval}; drops the socket when nothing arrived for {@code idleTimeout}. */
    private void startWatchdog(long gen, WebSocket ws) {
        long pingMs = Math.max(1, options.pingInterval().toMillis());
        long every = Math.min(pingMs, Math.max(1, Math.min(1000, options.idleTimeout().toMillis() / 5)));
        final long[] lastPing = {System.nanoTime()};
        try {
            ScheduledFuture<?> f = scheduler.scheduleAtFixedRate(() -> {
                if (!current(gen)) {
                    throw new CancellationException("stale socket"); // ends this periodic task
                }
                long idleMs = (System.nanoTime() - lastActivityNanos) / 1_000_000L;
                if (idleMs > options.idleTimeout().toMillis()) {
                    ws.abort();
                    failed(gen, new IOException("no frame and no pong for " + idleMs + " ms: connection is dead"));
                    throw new CancellationException("dead socket");
                }
                if ((System.nanoTime() - lastPing[0]) / 1_000_000L >= pingMs) {
                    lastPing[0] = System.nanoTime();
                    try {
                        ws.sendPing(ByteBuffer.wrap(PING));
                    } catch (RuntimeException ignored) {
                        // an output error surfaces through onError
                    }
                }
            }, every, every, TimeUnit.MILLISECONDS);
            synchronized (lock) {
                watchdog = f;
            }
        } catch (RejectedExecutionException ignored) {
            // stream already finished
        }
    }

    private void stopWatchdog() {
        synchronized (lock) {
            if (watchdog != null) {
                watchdog.cancel(false);
                watchdog = null;
            }
        }
    }

    private void closedByServer(long gen, int code, String reason) {
        if (!retire(gen)) {
            return;
        }
        socket = null;
        stopWatchdog();
        lastCloseCode = code;
        lastCloseReason = reason;
        boolean reconnect = !userClosed && options.autoReconnect() && code != CLOSE_POLICY && code != CLOSE_NORMAL;
        safe(() -> listener.onClosed(code, reason, reconnect));
        if (reconnect) {
            scheduleReconnect();
        } else if (code == CLOSE_POLICY && !userClosed) {
            finish(new StreamRejectedException(code, reason, -1));
        } else {
            finish(null);
        }
    }

    private void failed(long gen, Throwable err) {
        if (!retire(gen)) {
            return;
        }
        socket = null;
        stopWatchdog();
        if (userClosed) {
            finish(null);
            return;
        }
        Throwable unwrapped = unwrap(err);
        final Throwable cause = unwrapped instanceof WebSocketHandshakeException && unwrapped.getMessage() == null
                ? describeHandshake((WebSocketHandshakeException) unwrapped) : unwrapped;
        synchronized (lock) {
            lastError = cause;
        }
        safe(() -> listener.onError(cause));
        if (unwrapped instanceof WebSocketHandshakeException) {
            int status = ((WebSocketHandshakeException) unwrapped).getResponse().statusCode();
            if (status >= 400 && status < 500) {
                finish(new StreamRejectedException(1006, "HTTP " + status, status));
                return;
            }
        }
        if (options.autoReconnect()) {
            scheduleReconnect();
        } else {
            finish(new StreamConnectException("stream connection failed", cause));
        }
    }

    private void scheduleReconnect() {
        Duration delay;
        int attempt;
        StreamConnectException giveUp = null;
        synchronized (lock) {
            if (userClosed) {
                return;
            }
            attempt = ++failedAttempts;
            delay = backoff(attempt, options.reconnectBaseDelay(), options.reconnectMaxDelay());
            if (!everOpened) {
                long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
                if (elapsedMs + delay.toMillis() > options.firstConnectTimeout().toMillis()) {
                    giveUp = new StreamConnectException("could not connect the stream within "
                            + options.firstConnectTimeout().toSeconds() + " s", lastError);
                }
            } else if (options.maxReconnectAttempts() > 0 && attempt > options.maxReconnectAttempts()) {
                giveUp = new StreamConnectException("gave up after " + options.maxReconnectAttempts()
                        + " failed reconnect attempts", lastError);
            }
        }
        if (giveUp != null) {
            finish(giveUp);
            return;
        }
        if (everOpened) {
            state = StreamState.RECONNECTING;
            setLink("reconnecting");
        }
        final int a = attempt;
        final Duration d = delay;
        safe(() -> listener.onReconnecting(a, d));
        try {
            scheduler.schedule(this::connect, d.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            finish(null);
        }
    }

    /** A client of its own (same proxy, TLS and executor), so closing this stream can abort its connection. */
    private static HttpClient ownClient(HttpClient t) {
        HttpClient.Builder b = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER);
        t.connectTimeout().ifPresent(b::connectTimeout);
        t.proxy().ifPresent(b::proxy);
        t.executor().ifPresent(b::executor);
        if (t.sslContext() != null) {
            b.sslContext(t.sslContext());
        }
        if (t.sslParameters() != null) {
            b.sslParameters(t.sslParameters());
        }
        return b.build();
    }

    private static void shutdown(HttpClient c) {
        try {
            c.getClass().getMethod("shutdownNow").invoke(c);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Java 17: no shutdown; the client is released when unreferenced
        }
    }

    private static Throwable describeHandshake(WebSocketHandshakeException e) {
        java.io.IOException d = new java.io.IOException("WebSocket handshake refused: HTTP " + e.getResponse().statusCode());
        d.initCause(e);
        return d;
    }

    /** Backoff for attempt n (1-based): base * 2^(n-1), capped. */
    public static Duration backoff(int attempt, Duration base, Duration max) {
        long ms = base.toMillis() << Math.min(Math.max(attempt - 1, 0), 20);
        return Duration.ofMillis(Math.min(ms, max.toMillis()));
    }

    private void setLink(String raw) {
        linkRaw = raw;
        LinkState next = "closed".equals(raw) ? LinkState.CLOSED : LinkState.fromWire(raw);
        LinkState prev = linkState;
        linkState = next;
        if (prev != next) {
            safe(() -> listener.onLinkStateChange(prev, next));
        }
    }

    /** Ends the stream for good. {@code failure == null} = normal close. Idempotent. */
    private void finish(Throwable failure) {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        stopWatchdog();
        CompletableFuture<WebSocket> hs = pendingHandshake;
        if (hs != null && !hs.isDone()) {
            hs.cancel(true);
        }
        shutdown(http); // Java 21+: aborts a handshake still in progress; on 17 it ends at the handshake timeout
        state = StreamState.CLOSED;
        setLink("closed");
        scheduler.shutdownNow();
        if (failure != null) {
            this.failure = failure;
            if (!(failure instanceof StreamRejectedException) || lastCloseCode < 0) {
                safe(() -> listener.onError(failure));
            }
            openFuture.completeExceptionally(failure);
            closedFuture.completeExceptionally(failure);
        } else {
            openFuture.completeExceptionally(new StreamConnectException("stream closed before it opened", null));
            closedFuture.complete(null);
        }
    }

    private void send(JsonNode message) {
        final String text = message.toString();
        synchronized (lock) {
            WebSocket ws = socket;
            if (ws == null || state != StreamState.OPEN) {
                return; // remembered in `subscriptions` and sent on (re)connect
            }
            sendChain = sendChain
                    .handle((v, e) -> null)
                    .thenCompose(v -> ws.sendText(text, true));
            sendChain.whenComplete((v, e) -> {
                if (e != null) {
                    safe(() -> listener.onError(unwrap(e)));
                }
            });
        }
    }

    private void dispatch(String text) {
        JsonNode frame = parse(text);
        if (frame == null || !frame.isObject()) {
            StreamFrame f = new StreamFrame(null, null, false, frame != null ? frame : TextNode.valueOf(text));
            safe(() -> listener.onFrame(f));
            safe(() -> listener.onUnknownFrame(f));
            return;
        }
        String type = Json.text(frame, "type");
        JsonNode data = Json.child(frame, "data");
        boolean snapshot = Boolean.TRUE.equals(Json.bool(frame, "snapshot"));
        StreamFrame f = new StreamFrame(type, data, snapshot, frame);
        safe(() -> listener.onFrame(f));
        if (type == null) {
            safe(() -> listener.onUnknownFrame(f));
            return;
        }
        switch (type) {
            case "QUOTE":
                safe(() -> listener.onQuote(StreamQuote.from(data)));
                break;
            case "CANDLE":
                safe(() -> listener.onCandle(Candle.from(data)));
                break;
            case "POSITIONS":
                safe(() -> listener.onPositions(list(data, Position::from), snapshot));
                break;
            case "ORDERS":
                safe(() -> listener.onOrders(list(data, PendingOrder::from), snapshot));
                break;
            case "TRADE":
                safe(() -> listener.onTrade(Deal.from(data)));
                break;
            case "HEARTBEAT":
                Heartbeat hb = Heartbeat.from(frame);
                lastHeartbeat = hb;
                lastHeartbeatRaw = hb.connectionRaw();
                setLink(hb.connectionRaw());
                safe(() -> listener.onHeartbeat(hb));
                break;
            case "ERROR":
                safe(() -> listener.onErrorFrame(Json.text(data, "message")));
                break;
            default:
                safe(() -> listener.onUnknownFrame(f));
        }
    }

    private static <T> List<T> list(JsonNode arr, Function<JsonNode, T> f) {
        List<T> out = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            arr.forEach(e -> out.add(f.apply(e)));
        }
        return Collections.unmodifiableList(out);
    }

    private void safe(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            try {
                listener.onError(e);
            } catch (RuntimeException ignored) {
                // a failing onError must not kill the socket
            }
        }
    }

    private static JsonNode parse(String text) {
        try {
            return Json.MAPPER.readTree(text);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Throwable unwrap(Throwable t) {
        Throwable c = t;
        while ((c instanceof java.util.concurrent.CompletionException
                || c instanceof java.util.concurrent.ExecutionException) && c.getCause() != null) {
            c = c.getCause();
        }
        return c;
    }

    private static ObjectNode action(String action, String symbol) {
        ObjectNode m = Json.MAPPER.createObjectNode();
        m.put("action", action);
        m.put("symbol", symbol);
        return m;
    }

    private static ArrayNode array(Collection<String> values) {
        ArrayNode a = Json.MAPPER.createArrayNode();
        values.forEach(a::add);
        return a;
    }

    private static List<String> clean(Collection<String> tfs) {
        List<String> out = new ArrayList<>();
        if (tfs != null) {
            for (String s : tfs) {
                if (s != null && !s.isBlank()) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private static String requireSymbol(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        return symbol.trim();
    }

    private final class Handler implements WebSocket.Listener {
        private final long gen;
        private final StringBuilder buffer = new StringBuilder();

        Handler(long gen) {
            this.gen = gen;
        }

        @Override
        public void onOpen(WebSocket ws) {
            opened(gen, ws);
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onPong(WebSocket ws, ByteBuffer message) {
            touch();
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPing(WebSocket ws, ByteBuffer message) {
            touch();
            ws.request(1);
            return null; // the JDK answers with a pong
        }

        private final java.io.ByteArrayOutputStream binary = new java.io.ByteArrayOutputStream();

        @Override
        public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
            touch();
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            binary.write(chunk, 0, chunk.length);
            if (last) {
                String text = new String(binary.toByteArray(), StandardCharsets.UTF_8);
                binary.reset();
                if (current(gen)) {
                    dispatch(text); // binary frames carry the same JSON as text frames
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            touch();
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                if (current(gen)) {
                    dispatch(text);
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            closedByServer(gen, statusCode, reason);
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            failed(gen, error);
        }
    }
}
