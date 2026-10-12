package net.metatraderapi;

/** Optional parameters of {@code orderModify}. Omitted values are kept. Immutable. */
public final class ModifyOptions {
    private final Double stoploss;
    private final Double takeprofit;
    private final Double price;
    private final Object expiration;
    private final Double stoplimit;
    private final boolean raiseOnReject;

    private ModifyOptions(Builder b) {
        this.stoploss = b.stoploss;
        this.takeprofit = b.takeprofit;
        this.price = b.price;
        this.expiration = b.expiration;
        this.stoplimit = b.stoplimit;
        this.raiseOnReject = b.raiseOnReject;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Double stoploss() { return stoploss; }
    public Double takeprofit() { return takeprofit; }
    public Double price() { return price; }
    public Object expiration() { return expiration; }
    public Double stoplimit() { return stoplimit; }
    public boolean raiseOnReject() { return raiseOnReject; }

    public static final class Builder {
        private Double stoploss;
        private Double takeprofit;
        private Double price;
        private Object expiration;
        private Double stoplimit;
        private boolean raiseOnReject;

        private Builder() {
        }

        public Builder stoploss(double v) { this.stoploss = v; return this; }
        public Builder takeprofit(double v) { this.takeprofit = v; return this; }
        /** New price of a pending order. */
        public Builder price(double v) { this.price = v; return this; }
        /** New expiration of a pending order, read in broker server time (add {@code serverTimezone()}). */
        public Builder expiration(Object v) { this.expiration = v; return this; }
        /** New limit price of a stop-limit order (MT5). */
        public Builder stoplimit(double v) { this.stoplimit = v; return this; }
        public Builder raiseOnReject(boolean v) { this.raiseOnReject = v; return this; }

        public ModifyOptions build() {
            return new ModifyOptions(this);
        }
    }
}
