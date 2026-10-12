package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Answer of {@code POST /v1/seats}. {@code apiKey} is a full-access key for the new account and is
 * returned only here: store it.
 */
public record SeatCreated(Seat seat, String apiKey, String apiKeyId, String note, JsonNode raw) {

    public static SeatCreated from(JsonNode n) {
        JsonNode s = Json.child(n, "seat");
        return new SeatCreated(s == null ? null : Seat.from(s), Json.text(n, "apiKey"),
                Json.text(n, "apiKeyId"), Json.text(n, "note"), n);
    }

    /** Masks the API key; {@code raw} is left out because it contains the key. */
    @Override
    public String toString() {
        return "SeatCreated[seat=" + seat + ", apiKey=" + Json.mask(apiKey) + ", apiKeyId=" + apiKeyId
                + ", note=" + note + ", raw=***]";
    }
}
