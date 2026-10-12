package net.metatraderapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.metatraderapi.stream.Candle;
import net.metatraderapi.stream.Deal;
import net.metatraderapi.stream.Heartbeat;
import net.metatraderapi.stream.LinkState;
import net.metatraderapi.stream.MarketStream;
import net.metatraderapi.stream.PendingOrder;
import net.metatraderapi.stream.Position;
import net.metatraderapi.stream.StreamFrame;
import net.metatraderapi.stream.StreamListener;
import net.metatraderapi.stream.StreamOptions;
import net.metatraderapi.stream.StreamQuote;
import net.metatraderapi.stream.StreamConnectException;
import net.metatraderapi.stream.StreamRejectedException;
import net.metatraderapi.stream.StreamState;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StreamTest {

    static final String KEY = RestClientTest.KEY;
    static final String ID = RestClientTest.ID;

    /** Mock of /v1/stream: records handshakes and messages, scripted by the test. */
    static final class MockStreamServer extends WebSocketServer {
        record Handshake(String resource, String apiKey, String userAgent) {
        }

        final List<Handshake> handshakes = new CopyOnWriteArrayList<>();
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final List<WebSocket> conns = new CopyOnWriteArrayList<>();
        volatile Integer rejectCode;
        volatile String rejectReason;
        volatile boolean sendSnapshots = true;
        volatile boolean answerPings = true;
        final java.util.concurrent.atomic.AtomicInteger pings = new java.util.concurrent.atomic.AtomicInteger();

        @Override
        public void onWebsocketPing(WebSocket conn, org.java_websocket.framing.Framedata f) {
            pings.incrementAndGet();
            if (answerPings) {
                super.onWebsocketPing(conn, f);
            }
        }

        MockStreamServer() {
            super(new InetSocketAddress(0));
            setReuseAddr(true);
        }

        @Override
        public void onOpen(WebSocket conn, ClientHandshake hs) {
            handshakes.add(new Handshake(hs.getResourceDescriptor(), hs.getFieldValue("x-api-key"), hs.getFieldValue("User-Agent")));
            if (rejectCode != null) {
                conn.close(rejectCode, rejectReason);
                return;
            }
            conns.add(conn);
            if (sendSnapshots) {
                conn.send("{\"type\":\"POSITIONS\",\"data\":[{\"ticket\":1,\"symbol\":\"EURUSD\",\"type\":\"BUY\",\"volume\":0.1,"
                        + "\"priceOpen\":1.08,\"priceCurrent\":1.09,\"sl\":0,\"tp\":0,\"profit\":10.0}],\"snapshot\":true}");
                conn.send("{\"type\":\"ORDERS\",\"data\":[{\"ticket\":7,\"symbol\":\"EURUSD\",\"type\":\"BUY_LIMIT\",\"volume\":0.1,"
                        + "\"priceOpen\":1.05,\"priceStopLimit\":0.0,\"sl\":0.0,\"tp\":0.0,\"expiration\":null,\"magic\":42,"
                        + "\"comment\":\"\",\"timeSetup\":\"2026-10-12T12:00:00Z\",\"timeSetupUtc\":\"2026-10-12T09:00:00Z\"}],\"snapshot\":true}");
            }
        }

        @Override
        public void onClose(WebSocket conn, int code, String reason, boolean remote) {
            conns.remove(conn);
        }

        @Override
        public void onMessage(WebSocket conn, String message) {
            messages.add(message);
        }

        @Override
        public void onError(WebSocket conn, Exception ex) {
        }

        @Override
        public void onStart() {
        }

        WebSocket latest() {
            return conns.get(conns.size() - 1);
        }

        String url() {
            return "http://localhost:" + getPort();
        }
    }

    /** Listener that records everything. */
    static final class Recorder implements StreamListener {
        final List<String> events = new CopyOnWriteArrayList<>();
        final List<StreamQuote> quotes = new CopyOnWriteArrayList<>();
        final List<Candle> candles = new CopyOnWriteArrayList<>();
        final List<List<Position>> positions = new CopyOnWriteArrayList<>();
        final List<Boolean> positionSnapshots = new CopyOnWriteArrayList<>();
        final List<List<PendingOrder>> orders = new CopyOnWriteArrayList<>();
        final List<Deal> trades = new CopyOnWriteArrayList<>();
        final List<Heartbeat> heartbeats = new CopyOnWriteArrayList<>();
        final List<String> linkChanges = new CopyOnWriteArrayList<>();
        final List<String> errorFrames = new CopyOnWriteArrayList<>();
        final List<StreamFrame> unknown = new CopyOnWriteArrayList<>();
        final List<String> closes = new CopyOnWriteArrayList<>();
        final List<Duration> reconnectDelays = new CopyOnWriteArrayList<>();
        final List<Throwable> errors = new CopyOnWriteArrayList<>();
        volatile int opens;

        @Override public void onQuote(StreamQuote q) { quotes.add(q); }
        @Override public void onCandle(Candle c) { candles.add(c); }
        @Override public void onPositions(List<Position> p, boolean snapshot) { positions.add(p); positionSnapshots.add(snapshot); }
        @Override public void onOrders(List<PendingOrder> o, boolean snapshot) { orders.add(o); }
        @Override public void onTrade(Deal d) { trades.add(d); }
        @Override public void onHeartbeat(Heartbeat h) { heartbeats.add(h); }
        @Override public void onLinkStateChange(LinkState a, LinkState b) { linkChanges.add(a + "->" + b); }
        @Override public void onErrorFrame(String m) { errorFrames.add(m); }
        @Override public void onUnknownFrame(StreamFrame f) { unknown.add(f); }
        @Override public void onOpen() { opens++; events.add("open"); }
        @Override public void onClosed(int code, String reason, boolean willReconnect) { closes.add(code + "|" + reason + "|" + willReconnect); }
        @Override public void onReconnecting(int attempt, Duration delay) { reconnectDelays.add(delay); }
        @Override public void onError(Throwable t) { errors.add(t); }
    }

    MockStreamServer server;
    MetaTraderApi api;
    Recorder rec;
    MarketStream stream;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockStreamServer();
        server.start();
        long deadline = System.currentTimeMillis() + 5000;
        while (server.getPort() == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        api = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(server.url()).build();
        rec = new Recorder();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (stream != null) {
            stream.close();
        }
        server.stop(1000);
    }

    static void await(BooleanSupplier cond, String what) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (!cond.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(10);
        }
    }

    JsonNode nextMessage() throws InterruptedException {
        String m = server.messages.poll(10, TimeUnit.SECONDS);
        if (m == null) {
            throw new AssertionError("no message from the client");
        }
        return HttpCore.parse(m);
    }

    StreamOptions fast() {
        return StreamOptions.builder().reconnectBaseDelay(Duration.ofMillis(20)).reconnectMaxDelay(Duration.ofMillis(80)).build();
    }

    @Test
    void connectsWithHeaderAndIdAndSubscribes() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        MockStreamServer.Handshake hs = server.handshakes.get(0);
        assertEquals(KEY, hs.apiKey(), "key goes in the x-api-key header");
        assertEquals("/v1/stream?id=" + ID, hs.resource());
        assertFalse(hs.resource().contains("apiKey"));

        stream.subscribe("EURUSD");
        JsonNode m = nextMessage();
        assertEquals("subscribe", m.get("action").asText());
        assertEquals("EURUSD", m.get("symbol").asText());
        assertFalse(m.has("timeframes"));

        stream.subscribe("GBPUSD", List.of("M1", "H1"));
        m = nextMessage();
        assertEquals("[\"M1\",\"H1\"]", m.get("timeframes").toString());

        stream.subscribeCandles("XAUUSDm", List.of("M5"));
        m = nextMessage();
        assertEquals("subscribe_candles", m.get("action").asText());
        stream.unsubscribeCandles("GBPUSD", null);
        m = nextMessage();
        assertEquals("unsubscribe_candles", m.get("action").asText());
        assertFalse(m.has("timeframes"));
        stream.unsubscribe("XAUUSDm");
        m = nextMessage();
        assertEquals("unsubscribe", m.get("action").asText());
        assertEquals(Set.of("EURUSD", "GBPUSD"), stream.subscriptions().keySet());
        assertTrue(stream.subscriptions().get("GBPUSD").isEmpty());
    }

    @Test
    void heartbeatOffAddsQueryParam() throws Exception {
        stream = api.stream(rec, StreamOptions.builder().heartbeat(false).build());
        await(() -> stream.state() == StreamState.OPEN, "open");
        assertEquals("/v1/stream?id=" + ID + "&heartbeat=0", server.handshakes.get(0).resource());
    }

    @Test
    void typedFramesSnapshotsAndUnknownTypes() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> rec.positions.size() == 1 && rec.orders.size() == 1, "snapshots");
        assertTrue(rec.positionSnapshots.get(0));
        assertEquals("BUY", rec.positions.get(0).get(0).type());
        PendingOrder po = rec.orders.get(0).get(0);
        assertEquals("BUY_LIMIT", po.type());
        assertNull(po.expiration(), "good-until-cancelled");
        assertEquals("2026-10-12T09:00:00Z", po.timeSetupUtc());

        WebSocket c = server.latest();
        c.send("{\"type\":\"QUOTE\",\"data\":{\"symbol\":\"EURUSD\",\"bid\":1.08731,\"ask\":1.08734,\"last\":0,\"volume\":0,"
                + "\"volumeReal\":0,\"flags\":6,\"flagNames\":[\"BID\",\"ASK\"],\"time\":\"2026-10-12T12:15:02Z\",\"timeMsc\":1791807302123,"
                + "\"timeUtc\":\"2026-10-12T09:15:02Z\",\"timeMscUtc\":1791796502123}}");
        c.send("{\"type\":\"CANDLE\",\"data\":{\"symbol\":\"EURUSD\",\"timeframe\":\"M1\",\"time\":1791796500,\"open\":1.087,"
                + "\"high\":1.088,\"low\":1.086,\"close\":1.0873,\"ticks\":12,\"closed\":false,\"partial\":false}}");
        c.send("{\"type\":\"TRADE\",\"data\":{\"deal\":11,\"order\":12,\"position\":13,\"ticket\":13,\"symbol\":\"EURUSD\","
                + "\"type\":\"BUY\",\"entry\":\"IN\",\"volume\":0.1,\"price\":1.0873,\"commission\":0,\"swap\":0,\"profit\":0,"
                + "\"fee\":0,\"magic\":42,\"expertId\":42,\"comment\":\"bot-1\",\"time\":\"2026-10-12T12:15:02Z\",\"timeUtc\":\"2026-10-12T09:15:02Z\"}}");
        c.send("{\"type\":\"POSITIONS\",\"data\":[]}");
        c.send("{\"type\":\"ERROR\",\"data\":{\"message\":\"unknown timeframe; use M1,M5,M15,M30,H1,H4,D1\"}}");
        c.send("{\"type\":\"SOMETHING_NEW\",\"data\":{\"x\":1}}");
        c.send("not json");
        await(() -> rec.unknown.size() == 2, "unknown frames");
        assertEquals(1.08734, rec.quotes.get(0).ask());
        assertEquals(1791796502123L, rec.quotes.get(0).timeMscUtc());
        assertEquals("2026-10-12T09:15:02Z", rec.quotes.get(0).timeUtc());
        assertEquals("2026-10-12T12:15:02Z", rec.quotes.get(0).time());
        assertEquals(1791807302123L, rec.quotes.get(0).timeMsc());
        assertEquals("M1", rec.candles.get(0).timeframe());
        assertEquals("IN", rec.trades.get(0).entry());
        assertEquals("2026-10-12T09:15:02Z", rec.trades.get(0).timeUtc());
        assertFalse(rec.positionSnapshots.get(1), "live POSITIONS frame is not a snapshot");
        assertTrue(rec.errorFrames.get(0).startsWith("unknown timeframe"));
        assertEquals("SOMETHING_NEW", rec.unknown.get(0).type());
        assertEquals(1, rec.unknown.get(0).data().get("x").asInt());
        assertNull(rec.unknown.get(1).type());
        assertEquals("not json", rec.unknown.get(1).raw().asText());
        assertEquals(StreamState.OPEN, stream.state(), "ERROR frames do not close the stream");
    }

    @Test
    void heartbeatStateIsExposed() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        assertEquals(LinkState.UNKNOWN, stream.linkState());
        WebSocket c = server.latest();
        c.send("{\"type\":\"HEARTBEAT\",\"data\":{\"connection\":\"connected\",\"connectionDownSince\":null,"
                + "\"symbols\":{\"EURUSD\":{\"lastTickTimeMsc\":1,\"lastTickTimeMscUtc\":1,\"lastQuoteReceivedAt\":\"2026-10-12T09:15:02Z\","
                + "\"lastQuoteAgeMs\":5300}}},\"at\":\"2026-10-12T09:15:07Z\"}");
        await(() -> stream.linkState() == LinkState.CONNECTED, "connected");
        c.send("{\"type\":\"HEARTBEAT\",\"data\":{\"connection\":\"reconnecting\",\"connectionDownSince\":\"2026-10-12T09:15:10Z\","
                + "\"symbols\":{}},\"at\":\"2026-10-12T09:15:17Z\"}");
        await(() -> stream.linkState() == LinkState.RECONNECTING, "reconnecting");
        c.send("{\"type\":\"HEARTBEAT\",\"data\":{\"connection\":\"connecting\",\"symbols\":{}},\"at\":\"x\"}");
        await(() -> stream.linkState() == LinkState.CONNECTING, "connecting");
        assertEquals(List.of("UNKNOWN->CONNECTED", "CONNECTED->RECONNECTING", "RECONNECTING->CONNECTING"), rec.linkChanges);
        assertEquals(5300L, rec.heartbeats.get(0).lastQuoteAgeMs("EURUSD"));
        assertEquals("2026-10-12T09:15:07Z", rec.heartbeats.get(0).at().asText());
        assertEquals("connecting", stream.lastHeartbeat().connectionRaw());
        assertEquals(StreamState.OPEN, stream.state(), "a reconnecting broker link keeps the socket open");
    }

    @Test
    void reconnectsAfter1011AndResendsSubscriptions() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        stream.subscribe("EURUSD", List.of("M1"));
        stream.subscribe("GBPUSD");
        nextMessage();
        nextMessage();

        server.latest().close(1011, "connection unavailable too long");
        await(() -> rec.opens == 2, "reconnect");
        List<JsonNode> replay = new ArrayList<>();
        replay.add(nextMessage());
        replay.add(nextMessage());
        Collections.sort(replay, (a, b) -> a.get("symbol").asText().compareTo(b.get("symbol").asText()));
        assertEquals("EURUSD", replay.get(0).get("symbol").asText());
        assertEquals("subscribe", replay.get(0).get("action").asText());
        assertEquals("[\"M1\"]", replay.get(0).get("timeframes").toString());
        assertEquals("GBPUSD", replay.get(1).get("symbol").asText());
        assertFalse(replay.get(1).has("timeframes"));
        assertEquals("1011|connection unavailable too long|true", rec.closes.get(0));
        assertTrue(rec.linkChanges.contains("UNKNOWN->RECONNECTING"), "socket drop sets the link state to RECONNECTING");
        assertEquals(2, server.handshakes.size());
        server.handshakes.forEach(h -> assertEquals(KEY, h.apiKey()));
        assertEquals(1011, stream.lastCloseCode());
        await(() -> rec.positionSnapshots.size() == 2, "snapshot after reconnect");
        assertTrue(rec.positionSnapshots.get(1));
    }

    @Test
    void reconnectsAfterNetworkDropWithBackoff() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        stream.subscribe("EURUSD");
        nextMessage();
        server.latest().closeConnection(1006, "abnormal");
        await(() -> rec.opens == 2, "reconnect after drop");
        assertEquals("EURUSD", nextMessage().get("symbol").asText());
        assertEquals(Duration.ofMillis(20), rec.reconnectDelays.get(0));
    }

    @Test
    void noReconnectOn1008AndReasonSurfaced() throws Exception {
        server.rejectCode = 1008;
        server.rejectReason = "invalid API key";
        stream = api.stream(rec, fast());
        ExecutionException ex = assertThrows(ExecutionException.class, () -> stream.closedFuture().get(10, TimeUnit.SECONDS));
        StreamRejectedException rej = (StreamRejectedException) ex.getCause();
        assertEquals(1008, rej.closeCode());
        assertEquals("invalid API key", rej.reason());
        assertEquals(StreamState.CLOSED, stream.state());
        assertEquals(LinkState.CLOSED, stream.linkState());
        assertEquals(1008, stream.lastCloseCode());
        assertEquals("invalid API key", stream.lastCloseReason());
        assertEquals(List.of("1008|invalid API key|false"), rec.closes);
        Thread.sleep(200);
        assertEquals(1, server.handshakes.size(), "no reconnect after 1008");
        assertTrue(rec.reconnectDelays.isEmpty());
    }

    @Test
    void streamLimit1008IsNotRetried() throws Exception {
        server.rejectCode = 1008;
        server.rejectReason = "too many concurrent stream connections for this account (max 25)";
        // The server accepts the upgrade and then closes with 1008, so the socket does open first.
        stream = api.openStream(rec, fast());
        ExecutionException ex = assertThrows(ExecutionException.class, () -> stream.closedFuture().get(10, TimeUnit.SECONDS));
        assertInstanceOf(StreamRejectedException.class, ex.getCause());
        assertTrue(rec.closes.get(0).contains("max 25"));
        Thread.sleep(200);
        assertEquals(1, server.handshakes.size());
    }

    @Test
    void userCloseStopsReconnecting() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        stream.close();
        stream.closedFuture().get(10, TimeUnit.SECONDS);
        assertEquals(StreamState.CLOSED, stream.state());
        assertEquals(LinkState.CLOSED, stream.linkState());
        assertNull(stream.failure());
        Thread.sleep(200);
        assertEquals(1, server.handshakes.size());
    }

    @Test
    void subscriptionsBeforeOpenAreSentOnOpen() throws Exception {
        server.sendSnapshots = false;
        stream = new MarketStream(java.net.http.HttpClient.newHttpClient(),
                MetaTraderApi.streamUrl(server.url()), KEY, ID, rec, fast());
        stream.subscribe("EURUSD");
        stream.start();
        assertEquals("EURUSD", nextMessage().get("symbol").asText());
    }

    StreamOptions.Builder quick() {
        return StreamOptions.builder().heartbeat(false).reconnectBaseDelay(Duration.ofMillis(20))
                .reconnectMaxDelay(Duration.ofMillis(80));
    }

    @Test
    void deadSocketWithoutPongIsDroppedAndReconnected() throws Exception {
        server.answerPings = false;
        server.sendSnapshots = false;
        stream = api.stream(rec, quick().pingInterval(Duration.ofMillis(100)).idleTimeout(Duration.ofMillis(350)).build());
        stream.subscribe("EURUSD");
        await(() -> rec.opens >= 2, "reconnect after the idle timeout");
        assertTrue(server.pings.get() >= 2, "pings are sent even with heartbeat off");
        assertTrue(rec.closes.isEmpty(), "no close frame: the socket was declared dead");
        await(() -> server.messages.stream().filter(m -> m.contains("EURUSD")).count() >= 2,
                "the subscription is re-sent on the new socket");
        assertTrue(rec.errors.stream().anyMatch(t -> String.valueOf(t.getMessage()).contains("connection is dead")));
    }

    @Test
    void pongsKeepAQuietSocketAlive() throws Exception {
        server.sendSnapshots = false;
        stream = api.stream(rec, quick().pingInterval(Duration.ofMillis(100)).idleTimeout(Duration.ofMillis(350)).build());
        await(() -> stream.state() == StreamState.OPEN, "open");
        Thread.sleep(1200);
        assertEquals(1, server.handshakes.size());
        assertEquals(1, rec.opens);
        assertTrue(server.pings.get() >= 5);
    }

    @Test
    void firstConnectGivesUpAfterConnectTimeout() throws Exception {
        MetaTraderApi dead = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl("http://localhost:1").build();
        long t0 = System.nanoTime();
        StreamConnectException e = assertThrows(StreamConnectException.class,
                () -> dead.openStream(rec, quick().firstConnectTimeout(Duration.ofMillis(500)).build()));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms >= 300 && ms < 5000, "retried until the connect timeout, took " + ms + " ms");
        assertTrue(e.getMessage().contains("could not connect"));
        assertTrue(rec.reconnectDelays.size() >= 2, "first connect is retried with backoff");
        assertEquals(0, rec.opens);
    }

    @Test
    void defaultsAreFinite() {
        StreamOptions d = StreamOptions.defaults();
        assertEquals(20, d.maxReconnectAttempts());
        assertEquals(Duration.ofSeconds(60), d.firstConnectTimeout());
        assertEquals(Duration.ofSeconds(10), d.pingInterval());
        assertEquals(Duration.ofSeconds(25), d.idleTimeout());
    }

    @Test
    void reconnectAttemptsAreLimitedAndFailureSurfaced() throws Exception {
        MockStreamServer own = new MockStreamServer();
        own.start();
        await(() -> own.getPort() != 0, "port");
        MetaTraderApi a = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(own.url()).build();
        Recorder r = new Recorder();
        stream = a.stream(r, quick().maxReconnectAttempts(3).build());
        await(() -> stream.state() == StreamState.OPEN, "open");
        own.stop(500);
        ExecutionException ex = assertThrows(ExecutionException.class, () -> stream.closedFuture().get(10, TimeUnit.SECONDS));
        assertInstanceOf(StreamConnectException.class, ex.getCause());
        assertTrue(ex.getCause().getMessage().contains("3 failed reconnect attempts"));
        assertEquals(3, r.reconnectDelays.size());
        assertTrue(r.errors.stream().anyMatch(t -> t instanceof StreamConnectException), "final failure reaches onError");
        assertEquals(LinkState.CLOSED, stream.linkState());
    }

    @Test
    void handshake4xxIsFatal() throws Exception {
        try (MockApi http = new MockApi()) {
            http.always("/v1/stream", 401, "{\"error\":\"API key required\"}");
            MetaTraderApi a = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(http.baseUrl()).build();
            StreamRejectedException e = assertThrows(StreamRejectedException.class, () -> a.openStream(rec, quick().build()));
            assertEquals(401, e.httpStatus());
            assertEquals(1006, e.closeCode());
            Thread.sleep(200);
            assertEquals(1, http.requestsTo("/v1/stream").size(), "no reconnect after HTTP 4xx");
            assertTrue(rec.reconnectDelays.isEmpty());
        }
    }

    @Test
    void streamToStringHasNoKey() throws Exception {
        stream = api.stream(rec, fast());
        assertFalse(stream.toString().contains(KEY));
    }

    @Test
    void r10StartAfterCloseIsAClearError() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        stream.close();
        IllegalStateException e = assertThrows(IllegalStateException.class, stream::start);
        assertTrue(e.getMessage().contains("closed"));
        stream.closedFuture().get(5, TimeUnit.SECONDS);
        assertEquals(1, server.handshakes.size());
    }

    @Test
    void r10LinkStateAfterReconnectReturnsToLastHeartbeat() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        assertNull(stream.heartbeatState(), "null until the first HEARTBEAT");
        assertEquals(LinkState.UNKNOWN, stream.linkState());
        server.latest().send("{\"type\":\"HEARTBEAT\",\"data\":{\"connection\":\"weird\",\"symbols\":{}},\"at\":\"x\"}");
        await(() -> "weird".equals(stream.heartbeatState()), "raw value exposed");
        assertEquals(LinkState.UNKNOWN, stream.linkState());
        server.latest().send("{\"type\":\"HEARTBEAT\",\"data\":{\"connection\":\"connected\",\"symbols\":{}},\"at\":\"x\"}");
        await(() -> stream.linkState() == LinkState.CONNECTED, "connected");
        server.latest().close(1011, "connection unavailable too long");
        await(() -> rec.opens == 2, "reconnect");
        assertEquals(LinkState.CONNECTED, stream.linkState(), "back to the last HEARTBEAT value after reconnect");
        assertEquals("connected", stream.heartbeatState());
        assertTrue(rec.linkChanges.contains("CONNECTED->RECONNECTING"));
        assertTrue(rec.linkChanges.contains("RECONNECTING->CONNECTED"));
        stream.close();
        assertEquals("closed", stream.heartbeatState());
        assertEquals(LinkState.CLOSED, stream.linkState());
    }

    @Test
    void r10ReconnectWithoutHeartbeatsIsConnected() throws Exception {
        stream = api.stream(rec, quick().build());
        await(() -> stream.state() == StreamState.OPEN, "open");
        server.latest().close(1011, "x");
        await(() -> rec.opens == 2, "reconnect");
        assertEquals("connected", stream.heartbeatState(), "no heartbeat seen: connected on open after a reconnect");
    }

    @Test
    void r12StreamSymbolsAreTrimmed() throws Exception {
        server.sendSnapshots = false;
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        stream.subscribe("  EURUSD ");
        assertEquals("EURUSD", nextMessage().get("symbol").asText());
        assertEquals(Set.of("EURUSD"), stream.subscriptions().keySet());
        assertThrows(IllegalArgumentException.class, () -> stream.subscribe("   "));
        assertThrows(IllegalArgumentException.class, () -> stream.unsubscribe(""));
    }

    @Test
    void binaryFramesAreDecoded() throws Exception {
        server.sendSnapshots = false;
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        server.latest().send("{\"type\":\"QUOTE\",\"data\":{\"symbol\":\"EURUSD\",\"bid\":1.1,\"ask\":1.2}}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        await(() -> rec.quotes.size() == 1, "binary QUOTE");
        assertEquals(1.2, rec.quotes.get(0).ask());
    }

    @Test
    void handshakeSendsTheSdkUserAgent() throws Exception {
        stream = api.stream(rec, fast());
        await(() -> stream.state() == StreamState.OPEN, "open");
        assertEquals("metatraderapi-java/1.0.0", server.handshakes.get(0).userAgent());
    }

    @Test
    void handshakeErrorHasAMessage() throws Exception {
        try (MockApi http = new MockApi()) {
            http.always("/v1/stream", 401, "{\"error\":\"API key required\"}");
            MetaTraderApi a = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(http.baseUrl()).build();
            assertThrows(StreamRejectedException.class, () -> a.openStream(rec, quick().build()));
            assertTrue(rec.errors.stream().allMatch(t -> t.getMessage() != null && !t.getMessage().equals("null")),
                    rec.errors.toString());
            assertTrue(rec.errors.get(0).getMessage().contains("HTTP 401"));
        }
    }

    @Test
    void backoffDoublesAndCaps() {
        Duration base = Duration.ofSeconds(1);
        Duration max = Duration.ofSeconds(30);
        assertEquals(Duration.ofSeconds(1), MarketStream.backoff(1, base, max));
        assertEquals(Duration.ofSeconds(2), MarketStream.backoff(2, base, max));
        assertEquals(Duration.ofSeconds(4), MarketStream.backoff(3, base, max));
        assertEquals(Duration.ofSeconds(16), MarketStream.backoff(5, base, max));
        assertEquals(Duration.ofSeconds(30), MarketStream.backoff(6, base, max));
        assertEquals(Duration.ofSeconds(30), MarketStream.backoff(50, base, max));
    }
}
