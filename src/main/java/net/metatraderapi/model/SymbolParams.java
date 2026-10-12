package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * {@code /SymbolParams}: {@code symbolInfo} (digits, points, contractSize, tickValue, tickSize,
 * spread, stopsLevel, freezeLevel in points, currencies) and {@code symbolGroup} (minVolume,
 * maxVolume, volumeStep in lots x 10000, swaps, margins, filling and expiration modes).
 */
public record SymbolParams(String symbol, JsonNode symbolInfo, JsonNode symbolGroup, JsonNode raw) {

    public static SymbolParams from(JsonNode n) {
        return new SymbolParams(Json.text(n, "symbol"), Json.child(n, "symbolInfo"),
                Json.child(n, "symbolGroup"), n);
    }

    /** {@code symbolGroup.minVolume} converted to lots (the API sends lots x 10000), or {@code null}. */
    public Double minVolumeLots() {
        return lots("minVolume");
    }

    /** {@code symbolGroup.maxVolume} converted to lots, or {@code null}. */
    public Double maxVolumeLots() {
        return lots("maxVolume");
    }

    /** {@code symbolGroup.volumeStep} converted to lots, or {@code null}. */
    public Double volumeStepLots() {
        return lots("volumeStep");
    }

    /** {@code symbolInfo.stopsLevel}: minimum SL/TP distance in points, or {@code null}. */
    public Long stopsLevel() {
        return Json.lng(symbolInfo, "stopsLevel");
    }

    /** {@code symbolInfo.freezeLevel} in points, or {@code null}. */
    public Long freezeLevel() {
        return Json.lng(symbolInfo, "freezeLevel");
    }

    private Double lots(String field) {
        Double v = Json.dbl(symbolGroup, field);
        return v == null ? null : v / 10000.0;
    }
}
