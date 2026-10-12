package net.metatraderapi;

/**
 * An API key or management key is missing or malformed (for example it contains whitespace or a
 * line break, as a key read from a file often does). The message shows only a masked key.
 */
public class KeyFormatException extends MetaTraderApiException {
    private static final long serialVersionUID = 1L;

    public KeyFormatException(String message) {
        super(message);
    }
}
