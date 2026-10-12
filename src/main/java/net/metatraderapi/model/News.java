package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** {@code GET /news}: this week's economic-calendar events. */
public record News(List<NewsEvent> events, JsonNode raw) {

    public static News from(JsonNode n) {
        JsonNode arr = n != null && n.isArray() ? n : Json.child(n, "events");
        List<NewsEvent> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            arr.forEach(e -> list.add(NewsEvent.from(e)));
        }
        return new News(Collections.unmodifiableList(list), n);
    }
}
