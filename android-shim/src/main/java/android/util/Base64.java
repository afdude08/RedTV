package android.util;

import java.nio.charset.StandardCharsets;

public final class Base64 {
    public static final int DEFAULT = 0, NO_PADDING = 1, NO_WRAP = 2, CRLF = 4, URL_SAFE = 8, NO_CLOSE = 16;

    private Base64() { }

    public static byte[] decode(String str, int flags) { return decode(str.getBytes(StandardCharsets.US_ASCII), flags); }

    public static byte[] decode(byte[] input, int flags) { return decode(input, 0, input.length, flags); }

    public static byte[] decode(byte[] input, int offset, int len, int flags) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = offset; i < offset + len; i++) {
            char c = (char) input[i];
            if (c == '\n' || c == '\r' || c == ' ' || c == '\t' || c == '=') continue;
            // Android's decoder accepts both alphabets
            if (c == '-') c = '+';
            else if (c == '_') c = '/';
            sb.append(c);
        }
        try {
            return java.util.Base64.getDecoder().decode(sb.toString());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("bad base-64", e);
        }
    }

    public static byte[] encode(byte[] input, int flags) {
        return encodeToString(input, flags).getBytes(StandardCharsets.US_ASCII);
    }

    public static byte[] encode(byte[] input, int offset, int len, int flags) {
        byte[] part = new byte[len];
        System.arraycopy(input, offset, part, 0, len);
        return encode(part, flags);
    }

    public static String encodeToString(byte[] input, int offset, int len, int flags) {
        byte[] part = new byte[len];
        System.arraycopy(input, offset, part, 0, len);
        return encodeToString(part, flags);
    }

    public static String encodeToString(byte[] input, int flags) {
        java.util.Base64.Encoder enc = (flags & URL_SAFE) != 0 ? java.util.Base64.getUrlEncoder() : java.util.Base64.getEncoder();
        if ((flags & NO_PADDING) != 0) enc = enc.withoutPadding();
        String s = enc.encodeToString(input);
        if ((flags & NO_WRAP) == 0) {
            // Android wraps at 76 chars and ends with a newline
            String nl = (flags & CRLF) != 0 ? "\r\n" : "\n";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < s.length(); i += 76) sb.append(s, i, Math.min(s.length(), i + 76)).append(nl);
            s = sb.toString();
        }
        return s;
    }
}
