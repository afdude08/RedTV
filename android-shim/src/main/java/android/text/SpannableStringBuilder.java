package android.text;

/** Plain-text builder (spans/styles are not used by the engine on Windows). */
public class SpannableStringBuilder implements CharSequence, Appendable {
    private final StringBuilder sb;

    public SpannableStringBuilder() { sb = new StringBuilder(); }
    public SpannableStringBuilder(CharSequence text) { sb = new StringBuilder(text); }

    @Override public SpannableStringBuilder append(CharSequence text) { sb.append(text); return this; }
    @Override public SpannableStringBuilder append(CharSequence text, int start, int end) { sb.append(text, start, end); return this; }
    @Override public SpannableStringBuilder append(char c) { sb.append(c); return this; }
    public SpannableStringBuilder append(CharSequence text, Object what, int flags) { sb.append(text); return this; }
    public SpannableStringBuilder insert(int where, CharSequence text) { sb.insert(where, text); return this; }
    public SpannableStringBuilder replace(int start, int end, CharSequence text) { sb.replace(start, end, text.toString()); return this; }
    public SpannableStringBuilder delete(int start, int end) { sb.delete(start, end); return this; }
    public void clear() { sb.setLength(0); }
    public void setSpan(Object what, int start, int end, int flags) { }
    public void removeSpan(Object what) { }

    @Override public int length() { return sb.length(); }
    @Override public char charAt(int index) { return sb.charAt(index); }
    @Override public CharSequence subSequence(int start, int end) { return new SpannableStringBuilder(sb.subSequence(start, end)); }
    @Override public String toString() { return sb.toString(); }
}
