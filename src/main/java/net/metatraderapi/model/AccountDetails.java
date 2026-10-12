package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/** {@code /AccountDetails}. {@code marginMode} tells hedging from netting on MT5. */
public record AccountDetails(
        Long login,
        String userName,
        String server,
        String company,
        String currency,
        Long leverage,
        Integer marginMode,
        JsonNode raw) {

    public static AccountDetails from(JsonNode n) {
        return new AccountDetails(
                Json.lng(n, "login"), Json.text(n, "userName"), Json.text(n, "server"),
                Json.text(n, "company"), Json.text(n, "currency"), Json.lng(n, "leverage"),
                Json.integer(n, "marginMode"), n);
    }
}
