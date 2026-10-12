package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.model.Json;

/**
 * One entry of an ORDERS frame (pending orders, MT5). {@code timeSetup} and {@code expiration} are
 * ISO-8601 broker server time ({@code expiration} is {@code null} for good-until-cancelled);
 * {@code timeSetupUtc} is ISO-8601 UTC.
 */
public record PendingOrder(Long ticket, String symbol, String type, Double volume, Double priceOpen,
                           Double priceStopLimit, Double sl, Double tp, String expiration, Long magic,
                           String comment, String timeSetup, String timeSetupUtc, JsonNode raw) {

    public static PendingOrder from(JsonNode n) {
        return new PendingOrder(Json.lng(n, "ticket"), Json.text(n, "symbol"), Json.text(n, "type"),
                Json.dbl(n, "volume"), Json.dbl(n, "priceOpen"), Json.dbl(n, "priceStopLimit"),
                Json.dbl(n, "sl"), Json.dbl(n, "tp"), Json.text(n, "expiration"), Json.lng(n, "magic"),
                Json.text(n, "comment"), Json.text(n, "timeSetup"), Json.text(n, "timeSetupUtc"), n);
    }
}
