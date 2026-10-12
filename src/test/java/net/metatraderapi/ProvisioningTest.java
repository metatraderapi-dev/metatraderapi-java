package net.metatraderapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import net.metatraderapi.model.ApiKeyCreated;
import net.metatraderapi.model.Seat;
import net.metatraderapi.model.SeatCreated;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProvisioningTest {

    static final String MGMT = "mt5mgmt_unit_test_key";
    static final String SEAT_ID = "7f123497-63b2-496d-864d-cf3657f73b1f";

    static String seat(String status, String reason) {
        return "{\"seat\": {\"id\": \"" + SEAT_ID + "\", \"label\": \"user-4711\", \"platform\": \"MT5\", \"status\": \"" + status + "\", "
                + "\"statusReason\": " + (reason == null ? "null" : "\"" + reason + "\"") + ", "
                + "\"brokerLogin\": \"12345678\", \"brokerServer\": \"ICMarketsSC-Demo\", \"privateHosting\": false, \"serverBuilding\": false}}";
    }

    MockApi mock;
    MockApi.RecordingSleeper sleeper;
    AtomicLong now;
    ProvisioningClient prov;

    @BeforeEach
    void setUp() throws Exception {
        mock = new MockApi();
        sleeper = new MockApi.RecordingSleeper() {
            @Override
            public void sleep(Duration d) {
                super.sleep(d);
                now.addAndGet(d.toMillis());
            }
        };
        now = new AtomicLong(0);
        prov = ProvisioningClient.builder().managementKey(MGMT).baseUrl(mock.baseUrl())
                .sleeper(sleeper).clock(now::get).build();
    }

    @AfterEach
    void tearDown() {
        mock.close();
    }

    @Test
    void createSeatSendsBearerAndJsonBody() throws Exception {
        mock.enqueue("/v1/seats", 201, "{\"seat\": {\"id\": \"" + SEAT_ID + "\", \"label\": \"user-4711\", \"platform\": \"MT5\", "
                + "\"status\": \"PENDING\", \"brokerLogin\": \"12345678\", \"brokerServer\": \"ICMarketsSC-Demo\", "
                + "\"privateHosting\": false, \"serverBuilding\": false}, \"apiKey\": \"mt5api_new\", "
                + "\"apiKeyId\": \"fd41e389-2fd9-44fc-86e3-06fe13f775c1\", \"note\": \"Seat is provisioning\"}");
        SeatCreated c = prov.createSeat(ProvisioningClient.CreateSeatRequest.builder()
                .label("user-4711").platform("MT5").brokerServer("ICMarketsSC-Demo")
                .brokerLogin("12345678").brokerPassword("s3cret").build());
        MockApi.Req r = mock.last();
        assertEquals("POST", r.method());
        assertEquals("Bearer " + MGMT, r.header("authorization"));
        assertNull(r.header("x-api-key"));
        assertTrue(r.header("content-type").startsWith("application/json"));
        JsonNode body = HttpCore.parse(r.body());
        assertEquals("ICMarketsSC-Demo", body.get("brokerServer").asText());
        assertEquals("12345678", body.get("brokerLogin").asText());
        assertEquals("s3cret", body.get("brokerPassword").asText());
        assertEquals("MT5", body.get("platform").asText());
        assertFalse(body.has("privateHosting"));
        assertEquals(SEAT_ID, c.seat().id());
        assertEquals("PENDING", c.seat().status());
        assertEquals("mt5api_new", c.apiKey());
        assertEquals("fd41e389-2fd9-44fc-86e3-06fe13f775c1", c.apiKeyId());
    }

    @Test
    void createSeatValidatesLoginLocally() {
        assertThrows(IllegalArgumentException.class, () -> ProvisioningClient.CreateSeatRequest.builder()
                .brokerServer("X").brokerLogin("me@example.com").brokerPassword("p").build());
        String s = ProvisioningClient.CreateSeatRequest.builder().brokerServer("X").brokerLogin("1")
                .brokerPassword("hunter2").build().toString();
        assertFalse(s.contains("hunter2"), "password never in toString");
    }

    @Test
    void seatsKeysAndCapacityEndpoints() {
        mock.always("/v1/seats", 200, "{\"seats\": [" + seat("ACTIVE", null).replaceFirst("^\\{\"seat\": ", "").replaceFirst("}$", "") + "]}");
        mock.always("/v1/seats/" + SEAT_ID + "/keys", 201, "{\"id\":\"k1\",\"apiKey\":\"mt5api_ro\",\"readOnly\":true,"
                + "\"accountScoped\":true,\"createdAt\":\"2026-10-12T09:00:00Z\"}");
        mock.always("/v1/seat-capacity", 200, "{\"paid\":2,\"used\":1,\"available\":1,\"privateHostingAvailable\":0}");
        mock.always("/v1/seat-capacity/buy", 200, "{\"ok\":true}");
        mock.always("/v1/seat-capacity/release", 200, "{\"ok\":true}");
        mock.always("/v1/balance", 200, "{\"billingMode\":\"subscription\",\"activeSeats\":1}");
        mock.always("/v1/seats/" + SEAT_ID, 200, "{\"ok\":true,\"status\":\"DELETED\"}");

        assertEquals(1, prov.listSeats().size());
        assertEquals("ACTIVE", prov.listSeats().get(0).status());

        ApiKeyCreated k = prov.createKey(SEAT_ID, "user-4711-frontend", true, true);
        JsonNode kb = HttpCore.parse(mock.last().body());
        assertTrue(kb.get("readOnly").asBoolean());
        assertTrue(kb.get("accountScoped").asBoolean());
        assertEquals("user-4711-frontend", kb.get("label").asText());
        assertEquals("mt5api_ro", k.apiKey());

        assertEquals(1, prov.seatCapacity().get("available").asInt());
        prov.buySeatCapacity(2, true);
        JsonNode bb = HttpCore.parse(mock.last().body());
        assertEquals(2, bb.get("count").asInt());
        assertTrue(bb.get("privateHosting").asBoolean());
        assertThrows(IllegalArgumentException.class, () -> prov.buySeatCapacity(101, null));
        assertThrows(IllegalArgumentException.class, () -> prov.buySeatCapacity(0, null));
        assertThrows(IllegalArgumentException.class, () -> prov.releaseSeatCapacity(101, null));
        assertThrows(IllegalArgumentException.class, () -> prov.releaseSeatCapacity(0, null));
        prov.releaseSeatCapacity(1, null);
        assertFalse(HttpCore.parse(mock.last().body()).has("privateHosting"));
        assertEquals("subscription", prov.balance().get("billingMode").asText());

        JsonNode del = prov.deleteSeat(SEAT_ID);
        assertEquals("DELETE", mock.last().method());
        assertEquals("DELETED", del.get("status").asText());
        mock.requests.forEach(r -> assertEquals("Bearer " + MGMT, r.header("authorization")));
    }

    @Test
    void waitUntilActivePollsUntilActive() {
        mock.enqueue("/v1/seats/" + SEAT_ID, 200, seat("PENDING", null));
        mock.enqueue("/v1/seats/" + SEAT_ID, 200, seat("CONNECTING", null));
        mock.enqueue("/v1/seats/" + SEAT_ID, 200, seat("BUILDING_SERVER", null));
        mock.enqueue("/v1/seats/" + SEAT_ID, 200, seat("ACTIVE", null));
        Seat s = prov.waitUntilActive(SEAT_ID);
        assertTrue(s.isActive());
        assertEquals(4, mock.requests.size());
        assertEquals(3, sleeper.waits.size());
        sleeper.waits.forEach(w -> assertEquals(Duration.ofSeconds(3), w));
    }

    @Test
    void waitUntilActiveRaisesOnErrorWithStatusReason() {
        mock.enqueue("/v1/seats/" + SEAT_ID, 200, seat("CONNECTING", null));
        mock.enqueue("/v1/seats/" + SEAT_ID, 200, seat("ERROR",
                "The broker refused the login: wrong login number or password for this server."));
        ProvisioningClient.SeatFailedException e = assertThrows(ProvisioningClient.SeatFailedException.class,
                () -> prov.waitUntilActive(SEAT_ID));
        assertEquals("ERROR", e.status());
        assertTrue(e.statusReason().startsWith("The broker refused the login"));
        assertTrue(e.getMessage().contains("wrong login number"));
    }

    @Test
    void waitUntilActiveRaisesOnAnyOtherStatus() {
        for (String st : new String[] {"DISCONNECTED", "SUSPENDED", "DELETED", "SOMETHING_NEW"}) {
            mock.enqueue("/v1/seats/" + SEAT_ID, 200, seat(st, null));
            ProvisioningClient.SeatFailedException e = assertThrows(ProvisioningClient.SeatFailedException.class,
                    () -> prov.waitUntilActive(SEAT_ID));
            assertEquals(st, e.status());
        }
        mock.enqueue("/v1/seats/" + SEAT_ID, 200, "{\"seat\": {\"id\": \"" + SEAT_ID + "\"}}");
        assertThrows(ProvisioningClient.SeatFailedException.class, () -> prov.waitUntilActive(SEAT_ID),
                "a missing status is not in progress");
    }

    @Test
    void waitUntilActiveTimesOut() {
        mock.always("/v1/seats/" + SEAT_ID, 200, seat("PENDING", null));
        ProvisioningClient.SeatTimeoutException e = assertThrows(ProvisioningClient.SeatTimeoutException.class,
                () -> prov.waitUntilActive(SEAT_ID, Duration.ofSeconds(10), Duration.ofSeconds(3)));
        assertEquals("PENDING", e.lastSeen().status());
        assertEquals(5, mock.requests.size(), "polls at 0, 3, 6, 9 and a final check at 10 s");
        assertEquals(java.util.List.of(Duration.ofSeconds(3), Duration.ofSeconds(3), Duration.ofSeconds(3),
                Duration.ofSeconds(1)), sleeper.waits, "sleeps min(poll, remaining)");
    }

    @Test
    void provisioningRetriesOnlyRateLimited() {
        mock.enqueue("/v1/seats", 503, "{\"error\":\"BILLING_UNAVAILABLE\"}");
        ConnectionNotReadyException e = assertThrows(ConnectionNotReadyException.class, () ->
                prov.createSeat(ProvisioningClient.CreateSeatRequest.builder().brokerServer("X").brokerLogin("1")
                        .brokerPassword("p").build()));
        assertEquals("BILLING_UNAVAILABLE", e.code());
        assertEquals(1, mock.requests.size(), "a seat create is never retried on 503");

        mock.enqueue("/v1/seats", 429, "{\"error\":\"RATE_LIMITED\",\"retryAfterSeconds\":1}", "retry-after", "1");
        mock.enqueue("/v1/seats", 200, "{\"seats\":[]}");
        assertEquals(0, prov.listSeats().size());
        assertEquals(3, mock.requests.size());

        mock.enqueue("/v1/balance", 429, "{\"error\":\"too many pending purchases -- finish or wait\"}");
        mock.enqueue("/v1/balance", 200, "{}");
        RateLimitedException r = assertThrows(RateLimitedException.class, prov::balance);
        assertEquals("too many pending purchases -- finish or wait", r.code());
        assertEquals(1, mock.requestsTo("/v1/balance").size(), "only 429 RATE_LIMITED is retried");
    }

    @Test
    void secretsAreMaskedInToString() {
        SeatCreated c = SeatCreated.from(HttpCore.parse("{\"seat\":{\"id\":\"s1\"},\"apiKey\":\"mt5api_SECRETKEY123\",\"apiKeyId\":\"k\"}"));
        assertFalse(c.toString().contains("SECRETKEY123"));
        assertTrue(c.toString().contains("mt5api_***"));
        ApiKeyCreated k = ApiKeyCreated.from(HttpCore.parse("{\"id\":\"k\",\"apiKey\":\"mt5api_SECRETKEY123\",\"readOnly\":true}"));
        assertFalse(k.toString().contains("SECRETKEY123"));
        assertFalse(prov.toString().contains(MGMT));
        assertEquals("mt5api_SECRETKEY123", c.apiKey(), "the accessor still returns the key");
    }

    @Test
    void provisioningErrorsMapped() {
        mock.enqueue("/v1/seats", 401, "{\"error\":\"invalid or revoked management key\"}");
        assertThrows(AuthException.class, prov::listSeats);
        mock.enqueue("/v1/seats", 402, "{\"error\":\"PAYMENT_FAILED\",\"portalAt\":\"portal-link\"}");
        PaymentRequiredException p = assertThrows(PaymentRequiredException.class, prov::listSeats);
        assertEquals("portal-link", p.body().get("portalAt").asText());
        mock.enqueue("/v1/seats", 400, "{\"error\":\"UNKNOWN_BROKER_SERVER\",\"suggestions\":[\"ICMarketsSC-Demo\"]}");
        BadRequestException b = assertThrows(BadRequestException.class, prov::listSeats);
        assertEquals(Errors.UNKNOWN_BROKER_SERVER, b.code());
        assertEquals("ICMarketsSC-Demo", b.body().get("suggestions").get(0).asText());
        mock.enqueue("/v1/seats", 403, "{\"error\":\"SEAT_LIMIT\",\"message\":\"capped at 50 seats\"}");
        assertThrows(AuthException.class, prov::listSeats);
        mock.enqueue("/v1/seats/nope", 404, "{\"error\":\"seat not found\"}");
        assertThrows(NotFoundException.class, () -> prov.getSeat("nope"));
        assertEquals(5, mock.requests.size());
    }
}
