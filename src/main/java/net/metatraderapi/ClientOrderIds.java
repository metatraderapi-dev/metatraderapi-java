package net.metatraderapi;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/** Generates and validates {@code clientOrderId} values (1-64 characters of {@code A-Z a-z 0-9 _ . : -}). */
public final class ClientOrderIds {

    /** The format the API accepts. */
    public static final Pattern PATTERN = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private ClientOrderIds() {
    }

    /** A new random id: {@code mtapi-} followed by 24 hex characters (96 random bits). */
    public static String generate() {
        byte[] b = new byte[12];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder("mtapi-");
        for (byte x : b) {
            sb.append(HEX[(x >> 4) & 0xF]).append(HEX[x & 0xF]);
        }
        return sb.toString();
    }

    public static boolean isValid(String id) {
        return id != null && PATTERN.matcher(id).matches();
    }

    /** @throws IllegalArgumentException when the id does not match {@link #PATTERN} */
    public static String requireValid(String id) {
        if (!isValid(id)) {
            throw new IllegalArgumentException(
                    "clientOrderId must be 1-64 characters of A-Z a-z 0-9 _ . : - (got " + id + ")");
        }
        return id;
    }
}
