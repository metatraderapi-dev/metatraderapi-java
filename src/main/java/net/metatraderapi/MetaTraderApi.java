package net.metatraderapi;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import net.metatraderapi.model.AccountDetails;
import net.metatraderapi.model.AccountSummary;
import net.metatraderapi.model.Bar;
import net.metatraderapi.model.ConnectState;
import net.metatraderapi.model.Json;
import net.metatraderapi.model.News;
import net.metatraderapi.model.Order;
import net.metatraderapi.model.OrderHistory;
import net.metatraderapi.model.Quote;
import net.metatraderapi.model.SymbolParams;
import net.metatraderapi.stream.MarketStream;
import net.metatraderapi.stream.StreamListener;
import net.metatraderapi.stream.StreamOptions;

/**
 * Client for one MetaTrader API account (REST + WebSocket stream).
 *
 * <pre>{@code
 * MetaTraderApi api = MetaTraderApi.builder()
 *         .apiKey(System.getenv("MTAPI_KEY"))
 *         .accountId(System.getenv("MTAPI_ID"))
 *         .build();
 * AccountSummary s = api.accountSummary();
 * }</pre>
 *
 * <p>Every request carries the {@code x-api-key} header and {@code ?id=<accountId>}. To address
 * another account of the same customer for one call, use {@link #withAccount(String)}.
 *
 * <p>Thread-safe. Instances are cheap; {@link #withAccount(String)} shares the HTTP client.
 */
public final class MetaTraderApi {

    /** Production REST base URL. */
    public static final String DEFAULT_BASE_URL = "https://api.metatraderapi.net";

    /**
     * Endpoints that trade, or create or change paid seats or account state. They always use the
     * trade retry policy; {@code idempotent = true} in {@link #call(String, Map, boolean)} is ignored
     * for them, as for any other path matching {@link #WRITE_PREFIXES}.
     */
    static final Set<String> WRITE_PATHS = Set.of(
            "/OrderSend", "/OrderSendSafe", "/OrderSendWithoutChecks", "/OrderModify", "/OrderModifySafe",
            "/OrderClose", "/OrderCloseSafe", "/OrderCloseDelete", "/OrderDelete", "/OrderCloseBy",
            "/ConnectEx", "/Connect", "/ConnectProxy", "/ConnectByToken", "/Reconnect", "/Disconnect",
            "/DemoAccount/Open", "/EaUpload", "/MarketBookAdd", "/MarketBookRelease", "/SymbolSelect");

    /**
     * Path prefixes of trade and state-changing endpoints: {@code idempotent = true} is ignored for
     * any path that starts with one of them and is not a documented read (this also covers the
     * endpoint that attaches an EA to a chart).
     */
    static final List<String> WRITE_PREFIXES = List.of("/Order", "/Connect", "/Disconnect", "/Reconnect",
            "/DemoAccount/Open", "/EaUpload", "/Open", "/MarketBook", "/SymbolSelect");

