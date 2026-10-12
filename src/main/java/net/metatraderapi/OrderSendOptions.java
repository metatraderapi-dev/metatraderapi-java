package net.metatraderapi;

/**
 * Optional parameters of {@code orderSend}. Immutable; build with {@link #builder()}.
 *
 * <p>{@code stoploss} / {@code takeprofit} / {@code price} are absolute prices; {@code slippage} is
 * in points (API default 10). {@code expiration} applies to pending orders only, accepts the
 * types of {@link Dates#format(Object)} and is read in broker server time. Without a {@code clientOrderId} the SDK generates one.
 */
public final class OrderSendOptions {
    private final Double price;
    private final Double stoploss;
    private final Double takeprofit;
    private final Integer slippage;
    private final Double stopLimitPrice;
    private final Object expiration;
    private final Long expertId;
    private final String comment;
    private final String clientOrderId;
    private final boolean raiseOnReject;

    private OrderSendOptions(Builder b) {
        this.price = b.price;
        this.stoploss = b.stoploss;
        this.takeprofit = b.takeprofit;
        this.slippage = b.slippage;
        this.stopLimitPrice = b.stopLimitPrice;
        this.expiration = b.expiration;
        this.expertId = b.expertId;
        this.comment = b.comment;
        this.clientOrderId = b.clientOrderId;
        this.raiseOnReject = b.raiseOnReject;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static OrderSendOptions none() {
        return new Builder().build();
    }

    public Double price() { return price; }
    public Double stoploss() { return stoploss; }
    public Double takeprofit() { return takeprofit; }
    public Integer slippage() { return slippage; }
    public Double stopLimitPrice() { return stopLimitPrice; }
    public Object expiration() { return expiration; }
    public Long expertId() { return expertId; }
    public String comment() { return comment; }
    public String clientOrderId() { return clientOrderId; }
    public boolean raiseOnReject() { return raiseOnReject; }

    public static final class Builder {
        private Double price;
        private Double stoploss;
        private Double takeprofit;
        private Integer slippage;
        private Double stopLimitPrice;
        private Object expiration;
        private Long expertId;
        private String comment;
        private String clientOrderId;
        private boolean raiseOnReject;

        private Builder() {
        }

        /** Price of a pending order. Market orders always use the current ask (buy) or bid (sell). */
        public Builder price(double v) { this.price = v; return this; }
        public Builder stoploss(double v) { this.stoploss = v; return this; }
        public Builder takeprofit(double v) { this.takeprofit = v; return this; }
        /** Maximum deviation in points. */
        public Builder slippage(int v) { this.slippage = v; return this; }
        /** Stop-limit orders (MT5): the limit price placed when the stop price is reached. */
        public Builder stopLimitPrice(double v) { this.stopLimitPrice = v; return this; }
        /**
         * Pending orders only. Without it a pending order is good until cancelled. MetaTrader reads it
         * in the broker server's time: add the {@code serverTimezone()} offset (minutes) to the UTC
         * time you want.
         */
        public Builder expiration(Object v) { this.expiration = v; return this; }
        /** Magic number, to recognise your own orders later. */
        public Builder expertId(long v) { this.expertId = v; return this; }
        public Builder comment(String v) { this.comment = v; return this; }
        /** 1-64 characters of {@code A-Z a-z 0-9 _ . : -}; validated locally. */
        public Builder clientOrderId(String v) { this.clientOrderId = ClientOrderIds.requireValid(v); return this; }
        /** When true, a refusal ({@code state != 10009}) throws {@link OrderRejectedException}. Default false. */
        public Builder raiseOnReject(boolean v) { this.raiseOnReject = v; return this; }

        public OrderSendOptions build() {
            return new OrderSendOptions(this);
        }
    }
}
