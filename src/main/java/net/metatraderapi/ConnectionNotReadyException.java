package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 503 other than {@code TIMEOUT} (and, on a trade, other than {@link Errors#CONNECTION_NOT_READY}):
 * the account's connection is not ready, resuming or unreachable, or a dependency is briefly
 * unavailable. {@link ApiException#isNotSent()} tells whether the request provably never reached
 * the broker.
 */
public class ConnectionNotReadyException extends ApiException {
    private static final long serialVersionUID = 1L;

    public ConnectionNotReadyException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
