package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.Retcodes;

/**
 * An order object as returned by {@code /OrderSend}, {@code /OrderClose}, {@code /OpenedOrders},
 * {@code /OrderHistory} and the other classic order endpoints.
 *
 * <p>{@code lots} is in lots; {@code volume} is lots x 10000 (an integer). Prices are absolute.
 * Times are UTC. Every field the API sends is available through {@link #raw()}.
 *
 * <p><b>HTTP 200 does not mean filled.</b> Check {@link #isFilled()} ({@code state == 10009}).
 */
public record Order(
        Long ticket,
        String symbol,
        Integer orderType,
        Double lots,
        Long volume,
        Double openPrice,
        Double closePrice,
        Double stopLoss,
        Double takeProfit,
        Long expertId,
        String comment,
        Integer state,
        String openTime,
        Long openTimestampUTC,
        String closeTime,
        Long closeTimestampUTC,
        Double profit,
        Double swap,
        Double commission,
        Integer digits,
        Double contractSize,
        Long requestId,
        JsonNode raw) {

    public static Order from(JsonNode n) {
        return new Order(
                Json.lng(n, "ticket"),
                Json.text(n, "symbol"),
                Json.integer(n, "orderType"),
                Json.dbl(n, "lots"),
                Json.lng(n, "volume"),
                Json.dbl(n, "openPrice"),
                Json.dbl(n, "closePrice"),
                Json.dbl(n, "stopLoss"),
                Json.dbl(n, "takeProfit"),
                Json.lng(n, "expertId"),
                Json.text(n, "comment"),
                Json.integer(n, "state"),
                Json.text(n, "openTime"),
                Json.lng(n, "openTimestampUTC"),
                Json.text(n, "closeTime"),
                Json.lng(n, "closeTimestampUTC"),
                Json.dbl(n, "profit"),
                Json.dbl(n, "swap"),
                Json.dbl(n, "commission"),
                Json.integer(n, "digits"),
                Json.dbl(n, "contractSize"),
                Json.lng(n, "requestId"),
                n);
    }

    /** True only when {@code state == 10009} (request completed). */
    public boolean isFilled() {
        return state != null && Retcodes.isDone(state);
    }

    /** Meaning of {@code state} for logs. */
    public String stateDescription() {
        return state == null ? "no state in response" : Retcodes.describe(state);
    }
}
