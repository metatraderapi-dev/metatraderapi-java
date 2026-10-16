# MetaTrader API Java SDK

[![Maven Central](https://img.shields.io/maven-central/v/net.metatraderapi/metatraderapi)](https://central.sonatype.com/artifact/net.metatraderapi/metatraderapi) [![license](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

Official Java client for [MetaTrader API](https://www.metatraderapi.net): read and trade MetaTrader 4 and MetaTrader 5 accounts over HTTPS and WebSocket.

- Java 17+, `java.net.http` for REST and WebSocket, Jackson for JSON (the only dependency).
- REST, live stream, provisioning, the documented retry policy and typed errors.
- No telemetry. The SDK talks only to the base URL you configure (default `https://api.metatraderapi.net`).

Docs: https://www.metatraderapi.net/docs/quickstart.md and https://www.metatraderapi.net/llms.txt. Support: support@metatraderapi.net.

MetaTrader is a trademark of MetaQuotes Ltd. MetaTrader API is not affiliated with MetaQuotes.

## Install

Maven:

```xml
<dependency>
  <groupId>net.metatraderapi</groupId>
  <artifactId>metatraderapi</artifactId>
  <version>1.0.0</version>
</dependency>
```

Gradle: `implementation("net.metatraderapi:metatraderapi:1.0.0")`

## Quickstart

You need two values from the dashboard (https://app.metatraderapi.net/): the **account id** (a UUID) and an **API key** (`mt5api_...`). There is no sandbox; use a broker **demo** account while you build.

```java
import java.util.*;
import com.fasterxml.jackson.databind.JsonNode;
import net.metatraderapi.*;
import net.metatraderapi.model.*;
import net.metatraderapi.stream.*;

MetaTraderApi api = MetaTraderApi.builder()
        .apiKey(System.getenv("MTAPI_KEY"))
        .accountId(System.getenv("MTAPI_ID"))
        .build();

AccountSummary s = api.accountSummary();
System.out.println(s.balance() + " " + s.currency() + " synced=" + s.synced());

List<String> symbols = api.symbolList();      // the broker's exact names, e.g. EURUSD.m
Quote q = api.getQuote(symbols.get(0));
```

(These imports cover every Java block on this page.) The account id is optional: `news()` and `connectState()` (all accounts) work without it; every account call needs it.

Every typed result also carries `raw()`, the full JSON the API sent, so fields added later are never lost. A 2xx answer of the wrong shape (HTML, an empty body, a string where an object belongs) raises `UnexpectedResponseException`. For any endpoint without a typed helper use `call`:

```java
JsonNode n = api.call("/SymbolSessions", Map.of("symbol", "EURUSD"));
```

`call` takes the path only (no `?` or `#`; query values go in the map). It adds `?id=` except for the paths documented without one (`/news`, `/ConnectState`, `/ConnectEx`, `/Connect`, `/ConnectProxy`, `/ConnectionStatus`, `/GetBrokerServersByBrokerName`, `/NewEndpoint`, `/EaUpload`); `/ConnectByToken` does get the default id. After any call, `api.lastResponseHeaders()` (per thread) gives the response headers, and `api.lastWasIdempotentReplay()` tells whether an `orderSend` was answered as a replay.

## Authentication

- REST: the key goes in the `x-api-key` header and the account in `?id=`. The SDK does both on every request.
- One key can address every account of the same customer (unless it is `accountScoped`). For another account use `api.withAccount(otherId).openedOrders()`; it shares the connection pool.
- Never put a full-access key in client-side code. For a front end issue a key with `readOnly` and `accountScoped` (see Provisioning).
- Never retry `401` / `403` in a loop: 40 failed authentications from one IP within 5 minutes block that IP for 10 minutes.
- Keys are checked locally: a key with whitespace or a line break (typical when read from a file) raises `KeyFormatException` with a masked key, never the key itself. Trim keys you read from files.

## Orders: always check `state`

**HTTP 200 does not mean the order was filled.** A broker refusal is HTTP 200 with the reason in `state`; `10009` is the only success code.

```java
Order o = api.orderSend("EURUSD", Operation.BUY, 0.01,
        OrderSendOptions.builder()
                .stoploss(1.0800)
                .takeprofit(1.0950)
                .expertId(42)                 // magic number: find your orders later
                .clientOrderId("sig-7781-acct-3")
                .build());

if (!o.isFilled()) {
    System.out.println("refused: " + o.state() + " " + o.stateDescription());   // e.g. 10016 Invalid stops in the request
} else {
    api.orderClose(o.ticket());
}
```

- `volume` is in lots; `stoploss`, `takeprofit`, `price` are absolute prices; `slippage` is in points.
- `clientOrderId`: if you pass none, the SDK generates one (`mtapi-` + 24 hex characters). Caller ids are checked locally against `^[A-Za-z0-9_.:-]{1,64}$`. The same id never opens a second order; use a **new** id for every new order.
- The answer is the broker's acknowledgement: `comment` is the broker's result text, and stop loss, take profit and magic number are not echoed (they read `0`). Read `openedOrders()` to see the position as stored.
- `operation` is an `Operation` or a string: a name in any case, with spaces, `_` and `-` ignored (`"buy"`, `" buy "`, `"BUY_LIMIT"`, `"buy-limit"`), or a MetaTrader code `"0"`-`"7"`. It is always sent as the canonical name (`Buy`, `BuyLimit`).
- Numbers are sent as plain decimals with at most 10 decimal places (no exponent, never `-0`). `NaN` and infinities are rejected locally.
- `expiration` (pending orders) is read by MetaTrader in the **broker server's** time: add the `serverTimezone()` offset (minutes) to the UTC time you want.
- `raiseOnReject(true)` turns a refusal into `OrderRejectedException(retcode, order)`; `orderDelete(ticket, true)` and `orderCloseBy(ticket, opposite, true)` do the same. Only the integer `10009` (or the string `"10009"`) counts as filled; a missing state gives `retcode() == null` and "no state in response".
- `Retcodes.meaning(code)` gives the MT5 meaning of a result code. On MT4 a refusal carries the MT4 error number.
- Before sending: resolve the symbol with `symbolList()`, round the volume to `symbolParams(symbol).volumeStepLots()`, keep stops `stopsLevel()` points away, check `isTradeSession(symbol)` (an estimate: a price in the last 2 minutes and the symbol tradable) and `requiredMargin(...)`.
- Also: `orderModify`, `orderClose` (partial with `lots`), `orderDelete`, `orderCloseBy`, `openedOrders`, `orderHistory(from, to)`, `orderHistoryPagination`, `historyPositions`, `historyDealsByPositionId`, `balanceHistory`.

Dates accept `Instant`, `OffsetDateTime`, `ZonedDateTime`, `Date`, `LocalDate` (midnight UTC), `LocalDateTime` (as UTC), a `long` (unix seconds; a value above `100000000000` is taken as milliseconds and converted to seconds) or a non-empty string; they are sent as ISO-8601 UTC (`2026-10-01T00:00:00Z`). An empty string or a negative number is rejected locally.

Connection state: `api.connectState()` returns every account of the customer as a `List<ConnectState>` (the API's `{connections: [...]}` unwrapped); `api.connectState(id)` returns one. `api.getQuote(symbol, false)` bypasses the 250 ms quote cache (`cached=0`).

## Retries

The SDK follows https://www.metatraderapi.net/docs/errors.md exactly:

| Call | Retried on | Never retried |
|---|---|---|
| Reads (documented read endpoints) | `429`, `500`, `503`, CDN `520`-`524` | `400 401 402 403 404 409 422 501`, the failed-auth `429` |
| Trades (`OrderSend`, `OrderModify`, `OrderClose`, `OrderDelete`, `OrderCloseBy`) and any path the SDK does not know | only `429`/`503` whose `error` is in `Errors.NOT_SENT` (`RATE_LIMITED`, `CONNECTION_UNREACHABLE`, `ACCOUNT_RESUMING`, "this account's API connection isn't connected yet") | `TIMEOUT`, `CONNECTION_NOT_READY`, `500`, `52x` and everything else |
| Provisioning | `429 RATE_LIMITED` | everything else, including other `429`s |

- Waits `Retry-After` seconds (fractions rounded up), or the body's `retryAfterSeconds`; otherwise 1, 2, 4 seconds. A requested wait above 30 s is not retried; the error is raised.
- `Retry-After` may be integer or decimal seconds (rounded up) or an HTTP-date (seconds until then). Any other value (`-1`, `0x10`, garbage) is ignored.
- At most 3 retries (`maxRetries(n)`, `0` disables). HTTP timeout 75 s (`timeout(...)`): the API answers within 30 s, but retries a timed-out read once, so a read can take about 65 s.
- `call(path, params)` on a path this SDK does not know uses the trade rule. Pass `call(path, params, true)` to mark a call idempotent (read rule). That flag is ignored for trades and for every path that starts with `/Order`, `/Connect`, `/Disconnect`, `/Reconnect`, `/DemoAccount/Open`, `/EaUpload`, `/Open`, `/MarketBook` or `/SymbolSelect` and is not a documented read: they always use the trade rule. The read list is the same in all three SDKs.
- No hidden resends: every request is written to the network at most once per attempt. Redirects (3xx) are never followed; they raise `ApiException` with the status and are not retried. REST calls use the SDK's own small HTTP/1.1 client (TLS with hostname verification; the proxy and `SSLContext` of a `httpClient(...)` you pass are used, proxy authentication is not supported). Reads reuse idle keep-alive connections; trades always use a new connection.
- A trade retry reuses the same `clientOrderId`, so it can never open a second order.
- **After `RequestTimeoutException` on a trade, the order may have executed.** On a trade it covers every `503` whose code is not in `Errors.NOT_SENT` (`TIMEOUT`, `CONNECTION_NOT_READY`, `BILLING_UNAVAILABLE`, an empty or HTML body, ...), the CDN's `520`-`524`, and a network failure after the request was written (status `0`). Check `openedOrders()` (by your `expertId`) before doing anything else. The same applies to a `500` on a trade. A failed connect is a `TransportException` (nothing was sent). On reads a `503 TIMEOUT` that still fails after the retries is a `RequestTimeoutException`, any other `503` a `ConnectionNotReadyException`. `ApiException.mayHaveExecuted()` is true for every `RequestTimeoutException` and for a `500` on a trade.

## Stream

One WebSocket per account carries quotes, candles, positions, pending orders, trades and a heartbeat.

```java
MarketStream stream = api.stream(new StreamListener() {
    @Override public void onQuote(StreamQuote q) { System.out.println(q.symbol() + " " + q.bid() + " " + q.ask()); }
    @Override public void onTrade(Deal d) { System.out.println("deal " + d.deal() + " " + d.entry() + " " + d.profit()); }
    @Override public void onPositions(List<Position> p, boolean snapshot) { /* full list on every change */ }
    @Override public void onLinkStateChange(LinkState from, LinkState to) { System.out.println("stream link: " + to); }
    @Override public void onClosed(int code, String reason, boolean willReconnect) { System.out.println(code + " " + reason); }
});
stream.subscribe("EURUSD");
stream.subscribe("GBPUSD", List.of("M1", "H1"));   // quotes + candles
// ...
stream.close();
```

- Connects to `wss://api.metatraderapi.net/v1/stream?id=<account id>` with the key in the `x-api-key` header (derived from `baseUrl`: `https` to `wss`, `http` to `ws`). The key is never put in the URL.
- Actions: `subscribe(symbol[, timeframes])`, `unsubscribe(symbol)`, `subscribeCandles(symbol, timeframes)`, `unsubscribeCandles(symbol[, timeframes])`. Subscribing to a symbol the account does not have gives no error, just no quotes; validate with `symbolList()`.
- Frames: `QUOTE`, `CANDLE`, `POSITIONS`, `ORDERS`, `TRADE`, `HEARTBEAT`, `ERROR`. On MT5 one `POSITIONS` and one `ORDERS` frame marked `snapshot` arrive right after every connect; `ORDERS` frames are MT5 only. Unknown types reach `onUnknownFrame`; every frame reaches `onFrame` with its raw JSON.
- Times: `time` (ISO-8601) and `timeMsc` (unix ms) are broker server time; use `timeUtc` / `timeMscUtc`. Candle `time` is unix seconds on the broker server's clock (subtract the `serverTimezone()` offset for UTC).
- Stream link state: `stream.linkState()` reports the heartbeat's `connection` (the link between the stream and the account's API connection): `UNKNOWN` until the first heartbeat, then `CONNECTED`, `RECONNECTING` or `CONNECTING`. While the SDK's own socket is down it is `RECONNECTING`; after a successful reconnect it returns to the last heartbeat value (or `CONNECTED` if none was seen); `CLOSED` once the stream ends. `stream.heartbeatState()` gives the same as text (`null`, the raw heartbeat value, `"reconnecting"`, `"closed"`), as in the Python and Node SDKs. `CONNECTED` with a growing `lastQuoteAgeMs` is a quiet market or a broker connection that is down: check `checkConnect()`. `StreamOptions.builder().heartbeat(false)` adds `heartbeat=0`.
- Dead sockets: a WebSocket ping goes out every 10 s; no frame and no pong for 25 s drops the socket and reconnects (works with heartbeats off too).
- Reconnect: after an abnormal close (including `1011`, the account's API connection down more than 5 minutes), a network error or a dead socket the SDK reconnects with backoff 1, 2, 4 ... 30 s and re-sends all subscriptions, up to `maxReconnectAttempts` (default 20; `0` = no limit) consecutive failures, then fails with `StreamConnectException`.
- First connect: retried with backoff for up to 60 s (`firstConnectTimeout`; each handshake times out after 20 s). `api.openStream(listener, options)` blocks until the socket is open and throws `StreamConnectException` or `StreamRejectedException`; `api.stream(...)` returns at once. The API authenticates after the WebSocket is open, so a bad key, a wrong account, an account that is not `ACTIVE` or the 26th stream arrives as a `1008` close right after open: through `onClosed`, `onError` and `closedFuture()`, not as an `openStream` failure.
- Symbols are trimmed; a blank symbol is rejected. A 4xx answer to the handshake gives `StreamRejectedException` with `closeCode() == 1006` and `httpStatus()` set.
- `close()` during a handshake that the server never answers ends the stream at once; the half-open TCP connection itself is released when the 20 s handshake timeout fires.
- A stream that was closed cannot be reopened (`start()` raises `IllegalStateException`); create a new one with `api.stream(...)`. Binary frames are decoded like text frames.
- Fatal: after `1008` (authentication, scope, subscription, account not `ACTIVE` yet, or more than 25 streams) or an HTTP 4xx on the handshake it does not reconnect. `onClosed` gets the reason, and `stream.closedFuture()` fails with `StreamRejectedException` (`closeCode()`, `reason()`, `httpStatus()`). Final failures also reach `onError`.
- `stream.state()`: `CONNECTING`, `OPEN`, `RECONNECTING`, `CLOSED` (Python and Node name the open state `connected` / `open`).

## Provisioning

For platforms that connect accounts for their own users. Uses a management key (`mt5mgmt_...`, created in the dashboard settings) as `Authorization: Bearer`. Keep it on your server. Creating a seat is billed: see https://www.metatraderapi.net/docs/provisioning.md.

```java
ProvisioningClient prov = ProvisioningClient.builder()
        .managementKey(System.getenv("MTAPI_MGMT_KEY"))
        .build();

SeatCreated c = prov.createSeat(ProvisioningClient.CreateSeatRequest.builder()
        .brokerServer("ICMarketsSC-Demo")
        .brokerLogin("12345678")
        .brokerPassword(System.getenv("BROKER_PASSWORD"))
        .platform("MT5")
        .label("user-4711")
        .build());
String accountId = c.seat().id();
String apiKey = c.apiKey();                       // returned only here: store it

Seat seat = prov.waitUntilActive(accountId);      // polls every 3 s for up to 180 s, last check at the deadline
// Keeps waiting while PENDING / CONNECTING / BUILDING_SERVER; any other status throws
// SeatFailedException (statusReason says why on ERROR).

ApiKeyCreated frontendKey = prov.createKey(accountId, "user-4711-frontend", true, true);   // readOnly + accountScoped
```

Also: `getSeat` (returns the `Seat`, unwrapped from `{seat}`), `listSeats` (`List<Seat>`, unwrapped from `{seats}`), `deleteSeat`, `balance`, `seatCapacity`, `buySeatCapacity(count, privateHosting)`, `releaseSeatCapacity(count, privateHosting)`. Checked locally: `count` 1-100, `brokerLogin` digits only, `brokerPassword` 1-200 characters without line breaks, `label` 1-80 characters, `waitUntilActive` timeout >= 0 and poll >= 100 ms. `toString()` of results and clients never shows a key.

## Errors

Two kinds of failure, handle both:

1. **The API could not do the request**: an `ApiException` with `status()`, `code()` (the body's `error`), `message()`, `body()`, `rawBody()`, `retryAfterSeconds()` and `requestPath()`. Branch on status and code, never on the message text.
2. **The broker refused a trade**: HTTP 200, `order.isFilled() == false`, reason in `order.state()`.

| Exception | HTTP |
|---|---|
| `AuthException` | 401, 403 |
| `BadRequestException` | 400, 422 (`BAD_REQUEST`, `TRADE_REQUEST_ERROR`, `IDEMPOTENCY_KEY_REUSED`, ...) |
| `PaymentRequiredException` | 402 |
| `NotFoundException` | 404 |
| `ConflictException` | 409 (`IDEMPOTENCY_UNCERTAIN`: check `openedOrders()`, resend only with a new id) |
| `RateLimitedException` | 429 (`isAuthFlood()` for the 10-minute IP block) |
| `ServerException` | 500 (`Errors.CONNECTION_FAULT`), 501 (`Errors.ENDPOINT_NOT_AVAILABLE`) |
| `RequestTimeoutException` | the request may have been executed: 503 `TIMEOUT`, on a trade any 503 not in `Errors.NOT_SENT`, CDN 520-524, a network error after a trade was written (status 0) |
| `ConnectionNotReadyException` | any other 503 (`isNotSent()` tells whether it was provably not sent) |
| `TransportException` | no HTTP response at all |
| `OrderRejectedException` | HTTP 200 refusal, only with `raiseOnReject(true)` |
| `ApiException` (plain) | any other status, including a `3xx` (redirects are never followed) |
| `UnexpectedResponseException` | a 2xx answer of the wrong shape |
| `KeyFormatException` | a missing or malformed key (message shows only a masked key) |

All extend `MetaTraderApiException` (unchecked). Codes are constants in `Errors`. A body that is not JSON never crashes the client: `code()` is then `null` and `rawBody()` has the text.

## Development

```bash
mvn -B verify
```

The unit tests run against a local mock HTTP server and a local mock WebSocket server. `LiveSmokeTest` runs only when `MTAPI_KEY` and `MTAPI_ID` are set (use a demo account); its only trade-path call is an order with volume 0, which is refused (HTTP 200 with `state != 10009`, or `400 TRADE_REQUEST_ERROR`).

## Links

- Website: https://www.metatraderapi.net
- Quickstart: https://www.metatraderapi.net/docs/quickstart.md
- Interactive API reference: https://app.metatraderapi.net/docs
- Full docs in one file (for AI coding assistants): https://www.metatraderapi.net/llms-full.txt
- Status: https://status.metatraderapi.net
- Support: support@metatraderapi.net, Telegram https://t.me/apisupport_en

Other official SDKs: [Python](https://github.com/metatraderapi-dev/metatraderapi-python), [Node.js / TypeScript](https://github.com/metatraderapi-dev/metatraderapi-node)

## License

MIT. Copyright (c) 2026 Apex Vanguard Dynamics LLC.
