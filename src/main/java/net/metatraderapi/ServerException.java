package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 500 or 501: an unexpected fault ({@link Errors#CONNECTION_FAULT}) or an endpoint not yet available on
 * this account ({@link Errors#ENDPOINT_NOT_AVAILABLE}). Reads are retried on 500; trades never: check
 * {@code openedOrders()} first.
 */
public class ServerException extends ApiException {
    private static final long serialVersionUID = 1L;

    public ServerException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
