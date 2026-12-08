package android.webkit;

public class WebViewClient {
    public void onPageFinished(WebView view, String url) { }
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) { return false; }
}
