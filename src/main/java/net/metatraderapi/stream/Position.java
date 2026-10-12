package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.model.Json;

/** One entry of a POSITIONS frame. {@code type} is "BUY" or "SELL". */
public record Position(Long ticket, String symbol, String type, Double volume, Double priceOpen,
                       Double priceCurrent, Double sl, Double tp, Double profit, JsonNode raw) {

    public static Position from(JsonNode n) {
        return new Position(Json.lng(n, "ticket"), Json.text(n, "symbol"), Json.text(n, "type"),
                Json.dbl(n, "volume"), Json.dbl(n, "priceOpen"), Json.dbl(n, "priceCurrent"),
                Json.dbl(n, "sl"), Json.dbl(n, "tp"), Json.dbl(n, "profit"), n);
    }
}
