package androidx.webkit;

public final class WebViewFeature {
    public static final String SAFE_BROWSING_ENABLE = "SAFE_BROWSING_ENABLE";
    public static final String FORCE_DARK = "FORCE_DARK";
    public static final String ALGORITHMIC_DARKENING = "ALGORITHMIC_DARKENING";
    private WebViewFeature() { }
    public static boolean isFeatureSupported(String feature) { return false; }
}
