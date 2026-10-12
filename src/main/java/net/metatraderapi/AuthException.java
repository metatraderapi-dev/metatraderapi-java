package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/** 401 or 403: missing, invalid, revoked, read-only or account-scoped key. Never retry in a loop: failed authentications count toward the IP block. */
public class AuthException extends ApiException {
    private static final long serialVersionUID = 1L;

    public AuthException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
