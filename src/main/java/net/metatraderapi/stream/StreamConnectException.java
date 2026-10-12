package net.metatraderapi.stream;

import net.metatraderapi.MetaTraderApiException;

/**
 * The stream could not be (re)established: the first connection did not succeed within the
 * connect timeout (default 60 s), or {@code maxReconnectAttempts} consecutive reconnects failed.
 * {@link #getCause()} is the last network error, if any.
 */
public class StreamConnectException extends MetaTraderApiException {
    private static final long serialVersionUID = 1L;

    public StreamConnectException(String message, Throwable cause) {
        super(message, cause);
    }
}
