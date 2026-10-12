package net.metatraderapi;

import net.metatraderapi.model.Json;

/** Local checks of key format. Never echoes a key. */
final class Keys {

    private Keys() {
    }

    /**
     * A key must be 1-512 visible ASCII characters (no spaces, tabs or line breaks).
     *
     * @throws KeyFormatException with a masked key
     */
    static String require(String key, String what) {
        if (key == null || key.isEmpty()) {
            throw new KeyFormatException(what + " is required");
        }
        boolean ok = key.length() <= 512;
        for (int i = 0; ok && i < key.length(); i++) {
            char c = key.charAt(i);
            ok = c > 0x20 && c < 0x7f;
        }
        if (!ok) {
            throw new KeyFormatException(what + " " + Json.mask(key)
                    + " is malformed: it must be visible ASCII without spaces or line breaks "
                    + "(trim a key read from a file or an environment variable)");
        }
        return key;
    }
}
