package android.webkit;

/** Settings of a WebView; the user agent is applied to its Edge tab. */
public class WebSettings {
    public static final int LOAD_DEFAULT = -1, LOAD_NO_CACHE = 2;
    private final WebView view;
    private boolean javaScriptEnabled = true;
    private boolean blockNetworkLoads;
    private boolean domStorageEnabled = true;
    private String userAgent;
    private int cacheMode = LOAD_DEFAULT;

    WebSettings(WebView view) { this.view = view; }

    public void setJavaScriptEnabled(boolean flag) { javaScriptEnabled = flag; }
    public boolean getJavaScriptEnabled() { return javaScriptEnabled; }
    public void setBlockNetworkLoads(boolean flag) { blockNetworkLoads = flag; }
    public boolean getBlockNetworkLoads() { return blockNetworkLoads; }
    public void setDomStorageEnabled(boolean flag) { domStorageEnabled = flag; }
    public boolean getDomStorageEnabled() { return domStorageEnabled; }
    public void setUserAgentString(String ua) { userAgent = ua; view.applyUserAgent(ua); }
    public String getUserAgentString() { return userAgent; }
    public void setCacheMode(int mode) { cacheMode = mode; }
    public int getCacheMode() { return cacheMode; }
    public void setSafeBrowsingEnabled(boolean enabled) { }
    public void setMediaPlaybackRequiresUserGesture(boolean require) { }
    public void setAllowFileAccess(boolean allow) { }
    public void setDatabaseEnabled(boolean flag) { }
    public void setLoadsImagesAutomatically(boolean flag) { }
}
