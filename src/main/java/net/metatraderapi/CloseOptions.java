package net.metatraderapi;

/**
 * Optional parameters of {@code orderClose}. {@code lots} omitted, 0 or more than open = full
 * close; less = partial close. Immutable.
 */
public final class CloseOptions {
    private final Double lots;
    private final Double price;
    private final Integer slippage;
    private final String comment;
    private final boolean raiseOnReject;

    private CloseOptions(Builder b) {
        this.lots = b.lots;
        this.price = b.price;
        this.slippage = b.slippage;
        this.comment = b.comment;
        this.raiseOnReject = b.raiseOnReject;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Double lots() { return lots; }
    public Double price() { return price; }
    public Integer slippage() { return slippage; }
    public String comment() { return comment; }
    public boolean raiseOnReject() { return raiseOnReject; }

    public static final class Builder {
        private Double lots;
        private Double price;
        private Integer slippage;
        private String comment;
        private boolean raiseOnReject;

        private Builder() {
        }

        public Builder lots(double v) { this.lots = v; return this; }
        public Builder price(double v) { this.price = v; return this; }
        /** In points. */
        public Builder slippage(int v) { this.slippage = v; return this; }
        public Builder comment(String v) { this.comment = v; return this; }
        public Builder raiseOnReject(boolean v) { this.raiseOnReject = v; return this; }

        public CloseOptions build() {
            return new CloseOptions(this);
        }
    }
}
