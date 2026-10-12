package net.metatraderapi;

/** Order operation. The SDK sends the name ({@code Buy}, {@code SellLimit}, ...). Stop-limit types are MT5 only. */
public enum Operation {
    BUY("Buy"),
    SELL("Sell"),
    BUY_LIMIT("BuyLimit"),
    SELL_LIMIT("SellLimit"),
    BUY_STOP("BuyStop"),
    SELL_STOP("SellStop"),
    BUY_STOP_LIMIT("BuyStopLimit"),
    SELL_STOP_LIMIT("SellStopLimit");

    private final String apiName;

    Operation(String apiName) {
        this.apiName = apiName;
    }

    /** The name sent as {@code operation=}. */
    public String apiName() {
        return apiName;
    }

    /**
     * Parses an operation name in any case; spaces, {@code _} and {@code -} are ignored
     * ({@code "buy"}, {@code " buy "}, {@code "BUY_LIMIT"}, {@code "buy-limit"}, {@code "sell stop"}).
     * The MetaTrader codes {@code "0"}-{@code "7"} are accepted too (Buy=0 ... SellStopLimit=7).
     *
     * @throws IllegalArgumentException for an unknown name
     */
    public static Operation of(String name) {
        Operation o = tryParse(name);
        if (o == null) {
            throw new IllegalArgumentException("invalid operation \"" + name
                    + "\" -- use Buy, Sell, BuyLimit, SellLimit, BuyStop, SellStop, BuyStopLimit or SellStopLimit");
        }
        return o;
    }

    /** As {@link #of(String)}, but returns {@code null} for an unknown name. */
    public static Operation tryParse(String name) {
        if (name == null) {
            return null;
        }
        String t = name.trim();
        if (t.chars().anyMatch(Character::isDigit)) {
            // a code: exactly one digit 0-7, nothing else
            return t.length() == 1 && t.charAt(0) >= '0' && t.charAt(0) <= '7' ? values()[t.charAt(0) - '0'] : null;
        }
        String k = t.replaceAll("[\\s_-]", "");
        for (Operation o : values()) {
            if (o.apiName.equalsIgnoreCase(k)) {
                return o;
            }
        }
        return null;
    }

    /** The operation for a MetaTrader code 0-7. */
    public static Operation fromCode(int code) {
        if (code < 0 || code > 7) {
            throw new IllegalArgumentException("operation code must be 0-7, got " + code);
        }
        return values()[code];
    }

    /** The MetaTrader code (0-7). */
    public int code() {
        return ordinal();
    }

    @Override
    public String toString() {
        return apiName;
    }
}
