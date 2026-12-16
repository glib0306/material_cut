package com.smartcut.license;

import java.io.ByteArrayOutputStream;

/** Small Base64/Base64url decoder (android.util.Base64 is unavailable in JVM tests; java.util.Base64 needs API 26). */
public final class Base64Url {
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    private Base64Url() {}

    /** Decodes standard or url-safe Base64, with or without padding. Throws IllegalArgumentException on bad input. */
    public static byte[] decode(String s) {
        String t = s.trim().replace('-', '+').replace('_', '/');
        while (t.endsWith("=")) t = t.substring(0, t.length() - 1);
        if (t.length() % 4 == 1) throw new IllegalArgumentException("bad base64 length");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buf = 0, bits = 0;
        for (int i = 0; i < t.length(); i++) {
            int v = ALPHABET.indexOf(t.charAt(i));
            if (v < 0) throw new IllegalArgumentException("bad base64 character");
            buf = (buf << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buf >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    public static String encode(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (; i + 2 < data.length; i += 3) {
            int n = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8) | (data[i + 2] & 0xff);
            sb.append(ALPHABET.charAt((n >> 18) & 63)).append(ALPHABET.charAt((n >> 12) & 63))
                    .append(ALPHABET.charAt((n >> 6) & 63)).append(ALPHABET.charAt(n & 63));
        }
        int rest = data.length - i;
        if (rest == 1) {
            int n = (data[i] & 0xff) << 16;
            sb.append(ALPHABET.charAt((n >> 18) & 63)).append(ALPHABET.charAt((n >> 12) & 63)).append("==");
        } else if (rest == 2) {
            int n = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8);
            sb.append(ALPHABET.charAt((n >> 18) & 63)).append(ALPHABET.charAt((n >> 12) & 63)).append(ALPHABET.charAt((n >> 6) & 63)).append('=');
        }
        return sb.toString();
    }
}
