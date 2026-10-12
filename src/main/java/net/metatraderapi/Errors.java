package net.metatraderapi;

import java.util.Set;

/**
 * Error codes the API sends in the {@code error} field of an error body.
 *
 * <p>Branch on these codes (and on the HTTP status), never on the wording of {@code message}.
 * See https://www.metatraderapi.net/docs/errors.md.
 */
public final class Errors {

    private Errors() {
    }

    // exact error codes sent by the API
    /** 503: the account's connection could not be reached; the request was not sent. Safe to retry, including trades. */
    public static final String CONNECTION_UNREACHABLE = "TERMINAL_UNREACHABLE";
    /**
     * 503: the account's connection was not ready, or dropped while handling the request. Reads may
     * be retried; for a trade it may have been executed (treated like {@link #TIMEOUT}).
     */
    public static final String CONNECTION_NOT_READY = "TERMINAL_NOT_CONNECTED";
    /** 500: the account's connection reported an unexpected fault. Reads may be retried; check trades first. */
    public static final String CONNECTION_FAULT = "TERMINAL_ERROR";
    /** 501: this account's connection predates the endpoint; it becomes available after an upgrade. */
    public static final String ENDPOINT_NOT_AVAILABLE = "NOT_ON_THIS_TERMINAL";

    /** 429: per-key rate limit; wait {@code Retry-After} seconds. */
    public static final String RATE_LIMITED = "RATE_LIMITED";
    /** 429: 40 failed authentications from this IP in 5 minutes; the IP is blocked for 10 minutes. */
    public static final String AUTH_FLOOD = "too many failed auth attempts -- slow down";
    /** 503: no answer in time. The request MAY have been executed. */
    public static final String TIMEOUT = "TIMEOUT";
    /** 503: a suspended account is being resumed; retry after {@code retryAfterSeconds}. */
    public static final String ACCOUNT_RESUMING = "ACCOUNT_RESUMING";
    /** 503: the account is not ACTIVE (connecting, error, disconnected). */
    public static final String ACCOUNT_NOT_CONNECTED = "this account's API connection isn't connected yet";
    /** 400: an invalid parameter. */
    public static final String BAD_REQUEST = "BAD_REQUEST";
    /** 400: the request reached the account but was invalid there (unknown symbol, ticket, timeframe, ...). */
    public static final String TRADE_REQUEST_ERROR = "TRADE_REQUEST_ERROR";
    /** 409: a clientOrderId retry whose first attempt timed out after it was sent. Check open orders. */
    public static final String IDEMPOTENCY_UNCERTAIN = "IDEMPOTENCY_UNCERTAIN";
    /** 422: the same clientOrderId was used for a different order. */
    public static final String IDEMPOTENCY_KEY_REUSED = "IDEMPOTENCY_KEY_REUSED";
    /** 402: the subscription is not active. */
    public static final String NO_SUBSCRIPTION = "NO_SUBSCRIPTION";
    /** 402: the card was declined; no seat was created. */
    public static final String PAYMENT_FAILED = "PAYMENT_FAILED";
    /** 402: the subscription is past due or inactive. */
    public static final String SUBSCRIPTION_NEEDS_ATTENTION = "SUBSCRIPTION_NEEDS_ATTENTION";
    /** 403: 50 seats reached. */
    public static final String SEAT_LIMIT = "SEAT_LIMIT";
    /** 400: no broker server by that name ({@code suggestions} lists close matches). */
    public static final String UNKNOWN_BROKER_SERVER = "UNKNOWN_BROKER_SERVER";
    /** 400: the broker server address is private or unreachable. */
    public static final String UNROUTABLE_BROKER_SERVER = "UNROUTABLE_BROKER_SERVER";
    /** 503: payment could not be confirmed; nothing was created. */
    public static final String BILLING_UNAVAILABLE = "BILLING_UNAVAILABLE";

    /**
     * Errors that prove the request never reached the broker. Only these make a trade call safe to
     * retry (see https://www.metatraderapi.net/docs/errors.md, "A retry policy that is always safe").
     */
    public static final Set<String> NOT_SENT = Set.of(
            RATE_LIMITED,
            CONNECTION_UNREACHABLE,
            ACCOUNT_RESUMING,
            ACCOUNT_NOT_CONNECTED);
}
