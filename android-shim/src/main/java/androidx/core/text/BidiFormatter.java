package androidx.core.text;

/** Wraps right-to-left text in directional marks so mixed RTL/LTR labels read correctly. */
public final class BidiFormatter {
    private static final BidiFormatter INSTANCE = new BidiFormatter();
    private static final char RLE = '\u202B', PDF = '\u202C';

    public static BidiFormatter getInstance() { return INSTANCE; }
    public static BidiFormatter getInstance(boolean rtlContext) { return INSTANCE; }
    public static BidiFormatter getInstance(java.util.Locale locale) { return INSTANCE; }

    public boolean isRtl(CharSequence str) {
        for (int i = 0; i < str.length(); i++) {
            byte d = Character.getDirectionality(str.charAt(i));
            if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true;
            if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false;
        }
        return false;
    }

    public CharSequence unicodeWrap(CharSequence str) { return str == null ? null : (isRtl(str) ? RLE + str.toString() + PDF : str); }
    public String unicodeWrap(String str) { return str == null ? null : (isRtl(str) ? RLE + str + PDF : str); }
}
