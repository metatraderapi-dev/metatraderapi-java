package net.metatraderapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The retry policy of docs/errors.md, exactly. */
class RetryTest {

    static final String KEY = RestClientTest.KEY;
    static final String ID = RestClientTest.ID;
    static final String SUMMARY = RestClientTest.SUMMARY;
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

    // ------------------------------------------------------------ reads

    @Test
    void readRetries503AndHonoursRetryAfter() {
        mock.enqueue("/AccountSummary", 503, "{\"error\":\"TIMEOUT\",\"message\":\"no answer in time\"}", "retry-after", "5");
        mock.enqueue("/AccountSummary", 503, "{\"error\":\"ACCOUNT_RESUMING\",\"retryAfterSeconds\":20}");
        mock.enqueue("/AccountSummary", 200, SUMMARY);
        assertEquals(10000.0, api.accountSummary().balance());
        assertEquals(3, mock.requestsTo("/AccountSummary").size());
        assertEquals(List.of(Duration.ofSeconds(5), Duration.ofSeconds(20)), sleeper.waits,
                "Retry-After header first, then body.retryAfterSeconds");
    }

    @Test
    void readBacksOff124ThenGivesUpAfterThreeRetries() {
        mock.always("/OpenedOrders", 503, "{\"error\":\"" + Errors.CONNECTION_NOT_READY + "\",\"command_id\":1}");
        ConnectionNotReadyException e = assertThrows(ConnectionNotReadyException.class, api::openedOrders);
        assertEquals(Errors.CONNECTION_NOT_READY, e.code());
        assertEquals(4, mock.requestsTo("/OpenedOrders").size(), "1 attempt + 3 retries");
        assertEquals(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4)), sleeper.waits);
    }

    @Test
    void readRetries429RateLimited() {
        mock.enqueue("/GetQuote", 429, "{\"error\":\"RATE_LIMITED\",\"message\":\"too many requests -- slow down\",\"retryAfterSeconds\":1}",
                "retry-after", "1");
        mock.enqueue("/GetQuote", 200, "{\"symbol\":\"EURUSD\",\"bid\":1.1,\"ask\":1.2}");
        assertEquals(1.2, api.getQuote("EURUSD").ask());
        assertEquals(List.of(Duration.ofSeconds(1)), sleeper.waits);
    }

    @Test
    void authFlood429IsNeverRetried() {
        mock.always("/AccountSummary", 429, "{\"error\":\"too many failed auth attempts -- slow down\"}", "retry-after", "600");
        RateLimitedException e = assertThrows(RateLimitedException.class, api::accountSummary);
        assertTrue(e.isAuthFlood());
        assertEquals(600, e.retryAfterSeconds());
        assertEquals(1, mock.requests.size());
        assertTrue(sleeper.waits.isEmpty());
    }

    @Test
    void waitLongerThanCapIsNotRetried() {
        mock.always("/AccountSummary", 503, "{\"error\":\"ACCOUNT_RESUMING\"}", "retry-after", "31");
        assertThrows(ConnectionNotReadyException.class, api::accountSummary);
        assertEquals(1, mock.requests.size());
    }

    @Test
    void authAndClientErrorsAreNeverRetried() {
        int[] statuses = {400, 401, 403, 404, 409, 422, 402, 501};
        for (int s : statuses) {
            mock.enqueue("/AccountSummary", s, "{\"error\":\"x\"}");
        }
        for (int s : statuses) {
            int before = mock.requests.size();
            ApiException e = assertThrows(ApiException.class, api::accountSummary);
            assertEquals(s, e.status());
            assertEquals(before + 1, mock.requests.size(), "status " + s + " must not be retried");
        }
        assertTrue(sleeper.waits.isEmpty());
    }

    @Test
    void maxRetriesZeroDisablesRetries() {
        MetaTraderApi noRetry = MetaTraderApi.builder().apiKey(KEY).accountId(ID).baseUrl(mock.baseUrl())
                .maxRetries(0).sleeper(sleeper).build();
        mock.always("/AccountSummary", 503, "{\"error\":\"" + Errors.CONNECTION_UNREACHABLE + "\",\"retryable\":true}");
        assertThrows(ConnectionNotReadyException.class, noRetry::accountSummary);
        assertEquals(1, mock.requests.size());
        assertThrows(IllegalArgumentException.class,
                () -> MetaTraderApi.builder().apiKey(KEY).accountId(ID).maxRetries(-1).build());
    }

    // ------------------------------------------------------------ trades

    @Test
    void tradeTimeoutIsNeverRetried() {
        mock.always("/OrderSend", 503, "{\"error\":\"TIMEOUT\",\"message\":\"no answer from this account's connection in time -- "
                + "the request may have been executed; check before retrying\"}", "retry-after", "5");
        RequestTimeoutException e = assertThrows(RequestTimeoutException.class,
                () -> api.orderSend("EURUSD", Operation.BUY, 0.01));
        assertEquals("TIMEOUT", e.code());
        assertEquals(1, mock.requestsTo("/OrderSend").size());
        assertTrue(sleeper.waits.isEmpty());
    }

    @Test
    void tradeRetriedOnNotSentWithSameClientOrderId() {
        mock.enqueue("/OrderSend", 503, "{\"error\":\"" + Errors.CONNECTION_UNREACHABLE + "\",\"retryable\":true}");
        mock.enqueue("/OrderSend", 503, "{\"error\":\"this account's API connection isn't connected yet\"}");
        mock.enqueue("/OrderSend", 200, ORDER);
        assertTrue(api.orderSend("EURUSD", Operation.BUY, 0.01).isFilled());
        List<MockApi.Req> reqs = mock.requestsTo("/OrderSend");
        assertEquals(3, reqs.size());
        String cid = reqs.get(0).query().get("clientOrderId");
        reqs.forEach(r -> assertEquals(cid, r.query().get("clientOrderId"), "a resend reuses the same clientOrderId"));
    }

    @Test
    void tradeRetriedOnRateLimitedAndAccountResuming() {
        mock.enqueue("/OrderClose", 429, "{\"error\":\"RATE_LIMITED\",\"retryAfterSeconds\":1}", "retry-after", "1");
        mock.enqueue("/OrderClose", 503, "{\"error\":\"ACCOUNT_RESUMING\",\"retryAfterSeconds\":20}", "retry-after", "20");
        mock.enqueue("/OrderClose", 200, ORDER);
        api.orderClose(123456789L);
        assertEquals(3, mock.requestsTo("/OrderClose").size());
        assertEquals(List.of(Duration.ofSeconds(1), Duration.ofSeconds(20)), sleeper.waits);
    }

    @Test
    void tradeNotRetriedOnOther503OrConnectionFaultAndMayHaveExecuted() {
        mock.enqueue("/OrderModify", 503, "{\"error\":\"BILLING_UNAVAILABLE\"}");
        assertThrows(RequestTimeoutException.class,
                () -> api.orderModify(1L, ModifyOptions.builder().stoploss(1.0).build()));
        mock.enqueue("/OrderDelete", 500, "{\"error\":\"" + Errors.CONNECTION_FAULT + "\"}");
        assertThrows(ServerException.class, () -> api.orderDelete(1L));
        mock.enqueue("/OrderCloseBy", 503, "{}");
        assertThrows(RequestTimeoutException.class, () -> api.orderCloseBy(1L, 2L));
        assertEquals(1, mock.requestsTo("/OrderModify").size());
        assertEquals(1, mock.requestsTo("/OrderDelete").size());
        assertEquals(1, mock.requestsTo("/OrderCloseBy").size());
    }

    @Test
    void tradeConflictIdempotencyUncertainNotRetried() {
        mock.always("/OrderSend", 409, "{\"error\":\"IDEMPOTENCY_UNCERTAIN\",\"message\":\"check /OpenedOrders\"}",
                "Idempotent-Replay", "true");
        ConflictException e = assertThrows(ConflictException.class, () -> api.orderSend("EURUSD", Operation.BUY, 0.01,
                OrderSendOptions.builder().clientOrderId("sig-1").build()));
        assertEquals("IDEMPOTENCY_UNCERTAIN", e.code());
        assertEquals(1, mock.requests.size());
    }

    @Test
    void tradeNotConnectedMayHaveExecutedAndIsNotRetried() {
        mock.always("/OrderSend", 503, "{\"error\":\"" + Errors.CONNECTION_NOT_READY + "\",\"command_id\":4}");
        RequestTimeoutException e = assertThrows(RequestTimeoutException.class,
                () -> api.orderSend("EURUSD", Operation.BUY, 0.01));
        assertEquals(Errors.CONNECTION_NOT_READY, e.code());
        assertEquals(1, mock.requests.size());
        assertTrue(sleeper.waits.isEmpty());
    }

    @Test
    void readRetries500AndCdnStatuses() {
        mock.enqueue("/AccountSummary", 500, "{\"error\":\"" + Errors.CONNECTION_FAULT + "\"}");
        mock.enqueue("/AccountSummary", 520, "<html><body>Web server is returning an unknown error</body></html>", "content-type", "text/html");
        mock.enqueue("/AccountSummary", 524, "<html>A timeout occurred</html>", "content-type", "text/html");
        mock.enqueue("/AccountSummary", 200, SUMMARY);
        assertEquals(10000.0, api.accountSummary().balance());
        assertEquals(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4)), sleeper.waits);
    }

    @Test
    void tradeNeverRetries500OrCdnAndCdnMeansMayHaveExecuted() {
        mock.always("/OrderSend", 522, "<html>Connection timed out</html>", "content-type", "text/html");
        RequestTimeoutException e = assertThrows(RequestTimeoutException.class,
                () -> api.orderSend("EURUSD", Operation.BUY, 0.01));
        assertEquals(522, e.status());
        assertEquals(null, e.code());
        mock.always("/OrderClose", 500, "{\"error\":\"internal server error\"}");
        assertThrows(ServerException.class, () -> api.orderClose(1L));
        assertEquals(1, mock.requestsTo("/OrderSend").size());
        assertEquals(1, mock.requestsTo("/OrderClose").size());
        assertTrue(sleeper.waits.isEmpty());
        mock.enqueue("/Ping", 521, "<html>down</html>", "content-type", "text/html");
        mock.enqueue("/Ping", 200, "\"pong\"");
        assertEquals("pong", api.ping(), "a read retries a CDN status");
    }

    @Test
    void fractionalRetryAfterIsRoundedUp() {
        mock.enqueue("/AccountSummary", 429, "{\"error\":\"RATE_LIMITED\"}", "retry-after", "0.5");
        mock.enqueue("/AccountSummary", 429, "{\"error\":\"RATE_LIMITED\"}", "retry-after", "Wed, 21 Oct 2015 07:28:00 GMT");
        mock.enqueue("/AccountSummary", 200, SUMMARY);
        api.accountSummary();
        assertEquals(List.of(Duration.ofSeconds(1), Duration.ofSeconds(0)), sleeper.waits,
                "0.5 s rounds up to 1; an HTTP-date in the past means wait 0 s");
    }

    @Test
    void unknownPathUsesTradePolicyUnlessMarkedIdempotent() {
        mock.always("/SomeFutureWrite", 503, "{\"error\":\"TIMEOUT\"}", "retry-after", "0");
        assertThrows(RequestTimeoutException.class, () -> api.call("/SomeFutureWrite", java.util.Map.of("x", 1)));
        assertEquals(1, mock.requests.size(), "unknown path: never retried on TIMEOUT");

        mock.enqueue("/SomeFutureRead", 503, "{\"error\":\"TIMEOUT\"}", "retry-after", "0");
        mock.enqueue("/SomeFutureRead", 200, "{\"ok\":true}");
        assertTrue(api.call("/SomeFutureRead", java.util.Map.of(), true).get("ok").asBoolean());
        assertEquals(2, mock.requestsTo("/SomeFutureRead").size());

        mock.enqueue("/SymbolSessions", 503, "{\"error\":\"TIMEOUT\"}", "retry-after", "0");
        mock.enqueue("/SymbolSessions", 200, "{}");
        api.call("/SymbolSessions", java.util.Map.of("symbol", "EURUSD"));
        assertEquals(2, mock.requestsTo("/SymbolSessions").size(), "documented read: read policy");
        assertEquals(HttpCore.Kind.TRADE, MetaTraderApi.kindOf("/Nope"));
        assertEquals(HttpCore.Kind.READ, MetaTraderApi.kindOf("/news"));
    }

    @Test
    void defaultTimeoutIs75Seconds() {
        assertEquals(Duration.ofSeconds(75), HttpCore.DEFAULT_TIMEOUT);
    }

    @Test
    void genericCallUsesTradeRuleForTradePaths() {
        mock.always("/OrderSendSafe", 503, "{\"error\":\"TIMEOUT\"}");
        assertThrows(RequestTimeoutException.class, () -> api.call("/OrderSendSafe",
                java.util.Map.of("symbol", "EURUSD", "operation", "Buy", "volume", 0.01)));
        assertEquals(1, mock.requests.size());
        assertEquals(HttpCore.Kind.TRADE, MetaTraderApi.kindOf("/OrderClose"));
        assertEquals(HttpCore.Kind.TRADE, MetaTraderApi.kindOf("/ConnectEx"));
        assertEquals(HttpCore.Kind.READ, MetaTraderApi.kindOf("/OpenedOrders"));
    }
}
