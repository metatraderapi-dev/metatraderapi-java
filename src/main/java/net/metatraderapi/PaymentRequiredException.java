package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/** 402: no active subscription, payment failed, or the subscription needs attention. */
public class PaymentRequiredException extends ApiException {
    private static final long serialVersionUID = 1L;

    public PaymentRequiredException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
