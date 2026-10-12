package net.metatraderapi;

/** Base class of every exception thrown by this SDK. Unchecked. */
public class MetaTraderApiException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public MetaTraderApiException(String message) {
        super(message);
    }

    public MetaTraderApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
