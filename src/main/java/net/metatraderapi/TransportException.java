package net.metatraderapi;

/**
 * The HTTP request failed before a response arrived (DNS, TLS, connection reset, client timeout).
 *
 * <p>For a trade call this does NOT prove the request was not executed: check
 * {@code openedOrders()} before sending again. The SDK never retries these automatically.
 */
public class TransportException extends MetaTraderApiException {
    private static final long serialVersionUID = 1L;
    private final String requestPath;

    public TransportException(String requestPath, Throwable cause) {
        super("request to " + requestPath + " failed: " + cause, cause);
        this.requestPath = requestPath;
    }

    public String requestPath() {
        return requestPath;
    }
}
