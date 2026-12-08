package android.webkit;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Its presence tells the engine a WebView exists (Edge-backed on Windows). */
public class CookieManager {
    private static final CookieManager INSTANCE = new CookieManager();
    private final Map<String, String> cookies = new ConcurrentHashMap<>();

    public static CookieManager getInstance() {
        if (!windows.cdp.EdgeBrowser.isAvailable()) throw new IllegalStateException("No WebView (Edge not found)");
        return INSTANCE;
    }

    public void setCookie(String url, String value) { cookies.merge(url, value, (a, b) -> a + "; " + b); }
    public String getCookie(String url) { return cookies.get(url); }
    public void removeAllCookies(ValueCallback<Boolean> callback) { cookies.clear(); if (callback != null) callback.onReceiveValue(true); }
    public void flush() { }
    public void setAcceptCookie(boolean accept) { }
}