    /**
     * Documented read endpoints, the same list in all three SDKs: every GET of the API's openapi.json
     * minus the trade and state-changing endpoints, plus {@code /news}. Only these use the read retry
     * policy in {@link #call}; any other path gets the trade policy unless marked idempotent.
     */
    static final Set<String> READ_PATHS = Set.of(
            "/Account", "/AccountSummary", "/AccountDetails", "/IsInvestor", "/OpenedOrders", "/OpenedOrder",
            "/OpenedOrdersTickets", "/ClosedOrders", "/Symbols", "/SymbolList", "/GetQuote", "/GetQuoteMany",
            "/MarketWatchMany", "/SymbolParams", "/SymbolParamsMany", "/SymbolSessions", "/ServerTimezone",
            "/IsTradeSession", "/IsTradeSessionMany", "/IsQuoteSession", "/IsQuoteSessionMany",
            "/GetTickValueMany", "/TickValueWithSize", "/RequiredMargin", "/ServerTimezoneInfo",
            "/CheckConnect", "/Mails", "/Ping", "/OrderHistory", "/PendingOrderHistory", "/BalanceHistory",
            "/OrderHistoryPagination", "/HistoryDealsByPositionId", "/HistoryPositions",
            "/HistoryPositionsByCloseTime", "/PriceHistory", "/PriceHistoryMany", "/PriceHistoryToday",
            "/PriceHistoryTodayMany", "/PriceHistoryMonth", "/PriceHistoryMonthMany", "/PriceHistoryHighLow",
            "/PriceHistoryEx", "/PriceHistoryExMany", "/Quote", "/EquityHistory", "/TradeStats",
            "/TradeStatsEquityHistory", "/OrdersHistory", "/AllHistoryOrders", "/DepositsWithdrawals",
            "/AccountHistory", "/PositionsHistory", "/QuoteMany", "/QuoteHistory", "/ConnectState",
            "/ConnectionStatus", "/GetId", "/GetBrokerServersByBrokerName", "/NewEndpoint",
            "/AccountInfoDouble", "/AccountInfoInteger", "/AccountInfoString", "/SymbolInfoDouble",
            "/SymbolInfoInteger", "/SymbolInfoString", "/SymbolInfoTick", "/SymbolInfoMarginRate",
            "/SymbolsTotal", "/SymbolExist", "/SymbolName", "/SymbolIsSynchronized", "/PositionsTotal",
            "/TradeUnrealizedPL", "/OrderCalcMargin", "/OrderCheck", "/OrderCalcProfit",
            "/SymbolInfoSessionQuote", "/SymbolInfoSessionTrade", "/Logs/Journal", "/Logs/Experts",
            "/DemoAccount/FindCompanies", "/DemoAccount/ServersAndAccountTypes", "/MarketBookGet",
            "/Screenshot", "/CopyTicks", "/GetEaParams", "/news");

    /** Paths documented without an {@code ?id=} (openapi.json), plus {@code /news}: {@link #call} adds no default id. */
    static final Set<String> NO_ID_PATHS = Set.of(
            "/news", "/ConnectEx", "/Connect", "/ConnectProxy", "/ConnectState", "/ConnectionStatus",
            "/GetBrokerServersByBrokerName", "/NewEndpoint", "/EaUpload");

    private static final java.util.regex.Pattern PATH = java.util.regex.Pattern.compile("^/[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*$");

    private final HttpCore core;
    private final String apiKey;
    private final String accountId;

