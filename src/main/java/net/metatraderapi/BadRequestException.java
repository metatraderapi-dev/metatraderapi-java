package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/** 400 or 422: an invalid parameter, a request the account refused as invalid, or a reused clientOrderId. Fix the input; do not retry unchanged. */
public class BadRequestException extends ApiException {
    private static final long serialVersionUID = 1L;

    public BadRequestException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
