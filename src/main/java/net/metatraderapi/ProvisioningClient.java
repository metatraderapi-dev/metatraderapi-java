package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import net.metatraderapi.model.ApiKeyCreated;
import net.metatraderapi.model.Json;
import net.metatraderapi.model.Seat;
import net.metatraderapi.model.SeatCreated;

/**
 * Provisioning API: create, inspect and remove seats (connected accounts) and their API keys from
 * your backend, with a management key ({@code mt5mgmt_...}) sent as
 * {@code Authorization: Bearer}. Keep management keys on your server.
 *
 * <p>Creating a seat is billed (see https://www.metatraderapi.net/docs/provisioning.md). Calls are
 * never retried automatically except on {@code 429 RATE_LIMITED}.
 */
public final class ProvisioningClient {

    private final HttpCore core;
    private final String managementKey;
    private final LongSupplier clock;

    private ProvisioningClient(HttpCore core, String managementKey, LongSupplier clock) {
        this.core = core;
        this.managementKey = managementKey;
        this.clock = clock;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Never contains the management key. */
    @Override
    public String toString() {
        return "ProvisioningClient{baseUrl=" + core.baseUrl + ", managementKey=***}";
    }

    private Map<String, String> auth() {
        return Map.of("authorization", "Bearer " + managementKey);
    }

    private JsonNode send(String method, String path, JsonNode body) {
        return core.send(method, path, Map.of(), body, auth(), HttpCore.Kind.PROVISIONING);
    }

    /**
     * {@code POST /v1/seats}: connects an account. Returns the seat (status PENDING at first) and a
     * full-access API key that is returned only here. Then call {@link #waitUntilActive(String)}.
     */
    public SeatCreated createSeat(CreateSeatRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request is required");
        }
        return SeatCreated.from(MetaTraderApi.obj(send("POST", "/v1/seats", request.toJson()), "/v1/seats"));
    }

    /** {@code GET /v1/seats/{id}}. */
    public Seat getSeat(String seatId) {
        JsonNode n = send("GET", "/v1/seats/" + HttpCore.enc(MetaTraderApi.requireText(seatId, "seatId")), null);
        JsonNode s = Json.child(MetaTraderApi.obj(n, "/v1/seats/{id}"), "seat");
        return Seat.from(MetaTraderApi.obj(s != null ? s : n, "/v1/seats/{id}"));
    }

    /** {@code GET /v1/seats}. */
    public List<Seat> listSeats() {
        JsonNode n = send("GET", "/v1/seats", null);
        JsonNode arr = MetaTraderApi.arr(n.isArray() ? n : Json.child(n, "seats"), "/v1/seats");
        List<Seat> out = new ArrayList<>();
        arr.forEach(s -> out.add(Seat.from(s)));
        return Collections.unmodifiableList(out);
    }

    /**
     * {@code DELETE /v1/seats/{id}}: removes a seat. It stays paid until the end of its period and the
     * next seat you create reuses it. Returns the raw answer ({@code {ok: true, status: "DELETED", ...}}).
     */
    public JsonNode deleteSeat(String seatId) {
        return send("DELETE", "/v1/seats/" + HttpCore.enc(MetaTraderApi.requireText(seatId, "seatId")), null);
    }

    /** {@code POST /v1/seats/{id}/keys} with no options: a full-access key. */
    public ApiKeyCreated createKey(String seatId) {
        return createKey(seatId, null, null, null);
    }

    /**
     * {@code POST /v1/seats/{id}/keys}. {@code readOnly}: data and streaming only.
     * {@code accountScoped}: works only for this account. Both together give a key that is safe for a
     * front end. Any argument may be {@code null} (omitted).
     */
    public ApiKeyCreated createKey(String seatId, String label, Boolean readOnly, Boolean accountScoped) {
        ObjectNode b = Json.MAPPER.createObjectNode();
        if (label != null) {
            b.put("label", label);
        }
        if (readOnly != null) {
            b.put("readOnly", readOnly);
        }
        if (accountScoped != null) {
            b.put("accountScoped", accountScoped);
        }
        String path = "/v1/seats/" + HttpCore.enc(MetaTraderApi.requireText(seatId, "seatId")) + "/keys";
        return ApiKeyCreated.from(MetaTraderApi.obj(send("POST", path, b), "/v1/seats/{id}/keys"));
    }

    /** {@code GET /v1/balance}: subscription status, seats in use, paid seats, price (raw JSON). */
    public JsonNode balance() {
        return send("GET", "/v1/balance", null);
    }

    /** {@code GET /v1/seat-capacity}: paid, used, available, privateHostingAvailable (raw JSON). */
    public JsonNode seatCapacity() {
        return send("GET", "/v1/seat-capacity", null);
    }

