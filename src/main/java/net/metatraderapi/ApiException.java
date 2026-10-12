package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The API answered with an HTTP error status (4xx/5xx).
 *
 * <p>{@link #code()} is the {@code error} field of the body (a code such as {@code RATE_LIMITED}
 * or a sentence such as {@code invalid api key}); {@link #message()} is the optional
 * {@code message} field. Branch on {@link #status()} and {@link #code()}, never on the message text.
 */
public class ApiException extends MetaTraderApiException {
    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final String apiMessage;
    private final transient JsonNode body;
    private final String rawBody;
    private final Integer retryAfterSeconds;
    private final String requestPath;
    private boolean mayHaveExecuted;

    public ApiException(int status, String code, String apiMessage, JsonNode body, String rawBody,
                        Integer retryAfterSeconds, String requestPath) {
        super(describe(status, code, apiMessage, requestPath));
        this.status = status;
        this.code = code;
        this.apiMessage = apiMessage;
        this.body = body;
        this.rawBody = rawBody;
        this.retryAfterSeconds = retryAfterSeconds;
        this.requestPath = requestPath;
    }

    private static String describe(int status, String code, String msg, String path) {
        StringBuilder sb = new StringBuilder("HTTP ").append(status);
        if (code != null) {
            sb.append(' ').append(code);
        }
        if (msg != null && !msg.isEmpty()) {
            sb.append(": ").append(msg);
        }
        if (path != null) {
            sb.append(" (").append(path).append(')');
        }
        return sb.toString();
    }

    /** HTTP status. */
    public int status() {
        return status;
    }

    /** The body's {@code error} field, or {@code null} when the body had none (e.g. not JSON). */
    public String code() {
        return code;
    }

    /** The body's {@code message} field, or {@code null}. */
    public String message() {
        return apiMessage;
    }

    /** The parsed JSON body, or {@code null} when the body was not JSON. */
    public JsonNode body() {
        return body;
    }

    /** The body as text, exactly as received. */
    public String rawBody() {
        return rawBody;
    }

    /** {@code Retry-After} header, else the body's {@code retryAfterSeconds}, else {@code null}. */
    public Integer retryAfterSeconds() {
        return retryAfterSeconds;
    }

    /** Request path (without query string), e.g. {@code /OrderSend}. */
    public String requestPath() {
        return requestPath;
    }

    /**
     * True when the request may have been executed although it failed: every
     * {@link RequestTimeoutException}, and a {@code 500} on a trade. Check {@code openedOrders()}
     * before resending a trade.
     */
    public boolean mayHaveExecuted() {
        return mayHaveExecuted || this instanceof RequestTimeoutException;
    }

    void markMayHaveExecuted() {
        this.mayHaveExecuted = true;
    }

    /** True when the error proves the request never reached the broker ({@link Errors#NOT_SENT}). */
    public boolean isNotSent() {
        return code != null && Errors.NOT_SENT.contains(code);
    }

    /** True for the failed-authentication block (429, lasts 10 minutes; never retried). */
    public boolean isAuthFlood() {
        return status == 429 && Errors.AUTH_FLOOD.equals(code);
    }
}
