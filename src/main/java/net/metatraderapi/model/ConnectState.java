package net.metatraderapi.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Connection state of one account ({@code /ConnectState}). {@code status} is one of PENDING,
 * CONNECTING, BUILDING_SERVER, ACTIVE, ERROR, DISCONNECTED, SUSPENDED; on ERROR,
 * {@code statusReason} says why.
 */
public record ConnectState(String id, String status, Boolean connected, String statusReason, String platform,
                           String brokerLogin, String brokerServer, String lastConnectedAt, String createdAt,
                           JsonNode raw) {

    public static ConnectState from(JsonNode n) {
        return new ConnectState(Json.text(n, "id"), Json.text(n, "status"), Json.bool(n, "connected"),
                Json.text(n, "statusReason"), Json.text(n, "platform"), Json.text(n, "brokerLogin"),
                Json.text(n, "brokerServer"), Json.text(n, "lastConnectedAt"), Json.text(n, "createdAt"), n);
    }

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }
}