    /** {@code POST /v1/seat-capacity/buy}: buys seats ahead of time; charged now. {@code count} 1-100. */
    public JsonNode buySeatCapacity(int count, Boolean privateHosting) {
        if (count < 1 || count > 100) {
            throw new IllegalArgumentException("count must be 1-100");
        }
        return send("POST", "/v1/seat-capacity/buy", capacityBody(count, privateHosting));
    }

    /** {@code POST /v1/seat-capacity/release}: releases unused paid seats (count 1-100); effective now, no credit. */
    public JsonNode releaseSeatCapacity(int count, Boolean privateHosting) {
        if (count < 1 || count > 100) {
            throw new IllegalArgumentException("count must be 1-100");
        }
        return send("POST", "/v1/seat-capacity/release", capacityBody(count, privateHosting));
    }

    private static ObjectNode capacityBody(int count, Boolean privateHosting) {
        ObjectNode b = Json.MAPPER.createObjectNode();
        b.put("count", count);
        if (privateHosting != null) {
            b.put("privateHosting", privateHosting);
        }
        return b;
    }

    /** Statuses that are still progressing towards ACTIVE; anything else ends {@link #waitUntilActive}. */
    static final java.util.Set<String> IN_PROGRESS = java.util.Set.of("PENDING", "CONNECTING", "BUILDING_SERVER");

    /** {@link #waitUntilActive(String, Duration, Duration)} with 180 s timeout and a 3 s poll. */
    public Seat waitUntilActive(String seatId) {
        return waitUntilActive(seatId, Duration.ofSeconds(180), Duration.ofSeconds(3));
    }

