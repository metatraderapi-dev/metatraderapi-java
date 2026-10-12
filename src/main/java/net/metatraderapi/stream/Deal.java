package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.model.Json;

/**
 * TRADE frame data: one executed deal. {@code entry} is "IN", "OUT" or "INOUT". {@code time} is
 * ISO-8601 broker server time; {@code timeUtc} is ISO-8601 UTC.
 */
public record Deal(Long deal, Long order, Long position, Long ticket, String symbol, String type, String entry,
                   Double volume, Double price, Double commission, Double swap, Double profit, Double fee,
                   Long magic, Long expertId, String comment, String time, String timeUtc, JsonNode raw) {

    public static Deal from(JsonNode n) {
        return new Deal(Json.lng(n, "deal"), Json.lng(n, "order"), Json.lng(n, "position"), Json.lng(n, "ticket"),
                Json.text(n, "symbol"), Json.text(n, "type"), Json.text(n, "entry"), Json.dbl(n, "volume"),
                Json.dbl(n, "price"), Json.dbl(n, "commission"), Json.dbl(n, "swap"), Json.dbl(n, "profit"),
                Json.dbl(n, "fee"), Json.lng(n, "magic"), Json.lng(n, "expertId"), Json.text(n, "comment"),
                Json.text(n, "time"), Json.text(n, "timeUtc"), n);
    }
}
