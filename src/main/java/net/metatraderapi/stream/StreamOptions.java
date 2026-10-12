package net.metatraderapi.stream;

import java.time.Duration;

/** Options of a {@link MarketStream}. Immutable; build with {@link #builder()}. */
public final class StreamOptions {
    private final boolean heartbeat;
    private final boolean autoReconnect;
    private final Duration reconnectBaseDelay;
    private final Duration reconnectMaxDelay;
    private final int maxReconnectAttempts;
    private final Duration connectTimeout;
    private final Duration firstConnectTimeout;
    private final Duration pingInterval;
    private final Duration idleTimeout;

    private StreamOptions(Builder b) {
        this.heartbeat = b.heartbeat;
        this.autoReconnect = b.autoReconnect;
        this.reconnectBaseDelay = b.reconnectBaseDelay;
        this.reconnectMaxDelay = b.reconnectMaxDelay;
        this.maxReconnectAttempts = b.maxReconnectAttempts;
        this.connectTimeout = b.connectTimeout;
        this.firstConnectTimeout = b.firstConnectTimeout;
        this.pingInterval = b.pingInterval;
        this.idleTimeout = b.idleTimeout;
    }

    public static StreamOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean heartbeat() { return heartbeat; }
    public boolean autoReconnect() { return autoReconnect; }
    public Duration reconnectBaseDelay() { return reconnectBaseDelay; }
    public Duration reconnectMaxDelay() { return reconnectMaxDelay; }
    public int maxReconnectAttempts() { return maxReconnectAttempts; }
    public Duration connectTimeout() { return connectTimeout; }
    public Duration firstConnectTimeout() { return firstConnectTimeout; }
    public Duration pingInterval() { return pingInterval; }
    public Duration idleTimeout() { return idleTimeout; }

    public static final class Builder {
        private boolean heartbeat = true;
        private boolean autoReconnect = true;
        private Duration reconnectBaseDelay = Duration.ofSeconds(1);
        private Duration reconnectMaxDelay = Duration.ofSeconds(30);
        private int maxReconnectAttempts = 20;
        private Duration connectTimeout = Duration.ofSeconds(20);
        private Duration firstConnectTimeout = Duration.ofSeconds(60);
        private Duration pingInterval = Duration.ofSeconds(10);
        private Duration idleTimeout = Duration.ofSeconds(25);

        private Builder() {
        }

        /** HEARTBEAT frames every 10 s. Default true; false adds {@code heartbeat=0} to the URL. */
        public Builder heartbeat(boolean v) { this.heartbeat = v; return this; }

        /** Reconnect after an abnormal close (anything but 1000/1008) or a network error. Default true. */
        public Builder autoReconnect(boolean v) { this.autoReconnect = v; return this; }

        /** First reconnect delay; doubles per attempt (1, 2, 4 ... s). Default 1 s. */
        public Builder reconnectBaseDelay(Duration v) { this.reconnectBaseDelay = v; return this; }

        /** Upper bound of the reconnect delay. Default 30 s. */
        public Builder reconnectMaxDelay(Duration v) { this.reconnectMaxDelay = v; return this; }

        /**
         * After the stream was open once: give up after this many consecutive failed reconnects and
         * surface a {@link StreamConnectException}. Default 20; 0 = never give up.
         */
        public Builder maxReconnectAttempts(int v) { this.maxReconnectAttempts = v; return this; }

        /** Timeout of one WebSocket handshake. Default 20 s. */
        public Builder connectTimeout(Duration v) { this.connectTimeout = v; return this; }

        /**
         * The first connection is retried with backoff for up to this long, then the stream fails with
         * {@link StreamConnectException}. Default 60 s.
         */
        public Builder firstConnectTimeout(Duration v) { this.firstConnectTimeout = v; return this; }

        /** A WebSocket ping is sent this often, so a dead socket is noticed even with heartbeats off. Default 10 s. */
        public Builder pingInterval(Duration v) { this.pingInterval = v; return this; }

        /**
         * No frame and no pong for this long means the socket is dead: it is dropped and reconnected.
         * Default 25 s (heartbeats come every 10 s).
         */
        public Builder idleTimeout(Duration v) { this.idleTimeout = v; return this; }

        public StreamOptions build() {
            return new StreamOptions(this);
        }
    }
}