    private MetaTraderApi(HttpCore core, String apiKey, String accountId) {
        this.core = core;
        this.apiKey = apiKey;
        this.accountId = accountId;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A client for another account of the same customer, sharing this client's connection pool and settings. */
    public MetaTraderApi withAccount(String otherAccountId) {
        return new MetaTraderApi(core, apiKey, requireText(otherAccountId, "accountId"));
    }

    /**
     * Response headers of the last call this thread made with this client (or a client from
     * {@link #withAccount}), e.g. {@code idempotent-replay} or {@code x-ratelimit-remaining}.
     * Names are lower case. Empty before the first call.
     */
    public Map<String, List<String>> lastResponseHeaders() {
        return core.lastHeaders.get();
    }

    /** True when the last call on this thread was answered as an idempotent replay ({@code Idempotent-Replay: true}). */
    public boolean lastWasIdempotentReplay() {
        List<String> v = lastResponseHeaders().get("idempotent-replay");
        return v != null && v.stream().anyMatch(x -> "true".equalsIgnoreCase(x.trim()));
    }

    /** The default account id ({@code ?id=}), or {@code null} when none was set. */
    public String accountId() {
        return accountId;
    }

    /** REST base URL in use. */
    public String baseUrl() {
        return core.baseUrl;
    }

    // ------------------------------------------------------------------ generic

    /**
     * GET any classic endpoint (see https://www.metatraderapi.net/openapi.json) and return the parsed
     * JSON. {@code ?id=} is added unless {@code params} already contains {@code id} or
     * {@code accountId}. Values may be strings, numbers, booleans, {@code java.time} values or
     * {@link java.util.Date} (sent as ISO-8601 UTC) or collections (comma-joined). An
     * {@code operation} name is normalised ({@code "buy"} becomes {@code "Buy"}).
     *
     * <p>Retries: documented read endpoints use the read policy; every other path (trades and any
     * path this SDK does not know) uses the trade policy, i.e. it is retried only when the error
     * proves the request was never sent. Use {@link #call(String, Map, boolean)} to mark a call
     * idempotent.
     */
    public JsonNode call(String path, Map<String, ?> params) {
        return call(path, Params.of(params));
    }

    /**
     * As {@link #call(String, Map)}; with {@code idempotent == true} the call uses the read retry
     * policy even if the path is not a documented read. Only do that for calls that change nothing.
     */
    public JsonNode call(String path, Map<String, ?> params, boolean idempotent) {
        return call(path, Params.of(params), idempotent);
    }

    /** GET a classic endpoint with no parameters besides {@code ?id=}. */
    public JsonNode call(String path) {
        return call(path, Params.of());
    }

    /** As {@link #call(String, Map)}, with a {@link Params} builder. */
    public JsonNode call(String path, Params params) {
        return call(path, params, false);
    }

    /** As {@link #call(String, Map, boolean)}, with a {@link Params} builder. */
    public JsonNode call(String path, Params params, boolean idempotent) {
        if (path == null || !PATH.matcher(path).matches() || java.util.Arrays.stream(path.split("/")).anyMatch(seg -> seg.equals(".") || seg.equals(".."))) {
            throw new IllegalArgumentException("path must look like \"/AccountSummary\": a leading \"/\", "
                    + "letters, digits, \"_\", \".\", \"-\" and \"/\" only; pass query values in params, not in the path");
        }
        Params p = params == null ? Params.of() : params;
        if (!p.has("id") && !p.has("accountId") && !NO_ID_PATHS.contains(path)) {
            Params withId = Params.of().put("id", requireAccount());
            p.asMap().forEach(withId::put);
            p = withId;
        }
        String op = p.asMap().get("operation");
        Operation parsed = Operation.tryParse(op);
        if (parsed != null) {
            p.put("operation", parsed.apiName());
        }
        return get(path, p, kindOf(path, idempotent));
    }

    static boolean isWritePath(String path) {
        return WRITE_PATHS.stream().anyMatch(path::equalsIgnoreCase) || (!READ_PATHS.contains(path) && hasWritePrefix(path));
    }

    /** Write prefixes match case-insensitively ("/ordersend" is still a trade path). */
    static boolean hasWritePrefix(String path) {
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        return WRITE_PREFIXES.stream().anyMatch(p -> lower.startsWith(p.toLowerCase(java.util.Locale.ROOT)));
    }

    /** The retry policy {@link #call} uses: the same rule as the Python and Node SDKs. */
    static HttpCore.Kind kindOf(String path, boolean idempotent) {
        if (WRITE_PATHS.stream().anyMatch(path::equalsIgnoreCase)) {
            return HttpCore.Kind.TRADE;
        }
        if (READ_PATHS.contains(path)) { // exact case: the API's routes are case-sensitive
            return HttpCore.Kind.READ;
        }
        if (idempotent && !hasWritePrefix(path)) {
            return HttpCore.Kind.READ;
        }
        return HttpCore.Kind.TRADE;
    }

    static HttpCore.Kind kindOf(String path) {
        return kindOf(path, false);
    }

    private String requireAccount() {
        if (accountId == null) {
            throw new IllegalStateException("this call needs an account id: set accountId(...) on the builder or use withAccount(id)");
        }
        return accountId;
    }

    private JsonNode get(String path, Params p, HttpCore.Kind kind) {
        return core.send("GET", path, p.asMap(), null, Map.of("x-api-key", apiKey), kind);
    }

    private JsonNode read(String path, Params extra) {
        Params p = Params.of().put("id", requireAccount());
        extra.asMap().forEach(p::put);
        return get(path, p, HttpCore.Kind.READ);
    }

    private JsonNode read(String path) {
        return read(path, Params.of());
    }

    private JsonNode trade(String path, Params extra) {
        Params p = Params.of().put("id", requireAccount());
        extra.asMap().forEach(p::put);
        return get(path, p, HttpCore.Kind.TRADE);
    }

    // ------------------------------------------------------------------ account

    /** {@code /AccountSummary}. */
    public AccountSummary accountSummary() {
        return AccountSummary.from(obj(read("/AccountSummary"), "/AccountSummary"));
    }

    /** {@code /AccountDetails}. */
    public AccountDetails accountDetails() {
        return AccountDetails.from(obj(read("/AccountDetails"), "/AccountDetails"));
    }

    /** {@code /IsInvestor}: true when connected with the investor (read-only) password. */
    public boolean isInvestor() {
        return bool(read("/IsInvestor"), "/IsInvestor");
    }

    /** {@code /CheckConnect}: is the account connected to its broker right now. */
    public boolean checkConnect() {
        return bool(read("/CheckConnect"), "/CheckConnect");
    }

    /** {@code /Ping}: returns {@code "pong"} when key, account and connection all work. */
    public String ping() {
        JsonNode n = read("/Ping");
        if (!n.isTextual() || n.asText().isEmpty()) {
            throw new UnexpectedResponseException("/Ping", "a string", text(n));
        }
        return n.asText();
    }

    // ------------------------------------------------------------------ symbols and quotes

    /** {@code /SymbolList}: the account's symbol names, exactly as the broker spells them. */
    public List<String> symbolList() {
        JsonNode n = arr(read("/SymbolList"), "/SymbolList");
        List<String> out = new ArrayList<>();
        for (JsonNode e : n) {
            if (!e.isTextual()) {
                throw new UnexpectedResponseException("/SymbolList", "an array of strings", text(n));
            }
            out.add(e.asText());
        }
        return Collections.unmodifiableList(out);
    }

    /** {@code /SymbolParams?symbol=}. */
    public SymbolParams symbolParams(String symbol) {
        return SymbolParams.from(obj(read("/SymbolParams", Params.of().put("symbol", requireText(symbol, "symbol"))),
                "/SymbolParams"));
    }

    /** {@code /GetQuote?symbol=} (answers are cached 250 ms server-side; see {@link #getQuote(String, boolean)}). */
    public Quote getQuote(String symbol) {
        return getQuote(symbol, true);
    }

    /** {@code /GetQuote?symbol=}; {@code cached == false} adds {@code cached=0} to bypass the 250 ms cache. */
    public Quote getQuote(String symbol, boolean cached) {
        Params p = Params.of().put("symbol", requireText(symbol, "symbol"));
        if (!cached) {
            p.put("cached", 0);
        }
        return Quote.from(obj(read("/GetQuote", p), "/GetQuote"));
    }

    /** {@code /GetQuoteMany?symbols=A,B}. */
    public List<Quote> getQuoteMany(List<String> symbols) {
        if (symbols == null || symbols.isEmpty()) {
            throw new IllegalArgumentException("symbols must not be empty");
        }
        for (String sym : symbols) {
            requireText(sym, "every symbol");
        }
        return list(arr(read("/GetQuoteMany", Params.of().put("symbols", symbols)), "/GetQuoteMany"), Quote::from);
    }

    /**
     * {@code /IsTradeSession?symbol=}: true when a price arrived in the last 2 minutes and the symbol
     * is tradable. An estimate, not the broker's session calendar.
     */
    public boolean isTradeSession(String symbol) {
        return bool(read("/IsTradeSession", Params.of().put("symbol", requireText(symbol, "symbol"))),
                "/IsTradeSession");
    }

    /** {@code /ServerTimezone}: the broker server's offset from UTC in minutes (e.g. 180 = UTC+3). */
    public int serverTimezone() {
        JsonNode n = read("/ServerTimezone");
        if (!n.isIntegralNumber() || !n.canConvertToInt()) {
            throw new UnexpectedResponseException("/ServerTimezone", "an integer", text(n));
        }
        return n.intValue();
    }

    /** {@code /RequiredMargin}: margin the order needs. {@code price} may be {@code null} (current price). */
    public double requiredMargin(String symbol, double lots, Operation operation, Double price) {
        Params p = Params.of()
                .put("symbol", requireText(symbol, "symbol"))
                .put("lots", lots)
                .put("operation", Objects.requireNonNull(operation, "operation").apiName())
                .put("price", price);
        JsonNode n = read("/RequiredMargin", p);
        if (!n.isNumber()) {
            throw new UnexpectedResponseException("/RequiredMargin", "a number", text(n));
        }
        return n.doubleValue();
    }

    /** As {@link #requiredMargin(String, double, Operation, Double)} with an operation name in any case. */
    public double requiredMargin(String symbol, double lots, String operation, Double price) {
        return requiredMargin(symbol, lots, Operation.of(operation), price);
    }

    // ------------------------------------------------------------------ price history

    /** {@code /PriceHistory}: bars between {@code from} and {@code to} (dates: see {@link Dates#format}). */
    public List<Bar> priceHistory(String symbol, Object from, Object to, String timeFrame) {
        Params p = Params.of()
                .put("symbol", requireText(symbol, "symbol"))
                .date("from", Objects.requireNonNull(from, "from"))
                .date("to", Objects.requireNonNull(to, "to"))
                .put("timeFrame", requireText(timeFrame, "timeFrame"));
        return list(arr(read("/PriceHistory", p), "/PriceHistory"), Bar::from);
    }

    /** {@code /PriceHistoryEx}: {@code numBars} bars from {@code from}. */
    public List<Bar> priceHistoryEx(String symbol, Object from, int numBars, String timeFrame) {
        Params p = Params.of()
                .put("symbol", requireText(symbol, "symbol"))
                .date("from", Objects.requireNonNull(from, "from"))
                .put("numBars", positive(numBars, "numBars"))
                .put("timeFrame", requireText(timeFrame, "timeFrame"));
        return list(arr(read("/PriceHistoryEx", p), "/PriceHistoryEx"), Bar::from);
    }

    // ------------------------------------------------------------------ positions and history

    /** {@code /OpenedOrders}: open positions and pending orders. */
    public List<Order> openedOrders() {
        return list(arr(read("/OpenedOrders"), "/OpenedOrders"), Order::from);
    }

    /** {@code /OpenedOrder?ticket=}. */
    public Order openedOrder(long ticket) {
        return Order.from(obj(read("/OpenedOrder", Params.of().put("ticket", ticket(ticket, "ticket"))), "/OpenedOrder"));
    }

    /** {@code /OrderHistory} for the whole history. */
    public OrderHistory orderHistory() {
        return orderHistory(null, null);
    }

    /** {@code /OrderHistory?from=&to=}: closed trades. Either bound may be {@code null}. */
    public OrderHistory orderHistory(Object from, Object to) {
        return OrderHistory.from(history(read("/OrderHistory", Params.of().date("from", from).date("to", to)), "/OrderHistory"));
    }

    /** {@code /OrderHistoryPagination}. Any argument may be {@code null} (API defaults: 100 per page, page 1). */
    public OrderHistory orderHistoryPagination(Object from, Object to, Integer ordersPerPage, Integer pageNumber) {
        Params p = Params.of().date("from", from).date("to", to)
                .put("ordersPerPage", ordersPerPage == null ? null : positive(ordersPerPage, "ordersPerPage"))
                .put("pageNumber", pageNumber == null ? null : positive(pageNumber, "pageNumber"));
        return OrderHistory.from(history(read("/OrderHistoryPagination", p), "/OrderHistoryPagination"));
    }

    /** {@code /HistoryPositions}: closed positions, as order objects. */
    public List<Order> historyPositions() {
        return list(arr(read("/HistoryPositions"), "/HistoryPositions"), Order::from);
    }

    /** {@code /HistoryDealsByPositionId?ticket=}: all deals of one position (raw JSON). */
    public JsonNode historyDealsByPositionId(long positionTicket) {
        return read("/HistoryDealsByPositionId", Params.of().put("ticket", ticket(positionTicket, "ticket")));
    }

    /** {@code /BalanceHistory}: deposits, withdrawals and other balance operations (raw JSON). */
    public JsonNode balanceHistory(Object from, Object to) {
        return read("/BalanceHistory", Params.of().date("from", from).date("to", to));
    }

    // ------------------------------------------------------------------ trading

    /** {@code /OrderSend} with a generated {@code clientOrderId}. */
    public Order orderSend(String symbol, Operation operation, double volume) {
        return orderSend(symbol, operation, volume, OrderSendOptions.none());
    }

    /** As {@link #orderSend(String, Operation, double, OrderSendOptions)} with an operation name in any case. */
    public Order orderSend(String symbol, String operation, double volume, OrderSendOptions options) {
        return orderSend(symbol, Operation.of(operation), volume, options);
    }

    /**
     * {@code /OrderSend}. {@code volume} is in lots. Always sends a {@code clientOrderId} (generated
     * when the options carry none), so an accidental resend never opens a second order.
     *
     * <p>Returns the order object. <b>Check {@link Order#isFilled()}</b>: a broker refusal is HTTP
     * 200 with {@code state != 10009}. With {@code raiseOnReject(true)} a refusal throws
     * {@link OrderRejectedException} instead. The answer is the broker's acknowledgement:
     * {@code comment} is the broker's result text and SL, TP and magic number are not echoed (they
     * read 0); read {@link #openedOrders()} for the position as stored.
     *
     * <p>Retried automatically only when the error proves the request was never sent
     * ({@link Errors#NOT_SENT}). Never after {@link RequestTimeoutException} (503 TIMEOUT, 503
     * {@link Errors#CONNECTION_NOT_READY}, CDN 520-524) or a 500: check {@link #openedOrders()} first.
     */
    public Order orderSend(String symbol, Operation operation, double volume, OrderSendOptions options) {
        OrderSendOptions o = options == null ? OrderSendOptions.none() : options;
        String cid = o.clientOrderId() != null ? o.clientOrderId() : ClientOrderIds.generate();
        Params p = Params.of()
                .put("symbol", requireText(symbol, "symbol"))
                .put("operation", Objects.requireNonNull(operation, "operation").apiName())
                .put("volume", volume)
                .put("price", o.price())
                .put("stoploss", o.stoploss())
                .put("takeprofit", o.takeprofit())
                .put("slippage", o.slippage())
                .put("stopLimitPrice", o.stopLimitPrice())
                .date("expiration", o.expiration())
                .put("expertId", o.expertId())
                .put("comment", o.comment())
                .put("clientOrderId", cid);
        return checked(Order.from(obj(trade("/OrderSend", p), "/OrderSend")), o.raiseOnReject());
    }

    /** {@code /OrderModify}. Omitted values are kept. Not de-duplicated: check before resending. */
    public Order orderModify(long ticket, ModifyOptions options) {
        ModifyOptions o = Objects.requireNonNull(options, "options");
        Params p = Params.of()
                .put("ticket", ticket(ticket, "ticket"))
                .put("stoploss", o.stoploss())
                .put("takeprofit", o.takeprofit())
                .put("price", o.price())
                .date("expiration", o.expiration())
                .put("stoplimit", o.stoplimit());
        return checked(Order.from(obj(trade("/OrderModify", p), "/OrderModify")), o.raiseOnReject());
    }

    /** {@code /OrderClose}: full close. */
    public Order orderClose(long ticket) {
        return orderClose(ticket, CloseOptions.builder().build());
    }

    /** {@code /OrderClose}. On MT5 a pending order's ticket deletes it. Not de-duplicated. */
    public Order orderClose(long ticket, CloseOptions options) {
        CloseOptions o = options == null ? CloseOptions.builder().build() : options;
        Params p = Params.of()
                .put("ticket", ticket(ticket, "ticket"))
                .put("lots", o.lots())
                .put("price", o.price())
                .put("slippage", o.slippage())
                .put("comment", o.comment());
        return checked(Order.from(obj(trade("/OrderClose", p), "/OrderClose")), o.raiseOnReject());
    }

    /** {@code /OrderDelete}: deletes a pending order. */
    public Order orderDelete(long ticket) {
        return orderDelete(ticket, false);
    }

    /** {@code /OrderDelete}; with {@code raiseOnReject} a refusal throws {@link OrderRejectedException}. */
    public Order orderDelete(long ticket, boolean raiseOnReject) {
        return checked(Order.from(obj(trade("/OrderDelete", Params.of().put("ticket", ticket(ticket, "ticket"))), "/OrderDelete")),
                raiseOnReject);
    }

    /** {@code /OrderCloseBy}: closes a position by an opposite position of the same symbol (hedging). */
    public Order orderCloseBy(long ticket, long opposite) {
        return orderCloseBy(ticket, opposite, false);
    }

    /** {@code /OrderCloseBy}; with {@code raiseOnReject} a refusal throws {@link OrderRejectedException}. */
    public Order orderCloseBy(long ticket, long opposite, boolean raiseOnReject) {
        Params p = Params.of().put("ticket", ticket(ticket, "ticket")).put("opposite", ticket(opposite, "opposite"));
        return checked(Order.from(obj(trade("/OrderCloseBy", p), "/OrderCloseBy")), raiseOnReject);
    }

    /** True only when the order's {@code state} is 10009. */
    public static boolean isFilled(Order order) {
        return order != null && order.isFilled();
    }

    private static Order checked(Order order, boolean raise) {
        if (raise && !order.isFilled()) {
            throw new OrderRejectedException(order.state(), order);
        }
        return order;
    }

    // ------------------------------------------------------------------ connection state, news

    /** {@code /ConnectState} without {@code id}: the state of every account of the customer. */
    public List<ConnectState> connectState() {
        JsonNode n = get("/ConnectState", Params.of(), HttpCore.Kind.READ);
        JsonNode a = n.isArray() ? n : n.get("connections");
        return list(arr(a == null ? n : a, "/ConnectState"), ConnectState::from);
    }

    /** {@code /ConnectState?id=}: the state of one account (use {@link #accountId()} for this client's). */
    public ConnectState connectState(String id) {
        Params p = Params.of().put("id", requireText(id, "id"));
        return ConnectState.from(obj(get("/ConnectState", p, HttpCore.Kind.READ), "/ConnectState"));
    }

    /** {@code GET /news} (no account id): this week's economic calendar. Filters may be {@code null}. */
    public News news(String country, String impact) {
        JsonNode n = get("/news", Params.of().put("country", country).put("impact", impact), HttpCore.Kind.READ);
        if (!n.isArray() && !(n.isObject() && n.has("events") && n.get("events").isArray())) {
            throw new UnexpectedResponseException("/news", "an object with an events array", text(n));
        }
        return News.from(n);
    }

    /** {@code GET /news} without filters. */
    public News news() {
        return news(null, null);
    }

    // ------------------------------------------------------------------ stream

    /** Opens the account's WebSocket stream with default options. Call {@link MarketStream#close()} when done. */
    public MarketStream stream(StreamListener listener) {
        return stream(listener, StreamOptions.defaults());
    }

    /** Opens the account's WebSocket stream ({@code /v1/stream?id=}) with the {@code x-api-key} header. */
    public MarketStream stream(StreamListener listener, StreamOptions options) {
        MarketStream s = new MarketStream(core.http, streamUrl(core.baseUrl), apiKey, requireAccount(), listener, options);
        s.start();
        return s;
    }

    /** Never contains the API key. */
    @Override
    public String toString() {
        return "MetaTraderApi{baseUrl=" + core.baseUrl + ", accountId=" + accountId + ", apiKey=***}";
    }

    /**
     * Opens the stream and blocks until the socket is open. The first connection is retried with
     * backoff for up to {@link StreamOptions#firstConnectTimeout()} (default 60 s).
     *
     * @throws net.metatraderapi.stream.StreamRejectedException on a 1008 close or an HTTP 4xx handshake
     * @throws net.metatraderapi.stream.StreamConnectException  when it could not connect in time
     */
    public MarketStream openStream(StreamListener listener, StreamOptions options) {
        MarketStream s = stream(listener, options);
        try {
            s.openFuture().join();
            return s;
        } catch (java.util.concurrent.CompletionException e) {
            s.close();
            if (e.getCause() instanceof MetaTraderApiException) {
                throw (MetaTraderApiException) e.getCause();
            }
            throw new MetaTraderApiException("stream failed to open", e.getCause());
        }
    }

    static String streamUrl(String baseUrl) {
        if (baseUrl.startsWith("https://")) {
            return "wss://" + baseUrl.substring("https://".length()) + "/v1/stream";
        }
        return "ws://" + baseUrl.substring("http://".length()) + "/v1/stream";
    }

    // ------------------------------------------------------------------ helpers

    private static <T> List<T> list(JsonNode n, Function<JsonNode, T> f) {
        List<T> out = new ArrayList<>();
        if (n != null && n.isArray()) {
            n.forEach(e -> out.add(f.apply(e)));
        }
        return Collections.unmodifiableList(out);
    }

    private static boolean bool(JsonNode n, String path) {
        if (!n.isBoolean()) {
            throw new UnexpectedResponseException(path, "true or false", text(n));
        }
        return n.booleanValue();
    }

    static String text(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return "";
        }
        return n.isTextual() ? n.asText() : n.toString();
    }

