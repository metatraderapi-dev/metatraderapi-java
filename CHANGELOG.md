# Changelog

## 1.0.0 (2026-10-12)

First release.

- `MetaTraderApi`: REST client for the classic endpoints (`x-api-key` header, `?id=` account id), typed helpers for account, symbols, quotes, price history, positions, history, trading, connection state and the economic calendar, plus `call(path, params)` for every documented path.
- Orders: `clientOrderId` generated and validated locally, `Order.isFilled()` (`state == 10009`), optional `raiseOnReject`, MT5 result-code table (`Retcodes`).
- Errors: `ApiException` hierarchy by HTTP status, non-JSON bodies handled, `Errors` constants.
- Retries exactly as documented: reads on 429/500/503 and CDN 520-524; trades and unknown paths only when the request was provably not sent, never after `TIMEOUT`, `CONNECTION_NOT_READY`, 500 or 52x; never the failed-auth block; `Retry-After` honoured.
- `MarketStream`: WebSocket stream with typed frames, link state, ping-based dead-socket detection, auto-reconnect with backoff and re-subscription (20 attempts by default), first connect retried for 60 s, no reconnect after `1008` or an HTTP 4xx handshake.
- Default HTTP timeout 75 s. REST uses the SDK's own HTTP/1.1 transport: every request is written at most once (no hidden resend of a GET by the JDK client), redirects are never followed, trades never share a pooled connection.
- Local checks: key format (masked in errors), finite numbers (max 10 decimals), operation names in any case or codes 0-7, shapes of 2xx answers.
- `ProvisioningClient`: seats, keys, balance and seat capacity with a management key; `waitUntilActive`.
