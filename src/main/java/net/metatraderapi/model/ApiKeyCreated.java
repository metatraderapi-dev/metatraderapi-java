package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/** Answer of {@code POST /v1/seats/{id}/keys}. The full key is shown only here. */
public record ApiKeyCreated(String id, String apiKey, Boolean readOnly, Boolean accountScoped, String createdAt,
                            JsonNode raw) {

    public static ApiKeyCreated from(JsonNode n) {
        return new ApiKeyCreated(Json.text(n, "id"), Json.text(n, "apiKey"), Json.bool(n, "readOnly"),
                Json.bool(n, "accountScoped"), Json.text(n, "createdAt"), n);
    }

    /** Masks the API key; {@code raw} is left out because it contains the key. */
    @Override
    public String toString() {
        return "ApiKeyCreated[id=" + id + ", apiKey=" + Json.mask(apiKey) + ", readOnly=" + readOnly
                + ", accountScoped=" + accountScoped + ", createdAt=" + createdAt + ", raw=***]";
    }
}