    static JsonNode obj(JsonNode n, String path) {
        if (n == null || !n.isObject()) {
            throw new UnexpectedResponseException(path, "a JSON object", text(n));
        }
        return n;
    }

    static JsonNode arr(JsonNode n, String path) {
        if (n == null || !n.isArray()) {
            throw new UnexpectedResponseException(path, "a JSON array", text(n));
        }
        return n;
    }

    private static JsonNode history(JsonNode n, String path) {
        if (n.isArray() || (n.isObject() && n.has("orders") && n.get("orders").isArray())) {
            return n;
        }
        throw new UnexpectedResponseException(path, "an object with an orders array", text(n));
    }

    static long ticket(long t, String name) {
        if (t < 0) {
            throw new IllegalArgumentException(name + " must be a non-negative integer");
        }
        return t;
    }

    static int positive(int n, String name) {
        if (n < 1) {
            throw new IllegalArgumentException(name + " must be an integer >= 1");
        }
        return n;
    }

    static String requireText(String v, String name) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return v;
    }

    /** Builder for {@link MetaTraderApi}. */
    public static final class Builder {
        private String apiKey;
        private String accountId;
        private String baseUrl = DEFAULT_BASE_URL;
        private Duration timeout = HttpCore.DEFAULT_TIMEOUT;
        private int maxRetries = 3;
        private HttpClient httpClient;
        private Sleeper sleeper;

        private Builder() {
        }

        /** The account's API key ({@code mt5api_...}), sent as {@code x-api-key}. Required. */
        public Builder apiKey(String v) { this.apiKey = v; return this; }

        /**
         * The default account id (UUID), sent as {@code ?id=}. Needed by every account call; not needed
         * for {@code news()}, {@code connectState()} (all accounts) and {@code call()} on paths without an id.
         */
        public Builder accountId(String v) { this.accountId = v; return this; }

        /** REST base URL. Default {@code https://api.metatraderapi.net}. */
        public Builder baseUrl(String v) { this.baseUrl = v; return this; }

        /** Per-request HTTP timeout. Default 75 s (a read that times out is retried once by the API, ~65 s). */
        public Builder timeout(Duration v) { this.timeout = v; return this; }

        /** Automatic retries of retryable errors. Default 3; 0 disables retries. */
        public Builder maxRetries(int v) { this.maxRetries = v; return this; }

        /** Use your own {@link HttpClient} (proxy, executor, TLS settings). */
        public Builder httpClient(HttpClient v) { this.httpClient = v; return this; }

        Builder sleeper(Sleeper v) { this.sleeper = v; return this; }

        public MetaTraderApi build() {
            Keys.require(apiKey, "apiKey");
            if (accountId != null) {
                requireText(accountId, "accountId");
            }
            return new MetaTraderApi(new HttpCore(baseUrl, httpClient, timeout, maxRetries, sleeper), apiKey, accountId);
        }
    }
}
