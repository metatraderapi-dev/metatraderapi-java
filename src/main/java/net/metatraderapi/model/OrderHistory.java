package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * {@code /OrderHistory} and {@code /OrderHistoryPagination}: closed trades as order objects.
 * {@code partialResponse == true} means more pages exist.
 */
public record OrderHistory(List<Order> orders, Boolean partialResponse, JsonNode raw) {

    public static OrderHistory from(JsonNode n) {
        JsonNode arr = n != null && n.isArray() ? n : Json.child(n, "orders");
        List<Order> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            arr.forEach(o -> list.add(Order.from(o)));
        }
        return new OrderHistory(Collections.unmodifiableList(list), Json.bool(n, "partialResponse"), n);
    }
}
