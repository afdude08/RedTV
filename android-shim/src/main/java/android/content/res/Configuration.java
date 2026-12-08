package android.content.res;

import java.util.Locale;

public class Configuration {
    public static final int UI_MODE_TYPE_MASK = 0x0f, UI_MODE_TYPE_NORMAL = 1, UI_MODE_TYPE_TELEVISION = 4;
    public static final int ORIENTATION_LANDSCAPE = 2;
    public Locale locale = Locale.getDefault();
    public int uiMode = UI_MODE_TYPE_NORMAL;
    public int orientation = ORIENTATION_LANDSCAPE;
    public float fontScale = 1f;
    public void setLocale(Locale loc) { locale = loc; }
    public android.os.LocaleList getLocales() { return new android.os.LocaleList(locale); }
}
