package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/** One economic-calendar event from {@code GET /news}. */
public record NewsEvent(String title, String country, String impact, String time, String forecast,
                        String previous, JsonNode raw) {

    public static NewsEvent from(JsonNode n) {
        return new NewsEvent(Json.text(n, "title"), Json.text(n, "country"), Json.text(n, "impact"),
                Json.text(n, "time"), Json.text(n, "forecast"), Json.text(n, "previous"), n);
    }
}
