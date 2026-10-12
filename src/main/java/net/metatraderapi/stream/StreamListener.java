package net.metatraderapi.stream;

import java.time.Duration;
import java.util.List;

/**
 * Callbacks of a {@link MarketStream}. All methods have empty defaults; override what you need.
 * Callbacks run on the HTTP client's executor, one at a time per stream; do not block in them.
 * An exception thrown by a callback is passed to {@link #onError(Throwable)} and does not close the stream.
 */
public interface StreamListener {

    /** Every frame, typed or not, before the typed callback. */
    default void onFrame(StreamFrame frame) {
    }

    default void onQuote(StreamQuote quote) {
    }

    default void onCandle(Candle candle) {
    }

    /** Full list of open positions. {@code snapshot} is true on the frame sent right after (re)connect. */
    default void onPositions(List<Position> positions, boolean snapshot) {
    }

    /** Full list of pending orders (MT5). {@code snapshot} as for positions. */
    default void onOrders(List<PendingOrder> orders, boolean snapshot) {
    }

    /** One executed deal: opens, closes, partial closes, SL/TP hits. */
    default void onTrade(Deal deal) {
    }

    default void onHeartbeat(Heartbeat heartbeat) {
    }

    /** The broker-link state from the heartbeat changed. */
    default void onLinkStateChange(LinkState previous, LinkState current) {
    }

    /** An ERROR frame, e.g. an unknown candle timeframe. The stream stays open. */
    default void onErrorFrame(String message) {
    }

    /** A frame whose {@code type} this SDK version does not know, or a non-JSON frame. */
    default void onUnknownFrame(StreamFrame frame) {
    }

    /** The socket opened (first time or after a reconnect). Subscriptions have just been (re)sent. */
    default void onOpen() {
    }

    /**
     * The socket closed. {@code willReconnect} is false for {@code 1008} (authentication, scope,
     * subscription or the 25-stream limit; {@code reason} says which), for {@code 1000}, and after
     * {@link MarketStream#close()}.
     */
    default void onClosed(int code, String reason, boolean willReconnect) {
    }

    /** A reconnect is scheduled after {@code delay}. {@code attempt} starts at 1. */
    default void onReconnecting(int attempt, Duration delay) {
    }

    /** Network error, failed connect, or an exception from a callback. */
    default void onError(Throwable error) {
    }
}
