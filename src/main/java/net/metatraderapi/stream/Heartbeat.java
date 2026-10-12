package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.model.Json;

/**
 * HEARTBEAT frame (every 10 s). {@code symbols} maps each subscribed symbol to
 * {@code lastTickTimeMsc, lastTickTimeMscUtc, lastQuoteReceivedAt, lastQuoteAgeMs}.
 * {@code at} is the frame's top-level timestamp.
 */
public record Heartbeat(LinkState connection, String connectionRaw, JsonNode connectionDownSince, JsonNode symbols,
                        JsonNode at, JsonNode raw) {

    public static Heartbeat from(JsonNode frame) {
        JsonNode d = Json.child(frame, "data");
        String c = Json.text(d, "connection");
        return new Heartbeat(LinkState.fromWire(c), c, Json.child(d, "connectionDownSince"),
                Json.child(d, "symbols"), Json.child(frame, "at"), frame);
    }

    /** {@code lastQuoteAgeMs} of one symbol, or {@code null}. */
    public Long lastQuoteAgeMs(String symbol) {
        return symbols == null ? null : Json.lng(symbols.get(symbol), "lastQuoteAgeMs");
    }
}
