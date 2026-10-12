package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/** 404: unknown account or seat, or no such endpoint (check the path's capitalisation). */
public class NotFoundException extends ApiException {
    private static final long serialVersionUID = 1L;

    public NotFoundException(int status, String code, String apiMessage, JsonNode body, String rawBody,
              Integer retryAfterSeconds, String requestPath) {
        super(status, code, apiMessage, body, rawBody, retryAfterSeconds, requestPath);
    }
}