    /**
     * Polls {@code GET /v1/seats/{id}} until the seat is ACTIVE and returns it. Sleeps
     * {@code min(poll, remaining)} and checks once more at the deadline.
     *
     * @throws SeatFailedException when the status is anything other than ACTIVE or an in-progress
     *                             status (PENDING, CONNECTING, BUILDING_SERVER); on ERROR it carries
     *                             {@code statusReason}
     * @throws SeatTimeoutException when it is not ACTIVE within {@code timeout}
     */
    public Seat waitUntilActive(String seatId, Duration timeout, Duration poll) {
        if (timeout == null || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be >= 0");
        }
        if (poll == null || poll.toMillis() < 100) {
            throw new IllegalArgumentException("poll must be at least 100 ms");
        }
        MetaTraderApi.requireText(seatId, "seatId");
        long deadline = clock.getAsLong() + timeout.toMillis();
        while (true) {
            Seat s = getSeat(seatId);
            String st = s.status();
            if ("ACTIVE".equals(st)) {
                return s;
            }
            if (st == null || !IN_PROGRESS.contains(st)) {
                throw new SeatFailedException(s);
            }
            long remaining = deadline - clock.getAsLong();
            if (remaining <= 0) {
                throw new SeatTimeoutException(s, timeout);
            }
            try {
                core.sleeper.sleep(Duration.ofMillis(Math.min(poll.toMillis(), remaining)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MetaTraderApiException("interrupted while waiting for seat " + seatId, e);
            }
        }
    }

    /** The seat reached a status other than ACTIVE / PENDING / CONNECTING / BUILDING_SERVER while waiting. */
    public static final class SeatFailedException extends MetaTraderApiException {
        private static final long serialVersionUID = 1L;
        private final transient Seat seat;

        SeatFailedException(Seat seat) {
            super("seat " + seat.id() + " is " + seat.status()
                    + (seat.statusReason() != null ? ": " + seat.statusReason() : ""));
            this.seat = seat;
        }

        public Seat seat() {
            return seat;
        }

        public String status() {
            return seat.status();
        }

        /** Why the connection failed (wrong password, wrong server, ...). */
        public String statusReason() {
            return seat.statusReason();
        }
    }

    /** The seat did not become ACTIVE in time. It may still become active later. */
    public static final class SeatTimeoutException extends MetaTraderApiException {
        private static final long serialVersionUID = 1L;
        private final transient Seat lastSeen;

        SeatTimeoutException(Seat lastSeen, Duration timeout) {
            super("seat " + lastSeen.id() + " not ACTIVE after " + seconds(timeout) + " s (status "
                    + lastSeen.status() + ")");
            this.lastSeen = lastSeen;
        }

        public Seat lastSeen() {
            return lastSeen;
        }

        private static String seconds(Duration d) {
            return java.math.BigDecimal.valueOf(d.toMillis(), 3).stripTrailingZeros().toPlainString();
        }
    }

    /** Body of {@code POST /v1/seats}. Immutable. */
    public static final class CreateSeatRequest {
        private final String brokerServer;
        private final String brokerLogin;
        private final String brokerPassword;
        private final String platform;
        private final String label;
        private final Boolean privateHosting;
        private final String region;

        private CreateSeatRequest(Builder b) {
            this.brokerServer = MetaTraderApi.requireText(b.brokerServer, "brokerServer");
            this.brokerLogin = MetaTraderApi.requireText(b.brokerLogin, "brokerLogin");
            if (!brokerLogin.matches("\\d+")) {
                throw new IllegalArgumentException("brokerLogin must be the numeric MT account number, not an email");
            }
            this.brokerPassword = MetaTraderApi.requireText(b.brokerPassword, "brokerPassword");
            if (brokerPassword.length() > 200 || brokerPassword.matches("(?s).*[\\r\\n\\u0000].*")) {
                throw new IllegalArgumentException("brokerPassword must be 1-200 characters without line breaks");
            }
            if (b.label != null && (b.label.isBlank() || b.label.length() > 80)) {
                throw new IllegalArgumentException("label must be 1-80 characters");
            }
            this.platform = b.platform;
            this.label = b.label;
            this.privateHosting = b.privateHosting;
            this.region = b.region;
        }

        public static Builder builder() {
            return new Builder();
        }

        JsonNode toJson() {
            ObjectNode o = Json.MAPPER.createObjectNode();
            o.put("brokerServer", brokerServer);
            o.put("brokerLogin", brokerLogin);
            o.put("brokerPassword", brokerPassword);
            if (platform != null) {
                o.put("platform", platform);
            }
            if (label != null) {
                o.put("label", label);
            }
            if (privateHosting != null) {
                o.put("privateHosting", privateHosting);
            }
            if (region != null) {
                o.put("region", region);
            }
            return o;
        }

        @Override
        public String toString() {
            return "CreateSeatRequest{brokerServer=" + brokerServer + ", brokerLogin=" + brokerLogin
                    + ", brokerPassword=***, platform=" + platform + ", label=" + label + "}";
        }

        public static final class Builder {
            private String brokerServer;
            private String brokerLogin;
            private String brokerPassword;
            private String platform;
            private String label;
            private Boolean privateHosting;
            private String region;

            private Builder() {
            }

            /** The broker's server name, exactly as the broker spells it. Required. */
            public Builder brokerServer(String v) { this.brokerServer = v; return this; }
            /** Numeric account login (not an email). Required. */
            public Builder brokerLogin(String v) { this.brokerLogin = v; return this; }
            /** Main (trading) password, 1-200 characters. Required. */
            public Builder brokerPassword(String v) { this.brokerPassword = v; return this; }
            /** {@code MT4} or {@code MT5} (API default MT5). */
            public Builder platform(String v) { this.platform = v; return this; }
            /** Your own name for it, 1-80 characters. */
            public Builder label(String v) { this.label = v; return this; }
            /** Dedicated IP and device id for this account (priced separately). */
            public Builder privateHosting(boolean v) { this.privateHosting = v; return this; }
            /** With privateHosting, e.g. {@code "ash"}. */
            public Builder region(String v) { this.region = v; return this; }

            public CreateSeatRequest build() {
                return new CreateSeatRequest(this);
            }
        }
    }

    /** Builder for {@link ProvisioningClient}. */
    public static final class Builder {
        private String managementKey;
        private String baseUrl = MetaTraderApi.DEFAULT_BASE_URL;
        private Duration timeout = HttpCore.DEFAULT_TIMEOUT;
        private int maxRetries = 3;
        private HttpClient httpClient;
        private Sleeper sleeper;
        private LongSupplier clock = System::currentTimeMillis;

        private Builder() {
        }

        /** Management key ({@code mt5mgmt_...}). Required. */
        public Builder managementKey(String v) { this.managementKey = v; return this; }
        public Builder baseUrl(String v) { this.baseUrl = v; return this; }
        public Builder timeout(Duration v) { this.timeout = v; return this; }
        /** Retries of {@code 429 RATE_LIMITED} only. Default 3; 0 disables. */
        public Builder maxRetries(int v) { this.maxRetries = v; return this; }
        public Builder httpClient(HttpClient v) { this.httpClient = v; return this; }

        Builder sleeper(Sleeper v) { this.sleeper = v; return this; }

        Builder clock(LongSupplier v) { this.clock = v; return this; }

        public ProvisioningClient build() {
            Keys.require(managementKey, "managementKey");
            return new ProvisioningClient(new HttpCore(baseUrl, httpClient, timeout, maxRetries, sleeper),
                    managementKey, clock);
        }
    }
}
