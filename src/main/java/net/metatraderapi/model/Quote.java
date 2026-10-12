package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/** {@code /GetQuote}: {@code symbol, bid, ask, time, last, volume} (time in UTC). */
public record Quote(String symbol, Double bid, Double ask, String time, Double last, Double volume, JsonNode raw) {

    public static Quote from(JsonNode n) {
        return new Quote(Json.text(n, "symbol"), Json.dbl(n, "bid"), Json.dbl(n, "ask"),
                Json.text(n, "time"), Json.dbl(n, "last"), Json.dbl(n, "volume"), n);
    }
}
