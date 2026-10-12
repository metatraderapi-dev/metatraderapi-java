package net.metatraderapi.stream;

/**
 * State of the link between this stream and the account's API connection, as reported by the
 * HEARTBEAT frame's {@code connection} field (every 10 seconds), plus the SDK's own view when the
 * socket itself is down.
 */
public enum LinkState {
    /**
     * {@code "connected"}. A growing {@code lastQuoteAgeMs} means a quiet market or a broker link that
     * is down; tell them apart with {@code checkConnect()} or by comparing with a liquid symbol.
     */
    CONNECTED,
    /**
     * {@code "reconnecting"}: the account's API connection is being restored and quotes resume
     * afterwards. Also set by the SDK while its own socket is down and being reconnected.
     */
    RECONNECTING,
    /** {@code "connecting"}: only before the first connection is up. */
    CONNECTING,
    /** The stream is closed for good. */
    CLOSED,
    /** No heartbeat received yet (or heartbeats are turned off), or an unrecognised value. */
    UNKNOWN;

    public static LinkState fromWire(String s) {
        if (s == null) {
            return UNKNOWN;
        }
        switch (s) {
            case "connected":
                return CONNECTED;
            case "reconnecting":
                return RECONNECTING;
            case "connecting":
                return CONNECTING;
            default:
                return UNKNOWN;
        }
    }
}
