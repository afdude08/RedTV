package android.os;

import java.util.Locale;

public final class LocaleList {
    private final Locale[] list;
    public LocaleList(Locale... list) { this.list = list; }
    public Locale get(int index) { return list[index]; }
    public int size() { return list.length; }
    public boolean isEmpty() { return list.length == 0; }
    public static LocaleList getDefault() { return new LocaleList(Locale.getDefault()); }
}
