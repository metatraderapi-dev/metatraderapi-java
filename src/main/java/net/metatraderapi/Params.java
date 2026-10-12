package net.metatraderapi;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** An ordered query-parameter map; {@code null} values are skipped. */
public final class Params {
    private final Map<String, String> values = new LinkedHashMap<>();

    public static Params of() {
        return new Params();
    }

    public static Params of(Map<String, ?> map) {
        Params p = new Params();
        if (map != null) {
            map.forEach(p::put);
        }
        return p;
    }

    /**
     * Adds a value. Collections are comma-joined; dates and times are formatted with
     * {@link Dates#format(Object)}; booleans and numbers use their plain text form (decimals: at most
     * 10 places, no exponent).
     *
     * @throws IllegalArgumentException for NaN or an infinite number
     */
    public Params put(String name, Object value) {
        if (value == null) {
            return this;
        }
        if (value instanceof Collection) {
            StringBuilder sb = new StringBuilder();
            for (Object o : (Collection<?>) value) {
                if (o == null) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(o);
            }
            values.put(name, sb.toString());
        } else if (value instanceof java.time.temporal.TemporalAccessor || value instanceof java.util.Date) {
            values.put(name, Dates.format(value));
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException(name + " must be a finite number, got " + d);
            }
            values.put(name, plain(d));
        } else {
            values.put(name, value.toString());
        }
        return this;
    }

    /** Adds a date value formatted with {@link Dates#format(Object)}. */
    public Params date(String name, Object value) {
        return put(name, Dates.format(value));
    }

    public boolean has(String name) {
        return values.containsKey(name);
    }

    public Map<String, String> asMap() {
        return values;
    }

    /** Plain decimal, at most 10 decimals (half-up), trailing zeros trimmed, never "-0" or exponent notation. */
    static String plain(double d) {
        java.math.BigDecimal b = java.math.BigDecimal.valueOf(d)
                .setScale(10, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
        if (b.signum() == 0) {
            return "0";
        }
        String s = b.toPlainString();
        return s;
    }
}
