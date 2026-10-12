package net.metatraderapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import net.metatraderapi.model.AccountSummary;
import net.metatraderapi.model.ConnectState;
import net.metatraderapi.model.Order;
import net.metatraderapi.model.OrderHistory;
import net.metatraderapi.model.Quote;
import net.metatraderapi.model.SymbolParams;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RestClientTest {

    static final String KEY = "mt5api_unit_test_key";
    static final String ID = "7f123497-63b2-496d-864d-cf3657f73b1f";
    static final String OTHER = "3f0c1111-2222-4333-8444-555566667777";

    static final String SUMMARY = "{\"balance\": 10000.0, \"credit\": 0.0, \"profit\": 0.0, \"equity\": 10000.0, "
            + "\"margin\": 0.0, \"freeMargin\": 10000.0, \"marginLevel\": 0.0, \"leverage\": 100, \"currency\": \"USD\", "
            + "\"method\": 0, \"type\": \"demo\", \"isInvestor\": false, \"synced\": true, \"currencyDigits\": 2, "
            + "\"someNewField\": 42}";

    /** The OrderSend acknowledgement as documented: SL/TP/magic are not echoed, comment is the broker's text. */
    static final String ORDER_FILLED = "{\"ticket\": 123456789, \"symbol\": \"EURUSD\", \"orderType\": 0, \"lots\": 0.1, "
            + "\"volume\": 1000, \"openPrice\": 1.08734, \"stopLoss\": 0.0, \"takeProfit\": 0.0, \"expertId\": 0, "
            + "\"comment\": \"Request executed\", \"state\": 10009, \"openTime\": \"2026-10-12T09:15:02Z\", "
            + "\"openTimestampUTC\": 1791796502, \"digits\": 5, \"contractSize\": 100000.0, \"requestId\": 1}";

    static final String ORDER_REFUSED = "{\"ticket\": 0, \"symbol\": \"EURUSD\", \"orderType\": 0, \"lots\": 0.1, "
            + "\"volume\": 1000, \"state\": 10016}";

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

    // ---------------------------------------------------------------- auth + id

    @Test
    void sendsApiKeyHeaderAndIdOnEveryCall() {
        mock.always("/AccountSummary", 200, SUMMARY);
        AccountSummary s = api.accountSummary();
        MockApi.Req r = mock.last();
        assertEquals("GET", r.method());
        assertEquals(KEY, r.header("x-api-key"));
        assertNull(r.header("authorization"));
        assertEquals(ID, r.query().get("id"));
        assertFalse(r.query().containsKey("apiKey"), "the key must never go into the URL");
        assertEquals(10000.0, s.balance());
        assertEquals("demo", s.type());
        assertEquals(Boolean.TRUE, s.synced());
        assertEquals(100L, s.leverage());
        assertEquals(42, s.raw().get("someNewField").asInt(), "unknown fields stay available in raw()");
    }

    @Test
    void withAccountOverridesIdForThatClientOnly() {
        mock.always("/OpenedOrders", 200, "[" + ORDER_FILLED + "]");
        api.withAccount(OTHER).openedOrders();
        assertEquals(OTHER, mock.last().query().get("id"));
        api.openedOrders();
        assertEquals(ID, mock.last().query().get("id"));
    }

    @Test
    void genericCallValidatesPathAndAddsId() {
        mock.always("/Symbols", 200, "812");
        assertThrows(IllegalArgumentException.class, () -> api.call("Symbols"));
        assertEquals(0, mock.requests.size());
        JsonNode n = api.call("/Symbols");
        assertEquals(812, n.asInt());
        assertEquals(ID, mock.last().query().get("id"));
        api.call("/Symbols", Map.of("id", OTHER));
        assertEquals(OTHER, mock.last().query().get("id"));
    }

    @Test
    void newsHasNoAccountId() {
        mock.always("/news", 200, "{\"count\":1,\"stale\":false,\"updatedAt\":null,\"events\":[{\"title\":\"CPI\","
                + "\"country\":\"USD\",\"impact\":\"High\",\"time\":\"2026-10-14T12:30:00Z\",\"forecast\":\"0.3%\",\"previous\":\"0.2%\"}]}");
        var news = api.news("USD", "High");
        MockApi.Req r = mock.last();
        assertFalse(r.query().containsKey("id"));
        assertEquals("USD", r.query().get("country"));
        assertEquals("High", r.query().get("impact"));
        assertEquals(KEY, r.header("x-api-key"));
        assertEquals(1, news.events().size());
        assertEquals("CPI", news.events().get(0).title());
    }

    // ---------------------------------------------------------------- typed reads

    @Test
    void primitiveEndpoints() {
        mock.always("/Ping", 200, "\"pong\"");
        mock.always("/IsInvestor", 200, "false");
        mock.always("/CheckConnect", 200, "true");
        mock.always("/ServerTimezone", 200, "180");
        mock.always("/IsTradeSession", 200, "true");
        mock.always("/SymbolList", 200, "[\"EURUSD.m\",\"XAUUSDm\"]");
        mock.always("/RequiredMargin", 200, "108.73");
        assertEquals("pong", api.ping());
        assertFalse(api.isInvestor());
        assertTrue(api.checkConnect());
        assertEquals(180, api.serverTimezone());
        assertTrue(api.isTradeSession("EURUSD.m"));
        assertEquals("EURUSD.m", mock.last().query().get("symbol"));
        assertEquals(List.of("EURUSD.m", "XAUUSDm"), api.symbolList());
        assertEquals(108.73, api.requiredMargin("EURUSD.m", 0.1, Operation.BUY, null));
        MockApi.Req r = mock.last();
        assertEquals("0.1", r.query().get("lots"));
        assertEquals("Buy", r.query().get("operation"));
        assertFalse(r.query().containsKey("price"));
    }

    @Test
    void quotesAndSymbolParams() {
        mock.always("/GetQuote", 200, "{\"symbol\":\"EURUSD\",\"bid\":1.08731,\"ask\":1.08734,\"time\":\"2026-10-12T09:15:02Z\",\"last\":0,\"volume\":0}",
                "x-cache", "HIT");
        mock.always("/GetQuoteMany", 200, "[{\"symbol\":\"EURUSD\",\"bid\":1.1,\"ask\":1.2},{\"symbol\":\"GBPUSD\",\"bid\":1.3,\"ask\":1.4}]");
        mock.always("/SymbolParams", 200, "{\"symbol\":\"EURUSD\",\"symbolInfo\":{\"digits\":5,\"stopsLevel\":10,\"freezeLevel\":0},"
                + "\"symbolGroup\":{\"minVolume\":100,\"maxVolume\":1000000,\"volumeStep\":100}}");
        Quote q = api.getQuote("EURUSD");
        assertEquals(1.08734, q.ask());
        List<Quote> many = api.getQuoteMany(List.of("EURUSD", "GBPUSD"));
        assertEquals("EURUSD,GBPUSD", mock.last().query().get("symbols"), "multi-symbol params are comma-joined");
        assertEquals(2, many.size());
        SymbolParams sp = api.symbolParams("EURUSD");
        assertEquals(0.01, sp.minVolumeLots());
        assertEquals(0.01, sp.volumeStepLots());
        assertEquals(10L, sp.stopsLevel());
    }

    @Test
    void connectStateOneAndAll() {
        mock.enqueue("/ConnectState", 200, "{\"id\":\"" + ID + "\",\"status\":\"ACTIVE\",\"connected\":true,\"statusReason\":null,"
                + "\"platform\":\"MT5\",\"brokerLogin\":\"12345678\",\"brokerServer\":\"ICMarketsSC-Demo\"}");
        mock.enqueue("/ConnectState", 200, "{\"connections\":[{\"id\":\"a\",\"status\":\"ERROR\",\"statusReason\":\"wrong password\"}]}");
        ConnectState cs = api.connectState(ID);
        assertTrue(cs.isActive());
        assertEquals(ID, mock.last().query().get("id"));
        List<ConnectState> all = api.connectState();
        assertFalse(mock.last().query().containsKey("id"), "no argument = all connections");
        assertEquals("wrong password", all.get(0).statusReason());
    }

    // ---------------------------------------------------------------- dates

    @Test
    void dateFormattingIsIsoUtcOrUnixSeconds() {
        assertEquals("2026-10-01T00:00:00Z", Dates.format(Instant.parse("2026-10-01T00:00:00.123Z")));
        assertEquals("2026-10-01T00:00:00Z", Dates.format(LocalDate.of(2026, 10, 1)));
        assertEquals("2026-09-30T22:00:00Z",
                Dates.format(OffsetDateTime.of(2026, 10, 1, 1, 0, 0, 0, ZoneOffset.ofHours(3))));
        assertEquals("1791796502", Dates.format(1791796502L));
        assertEquals("2026-10-01", Dates.format("2026-10-01"));
        assertThrows(IllegalArgumentException.class, () -> Dates.format(1.5));
        assertEquals("1791796502", Dates.format(1791796502123L), "milliseconds become seconds");
        assertEquals("100000000000", Dates.format(100_000_000_000L), "the threshold itself is seconds");
        assertEquals("100000000", Dates.format(100_000_000_001L));
        assertThrows(IllegalArgumentException.class, () -> Dates.format(""));
        assertThrows(IllegalArgumentException.class, () -> Dates.format("   "));
        assertThrows(IllegalArgumentException.class, () -> Dates.format(-1L));
        assertThrows(IllegalArgumentException.class, () -> api.orderHistory("", null));

        mock.always("/OrderHistory", 200, "{\"orders\":[" + ORDER_FILLED + "],\"internalDeals\":[],\"internalOrders\":[],"
                + "\"action\":0,\"partialResponse\":false}");
        OrderHistory h = api.orderHistory(Instant.parse("2026-10-01T00:00:00Z"), 1791796502L);
        MockApi.Req r = mock.last();
        assertEquals("2026-10-01T00:00:00Z", r.query().get("from"));
        assertEquals("1791796502", r.query().get("to"));
        assertEquals(1, h.orders().size());
        assertEquals(Boolean.FALSE, h.partialResponse());

        api.orderHistory();
        assertFalse(mock.last().query().containsKey("from"));
        assertFalse(mock.last().query().containsKey("to"));
    }

    @Test
    void paginationAndPriceHistory() {
        mock.always("/OrderHistoryPagination", 200, "{\"orders\":[],\"partialResponse\":true}");
        mock.always("/PriceHistory", 200, "[{\"time\":\"2026-10-01T00:00:00Z\",\"openPrice\":1.1,\"highPrice\":1.2,"
                + "\"lowPrice\":1.0,\"closePrice\":1.15,\"tickVolume\":120,\"spread\":2,\"volume\":0}]");
        OrderHistory p = api.orderHistoryPagination(null, null, 50, 2);
        assertEquals("50", mock.last().query().get("ordersPerPage"));
        assertEquals("2", mock.last().query().get("pageNumber"));
        assertTrue(p.partialResponse());
        var bars = api.priceHistory("EURUSD", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 2), "H1");
        assertEquals("2026-10-01T00:00:00Z", mock.last().query().get("from"));
        assertEquals("H1", mock.last().query().get("timeFrame"));
        assertEquals(1.15, bars.get(0).closePrice());
    }

    // ---------------------------------------------------------------- orders

    @Test
    void operationNamesInAnyCase() {
        assertEquals(Operation.BUY, Operation.of("buy"));
        assertEquals(Operation.BUY_LIMIT, Operation.of("BUYLIMIT"));
        assertEquals(Operation.BUY_LIMIT, Operation.of("buy_limit"));
        assertEquals(Operation.SELL_STOP_LIMIT, Operation.of("Sell Stop-Limit"));
        assertThrows(IllegalArgumentException.class, () -> Operation.of("long"));
        assertThrows(IllegalArgumentException.class, () -> Operation.of(null));
        mock.always("/OrderSend", 200, ORDER_FILLED);
        mock.always("/RequiredMargin", 200, "12.5");
        api.orderSend("EURUSD", "sellstop", 0.01, OrderSendOptions.builder().price(1.05).build());
        assertEquals("SellStop", mock.last().query().get("operation"));
        api.requiredMargin("EURUSD", 0.01, "SELL", null);
        assertEquals("Sell", mock.last().query().get("operation"));
        api.call("/OrderSend", Map.of("symbol", "EURUSD", "operation", "buy", "volume", 0.01, "clientOrderId", "c-1"));
        assertEquals("Buy", mock.last().query().get("operation"), "call() normalises operation names too");
        assertEquals(0, mock.requests.stream().filter(r -> r.query().get("operation") == null).count());
        assertThrows(IllegalArgumentException.class, () -> api.orderSend("EURUSD", "hodl", 0.01, null));
    }

    @Test
    void historyPositionsAreOrders() {
        mock.always("/HistoryPositions", 200, "[" + ORDER_FILLED + "]");
        assertEquals(123456789L, api.historyPositions().get(0).ticket());
    }

    @Test
    void licenseIsPackagedInMetaInf() throws Exception {
        // Other jars on the test classpath have their own META-INF/LICENSE: look in this SDK's output.
        java.nio.file.Path root = java.nio.file.Path.of(
                MetaTraderApi.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        java.nio.file.Path lic = root.resolve("META-INF/LICENSE");
        assertTrue(java.nio.file.Files.exists(lic), "META-INF/LICENSE is packaged with the classes");
        assertTrue(java.nio.file.Files.readString(lic).contains("Copyright (c) 2026 Apex Vanguard Dynamics LLC"));
    }

    @Test
    void toStringNeverShowsKeys() {
        assertFalse(api.toString().contains(KEY));
        assertTrue(api.toString().contains(ID));
        assertFalse(api.withAccount(OTHER).toString().contains(KEY));
    }

    @Test
    void orderSendGeneratesValidClientOrderIdAndSendsOperationName() {
        mock.always("/OrderSend", 200, ORDER_FILLED);
        Order o = api.orderSend("EURUSD", Operation.BUY_LIMIT, 0.1,
                OrderSendOptions.builder().price(1.08).stoploss(1.07).takeprofit(1.095).expertId(42).comment("bot-1").build());
        MockApi.Req r = mock.last();
        assertEquals("BuyLimit", r.query().get("operation"));
        assertEquals("0.1", r.query().get("volume"));
        assertEquals("1.08", r.query().get("price"));
        assertEquals("42", r.query().get("expertId"));
        String cid = r.query().get("clientOrderId");
        assertTrue(cid.matches("^mtapi-[0-9a-f]{24}$"), cid);
        assertTrue(ClientOrderIds.isValid(cid));
        assertTrue(o.isFilled());
        assertTrue(MetaTraderApi.isFilled(o));
        assertEquals(123456789L, o.ticket());

        api.orderSend("EURUSD", Operation.SELL, 0.1);
        String cid2 = mock.last().query().get("clientOrderId");
        assertFalse(cid.equals(cid2), "every order gets a new id");
    }

    @Test
    void callerClientOrderIdIsValidatedLocally() {
        assertThrows(IllegalArgumentException.class,
                () -> OrderSendOptions.builder().clientOrderId("bad id with spaces"));
        assertThrows(IllegalArgumentException.class,
                () -> OrderSendOptions.builder().clientOrderId("x".repeat(65)));
        assertThrows(IllegalArgumentException.class, () -> OrderSendOptions.builder().clientOrderId(""));
        assertEquals(0, mock.requests.size());

        mock.always("/OrderSend", 200, ORDER_FILLED);
        api.orderSend("EURUSD", Operation.BUY, 0.01,
                OrderSendOptions.builder().clientOrderId("sig-7781-acct-3:a.b_c").build());
        assertEquals("sig-7781-acct-3:a.b_c", mock.last().query().get("clientOrderId"));
    }

    @Test
    void refusalIsHttp200WithState() {
        mock.always("/OrderSend", 200, ORDER_REFUSED);
        Order o = api.orderSend("EURUSD", Operation.BUY, 0.1);
        assertFalse(o.isFilled());
        assertEquals(10016, o.state());
        assertEquals("Invalid stops in the request", o.stateDescription());

        OrderRejectedException e = assertThrows(OrderRejectedException.class, () -> api.orderSend("EURUSD", Operation.BUY, 0.1,
                OrderSendOptions.builder().raiseOnReject(true).build()));
        assertEquals(10016, e.retcode());
        assertEquals(10016, e.order().state());
    }

    @Test
    void retcodeTable() {
        assertEquals("Requote", Retcodes.meaning(10004));
        assertEquals("Request completed", Retcodes.meaning(10009));
        assertEquals("Market is closed", Retcodes.meaning(10018));
        assertEquals("Opposite positions on a single symbol are disabled", Retcodes.meaning(10046));
        assertNull(Retcodes.meaning(10037), "10037 is not a code; nothing invented");
        assertNull(Retcodes.meaning(134));
        assertTrue(Retcodes.isDone(10009));
        assertFalse(Retcodes.isDone(10008), "only 10009 is success on the classic endpoints");
        assertEquals(41, Retcodes.table().size());
    }

    @Test
    void modifyCloseDeleteCloseBy() {
        mock.always("/OrderModify", 200, ORDER_FILLED);
        mock.always("/OrderClose", 200, ORDER_FILLED);
        mock.always("/OrderDelete", 200, ORDER_FILLED);
        mock.always("/OrderCloseBy", 200, ORDER_FILLED);
        api.orderModify(123456789L, ModifyOptions.builder().stoploss(1.081).build());
        assertEquals("123456789", mock.last().query().get("ticket"));
        assertEquals("1.081", mock.last().query().get("stoploss"));
        assertFalse(mock.last().query().containsKey("takeprofit"), "omitted values are kept");
        api.orderClose(123456789L, CloseOptions.builder().lots(0.05).build());
        assertEquals("0.05", mock.last().query().get("lots"));
        api.orderClose(123456789L);
        assertFalse(mock.last().query().containsKey("lots"));
        api.orderDelete(5L);
        assertEquals("5", mock.last().query().get("ticket"));
        api.orderCloseBy(5L, 6L);
        assertEquals("6", mock.last().query().get("opposite"));
        assertEquals(ID, mock.last().query().get("id"));
    }

    // ---------------------------------------------------------------- errors

    @Test
    void errorMappingFollowsDocumentedTable() {
        record Case(int status, String body, Class<? extends ApiException> type) {
        }
        List<Case> cases = List.of(
                new Case(401, "{\"error\":\"missing x-api-key header\"}", AuthException.class),
                new Case(403, "{\"error\":\"read-only key: trading is not permitted\"}", AuthException.class),
                new Case(400, "{\"error\":\"missing account id -- pass ?id=<accountUUID>\"}", BadRequestException.class),
                new Case(400, "{\"error\":\"TRADE_REQUEST_ERROR\",\"message\":\"unknown symbol EURUSDX\",\"command_id\":7}", BadRequestException.class),
                new Case(422, "{\"error\":\"IDEMPOTENCY_KEY_REUSED\",\"message\":\"Use a NEW clientOrderId for every new order.\"}", BadRequestException.class),
                new Case(402, "{\"error\":\"NO_SUBSCRIPTION\",\"message\":\"...\",\"subscribeAt\":\"/v1/billing/subscribe\"}", PaymentRequiredException.class),
                new Case(404, "{\"error\":\"account not found\"}", NotFoundException.class),
                new Case(409, "{\"error\":\"IDEMPOTENCY_UNCERTAIN\"}", ConflictException.class),
                new Case(500, "{\"error\":\"" + Errors.CONNECTION_FAULT + "\",\"command_id\":3}", ServerException.class),
                new Case(501, "{\"error\":\"" + Errors.ENDPOINT_NOT_AVAILABLE + "\"}", ServerException.class),
                new Case(503, "{\"error\":\"TIMEOUT\",\"message\":\"the request may have been executed\"}", RequestTimeoutException.class),
                new Case(503, "{\"error\":\"" + Errors.CONNECTION_UNREACHABLE + "\",\"retryable\":true}", ConnectionNotReadyException.class));
        MetaTraderApi noRetry = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(mock.baseUrl())
                .maxRetries(0).sleeper(sleeper).build();
        for (Case c : cases) {
            mock.enqueue("/AccountSummary", c.status(), c.body());
            ApiException e = assertThrows(ApiException.class, noRetry::accountSummary);
            assertInstanceOf(c.type(), e, c.body());
            assertEquals(c.status(), e.status());
            assertEquals(HttpCore.parse(c.body()).get("error").asText(), e.code());
            assertEquals("/AccountSummary", e.requestPath());
            assertTrue(e.body().isObject());
        }
    }

    @Test
    void messageAndRetryAfterAreExposed() {
        mock.always("/AccountSummary", 429, "{\"error\":\"RATE_LIMITED\",\"message\":\"too many requests -- slow down\",\"retryAfterSeconds\":2}",
                "retry-after", "2");
        MetaTraderApi noRetry = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(mock.baseUrl()).maxRetries(0).build();
        RateLimitedException e = assertThrows(RateLimitedException.class, noRetry::accountSummary);
        assertEquals("RATE_LIMITED", e.code());
        assertEquals("too many requests -- slow down", e.message());
        assertEquals(2, e.retryAfterSeconds());
        assertTrue(e.isNotSent());
    }

    @Test
    void nonJsonErrorBodyDoesNotCrash() {
        mock.always("/AccountSummary", 500, "<html><body>Internal Server Error</body></html>", "content-type", "text/html");
        ServerException e = assertThrows(ServerException.class, api::accountSummary);
        assertNull(e.code());
        assertNull(e.body());
        assertTrue(e.rawBody().contains("Internal Server Error"));
        assertEquals(500, e.status());

        mock.always("/Ping", 503, "", "content-type", "text/plain");
        MetaTraderApi noRetry = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(mock.baseUrl()).maxRetries(0).build();
        ConnectionNotReadyException e2 = assertThrows(ConnectionNotReadyException.class, noRetry::ping);
        assertNull(e2.code());
    }

    @Test
    void frameworkNotFoundForUnknownPath() {
        NotFoundException e = assertThrows(NotFoundException.class, () -> api.call("/ordersend"));
        assertEquals(404, e.status());
        assertEquals(1, mock.requests.size(), "404 is never retried");
    }

    @Test
    void transportErrorIsWrapped() {
        MetaTraderApi dead = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl("http://localhost:1").build();
        assertThrows(TransportException.class, dead::ping);
    }

    @Test
    void builderValidation() {
        assertThrows(KeyFormatException.class, () -> MetaTraderApi.builder().accountId(ID).build());
        MetaTraderApi.builder().apiKey(KEY).build(); // the account id is optional (news(), connectState())
        assertThrows(IllegalArgumentException.class,
                () -> MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl("ftp://x").build());
        assertEquals("https://api.metatraderapi.net", MetaTraderApi.builder().apiKey(KEY).accountId(ID).build().baseUrl());
        assertEquals("wss://api.metatraderapi.net/v1/stream", MetaTraderApi.streamUrl("https://api.metatraderapi.net"));
        assertEquals("ws://localhost:9/v1/stream", MetaTraderApi.streamUrl("http://localhost:9"));
    }

    @Test
    void neutralErrorNamesMapToExactApiCodes() {
        assertEquals(4, java.util.stream.Stream.of(Errors.CONNECTION_UNREACHABLE, Errors.CONNECTION_NOT_READY,
                Errors.CONNECTION_FAULT, Errors.ENDPOINT_NOT_AVAILABLE).distinct().count());
        assertTrue(Errors.NOT_SENT.contains(Errors.CONNECTION_UNREACHABLE));
        assertFalse(Errors.NOT_SENT.contains(Errors.CONNECTION_NOT_READY), "may arrive after the order was sent");
        assertTrue(Errors.NOT_SENT.contains(Errors.RATE_LIMITED));
        assertTrue(Errors.NOT_SENT.contains(Errors.ACCOUNT_RESUMING));
        assertTrue(Errors.NOT_SENT.contains("this account's API connection isn't connected yet"));
        assertFalse(Errors.NOT_SENT.contains(Errors.TIMEOUT));
        assertFalse(Errors.NOT_SENT.contains(Errors.CONNECTION_FAULT));
        assertEquals(4, Errors.NOT_SENT.size());
    }
}
