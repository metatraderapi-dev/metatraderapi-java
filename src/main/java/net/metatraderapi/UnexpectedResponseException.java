package net.metatraderapi;

/**
 * A 2xx answer whose shape does not match the endpoint (for example HTML, an empty body, or a
 * string where an object was expected). {@link #rawBody()} holds the first 300 characters.
 */
public class UnexpectedResponseException extends MetaTraderApiException {
    private static final long serialVersionUID = 1L;
    private final String requestPath;
    private final String rawBody;

    public UnexpectedResponseException(String requestPath, String expected, String rawBody) {
        super("unexpected answer from " + requestPath + ": expected " + expected + ", got "
                + (rawBody == null || rawBody.isEmpty() ? "an empty body" : abbreviate(rawBody)));
        this.requestPath = requestPath;
        this.rawBody = rawBody == null ? null : abbreviate(rawBody);
    }

    private static String abbreviate(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    public String requestPath() {
        return requestPath;
    }

    public String rawBody() {
        return rawBody;
    }
}
