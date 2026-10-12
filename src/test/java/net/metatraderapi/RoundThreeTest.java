package net.metatraderapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.metatraderapi.model.Order;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Regression tests for the round-3 audit rules (R1-R11) and findings. */
class RoundThreeTest {

    static final String KEY = RestClientTest.KEY;
    static final String ID = RestClientTest.ID;
    static final String ORDER = RestClientTest.ORDER_FILLED;

    MockApi mock;
    MockApi.RecordingSleeper sleeper;
    MetaTraderApi api;

    @BeforeEach
    void setUp() throws Exception {
        mock = new MockApi();
        sleeper = new MockApi.RecordingSleeper();
        api = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(mock.baseUrl()).sleeper(sleeper).build();
    }

    @AfterEach
    void tearDown() {
        mock.close();
    }

    // ---------------------------------------------------------------- R1 redirects

    @Test
    void r1RedirectsAreNeverFollowed() {
        for (String path : List.of("/OrderClose", "/OrderSend", "/AccountSummary")) {
            mock.always(path, 307, "", "location", mock.baseUrl() + "/stolen?x=1");
        }
        ApiException e = assertThrows(ApiException.class, () -> api.orderClose(1L));
        assertEquals(307, e.status());
        assertEquals(ApiException.class, e.getClass(), "a 3xx is a plain ApiException");
        assertThrows(ApiException.class, () -> api.orderSend("EURUSD", Operation.BUY, 0.01));
        e = assertThrows(ApiException.class, api::accountSummary);
        assertEquals(307, e.status());
        assertEquals(0, mock.requestsTo("/stolen").size(), "never follows, the key goes nowhere else");
        assertEquals(3, mock.requests.size(), "a 3xx is never retried");
    }

    // ---------------------------------------------------------------- R2 no hidden resend

    /** A raw HTTP/1.1 server: answers a scripted number of requests on one keep-alive connection, then drops. */
    static final class DropServer implements AutoCloseable {
        final ServerSocket server = new ServerSocket();
        final AtomicInteger requests = new AtomicInteger();
        final List<String> lines = new java.util.concurrent.CopyOnWriteArrayList<>();
        final int answerFirst;

        DropServer(int answerFirst) throws Exception {
            this.answerFirst = answerFirst;
            server.bind(new InetSocketAddress("localhost", 0));
            Thread t = new Thread(this::loop, "drop-server");
            t.setDaemon(true);
            t.start();
        }

        String url() {
            return "http://localhost:" + server.getLocalPort();
        }

