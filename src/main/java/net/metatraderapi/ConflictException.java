package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/** 409, including {@code IDEMPOTENCY_UNCERTAIN}: check {@code openedOrders()} and send again only with a new clientOrderId. */
public class ConflictException extends ApiException {
    private static final long serialVersionUID = 1L;

    public ConflictException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
