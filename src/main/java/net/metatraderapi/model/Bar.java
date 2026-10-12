package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/** One price-history bar: {@code time, openPrice, highPrice, lowPrice, closePrice, tickVolume, spread, volume}. */
public record Bar(String time, Double openPrice, Double highPrice, Double lowPrice, Double closePrice,
                  Long tickVolume, Long spread, Long volume, JsonNode raw) {

    public static Bar from(JsonNode n) {
        return new Bar(Json.text(n, "time"), Json.dbl(n, "openPrice"), Json.dbl(n, "highPrice"),
                Json.dbl(n, "lowPrice"), Json.dbl(n, "closePrice"), Json.lng(n, "tickVolume"),
                Json.lng(n, "spread"), Json.lng(n, "volume"), n);
    }
}
