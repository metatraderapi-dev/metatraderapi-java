package net.metatraderapi.stream;

/** State of the WebSocket between your process and the API. */
public enum StreamState {
    /** First connection attempt in progress. */
    CONNECTING,
    /** Socket open. */
    OPEN,
    /** Socket lost; waiting to reconnect with backoff. Subscriptions are re-sent on reconnect. */
    RECONNECTING,
    /** Closed for good: by {@link MarketStream#close()}, by a {@code 1008} or a {@code 1000} close, or after the attempt limit. */
    CLOSED
}
