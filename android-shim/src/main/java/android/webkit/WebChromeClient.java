package android.webkit;

public class WebChromeClient {
    public boolean onConsoleMessage(ConsoleMessage consoleMessage) { return false; }
    public void onProgressChanged(WebView view, int newProgress) { }
}
