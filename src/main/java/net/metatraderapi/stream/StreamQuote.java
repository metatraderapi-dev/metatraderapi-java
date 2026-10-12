package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.model.Json;

/**
 * QUOTE frame data. {@code time} (ISO-8601) and {@code timeMsc} (unix milliseconds) are broker
 * server time; use {@code timeUtc} (ISO-8601 UTC) and {@code timeMscUtc} (unix milliseconds, UTC).
 */
public record StreamQuote(String symbol, Double bid, Double ask, Double last, Long volume, Double volumeReal,
                          Long flags, String time, Long timeMsc, String timeUtc, Long timeMscUtc, JsonNode raw) {

    public static StreamQuote from(JsonNode n) {
        return new StreamQuote(Json.text(n, "symbol"), Json.dbl(n, "bid"), Json.dbl(n, "ask"), Json.dbl(n, "last"),
                Json.lng(n, "volume"), Json.dbl(n, "volumeReal"), Json.lng(n, "flags"), Json.text(n, "time"),
                Json.lng(n, "timeMsc"), Json.text(n, "timeUtc"), Json.lng(n, "timeMscUtc"), n);
    }
}
