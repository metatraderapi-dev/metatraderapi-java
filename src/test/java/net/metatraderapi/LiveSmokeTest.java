package net.metatraderapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.metatraderapi.model.AccountSummary;
import net.metatraderapi.model.Order;
import net.metatraderapi.model.OrderHistory;
import net.metatraderapi.stream.MarketStream;
import net.metatraderapi.stream.StreamListener;
import net.metatraderapi.stream.StreamQuote;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Live smoke test against production. Skipped unless MTAPI_KEY and MTAPI_ID are set.
 * Use a broker DEMO account (MT4 or MT5). The only trade-path call is an order with volume 0, which
 * is refused: nothing is opened. The stream part does not require the POSITIONS snapshot (MT5 only).
 */
@EnabledIfEnvironmentVariable(named = "MTAPI_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MTAPI_ID", matches = ".+")
class LiveSmokeTest {

    @Test
    void smoke() throws Exception {
        MetaTraderApi api = MetaTraderApi.builder()
                .apiKey(System.getenv("MTAPI_KEY"))
                .accountId(System.getenv("MTAPI_ID"))
                .build();

        assertEquals("pong", api.ping());
        AccountSummary s = api.accountSummary();
        assertNotNull(s.currency());

        List<String> symbols = api.symbolList();
        assertFalse(symbols.isEmpty());
        String symbol = symbols.get(0);
        assertNotNull(api.getQuote(symbol).symbol());

        int openBefore = api.openedOrders().size();
        OrderHistory h = api.orderHistory(Instant.now().minus(7, ChronoUnit.DAYS), Instant.now());
        assertTrue(h.raw().isObject(), "/OrderHistory answers an object");
        assertTrue(h.raw().get("orders").isArray(), "with an orders array");
        assertNotNull(h.partialResponse());

        AtomicInteger quotes = new AtomicInteger();
        try (MarketStream stream = api.stream(new StreamListener() {
            @Override
            public void onQuote(StreamQuote q) {
                quotes.incrementAndGet();
            }
        })) {
            stream.subscribe(symbol);
            Thread.sleep(10_000);
        }
        System.out.println("quotes in 10 s for " + symbol + ": " + quotes.get());

        // Zero-risk trade path: volume 0 is refused, either as HTTP 200 with state != 10009
        // or as 400 TRADE_REQUEST_ERROR.
        try {
            Order refused = api.orderSend(symbol, Operation.BUY, 0.0);
            assertFalse(refused.isFilled(), "volume 0 must not be filled");
        } catch (BadRequestException e) {
            assertEquals(Errors.TRADE_REQUEST_ERROR, e.code());
        }
        assertEquals(openBefore, api.openedOrders().size(), "no position opened");
    }
}