        private void loop() {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    Thread t = new Thread(() -> serve(s));
                    t.setDaemon(true);
                    t.start();
                } catch (Exception e) {
                    return;
                }
            }
        }

        private void serve(Socket s) {
            try (s) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                OutputStream out = s.getOutputStream();
                while (true) {
                    String first = in.readLine();
                    if (first == null) {
                        return;
                    }
                    String l;
                    while ((l = in.readLine()) != null && !l.isEmpty()) {
                        // skip headers (GET only: no body)
                    }
                    lines.add(first);
                    int n = requests.incrementAndGet();
                    if (n > answerFirst) {
                        return; // the request was received: drop without any answer
                    }
                    byte[] body = RestClientTest.SUMMARY.getBytes(StandardCharsets.UTF_8);
                    out.write(("HTTP/1.1 200 OK\r\ncontent-type: application/json\r\ncontent-length: " + body.length
                            + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(body);
                    out.flush();
                }
            } catch (Exception ignored) {
                // closed
            }
        }

        @Override
        public void close() throws Exception {
            server.close();
        }
    }

    @Test
    void r2TradeIsSentOnceWhenTheConnectionDropsAfterSending() throws Exception {
        try (DropServer srv = new DropServer(1)) {
            MetaTraderApi a = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(srv.url()).sleeper(sleeper).build();
            a.accountSummary(); // leaves a pooled keep-alive connection behind
            RequestTimeoutException e = assertThrows(RequestTimeoutException.class, () -> a.orderClose(5L));
            assertEquals(0, e.status(), "no HTTP answer at all");
            assertTrue(e.getMessage().contains("may have been executed"));
            Thread.sleep(200);
            assertEquals(1, srv.lines.stream().filter(x -> x.contains("/OrderClose")).count(),
                    "the trade reached the server exactly once: " + srv.lines);
        }
    }

    @Test
    void r2EveryTradeKindIsSentOnce() throws Exception {
        try (DropServer srv = new DropServer(0)) {
            MetaTraderApi a = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(srv.url()).sleeper(sleeper).build();
            assertThrows(RequestTimeoutException.class, () -> a.orderSend("EURUSD", Operation.BUY, 0.01));
            assertThrows(RequestTimeoutException.class, () -> a.orderModify(1L, ModifyOptions.builder().stoploss(1).build()));
            assertThrows(RequestTimeoutException.class, () -> a.orderDelete(1L));
            assertThrows(RequestTimeoutException.class, () -> a.call("/SomeFutureWrite", Map.of()));
            Thread.sleep(200);
            assertEquals(4, srv.requests.get(), srv.lines.toString());
        }
    }

    @Test
    void r2ReadDropIsATransportErrorAndNotRetriedBySdk() throws Exception {
        try (DropServer srv = new DropServer(0)) {
            MetaTraderApi a = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(srv.url()).sleeper(sleeper).build();
            assertThrows(TransportException.class, a::accountSummary);
            Thread.sleep(200);
            assertEquals(1, srv.requests.get());
            assertTrue(sleeper.waits.isEmpty());
        }
    }

    @Test
    void r2ConnectFailureOnATradeIsNotSent() {
        MetaTraderApi dead = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl("http://localhost:1").build();
        assertInstanceOf(TransportException.class, assertThrows(MetaTraderApiException.class,
                () -> dead.orderSend("EURUSD", Operation.BUY, 0.01)), "a refused connect proves nothing was sent");
    }

    // ---------------------------------------------------------------- R3 trade policy cannot be overridden

    @Test
    void r3IdempotentIsIgnoredForWritePaths() {
        String chart = "/Open" + "Demo" + "ChartWithEa";
        for (String path : List.of("/OrderSend", "/OrderClose", "/OrderCloseDelete", "/ConnectEx", "/ConnectProxy",
                "/Disconnect", "/Reconnect", "/SymbolSelect", "/MarketBookAdd", "/DemoAccount/Open", chart)) {
            mock.always(path, 503, "{\"error\":\"TIMEOUT\"}", "retry-after", "0");
            int before = mock.requests.size();
            assertThrows(RequestTimeoutException.class, () -> api.call(path, Map.of(), true), path);
            assertEquals(before + 1, mock.requests.size(), path + " must not be retried even when marked idempotent");
        }
        assertTrue(sleeper.waits.isEmpty());
    }

    @Test
    void r3SharedPathTable() {
        assertFalse(MetaTraderApi.READ_PATHS.contains("/SymbolSelect"));
        assertFalse(MetaTraderApi.READ_PATHS.contains("/MarketBookAdd"));
        for (String p : List.of("/Mails", "/GetId", "/OrderCheck", "/PendingOrderHistory", "/news", "/ConnectState",
                "/NewEndpoint", "/OrderHistory")) {
            assertTrue(MetaTraderApi.READ_PATHS.contains(p), p);
        }
        assertEquals(88, MetaTraderApi.READ_PATHS.size(), "the list shared with the Node and Python SDKs");
        MetaTraderApi.WRITE_PATHS.forEach(p -> assertFalse(MetaTraderApi.READ_PATHS.contains(p), p));
        assertEquals(HttpCore.Kind.READ, MetaTraderApi.kindOf("/OrderHistory", true), "a documented read stays a read");
        assertEquals(HttpCore.Kind.TRADE, MetaTraderApi.kindOf("/OrderFuture", true), "write prefix blocks idempotent");
        assertEquals(HttpCore.Kind.TRADE, MetaTraderApi.kindOf("/MarketBookX", true));
        assertEquals(HttpCore.Kind.READ, MetaTraderApi.kindOf("/SomeFutureRead", true));
        for (String p : List.of("/ordersend", "/ORDERCLOSE", "/orderFuture", "/connectex", "/marketbookadd", "/symbolselect",
                "/openfoochartwithea", "/demoaccount/open")) {
            assertEquals(HttpCore.Kind.TRADE, MetaTraderApi.kindOf(p, true), p + ": write prefixes match in any case");
        }
        assertEquals(HttpCore.Kind.TRADE, MetaTraderApi.kindOf("/accountsummary"), "READ_PATHS lookup is exact-case");
        assertEquals(9, MetaTraderApi.NO_ID_PATHS.size());
    }

    // ---------------------------------------------------------------- R4 error classes

    @Test
    void r4TradeA503ThatIsNotNotSentMayHaveExecuted() {
        List<String> bodies = List.of("{\"error\":\"BILLING_UNAVAILABLE\"}", "{\"error\":\"SOMETHING_NEW\"}", "",
                "<html>x</html>", "[1,2]", "\"oops\"", "{\"error\":503}", "{\"error\":\"TIMEOUT\"}",
                "{\"error\":\"" + Errors.CONNECTION_NOT_READY + "\"}");
        for (String b : bodies) {
            mock.enqueue("/OrderSend", 503, b, "content-type", b.startsWith("<") ? "text/html" : "application/json");
            assertThrows(RequestTimeoutException.class, () -> api.orderSend("EURUSD", Operation.BUY, 0.01), b);
        }
        assertEquals(bodies.size(), mock.requests.size(), "none retried");
        for (int s = 520; s <= 524; s++) {
            mock.enqueue("/OrderClose", s, "<html>cdn</html>", "content-type", "text/html");
            assertThrows(RequestTimeoutException.class, () -> api.orderClose(1L));
        }
    }

    @Test
    void r4ReadA503IsConnectionNotReadyAfterRetries() {
        mock.always("/AccountSummary", 503, "{\"error\":\"ACCOUNT_RESUMING\"}", "retry-after", "0");
        ConnectionNotReadyException e = assertThrows(ConnectionNotReadyException.class, api::accountSummary);
        assertEquals("ACCOUNT_RESUMING", e.code());
        assertFalse(e.mayHaveExecuted());
        assertEquals(4, mock.requests.size());
        mock.always("/OpenedOrders", 503, "{\"error\":\"TIMEOUT\"}", "retry-after", "0");
        RequestTimeoutException t = assertThrows(RequestTimeoutException.class, api::openedOrders,
                "a read TIMEOUT stays the Timeout class after the retries (R12)");
        assertTrue(t.mayHaveExecuted());
        assertEquals(4, mock.requestsTo("/OpenedOrders").size());
        mock.always("/Ping", 522, "<html>cdn</html>", "content-type", "text/html");
        assertThrows(RequestTimeoutException.class, api::ping, "52x stays the may-have-executed class");
    }

    @Test
    void r12MayHaveExecutedOn500Trades() {
        mock.always("/OrderClose", 500, "{\"error\":\"" + Errors.CONNECTION_FAULT + "\"}");
        mock.always("/AccountSummary", 500, "{\"error\":\"" + Errors.CONNECTION_FAULT + "\"}");
        ServerException trade = assertThrows(ServerException.class, () -> api.orderClose(1L));
        assertTrue(trade.mayHaveExecuted());
        ServerException read = assertThrows(ServerException.class, api::accountSummary);
        assertFalse(read.mayHaveExecuted());
        mock.always("/OrderSend", 400, "{\"error\":\"BAD_REQUEST\"}");
        assertFalse(assertThrows(BadRequestException.class, () -> api.orderSend("EURUSD", Operation.BUY, 0.01))
                .mayHaveExecuted());
    }

    @Test
    void r12DefaultIdRules() {
        mock.always("/ConnectByToken", 200, "{}");
        mock.always("/EaUpload", 200, "{}");
        api.call("/ConnectByToken", Map.of());
        assertEquals(ID, mock.last().query().get("id"), "/ConnectByToken gets the default id");
        api.call("/EaUpload", Map.of());
        assertFalse(mock.last().query().containsKey("id"));
    }

    // ---------------------------------------------------------------- R5 secrets

    @Test
    void r5MalformedKeysAreRejectedWithAMaskedKey() {
        for (String bad : List.of("mt5api_SECRETNEWLINE_0123456789abcdef\n", " mt5api_SECRETSPACE", "mt5api_SEC RET",
                "mt5api_TAB\tX", "")) {
            KeyFormatException e = assertThrows(KeyFormatException.class,
                    () -> MetaTraderApi.builder().apiKey(bad).accountId(ID).baseUrl(mock.baseUrl()).build());
            assertFalse(e.getMessage().contains("SECRET"), e.getMessage());
            assertFalse(e.toString().contains("SECRET"));
        }
        KeyFormatException m = assertThrows(KeyFormatException.class,
                () -> ProvisioningClient.builder().managementKey("mt5mgmt_SECRETNEWLINE_0123456789ab\n").build());
        assertFalse(m.getMessage().contains("SECRETNEWLINE"));
        assertTrue(m.getMessage().contains("mt5mgmt_***"));
        assertEquals(0, mock.requests.size());
    }

    // ---------------------------------------------------------------- R6 filled

    @Test
    void r6OnlyTheInteger10009IsFilled() {
        String base = "{\"ticket\":1,\"symbol\":\"EURUSD\",\"state\":";
        Map<String, Boolean> cases = Map.of("10009", true, "\"10009\"", true, "10009.5", false, "10009.0", true,
                "99999999999", false, "\"10009x\"", false, "null", false, "true", false);
        cases.forEach((v, filled) -> {
            Order o = Order.from(HttpCore.parse(base + v + "}"));
            assertEquals(filled, o.isFilled(), v);
        });
        assertNull(Order.from(HttpCore.parse(base + "99999999999}")).state(), "no int overflow into a fake retcode");
        mock.always("/OrderSend", 200, "{\"ticket\":0,\"symbol\":\"EURUSD\"}");
        OrderRejectedException e = assertThrows(OrderRejectedException.class, () -> api.orderSend("EURUSD", Operation.BUY,
                0.01, OrderSendOptions.builder().raiseOnReject(true).build()));
        assertNull(e.retcode());
        assertTrue(e.getMessage().contains("no state in response"), e.getMessage());
        mock.always("/OrderSend", 200, "{\"ticket\":0,\"state\":10009.5}");
        assertThrows(OrderRejectedException.class, () -> api.orderSend("EURUSD", Operation.BUY, 0.01,
                OrderSendOptions.builder().raiseOnReject(true).build()));
    }

    // ---------------------------------------------------------------- R7 numbers

    @Test
    void r7NonFiniteNumbersAreRejectedLocally() {
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> api.orderSend("EURUSD", Operation.BUY, bad));
            assertThrows(IllegalArgumentException.class, () -> api.orderSend("EURUSD", Operation.BUY_LIMIT, 0.01,
                    OrderSendOptions.builder().price(bad).build()));
            assertThrows(IllegalArgumentException.class, () -> api.orderClose(1L, CloseOptions.builder().lots(bad).build()));
            assertThrows(IllegalArgumentException.class, () -> api.requiredMargin("EURUSD", bad, Operation.BUY, null));
            assertThrows(IllegalArgumentException.class, () -> api.call("/Symbols", Map.of("x", bad)));
        }
        assertEquals(0, mock.requests.size());
    }

    @Test
    void r7PlainDecimalsWithAtMostTenPlaces() {
        assertEquals("0", Params.plain(1e-11));
        assertEquals("0", Params.plain(-0.0));
        assertEquals("0.0000001235", Params.plain(1.2345678e-7));
        assertEquals("1.2345678901", Params.plain(1.23456789012345));
        assertEquals("0.01", Params.plain(0.01));
        assertEquals("100", Params.plain(100.0));
        assertEquals("-1.5", Params.plain(-1.5));
        assertEquals("1" + "0".repeat(300), Params.plain(1e300));
        mock.always("/OrderSend", 200, ORDER);
        api.orderSend("EURUSD", Operation.BUY, 1e-7);
        assertEquals("0.0000001", mock.last().query().get("volume"));
    }

    // ---------------------------------------------------------------- R8 operation names

    @Test
    void r8OperationNames() {
        Map<String, Operation> ok = Map.of("BUY_LIMIT", Operation.BUY_LIMIT, " buy ", Operation.BUY,
                "buy-limit", Operation.BUY_LIMIT, "Sell Stop Limit", Operation.SELL_STOP_LIMIT, "0", Operation.BUY,
                "3", Operation.SELL_LIMIT, "7", Operation.SELL_STOP_LIMIT, "sellstop", Operation.SELL_STOP);
        ok.forEach((k, v) -> assertEquals(v, Operation.of(k), k));
        for (String bad : List.of("8", "-1", "10", "long", "", "b uy x")) {
            assertThrows(IllegalArgumentException.class, () -> Operation.of(bad), bad);
        }
        assertEquals(Operation.SELL, Operation.fromCode(1));
        assertEquals(5, Operation.SELL_STOP.code());
        mock.always("/OrderSend", 200, ORDER);
        api.orderSend("EURUSD", "2", 0.01, OrderSendOptions.builder().price(1.0).build());
        assertEquals("BuyLimit", mock.last().query().get("operation"), "always sent as the canonical name");
    }

    // ---------------------------------------------------------------- R9 Retry-After

    @Test
    void r9RetryAfterParsing() {
        Instant now = Instant.parse("2026-10-13T10:00:00Z");
        assertEquals(1, HttpCore.retryAfterHeader("0.4", now));
        assertEquals(2, HttpCore.retryAfterHeader("1.5", now));
        assertEquals(0, HttpCore.retryAfterHeader("0", now));
        assertEquals(7, HttpCore.retryAfterHeader("7", now));
        assertEquals(5, HttpCore.retryAfterHeader("Tue, 13 Oct 2026 10:00:05 GMT", now));
        assertEquals(0, HttpCore.retryAfterHeader("Wed, 21 Oct 2015 07:28:00 GMT", now));
        for (String bad : List.of("-1", "0x10", "1d", "30f", "Infinity", "NaN", "garbage", "", "1e2")) {
            assertNull(HttpCore.retryAfterHeader(bad, now), bad);
        }
        mock.enqueue("/AccountSummary", 429, "{\"error\":\"RATE_LIMITED\",\"retryAfterSeconds\":3}", "retry-after", "-1");
        mock.enqueue("/AccountSummary", 429, "{\"error\":\"RATE_LIMITED\"}", "retry-after", "0x10");
        mock.enqueue("/AccountSummary", 200, RestClientTest.SUMMARY);
        api.accountSummary();
        assertEquals(List.of(Duration.ofSeconds(3), Duration.ofSeconds(2)), sleeper.waits,
                "bad header: body.retryAfterSeconds, else the backoff");
        mock.always("/Ping", 429, "{\"error\":\"RATE_LIMITED\"}", "retry-after", "31");
        assertThrows(RateLimitedException.class, api::ping);
        assertEquals(1, mock.requestsTo("/Ping").size(), "a wait above 30 s raises at once");
    }

    // ---------------------------------------------------------------- other findings

    @Test
    void unexpectedShapesRaise() {
        mock.always("/Ping", 200, "");
        mock.always("/SymbolList", 200, "{\"symbols\":[]}");
        mock.always("/AccountSummary", 200, "not json at all", "content-type", "text/plain");
        mock.always("/IsInvestor", 200, "<html>login</html>", "content-type", "text/html");
        mock.always("/OrderHistory", 200, "null");
        mock.always("/ServerTimezone", 200, "\"180\"");
        assertThrows(UnexpectedResponseException.class, api::ping);
        assertThrows(UnexpectedResponseException.class, api::symbolList);
        assertThrows(UnexpectedResponseException.class, api::accountSummary);
        assertThrows(UnexpectedResponseException.class, api::isInvestor);
        assertThrows(UnexpectedResponseException.class, api::orderHistory);
        assertThrows(UnexpectedResponseException.class, api::serverTimezone);
        assertEquals(6, mock.requests.size(), "a bad 2xx shape is not retried");
    }

    @Test
    void callPathRules() {
        for (String bad : List.of("/AccountSummary?x=1", "/AccountSummary#frag", "/Account Summary", "AccountSummary",
                "/", "/a/../b", "/x\n", "//AccountSummary", "/./AccountSummary", "/a/.", "/..")) {
            assertThrows(IllegalArgumentException.class, () -> api.call(bad, Map.of()), bad);
        }
        assertEquals(0, mock.requests.size());
        mock.always("/news", 200, "{\"events\":[]}");
        mock.always("/ConnectState", 200, "{\"connections\":[]}");
        api.call("/news", Map.of());
        assertFalse(mock.last().query().containsKey("id"), "/news takes no id");
        api.call("/ConnectState", Map.of());
        assertFalse(mock.last().query().containsKey("id"));
        mock.always("/Symbols", 200, "1");
        api.call("/Symbols", Map.of());
        assertEquals(ID, mock.last().query().get("id"));
    }

    @Test
    void accountIdIsOptionalForNewsAndAllConnections() {
        MetaTraderApi noAcc = MetaTraderApi.builder().apiKey(KEY).baseUrl(mock.baseUrl()).build();
        mock.always("/news", 200, "{\"events\":[]}");
        mock.always("/ConnectState", 200, "{\"connections\":[]}");
        noAcc.news();
        noAcc.connectState();
        assertThrows(IllegalStateException.class, noAcc::accountSummary);
        assertThrows(IllegalStateException.class, () -> noAcc.call("/Symbols", Map.of()));
        assertEquals(2, mock.requests.size());
    }

    @Test
    void getQuoteCacheBypassAndDeleteCloseByRaiseOnReject() {
        mock.always("/GetQuote", 200, "{\"symbol\":\"EURUSD\",\"bid\":1,\"ask\":2}");
        api.getQuote("EURUSD", false);
        assertEquals("0", mock.last().query().get("cached"));
        api.getQuote("EURUSD");
        assertFalse(mock.last().query().containsKey("cached"));
        mock.always("/OrderDelete", 200, "{\"ticket\":5,\"state\":10013}");
        mock.always("/OrderCloseBy", 200, "{\"ticket\":5,\"state\":10013}");
        assertThrows(OrderRejectedException.class, () -> api.orderDelete(5L, true));
        assertThrows(OrderRejectedException.class, () -> api.orderCloseBy(5L, 6L, true));
        assertFalse(api.orderDelete(5L).isFilled());
    }

    @Test
    void ticketsAndCountsAreValidatedLocally() {
        assertThrows(IllegalArgumentException.class, () -> api.openedOrder(-1L));
        assertThrows(IllegalArgumentException.class, () -> api.orderClose(-1L));
        assertThrows(IllegalArgumentException.class, () -> api.orderCloseBy(1L, -2L));
        assertThrows(IllegalArgumentException.class, () -> api.historyDealsByPositionId(-5L));
        assertThrows(IllegalArgumentException.class, () -> api.priceHistoryEx("EURUSD", "2026-10-01", 0, "M1"));
        assertThrows(IllegalArgumentException.class, () -> api.orderHistoryPagination(null, null, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> api.orderHistoryPagination(null, null, 10, 0));
        assertEquals(0, mock.requests.size());
    }

    @Test
    void getQuoteManyRejectsBlankEntries() {
        assertThrows(IllegalArgumentException.class, () -> api.getQuoteMany(List.of("")));
        assertThrows(IllegalArgumentException.class, () -> api.getQuoteMany(List.of("EURUSD", " ")));
        assertThrows(IllegalArgumentException.class, () -> api.getQuoteMany(List.of()));
        assertEquals(0, mock.requests.size());
    }

    @Test
    void lastResponseHeadersExposeReplay() {
        mock.always("/OrderSend", 200, ORDER, "Idempotent-Replay", "true");
        api.orderSend("EURUSD", Operation.BUY, 0.01, OrderSendOptions.builder().clientOrderId("c-1").build());
        assertTrue(api.lastWasIdempotentReplay());
        assertEquals("39", api.lastResponseHeaders().get("x-ratelimit-remaining").get(0));
        mock.always("/Ping", 200, "\"pong\"");
        api.ping();
        assertFalse(api.lastWasIdempotentReplay());
    }

    @Test
    void provisioningArgumentChecks() {
        ProvisioningClient p = ProvisioningClient.builder().managementKey(ProvisioningTest.MGMT).baseUrl(mock.baseUrl())
                .sleeper(sleeper).build();
        var b = ProvisioningClient.CreateSeatRequest.builder().brokerServer("S").brokerLogin("123");
        assertThrows(IllegalArgumentException.class, () -> b.brokerPassword("x".repeat(201)).build());
        assertThrows(IllegalArgumentException.class, () -> b.brokerPassword("pw\nx").build());
        assertThrows(IllegalArgumentException.class, () -> b.brokerPassword("pw").label("x".repeat(81)).build());
        assertThrows(IllegalArgumentException.class, () -> b.brokerPassword("pw").label(" ").build());
        assertThrows(IllegalArgumentException.class, () -> ProvisioningClient.CreateSeatRequest.builder()
                .brokerServer("S").brokerLogin(" 123").brokerPassword("pw").build());
        assertThrows(IllegalArgumentException.class, () -> p.waitUntilActive("s1", Duration.ofSeconds(5), Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> p.waitUntilActive("s1", Duration.ofSeconds(-1), Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> p.waitUntilActive(" ", Duration.ofSeconds(5), Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> p.getSeat(" "));
        assertEquals(0, mock.requests.size());
        mock.always("/v1/seats/s1", 200, "{\"seat\":{\"id\":\"s1\",\"status\":\"PENDING\"}}");
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        ProvisioningClient timed = ProvisioningClient.builder().managementKey(ProvisioningTest.MGMT).baseUrl(mock.baseUrl())
                .sleeper(d -> clock.addAndGet(d.toMillis())).clock(clock::get).build();
        ProvisioningClient.SeatTimeoutException t = assertThrows(ProvisioningClient.SeatTimeoutException.class,
                () -> timed.waitUntilActive("s1", Duration.ofMillis(600), Duration.ofMillis(200)));
        assertTrue(t.getMessage().contains("after 0.6 s"), t.getMessage());
        mock.always("/v1/seats", 200, "null");
        assertThrows(UnexpectedResponseException.class, p::listSeats);
    }
}
