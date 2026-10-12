package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.model.Json;

/**
 * CANDLE frame data, built from the bid. {@code time} is the bar's open time in unix seconds on the
 * broker server's clock (subtract the {@code serverTimezone()} offset for UTC). A finished bar is sent
 * once more with {@code closed == true}.
 */
public record Candle(String symbol, String timeframe, Long time, Double open, Double high, Double low, Double close,
                     Long ticks, Boolean closed, Boolean partial, JsonNode raw) {

    public static Candle from(JsonNode n) {
        return new Candle(Json.text(n, "symbol"), Json.text(n, "timeframe"), Json.lng(n, "time"),
                Json.dbl(n, "open"), Json.dbl(n, "high"), Json.dbl(n, "low"), Json.dbl(n, "close"),
                Json.lng(n, "ticks"), Json.bool(n, "closed"), Json.bool(n, "partial"), n);
    }
}
