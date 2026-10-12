package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * {@code /AccountSummary}. {@code synced == false} means the values are the last known ones while
 * the connection to the broker is restored. {@code type} is "demo", "real" or "contest".
 */
public record AccountSummary(
        Double balance,
        Double credit,
        Double profit,
        Double equity,
        Double margin,
        Double freeMargin,
        Double marginLevel,
        Long leverage,
        String currency,
        Integer method,
        String type,
        Boolean isInvestor,
        Boolean synced,
        Integer currencyDigits,
        JsonNode raw) {

    public static AccountSummary from(JsonNode n) {
        return new AccountSummary(
                Json.dbl(n, "balance"), Json.dbl(n, "credit"), Json.dbl(n, "profit"),
                Json.dbl(n, "equity"), Json.dbl(n, "margin"), Json.dbl(n, "freeMargin"),
                Json.dbl(n, "marginLevel"), Json.lng(n, "leverage"), Json.text(n, "currency"),
                Json.integer(n, "method"), Json.text(n, "type"), Json.bool(n, "isInvestor"),
                Json.bool(n, "synced"), Json.integer(n, "currencyDigits"), n);
    }
}
