package net.metatraderapi;

import net.metatraderapi.model.Order;

/**
 * The broker refused a trade request (HTTP 200 with {@code state != 10009}). Thrown only when the
 * call was made with {@code raiseOnReject(true)}; otherwise check {@link Order#isFilled()}.
 */
public class OrderRejectedException extends MetaTraderApiException {
    private static final long serialVersionUID = 1L;
    private final Integer retcode;
    private final transient Order order;

    public OrderRejectedException(Integer retcode, Order order) {
        super(retcode == null ? "order not confirmed: no state in response"
                : "broker refused the order: state " + retcode + ", " + Retcodes.describe(retcode));
        this.retcode = retcode;
        this.order = order;
    }

    /** The broker's result code ({@code state}), or {@code null} when the answer had no integer state. */
    public Integer retcode() {
        return retcode;
    }

    /** The full order object the API returned. */
    public Order order() {
        return order;
    }
}
