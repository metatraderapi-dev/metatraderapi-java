package net.metatraderapi.stream;

import net.metatraderapi.MetaTraderApiException;

/**
 * The server refused the stream for good: a {@code 1008} close (authentication, scope,
 * subscription, account not ACTIVE yet, or more than 25 streams; {@link #reason()} says which) or an
 * HTTP 4xx answer to the WebSocket handshake. The SDK does not reconnect after it.
 */
public class StreamRejectedException extends MetaTraderApiException {
    private static final long serialVersionUID = 1L;
    private final int closeCode;
    private final String reason;
    private final int httpStatus;

    public StreamRejectedException(int closeCode, String reason, int httpStatus) {
        super(httpStatus > 0 ? "stream handshake refused: HTTP " + httpStatus
                : "stream closed with " + closeCode + (reason == null || reason.isEmpty() ? "" : ": " + reason));
        this.closeCode = closeCode;
        this.reason = reason;
        this.httpStatus = httpStatus;
    }

    /** The WebSocket close code ({@code 1006} when the handshake itself was refused with an HTTP 4xx). */
    public int closeCode() {
        return closeCode;
    }

    /** The server's reason text, or {@code null}. */
    public String reason() {
        return reason;
    }

    /** HTTP status of a refused handshake, or -1. */
    public int httpStatus() {
        return httpStatus;
    }
}
