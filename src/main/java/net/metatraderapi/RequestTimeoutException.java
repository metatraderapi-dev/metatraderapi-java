package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The request may have been executed: 503 {@code TIMEOUT}; on a trade also 503
 * {@link Errors#CONNECTION_NOT_READY}; and any CDN status 520-524. For a trade, check
 * {@code openedOrders()} before doing anything else. Trades are never retried on it.
 */
public class RequestTimeoutException extends ApiException {
    private static final long serialVersionUID = 1L;

    public RequestTimeoutException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
