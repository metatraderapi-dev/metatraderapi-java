package net.metatraderapi;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Broker result codes ({@code state} in an order object).
 *
 * <p>On the classic endpoints {@link #DONE} (10009) is the only success code; any other value is
 * the broker's reason for refusing the request. On MT4 a refusal carries the MT4 error number
 * (for example 130 invalid stops, 134 not enough money, 132 market closed) instead of an MT5 code.
 */
public final class Retcodes {

    private Retcodes() {
    }

    /** Request completed: the order is placed or filled. */
    public static final int DONE = 10009;

    private static final Map<Integer, String> MT5;

    static {
        Map<Integer, String> m = new LinkedHashMap<>();
        m.put(10004, "Requote");
        m.put(10006, "Request rejected");
        m.put(10007, "Request canceled by trader");
        m.put(10008, "Order placed");
        m.put(10009, "Request completed");
        m.put(10010, "Only part of the request was completed");
        m.put(10011, "Request processing error");
        m.put(10012, "Request canceled by timeout");
        m.put(10013, "Invalid request");
        m.put(10014, "Invalid volume in the request");
        m.put(10015, "Invalid price in the request");
        m.put(10016, "Invalid stops in the request");
        m.put(10017, "Trade is disabled");
        m.put(10018, "Market is closed");
        m.put(10019, "There is not enough money to complete the request");
        m.put(10020, "Prices changed");
        m.put(10021, "There are no quotes to process the request");
        m.put(10022, "Invalid order expiration date in the request");
        m.put(10023, "Order state changed");
        m.put(10024, "Too frequent requests");
        m.put(10025, "No changes in request");
        m.put(10026, "Autotrading disabled by server");
        m.put(10027, "Algo trading disabled in the client");
        m.put(10028, "Request locked for processing");
        m.put(10029, "Order or position frozen");
        m.put(10030, "Invalid order filling type");
        m.put(10031, "No connection with the trade server");
        m.put(10032, "Operation is allowed only for live accounts");
        m.put(10033, "The number of pending orders has reached the limit");
        m.put(10034, "The volume of orders and positions for the symbol has reached the limit");
        m.put(10035, "Incorrect or prohibited order type");
        m.put(10036, "Position with the specified POSITION_IDENTIFIER has already been closed");
        m.put(10038, "A close volume exceeds the current position volume");
        m.put(10039, "A close order already exists for a specified position");
        m.put(10040, "The number of open positions has reached the limit");
        m.put(10041, "The pending order activation request is rejected, the order is canceled");
        m.put(10042, "Only long positions are allowed");
        m.put(10043, "Only short positions are allowed");
        m.put(10044, "Only position closing is allowed");
        m.put(10045, "Position closing is allowed only by FIFO rule");
        m.put(10046, "Opposite positions on a single symbol are disabled");
        MT5 = Collections.unmodifiableMap(m);
    }

    /** True only for {@link #DONE}. */
    public static boolean isDone(int state) {
        return state == DONE;
    }

    /** The MT5 meaning of a code, or {@code null} when it is not an MT5 trade result code. */
    public static String meaning(int code) {
        return MT5.get(code);
    }

    /** A human-readable text for logs; never {@code null}. */
    public static String describe(int code) {
        String m = MT5.get(code);
        return m != null ? m : "unknown code " + code + "; on MT4 an MT4 error number";
    }

    /** All known MT5 trade result codes (10004..10046), in order. */
    public static Map<Integer, String> table() {
        return MT5;
    }
}
