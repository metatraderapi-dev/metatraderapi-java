package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/** 429: rate limit ({@code RATE_LIMITED}) or the failed-authentication block ({@link ApiException#isAuthFlood()}). */
public class RateLimitedException extends ApiException {
    private static final long serialVersionUID = 1L;

    public RateLimitedException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
