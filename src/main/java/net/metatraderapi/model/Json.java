package net.metatraderapi.model;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;

/** Small null-tolerant helpers for reading JSON. Missing or null fields read as {@code null}. */
public final class Json {

    /** The shared, thread-safe mapper the SDK uses. */
    public static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, false);

    private Json() {
    }

    static JsonNode node(JsonNode n, String field) {
        if (n == null) {
            return MissingNode.getInstance();
        }
        JsonNode v = n.get(field);
        return v == null ? MissingNode.getInstance() : v;
    }

    public static String text(JsonNode n, String field) {
        JsonNode v = node(n, field);
        return v.isMissingNode() || v.isNull() ? null : v.asText();
    }

    public static Double dbl(JsonNode n, String field) {
        JsonNode v = node(n, field);
        if (v.isNumber()) {
            return v.doubleValue();
        }
        if (v.isTextual()) {
            try {
                return Double.parseDouble(v.asText());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** A JSON number with an integral value (10009 or 10009.0) or a string of digits that fits a long; 10009.5 and overflow read as {@code null}. */
    public static Long lng(JsonNode n, String field) {
        return asLong(node(n, field));
    }

    static Long asLong(JsonNode v) {
        if (v.isIntegralNumber()) {
            return v.canConvertToLong() ? v.longValue() : null;
        }
        if (v.isNumber()) { // 10009.0 is 10009; 10009.5 is not an integer
            try {
                return v.decimalValue().stripTrailingZeros().longValueExact();
            } catch (ArithmeticException e) {
                return null;
            }
        }
        if (v.isTextual() && v.asText().matches("-?\\d{1,18}")) {
            return Long.parseLong(v.asText());
        }
        return null;
    }

    /** An integral number (or a string of digits) that fits an int; fractions and overflow read as {@code null}. */
    public static Integer integer(JsonNode n, String field) {
        Long l = lng(n, field);
        return l == null || l > Integer.MAX_VALUE || l < Integer.MIN_VALUE ? null : l.intValue();
    }

    public static Boolean bool(JsonNode n, String field) {
        JsonNode v = node(n, field);
        return asBoolean(v);
    }

    /** Lenient boolean: JSON true/false, or the strings "true"/"false". {@code null} otherwise. */
    public static Boolean asBoolean(JsonNode v) {
        if (v == null) {
            return null;
        }
        if (v.isBoolean()) {
            return v.booleanValue();
        }
        if (v.isTextual()) {
            String s = v.asText().trim();
            if ("true".equalsIgnoreCase(s)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(s)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    /** A secret for logs: its prefix up to and including the first {@code _}, then {@code ***}. */
    public static String mask(String secret) {
        if (secret == null) {
            return null;
        }
        int i = secret.indexOf('_');
        String prefix = i >= 0 && i < 12 ? secret.substring(0, i + 1) : "";
        for (int k = 0; k < prefix.length(); k++) {
            if (prefix.charAt(k) <= 0x20 || prefix.charAt(k) >= 0x7f) {
                prefix = "";
                break;
            }
        }
        return prefix + "***";
    }

    public static JsonNode child(JsonNode n, String field) {
        JsonNode v = node(n, field);
        return v.isMissingNode() || v.isNull() ? null : v;
    }
}
