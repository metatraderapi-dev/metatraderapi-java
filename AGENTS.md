# Rules for coding agents using this SDK

You are writing code that moves real money on real broker accounts. Follow these rules exactly.

Docs: https://www.metatraderapi.net/llms.txt (index) and https://www.metatraderapi.net/docs/errors.md (read before writing trade code).

## Trading

1. **Always check `state`.** HTTP 200 does not mean filled. After every `orderSend`, `orderModify`, `orderClose`, `orderDelete` and `orderCloseBy`, check `order.isFilled()` (`state == 10009`) or pass `raiseOnReject` (`OrderSendOptions`/`ModifyOptions`/`CloseOptions`, or `orderDelete(ticket, true)` / `orderCloseBy(ticket, opposite, true)`). Treat every other `state` as a refusal and log `order.stateDescription()`.
2. **Always use a `clientOrderId`.** The SDK generates one when you pass none. If you generate your own, make it unique per order (1-64 characters of `A-Z a-z 0-9 _ . : -`) and keep it with your own record of the order. Never reuse an id for a different order (`422 IDEMPOTENCY_KEY_REUSED`); a corrected order needs a new id.
3. **Never retry a trade after `RequestTimeoutException` (any 503 not in `Errors.NOT_SENT`, CDN 520-524, or a network error after the request was written), `ServerException` (500) or `ConflictException` (409 `IDEMPOTENCY_UNCERTAIN`).** The order may have executed. Call `openedOrders()` and look for your `expertId` / ticket first. Do not wrap trade calls in your own retry loop: the SDK already retries exactly the errors that prove the request was never sent.
4. Close, modify and delete are not de-duplicated by the API. Before resending one, check whether it already happened. `clientOrderId`s are remembered for 24 hours in the API's memory; after a long outage, check `openedOrders()` before resending.
5. The `orderSend` answer does not echo SL, TP or magic number; confirm them with `openedOrders()`. Pending-order `expiration` is broker server time (add `serverTimezone()`).
6. **Resolve symbols with `symbolList()`.** Brokers add suffixes (`EURUSD.m`, `XAUUSDm`, `GOLD`). Never hard-code a symbol across accounts or brokers.
7. Before sending: round volume to `symbolParams(symbol).volumeStepLots()` within min/max, keep SL/TP at least `stopsLevel()` points away, check `isTradeSession(symbol)`, compare `requiredMargin(...)` with `accountSummary().freeMargin()`.
8. Test against a broker **demo** account (`accountSummary().type()` is `"demo"`). There is no sandbox. Never place test orders on a live account.

## Keys

9. API keys (`mt5api_...`) and management keys (`mt5mgmt_...`) are secrets: read them from the environment or a secret store. Never commit, log or print them.
10. **Never put a key in a browser, mobile app or other client-side code**, except a key created with `readOnly: true` and `accountScoped: true` (`ProvisioningClient.createKey(seatId, label, true, true)`). Management keys stay on the server, always.
11. Never retry `AuthException` (401/403) in a loop. 40 failed authentications from one IP in 5 minutes block it for 10 minutes (`RateLimitedException.isAuthFlood()`).

## Data

12. Prefer the stream (`api.stream(...)`) over polling quotes or positions. Use `getQuoteMany` for several symbols. Stay under 20 requests per second per key (bursts of 40).
13. Use UTC everywhere: REST times are UTC; on the stream use the `...Utc` fields, not `time` / `timeMsc` (broker server time).
14. Watch `stream.linkState()`: `RECONNECTING` means the account's API connection (or the SDK's socket) is being restored and quotes will resume; it is not a reason to open a new stream. Do not reconnect yourself after a `1008` close or `StreamRejectedException`: fix the cause in the reason text.
15. For an unknown endpoint in `call()`, the SDK assumes it may change something (trade retry rule). Mark it idempotent (`call(path, params, true)`) only if it changes nothing; the flag is ignored for trade and seat/state-changing paths.
16. Branch on `ApiException.status()` and `code()` (constants in `Errors`), never on `message()` text.

## Do not

- Do not call endpoints that are not in https://www.metatraderapi.net/openapi.json or the docs.
- Do not create seats (`createSeat`, `/ConnectEx`) in tests or loops: every seat is billed.
- Do not disable the SDK's checks (local `clientOrderId` validation, trade retry rules) to "make it work".
