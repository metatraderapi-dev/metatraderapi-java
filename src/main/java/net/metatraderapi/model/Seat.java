package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A seat (one connected account) from the provisioning API. {@code id} is the account id for
 * {@code ?id=}. {@code status}: PENDING, CONNECTING, BUILDING_SERVER, ACTIVE, ERROR, DISCONNECTED,
 * SUSPENDED.
 */
public record Seat(String id, String label, String platform, String status, String statusReason,
                   String brokerLogin, String brokerServer, Boolean privateHosting, Boolean serverBuilding,
                   String region, String createdAt, String lastConnectedAt, JsonNode raw) {

    public static Seat from(JsonNode n) {
        return new Seat(Json.text(n, "id"), Json.text(n, "label"), Json.text(n, "platform"),
                Json.text(n, "status"), Json.text(n, "statusReason"), Json.text(n, "brokerLogin"),
                Json.text(n, "brokerServer"), Json.bool(n, "privateHosting"), Json.bool(n, "serverBuilding"),
                Json.text(n, "region"), Json.text(n, "createdAt"), Json.text(n, "lastConnectedAt"), n);
    }

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }
}
